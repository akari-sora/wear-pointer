# Emulator harness

Two Android emulators on one Mac share the emulator's virtual Bluetooth
controller (netsim), so the watch app can run its real GATT peripheral and a
second emulator can connect to it as the desktop would. This checks the watch
app's Bluetooth path, queue, and packet order end to end without a Watch7.

It does **not** replace Stage 0. The radio, timing, and sensor are simulated;
a Linux desktop with BlueZ and Hyprland is not involved here (for the full
 `/dev/vhci` + BlueZ + Hyprland + `wev` harness on Linux, see
[desktop-harness.md](desktop-harness.md)). Rates and latency on an emulator mean
nothing.

## Pieces

| Piece | Where | Role |
| --- | --- | --- |
| Watch app | `wearos/app` on a Wear OS API 35 AVD | Peripheral, unchanged debug build |
| Probe | `wearos/probe` on a phone API 36 AVD | Central: scans, subscribes, logs `rx <elapsedRealtimeNanos> <hex>` under tag `wp-probe` |
| Replay | `receiver/crates/core/examples/replay.rs` | Feeds the probe log through the real desktop `PointerSession` with 240 Hz ticks and checks sequence, Center, and buttons |
| Scenario | `tools/emulator-scenario.sh` | Drives gyro (`adb emu sensor set gyroscope`) and the watch UI (`adb shell input`) |

The probe ends a link after 3 s without a packet, like the receiver's
`SILENCE_TIMEOUT` in `receiver/crates/bluetooth/src/central.rs`. Since 0.4.0
the receiver waits up to 30 minutes instead while the watch is paused, and
the probe does not. On the emulators a paused watch stays awake and keeps
sending stats every second, so this difference does not end paused links
there.

Debug builds of the watch app accept
`adb shell am broadcast -a dev.wearpointer.DEBUG_DROP_LINK`, which runs the
same link-drop path as a failed notify.

## Run

```sh
SDK=$HOME/Library/Android/sdk
$SDK/cmdline-tools/latest/bin/avdmanager create avd -n wearpointer_wear35 \
  -k "system-images;android-35-ext15;android-wear;arm64-v8a" -d wearos_large_round
$SDK/cmdline-tools/latest/bin/avdmanager create avd -n wearpointer_probe36 \
  -k "system-images;android-36;google_apis;arm64-v8a" -d pixel_6
$SDK/emulator/emulator -avd wearpointer_wear35 -port 5560 -no-snapshot &
$SDK/emulator/emulator -avd wearpointer_probe36 -port 5562 -no-snapshot &

cd wearos && ./gradlew :app:assembleDebug :probe:assembleDebug
adb -s emulator-5560 install -r -g app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5562 install -r -g probe/build/outputs/apk/debug/probe-debug.apk
adb -s emulator-5562 shell am start -n dev.wearpointer.probe/.ProbeActivity

cd .. && tools/emulator-scenario.sh /tmp/wp-run
cd receiver && cargo run -p wear-pointer-core --example replay < /tmp/wp-run/probe.log
```

The emulator's default pose is upright, so `up` is close to device +Y and
yaw is driven with gyro Y (`0:0.5:0`). Gyro Z barely turns the heading.

## What a run showed (2026-11-14, commit after 475d190)

- Sequence: contiguous from 0 on every link, including after a reconnect.
- Center pressed mid-turn while aims were queued: the next aim was within
  0.05° of zero. No aim from the old base after Center.
- Tap, right tap, hold-to-drag down/up, Pause/Resume all arrived once, in order.
- Turning while paused was integrated: the first aim after Resume carried it.
- A gyro hole over 500 ms (host overload) produced an automatic Center.
- **The watch cannot end a link the central opened.** `cancelConnection` fails
  (`bta_gatts_cancel_open: failed`), and closing and rebuilding the GATT server
  only triggers Service Changed; the central stays connected and subscribed to
  a dead characteristic. Killing the watch app did the same in these runs.
  Only the central's silence rule ended those links. The receiver now has
  that rule.
- 2026-12-03 (Wear OS API 35 round AVD, probe on API 36): Stop in the watch
  app ended the link, paused and not paused, and so did `am force-stop` of
  the paused app. The probe
  logged `disconnected status=19` (ended by the watch) 1-2 s later, before
  its own 3 s rule. Only closing and rebuilding the server, as a dropped
  link does, still leaves the central connected.
- Drag down followed by a forced link drop: the replayed desktop released the
  button. On a real receiver the 300 ms no-aim rule releases it first.

The host was heavily loaded during these runs (load average 16-19), which
starved the Wear emulator for seconds at a time. One notify callback timeout
in an earlier run came from that, not from the app.

## BT HID to an Android host

The same netsim controller carries Classic Bluetooth, so the watch app's `BT HID` mode can be checked end to end with an Android emulator as the host. Both emulators report Bluetooth class `0x5A020C` (PHONE), like a real Android phone and most tablets, which is the case the watch's original auto-connect rule skipped.

