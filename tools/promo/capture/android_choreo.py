#!/usr/bin/env python3
"""
Choreography for the Android promo captures (driven by android-capture.sh).

Scene A: a Wear OS emulator in BT HID AIR mode moves an Android tablet emulator's mouse pointer
(the tablet is the HID host and runs no wear-pointer app): glide across the screen, click a row,
scroll the list with the watch's rotary input, click another row.

Scene B: the phone app in BT HID TOUCH mode does the same with finger swipes on its pad and the
scroll strip.

Watch motion goes through the emulator console (sensor set acceleration/gyroscope at 60 Hz with
minimum-jerk profiles, the same rigid-body model as choreograph.py). Phone motion is `adb shell input
swipe` on the pad. When `dumpsys input` on the tablet shows where the pointer is (the dispatcher's
recent MotionEvents carry xCursorPosition / yCursorPosition), targets are reached closed-loop;
otherwise the moves run open-loop and the timeline says so.

Every beat is logged to <out>/timeline.json with its time relative to t0 (Unix seconds in "t0_unix"),
so android-capture.sh can line the screen recordings up.

  android_choreo.py scene-a --watch emulator-5590 --host emulator-5594 --out DIR
  android_choreo.py scene-b --phone emulator-5592 --host emulator-5594 --out DIR
  android_choreo.py selftest
"""
from __future__ import annotations

import argparse
import json
import math
import os
import re
import socket
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from typing import Callable, Optional

SDK = os.environ.get("ANDROID_HOME") or os.path.expanduser("~/Library/Android/sdk")
ADB = os.path.join(SDK, "platform-tools", "adb")
TICK = 1.0 / 60.0
G = 9.81

# Rows of the stock Settings app, in the order we prefer to click them. The first two that are on
# screen are used. Override with WP_TARGETS="Display,Battery".
DEFAULT_TARGETS = [
    "Display", "Battery", "Sound & vibration", "Connected devices", "Notifications", "Network & internet",
    "Storage", "Apps", "Accessibility", "Wallpaper & style", "System",
]


# --------------------------------------------------------------------------- adb and UI


def adb(serial: str, *args: str, timeout: float = 30.0) -> str:
    out = subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, timeout=timeout)
    return out.stdout


