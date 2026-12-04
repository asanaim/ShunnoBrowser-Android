# Roadmap and staged delivery

A stage is done when lint, JVM tests and UI tests pass, the release APK is under 1 MB, the docs
match the code, and the stage's device checks are recorded.

## Stage A: Windows parity host (1.0.0), current

- [x] Windows UI and page script running unchanged on an Android host (same protocol).
- [x] Tabs, groups, private tabs, split view, windows, palette, shortcuts.
- [x] Blocker parity incl. generic element hiding; HTTPS-Only; site controls; permissions.
- [x] Downloads parity incl. schedules, speed limit, duplicates, HLS and DASH without FFmpeg.
- [x] Password vault, user scripts, reader, PDF, screenshots, updater.
- [x] YouTube downloads (TubeMate style), background play service, link menu, tablet and Chromebook layout checks.
- [x] Second device round: PiP, mobile site toggle, tap to download, Vimeo, parallel HLS, renderer crash loop, diagnostics.
- [x] 339 KB release APK; 55 JVM tests; 49 UI checks.
- [x] 1.1.0: Windows v2.48.0 interface; 431 KB release APK; 84 JVM tests; 71 UI checks.
- [x] 1.1.1: second audit round; Windows icon; 91 JVM tests; 72 UI checks.
- [ ] Device checklist (`docs/TESTING.md`) on an Android 10 to 12 device and an Android 14+ device.

## Stage B: gaps Android allows closing

- `blob:` downloads through the page channel.
- Touch gesture for Peek (long press menu entry).
- Instrumented tests on CI (Gradle managed devices) for the WebView specific paths.

## Stage C: research

- YouTube when the page plays only SABR and every separate request is refused: record the page
  player's media source buffers (real time, the quality the player chose). Not built.
- Other video sites yt-dlp supports (Vimeo, Facebook, X): per site resolvers.
- Ad blocker syntax beyond the current subset (`$redirect`, scriptlets) if measured worth the size.
