#!/usr/bin/env bash
# Bundle the macOS binary into "Lunar Installer.app" and zip it.
# Usage: packaging/macos-bundle.sh <version> <x64|arm64> <path-to-binary>
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
VERSION="${1:?usage: macos-bundle.sh <version> <arch> <binary>}"
ARCH="${2:?usage: macos-bundle.sh <version> <arch> <binary>}"
BINARY="${3:?usage: macos-bundle.sh <version> <arch> <binary>}"
OUT_DIR="${OUT_DIR:-$PROJECT_DIR/release}"
APP_NAME="Lunar Installer"

if [ ! -f "$BINARY" ]; then
  echo "Binary not found: $BINARY" >&2
  exit 1
fi

BUILD_ROOT="$(mktemp -d)"
trap 'rm -rf "$BUILD_ROOT"' EXIT
APP_DIR="$BUILD_ROOT/$APP_NAME.app"
mkdir -p "$APP_DIR/Contents/MacOS" "$APP_DIR/Contents/Resources"

cp "$BINARY" "$APP_DIR/Contents/MacOS/lunar-installer"
chmod 755 "$APP_DIR/Contents/MacOS/lunar-installer"
cp "$PROJECT_DIR/assets/icon.png" "$APP_DIR/Contents/Resources/icon.png"

# Build a proper .icns if the macOS tooling is available.
if command -v sips >/dev/null 2>&1 && command -v iconutil >/dev/null 2>&1; then
  ICONSET="$BUILD_ROOT/icon.iconset"
  mkdir -p "$ICONSET"
  for SIZE in 16 32 128 256 512; do
    sips -z "$SIZE" "$SIZE" "$PROJECT_DIR/assets/icon.png" \
      --out "$ICONSET/icon_${SIZE}x${SIZE}.png" >/dev/null
    DOUBLE=$((SIZE * 2))
    sips -z "$DOUBLE" "$DOUBLE" "$PROJECT_DIR/assets/icon.png" \
      --out "$ICONSET/icon_${SIZE}x${SIZE}@2x.png" >/dev/null
  done
  iconutil -c icns "$ICONSET" -o "$APP_DIR/Contents/Resources/icon.icns"
  ICON_KEY="icon.icns"
else
  ICON_KEY="icon.png"
fi

cat > "$APP_DIR/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>$APP_NAME</string>
  <key>CFBundleDisplayName</key><string>$APP_NAME</string>
  <key>CFBundleIdentifier</key><string>dev.lunar.installer</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleExecutable</key><string>lunar-installer</string>
  <key>CFBundleIconFile</key><string>$ICON_KEY</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSLocalNetworkUsageDescription</key>
  <string>Lunar Installer scans your local network for your Android TV box and connects to it over ADB.</string>
</dict>
</plist>
EOF

# Ad-hoc sign so Apple Silicon Macs accept the bundle. Users can still replace
# this with a Developer ID signature/notarization via secrets later.
if command -v codesign >/dev/null 2>&1; then
  codesign --force --deep --sign - "$APP_DIR" >/dev/null 2>&1 || true
fi

mkdir -p "$OUT_DIR"
OUT_PATH="$OUT_DIR/Lunar-Installer-$VERSION-macos-$ARCH.zip"
rm -f "$OUT_PATH"
# ditto keeps the .app bundle structure and permissions intact.
ditto -c -k --sequesterRsrc --keepParent "$APP_DIR" "$OUT_PATH"
echo "Wrote $OUT_PATH"

# Drag-to-Applications disk image containing the .app bundle.
if command -v hdiutil >/dev/null 2>&1; then
  DMG_STAGE="$BUILD_ROOT/dmg"
  mkdir -p "$DMG_STAGE"
  cp -R "$APP_DIR" "$DMG_STAGE/"
  ln -s /Applications "$DMG_STAGE/Applications"
  DMG_PATH="$OUT_DIR/Lunar-Installer-$VERSION-macos-$ARCH.dmg"
  rm -f "$DMG_PATH"
  hdiutil create -volname "$APP_NAME" -srcfolder "$DMG_STAGE" -ov -format UDZO "$DMG_PATH" >/dev/null
  echo "Wrote $DMG_PATH"
else
  echo "hdiutil not found; skipped the .dmg package."
fi
