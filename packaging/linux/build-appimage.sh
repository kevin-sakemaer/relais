#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEFAULT_VERSION="$(awk -F= '/^versionName=/{print $2}' "$ROOT_DIR/version.properties" | tr -d '[:space:]')"
VERSION="${1:-$DEFAULT_VERSION}"
OUT_DIR="$ROOT_DIR/dist"
APPDIR="$ROOT_DIR/desktop/build/Relais.AppDir"

cd "$ROOT_DIR"
./gradlew :desktop:createDistributable

rm -rf "$APPDIR"
mkdir -p "$APPDIR/usr/lib/relais" "$APPDIR/usr/share/metainfo" "$OUT_DIR"
cp -a "$ROOT_DIR/desktop/build/compose/binaries/main/app/Relais/." "$APPDIR/usr/lib/relais/"
cp "$ROOT_DIR/packaging/linux/fr.sakemaer.relais.desktop" "$APPDIR/fr.sakemaer.relais.desktop"
cp "$ROOT_DIR/packaging/icons/relais.png" "$APPDIR/fr.sakemaer.relais.png"
cp "$ROOT_DIR/packaging/icons/relais.png" "$APPDIR/.DirIcon"
cp "$ROOT_DIR/packaging/linux/fr.sakemaer.relais.metainfo.xml" "$APPDIR/usr/share/metainfo/"

cat > "$APPDIR/AppRun" << 'EOF'
#!/usr/bin/env bash
HERE="$(dirname "$(readlink -f "${0}")")"
exec "${HERE}/usr/lib/relais/bin/Relais" "$@"
EOF
chmod +x "$APPDIR/AppRun"

TOOL="${APPIMAGETOOL:-appimagetool}"
if ! command -v "$TOOL" >/dev/null 2>&1; then
  echo "AppDir prepared cleanly at: $APPDIR"
  echo "appimagetool not found in PATH. Download appimagetool-x86_64.AppImage and run:"
  echo "  ARCH=x86_64 appimagetool $APPDIR $OUT_DIR/Relais-$VERSION-x86_64.AppImage"
  exit 1
fi

ARCH="${ARCH:-x86_64}" "$TOOL" "$APPDIR" "$OUT_DIR/Relais-$VERSION-x86_64.AppImage"
echo "Created $OUT_DIR/Relais-$VERSION-x86_64.AppImage"
