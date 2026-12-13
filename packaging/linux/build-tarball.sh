#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEFAULT_VERSION="$(awk -F= '/^versionName=/{print $2}' "$ROOT_DIR/version.properties" | tr -d '[:space:]')"
VERSION="${1:-$DEFAULT_VERSION}"
OUT_DIR="$ROOT_DIR/dist"
STAGE_DIR="$ROOT_DIR/desktop/build/tar-stage/relais-$VERSION-linux-x86_64"

cd "$ROOT_DIR"
./gradlew :desktop:createDistributable

rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR" "$OUT_DIR"
cp -a "$ROOT_DIR/desktop/build/compose/binaries/main/app/Relais" "$STAGE_DIR/"
cp "$ROOT_DIR/packaging/linux/fr.sakemaer.relais.desktop" "$STAGE_DIR/"
cp "$ROOT_DIR/packaging/icons/relais.png" "$STAGE_DIR/fr.sakemaer.relais.png"

cat > "$STAGE_DIR/install-user.sh" << 'EOF'
#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST="${HOME}/.local/opt/relais"
mkdir -p "$DEST" "${HOME}/.local/share/applications" "${HOME}/.local/share/icons/hicolor/512x512/apps" "${HOME}/.local/bin"
rm -rf "$DEST/Relais"
cp -a "$HERE/Relais" "$DEST/"
ln -sf "$DEST/Relais/bin/Relais" "${HOME}/.local/bin/relais"
cp "$HERE/fr.sakemaer.relais.png" "${HOME}/.local/share/icons/hicolor/512x512/apps/fr.sakemaer.relais.png"
sed "s|^Exec=.*|Exec=${DEST}/Relais/bin/Relais %u|" "$HERE/fr.sakemaer.relais.desktop" > "${HOME}/.local/share/applications/fr.sakemaer.relais.desktop"
update-desktop-database "${HOME}/.local/share/applications" 2>/dev/null || true
echo "Relais installed to $DEST (run: relais)"
EOF
chmod +x "$STAGE_DIR/install-user.sh"

ARCHIVE="$OUT_DIR/relais-$VERSION-linux-x86_64.tar.gz"
tar -C "$(dirname "$STAGE_DIR")" -czf "$ARCHIVE" "$(basename "$STAGE_DIR")"
echo "Created $ARCHIVE"
