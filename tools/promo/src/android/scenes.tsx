import React from "react";
import { AbsoluteFill, Img, useVideoConfig } from "remotion";
import { iconSrc } from "../launch/assets";
import { Background, Chip, Eyebrow, Icon, Reveal, Rise, RowCard, Watch, clamp01, useSpring } from "../launch/components";
import { C, Lang, MONO, Orientation, REPO, SANS, SANS_ZH, rgba } from "../launch/theme";
import { clip, playback, watchStill } from "./assets";
import { ANDROID_COPY } from "./copy";
import { FootageBadge, Phone, PhoneMock, Tablet, TabletMock, phoneWidth } from "./devices";

export type SceneProps = { o: Orientation; lang: Lang };

const useL = ({ o, lang }: SceneProps) => {
  const { width: W, height: H, fps } = useVideoConfig();
  return { W, H, fps, isV: o === "vertical", lang, copy: ANDROID_COPY[lang], font: lang === "zh" ? SANS_ZH : SANS };
};
type L = ReturnType<typeof useL>;

const head = (l: L, size: number): React.CSSProperties => ({
  fontSize: l.lang === "zh" ? size * 1.02 : size,
  lineHeight: l.lang === "zh" ? 1.16 : 1.05,
  fontWeight: l.lang === "zh" ? 600 : 800,
  letterSpacing: l.lang === "zh" ? "0.01em" : "-0.025em",
  marginTop: 28,
});

const sub = (l: L, size: number): React.CSSProperties =>
  ({ marginTop: 22, fontSize: size, lineHeight: 1.35, color: C.muted, letterSpacing: l.lang === "zh" ? "0.03em" : "-0.01em", textWrap: "balance", whiteSpace: "pre-line" }) as React.CSSProperties;

const Frame: React.FC<{ l: L; accent: string; children: React.ReactNode }> = ({ l, accent, children }) => (
  <AbsoluteFill style={{ fontFamily: l.font, color: C.ink, WebkitFontSmoothing: "antialiased" } as React.CSSProperties}>
    <Background accent={accent} W={l.W} H={l.H} />
    {children}
  </AbsoluteFill>
);

const TextBlock: React.FC<{ l: L; accent: string; eyebrow: string; headline: string; subline: string; style: React.CSSProperties; headSize: number; subSize: number }> = ({
  l,
  accent,
  eyebrow,
  headline,
  subline,
  style,
  headSize,
  subSize,
}) => (
  <div style={{ position: "absolute", ...style }}>
    <Rise dist={16}>
      <Eyebrow text={eyebrow} accent={accent} lang={l.lang} size={l.isV ? 24 : 22} />
    </Rise>
    <Reveal text={headline} lang={l.lang} accent={accent} delay={4} style={head(l, headSize)} />
    <Rise delay={16} dist={20}>
      <div style={sub(l, subSize)}>{subline}</div>
    </Rise>
  </div>
);

const speedTag = (l: L, rate: number) => (rate > 1.01 ? l.copy.speed(String(rate)) : undefined);

// --------------------------------------------------------------------------- 1 title

export const Title: React.FC<SceneProps> = (props) => {
  const l = useL(props);
  const accent = C.emerald;
  const c = l.copy.title;
  const icon = useSpring(0, 12);
  const k = l.isV ? 1.1 : 1;
  return (
    <Frame l={l} accent={accent}>
      <AbsoluteFill style={{ display: "flex", flexDirection: "column", alignItems: "center", justifyContent: "center", textAlign: "center", padding: l.isV ? 70 : 140 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 22 * k }}>
          <Img
            src={iconSrc()}
            style={{
              width: 96 * k,
              height: 96 * k,
              borderRadius: "22.5%",
              transform: `scale(${0.6 + 0.4 * icon})`,
              opacity: clamp01(icon * 1.5),
              boxShadow: `0 0 0 1.5px ${rgba(accent, 0.4)}, 0 0 60px ${rgba(accent, 0.4)}`,
            }}
          />
          <Rise delay={3} dist={14}>
            <div style={{ fontSize: 46 * k, fontWeight: 800, letterSpacing: "-0.02em" }}>Wear Pointer</div>
          </Rise>
        </div>
        <Rise delay={6} dist={14} style={{ marginTop: 40 * k }}>
          <Eyebrow text={c.eyebrow} accent={accent} lang={l.lang} size={24 * k} />
        </Rise>
        <Reveal text={c.headline} lang={l.lang} accent={accent} delay={10} style={{ ...head(l, l.isV ? 100 : 104), maxWidth: l.isV ? 940 : 1500 }} />
        <Rise delay={24} dist={20}>
          <div style={{ ...sub(l, l.isV ? 38 : 34), maxWidth: l.isV ? 900 : 1200 }}>{c.sub}</div>
        </Rise>
        <div style={{ display: "flex", gap: 14, marginTop: 44 * k, flexWrap: "wrap", justifyContent: "center", maxWidth: l.isV ? 900 : 1500 }}>
          {c.chips.map((ch, i) => (
            <Rise key={ch} delay={32 + i * 4} dist={16}>
              <Chip text={ch} accent={i === 1 ? C.sky : accent} size={l.isV ? 28 : 24} />
            </Rise>
          ))}
        </div>
      </AbsoluteFill>
    </Frame>
  );
};

