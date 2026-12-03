//! Applies cursor actions to the platform backend without letting a failed
//! injection end the program.
//!
//! Every action used to go through `apply(...)?`: one `Err` ended the cursor
//! engine and, through the shared stop flag, the tray app. Windows' `SendInput`
//! returns 0 while the secure desktop is up (Win+L lock screen, Ctrl+Alt+Del,
//! UAC) or while an elevated window has the focus (UIPI), so locking the PC
//! while the watch moved the cursor quietly quit WearPointer.exe, and it stayed
//! gone after the unlock.
//!
//! Policy:
//! - A failed action is dropped and the engine keeps going. The first failure
//!   of a stretch is logged at once, then at most one summary line every
//!   [`SUMMARY_EVERY_S`] with a count, and the first success logs the recovery.
//! - Buttons: the guard remembers which buttons the OS last accepted as down.
//!   A release that fails stays pending and is sent again before the next
//!   action and every [`RELEASE_RETRY_S`] until the OS takes it, so a failed
//!   "up" never leaves a button pressed on the OS side once injection works
//!   again. While such a release is still pending, moves and scrolls are held
//!   back (dropped and counted): the OS still holds the button, so a move would
//!   drag with a button the user let go of. A new press is still tried. A press
//!   that failed is not replayed: pressing later, somewhere else, would start a
//!   drag nobody asked for.
//! - Recovery depends on the backend:
//!   - [`Recovery::Wait`] (macOS, Windows, log). What blocks injection there
//!     (lock screen, UAC, an elevated window, a revoked permission) lives in
//!     the OS; a new backend object would not change it, and reopening the
//!     macOS backend can raise the Accessibility prompt again. The guard keeps
//!     trying for as long as it takes.
//!   - [`Recovery::Reopen`] (Hyprland, uinput). These backends own a Wayland
//!     connection or a uinput device. Once the compositor closed the socket or
//!     the device is gone, every call fails. After [`DEAD_AFTER_S`] of failures
//!     with no success in between, the guard stops calling the backend and asks
//!     the engine to reopen it, then again every [`REOPEN_EVERY_S`]. A stall
//!     that recovers (Wayland's socket buffer full for a moment) has successes
//!     in between and is not treated as dead. If reopening has not worked after
//!     [`GIVE_UP_AFTER_S`], the engine exits with a message instead of spinning:
//!     the desktop session it was driving is gone.

use wear_pointer_core::{Button, CursorAction};
use wear_pointer_platform::PointerBackend;

/// Minimum seconds between "still failing" summary lines.
pub const SUMMARY_EVERY_S: f64 = 5.0;
/// Seconds between retries of a pending button release while nothing else is
/// sent.
pub const RELEASE_RETRY_S: f64 = 0.25;
/// Seconds of failures with no success before a reopenable backend is dead.
pub const DEAD_AFTER_S: f64 = 3.0;
/// Failures needed as well, so two failed calls three seconds apart on an idle
/// link do not count as a dead backend.
pub const DEAD_MIN_FAILURES: u64 = 5;
/// Seconds between attempts to reopen a dead backend.
pub const REOPEN_EVERY_S: f64 = 5.0;
/// Seconds a backend may stay dead before the engine gives up.
pub const GIVE_UP_AFTER_S: f64 = 60.0;

/// What to do when a backend keeps failing.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Recovery {
    /// Keep using the same backend; the failures are transient.
    Wait,
    /// The backend can die for good: reopen it, and give up if that fails.
    Reopen,
}

/// What the engine has to do after [`InjectGuard::poll`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Health {
    /// Nothing.
    Fine,
    /// Open a new backend now, then call [`InjectGuard::reopened`] or
    /// [`InjectGuard::reopen_failed`].
    ReopenDue,
    /// The backend has been dead for [`GIVE_UP_AFTER_S`]: end the engine.
    GiveUp,
}

