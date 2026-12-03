# `wear-pointer` Showcase Video (Remotion)

Builds the 16:9 (`1920×1080`) and 9:16 (`1080×1920`) showcase videos in Traditional Chinese (`zh`) and English (`en`) from synchronized real captures of the Wear OS app (`public/watch_sync.mp4`) and the Hyprland 0.57 Wayland desktop (`public/desk_sync.mp4`).

`capture/stage.py` (native Wayland GTK3/Cairo `1920×1080` interactive stage + live `trace.log` packet decoder) and `capture/choreograph.py` (60 Hz rigid-body wrist IMU choreographer over the emulator console) drive the dual-hardware recording on top of `tools/harness/`.

## Preview & Render

```bash
cd tools/promo
npm ci
npm run launch:assets
npx remotion studio

# Product launch videos (v0.2.4: 3 pointing modes + live Watch7 UI)
npx remotion render src/index.ts Launch-zh ../../docs/assets/demo-16x9-zh.mp4 --codec=h264 --crf=20
npx remotion render src/index.ts Launch-en ../../docs/assets/demo-16x9-en.mp4 --codec=h264 --crf=20
npx remotion render src/index.ts LaunchVertical-zh ../../docs/assets/demo-9x16-zh.mp4 --codec=h264 --crf=20
npx remotion render src/index.ts LaunchVertical-en ../../docs/assets/demo-9x16-en.mp4 --codec=h264 --crf=20
```

## Android videos (`Android-*`)

Four compositions tell the Android story in about 30 s: the watch drives an Android tablet over BT HID with no app on the tablet, then the phone app does the same: `Android-en`, `Android-zh` (1920×1080) and `AndroidVertical-en`, `AndroidVertical-zh` (1080×1920). The footage comes from emulators and says so on screen ("Recorded on Android emulators" / 「Android 模擬器錄製」). Each capture beat plays its footage whole, from the first glide to the end, at the slowest of 1, 1.25, 1.5, 1.75 or 2× that fits 12.5 s; a sped-up beat is labelled with its speed. A scene without a capture shows a mock-up labelled as a placeholder, so never publish a render made without captures.

1. Capture (Pro-5 class Mac with the Android SDK; three dedicated AVDs, created on first use):

   ```sh
   cd wearos && ./gradlew :app:assembleDebug :phone:assembleDebug && cd ..
   tools/promo/capture/android-capture.sh wearos/app/build/outputs/apk/debug/app-debug.apk \
     wearos/phone/build/outputs/apk/debug/phone-debug.apk --create-avds
   ```

   Scene A pairs the watch emulator (`wp_media_round`, port 5590) with the tablet emulator (`wp_media_tablet`, 5594) as a BT HID mouse. In AIR mode, wrist motion over the emulator console glides the tablet's pointer through Settings, the crown scrolls, a tap opens Display & touch, and another turns on the Dark theme switch. Scene B does it with the phone app (`wp_media_phone`, 5592) in TOUCH mode: finger strokes on the pad, a scroll on the strip, a row opened and the back arrow clicked. Afterwards it takes phone screenshots in LASER, AIR and TOUCH. Output goes to `capture/android-out/<time>/` (`manifest.json`, `scene-*/timeline.json` with every move, raw clips, `shots/`). `--scene a|b` runs one scene; `--keep` leaves the emulators running.

   `capture/android_choreo.py` aims closed-loop on the pointer position that `dumpsys input` reports on the tablet. Both controllers' gains depend on speed (and so does Android's pointer acceleration), so it strokes at two fixed speeds and learns the pointer speed each gives. Three emulator quirks it works around:
   - The watch and the tablet, booted together, got the same Bluetooth address, so the phone reconnected to the watch. Scene B turns the watch's radio off first.
   - A full-size host-side recording loaded the host enough that the phone's touch events arrived in bursts. Its touchpad gain then jumped 2–3×. Touch dots did the same. Scene B therefore records the tablet in-guest at 1280×800 and the phone host-side at 540×1200, 15 fps, with touch dots off (`SHOW_TOUCHES=1` turns them on).
   - A `uiautomator dump` waits for the screen to settle, and Display & touch never settles. The switch is located with `dumpsys activity top` instead.

2. Render:

   ```sh
   tools/promo/scripts/render-android.sh            # newest capture; or pass a capture folder
   ```

   This runs `scripts/sync-android-assets.mjs` (cuts every clip so it starts at the choreography's t0 using the recorders' start times, compresses it into `public/android/`, writes `src/android/available.generated.ts`), renders the four MP4s into `docs/assets/android-demo-{16x9,9x16}-{en,zh}.mp4` (re-encoded two-pass if one is over 4 MiB), cuts `docs/assets/android-demo-preview.gif` from the 16:9 English video (under 4 MiB), and copies the screenshots to `docs/assets/android/`. `--test` renders 2 s of each composition into `out/` only. `--none` renders the placeholders.

If clips look out of step, adjust `REC_DELAY_DEVICE` / `REC_DELAY_EMULATOR` (seconds a recorder needs to start) and render again. To check, compare a tap on the controller with the press it causes on the tablet.
