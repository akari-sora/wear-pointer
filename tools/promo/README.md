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

Four compositions tell the Android story in about 25 s: the watch drives an Android tablet over BT HID with no app on the tablet, then the phone app does the same: `Android-en`, `Android-zh` (1920×1080) and `AndroidVertical-en`, `AndroidVertical-zh` (1080×1920). The footage comes from emulators and says so on screen ("Recorded on Android emulators" / 「Android 模擬器錄製」); sped-up footage is labelled with its speed. A scene without a capture shows a mock-up labelled as a placeholder, so never publish a render made without captures.

1. Capture (Pro-5 class Mac with the Android SDK; three dedicated AVDs, created on first use):

   ```sh
   cd wearos && ./gradlew :app:assembleDebug :phone:assembleDebug && cd ..
   tools/promo/capture/android-capture.sh wearos/app/build/outputs/apk/debug/app-debug.apk \
     wearos/phone/build/outputs/apk/debug/phone-debug.apk --create-avds
   ```

   Scene A pairs the watch emulator (`wp_media_round`, port 5590) with the tablet emulator (`wp_media_tablet`, 5594) as a BT HID mouse and moves, clicks and scrolls in the tablet's Settings through the emulator console (`capture/android_choreo.py`). Scene B does the same with the phone app (`wp_media_phone`, 5592) in TOUCH mode, then takes phone screenshots in LASER, AIR and TOUCH. Output goes to `capture/android-out/<time>/` (`manifest.json`, `scene-*/timeline.json`, raw clips, `shots/`). `--scene a|b` runs one scene; `--keep` leaves the emulators running.

2. Render:

   ```sh
   tools/promo/scripts/render-android.sh            # newest capture; or pass a capture folder
   ```

   This runs `scripts/sync-android-assets.mjs` (cuts every clip so it starts at the choreography's t0 using the recorders' start times, compresses it into `public/android/`, writes `src/android/available.generated.ts`), renders the four MP4s into `docs/assets/android-demo-{16x9,9x16}-{en,zh}.mp4` (re-encoded two-pass if one is over 4 MiB), cuts `docs/assets/android-demo-preview.gif` from the 16:9 English video (under 4 MiB), and copies the screenshots to `docs/assets/android/`. `--test` renders 2 s of each composition into `out/` only. `--none` renders the placeholders.

If clips look out of step, adjust `REC_DELAY_DEVICE` / `REC_DELAY_EMULATOR` (seconds a recorder needs to start; the clapper click at t0 shows on both screens) and run the render again.
