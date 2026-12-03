#!/usr/bin/env bash
# Developer / terminal CLI wrapper for WearPointer.app.
# Preserves full CLI output in the terminal while resolving macOS TCC Bluetooth
# and Accessibility permissions against dev.wearpointer.receiver.
# Written for the Bash 3.2 that macOS ships: under `set -u` it cannot expand an
# empty array, so ARGS below always holds at least --tray or --no-tray.
set -euo pipefail

# The app sits beside the real script, so follow symlinks (relative ones too).
src="${BASH_SOURCE[0]}"
while [[ -L "$src" ]]; do
    dir="$(cd -P "$(dirname "$src")" && pwd)"
    src="$(readlink "$src")"
    [[ "$src" == /* ]] || src="$dir/$src"
done
SCRIPT_DIR="$(cd -P "$(dirname "$src")" && pwd)"
APP="$SCRIPT_DIR/WearPointer.app"
APP_BIN="$APP/Contents/MacOS/wear-pointer"

WANT_TRAY=0
for arg in "$@"; do
    case "$arg" in
        -h|--help|--version|-V|--replay|--list-displays|--displays)
            exec "$APP_BIN" "$@"
            ;;
        --tray)
            WANT_TRAY=1
            ;;
    esac
done

ARGS=()
if [[ "$WANT_TRAY" -eq 0 ]]; then
    ARGS+=(--no-tray)
fi
# Launch Services starts the app in /, so a relative --trace FILE is made
# absolute against this shell's directory.
after_trace=0
for arg in "$@"; do
    if [[ "$after_trace" -eq 1 && "$arg" != /* ]]; then
        arg="$PWD/$arg"
    fi
    after_trace=0
    if [[ "$arg" == --trace ]]; then
        after_trace=1
    fi
    ARGS+=("$arg")
done

# Each run writes its own log unless WEAR_POINTER_LOG names one.
LOG_FILE="${WEAR_POINTER_LOG:-$(mktemp -t wear-pointer-macos)}"
echo "wear-pointer: launching WearPointer.app (logs -> $LOG_FILE; Ctrl-C to stop)" >&2
: > "$LOG_FILE"

# PIDs running this bundle's executable, compared as whole paths (a folder
# name such as "wear-pointer (1)" is not a pattern).
app_pids() {
    ps -axo pid=,comm= | awk -v bin="$APP_BIN" '{ pid = $1; sub(/^ *[0-9]+ /, ""); if ($0 == bin) print pid }'
}
BEFORE=" $(app_pids | tr '\n' ' ') "

OPEN_PID=""
TAIL_PID=""
APP_PID=""

# Stop only the instance this run started: another terminal may run its own.
started_app_pid() {
    local pid
    for pid in $(app_pids); do
        case "$BEFORE" in
            *" $pid "*) ;;
            *) echo "$pid"; return 0 ;;
        esac
    done
}
# A PID can be reused once the app has quit, so check it before signalling.
runs_app() {
    ps -p "$1" -o comm= 2>/dev/null | awk -v bin="$APP_BIN" '{ sub(/^ +/, ""); sub(/ +$/, ""); if ($0 == bin) found = 1 } END { exit !found }'
}
cleanup() {
    if [[ -n "$TAIL_PID" ]]; then
        kill "$TAIL_PID" 2>/dev/null || true
    fi
    if [[ -z "$APP_PID" ]]; then
        APP_PID="$(started_app_pid)"
    fi
    if [[ -n "$APP_PID" ]] && runs_app "$APP_PID"; then
        kill -TERM "$APP_PID" 2>/dev/null || true
    fi
    if [[ -n "$OPEN_PID" ]]; then
        wait "$OPEN_PID" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

open -W -n -g --stdout "$LOG_FILE" --stderr "$LOG_FILE" "$APP" --args "${ARGS[@]}" &
OPEN_PID=$!
tail -n +1 -f "$LOG_FILE" >&2 &
TAIL_PID=$!

for _ in $(seq 1 100); do
    APP_PID="$(started_app_pid)"
    if [[ -n "$APP_PID" ]] || ! kill -0 "$OPEN_PID" 2>/dev/null; then
        break
    fi
    sleep 0.1
done

# `open -W` returns when the app quits; a launch failure is its non-zero status.
status=0
wait "$OPEN_PID" || status=$?
exit "$status"
