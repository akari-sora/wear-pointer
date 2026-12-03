#!/bin/zsh
# hid-emulator-test.sh — the watch app's BT HID mode against an Android host, end to end on two
# emulators that share the emulator's virtual Bluetooth controller (netsim). See docs/emulator-harness.md.
#
#   tools/harness/hid-emulator-test.sh <watch debug APK> [--keep]
#
# Watch: a Wear OS AVD ($WATCH_AVD, default wearpointer_wear35) on port $WATCH_PORT (5560).
# Host:  an Android phone AVD ($HOST_AVD, default wearpointer_probe36) on port $HOST_PORT (5562).
# Both emulators report Bluetooth class 0x5A020C (PHONE), like a real Android phone or most tablets.
# $WATCH_BT_NAME (default sdk_gwear_arm64) is the name the watch emulator shows when pairing.
# Emulators this script starts are stopped at the end; ones already running are left alone.
# --keep leaves the started emulators running. Logs go to $WP_HID_DIR (default $TMPDIR/wear-pointer-hid).
#
# Checks: link (pair or reuse the bond), AIR motion reaches the host as REL_X, then two reconnect cases:
#   A. watch app force-stopped and started again
#   B. host Bluetooth off for 4 s, then on, wait up to 150 s
# Prints one "RESULT ..." line and exits 0 only when every check passed. Rates and timing on emulators mean
# nothing; this checks behaviour only.
setopt no_nomatch pipefail
H=${WP_HID_DIR:-${TMPDIR:-/tmp}/wear-pointer-hid}
WATCH_AVD=${WATCH_AVD:-wearpointer_wear35}; WATCH_PORT=${WATCH_PORT:-5560}
HOST_AVD=${HOST_AVD:-wearpointer_probe36}; HOST_PORT=${HOST_PORT:-5562}
WATCH_BT_NAME=${WATCH_BT_NAME:-sdk_gwear_arm64}
APK=; KEEP=0
for arg in "$@"; do
  if [[ "$arg" == --keep ]]; then KEEP=1; else APK=$arg; fi
done
[[ -n "$APK" && -f "$APK" ]] || { print -r -- "usage: $0 <watch debug APK> [--keep]"; exit 2; }
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}; A=$SDK/platform-tools/adb; E=$SDK/emulator/emulator
mkdir -p $H
LOG=$H/hid-test-$(date +%Y%m%d-%H%M%S).log
exec > >(tee -a $LOG) 2>&1

w() { $A -s emulator-$WATCH_PORT "$@"; }
h() { $A -s emulator-$HOST_PORT "$@"; }
log() { print -r -- "[$(date +%T)] $*"; }
STARTED=()
cleanup() {
  [[ $KEEP == 1 ]] && return
  local p
  for p in $STARTED; do kill "$(cat $H/emu$p.pid)" 2>/dev/null && log "stopped emulator-$p"; done
}
trap cleanup EXIT

start_emu() {  # avd port; returns 1 if another AVD already holds the port
  local avd=$1 port=$2 running
  if $A devices | grep -q "^emulator-${port}[[:space:]]"; then
    running=$($A -s emulator-$port emu avd name 2>/dev/null | head -1 | tr -d '\r')
    if [[ "$running" != "$avd" ]]; then
      log "emulator-$port runs AVD '$running', not '$avd': refusing to use it"
      return 1
    fi
    log "emulator-$port already running $avd"
    return 0
  fi
  nohup $E -avd $avd -port $port -no-snapshot -no-audio -no-boot-anim > $H/emu$port.log 2>&1 < /dev/null &
  print -r -- $! > $H/emu$port.pid
  STARTED+=($port)
  log "started $avd on $port (pid $(cat $H/emu$port.pid))"
}

