//! When to tell the user that no watch or phone in BLE APP mode is around.
//!
//! This program only finds a watch or phone whose wear-pointer link is set to
//! BLE APP. In BT HID mode the device is an ordinary Bluetooth mouse: it does
//! not advertise the pointer service, and the computer needs no app at all. A
//! user who paired in BT HID mode and then opened the tray app saw it wait
//! forever with no explanation. After [`SCAN_HINT_AFTER_S`] of scanning without
//! finding anything, the tray and the log say what to change.

/// Seconds of scanning with nothing found before the hint appears. A device
/// that is already advertising is normally seen within a few seconds of a scan
/// starting, so this rules out an ordinary slow first sighting while still
/// helping before the user gives up.
pub const SCAN_HINT_AFTER_S: f64 = 15.0;

/// First line of the menu or tray status while the hint is active.
pub const SCAN_HINT_STATUS: &str = "Not found: set the watch/phone link to BLE APP";

/// The log line printed once per stretch of fruitless scanning.
pub fn scan_hint_log_line(device_filter: Option<&str>) -> String {
    let filter = match device_filter.map(str::trim).filter(|s| !s.is_empty()) {
        Some(needle) => format!(" Only devices matching --device {needle:?} count."),
        None => String::new(),
    };
    format!(
        "wear-pointer: no watch or phone found after {SCAN_HINT_AFTER_S:.0} s. In the wear-pointer app, \
         set the link to BLE APP. In BT HID mode it is an ordinary Bluetooth mouse: pair it in this \
         computer's Bluetooth settings, no app needed here.{filter}"
    )
}

/// Tracks one stretch of scanning in which nothing advertising the pointer
/// service has been found. Times are seconds on the cursor loop's clock.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct ScanHint {
    /// Start of the current stretch, `None` while not searching.
    searching_since_s: Option<f64>,
    /// The log line for the current stretch has been printed.
    logged: bool,
}

impl ScanHint {
    /// A scan started. A rescan after an attempt that found nothing (a scan
    /// error, a reopened adapter) keeps the original start, so retries do not
    /// keep postponing the hint.
    pub fn scanning(&mut self, now_s: f64) {
        if self.searching_since_s.is_none() {
            self.searching_since_s = Some(now_s);
            self.logged = false;
        }
    }

    /// Something advertising the pointer service was found, or a link is up:
    /// the device is in BLE APP mode, so the hint does not apply. The next
    /// scan starts a new stretch.
    pub fn found(&mut self) {
        self.searching_since_s = None;
        self.logged = false;
    }

    /// Whether the tray should show the hint at `now_s`.
    pub fn active(&self, now_s: f64) -> bool {
        self.searching_since_s
            .is_some_and(|since| now_s - since >= SCAN_HINT_AFTER_S)
    }

    /// True exactly once per stretch, when the hint first becomes active: the
    /// moment to print [`scan_hint_log_line`].
    pub fn take_log(&mut self, now_s: f64) -> bool {
        if self.active(now_s) && !self.logged {
            self.logged = true;
            true
        } else {
            false
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nothing_before_the_first_scan() {
        let mut hint = ScanHint::default();
        assert!(!hint.active(1_000.0));
        assert!(!hint.take_log(1_000.0));
    }

    #[test]
    fn appears_after_the_threshold_of_fruitless_scanning() {
        let mut hint = ScanHint::default();
        hint.scanning(2.0);
        assert!(!hint.active(2.0));
        assert!(!hint.active(2.0 + SCAN_HINT_AFTER_S - 0.01));
        assert!(hint.active(2.0 + SCAN_HINT_AFTER_S));
        assert!(hint.active(2.0 + SCAN_HINT_AFTER_S + 600.0));
    }

    #[test]
    fn a_found_device_clears_it_and_the_next_scan_starts_over() {
        let mut hint = ScanHint::default();
        hint.scanning(0.0);
        assert!(hint.active(20.0));
        hint.found();
        assert!(!hint.active(20.0));
        // Link dropped later; the rescan measures from its own start.
        hint.scanning(100.0);
        assert!(!hint.active(110.0));
        assert!(hint.active(100.0 + SCAN_HINT_AFTER_S));
    }

    #[test]
    fn rescans_that_found_nothing_keep_the_original_start() {
        let mut hint = ScanHint::default();
        hint.scanning(0.0);
        hint.scanning(6.0); // scan error, adapter reopened, scanning again
        hint.scanning(12.0);
        assert!(hint.active(SCAN_HINT_AFTER_S));
    }

    #[test]
    fn found_then_failed_connect_never_shows_the_hint() {
        // A device in BLE APP mode that keeps failing to connect is not the
        // BT HID case: every attempt finds it again.
        let mut hint = ScanHint::default();
        for attempt in 0..5 {
            let t = f64::from(attempt) * 14.0;
            hint.scanning(t);
            hint.found();
            assert!(!hint.active(t + 13.0));
        }
    }

    #[test]
    fn the_log_line_is_taken_once_per_stretch() {
        let mut hint = ScanHint::default();
        hint.scanning(0.0);
        assert!(!hint.take_log(SCAN_HINT_AFTER_S - 1.0));
        assert!(hint.take_log(SCAN_HINT_AFTER_S));
        assert!(!hint.take_log(SCAN_HINT_AFTER_S + 0.25));
        assert!(!hint.take_log(SCAN_HINT_AFTER_S + 300.0));
        hint.found();
        hint.scanning(400.0);
        assert!(!hint.take_log(400.0 + 1.0));
        assert!(hint.take_log(400.0 + SCAN_HINT_AFTER_S));
    }

    #[test]
    fn log_line_names_ble_app_and_bt_hid_and_the_filter() {
        let plain = scan_hint_log_line(None);
        assert!(plain.contains("after 15 s"));
        assert!(plain.contains("BLE APP"));
        assert!(plain.contains("BT HID"));
        assert!(!plain.contains("--device"));
        assert_eq!(scan_hint_log_line(Some("  ")), plain);
        assert!(scan_hint_log_line(Some("SM-L310")).contains("--device \"SM-L310\""));
    }
}
