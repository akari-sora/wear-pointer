#!/bin/zsh
# android-capture.sh — screen recordings for the Android promo video (tools/promo, Android-* compositions).
#
#   tools/promo/capture/android-capture.sh <watch debug APK> <phone debug APK> [--scene a|b|all] [--out DIR]
#                                          [--create-avds] [--keep]
#
# Scene A: the Wear OS app in BT HID AIR mode is the mouse of an Android tablet emulator, which runs no
#          wear-pointer app (stock Settings): glide, click a row, scroll with the watch's rotary input, click.
# Scene B: the phone app in BT HID TOUCH mode does the same with its touchpad and scroll strip, then
#          screenshots of the phone app in LASER, AIR and TOUCH.
# Motion and clicks come from tools/promo/capture/android_choreo.py. Both screens of a scene are recorded at
# once; the host clock time at which each recorder started goes into manifest.json, and the choreography's
# beats into scene-*/timeline.json, so scripts/sync-android-assets.mjs can line the clips up.
#
# Dedicated AVDs (created with --create-avds when missing), so no other harness's emulators are touched:
#   WATCH_AVD=wp_media_round  (system-images;android-35-ext15;android-wear;arm64-v8a, wearos_large_round) :5590
#   PHONE_AVD=wp_media_phone  (system-images;android-36;google_apis;arm64-v8a, pixel_8)                  :5592
#   TABLET_AVD=wp_media_tablet (system-images;android-36;google_apis;arm64-v8a, pixel_tablet), HID host  :5594
# A port already held by a different AVD is refused. Emulators this script starts are stopped on exit
# unless --keep. Every adb call names its emulator with -s.
#
# Recorders (device = in-guest `adb shell screenrecord`, emulator = host-side `adb emu screenrecord` WebM;
# both show the mouse pointer on these images). Scene A: the tablet by the emulator at full size, the watch
# in-guest (TABLET_REC, CTRL_REC). Scene B: the tablet in-guest at 1280x800 and the phone by the emulator at
# 540x1200, 15 fps (TABLET_REC_B, CTRL_REC_B). With the tablet recorded host-side (at either size), or touch
# dots on, the same phone stroke moved the pointer 2-5x farther and unevenly; this setup kept strokes even.
# Output: $OUT (default tools/promo/capture/android-out/<date>-<time>), see manifest.json.
setopt no_nomatch pipefail
zmodload zsh/datetime

HERE=${0:A:h}
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}; A=$SDK/platform-tools/adb; E=$SDK/emulator/emulator
AVDM=$SDK/cmdline-tools/latest/bin/avdmanager
WATCH_AVD=${WATCH_AVD:-wp_media_round}; WATCH_PORT=${WATCH_PORT:-5590}
PHONE_AVD=${PHONE_AVD:-wp_media_phone}; PHONE_PORT=${PHONE_PORT:-5592}
TABLET_AVD=${TABLET_AVD:-wp_media_tablet}; TABLET_PORT=${TABLET_PORT:-5594}
TABLET_REC=${TABLET_REC:-emulator}; CTRL_REC=${CTRL_REC:-device}
TABLET_REC_B=${TABLET_REC_B:-device}; CTRL_REC_B=${CTRL_REC_B:-emulator}
REC_LIMIT=${REC_LIMIT:-90}
PKG=dev.wearpointer
WATCH_ACT=$PKG/.MainActivity
PHONE_ACT=$PKG/dev.wearpointer.phone.MainActivity

WATCH_APK=; PHONE_APK=; SCENE=all; KEEP=0; CREATE=0
OUT=$HERE/android-out/$(strftime %Y%m%d-%H%M%S $EPOCHSECONDS)
while (( $# )); do
  case $1 in
    --scene) SCENE=$2; shift ;;
    --out) OUT=$2; shift ;;
    --keep) KEEP=1 ;;
    --create-avds) CREATE=1 ;;
    *) if [[ -z $WATCH_APK ]]; then WATCH_APK=$1; else PHONE_APK=$1; fi ;;
  esac
  shift
