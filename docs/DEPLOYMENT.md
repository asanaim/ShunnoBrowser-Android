# Deployment

## Signing key (once)

```bash
scripts/make-keystore.sh ~/.android-keys/shunno-release.jks
cp keystore.properties.example keystore.properties     # fill in the values; never commit it
```

Back the keystore up offline. The updater installs only APKs signed with this key, and Android
only updates an app with the key it was first signed with.

## Release

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`; update `CHANGELOG.md`.
2. `./gradlew lintDebug testDebugUnitTest assembleRelease` and the UI tests.
3. `scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk`.
4. Tag `vX.Y.Z`, create a GitHub release for the tag, attach the APK (file name must end in
   `.apk`). Add its SHA-256 to the notes.

Installed copies find the release through `api.github.com/repos/asanaim/ShunnoBrowser-Android/releases/latest`
(daily when Auto Update is on, or Check for Updates), download it, check the signing certificate,
and offer to install.

CI builds every push but never signs or publishes.

## Installing

- From a release APK: allow the browser or file manager to install apps, open the APK.
- USB: `adb install -r app-release.apk`.
