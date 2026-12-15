# Architecture

wear-pointer turns a Galaxy Watch7 into an air mouse for a desktop across Linux (Omarchy / Hyprland `zwlr_virtual_pointer_v1` and optional `uinput`), macOS (`CGEventPost`), and Windows (`SendInput`).

The aim math is a port of [WatchPointer](https://github.com/umarz317/WatchPointer) (Copyright (c) 2026 Umar Afzal, MIT). See `NOTICE`. The Bluetooth direction and the packet framing are wear-pointer's.

## Pieces

```
watch sensors (100 Hz)
    gyro + gravity
        |
        v
AimTracker on the watch
    elevation from gravity (no drift)
    heading = integral of rotation about vertical
        |
        v
protocol v1 packet  (sequence + timestamp_us + aim)
        |
        v
BLE  ---- default: watch advertises, desktop subscribes
        \- fallback: desktop advertises, watch writes
        |
        v
receiver session
    1€ filter using watch timestamps
    laser projection onto the screen
    240 Hz ease toward the filtered target
        |
        v
PointerBackend
    hyprland: zwlr_virtual_pointer_v1
    macos: CGEventPost (auto-detects CGDisplay::main)
    windows: SendInput (auto-detects GetSystemMetrics)
    log: print only (Stage 0 / headless diagnostics)
    uinput: optional Linux relative mouse
```

## Why the split looks like this

The watch integrates heading. A dropped notification then only loses a sample the next packet already includes, instead of losing rotation. Elevation is recomputed from gravity on every sample, so pitch does not drift.

The desktop does not trust Bluetooth arrival time. Each packet carries the watch clock. The 1€ filter uses the gap between those timestamps. A separate 240 Hz loop eases the cursor toward the latest filtered point, so a burst of packets does not become a burst of jumps.

Clicks carry the finger-down timestamp. The desktop keeps one second of cursor history and presses where the pointer was then.

## Bluetooth roles

`PointerTransport` on the watch and `PointerLink` on the desktop are the swap point. The desktop link emits `Connected` / `Packet` / `Disconnected` with an epoch. A new epoch resets sequence tracking, the clock anchor, filters, and cursor history so a watch sequence restart is not thousands of lost packets. Packet bytes do not change. The desktop peripheral side is still a stub: [fallback-transport.md](fallback-transport.md).

Pointer notifications are notifications, not indications. When a central subscribes to CCCD, `WatchPeripheral` also requests `BluetoothGatt.CONNECTION_PRIORITY_HIGH` (`7.5–11.25 ms` LE connection interval) without mutating the watch's system Bluetooth adapter name. Both watch roles share `OutboundQueue`: one GATT operation in flight, FIFO, sequence written at the hand-off to the stack. A newer aim replaces only the queued aim at the tail, so a click already behind it is not reordered, and a coalesced aim never consumes a sequence. Center and Pause drop the tail aim (old base, unsent); Stop clears the queue. Busy is retried with the same bytes after 5/10/20/40 ms; any other synchronous error, or busy past that budget, drops the link. A failed or missing callback is never resent: a failed aim or stats notification is skipped, whereas a failed discrete input event drops the link. Dropping the link makes the watch silent and closes and rebuilds its GATT server; Android cannot force a central-initiated link down, so the desktop ends the session itself after 3 s without any packet (`SILENCE_TIMEOUT`), and its 300 ms no-aim rule releases a held drag first. A lost drag-up while later aims keep arriving does not trip the 300 ms rule; the watch going silent is what does. The exact rules are in [protocol/SPEC.md](../protocol/SPEC.md).

The queue, the in-flight bookkeeping, retries, and the callback timeout all run on the runtime handler thread. GATT binder callbacks post there, so a completion cannot race the notify call it completes.

Pause means the watch tracks while awake: the wake lock is released, the sensor listener stays, and no aim is sent. `SensorGapMonitor` looks at gyro event timestamps. A hole over 500 ms while paused is remembered and causes Resume then Center on resume; a hole while active sends Center at once. A FIFO delivered late but complete is not a hole. Holes between 50 ms (the integrator's step clamp) and 500 ms lose a little heading without a recenter; logcat counts them as `gyroGapsOver50ms`.

### BT HID host selection and reconnect

`HidReconnectPolicy` (pure Kotlin, JVM-tested) decides which host `HidMouseTransport` pages; the transport only runs Android Bluetooth calls on the runtime handler. A link that actually connects saves the host's address (`wear-pointer` prefs, key `lastHidHost`). On start the watch pages that host first whatever its Bluetooth class, then the stack's plugged-host hint, then computers, then other eligible bonds in their original order. On the watch "eligible" keeps the original rule (not PHONE, AUDIO_VIDEO, WEARABLE or HEALTH); the phone app pages computers only (`HidHostFallback.COMPUTERS_ONLY`, chosen from `FEATURE_WATCH`), because its bonds are keyboards, cars and headsets.

An unexpected loss of the live host starts retries to that host alone after 2, 5, 10, 30 and 60 s. A failed page reports DISCONNECTED too, but only the loss of a live link starts the sequence, so retries cannot restart themselves. A connection, Stop, a role change, Bluetooth off or a virtual cable unplug cancels it; unplug and unbond forget the saved host. Opening the app again runs the same walk. A page the stack accepted that later fails moves the walk on to the next candidate (`HidHostLink`), each candidate once per walk, so an offline remembered host does not keep a reachable computer from being paged. Pair PC excludes the saved host and the live host from paging for the 120 s discoverable window so a new host can take the single HID link: a live host is first sent all-buttons-up, then disconnected (if the stack keeps refusing, the transport reopens the HID profile). The saved address is kept; a new host that connects replaces it, and if the window ends without one the old host is eligible again. A host that connects by itself is always accepted. A page the stack keeps in CONNECTING (seen on emulators for two minutes after the host's radio came back) does not stall either path: a retry tick that still sees the page it started earlier cancels it and pages again on the next tick, the end of the retry budget cancels a pending page, and each candidate in the walk gets 15 s before its page is cancelled. A refused button transition is retried (3 ms, then 20 ms) until the stack takes it or the link resets; it is never dropped.

## What is unit-tested

The Rust crate `wear-pointer-core` tests the integrator, the 1€ filter, projection, packet codec (including the vector in `protocol/SPEC.md`), sequence loss, relative latency, dead zone, click rewind, and the 240 Hz follower. The `wear-pointer` crate tests the injection guard (`inject.rs`: a failed button release is retried, a dead Hyprland or uinput backend is reopened) and the tray's scan hint (`scan_hint.rs`); `wear-pointer-platform` tests the scroll direction for each desktop API (`wheel.rs`). `wear-pointer-bluetooth` tests the silence rule (3 s, or 30 minutes after Pause), the retry backoff while the adapter is off, and that a packet which does not decode leaves the link up.

`wearos/shared`, the Android code the watch and phone apps share, has JVM unit tests for the same aim vector and the same aim packet bytes, for `OutboundQueue` (ordering, sequence, retries, Center boundary, plus a seeded random simulation that checks sequence continuity, the Center boundary, and in-order discrete events across 300 runs), and for `SensorGapMonitor`. For `BT HID` there are tests for `HidMotionEngine` (report encoding, the modes, the wheel sign, and a report scheduler that never drops a button transition), `HidReconnectPolicy` and `HidHostLink` (which host to page, the retry schedule, cancelling a page that hangs, the Pair PC window), and `AutoStart` (a Stop survives a configuration change or a process death). `PointerRuntimeSessionTest` checks that work queued before a Stop does nothing after it, `AdvertisingRetryPolicyTest` the advertising retry schedule, and `WatchCentralGattLifecycleTest` that a failed ALT discovery disconnects, closes and scans again. Those tests do not talk to a radio or a sensor. The phone app (`wearos/phone`) has JVM tests for its own input logic: touch travel in millimetres, the volume-key click and drag, the aiming edge for each display rotation, the scroll strip, and how runtime statuses map to its texts.

## Hardware validation

Physical validation was completed on a **Samsung Galaxy Watch7 (`SM-L310`, Wear OS 6 / Android 16 API 36, `BP2A.250325.020.L310XXS2BZF4`)** paired over real 2.4 GHz BLE against:

- **Omarchy / Linux (`x86_64`):** BlueZ 5.87 + Hyprland 0.56.2 (`zwlr_virtual_pointer_v1`), sustaining `100.44 pkt/s` (`0.0%` sequence loss across 58 s, `13.19 ms` mean relative latency) and real Wayland cursor centering (`hyprctl cursorpos`).
- **Windows 11 (`x86_64`):** WinRT BLE central sustaining `98.6–101.0 pkt/s` (`0.0%` sequence loss, `8.9–11.9 ms` mean relative latency, `< 30 ms` max).
- **macOS (`aarch64`, `M4 Max`, `macOS 27.0.1`):** `WearPointer.app` over CoreBluetooth central + `CGEventPost`, `0.0%` sequence loss and `7.1–12.9 ms` mean relative latency in [evidence/macos/](evidence/macos/) (`v0.2.4`).

The phone app's `BT HID` link ran on hardware on 2026-12-03: a Galaxy Tab S9 (`SM-X716B`, Android 16) as the mouse and a Galaxy Note9 (`SM-N960F`, Android 10) as the host, over real Bluetooth. Pairing from the host's settings, 221 `REL_X` events on the host from touchpad drags, reconnect 5 s after the app was force-stopped and started, and 12 s after the host's Bluetooth went off and on.

See [stage0-hardware-validation.md](stage0-hardware-validation.md) and [acceptance-metrics.md](acceptance-metrics.md) for measured numbers and procedures.

## Device selection and pairing

Pass `--device <SUBSTRING>` to restrict connection to a peripheral whose ID, BD_ADDR, or advertised local name matches case-insensitively (e.g., `--device SM-L310`). Without `--device`, the desktop connects to the first peripheral advertising the pointer service UUID. Cryptographic pairing whitelist is still out of protocol v1; quit the receiver (`Ctrl-C`) when not in use.

## Rates

| Loop | Rate | Where |
| --- | --- | --- |
| Sensor registration | 100 Hz requested (`10_000` µs) | watch |
| Cursor follow | 240 Hz | desktop |
| Stats packet | about 1 Hz | watch → desktop |
| Debug line | 1 Hz, only with `--debug` | desktop stderr |

### Touchpad speed when the app drops frames

In `TOUCH` mode the app sends finger travel at the sensor clock (100 Hz), but its touch input arrives at frame time. Both transfers, the desktop's `TouchPad` (`receiver/crates/core/src/relative.rs`) and `HidMotionEngine.handleTouch` for `BT HID`, estimate finger speed as travel per sample. When the app drops frames, the travel of several frames lands in one sample, the speed reads high, and the acceleration curve gives more pointer travel than the stroke deserves.

A simulation of the `BT HID` transfer with the same constants (`tools/touch-stall-sim.py`: a 0.6 s stroke at a steady finger speed, sampled at 100 Hz) stays within 8 % of the ideal travel with touch input at 60, 90 or 120 Hz. With a 50 ms stall every 100 ms, strokes between 35 and 75 mm/s move 1.5 to 1.7 times as far; with a 100 ms stall every 50 ms, up to 3.7 times. Strokes at 150 mm/s or faster are not affected, because their gain is already at the top of the curve. While the Android demo was recorded, the same phone stroke moved the pointer 2 to 5 times farther, and unevenly, whenever the tablet was recorded on the host or the phone showed touch dots. That cause was not measured; both load the emulator host, which fits this explanation. Timing finger travel by the touch events would fix it, but it changes what the touch packet's timestamp means to the desktop, so it has not been done.
