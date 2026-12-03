#!/bin/zsh
# Phone app BLE APP link against the probe (central), modes, touchpad, volume keys and notification Stop.
# The probe's log is then replayed through the desktop session (receiver example `replay`).
# Usage: ble-test.sh [--keep]   (--keep leaves both emulators running)
# Exits 0 when the link, both volume-key checks, notification Stop and the replay pass.
# Not covered: Stop while a drag is held. A tap on the notification while an injected finger is down becomes a
# second pointer, and the shell cannot stop the app's service (`am` under the app's uid is refused).
source ${0:A:h}/common.zsh
LOG=$H/ble-$(date +%H%M%S).log
exec > >(tee -a $LOG) 2>&1
KEEP=0; [[ "${1:-}" == --keep ]] && KEEP=1

kinds() {  # summarize probe rx lines since a marker: counts per kind plus mode/drag/touch details
  h logcat -d -s wp-probe:V 2>/dev/null | python3 -c '
import sys
names = {0:"aim",1:"left",2:"right",3:"scroll",4:"center",5:"pause",6:"info",7:"drag",8:"stats",9:"dpi",10:"mode",11:"touch"}
counts, details = {}, []
for line in sys.stdin:
    parts = line.split()
    if "rx" not in parts: continue
    hexs = parts[-1]
    try: b = bytes.fromhex(hexs)
    except ValueError: continue
    if len(b) < 2: continue
    k = names.get(b[1], str(b[1])); counts[k] = counts.get(k, 0) + 1
    if k == "mode" and len(b) > 10: details.append("mode=%d" % b[10])
    if k == "drag" and len(b) > 10: details.append("drag_down=%d" % b[10])
    if k in ("left", "right"): details.append(k)
    if k == "touch" and len(b) > 12 and (not details or not details[-1].startswith("touch")): details.append("touch(down=%d)" % b[12])
print("counts", counts)
print("sequence of discrete events:", " ".join(details[-40:]))
'
}

start_emu $PHONE_AVD 5580
start_emu $HOST_AVD 5562
wait_boot 5580 && wait_boot 5562 || { print -r -- "RESULT boot=FAIL"; exit 1; }
log "phone BT name: $(p shell settings get secure bluetooth_name | tr -d '\r')  host BT name: $(h shell settings get secure bluetooth_name | tr -d '\r')"
p install -r -g $PHONE_APK | tail -1
h install -r -g $PROBE_APK | tail -1
p shell am force-stop dev.wearpointer
set_prefs role=WATCH_ADVERTISES mode=ABSOLUTE
p logcat -c; h logcat -c
p shell input keyevent KEYCODE_WAKEUP; p shell wm dismiss-keyguard 2>/dev/null
p shell am start -n $ACT >/dev/null
s=$(wait_log emulator-5580 wear-pointer "Advertising|advertis" 40) && log "phone advertising after ${s}s"
h shell am force-stop dev.wearpointer.probe
h shell am start -n dev.wearpointer.probe/.ProbeActivity >/dev/null
R_LINK=FAIL
if s=$(wait_log emulator-5562 wp-probe "subscribed" 60); then R_LINK="PASS(${s}s)"; fi
log "probe: $(h logcat -d -s wp-probe:V | grep -E 'found|connected|subscribed' | tail -3 | tr '\n' ' ')"
log "phone: $(p logcat -d -s wear-pointer:V | grep -vE 'samples=' | tail -4 | tr '\n' ' ')"
log "link=$R_LINK"
shot ble-01-linked

# Aim: gyro on the phone (the default emulator pose is upright, so yaw is gyro Y)
p emu sensor set gyroscope 0:0.5:0 >/dev/null; sleep 1.2; p emu sensor set gyroscope 0:0:0 >/dev/null; sleep 1
aim_n=$(h logcat -d -s wp-probe:V | grep -c ' rx ')
log "rx lines so far: $aim_n"

# Modes
tap_by emulator-5580 text Air 10; sleep 1.5
tap_by emulator-5580 text Touchpad 10; sleep 1.5
shot ble-02-touch
pad=$(node_center emulator-5580 content-desc "Touchpad:*")
log "pad: $pad"
if [[ -n "$pad" ]]; then
  xy=(${=pad})
  p shell input swipe $((xy[1]-150)) $((xy[2]-100)) $((xy[1]+150)) $((xy[2]+100)) 500; sleep 1
  p shell input tap $xy[1] $xy[2]; sleep 1.5
