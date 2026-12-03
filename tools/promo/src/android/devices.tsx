import React from "react";
import { Img, OffthreadVideo, useCurrentFrame, useVideoConfig } from "remotion";
import type { Media } from "../launch/assets";
import { Cursor, P, clamp01, easeInOut, spline } from "../launch/components";
import { C, MONO, rgba } from "../launch/theme";

/** A recording (or still) inside a device screen. Clips of one scene share trim and rate to stay in sync. */
const ScreenFill: React.FC<{ media: Media; trimSeconds: number; rate: number; fit: "cover" | "contain" }> = ({ media, trimSeconds, rate, fit }) => {
  const { fps } = useVideoConfig();
  const style: React.CSSProperties = { position: "absolute", inset: 0, width: "100%", height: "100%", objectFit: fit, background: "#000" };
  return media.kind === "video" ? (
    <OffthreadVideo src={media.src} muted trimBefore={Math.round(trimSeconds * fps)} playbackRate={rate} style={style} />
  ) : (
    <Img src={media.src} style={style} />
  );
};

export type DeviceProps = {
  left: number;
  top: number;
  media: Media | null;
  placeholder: React.ReactNode;
  trimSeconds?: number;
  rate?: number;
  opacity?: number;
  scale?: number;
};

/** Landscape tablet (16:10 screen) with a thin bezel. `w` is the outer width. */
export const Tablet: React.FC<DeviceProps & { w: number }> = ({ w, left, top, media, placeholder, trimSeconds = 0, rate = 1, opacity = 1, scale = 1 }) => {
  const bezel = w * 0.028;
  const screenW = w - bezel * 2;
  const screenH = screenW / 1.6;
  return (
    <div
      style={{
        position: "absolute",
        left,
        top,
        width: w,
        height: screenH + bezel * 2,
        borderRadius: w * 0.04,
        background: "linear-gradient(160deg,#2a313c,#0b0f15 40%,#1b212a)",
        boxShadow: `0 0 0 2px #05070b, 0 ${w * 0.04}px ${w * 0.09}px rgba(0,0,0,.6), 0 0 ${w * 0.16}px ${rgba(C.sky, 0.12)}, inset 0 1px 1px rgba(255,255,255,.2)`,
        opacity,
        transform: `scale(${scale})`,
        transformOrigin: "50% 50%",
      }}
    >
      <div style={{ position: "absolute", left: "50%", top: bezel * 0.32, width: bezel * 0.36, height: bezel * 0.36, borderRadius: "50%", background: "#1c2430", transform: "translateX(-50%)" }} />
      <div style={{ position: "absolute", left: bezel, top: bezel, width: screenW, height: screenH, borderRadius: w * 0.012, overflow: "hidden", background: "#000" }}>
        {media ? <ScreenFill media={media} trimSeconds={trimSeconds} rate={rate} fit="cover" /> : placeholder}
        <div style={{ position: "absolute", inset: 0, background: "linear-gradient(125deg,rgba(255,255,255,.06) 0%,transparent 30%)" }} />
      </div>
    </div>
  );
};

/** Portrait phone (9:20 screen). `h` is the outer height. */
export const Phone: React.FC<DeviceProps & { h: number }> = ({ h, left, top, media, placeholder, trimSeconds = 0, rate = 1, opacity = 1, scale = 1 }) => {
  const bezel = h * 0.016;
  const screenH = h - bezel * 2;
  const screenW = screenH * (9 / 20);
  const w = screenW + bezel * 2;
  return (
    <div
      style={{
        position: "absolute",
        left,
        top,
        width: w,
        height: h,
        borderRadius: h * 0.07,
        background: "linear-gradient(160deg,#3a424e,#0b0f15 35%,#232a34)",
        boxShadow: `0 0 0 2px #05070b, 0 ${h * 0.04}px ${h * 0.09}px rgba(0,0,0,.6), 0 0 ${h * 0.14}px ${rgba(C.emerald, 0.14)}, inset 0 1px 1px rgba(255,255,255,.25)`,
        opacity,
        transform: `scale(${scale})`,
        transformOrigin: "50% 50%",
      }}
    >
      <div style={{ position: "absolute", left: bezel, top: bezel, width: screenW, height: screenH, borderRadius: h * 0.058, overflow: "hidden", background: "#000" }}>
        {media ? <ScreenFill media={media} trimSeconds={trimSeconds} rate={rate} fit="cover" /> : placeholder}
        <div style={{ position: "absolute", left: "50%", top: screenH * 0.012, width: screenW * 0.05, height: screenW * 0.05, borderRadius: "50%", background: "#000", transform: "translateX(-50%)", boxShadow: "0 0 0 2px #10151c" }} />
      </div>
    </div>
  );
};

