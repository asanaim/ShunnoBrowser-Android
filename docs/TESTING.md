# Testing

## Automated

| Suite | Count | What it proves |
| :--- | :--- | :--- |
| JVM `core` tests | see the run line below | URL handling, HTTPS-Only, sanitizer, filter engine (incl. generic hiding, cache integrity, real list benchmark), filenames, download engine against a local HTTP server, fuzzing |
| JVM `MediaNotificationTest` | see the run line below | Media notification text lines: title, channel or artist, site as source line; private tab; fallbacks |
| JVM `HostLogicTest` | see the run line below | Windows `sanitize_url` rules, LAN guard, wildcard batches, categories, user script @match, update version order, password origins, speed limiter accuracy, site flag order |
| UI tests (`tests/ui`, Chromium) | see the run line below | Muted play is not audible, unmuting is; Tap over a video shows the download pill, tap elsewhere does not; no PiP: the pill's PiP button hidden (attachShadow and pause stay native, no PiP hooks), menu PiP button and Auto-PiP setting hidden; YouTube with Background Play hides blur and reports focus; request helper only on YouTube; Diagnostics card; Tab overview (light and dark): count button, full screen two column grid, current tab ringed, group header, badges, thumbnails (non image data refused), search, recently closed, close button, swipe to close, long press menu over the grid, Private side and +, tap to switch, host Back; The Windows toolbar with the Android adapter: no script errors at phone, dark and tablet sizes; tablet portrait and landscape, Chromebook 1366x768 and a 600 px window, 1920x1080: no overflow, address field usable, toolbar height reported; YouTube quality rows in the Streams panel send the spec URL; viewport; desktop controls hidden; `window.ipc` cannot be replaced; drawers, address field, shortcuts and permission prompt send the right commands; the page script with the Android shim: token on every message, class and id report, host CSS applied, channel not replaceable, mute |

Last run 2026-12-11 (1.1.3 code, CI on main): 98 JVM test cases in the source, all passing or skipped (live network checks may be skipped), 117 of 117 UI checks, lint 0 errors.

## Not automated

Desktop Chromium is not Android System WebView: WebView specific behaviour (WebMessageListener,
document start scripts, profiles, downloads, insets) is only verified by compilation and lint
until it runs on a device.

## Device checklist (Stage A acceptance)

Record device, Android and WebView versions.

- [ ] Toolbar matches the Windows UI at phone width, light and dark; status bar and keyboard insets correct.
- [ ] Open, switch, pin, group, sleep, close tabs; New Tab page and favorites.
- [ ] Tab overview: count button and Shunno emblem open it; thumbnails match each page (also after scrolling down a page); swipe a card to close; long press menu; Private / Tabs switch; Back and Done close it; bottom bar position; light and dark.
- [ ] Private tab: sign in, close all private tabs, reopen: signed out; normal tabs unaffected.
- [ ] Ad blocking on a news site; Content Blocker panel; element picker hides an element.
- [ ] YouTube: ads cleaned, playback speed; no PiP button on the download pill or in the menu.
- [ ] YouTube download: pill lists qualities; 1080p MP4 and a 1440p/2160p WebM merge and play in the gallery; Opus and AAC audio play; pause, kill app, resume (fresh URLs); pasted youtu.be link; age restricted video shows YouTube's reason.
- [ ] Background play: play a YouTube video, switch tab: audio continues; switch back: video in sync; home button and screen off: continues; lock screen pause and play; Close stops it; Background Play off: pauses.
- [ ] Long press a link: menu; open in new tab stays in the background.
- [ ] Mobile Site off on a site: desktop layout loads once, no flicker; on again: mobile layout.
- [ ] Bottom mode: Menu, Downloads, bookmark star and the search engine logo open upward, caret pointing at the button.
- [ ] Home gesture while a video plays (Android 12+): the app goes to the background, no PiP window; audio continues with Background Play on.
- [ ] Private tab button: opens a private tab, or (old WebView) a dialog explaining why not.
- [ ] Controls, 📍 Address bar, Bottom: toolbar moves to the bottom, page fills above it, Controls panel opens above the toolbar; Top restores it; the choice survives a restart.
- [ ] Tap a video on a video site: download pill; the pill lists streams; HLS stream saves as MP4 with sound.
- [ ] Vimeo: a non DRM video downloads with sound; a DRM video says it is protected.
- [ ] A search result (DuckDuckGo or Google) to utorrent.com and bittorrent.com: no restart; if the page engine crashes, only that tab shows "This page stopped working".
- [ ] Settings, Diagnostics, Share: report lists device, WebView version, recent errors.
- [ ] `http://neverssl.com`: HTTPS warning and continue; `https://expired.badssl.com`: no bypass.
- [ ] Airplane mode: offline page; network back: page reloads.
- [ ] Large download with 16 connections: segment bar, pause, kill app, resume, open, SHA-256 shown.
- [ ] HLS stream from the Streams list; DASH merge.
- [ ] Save a password, fill it, reveal (device lock asked).
- [ ] Camera permission prompt on a video call site.
- [ ] Split view, New Window, Little (adjacent window) on a tablet.
- [ ] Chromebook: free resize from phone to full width, mouse right click link menu, keyboard shortcuts (Ctrl+T, Ctrl+W, Ctrl+K), touchpad scroll.
- [ ] Back gesture closes drawers, then goes back, then leaves the app.
- [ ] Check for Updates against a test release signed with the same key.
