# Security and privacy

## Reporting

Use GitHub security advisories on this repository. Include Shunno, Android and WebView versions.

## Threat model and controls

| Threat | Control |
| :--- | :--- |
| A web page drives the browser through the toolbar channel | The toolbar channel object exists only for the toolbar's origin; the toolbar view never navigates away (all navigations are refused or opened as tabs) |
| A page or framed page forges page messages | Messages need the per launch token; only the top frame is listened to (frames have the object but are ignored) |
| A page makes the downloader reach the LAN or cloud metadata (CORS bypass) | `pageMayTarget`: only public hosts, unless the page is on that host (Windows `page_may_target`) |
| A page saves files or adds filters unasked | Offline page, grab and picker results are accepted only right after the user started that action in that tab |
| Network attacker | HTTPS-Only mode; certificate errors never bypassable; mixed content never allowed; only system CAs |
| Pop ups and app redirects | Pop ups only from a tap (Block Pop-Ups); other apps only after a tap; `intent:` links lose explicit components, selectors and URI grants |
| Address field self XSS | `javascript:`, `file:`, `intent:` typed in the field become searches |
| Password theft from storage | AES-256-GCM vault; key in the Android Keystore, not exportable; never in backups |
| Shoulder surfing / unlocked phone | Showing or copying a password needs the device lock; 120 s window; password clips marked sensitive |
| Download cookies on disk | Not stored: read from the WebView cookie store at request time |
| Malicious update | Only the latest GitHub release APK, only over https from GitHub hosts, only if signed with the same certificate as the installed app; Android's installer shows the confirmation |
| Tampered filter list or cache | Fixed catalog, https only, size limit, content check, atomic writes, cache with SHA-256 key and CRC32 |
| User script changed on disk | Runs only when its SHA-256 is approved; any change needs approval again |
| Site permissions | Asked per origin and kind; private tabs do not inherit Allow; Android's own permission is asked after Shunno's |
| Cloud backup of browsing data | `allowBackup=false`, data extraction rules exclude everything |

## Privacy defaults

Third party cookies blocked, ad and tracker blocking on, fingerprint shield on, cookie banners
rejected, HTTPS-Only on, tracking parameters removed, WebView metrics off, no telemetry, no
accounts. Safe Browsing is provided by Android System WebView (Google).

YouTube downloads: on a YouTube video page Shunno sends player requests to youtube.com (the site
already open) with the page's own visitor id. The first client never carries account cookies. When
YouTube refuses it, the TV client request is made by the YouTube page itself with the user's own
YouTube session if signed in (cookies plus the SAPISIDHASH header YouTube's pages compute; the
session never leaves the page or reaches Shunno's own code). Private tabs never send the session.
The TV player script (2.5 MB, from youtube.com) runs only inside a hidden WebView with network
loads blocked. Private tabs neither reuse nor store the normal session's visitor id. Media URLs are
never stored; jobs keep only the video id and the chosen itags. The quality list is cached in
memory for 30 minutes.

Diagnostics: a local log (300 lines, `files/diag`) of download, YouTube, Vimeo, renderer and
crash events with hosts only (queries and fragments removed); no page content, cookies or
credentials. It leaves the device only when the user taps Share.

Page channel: only the top frame is heard, except `player.vimeo.com` frames sending their player
config. The YouTube request helper exists only on youtube.com pages, under a random per window
name, and only POSTs to same origin paths.

Background play: the media notification shows the page title and site on the lock screen;
for private tabs it shows "Private tab" only.

## Residual risks

- The toolbar channel and the page script run in the WebView's JavaScript; a compromised WebView
  renderer is outside Shunno's control.
- Private tab data is on disk while private tabs are open; a crash leaves it until the next start.
- Third party detection uses a registrable domain approximation without the public suffix list.
- Cosmetic filtering needs JavaScript; pages can undo it.
- `REQUEST_INSTALL_PACKAGES` is declared for the updater; installs still need the user's
  confirmation and the same signing key.
- Downloading from YouTube may breach YouTube's Terms of Service; the feature is for content the
  user is entitled to save. Shunno is not distributed through Google Play, which rejects YouTube
  downloaders.
- No device or penetration test has been performed yet.

## External audit review (1.1.0)

An external audit of 1.0.9 reported 1 critical, 7 high, 7 medium and 4 low findings. Each was
checked against the code:

- Fixed (true): local network access through redirects, HLS playlists and line breaks in page
  reported URLs; private tab leaks (saved Block answers, silent fallback to a normal tab, last tab
  wipe, third party cookie setting, download queue file, cookie fallback, shared YouTube answers,
  diagnostics); vault overwrite after a failed open and port agnostic password fill; type scoped
  filter exceptions; one user script error stopping the page script and per render hashing;
  filter settings races; foreground service races; site switches applied after restore; live
  background play and Auto PiP; panels hidden in full screen; empty session after an early exit;
  partial camera and microphone grants; popup probe fetch; solver wait on renderer death; 416
  probe; cancellable HLS retries; YouTube body cap; UI thread imports; Windows text; bottom
  bookmark card growth; release workflow; date formatter; pending requests across navigation;
  top level `data:`; concurrent update checks; documentation drift.
- Not a defect: "Peek hidden behind the toolbar". The Peek box has an 8 dp elevation, so it draws
  and receives touches above the toolbar view regardless of child order.
- Not adopted: regex backtracking caps (rules come only from the fixed list catalog over https and
  from the user's own filters); `@match` subdomain matching and "no @match runs everywhere" (same
  behaviour as Windows; each script runs only after approval and shows its pattern); the YouTube
  download retry without the page transport (a download can outlive its tab); negative sample
  times and cancellation inside the merge step (no failing input known); `RateLimiter` sleeping up to
  5 s (cancellation is delayed, not lost); `UrlResolver` was already tested but unused, it is now
  used.

## Second audit review (1.1.1)

A second audit of 1.1.0 reported 0 critical, 3 high, 5 medium and 8 low findings. All were checked
against the code and all were true; all were fixed, with these notes:

- `META-INF/com/android/build/gradle/app-metadata.properties` (56 bytes, the build tool's version)
  is added by the Android Gradle Plugin after resource exclusion and stays; repository metadata
  (`version-control-info.textproto`) is removed.
- `~site` on cosmetic rules is implemented as an exception for that site and selector; a second
  rule hiding the same selector on the excluded site is then unhidden too (rare).
- Residual: the local network check resolves a name before the connection, which resolves it
  again; a name that changes its answer between the two (DNS rebinding) is not covered.