```sh
cd wearos && ./gradlew :app:assembleDebug && cd ..
tools/harness/hid-emulator-test.sh wearos/app/build/outputs/apk/debug/app-debug.apk
```

The script starts `wearpointer_wear35` (5560) and `wearpointer_probe36` (5562) unless they are running (`WATCH_AVD`, `HOST_AVD`, `WATCH_PORT`, `HOST_PORT` override them), sets the watch to `BT HID` and `AIR` through its preferences, pairs from the host's Bluetooth settings or reuses the bond, checks that gyro motion on the watch arrives on the host as `REL_X` events (`getevent`), then force-stops and restarts the watch app, and turns the host's Bluetooth off for 4 s. It prints one `RESULT` line.

What runs showed (2026-12-03, Pro-5): before the reconnect change (main 2ee1cf8) `link=PASS motion=PASS reconnect_app_restart=FAIL reconnect_host_bt_cycle=FAIL`; neither side reconnected within 150 s, and only tapping the watch in the host's Bluetooth settings brought the link back. After it, `link=PASS motion=PASS(214 REL_X) reconnect_app_restart=PASS(3s) reconnect_host_bt_cycle=PASS(1s after BT on)`. A later run showed why a page needs a time limit: the watch paged the host while the host's radio was still off, the page sat in CONNECTING for about two minutes, every retry found it still pending, and the link never came back. With the page watchdog (a page still pending at the next retry is cancelled and sent again), the run at b5dd136 gave `link=PASS motion=PASS(245 REL_X) reconnect_app_restart=PASS(4s) reconnect_host_bt_cycle=PASS(15s after BT on)`: the page sent 2 s after the link dropped hung, the 5 s retry cancelled it, and the next page, 10 s later, connected. Netsim is simulated: radio timing, real sleep and wake, and phone makers' Bluetooth stacks are not covered.

## Phone app links

The phone app (`wearos/phone`) is checked the same way: it runs on one emulator, and a second one acts as the desktop or the Bluetooth host, over the same netsim controller. The scripts are in `tools/harness/phone/` (zsh, macOS paths by default).

| Script | What it checks |
| --- | --- |
| `ble-test.sh` | `BLE APP` with the probe as the desktop: link, aim from the gyro, the three modes, a touchpad stroke and tap, right click, volume keys while linked (the system volume must not change) and with no link (it must; on Android 16 the first press only shows the volume panel, so it presses twice), notification Stop, then a held touchpad drag after starting again. The probe log is then replayed through the desktop session (`replay` example). |
| `phone-hid-test.sh` | `BT HID` with an Android 16 emulator as the host: registration, pairing (or reuse of the bond), gyro motion arriving on the host as `REL_X` events, and reconnect after the app restarts and after the host's Bluetooth is off for 4 s. |

```sh
SDK=$HOME/Library/Android/sdk
$SDK/cmdline-tools/latest/bin/avdmanager create avd -n wp_phone36 \
  -k "system-images;android-36;google_apis;arm64-v8a" -d pixel_8
cd wearos && ./gradlew :phone:assembleDebug :probe:assembleDebug && cd ..
tools/harness/phone/ble-test.sh
tools/harness/phone/phone-hid-test.sh
```

The phone app runs on `PHONE_AVD` (default `wp_phone36`) as `emulator-5580`, the probe or host on `HOST_AVD` (default `wearpointer_probe36`) as `emulator-5562`. Each script starts the emulators that are not running, stops the ones it started (`--keep` leaves them), sets the app's link and mode through its preferences, prints one `RESULT` line, and exits 0 when its checks pass. Logs and screenshots go to `WP_PHONE_DIR` (default `$TMPDIR/wp-phone-links`). `WP_CARGO` is the cargo command for the replay, for a machine whose default toolchain is older than the receiver's `rust-version`, for example `WP_CARGO="cargo +1.96.1"`. Stop while a drag is held is not covered on either link. `phone-hid-test.sh` tries it with volume up held through the emulator console and prints `stop_while_drag`, but does not count it: the held key never started a drag on the host (no `BTN_LEFT` down). In `ble-test.sh`, a tap on the notification while an injected finger is down becomes a second pointer, and the shell cannot stop the app's service (`am` under the app's uid is refused).

What runs showed (2026-12-03, Pro-5, Android 16 emulators): `ble-test.sh` at 02b904f gave `link=PASS(3s) volume_linked=PASS notification_stop=PASS volume_no_link=PASS replay_exit=0`; the replay found both links (before Stop and after starting again) with no sequence gaps, and no button held at the end. `phone-hid-test.sh` at b9d9565 gave `register=PASS(5s) link=PASS motion=PASS(219 REL_X) reconnect_app_restart=PASS(3s) reconnect_host_bt_cycle=PASS(1s after BT on)`. As with the watch, this is netsim: no phone has been tested on hardware.
