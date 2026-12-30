#!/usr/bin/env bash
# Artisha Connect Desktop — reproducible Linux x86_64 build (Ubuntu/Debian).
# Requires: JDK 17 (jpackage/jlink/javac), curl, tar, mksquashfs, dpkg-deb.
# Optional: Rust stable + x86_64-unknown-linux-gnu and libx11-dev to rebuild
# libartisha_core.so, or pass ARTISHA_CORE_SO=/path/to/libartisha_core.so. Pass
# SING_BOX_BIN to reuse an existing sing-box and APPIMAGE_RUNTIME to reuse a type2 runtime.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:-$ROOT/build-linux}"
VERSION="$(grep -oP 'VERSION_NAME\s*=\s*"\K[^"]+' "$ROOT/src/main/java/com/artisha/connect/AppInfo.java" | head -1)"
JDK="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
mkdir -p "$OUT"/{classes,input,appdir,downloads}

# 1. Java classes + portable jar
rm -rf "$OUT/classes" "$OUT/input"
mkdir -p "$OUT/classes" "$OUT/input"
find "$ROOT/src/main/java" -name '*.java' -print > "$OUT/sources.txt"
"$JDK/bin/javac" -encoding UTF-8 --release 17 -d "$OUT/classes" @"$OUT/sources.txt"
cp -a "$ROOT/resources" "$OUT/input/resources"
cp "$ROOT/CHANGELOG.md" "$OUT/input/resources/CHANGELOG.md"
# Linux packages do not ship Windows-only payloads.
rm -f "$OUT/input/resources/bin/sing-box.exe" "$OUT/input/resources/bin/wintun.dll" \
      "$OUT/input/resources/native/artisha_core.dll" "$OUT/input/resources/app.ico"
"$JDK/bin/jar" cfe "$OUT/input/ArtishaConnect.jar" com.artisha.connect.Main -C "$OUT/classes" .

# 2. Linux ArtishaCore JNI library (includes the X11/KWin blur-behind bridge).
mkdir -p "$OUT/input/resources/native"
if [ -n "${ARTISHA_CORE_SO:-}" ]; then
  cp "$ARTISHA_CORE_SO" "$OUT/input/resources/native/libartisha_core.so"
elif command -v cargo >/dev/null 2>&1; then
  (cd "$ROOT/rust-core" && cargo build --release --target x86_64-unknown-linux-gnu)
  cp "$ROOT/rust-core/target/x86_64-unknown-linux-gnu/release/libartisha_core.so" "$OUT/input/resources/native/libartisha_core.so"
else
  echo "ARTISHA_CORE_SO is not set and cargo is not installed; cannot build libartisha_core.so" >&2
  exit 1
fi
chmod 755 "$OUT/input/resources/native/libartisha_core.so"

# 3. Official sing-box 1.14.10 (musl = no glibc dependency), if not supplied.
mkdir -p "$OUT/input/resources/bin"
if [ -n "${SING_BOX_BIN:-}" ]; then
  cp "$SING_BOX_BIN" "$OUT/input/resources/bin/sing-box"
elif [ ! -x "$OUT/input/resources/bin/sing-box" ]; then
  curl -fsSL -o "$OUT/downloads/sing-box.tar.gz" "https://github.com/SagerNet/sing-box/releases/download/v1.14.10/sing-box-1.14.10-linux-amd64-musl.tar.gz"
  mkdir -p "$OUT/downloads/sing-box"; tar -xzf "$OUT/downloads/sing-box.tar.gz" -C "$OUT/downloads/sing-box" --strip-components=1
  mkdir -p "$OUT/input/resources/bin"; cp "$OUT/downloads/sing-box/sing-box" "$OUT/input/resources/bin/sing-box"; chmod +x "$OUT/input/resources/bin/sing-box"
fi
chmod 755 "$OUT/input/resources/bin/sing-box"

# 4. Minimal Java runtime (same modules as jdeps output plus TLS crypto).
rm -rf "$OUT/runtime"
"$JDK/bin/jlink" --add-modules java.base,java.desktop,java.management,jdk.management,java.naming,java.logging,java.xml,jdk.crypto.ec,jdk.unsupported,jdk.localedata --strip-debug --no-man-pages --no-header-files --compress=2 --output "$OUT/runtime"

# 5. jpackage app-image
rm -rf "$OUT/app-image"; mkdir -p "$OUT/app-image"
"$JDK/bin/jpackage" --type app-image --name 'Artisha Connect' --app-version "${VERSION%%-*}" --vendor 'Artisha Studio' --icon "$ROOT/resources/app-icon-512.png" --input "$OUT/input" --main-jar ArtishaConnect.jar --main-class com.artisha.connect.Main --runtime-image "$OUT/runtime" --java-options '-Dfile.encoding=UTF-8' --dest "$OUT/app-image"
APPDIR_SRC="$OUT/app-image/Artisha Connect"
chmod +x "$APPDIR_SRC/bin/Artisha Connect"

# 6. AppDir + AppImage
rm -rf "$OUT/AppDir"; mkdir -p "$OUT/AppDir/usr/lib"
cp -a "$APPDIR_SRC" "$OUT/AppDir/usr/lib/artisha-connect"
cp "$ROOT/resources/app-icon-512.png" "$OUT/AppDir/artisha-connect.png"
cp "$ROOT/tools/linux/AppRun" "$OUT/AppDir/AppRun"; chmod +x "$OUT/AppDir/AppRun"
cp "$ROOT/tools/linux/artisha-connect.desktop" "$OUT/AppDir/artisha-connect.desktop"
if [ -n "${APPIMAGE_RUNTIME:-}" ] && [ -f "$APPIMAGE_RUNTIME" ]; then
  cp "$APPIMAGE_RUNTIME" "$OUT/downloads/runtime-x86_64"
fi
if [ ! -s "$OUT/downloads/runtime-x86_64" ]; then curl -fsSL -o "$OUT/downloads/runtime-x86_64" "https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64"; fi
chmod +x "$OUT/downloads/runtime-x86_64"
rm -f "$OUT/payload.squashfs" "$OUT/ArtishaConnect-Linux-$VERSION-x86_64.AppImage"
mksquashfs "$OUT/AppDir" "$OUT/payload.squashfs" -root-owned -noappend -comp gzip >/dev/null
cat "$OUT/downloads/runtime-x86_64" "$OUT/payload.squashfs" > "$OUT/ArtishaConnect-Linux-$VERSION-x86_64.AppImage"
chmod +x "$OUT/ArtishaConnect-Linux-$VERSION-x86_64.AppImage"

# 7. Portable tar.gz
STAGE="$OUT/tarstage/ArtishaConnect-$VERSION-linux-x86_64"
rm -rf "$OUT/tarstage"; mkdir -p "$STAGE"; cp -a "$APPDIR_SRC" "$STAGE/"
cp "$ROOT/tools/linux/README-LINUX.txt" "$STAGE/"
rm -f "$OUT/ArtishaConnect-Linux-$VERSION-x86_64.tar.gz"
tar -czf "$OUT/ArtishaConnect-Linux-$VERSION-x86_64.tar.gz" -C "$OUT/tarstage" "ArtishaConnect-$VERSION-linux-x86_64"
echo "Built: $OUT/ArtishaConnect-Linux-$VERSION-x86_64.AppImage"
echo "Built: $OUT/ArtishaConnect-Linux-$VERSION-x86_64.tar.gz"
echo 'Verify: ./ArtishaConnect-...AppImage --version; JDK_JAVA_OPTIONS=-Djava.awt.headless=true APPIMAGE_EXTRACT_AND_RUN=1 ./...AppImage --self-test'

# 8. Debian/Ubuntu package
if ! command -v dpkg-deb >/dev/null 2>&1; then
  echo "dpkg-deb is required to build the .deb" >&2
  exit 1
fi
DEB_VERSION="${VERSION%%-*}-1"
DEB="$OUT/artisha-connect_${DEB_VERSION}_amd64.deb"
DEB_ROOT="$OUT/debroot"
rm -rf "$DEB_ROOT"
mkdir -p "$DEB_ROOT/DEBIAN" "$DEB_ROOT/opt" "$DEB_ROOT/usr/bin" \
  "$DEB_ROOT/usr/share/applications" "$DEB_ROOT/usr/share/icons/hicolor/512x512/apps" \
  "$DEB_ROOT/usr/share/doc/artisha-connect"
cp -a "$APPDIR_SRC" "$DEB_ROOT/opt/artisha-connect"
install -m 755 "$ROOT/tools/linux/deb/artisha-connect" "$DEB_ROOT/usr/bin/artisha-connect"
install -m 644 "$ROOT/tools/linux/deb/artisha-connect.desktop" "$DEB_ROOT/usr/share/applications/artisha-connect.desktop"
install -m 644 "$ROOT/resources/app-icon-512.png" "$DEB_ROOT/usr/share/icons/hicolor/512x512/apps/artisha-connect.png"
install -m 644 "$ROOT/tools/linux/README-LINUX.txt" "$DEB_ROOT/usr/share/doc/artisha-connect/README-LINUX.txt"
install -m 644 "$ROOT/LICENSE" "$DEB_ROOT/usr/share/doc/artisha-connect/LICENSE"
install -m 755 "$ROOT/tools/linux/deb/postinst" "$DEB_ROOT/DEBIAN/postinst"
install -m 755 "$ROOT/tools/linux/deb/postrm" "$DEB_ROOT/DEBIAN/postrm"
# Normalise permissions; the app-image owns its executable bits already.
chmod -R go-w "$DEB_ROOT/opt/artisha-connect"
chmod -R u+rwX,go+rX "$DEB_ROOT/opt/artisha-connect"
chmod 755 "$DEB_ROOT/opt/artisha-connect/bin/Artisha Connect"
chmod 755 "$DEB_ROOT/opt/artisha-connect/lib/runtime/bin"/* 2>/dev/null || true
chmod 755 "$DEB_ROOT/opt/artisha-connect/lib/runtime/lib/jspawnhelper" 2>/dev/null || true
chmod 755 "$DEB_ROOT/opt/artisha-connect/lib/app/resources/bin/sing-box" 2>/dev/null || true
chmod 755 "$DEB_ROOT/opt/artisha-connect/lib/app/resources/native/libartisha_core.so" 2>/dev/null || true
INSTALLED_SIZE="$(du -sk "$DEB_ROOT/opt" "$DEB_ROOT/usr" | awk '{s+=$1} END {print s}')"
sed -e "s/@VERSION@/${DEB_VERSION}/g" -e "s/@INSTALLED_SIZE@/${INSTALLED_SIZE}/g" \
  "$ROOT/tools/linux/deb/control.in" > "$DEB_ROOT/DEBIAN/control"
chmod 644 "$DEB_ROOT/DEBIAN/control"
rm -f "$DEB"
dpkg-deb --root-owner-group --build "$DEB_ROOT" "$DEB" >/dev/null
echo "Built: $DEB"
echo 'Verify deb: dpkg-deb --info ...; dpkg-deb --contents ...'
(
  cd "$OUT"
  sha256sum "ArtishaConnect-Linux-$VERSION-x86_64.AppImage" \
            "ArtishaConnect-Linux-$VERSION-x86_64.tar.gz" \
            "artisha-connect_${DEB_VERSION}_amd64.deb" > SHA256SUMS-linux.txt
)
echo "Built: $OUT/SHA256SUMS-linux.txt"
