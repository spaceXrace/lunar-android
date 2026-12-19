#!/usr/bin/env bash
# Package the Linux binary as a .tar.gz and an AppImage.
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

if [ "${SKIP_APPIMAGE:-0}" = "1" ]; then
  echo "SKIP_APPIMAGE=1; skipped the AppImage package."
else
  "$SCRIPT_DIR/linux-appimage.sh" "$VERSION" "$BINARY" "$OUT_DIR"
fi
