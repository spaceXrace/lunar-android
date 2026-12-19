#!/usr/bin/env bash
# Package the Linux binary as a .tar.gz and a .deb.
# Usage: packaging/linux-package.sh <version> [path-to-binary]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
VERSION="${1:?usage: linux-package.sh <version> [binary]}"
BINARY="${2:-$PROJECT_DIR/target/release/lunar-installer}"
OUT_DIR="${OUT_DIR:-$PROJECT_DIR/release}"

if [ ! -f "$BINARY" ]; then
  echo "Binary not found: $BINARY" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
BINARY_DIR="$(cd "$(dirname "$BINARY")" && pwd)"
BINARY_NAME="$(basename "$BINARY")"

# Plain tarball: extract and run ./lunar-installer
tar -C "$BINARY_DIR" -czf "$OUT_DIR/Lunar-Installer-$VERSION-linux-x86_64.tar.gz" "$BINARY_NAME"
echo "Wrote $OUT_DIR/Lunar-Installer-$VERSION-linux-x86_64.tar.gz"

# Debian package with launcher entry and icon
DEB_ROOT="$(mktemp -d)"
trap 'rm -rf "$DEB_ROOT"' EXIT
install -Dm755 "$BINARY" "$DEB_ROOT/usr/bin/lunar-installer"
install -Dm644 "$PROJECT_DIR/assets/icon.png" \
  "$DEB_ROOT/usr/share/icons/hicolor/512x512/apps/dev.lunar.installer.png"
install -Dm644 "$SCRIPT_DIR/dev.lunar.installer.desktop" \
  "$DEB_ROOT/usr/share/applications/dev.lunar.installer.desktop"
mkdir -p "$DEB_ROOT/DEBIAN"
INSTALLED_SIZE="$(du -sk "$DEB_ROOT/usr" | cut -f1)"
cat > "$DEB_ROOT/DEBIAN/control" <<EOF
Package: lunar-installer
Version: $VERSION
Section: utils
Priority: optional
Architecture: amd64
Installed-Size: $INSTALLED_SIZE
Depends: libc6 (>= 2.35), libgcc-s1
Recommends: libvulkan1
Maintainer: Lunar <lunar@localhost>
Homepage: https://github.com/spaceXrace/lunar-android
Description: Install Lunar Launcher and Lunar Keyboard on Android TV boxes over the network
EOF
if command -v dpkg-deb >/dev/null 2>&1; then
  dpkg-deb --root-owner-group --build "$DEB_ROOT" \
    "$OUT_DIR/Lunar-Installer-$VERSION-linux-x86_64.deb" >/dev/null
  echo "Wrote $OUT_DIR/Lunar-Installer-$VERSION-linux-x86_64.deb"
else
  echo "dpkg-deb not found; skipped the .deb package."
fi

if [ "${SKIP_APPIMAGE:-0}" = "1" ]; then
  echo "SKIP_APPIMAGE=1; skipped the AppImage package."
else
  "$SCRIPT_DIR/linux-appimage.sh" "$VERSION" "$BINARY" "$OUT_DIR"
fi
