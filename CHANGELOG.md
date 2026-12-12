# Changelog

## 1.1.13 (2026-12-12)

### Changed
- Choices (Bar, Idle tabs, Every, the download settings, the bookmark folder) open Shunno's own
  pop-up instead of Android's system list: the same text size as the menus, a check on the
  current item, opening from the control. (Android drew its list with system sized text.)
- The Back gesture or button steps back one level: from a choice pop-up, from a submenu (Tabs and
  Windows, Privacy and Security, Settings) to the main menu, and from a panel opened from the menu
  (Downloads, Bookmarks and History, Content Blocker, Site Permissions, Passwords) to the menu
  page it came from. Only from the main menu does it close the menu.
- One type scale in every sheet: titles 15/600, section headings 13/600, captions 11/600 in
  capitals, labels 13, buttons 12.5/600, notes 12 (they ranged from 10.5 to 13 px). The search
  engine list and the Command Palette use the same label size.
- No emoji before section headings and button words (the tiles had none).
- Command Palette: the same names as the menu (Split View, Save as PDF, Page Screenshot,
  Duplicate Tab, Clear Site Data, Window Beside, Full Screen, ...) without Windows terms such as
  PrintToPdf or F11; no Extensions entry (Android has none); the search field no longer says
  "Esc to close".

## 1.1.12 (2026-12-12)

### Changed
- Settings and the other long sheets (Privacy and Security, Content Blocker, Downloads, Bookmarks
  and History, Site Permissions, Passwords) take about half the screen and scroll inside. The main
  menu and Tabs and Windows keep their full size.
- Search engines two per row: name and Use or Active. A tap on the name shows the address and the
  delete button, on a full row; it stays open while the list updates.
- Long notes on one line, a tap shows the whole text: User Scripts, Diagnostics, and the notes at
  the end of Content Blocker, Site Permissions and Passwords.
- Content Blocker: the eleven filter lists as switch tiles, two per row (six rows), with short
  names (full names stay in the tooltip and the switch's label); the group headings are left out.
  Auto Update and its interval share one row.
- More space between the Settings sections.

## 1.1.11 (2026-12-12)

### Changed
- Compact menus: every sheet (menu, its pages, Downloads, Bookmarks and History, Content Blocker,
  Site Permissions, Passwords) is at most 372 px wide with tighter padding; rows are 40 px tall
  (before 46 to 52), tiles 54 px (before 68), smaller site card, zoom stepper and switch. The
  emoji before switch names are left out.
- A tap anywhere on a switch tile or filter list row flips its switch (before: only the switch).
- Apple style motion: the sheet springs open from its button with a slight overshoot and shrinks
  back into it when closed; menu pages slide in from the right edge and back from the left, as in
  iOS navigation; the sheet's height follows the new page smoothly; tiles scale down a little when
  pressed. Reduce Motion (Android "Remove animations") turns these off.
- A tile with a value that does not fit half a row (Playback Speed 1.0×) takes a full row instead
  of pushing its whole grid to one column.

## 1.1.10 (2026-12-11)

### Fixed
- Tile grids in the menu (Settings, Tabs and Windows, Privacy and Security, Content Blocker lists)
  measure their names: when a phone's font is wider and a name would be cut, that grid uses one
  column instead. (1.1.9 cut one name by a pixel with the fonts on the CI machine.)

## 1.1.9 (2026-12-11)

### Changed
- Downloads are saved straight to the Download folder (before: Download/Shunno). A folder inside
  Download can still be set in the download settings.
- Menu sheets are as wide as the screen allows (up to 560 px). Switch and action tiles are two per
  row where the names fit on one line, one per row on narrow phones; every name is on one line.
  Shorter names on the tiles: Faster Downloads, Open Links Beside, Link Preview, Darken Sites,
  Sleep Other Tabs, Content Blocker. The emoji before switch names are left out on phones.
- Content Blocker: filter lists two per row where they fit; a lone list spans the row.
- Panels opened from the menu (Downloads, Bookmarks and History, Content Blocker, Site
  Permissions, Passwords) have "‹ Menu", back to the menu page they came from.
- Bookmarks and History fills the sheet's width.
- Desktop wording replaced: the empty Bookmarks list no longer points to a star in the address
  field or Ctrl+D; the Content Blocker and Site Permissions notes name the Android places;
  keyboard hints such as "(Ctrl+N)" are left out of visible text.

### Fixed
- After moving the bar from the bottom back to the top, every sheet (menu, Downloads, Bookmarks)
  stretched to the bottom of the screen, mostly empty.
- Lone last tiles were placed wrongly when a hidden switch (Auto-PiP) was in the grid.

## 1.1.8 (2026-12-11)

### Changed
- The menu button has Shunno's three dots again.
- Submenus as tiles, two per row (three when the menu is wide enough): Settings switches, Tabs and
  Windows actions, Privacy and Security actions and this site's switches. A lone last tile spans
  the row.

## 1.1.7 (2026-12-11)

### Changed
- The search engine button is back at the start of the address bar, always shown and changeable
  (its list opens right under the bar). The menu button moved out of the address bar to the right
  end; the Tabs button sits before it and shows the number of open tabs (private tabs counted
  separately in a private tab).
- Editing the address on a phone: the round buttons give way to the field and a Cancel button,
  which restores the address.

### Fixed
- A swipe on the address bar that the system cancelled (a scroll took over) still switched tabs.
- A second swipe before the host had switched repeated the switch, or opened a second new tab.
- The Tabs button's label counted all tabs while its badge counted only tabs of the current kind.

## 1.1.6 (2026-12-11)

### Changed
- Toolbar after Safari's compact tab bar: a round Back button, one address pill (menu button on the
  left, the site name in the middle, Reload on the right) and a round Tabs button. Forward appears
  only when the page can go forward; Downloads only while downloads run. A private tab turns the
  pill dark. Bookmark and Bookmarks and History moved into the menu.
