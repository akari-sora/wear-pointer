#!/usr/bin/env python3
"""
Choreography for the Android promo captures (driven by android-capture.sh).

Scene A: a Wear OS emulator in BT HID AIR mode moves the mouse pointer of an Android tablet emulator
(the tablet is the HID host and runs no wear-pointer app) in the stock Settings app: a glide, a
scroll with the watch's rotary input, a click into "Display & touch", another scroll, a click on
the Dark theme switch, a last glide.

Scene B: the phone app in BT HID TOUCH mode: a glide with finger strokes on its pad, a scroll on
its scroll strip, a click into a row, a click on that page's back arrow, a last glide.

Pointer moves are closed-loop on the position that `dumpsys input` shows on the tablet (the
dispatcher's recent MotionEvents carry xCursorPosition / yCursorPosition). Both controllers have
speed-dependent transfer curves (the watch's AIR gain, the phone's touch gain, Android's own
pointer acceleration), so every stroke runs at one of two fixed controller speeds, where the
pointer speed repeats well enough, and the driver learns that speed per axis. A move is a fast
stroke that aims a little short, then slow corrections, much as a hand does it.

Watch motion goes through the emulator console (sensor set acceleration/gyroscope at 60 Hz, a rigid
wrist rotation). The app reads elevation from Android's gravity fusion, which smooths it, so
vertical moves are slower than horizontal ones; elevation is kept within +-60 degrees. Phone motion
is one `adb shell input swipe` per stroke on the pad, at a fixed finger speed.

Targets are looked up on the tablet (uiautomator) right before each aim, so a page change cannot
send a click to a stale spot. Every beat is logged to <out>/timeline.json with its time relative to
t0 (Unix seconds in "t0_unix"), so android-capture.sh can line the screen recordings up; the moves
are logged there too. Everything before t0 (levelling the wrist, parking the pointer) is cut.

  android_choreo.py scene-a --watch emulator-5590 --host emulator-5594 --out DIR
  android_choreo.py scene-b --phone emulator-5592 --host emulator-5594 --out DIR
  android_choreo.py selftest
"""
from __future__ import annotations

import argparse
import json
import math
import os
import random
import re
import socket
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from typing import Callable, Optional

SDK = os.environ.get("ANDROID_HOME") or os.path.expanduser("~/Library/Android/sdk")
ADB = os.path.join(SDK, "platform-tools", "adb")
TICK = 1.0 / 60.0
G = 9.81

# Controller speeds. Watch: wrist angular speed in deg/s. Phone: finger speed in px/s.
AIR_DEG_S = {"fast": float(os.environ.get("WP_AIR_FAST", 26)), "slow": float(os.environ.get("WP_AIR_SLOW", 13))}
FINGER_PX_S = {"fast": float(os.environ.get("WP_FINGER_FAST", 600)), "slow": float(os.environ.get("WP_FINGER_SLOW", 300))}
# First guesses of the tablet pointer speed (px/s along x, y) at those controller speeds, measured
# on the emulators; the driver refines them as it goes.
AIR_RATES = {"fast": (2000.0, 450.0), "slow": (400.0, 210.0)}
PHONE_RATES = {"fast": (850.0, 850.0), "slow": (260.0, 260.0)}
ELEVATION_LIMIT = math.radians(60.0)
RAMP_S = 0.06

# One crown step on the watch; the app turns it into one or two wheel ticks (about 200 px each on
# the tablet at density 480).
CROWN_STEP = float(os.environ.get("WP_CROWN_STEP", 0.75))
# Phone scroll strip: swipes per scroll beat, and how far each goes (share of the strip's height
# on each side of its centre).
# The strip is quick: about 100 px of finger travel scrolls the tablet some 1200 px.
STRIP_STEPS = int(os.environ.get("WP_STRIP_STEPS", 1))
STRIP_SPAN = float(os.environ.get("WP_STRIP_SPAN", 0.04))
STRIP_NUDGE = float(os.environ.get("WP_STRIP_NUDGE", 0.015))

# The Settings homepage at density 480, top to bottom.
HOMEPAGE = ["Google", "Network & internet", "Connected devices", "Apps", "Notifications", "Sound & vibration", "Modes",
            "Display & touch", "Wallpaper & style", "Storage", "Battery", "System"]
SCENE_A_ROWS = [os.environ.get("WP_ROW_A", "Display & touch")]
# Scene B clicks whichever of these sits best after one strip swipe (Wallpaper & style is left out: it
# opens another app).
SCENE_B_ROWS = os.environ.get("WP_ROWS_B", "Sound & vibration,Modes,Storage,Battery,Notifications,Apps").split(",")


# --------------------------------------------------------------------------- adb and UI


def adb(serial: str, *args: str, timeout: float = 30.0) -> str:
    out = subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, timeout=timeout)
    return out.stdout


