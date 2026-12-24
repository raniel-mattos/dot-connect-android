#!/usr/bin/env bash
# Independent read-only verification, does not install or execute APK.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:?Defina ANDROID_HOME}"
BT="$SDK/build-tools/33.0.2"
APK="${1:-build/dot-connect.apk}"
test -s "$APK"
echo "APK: $APK"
sha256sum "$APK"
"$BT/apksigner" verify --verbose --print-certs "$APK"
"$BT/zipalign" -c 4 "$APK"
"$BT/aapt" dump badging "$APK"
"$BT/aapt" dump permissions "$APK"
"$BT/aapt" dump xmltree "$APK" AndroidManifest.xml
unzip -t "$APK"
unzip -l "$APK"