- No tab strip at any width (tablets and BlueStacks included). Swipe left along the address pill for
  the next tab (past the last one a new tab opens), right for the previous one; swipes stay among
  private or normal tabs.
- Menu redesigned in Shunno's own layout instead of a copy of Safari's list: this site (name and
  blocked ads and trackers, opens Privacy and Security), four tiles (Share, Bookmark, Find, Reader),
  Page Zoom and a Desktop Site switch, then Downloads, Bookmarks and History, Full Screen, and
  Tabs and Windows (now with Reopen Closed Tab), Privacy and Security, Settings.
- The host state carries can_go_back and can_go_forward.

## 1.1.5 (2026-12-11)

### Changed
- Tab overview after Safari on iOS 26: round Search and More buttons at the top (search opens a
  field with Cancel), cards with large rounded corners, a light close button and the title left
  aligned under the card, a New Tab card labelled Start Page, and a floating bottom bar with +,
  Private | N Tabs and a blue check for Done. More offers Recently Closed Tabs and Close All Tabs
  (asked again before closing).
- The "…" menu is Safari's page menu: one list with icons in groups (Share, Add to Bookmarks,
  Bookmarks and History; Find on Page, Page Zoom with − / % / +, Show Reader, Request Desktop or
  Mobile Website; Tab Actions, Privacy and Security, Settings; Hide Toolbar). Submenus slide in with
  Back. Settings shows every switch as a one-column list row (no labels cut off).
- New host messages: SHARE_PAGE (system share sheet) and CLOSE_ALL_TABS.

## 1.1.4 (2026-12-11)

### Changed
- Tabs follow Safari on iPhone: on a phone width there is no tab strip; the toolbar has Safari's
  tabs button (two squares) before More. Tap opens the tab overview; long press offers Close This
  Tab, New Private Tab and New Tab. Wider windows (tablets, BlueStacks in landscape) keep the strip,
  as Safari on iPad does.
- Tab overview: two cards per row on a phone, with Safari's card shape; a New Tab card shows a small
  Start Page (emblem and Favorites) instead of a bare icon.
- Download settings: back inline under the link field as in 1.1.2 (the list stays visible), now one
  compact Cupertino block: Connections, Start, At once, Speed and When done as captioned pull-down
  pickers; one "Save to Download / folder" row with Set and reset; the batch hint and More
  (DASH merge, CSV export) in a footnote line. Replaces 1.1.3's separate Download Settings page.
- Download filters are an iOS segmented control with short labels: All, Active, Done, Paused, Failed.

## 1.1.3 (2026-12-11)