@dataclass
class Node:
    text: str
    desc: str
    rid: str
    clickable: bool
    x1: int
    y1: int
    x2: int
    y2: int

    @property
    def center(self) -> tuple[float, float]:
        return (self.x1 + self.x2) / 2.0, (self.y1 + self.y2) / 2.0

    def box(self, grow_x: float = 0.0, grow_y: float = 0.0) -> tuple[float, float, float, float]:
        """Bounds grown (or, with negative values, shrunk) on each side."""
        return self.x1 - grow_x, self.y1 - grow_y, self.x2 + grow_x, self.y2 + grow_y


def parse_ui(xml_text: str) -> list[Node]:
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    nodes = []
    for n in root.iter("node"):
        b = [int(v) for v in re.findall(r"-?\d+", n.get("bounds", ""))]
        if len(b) != 4:
            continue
        nodes.append(Node(n.get("text") or "", n.get("content-desc") or "", n.get("resource-id") or "",
                          n.get("clickable") == "true", *b))
    return nodes


def ui_nodes(serial: str) -> list[Node]:
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/wp_ui.xml")
    return parse_ui(adb(serial, "shell", "cat", "/sdcard/wp_ui.xml"))


def find(nodes: list[Node], *, text: str = "", desc_prefix: str = "") -> Optional[Node]:
    for n in nodes:
        if text and n.text == text:
            return n
        if desc_prefix and n.desc.startswith(desc_prefix):
            return n
    return None


_VIEW_RE = re.compile(r"^(\s*)([\w.$]+)\{[0-9a-f]+ (\S{9}) \S{8} (-?\d+),(-?\d+)-(-?\d+),(-?\d+)(?: #[0-9a-f]+ ([^\s}]+))?")


def parse_views(text: str) -> list[Node]:
    """Visible views of the resumed activity in `dumpsys activity top`, with screen bounds (the dump
    gives each frame relative to its parent). desc holds the class's short name, rid the id.
    No text, but it takes a quarter of a second where a uiautomator dump waits for the screen to
    sit still, which a page with live content may never do."""
    sections = re.split(r"\n(?=  ACTIVITY )", text)
    sec = next((x for x in sections if "mResumed=true" in x), sections[-1])
    i = sec.find("View Hierarchy:")
    if i < 0:
        return []
    out: list[Node] = []
    stack: list[tuple[int, int, int, bool]] = []
    for line in sec[i:].splitlines()[1:]:
        m = _VIEW_RE.match(line)
        if not m:
            continue
        indent = len(m.group(1))
        while stack and stack[-1][0] >= indent:
            stack.pop()
        px, py, pvis = stack[-1][1:] if stack else (0, 0, True)
        l, t, r, b = (int(m.group(k)) for k in range(4, 8))
        vis = pvis and m.group(3)[0] == "V"
        ax, ay = px + l, py + t
        stack.append((indent, ax, ay, vis))
        if vis:
            out.append(Node("", m.group(2).rsplit(".", 1)[-1], m.group(8) or "", False, ax, ay, ax + r - l, ay + b - t))
    return out


def activity_views(serial: str) -> list[Node]:
    return parse_views(adb(serial, "shell", "dumpsys", "activity", "top"))


def screen_size(serial: str) -> tuple[int, int]:
    out = adb(serial, "shell", "wm", "size")
    m = re.findall(r"(\d+)x(\d+)", out)
    if not m:
        return 1080, 1920
    w, h = m[-1]  # an "Override size" line comes last and wins
    return int(w), int(h)


# --------------------------------------------------------------------------- host pointer position


_CURSOR_RE = re.compile(r"xCursorPosition=(-?[\d.]+), yCursorPosition=(-?[\d.]+)")
_POSITION_RES = [
    re.compile(r"Position:\s*x=(-?[\d.]+),?\s*y=(-?[\d.]+)"),
    re.compile(r"Position:\s*\(?\s*(-?[\d.]+)\s*,\s*(-?[\d.]+)\s*\)?"),
    re.compile(r"cursorPosition=\(?\s*(-?[\d.]+)\s*,\s*(-?[\d.]+)\s*\)?"),
]


def _last_cursor(text: str) -> Optional[tuple[float, float]]:
    hits = [(float(a), float(b)) for a, b in _CURSOR_RE.findall(text)]
    hits = [h for h in hits if not (math.isnan(h[0]) or math.isnan(h[1]))]
    return hits[-1] if hits else None


