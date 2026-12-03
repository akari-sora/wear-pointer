// Footage for the Android-* compositions. scripts/sync-android-assets.mjs fills public/android/ from a
// capture (capture/android-capture.sh) and lists what exists in available.generated.ts. A missing clip is
// drawn as a mock-up and labelled as a placeholder, never passed off as a recording.
import { staticFile } from "remotion";
import type { Media } from "../launch/assets";
import { AVAILABLE as LAUNCH_AVAILABLE } from "../launch/available.generated";
import { AVAILABLE, CAPTURE } from "./available.generated";

export const CLIPS = {
  /** Scene A: the tablet (BT HID host) and the watch driving it. */
  tabletA: ["tablet_a.mp4"],
  watchA: ["watch_a.mp4"],
  /** Scene B: the tablet and the phone app driving it. */
  tabletB: ["tablet_b.mp4"],
  phoneB: ["phone_b.mp4"],
  /** Phone app screenshots per pointing mode. */
  phoneLaser: ["phone_laser.png"],
  phoneAir: ["phone_air.png"],
  phoneTouch: ["phone_touch.png"],
} as const;

export type ClipKey = keyof typeof CLIPS;
const VIDEO = /\.(mp4|webm|mov)$/i;

export const clip = (key: ClipKey): Media | null => {
  const file = CLIPS[key].find((c) => AVAILABLE.indexOf(c) >= 0);
  if (!file) return null;
  return { src: staticFile(`android/${file}`), kind: VIDEO.test(file) ? "video" : "image", file };
};

/** The watch screenshot used when scene A has no watch recording. */
export const watchStill = (): Media => {
  const file = ["main_air.png", "main.png"].find((c) => LAUNCH_AVAILABLE.indexOf(c) >= 0) ?? "main.png";
  return { src: staticFile(`launch/${file}`), kind: "image", file };
};

export type SceneTiming = { duration: number; marks: Record<string, number> };

/** Beat times of a captured scene, or null when it was not captured. */
export const timing = (scene: "a" | "b"): SceneTiming | null => CAPTURE[scene] ?? null;

/** Playback speeds a capture may use, slowest first; the speed tag on screen shows the one picked. */
const RATES = [1, 1.25, 1.5, 1.75, 2];
/** The longest a capture's beat may run. */
export const MAX_CAPTURE_SECONDS = 12.5;

/**
 * Where to start a scene's clips, how fast to play them and how long its beat runs, so the interesting
 * part (from the first glide to the end) is shown whole: the slowest of RATES at which it fits
 * MAX_CAPTURE_SECONDS, in a beat no shorter than `minSeconds`. Speed-ups are shown on screen.
 */
export const playback = (scene: "a" | "b", minSeconds: number): { trimSeconds: number; rate: number; seconds: number } => {
  const t = timing(scene);
  if (!t) return { trimSeconds: 0, rate: 1, seconds: minSeconds };
  const start = Math.max(0, (t.marks.glide ?? 0) - 0.4);
  const span = Math.max(1, t.duration - start);
  const rate = RATES.find((r) => span / r <= MAX_CAPTURE_SECONDS) ?? RATES[RATES.length - 1];
  return { trimSeconds: start, rate, seconds: Math.min(MAX_CAPTURE_SECONDS, Math.max(minSeconds, span / rate)) };
};
