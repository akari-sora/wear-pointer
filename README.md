# wear-pointer

**Turn a round Wear OS smartwatch into an eyes-free spatial mouse — with built-in zero-install Standard Bluetooth HID (`BT HID`) for any computer/tablet, plus a native 240 Hz Menu Bar / System Tray receiver (`BLE APP`) and full developer CLI for Linux (Hyprland / uinput), macOS, and Windows.**

[![Releases](https://img.shields.io/badge/releases-GitLab-fc6d26)](https://gitlab.com/aa22396584/wear-pointer/-/releases) [![GitLab CI](https://gitlab.com/aa22396584/wear-pointer/badges/main/pipeline.svg)](https://gitlab.com/aa22396584/wear-pointer/-/pipelines) [![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

English · [繁體中文](README.zh-TW.md)

> Canonical repository and issues: https://gitlab.com/aa22396584/wear-pointer  
> Releases and downloads: https://gitlab.com/aa22396584/wear-pointer/-/releases
> **Get the Wear OS app:** [Google Play (optional paid support)](https://play.google.com/store/apps/details?id=dev.wearpointer.app) · [Free signed APK (GitLab Releases)](https://gitlab.com/aa22396584/wear-pointer/-/releases)  
> The Play URL uses the release app ID `dev.wearpointer.app`; public listing visibility depends on publication and region. The signed APK and source remain free.

[![wear-pointer synchronized Wear OS + Hyprland 0.57 live demo](docs/assets/demo-preview.gif)](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-16x9-en.mp4)

> **Full HD Demo Videos (1080p 30fps):** [16:9 繁體中文](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-16x9-zh.mp4) · [16:9 English](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-16x9-en.mp4) · [9:16 繁體中文 (Reels/Threads)](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-9x16-zh.mp4) · [9:16 English (Shorts/Reels)](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-9x16-en.mp4)

**Now on Android:** the watch drives an Android tablet, and without a watch the phone is the pointer.

[![wear-pointer on Android: a Wear OS watch moves an Android tablet's mouse pointer over BT HID, then a phone does it as a touchpad](docs/assets/android-demo-preview.gif)](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-16x9-en.mp4)

> **Android demo videos (1080p 30fps):** [16:9 繁體中文](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-16x9-zh.mp4) · [16:9 English](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-16x9-en.mp4) · [9:16 繁體中文](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-9x16-zh.mp4) · [9:16 English](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-9x16-en.mp4)

These were recorded on Android emulators, not on hardware yet: a round Wear OS watch, an Android 16 phone and an Android 16 tablet, linked over the emulators' virtual Bluetooth. The tablet runs no wear-pointer app; it pairs the watch, then the phone, as a standard Bluetooth mouse (`BT HID`). In `AIR` mode the watch scrolls the tablet's Settings with its crown, opens Display & touch and turns on Dark theme. In `TOUCH` mode the phone opens a page and clicks the back arrow. Screenshots are in [docs/assets/android/](docs/assets/android/).

![wear-pointer circular Wear OS spatial pointer showcase](docs/assets/showcase.png)

Validated on a physical **Samsung Galaxy Watch7 (`SM-L310`, Wear OS 6 / Android 16)** with two connection tracks and three live-switchable pointing modes (`LASER` absolute aim, `AIR` relative gyro air mouse, and `TOUCH` watch-face touchpad):

1. **Zero-Install Standard Bluetooth HID (`BT HID`)**: Uses Android's `BluetoothHidDevice` profile directly on the watch so macOS, Windows, Linux, iPadOS, and smart TVs pair with the watch like any Bluetooth mouse — **zero software required on the computer**.
2. **240 Hz Spatial BLE Receiver (`BLE APP`)**: Streams 20-byte 100 Hz BLE GATT packets to a tiny native desktop app (macOS **Menu Bar** `.dmg`, Windows **System Tray** `WearPointer.exe` with no console window, Linux `StatusNotifierItem` + `systemd --user`) and preserves the full **`wear-pointer` developer CLI**.

The default `LASER` aiming model is ported from [WatchPointer](https://github.com/umarz317/WatchPointer) by Umar Afzal (MIT): gravity for up/down, integrated gyro for left/right, a [1€ filter](https://gery.casiez.net/1euro/) driven by the watch clock, and a desktop cursor loop at 240 Hz. Alongside `LASER`, `wear-pointer` adds **`AIR`** (relative gyroscope air mouse with smooth radial deadband, Nancel sigmoid speed-gain acceleration, Pause-as-clutch, and zero recentering) and **`TOUCH`** (100 Hz watch-face touchpad with `6–45 px/mm` finger-speed acceleration, tap-to-click, and 350 ms hold-to-drag). In relative modes, moving a physical mouse or trackpad seamlessly hands off its OS cursor coordinates to the watch. Copyright for WatchPointer is in [NOTICE](NOTICE).

Physical hardware measurements across all three desktop OSes (about `100 pkt/s`, `0.0%` sequence loss, and a mean relative latency per one-second window of `9.8–13.6 ms` on Omarchy BlueZ, `6.9–14.6 ms` on Windows 11 WinRT, and `7.1–14.4 ms` on macOS CoreBluetooth in the stored logs, leaving out the first window after a reconnect) are documented in [docs/acceptance-metrics.md](docs/acceptance-metrics.md), [docs/evidence/README.md](docs/evidence/README.md), and [docs/stage0-hardware-validation.md](docs/stage0-hardware-validation.md), alongside automated CI harnesses in [docs/desktop-harness.md](docs/desktop-harness.md).

## Contents

- [Which link do I need?](#which-link-do-i-need)
- [Quick start (regular users)](#quick-start-regular-users)
- [Controls](#controls)
- [Android phone / tablet app](#android-phone--tablet-app)
- [Troubleshooting](#troubleshooting)
- [Security and privacy](#security-and-privacy)
- [Developer & terminal CLI](#developer--terminal-cli-wear-pointer)
- [Layout](#layout) · [Current status](#current-status) · [Build from source](#build-from-source) · [Protocol](#protocol)
- [Related projects](#related-projects) · [Changelog](CHANGELOG.md) · [Contributing](CONTRIBUTING.md) · [Security policy](SECURITY.md)

## Which link do I need?

The pointer device is a Wear OS watch (Wear OS 4 or newer, min SDK 33) or an Android phone or tablet (Android 13 or newer, with a gyroscope). The link is chosen in the app's Settings, under **Link**.

| | `BT HID` | `BLE APP` (the default) |
| --- | --- | --- |
| Install on the computer | nothing | the Menu Bar / System Tray app, or the CLI |
| Hosts | anything that pairs a Bluetooth mouse: macOS, Windows, Linux, iPadOS, Android, smart TVs | macOS on Apple silicon (`.dmg`), Windows 11 x86_64 (`.zip`), Linux x86_64 on Hyprland (`.tar.gz`, glibc 2.35 or newer; other desktops through the optional `uinput` backend, built from source) |
| Pointer | the host's own mouse pointer; the watch or phone sends relative mouse reports | 240 Hz cursor loop on the desktop, in screen coordinates |
| `LASER` | aimed at a virtual 1920×1080 screen on the watch and sent as relative motion | aimed at the real screen layout, with **Target Display** on multi-monitor desks |
| Extras on the computer | none | battery, Pause, Re-center, Mode and DPI overrides, traces and replay |
| Checked on hardware | the phone app on a Galaxy Tab S9 with a Galaxy Note9 as the host; the rest is in [Current status](#current-status) | Watch7 with Omarchy, Windows 11 and macOS ([evidence](docs/evidence/README.md)) |

Start with `BT HID` if you want nothing installed. Use `BLE APP` for `LASER` on a chosen screen, for presentations, or when you want the tray controls. What has and has not run on hardware is in [Current status](#current-status).

## Quick start (regular users)

### Path A — No computer software needed (`BT HID` Bluetooth Mouse)

1. Install **Wear Pointer** on your Wear OS watch via [Google Play (optional paid support)](https://play.google.com/store/apps/details?id=dev.wearpointer.app) if available, or download the [free signed Wear OS APK](https://gitlab.com/aa22396584/wear-pointer/-/releases/v0.4.0) (`wear-pointer-v0.4.0-wearos.apk`).
2. Open the app on your watch, tap the top status pill (`100HZ · 1600 DPI`) to open Settings, scroll to **Link**, choose **`BT HID`**, then tap **`Pair PC`**.
3. Open **Bluetooth Settings** on your Mac, Windows PC, Linux desktop, iPad, Android phone or tablet, or TV and pair with your watch. Android needs no app: it shows the watch's pointer like any Bluetooth mouse.
4. Move your wrist or slide on the pad — `LASER`, `AIR`, `TOUCH`, left/right click, hold-to-drag, rotary bezel scroll, and live DPI (`400–3200 DPI`) all work immediately.

From 0.4.0 (Google Play and the APK above), the watch remembers the last host that connected, whatever kind of device it is, and connects to it again by itself: when the app starts, when you open it again, and after the link drops (it retries after 2, 5, 10, 30 and 60 s, then stops until you open the app). To move to another computer, disconnect the watch on the current one (or tap Stop), then tap **`Pair PC`**: the watch becomes discoverable for two minutes and stops calling the old host in that time. A host that connects by itself is always accepted. The phone app's **Make discoverable** also works while connected and lets the current host go.

### Path B — 240 Hz Desktop Menu Bar / System Tray App (`BLE APP`)

Download the installer for your OS from [GitLab Releases](https://gitlab.com/aa22396584/wear-pointer/-/releases) and keep the watch on **`BLE APP`** (the default):

- **macOS (`WearPointer-v0.4.0-aarch64-macos.dmg`)**:
  1. Open the `.dmg` and drag **`WearPointer.app`** into **`Applications`**. (If downloaded with Safari/Chrome, clear Gatekeeper quarantine once: `xattr -dr com.apple.quarantine /Applications/WearPointer.app`.)
  2. Double-click **`WearPointer`** in `Applications` — a crosshair icon appears in the **top-right macOS Menu Bar** (no Dock clutter).
  3. Grant **Bluetooth** and **Accessibility** when prompted (or click **Grant Accessibility Permission…** inside the Menu Bar menu). From the Menu Bar you can see watch battery, Pause, Re-center, choose **Target Display** on multi-monitor desks, override Mode/DPI, or toggle **Start at Login**.
- **Windows 11 (`wear-pointer-v0.4.0-x86_64-windows.zip`)**:
  1. Extract the `.zip` and double-click **`WearPointer.exe`** (runs silently with **no black console window**).
  2. Right-click the crosshair icon in the **bottom-right System Tray** to view connection status & battery, Pause, Re-center, pick **Target Display**, switch Mode/DPI, open logs, or enable **Start with Windows**.
- **Linux / Omarchy (`wear-pointer-v0.4.0-x86_64-linux.tar.gz`)**:
  1. Extract and run `./install-linux.sh` (no `sudo` required): installs `~/.local/bin/wear-pointer-app`, `~/.local/bin/wear-pointer`, desktop launcher entry, and enables the `systemd --user` service (`wear-pointer.service`) with `StatusNotifierItem` system tray support for Waybar / KDE / AppIndicator.
  2. To remove later: `./install-linux.sh --uninstall`.

If the tray says **Not found: set the watch/phone link to BLE APP**, the watch or phone is in `BT HID` mode or the app is closed. The tray app only connects in `BLE APP` mode. In `BT HID` mode nothing needs to be installed: pair the watch or phone in the computer's Bluetooth settings like a mouse.

From v0.4.0, a clockwise bezel turn scrolls down on every desktop, as it does in the watch's own lists, over `BT HID` and on Hyprland. v0.3.1 and earlier scrolled up for the same turn on macOS, Windows and Linux `uinput`.

### Multi-monitor desks

Multi-monitor setups (side-by-side, stacked, L-shaped, mixed HiDPI, and negative-coordinate left/top screens) work out of the box across macOS (`CGGetActiveDisplayList` / `CGGetOnlineDisplayList`), Windows (`EnumDisplayMonitors` + `MOUSEEVENTF_VIRTUALDESK` with Per-Monitor DPI v2), and Linux/Hyprland (`hyprctl monitors` + `zwlr_virtual_pointer_v1`), with automatic hotplug detection:

- **Relative modes (`AIR`, `TOUCH`, and `BT HID`)**: Glide freely across every monitor with zero seam friction, per-monitor DPI gain scaling, non-rectangular dead-corner clamping, and seamless handoff from any physical mouse/trackpad on secondary monitors.
- **Laser mode (`LASER`)** — configurable live from **Target Display** in the Menu Bar / System Tray or `--display` on the CLI:
  - **`Auto (Cross All Displays)`** *(default)*: Anchors `Center` and 1× angular sensitivity to whichever monitor currently holds the cursor, while turning your wrist past the screen edge continues the beam seamlessly onto adjacent monitors.
  - **`Display 1..N` (`--display 2` / `--display DP-1`)**: Locks `LASER` strictly inside a single chosen monitor — ideal for slide presentations on a projector without spilling onto speaker notes.
  - **`Span All Displays` (`--display all`)**: Maps the entire multi-monitor wall as one continuous wide laser canvas.

## Controls

On the watch:

| Control | What it does |
| --- | --- |
| Tap the pad | left click |
| Hold the pad for 350 ms | drag (the left button stays down until you lift) |
| **Right** | right click |
| **Center** | puts the cursor in the middle of the screen; point the 12 o'clock edge at the screen first |
| **Pause** / **Resume** | stops and restarts aim; in `AIR` it works as a clutch, like lifting a mouse |
| Bezel or crown | scroll; on the Settings screen it steps the DPI |
| Top status pill | opens Settings: **Link** (`BLE APP` / `BT HID` / `ALT`), mode (`LASER` / `AIR` / `TOUCH`), DPI (`400–3200`), Telemetry |
| **Stop** / **Start** | ends or starts the session: sensors, Bluetooth and the wake lock |

On the phone or tablet: tap the pad to click, hold to drag, tap with two fingers to right-click, and scroll with the strip beside the pad. The volume keys can act as the two mouse buttons (see the next section).

## Android phone / tablet app

`wearos/phone` brings the same pointer to people without a Wear OS watch: an Android phone or tablet (Android 13 or newer, with a gyroscope) does what the watch does, over the same links.

- **Modes:** `LASER`, `AIR` and `TOUCH`, as on the watch. In `LASER` and `AIR`, hold the phone like a TV remote, screen up, and aim with the edge the app marks with a green bar: the top edge in the device's natural orientation, which on a tablet that starts in landscape is a long edge. `TOUCH` makes the screen a touchpad; finger travel is measured in millimetres, so the desktop's acceleration feels the same as on the watch.
- **Buttons:** tap the pad to click, hold to drag, tap with two fingers to right-click. The strip beside the pad stands in for the bezel and scrolls. With **Volume keys as mouse buttons** on (Settings; on by default), volume up clicks (hold to drag) and volume down right-clicks while the app is open and linked.
- **Links:** `BLE APP` (the default) works with the same Menu Bar / System Tray app as the watch. `BT HID` pairs the phone as a standard Bluetooth mouse. `ALT` is the desktop-advertises fallback.
- **Status:** 0.4.0 went to Google Play review on 2026-12-03, in the watch app's listing (one purchase covers the watch and the phone). The signed APK is on the [v0.4.0 release](https://gitlab.com/aa22396584/wear-pointer/-/releases/v0.4.0) (`wear-pointer-v0.4.0-android.apk`, Android 13 or newer), or build it from source (see below). On hardware, `BT HID` has run on a Galaxy Tab S9 (Android 16) with a Galaxy Note9 (Android 10) as the host: pairing, pointer motion from the touchpad, and reconnect after an app restart (5 s) and after the host's Bluetooth went off and on (12 s). `BLE APP` has been checked between emulators only (to the probe app); the UI on Android 16 phone and tablet emulators and on the Tab S9.

## Troubleshooting

- **The tray says "Not found: set the watch/phone link to BLE APP".** The watch or phone is on `BT HID`, or its app is closed. The tray app connects only in `BLE APP` mode.
- **macOS: the app is linked but the cursor does not move.** `WearPointer.app` needs both **Bluetooth** and **Accessibility**. Use **Grant Accessibility Permission…** in the Menu Bar menu.
- **macOS: the app does not open after a browser download.** Clear the Gatekeeper quarantine once: `xattr -dr com.apple.quarantine /Applications/WearPointer.app`.
- **Linux: no adapter, or the scan finds nothing.** BlueZ has to be running and your user has to be allowed to open the adapter (the `bluetooth` group on most distros). With more than one adapter, pick one with `--adapter hci1`.
- **Linux: the compositor has no `zwlr_virtual_pointer_v1`.** That global is what the Hyprland backend uses. Build with `--features uinput` and run with `--backend uinput` if `/dev/uinput` is writable; that backend is relative, a worse fit for `LASER` than Hyprland.
- **The sensor rate collapses when the watch is held in the hand like a remote.** Wrist detection can suspend the sensors when the watch leaves the wrist. Try again with it on the wrist.
- **The cursor is off after a pause or a long gap.** The watch recenters by itself when it sees a sensor gap longer than half a second. Press **Center** while pointing at the middle of the screen.
- **`BT HID`: the watch keeps going back to the old computer.** Disconnect it there (or tap **Stop**), then tap **Pair PC**: the watch is discoverable for two minutes and stops calling the old host in that time.
- **Check the link before blaming the cursor.** `./wear-pointer --debug --backend log` prints the packet rate, loss and relative latency once a second and moves nothing.
- **Logs of the tray app:** `~/Library/Logs/WearPointer.log` on macOS, `%LOCALAPPDATA%\WearPointer\wear-pointer.log` on Windows, `~/.local/state/wear-pointer/wear-pointer.log` on Linux (or under `$XDG_STATE_HOME`). On the watch: `adb logcat -s wear-pointer`.

## Security and privacy

- Neither Android app requests the `INTERNET` permission. Nothing leaves the Bluetooth link; the privacy policy is [public/privacy.html](public/privacy.html).
- Both links carry pointer motion, button and scroll events; `BLE APP` also carries mode, DPI and watch statistics. Neither has a keyboard channel.
- `BT HID` uses the host's normal Bluetooth pairing.
- `BLE APP` is not paired or authenticated. The receiver connects to a peripheral that advertises the service UUID, and the GATT characteristics do not require encryption. Someone in radio range who advertises that UUID while the receiver is scanning could move your pointer and click. `--device MATCH` (an address, UUID or part of the name) limits which peripheral the receiver accepts; it is a filter, not authentication, because names and addresses can be copied. Quit the receiver when you are not using it.
- To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Developer & terminal CLI (`wear-pointer`)

Every release archive also includes the full terminal CLI binary (`wear-pointer` on Linux/macOS, `wear-pointer.exe` on Windows) with 100% of diagnostic, scripting, trace, and replay flags preserved:

```bash
# Verify checksums after downloading from https://gitlab.com/aa22396584/wear-pointer/-/releases
sha256sum -c SHA256SUMS.txt

# Inspect detected multi-monitor topology and global coordinates
./wear-pointer --list-displays

# Stage 0 link check (prints 1 Hz packet rate, sequence loss, and relative latency without moving cursor)
./wear-pointer --debug --backend log

# Live 240 Hz cursor loop in terminal (add --tray to also show the Menu Bar / System Tray icon)
./wear-pointer --debug
```

```text
wear-pointer [--tray | --no-tray] [--version] [--debug] [--role central|peripheral]
             [--backend hyprland|macos|windows|log|uinput]
             [--mode absolute|air|touch]
             [--display auto|all|primary|1..N|NAME] [--list-displays]
             [--dpi 1600] [--speed 1.6] [--steady 0.8] [--quick 0.01]
             [--dead-zone 0.0] [--screen 1920x1080]
             [--adapter hci1] [--device SM-L310] [--trace FILE] [--replay FILE]
```

## Layout

| Path | What |
| --- | --- |
| `wearos/` | Kotlin / Jetpack Compose. `app`: the Wear OS watch app (tap / hold / right-click / pause / center, rotary scroll). `phone`: the Android phone and tablet app (pad, scroll strip, volume-key buttons). `shared`: the code both run — 100 Hz IMU and aim, protocol v1, BLE GATT server (`BLE APP`), standard `BluetoothHidDevice` mouse (`BT HID`), `ALT` central — and its JVM tests. `probe`: emulator-only BLE central for the harness. |
| `protocol/` | Protocol v1: UUIDs, packet bytes, the aim test vector. |
| `receiver/` | Rust workspace. `core` (tested motion & live overrides), `bluetooth` (btleplug central), `platform` (Hyprland, macOS, Windows, log, optional uinput), `wear-pointer` (CLI + native Menu Bar / System Tray app). |
| `tools/` | macOS `.app`/`.dmg` packagers, Linux installer (`install-linux.sh`), Linux/Hyprland BLE harness (`tools/harness/`), store asset generator (`tools/store-assets/`), and Remotion promo video project (`tools/promo/`). |
| `docs/` | Architecture, Stage 0 checklist, acceptance targets, BLE fallback, hardware evidence (`docs/evidence/`), showcase media (`docs/assets/`), Google Play release and Wear OS review notes (`docs/play-release.md`). Coding agents start at `AGENTS.md`. |

## Current status

| Piece | Checked here | Remaining / Notes |
| --- | --- | --- |
| Rust `cargo test` (`LASER` / `AIR` / `TOUCH` modes, multi-monitor `DesktopLayout` & negative-origin seam/corner clamping, `WatchInfo` & live tray overrides, ergonomic `1600 DPI`, OS cursor handoff, packets, loss, latency, 240 Hz follow, BLE shutdown & CoreBluetooth recovery) | yes, 113 tests on Linux x86_64 (`cargo test --workspace`, Rust 1.97.0, 2026-12-14; `cargo fmt --check` and `cargo clippy -D warnings` clean the same day); 111 on macOS on 2026-12-03; CI runs them on Linux | — |
| Native Menu Bar / System Tray GUI + preserved CLI (`WearPointer.app` + `.dmg`, Windows `WearPointer.exe` GUI + `wear-pointer.exe` CLI, Linux `wear-pointer-app` SNI tray + `install-linux.sh`) | yes, all 3 desktop platforms built & smoke-tested on physical machines (including 3-monitor heterogeneous macOS setup) | — |
| Wear OS `assembleRelease` / `bundleRelease` (R8 code + resource shrinking, `1.5 MB` APK), Standard Bluetooth HID (`BluetoothHidDevice`), and JVM unit tests | yes, JDK 21, `compileSdk = 35`, `targetSdk = 35`, 96 JVM unit tests in `wearos/shared` (`HidMotionEngineTest`, `HidReconnectPolicyTest`, `HidHostLinkTest`, protocol/motion), `v0.3.0` (`versionCode = 7`) installed on physical `SM-L310`; `v0.3.1` (`versionCode = 9`, Wear app quality fixes: round-safe layout at every font size, launch screen, Ongoing Activity) checked on 192dp and 227dp round Wear OS 5 emulators, not yet on the watch; `0.4.0` (`versionCode = 10`, `BT HID` reconnect to any host) checked on emulators, not yet on the watch | — |
| Android phone / tablet app (`wearos/phone`: `LASER` / `AIR` / `TOUCH`, scroll strip, volume-key buttons, `BLE APP` / `BT HID` / `ALT`) | built (`compileSdk` / `targetSdk = 36`, R8 release), 28 JVM unit tests, UI checked on Android 16 phone and tablet emulators (portrait, landscape, font scale 1.3); both links checked between Android 16 emulators ([phone harness](docs/emulator-harness.md#phone-app-links)): `BLE APP` to the probe (aim, modes, touchpad, clicks, volume keys; the probe log replayed through the desktop session with no sequence gaps) and `BT HID` to an Android host (motion, reconnect after an app restart and after a host Bluetooth cycle), notification Stop ends either link | `BT HID` also on a Galaxy Tab S9 with a Galaxy Note9 as the host (pairing, motion, both reconnects); not yet against a real computer, `BLE APP` not yet on hardware, release of a held drag on Stop not exercised on either link |
| Physical Watch7 (`SM-L310`) BLE peripheral, 100 Hz sensor rate, live DPI sync (`400–3200 DPI`), mid-drag drop & reconnect | yes: `~102 pkt/s`, `0.0%` loss across Omarchy BlueZ, Windows 11 WinRT, and macOS CoreBluetooth ([metrics](docs/acceptance-metrics.md), [evidence](docs/evidence/README.md)) | 10-minute stationary yaw drift characterization optional |
| Hyprland cursor movement | yes, physical `SM-L310` → Omarchy Hyprland 0.56.2 (`zwlr_virtual_pointer_v1`, `hyprctl monitors` / `cursorpos`, multi-monitor + HiDPI + rotation) + QEMU harness | — |
| macOS `CGEventPost`, Windows `SendInput` | yes, live physical `SM-L310` verified end-to-end on macOS (`WearPointer.app` CoreBluetooth + `CGEventPost`) and Windows 11 (`WinRT` + `SendInput`) ([evidence](docs/evidence/README.md)) | macOS prompts once for Bluetooth & Accessibility on `WearPointer.app` |
| `BT HID` with Android hosts, and reconnect to the last host (watch and phone) | emulators: Wear OS round emulator → Android 16 emulator over the emulator's virtual Bluetooth (both report class `PHONE`), pairing, motion, and reconnect after the watch app restarts and after the host's Bluetooth goes off and on ([harness](docs/emulator-harness.md#bt-hid-to-an-android-host)); hardware: the phone app on a Galaxy Tab S9 with a Galaxy Note9 as the host, the same checks | not yet on a physical watch with an Android phone, tablet or TV, or across a real computer sleep |
| Desktop-as-peripheral fallback | watch side (`ALT`) is written; desktop `--role peripheral` exits with an error | `BT HID` provides built-in OS-native fallback without needing `ALT` |

`--debug` latency is relative to the fastest packet, stamped when the notification is read. It is not a pure radio delay. `aim_hz` uses the watch stats window; `rx` counts every packet kind. [docs/acceptance-metrics.md](docs/acceptance-metrics.md) lists each target next to the value measured on hardware.

CI jobs require both tags `r9700x` and `docker` (runner 57287642). `r9700x-docker` is that runner's description, not a tag. Shared runners do not have this pair. The `yes | sdkmanager` pipe is not used; it exits 141 under `pipefail` even when sdkmanager succeeds. The `rust-lint` job (`cargo fmt --check`, `cargo clippy -D warnings`) is allowed to fail, because the Rust image tag floats. CI covers unit tests and builds only, not Watch7 or Hyprland behaviour.

## Build from source

### Desktop receiver (`wear-pointer` + `wear-pointer-app`)

Rust 1.89 or newer (`cargo +1.89 check` passes; CI builds with `rust:1-bookworm`). BlueZ/D-Bus headers are a build dependency on Linux (`libdbus-1-dev`, `pkg-config`).

```bash
cd receiver
cargo test
cargo build -p wear-pointer --release --bins
# Optional Linux relative uinput backend:
cargo build -p wear-pointer --release --features uinput --bins
```

### Wear OS watch app

Wear OS 4 or newer (min SDK 33); validated on Wear OS 6. JDK 17 or newer (the bytecode target is 17; CI builds with Temurin 21, the release steps in [docs/play-release.md](docs/play-release.md) use 17). Open `wearos/` in Android Studio, or:

```bash
cd wearos
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :app:assembleDebug :shared:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Android phone / tablet app

Android 13 or newer (min SDK 33) with a gyroscope and Bluetooth LE. `compileSdk` and `targetSdk` are 36, which Google Play requires for phone apps; Android Gradle Plugin 8.7.3 predates API 36, so `wearos/gradle.properties` sets `android.suppressUnsupportedCompileSdk=36`. Install the `platforms;android-36` SDK package.

```bash
cd wearos
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :phone:assembleDebug :phone:testDebugUnitTest
adb install -r phone/build/outputs/apk/debug/phone-debug.apk
```

No signing keys are in the repo. Release builds of both Android apps use the same upload keystore. Release APKs on GitLab Releases are signed with the maintainer upload keystore kept outside the tree (`wearos/key.properties`, gitignored); source debug builds use the local debug keystore that Android Gradle Plugin creates automatically.

## Protocol

[protocol/SPEC.md](protocol/SPEC.md). Service UUID `7a1e0001-4c3b-4e2a-9f10-6d5c4b3a2910`. Packets are at most 20 bytes and carry a sequence number and a microsecond watch timestamp so the receiver can count loss and relative latency. In `BT HID` mode, the watch speaks standard USB/Bluetooth HID Mouse Input Report ID `1` (3 buttons, 16-bit relative X/Y, 8-bit vertical wheel).

## Related projects

- [WatchPointer](https://github.com/umarz317/WatchPointer) (MIT): Apple Watch to Mac. The `LASER` aiming model here is ported from it.
- [WearMouse](https://github.com/ginkage/wearmouse) (Apache-2.0): a Wear OS watch as a Bluetooth HID mouse and keyboard, an earlier open-source app on the same `BluetoothHidDevice` profile.
- [SmartMouse](https://github.com/VirtCode/SmartMouse) (GPL-3.0): an Android phone moved on the desk as a Bluetooth HID mouse.

What is different here: one codebase for watch and phone, absolute `LASER` aim next to `AIR` and `TOUCH`, and a desktop receiver for multi-monitor aiming when `BT HID` is not enough.

## Contributing

[CONTRIBUTING.md](CONTRIBUTING.md) has the checks to run before a merge request. Changes by version are in [CHANGELOG.md](CHANGELOG.md).

## License

MIT, [LICENSE](LICENSE). WatchPointer's MIT notice is in [NOTICE](NOTICE).
