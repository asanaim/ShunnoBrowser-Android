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
      value: Object.freeze({ postMessage: function (m) { post(String(m)); } }),
      writable: false,
      configurable: false
    });
  } catch (e) {}
  var css = [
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
  }
  if (!add()) {
    var mo = new MutationObserver(function () { if (add()) mo.disconnect(); });
    mo.observe(document, { childList: true, subtree: true });
  }
})();
