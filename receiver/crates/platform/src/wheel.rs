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
    fn extreme_deltas_saturate_instead_of_wrapping() {
        assert_eq!(macos_wheel1(i32::MIN), i32::MAX);
        assert_eq!(windows_wheel_data(i32::MIN), i32::MAX);
        assert_eq!(windows_wheel_data(i32::MAX), -i32::MAX);
    }
}
