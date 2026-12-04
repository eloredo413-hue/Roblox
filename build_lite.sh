#!/usr/bin/env bash
# Builds BrickPlay Lite (Android 1.5+, OpenGL ES 1.x) into build-lite/BrickPlayLite.apk.
# Usage: ANDROID_HOME=/path/to/sdk ANDROID15_JAR=/path/to/android-1.5/android.jar ./build_lite.sh
# ANDROID15_JAR is the android.jar from the Android 1.5 SDK platform (android-1.5_r04); compiling against it
# guarantees no newer API is used. Without it the build falls back to the newest platform (no such check).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || { echo "Set ANDROID_HOME to your Android SDK"; exit 1; }
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
PLATFORM="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
API_JAR="${ANDROID15_JAR:-$PLATFORM}"
MIN_SDK=3
OUT=build-lite
LUAJ=app/libs/luaj-jse-3.0.1.jar
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== resources"
"$BT/aapt2" compile --dir lite/res -o "$OUT/res/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLATFORM" --manifest lite/AndroidManifest.xml \
    --min-sdk-version $MIN_SDK --target-sdk-version 3 -A app/assets --java "$OUT/gen" "$OUT/res/res.zip"

# Android 1.5-2.1 can't read aapt2's UTF-8 string pools (the icon wouldn't load): rewrite them as UTF-16
(cd "$OUT" && unzip -q -o unsigned.apk resources.arsc && python3 ../tools/arsc_utf16.py resources.arsc resources16.arsc \
    && mv resources16.arsc resources.arsc && zip -q -0 unsigned.apk resources.arsc && rm resources.arsc)

echo "== java (against $(basename "$(dirname "$API_JAR")"))"
{
  find lite/src "$OUT/gen" app/src/com/brickplay/io app/src/com/brickplay/world app/src/com/brickplay/script -name '*.java'
  echo app/src/com/brickplay/game/Character.java
  echo app/src/com/brickplay/game/Input.java
  echo app/src/com/brickplay/game/Anim2007.java
  echo app/src/com/brickplay/game/Sfx.java
  echo app/src/com/brickplay/render/TexPixels.java
} > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:none -bootclasspath "$API_JAR" -classpath "$LUAJ" \
    -d "$OUT/classes" @"$OUT/sources.txt"

echo "== dex"
"$BT/d8" --release --min-api $MIN_SDK --lib "$PLATFORM" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') "$LUAJ"

echo "== package"
cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
(cd "$OUT/dex" && zip -q -j ../with-dex.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"
KEYSTORE="${KEYSTORE:-debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias brickplay \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=BrickPlay Debug" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version $MIN_SDK --v2-signing-enabled false --out "$OUT/BrickPlayLite.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --min-sdk-version $MIN_SDK "$OUT/BrickPlayLite.apk"
echo "Built $OUT/BrickPlayLite.apk ($(du -h "$OUT/BrickPlayLite.apk" | cut -f1))"
