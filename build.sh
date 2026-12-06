#!/usr/bin/env bash
# Compila y firma el APK. Requisitos: JDK 17, Android SDK build-tools 34 y android.jar (plataforma 34),
# y jump3r.jar (puerto de LAME a Java, LGPL 2.1+): https://codeberg.org/sciss/jump3r
# Variables: ANDROID_JAR, BUILD_TOOLS, JUMP3R_JAR, KEYSTORE, KS_ALIAS, KS_PASS (tu propia llave; no se incluye ninguna)
set -euo pipefail
: "${ANDROID_JAR:?}"; : "${BUILD_TOOLS:?}"; : "${JUMP3R_JAR:?}"; : "${KEYSTORE:?}"; : "${KS_ALIAS:?}"; : "${KS_PASS:?}"
VC=${VERSION_CODE:-32}; VN=${VERSION_NAME:-3.2}
rm -rf build && mkdir -p build/cls build/stubo build/dex
javac -source 8 -target 8 -encoding UTF-8 -d build/stubo stub/javax/sound/sampled/AudioFormat.java
javac -source 8 -target 8 -encoding UTF-8 -cp "$ANDROID_JAR:$JUMP3R_JAR:build/stubo" -d build/cls src/com/olproducciones/editor/*.java
"$BUILD_TOOLS/aapt2" compile --dir res -o build/res.zip
"$BUILD_TOOLS/aapt2" link -o build/base.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml --min-sdk-version 29 --target-sdk-version 34 --version-code "$VC" --version-name "$VN" build/res.zip
"$BUILD_TOOLS/d8" --release --min-api 29 --lib "$ANDROID_JAR" --output build/dex $(find build/cls build/stubo -name '*.class') "$JUMP3R_JAR"
cp build/base.apk build/app.apk && (cd build/dex && zip -q ../app.apk classes.dex)
[ -d assets ] && zip -qr build/app.apk assets
"$BUILD_TOOLS/zipalign" -f 4 build/app.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --ks-key-alias "$KS_ALIAS" --out build/ol-producciones-editor-de-audio.apk build/aligned.apk
echo "Listo: build/ol-producciones-editor-de-audio.apk"
