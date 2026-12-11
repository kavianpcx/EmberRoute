#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:?Set ANDROID_HOME}"
tools="$sdk/build-tools/35.0.0"
android="$sdk/platforms/android-35/android.jar"
aar="${EMBER_LIBBOX_AAR:-$PWD/build/libbox.aar}"
test -f "$aar" || { echo "Run scripts/build-core.sh first" >&2; exit 1; }
zxing="${EMBER_ZXING_JAR:-$PWD/build/zxing-core-3.5.3.jar}"
if [[ ! -f "$zxing" ]]; then
  mkdir -p "$(dirname "$zxing")"
  curl --proto "=https" -fsSL --retry 2 https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar -o "$zxing.tmp"
  mv "$zxing.tmp" "$zxing"
fi
printf "%s  %s\n" 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 "$zxing" | sha256sum -c
rm -rf build/apk-stage
mkdir -p build/apk-stage/{gen,classes,payload/lib}
cd build/apk-stage
unzip -oq "$aar" classes.jar 'jni/*'
test -f jni/arm64-v8a/libbox.so && test -f jni/x86_64/libbox.so
"$tools/aapt2" compile --dir ../../app/res -o res.zip
"$tools/aapt2" link -I "$android" --manifest ../../app/AndroidManifest.xml --java gen -o unsigned.apk res.zip
mapfile -t sources < <(find ../../app/src gen -name '*.java' -print | sort)
javac --release 11 -cp "$android:classes.jar:$zxing" -d classes "${sources[@]}"
jar cf app.jar -C classes .
"$tools/d8" --min-api 26 --lib "$android" --output payload app.jar classes.jar "$zxing"
cp -R jni/. payload/lib/
mkdir -p payload/assets/licenses
cp ../../licenses/ZXing-Apache-2.0.txt payload/assets/licenses/
(cd payload && zip -q -r -6 ../unsigned.apk .)
"$tools/zipalign" -P 16 -f 4 unsigned.apk aligned.apk
if [[ -n "${EMBER_KEYSTORE:-}" ]]; then
  : "${EMBER_ALIAS:?Set EMBER_ALIAS}" "${EMBER_STOREPASS:?Set EMBER_STOREPASS}" "${EMBER_KEYPASS:?Set EMBER_KEYPASS}"
  "$tools/apksigner" sign --ks "$EMBER_KEYSTORE" --ks-key-alias "$EMBER_ALIAS" \
      --ks-pass env:EMBER_STOREPASS --key-pass env:EMBER_KEYPASS --out ../EmberRoute.apk aligned.apk
  "$tools/apksigner" verify --verbose --print-certs ../EmberRoute.apk
else
  cp aligned.apk ../EmberRoute-unsigned.apk
fi
