# Shunno Browser for Android (শূন্য ব্রাউজার)

The Android edition of [Shunno Browser for Windows](https://github.com/asanaim/ShunnoBrowser):
the same interface, the same features where Android allows them, in a **431 KB** APK.

## Download

**[Download ShunnoBrowser.apk](https://github.com/asanaim/ShunnoBrowser-Android/raw/apk/ShunnoBrowser.apk)**
(Android 10 or later; the `apk` branch always holds the newest signed APK and its SHA-256).

Signing certificate SHA-256: `c13d498b13ba052bb6beea9c628dc8ec370afdd1636a9940608dd2dde5f259f1`.
Releases published from version tags (see `docs/DEPLOYMENT.md`) carry the same file as
`releases/latest/download/ShunnoBrowser.apk`; the in-app updater reads those releases.

Status: **1.1.3, preview quality.** Lint, JVM tests and UI integration checks pass. The owner
tests each release on a phone and in BlueStacks; what has not been checked on a device is listed
in [Known limitations](#known-limitations).

## How it is built

The Windows edition is a Rust host plus an HTML interface rendered by the system's WebView2.
The Android edition keeps that split:

- **Interface:** the Windows toolbar, menus, panels and New Tab page (`ui_chrome.rs`) and the page
  script (`content_guard.js`) are used **unchanged**, rendered by Android System WebView. A 2 KB
  adapter hides the few desktop only controls (caption buttons, window snapping, extensions).
- **Host:** a Kotlin port of the Windows `main.rs` event loop answers the same ~150 commands and
  pushes the same state JSON. Ad blocking, downloads, HLS and DASH, passwords, site permissions,
  user scripts and updates are implemented on Android platform APIs.
- **No bundled engine, no UI framework:** dependencies are `androidx.webkit` and Kotlin coroutines.

Running `scripts/sync-windows-ui.py /path/to/ShunnoBrowser` copies a newer Windows interface in.

## Features

Every Windows v2.48.0 feature is listed with its Android status in
[`docs/FEATURE_PARITY.md`](docs/FEATURE_PARITY.md). In short:

- **Tabs:** managed as in Safari: no tab strip; a Tabs button opens the tab overview, and a swipe
  along the address bar moves to the next or previous tab (past the last one a new tab opens).
  Pinning, groups, private tabs on an isolated profile, sleeping tabs, split view, tab search,
  recently closed, command palette, multiple windows.
- **Privacy:** network ad and tracker blocking (EasyList, EasyPrivacy and nine more lists, My
  Filters, element picker, generic and site specific element hiding), YouTube ad cleaning,
  SponsorBlock, cookie banner rejection, fingerprint shield, HTTPS-Only, tracking parameter
  removal, per site controls, site permission prompts, third party cookies blocked.
- **Downloads:** up to 16 verified range connections, pause and resume, schedules, speed limit,
  batch ranges, duplicate handling, floating download pill and stream sniffer, HLS and DASH merging
  without FFmpeg, SHA-256, CSV export.
- **Passwords:** save, update, fill, CSV import; encrypted with an Android Keystore key, shown only
  after the device lock.
- **Reading and media:** Reader mode, find on page, dark mode and page darkening, playback speed,
  print to PDF, screenshots, save page.
- **Updates:** from GitHub Releases, installed only when signed with the same key.

- **YouTube downloads (TubeMate style):** on a video page the download pill and the Streams
  panel list every quality (up to 2160p, MP4 or WebM, plus Opus and AAC audio). Video and audio
  are fetched with the segmented engine and merged on the phone without re-encoding. A watch or
  youtu.be link pasted into Downloads saves the best quality. Like TubeMate, Shunno first reads
  the page player's own answer and token, so no separate request meets YouTube's "not a bot"
  check. Signing in to YouTube in Shunno helps when YouTube refuses anyway.
- **Downloads on other sites (IDM style):** media the page plays is detected; a tap on a video
  or the page download pill opens the list; HLS streams download 6 segments at a time
  and are saved as MP4. Vimeo is read from its player (DRM protected videos excluded).
- **Address bar position:** top (default) or bottom, set in Controls, 📍 Address bar. In bottom
  mode the toolbar sits at the bottom and every popover opens upward from its
  button.
- **Background play:** a playing tab keeps playing when you switch tabs, leave the app or lock
  the screen, with lock screen and notification controls.
- **Tablets and Chromebooks:** the Windows desktop layout from 600 dp up, mouse right click and
  long press link menu, hardware keyboard shortcuts, resizable windows.

Not possible on Android: browser extensions, yt-dlp and FFmpeg (Android forbids running
downloaded programs; YouTube is handled natively instead), MP3 or FLAC conversion of downloaded
audio, importing directly from other installed browsers.

## Requirements

Android 10 (API 29) or later with an up to date Android System WebView (Google Play). Private
tabs need a WebView with profile support; on older WebViews Shunno says so instead of opening
a tab that is not private.

## Build

JDK 21 and the Android SDK (`platforms;android-37.2`, `build-tools;36.0.0`).

```bash
git clone https://github.com/asanaim/ShunnoBrowser-Android.git
cd ShunnoBrowser-Android
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug        # 2.4 MB: not shrunk, for development only
./gradlew assemblePreview      # 343 KB: release code signed with the debug key, for testers
./gradlew installDebug         # to a phone with USB debugging
./gradlew assembleRelease      # 431 KB; signing: docs/DEPLOYMENT.md
```

## Test

```bash
./gradlew lintDebug testDebugUnitTest                # JVM: core, host logic, download engine, fuzz
cd tests/ui && npm install && npx playwright install chromium && npm test   # Windows UI + Android adapter
```

Details and the manual device checklist: `docs/TESTING.md`.

## Documentation

| Document | Content |
| :--- | :--- |
| `docs/PRODUCT_DEFINITION.md` | Requirements, technology decision, size budget |
| `docs/FEATURE_PARITY.md` | Every Windows feature and its Android status |
| `docs/ARCHITECTURE.md` | Host, protocol, layout, data flow, measurements |
| `docs/SECURITY.md` | Threat model, controls, residual risks, reporting |
| `docs/DEVELOPMENT.md` | Setup, conventions, syncing the Windows UI |
| `docs/DEPLOYMENT.md` | Signing, releases, updates |
| `docs/TESTING.md` | Automated tests and device checklist |
| `docs/ROADMAP.md` | Staged delivery |

## Known limitations

- Not yet verified on a device (1.1.0): scriptlet rules, bangs, Reset Settings, the regrouped menu,
  the keyboard shortcut list, the local network checks on downloads, and touches passing through
  the full window toolbar view. They were checked by compilation, lint, JVM tests and the UI tests
  in desktop Chromium only.
- Private tabs need Android System WebView with profile support (from Google Play). Devices without
  Google Play Services cannot update WebView, so private tabs are not offered there.
- Downloads refuse addresses on the local network unless the download started there (a link the
  user opened on that host, or a page on that host). A name that resolves to a local address counts
  as local; a later change of the name's address (DNS rebinding) between check and connection is
  not covered.
- The ad blocker supports a documented subset of Adblock Plus syntax (5,143 of 139,479 rules in
  EasyList, EasyPrivacy and Peter Lowe's list are skipped).
- Some Google sign in pages refuse WebView based browsers.

## License

Free to use. Proprietary, closed source: Copyright © 2026 Sayed Naim. All rights reserved. The
source is visible for transparency; it is not open source. See `LICENSE` and
`THIRD_PARTY_NOTICES.md`.