/// See the module documentation.
#[derive(Debug)]
pub struct InjectGuard {
    recovery: Recovery,
    /// Start of the current stretch of failures with no success in between.
    failing_since_s: Option<f64>,
    stretch_failures: u64,
    unreported: u64,
    last_summary_s: f64,
    last_error: String,
    /// Per button (left, right): the OS accepted a press and no release yet.
    os_down: [bool; 2],
    /// Per button: the session released it, the OS has not taken the release.
    release_pending: [bool; 2],
    last_release_try_s: f64,
    /// When a reopenable backend was declared dead.
    dead_since_s: Option<f64>,
    last_reopen_try_s: f64,
    dropped_while_dead: u64,
    /// Moves and scrolls dropped because a release was still pending, not yet
    /// reported in a summary or recovery line.
    held_back: u64,
}

impl InjectGuard {
    pub fn new(recovery: Recovery) -> Self {
        Self {
            recovery,
            failing_since_s: None,
            stretch_failures: 0,
            unreported: 0,
            last_summary_s: f64::NEG_INFINITY,
            last_error: String::new(),
            os_down: [false; 2],
            release_pending: [false; 2],
            last_release_try_s: f64::NEG_INFINITY,
            dead_since_s: None,
            last_reopen_try_s: f64::NEG_INFINITY,
            dropped_while_dead: 0,
            held_back: 0,
        }
    }

    /// Applies one action. Never fails: a failure is logged (rate-limited) and
    /// the action is dropped.
    pub fn apply(
        &mut self,
        backend: &mut dyn PointerBackend,
        action: CursorAction,
        now_s: f64,
        log: &mut dyn FnMut(String),
    ) {
        if self.dead_since_s.is_some() {
            self.dropped_while_dead += 1;
            return;
        }
        // A release the OS has not taken goes first: otherwise a move after an
        // unlock would drag with a button the user let go of long ago.
        if self.release_pending.contains(&true) {
            self.retry_releases(backend, now_s, log);
            // Still pending: the OS holds the button. A move or scroll now would
            // drag with it, so it waits; a new press is still tried.
            if self.release_pending.contains(&true)
                && matches!(
                    action,
                    CursorAction::Move { .. } | CursorAction::Scroll { .. }
                )
            {
                self.held_back += 1;
                self.maybe_summary(now_s, log);
                return;
            }
        }
        let result = match action {
            CursorAction::Move { x, y } => backend.motion_absolute(x, y),
            CursorAction::Button { button, down } => backend.button(button, down),
            CursorAction::Scroll { delta_px } => backend.scroll(delta_px),
        };
        match result {
            Ok(()) => {
                if let CursorAction::Button { button, down } = action {
                    let i = index(button);
                    self.os_down[i] = down;
                    self.release_pending[i] = false;
                }
                self.note_success(now_s, log);
            }
            Err(err) => {
                if let CursorAction::Button {
                    button,
                    down: false,
                } = action
                {
                    let i = index(button);
                    // Only a button the OS holds needs its release later.
                    if self.os_down[i] {
                        self.release_pending[i] = true;
                        self.last_release_try_s = now_s;
                    }
                }
                self.note_failure(describe(action), &err, now_s, log);
            }
        }
    }

    /// Called once per engine loop. Retries pending releases, writes due
    /// summaries, and says when to reopen or give up.
    pub fn poll(
        &mut self,
        backend: &mut dyn PointerBackend,
        now_s: f64,
        log: &mut dyn FnMut(String),
    ) -> Health {
        if let Some(dead_since) = self.dead_since_s {
            if now_s - dead_since >= GIVE_UP_AFTER_S {
                return Health::GiveUp;
            }
            if now_s - self.last_reopen_try_s >= REOPEN_EVERY_S {
                self.last_reopen_try_s = now_s;
                return Health::ReopenDue;
            }
            return Health::Fine;
        }
        if self.release_pending.contains(&true)
            && now_s - self.last_release_try_s >= RELEASE_RETRY_S
        {
            self.retry_releases(backend, now_s, log);
        }
        self.maybe_summary(now_s, log);
        if self.recovery == Recovery::Reopen {
            if let Some(since) = self.failing_since_s {
                if now_s - since >= DEAD_AFTER_S && self.stretch_failures >= DEAD_MIN_FAILURES {
                    log(format!(
                        "wear-pointer: the cursor backend failed for {:.0} s without one success \
                         (last error: {}); reopening it",
                        now_s - since,
                        self.last_error
                    ));
                    self.dead_since_s = Some(now_s);
                    self.last_reopen_try_s = now_s;
                    return Health::ReopenDue;
                }
            }
        }
        Health::Fine
    }

