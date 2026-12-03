#!/bin/zsh
# Phone app BT HID against an Android emulator host (class PHONE) over the emulators' virtual Bluetooth.
# Adapted from tools/harness/hid-emulator-test.sh. Usage: phone-hid-test.sh [--keep]
# Exits 0 when register, link, motion and both reconnects pass. stop_while_drag is reported only: an emulator
# key event does not reach the app as a held volume key, so the drag it needs does not start there.
source ${0:A:h}/common.zsh
LOG=$H/hid-$(date +%H%M%S).log
exec > >(tee -a $LOG) 2>&1
KEEP=0; [[ "${1:-}" == --keep ]] && KEEP=1

start_emu $PHONE_AVD 5580
start_emu $HOST_AVD 5562
wait_boot 5580 && wait_boot 5562 || { print -r -- "RESULT boot=FAIL"; exit 1; }
NAME=$(p shell settings get secure bluetooth_name | tr -d '\r')
HOSTNAME_BT=$(h shell settings get secure bluetooth_name | tr -d '\r')
log "phone BT name '$NAME', host BT name '$HOSTNAME_BT'"

host_has_mouse() { h shell "dumpsys input" 2>/dev/null | grep -A3 "$NAME" | grep -q -i "MOUSE\|CURSOR"; }
host_connect_from_settings() {
  h shell am start -a android.settings.BLUETOOTH_SETTINGS >/dev/null; sleep 3
  tap_by emulator-5562 text "$NAME" 10
  h shell input keyevent KEYCODE_HOME
}
pair() {
  log "pairing: phone discoverable"
  p shell am start -a android.bluetooth.adapter.action.REQUEST_DISCOVERABLE \
    --ei android.bluetooth.adapter.extra.DISCOVERABLE_DURATION 300 >/dev/null
  tap_by emulator-5580 text Allow 10 || return 1
  h shell am start -a android.settings.BLUETOOTH_PAIRING_SETTINGS >/dev/null
  sleep 6   # let discovery list the phone below the host's own "Device name" row (same name)
  tap_last emulator-5562 text "$NAME" 30 || return 1
  tap_by emulator-5562 text Pair 15 || return 1
  tap_by emulator-5580 text Pair 15 || return 1
  h shell input keyevent KEYCODE_HOME
  p shell am start -n $ACT >/dev/null
}

R_REG=FAIL; R_LINK=FAIL; R_MOTION=FAIL; R_A=FAIL; R_B=FAIL; R_STOP=FAIL
p install -r -g $PHONE_APK | tail -1
p shell am force-stop dev.wearpointer
set_prefs role=STANDARD_HID mode=AIR
p logcat -c
p shell input keyevent KEYCODE_WAKEUP; p shell wm dismiss-keyguard 2>/dev/null
p shell am start -n $ACT >/dev/null
if s=$(wait_log emulator-5580 wear-pointer "HID ready|Connected" 40); then R_REG="PASS(${s}s)"; fi
log "register=$R_REG :: $(p logcat -d -s wear-pointer:V | grep -E 'registered|HID ready|Connected|unsupported|failed' | tail -4 | tr '\n' ' ')"
[[ $R_REG == FAIL ]] && { print -r -- "RESULT register=FAIL"; exit 1; }

sleep 5
if ! host_has_mouse; then
  if h shell "dumpsys bluetooth_manager" 2>/dev/null | grep -A8 "Bonded devices" | grep -q "$NAME"; then
    log "host has a bond named '$NAME': connecting from host settings"
    host_connect_from_settings
    for i in $(seq 1 10); do host_has_mouse && break; sleep 1; done
    host_has_mouse || { log "bond reuse failed: pairing again"; pair || log "pairing UI step failed"; }
  else
    pair || log "pairing UI step failed"
  fi
fi
for i in $(seq 1 20); do host_has_mouse && break; sleep 1; done
host_has_mouse && p logcat -d -s wear-pointer:V | grep -q Connected && R_LINK=PASS
log "link=$R_LINK :: $(p logcat -d -s wear-pointer:V | grep -E 'HID host|Connected' | tail -3 | tr '\n' ' ')"
h exec-out screencap -p > $H/shots/hid-01-host.png
p exec-out screencap -p > $H/shots/hid-02-phone.png

