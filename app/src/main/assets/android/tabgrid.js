// Android tab overview: a full screen grid of tab cards in the style of Safari on iPhone.
// Loaded after adapter.js on the toolbar page (windows/chrome.html, used unchanged). Opened by the
// tab count button at the end of the tab strip and by the Shunno emblem at its start.
//
// - Cards: page thumbnail (sent by the host), icon and title under the card, a close button on the
//   card, a ring around the current tab. Pinned, sleeping and sound badges; the sound badge mutes.
// - Swipe a card sideways to close it. Long press (or right click) opens the Windows tab menu
//   (pin, groups, move to window, mute, close).
// - Groups: a header row per group; tap to collapse or expand, long press to rename or recolour.
// - Search field at the top filters tabs and recently closed tabs.
// - Bottom bar: New Tab, Private / Tabs switch, Done.
//
// Host protocol: TAB_GRID:1 when shown (the toolbar then covers the page and takes all input; the
// host draws the current page's thumbnail), TAB_GRID:0 when hidden. The host calls
// window.__androidTabThumbs({id: dataUrl}, replace) and window.__androidTabGrid(false) (Back).
(function () {
  'use strict';
  if (window.__androidTabGrid) return;

  var open = false;
  var mode = 'normal'; // 'normal' or 'private'
  var query = '';
  var thumbs = {};
  var closed = [];
  var lastKey = '';
  var dragging = null;
  var pendingRender = false;
  var hideTimer = null;
  var lastCount = 0;

  function st() { return (typeof lastState !== 'undefined' && lastState) || window.__shunnoLastState || null; }
  function esc(s) { return typeof escapeHtml === 'function' ? escapeHtml(String(s == null ? '' : s)) : String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return '&#' + c.charCodeAt(0) + ';'; }); }
  function msg(m) { if (typeof send === 'function') send(m); else if (window.ipc) window.ipc.postMessage(m); }
  function host(u) { try { return new URL(u).hostname.replace(/^www\./, ''); } catch (e) { return ''; } }
  function isHome(t) { return !t.url || t.url.indexOf('shunno://') === 0; }
  function reduce() { return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches); }

  var css = [
    '#android-tabgrid{position:fixed;inset:0;z-index:40;display:none;flex-direction:column;background:var(--bg);color:var(--text);',
    '  font-family:-apple-system,"SF Pro Text","Segoe UI",Roboto,system-ui,sans-serif;-webkit-user-select:none;user-select:none}',
    '#android-tabgrid.show{display:flex}',
    '#android-tabgrid .atg-anim{transition:opacity .24s cubic-bezier(.32,.72,0,1),transform .24s cubic-bezier(.32,.72,0,1)}',
    '#android-tabgrid.entering .atg-anim,#android-tabgrid.leaving .atg-anim{opacity:0;transform:scale(1.04)}',
    '.atg-top{padding:calc(env(safe-area-inset-top,0px) + 10px) 16px 6px}',
    '.atg-search{display:flex;align-items:center;gap:6px;height:36px;padding:0 10px;border-radius:10px;background:var(--input-bg);color:var(--muted)}',
    '.atg-search svg{flex:0 0 auto}',
    '.atg-search input{flex:1;min-width:0;border:0;outline:0;background:transparent;color:var(--text);font:inherit;font-size:16px;-webkit-user-select:text;user-select:text}',
    '.atg-search input::placeholder{color:var(--muted)}',
    '.atg-search .atg-clear{display:none;border:0;background:var(--muted);color:var(--bg);width:18px;height:18px;border-radius:50%;font-size:11px;line-height:18px;padding:0;cursor:pointer}',
    '.atg-search.has-q .atg-clear{display:block}',
    '.atg-scroll{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;-webkit-overflow-scrolling:touch}',
    '.atg-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(148px,1fr));gap:18px 14px;padding:10px 16px 24px}',
    '.atg-gh{grid-column:1/-1;display:flex;align-items:center;gap:8px;margin:6px 0 -6px;padding:6px 2px;border:0;background:transparent;color:var(--text);font:inherit;font-size:15px;font-weight:600;text-align:left;cursor:pointer}',
    '.atg-gh .dot{width:10px;height:10px;border-radius:50%;background:var(--tg)}',
    '.atg-gh .ct{color:var(--muted);font-weight:500;font-size:13px}',
    '.atg-gh .chev{margin-left:auto;color:var(--muted);transition:transform .2s}',
    '.atg-gh.collapsed .chev{transform:rotate(-90deg)}',
    '.atg-card{position:relative;min-width:0;touch-action:pan-y;cursor:pointer;transition:transform .22s cubic-bezier(.32,.72,0,1),opacity .22s}',
    '.atg-card.drag{transition:none}',
    '.atg-shot{position:relative;aspect-ratio:3/4;border-radius:14px;overflow:hidden;background:var(--surface);',
    '  box-shadow:0 1px 2px rgba(0,0,0,.08),0 4px 14px rgba(0,0,0,.10);border:1px solid var(--border)}',
    'body.dark .atg-shot{box-shadow:0 4px 14px rgba(0,0,0,.45)}',
    '.atg-card.cur .atg-shot{box-shadow:0 0 0 3px var(--blue),0 4px 14px rgba(0,0,0,.12);border-color:transparent}',
    '.atg-card.ingroup .atg-shot{border-top:3px solid var(--tg)}',
    '.atg-shot img.thumb{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;object-position:top center;pointer-events:none}',
    '.atg-ph{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:12px;color:var(--muted);font-size:12px;text-align:center;overflow:hidden}',
    '.atg-ph .atg-big{width:44px;height:44px;border-radius:11px;display:flex;align-items:center;justify-content:center;color:#fff;font-size:20px;font-weight:600;overflow:hidden}',
    '.atg-ph .atg-big img{width:32px;height:32px}',
    '.atg-ph .atg-big svg{width:44px;height:44px}',
    '.atg-ph .h{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.atg-card.priv .atg-ph{background:linear-gradient(160deg,#3a2a52,#1d1730);color:#d9c9f2}',
    '.atg-card.sleep .atg-shot img.thumb{filter:grayscale(.6) brightness(.85)}',
    '.atg-x{position:absolute;top:6px;right:6px;width:28px;height:28px;border-radius:50%;border:0;padding:0;display:flex;align-items:center;justify-content:center;',
    '  background:rgba(60,60,67,.55);color:#fff;-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);cursor:pointer;z-index:2}',
    '.atg-x::after{content:"";position:absolute;inset:-8px}',
    '.atg-badges{position:absolute;left:6px;bottom:6px;display:flex;gap:4px;z-index:2}',
    '.atg-badge{height:24px;min-width:24px;padding:0 6px;border-radius:12px;border:0;display:flex;align-items:center;justify-content:center;gap:3px;',
    '  background:rgba(60,60,67,.55);color:#fff;font:inherit;font-size:11px;-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px)}',
    'button.atg-badge{cursor:pointer}',
    '.atg-label{display:flex;align-items:center;justify-content:center;gap:6px;margin-top:7px;padding:0 4px;font-size:13px;line-height:17px;min-width:0}',
    '.atg-label .t{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;min-width:0}',
    '.atg-fav{flex:0 0 auto;width:16px;height:16px;border-radius:4px;display:inline-flex;align-items:center;justify-content:center;color:#fff;font-size:10px;font-weight:600;overflow:hidden}',
    'img.atg-fav{object-fit:contain}',
    '.atg-empty{grid-column:1/-1;display:flex;flex-direction:column;align-items:center;gap:10px;padding:48px 24px;text-align:center;color:var(--muted);font-size:14px;line-height:1.45}',
    '.atg-empty b{color:var(--text);font-size:19px}',
    '.atg-empty .atg-pill{margin-top:6px;border:0;border-radius:18px;padding:9px 18px;background:var(--blue);color:#fff;font:inherit;font-weight:600;cursor:pointer}',
    '.atg-closed{padding:0 16px 24px}',
    '.atg-closed .lbl{margin:4px 2px 8px;font-size:13px;font-weight:600;color:var(--muted);text-transform:uppercase;letter-spacing:.02em}',
    '.atg-closed .box{border-radius:12px;background:var(--surface);border:1px solid var(--border);overflow:hidden}',
    '.atg-row{display:flex;align-items:center;gap:10px;width:100%;padding:11px 12px;border:0;border-top:1px solid var(--border);background:transparent;color:var(--text);font:inherit;font-size:14px;text-align:left;cursor:pointer}',
    '.atg-row:first-child{border-top:0}',
    '.atg-row .t{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.atg-row .u{flex:0 1 auto;max-width:40%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--muted);font-size:12px}',
    '.atg-bar{display:grid;grid-template-columns:1fr auto 1fr;align-items:center;gap:8px;padding:8px 12px calc(env(safe-area-inset-bottom,0px) + 8px);',
    '  background:var(--glass);border-top:1px solid var(--border);-webkit-backdrop-filter:saturate(180%) blur(20px);backdrop-filter:saturate(180%) blur(20px)}',
    '.atg-new{justify-self:start;width:44px;height:44px;border:0;border-radius:50%;background:transparent;color:var(--blue);display:flex;align-items:center;justify-content:center;cursor:pointer}',
    '.atg-done{justify-self:end;height:44px;padding:0 10px;border:0;background:transparent;color:var(--blue);font:inherit;font-size:17px;font-weight:600;cursor:pointer}',
    '.atg-seg{display:flex;padding:2px;border-radius:9px;background:var(--input-bg)}',
    '.atg-seg button{min-width:86px;height:32px;padding:0 12px;border:0;border-radius:7px;background:transparent;color:var(--text);font:inherit;font-size:13px;font-weight:500;cursor:pointer;white-space:nowrap}',
    '.atg-seg button.on{background:var(--surface-solid);box-shadow:0 1px 3px rgba(0,0,0,.14);font-weight:600}',
    'body.dark .atg-seg button.on{background:#636366}',
    '#android-tabgrid.private-mode{background:#1c1726}',
    'body:not(.dark) #android-tabgrid.private-mode{background:#2a2238;color:#f5f5f7;--text:#f5f5f7;--muted:#b9aecb;--input-bg:rgba(255,255,255,.12);--surface:#3a3050;--surface-solid:#4a3f63;--border:rgba(255,255,255,.12);--glass:rgba(42,34,56,.85)}',
    // The tab count button at the end of the tab strip (Safari and Chrome: a rounded square with the count).
    '#android-tabs-btn{flex:0 0 auto;width:30px;height:26px;margin-left:2px;border:0;border-radius:7px;background:transparent;color:var(--text);display:flex;align-items:center;justify-content:center;cursor:pointer;padding:0}',
    '#android-tabs-btn span{min-width:17px;height:17px;padding:0 3px;box-sizing:border-box;border:1.7px solid currentColor;border-radius:5px;font-size:10.5px;font-weight:700;line-height:14px;text-align:center;font-family:-apple-system,"SF Pro Text",Roboto,system-ui,sans-serif}',
    '#android-tabs-btn:active{background:var(--input-bg)}',
    // Safari on iPhone has no tab strip: on a phone width the strip goes and the toolbar gets the tabs
    // button (two squares with the count); tap opens the overview, long press the New Tab / New
    // Private Tab / Close This Tab menu. Wider screens keep the strip, as Safari on iPad does.
    'html.phone #tab-bar{display:none!important}',
    '#android-tabs-tb{display:none;position:relative}',
    'html.phone #android-tabs-tb{display:inline-flex;align-items:center;justify-content:center}',
    '#android-tabs-tb svg{width:19px;height:19px}',
    'html.phone .atg-grid{grid-template-columns:repeat(2,minmax(0,1fr));gap:20px 16px}',
    '.atg-shot{aspect-ratio:var(--atg-ratio,3/4)!important}',
    // Mini start page on a New Tab card (Safari shows the Start Page there).
    '.atg-start{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;padding:16% 10px 8px;gap:9px;background:var(--bg)}',
    '.atg-start{padding-top:12px!important}',
    '.atg-start .sp{font-size:12px;font-weight:600;color:var(--text);margin-bottom:6px}',
    '.atg-start .lg{width:34px;height:34px}',
    '.atg-start .lg svg{width:34px;height:34px}',
    '.atg-start .cap{align-self:flex-start;margin-left:6px;font-size:10px;font-weight:700;color:var(--text)}',
    '.atg-start .favs{display:grid;grid-template-columns:repeat(4,1fr);gap:8px 6px;width:100%;padding:0 4px;box-sizing:border-box}',
    '.atg-start .favs > *{width:26px;height:26px;margin:0 auto;border-radius:7px;overflow:hidden;display:flex;align-items:center;justify-content:center;font-size:11px;color:#fff}',
    '.atg-start .favs img{width:100%;height:100%}',
    // Long press menu of the tabs button (iOS context menu).
    '#android-tabs-menu{position:fixed;z-index:60;min-width:210px;border-radius:13px;overflow:hidden;background:var(--glass);border:1px solid var(--border);',
    '  -webkit-backdrop-filter:saturate(180%) blur(24px);backdrop-filter:saturate(180%) blur(24px);box-shadow:0 10px 40px rgba(0,0,0,.25);',
    '  font-family:-apple-system,"SF Pro Text",Roboto,system-ui,sans-serif;transform-origin:top right;animation:atgPop .16s cubic-bezier(.32,.72,0,1)}',
    '@keyframes atgPop{from{opacity:0;transform:scale(.92)}to{opacity:1;transform:none}}',
    '#android-tabs-menu button{display:flex;align-items:center;justify-content:space-between;gap:16px;width:100%;padding:12px 16px;border:0;border-top:1px solid var(--border);background:transparent;color:var(--text);font:inherit;font-size:15px;text-align:left;cursor:pointer}',
    '#android-tabs-menu button:first-child{border-top:0}',
    '#android-tabs-menu button.red{color:var(--red)}',
    '#android-tabs-menu button:active{background:var(--input-bg)}',
    '#android-tabs-scrim{position:fixed;inset:0;z-index:59}',
    // ---- Safari 26 overview: round glass buttons at the top (search, more), cards with a light
    // close button and the title left aligned under them, and a floating bottom bar (+, Private |
    // Tabs, a blue check for Done). Recently closed tabs only on request (More) or while searching.
    '#android-tabgrid{background:linear-gradient(180deg,#eceef3,#e3e5ec)}',
    'body.dark #android-tabgrid{background:linear-gradient(180deg,#1c1c1f,#111113)}',
    '.atg-glass{background:rgba(255,255,255,.72);border:1px solid rgba(255,255,255,.9);box-shadow:0 2px 10px rgba(0,0,0,.10),inset 0 1px 0 rgba(255,255,255,.8);',
    '  -webkit-backdrop-filter:saturate(180%) blur(20px);backdrop-filter:saturate(180%) blur(20px)}',
    'body.dark .atg-glass,#android-tabgrid.private-mode .atg-glass{background:rgba(60,60,67,.55);border-color:rgba(255,255,255,.12);box-shadow:0 2px 10px rgba(0,0,0,.4)}',
    '.atg-top{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:calc(env(safe-area-inset-top,0px) + 10px) 16px 8px}',
    '.atg-circle{flex:0 0 auto;width:46px;height:46px;border-radius:50%;display:flex;align-items:center;justify-content:center;color:var(--text);cursor:pointer;padding:0}',
    '.atg-circle svg{width:20px;height:20px}',
    '.atg-top .atg-search{display:none;flex:1}',
    '.atg-cancel{display:none;border:0;background:transparent;color:var(--blue);font:inherit;font-size:16px;padding:0 2px;cursor:pointer}',
    '#android-tabgrid.searching .atg-circle{display:none}',
    '#android-tabgrid.searching .atg-top .atg-search,#android-tabgrid.searching .atg-cancel{display:flex}',
    '.atg-closed{display:none}',
    '#android-tabgrid.show-closed .atg-closed,#android-tabgrid.searching .atg-closed{display:block}',
    '.atg-scroll{padding-bottom:96px}',
    '.atg-shot{border-radius:22px!important;border:0!important;box-shadow:0 1px 3px rgba(0,0,0,.08),0 6px 18px rgba(0,0,0,.10)!important;background:#fff}',
    'body.dark .atg-shot{background:#2c2c2e}',
    '.atg-card.cur .atg-shot{box-shadow:0 0 0 3px var(--blue),0 6px 18px rgba(0,0,0,.12)!important}',
    '.atg-x{top:8px!important;right:8px!important;width:30px!important;height:30px!important;background:rgba(255,255,255,.78)!important;color:#3c3c43!important;',
    '  box-shadow:0 1px 4px rgba(0,0,0,.15)}',
    'body.dark .atg-x{background:rgba(60,60,67,.7)!important;color:#fff!important}',
    '.atg-label{justify-content:flex-start!important;margin-top:9px!important;padding:0 6px!important;font-size:15px!important;font-weight:600;line-height:19px!important}',
    '.atg-label .atg-fav{width:18px;height:18px}',
    '.atg-bar{position:absolute;left:0;right:0;bottom:0;display:flex!important;align-items:center;justify-content:space-between;gap:10px;padding:14px 16px calc(env(safe-area-inset-bottom,0px) + 14px)!important;',
    '  background:linear-gradient(180deg,rgba(0,0,0,0),rgba(0,0,0,.06))!important;border:0!important;-webkit-backdrop-filter:none!important;backdrop-filter:none!important;pointer-events:none}',
    '.atg-bar > *{pointer-events:auto}',
    '.atg-new{width:54px!important;height:54px!important;color:var(--text)!important}',
    '.atg-new svg{width:24px;height:24px}',
    '.atg-seg{padding:4px!important;border-radius:28px!important;height:54px;box-sizing:border-box;align-items:center}',
    '.atg-seg button{height:44px!important;min-width:96px!important;border-radius:22px!important;font-size:17px!important;font-weight:500!important;color:var(--muted)!important}',
    '.atg-seg button.on{background:rgba(255,255,255,.95)!important;color:var(--text)!important;box-shadow:0 1px 4px rgba(0,0,0,.12)!important;font-weight:600!important}',
    'body.dark .atg-seg button.on,#android-tabgrid.private-mode .atg-seg button.on{background:rgba(120,120,128,.6)!important}',
    '.atg-done{width:54px!important;height:54px!important;padding:0!important;border-radius:50%!important;background:var(--blue)!important;color:#fff!important;display:flex!important;',
    '  align-items:center;justify-content:center;box-shadow:0 3px 12px rgba(10,132,255,.4)}',
    '.atg-done svg{width:24px;height:24px}'
  ].join('\n');

  var ICON = {
    search: '<svg width="15" height="15" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="8.5" cy="8.5" r="6"/><path d="M13 13l5 5"/></svg>',
    x: '<svg width="11" height="11" viewBox="0 0 10 10" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M1.5 1.5l7 7M8.5 1.5l-7 7"/></svg>',
    plus: '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M12 4v16M4 12h16"/></svg>',
    pin: '<svg width="11" height="11" viewBox="0 0 24 24" fill="currentColor"><path d="M16 3l5 5-3 1-4 4 1 5-2 2-4-4-5 5-1-1 5-5-4-4 2-2 5 1 4-4z"/></svg>',
    moon: '<svg width="11" height="11" viewBox="0 0 24 24" fill="currentColor"><path d="M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z"/></svg>',
    sound: '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 9v6h4l5 4V5L8 9z" fill="currentColor"/><path d="M16.5 8.5a5 5 0 0 1 0 7"/></svg>',
    muted: '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 9v6h4l5 4V5L8 9z" fill="currentColor"/><path d="M17 9l5 6M22 9l-5 6"/></svg>',
    chev: '<svg width="12" height="12" viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 4.5l3 3 3-3"/></svg>',
    priv: '<svg width="44" height="44" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M2 11h20"/><path d="M5 11l2.8-6.5h8.4L19 11"/><circle cx="7.5" cy="17.5" r="3.3"/><circle cx="16.5" cy="17.5" r="3.3"/><path d="M10.8 17.3q1.2-1.1 2.4 0"/></svg>',
    shunno: '<svg viewBox="0 0 28 28" fill="none"><rect x="0.5" y="0.5" width="27" height="27" rx="7.5" fill="#0A84FF"/><path d="M21.50 12.27A7.70 7.70 0 1 1 15.73 6.50" stroke="white" stroke-width="3.30" stroke-linecap="round" fill="none"/><circle cx="19.44" cy="8.56" r="1.98" fill="#FFC43D"/></svg>'
  };

  var DOTS = '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="5" cy="12" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="19" cy="12" r="2"/></svg>';
  var CHECK = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>';
  var root, gridEl, closedEl, scrollEl, inputEl, searchBox, segN, segP;

  function build() {
    if (root) return true;
    if (!document.body) return false;
    var s = document.createElement('style');
    s.id = 'shunno-android-tabgrid';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
    root = document.createElement('div');
    root.id = 'android-tabgrid';
    root.setAttribute('role', 'dialog');
    root.setAttribute('aria-label', 'All tabs');
    root.innerHTML =
      '<div class="atg-top atg-anim"><button class="atg-circle atg-glass" id="atg-sbtn" type="button" aria-label="Search tabs">' + ICON.search.replace(/width="15" height="15"/, '') + '</button>' +
      '<label class="atg-search">' + ICON.search +
      '<input id="atg-q" type="search" placeholder="Search tabs" autocomplete="off" enterkeyhint="search">' +
      '<button class="atg-clear" type="button" aria-label="Clear search">✕</button></label>' +
      '<button class="atg-cancel" id="atg-cancel" type="button">Cancel</button>' +
      '<button class="atg-circle atg-glass" id="atg-more" type="button" aria-label="More">' + DOTS + '</button></div>' +
      '<div class="atg-scroll atg-anim"><div class="atg-grid" id="atg-grid"></div><div class="atg-closed" id="atg-closed"></div></div>' +
      '<div class="atg-bar"><button class="atg-new atg-circle atg-glass" id="atg-new" type="button" title="New Tab" aria-label="New Tab">' + ICON.plus + '</button>' +
      '<div class="atg-seg atg-glass" role="tablist"><button type="button" id="atg-seg-p" role="tab">Private</button><button type="button" id="atg-seg-n" role="tab">Tabs</button></div>' +
      '<button class="atg-done" id="atg-done" type="button" aria-label="Done">' + CHECK + '</button></div>';
    document.body.appendChild(root);
    gridEl = root.querySelector('#atg-grid');
    closedEl = root.querySelector('#atg-closed');
    scrollEl = root.querySelector('.atg-scroll');
    inputEl = root.querySelector('#atg-q');
    searchBox = root.querySelector('.atg-search');
    segN = root.querySelector('#atg-seg-n');
    segP = root.querySelector('#atg-seg-p');
    inputEl.addEventListener('input', function () { query = inputEl.value.trim().toLowerCase(); searchBox.classList.toggle('has-q', !!query); render(true); });
    inputEl.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); inputEl.blur(); } });
    root.querySelector('.atg-clear').addEventListener('click', function (e) { e.preventDefault(); inputEl.value = ''; query = ''; searchBox.classList.remove('has-q'); render(true); });
    root.querySelector('#atg-done').addEventListener('click', function () { hide(); });
    root.querySelector('#atg-sbtn').addEventListener('click', function () { root.classList.add('searching'); inputEl.focus(); });
    root.querySelector('#atg-cancel').addEventListener('click', function () {
      root.classList.remove('searching');
      inputEl.value = ''; query = ''; searchBox.classList.remove('has-q'); inputEl.blur(); render(true);
    });
    root.querySelector('#atg-more').addEventListener('click', function (e) { moreMenu(e.currentTarget); });
    root.querySelector('#atg-new').addEventListener('click', newTab);
    segN.addEventListener('click', function () { setMode('normal'); });
    segP.addEventListener('click', function () { setMode('private'); });
    gridEl.addEventListener('click', onGridClick);
    gridEl.addEventListener('contextmenu', onContextMenu);
    gridEl.addEventListener('pointerdown', onDown);
    closedEl.addEventListener('click', function (e) {
      var r = e.target.closest('.atg-row');
      if (r) { msg('REOPEN_CLOSED_TAB:' + r.dataset.n); hide(); }
    });
    // A real Escape key (a hardware keyboard) closes a menu over the grid first, then the grid. Capture
    // phase: it runs before the toolbar's own Escape handler closes the menu. The host's Back calls
    // __androidTabGrid (its synthetic Escape is not trusted and is ignored here).
    window.addEventListener('keydown', function (e) {
      if (open && e.key === 'Escape' && e.isTrusted && !(typeof activeDrawer !== 'undefined' && activeDrawer)) { e.preventDefault(); hide(); }
    }, true);
    return true;
  }

  // ---------------------------------------------------------------- Rendering
  function tabsFor(s) {
    var out = [];
    (s.tabs || []).forEach(function (t, i) { if (!!t.incognito === (mode === 'private')) out.push({ t: t, i: i }); });
    return out;
  }
  function hit(t) {
    if (!query) return true;
    return (t.title || '').toLowerCase().indexOf(query) >= 0 || (t.url || '').toLowerCase().indexOf(query) >= 0;
  }
  function favHtml(t) {
    if (t.incognito) return '<span class="atg-fav" style="background:#8E5BD6">' + ICON.priv.replace('width="44" height="44"', 'width="12" height="12"') + '</span>';
    if (isHome(t)) return '<span class="atg-fav">' + ICON.shunno + '</span>';
    var f = typeof t.favicon === 'string' && t.favicon.indexOf('data:image/') === 0 ? t.favicon : '';
    if (f) return '<img class="atg-fav" alt="" src="' + esc(f) + '">';
    return typeof siteIcon === 'function' ? siteIcon(t.url, t.title, 'atg-fav') : '<span class="atg-fav"></span>';
  }
  function bigIcon(t) {
    if (t.incognito) return '<span class="atg-big">' + ICON.priv + '</span>';
    if (isHome(t)) return '<span class="atg-big">' + ICON.shunno + '</span>';
    var f = typeof t.favicon === 'string' && t.favicon.indexOf('data:image/') === 0 ? t.favicon : '';
    if (f) return '<span class="atg-big" style="background:var(--input-bg)"><img alt="" src="' + esc(f) + '"></span>';
    return typeof siteIcon === 'function' ? siteIcon(t.url, t.title, 'atg-big') : '<span class="atg-big"></span>';
  }
  /** A small Start Page: the emblem and the first eight Favorites, as on the New Tab page. */
  function startHtml() {
    var icons = [].slice.call(document.querySelectorAll('.fav-tile:not(.add) .fav-ic')).slice(0, 8)
      .map(function (n) { return '<span>' + n.innerHTML + '</span>'; }).join('');
    return '<div class="atg-start"><span class="sp">Start Page</span><span class="lg">' + ICON.shunno + '</span>' +
      (icons ? '<span class="cap">Favorites</span><div class="favs">' + icons + '</div>' : '') + '</div>';
  }
  function cardHtml(x, cur, group) {
    var t = x.t;
    var th = thumbs[String(t.id)];
    var title = t.title || (isHome(t) ? 'New Tab' : host(t.url) || 'Untitled');
    var cls = 'atg-card' + (cur ? ' cur' : '') + (t.incognito ? ' priv' : '') + (t.sleeping ? ' sleep' : '') + (group ? ' ingroup' : '');
    var style = group ? ' style="--tg:' + esc(group.color) + '"' : '';
    var shot = th && !isHome(t)
      ? '<img class="thumb" alt="" src="' + esc(th) + '">'
      : (isHome(t) && !t.incognito ? startHtml() : '<div class="atg-ph">' + bigIcon(t) + '<span class="h">' + esc(isHome(t) ? 'New Tab' : host(t.url) || title) + '</span></div>');
    var badges = '';
    if (t.pinned) badges += '<span class="atg-badge" title="Pinned">' + ICON.pin + '</span>';
    if (t.sleeping) badges += '<span class="atg-badge" title="Sleeping">' + ICON.moon + '</span>';
    if (t.playing_audio || t.muted) badges += '<button class="atg-badge atg-mute" type="button" title="' + (t.muted ? 'Unmute' : 'Mute') + '" aria-label="' + (t.muted ? 'Unmute' : 'Mute') + '">' + (t.muted ? ICON.muted : ICON.sound) + '</button>';
    return '<div class="' + cls + '"' + style + ' data-i="' + x.i + '" data-id="' + esc(t.id) + '" role="button" aria-label="' + esc(title) + (cur ? ' (current tab)' : '') + '">' +
      '<div class="atg-shot">' + shot +
      '<button class="atg-x" type="button" title="Close Tab" aria-label="Close ' + esc(title) + '">' + ICON.x + '</button>' +
      (badges ? '<div class="atg-badges">' + badges + '</div>' : '') + '</div>' +
      '<div class="atg-label">' + favHtml(t) + '<span class="t">' + esc(title) + '</span></div></div>';
  }
  function stateKey(s) {
    var tabs = (s.tabs || []).map(function (t) {
      return [t.id, t.title, t.url, t.incognito, t.pinned, t.sleeping, t.group, t.muted, t.playing_audio, (t.favicon || '').length].join('\u0001');
    }).join('\u0002');
    var groups = JSON.stringify(s.tab_groups || []);
    var th = Object.keys(thumbs).map(function (k) { return k + ':' + thumbs[k].length; }).join(',');
    return [tabs, s.active_tab, groups, th, closed.length, closed.map(function (c) { return c.url; }).join('|'), mode, query].join('\u0003');
  }
  function render(force) {
    if (!open || !root) return;
    var s = st();
    if (!s) return;
    if (dragging) { pendingRender = true; return; }
    var key = stateKey(s);
    if (!force && key === lastKey) return;
    lastKey = key;
    var all = tabsFor(s);
    var nNormal = (s.tabs || []).filter(function (t) { return !t.incognito; }).length;
    var nPriv = (s.tabs || []).length - nNormal;
    segN.textContent = nNormal === 1 ? '1 Tab' : nNormal + ' Tabs';
    segP.textContent = nPriv ? 'Private · ' + nPriv : 'Private';
    segN.classList.toggle('on', mode === 'normal');
    segP.classList.toggle('on', mode === 'private');
    segN.setAttribute('aria-selected', String(mode === 'normal'));
    segP.setAttribute('aria-selected', String(mode === 'private'));
    root.classList.toggle('private-mode', mode === 'private');
    inputEl.placeholder = mode === 'private' ? 'Search private tabs' : 'Search tabs';

    var groups = {};
    (s.tab_groups || []).forEach(function (g) { groups[g.id] = g; });
    var counts = {};
    all.forEach(function (x) { if (x.t.group != null) counts[x.t.group] = (counts[x.t.group] || 0) + 1; });
    var shown = all.filter(function (x) { return hit(x.t); });
    var h = '';
    var prevGroup = null;
    var seenGroups = {};
    shown.forEach(function (x) {
      var g = x.t.group != null ? groups[x.t.group] : null;
      if (g && prevGroup !== g.id && !seenGroups[g.id]) {
        seenGroups[g.id] = true;
        var collapsed = !!g.collapsed && !query;
        h += '<button type="button" class="atg-gh' + (collapsed ? ' collapsed' : '') + '" data-g="' + esc(g.id) + '" style="--tg:' + esc(g.color) + '">' +
          '<span class="dot"></span><span>' + esc(g.name || 'Unnamed group') + '</span><span class="ct">' + (counts[g.id] || 0) + '</span>' +
          '<span class="chev">' + ICON.chev + '</span></button>';
      }
      prevGroup = g ? g.id : null;
      if (g && g.collapsed && !query) return;
      h += cardHtml(x, x.i === s.active_tab, g);
    });
    if (!shown.length) {
      if (query) h = '<div class="atg-empty">No matching tabs</div>';
      else if (mode === 'private') h = '<div class="atg-empty">' + ICON.priv + '<b>Private Browsing</b>' +
        '<span>Private tabs are not saved in your history. Their cookies and site data are deleted when the last private tab closes.</span>' +
        '<button class="atg-pill" type="button" data-act="new-private">New Private Tab</button></div>';
      else h = '<div class="atg-empty"><b>No open tabs</b><button class="atg-pill" type="button" data-act="new-tab">New Tab</button></div>';
    }
    gridEl.innerHTML = h;

    var ch = '';
    if (mode === 'normal') {
      var rows = closed.map(function (t, n) { return { t: t, n: n }; }).filter(function (x) { return hit(x.t); }).slice(0, 8);
      if (rows.length) {
        ch = '<div class="lbl">Recently Closed</div><div class="box">' + rows.map(function (x) {
          return '<button type="button" class="atg-row" data-n="' + x.n + '">' + favHtml(x.t) + '<span class="t">' + esc(x.t.title || x.t.url || 'Page') + '</span><span class="u">' + esc(host(x.t.url)) + '</span></button>';
        }).join('') + '</div>';
      }
    }
    closedEl.innerHTML = ch;
  }

  function updateCount(s) {
    if (!s) return;
    var n = (s.tabs || []).length;
    var label = n > 99 ? '∞' : String(n);
    var tb = document.getElementById('android-tabs-tb');
    if (tb) {
      tb.title = n === 1 ? '1 tab' : n + ' tabs';
      tb.setAttribute('aria-label', 'Tabs, ' + n + ' open');
    }
    var b = document.getElementById('android-tabs-btn');
    if (!b) return;
    var sp = b.firstChild;
    if (sp && sp.textContent !== label) sp.textContent = label;
    b.title = n === 1 ? '1 tab' : n + ' tabs';
    b.setAttribute('aria-label', 'All tabs, ' + n + ' open');
  }

  // ---------------------------------------------------------------- Show and hide
  function show() {
    if (!build()) return;
    closeMenu();
    // Card shape: about 2:3 on a phone, as Safari's (taller than wide, shorter than the screen).
    root.style.setProperty('--atg-ratio', document.documentElement.classList.contains('phone') ? '0.68' : '0.75');
    var s = st();
    if (typeof activeDrawer !== 'undefined' && activeDrawer && typeof closeDrawer === 'function') closeDrawer();
    clearTimeout(hideTimer);
    var cur = s && s.tabs && s.tabs[s.active_tab];
    mode = cur && cur.incognito ? 'private' : 'normal';
    query = '';
    inputEl.value = '';
    searchBox.classList.remove('has-q');
    root.classList.remove('searching', 'show-closed');
    open = true;
    lastKey = '';
    root.classList.remove('leaving');
    root.classList.add('show');
    if (!reduce()) { root.classList.add('entering'); void root.offsetWidth; }
    render(true);
    requestAnimationFrame(function () { root.classList.remove('entering'); });
    msg('TAB_GRID:1');
    msg('CLOSED_TABS_GET');
    // The current tab in view (Safari scrolls the grid to it).
    var c = gridEl.querySelector('.atg-card.cur');
    if (c) c.scrollIntoView({ block: 'center' });
    c = null;
    if (c) c.scrollIntoView({ block: 'center' });
  }
  function hide() {
    if (!open) return;
    open = false;
    dragging = null;
    if (document.activeElement === inputEl) inputEl.blur();
    if (typeof activeDrawer !== 'undefined' && activeDrawer && typeof closeDrawer === 'function') closeDrawer();
    if (reduce()) { finishHide(); return; }
    root.classList.add('leaving');
    clearTimeout(hideTimer);
    hideTimer = setTimeout(finishHide, 220);
  }
  function finishHide() {
    root.classList.remove('show', 'leaving', 'entering');
    gridEl.innerHTML = '';
    closedEl.innerHTML = '';
    lastKey = '';
    msg('TAB_GRID:0');
  }
  function setMode(m) {
    if (mode === m) return;
    mode = m;
    scrollEl.scrollTop = 0;
    render(true);
  }
  function newTab() {
    if (mode === 'private') msg('NEW_INCOGNITO');
    else if (typeof openNewTab === 'function') openNewTab();
    else msg('NEW_TAB');
    hide();
  }

  // ---------------------------------------------------------------- Input
  var suppressClick = false;
  function onGridClick(e) {
    if (suppressClick) { suppressClick = false; e.preventDefault(); return; }
    var act = e.target.closest('[data-act]');
    if (act) {
      if (act.dataset.act === 'new-private') msg('NEW_INCOGNITO');
      else if (typeof openNewTab === 'function') openNewTab(); else msg('NEW_TAB');
      hide();
      return;
    }
    var gh = e.target.closest('.atg-gh');
    if (gh) { msg('GROUP_TOGGLE:' + gh.dataset.g); return; }
    var card = e.target.closest('.atg-card');
    if (!card) return;
    var i = +card.dataset.i;
    if (e.target.closest('.atg-x')) { closeCard(card, i, 0); return; }
    if (e.target.closest('.atg-mute')) { msg('TOGGLE_MUTE_TAB:' + i); return; }
    msg('SWITCH_TAB:' + i);
    hide();
  }
  function onContextMenu(e) {
    var card = e.target.closest('.atg-card');
    var gh = e.target.closest('.atg-gh');
    if (!card && !gh) return;
    e.preventDefault();
    // On touch screens a long press can fire both our timer and contextmenu; open the menu once.
    if (Date.now() - lastMenuAt < 800) return;
    menuFor(card, gh);
  }
  var lastMenuAt = 0;
  function menuFor(card, gh) {
    lastMenuAt = Date.now();
    if (card && typeof openTabMenu === 'function') openTabMenu(+card.dataset.i, card.querySelector('.atg-label') || card);
    else if (gh && typeof openGroupMenu === 'function') openGroupMenu(+gh.dataset.g, gh);
  }
  function closeCard(card, i, dir) {
    if (card.classList.contains('closing')) return;
    card.classList.add('closing');
    card.style.pointerEvents = 'none';
    if (!reduce()) {
      card.style.transform = dir ? 'translateX(' + (dir * 110) + '%)' : 'scale(.85)';
      card.style.opacity = '0';
    }
    // The host's new state re-renders the grid; the card is gone from it then.
    setTimeout(function () { msg('CLOSE_TAB:' + i); }, reduce() ? 0 : 160);
  }

  // Swipe sideways to close (Safari), long press for the tab menu. Vertical moves scroll the grid
  // (touch-action: pan-y), so only horizontal moves reach here as a drag.
  function onDown(e) {
    if (e.button !== undefined && e.button !== 0) return;
    var card = e.target.closest('.atg-card');
    var gh = e.target.closest('.atg-gh');
    if (!card && !gh) return;
    if (e.target.closest('.atg-x,.atg-mute')) return;
    var d = { card: card, gh: gh, id: e.pointerId, x: e.clientX, y: e.clientY, dx: 0, horiz: false, lp: null, done: false };
    d.lp = setTimeout(function () {
      if (d.horiz || d.done) return;
      d.done = true;
      suppressClick = true;
      setTimeout(function () { suppressClick = false; }, 700);
      if (navigator.vibrate) { try { navigator.vibrate(12); } catch (x) {} }
      end();
      menuFor(card, gh);
    }, 480);
    function move(ev) {
      if (ev.pointerId !== d.id || d.done) return;
      var dx = ev.clientX - d.x, dy = ev.clientY - d.y;
      if (!d.horiz) {
        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) clearTimeout(d.lp);
        if (card && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.3) {
          d.horiz = true;
          dragging = d;
          card.classList.add('drag');
          try { card.setPointerCapture(d.id); } catch (x) {}
        } else if (Math.abs(dy) > 10) { end(); return; }
      }
      if (d.horiz) {
        d.dx = dx;
        card.style.transform = 'translateX(' + dx + 'px)';
        card.style.opacity = String(Math.max(0.15, 1 - Math.abs(dx) / (card.offsetWidth * 1.2)));
      }
    }
    function up(ev) {
      if (ev.pointerId !== d.id) return;
      clearTimeout(d.lp);
      if (d.horiz) {
        suppressClick = true;
        setTimeout(function () { suppressClick = false; }, 0);
        card.classList.remove('drag');
        var w = card.offsetWidth || 150;
        if (ev.type === 'pointerup' && Math.abs(d.dx) > w * 0.35) closeCard(card, +card.dataset.i, d.dx > 0 ? 1 : -1);
        else { card.style.transform = ''; card.style.opacity = ''; }
      }
      end();
    }
    function end() {
      clearTimeout(d.lp);
      window.removeEventListener('pointermove', move);
      window.removeEventListener('pointerup', up);
      window.removeEventListener('pointercancel', up);
      if (dragging === d) dragging = null;
      if (pendingRender) { pendingRender = false; setTimeout(function () { render(false); }, 0); }
    }
    window.addEventListener('pointermove', move);
    window.addEventListener('pointerup', up);
    window.addEventListener('pointercancel', up);
  }

  // ---------------------------------------------------------------- Toolbar hooks
  function addButton() {
    var bar = document.getElementById('tab-bar');
    if (!bar || document.getElementById('android-tabs-btn')) return;
    var b = document.createElement('button');
    b.id = 'android-tabs-btn';
    b.type = 'button';
    b.title = 'All tabs';
    b.setAttribute('aria-label', 'All tabs');
    b.innerHTML = '<span>1</span>';
    b.onclick = function () { show(); };
    var spacer = bar.querySelector('.win-drag-spacer');
    bar.insertBefore(b, spacer || null);
    // The Shunno emblem opened a small "Search tabs" list; on Android it opens the grid, which has
    // the same search and the recently closed tabs. Ctrl+Shift+A still opens the list.
    var em = document.getElementById('btn-tabsearch');
    if (em) {
      em.onclick = function (ev) { if (ev) ev.stopPropagation(); show(); };
      em.title = 'All tabs';
    }
    updateCount(st());
  }
  // ---------------------------------------------------------------- Phone toolbar (Safari on iPhone)
  function phoneWidth() {
    var on = window.innerWidth < 600;
    document.documentElement.classList.toggle('phone', on);
  }
  var menuEl = null, scrimEl = null;
  function closeMenu() {
    if (menuEl) { menuEl.remove(); menuEl = null; }
    if (scrimEl) { scrimEl.remove(); scrimEl = null; }
  }
  /** An iOS style menu of [label, className, run] rows next to [anchor]. */
  function menuAt(anchor, items, alignLeft) {
    closeMenu();
    scrimEl = document.createElement('div');
    scrimEl.id = 'android-tabs-scrim';
    scrimEl.onclick = closeMenu;
    menuEl = document.createElement('div');
    menuEl.id = 'android-tabs-menu';
    menuEl.setAttribute('role', 'menu');
    items.forEach(function (it) {
      var b = document.createElement('button');
      b.type = 'button';
      b.setAttribute('role', 'menuitem');
      b.textContent = it[0];
      if (it[1]) b.className = it[1];
      b.onclick = function () { closeMenu(); it[2](); };
      menuEl.appendChild(b);
    });
    document.body.appendChild(scrimEl);
    document.body.appendChild(menuEl);
    var r = anchor.getBoundingClientRect();
    if (alignLeft) { menuEl.style.left = Math.max(8, r.left) + 'px'; menuEl.style.transformOrigin = 'top left'; }
    else menuEl.style.right = Math.max(8, window.innerWidth - r.right) + 'px';
    menuEl.style.top = (r.bottom + 8) + 'px';
  }
  /** The overview's More: Recently Closed Tabs, Close All Tabs (asked again, as Safari does). */
  function moreMenu(anchor) {
    var s = st();
    var priv = mode === 'private';
    var n = s && s.tabs ? s.tabs.filter(function (t) { return !!t.incognito === priv; }).length : 0;
    var items = [['Recently Closed Tabs', '', function () { root.classList.add('show-closed'); msg('CLOSED_TABS_GET'); setTimeout(function () { closedEl.scrollIntoView({ block: 'start', behavior: 'smooth' }); }, 60); }]];
    if (n) items.push(['Close All ' + n + (n === 1 ? ' Tab' : ' Tabs'), 'red', function () {
      menuAt(anchor, [['Close All ' + n + (n === 1 ? ' Tab' : ' Tabs'), 'red', function () { msg('CLOSE_ALL_TABS:' + (priv ? 'private' : 'normal')); if (!priv) hide(); }], ['Cancel', '', function () {}]]);
    }]);
    menuAt(anchor, items);
  }
  function openMenu(anchor) {
    closeMenu();
    var s = st();
    var cur = s && s.tabs && s.tabs[s.active_tab];
    scrimEl = document.createElement('div');
    scrimEl.id = 'android-tabs-scrim';
    scrimEl.onclick = closeMenu;
    menuEl = document.createElement('div');
    menuEl.id = 'android-tabs-menu';
    menuEl.setAttribute('role', 'menu');
    var items = [['Close This Tab', 'red', function () { if (s) msg('CLOSE_TAB:' + s.active_tab); }],
      ['New Private Tab', '', function () { msg('NEW_INCOGNITO'); }],
      ['New Tab', '', function () { msg('NEW_TAB'); }]];
    if (!cur) items.shift();
    items.forEach(function (it) {
      var b = document.createElement('button');
      b.type = 'button';
      b.setAttribute('role', 'menuitem');
      b.textContent = it[0];
      if (it[1]) b.className = it[1];
      b.onclick = function () { closeMenu(); it[2](); };
      menuEl.appendChild(b);
    });
    document.body.appendChild(scrimEl);
    document.body.appendChild(menuEl);
    var r = anchor.getBoundingClientRect();
    var bottom = document.documentElement.classList.contains('bar-bottom');
    menuEl.style.right = Math.max(8, window.innerWidth - r.right) + 'px';
    if (bottom) { menuEl.style.bottom = (window.innerHeight - r.top + 6) + 'px'; menuEl.style.transformOrigin = 'bottom right'; }
    else menuEl.style.top = (r.bottom + 6) + 'px';
    msg('SHEET:1'); // the toolbar takes the whole window (and the touches) while the menu is up
    var restore = function () { msg('SHEET:0'); };
    scrimEl.addEventListener('click', restore);
    menuEl.addEventListener('click', restore);
  }
  function addToolbarButton() {
    var ctl = document.getElementById('btn-controls');
    if (!ctl || document.getElementById('android-tabs-tb')) return;
    var b = document.createElement('button');
    b.id = 'android-tabs-tb';
    b.className = 'tb';
    b.type = 'button';
    b.title = 'Tabs';
    // Safari's tabs glyph: two overlapping rounded squares.
    b.innerHTML = '<svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"><rect x="2" y="6" width="12" height="12" rx="3"/><path d="M6 6V5a3 3 0 0 1 3-3h6a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-1"/></svg>';
    var timer = null, long = false;
    b.addEventListener('pointerdown', function () { long = false; clearTimeout(timer); timer = setTimeout(function () { long = true; openMenu(b); }, 450); });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) { b.addEventListener(ev, function () { clearTimeout(timer); }); });
    b.addEventListener('contextmenu', function (e) { e.preventDefault(); });
    b.addEventListener('click', function () { if (long) { long = false; return; } show(); });
    ctl.parentNode.insertBefore(b, ctl);
  }
  function hook() {
    build();
    phoneWidth();
    window.addEventListener('resize', phoneWidth);
    addToolbarButton();
    addButton();
    var f = window.renderChromeState;
    if (typeof f === 'function' && !f.__tabgrid) {
      var g = function () {
        var r = f.apply(this, arguments);
        try {
          var s = arguments[0] || st();
          updateCount(s);
          var n = s && s.tabs ? s.tabs.length : 0;
          // A tab closed from the tab menu: the recently closed list has a new first row.
          if (open && n < lastCount) msg('CLOSED_TABS_GET');
          lastCount = n;
          if (open) render(false);
        } catch (e) {}
        return r;
      };
      g.__tabgrid = true;
      window.renderChromeState = g;
    }
    var c = window.__setClosedTabs;
    if (typeof c === 'function' && !c.__tabgrid) {
      var h = function (list) {
        closed = Array.isArray(list) ? list.filter(function (t) { return t && typeof t === 'object'; }) : [];
        var r = c.apply(this, arguments);
        try { if (open) render(false); } catch (e) {}
        return r;
      };
      h.__tabgrid = true;
      window.__setClosedTabs = h;
    }
  }

  try {
    Object.defineProperty(window, '__androidTabThumbs', {
      value: function (map, replace) {
        if (replace) thumbs = {};
        if (map && typeof map === 'object') Object.keys(map).forEach(function (k) {
          var v = map[k];
          if (typeof v === 'string' && /^data:image\/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+$/.test(v)) thumbs[String(k)] = v;
          else if (v == null) delete thumbs[String(k)];
        });
        // Thumbnails of tabs that are gone.
        var s = st();
        if (s && s.tabs) {
          var live = {};
          s.tabs.forEach(function (t) { live[String(t.id)] = true; });
          Object.keys(thumbs).forEach(function (k) { if (!live[k]) delete thumbs[k]; });
        }
        if (open) render(false);
      },
      writable: false, configurable: false
    });
    Object.defineProperty(window, '__androidTabGrid', {
      value: function (on) { if (on) show(); else hide(); return open; },
      writable: false, configurable: false
    });
  } catch (e) {}

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', hook, { once: true });
  else hook();
})();
