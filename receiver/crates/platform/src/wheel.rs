//! Scroll direction. The protocol's `delta_px` is positive for a clockwise
//! bezel turn, which scrolls down (toward the end of the content), as it does
//! in the watch's own lists and over `BT HID`. Each desktop API counts its own
//! way; these turn `delta_px` into its units and sign.

/// macOS `CGEvent` scroll `wheel1`, in pixels: positive scrolls up.
#[cfg(any(test, target_os = "macos"))]
pub(crate) fn macos_wheel1(delta_px: i32) -> i32 {
    delta_px.saturating_neg()
}

/// Windows `MOUSEEVENTF_WHEEL` data: `WHEEL_DELTA` (120) per notch of about
/// 30 px, kept fine-grained so sub-notch bezel steps still scroll smoothly.
/// Positive scrolls up.
#[cfg(any(test, target_os = "windows"))]
pub(crate) fn windows_wheel_data(delta_px: i32) -> i32 {
    delta_px.saturating_mul(4).saturating_neg()
}

/// The largest wheel event that is a whole number of notches (273) and still
/// fits the signed 16-bit delta `WM_MOUSEWHEEL` carries.
#[cfg(any(test, target_os = "windows"))]
const WINDOWS_MAX_WHEEL_EVENT: i32 = 32_760;

/// A real packet (`i16`) needs at most 5 events; a larger `delta_px` is capped here
/// instead of being sent as thousands of events.
#[cfg(any(test, target_os = "windows"))]
const WINDOWS_MAX_WHEEL_EVENTS: i32 = 8;

/// [`windows_wheel_data`] cut into events of at most [`WINDOWS_MAX_WHEEL_EVENT`],
/// with the same sign and total.
#[cfg(any(test, target_os = "windows"))]
pub(crate) fn windows_wheel_events(delta_px: i32) -> Vec<i32> {
    let cap = WINDOWS_MAX_WHEEL_EVENT * WINDOWS_MAX_WHEEL_EVENTS;
    let mut left = windows_wheel_data(delta_px).clamp(-cap, cap);
    let mut events = Vec::new();
    while left != 0 {
        let event = left.clamp(-WINDOWS_MAX_WHEEL_EVENT, WINDOWS_MAX_WHEEL_EVENT);
        events.push(event);
        left -= event;
    }
    events
}

/// Linux `REL_WHEEL`, in detents of about 30 px: positive scrolls up.
#[cfg(any(test, all(feature = "uinput", target_os = "linux")))]
pub(crate) fn uinput_wheel_detents(delta_px: i32) -> f64 {
    -f64::from(delta_px) / 30.0
}

/// Wayland `wl_pointer` vertical axis: positive scrolls down, so `delta_px`
/// passes through.
#[cfg(any(test, target_os = "linux"))]
pub(crate) fn wayland_vertical_axis(delta_px: i32) -> f64 {
    f64::from(delta_px)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// One bezel notch clockwise, roughly.
    const CLOCKWISE: i32 = 30;

    #[test]
    fn clockwise_scrolls_down_on_every_desktop() {
        assert!(
            macos_wheel1(CLOCKWISE) < 0,
            "macOS: negative wheel1 scrolls down"
        );
        assert!(
            windows_wheel_data(CLOCKWISE) < 0,
            "Windows: negative wheel data scrolls down"
        );
        assert!(
            uinput_wheel_detents(CLOCKWISE) < 0.0,
            "uinput: negative REL_WHEEL scrolls down"
        );
        assert!(
            wayland_vertical_axis(CLOCKWISE) > 0.0,
            "Wayland: positive axis scrolls down"
        );
    }

    #[test]
    fn counterclockwise_scrolls_up_on_every_desktop() {
        assert!(macos_wheel1(-CLOCKWISE) > 0);
        assert!(windows_wheel_data(-CLOCKWISE) > 0);
        assert!(uinput_wheel_detents(-CLOCKWISE) > 0.0);
        assert!(wayland_vertical_axis(-CLOCKWISE) < 0.0);
    }

    #[test]
    fn a_notch_up_is_one_wheel_delta_on_windows_and_one_detent_on_uinput() {
        assert_eq!(windows_wheel_data(-30), 120);
        assert_eq!(uinput_wheel_detents(-30), 1.0);
        assert_eq!(macos_wheel1(-30), 30);
    }

    #[test]
    fn large_windows_scrolls_split_into_events_wm_mousewheel_can_carry() {
        assert_eq!(windows_wheel_events(30), vec![-120]);
        assert!(windows_wheel_events(0).is_empty());
        // 8193 px is -32772 wheel units, past the signed 16-bit field.
        assert_eq!(windows_wheel_events(8193), vec![-32_760, -12]);
        for delta in [i32::from(i16::MIN), i32::from(i16::MAX)] {
            let events = windows_wheel_events(delta);
            assert_eq!(events.iter().sum::<i32>(), windows_wheel_data(delta));
            assert!(events
                .iter()
                .all(|e| e.abs() <= i32::from(i16::MAX) && *e != 0));
            assert!(events.len() <= 5);
        }
        assert_eq!(windows_wheel_events(i32::MAX).len(), 8);
    }

    #[test]
    fn extreme_deltas_saturate_instead_of_wrapping() {
        assert_eq!(macos_wheel1(i32::MIN), i32::MAX);
        assert_eq!(windows_wheel_data(i32::MIN), i32::MAX);
        assert_eq!(windows_wheel_data(i32::MAX), -i32::MAX);
    }
}
