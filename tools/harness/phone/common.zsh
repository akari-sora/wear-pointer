# Shared helpers for the phone app link tests (docs/emulator-harness.md#phone-app-links).
# The phone app runs on $PHONE_AVD as emulator-5580; the host or probe runs on $HOST_AVD as emulator-5562.
setopt no_nomatch pipefail
ROOT=${0:A:h:h:h:h}                        # repository root (this file is tools/harness/phone/common.zsh)
H=${WP_PHONE_DIR:-${TMPDIR:-/tmp}/wp-phone-links}   # logs, screenshots, emulator pids
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}; A=$SDK/platform-tools/adb; E=$SDK/emulator/emulator
PHONE_AVD=${PHONE_AVD:-wp_phone36}
HOST_AVD=${HOST_AVD:-wearpointer_probe36}
PHONE_APK=${PHONE_APK:-$ROOT/wearos/phone/build/outputs/apk/debug/phone-debug.apk}
PROBE_APK=${PROBE_APK:-$ROOT/wearos/probe/build/outputs/apk/debug/probe-debug.apk}
ACT=dev.wearpointer/dev.wearpointer.phone.MainActivity
mkdir -p $H/shots
p() { $A -s emulator-5580 "$@"; }
h() { $A -s emulator-5562 "$@"; }
log() { print -r -- "[$(date +%T)] $*"; }

start_emu() {  # avd port
  local avd=$1 port=$2
  if $A devices | grep -q "^emulator-${port}[[:space:]]"; then log "emulator-$port already running"; return; fi
  nohup $E -avd $avd -port $port -no-snapshot -no-audio -no-boot-anim > $H/emu$port.log 2>&1 < /dev/null &
  print -r -- $! > $H/emu$port.pid
  log "started $avd on $port (pid $(cat $H/emu$port.pid))"
}

stop_started() {  # stop the emulators start_emu started (it leaves a pid file) and wait until they are gone
  local port pid i
  for port in 5580 5562; do
    [[ -f $H/emu$port.pid ]] || continue
    pid=$(cat $H/emu$port.pid)
    $A -s emulator-$port emu kill >/dev/null 2>&1 || kill $pid 2>/dev/null
    for i in $(seq 1 30); do
      { kill -0 $pid 2>/dev/null || $A devices | grep -q "^emulator-${port}[[:space:]]" } || break
      sleep 1
    done
    kill $pid 2>/dev/null
    rm -f $H/emu$port.pid; log "stopped emulator-$port"
  done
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

node_center() {  # serial attr value -> "x y" of the first matching node (value may end in * for a prefix)
  $A -s $1 shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $A -s $1 shell cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import sys, re, xml.etree.ElementTree as ET
attr, val, pick_last = sys.argv[1], sys.argv[2], sys.argv[3] == "last"
hits = []
try:
    root = ET.fromstring(sys.stdin.read())
except Exception:
    sys.exit(0)
for n in root.iter("node"):
    v = n.get(attr) or ""
    if v == val or (val.endswith("*") and v.startswith(val[:-1])):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        hits.append(((x1 + x2) // 2, (y1 + y2) // 2, x1, y1, x2, y2))
if hits:
    print(*(hits[-1] if pick_last else hits[0]))
' "$2" "$3" "${4:-first}"
}

tap_by() {  # serial attr value [tries]
  local s=$1 attr=$2 val=$3 tries=${4:-15} i b
  for i in $(seq 1 $tries); do
    b=$(node_center $s $attr "$val")
    if [[ -n "$b" ]]; then local xy=(${=b}); $A -s $s shell input tap $xy[1] $xy[2]; log "tap $s $attr=$val at $xy[1],$xy[2]"; return 0; fi
    sleep 1
  done
  log "not found on $s: $attr=$val"; return 1
}

set_prefs() {  # key=value ... into the phone app's wear-pointer prefs, keeping other keys
  local cur new
  cur=$(p shell "run-as dev.wearpointer cat shared_prefs/wear-pointer.xml" 2>/dev/null)
  new=$(print -r -- "$cur" | python3 -c '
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
  print -r -- "$new" | p shell "run-as dev.wearpointer sh -c 'mkdir -p shared_prefs && cat > shared_prefs/wear-pointer.xml'"
  log "prefs: $(p shell "run-as dev.wearpointer cat shared_prefs/wear-pointer.xml" | tr -d '\n' | tr -s ' ')"
}

wait_log() {  # serial tag pattern timeout_s -> prints seconds waited
  local s=$1 tag=$2 pat=$3 t=$4 i
  for i in $(seq 0 $t); do
    if $A -s $s logcat -d -s $tag:V 2>/dev/null | grep -qE "$pat"; then print -r -- $i; return 0; fi
    sleep 1
  done
  return 1
}

shot() { p exec-out screencap -p > $H/shots/$1.png; log "shot $1"; }
music_volume() { p shell cmd media_session volume --stream 3 --get 2>/dev/null | tr -d '\r' | grep -oE 'volume is [0-9]+' | head -1; }

tap_last() {  # serial attr value [tries]: the last matching node (e.g. a device that shares the host's own name)
  local s=$1 attr=$2 val=$3 tries=${4:-15} i b
  for i in $(seq 1 $tries); do
    b=$(node_center $s $attr "$val" last)
    if [[ -n "$b" ]]; then local xy=(${=b}); $A -s $s shell input tap $xy[1] $xy[2]; log "tap(last) $s $attr=$val at $xy[1],$xy[2]"; return 0; fi
    sleep 1
  done
  log "not found on $s: $attr=$val"; return 1
}