### Added
- Tab overview in the style of Safari on iPhone: the tab count button at the end of the tab strip
  (or the Shunno emblem) opens a full screen grid of tab cards with page thumbnails, the title under
  each card and a close button on it; swipe a card sideways to close it, long press for the tab
  menu (pin, groups, move, mute). Tab groups have a header that collapses them. A search field
  filters tabs and recently closed tabs. The bottom bar has New Tab, a Private / Tabs switch and
  Done. Thumbnails are small JPEGs kept in memory only and dropped when the tab closes.

### Removed
- Picture-in-Picture. Music and video still stopped in PiP after the 1.1.2 fix and a later fix that
  was never released (reported on a device), so PiP is gone: no PiP in the manifest, no menu PiP button, no Auto-PiP
  setting, no PiP button on the download pill, no PiP on the home gesture. The PiP-only page
  changes are gone too (the page's own `pause()` is no longer refused; YouTube's `hidden` and
  `visibilityState` are no longer masked). Background play with the screen off or the app in the
  background is unchanged, as are the lock screen controls. Settings saved with Auto-PiP on are
  read without it.

### Changed
- Media notification redesigned after iOS Now Playing: title, then channel or artist, with the site
  as the source line; artwork with rounded corners; filled rounded backward, play, pause and
  forward glyphs; no timestamp; Close only in the expanded view, and as a custom action in the
  Android 13+ media player.
- Downloads panel redesigned as iOS-style grouped lists. The main view is the link field, the
  filters and the list. The sliders button opens Download Settings in their place (Done goes back):
  New downloads (connections per file, start time, batch link hint), Queue (downloads at once,
  speed limit, when all finish), Save to (folder inside Download, reset to Download/Shunno) and a
  closed Advanced group (export CSV, DASH video and audio merge). Same options, same defaults;
  Downloads always reopens on its main view. Done in the Android adapter, chrome.html unchanged.
  The "32 connections" choice is no longer offered: Android caps a file at 16, so it downloaded
  with 16.

### Not verified
- On a device: everything above (no Android device or emulator here); CI runs lint, unit tests,
  builds and the Chromium UI tests.

## 1.1.2 (2026-12-05)

### Fixed
- Media notification: Previous and Next buttons (the page's own media session handlers, else
  YouTube's buttons, else 10 s back and forward), a progress bar that can be dragged when the
  length is known, and the video's artwork, title and channel from the page (artwork is fetched
  like a download; nothing for private tabs).
- Picture-in-Picture on YouTube: Play played for a moment and stopped. YouTube pauses when its
  window loses focus, which it does in PiP; while in PiP the page now sees a visible, focused
  document, and a pause by the page within 3 s of Play is undone (twice at most).
- Adding a search engine: the result is shown as a message (a refused address looked like nothing
  happened). Addresses without https://, with http:// or ending in "=" are accepted; a bare site
  name is refused with an example.

## 1.1.1 (2026-12-04)

### Changed
- App icon: the Windows mark (same ring geometry, opening and yellow dot as `make_icon.py`);
  the dot was white and the ring smaller.

### Security and privacy (second audit round; see docs/SECURITY.md)
- Hosts written with leading zeros or in short or numeric form (`012.0.0.1`, `127.1`,
  `2130706433`, `0x7f.1`) are never public: the system resolver reads them as other addresses
  (`012` is octal 10).
- Private tabs: failed private downloads stay out of the queue file and diagnostics; three more
  diagnostic lines skip private tabs; captured YouTube streams and SABR marks are kept per profile
  and cleared with private data; Vimeo answers are dropped when their tab closes.
- The download queue is written on one background thread (it was written from three threads at
  once and on the UI thread); other settings files are written in order off the UI thread.
- Vimeo playlists: redirects checked like downloads, at most 4 MB read while reading.
- YouTube's in-page request helper accepts only `/youtubei/` paths.
- Referer: full on the start host, origin on another host, none from https to http (also HLS).

