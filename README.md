# Still Home

Still Home 1.8 uses the system wallpaper on Android 11 or later. It asks Android for permission to open the uninstall confirmation screen.

1. Install the APK and open Still Home.
2. Hold the wallpaper and tap **Choose home app**. Select Still Home. Select XOS Launcher here to switch back.
3. Swipe up to pull up all apps. The list follows your finger. Swipe down on it to close it, or press Back or Home.
4. Tap search to type an app name.
5. Hold an app to see its actions. Lift your finger, then tap one.

## Moving apps

Hold an app, then drag it without lifting your finger.

- Drag along the bottom bar to change the order. The other apps make room.
- Drag between the bottom bar and the home screen. An app dropped on another app swaps with it.
- Drag out of the app list to place an app. The bottom bar holds five apps.
- Drag to **Remove** at the top to take an app off the home screen. It stays installed.
- Drag to **Uninstall** to remove a user app from the phone. Android asks you to confirm.

## Recent apps

Tap the recent apps button above the bottom bar, or swipe up from the bottom bar and stop halfway.
Still Home shows the apps used in the last 24 hours, or since the phone started. The newest is first.

- Tap an app to go back to it. Swipe it up to close it.
- Tap **Close all** to close every app in the list.
- Android keeps an app that is still working, such as one that plays music. Android 14 and later do not let Still Home stop other apps.

Android asks for permission the first time. Allow **Usage access** for Still Home. It is used only for this list.

XOS turns off its square button while another launcher is the home app. To make it work, hold the wallpaper
and tap **Make the square button work**. Turn on Still Home under **Accessibility**. It cannot read your screen.
The button then opens the Still Home list from any app. Press it again to close the list.
A crash or **Force stop** turns the button off. Still Home then shows a notice that opens the settings page.
If your square button is on the right, choose that in the same menu. This works while the phone is upright.

On first use the dock starts with the two Helm apps, Muse and Rekhta when available. Still Home checks for new and removed apps when you return home or open the app list. Hold the wallpaper to change it.

## Sharing

Tap **Share** and choose a format. Android lets you pick the recipient.

- Play Store installs and WhatsApp offer a store link. The listing must still be available to the recipient.
- A single APK is the app installer. A ZIP contains all installed APKs for a split app. It needs a split installer.
- Still Home skips private browser shortcuts and system app files. It shares no saved app data.
- File access is read-only and expires after one hour. Still Home clears expired copies while running or on its next start.


## Local build

Use Bash, zip, JDK 17, Android SDK platform 35 and build tools 35.0.0.
Set ANDROID_HOME if the SDK is outside ~/Android/Sdk.
Use the existing ~/.android/debug.keystore with the standard Android debug password.
Run `./build.sh` to build, sign and verify `build/StillHome.apk`. The script replaces the build folder.
Use the same key for updates. The script does not install or publish anything.

## Local sharing test

Use a disposable emulator with Still Home as the default launcher. Run `bash tests/share/build.sh`.
Install `build/share-test/reader.apk` and `single.apk`. Use `-i com.android.vending` for the single app to test the link.
Use `adb install-multiple` for `multi.apk` and `split.apk` together. Always select the emulator with `-s`.
Search for Probe APK and Probe Bundle. Check that **Test shortcut** is absent. Share each format to **Read Probe** only.
Look for PASS on screen. The receiver checks the link, read access, file names and file contents against the installed apps.

## Missed install test

Use a disposable Android 11 emulator. Run `bash tests/share/build.sh` and keep its test apps outside the build folder.
In a temporary copy of Still Home, change the receiver's data scheme from `package` to `test-missed` in `src/Home.java`.
Build and install this copy only on the emulator. This prevents install and removal notices from reaching Still Home.

1. Open Still Home. Install `single.apk` while the app list is closed.
2. Swipe up. Check that **Probe APK** appears.
3. Open **Probe APK**. Install `multi.apk` and `split.apk` together. Press Back.
4. Open the app list and check for **Probe Bundle**. Close the list.
5. Uninstall `dev.fixture.multi`. Open the list again. Check that only **Probe APK** remains from the test.
6. Repeat with the normal build. Keep the list open during installation and removal. It should update immediately.