def adb_bg(serial: str, *args: str) -> subprocess.Popen:
    return subprocess.Popen([ADB, "-s", serial, *args], stdin=subprocess.DEVNULL,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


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


def parse_pointer(dumpsys: str) -> Optional[tuple[float, float]]:
    """Mouse pointer position from `dumpsys input`, or None when this build does not print it.

    Prefers the pointer controller's own position line; otherwise the last dispatched mouse event
    in the dispatcher's recent queue (MotionEntry descriptions carry x/yCursorPosition)."""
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
    hits = [(float(a), float(b)) for a, b in _CURSOR_RE.findall(dumpsys)]
    hits = [h for h in hits if not (math.isnan(h[0]) or math.isnan(h[1]))]
    return hits[-1] if hits else None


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


def min_jerk(u: float) -> tuple[float, float]:
    if u <= 0.0:
        return 0.0, 0.0
    if u >= 1.0:
        return 1.0, 0.0
    return 10 * u**3 - 15 * u**4 + 6 * u**5, 30 * u**2 - 60 * u**3 + 30 * u**4


# --------------------------------------------------------------------------- timeline


class Timeline:
    def __init__(self, out_dir: str, scene: str) -> None:
        self.path = os.path.join(out_dir, "timeline.json")
        self.t0 = time.time()
        self.data: dict = {"scene": scene, "t0_unix": self.t0, "marks": {}, "notes": []}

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


class Driver:
    """Moves the host pointer to screen targets, closed-loop when the position can be read."""

    def __init__(self, host: str, tl: Timeline, move: Callable[[float, float, float], None],
                 px_per_unit: tuple[float, float], tolerance: float = 24.0) -> None:
        self.host = host
        self.tl = tl
        self.move = move  # move(ux, uy, seconds): controller units (radians or finger px)
        self.gain = list(px_per_unit)
        self.tol = tolerance
        self.closed_loop: Optional[bool] = None

    def pos(self) -> Optional[tuple[float, float]]:
        return host_pointer(self.host)

    def go(self, tx: float, ty: float, seconds: float = 1.1, tries: int = 4) -> None:
        for attempt in range(tries):
            p = self.pos()
            if p is None:
                if self.closed_loop is None:
                    self.tl.note("pointer position not readable from dumpsys input: open-loop moves")
                self.closed_loop = False
                return
            self.closed_loop = True
            ex, ey = tx - p[0], ty - p[1]
            if math.hypot(ex, ey) <= self.tol:
                return
            ux, uy = ex / self.gain[0], ey / self.gain[1]
            self.move(ux, uy, seconds if attempt == 0 else max(0.35, seconds * 0.45))
            q = self.pos()
            if q is not None:
                # Learn the effective gain (pointer acceleration makes it speed dependent).
                for k, (u, d) in enumerate(((ux, q[0] - p[0]), (uy, q[1] - p[1]))):
                    if abs(u) > 1e-6 and abs(d) > 8 and (d / u) > 0:
                        self.gain[k] = 0.5 * self.gain[k] + 0.5 * (d / u)


class WatchMotion:
    """Rigid-body wrist rotation on the watch emulator. AIR mode turns rotation speed into pointer
    motion, so a unit here is radians of heading (x) and elevation (y)."""

    def __init__(self, serial: str) -> None:
        self.emu = EmulatorConsole(console_port(serial))
        self.h = 0.0
        self.v = 0.0

    def hold(self, seconds: float) -> None:
        end = time.time() + seconds
        while time.time() < end:
            self.emu.set_imu(0.0, G * math.sin(self.v), G * math.cos(self.v), 0.0, 0.0, 0.0)
            time.sleep(TICK)

    def rotate(self, ux: float, uy: float, seconds: float) -> None:
        # Pointer right = turn right = heading decreases; pointer down = elevation decreases.
        dh, dv = -ux, -uy
        h0, v0 = self.h, self.v
        start = time.time()
        while True:
            u = (time.time() - start) / seconds
            if u >= 1.0:
                break
            s, ds = min_jerk(u)
            v = v0 + dv * s
            oh, ov = dh * ds / seconds, dv * ds / seconds
            self.emu.set_imu(0.0, G * math.sin(v), G * math.cos(v), ov, oh * math.sin(v), oh * math.cos(v))
            self.h, self.v = h0 + dh * s, v
            time.sleep(TICK)
        self.h, self.v = h0 + dh, v0 + dv
        self.hold(0.12)


class PhoneSwipes:
    """Finger swipes on the phone app's touchpad. A unit is one screen pixel of finger travel."""

    def __init__(self, serial: str, pad: Node) -> None:
        self.serial = serial
        self.pad = pad

    def swipe(self, ux: float, uy: float, seconds: float) -> None:
        cx, cy = self.pad.center
        half_w = (self.pad.x2 - self.pad.x1) * 0.42
        half_h = (self.pad.y2 - self.pad.y1) * 0.42
        # Long moves become several strokes (lift and reposition, like on a laptop touchpad).
        strokes = max(1, math.ceil(max(abs(ux) / (2 * half_w), abs(uy) / (2 * half_h))))
        sx, sy = ux / strokes, uy / strokes
        for _ in range(strokes):
            x1, y1 = cx - sx / 2, cy - sy / 2
            x2, y2 = cx + sx / 2, cy + sy / 2
            ms = int(max(180, seconds * 1000 / strokes))
            adb(self.serial, "shell", "input", "swipe", f"{x1:.0f}", f"{y1:.0f}", f"{x2:.0f}", f"{y2:.0f}", str(ms))
            time.sleep(0.12)


# --------------------------------------------------------------------------- scenes


def pick_targets(host: str, tl: Timeline) -> list[Node]:
    names = [s.strip() for s in os.environ.get("WP_TARGETS", "").split(",") if s.strip()] or DEFAULT_TARGETS
    nodes = ui_nodes(host)
    found = [n for name in names for n in nodes if n.text == name]
    if len(found) < 2:
        tl.note(f"only {len(found)} Settings rows found on the host; clicks fall back to screen spots")
    return found[:2]


def tablet_spots(host: str) -> list[tuple[float, float]]:
    w, h = screen_size(host)
    return [(w * 0.22, h * 0.30), (w * 0.72, h * 0.35), (w * 0.60, h * 0.72), (w * 0.25, h * 0.62)]


def scene_a(args: argparse.Namespace) -> int:
    os.makedirs(args.out, exist_ok=True)
    tl = Timeline(args.out, "a")
    watch = args.watch
    pad = find(ui_nodes(watch), desc_prefix="Click pad")
    ww, wh = screen_size(watch)
    tap_xy = pad.center if pad else (ww / 2.0, wh * 0.42)
    if not pad:
        tl.note("watch click pad not found by content-desc; tapping the upper middle of the screen")
    wm = WatchMotion(watch)
    drv = Driver(args.host, tl, wm.rotate, px_per_unit=(1400.0, 1400.0))
    spots = tablet_spots(args.host)
    targets = pick_targets(args.host, tl)

    wm.hold(1.5)  # settle a level wrist
    tl.mark("t0_settled")
    tl.mark("clapper_click")
    adb(watch, "shell", "input", "tap", f"{tap_xy[0]:.0f}", f"{tap_xy[1]:.0f}")  # visible on both screens
    wm.hold(0.8)

    tl.mark("glide")
    for x, y in spots[:3]:
        drv.go(x, y, seconds=1.0)
        wm.hold(0.25)

    for i, tgt in enumerate(targets or [None, None]):
        x, y = tgt.center if tgt else spots[i]
        tl.mark(f"aim_{i}")
        drv.go(x, y, seconds=1.1)
        wm.hold(0.35)
        tl.mark(f"click_{i}")
        adb(watch, "shell", "input", "tap", f"{tap_xy[0]:.0f}", f"{tap_xy[1]:.0f}")
        wm.hold(0.9)
        if i == 0:
            tl.mark("scroll")
            for step in (3, 3, 3, -2, -2):
                adb(watch, "shell", "input", "rotaryencoder", "scroll", "--axis", f"SCROLL,{step}")
                wm.hold(0.28)
            wm.hold(0.5)

    tl.mark("outro_glide")
    drv.go(*spots[3], seconds=1.2)
    wm.hold(0.8)
    tl.mark("end")
    tl.data["closed_loop"] = drv.closed_loop
    tl.data["gain_px_per_rad"] = drv.gain
    tl.save()
    return 0


def scene_b(args: argparse.Namespace) -> int:
    os.makedirs(args.out, exist_ok=True)
    tl = Timeline(args.out, "b")
    phone = args.phone
    nodes = ui_nodes(phone)
    pad = find(nodes, desc_prefix="Touchpad") or find(nodes, desc_prefix="Click pad")
    strip = find(nodes, desc_prefix="Scroll strip")
    if pad is None:
        print("phone pad not found (content-desc 'Touchpad…'); is the app in TOUCH mode and in front?", file=sys.stderr)
        return 2
    fingers = PhoneSwipes(phone, pad)
    drv = Driver(args.host, tl, fingers.swipe, px_per_unit=(3.0, 3.0))
    spots = tablet_spots(args.host)
    targets = pick_targets(args.host, tl)
    px, py = pad.center

    time.sleep(1.0)
    tl.mark("t0_settled")
    tl.mark("clapper_click")
    adb(phone, "shell", "input", "tap", f"{px:.0f}", f"{py:.0f}")
    time.sleep(0.8)

    tl.mark("glide")
    for x, y in spots[:2]:
        drv.go(x, y, seconds=0.9)
        time.sleep(0.2)

    for i, tgt in enumerate(targets or [None, None]):
        x, y = tgt.center if tgt else spots[i]
        tl.mark(f"aim_{i}")
        drv.go(x, y, seconds=0.9)
        time.sleep(0.3)
        tl.mark(f"click_{i}")
        adb(phone, "shell", "input", "tap", f"{px:.0f}", f"{py:.0f}")
        time.sleep(0.9)
        if i == 0 and strip is not None:
            tl.mark("scroll")
            sx, sy = strip.center
            span = (strip.y2 - strip.y1) * 0.35
            for direction in (1, 1, -1):
                adb(phone, "shell", "input", "swipe", f"{sx:.0f}", f"{sy + direction * span:.0f}",
                    f"{sx:.0f}", f"{sy - direction * span:.0f}", "450")
                time.sleep(0.35)
            time.sleep(0.5)
        elif i == 0:
            tl.note("scroll strip not found by content-desc; scroll beat skipped")

    tl.mark("outro_glide")
    drv.go(*spots[3], seconds=1.0)
    time.sleep(0.8)
    tl.mark("end")
    tl.data["closed_loop"] = drv.closed_loop
    tl.data["gain_px_per_finger_px"] = drv.gain
    tl.save()
    return 0


# --------------------------------------------------------------------------- self test


def selftest() -> int:
    recent = (
        "RecentQueue: length=3\n"
        "    MotionEvent(deviceId=12, eventTime=1, source=MOUSE, displayId=0, action=HOVER_MOVE, actionButton=0x00000000, "
        "flags=0x00000000, metaState=0x00000000, buttonState=0x00000000, classification=NONE, edgeFlags=0x00000000, "
        "xPrecision=1.0, yPrecision=1.0, xCursorPosition=640.5, yCursorPosition=400.0, pointers=[0: (640.5, 400.0)]), "
        "policyFlags=0x62000000, age=10ms\n"
        "    MotionEvent(deviceId=12, eventTime=2, source=MOUSE, displayId=0, action=HOVER_MOVE, actionButton=0x00000000, "
        "flags=0x00000000, metaState=0x00000000, buttonState=0x00000000, classification=NONE, edgeFlags=0x00000000, "
        "xPrecision=1.0, yPrecision=1.0, xCursorPosition=700.0, yCursorPosition=420.25, pointers=[0: (700.0, 420.25)]), "
        "policyFlags=0x62000000, age=4ms\n"
    )
    assert parse_pointer(recent) == (700.0, 420.25), parse_pointer(recent)
    assert parse_pointer("PointerController:\n  Presentation: POINTER\n  Position: x=12.0, y=34.5\n") == (12.0, 34.5)
    assert parse_pointer("MousePointerController:\n    Position: (99.0, 7.0)\n") == (99.0, 7.0)
    assert parse_pointer("nothing here, xCursorPosition=nan, yCursorPosition=nan") is None
    ui = ('<hierarchy><node text="Display" content-desc="" resource-id="android:id/title" clickable="false" '
          'bounds="[10,20][110,60]"/><node text="" content-desc="Scroll strip: slide up" resource-id="" '
          'clickable="true" bounds="[900,300][1000,1500]"/></hierarchy>')
    nodes = parse_ui(ui)
    assert find(nodes, text="Display").center == (60.0, 40.0)
    assert find(nodes, desc_prefix="Scroll strip").center == (950.0, 900.0)
    assert min_jerk(0.0) == (0.0, 0.0) and min_jerk(1.0) == (1.0, 0.0)
    s, _ = min_jerk(0.5)
    assert abs(s - 0.5) < 1e-9
    print("selftest ok")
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