wait_boot() {  # port
  local i b
  for i in $(seq 1 90); do
    b=$($A -s emulator-$1 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    [[ "$b" == 1 ]] && return 0
    sleep 2
  done
  log "emulator-$1 did not boot"; return 1
}

tap_by() {  # serial attr value [tries]; value may end in * for a prefix match
  local s=$1 attr=$2 val=$3 tries=${4:-15} i b
  for i in $(seq 1 $tries); do
    $A -s $s shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    b=$($A -s $s shell cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import sys, re, xml.etree.ElementTree as ET
attr, val = sys.argv[1], sys.argv[2]
try:
    root = ET.fromstring(sys.stdin.read())
except Exception:
    sys.exit(0)
for n in root.iter("node"):
    v = n.get(attr) or ""
    if v == val or (val.endswith("*") and v.startswith(val[:-1])):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
' "$attr" "$val")
    if [[ -n "$b" ]]; then $A -s $s shell input tap ${=b}; log "tap $s $attr=$val at $b"; return 0; fi
    sleep 1
  done
  log "not found on $s: $attr=$val"; return 1
}

watch_log_has() {  # pattern timeout_s -> prints seconds waited, returns 0 when seen
  local pat=$1 t=$2 i
  for i in $(seq 0 $t); do
    if w logcat -d -s wear-pointer:V 2>/dev/null | grep -qE "$pat"; then print -r -- $i; return 0; fi
    sleep 1
  done
  return 1
}

host_has_mouse() { h shell "dumpsys input" 2>/dev/null | grep -q "$WATCH_BT_NAME"; }

host_connect_from_settings() {  # host taps the saved watch in Bluetooth settings
  h shell am start -a android.settings.BLUETOOTH_SETTINGS >/dev/null
  sleep 3
  tap_by emulator-$HOST_PORT text $WATCH_BT_NAME 10
  h shell input keyevent KEYCODE_HOME
}

shot_both() {  # name: save both screens next to the log, for a failed UI step
  w exec-out screencap -p > $H/$1-watch.png 2>/dev/null
  h exec-out screencap -p > $H/$1-host.png 2>/dev/null
  log "screens saved: $H/$1-watch.png $H/$1-host.png"
}

pair_once() {
  log "pairing: watch discoverable"
  w shell am start -a android.bluetooth.adapter.action.REQUEST_DISCOVERABLE \
    --ei android.bluetooth.adapter.extra.DISCOVERABLE_DURATION 300 >/dev/null
  tap_by emulator-$WATCH_PORT content-desc OK 10 || return 1
  h shell am start -a android.settings.BLUETOOTH_PAIRING_SETTINGS >/dev/null
  tap_by emulator-$HOST_PORT text $WATCH_BT_NAME 30 || return 1
  tap_by emulator-$HOST_PORT text Pair 15 || return 1          # leave "allow access to contacts" unticked
  tap_by emulator-$WATCH_PORT content-desc OK 15 || return 1
  h shell input keyevent KEYCODE_HOME
}

pair() {  # the host's pairing dialog sometimes does not come up on the first tap; try twice
  pair_once && return 0
  shot_both pair-fail-1
  h shell input keyevent KEYCODE_BACK; h shell input keyevent KEYCODE_HOME; sleep 2
  pair_once && return 0
  shot_both pair-fail-2
  return 1
}

connect_host() {
  local deadline=$((SECONDS + 20)) i
  sleep 5
  host_has_mouse && return 0
  if h shell "dumpsys bluetooth_manager" 2>/dev/null | grep -A6 "Bonded devices" | grep -q "$WATCH_BT_NAME"; then
    log "host has a bond: waiting for the watch to reconnect"
    while (( SECONDS < deadline )); do
      host_has_mouse && return 0
      sleep 1
    done
    host_has_mouse && return 0
    log "host has a bond: connecting from host Bluetooth settings"
    host_connect_from_settings
    for i in $(seq 1 10); do host_has_mouse && return 0; sleep 1; done
    host_has_mouse && return 0
    log "bond reuse failed (stale bond or new BD address?): pairing again"
  fi
  pair || log "pairing UI step failed"
}

R_LINK=FAIL; R_MOTION=FAIL; R_A=FAIL; R_B=FAIL

start_emu $WATCH_AVD $WATCH_PORT || { print -r -- "RESULT emulator=FAIL (port $WATCH_PORT busy)"; exit 1; }
start_emu $HOST_AVD $HOST_PORT || { print -r -- "RESULT emulator=FAIL (port $HOST_PORT busy)"; exit 1; }
wait_boot $WATCH_PORT && wait_boot $HOST_PORT || { print -r -- "RESULT boot=FAIL"; exit 1; }

log "install $APK"
out=$(w install -r -g "$APK" 2>&1 | tr -d '\r'); st=$?
out=${out##*$'\n'}
log "install: $out (exit $st)"
if (( st != 0 )) || [[ "$out" != Success* ]]; then print -r -- "RESULT install=FAIL ($out, exit $st)"; exit 1; fi
w shell am force-stop dev.wearpointer
# Set role and mode without dropping other keys (a remembered host, for example).
cur=$(w shell "run-as dev.wearpointer cat shared_prefs/wear-pointer.xml" 2>/dev/null)
new=$(print -r -- "$cur" | python3 -c '
import sys, xml.etree.ElementTree as ET
raw = sys.stdin.read().strip()
try:
    root = ET.fromstring(raw) if raw.startswith("<") else ET.Element("map")
except Exception:
    root = ET.Element("map")
for k, v in (("role", "STANDARD_HID"), ("mode", "AIR")):
    for n in [n for n in root if n.get("name") == k]:
        root.remove(n)
    e = ET.SubElement(root, "string", name=k); e.text = v
print("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\" ?>")
print(ET.tostring(root, encoding="unicode"))
')
print -r -- "$new" | w shell "run-as dev.wearpointer sh -c 'mkdir -p shared_prefs && cat > shared_prefs/wear-pointer.xml'"
log "prefs: $(w shell "run-as dev.wearpointer cat shared_prefs/wear-pointer.xml" | tr -d '\n' | tr -s ' ')"

w logcat -c
w shell am start -n dev.wearpointer/.MainActivity >/dev/null
if ! watch_log_has "HID ready|Connected" 40 >/dev/null; then
  log "watch never reached HID ready:"; w logcat -d -s wear-pointer:V | grep -v samples= | tail -8
  print -r -- "RESULT hid_register=FAIL"; exit 1
fi
log "watch: $(w logcat -d -s wear-pointer:V | grep -E 'registered|HID ready|Connected|auto-connect' | tail -4 | tr '\n' ' ')"

# Link: reuse the bond if the host has one (and the watch did not reconnect by itself), else pair.
connect_host
for i in $(seq 1 20); do host_has_mouse && break; sleep 1; done
if host_has_mouse && w logcat -d -s wear-pointer:V | grep -q "Connected"; then R_LINK=PASS; fi
log "link=$R_LINK"

# AIR motion -> REL_X on the host.
if [[ $R_LINK == PASS ]]; then
  N=$(h shell getevent -pl 2>/dev/null | tr -d '\r' | awk -v n="$WATCH_BT_NAME" '/^add device/ {dev=$NF} /name:/ && index($0, n) {print dev}')
  ( h shell "timeout 7 getevent -lt $N" > $H/getevent-last.txt 2>&1 & )
  sleep 1
  w emu sensor set gyroscope 0:0.5:0 >/dev/null; sleep 1.2
  w emu sensor set gyroscope 0:-0.5:0 >/dev/null; sleep 1.2
  w emu sensor set gyroscope 0:0:0 >/dev/null; sleep 5
  n=$(grep -c REL_X $H/getevent-last.txt)
  [[ $n -gt 0 ]] && R_MOTION="PASS($n REL_X on $N)"
  log "motion=$R_MOTION"
fi

# A: watch app restart.
if [[ $R_LINK == PASS ]]; then
  w logcat -c
  w shell am force-stop dev.wearpointer; sleep 3
  w shell am start -n dev.wearpointer/.MainActivity >/dev/null
  if s=$(watch_log_has "Connected" 40); then R_A="PASS(${s}s)"; fi
  log "reconnect_after_app_restart=$R_A :: $(w logcat -d -s wear-pointer:V | grep -vE 'samples=' | grep -E 'auto-connect|HID host|Connected|HID ready|retry|reconnect' | tail -5 | tr '\n' ' ')"
  host_has_mouse || host_connect_from_settings
  for i in $(seq 1 15); do host_has_mouse && break; sleep 1; done
fi

# B: host Bluetooth off 4 s, then on; wait long enough for a 2/5/10/30/60 s backoff.
if host_has_mouse; then
  w logcat -c
  h shell cmd bluetooth_manager disable >/dev/null; sleep 4
  h shell cmd bluetooth_manager enable >/dev/null
  if s=$(watch_log_has "Connected" 150); then R_B="PASS(${s}s after BT on)"; fi
  log "reconnect_after_host_bt_cycle=$R_B :: $(w logcat -d -s wear-pointer:V | grep -vE 'samples=' | grep -E 'auto-connect|HID host|Connected|HID ready|retry|reconnect' | tail -6 | tr '\n' ' ')"
else
  log "skipping B: no link to start from"
fi

print -r -- "RESULT apk=$APK link=$R_LINK motion=$R_MOTION reconnect_app_restart=$R_A reconnect_host_bt_cycle=$R_B"
print -r -- "log: $LOG"
[[ $R_LINK == PASS && $R_MOTION == PASS* && $R_A == PASS* && $R_B == PASS* ]]
