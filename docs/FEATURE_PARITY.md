# Feature parity with Shunno Browser for Windows v2.48.0

The Android edition runs the Windows interface (`ui_chrome.rs` CHROME_HTML) and page script
(`content_guard.js`) unchanged; the Android host answers the same commands. **Same** means the
Windows behaviour is reproduced. **Adapted** means Android needs a different mechanism (described).
**Not possible** means Android or its WebView offers no way to do it (reason given).

## Tabs and windows

| Feature | Status | Android |
| :--- | :--- | :--- |
| Tab strip, Chrome style widths, drag to reorder, close, New Tab, private tab buttons | Different | No tab strip on Android (Safari): Tabs button and tab overview; swipe along the address bar to switch tabs (`android/toolbar.js`). No drag to reorder |
| Pin, duplicate, reopen closed (15), tab search, recently closed list | Same | |
| Tab overview (grid of tab cards) | Android only | Safari style grid with thumbnails, swipe to close, search, Private / Tabs switch (`android/tabgrid.js`) |
| Tab groups: new, add, ungroup, rename, colour, collapse, close | Same | |
| Private tabs | Same | Isolated WebView profile, wiped when the last private tab closes and at every start |
| Mute tab | Adapted | WebView has no mute switch: page media elements are muted (Web Audio is not) |
| Sleep inactive tabs | Same | WebView released, history kept, rebuilt on selection |
| Close unused tabs after N hours | Same | |
| Split view | Same | Side by side at 600 dp and wider, stacked on narrow phones |
| New Window | Adapted | A separate Android window (own task; split screen or freeform where available) |
| Move tab to new window / to another window | Adapted | The page reloads in the target window (WebView state cannot move between windows) |
| Little Shunno | Adapted | Opens a second window next to the current one (split screen) |
| Peek (Shift+click) | Same | Needs a hardware keyboard |
| Command palette, keyboard shortcuts | Same | Hardware keyboards (tablets, Chromebooks, DeX) |
| Caption buttons, window snapping, drag to move window | Not possible | Android manages windows; hidden by the adapter |

## Browsing

| Feature | Status | Android |
| :--- | :--- | :--- |
| Address field, search engines (add, remove, choose) | Same | |
| HTTPS-Only with warning page and one time continue link | Same | |
| Tracking parameter removal, AMP to canonical | Same | |
| Offline page with automatic retry | Same | Retries when Android reports a validated network |
| Reader mode and its preferences | Same | Readability + reader.js from Windows |
| Find on page with match count | Same | |
| Zoom | Adapted | Text zoom (WebView has no page zoom factor API) |
| Full screen | Same | |
| Print to PDF | Same | Android print dialog, Save as PDF |
| Capture screenshot | Adapted | Visible area, saved to Pictures/Shunno |
| Save page as HTML | Same | Download (or the chosen folder inside it) |
| Dark mode (UI and prefers-color-scheme) | Same | |
| Darken all sites | Same | Algorithmic darkening (needs a recent WebView) |
| Set as default browser | Same | Android default browser request |
| Picture-in-Picture | Not on Android | Removed: playback stopped in PiP on devices. The menu button, the Auto-PiP setting and the pill's PiP button are hidden by the adapter and the page shim |
| Background play | Same | Playing tabs stay attached when switched away; media playback foreground service with lock screen controls when the app is in the background |
| Playback speed | Same | |
| Favorites bar, New Tab favorites | Same | |

## Privacy and security

| Feature | Status | Android |
| :--- | :--- | :--- |
| Network ad and tracker blocking, list catalog, auto update interval, Update Now | Same | Shunno's own engine (Windows uses Brave adblock-rust) |
| My Filters, import, export, invalid line report | Same | Files through the Android file picker |
| Element picker (Hide Once, Hide Always) | Same | |
| Element hiding, site specific and generic | Same | Generic rules keyed by the class and id names the page reports, as on Windows |
| YouTube ad cleaning, SponsorBlock, cookie banner rejection, fingerprint shield | Same | content_guard.js |
| Per site controls (Ad Blocker, JavaScript, Images, Mobile Site, YT Ad Clean, Reject Cookies, Fingerprint Shield) | Same | Mobile Site is on by default on Android; off requests the desktop site |
| Block pop-ups | Same | |
| Strict tracking | Adapted | Blocks third party cookies (on by default) |
| Clear site data | Same | Cookies of the site and its origin storage |
| Site permissions with prompt and per site list | Same | Camera, microphone, location, MIDI, protected media; Android asks for its own permission after Shunno's prompt |
| SmartScreen | Adapted | Google Safe Browsing in Android System WebView |
| Message token between page script and host | Same | Plus: only the top frame is listened to, and the toolbar channel exists only for the toolbar's own origin |
| User scripts with SHA-256 approval and @match | Same | Added with the file picker instead of a folder |
| Browser extensions | Not possible | Android System WebView has no extension support; hidden by the adapter |

