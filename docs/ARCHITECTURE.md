# Architecture

## 1. Views

```
MainActivity (one per window; WindowActivity for extra windows)
 ├─ pageArea      page WebViews (active tab, plus the split view peer)
 ├─ peekBox       Peek preview WebView
 ├─ chrome        toolbar WebView: assets/windows/chrome.html (the Windows UI), transparent
 └─ fsBox         full screen video
```

The toolbar view (`ChromeWebView`) always covers the whole window and is never resized for
popovers (resizing made the screen flicker). While no popover is open, touches, mouse and hover
outside the bar band (height reported by the UI as `CHROME_H`, top or bottom) pass through to the
page. Pages sit beside the bar band. Full screen hides the toolbar unless a panel is open. The
Peek box draws above the toolbar by its elevation.

Per navigation the host registers the site's scriptlet rules (`site##+js`) as an origin limited
document start script (`installScriptlets`), as Windows does with its per navigation script.

## 2. Protocol (identical to Windows)

| Direction | Windows | Android |
| :--- | :--- | :--- |
| UI → host | `window.ipc.postMessage("CMD:arg")` | Same call. `adapter.js` binds `window.ipc` to a `WebMessageListener` object that exists only for the toolbar's origin (`https://appassets.androidplatform.net`) |
| Host → UI | `renderChromeState(ChromeSnapshot)` plus `window.__*` calls | Same JSON fields (`MainActivity.snapshot`) and calls |
| Page → host | `chrome.webview.postMessage(TOKEN + "\|" + msg)` from content_guard | `page_shim.js` provides `chrome.webview.postMessage` on a `WebMessageListener`; the host accepts only the top frame and only with the launch token |
| Host → page | `ExecuteScript` | `evaluateJavascript` |

Page scripts are installed with `addDocumentStartJavaScript`, so content_guard runs before page
scripts, as with WebView2's `AddScriptToExecuteOnDocumentCreated`.

## 3. Host modules (`app/src/main/java/.../host`)

| File | Windows counterpart | Role |
| :--- | :--- | :--- |
| `MainActivity.kt` | `main.rs` | Tabs, layout, snapshot, ~150 toolbar commands, page messages, permissions, files, back, keyboard |
| `Pages.kt` | `create_tab_webview` | Tab model, WebView clients: blocking, stream sniffer, navigation policy, errors |
| `Store.kt` | `state.rs` | Settings, site policies, bookmarks, history, groups, session (atomic JSON files) |
| `Blocker.kt` | `blocker.rs` | Lists, My Filters, status texts, picker rules, compiled cache |
| `Downloads.kt` | `downloader.rs` | Queue, schedule, concurrency, speed limit, duplicates, segment bar, SHA-256, MediaStore output |
| `MediaJobs.kt` | FFmpeg paths | HLS (AES-128, fMP4) and DASH merge with MediaMuxer |
| `Passwords.kt` | `passwords.rs` | Vault (Keystore AES-GCM), offers, CSV import |
| `Permissions.kt` | `permissions.rs` | Per origin decisions and prompts |
| `UserScripts.kt` | `userscripts.rs` | SHA-256 approval, @match guard |
| `Updater.kt` | `updater.rs` | GitHub release check, signature match, Android installer |
| `DownloadService.kt` | n/a | Foreground service while downloads run |
| `Support.kt`, `SystemBars.kt` | `sanitizer.rs`, `https_guard.rs` | URL handling, internal pages, links to apps, system bars |

`core/` (pure Kotlin, JVM tested) holds the URL resolver, sanitizer, HTTPS policy, filter engine
and download engine.

## 4. Data flow examples

**Typing an address:** UI sends `NAV:text` → `Support.sanitizeUrl` (Windows rules) →
`prepareNavigation` (tracking removal, HTTPS-Only, site flags) → `loadUrl` → page events update the
tab → snapshot → `renderChromeState`.

**A blocked request:** WebView network thread → `PageClient.shouldInterceptRequest` →
`Blocker.shouldBlock` → empty response, counter → toolbar shows the count.

**Element hiding:** content_guard sends `COSMETIC:{url,classes,ids}` → `FilterEngine.cosmeticCss`
(site rules + generic rules for those names) → `__shunnoApplyCosmetic(css)`.

**A download:** WebView `DownloadListener` or the floating pill (`FLOAT_DL`) → duplicate check →
queue → probe (Range 0-0) → up to 16 segments written into a pending MediaStore item → published
→ SHA-256 → notification.

## 5. Size

| Part | In APK |
| :--- | :--- |
| Code (classes.dex, compressed) | 195 KB |
| Windows UI (chrome.html) | 54 KB |
| Page script, Readability, reader | 32 KB |
| Resources, manifest, icons, adapter | 17 KB |
| **Total release APK** | **436 KB** in 1.1.3, unsigned CI build (YouTube challenge solver 158 KB uncompressed) |

## 6. Measurements (JVM 21 desktop, not a phone)

| Measure | Value |
| :--- | :--- |
| EasyList + EasyPrivacy + Peter Lowe: rules | 139,479 (110,857 network, 23,479 element hiding, 5,143 skipped) |
| Parse from text | 920 ms (once per list update) |
| Compiled cache load | 35 to 105 ms |
| `shouldBlock` per request | 5.5 to 11 µs |

## 7. Performance notes

- One toolbar render per change; identical snapshots are skipped (as on Windows).
- Background tabs keep their WebView until slept or archived; sleeping releases it.
- A background tab that is playing (at most 2) stays attached behind the visible page at alpha 0:
  Chromium keeps it "visible" so media continues, and the renderer skips drawing it. `PageWebView`
  keeps reporting a visible window while its tab plays; `MediaService` (mediaPlayback foreground
  service, platform MediaSession) keeps the process alive with lock screen controls.
- YouTube resolver order (`host/YouTubeResolver.kt`): (0) the page's own player response
  (`getPlayerResponse()` of the page player, TubeMate 3.4.20's method, read from its APK strings
  and bytecode, no code copied): its addresses are unscrambled with the TV script of the page's
  player build and get the proof of origin token (`pot`) the page player sent with its own media
  requests. It runs first when that token is known, last otherwise. (1) VISIONOS, through the
  page then directly. (2) TV_SAMSUNG with the user's session when signed in. (3) Capture of the
  page player's own media requests. All of these fail when the page plays only SABR (no
  addresses, the token sits in the request body).
- Download engine choice: TubeMate style extraction where the site hides its files (YouTube:
  the player streams SABR chunks, not files; Vimeo: config from the player), IDM style detection
  plus segmented transfer everywhere else. HLS: `core/media/Hls.kt` (master with separate
  audio, DRM detection), 6 parallel segment requests, part files in `files/hls`, lossless
  remux with MediaExtractor and MediaMuxer.
- Renderer crashes: all WebViews share one renderer process. The toolbar is rebuilt in place;
  crashed tabs show an internal page instead of reloading (no crash loop).
- YouTube: `core/youtube/YouTube.kt` (pure Kotlin: id parsing, player request, format parsing,
  quality list) and `host/YouTubeResolver.kt` (one POST per watched video, 30 minute cache).
  Download jobs carry `watch?v=ID#shunno-yt=<itags>` and resolve fresh media URLs at every start,
  then reuse the segmented engine (8 connections per googlevideo file) and the DASH merge.
- The download ticker runs every 500 ms only while downloads are active.