// --------------------------------------------------------------------------- 2 watch → tablet

export const WatchTablet: React.FC<SceneProps & { seconds: number }> = (props) => {
  const l = useL(props);
  const accent = C.emerald;
  const c = l.copy.watch;
  const tablet = clip("tabletA");
  const watchClip = clip("watchA");
  const { trimSeconds, rate } = playback("a", props.seconds);
  const trimFrames = Math.round(trimSeconds * l.fps);
  const inT = useSpring(2, 200, 26);
  const inW = useSpring(8, 200, 26);
  const watchLayers = [watchClip ? { media: watchClip, trimBefore: trimFrames, rate } : { media: watchStill() }];
  const lay = l.isV
    ? { text: { left: 70, right: 70, top: 110, textAlign: "center" as const }, tablet: { w: 960, left: 60, top: 560 }, watch: { d: 360, cx: 260, cy: 1410 }, steps: { left: 480, top: 1270, width: 540 }, badge: { left: 0, right: 0, top: 1800, justifyContent: "center" } }
    : { text: { left: 100, top: 160, width: 640 }, tablet: { w: 1080, left: 770, top: 160 }, watch: { d: 300, cx: 790, cy: 840 }, steps: { left: 100, top: 560, width: 520 }, badge: { left: 1000, top: 920, justifyContent: "flex-start" } };
  return (
    <Frame l={l} accent={accent}>
      <TextBlock l={l} accent={accent} eyebrow={c.eyebrow} headline={c.headline} subline={c.sub} style={lay.text} headSize={l.isV ? 84 : 72} subSize={l.isV ? 34 : 28} />
      <div style={{ position: "absolute", left: lay.steps.left, top: lay.steps.top, width: lay.steps.width, display: "flex", flexDirection: "column", gap: 16 }}>
        {c.steps.map((s, i) => (
          <Rise key={s.title} delay={26 + i * 6} dist={22}>
            <RowCard icon={["window", "tap", "check"][i]} color={i === 1 ? accent : C.sky} title={s.title} sub={s.sub} width={lay.steps.width} scale={l.isV ? 1 : 0.86} />
          </Rise>
        ))}
      </div>
      <Tablet
        w={lay.tablet.w}
        left={lay.tablet.left + (1 - inT) * 120}
        top={lay.tablet.top}
        opacity={inT}
        media={tablet}
        trimSeconds={trimSeconds}
        rate={rate}
        placeholder={<TabletMock id="wa" accent={accent} />}
      />
      <Watch d={lay.watch.d} cx={lay.watch.cx} cy={lay.watch.cy + (1 - inW) * 120} layers={watchLayers} glow={accent} opacity={inW} tiltY={-8} tiltX={4} />
      <Rise delay={30} dist={10} style={{ position: "absolute", display: "flex", ...lay.badge }}>
        <FootageBadge text={tablet ? l.copy.emulator : l.copy.placeholder} real={!!tablet} speed={tablet ? speedTag(l, rate) : undefined} size={l.isV ? 24 : 20} />
      </Rise>
    </Frame>
  );
};

// --------------------------------------------------------------------------- 3 phone → tablet

const MODE_ICON: Record<string, string> = { laser: "center", air: "gyro", touch: "tap" };

export const PhoneTablet: React.FC<SceneProps & { seconds: number }> = (props) => {
  const l = useL(props);
  const accent = C.sky;
  const c = l.copy.phone;
  const tablet = clip("tabletB");
  const phone = clip("phoneB");
  const { trimSeconds, rate } = playback("b", props.seconds);
  const inT = useSpring(2, 200, 26);
  const inP = useSpring(8, 200, 26);
  const phoneH = l.isV ? 660 : 560;
  const pw = phoneWidth(phoneH);
  const lay = l.isV
    ? { text: { left: 70, right: 70, top: 110, textAlign: "center" as const }, tablet: { w: 960, left: 60, top: 520 }, phone: { left: 100, top: 1170 }, modes: { left: 100 + pw + 50, top: 1220, width: 1080 - (100 + pw + 50) - 60 }, badge: { left: 0, right: 0, top: 1850, justifyContent: "center" } }
    : { text: { left: 100, top: 110, width: 640 }, tablet: { w: 1080, left: 770, top: 160 }, phone: { left: 100, top: 470 }, modes: { left: 100 + pw + 36, top: 520, width: 740 - (100 + pw + 36) }, badge: { left: 1000, top: 920, justifyContent: "flex-start" } };
  return (
    <Frame l={l} accent={accent}>
      <TextBlock l={l} accent={accent} eyebrow={c.eyebrow} headline={c.headline} subline={c.sub} style={lay.text} headSize={l.isV ? 84 : 72} subSize={l.isV ? 34 : 28} />
      <Tablet
        w={lay.tablet.w}
        left={lay.tablet.left + (1 - inT) * 120}
        top={lay.tablet.top}
        opacity={inT}
        media={tablet}
        trimSeconds={trimSeconds}
        rate={rate}
        placeholder={<TabletMock id="pb" accent={accent} seed={1} />}
      />
      <Phone
        h={phoneH}
        left={lay.phone.left}
        top={lay.phone.top + (1 - inP) * 120}
        opacity={inP}
        media={phone}
        trimSeconds={trimSeconds}
        rate={rate}
        placeholder={<PhoneMock id="pm" accent={accent} mode="TOUCH" status="Connected · BT HID" />}
      />
      <div style={{ position: "absolute", left: lay.modes.left, top: lay.modes.top, width: lay.modes.width, display: "flex", flexDirection: "column", gap: 16 }}>
        {c.modes.map((m, i) => (
          <Rise key={m.key} delay={24 + i * 6} dist={22}>
            <RowCard icon={MODE_ICON[m.key]} color={m.key === "touch" ? accent : C.emerald} title={m.label} sub={m.caption} width={lay.modes.width} scale={l.isV ? 1 : 0.84} />
          </Rise>
        ))}
      </div>
      <Rise delay={30} dist={10} style={{ position: "absolute", display: "flex", ...lay.badge }}>
        <FootageBadge text={tablet ? l.copy.emulator : l.copy.placeholder} real={!!tablet} speed={tablet ? speedTag(l, rate) : undefined} size={l.isV ? 24 : 20} />
      </Rise>
    </Frame>
  );
};

