# Third party notices

Shunno Browser for Android contains the following open source components, used unmodified under
their own licenses. Their terms apply to those components only.

| Component | License | Source |
| :--- | :--- | :--- |
| AndroidX WebKit (and its AndroidX dependencies) | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/webkit |
| Mozilla Readability 0.6.0 (Reader, from the Windows edition) | Apache License 2.0 | https://github.com/mozilla/readability |
| Kotlin standard library | Apache License 2.0 | https://kotlinlang.org |
| kotlinx.coroutines | Apache License 2.0 | https://github.com/Kotlin/kotlinx.coroutines |

Test only (not shipped): JUnit 4 (Eclipse Public License 1.0).

Not bundled: content filter lists (EasyList, EasyPrivacy, uBlock filters, Peter Lowe's list,
Fanboy lists, IndianList). They are downloaded at runtime from their publishers when enabled
and remain under their publishers' licenses (GPLv3, CC BY-SA 3.0 and similar).

The interface and page scripts in `app/src/main/assets/windows/` are Shunno Browser for Windows
files (same owner, same license).

The built in starter list (`app/src/main/assets/builtin_filters.txt`) was written for Shunno.

The full Apache License 2.0 text: https://www.apache.org/licenses/LICENSE-2.0

## yt-dlp EJS challenge solver 0.8.0 (`app/src/main/assets/ejs/`)

https://github.com/yt-dlp/ejs. The Unlicense (public domain dedication). The minified bundle
includes meriyah 6.1.4 (ISC License, Copyright 2019 and later, KFlash and others) and astring
(MIT License, Copyright David Bonnet). Their license headers are kept in `lib.min.js`.
Used to solve YouTube's signature and `n` challenges with YouTube's own TV player script, in a
hidden WebView on the device.