    /// The engine replaced the dead backend with a working one. The old
    /// connection or device took its button state with it, so nothing is held
    /// on the new one.
    pub fn reopened(&mut self, now_s: f64, log: &mut dyn FnMut(String)) {
        let dead_for = self.dead_since_s.map(|s| now_s - s).unwrap_or(0.0);
        log(format!(
            "wear-pointer: cursor backend reopened after {dead_for:.1} s; {} action(s) were dropped meanwhile",
            self.dropped_while_dead
        ));
        self.failing_since_s = None;
        self.stretch_failures = 0;
        self.unreported = 0;
        self.os_down = [false; 2];
        self.release_pending = [false; 2];
        self.dead_since_s = None;
        self.dropped_while_dead = 0;
    }

    /// Opening a new backend failed; the next try is [`REOPEN_EVERY_S`] later.
    pub fn reopen_failed(&mut self, err: &anyhow::Error, log: &mut dyn FnMut(String)) {
        log(format!(
            "wear-pointer: reopening the cursor backend failed: {err:#} (next try in \
             {REOPEN_EVERY_S:.0} s; giving up after {GIVE_UP_AFTER_S:.0} s)"
        ));
    }

    /// The reason to give when [`Health::GiveUp`] ends the engine.
    pub fn give_up_message(&self) -> String {
        format!(
            "the cursor backend stopped working and could not be reopened for {GIVE_UP_AFTER_S:.0} s \
             (last error: {}); the desktop session it was driving seems to be gone",
            self.last_error
        )
    }

    /// Last chance on shutdown: send every pending release once more.
    pub fn release_pending_now(
        &mut self,
        backend: &mut dyn PointerBackend,
        now_s: f64,
        log: &mut dyn FnMut(String),
    ) {
        if self.dead_since_s.is_none() && self.release_pending.contains(&true) {
            self.retry_releases(backend, now_s, log);
        }
    }

    fn retry_releases(
        &mut self,
        backend: &mut dyn PointerBackend,
        now_s: f64,
        log: &mut dyn FnMut(String),
    ) {
        self.last_release_try_s = now_s;
        for (i, button) in [Button::Left, Button::Right].into_iter().enumerate() {
            if !self.release_pending[i] {
                continue;
            }
            match backend.button(button, false) {
                Ok(()) => {
                    self.release_pending[i] = false;
                    self.os_down[i] = false;
                    self.note_success(now_s, log);
                }
                Err(err) => self.note_failure("button release (retry)", &err, now_s, log),
            }
        }
    }

    fn note_success(&mut self, now_s: f64, log: &mut dyn FnMut(String)) {
        if let Some(since) = self.failing_since_s.take() {
            let held = self.take_held_back_note();
            log(format!(
                "wear-pointer: cursor injection works again after {} failed action(s) over {:.1} s{held}",
                self.stretch_failures,
                now_s - since
            ));
            self.stretch_failures = 0;
            self.unreported = 0;
        }
    }

    /// "; N move(s) or scroll(s) were held back ..." for a log line, once.
    fn take_held_back_note(&mut self) -> String {
        let held = std::mem::take(&mut self.held_back);
        if held == 0 {
            String::new()
        } else {
            format!(
                "; {held} move(s) or scroll(s) were held back until a button release went through"
            )
        }
    }

