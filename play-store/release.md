# Play Console handoff

The release targets Android 16 (API 36), runs on Android 8.0 or later, and uses package ID `com.mealie.shop`. Version 1.3 has version code 5. The Play build accepts HTTPS Mealie addresses. The debug APK also supports HTTP servers for development.

1. Sign the release AAB with the developer account’s upload key and enroll in Play App Signing. Use Android Studio’s **Generate Signed Bundle / APK** with the **release** build variant, or sign the existing AAB with `jarsigner` using your upload keystore and alias. Keep the upload key outside the source tree.
2. Enter the store listing copy, icon, feature graphic, and phone screenshots. Provide the developer support email.
3. Host the privacy policy at a public URL and enter it in Play Console. Complete Data safety based on the release’s actual data flow. The app sends credentials and shopping data to the user-selected server over HTTPS, keeps the session token in memory, optionally stores an encrypted login protected by device authentication, saves preferences and recent check-off IDs locally, and includes no ads or analytics SDKs.
4. In **App access**, provide a reviewer-accessible HTTPS Mealie demo server and test-account credentials. Use a demo instance with sample groceries and an account reviewers can use to add and check off items.
5. Complete Play Console’s app content declarations, then test on an internal or closed track. Apply the closed-testing requirement if the developer account is subject to it.

- [Target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [Play App Signing](https://developer.android.com/studio/publish/app-signing)
- [Store graphics requirements](https://support.google.com/googleplay/android-developer/answer/9866151)
- [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311)
- [Testing requirements for personal accounts](https://support.google.com/googleplay/android-developer/answer/14151465)
