#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools="$sdk/build-tools/35.0.0"
jar="$sdk/platforms/android-35/android.jar"
rm -rf build
mkdir -p build/{classes,dex}
"$tools/aapt2" compile --dir res -o build/res.zip
"$tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java build -o build/base.apk build/res.zip
javac --release 17 -cp "$jar" -d build/classes src/*.java build/dev/stillhome/R.java
"$tools/d8" --lib "$jar" --min-api 30 --output build/dex build/classes/dev/stillhome/*.class
(cd build && zip -qj base.apk dex/classes*.dex)
"$tools/zipalign" -f 4 build/base.apk build/aligned.apk
"$tools/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out build/StillHome.apk build/aligned.apk
"$tools/apksigner" verify --verbose build/StillHome.apk