### Fixed
- A vimeo.com page in the tab itself (not a frame) now hands over its video config.
- Bottom mode: Add to Favorites on the New Tab page opened above the screen.
- Full screen video inside Peek was covered by the Peek box.
- `example.com,~shop.example.com##.ad`: the excluded subdomain keeps the element.
- Turning ad blocking off for a site in another tab now also removes its scriptlets here.
- Reset Settings rebuilds open pages (their per site table was the old one).
- A private download that cannot resume shows as Failed (it showed an unknown state).
- YouTube solver: cache files written whole; a failed load is reported.
- Saved passwords keep the port when the address has unescaped characters after it.
- Automatic update check at most once a day (was every start).
- No unused offline page script or repository metadata in the APK; release.yml validates the
  Gradle wrapper, runs lint and checks the 1 MB size budget like CI.

## 1.1.0 (2026-12-04)

Interface and page script synced from Shunno Browser for Windows v2.48.0 (was v2.38.0).

### Added
- Menu regrouped as on Windows: This page, Your data, Privacy, Tabs and windows, Appearance,
  Settings. On a phone Find, Reader, Save, PDF, Full screen and Sleep stay as buttons.
- Keyboard shortcuts as in Chrome: Ctrl+S save page, Ctrl+Shift+S sleep background tabs, Ctrl+H
  history, Ctrl+Shift+O bookmarks, Ctrl+Shift+A search tabs, Ctrl+P PDF. The shortcut list shows
  in the menu only when a hardware keyboard is attached; Ctrl+/ opens it.
- Reset Settings (Settings group).
- Bangs in the address field: `!yt cats`, `cats !w`, `!gh` (24 sites; the query goes only there).
- Scriptlet filter rules (`site##+js(...)`) with the Windows implementations, `#@#+js` exceptions
  and cosmetic exceptions (`site#@#.selector`).
- Fanboy's Annoyance List counts as containing the Cookie and Social lists; new installs check
  lists every 4 days.

### Fixed
- Address field: a long address ran past the field's end under the Bookmark button. The field
  clips it and ends it with an ellipsis while not being edited.
- Bottom mode: the bookmark popup grows upward (New Folder) instead of over the toolbar.

### Security and privacy (review of an external audit; see docs/SECURITY.md)
- Downloads, size probes and HLS fetches check every address and every redirect against the local
  network, including what a name resolves to. A page reported address with a line break is not a
  URL; a Streams row downloads exactly one address (no line splitting or `[1-100]` expansion).
  After a redirect to another host only the page's origin is sent as Referer.
- Private tabs: a Block answer is no longer saved to disk; "Open in Private Tab" without profile
  support explains instead of opening a normal tab; closing the last tab when it is private wipes
  private data at once; third party cookie setting applies to the private profile; private
  downloads are not written to the download queue file and never use normal cookies; YouTube
  answers and tokens of private tabs are kept apart; diagnostics record nothing from private tabs.
- Password vault: a vault that fails to open is read again before saving and, if still unreadable,
  kept aside instead of overwritten. Saved passwords are scoped by port (localhost:3000 and :8080
  are different).
- Ad blocking: exception rules limited to resource types are skipped (they allowed every type);
  block rules limited only to ping, beacon, websocket, webrtc, font, media, object or other are
  skipped.
- A syntax error in one user script no longer stops Shunno's page script (each script is
  registered on its own). User script hashes are cached instead of read on every toolbar update.
- Top level `data:` navigations from pages are refused.

### Fixed (from the same review)
- Filter list settings are synchronized; list downloads run one at a time.
- Site switches (JavaScript, images, desktop site) apply before a restored page loads.
- Background play off stops the lock screen player; Auto PiP applies at once.
- A panel opened with a shortcut in full screen is shown.
- A window that never started no longer empties the saved tabs.
- Camera and microphone together need both Android permissions.
- The popup probe no longer fetches the popup address itself.
- The YouTube solver fails at once when its renderer dies (was a 60 s wait).
- HTTP 416 on the download size probe retries without a range; HLS retries can be cancelled.
- YouTube answers are read with the size cap applied while reading.
- Foreground service start races (download and media notifications); the media notification uses a
  play icon.
- Bookmark and password imports run off the UI thread; update checks run one at a time.
- release.yml installs Android platform 37.2 and checks the tag before building.

## 1.0.9 (2026-11-28)

### Fixed
- Flicker when opening Menu, Downloads or the bookmark popup: the toolbar view was resized from bar
  height to full window for every popover (in bottom mode it grew upward, so the bar jumped). It
  now always covers the window and never resizes; touches, mouse and hover outside the bar pass
  through to the page while no popover is open.