done
[[ -f $WATCH_APK && -f $PHONE_APK ]] || { print -r -- "usage: $0 <watch debug APK> <phone debug APK> [--scene a|b|all] [--out DIR] [--create-avds] [--keep]"; exit 2; }
[[ $SCENE == (a|b|all) ]] || { print -r -- "--scene must be a, b or all"; exit 2; }
OUT=${OUT:A}
mkdir -p $OUT/scene-a $OUT/scene-b $OUT/shots
exec > >(tee -a $OUT/capture.log) 2>&1

log() { print -r -- "[$(strftime %H:%M:%S $EPOCHSECONDS)] $*"; }
now() { print -r -- $EPOCHREALTIME; }
w() { $A -s emulator-$WATCH_PORT "$@"; }
p() { $A -s emulator-$PHONE_PORT "$@"; }
t() { $A -s emulator-$TABLET_PORT "$@"; }

# ------------------------------------------------------------------ emulators

STARTED=()
cleanup() {
  local s
  for s in emulator-$WATCH_PORT emulator-$PHONE_PORT emulator-$TABLET_PORT; do
    $A -s $s emu screenrecord stop >/dev/null 2>&1
  done
  [[ $KEEP == 1 ]] && return
  local port
  for port in $STARTED; do kill "$(cat $OUT/emu$port.pid)" 2>/dev/null && log "stopped emulator-$port"; done
}
trap cleanup EXIT

ensure_avd() {  # name image device
  if $E -list-avds 2>/dev/null | grep -qx "$1"; then return 0; fi
  if [[ $CREATE == 0 ]]; then log "AVD $1 is missing (rerun with --create-avds)"; return 1; fi
  log "creating AVD $1 ($2, $3)"
  print -r -- no | $AVDM create avd -n "$1" -k "$2" -d "$3" >/dev/null || { log "avdmanager failed for $1"; return 1; }
}

start_emu() {  # avd port
  local avd=$1 port=$2 running
  if $A devices | grep -q "^emulator-${port}[[:space:]]"; then
    running=$($A -s emulator-$port emu avd name 2>/dev/null | head -1 | tr -d '\r')
    [[ $running == $avd ]] || { log "emulator-$port runs AVD '$running', not '$avd': refusing it"; return 1; }
    log "emulator-$port already running $avd"; return 0
  fi
  nohup $E -avd $avd -port $port -no-snapshot -no-audio -no-boot-anim > $OUT/emu$port.log 2>&1 < /dev/null &
  print -r -- $! > $OUT/emu$port.pid
  STARTED+=($port)
  log "started $avd on $port (pid $(cat $OUT/emu$port.pid))"
}