## Passwords

| Feature | Status | Android |
| :--- | :--- | :--- |
| Offer to save or update, Never for a site, fill from the page menu | Same | |
| Encrypted vault | Adapted | AES-256-GCM, key in the Android Keystore (Windows: DPAPI) |
| Confirm before showing or copying (Windows Hello) | Adapted | Device lock (fingerprint, face or PIN), unlocked for 120 s as on Windows |
| CSV import and Delete CSV | Same | |
| Copy username or password | Same | Password copies are marked sensitive (hidden from the clipboard preview on Android 13+) |
| Clear the engine's saved passwords | Not possible | Android WebView stores no passwords |

## Downloads

| Feature | Status | Android |
| :--- | :--- | :--- |
| Multi connection engine with 206 + Content-Range verification | Adapted | 1 to 16 connections (Windows 32) to limit battery and server throttling |
| Pause, resume, fix link, remove, open, show | Same | Opens through Android; Show opens the Downloads app |
| Duplicate detection (Open, Download Again, Overwrite) | Same | |
| Clean finished, tidy on start | Same | |
| Max concurrent, speed limit, scheduled start | Same | |
| Batch URLs and [01-99] ranges | Same | |
| When done: nothing, open folder, close browser | Same | |
| Save to folder | Adapted | A subfolder of Download (scoped storage) |
| Export list as CSV | Same | |
| Segment bar, SHA-256 of finished files | Same | |
| Floating download pill, stream sniffer, size probing, grab page links | Same | |
| HLS (.m3u8) | Adapted | Built in: variants, byte ranges, fMP4, AES-128; joined without re-encoding. DRM (SAMPLE-AES, Widevine) is refused |
| DASH video + audio merge | Adapted | Android MediaMuxer (MP4 or WebM); fails only for codec pairs Android cannot mux |
| YouTube download through yt-dlp | Adapted | yt-dlp cannot run on Android; Shunno reads the page player's own response and token first (TubeMate's method), then asks YouTube's player API (VISIONOS, then TV_SAMSUNG with the signed in session), then captures the page player's requests; parts are merged with MediaMuxer. Pages that stream only with SABR offer only the combined 360p file. "Best quality" and "Audio" rows work; "Audio as FLAC" saves the original audio (no FFmpeg). Breaks when YouTube changes clients; fixed by an app update. Pausing a YouTube or DASH job restarts that file from zero on resume (single HTTP files resume per segment) |
| FFmpeg and yt-dlp installers | Not possible | Same reason; hidden by the adapter |
| Engine native downloads (takeover off) | Adapted | Android DownloadManager |
| Files generated inside a page (blob:) | Not yet | Planned: page side transfer through the message channel |

## Other

| Feature | Status | Android |
| :--- | :--- | :--- |
| Import from installed browsers | Not possible | Android apps cannot read other apps' data. Import accepts Shunno TXT and the HTML bookmark files Chrome, Edge and Firefox export |
| Export bookmarks | Same | |
| Auto update | Adapted | Latest GitHub release APK, installed only if signed with the same key; Android shows its install screen |

## Windows v2.39.0 to v2.48.0 (Android 1.1.0)

| Windows feature | Android |
| --- | --- |
| Regrouped menu (This page, Your data, Privacy, Windows, Appearance, Settings) | Same groups. Find, Reader, Save, Full screen and Sleep stay as buttons (no keyboard on a phone); Extensions removed; "Windows" is "Tabs and windows". |
| Keyboard shortcut list in the menu | Shown only with a hardware keyboard, Android keys; Ctrl+/ opens it (as Chrome for Android). |
| Ctrl+S, Ctrl+Shift+S, Ctrl+H, Ctrl+Shift+O, Ctrl+Shift+A | Yes, plus Ctrl+P (PDF). |
| Reset Settings | Yes, same scope (keeps bookmarks, history, passwords, cookies, downloads, home shortcuts, approved scripts, My Filters). Also resets the address bar position. |
| Bangs (`!yt cats`) | Yes, 24 of 25 (`!b` Bing left out). |
| Scriptlet rules (`##+js`) | Yes, the same 17 implementations; registered per origin before navigation. Generic `##+js` and `trusted-*` skipped. |
| Fanboy's Annoyance List includes Cookie and Social lists | Yes; filter lists checked every 4 days for new installs. |
| Bookmark popover always hangs from the toolbar | Yes (above the button in bottom mode). |
| YouTube recovery (client variants, anti blocker timer) | Yes, it is part of the shared page script. |
| Page script hardening (own serializer, Proxy hooks, top frame only) | Yes, shared page script. |
| HLS segment cap 256 MB | Yes; every playlist, key and segment address and each redirect is checked against the local network. |
| Arc import, EXE icon, Little Shunno global hotkey | Not applicable. |