def parse_pointer(dumpsys: str) -> Optional[tuple[float, float]]:
    """Mouse pointer position from `dumpsys input`, or None when this build does not print it.

    Prefers the pointer controller's own position line (older builds print one); otherwise the
    newest event of the dispatcher's RecentQueue. Connection wait queues further down can hold
    older events, so they are only a last resort."""
    for section_start in ("PointerController", "MousePointerController", "PointerChoreographer"):
        i = dumpsys.find(section_start)
        if i < 0:
            continue
        chunk = dumpsys[i:i + 4000]
        for rx in _POSITION_RES:
            m = rx.search(chunk)
            if m:
                x, y = float(m.group(1)), float(m.group(2))
                if not (math.isnan(x) or math.isnan(y)):
                    return x, y
    i = dumpsys.find("RecentQueue:")
    if i >= 0:
        block = []
        for line in dumpsys[i:].splitlines()[1:]:
            if not line.strip().startswith(("MotionEvent", "KeyEvent", "FocusEvent", "PointerCaptureChanged",
                                            "DragEvent", "TouchModeEvent", "DeviceReset", "ConfigurationChanged",
                                            "SensorEvent")):
                break
            block.append(line)
        hit = _last_cursor("\n".join(block))
        if hit:
            return hit
    return _last_cursor(dumpsys)


def host_pointer(serial: str) -> Optional[tuple[float, float]]:
    return parse_pointer(adb(serial, "shell", "dumpsys", "input"))


# --------------------------------------------------------------------------- emulator console


class EmulatorConsole:
    def __init__(self, port: int) -> None:
        tok = open(os.path.expanduser("~/.emulator_console_auth_token")).read().strip()
        self.sock = socket.create_connection(("127.0.0.1", port), timeout=5)
        self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        time.sleep(0.08)
        self._drain()
        self.sock.sendall(f"auth {tok}\n".encode())
        time.sleep(0.05)
        self._drain()

    def _drain(self) -> None:
        self.sock.setblocking(False)
        try:
            while self.sock.recv(16384):
                pass
        except BlockingIOError:
            pass
        finally:
            self.sock.setblocking(True)

    def set_imu(self, ax: float, ay: float, az: float, gx: float, gy: float, gz: float) -> None:
        self.sock.sendall((f"sensor set acceleration {ax:.5f}:{ay:.5f}:{az:.5f}\n"
                           f"sensor set gyroscope {gx:.5f}:{gy:.5f}:{gz:.5f}\n").encode())
        self._drain()


def console_port(serial: str) -> int:
    return int(serial.rsplit("-", 1)[1])


def envelope(t: float, total: float, ramp: float = RAMP_S) -> float:
    """1 at full speed, with raised-cosine ramps at both ends; each ramp costs ramp/2 of travel."""
    r = min(ramp, total / 2.0)
    if r <= 0.0 or t <= 0.0 or t >= total:
        return 0.0
    if t < r:
        return 0.5 - 0.5 * math.cos(math.pi * t / r)
    if t > total - r:
        return 0.5 - 0.5 * math.cos(math.pi * (total - t) / r)
    return 1.0


# --------------------------------------------------------------------------- timeline


class Timeline:
    def __init__(self, out_dir: str, scene: str) -> None:
        self.path = os.path.join(out_dir, "timeline.json")
        self.t0 = time.time()
        self.data: dict = {"scene": scene, "t0_unix": self.t0, "marks": {}, "notes": [], "moves": []}

    def restart(self) -> None:
        """Make now t0: the pre-roll before it is cut from the video."""
        self.t0 = time.time()
        self.data["t0_unix"] = self.t0
        self.data["moves"] = []

    def mark(self, name: str) -> None:
        dt = round(time.time() - self.t0, 3)
        self.data["marks"][name] = dt
        print(f"[{dt:7.3f}s] {name}", flush=True)

    def note(self, text: str) -> None:
        self.data["notes"].append(text)
        print(f"note: {text}", flush=True)

    def save(self) -> None:
        with open(self.path, "w") as fp:
            json.dump(self.data, fp, indent=2)


# --------------------------------------------------------------------------- pointer driving

Box = tuple[float, float, float, float]
# stroke(cx, cy, seconds, level) -> (cx, cy, seconds) actually run: (cx, cy) is a unit direction on
# screen, seconds the time at full speed (ramps come on top).
Stroke = Callable[[float, float, float, str], tuple[float, float, float]]


def inside(p: tuple[float, float], box: Box) -> bool:
    return box[0] <= p[0] <= box[2] and box[1] <= p[1] <= box[3]


