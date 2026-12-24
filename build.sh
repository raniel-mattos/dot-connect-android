#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:?Defina ANDROID_HOME}"
BT="$SDK/build-tools/33.0.2"
ANDROID_JAR="$SDK/platforms/android-33/android.jar"
mkdir -p build/{compiled,classes,dex,generated}
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled/resources.zip
"$BT/aapt2" link --manifest app/src/main/AndroidManifest.xml -I "$ANDROID_JAR" --java build/generated --auto-add-overlay -o build/base.apk build/compiled/resources.zip
find app/src/main/java build/generated -name '*.java' > build/sources.list
if command -v javac >/dev/null 2>&1; then
  javac -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d build/classes @build/sources.list
else
  java -jar "${ECJ_JAR:?Defina ECJ_JAR se não houver javac}" -source 1.8 -target 1.8 -bootclasspath "$ANDROID_JAR" -proc:none -d build/classes @build/sources.list
fi
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [[ ! -f build/debug.jks ]]; then
  keytool -genkeypair -keystore build/debug.jks -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=BR' >/dev/null
fi
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --key-pass pass:android --out build/dot-connect.apk build/aligned.apk
"$BT/apksigner" verify --verbose build/dot-connect.apk
"$BT/aapt" dump badging build/dot-connect.apk | head -n 20
sha256sum build/dot-connect.apk