// --------------------------------------------------------------------------- 4 closing

export const Closing: React.FC<SceneProps> = (props) => {
  const l = useL(props);
  const accent = C.emerald;
  const c = l.copy.outro;
  const icon = useSpring(0, 12);
  const k = l.isV ? 1.12 : 1;
  return (
    <Frame l={l} accent={accent}>
      <AbsoluteFill style={{ display: "flex", flexDirection: "column", alignItems: "center", justifyContent: "center", textAlign: "center", padding: 80 }}>
        <div style={{ position: "relative" }}>
          <div style={{ position: "absolute", left: "50%", top: "50%", width: 520 * k, height: 520 * k, transform: "translate(-50%,-50%)", borderRadius: "50%", background: `radial-gradient(circle, ${rgba(accent, 0.35)} 0%, transparent 65%)` }} />
          <Img
            src={iconSrc()}
            style={{
              position: "relative",
              width: 190 * k,
              height: 190 * k,
              borderRadius: "22.5%",
              transform: `scale(${0.5 + 0.5 * icon})`,
              opacity: clamp01(icon * 1.4),
              boxShadow: `0 0 0 2px ${rgba(accent, 0.4)}, 0 30px 80px rgba(0,0,0,.6), 0 0 120px ${rgba(accent, 0.35)}`,
            }}
          />
        </div>
        <Rise delay={6} dist={20}>
          <div style={{ marginTop: 40 * k, fontSize: 88 * k, fontWeight: 800, letterSpacing: "-0.03em", lineHeight: 1 }}>Wear Pointer</div>
        </Rise>
        <Rise delay={10} dist={16}>
          <div style={{ marginTop: 22 * k, fontSize: 32 * k, color: C.muted, maxWidth: l.isV ? 900 : 1300, textWrap: "balance" } as React.CSSProperties}>{c.tagline}</div>
        </Rise>
        <div style={{ display: "flex", gap: 22 * k, marginTop: 48 * k, flexWrap: "wrap", justifyContent: "center" }}>
          {c.items.map((it, i) => (
            <Rise key={it} delay={18 + i * 6} dist={18}>
              <div style={{ display: "flex", alignItems: "center", gap: 14 * k, padding: `${14 * k}px ${26 * k}px ${14 * k}px ${16 * k}px`, borderRadius: 999, background: rgba(accent, 0.1), border: `1.5px solid ${rgba(accent, 0.45)}` }}>
                <div style={{ width: 40 * k, height: 40 * k, borderRadius: "50%", display: "grid", placeItems: "center", background: rgba(accent, 0.2) }}>
                  <Icon name="check" size={24 * k} color={accent} stroke={2.8} />
                </div>
                <span style={{ fontSize: 32 * k, fontWeight: 650 }}>{it}</span>
              </div>
            </Rise>
          ))}
        </div>
        <Rise delay={36} dist={16}>
          <div style={{ marginTop: 52 * k, fontFamily: MONO, fontSize: 30 * k, color: "#E2E8F0", padding: `${14 * k}px ${28 * k}px`, borderRadius: 18 * k, background: "rgba(15,23,42,.75)", border: "1.5px solid rgba(148,163,184,.25)" }}>{REPO}</div>
        </Rise>
        <Rise delay={44} dist={12}>
          <div style={{ marginTop: 32 * k, fontFamily: MONO, fontSize: 19 * k, letterSpacing: "0.2em", color: C.dim }}>{c.platforms}</div>
        </Rise>
      </AbsoluteFill>
    </Frame>
  );
};
