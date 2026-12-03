import React from "react";
import { AbsoluteFill } from "remotion";
import { TransitionSeries, linearTiming } from "@remotion/transitions";
import { fade } from "@remotion/transitions/fade";
import { GLOBAL_CSS } from "../launch/components";
import { playback } from "./assets";
import { Closing, PhoneTablet, SceneProps, Title, WatchTablet } from "./scenes";

export const ANDROID_FPS = 30;
const XF = 12;
/** A capture beat is at least this long (the cards need it), longer when its footage needs it. */
const MIN_CAPTURE_FRAMES = 285;
const captureFrames = (scene: "a" | "b") =>
  Math.ceil(playback(scene, MIN_CAPTURE_FRAMES / ANDROID_FPS).seconds * ANDROID_FPS);

const BEATS: { id: string; frames: number; C: React.FC<SceneProps & { seconds: number }> }[] = [
  { id: "title", frames: 105, C: Title },
  { id: "watch", frames: captureFrames("a"), C: WatchTablet },
  { id: "phone", frames: captureFrames("b"), C: PhoneTablet },
  { id: "closing", frames: 120, C: Closing },
];

export const androidFrames = () => BEATS.reduce((a, b) => a + b.frames, 0) - XF * (BEATS.length - 1);

/** Start frame of each beat in the final timeline (scripts/render-android.sh cuts the GIF from "watch"). */
export const androidBeatStarts = () => {
  let t = 0;
  return BEATS.map((b) => {
    const s = t;
    t += b.frames - XF;
    return { id: b.id, start: s, frames: b.frames };
  });
};

export const Android: React.FC<SceneProps> = ({ o, lang }) => (
  <AbsoluteFill style={{ backgroundColor: "#09111E" }}>
    <style>{GLOBAL_CSS}</style>
    <TransitionSeries>
      {BEATS.flatMap((b, i) => {
        const seq = (
          <TransitionSeries.Sequence key={b.id} durationInFrames={b.frames}>
            <b.C o={o} lang={lang} seconds={b.frames / ANDROID_FPS} />
          </TransitionSeries.Sequence>
        );
        if (i === 0) return [seq];
        return [<TransitionSeries.Transition key={`${b.id}-t`} presentation={fade()} timing={linearTiming({ durationInFrames: XF })} />, seq];
      })}
    </TransitionSeries>
  </AbsoluteFill>
);