fi
tap_by emulator-5580 text "Right click" 10; sleep 1.5
tap_by emulator-5580 text Laser 10; sleep 1.5
log "after modes/touch/right:"; kinds

# Volume keys while linked
v0=$(music_volume)
p shell input keyevent KEYCODE_VOLUME_UP; sleep 1.5
p shell input keyevent --longpress KEYCODE_VOLUME_UP; sleep 1.5
p shell input keyevent KEYCODE_VOLUME_DOWN; sleep 1.5
v1=$(music_volume)
log "music volume while linked: before='$v0' after='$v1' (should not change)"
R_VOL_LINKED=FAIL; [[ -n "$v0" && "$v0" == "$v1" ]] && R_VOL_LINKED=PASS
log "after volume keys:"; kinds
shot ble-03-after-volume

# Notification Stop (the UI action itself), with no finger held down
p shell cmd statusbar expand-notifications; sleep 1.5
shot ble-04-shade
tap_by emulator-5580 text Stop 8
sleep 2; p shell cmd statusbar collapse
svc=$(p shell dumpsys activity services dev.wearpointer | grep -c 'ServiceRecord')
log "notification Stop: phone services running afterwards: $svc (want 0)"
R_STOP=FAIL; [[ $svc == 0 ]] && R_STOP=PASS
s=$(wait_log emulator-5562 wp-probe "silent for|disconnected status" 15) && log "probe ended the link ${s}s after Stop"
shot ble-05-stopped

# Volume keys with no link: the system volume changes. On Android 16 the first press while the volume panel is
# hidden only shows the panel, so press twice.
v0=$(music_volume)
p shell input keyevent KEYCODE_VOLUME_UP; sleep 1.5
p shell input keyevent KEYCODE_VOLUME_UP; sleep 1.5
v1=$(music_volume)
log "music volume with no link: before='$v0' after two presses='$v1' (should go up)"
R_VOL_FREE=FAIL; [[ -n "$v0" && -n "$v1" ]] && (( ${v1##* } > ${v0##* } )) && R_VOL_FREE=PASS
p shell input keyevent KEYCODE_VOLUME_DOWN; sleep 1

# Start again, relink, then hold a touchpad drag and let it go
tap_by emulator-5580 text "Start pointer" 8
if s=$(wait_log emulator-5562 wp-probe "subscribed" 60); then log "relinked"; fi
h logcat -d -s wp-probe:V | grep -c subscribed | xargs -I{} echo "subscribed count {}"
tap_by emulator-5580 text Touchpad 10; sleep 1
pad=$(node_center emulator-5580 content-desc "Touchpad:*"); xy=(${=pad})
p shell input motionevent DOWN $xy[1] $xy[2]; sleep 0.8
p shell input motionevent MOVE $((xy[1]+60)) $((xy[2]+40)); sleep 0.6
p shell input motionevent UP $((xy[1]+60)) $((xy[2]+40)); sleep 1.5
log "after a touchpad drag:"; kinds

h logcat -d -s wp-probe:V > $H/probe.log
log "probe.log: $(wc -l < $H/probe.log) lines"
# WP_CARGO: the cargo command, e.g. "cargo +1.96.1" where the default toolchain is too old for the receiver
(cd $ROOT/receiver && ${=WP_CARGO:-cargo} run -q -p wear-pointer-core --example replay) < $H/probe.log > $H/replay.txt 2>&1
R_REPLAY=$?
log "replay exit=$R_REPLAY :"; tail -30 $H/replay.txt
print -r -- "RESULT link=$R_LINK volume_linked=$R_VOL_LINKED notification_stop=$R_STOP volume_no_link=$R_VOL_FREE replay_exit=$R_REPLAY"
[[ $KEEP == 0 ]] && stop_started
[[ $R_LINK == PASS* && $R_VOL_LINKED == PASS && $R_STOP == PASS && $R_VOL_FREE == PASS && $R_REPLAY == 0 ]]
