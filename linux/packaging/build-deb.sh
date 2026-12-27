#!/bin/sh
# 用法：build-deb.sh <stageDir> <version> <outputDeb>
set -eu
STAGE="$1"
VERSION="$2"
OUT="$3"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT

ARCH="$(dpkg --print-architecture 2>/dev/null || echo amd64)"

mkdir -p "$ROOT/DEBIAN" "$ROOT/usr/bin" "$ROOT/usr/lib/aict" \
  "$ROOT/usr/share/applications" "$ROOT/usr/share/icons/hicolor/scalable/apps" \
  "$ROOT/usr/share/doc/aict"

cp -a "$STAGE/lib" "$ROOT/usr/lib/aict/"
cp -a "$STAGE/share/applications/aict.desktop" "$ROOT/usr/share/applications/aict.desktop"
cp -a "$STAGE/share/icons/hicolor/scalable/apps/aict.svg" "$ROOT/usr/share/icons/hicolor/scalable/apps/aict.svg"
if [ -f "$STAGE/share/doc/aict/LICENSE" ]; then
  cp -a "$STAGE/share/doc/aict/LICENSE" "$ROOT/usr/share/doc/aict/LICENSE"
fi

cat > "$ROOT/usr/bin/aict" <<'EOF'
#!/bin/sh
exec /usr/lib/aict/lib/runtime/bin/java \
  --enable-native-access=ALL-UNNAMED \
  -Dfile.encoding=UTF-8 \
  -cp "/usr/lib/aict/lib/app/*" \
  com.aichat.terminal.gtk.MainKt "$@"
EOF
chmod 0755 "$ROOT/usr/bin/aict"

cat > "$ROOT/DEBIAN/control" <<EOF
Package: aict
Version: $VERSION
Section: net
Priority: optional
Architecture: $ARCH
Maintainer: AICT <AICT@local>
Installed-Size: $(du -sk "$ROOT/usr" | cut -f1)
Depends: libgtk-4-1 (>= 4.10), libadwaita-1-0 (>= 1.4), libwebkitgtk-6.0-4, libgl1, libegl1, libx11-6
Recommends: libsecret-tools
Description: AICT - AI Chat Terminal (Linux GTK4)
 A local-first, extensible AI chat terminal with OpenAI Chat/Responses and
 Anthropic protocol support, tool workflows, context management and a
 JavaScript plugin platform.
EOF

mkdir -p "$(dirname "$OUT")"
dpkg-deb --root-owner-group --build "$ROOT" "$OUT" >/dev/null
echo "built: $OUT"
