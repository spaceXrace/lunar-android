#!/usr/bin/env bash
# Build a single-file Linux AppImage.
# Usage: packaging/linux-appimage.sh <version> [path-to-binary] [output-dir]
# Set APPIMAGETOOL to an existing appimagetool binary, or it is downloaded once
# into $XDG_CACHE_HOME/lunar-installer/.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
VERSION="${1:?usage: linux-appimage.sh <version> [binary] [output-dir]}"
BINARY="${2:-$PROJECT_DIR/target/release/lunar-installer}"
OUT_DIR="${3:-$PROJECT_DIR/release}"
APPIMAGETOOL_URL="https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"

if [ ! -f "$BINARY" ]; then
  echo "Binary not found: $BINARY" >&2
  exit 1
fi

TOOL="${APPIMAGETOOL:-}"
if [ -z "$TOOL" ]; then
  TOOL="$(command -v appimagetool || true)"
fi
if [ -z "$TOOL" ]; then
  CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/lunar-installer"
  TOOL="$CACHE_DIR/appimagetool-x86_64.AppImage"
  if [ ! -x "$TOOL" ]; then
    mkdir -p "$CACHE_DIR"
    echo "Downloading appimagetool…"
    if command -v curl >/dev/null 2>&1; then
      curl -fsSL "$APPIMAGETOOL_URL" -o "$TOOL"
    elif command -v wget >/dev/null 2>&1; then
      wget -q "$APPIMAGETOOL_URL" -O "$TOOL"
    else
      echo "curl or wget is required to download appimagetool." >&2
      exit 1
    fi
    chmod +x "$TOOL"
  fi
fi

BUILD_ROOT="$(mktemp -d)"
trap 'rm -rf "$BUILD_ROOT"' EXIT
APPDIR="$BUILD_ROOT/LunarInstaller.AppDir"
mkdir -p "$APPDIR/usr/bin" \
  "$APPDIR/usr/share/applications" \
  "$APPDIR/usr/share/icons/hicolor/512x512/apps"

install -m755 "$BINARY" "$APPDIR/usr/bin/lunar-installer"
install -m644 "$PROJECT_DIR/assets/icon.png" \
  "$APPDIR/usr/share/icons/hicolor/512x512/apps/dev.lunar.installer.png"
install -m644 "$PROJECT_DIR/assets/icon.png" "$APPDIR/dev.lunar.installer.png"
install -m644 "$SCRIPT_DIR/dev.lunar.installer.desktop" \
  "$APPDIR/usr/share/applications/dev.lunar.installer.desktop"
sed "s/^Exec=.*/Exec=lunar-installer/" "$SCRIPT_DIR/dev.lunar.installer.desktop" \
  > "$APPDIR/dev.lunar.installer.desktop"

cat > "$APPDIR/AppRun" <<'EOF'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
exec "$HERE/usr/bin/lunar-installer" "$@"
EOF
chmod 755 "$APPDIR/AppRun"

mkdir -p "$OUT_DIR"
OUT_PATH="$OUT_DIR/Lunar-Installer-$VERSION-linux-x86_64.AppImage"
rm -f "$OUT_PATH"

# AppImage tooling needs FUSE on some systems; extract-and-run works in CI and
# containers without /dev/fuse.
APPIMAGE_EXTRACT_AND_RUN=1 ARCH=x86_64 "$TOOL" --no-appstream "$APPDIR" "$OUT_PATH"
chmod 755 "$OUT_PATH"
echo "Wrote $OUT_PATH"
