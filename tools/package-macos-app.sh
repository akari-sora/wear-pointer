#!/usr/bin/env bash
# Packages the macOS receiver binary into a proper WearPointer.app bundle.
# - Double-clicking WearPointer.app in Finder launches the Menu Bar app (top-right icon).
# - Running ./wear-pointer in a terminal preserves 100% of CLI flags & live terminal logs
#   while sharing the exact same TCC Bluetooth & Accessibility grant (dev.wearpointer.receiver).
set -euo pipefail

if [[ $# -lt 2 ]]; then
    echo "Usage: $0 <wear-pointer-binary> <output-dir> [version] [codesign-identity]" >&2
    exit 1
fi

BIN_SRC="$1"
OUT_DIR="$2"
VERSION="${3:-0.4.0}"
SIGN_ID="${4:--}"
# CFBundleVersion has to grow with every release (v0.3.1 and v0.4.0 shipped 8):
# 0.4.1 -> 401, 1.2.3 -> 10203. BUILD_NUMBER overrides it.
IFS=. read -r V_MAJOR V_MINOR V_PATCH <<<"${VERSION%%[-+]*}"
BUILD="${BUILD_NUMBER:-$((10#${V_MAJOR:-0} * 10000 + 10#${V_MINOR:-0} * 100 + 10#${V_PATCH:-0}))}"

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ICON_SRC="$REPO_ROOT/receiver/crates/wear-pointer/assets/AppIcon.icns"

APP_DIR="$OUT_DIR/WearPointer.app"
mkdir -p "$APP_DIR/Contents/MacOS" "$APP_DIR/Contents/Resources"
cp "$BIN_SRC" "$APP_DIR/Contents/MacOS/wear-pointer"
chmod +x "$APP_DIR/Contents/MacOS/wear-pointer"
if [[ -f "$ICON_SRC" ]]; then
    cp "$ICON_SRC" "$APP_DIR/Contents/Resources/AppIcon.icns"
fi

cat > "$APP_DIR/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleExecutable</key>
    <string>wear-pointer</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>dev.wearpointer.receiver</string>
    <key>CFBundleName</key>
    <string>WearPointer</string>
    <key>CFBundleDisplayName</key>
    <string>Wear Pointer</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${VERSION}</string>
    <key>CFBundleVersion</key>
    <string>${BUILD}</string>
    <key>LSUIElement</key>
    <true/>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSBluetoothAlwaysUsageDescription</key>
    <string>WearPointer connects to the wear-pointer app on your Wear OS watch or Android phone over Bluetooth LE.</string>
</dict>
</plist>
EOF

codesign --force --deep --sign "$SIGN_ID" "$APP_DIR"

install -m 755 "$REPO_ROOT/tools/release/macos-cli-wrapper.sh" "$OUT_DIR/wear-pointer"
