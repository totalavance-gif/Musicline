#!/usr/bin/env bash
# Compila musicLINE sin Gradle: aapt2 + javac + d8 + zipalign + apksigner.
set -euo pipefail
source "$HOME/workspace/tools/android-env.sh"
cd "$(dirname "$0")"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
KEYSTORE="${KEYSTORE:-$HOME/workspace/tools/debug.keystore}"
OUT="${OUT:-$HOME/workspace/your_files/musicline4.apk}"
rm -rf build
mkdir -p build/classes build/dex build/gen "$(dirname "$OUT")"
"$BT/aapt2" compile --dir res -o build/compiled_res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml --java build/gen build/compiled_res.zip
CP=$(ls libs/*.jar | tr '\n' ':')
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -cp "$BT/core-lambda-stubs.jar:$CP" -d build/classes $(find src build/gen -name '*.java')
# D8 con min-api 26: acepta el bytecode Java 17 de NewPipeExtractor y desugara.
# El D8 de build-tools 34 se cae con Rhino 1.8.1; se usa D8 8.7.18 (Google Maven).
java -cp tools/r8-8.7.18.jar com.android.tools.r8.D8 \
  --min-api 26 --lib "$ANDROID_JAR" --output build/dex \
  $(find build/classes -name '*.class') libs/*.jar
python3 - <<'PY'
import glob, os, zipfile
with zipfile.ZipFile("build/unsigned.apk", "a", zipfile.ZIP_DEFLATED) as apk:
    for dex in sorted(glob.glob("build/dex/*.dex")):
        apk.write(dex, os.path.basename(dex))
PY
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
  --out "$OUT" build/aligned.apk
"$BT/apksigner" verify --verbose "$OUT"
"$BT/aapt2" dump badging "$OUT" > build/badging.txt
sed -n '1,8p' build/badging.txt
echo "Permisos:"
"$BT/aapt2" dump permissions "$OUT" || true
ls -lh "$OUT"
sha256sum "$OUT"
