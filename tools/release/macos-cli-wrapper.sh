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

OPEN_PID=""
TAIL_PID=""

# The app this run started is the process writing to this run's log (its
# stdout), apart from the tail below and `open` itself. Each run has its own
# log, so a second terminal's app, or a path ps would escape, does not matter.
launched_app_pids() {
    { lsof -t -- "$LOG_FILE" 2>/dev/null || true; } | while read -r pid; do
        if [[ "$pid" != "$TAIL_PID" && "$pid" != "$OPEN_PID" && "$pid" != "$$" ]]; then
            echo "$pid"
        fi
    done
}
cleanup() {
    if [[ -n "$TAIL_PID" ]]; then
        kill "$TAIL_PID" 2>/dev/null || true
    fi
    if [[ -z "$OPEN_PID" ]]; then
        return 0
    fi
    # Stopped while the app was still starting: give it 30 s to appear.
    local pids="" i
    for i in $(seq 1 300); do
        pids="$(launched_app_pids)"
        if [[ -n "$pids" ]] || ! kill -0 "$OPEN_PID" 2>/dev/null; then
            break
        fi
        sleep 0.1
    done
    if [[ -z "$pids" ]]; then
        if kill -0 "$OPEN_PID" 2>/dev/null; then
            echo "wear-pointer: WearPointer.app did not start; if it appears later, quit it from the menu bar" >&2
            kill "$OPEN_PID" 2>/dev/null || true
        fi
        wait "$OPEN_PID" 2>/dev/null || true
        return 0
    fi
    kill -TERM $pids 2>/dev/null || true
    # `open -W` returns once the app has quit; force it after 10 s.
    for i in $(seq 1 100); do
        kill -0 "$OPEN_PID" 2>/dev/null || break
        sleep 0.1
    done
    if kill -0 "$OPEN_PID" 2>/dev/null; then
        kill -KILL $pids 2>/dev/null || true
    fi
    wait "$OPEN_PID" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

open -W -n -g --stdout "$LOG_FILE" --stderr "$LOG_FILE" "$APP" --args "${ARGS[@]}" &
OPEN_PID=$!
tail -n +1 -f "$LOG_FILE" >&2 &
TAIL_PID=$!

# `open -W` returns when the app quits; a launch failure is its non-zero status.
status=0
wait "$OPEN_PID" || status=$?
OPEN_PID=""
exit "$status"
