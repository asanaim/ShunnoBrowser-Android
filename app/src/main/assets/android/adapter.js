// Android adapter for the Windows toolbar UI (windows/chrome.html, used unchanged).
// 1. window.ipc.postMessage(msg): the Windows transport, bound to the Android channel object
//    `shunnoUi` that the host exposes only to this page's own origin.
// 2. Hides controls that have no Android equivalent (window caption buttons, window snapping,
//    browser extensions, FFmpeg/yt-dlp installers, importing from other installed browsers).
(function () {
  'use strict';
  var ch = window.shunnoUi;
  if (!ch || typeof ch.postMessage !== 'function') return;
  var post = ch.postMessage.bind(ch);
  try {
    Object.defineProperty(window, 'ipc', {
      value: Object.freeze({ postMessage: function (m) { post(barHeightFix(String(m))); } }),
      writable: false,
      configurable: false
    });
  } catch (e) {}
  // Address bar at the bottom (Android setting): the toolbar block is pinned to the bottom edge, and
  // its height is reported as its own height (the Windows script measures its bottom edge).
  var bottom = false;
  function shellHeight() {
    var sh = document.querySelector('.chrome-shell');
    return sh ? Math.ceil(sh.getBoundingClientRect().height) : 0;
  }
  function barHeightFix(m) {
    if (bottom && m.indexOf('CHROME_H:') === 0) {
      var h = shellHeight();
      if (h > 0) { document.documentElement.style.setProperty('--abh', h + 'px'); return 'CHROME_H:' + h; }
    }
    return m;
  }
  try {
    Object.defineProperty(window, '__androidBar', {
      value: function (on) {
        bottom = !!on;
        document.documentElement.classList.toggle('bar-bottom', bottom);
        var seg = document.getElementById('android-bar-seg');
        if (seg) Array.prototype.forEach.call(seg.children, function (b) { b.classList.toggle('on', (b.dataset.v === 'bottom') === bottom); });
        var h = bottom ? shellHeight() : Math.ceil((document.querySelector('.chrome-shell') || document.body).getBoundingClientRect().bottom);
        if (bottom && h > 0) document.documentElement.style.setProperty('--abh', h + 'px');
        if (h > 0) post('CHROME_H:' + h);
      },
      writable: false,
      configurable: false
    });
  } catch (e) {}
  var css = [
    'html.bar-bottom .chrome-shell{position:fixed!important;left:0;right:0;bottom:0;top:auto!important;border-bottom:0!important;border-top:1px solid var(--border)}',
    // Panels open upward from the bottom toolbar instead of hanging over it.
    'html.bar-bottom .floating-sheet{top:auto!important;bottom:calc(var(--abh,96px) + 8px)!important;max-height:calc(100vh - var(--abh,96px) - 24px)!important}',
    '.win-btn,.win-drag-spacer,.snap-flyout,#ext-puzzle,.ext-ic{display:none!important}',
    '[onclick*="EXT_ADD"],[onclick*="toggleDrawer(\'extensions\'"]{display:none!important}',
    '[onclick*="INSTALL_FFMPEG"],[onclick*="INSTALL_YTDLP"],[onclick*="OPEN_BIN_FOLDER"]{display:none!important}',
    '#import-card{display:none!important}',
    'html{-webkit-tap-highlight-color:transparent;-webkit-text-size-adjust:100%}',
    'body{overscroll-behavior:none}'
  ].join('\n');
  // Windows file locations in the UI text become their Android equivalents.
  var TEXT = [[/No \.js scripts in %LOCALAPPDATA%\\ShunnoBrowser\\scripts\\?/g, 'No scripts yet. Tap Folder to add a .js file.']];
  function fixText(node) {
    var w = document.createTreeWalker(node, NodeFilter.SHOW_TEXT);
    for (var n = w.nextNode(); n; n = w.nextNode()) {
      for (var i = 0; i < TEXT.length; i++) if (TEXT[i][0].test(n.nodeValue)) n.nodeValue = n.nodeValue.replace(TEXT[i][0], TEXT[i][1]);
    }
  }
  function add() {
    var root = document.head || document.documentElement;
    if (!root) return false;
    // The Windows page has no viewport tag (it never ran on a phone): use the device width.
    var vp = document.createElement('meta');
    vp.name = 'viewport';
    vp.content = 'width=device-width, initial-scale=1, maximum-scale=1, viewport-fit=cover';
    root.appendChild(vp);
    new MutationObserver(function (list) {
      list.forEach(function (m) { m.addedNodes.forEach(function (n) { if (n.nodeType === 1 || n.nodeType === 3) fixText(n.nodeType === 1 ? n : n.parentNode || document.body); }); });
    }).observe(document, { childList: true, subtree: true });
    var s = document.createElement('style');
    s.id = 'shunno-android';
    s.textContent = css;
    root.appendChild(s);
    document.documentElement.classList.add('android');
    addDiagnostics();
    return true;
  }
  // Android only card in Controls: crash and error details, shared only when the user taps it.
  function addDiagnostics() {
    var panel = document.getElementById('panel-controls');
    if (!panel) { document.addEventListener('DOMContentLoaded', addDiagnostics, { once: true }); return; }
    if (document.getElementById('android-diag')) return;
    var card = document.createElement('div');
    card.className = 'card';
    card.id = 'android-diag';
    var head = document.createElement('div');
    head.className = 'card-header';
    var title = document.createElement('span');
    title.className = 'card-title';
    title.textContent = '🩺 Diagnostics';
    var btn = document.createElement('button');
    btn.className = 'pill-btn pill-soft';
    btn.textContent = 'Share';
    btn.onclick = function () { post('ANDROID_DIAG'); };
    head.appendChild(title);
    head.appendChild(btn);
    var meta = document.createElement('div');
    meta.className = 'meta';
    meta.textContent = 'Crash and error details for reporting a problem. They stay on this phone until you share them.';
    card.appendChild(head);
    card.appendChild(meta);
    panel.appendChild(card);
    // Address bar position (Android): Top or Bottom.
    var bar = document.createElement('div');
    bar.className = 'card';
    bar.id = 'android-bar';
    var bh = document.createElement('div');
    bh.className = 'card-header';
    var bt = document.createElement('span');
    bt.className = 'card-title';
    bt.textContent = '📍 Address Bar';
    var seg = document.createElement('div');
    seg.className = 'segmented';
    seg.style.margin = '0';
    seg.style.minWidth = '150px';
    seg.id = 'android-bar-seg';
    [['top', 'Top'], ['bottom', 'Bottom']].forEach(function (o) {
      var b = document.createElement('button');
      b.dataset.v = o[0];
      b.textContent = o[1];
      b.className = (o[0] === 'bottom') === bottom ? 'on' : '';
      b.onclick = function () { post('ANDROID_BAR:' + o[0]); };
      seg.appendChild(b);
    });
    bh.appendChild(bt);
    bh.appendChild(seg);
    bar.appendChild(bh);
    panel.insertBefore(bar, card);
  }
  if (!add()) {
    var mo = new MutationObserver(function () { if (add()) mo.disconnect(); });
    mo.observe(document, { childList: true, subtree: true });
  }
})();