class Driver:
    """Moves the host pointer to screen targets, closed-loop on the position dumpsys shows."""

    def __init__(self, tl: Timeline, stroke: Stroke, rates: dict[str, tuple[float, float]], *,
                 size: tuple[int, int], pos: Callable[[], Optional[tuple[float, float]]],
                 settle: tuple[float, float], slow_below: float = 220.0, sleep: Callable[[float], None] = time.sleep) -> None:
        self.tl = tl
        self.stroke = stroke
        self.rate = {k: list(v) for k, v in rates.items()}
        self.bounds = {k: [(v[0] / 3.0, v[0] * 3.0), (v[1] / 3.0, v[1] * 3.0)] for k, v in rates.items()}
        self.size = size
        self.pos = pos
        self.settle = settle
        self.slow_below = slow_below
        self.sleep = sleep
        self.closed_loop: Optional[bool] = None
        self.last: Optional[tuple[float, float]] = None

    def _at_edge(self, q: tuple[float, float]) -> bool:
        w, h = self.size
        return q[0] <= 1.5 or q[1] <= 1.5 or q[0] >= w - 2.5 or q[1] >= h - 2.5

    def go(self, tx: float, ty: float, *, box: Optional[Box] = None, tol: float = 30.0, tries: int = 5,
           short: float = 0.9, max_fast: float = 0.9, max_slow: float = 1.2, settle_scale: float = 1.0) -> bool:
        """Fast stroke aimed `short` of the target, then slow strokes until the pointer is inside
        `box` (or within `tol` of the target). Returns whether it got there. A glide that does not
        need to land anywhere exact can wait less for the pointer to settle (`settle_scale`)."""
        p = self.pos()
        if p is None:
            # A mouse that has not moved since it connected leaves no event to read: move it a bit.
            self.stroke(1.0, 0.0, 0.15, "slow")
            self.sleep(self.settle[0])
            p = self.pos()
        for _ in range(tries):
            if p is None:
                if self.closed_loop is None:
                    self.tl.note("pointer position not readable from dumpsys input")
                self.closed_loop = False
                return False
            self.closed_loop = True
            ex, ey = tx - p[0], ty - p[1]
            if (box is not None and inside(p, box)) or math.hypot(ex, ey) <= tol:
                self.last = p
                return True
            dist = math.hypot(ex, ey)
            level = "fast" if dist > self.slow_below else "slow"
            k = short if level == "fast" else 1.0
            rx, ry = self.rate[level]
            ax, ay = k * ex / rx, k * ey / ry  # seconds at full speed along each axis
            secs = math.hypot(ax, ay)
            cx, cy = ax / secs, ay / secs
            secs = min(secs, max_fast if level == "fast" else max_slow)
            cx, cy, secs = self.stroke(cx, cy, secs, level)
            self.sleep(settle_scale * (self.settle[0] + (self.settle[1] - self.settle[0]) * abs(cy)))
            q = self.pos()
            self.tl.data["moves"].append({
                "t": round(time.time() - self.tl.t0, 2), "to": [round(tx), round(ty)], "from": [round(p[0]), round(p[1])],
                "level": level, "dir": [round(cx, 3), round(cy, 3)], "s": round(secs, 3),
                "at": None if q is None else [round(q[0]), round(q[1])]})
            if q is not None and not self._at_edge(q) and secs > 0.05:
                for axis, c in ((0, cx), (1, cy)):
                    if abs(c) < 0.4:
                        continue
                    seen = (q[axis] - p[axis]) / (c * secs)
                    if seen > 0:
                        lo, hi = self.bounds[level][axis]
                        self.rate[level][axis] = min(hi, max(lo, 0.5 * self.rate[level][axis] + 0.5 * seen))
            p = q
        self.last = p
        return p is not None and ((box is not None and inside(p, box)) or math.hypot(tx - p[0], ty - p[1]) <= tol)


class WatchMotion:
    """Rigid-body wrist rotation on the watch emulator. AIR mode turns rotation speed into pointer
    motion: turning right (heading down) moves right, tilting down (elevation down) moves down."""

    def __init__(self, serial: str, tl: Timeline) -> None:
        self.emu = EmulatorConsole(console_port(serial))
        self.tl = tl
        self.v = 0.0  # elevation, radians

    def _send(self, ov: float = 0.0, oh: float = 0.0) -> None:
        v = self.v
        self.emu.set_imu(0.0, G * math.sin(v), G * math.cos(v), ov, oh * math.sin(v), oh * math.cos(v))

    def hold(self, seconds: float) -> None:
        end = time.time() + seconds
        while time.time() < end:
            self._send()
            time.sleep(TICK)

    def stroke(self, cx: float, cy: float, seconds: float, level: str) -> tuple[float, float, float]:
        w = math.radians(AIR_DEG_S[level])
        dv = -cy * w * seconds
        dv_ok = min(ELEVATION_LIMIT - self.v, max(-ELEVATION_LIMIT - self.v, dv))
        if abs(dv) > 1e-9 and dv_ok != dv:
            cy *= max(0.0, dv_ok / dv)
            self.tl.note(f"elevation limit: vertical part of a stroke cut to {cy:+.2f}")
        total = seconds + RAMP_S
        start = last = time.time()
        while True:
            now = time.time()
            t = now - start
            if t >= total:
                break
            e = envelope(t, total)
            oh, ov = -cx * w * e, -cy * w * e
            self.v += ov * (now - last)
            last = now
            self._send(ov, oh)
            time.sleep(TICK)
        self.hold(0.05)
        return cx, cy, seconds