- Bottom mode: the bookmark popup opened at the top of the screen (it was placed while the view
  was still bar sized). It now opens just above the bookmark button, like Menu.
- Squeezed tabs after closing a tab on a touch screen: the strip held tab widths until the mouse
  left it, which a finger never does. Widths are released 1.2 s after the last close.

## 1.0.8 (2026-11-28)

### Changed
- Address bar at the bottom: Menu, Downloads, Library, the bookmark popup and the search engine
  menu open upward from their button, with the caret pointing down at it (Firefox style).
- Controls rearranged for a phone: actions in an even 3 column grid; "Address bar" and "Auto
  close" share one row; card order Controls, Site, Search Engines, User Scripts, Diagnostics.
- User Scripts card explains what a user script is; its button reads "Add Script".
- Picture in Picture: a play/pause button in the PiP window; a video that was playing is resumed
  if the site pauses it while the window shrinks.
- YouTube: a YouTube page address sent to the downloader (link menu, paste box) downloads the
  video at the best quality offered instead of the page's HTML; downloads started from the
  stream list are named after the video. When YouTube offers only the combined file (usually
  360p), the chooser says so.
- Private tab: when Android System WebView cannot keep private data apart, a dialog explains it
  and offers Google Play, instead of a note hidden in Controls.

### Removed
- Bing: removed from the search engines for good (also from saved lists; cannot be added back).

## 1.0.7 (2026-11-27)

### Added
- YouTube: TubeMate's method, learned from the TubeMate 3.4.20 APK the owner supplied (strings and
  bytecode read; none of its code is copied). TubeMate reads the YouTube page player's own answer
  (`getPlayerResponse()`), unscrambles its addresses with YouTube's player script, and adds the
  proof of origin token (`pot`) taken from the page player's own media requests. Shunno now does
  the same as its first step whenever the token is known, and as its last step otherwise. It
  makes no separate player request, so YouTube's "not a bot" check on such requests does not
  apply. The diagnostics log records how many of the page's formats had plain, scrambled or no
  addresses, and whether a token was found.
- The addresses are unscrambled with the TV script of the page's player build: checked against
  player b485e332, its phone page script and TV script give identical answers, while the desktop
  page script fails in the solver.

### Not solved
- When the page plays only SABR, its answer holds no file addresses and its token travels in the
  request body: this method then fails like the others (TubeMate included).

## 1.0.6 (2026-11-27)

### Added
- Address bar position: Controls, 📍 Address Bar, Top or Bottom. Saved with the global settings.
  In bottom mode the page area ends above the toolbar and panels open upward from it.

### Removed
- The floating download button at the bottom right. The page download pill (tap a video) and
  the Downloads panel remain the ways to start a download.

## 1.0.5 (2026-11-27)

### Fixed
- Tapping a YouTube result on Bing closed the app (owner's recording): Bing opens results in a new
  window, and Shunno handed Chromium a fully set up page WebView to adopt as that window, which
  ended the app on Android System WebView 131. New windows now go to a bare, never shown WebView
  that only reports the address, which then opens as an ordinary new tab. Trade off: the new tab
  has no `window.opener` link to the page that opened it.

## 1.0.4 (2026-11-27)

From the owner's 1.0.3 diagnostics and screen recording:
- YouTube refuses all four separate requests on the owner's connection while not signed in
  (VISIONOS and TV, through the page and directly), and the page player uses SABR (no file
  addresses). The download error now offers "Sign in to YouTube"; the log records whether a
  YouTube sign in was used for each page request.
- The Bing crash leaves no Java stack trace (the app process ends a few seconds after the results
  load). At the next start Shunno now logs Android's record of why the previous process ended
  (native crash with library names and abort message, memory kill, and so on).
- Android System WebView older than 138 (the owner runs 131, from November 2024): a one time
  prompt to update it in Google Play.
- The player stream log line skips pings (`generate_204`) and records the first media request.

## 1.0.3 (2026-11-27)

### Fixed (from the owner's 1.0.2 diagnostics)
- The page pill's "this video" row still took the old path (the page URL matched the pasted link
  rule first) and failed with YouTube's "not a bot" answer; it now opens the quality list.
- Diagnostics missed the player's media requests when they carried no format id (SABR).

