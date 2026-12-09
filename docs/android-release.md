# Expenser Android releases

GitHub Actions builds and tests the Kotlin app on changes to the app or web server. Download the debug APK from the Android workflow to test it.

For a production release, update the version, increasing version code, and notes in `kotlin/android-config.json`. Push the release commit to main and tag it `expenser-android-v<version>`. Actions runs the release tests and lint, builds the APK, signs it using the existing Android signing secrets, checks its certificate and package, then publishes the APK and checksum manifest. Rerun the workflow on the same tag to resume a failed release.

After updating the signing secrets, run `android-release.yml` manually on `main` before pushing a release tag. This runs the signing and certificate checks and uploads a signed APK for testing. The signing key comes from the original Expo project, `russeldp/expenser`. Check its certificate against the latest public Android APK before updating the repository's Actions secrets.

The production package is `com.rdp.expenser`. Android allows in-place updates only when the package and signing identity match. A debug installation with a different package or certificate has its own local data.
