// Copy for the Android promo (Android-* compositions). Visual tokens come from ../launch/theme.
import type { Lang } from "../launch/theme";

export type ModeCopy = { key: "laser" | "air" | "touch"; label: string; caption: string };

type AndroidCopy = {
  title: { eyebrow: string; headline: string; sub: string; chips: string[] };
  watch: { eyebrow: string; headline: string; sub: string; steps: { title: string; sub: string }[] };
  phone: { eyebrow: string; headline: string; sub: string; modes: ModeCopy[] };
  outro: { tagline: string; items: string[]; platforms: string };
  /** Shown on real footage. */
  emulator: string;
  /** Shown instead while a capture is missing and a mock-up stands in. */
  placeholder: string;
  /** "{rate}× speed" tag when footage is sped up to fit a beat. */
  speed: (rate: string) => string;
};

export const ANDROID_COPY: Record<Lang, AndroidCopy> = {
  en: {
    title: {
      eyebrow: "NEW · ANDROID",
      headline: "Wear Pointer, now on *Android*",
      sub: "Your watch drives an Android tablet. No watch? Your phone is the pointer.",
      chips: ["Android tablet & phone", "BT HID · no app on the host", "Open source"],
    },
    watch: {
      eyebrow: "WATCH → ANDROID TABLET",
      headline: "Your watch drives *an Android tablet*",
      sub: "BT HID pairs like any Bluetooth mouse. Nothing to install on the tablet.",
      steps: [
        { title: "Pair once", sub: "Tablet Bluetooth settings" },
        { title: "Point · click · scroll", sub: "Wrist, tap, bezel" },
        { title: "Reconnects", sub: "To the last host" },
      ],
    },
    phone: {
      eyebrow: "NO WATCH?",
      headline: "Your *phone* is the pointer",
      sub: "Laser, air mouse or touchpad, over BT HID or the desktop app.",
      modes: [
        { key: "laser", label: "LASER", caption: "Aim with the top edge" },
        { key: "air", label: "AIR", caption: "Gyro air mouse" },
        { key: "touch", label: "TOUCH", caption: "Slide to move" },
      ],
    },
    outro: {
      tagline: "Air mouse for Wear OS watches, Android phones and tablets",
      items: ["Open source", "No accounts", "No tracking"],
      platforms: "MIT · WEAR OS · ANDROID · MACOS · WINDOWS · LINUX",
    },
    emulator: "Recorded on Android emulators",
    placeholder: "PLACEHOLDER · capture pending",
    speed: (rate) => `${rate}× speed`,
  },
  zh: {
    title: {
      eyebrow: "新功能 · ANDROID",
      headline: "Wear Pointer\n支援 *Android* 了",
      sub: "手錶直接操控 Android 平板，\n沒有手錶，手機也能當指標器。",
      chips: ["Android 平板與手機", "BT HID · 主機免裝 App", "開源"],
    },
    watch: {
      eyebrow: "手錶 → ANDROID 平板",
      headline: "手錶直接操控 *Android 平板*",
      sub: "BT HID 就像一般藍牙滑鼠，平板什麼都不用裝。",
      steps: [
        { title: "配對一次", sub: "平板的藍牙設定" },
        { title: "指向・點擊・捲動", sub: "手腕、輕點、錶圈" },
        { title: "自動重連", sub: "連回上一台主機" },
      ],
    },
    phone: {
      eyebrow: "沒有手錶？",
      headline: "*手機*就是指標器",
      sub: "雷射指向、空中滑鼠、觸控板，BT HID 或桌面 App 都能用。",
      modes: [
        { key: "laser", label: "雷射指向", caption: "用手機頂端瞄準" },
        { key: "air", label: "空中滑鼠", caption: "陀螺儀空中滑鼠" },
        { key: "touch", label: "觸控板", caption: "手指滑動移動" },
      ],
    },
    outro: {
      tagline: "Wear OS 手錶、Android 手機與平板都能用的空中滑鼠",
      items: ["開源", "免帳號", "零追蹤"],
      platforms: "MIT · WEAR OS · ANDROID · MACOS · WINDOWS · LINUX",
    },
    emulator: "Android 模擬器錄製",
    placeholder: "示意畫面 · 待錄製",
    speed: (rate) => `${rate} 倍速`,
  },
};
