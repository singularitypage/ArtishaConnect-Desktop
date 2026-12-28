#!/usr/bin/env bash
# Artisha Connect Desktop — reproducible Linux x86_64 build (Ubuntu/Debian).
# Requires: JDK 17 (jpackage/jlink/javac), Rust stable + x86_64-unknown-linux-gnu,
# libX11 headers (libx11-dev) for KWin blur-behind, curl, tar, mksquashfs, gcc.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:-$ROOT/build-linux}"
VERSION="$(grep -oP 'VERSION_NAME\s*=\s*"\K[^"]+' "$ROOT/src/main/java/com/artisha/connect/AppInfo.java" | head -1)"
JDK="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
mkdir -p "$OUT"/{classes,input,appdir,downloads}

# 1. Java classes + portable jar
find "$ROOT/src/main/java" -name '*.java' -print > "$OUT/sources.txt"
"$JDK/bin/javac" -encoding UTF-8 --release 17 -d "$OUT/classes" @"$OUT/sources.txt"
cp -a "$ROOT/resources" "$OUT/input/resources"
cp "$ROOT/CHANGELOG.md" "$OUT/input/resources/CHANGELOG.md"
"$JDK/bin/jar" cfe "$OUT/input/ArtishaConnect.jar" com.artisha.connect.Main -C "$OUT/classes" .

# 2. Linux ArtishaCore JNI library (includes the X11/KWin blur-behind bridge).
(cd "$ROOT/rust-core" && cargo build --release --target x86_64-unknown-linux-gnu)
mkdir -p "$OUT/input/resources/native"
cp "$ROOT/rust-core/target/x86_64-unknown-linux-gnu/release/libartisha_core.so" "$OUT/input/resources/native/libartisha_core.so"

# 3. Official sing-box 1.14.10 (musl = no glibc dependency), if not supplied.
if [ ! -x "$OUT/input/resources/bin/sing-box" ]; then
  curl -fsSL -o "$OUT/downloads/sing-box.tar.gz" "https://github.com/SagerNet/sing-box/releases/download/v1.14.10/sing-box-1.14.10-linux-amd64-musl.tar.gz"
  mkdir -p "$OUT/downloads/sing-box"; tar -xzf "$OUT/downloads/sing-box.tar.gz" -C "$OUT/downloads/sing-box" --strip-components=1
  mkdir -p "$OUT/input/resources/bin"; cp "$OUT/downloads/sing-box/sing-box" "$OUT/input/resources/bin/sing-box"; chmod +x "$OUT/input/resources/bin/sing-box"
fi

# 4. Minimal Java runtime (same modules as jdeps output plus TLS crypto).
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
