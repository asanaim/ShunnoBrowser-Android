// Gives the Windows page script (content_guard) the channel it expects at document start:
// window.chrome.webview.postMessage. Messages carry the per launch token; the host also
// accepts them only from the top frame (Vimeo's player frame is the one exception, for its config).
// Android additions: tap to show the download pill (phones have no hover), Picture-in-Picture
// through fullscreen (WebView has no web PiP API), a same origin request helper for YouTube,
// and Vimeo player config capture. __SHUNNO_* placeholders are filled in by the host.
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

  var TOKEN = '__SHUNNO_IPC_TOKEN__';
  function send(m) { try { post(TOKEN + '|' + m); } catch (e) {} }
  var top = window.top === window;
  function bestVideo() {
    var vs = Array.prototype.slice.call(document.querySelectorAll('video'));
    vs.sort(function (a, b) {
      var pa = a.paused ? 0 : 1, pb = b.paused ? 0 : 1;
      if (pa !== pb) return pb - pa;
      var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
      return rb.width * rb.height - ra.width * ra.height;
    });
    return vs[0] || null;
  }

  // 1. The Windows download pill appears on mouse hover over media. A tap over a video or audio
  //    element becomes a mousemove at that point (only there, so site hover menus are untouched).
  if (top) {
    document.addEventListener('touchend', function (e) {
      var t = e.changedTouches && e.changedTouches[0];
      if (!t) return;
      var x = t.clientX, y = t.clientY;
      var hit = Array.prototype.some.call(document.querySelectorAll('video,audio'), function (m) {
        var r = m.getBoundingClientRect();
        return r.width > 0 && x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
      });
      if (hit) setTimeout(function () { document.dispatchEvent(new MouseEvent('mousemove', { clientX: x, clientY: y, bubbles: true })); }, 80);
    }, { capture: true, passive: true });
  }

  // 2. Picture-in-Picture. Defined before the Windows script, whose web PiP API call does nothing in
  //    WebView. The tap on the pill's PiP button allows fullscreen; the host then shrinks the app.
  try {
    Object.defineProperty(window, '__shunnoTogglePiP', {
      value: function () {
        var v = bestVideo();
        if (!v) { send('PIP_REQ:none'); return; }
        try {
          if (v.paused) { var pr = v.play(); if (pr && pr.catch) pr.catch(function () {}); }
          var fs = document.fullscreenElement ? null : (v.requestFullscreen || v.webkitRequestFullscreen || v.webkitEnterFullscreen);
          if (fs) { var r = fs.call(v); if (r && r.catch) r.catch(function () {}); }
        } catch (e) {}
        send('PIP_REQ:video');
      },
      writable: false,
      configurable: false
    });
  } catch (e) {}

  // 3. Same origin request for the host's YouTube resolver (the page's own network stack and visitor).
  if (top && /(^|\.)youtube\.com$/.test(location.hostname)) {
    try {
      Object.defineProperty(window, '__SHUNNO_NET_FN__', {
        value: function (id, path, body, headers, auth) {
          // Only YouTube's own API paths on this origin (never //other.host, which fetch reads as another site).
          if (typeof path !== 'string' || path.indexOf('/youtubei/') !== 0) return;
          // auth: the user's own YouTube session, with the SAPISIDHASH header YouTube's pages send.
          var sid = auth ? (document.cookie.match(/(?:^|;\s*)(?:__Secure-3PAPISID|SAPISID)=([^;]+)/) || [])[1] : null;
          var go = function (h) {
            return fetch(path, { method: 'POST', body: body, headers: h, credentials: sid ? 'include' : 'omit' })
              .then(function (r) { return r.text().then(function (t) { send('NET:' + id + '|' + r.status + '|' + (sid ? '1' : '0') + '|' + t); }); });
          };
          var p;
          if (sid && window.crypto && crypto.subtle) {
            var ts = Math.floor(Date.now() / 1000);
            p = crypto.subtle.digest('SHA-1', new TextEncoder().encode(ts + ' ' + sid + ' ' + location.origin)).then(function (buf) {
              var hex = Array.prototype.map.call(new Uint8Array(buf), function (x) { return ('0' + x.toString(16)).slice(-2); }).join('');
              var h = Object.assign({}, headers, { 'Authorization': 'SAPISIDHASH ' + ts + '_' + hex, 'X-Origin': location.origin, 'X-Goog-AuthUser': '0' });
              return go(h);
            });
          } else {
            p = go(headers);
          }
          p.catch(function (e) { send('NET:' + id + '|0|' + (sid ? '1' : '0') + '|' + String(e)); });
        },
        writable: false,
        configurable: false
      });
    } catch (e) {}
  }

  // 4. Vimeo: the player config the page already loaded (direct requests are often refused).
  if (/(^|\.)vimeo\.com$/.test(location.hostname)) {
    var CFG = /^https:\/\/player\.vimeo\.com\/video\/\d+\/config/;
    var sent = {};
    var report = function (text) {
      if (typeof text !== 'string' || text.length > 2000000 || text.indexOf('"request"') < 0) return;
      var key = text.length + ':' + text.slice(0, 64);
      if (sent[key]) return;
      sent[key] = 1;
      send('VIMEO_CONFIG:' + text);
    };
    var inline = function () { try { if (window.playerConfig) report(JSON.stringify(window.playerConfig)); } catch (e) {} };
    document.addEventListener('DOMContentLoaded', inline);
    window.addEventListener('load', inline);
    try {
      var of = window.fetch;
      window.fetch = function (input) {
        var u = typeof input === 'string' ? input : input && input.url;
        var p = of.apply(this, arguments);
        if (u && CFG.test(new URL(u, location.href).href)) p.then(function (r) { r.clone().text().then(report); }).catch(function () {});
        return p;
      };
      var oo = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function (m, u) {
        try { if (CFG.test(new URL(u, location.href).href)) this.addEventListener('load', function () { try { report(this.responseText); } catch (e) {} }); } catch (e) {}
        return oo.apply(this, arguments);
      };
    } catch (e) {}
  }

  // 5. Media state for background play and Picture-in-Picture, on every change that matters:
  //    m.youtube.com starts muted and is unmuted by a tap, which fires volumechange, not play.
  if (top) {
    var last = '';
    var report2 = function () {
      var m = Array.prototype.filter.call(document.querySelectorAll('video,audio'), function (x) { return !x.paused && !x.ended; });
      var v = m.filter(function (x) { return x.tagName === 'VIDEO' && x.videoWidth > 0; })[0];
      var st = JSON.stringify({ p: m.length > 0, a: m.some(function (x) { return !x.muted && x.volume > 0; }), v: !!v, w: v ? v.videoWidth : 16, h: v ? v.videoHeight : 9 });
      if (st !== last) { last = st; send('MEDIA_STATE:' + st); }
    };
    ['play', 'playing', 'pause', 'ended', 'volumechange', 'emptied', 'loadedmetadata'].forEach(function (ev) {
      document.addEventListener(ev, function () { setTimeout(report2, 0); }, true);
    });
  }

  // Media session handlers the page registers (previous, next, seek), so the notification's
  // buttons can call them; WebView does not connect them to Android itself.
  try {
    if (window.MediaSession && MediaSession.prototype.setActionHandler) {
      var mediaHandlers = {};
      var setHandler = MediaSession.prototype.setActionHandler;
      MediaSession.prototype.setActionHandler = function (action, handler) {
        try { mediaHandlers[String(action)] = handler; } catch (e) {}
        return setHandler.call(this, action, handler);
      };
      Object.defineProperty(window, '__shunnoMediaAction', {
        value: function (action, details) {
          var h = mediaHandlers[action];
          if (typeof h !== 'function') return false;
          try { h(Object.assign({ action: action }, details || {})); return true; } catch (e) { return false; }
        },
        writable: false, configurable: false, enumerable: false
      });
    }
  } catch (e) {}

  // 6. Background play on YouTube, as Brave does: the page must never learn it is hidden or unfocused.
  //    Also while the tab is in Picture-in-Picture (whatever the Background Play setting): YouTube
  //    pauses when the window loses focus, which it does in PiP, so play stopped right after Play.
  if (/(^|\.)youtube\.com$/.test(location.hostname)) {
    try {
      var bgAlways = '__SHUNNO_BG__' === 'true';
      var pipNow = false;
      var masked = function () { return bgAlways || pipNow; };
      var proto = Document.prototype;
      var realHidden = Object.getOwnPropertyDescriptor(proto, 'hidden');
      var realState = Object.getOwnPropertyDescriptor(proto, 'visibilityState');
      var realFocus = proto.hasFocus;
      if (bgAlways) {
        Object.defineProperty(document, 'webkitHidden', { get: function () { return false; }, configurable: true });
        Object.defineProperty(document, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
      }
      // The standard properties are masked only in PiP (background play keeps Windows behaviour).
      if (realHidden && realHidden.get) Object.defineProperty(document, 'hidden', { get: function () { return pipNow ? false : realHidden.get.call(document); }, configurable: true });
      if (realState && realState.get) Object.defineProperty(document, 'visibilityState', { get: function () { return pipNow ? 'visible' : realState.get.call(document); }, configurable: true });
      document.hasFocus = function () { return masked() ? true : realFocus.call(document); };
      ['webkitvisibilitychange', 'pagehide', 'freeze'].forEach(function (ev) {
        var stop = function (e) { if (masked()) e.stopImmediatePropagation(); };
        window.addEventListener(ev, stop, true);
        document.addEventListener(ev, stop, true);
      });
      var stopPip = function (e) { if (pipNow) e.stopImmediatePropagation(); };
      window.addEventListener('visibilitychange', stopPip, true);
      document.addEventListener('visibilitychange', stopPip, true);
      window.addEventListener('blur', function (e) { if (masked() && e.target === window) e.stopImmediatePropagation(); }, true);
      Object.defineProperty(window, '__shunnoSetPip', {
        value: function (on) { pipNow = !!on; },
        writable: false, configurable: false, enumerable: false
      });
    } catch (e) {}
  }

  // 6b. Picture-in-Picture hold (every site). In PiP the page cannot be touched, so a pause() the page
  //     calls by itself is the site reacting to the small window (YouTube paused again right after Play,
  //     which re-playing on each pause could not win). While the host holds playback, the page's own
  //     pause() calls are refused; Shunno's controls (PiP button, notification, lock screen) pause
  //     through __shunnoHostPause. Pauses by the engine itself (a call, another app taking audio focus,
  //     the end of the media) do not go through pause() here and still happen.
  try {
    var realPause = HTMLMediaElement.prototype.pause;
    var pipHold = false, hostPausing = 0, refused = 0;
    HTMLMediaElement.prototype.pause = function () {
      if (pipHold && !hostPausing && !this.paused && !this.ended) {
        refused++;
        if (top && (refused === 1 || refused % 20 === 0)) send('PIP_HOLD:' + refused);
        return;
      }
      return realPause.apply(this, arguments);
    };
    Object.defineProperty(window, '__shunnoPipHold', {
      value: function (on) { pipHold = !!on; if (!pipHold) refused = 0; return pipHold; },
      writable: false, configurable: false, enumerable: false
    });
    Object.defineProperty(window, '__shunnoHostPause', {
      value: function (el) {
        hostPausing++;
        try {
          var list = el ? [el] : document.querySelectorAll('video,audio');
          Array.prototype.forEach.call(list, function (m) { try { realPause.call(m); } catch (e) {} });
        } finally { hostPausing--; }
      },
      writable: false, configurable: false, enumerable: false
    });
  } catch (e) {}

  // 7. YouTube: no AV1. Android's muxer cannot write AV1 (before Android 14), so a download of what
  //    the player streams must be VP9 or H.264. YouTube then picks VP9 + Opus (saved as WebM).
  if (/(^|\.)youtube\.com$/.test(location.hostname)) {
    try {
      var noAv1 = function (t) { return typeof t === 'string' && /av01|av1/i.test(t); };
      if (window.MediaSource && MediaSource.isTypeSupported) {
        var its = MediaSource.isTypeSupported.bind(MediaSource);
        MediaSource.isTypeSupported = function (t) { return noAv1(t) ? false : its(t); };
      }
      if (navigator.mediaCapabilities && navigator.mediaCapabilities.decodingInfo) {
        var di = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
        navigator.mediaCapabilities.decodingInfo = function (cfg) {
          var c = cfg && cfg.video && cfg.video.contentType;
          return noAv1(c) ? Promise.resolve({ supported: false, smooth: false, powerEfficient: false }) : di(cfg);
        };
      }
    } catch (e) {}
  }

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