/** Phone outer width for a given outer height (layout helper). */
export const phoneWidth = (h: number) => (h - h * 0.032) * (9 / 20) + h * 0.032;

// --------------------------------------------------------------------------- mock-ups (placeholders)

const ROWS = ["Network & internet", "Connected devices", "Apps", "Notifications", "Battery", "Storage", "Sound & vibration", "Display", "Accessibility"];

/** Stand-in for the tablet recording: a two-pane settings screen and a mouse pointer on a loop. */
export const TabletMock: React.FC<{ id: string; accent: string; seed?: number }> = ({ id, accent, seed = 0 }) => {
  const f = useCurrentFrame();
  const route: P[] = [
    { x: 1180, y: 300 },
    { x: 860, y: 520 },
    { x: 330, y: 410 + seed * 60 },
    { x: 360, y: 640 },
    { x: 1080, y: 700 },
    { x: 1300, y: 420 },
  ];
  const loop = 210;
  const u = easeInOut(clamp01(((f + seed * 37) % loop) / loop));
  const cur = spline(route, u);
  const clickT = ((f + seed * 37) % loop) / loop;
  const press = clickT > 0.42 && clickT < 0.47 ? 1 : 0;
  const selected = clickT > 0.45 ? 3 + seed : 1;
  return (
    <svg viewBox="0 0 1600 1000" preserveAspectRatio="xMidYMid slice" style={{ position: "absolute", inset: 0, width: "100%", height: "100%" }}>
      <defs>
        <linearGradient id={`${id}-bg`} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="#101826" />
          <stop offset="1" stopColor="#0a0f19" />
        </linearGradient>
        <filter id={`${id}-b18`} x="-50%" y="-50%" width="200%" height="200%">
          <feGaussianBlur stdDeviation={18} />
        </filter>
      </defs>
      <rect width={1600} height={1000} fill={`url(#${id}-bg)`} />
      <rect width={1600} height={46} fill="rgba(255,255,255,.04)" />
      <text x={40} y={31} fill="#CBD5E1" fontFamily={MONO} fontSize={20}>12:00</text>
      <rect x={40} y={90} width={560} height={860} rx={28} fill="rgba(255,255,255,.035)" />
      {ROWS.map((r, i) => (
        <g key={r}>
          <rect x={56} y={110 + i * 92} width={528} height={76} rx={20} fill={i === selected ? rgba(accent, 0.18) : "transparent"} />
          <circle cx={100} cy={148 + i * 92} r={20} fill={i === selected ? accent : "rgba(148,163,184,.35)"} />
          <rect x={140} y={136 + i * 92} width={150 + ((i * 53) % 170)} height={16} rx={8} fill="rgba(226,232,240,.75)" />
          <rect x={140} y={160 + i * 92} width={90 + ((i * 37) % 120)} height={10} rx={5} fill="rgba(148,163,184,.4)" />
        </g>
      ))}
      <rect x={640} y={90} width={920} height={860} rx={28} fill="rgba(255,255,255,.03)" />
      <rect x={690} y={140} width={360} height={30} rx={10} fill="rgba(226,232,240,.8)" />
      {[0, 1, 2, 3, 4].map((i) => (
        <g key={i}>
          <rect x={690} y={220 + i * 120} width={820} height={96} rx={22} fill="rgba(255,255,255,.04)" />
          <rect x={720} y={252 + i * 120} width={240 + ((i * 71) % 260)} height={16} rx={8} fill="rgba(226,232,240,.6)" />
          <rect x={720} y={280 + i * 120} width={160 + ((i * 41) % 200)} height={10} rx={5} fill="rgba(148,163,184,.35)" />
          <rect x={1430} y={250 + i * 120} width={54} height={30} rx={15} fill={i % 2 ? rgba(accent, 0.8) : "rgba(148,163,184,.35)"} />
        </g>
      ))}
      <Cursor id={id} p={cur} scale={1.5} halo={accent} press={press} />
    </svg>
  );
};

