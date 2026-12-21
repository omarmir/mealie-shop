# Mealie Shop

A native Android client for shopping lists on your self-hosted Mealie server. Shop by category using Mealie’s label colours, add items with quantities and units, and check them off as you shop.

<img src="play-store/phone-dark.jpg" alt="Shopping list in dark mode with colour-coded categories" width="260"> <img src="play-store/phone-light.jpg" alt="Shopping list in light mode" width="260">

## Connect to Mealie

1. Install the app on Android 8.0 or later.
2. Open **Connection** and enter your Mealie server’s HTTPS URL.
3. Sign in with the email and password you use for Mealie.
4. Tap the list name to switch lists or create a new one.

With a screen lock enabled, leave **Save login with device unlock** checked to encrypt your login. Confirm your identity when saving it and when signing back in after a restart or an expired session. Android 11 and later support strong biometrics or the device screen lock. Earlier versions use the screen lock. On upgrade, sign in once to replace the old session token.

Checked items move to **Purchased today** or **Previously purchased**. Tap a section to expand it, or tap **Undo** within eight seconds of a check-off. Today includes check-offs made on this device and items the app saw change from unchecked to checked during the same local day. Already checked items with no known check-off date appear under Previously purchased. The compact top bar contains the list selector and icons for Connection, Keep screen on, appearance, and Add. Long-press the list name to see how many items remain. Swipe up to hide it and swipe down anywhere in the list to bring it back.

Tap the phone icon to toggle **Keep screen on**. The phone is outlined when off and filled when on. The appearance button shows an outlined moon in light mode and an outlined sun in dark mode.

Mealie Shop is an independent client. The app sends sign-in and shopping requests directly to the server you enter. See the [privacy policy](play-store/privacy-policy.html).

## Build from source

Install JDK 17 and Android SDK Platform 36, then set `JAVA_HOME` and `ANDROID_HOME`. Open the project in Android Studio or run the Gradle wrapper.

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds require HTTPS. Debug builds accept HTTP for local development and show a warning before sign-in. Enter the server address in **Connection**.

## Run the tests

| Suite | What it covers | Command |
| --- | --- | --- |
| Unit | Server URL normalization and HTTPS validation | `./gradlew testDebugUnitTest --tests '*MealieUnitTest'` |
| Integration | Login encoding, session headers, pagination, item writes, and auth errors against a local HTTP server | `./gradlew testDebugUnitTest --tests '*MealieIntegrationTest'` |
| End-to-end | Android sign-in, categories, purchase sections, Undo, dark mode, screen wake, and the full add-item form | `python3 tests/e2e_android.py emulator-5554` |

To run the end-to-end suite, build the debug APK and start an unlocked, disposable Android emulator with an English system locale. Use `adb devices` to find its serial and pass that value to the script. The test installs the APK, clears Mealie Shop data on that emulator, and uses a local API fixture. It takes no Mealie account or network credentials.

Run both JVM suites and release lint together with `./gradlew testDebugUnitTest lintRelease`.

## Build for Google Play

Run `./gradlew bundleRelease` to build the unsigned Android App Bundle. The [Play Console handoff](play-store/release.md) covers signing, review access, and store assets.
