// Gives the Windows page script (content_guard) the channel it expects at document start:
// window.chrome.webview.postMessage. Messages carry the per launch token; the host also
// accepts them only from the top frame.
(function () {
  'use strict';
  var ch = window.shunnoNative;
  if (!ch || typeof ch.postMessage !== 'function') return;
  var post = ch.postMessage.bind(ch);
  try {
    if (!window.chrome) window.chrome = {};
    if (!window.chrome.webview) {
      Object.defineProperty(window.chrome, 'webview', {
        value: Object.freeze({ postMessage: function (m) { post(String(m)); } }),
        writable: false,
        configurable: true
      });
    }
  } catch (e) {}
  // Tab mute (Windows uses the engine's mute; Android WebView has none): media elements only.
  try {
    Object.defineProperty(window, '__shunnoSetMuted', {
      value: function (on) {
        window.__shunnoMuted = !!on;
        document.querySelectorAll('video,audio').forEach(function (m) { m.muted = !!on; });
        if (on && !window.__shunnoMuteObs) {
          window.__shunnoMuteObs = new MutationObserver(function () {
            if (window.__shunnoMuted) document.querySelectorAll('video,audio').forEach(function (m) { m.muted = true; });
          });
          window.__shunnoMuteObs.observe(document.documentElement, { childList: true, subtree: true });
        }
      },
      writable: false,
      configurable: false
    });
  } catch (e) {}
})();