class PhoneSwipes:
    """Finger strokes on the phone app's touchpad, one `input swipe` each, at a fixed speed."""

    def __init__(self, serial: str, pad: Node) -> None:
        self.serial = serial
        self.pad = pad

    def stroke(self, cx: float, cy: float, seconds: float, level: str) -> tuple[float, float, float]:
        speed = FINGER_PX_S[level]
        # Long enough that the app cannot take it for a tap.
        length = max(speed * max(seconds, 0.3), 90.0)
        mx = (self.pad.x2 - self.pad.x1) * 0.08
        my = (self.pad.y2 - self.pad.y1) * 0.08
        x_lo, x_hi, y_lo, y_hi = self.pad.x1 + mx, self.pad.x2 - mx, self.pad.y1 + my, self.pad.y2 - my
        room = min((x_hi - x_lo) / abs(cx) if abs(cx) > 1e-6 else 1e9,
                   (y_hi - y_lo) / abs(cy) if abs(cy) > 1e-6 else 1e9)
        length = min(length, room)
        px, py = self.pad.center
        x1 = min(x_hi, max(x_lo, px - cx * length / 2))
        y1 = min(y_hi, max(y_lo, py - cy * length / 2))
        x2 = min(x_hi, max(x_lo, x1 + cx * length))
        y2 = min(y_hi, max(y_lo, y1 + cy * length))
        x1, y1 = x2 - cx * length, y2 - cy * length
        ms = max(300, int(length / speed * 1000))
        adb(self.serial, "shell", "input", "swipe", f"{x1:.0f}", f"{y1:.0f}", f"{x2:.0f}", f"{y2:.0f}", str(ms))
        return cx, cy, ms / 1000.0


# --------------------------------------------------------------------------- scenes


def home_rows(host: str, h: int) -> dict[str, Node]:
    """Rows of the Settings homepage on screen, by title (one uiautomator dump)."""
    return {n.text: n for n in ui_nodes(host) if n.text in HOMEPAGE and n.y1 > h * 0.08 and n.y2 < h * 0.95}


def pick_row(rows: dict[str, Node], prefs: list[str], band: tuple[float, float]) -> Optional[Node]:
    return next((rows[k] for k in prefs if k in rows and band[0] <= rows[k].center[1] <= band[1]), None)


def settle_row(rows: dict[str, Node], prefs: list[str], band: tuple[float, float], again: Callable[[], dict[str, Node]],
               step: Callable[[int], None], pause: Callable[[float], None], tries: int = 2) -> Optional[Node]:
    """A preferred row in `band` (y of its centre), scrolling a step at a time towards prefs[0] if
    none is. step(+1) scrolls down."""
    for _ in range(tries + 1):
        n = pick_row(rows, prefs, band)
        if n is not None:
            return n
        want = rows.get(prefs[0])
        if want is not None:
            direction = +1 if want.center[1] > band[1] else -1
        elif rows and max(HOMEPAGE.index(k) for k in rows) < HOMEPAGE.index(prefs[0]):
            direction = +1
        else:
            direction = -1
        step(direction)
        pause(0.35)
        rows = again()
    return None


def locate(pick: Callable[[], Optional[Node]], meanwhile: Callable[[], object]) -> Optional[Node]:
    """Runs pick() (a uiautomator dump, about 2 s) while meanwhile() heads the pointer to where the
    target usually is, so the lookup does not leave the pointer standing still on camera. Keep
    meanwhile() to one stroke: the dump waits for the screen to sit still for a second, and a
    moving pointer (hover highlights) keeps it waiting."""
    found: dict = {}
    th = threading.Thread(target=lambda: found.setdefault("n", pick()), daemon=True)
    th.start()
    meanwhile()
    th.join()
    return found.get("n")