### Added
- YouTube TV client (`tv_samsung`, yt-dlp's default) as the second client: sent through the YouTube
  page with the user's own YouTube session when signed in (SAPISIDHASH header, as YouTube's own
  pages send), otherwise without; its signature and `n` challenges are solved by yt-dlp's EJS
  solver running YouTube's TV player script in a hidden WebView. Verified end to end against live
  YouTube on the JVM (node running the same solver files): 27 formats, ranged downloads.
- The solver WebView handles renderer loss (a missing handler would end the app).

## 1.0.2 (2026-11-27)

### Fixed (from the owner's diagnostics)
- YouTube answered "Sign in to confirm you're not a bot" to Shunno's separate player request on the
  owner's connection (page and direct). Shunno now falls back to IDM style capture: the page's own
  player (which passes YouTube's checks) is switched to the chosen quality, the file addresses it
  requests are recorded, and the whole files are downloaded with the segmented engine and merged.
  Videos streamed with SABR (YouTube's newer protocol, no file addresses) are reported as such.
- YouTube pages are told AV1 is unsupported (as the h264ify extension does): Android 13's muxer
  cannot write AV1, so captured streams are VP9 + Opus (saved as WebM) or H.264 + AAC.
- Diagnostics record how the page player fetches media (method, SABR, parameters present).

## 1.0.1 (2026-11-27)

### Fixed (device test, third round)
- Background play stopped after leaving the app: m.youtube.com starts videos muted, and the
  unmute (a volume change, not a new play) was never seen, so the video counted as silent, no
  media service started, and Android froze the app. Media state now follows play, pause and
  volume changes; YouTube also never learns it is hidden or unfocused (as in Brave).
- A page calling window.close() on the last tab closed the browser; it now leaves a start page.
  The close is deferred (closing inside the page's own callback can crash the engine).
- Every page callback, including the network thread request handler, logs an error instead
  of closing the app.

### Changed
- YouTube, TubeMate style: the download button and the pill's "this video" row open a quality
  list; errors show in a dialog with Share Diagnostics. Best quality is the highest H.264 MP4
  (every phone can merge and play it). Downloads reuse the page's recent player answer and ask
  YouTube again once when a media URL is refused.
- Direct download link: releases carry `ShunnoBrowser.apk` (signed release build).

## 1.0.0 (unreleased)

Rebuilt to the owner's direction: same features and interface as Shunno Browser for Windows
v2.38.0, APK under 1 MB.

### Fixed (device test, second round)
- Turning off Mobile Site reloaded forever (flicker, page never loaded): the user agent was set
  twice on every page start, and WebView restarts a load whenever it changes.
- Picture-in-Picture did nothing: the web PiP API does not exist in WebView, and full screen
  without a tap is refused. PiP now uses Android PiP with the page video filling the window
  (toolbar, auto PiP) or Chromium's full screen player (pill button); Android 12+ enters PiP on
  the home gesture while a video plays.
- The download pill never appeared on phones (it opened on mouse hover): a tap on a video now
  shows it, and a floating download button appears on pages with media.
- A page that crashed the page engine restarted the whole browser in a loop: all WebViews share
  one renderer, and the toolbar's handler recreated the activity, which reopened the page. Only
  the toolbar is rebuilt now, and the crashed tab shows "This page stopped working".
- Vimeo saved the HTML page: Vimeo videos are now read from the player's own config (MP4 files or
  HLS with separate audio); DRM protected Vimeo videos are reported, not attempted. Streams
  panel rows are limited to files, media and resolvable video pages; a media row answered with
  a web page fails with an explanation.
- Muted autoplay clips no longer count as playing media (no background play, no notification).
- Media service: foreground immediately, so play then pause cannot crash the app.

### Added (second round)
- YouTube: player request sent through the YouTube page first (Chromium network stack), then
  directly; HLS fallback when YouTube offers no plain formats; failures appear in Downloads with
  YouTube's reason.
- HLS downloads fetch 6 segments in parallel, include separate audio renditions, and are
  remuxed to MP4 without re-encoding (raw stream kept when the phone cannot remux).
- Long press or right click link menu; Diagnostics card in Controls (crash and error log, shared
  only on request).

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
  Windows host. Release APK: 339 KB (debug APK 2.4 MB, not shrunk).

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