N=
if [[ $R_LINK == PASS ]]; then
  N=$(h shell getevent -pl 2>/dev/null | tr -d '\r' | awk -v n="$NAME" '/^add device/ {dev=$NF} /name:/ && index($0, n) {print dev}' | head -1)
  ( h shell "timeout 7 getevent -lt $N" > $H/getevent-motion.txt 2>&1 & )
  sleep 1
  p emu sensor set gyroscope 0:0.5:0 >/dev/null; sleep 1.2
  p emu sensor set gyroscope 0:-0.5:0 >/dev/null; sleep 1.2
  p emu sensor set gyroscope 0:0:0 >/dev/null; sleep 5
  n=$(grep -c REL_X $H/getevent-motion.txt)
  [[ $n -gt 0 ]] && R_MOTION="PASS($n REL_X on $N)"
  log "motion=$R_MOTION"
fi

if [[ $R_LINK == PASS ]]; then
  p logcat -c
  p shell am force-stop dev.wearpointer; sleep 3
  p shell am start -n $ACT >/dev/null
  if s=$(wait_log emulator-5580 wear-pointer "Connected" 40); then R_A="PASS(${s}s)"; fi
  log "reconnect_after_app_restart=$R_A :: $(p logcat -d -s wear-pointer:V | grep -vE 'samples=' | grep -E 'HID host|Connected|HID ready' | tail -4 | tr '\n' ' ')"
  host_has_mouse || host_connect_from_settings
  for i in $(seq 1 15); do host_has_mouse && break; sleep 1; done
fi

if host_has_mouse; then
  p logcat -c
  h shell cmd bluetooth_manager disable >/dev/null; sleep 4
  h shell cmd bluetooth_manager enable >/dev/null
  if s=$(wait_log emulator-5580 wear-pointer "Connected" 150); then R_B="PASS(${s}s after BT on)"; fi
  log "reconnect_after_host_bt_cycle=$R_B :: $(p logcat -d -s wear-pointer:V | grep -vE 'samples=' | grep -E 'HID host|Connected|HID ready' | tail -5 | tr '\n' ' ')"
fi

# Notification Stop while Volume Up is held (a drag): the host must see the button go up and the mouse go away.
if host_has_mouse; then
  N=$(h shell getevent -pl 2>/dev/null | tr -d '\r' | awk -v n="$NAME" '/^add device/ {dev=$NF} /name:/ && index($0, n) {print dev}' | head -1)
  ( h shell "timeout 14 getevent -lt $N" > $H/getevent-stop.txt 2>&1 & )
  sleep 1
  p emu event send EV_KEY:KEY_VOLUMEUP:1 EV_SYN:SYN_REPORT:0 >/dev/null; sleep 1.2
  p shell cmd statusbar expand-notifications; sleep 1.5
  p exec-out screencap -p > $H/shots/hid-03-shade.png
  tap_by emulator-5580 text Stop 8
  sleep 1.5
  p emu event send EV_KEY:KEY_VOLUMEUP:0 EV_SYN:SYN_REPORT:0 >/dev/null
  p shell cmd statusbar collapse
  sleep 9
  down=$(grep -c 'BTN_LEFT *DOWN' $H/getevent-stop.txt); up=$(grep -c 'BTN_LEFT *UP' $H/getevent-stop.txt)
  gone=1; host_has_mouse && gone=0
  svc=$(p shell dumpsys activity services dev.wearpointer | grep -c ServiceRecord)
  log "stop: BTN_LEFT down=$down up=$up, host mouse gone=$gone, phone services=$svc"
  log "getevent tail: $(grep BTN $H/getevent-stop.txt | tail -4 | tr '\r\n' '  ')"
  [[ $down -ge 1 && $up -ge $down && $gone == 1 && $svc == 0 ]] && R_STOP="PASS(down=$down up=$up)"
fi

print -r -- "RESULT name=$NAME register=$R_REG link=$R_LINK motion=$R_MOTION reconnect_app_restart=$R_A reconnect_host_bt_cycle=$R_B stop_while_drag=$R_STOP"
if [[ $KEEP == 0 ]]; then
  for port in 5580 5562; do [[ -f $H/emu$port.pid ]] && kill "$(cat $H/emu$port.pid)" 2>/dev/null && rm -f $H/emu$port.pid && log "stopped emulator-$port"; done
fi
[[ $R_REG == PASS* && $R_LINK == PASS && $R_MOTION == PASS* && $R_A == PASS* && $R_B == PASS* ]]
