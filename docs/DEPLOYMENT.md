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
4. Push the tag `vX.Y.Z`, or, without git, open the **Actions** tab on GitHub, choose **Release**,
   press **Run workflow** and pick the branch `main`: that tags the newest commit on main with
   `v` + `versionName` and publishes it (it stops with an error if the signing secrets are missing,
   or if that tag already exists on another commit). `.github/workflows/release.yml` builds, signs and publishes the release
   with `ShunnoBrowser.apk` (stable name: the README link
   `releases/latest/download/ShunnoBrowser.apk` always serves it), a versioned copy and the
   SHA-256. It needs the repository secrets `SHUNNO_KEYSTORE_BASE64` (`base64 -w0 your.jks`),
   `SHUNNO_KEYSTORE_PASSWORD`, `SHUNNO_KEY_ALIAS` and `SHUNNO_KEY_PASSWORD`; without them it does
   nothing, and a release can be published by hand with the same three files
   (`gh release create vX.Y.Z ShunnoBrowser.apk ... --latest`).

Installed copies find the release through `api.github.com/repos/asanaim/ShunnoBrowser-Android/releases/latest`
(daily when Auto Update is on, or Check for Updates), download it, check the signing certificate,
and offer to install.

CI (`ci.yml`) builds every push but never signs or publishes; only a version tag publishes.

## Installing

- From a release APK: allow the browser or file manager to install apps, open the APK.
- USB: `adb install -r app-release.apk`.
