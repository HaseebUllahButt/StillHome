# Still Home

Still Home uses the Android 11 or later system wallpaper and requests no permissions.

1. Install the APK and open Still Home.
2. Hold the wallpaper and tap **Choose home app**. Select Still Home. Select XOS Launcher here to switch back.
3. Swipe up or tap the arrow to see apps. Tap search to type. Press Back or Home to return.
4. Hold an app for pin controls or app info. Move pins left or right. The dock holds five apps.

On first use the dock starts with the two specified Helm apps, Muse and Rekhta when available.
It fills gaps with common apps, then other installed apps. Later installs appear only in the drawer.
Removing a pin leaves the app installed. Hold the wallpaper to open the system wallpaper picker.

## Local build

Use Bash, zip, JDK 17, Android SDK platform 35 and build tools 35.0.0.
Set ANDROID_HOME if the SDK is outside ~/Android/Sdk.
Use the existing ~/.android/debug.keystore with the standard Android debug password.
Run `./build.sh` to build, sign and verify `build/StillHome.apk`. The script replaces the build folder.
Use the same key for updates. The script does not install or publish anything.

## Test limits

A read-only Android 11 test emulator ran at 1080 × 2460.
Temporary apps used the four requested package names. Another test app offered a second home screen.
Checks covered dock order, drawer gestures, typed search, install, replacement, uninstall, pin changes, process restart, launch, Back, Home and switching launchers.
Home screenshots matched before and after installation.

On Android 13, swipes from the wallpaper and a dock icon opened the same full app list.
A temporary test keyboard stayed hidden until a tap on Search.
After a search, pressing Home and reopening the drawer cleared the filter and hid the keyboard.

The test images lacked the phone wallpaper, normal system bars and stock keyboard.
Tests could not confirm the Urdu line, real icons, app info screen or wallpaper picker.
No physical phone, XOS or Redmi test ran.
