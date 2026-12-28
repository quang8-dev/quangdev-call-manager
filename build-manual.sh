#!/bin/bash
# Build APK QuangDev Call Manager thu cong (aapt2 + kotlinc + d8 + apksigner),
# dung toolchain san co cua quangdev-kids-apk-build. Khong can Gradle/mang.
set -e
cd "$(dirname "$0")"
APP_DIR="$PWD"
TOOLCHAIN="${TOOLCHAIN:-$HOME/workspace/quangdev-kids-apk-build/toolchain}"
export JAVA_HOME="$TOOLCHAIN/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$TOOLCHAIN/android-sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
OUT="$APP_DIR/manual-build"
DIST="$HOME/workspace/your_files"
mkdir -p "$DIST"

[ -f "$OUT/debug.keystore" ] && cp "$OUT/debug.keystore" /tmp/callmanager-debug.keystore
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
[ -f /tmp/callmanager-debug.keystore ] && cp /tmp/callmanager-debug.keystore "$OUT/debug.keystore"

"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 8 --version-name 0.6 \
  "$OUT/res.zip"

if find "$OUT/gen" -name '*.java' | grep -q .; then
  javac -encoding UTF-8 -cp "$ANDROID_JAR" -d "$OUT/classes" $(find "$OUT/gen" -name '*.java')
fi

# Bien dich thu vien MP3 jump3r (Java, LGPL) truoc de Kotlin dung duoc
javac -encoding UTF-8 -cp "$ANDROID_JAR" -d "$OUT/classes" $(find app/src/main/java/de -name '*.java')

"$TOOLCHAIN/kotlinc/bin/kotlinc" -jvm-target 17 -cp "$ANDROID_JAR:$OUT/classes" \
  -d "$OUT/app-classes.jar" \
  $(find app/src/main/java/com -name '*.kt')

"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$OUT/dex" \
  "$OUT/app-classes.jar" \
  $(find "$OUT/classes" -name '*.class') \
  "$TOOLCHAIN/kotlinc/lib/kotlin-stdlib.jar"

cd "$OUT/dex" && zip -q ../app-unsigned.apk classes*.dex && cd "$APP_DIR"
"$BT/zipalign" -f -p 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
if [ ! -f "$OUT/debug.keystore" ]; then
  keytool -genkeypair -keystore "$OUT/debug.keystore" -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=QuangDev,C=VN" >/dev/null 2>&1
fi
APK="$DIST/QuangDevCallManager-v0.6.apk"
# Ky du v1+v2+v3 de tuong thich toi da (mot so may realme/Oppo bao
# "ung dung chua duoc cai dat" voi APK chi ky v2/v3 khi cai tu Files/Zalo).
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android \
  --key-pass pass:android \
  --min-sdk-version 21 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$APK" "$OUT/app-aligned.apk"
"$BT/apksigner" verify --verbose --min-sdk-version 21 --print-certs "$APK"
"$BT/zipalign" -c -v 4 "$APK" | tail -2
"$BT/aapt" dump badging "$APK" | head -5
ls -la "$APK"
