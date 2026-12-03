#!/usr/bin/env bash
# Developer / terminal CLI wrapper for WearPointer.app.
# Preserves full CLI output in the terminal while resolving macOS TCC Bluetooth
# and Accessibility permissions against dev.wearpointer.receiver.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_BIN="$SCRIPT_DIR/WearPointer.app/Contents/MacOS/wear-pointer"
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
EXTRA_ARGS=()
if [[ "$WANT_TRAY" -eq 0 ]]; then
    EXTRA_ARGS+=(--no-tray)
fi
LOG_FILE="${WEAR_POINTER_LOG:-/tmp/wear-pointer-macos.log}"
echo "wear-pointer: launching WearPointer.app (logs -> $LOG_FILE; Ctrl-C to stop)" >&2
: > "$LOG_FILE"
open -W -n -g --stdout "$LOG_FILE" --stderr "$LOG_FILE" "$SCRIPT_DIR/WearPointer.app" --args "${EXTRA_ARGS[@]}" "$@" &
OPEN_PID=$!
tail -n +1 -f "$LOG_FILE" >&2 &
TAIL_PID=$!
cleanup() {
    kill "$TAIL_PID" 2>/dev/null || true
    pkill -TERM -f "$APP_BIN" 2>/dev/null || true
    wait "$OPEN_PID" 2>/dev/null || true
}
trap cleanup INT TERM EXIT
wait "$OPEN_PID" || true
