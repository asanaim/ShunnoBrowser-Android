# Changelog

## 1.0.0 (unreleased)

Rebuilt to the owner's direction: same features and interface as Shunno Browser for Windows
v2.38.0, APK under 1 MB.

### Fixed
- YouTube "download" saved an HTML page: the page rows needed yt-dlp and the captured player
  chunks were not media. A link that names a file but answers with a web page now fails with a
  reason instead of being saved.
- Media stopped when switching away from its tab.
- DASH merges are interleaved by timestamp.
- Updater compares signing certificates by SHA-256 instead of a 32 bit hash code.

### Changed
- The Compose interface (2.48 MB APK) is replaced by the Windows interface itself: `ui_chrome.rs`
  and `content_guard.js` run unchanged in Android System WebView, driven by a Kotlin port of the
  Windows host. Release APK: 319 KB (debug APK 2.4 MB, not shrunk).

### Added
- YouTube downloads without yt-dlp (TubeMate style): qualities resolved through YouTube's player
  API (VISIONOS client), listed in the page pill and the Streams panel; segmented download,
  lossless MediaMuxer merge (H.264 + AAC to MP4, VP9 + Opus to WebM); fresh URLs on every
  resume; pasted YouTube links download the best quality.
- Background play survives tab switches, leaving the app and screen off: playing tabs stay
  attached, the page stays "visible" to Chromium, and a media playback foreground service with
  lock screen controls keeps the process alive.
- Link and image menu on long press and mouse right click (new tab, private tab, window, Peek,
  copy, download, share).
- `preview` build type: release code and size, debug signed, installs beside release.
- Tablets and Chromebooks: touchscreen declared optional; layout checks from 600 to 1920 px.
- Every Windows toolbar command and page message; status per feature in `docs/FEATURE_PARITY.md`.
- Generic element hiding (`##.class`, `###id`) keyed by the names the page reports.
- HLS (AES-128, fMP4, byte ranges) and DASH merging on Android platform APIs instead of FFmpeg.
- Password vault on the Android Keystore with device lock confirmation.
- Site permission prompts (camera, microphone, location, MIDI, protected media).
- Updater for GitHub Releases with signing certificate check.
- UI integration tests in Chromium (`tests/ui`).

### Fixed (found by the new tests and lint)
- Generic hiding rules were dropped by the comment check.
- The speed limiter let about twice the limit through at window edges (now a token bucket).
- Android 11 only inset and system bar calls would have crashed on Android 10.
- "New Private Tab" fell back to a normal tab on WebViews without profile support; it now refuses.
- Sites defaulted to the desktop user agent on phones.

### Not verified
- Nothing ran on an Android device or emulator. The interface and page script were tested in
  desktop Chromium with the Android adapter; Android specific paths by compilation, lint and code
  review only.
