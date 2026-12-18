#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
source_dir=$PWD
mkdir -p ../../build/share-test
cd ../../build/share-test
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH=$sdk/build-tools/35.0.0:$PATH
jar=$sdk/platforms/android-35/android.jar
for kind in single multi reader split; do
  mkdir -p "$kind"
  pushd "$kind"
  pkg=dev.fixture.$kind
  args=()
  case $kind in
  single|multi)
    label="Probe APK"; [ "$kind" != multi ] || label="Probe Bundle"
    cat > Main.java <<JAVA
package $pkg;
public class Main extends android.app.Activity {
  public void onCreate(android.os.Bundle b){
    super.onCreate(b);
    android.widget.TextView v=new android.widget.TextView(this);
    v.setTextSize(26);
    String msg="dev.fixture.QUICK".equals(getIntent().getAction())?"PASS shortcut":"Normal launch";
    v.setText(msg);setContentView(v);android.util.Log.i("Fixture",msg);
  }
}
JAVA
    mkdir -p res/xml res/values
    echo '<resources><string name="quick">Test shortcut</string></resources>' > res/values/strings.xml
    echo "<shortcuts xmlns:android='http://schemas.android.com/apk/res/android'><shortcut android:shortcutId='quick' android:shortcutShortLabel='@string/quick'><intent android:action='dev.fixture.QUICK' android:targetPackage='$pkg' android:targetClass='$pkg.Main'/></shortcut></shortcuts>" > res/xml/shortcuts.xml
    aapt2 compile --dir res -o res.zip
    args=(res.zip)
    body="<application android:label='$label'><activity android:name='.Main' android:exported='true'><intent-filter><action android:name='android.intent.action.MAIN'/><category android:name='android.intent.category.LAUNCHER'/></intent-filter><meta-data android:name='android.app.shortcuts' android:resource='@xml/shortcuts'/></activity></application>"
    ;;
  reader)
    cp "$source_dir/Reader.java" .
    body="<queries><package android:name='dev.fixture.single'/><package android:name='dev.fixture.multi'/></queries><application android:label='Read Probe'><activity android:name='.Reader' android:exported='true'><intent-filter><action android:name='android.intent.action.SEND'/><category android:name='android.intent.category.DEFAULT'/><data android:mimeType='application/zip'/><data android:mimeType='application/vnd.android.package-archive'/><data android:mimeType='text/plain'/></intent-filter></activity></application>"
    ;;
  split)
    pkg="dev.fixture.multi' split='config.test"
    body="<application android:hasCode='false'/>"
    ;;
  esac
  echo "<manifest xmlns:android='http://schemas.android.com/apk/res/android' package='$pkg' android:versionCode='1' android:versionName='1'><uses-sdk android:minSdkVersion='30' android:targetSdkVersion='35'/>$body</manifest>" > AndroidManifest.xml
  aapt2 link -I "$jar" --manifest AndroidManifest.xml -o base.apk "${args[@]}"
  if [ "$kind" != split ]; then
    javac --release 17 -cp "$jar" *.java
    d8 --lib "$jar" --min-api 30 *.class
    zip -q base.apk classes.dex
  fi
  zipalign -f 4 base.apk aligned.apk
  apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out ../$kind.apk aligned.apk
  apksigner verify ../$kind.apk
  aapt dump badging ../$kind.apk | head -1
  popd
done
