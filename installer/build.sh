#!/bin/bash
set -eu
: "${ANDROID_JAR:?}" "${BUILD_TOOLS:?}" "${JAVAC:?}" "${SIGNING_KEY:?}"
cd "$(dirname "$0")"
mkdir -p build/classes build/dex
"$BUILD_TOOLS/aapt2" compile --dir src/main/res -o build/res.zip
"$BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest src/main/AndroidManifest.xml -o build/base.apk build/res.zip
"$JAVAC" --release 8 -classpath "$ANDROID_JAR" -d build/classes $(find src/main/java -name '*.java')
"$BUILD_TOOLS/d8" --min-api 23 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q -0 ../base.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f -p 4 build/base.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" sign --ks "$SIGNING_KEY" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out build/RZ-Installer.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" verify --print-certs build/RZ-Installer.apk
