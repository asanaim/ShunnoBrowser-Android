# Shunno Browser for Android: Product Definition

## 1. Requirements (owner's direction, 2026-11-27)

1. Lean, fast, Naked Browser Pro like, Brave level privacy.
2. APK under 1 MB, or as small as possible (the Windows edition is under 5 MB because it is Rust
   on the system WebView2).
3. Keep **all** Windows features, the Windows interface, and the Cupertino look.

## 2. Decision

| Option | APK | Windows UI and features | Verdict |
| :--- | :--- | :--- | :--- |
| Compose UI + Kotlin (first Android build, 2026-11-23) | 2.48 MB | Re-drawn, most features missing | Rejected by the owner: too large, features and UI differ |
| GeckoView | ~50 MB per ABI | No | Rejected: size |
| Flutter / React Native | 5 to 10 MB | No | Rejected: size, weaker WebView hooks |
| **Kotlin host on the system WebView, Windows HTML UI unchanged** | **298 KB** | **Same files** | **Selected** |

Why it works: the Windows interface is already a web page that talks to its host through text
commands (`window.ipc.postMessage`) and receives one state object (`renderChromeState`). Android
System WebView renders the same page; a Kotlin host speaks the same protocol. The interface, its
Cupertino design and its behaviour come over without being rewritten, and later Windows interface
changes are copied in with `scripts/sync-windows-ui.py`.

Measured before committing (prototype, 2026-11-27): the Windows UI, page scripts, Kotlin,
coroutines and androidx.webkit together produced a 200 KB APK.

## 3. Requirements analysis

| Dimension | Decision |
| :--- | :--- |
| Platform | Android 10 (API 29) and later, phones and tablets; target API 36, compiled against 37.2 |
| Engine | Android System WebView (Chromium, updated through Google Play): 0 MB in the APK |
| Backend | None. Network contacts: filter list publishers, GitHub Releases (updates), servers of files the user downloads |
| Data | History, bookmarks, settings, site policies, download queue in app private storage; passwords in an encrypted vault; no cloud backup |
| Dependencies | androidx.webkit (document start scripts, origin restricted message channels, profiles), kotlinx.coroutines |
| Size budget | 1 MB; measured 339 KB release, 343 KB signed preview |

## 4. What cannot be the same on Android

See `docs/FEATURE_PARITY.md`. The hard limits are: no browser extensions in Android WebView; no
running of downloaded programs (yt-dlp, FFmpeg) on Android 10 and later; no access to other
browsers' data; window management belongs to Android.

## 5. Assumptions

1. Application ID `io.github.asanaim.shunno` (permanent after the first release).
2. Distribution through GitHub Releases as a signed APK (the updater depends on it).
3. License: the Windows edition's proprietary license, holder Sayed Naim.
