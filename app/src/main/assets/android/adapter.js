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
    // Downloads panel on a phone (Cupertino grouped lists): the main view is the link field and the
    // list; the sliders button opens Download Settings in place of them, with Done to go back.
    '#panel-downloads #dl-settings{margin:0!important;padding:0!important;border:0!important}',
    '#panel-downloads.dl-set-open > .card, #panel-downloads.dl-set-open #dl-status-bar, #panel-downloads.dl-set-open #dl-category-bar,' +
      ' #panel-downloads.dl-set-open #duplicate-banner, #panel-downloads.dl-set-open #downloads-list{display:none!important}',
    '#panel-downloads .dl-head-set, #panel-downloads .dl-done{display:none}',
    '#panel-downloads.dl-set-open .dl-head-set, #panel-downloads.dl-set-open .dl-done{display:inline-block}',
    '#panel-downloads.dl-set-open .sheet-head h3:not(.dl-head-set), #panel-downloads.dl-set-open .sheet-head .dl-tools{display:none!important}',
    '#panel-downloads .dl-done{font-weight:600;font-size:13px}',
    '#panel-downloads #btn-dl-settings.on{background:var(--blue-soft);color:var(--blue)}',
    '#panel-downloads > .card{padding:8px!important}',
    '#panel-downloads > .card .input-row{flex-wrap:nowrap}',
    '#panel-downloads > .card #dl-url-input{min-width:0}',
    '.dls-sec{font-size:10.5px;font-weight:600;letter-spacing:0.04em;text-transform:uppercase;color:var(--muted);margin:14px 12px 5px}',
    '.dls-sec:first-child{margin-top:2px}',
    '.dls-foot{font-size:11px;color:var(--muted);margin:5px 12px 0;line-height:1.4}',
    '.dls-foot code{font:10.5px ui-monospace,monospace}',
    '.dls-list{border-radius:12px;background:rgba(118,118,128,0.07);overflow:hidden}',
    'body.dark .dls-list{background:rgba(255,255,255,0.05)}',
    '.dls-row{display:flex;align-items:center;gap:8px;min-height:40px;padding:0 12px;position:relative;font-size:12.5px}',
    '.dls-row + .dls-row::before{content:"";position:absolute;top:0;left:12px;right:0;border-top:1px solid var(--border)}',
    '.dls-row > .dls-label{flex:1 1 auto;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.dls-row > .dls-pre{flex:0 0 auto;color:var(--muted)}',
    '.dls-row select.select-box{flex:0 1 auto;min-width:0;max-width:58%;-webkit-appearance:none;appearance:none;border:0!important;background-color:transparent!important;' +
      'color:var(--muted)!important;font-size:12.5px!important;text-align:right;text-align-last:right;padding:8px 16px 8px 4px!important;' +
      'background-image:url("data:image/svg+xml,%3Csvg xmlns=%27http://www.w3.org/2000/svg%27 viewBox=%270 0 10 14%27 fill=%27none%27 stroke=%27%238E8E93%27 stroke-width=%271.6%27 stroke-linecap=%27round%27 stroke-linejoin=%27round%27%3E%3Cpath d=%27M2.5 5L5 2.5 7.5 5M2.5 9L5 11.5 7.5 9%27/%3E%3C/svg%3E")!important;' +
      'background-repeat:no-repeat!important;background-position:right 2px center!important;background-size:9px 13px!important}',
    '.dls-row input.text-box{flex:1 1 auto;min-width:0;border:0!important;background:transparent!important;padding:8px 0!important;font-size:12.5px}',
    '.dls-row > .pill-btn, .dls-act{flex:0 0 auto;border:0;background:transparent!important;color:var(--blue)!important;font-size:12.5px;font-weight:500;padding:8px 0;cursor:pointer;filter:none!important}',
    '.dls-row.dls-btnrow > .pill-btn{flex:1 1 auto;text-align:left}',
    '.dls-row > .pill-btn.dls-red{color:var(--red)!important}',
    '.dls-adv{margin-top:14px}',
    '.dls-adv > summary{list-style:none;cursor:pointer;display:flex;align-items:center;justify-content:space-between;font-size:10.5px;font-weight:600;letter-spacing:0.04em;text-transform:uppercase;color:var(--muted);margin:0 12px 5px}',
    '.dls-adv > summary::-webkit-details-marker{display:none}',
    '.dls-adv > summary::after{content:"";width:6px;height:6px;border-right:1.6px solid currentColor;border-bottom:1.6px solid currentColor;transform:rotate(45deg) translate(-2px,-2px);transition:transform var(--dur-fast) var(--ease-fluid)}',
    '.dls-adv[open] > summary::after{transform:rotate(-135deg) translate(-2px,-2px)}',
    '.dls-hold{display:none!important}',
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
    [/Little Shunno Window \(Ctrl\+Alt\+N\)/g, 'Window Beside (split screen)'],
    // Downloads empty state: a phone has no hover; a tap over a video shows its download button.
    [/^Hover a video or file to download it/, 'Tap a video or file to download it']
  ];
  // Attributes with Windows text (placeholders and tooltips).
  function fixAttrs(root) {
    var dl = root.querySelector && root.querySelector('#custom-dl-dir-input');
    if (dl) dl.placeholder = 'Shunno';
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
  // Downloads panel (Windows layout: every download option in one block of mixed rows under the link
  // field). On a phone it becomes Cupertino grouped lists: the main view keeps the link field, the
  // filters and the list; the sliders button opens "Download Settings" in their place, grouped as New
  // downloads, Queue, Save to and a closed Advanced group (export, DASH merge). The Windows elements
  // are moved, not copied, so their ids, handlers and the state updates in chrome.html are unchanged.
  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text) e.textContent = text;
    return e;
  }
  function relabel(sel, labels) {
    if (!sel) return;
    for (var i = 0; i < sel.options.length; i++) { var t = labels[sel.options[i].value]; if (t) sel.options[i].textContent = t; }
  }
  function selRow(label, sel) {
    var r = el('label', 'dls-row');
    r.appendChild(el('span', 'dls-label', label));
    if (sel) { sel.removeAttribute('style'); r.appendChild(sel); }
    return r;
  }
  function downloadsPanel() {
    var panel = document.getElementById('panel-downloads');
    var box = document.getElementById('dl-settings');
    if (!panel || !box || document.getElementById('dls-root')) return;
    var head = panel.querySelector('.sheet-head');
    var tools = head && head.children[1];
    var setBtn = document.getElementById('btn-dl-settings');
    if (!head || !tools || !setBtn) return;
    tools.classList.add('dl-tools');
    var setTitle = el('h3', 'dl-head-set', 'Download Settings');
    head.insertBefore(setTitle, head.firstChild);
    var done = el('button', 'text-btn dl-done', 'Done');
    done.onclick = function () { if (typeof toggleDlSettings === 'function') toggleDlSettings(); };
    head.appendChild(done);

    var q = function (id) { return document.getElementById(id); };
    var threads = q('dl-threads-select'), delay = q('dl-delay-select'), conc = q('max-conc-select');
    var speed = q('speed-limit-select'), onDone = q('on-complete-select'), dir = q('custom-dl-dir-input');
    var video = q('mux-video-input'), audio = q('mux-audio-input');
    var setDir = box.querySelector('[onclick*="applyCustomDlDir"]');
    var resetDir = box.querySelector('[onclick*="SET_DOWNLOAD_DIR:"]');
    var csv = box.querySelector('[onclick*="EXPORT_DL_CSV"]');
    var merge = box.querySelector('[onclick*="startDashMux"]');
    var batch = box.querySelector('.meta');
    relabel(threads, { '1': '1', '4': '4', '8': '8', '16': '16' });
    // The Android engine caps a file at 16 connections (SegmentPlanner.MAX_CONNECTIONS), so the
    // Windows "32" choice downloaded with 16; it is not offered.
    var t32 = threads && threads.querySelector('option[value="32"]');
    if (t32) t32.remove();
    relabel(delay, { '0': 'Now', '60': 'In 1 min', '300': 'In 5 min', '900': 'In 15 min' });
    relabel(conc, { '1': '1', '2': '2', '3': '3', '4': '4' });
    relabel(speed, { '0': 'None', '10485760': '10 MB/s', '5242880': '5 MB/s', '2097152': '2 MB/s', '524288': '512 KB/s' });
    relabel(onDone, { NONE: 'Nothing', OPEN_FOLDER: 'Open Downloads', EXIT_APP: 'Close Shunno' });

    var root = el('div');
    root.id = 'dls-root';
    root.appendChild(el('div', 'dls-sec', 'New downloads'));
    var l1 = el('div', 'dls-list');
    l1.appendChild(selRow('Connections per file', threads));
    l1.appendChild(selRow('Start', delay));
    root.appendChild(l1);
    if (batch) {
      batch.className = 'dls-foot';
      batch.removeAttribute('style');
      root.appendChild(batch);
    }

    root.appendChild(el('div', 'dls-sec', 'Queue'));
    var l2 = el('div', 'dls-list');
    l2.appendChild(selRow('Downloads at once', conc));
    l2.appendChild(selRow('Speed limit', speed));
    l2.appendChild(selRow('When all finish', onDone));
    root.appendChild(l2);

    root.appendChild(el('div', 'dls-sec', 'Save to'));
    var l3 = el('div', 'dls-list');
    var r = el('div', 'dls-row');
    r.appendChild(el('span', 'dls-pre', 'Download /'));
    if (dir) {
      dir.placeholder = 'Shunno';
      dir.setAttribute('aria-label', 'Folder inside Download');
      dir.addEventListener('keydown', function (e) { if (e.key === 'Enter' && typeof applyCustomDlDir === 'function') { applyCustomDlDir(); dir.blur(); } });
      r.appendChild(dir);
    }
    if (setDir) { setDir.textContent = 'Save'; r.appendChild(setDir); }
    l3.appendChild(r);
    if (resetDir) {
      var rr = el('div', 'dls-row dls-btnrow');
      resetDir.textContent = 'Use Download / Shunno';
      resetDir.title = 'New downloads go to Download/Shunno';
      rr.appendChild(resetDir);
      l3.appendChild(rr);
    }
    root.appendChild(l3);
    root.appendChild(el('div', 'dls-foot', 'A folder inside your phone\'s Download folder. It applies to new downloads.'));

    var adv = el('details', 'dls-adv');
    adv.appendChild(el('summary', '', 'Advanced'));
    var l4 = el('div', 'dls-list');
    if (csv) {
      var rc = el('div', 'dls-row dls-btnrow');
      csv.textContent = 'Export List as CSV';
      rc.appendChild(csv);
      l4.appendChild(rc);
    }
    [[video, 'Video', 'DASH video URL'], [audio, 'Audio', 'DASH audio URL']].forEach(function (v) {
      if (!v[0]) return;
      var ri = el('label', 'dls-row');
      ri.appendChild(el('span', 'dls-pre', v[1]));
      v[0].placeholder = v[2];
      ri.appendChild(v[0]);
      l4.appendChild(ri);
    });
    if (merge) {
      var rm = el('div', 'dls-row dls-btnrow');
      merge.textContent = 'Merge Video and Audio';
      rm.appendChild(merge);
      l4.appendChild(rm);
    }
    adv.appendChild(l4);
    adv.appendChild(el('div', 'dls-foot', 'The CSV lists every download with its SHA-256 checksum. Merge joins a separate DASH video and audio stream into one file without re-encoding.'));
    root.appendChild(adv);

    // What is left in the Windows block (FFmpeg and yt-dlp installers, hidden on Android, and the
    // emptied rows) is kept out of sight: chrome.html still updates the installer buttons by id.
    var hold = el('div', 'dls-hold');
    while (box.firstChild) hold.appendChild(box.firstChild);
    box.appendChild(root);
    box.appendChild(hold);
    // Settings replace the main view, so they no longer sit inside the link field's card.
    var card = box.closest('.card');
    if (card) card.after(box);
    syncDlSettings();
  }
  function syncDlSettings() {
    var panel = document.getElementById('panel-downloads'), box = document.getElementById('dl-settings'), b = document.getElementById('btn-dl-settings');
    if (!panel || !box) return;
    var open = box.style.display !== 'none';
    panel.classList.toggle('dl-set-open', open);
    // The Windows toggle turns the icon button into a filled pill; keep it a round icon, tinted when on.
    if (b) { b.className = 'icon-btn' + (open ? ' on' : ''); b.setAttribute('aria-pressed', String(open)); }
    if (typeof activeDrawer !== 'undefined' && activeDrawer === 'downloads' && typeof positionSheet === 'function') positionSheet();
  }
  function closeDlSettings() {
    var box = document.getElementById('dl-settings');
    if (box && box.style.display !== 'none' && typeof toggleDlSettings === 'function') toggleDlSettings();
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
    downloadsPanel();
    wrap('toggleDlSettings', syncDlSettings);
    // Downloads always opens on its main view, as an iOS sheet returns to its first page. The reset
    // runs before the panel is shown, so nothing changes on screen while it closes.
    var td = window.toggleDrawer;
    if (typeof td === 'function' && !td.__androidDl) {
      var g = function (name) { if (name === 'downloads' && activeDrawer !== 'downloads') closeDlSettings(); return td.apply(this, arguments); };
      g.__androidDl = true;
      g.__android = td.__android;
      window.toggleDrawer = g;
    }
  });

  if (!add()) {
    var mo = new MutationObserver(function () { if (add()) mo.disconnect(); });
    mo.observe(document, { childList: true, subtree: true });
  }
})();
