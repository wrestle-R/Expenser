# Expenser Android releases

GitHub Actions builds and tests the Kotlin app on changes to the app or web server. Download the debug APK from the Android workflow to test it.

For a production release, update the version, increasing version code, and notes in `kotlin/android-config.json`. Push the release commit to main and tag it `expenser-android-v<version>`. Actions runs the release tests and lint, builds the APK, signs it using the existing Android signing secrets, checks its certificate and package, then publishes the APK and checksum manifest. Rerun the workflow on the same tag to resume a failed release.

The production package is `com.rdp.expenser`. Android allows in-place updates only when the package and signing identity match. A debug installation with a different package or certificate has its own local data.
