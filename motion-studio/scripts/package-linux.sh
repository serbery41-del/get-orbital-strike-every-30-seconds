#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
[ "$(uname -s)" = Linux ] && [ "$(uname -m)" = x86_64 ] || { echo 'Linux x86-64 is required.' >&2; exit 1; }
[ -f .next/standalone/server.js ] || { echo 'Run npm run build first.' >&2; exit 1; }
ROOT="$PWD"; APP="$ROOT/dist/Leafmotion.AppDir"
rm -rf "$APP"
mkdir -p "$APP/usr/bin" "$APP/app/.next"
cp -a .next/standalone/. "$APP/app/"
# Defense in depth: never ship a developer's local data or the unbundled FFmpeg executable.
rm -rf "$APP/app/data" "$APP/app/node_modules/@ffmpeg-installer"
cp -a .next/static "$APP/app/.next/static"
cp -a public "$APP/app/public"
cp "$(command -v node)" "$APP/usr/bin/node"
cp packaging/AppRun packaging/launch.cjs packaging/leafmotion.desktop "$APP/"
cp packaging/licenses/NODE-LICENSE "$APP/"
# Include license notices for the dependency files traced into the standalone app.
find "$APP/app/node_modules" -name package.json -type f -print | while IFS= read -r pkg; do
  rel=${pkg#"$APP/app/node_modules/"}; rel=${rel%/package.json}
  original="$ROOT/node_modules/$rel"
  [ -d "$original" ] || continue
  find "$original" -maxdepth 1 -type f \( -iname 'license*' -o -iname 'copying*' -o -iname 'notice*' \) -print | while IFS= read -r notice; do
    mkdir -p "$APP/licenses/$rel"; cp "$notice" "$APP/licenses/$rel/"
  done
done
node -e "require('sharp')('packaging/leafmotion.svg').resize(256,256).png().toFile(process.argv[1])" "$APP/leafmotion.png"
chmod +x "$APP/AppRun" "$APP/usr/bin/node"
if [ "${1:-}" = '--prepare' ]; then echo "Prepared $APP"; exit 0; fi
TOOL="${APPIMAGETOOL:-appimagetool}"
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$TOOL" "$APP" "$ROOT/dist/Leafmotion-x86_64.AppImage"
echo "Created $ROOT/dist/Leafmotion-x86_64.AppImage"