/** Stand-in for the phone recording: the app's pad with a finger trace. */
export const PhoneMock: React.FC<{ id: string; accent: string; mode: string; status: string }> = ({ id, accent, mode, status }) => {
  const f = useCurrentFrame();
  const t = (f % 120) / 120;
  const finger = spline(
    [
      { x: 150, y: 820 },
      { x: 300, y: 700 },
      { x: 380, y: 900 },
      { x: 200, y: 1000 },
    ],
    easeInOut(t),
  );
  return (
    <svg viewBox="0 0 540 1200" preserveAspectRatio="xMidYMid slice" style={{ position: "absolute", inset: 0, width: "100%", height: "100%" }}>
      <defs>
        <filter id={`${id}-b`} x="-50%" y="-50%" width="200%" height="200%">
          <feGaussianBlur stdDeviation={10} />
        </filter>
      </defs>
      <rect width={540} height={1200} fill="#070b12" />
      <text x={40} y={60} fill="#CBD5E1" fontFamily={MONO} fontSize={20}>12:00</text>
      <rect x={30} y={110} width={480} height={120} rx={28} fill="rgba(255,255,255,.05)" />
      <circle cx={80} cy={170} r={14} fill={accent} />
      <text x={110} y={178} fill="#F8FAFC" fontSize={24} fontWeight={700} fontFamily="-apple-system, sans-serif">{status}</text>
      <rect x={30} y={260} width={480} height={74} rx={37} fill="rgba(255,255,255,.06)" />
      {["LASER", "AIR", "TOUCH"].map((m, i) => (
        <g key={m}>
          <rect x={38 + i * 156} y={268} width={152} height={58} rx={29} fill={m === mode ? rgba(accent, 0.22) : "transparent"} stroke={m === mode ? accent : "none"} strokeWidth={2.5} />
          <text x={114 + i * 156} y={305} textAnchor="middle" fill={m === mode ? accent : "#94A3B8"} fontFamily={MONO} fontSize={20} fontWeight={700}>{m}</text>
        </g>
      ))}
      <rect x={30} y={370} width={400} height={760} rx={36} fill="rgba(255,255,255,.04)" stroke="rgba(148,163,184,.25)" strokeWidth={2} />
      <rect x={450} y={370} width={60} height={760} rx={30} fill="rgba(255,255,255,.04)" stroke="rgba(148,163,184,.2)" strokeWidth={2} />
      <circle cx={finger.x} cy={finger.y} r={44} fill={accent} opacity={0.35} filter={`url(#${id}-b)`} />
      <circle cx={finger.x} cy={finger.y} r={22} fill="rgba(248,250,252,.85)" />
    </svg>
  );
};

/** "Recorded on Android emulators" (real footage) or the placeholder notice, plus an optional speed tag. */
export const FootageBadge: React.FC<{ text: string; real: boolean; speed?: string; size?: number; style?: React.CSSProperties }> = ({ text, real, speed, size = 22, style }) => {
  const color = real ? C.muted : C.amber;
  return (
    <div style={{ display: "flex", gap: size * 0.6, alignItems: "center", ...style }}>
      <div
        style={{
          display: "inline-flex",
          alignItems: "center",
          gap: size * 0.5,
          padding: `${size * 0.4}px ${size * 0.85}px`,
          borderRadius: 999,
          background: "rgba(9,17,30,.78)",
          border: `1.5px solid ${rgba(real ? "#94A3B8" : C.amber, 0.35)}`,
          color,
          fontFamily: MONO,
          fontSize: size,
          letterSpacing: "0.04em",
          whiteSpace: "nowrap",
        }}
      >
        <i style={{ width: size * 0.42, height: size * 0.42, borderRadius: "50%", background: real ? C.rose : C.amber }} />
        {text}
      </div>
      {speed ? (
        <div style={{ padding: `${size * 0.4}px ${size * 0.7}px`, borderRadius: 999, background: "rgba(9,17,30,.78)", border: "1.5px solid rgba(148,163,184,.3)", color: C.muted, fontFamily: MONO, fontSize: size, whiteSpace: "nowrap" }}>
          {speed}
        </div>
      ) : null}
    </div>
  );
};
