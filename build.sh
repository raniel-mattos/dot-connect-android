#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
# Output is invalidated before every build, including unsigned/failed builds. Never remove the signing key.
rm -f build/dot-connect.apk build/dot-connect.apk.idsig build/candidate.apk build/candidate.apk.idsig build/aligned.apk build/unsigned.apk build/base.apk
trap 'rm -f build/candidate.apk build/candidate.apk.idsig' EXIT
SDK="${ANDROID_HOME:?Defina ANDROID_HOME}"
BT="$SDK/build-tools/33.0.2"
ANDROID_JAR="$SDK/platforms/android-33/android.jar"
ZXING_JAR="${ZXING_JAR:-deps/zxing-core-3.5.3.jar}"
test -f "$ZXING_JAR"
echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  $ZXING_JAR" | sha256sum -c -
rm -rf build/compiled build/classes build/dex build/generated
mkdir -p build/{compiled,classes,dex,generated}
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled/resources.zip
"$BT/aapt2" link --manifest app/src/main/AndroidManifest.xml -I "$ANDROID_JAR" -A app/src/main/assets --java build/generated --auto-add-overlay -o build/base.apk build/compiled/resources.zip
find app/src/main/java build/generated -name '*.java' > build/sources.list
if command -v javac >/dev/null 2>&1; then
  javac -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -classpath "$ZXING_JAR" -d build/classes @build/sources.list
else
  java -jar "${ECJ_JAR:?Defina ECJ_JAR se não houver javac}" -source 1.8 -target 1.8 -bootclasspath "$ANDROID_JAR" -classpath "$ZXING_JAR" -proc:none -d build/classes @build/sources.list
fi
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output build/dex "$ZXING_JAR" $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
# Signing must use the original version 0.1 signer, never silently generate a replacement.
if [[ -z "${DOTCONNECT_KEYSTORE:-}" ]]; then
  echo "APK não assinado: build/aligned.apk. Informe DOTCONNECT_KEYSTORE para atualizar a instalação."
  exit 0
fi
[[ -f "$DOTCONNECT_KEYSTORE" ]] || { echo "Chave original não encontrada"; exit 1; }
: "${DOTCONNECT_KS_PASS:?Defina senha da chave via ambiente}"
: "${DOTCONNECT_KEY_PASS:?Defina senha da chave via ambiente}"
"$BT/apksigner" sign --ks "$DOTCONNECT_KEYSTORE" --ks-key-alias "${DOTCONNECT_KEY_ALIAS:-androiddebugkey}" --ks-pass env:DOTCONNECT_KS_PASS --key-pass env:DOTCONNECT_KEY_PASS --out build/candidate.apk build/aligned.apk
expected="3e25ba1fa6ecbb23ede6df46d7f133ac38b4f983738d866d203b3979ff3cd576"
if ! "$BT/apksigner" verify --verbose --print-certs build/candidate.apk | grep -F "Signer #1 certificate SHA-256 digest: $expected"; then
  rm -f build/candidate.apk
  echo "Certificado incompatível com v0.1.0; atualização não gerada."
  exit 1
fi
"$BT/zipalign" -c 4 build/candidate.apk
badging=$("$BT/aapt" dump badging build/candidate.apk)
grep -F "package: name='br.com.dotconnect'" <<< "$badging" >/dev/null
digest=$(sha256sum build/candidate.apk)
# All checks succeeded. The rename is the publication boundary.
mv build/candidate.apk build/dot-connect.apk
printf '%s\n' "$badging" | sed -n '1,20p'
printf '%s  build/dot-connect.apk\n' "${digest%% *}"