    fn note_failure(
        &mut self,
        what: &str,
        err: &anyhow::Error,
        now_s: f64,
        log: &mut dyn FnMut(String),
    ) {
        self.last_error = format!("{err:#}");
        if self.failing_since_s.is_none() {
            self.failing_since_s = Some(now_s);
            self.stretch_failures = 1;
            self.unreported = 0;
            self.last_summary_s = now_s;
            log(format!(
                "wear-pointer: cursor {what} failed: {err:#}. The app keeps running and tries the \
                 next action (a locked screen, a permission prompt or an elevated window can block \
                 injected input)."
            ));
        } else {
            self.stretch_failures += 1;
            self.unreported += 1;
            self.maybe_summary(now_s, log);
        }
    }

    fn maybe_summary(&mut self, now_s: f64, log: &mut dyn FnMut(String)) {
        if (self.unreported > 0 || self.held_back > 0)
            && now_s - self.last_summary_s >= SUMMARY_EVERY_S
        {
            let span = now_s - self.last_summary_s;
            let unreported = self.unreported;
            let held = self.take_held_back_note();
            log(format!(
                "wear-pointer: cursor injection still failing: {unreported} more failure(s) in the last \
                 {span:.0} s (last error: {}){held}",
                self.last_error
            ));
            self.unreported = 0;
            self.last_summary_s = now_s;
        }
    }
}

fn index(button: Button) -> usize {
    match button {
        Button::Left => 0,
        Button::Right => 1,
    }
}