def scene_a(args: argparse.Namespace) -> int:
    os.makedirs(args.out, exist_ok=True)
    tl = Timeline(args.out, "a")
    watch, host = args.watch, args.host
    pad = find(ui_nodes(watch), desc_prefix="Click pad")
    ww, wh = screen_size(watch)
    tap_xy = pad.center if pad else (ww / 2.0, wh * 0.42)
    if not pad:
        tl.note("watch click pad not found by content-desc; tapping the upper middle of the screen")
    w, h = screen_size(host)
    wm = WatchMotion(watch, tl)
    drv = Driver(tl, wm.stroke, AIR_RATES, size=(w, h), pos=lambda: host_pointer(host), settle=(0.28, 0.65))

    def click() -> None:
        adb(watch, "shell", "input", "tap", f"{tap_xy[0]:.0f}", f"{tap_xy[1]:.0f}")

    def crown(direction: int) -> None:  # +1 scrolls the tablet down by one or two wheel ticks
        adb(watch, "shell", "input", "rotaryencoder", "scroll", "--axis", f"SCROLL,{-direction * CROWN_STEP:.2f}")

    def turn(steps: int) -> None:
        for _ in range(steps):
            crown(+1)
            wm.hold(0.1)
        wm.hold(0.3)

    def switch() -> Optional[Node]:  # the topmost switch on the page is Dark theme's
        vs = [v for v in activity_views(host) if v.rid.endswith("switchWidget") and v.y1 > h * 0.08 and v.y2 < h * 0.95]
        return min(vs, key=lambda v: v.y1) if vs else None

    # Pre-roll, cut from the video: level the wrist, park the pointer.
    wm.hold(1.2)
    drv.go(w * 0.56, h * 0.42, tol=220, tries=5)
    wm.hold(0.4)
    tl.restart()
    tl.mark("t0_settled")
    wm.hold(0.4)

    tl.mark("glide")
    drv.go(w * 0.76, h * 0.30, tol=260, tries=1, settle_scale=0.4)
    drv.go(w * 0.40, h * 0.56, tol=260, tries=1, settle_scale=0.4)

    tl.mark("scroll")
    turn(3)
    tl.mark("aim_row")
    # Low enough that after the click the pointer is over the page's list, not its collapsing
    # title: the wheel scrolls whatever is under the pointer.
    band = (h * 0.42, h * 0.90)
    rows = locate(lambda: home_rows(host, h), lambda: drv.go(w * 0.174, h * 0.60, tol=110, tries=1))
    target = settle_row(rows or {}, SCENE_A_ROWS, band, lambda: home_rows(host, h), crown, wm.hold)
    ok = target is not None
    if ok:
        ok = drv.go(*target.center, box=target.box(40, 30))
        wm.hold(0.2)
        if ok:
            tl.mark("click_row")
            click()
            wm.hold(1.1)
        else:
            tl.note("pointer did not reach the row: no click")
    else:
        tl.note(f"row {SCENE_A_ROWS[0]!r} not found on the tablet")
    if ok:
        if drv.last is not None and drv.last[1] < h * 0.42:
            drv.go(drv.last[0], h * 0.6, tol=160, tries=2)
        tl.mark("scroll_page")
        turn(4)
        tl.mark("aim_switch")
        sw = switch()
        for _ in range(2):
            if sw is not None and h * 0.22 <= sw.center[1] <= h * 0.88:
                break
            crown(+1 if sw is None or sw.center[1] > h * 0.88 else -1)
            wm.hold(0.35)
            sw = switch()
        if sw is not None:
            if drv.go(*sw.center, box=sw.box(-22, -22)):
                wm.hold(0.2)
                tl.mark("click_switch")
                click()
                wm.hold(1.3)
            else:
                tl.note("pointer did not reach the Dark theme switch: no click")
        else:
            tl.note("Dark theme switch not found")

    tl.mark("outro_glide")
    drv.go(w * 0.55, h * 0.48, tol=260, tries=1, settle_scale=0.4)
    wm.hold(0.5)
    tl.mark("end")
    tl.data["closed_loop"] = drv.closed_loop
    tl.data["rates"] = drv.rate
    tl.data["elevation_deg"] = round(math.degrees(wm.v), 1)
    tl.save()
    return 0


