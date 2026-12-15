# Changelog

What changed in each release, newest first. Version tags and downloads are on [GitLab Releases](https://gitlab.com/aa22396584/wear-pointer/-/releases). The watch app, the phone app and the desktop receiver share a version number from 0.4.0 on; Google Play version codes are listed in [docs/play-release.md](docs/play-release.md).

Entries before 0.4.0 were written on 2026-12-14 from the commit history and the release commits' own titles.

## Unreleased

Changes on `main` after the `v0.4.0` tag.

### Fixed

- macOS terminal wrapper (`wear-pointer` beside `WearPointer.app`): `--tray` works on the Bash 3.2 that macOS ships and returns `open`'s exit status; a relative `--trace FILE` is made absolute; Ctrl-C stops only the app instance that this run started.
- `tools/package-macos-app.sh` derives `CFBundleVersion` from the version (0.4.1 gives 401), so each release has a higher build number.
- Windows: a wheel delta larger than the signed 16-bit `WM_MOUSEWHEEL` field goes out as several events.
- `BT HID` scroll: every whole tick goes out at once instead of waiting for the next scroll.
- uinput scroll and motion: a zero delta no longer emits a step when the remainder sits at exactly half a step.
- Windows Quick Start text: `BT HID` pairing needs the watch or phone made discoverable first.

### Documentation

- README: a link comparison table (`BT HID` or `BLE APP`), Controls, Troubleshooting, Security and privacy, Related projects, a contents list, and a Traditional Chinese README.
- `CHANGELOG.md`, `CONTRIBUTING.md` and `SECURITY.md`.
- `protocol/SPEC.md` and `docs/stage0-hardware-validation.md` describe the `--device` filter instead of a whitelist that is still to do.
- `docs/acceptance-metrics.md` gives the latency ranges recomputed from the stored logs and names the one window per log that is above the target.

### CI

- A `rust-lint` job runs `cargo fmt --check` and `cargo clippy -D warnings`. It is allowed to fail until it has run on the project's runner.

## 0.4.0 (2026-12-03)

### Added

- Android phone and tablet app (`wearos/phone`): `LASER`, `AIR` and `TOUCH` with a pad, a scroll strip and volume keys as mouse buttons, over `BLE APP`, `BT HID` or `ALT`. Android 13 or newer with a gyroscope.
- `wearos/shared`: the sensor, aim, protocol and Bluetooth code that the watch app and the phone app both run, with its JVM tests.
- `BT HID` remembers the last host of any device class and connects to it again when the app starts, when it is opened again and after the link drops (retries after 2, 5, 10, 30 and 60 s). **Pair PC** makes the watch discoverable for two minutes and stops calling the old host in that time.
- The tray app says **Not found: set the watch/phone link to BLE APP** when a scan finds nothing.
- Emulator harnesses for the phone app's links and for `BT HID` to an Android host.

### Changed

- A clockwise bezel turn scrolls down on every desktop, as it does in the watch's own lists. macOS, Windows and Linux `uinput` scrolled up for the same turn in 0.3.1 and earlier, so the direction flips there after updating the desktop app.
- A paused session is kept for up to 30 minutes of silence instead of 3 s; a disconnect still ends it at once.

### Fixed

- The receiver keeps running when a cursor injection fails (for example while Windows shows the lock screen or a UAC prompt). A button release that failed is sent again before the next action.
- With the desktop's Bluetooth off, the receiver backs off (1, 2, 5, 10, then 30 s) and reports a powered-off adapter instead of scanning.
- A Stop from the user survives activity recreation and process death on the watch and the phone.
- A `BT HID` page that hangs in `CONNECTING` is cancelled by a watchdog.
- A left click during a drag releases the drag once, on both links.

## 0.3.1 (2026-11-15)

### Added

- Multi-monitor support on macOS, Windows and Linux/Hyprland: side-by-side, stacked and mixed-HiDPI layouts, screens at negative coordinates, hotplug, and **Target Display** / `--display` for `LASER` (auto, one display, or all displays as one canvas). `--list-displays` prints the layout.

### Changed (Google Play build of 2026-11-23, version code 9)

- Wear OS app quality fixes: layouts that fit round screens at every font size, a launch screen, an Ongoing Activity, a 48dp launch icon.

## 0.3.0 (2026-11-15)

### Added

- `BT HID`: the watch is a standard Bluetooth mouse through Android's `BluetoothHidDevice` profile, with nothing installed on the host.
- Desktop apps: a macOS Menu Bar app (`.dmg`), a Windows System Tray app with no console window, and a Linux `StatusNotifierItem` tray with a `systemd --user` service and `install-linux.sh`. The `wear-pointer` CLI stays in every archive.

## 0.2.4 (2026-11-15)

### Added

- Three pointing modes that switch live: `LASER` (absolute aim), `AIR` (relative gyro air mouse) and `TOUCH` (watch-face touchpad).

### Changed

- The release APK is shrunk with R8 (about 1.45 MB).
- Hyprland: the cursor lines up on HiDPI outputs.

## 0.2.2 (2026-11-15)

### Changed

- The default sensitivity is 1600 DPI, and the DPI set on the watch reaches the receiver live.
- App icons on the watch and the desktop.

## 0.2.1 (2026-11-15)

### Changed

- The release build's application ID is `dev.wearpointer.app` (the Google Play listing). Debug builds keep `dev.wearpointer`.

## 0.2.0 (2026-11-15)

### Added

- The desktop receiver runs on macOS (`CGEventPost`) and Windows (`SendInput`) besides Linux/Hyprland.
- `--device MATCH` accepts only the watch whose ID, address or name matches.
- Hardware validation on a Galaxy Watch7 (`SM-L310`), recorded in `docs/stage0-hardware-validation.md`.

### Changed

- Google Play compliance work on the watch app and its listing.

## 0.1.0 (2026-11-14)

- First release: the Wear OS app as a BLE peripheral streaming protocol v1 at 100 Hz, and the Rust receiver for Linux/Hyprland with a 240 Hz cursor loop. Emulator and BlueZ/vhci desktop harnesses.
