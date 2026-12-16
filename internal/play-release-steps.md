# Play release steps

One page. No upload is done by this file.

## What goes where

- **GitHub release:** the sideload APK, `app-sideload-release.apk`. Built by `./gradlew :app:assembleRelease`.
- **Google Play:** the play build only, `:app:bundlePlayRelease` (`.aab`). Closed testers.
- **Same key for both:** the key that signed 1.9.1. No new key, no debug key.

## Steps

1. Set the version in `gradle.properties`: `MYUSIQ_VERSION_NAME` and `MYUSIQ_VERSION_CODE` together.
2. Build: `./gradlew :app:bundlePlayRelease`.
3. Check the file: `app/build/outputs/bundle/playRelease/app-play-release.aab`.
4. Play Console, the app `com.music.myusiq`, Testing, Closed testing, the current track.
5. Create a release, upload the `.aab`, and write the release notes for this version.
6. Check the Data Safety answers and the privacy policy URL are still correct.
7. Roll out to the closed testers and read the crash report after a day.
8. Only then make the GitHub release with the sideload APK.

## Watch

The watch APK is not uploaded in this pass. The package name and the SDK floor stay as they are.