def scene_b(args: argparse.Namespace) -> int:
    os.makedirs(args.out, exist_ok=True)
    tl = Timeline(args.out, "b")
    phone, host = args.phone, args.host
    nodes = ui_nodes(phone)
    pad = find(nodes, desc_prefix="Touchpad") or find(nodes, desc_prefix="Click pad")
    strip = find(nodes, desc_prefix="Scroll strip")
    if pad is None:
        print("phone pad not found (content-desc 'Touchpad…'); is the app in TOUCH mode and in front?", file=sys.stderr)
        return 2
    tl.data["phone_pad"] = pad.desc
    w, h = screen_size(host)
    fingers = PhoneSwipes(phone, pad)
    drv = Driver(tl, fingers.stroke, PHONE_RATES, size=(w, h), pos=lambda: host_pointer(host), settle=(0.22, 0.22),
                 slow_below=200)
    px, py = pad.center

    def click() -> None:
        adb(phone, "shell", "input", "tap", f"{px:.0f}", f"{py:.0f}")

    def strip_step(direction: int, share: float = STRIP_NUDGE) -> None:  # +1: finger up, the tablet scrolls down
        sx, sy = strip.center
        span = (strip.y2 - strip.y1) * share
        adb(phone, "shell", "input", "swipe", f"{sx:.0f}", f"{sy + direction * span:.0f}",
            f"{sx:.0f}", f"{sy - direction * span:.0f}", "400")

    def back() -> Optional[Node]:  # the toolbar's up button, top left
        vs = [v for v in activity_views(host) if v.desc == "ImageButton" and v.x2 <= w * 0.15 and v.y2 <= h * 0.25]
        return vs[0] if vs else next((n for n in ui_nodes(host) if n.desc.startswith("Navigate up")), None)

    time.sleep(1.0)
    drv.go(w * 0.56, h * 0.42, tol=220, tries=5)
    time.sleep(0.4)
    tl.restart()
    tl.mark("t0_settled")
    time.sleep(0.4)

    tl.mark("glide")
    drv.go(w * 0.76, h * 0.30, tol=260, tries=1, settle_scale=0.4)
    drv.go(w * 0.40, h * 0.56, tol=260, tries=1, settle_scale=0.4)

    tl.mark("scroll")
    if strip is not None:
        for _ in range(STRIP_STEPS):
            strip_step(+1, STRIP_SPAN)
            time.sleep(0.1)
        time.sleep(0.3)
    else:
        tl.note("scroll strip not found by content-desc; scroll beat skipped")
    tl.mark("aim_row")
    band = (h * 0.30, h * 0.82)
    rows = locate(lambda: home_rows(host, h), lambda: drv.go(w * 0.174, h * 0.60, tol=110, tries=1))
    if strip is not None:
        target = settle_row(rows or {}, SCENE_B_ROWS, band, lambda: home_rows(host, h), strip_step, time.sleep, tries=3)
    else:
        target = pick_row(rows or {}, SCENE_B_ROWS, band)
    if target is not None:
        tl.data["row"] = target.text
    ok = target is not None
    if ok:
        ok = drv.go(*target.center, box=target.box(40, 30))
        time.sleep(0.2)
        if ok:
            tl.mark("click_row")
            click()
            time.sleep(1.2)
        else:
            tl.note("pointer did not reach the row: no click")
    else:
        tl.note(f"none of {SCENE_B_ROWS} sat in the band on the tablet")
    if ok:
        tl.mark("aim_back")
        arrow = back()
        if arrow is not None:
            if drv.go(*arrow.center, box=arrow.box(-24, -24)):
                time.sleep(0.2)
                tl.mark("click_back")
                click()
                time.sleep(1.1)
            else:
                tl.note("pointer did not reach the back arrow: no click")
        else:
            tl.note("no back arrow (content-desc 'Navigate up') on the tablet")

    tl.mark("outro_glide")
    drv.go(w * 0.55, h * 0.48, tol=260, tries=1, settle_scale=0.4)
    time.sleep(0.5)
    tl.mark("end")
    tl.data["closed_loop"] = drv.closed_loop
    tl.data["rates"] = drv.rate
    tl.save()
    return 0


# --------------------------------------------------------------------------- self test