wait_boot() {  # port
  local i b
  for i in {1..120}; do
    b=$($A -s emulator-$1 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    [[ $b == 1 ]] && { $A -s emulator-$1 shell input keyevent KEYCODE_WAKEUP; $A -s emulator-$1 shell wm dismiss-keyguard 2>/dev/null; return 0; }
    sleep 2
  done
  log "emulator-$1 did not boot"; return 1
}

demo_mode() {  # serial: a clean status bar (fixed clock, full battery and signal, no notification icons)
  local s=$1
  $A -s $s shell settings put global sysui_demo_allowed 1
  for args in "enter" "clock -e hhmm 1200" "battery -e level 100 -e plugged false" \
              "network -e wifi show -e level 4 -e fully true" "network -e mobile hide" "notifications -e visible false"; do
    $A -s $s shell am broadcast -a com.android.systemui.demo -e command ${=args} >/dev/null 2>&1
  done
}

# ------------------------------------------------------------------ UI helpers

node_center() {  # serial attr value [last] -> "x y" of the first (or last) node whose attr equals value (value* = prefix)
  $A -s $1 shell uiautomator dump /sdcard/wp_ui.xml >/dev/null 2>&1
  $A -s $1 shell cat /sdcard/wp_ui.xml 2>/dev/null | python3 -I -c '
import sys, re, xml.etree.ElementTree as ET
attr, val, last = sys.argv[1], sys.argv[2], sys.argv[3] == "last"
try:
    root = ET.fromstring(sys.stdin.read())
except Exception:
    sys.exit(0)
hits = []
for n in root.iter("node"):
    v = n.get(attr) or ""
    if v == val or (val.endswith("*") and v.startswith(val[:-1])):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        hits.append(((x1 + x2) // 2, (y1 + y2) // 2))
if hits:
    print(*(hits[-1] if last else hits[0]))
' "$2" "$3" "${4:-first}"
}

tap_by() {  # serial attr value [tries] [last]
  local s=$1 attr=$2 val=$3 tries=${4:-15} which=${5:-first} i b
  for i in $(seq 1 $tries); do
    b=$(node_center $s $attr "$val" $which)
    if [[ -n $b ]]; then $A -s $s shell input tap ${=b}; log "tap $s $attr=$val at $b"; return 0; fi
    sleep 1
  done
  log "not found on $s: $attr=$val"; return 1
}

wait_log() {  # serial pattern timeout_s
  local i
  for i in $(seq 0 $3); do
    $A -s $1 logcat -d -s wear-pointer:V 2>/dev/null | grep -qE "$2" && return 0
    sleep 1
  done
  return 1
}

install_apk() {  # serial apk
  local out
  out=$($A -s $1 install -r -g "$2" 2>&1 | tr -d '\r' | tail -1)
  log "install $2 on $1: $out"
  [[ $out == Success* ]]
}

set_prefs() {  # serial key=value ...; keeps the other keys (a remembered host, for example)
  local s=$1; shift
  local cur new
  cur=$($A -s $s shell "run-as $PKG cat shared_prefs/wear-pointer.xml" 2>/dev/null)
  new=$(print -r -- "$cur" | python3 -I -c '
import sys, xml.etree.ElementTree as ET
raw = sys.stdin.read().strip()
try:
    root = ET.fromstring(raw) if raw.startswith("<") else ET.Element("map")
except Exception:
    root = ET.Element("map")
for kv in sys.argv[1:]:
    k, v = kv.split("=", 1)
    for n in [n for n in root if n.get("name") == k]:
        root.remove(n)
    e = ET.SubElement(root, "string", name=k); e.text = v
print("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\" ?>")
print(ET.tostring(root, encoding="unicode"))
' "$@")
  print -r -- "$new" | $A -s $s shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/wear-pointer.xml'"
}

bt_name() { $A -s $1 shell settings get secure bluetooth_name 2>/dev/null | tr -d '\r'; }
host_has_mouse() { t shell dumpsys input 2>/dev/null | grep -A4 -F "$1" | grep -qiE 'MOUSE|CURSOR'; }

# Pair <device> with the tablet. kind: watch (dialog buttons are content-desc OK) or phone (text Allow / Pair).
pair_with_tablet() {  # serial name kind
  local s=$1 name=$2 kind=$3
  log "pairing $name ($kind) with the tablet"
  $A -s $s shell am start -a android.bluetooth.adapter.action.REQUEST_DISCOVERABLE \
    --ei android.bluetooth.adapter.extra.DISCOVERABLE_DURATION 300 >/dev/null
  if [[ $kind == watch ]]; then tap_by $s content-desc OK 10 || return 1; else tap_by $s text Allow 10 || return 1; fi
  t shell am start -a android.settings.BLUETOOTH_PAIRING_SETTINGS >/dev/null
  sleep 6  # discovery; a device that shares the tablet's own name is listed below it, hence "last"
  tap_by emulator-$TABLET_PORT text "$name" 30 last || return 1
  tap_by emulator-$TABLET_PORT text Pair 15 || return 1
  if [[ $kind == watch ]]; then tap_by $s content-desc OK 15 || return 1; else tap_by $s text Pair 15 || return 1; fi
  t shell input keyevent KEYCODE_HOME
}

link_to_tablet() {  # serial name kind
  local s=$1 name=$2 kind=$3 i
  sleep 4
  host_has_mouse "$name" && return 0
  if t shell dumpsys bluetooth_manager 2>/dev/null | grep -A10 "Bonded devices" | grep -qF "$name"; then
    log "tablet has a bond with $name: connecting from its Bluetooth settings"
    t shell am start -a android.settings.BLUETOOTH_SETTINGS >/dev/null; sleep 3
    tap_by emulator-$TABLET_PORT text "$name" 10 last
    t shell input keyevent KEYCODE_HOME
    for i in {1..10}; do host_has_mouse "$name" && return 0; sleep 1; done
    log "bond reuse failed: pairing again"
  fi
  pair_with_tablet $s "$name" $kind || return 1
  for i in {1..20}; do host_has_mouse "$name" && return 0; sleep 1; done
  return 1
}

fresh_settings_on_tablet() {
  t shell cmd uimode night no >/dev/null  # scene A ends on the Dark theme switch
  t shell am start -S -W -a android.settings.SETTINGS >/dev/null
  sleep 2
}

# ------------------------------------------------------------------ recorders

typeset -A REC_START REC_METHOD REC_FILE REC_PID
start_rec() {  # key serial method [WxH] [fps, emulator method only]
  local key=$1 s=$2 m=$3 size=$4 fps=$5
  local -a opts=(--time-limit $REC_LIMIT --bit-rate 8000000)
  [[ -n $size ]] && opts+=(--size $size)
  REC_METHOD[$key]=$m
  if [[ $m == emulator ]]; then
    [[ -n $fps ]] && opts+=(--fps $fps)
    REC_FILE[$key]=$OUT/$key.webm
    REC_START[$key]=$(now)
    $A -s $s emu screenrecord start $opts $REC_FILE[$key] >/dev/null
  else
    REC_FILE[$key]=$OUT/$key.mp4
    REC_START[$key]=$(now)
    $A -s $s shell screenrecord $opts /sdcard/$key.mp4 >/dev/null 2>&1 &
    REC_PID[$key]=$!
  fi
  print -r -- "$key	$REC_START[$key]	$m	$REC_FILE[$key]" >> $OUT/recordings.tsv
  log "recording $key on $s ($m) from $REC_START[$key]"
}

stop_rec() {  # key serial
  local key=$1 s=$2
  if [[ $REC_METHOD[$key] == emulator ]]; then
    $A -s $s emu screenrecord stop >/dev/null
    sleep 2
  else
    $A -s $s shell pkill -INT screenrecord >/dev/null 2>&1
    wait $REC_PID[$key] 2>/dev/null
    sleep 1
    $A -s $s pull /sdcard/$key.mp4 $REC_FILE[$key] >/dev/null && $A -s $s shell rm -f /sdcard/$key.mp4
  fi
  [[ -s $REC_FILE[$key] ]] && log "saved $REC_FILE[$key] ($(stat -f %z $REC_FILE[$key]) bytes)" || log "MISSING $REC_FILE[$key]"
}

dev_shot() {  # serial file: a screenshot through a file on the device (`exec-out screencap` once appended a
  # FORTIFY warning from the device after the PNG data)
  $A -s $1 shell screencap -p /sdcard/wp_shot.png && $A -s $1 pull /sdcard/wp_shot.png $2 >/dev/null
  $A -s $1 shell rm -f /sdcard/wp_shot.png
}

host_shot() {  # name: the tablet screen, pointer included when the emulator renders it
  mkdir -p $OUT/shots/tmp
  t emu screenrecord screenshot $OUT/shots/tmp >/dev/null 2>&1
  local f=$(ls -t $OUT/shots/tmp/*.png(N) 2>/dev/null | head -1)
  if [[ -n $f ]]; then mv $f $OUT/shots/$1.png; else t exec-out screencap -p > $OUT/shots/$1.png; fi
  rmdir $OUT/shots/tmp 2>/dev/null
  log "shot $1"
}

# ------------------------------------------------------------------ run

ensure_avd $TABLET_AVD "system-images;android-36;google_apis;arm64-v8a" pixel_tablet || exit 1
[[ $SCENE != b ]] && { ensure_avd $WATCH_AVD "system-images;android-35-ext15;android-wear;arm64-v8a" wearos_large_round || exit 1; }
[[ $SCENE != a ]] && { ensure_avd $PHONE_AVD "system-images;android-36;google_apis;arm64-v8a" pixel_8 || exit 1; }

start_emu $TABLET_AVD $TABLET_PORT || exit 1
[[ $SCENE != b ]] && { start_emu $WATCH_AVD $WATCH_PORT || exit 1; }
[[ $SCENE != a ]] && { start_emu $PHONE_AVD $PHONE_PORT || exit 1; }
wait_boot $TABLET_PORT || exit 1
[[ $SCENE != b ]] && { wait_boot $WATCH_PORT || exit 1; }
[[ $SCENE != a ]] && { wait_boot $PHONE_PORT || exit 1; }
demo_mode emulator-$TABLET_PORT
t shell settings put system pointer_location 0
# Larger UI and mouse pointer, so both read well when the tablet is shown small in the video.
t shell wm density ${TABLET_DENSITY:-480}

info() { print -r -- "$1	$2" >> $OUT/info.tsv; }  # key value, for manifest.json
info tablet_android "$(t shell getprop ro.build.version.release | tr -d '\r')"
info tablet_size "$(t shell wm size | tr -d '\r' | tail -1 | awk '{print $NF}')"

scene_a() {
  w shell cmd bluetooth_manager enable >/dev/null 2>&1  # scene B turns it off
  install_apk emulator-$WATCH_PORT $WATCH_APK || return 1
  w shell am force-stop $PKG
  set_prefs emulator-$WATCH_PORT role=STANDARD_HID mode=AIR
  w logcat -c
  w shell am start -n $WATCH_ACT >/dev/null
  wait_log emulator-$WATCH_PORT "HID ready|Connected" 40 || { log "watch never reached HID ready"; return 1; }
  local name=$(bt_name emulator-$WATCH_PORT)
  info watch_bt_name "$name"
  info watch_app "$(w shell dumpsys package $PKG | grep -m1 versionName | tr -d '\r ')"
  link_to_tablet emulator-$WATCH_PORT "$name" watch || { log "watch did not link to the tablet"; return 1; }
  w shell am start -n $WATCH_ACT >/dev/null
  fresh_settings_on_tablet
  start_rec tablet_a emulator-$TABLET_PORT $TABLET_REC
  start_rec watch_a emulator-$WATCH_PORT $CTRL_REC
  sleep 1.5
  python3 -I $HERE/android_choreo.py scene-a --watch emulator-$WATCH_PORT --host emulator-$TABLET_PORT --out $OUT/scene-a
  local rc=$?
  host_shot tablet_pointer_watch
  stop_rec tablet_a emulator-$TABLET_PORT
  stop_rec watch_a emulator-$WATCH_PORT
  dev_shot emulator-$WATCH_PORT $OUT/shots/watch_air.png
  return $rc
}

scene_b() {
  # One mouse at a time on the tablet: the watch app (scene A, or a kept emulator) lets go first. The
  # watch's radio goes off too: emulators booted together can get the same Bluetooth address (here the
  # watch and the tablet both had 09:00:00:bb:bb:bb), and then the phone reconnects to the watch.
  w shell am force-stop $PKG 2>/dev/null || true
  w shell cmd bluetooth_manager disable >/dev/null 2>&1 || true
  install_apk emulator-$PHONE_PORT $PHONE_APK || return 1
  p shell am force-stop $PKG
  set_prefs emulator-$PHONE_PORT role=STANDARD_HID mode=TOUCH
  demo_mode emulator-$PHONE_PORT
  p logcat -c
  p shell am start -n $PHONE_ACT >/dev/null
  wait_log emulator-$PHONE_PORT "HID ready|Connected" 40 || { log "phone never reached HID ready"; return 1; }
  local name=$(bt_name emulator-$PHONE_PORT)
  info phone_bt_name "$name"
  info phone_app "$(p shell dumpsys package $PKG | grep -m1 versionName | tr -d '\r ')"
  link_to_tablet emulator-$PHONE_PORT "$name" phone || { log "phone did not link to the tablet"; return 1; }
  p shell am start -n $PHONE_ACT >/dev/null
  # Touch dots stay off unless SHOW_TOUCHES=1: with them on, the same stroke moved the pointer 900 to 2200 px.
  p shell settings put system show_touches ${SHOW_TOUCHES:-0}
  fresh_settings_on_tablet
  start_rec tablet_b emulator-$TABLET_PORT $TABLET_REC_B 1280x800
  start_rec phone_b emulator-$PHONE_PORT $CTRL_REC_B 540x1200 15
  sleep 1.5
  python3 -I $HERE/android_choreo.py scene-b --phone emulator-$PHONE_PORT --host emulator-$TABLET_PORT --out $OUT/scene-b
  local rc=$?
  host_shot tablet_pointer_phone
  stop_rec tablet_b emulator-$TABLET_PORT
  stop_rec phone_b emulator-$PHONE_PORT
  p shell settings put system show_touches 0
  local mode label
  for mode label in laser Laser air Air touch Touchpad; do
    tap_by emulator-$PHONE_PORT text $label 5 && sleep 1.5
    dev_shot emulator-$PHONE_PORT $OUT/shots/phone_$mode.png
    log "shot phone_$mode"
  done
  return $rc
}

RC_A=skipped; RC_B=skipped
if [[ $SCENE != b ]]; then scene_a; RC_A=$?; log "scene a exit $RC_A"; fi
if [[ $SCENE != a ]]; then scene_b; RC_B=$?; log "scene b exit $RC_B"; fi

python3 -I - $OUT "$RC_A" "$RC_B" "$WATCH_AVD" "$PHONE_AVD" "$TABLET_AVD" <<'PYEOF'
import json, os, sys
out, rc_a, rc_b, watch_avd, phone_avd, tablet_avd = sys.argv[1:7]
def rows(name):
    path = os.path.join(out, name)
    return [line.rstrip("\n").split("\t") for line in open(path)] if os.path.isfile(path) else []
rec = {k: {"start_unix": float(t0), "method": m, "file": os.path.basename(f), "exists": os.path.isfile(f)}
       for k, t0, m, f in rows("recordings.tsv")}
info = {k: v for k, v in rows("info.tsv")}
scenes = {}
for sc in ("a", "b"):
    p = os.path.join(out, f"scene-{sc}", "timeline.json")
    if os.path.isfile(p):
        scenes[sc] = json.load(open(p))
manifest = {"recordings": rec, "scenes": scenes, "info": info, "exit": {"a": rc_a, "b": rc_b},
            "avds": {"watch": watch_avd, "phone": phone_avd, "tablet": tablet_avd}}
json.dump(manifest, open(os.path.join(out, "manifest.json"), "w"), indent=2)
print("manifest:", os.path.join(out, "manifest.json"))
PYEOF
log "done: $OUT (scene a: $RC_A, scene b: $RC_B)"
[[ $RC_A == (0|skipped) && $RC_B == (0|skipped) ]]
