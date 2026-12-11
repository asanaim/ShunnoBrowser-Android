// Android adapter for the Windows toolbar UI (windows/chrome.html, used unchanged).
// 1. window.ipc.postMessage(msg): the Windows transport, bound to the Android channel object
//    `shunnoUi` that the host exposes only to this page's own origin.
// 2. Hides controls that have no Android equivalent (window caption buttons, window snapping,
//    browser extensions, FFmpeg/yt-dlp installers, importing from other installed browsers,
//    Picture-in-Picture).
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
        var sel = document.getElementById('android-bar-select');
        if (sel) sel.value = bottom ? 'bottom' : 'top';
        if (typeof activeDrawer !== 'undefined' && activeDrawer && typeof positionSheet === 'function') positionSheet();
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
    // Bottom toolbar: popovers open upward from their button and the caret points down at it
    // (placement in bottomPlace below; the Windows code places them under the button).
    'html.bar-bottom .sheet-caret{top:auto!important;bottom:-7px;border-left:0!important;border-top:0!important;border-right:1px solid var(--border);border-bottom:1px solid var(--border);border-radius:0 0 3px 0}',
    'html.bar-bottom #ask-scrim.anchored #ask-card{transform-origin:var(--caret-x,300px) 100%}',
    'html.bar-bottom #ask-scrim.anchored #ask-card::before{top:auto;bottom:-6px;border-left:0;border-top:0;border-right:1px solid var(--border);border-bottom:1px solid var(--border);border-radius:0 0 3px 0}',
    // Address field: the Windows input keeps 140 px minimum and the capsule does not clip, so on a
    // phone the address ran past the field's end under the Bookmark button. The field now clips its
    // text and, when not being edited, ends it with an ellipsis (as Chrome and Firefox for Android).
    'html.android .firefox-capsule{overflow:hidden}',
    'html.android #url-input{min-width:0!important}',
    'html.android #url-input:not(:focus){text-overflow:ellipsis!important;overflow:hidden!important}',
    // Menu (Windows 2.47 groups): touch screens have no keyboard, so Find, Reader, Save, Full screen
    // and Sleep Tabs are buttons again; the shortcut list shows only with a hardware keyboard.
    '#panel-controls .menu-row .pill-btn{white-space:nowrap;overflow:hidden;text-overflow:ellipsis;min-width:0}',
    '#menu-keys{display:none}',
    'html.hw-kbd #menu-keys{display:block}',
    '#menu-keys .meta{display:grid;grid-template-columns:1fr auto;column-gap:10px}',
    '#menu-keys kbd{font:inherit;font-weight:600;color:var(--text);white-space:nowrap}',
    '#android-layout-row{margin-top:6px;padding-top:6px;border-top:1px solid var(--border)}',
    '#android-layout-row .toggle-tile{border-bottom:none!important}',
    '#android-layout-row select{padding:3px 4px!important;font-size:11.5px!important;max-width:84px}',
    '.win-btn,.win-drag-spacer,.snap-flyout,#ext-puzzle,.ext-ic{display:none!important}',
    '[onclick*="EXT_ADD"],[onclick*="toggleDrawer(\'extensions\'"]{display:none!important}',
    '[onclick*="INSTALL_FFMPEG"],[onclick*="INSTALL_YTDLP"],[onclick*="OPEN_BIN_FOLDER"]{display:none!important}',
    '#import-card{display:none!important}',
    // No Picture-in-Picture on Android: the menu's PiP button and the Auto-PiP setting are hidden.
    // (Two rules: a WebView without :has() drops only the second.)
    '[onclick*="TRIGGER_PIP"]{display:none!important}',
    '.toggle-tile:has([onclick*="TOGGLE_GLOBAL:auto_pip\'"]){display:none!important}',
    'html{-webkit-tap-highlight-color:transparent;-webkit-text-size-adjust:100%}',
    'body{overscroll-behavior:none}'
  ].join('\n');
  // Windows file locations in the UI text become their Android equivalents.
  var TEXT = [
    [/No \.js scripts in %LOCALAPPDATA%\\ShunnoBrowser\\scripts\\?/g, 'No scripts yet. Tap Add Script to pick a .js file.'],
    [/Stored only on this PC, encrypted with your Windows account\. Showing or copying a password asks for Windows Hello\./g,
      'Stored only on this phone, encrypted with a key in Android\'s key store. Showing or copying a password asks for your screen lock.'],
    [/Little Shunno Window \(Ctrl\+Alt\+N\)/g, 'Window Beside (split screen)']
  ];
  // Attributes with Windows text (placeholders and tooltips).
  function fixAttrs(root) {
    var dl = root.querySelector && root.querySelector('#custom-dl-dir-input');
    if (dl) dl.placeholder = 'Folder name inside Downloads';
    var lit = root.querySelector && root.querySelector('[onclick*="LITTLE_OPEN"][title*="Ctrl+Alt+N"]');
    if (lit) lit.title = 'A second Shunno window beside this one (split screen)';
  }
  function fixText(node) {
    if (node && node.nodeType === 1) fixAttrs(node);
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
    // add() can run while the page is still being parsed: wait for the whole Controls panel.
    var panel = document.readyState === 'loading' ? null : document.getElementById('panel-controls');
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
    arrange(panel, card);
  }
  // Controls order for a phone: Controls, Site, Search Engines, User Scripts, Diagnostics. The
  // address bar setting sits in one row with "Close unused tabs" (both are layout settings).
  function arrange(panel, diag) {
    var close = document.getElementById('auto-archive-select');
    var tile = close && close.closest('.toggle-tile');
    if (tile && !document.getElementById('android-layout-row')) {
      var row = document.createElement('div');
      row.className = 'grid-toggles';
      row.id = 'android-layout-row';
      var t = document.createElement('div');
      t.className = 'toggle-tile';
      t.title = 'Where the address bar and tabs sit: at the top or at the bottom of the screen.';
      var l = document.createElement('span');
      l.textContent = '📍 Bar';
      var sel = document.createElement('select');
      sel.className = 'select-box';
      sel.id = 'android-bar-select';
      [['top', 'Top'], ['bottom', 'Bottom']].forEach(function (o) {
        var op = document.createElement('option');
        op.value = o[0];
        op.textContent = o[1];
        sel.appendChild(op);
      });
      sel.value = bottom ? 'bottom' : 'top';
      sel.onchange = function () { post('ANDROID_BAR:' + sel.value); };
      t.appendChild(l);
      t.appendChild(sel);
      tile.parentNode.insertBefore(row, tile);
      tile.removeAttribute('style');
      var cl = tile.querySelector('span');
      if (cl) cl.textContent = '🗄️ Idle tabs';
      var def = document.querySelector('#panel-controls [onclick*="SET_DEFAULT_BROWSER"]');
      if (def) def.textContent = '⭐ Default';
      row.appendChild(t);
      row.appendChild(tile);
    }
    androidMenu(panel);
    var cardOf = function (id) { var e = document.getElementById(id); return e && e.closest('.card'); };
    var scripts = cardOf('userscripts-list');
    if (scripts && !document.getElementById('android-us-help')) {
      var title = scripts.querySelector('.card-title');
      if (title) title.textContent = '📜 User Scripts';
      var addBtn = scripts.querySelector('[onclick*="OPEN_SCRIPTS_FOLDER"]');
      if (addBtn) addBtn.textContent = '➕ Add Script';
      var help = document.createElement('div');
      help.className = 'meta';
      help.id = 'android-us-help';
      help.style.margin = '-2px 0 6px';
      help.textContent = 'A user script is a small .js file (Tampermonkey or Greasemonkey style) that changes how chosen sites look or work, for example hiding an element, adding a button or auto skipping. Shunno runs a script only after you approve it, and only on the sites it names.';
      scripts.querySelector('.card-header').after(help);
    }
    [cardOf('site-domain-title'), cardOf('search-engines-list'), scripts, diag].forEach(function (c) { if (c && c.parentNode === panel) panel.appendChild(c); });
  }

  // Windows 2.47 menu on a phone: the Windows build dropped the buttons that have keyboard shortcuts
  // (Find, Reader, Save, Full screen, Sleep Tabs). A phone has no keyboard, so they come back as
  // buttons, in the groups the Windows menu uses. Extensions do not exist on Android.
  function btn(label, title, onclick) {
    var b = document.createElement('button');
    b.className = 'pill-btn pill-soft';
    b.textContent = label;
    b.title = title;
    b.onclick = onclick;
    return b;
  }
  function call(name, a, b) { return function () { var f = window[name]; if (typeof f === 'function') f(a, b); }; }
  function sendMsg(m, close) { return function () { if (close && typeof closeDrawer === 'function') closeDrawer(); post(m); }; }
  var KEYS = [
    ['New tab', 'Ctrl+T'], ['Reopen closed tab', 'Ctrl+Shift+T'], ['Close tab', 'Ctrl+W'], ['Next / previous tab', 'Ctrl+Tab / Ctrl+Shift+Tab'],
    ['Address field', 'Ctrl+L'], ['Find', 'Ctrl+F'], ['Reader', 'F9'], ['Bookmark this page', 'Ctrl+D'],
    ['Bookmarks', 'Ctrl+Shift+O'], ['History', 'Ctrl+H'], ['Downloads', 'Ctrl+J'], ['Search tabs', 'Ctrl+Shift+A'],
    ['Command palette', 'Ctrl+K'], ['Save page', 'Ctrl+S'], ['Save as PDF', 'Ctrl+P'], ['Sleep background tabs', 'Ctrl+Shift+S'],
    ['Zoom', 'Ctrl + / − / 0'], ['Reload', 'Ctrl+R or F5'], ['Back / forward', 'Alt+← / Alt+→'], ['Full screen', 'F11'],
    ['New window', 'Ctrl+N'], ['This list', 'Ctrl+/']
  ];
  function androidMenu(panel) {
    if (document.getElementById('android-page-row')) return;
    var speed = document.getElementById('menu-speed-btn');
    var pageRow = speed && speed.closest('.menu-row');
    if (pageRow) {
      var row = document.createElement('div');
      row.className = 'menu-row c4';
      row.id = 'android-page-row';
      row.appendChild(btn('🔍 Find', 'Find in page (Ctrl+F)', function () { if (typeof window.__shunnoShortcut === 'function') window.__shunnoShortcut('find'); }));
      row.appendChild(btn('📖 Reader', 'Reader (F9)', sendMsg('READER_MODE', true)));
      row.appendChild(btn('💾 Save', 'Save the page for offline reading (Ctrl+S)', sendMsg('SAVE_OFFLINE_HTML', true)));
      var pdf = pageRow.querySelector('[onclick*="PRINT_TO_PDF"]');
      if (pdf) row.appendChild(pdf);
      pageRow.parentNode.insertBefore(row, pageRow);
      pageRow.style.marginTop = '6px';
      pageRow.appendChild(btn('⛶ Full', 'Full screen (F11)', sendMsg('TOGGLE_FULLSCREEN', true)));
    }
    var ext = panel.querySelector('.menu-row [onclick*="toggleDrawer(\'extensions\'"]');
    if (ext) { var r = ext.closest('.menu-row'); ext.remove(); if (r) r.className = 'menu-row c2'; }
    var nw = panel.querySelector('.menu-row [onclick*="NEW_WINDOW"]');
    var winRow = nw && nw.closest('.menu-row');
    if (winRow) {
      winRow.className = 'menu-row c4';
      var sec = winRow.previousElementSibling;
      if (sec && sec.classList.contains('menu-sec')) sec.textContent = 'Tabs and windows';
      var little = winRow.querySelector('[onclick*="LITTLE_OPEN"]');
      if (little) { little.textContent = '◧ Beside'; little.title = 'A second Shunno window beside this one (split screen)'; }
      winRow.appendChild(btn('💤 Sleep', 'Put background tabs to sleep to free memory (Ctrl+Shift+S)', sendMsg('SLEEP_INACTIVE_TABS', false)));
    }
    var keys = document.getElementById('menu-keys');
    var list = keys && keys.querySelector('.meta');
    if (list) {
      list.textContent = '';
      KEYS.forEach(function (k) {
        var a = document.createElement('span');
        a.textContent = k[0];
        var b = document.createElement('kbd');
        b.textContent = k[1];
        list.appendChild(a);
        list.appendChild(b);
      });
    }
  }
  // Called by the host when a hardware keyboard is attached or removed (BlueStacks, tablets, DeX).
  try {
    Object.defineProperty(window, '__androidKeyboard', {
      value: function (on) { document.documentElement.classList.toggle('hw-kbd', !!on); },
      writable: false, configurable: false
    });
    Object.defineProperty(window, '__androidShortcutList', {
      value: function () {
        if (typeof activeDrawer !== 'undefined' && activeDrawer !== 'controls' && typeof toggleDrawer === 'function') toggleDrawer('controls', document.getElementById('btn-controls'));
        var k = document.getElementById('menu-keys');
        if (k) { k.open = true; setTimeout(function () { k.scrollIntoView({ block: 'nearest' }); }, 60); }
      },
      writable: false, configurable: false
    });
  } catch (e) {}

  // Bottom toolbar: the Windows code hangs popovers under their button; here they open above it.
  function bottomPlace() {
    if (!bottom) return;
    var sheet = document.getElementById('floating-sheet');
    if (sheet && typeof activeDrawer !== 'undefined' && activeDrawer) {
      var anchor = (typeof drawerAnchor !== 'undefined' && drawerAnchor && drawerAnchor.isConnected) ? drawerAnchor : (typeof defaultAnchorFor === 'function' ? defaultAnchorFor(activeDrawer) : null);
      if (anchor) {
        var r = anchor.getBoundingClientRect();
        sheet.style.top = 'auto';
        sheet.style.bottom = Math.round(window.innerHeight - r.top + 10) + 'px';
        sheet.style.maxHeight = Math.max(160, Math.round(r.top - 24)) + 'px';
        sheet.style.transformOrigin = (parseInt(sheet.style.getPropertyValue('--caret-left'), 10) + 7 || 0) + 'px 100%';
      }
    }
  }
  function bottomAsk() {
    if (!bottom) return;
    var scrim = document.getElementById('ask-scrim'), card = document.getElementById('ask-card'), btn = document.getElementById('btn-bookmark');
    if (!scrim || !card || !scrim.classList.contains('anchored')) return;
    // Same anchor as the Windows code: the bookmark button when shown, otherwise the address field
    // (New Tab page, "Add to Favorites"), whose hidden button would measure as 0 and put the card
    // above the screen.
    var url = document.getElementById('url-input');
    var anchor = (btn && btn.offsetParent !== null) ? btn : (url && url.parentElement);
    if (!anchor) return;
    // Anchored by its bottom edge above the button, so the card grows upward when it gets taller
    // (New Folder…) instead of over the toolbar.
    var r = anchor.getBoundingClientRect();
    card.style.top = 'auto';
    card.style.bottom = Math.round(window.innerHeight - r.top + 10) + 'px';
    card.style.maxHeight = Math.max(160, Math.round(r.top - 18)) + 'px';
    card.style.overflowY = 'auto';
  }
  function bottomEngine() {
    var menu = document.getElementById('engine-menu'), btn = document.getElementById('engine-logo-btn');
    if (!menu || !btn) return;
    if (bottom && menu.classList.contains('open')) {
      menu.style.top = 'auto';
      menu.style.bottom = Math.round(window.innerHeight - btn.getBoundingClientRect().top + 6) + 'px';
    } else { menu.style.top = ''; menu.style.bottom = ''; }
  }
  function wrap(name, after) {
    var f = window[name];
    if (typeof f !== 'function' || f.__android) return;
    var g = function () { var r = f.apply(this, arguments); try { after(); } catch (e) {} return r; };
    g.__android = true;
    window[name] = g;
  }
  // Touch screens: after a tab closes, the Windows strip holds the other tabs' widths until the
  // mouse leaves it, which a finger never does; the widths were left squeezed. Release them shortly
  // after the last close instead.
  var unlockTimer = null;
  function touchUnlock() {
    clearTimeout(unlockTimer);
    unlockTimer = setTimeout(function () { if (typeof unlockTabWidths === 'function') unlockTabWidths(); }, 1200);
  }
  window.addEventListener('resize', function () {
    requestAnimationFrame(function () { if (typeof markNarrowTabs === 'function') markNarrowTabs(); if (typeof updateTabFades === 'function') updateTabFades(); });
  });
  document.addEventListener('DOMContentLoaded', function () {
    wrap('closeTabFromStrip', touchUnlock);
    wrap('positionSheet', bottomPlace);
    wrap('bookmarkSheet', bottomAsk);
    wrap('toggleEngineMenu', bottomEngine);
  });

  if (!add()) {
    var mo = new MutationObserver(function () { if (add()) mo.disconnect(); });
    mo.observe(document, { childList: true, subtree: true });
  }
})();