def selftest() -> int:
    def event(x: float, y: float) -> str:
        return ("    MotionEvent(deviceId=12, eventTime=1, source=MOUSE, displayId=0, action=HOVER_MOVE, "
                f"xPrecision=1.0, yPrecision=1.0, xCursorPosition={x}, yCursorPosition={y}, "
                f"pointers=[0: ({x}, {y})]), policyFlags=0x62000000, age=10ms\n")

    recent = "  RecentQueue: length=2\n" + event(640.5, 400.0) + event(700.0, 420.25)
    assert parse_pointer(recent) == (700.0, 420.25), parse_pointer(recent)
    # A connection's wait queue further down holds an older event: the recent queue still wins.
    assert parse_pointer(recent + "  Connections:\n    WaitQueue: length=1\n" + event(5.0, 6.0)) == (700.0, 420.25)
    assert parse_pointer("PointerController:\n  Presentation: POINTER\n  Position: x=12.0, y=34.5\n") == (12.0, 34.5)
    assert parse_pointer("MousePointerController:\n    Position: (99.0, 7.0)\n") == (99.0, 7.0)
    assert parse_pointer("nothing here, xCursorPosition=nan, yCursorPosition=nan") is None
    ui = ('<hierarchy><node text="Display" content-desc="" resource-id="android:id/title" clickable="false" '
          'bounds="[10,20][110,60]"/><node text="" content-desc="Scroll strip: slide up" resource-id="" '
          'clickable="true" bounds="[900,300][1000,1500]"/></hierarchy>')
    nodes = parse_ui(ui)
    assert find(nodes, text="Display").center == (60.0, 40.0)
    assert find(nodes, desc_prefix="Scroll strip").center == (950.0, 900.0)
    assert find(nodes, text="Display").box(-5, 10) == (15, 10, 105, 70)
    top = ("  ACTIVITY a/.Old 1 pid=1\n      mResumed=false\n    View Hierarchy:\n"
           "      DecorView{1 V.E...... ........ 0,0-100,100}\n"
           "  ACTIVITY b/.New 2 pid=2\n      mResumed=true\n    View Hierarchy:\n"
           "      com.x.DecorView{1 V.E...... R....... 0,0-2560,1600}\n"
           "        android.widget.LinearLayout{2 V.E..V... ........ 0,240-2560,1528 #7f0a05c6 app:id/recycler_view}\n"
           "          android.widget.LinearLayout{3 G.E..V... ......I. 0,0-0,0 #7f0a0383 app:id/icon_frame}\n"
           "          android.widget.LinearLayout{4 V.E..V... ........ 2296,1014-2512,1248 #1020018 android:id/widget_frame}\n"
           "            com.google.MaterialSwitch{5 V.ED.VC.. ........ 60,45-216,189 #7f0a071c app:id/switchWidget}\n"
           "        android.widget.ImageButton{6 VFED.VC.. ........ 0,72-168,216}\n")
    views = parse_views(top)
    sw = next(v for v in views if v.rid == "app:id/switchWidget")
    assert (sw.desc, sw.x1, sw.y1, sw.x2, sw.y2) == ("MaterialSwitch", 2356, 1299, 2512, 1443), sw
    assert not any(v.rid == "app:id/icon_frame" for v in views)
    assert next(v for v in views if v.desc == "ImageButton").box() == (0, 72, 168, 216)
    def rowmap(**ys: int) -> dict[str, Node]:
        names = {"snd": "Sound & vibration", "modes": "Modes", "disp": "Display & touch", "storage": "Storage",
                 "battery": "Battery", "system": "System", "apps": "Apps"}
        return {names[k]: Node(names[k], "", "", False, 240, y, 600, y + 81) for k, y in ys.items()}

    band = (480.0, 1312.0)
    assert pick_row(rowmap(snd=420, modes=684), ["Sound & vibration", "Modes"], band).text == "Modes"
    steps: list[int] = []
    got = settle_row(rowmap(apps=1206), ["Battery"], band, lambda: rowmap(storage=900, battery=1134), steps.append,
                     lambda s: None)
    assert got is not None and got.text == "Battery" and steps == [+1], (got, steps)
    steps.clear()
    assert settle_row({}, ["Battery"], band, lambda: rowmap(battery=700), steps.append, lambda s: None).text == "Battery"
    assert steps == [-1], steps  # nothing known on screen: past the end, go back up
    assert envelope(0.0, 1.0) == 0.0 and envelope(0.5, 1.0) == 1.0 and abs(envelope(0.03, 1.0) - 0.5) < 1e-9

    # Driver against a noisy simulated pointer whose true speeds differ from the guesses.
    rng = random.Random(7)
    state = {"p": (100.0, 1500.0)}
    true_rate = {"fast": (3100.0, 300.0), "slow": (520.0, 150.0)}

    def fake_stroke(cx: float, cy: float, secs: float, level: str) -> tuple[float, float, float]:
        x, y = state["p"]
        n = rng.uniform(0.6, 1.5)
        x += cx * secs * true_rate[level][0] * n
        y += cy * secs * true_rate[level][1] * n
        state["p"] = (min(2559.0, max(0.0, x)), min(1599.0, max(0.0, y)))
        return cx, cy, secs

    tl = Timeline("/tmp", "t")
    drv = Driver(tl, fake_stroke, AIR_RATES, size=(2560, 1600), pos=lambda: state["p"], settle=(0.0, 0.0),
                 sleep=lambda s: None)
    for target, box in (((2434.0, 927.0), (2378.0, 877.0, 2490.0, 977.0)), ((500.0, 950.0), (300.0, 920.0, 700.0, 1010.0)),
                        ((84.0, 144.0), (24.0, 96.0, 144.0, 192.0))):
        assert drv.go(*target, box=box, tries=8), (target, state["p"], drv.rate)
    print("selftest ok", {k: [round(v) for v in r] for k, r in drv.rate.items()})
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("scene-a")
    a.add_argument("--watch", required=True)
    a.add_argument("--host", required=True)
    a.add_argument("--out", required=True)
    b = sub.add_parser("scene-b")
    b.add_argument("--phone", required=True)
    b.add_argument("--host", required=True)
    b.add_argument("--out", required=True)
    sub.add_parser("selftest")
    args = ap.parse_args()
    if args.cmd == "scene-a":
        return scene_a(args)
    if args.cmd == "scene-b":
        return scene_b(args)
    return selftest()


if __name__ == "__main__":
    sys.exit(main())
