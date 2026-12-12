# Development

## Setup

1. JDK 21. Android SDK: `platforms;android-37.2`, `build-tools;36.0.0`, `platform-tools`.
2. `local.properties` with `sdk.dir=...` (Android Studio writes it).
3. `./gradlew assembleDebug`.
4. UI tests: Node.js 22, then `cd tests/ui && npm install && npx playwright install chromium`.

## Commands

| Task | Command |
| :--- | :--- |
| Debug APK / install | `./gradlew assembleDebug` / `./gradlew installDebug` |
| Lint (errors fail) | `./gradlew lintDebug` |
| JVM tests | `./gradlew testDebugUnitTest` |
| Blocker benchmark | `./gradlew testDebugUnitTest -Dshunno.lists=/dir/with/lists --tests '*FilterEngineTest*'` |
| UI tests | `cd tests/ui && npm test` (screenshots in `tests/ui/out/`) |
| Release APK | `./gradlew assembleRelease` |
| Copy a newer Windows UI | `scripts/sync-windows-ui.py /path/to/ShunnoBrowser` |

## Updating from the Windows edition

1. Run `scripts/sync-windows-ui.py` against the Windows repository.
2. Read the Windows CHANGELOG for new commands (`send('...')` in chrome.html, `postSecure('...')`
   in content_guard.js) and new `ChromeSnapshot` fields; add them to `MainActivity`.
3. Run the UI tests: they fail on script errors and on broken protocol messages.
4. Update `docs/FEATURE_PARITY.md`.

Do not edit files in `app/src/main/assets/windows/`; adapt in `assets/android/adapter.js` (or `tabgrid.js`, the tab overview; `toolbar.js`, the Safari style toolbar and tab swipes; `menu.js`, the page menu; `picker.js`, the choice pop-up) or in the host.

## Conventions

- Kotlin official style, 4 spaces, 160 columns.
- Platform APIs first; no new dependency without a measured size and a reason in the pull request
  (budget: release APK under 1 MB).
- No `addJavascriptInterface`. Pages talk to the host only through the token checked, top frame
  only channel; the toolbar only through its origin restricted channel.
- Never log URLs, cookies, file names or page content.
- Every change states what was and was not verified (CHANGELOG "Not verified"), as on Windows.
