#!/usr/bin/env bash
# Builds BrickPlay into build/BrickPlay.apk using only the Android SDK command-line tools.
# Usage: ANDROID_HOME=/path/to/sdk ./build.sh
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || { echo "Set ANDROID_HOME to your Android SDK"; exit 1; }
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
PLATFORM="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
MIN_SDK=15
TARGET_SDK=28

OUT=build
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== resources"
"$BT/aapt2" compile --dir app/res -o "$OUT/res/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLATFORM" --manifest app/AndroidManifest.xml \
    --min-sdk-version $MIN_SDK --target-sdk-version $TARGET_SDK -A app/assets \
    --java "$OUT/gen" "$OUT/res/res.zip"

echo "== java"
find app/src "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 --release 8 -nowarn -Xlint:none -classpath "$PLATFORM:app/libs/luaj-jse-3.0.1.jar" -d "$OUT/classes" @"$OUT/sources.txt"

echo "== dex"
"$BT/d8" --release --min-api $MIN_SDK --lib "$PLATFORM" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') app/libs/luaj-jse-3.0.1.jar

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
    --min-sdk-version $MIN_SDK --out "$OUT/BrickPlay.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --min-sdk-version $MIN_SDK "$OUT/BrickPlay.apk"
echo "Built $OUT/BrickPlay.apk ($(du -h "$OUT/BrickPlay.apk" | cut -f1))"