fn describe(action: CursorAction) -> &'static str {
    match action {
        CursorAction::Move { .. } => "move",
        CursorAction::Button { down: true, .. } => "button press",
        CursorAction::Button { down: false, .. } => "button release",
        CursorAction::Scroll { .. } => "scroll",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use anyhow::{anyhow, Result};
    use std::cell::RefCell;
    use wear_pointer_core::Screen;

    /// Fails `fail_next` calls (or every call while `fail_always`), then works.
    /// `sent` holds what the OS would have seen.
    #[derive(Default)]
    struct FakeBackend {
        fail_next: u32,
        fail_always: bool,
        attempts: u32,
        sent: Vec<String>,
    }

    impl FakeBackend {
        fn failing(n: u32) -> Self {
            Self {
                fail_next: n,
                ..Self::default()
            }
        }

        fn attempt(&mut self, what: String) -> Result<()> {
            self.attempts += 1;
            if self.fail_always {
                return Err(anyhow!("SendInput failed"));
            }
            if self.fail_next > 0 {
                self.fail_next -= 1;
                return Err(anyhow!("SendInput failed"));
            }
            self.sent.push(what);
            Ok(())
        }
    }

    impl PointerBackend for FakeBackend {
        fn motion_absolute(&mut self, x: f64, y: f64) -> Result<()> {
            self.attempt(format!("move {x:.0},{y:.0}"))
        }

        fn button(&mut self, button: Button, down: bool) -> Result<()> {
            self.attempt(format!("{button:?} {}", if down { "down" } else { "up" }))
        }

        fn scroll(&mut self, delta_px: i32) -> Result<()> {
            self.attempt(format!("scroll {delta_px}"))
        }

        fn screen(&self) -> Screen {
            Screen::new(1920.0, 1080.0)
        }
    }

    fn mv(x: f64) -> CursorAction {
        CursorAction::Move { x, y: 0.0 }
    }

    fn btn(button: Button, down: bool) -> CursorAction {
        CursorAction::Button { button, down }
    }

    #[test]
    fn failures_are_dropped_and_the_recovery_is_logged() {
        let mut backend = FakeBackend::failing(3);
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        for i in 0..5 {
            guard.apply(&mut backend, mv(f64::from(i)), f64::from(i) * 0.1, &mut log);
        }
        assert_eq!(backend.attempts, 5);
        assert_eq!(backend.sent, vec!["move 3,0", "move 4,0"]);
        let lines = lines.borrow();
        assert_eq!(lines.len(), 2, "{lines:?}");
        assert!(lines[0].contains("cursor move failed: SendInput failed"));
        assert!(lines[1].contains("works again after 3 failed action(s)"));
    }

    #[test]
    fn failure_lines_are_rate_limited() {
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        for i in 0..1000 {
            let now = f64::from(i) * 0.0049; // 0 .. 4.9 s at about 200 Hz
            guard.apply(&mut backend, mv(1.0), now, &mut log);
        }
        assert_eq!(lines.borrow().len(), 1, "{:?}", lines.borrow());
        guard.apply(&mut backend, mv(1.0), SUMMARY_EVERY_S, &mut log);
        let lines = lines.borrow();
        assert_eq!(lines.len(), 2);
        assert!(
            lines[1].contains("still failing: 1000 more failure(s)"),
            "{}",
            lines[1]
        );
    }

    #[test]
    fn a_summary_is_written_even_when_no_new_action_arrives() {
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        guard.apply(&mut backend, mv(1.0), 0.0, &mut log);
        guard.apply(&mut backend, mv(2.0), 1.0, &mut log);
        guard.apply(&mut backend, mv(3.0), 1.5, &mut log);
        assert_eq!(guard.poll(&mut backend, 4.0, &mut log), Health::Fine);
        assert_eq!(lines.borrow().len(), 1);
        assert_eq!(guard.poll(&mut backend, 5.0, &mut log), Health::Fine);
        let lines = lines.borrow();
        assert_eq!(lines.len(), 2);
        assert!(lines[1].contains("still failing: 2 more failure(s)"));
    }

    #[test]
    fn a_failed_release_is_retried_until_the_os_takes_it() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_always = true; // screen locked mid-drag
        guard.apply(&mut backend, btn(Button::Left, false), 1.0, &mut log);
        let attempts = backend.attempts;
        assert_eq!(guard.poll(&mut backend, 1.1, &mut log), Health::Fine);
        assert_eq!(backend.attempts, attempts, "retried before RELEASE_RETRY_S");
        guard.poll(&mut backend, 1.0 + RELEASE_RETRY_S, &mut log);
        assert_eq!(
            backend.attempts,
            attempts + 1,
            "retried after RELEASE_RETRY_S"
        );
        backend.fail_always = false; // unlocked
        guard.poll(&mut backend, 2.0, &mut log);
        assert_eq!(backend.sent, vec!["Left down", "Left up"]);
        // Taken: no more retries.
        let attempts = backend.attempts;
        guard.poll(&mut backend, 3.0, &mut log);
        assert_eq!(backend.attempts, attempts);
    }

    #[test]
    fn a_pending_release_goes_out_before_the_next_action() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let mut log = |_l: String| {};
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_next = 1;
        guard.apply(&mut backend, btn(Button::Left, false), 0.1, &mut log);
        guard.apply(&mut backend, mv(500.0), 0.12, &mut log);
        assert_eq!(backend.sent, vec!["Left down", "Left up", "move 500,0"]);
    }

    #[test]
    fn moves_and_scrolls_wait_while_the_os_still_holds_a_released_button() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_always = true; // locked while dragging: the release fails
        guard.apply(&mut backend, btn(Button::Left, false), 0.1, &mut log);
        let attempts = backend.attempts;
        for i in 0..20 {
            let now = 0.2 + f64::from(i) * 0.1;
            guard.apply(&mut backend, mv(500.0 + f64::from(i)), now, &mut log);
            guard.apply(
                &mut backend,
                CursorAction::Scroll { delta_px: 30 },
                now,
                &mut log,
            );
        }
        // Each action retried the release (and failed); no move or scroll was attempted.
        assert_eq!(backend.attempts, attempts + 40);
        assert_eq!(backend.sent, vec!["Left down"]);
        // Unlocked: the release goes out first, then the next move.
        backend.fail_always = false;
        guard.apply(&mut backend, mv(900.0), 2.5, &mut log);
        assert_eq!(backend.sent, vec!["Left down", "Left up", "move 900,0"]);
        let lines = lines.borrow();
        let recovered = lines
            .iter()
            .find(|l| l.contains("works again"))
            .expect("recovery line");
        assert!(
            recovered.contains("40 move(s) or scroll(s) were held back"),
            "{recovered}"
        );
    }

    #[test]
    fn held_back_moves_are_counted_in_the_summary_line() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_always = true;
        guard.apply(&mut backend, btn(Button::Left, false), 0.0, &mut log);
        for i in 1..=60 {
            guard.apply(&mut backend, mv(f64::from(i)), f64::from(i) * 0.1, &mut log);
        }
        let lines = lines.borrow();
        let summary = lines
            .iter()
            .find(|l| l.contains("still failing"))
            .expect("summary after SUMMARY_EVERY_S");
        assert!(
            summary.contains("move(s) or scroll(s) were held back"),
            "{summary}"
        );
    }

    #[test]
    fn a_new_press_is_still_tried_while_a_release_is_pending() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let mut log = |_l: String| {};
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_next = 2; // the release, then its retry
        guard.apply(&mut backend, btn(Button::Left, false), 0.1, &mut log);
        guard.apply(&mut backend, btn(Button::Left, true), 0.2, &mut log);
        // The OS never saw the release; the new press goes through and the
        // button is simply held for the new drag.
        assert_eq!(backend.sent, vec!["Left down", "Left down"]);
        guard.apply(&mut backend, mv(3.0), 0.3, &mut log);
        assert_eq!(backend.sent, vec!["Left down", "Left down", "move 3,0"]);
    }

    #[test]
    fn clicks_on_a_dead_reopenable_device_still_get_it_reopened() {
        // A click moves to where it lands (usually no movement), then presses
        // and releases. Every call has to reach the device, so a dead one fails
        // each time and is declared dead (uinput writes a frame for a
        // stationary move for this reason).
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Reopen);
        let mut log = |_l: String| {};
        let mut reopen_at = None;
        for i in 0..200 {
            let now = f64::from(i) * 0.5; // one click every half second
            guard.apply(&mut backend, mv(10.0), now, &mut log);
            guard.apply(&mut backend, btn(Button::Left, true), now, &mut log);
            guard.apply(&mut backend, btn(Button::Left, false), now + 0.05, &mut log);
            if guard.poll(&mut backend, now + 0.05, &mut log) == Health::ReopenDue {
                reopen_at = Some(now);
                break;
            }
        }
        let reopen_at = reopen_at.expect("a dead device is reopened");
        assert!(reopen_at <= DEAD_AFTER_S + 0.5, "reopened at {reopen_at}");
    }

    #[test]
    fn a_failed_press_is_not_replayed_and_needs_no_release() {
        let mut backend = FakeBackend::failing(2);
        let mut guard = InjectGuard::new(Recovery::Wait);
        let mut log = |_l: String| {};
        guard.apply(&mut backend, btn(Button::Right, true), 0.0, &mut log);
        guard.apply(&mut backend, btn(Button::Right, false), 0.1, &mut log);
        for i in 1..20 {
            guard.poll(&mut backend, f64::from(i), &mut log);
        }
        guard.apply(&mut backend, mv(7.0), 30.0, &mut log);
        assert_eq!(backend.sent, vec!["move 7,0"]);
    }

    #[test]
    fn shutdown_sends_a_pending_release_once_more() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Wait);
        let mut log = |_l: String| {};
        guard.apply(&mut backend, btn(Button::Left, true), 0.0, &mut log);
        backend.fail_next = 1;
        guard.apply(&mut backend, btn(Button::Left, false), 0.1, &mut log);
        guard.release_pending_now(&mut backend, 0.11, &mut log);
        assert_eq!(backend.sent, vec!["Left down", "Left up"]);
    }

    #[test]
    fn wait_backends_keep_trying_and_never_ask_for_a_reopen() {
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Wait);
        let mut log = |_l: String| {};
        for i in 0..6000 {
            let now = f64::from(i) * 0.1; // ten minutes on the lock screen
            guard.apply(&mut backend, mv(1.0), now, &mut log);
            assert_eq!(guard.poll(&mut backend, now, &mut log), Health::Fine);
        }
        assert_eq!(backend.attempts, 6000);
        backend.fail_always = false;
        guard.apply(&mut backend, mv(2.0), 601.0, &mut log);
        assert_eq!(backend.sent, vec!["move 2,0"]);
    }

    #[test]
    fn a_dead_reopenable_backend_is_left_alone_and_reopened() {
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Reopen);
        let lines = RefCell::new(Vec::<String>::new());
        let mut log = |l: String| lines.borrow_mut().push(l);
        let mut first_reopen = None;
        for i in 0..40 {
            let now = f64::from(i) * 0.1;
            guard.apply(&mut backend, mv(1.0), now, &mut log);
            if guard.poll(&mut backend, now, &mut log) == Health::ReopenDue {
                first_reopen = Some(now);
                break;
            }
        }
        let first_reopen = first_reopen.expect("declared dead");
        assert!((DEAD_AFTER_S..DEAD_AFTER_S + 0.15).contains(&first_reopen));
        let attempts = backend.attempts;
        guard.reopen_failed(&anyhow!("wayland connect failed"), &mut log);
        for i in 1..=49 {
            let now = first_reopen + f64::from(i) * 0.1;
            guard.apply(&mut backend, mv(1.0), now, &mut log);
            assert_eq!(guard.poll(&mut backend, now, &mut log), Health::Fine);
        }
        assert_eq!(backend.attempts, attempts, "a dead backend is not called");
        assert_eq!(
            guard.poll(&mut backend, first_reopen + REOPEN_EVERY_S, &mut log),
            Health::ReopenDue
        );
        let mut fresh = FakeBackend::default();
        guard.reopened(first_reopen + REOPEN_EVERY_S, &mut log);
        guard.apply(
            &mut fresh,
            mv(9.0),
            first_reopen + REOPEN_EVERY_S + 0.01,
            &mut log,
        );
        assert_eq!(fresh.sent, vec!["move 9,0"]);
        assert!(lines
            .borrow()
            .iter()
            .any(|l| l.contains("reopened after 5.0 s; 49 action(s) were dropped")));
    }

    #[test]
    fn a_stall_with_successes_in_between_is_not_dead() {
        let mut backend = FakeBackend::default();
        let mut guard = InjectGuard::new(Recovery::Reopen);
        let mut log = |_l: String| {};
        for i in 0..100 {
            let now = f64::from(i) * 0.1;
            // Every tenth call goes through: the compositor is slow, not gone.
            backend.fail_next = u32::from(i % 10 != 0);
            guard.apply(&mut backend, mv(1.0), now, &mut log);
            assert_eq!(guard.poll(&mut backend, now, &mut log), Health::Fine);
        }
    }

    #[test]
    fn gives_up_when_reopening_never_works() {
        let mut backend = FakeBackend {
            fail_always: true,
            ..FakeBackend::default()
        };
        let mut guard = InjectGuard::new(Recovery::Reopen);
        let mut log = |_l: String| {};
        let mut dead_at = None;
        for i in 0..100 {
            let now = f64::from(i) * 0.1;
            guard.apply(&mut backend, mv(1.0), now, &mut log);
            if guard.poll(&mut backend, now, &mut log) == Health::ReopenDue {
                dead_at = Some(now);
                break;
            }
        }
        let dead_at = dead_at.expect("declared dead");
        let mut now = dead_at;
        let mut health = Health::Fine;
        while now < dead_at + GIVE_UP_AFTER_S + 1.0 {
            now += 0.5;
            health = guard.poll(&mut backend, now, &mut log);
            match health {
                Health::ReopenDue => guard.reopen_failed(&anyhow!("no compositor"), &mut log),
                Health::GiveUp => break,
                Health::Fine => {}
            }
        }
        assert_eq!(health, Health::GiveUp);
        assert!(now >= dead_at + GIVE_UP_AFTER_S);
        assert!(guard.give_up_message().contains("SendInput failed"));
    }
}
