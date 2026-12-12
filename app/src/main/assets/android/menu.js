// Android page menu (the menu button in the address pill). Shunno's own layout, with ideas from
// Safari and iOS Settings rather than a copy of Safari's list:
//   - this site: name and how many ads and trackers were blocked, opens Privacy and Security;
//   - four action tiles: Share, Bookmark, Find, Reader;
//   - Zoom stepper and a Desktop Site switch;
//   - grouped lists: Downloads, Bookmarks and History, Full Screen; then Tabs and Windows,
//     Privacy and Security, Settings, which slide in with a Back button. Loaded after adapter.js and tabgrid.js on the toolbar page (windows/chrome.html,
// used unchanged).
//
// The Windows Controls panel stays the source of truth: its cards and grids are moved (not copied)
// into the submenus, so their ids, handlers and the state updates in chrome.html keep working. Rows
// of the main list call the same messages and functions the Windows buttons call.
(function () {
  'use strict';
  if (window.__androidMenu) return;

  function st() { return (typeof lastState !== 'undefined' && lastState) || null; }
  function msg(m) { if (typeof send === 'function') send(m); }
  function close() { if (typeof closeDrawer === 'function') closeDrawer(); }

  var I = function (d) { return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">' + d + '</svg>'; };
  var ICON = {
    share: I('<path d="M12 3v12M8 7l4-4 4 4"/><path d="M7 11H6a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-6a2 2 0 0 0-2-2h-1"/>'),
    bookmark: I('<path d="M7 3.5h10a1 1 0 0 1 1 1V21l-6-4-6 4V4.5a1 1 0 0 1 1-1z"/>'),
    library: I('<path d="M3 5.5c3-1.5 6-1.5 9 0v14c-3-1.5-6-1.5-9 0z"/><path d="M21 5.5c-3-1.5-6-1.5-9 0v14c3-1.5 6-1.5 9 0z"/>'),
    find: I('<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h4"/><path d="M14 3l5 5v3"/><circle cx="16.5" cy="16.5" r="3"/><path d="M18.7 18.7L21 21"/>'),
    zoom: I('<circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L21 21M10.5 7.5v6M7.5 10.5h6"/>'),
    reader: I('<path d="M12 6.5C10 5 7 4.5 3 4.6v13c4-.1 7 .4 9 1.9 2-1.5 5-2 9-1.9v-13c-4-.1-7 .4-9 1.9z"/><path d="M12 6.5v13"/>'),
    desktop: I('<rect x="3" y="4" width="18" height="12" rx="1.5"/><path d="M9 20h6M12 16v4"/>'),
    mobile: I('<rect x="7" y="2.5" width="10" height="19" rx="2"/><path d="M11 18.5h2"/>'),
    tabs: I('<rect x="4" y="4" width="16" height="16" rx="3"/><path d="M10 14l4-4M11 10h3v3"/>'),
    privacy: I('<path d="M12 3l8 3v5c0 5-3.5 8.5-8 10-4.5-1.5-8-5-8-10V6z"/><path d="M12 3v18" /><path d="M12 6l5.5 2v3c0 3.6-2.3 6.4-5.5 7.7z" fill="currentColor" stroke="none"/>'),
    settings: I('<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>'),
    reopen: I('<path d="M4 12a8 8 0 1 0 2.3-5.7L4 8.6"/><path d="M4 4v4.6h4.6"/>'),
    hide: I('<path d="M4 4l6 6M4 4v5M4 4h5M20 20l-6-6M20 20v-5M20 20h-5"/>'),
    newtab: I('<rect x="4" y="4" width="16" height="16" rx="3"/><path d="M12 8.5v7M8.5 12h7"/>'),
    privtab: I('<path d="M3 11h18"/><path d="M6 11l2.5-6h7l2.5 6"/><circle cx="7.5" cy="16.5" r="3"/><circle cx="16.5" cy="16.5" r="3"/><path d="M10.5 16.3q1.5-1.2 3 0"/>'),
    window: I('<rect x="3" y="5" width="18" height="14" rx="2"/><path d="M3 9h18"/>'),
    beside: I('<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M12 4v16"/>'),
    split: I('<rect x="3" y="4" width="8" height="16" rx="2"/><rect x="13" y="4" width="8" height="16" rx="2"/>'),
    sleep: I('<path d="M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z"/>'),
    save: I('<path d="M12 4v11M7.5 10.5L12 15l4.5-4.5"/><path d="M4 17v2a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-2"/>'),
    pdf: I('<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5M9 13h6M9 17h4"/>'),
    speed: I('<path d="M4 6l7 6-7 6zM13 6l7 6-7 6z"/>'),
    palette: I('<path d="M9 6a3 3 0 1 0-3 3h12a3 3 0 1 0-3-3v12a3 3 0 1 0 3-3H6a3 3 0 1 0 3 3z"/>'),
    shield: I('<path d="M12 3l8 3v5c0 5-3.5 8.5-8 10-4.5-1.5-8-5-8-10V6z"/><path d="M9 12l2 2 4-4"/>'),
    lock: I('<rect x="5" y="10" width="14" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>'),
    key: I('<circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M16 7l3 3M18 5l2 2"/>'),
    chev: '<svg class="am-chev" viewBox="0 0 10 16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2.5 2l6 6-6 6"/></svg>',
    back: '<svg viewBox="0 0 10 16" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M8 2L2 8l6 6"/></svg>'
  };

  var css = [
    '#panel-controls.am-on > :not(#amenu){display:none!important}',
    '#amenu{font-family:-apple-system,"SF Pro Text",Roboto,system-ui,sans-serif;color:var(--text);margin:-4px}',
    '#amenu .am-page{display:none}',
    '#amenu .am-page.on{display:block;animation:amIn .38s cubic-bezier(.32,.72,0,1)}',
    '#amenu .am-page.on.back{animation:amBack .38s cubic-bezier(.32,.72,0,1)}',
    '@keyframes amIn{from{opacity:.3;transform:translateX(100%)}to{opacity:1;transform:none}}',
    '@keyframes amBack{from{opacity:.3;transform:translateX(-30%)}to{opacity:1;transform:none}}',
    '@media (prefers-reduced-motion: reduce){#amenu .am-page.on{animation:none}}',
    '#amenu .am-page.on.still{animation:none}',
    '.am-grp{padding:2px 0}',
    '.am-grp + .am-grp{border-top:1px solid var(--border);margin-top:2px;padding-top:4px}',
    '.am-row{display:flex;align-items:center;gap:11px;width:100%;min-height:40px;padding:0 11px;border:0;border-radius:12px;background:transparent;color:var(--text);',
    '  font:inherit;font-size:14.5px;text-align:left;cursor:pointer;-webkit-tap-highlight-color:transparent}',
    '.am-row:active{background:rgba(120,120,128,.16)}',
    '.am-row svg{flex:0 0 auto;width:19px;height:19px}',
    '.am-row .am-l{flex:1 1 auto;min-width:0;line-height:1.2;padding:7px 0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}',
    '.am-row .am-v{flex:0 0 auto;color:var(--muted);font-size:13px}',
    '.am-row .am-chev{width:8px;height:14px;color:var(--muted)}',
    '.am-row.dim{opacity:.4;pointer-events:none}',
    '.am-zoom{flex:0 0 auto;display:flex;align-items:center;gap:2px;border-radius:9px;background:rgba(120,120,128,.14);padding:2px}',
    '.am-zoom button{width:30px;height:24px;border:0;border-radius:7px;background:transparent;color:var(--text);font:inherit;font-size:16px;line-height:1;cursor:pointer}',
    '.am-zoom button:active{background:rgba(120,120,128,.22)}',
    '.am-zoom .pct{min-width:42px;border:0;background:transparent;color:var(--text);font:inherit;font-size:13px;font-weight:600;text-align:center;cursor:pointer}',
    '.am-head{display:grid;grid-template-columns:64px 1fr 64px;align-items:center;min-height:34px;padding:0 2px;margin-bottom:2px}',
    '.am-head h3{margin:0;text-align:center;font-size:15px;font-weight:600}',
    '.am-head .am-back{display:flex;align-items:center;gap:3px;height:32px;padding:0 6px;border:0;background:transparent;color:var(--blue);font:inherit;font-size:15px;cursor:pointer}',
    '.am-head .am-back svg{width:9px;height:15px}',
    // "‹ Menu" on panels opened from the menu (Downloads, Bookmarks, Content Blocker, ...).
    '.am-ret{display:none;align-items:center;gap:4px;height:34px;margin:-6px 0 2px -6px;padding:0 6px;border:0;background:transparent;color:var(--blue);font:inherit;font-size:15px;cursor:pointer}',
    '.am-ret svg{width:9px;height:15px}',
    '.am-from > .am-ret{display:inline-flex}',
    // Site card, action tiles, inset groups (iOS Settings), switch.
    '#amenu .am-page[data-page="main"] .am-grp{border-radius:12px;background:rgba(120,120,128,.09);padding:0;margin:6px 2px 0;overflow:hidden}',
    '#amenu .am-page[data-page="main"] .am-grp + .am-grp{border-top:0;padding-top:0}',
    '#amenu .am-page[data-page="main"] .am-grp .am-row{border-radius:0;min-height:40px}',
    '#amenu .am-page[data-page="main"] .am-grp .am-row + .am-row{border-top:1px solid var(--border)}',
    '.am-site{display:flex;align-items:center;gap:10px;width:calc(100% - 4px);margin:2px 2px 0;padding:7px 10px;border:0;border-radius:12px;',
    '  background:rgba(120,120,128,.09);color:var(--text);font:inherit;text-align:left;cursor:pointer}',
    '.am-site:active{background:rgba(120,120,128,.18)}',
    '.am-site .ic{flex:0 0 auto;width:28px;height:28px;border-radius:7px;display:flex;align-items:center;justify-content:center;background:var(--blue);color:#fff}',
    '.am-site .ic svg{width:17px;height:17px}',
    '.am-site .tx{flex:1 1 auto;min-width:0}',
    '.am-site .nm{font-size:14.5px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}',
    '.am-site .sb{font-size:12px;color:var(--muted);margin-top:0}',
    '.am-site .am-chev{flex:0 0 auto;width:8px;height:14px;color:var(--muted)}',
    '.am-tiles{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:6px;margin:6px 2px 0}',
    '.am-tile{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4px;min-height:54px;padding:6px 2px;border:0;border-radius:12px;',
    '  background:rgba(120,120,128,.09);color:var(--text);font:inherit;font-size:11.5px;font-weight:500;cursor:pointer;-webkit-tap-highlight-color:transparent}',
    '.am-tile:active{background:rgba(120,120,128,.2)}',
    '.am-tile svg{width:20px;height:20px}',
    '.am-tile.on{color:var(--blue)}',
    '.am-tile.on svg path{fill:currentColor}',
    '.am-tile.dim{opacity:.4;pointer-events:none}',
    '.am-sw{flex:0 0 auto;position:relative;width:40px;height:24px;border-radius:12px;background:rgba(120,120,128,.32);transition:background .2s}',
    '.am-sw::after{content:"";position:absolute;top:2px;left:2px;width:20px;height:20px;border-radius:50%;background:#fff;box-shadow:0 2px 4px rgba(0,0,0,.2);transition:transform .2s cubic-bezier(.32,.72,0,1)}',
    '.am-sw.on{background:#34c759}',
    '.am-sw.on::after{transform:translateX(16px)}',
    '.am-cap{margin:8px 10px 4px;font-size:11px;font-weight:600;color:var(--muted);text-transform:uppercase;letter-spacing:.03em}',
    // Windows cards inside the submenus: no card chrome, iOS list rows for the switches.
    '#amenu .card{background:transparent!important;border:0!important;box-shadow:none!important;padding:0 6px!important;margin:0!important}',
    // Compact sheets: one width for the menu and its panels (the tab and group menus keep theirs).
    '#floating-sheet:not([data-panel="tabmenu"]):not([data-panel="groupmenu"]){width:min(372px,calc(100vw - 24px))!important;max-width:none!important}',
    '#floating-sheet .sheet-scroll{padding:10px}',
    '#amenu .grid-toggles{display:grid!important;grid-template-columns:repeat(auto-fill,minmax(max(140px,calc(50% - 3px)),1fr));gap:6px;margin:0 0 6px;background:none}',
    '#amenu .grid-toggles .toggle-tile{display:flex!important;align-items:center;justify-content:space-between;gap:6px;min-height:40px;padding:4px 8px 4px 10px!important;',
    '  border:0!important;border-radius:10px;background:rgba(120,120,128,.09)!important;font-size:12.5px;line-height:1.2;margin:0!important}',
    '#amenu .grid-toggles .toggle-tile > span{white-space:nowrap!important;overflow:hidden!important;text-overflow:ellipsis;min-width:0}',
    // The emoji before each name are left out: compact tiles, names on one line.
    '#amenu .toggle-tile .em{display:none}',
    '#amenu .grid-toggles .toggle-tile select{max-width:84px}',
    // Tabs and Windows, Privacy and Security: actions as tiles, two per row.
    '#amenu .am-page[data-page="tab"] .am-grp,#amenu .am-page[data-page="privacy"] .am-grp{display:grid;grid-template-columns:repeat(auto-fill,minmax(max(140px,calc(50% - 3px)),1fr));gap:6px;padding:0;margin:0 2px 6px}',
    '#amenu .am-page[data-page="tab"] .am-grp + .am-grp,#amenu .am-page[data-page="privacy"] .am-grp + .am-grp{border-top:0;padding-top:0}',
    '#amenu .am-page[data-page="tab"] .am-row,#amenu .am-page[data-page="privacy"] .am-row{gap:8px;padding:0 9px;border-radius:10px;background:rgba(120,120,128,.09);font-size:13px}',
    '#amenu .am-page[data-page="tab"] .am-row:active,#amenu .am-page[data-page="privacy"] .am-row:active{background:rgba(120,120,128,.2)}',
    '#amenu .am-page[data-page="tab"] .am-row .am-l,#amenu .am-page[data-page="privacy"] .am-row .am-l{padding:5px 0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}',
    '#amenu .am-page[data-page="tab"] .am-row,#amenu .am-page[data-page="privacy"] .am-row{min-height:40px}',
    '#amenu .am-page[data-page="tab"] .am-row svg,#amenu .am-page[data-page="privacy"] .am-row svg{width:17px;height:17px}',
    // Content Blocker: the filter lists two per row, the group names across.
    '#cb-lists{display:grid;grid-template-columns:repeat(auto-fill,minmax(max(150px,calc(50% - 3px)),1fr));column-gap:6px;padding:2px 0 6px}',
    '#cb-lists .cb-site{grid-column:1/-1}',
    // Bookmarks and History: the Windows library is 340 px wide; here it fills the sheet.
    '#panel-bookmarks .lib{width:auto}',
    '#cb-lists .cb-row{min-height:34px;cursor:pointer;font-size:12px;padding:2px 8px}',
    '#cb-lists .cb-row.am-span{grid-column:1/-1}',
    '#amenu .am-page[data-page="tab"] .am-row .am-chev,#amenu .am-page[data-page="privacy"] .am-row .am-chev{display:none}',
    '#amenu .am-page[data-page="tab"] .am-row .am-v{font-size:13px}',
    // A lone last tile spans the row (no hole in the grid).
    // (By script, spanLast: hidden tiles such as Auto-PiP would upset a CSS :nth-child count.)
    '#amenu .am-span{grid-column:1/-1}',
    // A grid where some name would not fit on one line (fonts differ by phone) goes to one column.
    '#amenu .am-one,#cb-lists.am-one{grid-template-columns:minmax(0,1fr)!important}',
    // Settings: the sections that are now rows of the main list are hidden in the Windows card.
    '#amenu .am-hide{display:none!important}',
    // Hidden on Android (two rules: a WebView without :has() drops only the second).
    '#amenu .toggle-tile.am-gone{display:none!important}',
    '#amenu .toggle-tile:has([onclick*="auto_pip"]){display:none!important}',
    '#amenu .menu-sec{margin:8px 6px 4px!important}',
    // One type scale for every sheet (it had drifted: 10.5 to 13 px headings, 11.5 to 13 px labels):
    //   title 15/600 · section 13/600 · caption 11/600 caps · label 13 · button 12.5/600 · note 12.
    '#floating-sheet .sheet-head h3,.am-head h3{font-size:15px!important;font-weight:600!important}',
    '#floating-sheet .card-title,#floating-sheet .cb-h,#floating-sheet .cb-h > span:first-child{font-size:13px!important;font-weight:600!important}',
    '#floating-sheet .menu-sec,.am-cap{font-size:11px!important;font-weight:600!important;letter-spacing:.03em;text-transform:uppercase;color:var(--muted)}',
    '#amenu .grid-toggles .toggle-tile,#amenu .grid-toggles .toggle-tile > span,#cb-lists .cb-row .lbl,#panel-blocker .am-two .lbl,#floating-sheet .lbl{font-size:13px!important;font-weight:400!important}',
    '#amenu .se-row .se-txt > span:first-child{font-size:13px!important;font-weight:500!important}',
    '#floating-sheet .pill-btn{font-size:12.5px!important;font-weight:600}',
    '#floating-sheet .text-btn,#floating-sheet .lib-foot > button:not(.switch){font-size:13px!important;font-weight:500}',
    '#floating-sheet .segmented button,#floating-sheet .seg button{font-size:12.5px!important;font-weight:500}',
    '#floating-sheet .segmented button.on,#floating-sheet .seg button.on{font-weight:600}',
    '#floating-sheet .meta,#floating-sheet .lib-empty,#floating-sheet .dl-sub{font-size:12px!important}',
    '#floating-sheet .cb-h .meta{font-size:12px!important}',
    '#floating-sheet select,#floating-sheet .select-box{font-size:13px!important;font-weight:400}',
    '#cmd-palette .palette-item{font-size:13px!important}',
    '#engine-menu .engine-opt,#engine-menu .engine-opt span{font-size:13px!important;font-weight:500!important}',
    '#floating-sheet .text-box,#floating-sheet input[type=text],#floating-sheet input:not([type]),#floating-sheet input[type=search]{font-size:13px!important}',
    // Search engines: two per row, name and buttons; tapping the name shows its address (full row).
    '#amenu #search-engines-list{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px;margin-top:6px}',
    '#amenu #search-engines-list .se-row{display:flex;align-items:center;gap:4px;min-height:38px;margin:0!important;padding:3px 4px 3px 10px!important;border:0!important;border-radius:10px;background:rgba(120,120,128,.09)}',
    '#amenu #search-engines-list .se-row::before,#amenu #search-engines-list .se-row::after{display:none!important}',
    '#amenu .se-row .se-txt{flex:1 1 auto;min-width:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;cursor:pointer}',
    '#amenu .se-row .se-txt > span:first-child{font-size:12.5px!important}',
    '#amenu .se-row .se-txt .meta{display:none}',
    '#amenu .se-row.open{grid-column:1/-1}',
    '#amenu .card + .card{margin-top:10px!important}',
    '#amenu .se-row.open .se-txt .meta{display:inline}',
    '#amenu .se-row .pill-btn{height:24px;padding:0 9px!important;font-size:12.5px!important;line-height:24px}',
    '#amenu .se-row .pill-red{width:24px;padding:0!important}',
    // Delete (✕) shows with the address once the engine is tapped open: rarely needed, and it leaves
    // room for the name in half a row.
    '#amenu .se-row:not(.open) .pill-red{display:none}',
    // Long notes: one line; a tap shows the whole text (and a second tap folds it again).
    '.am-clamp{white-space:nowrap!important;overflow:hidden;text-overflow:ellipsis;cursor:pointer;line-height:1.4!important}',
    '.am-clamp.open{white-space:normal!important}',
    '.am-clamp a{pointer-events:none}',
    '.am-clamp.open a{pointer-events:auto}',
    // Content Blocker: eleven lists as switch tiles, two per row (six rows), group names left out.
    '#cb-lists{grid-template-columns:repeat(2,minmax(0,1fr))!important;gap:6px!important;padding:2px 0 4px!important;background:transparent!important}',
    '#cb-lists .cb-site{display:none!important}',
    '#cb-lists .cb-row{min-height:36px!important;padding:2px 6px 2px 9px!important;border-radius:10px;background:rgba(120,120,128,.09)}',
    '#cb-lists .cb-row .lbl .meta{font-size:10.5px}',
    '#panel-blocker .am-two{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px;background:transparent!important;padding:0!important}',
    '#panel-blocker .am-two .cb-row{min-height:36px;padding:2px 6px 2px 9px;border-radius:10px;background:rgba(120,120,128,.09)}',
    '#panel-blocker .cb-h{margin:8px 2px 4px!important}',
    // Apple style motion: the sheet springs open from its button (slight overshoot) and shrinks back
    // into it when it closes; presses scale down a little; switches slide with the same curve.
    '#floating-sheet{animation:amPop .42s cubic-bezier(.2,.95,.3,1.08) both!important}',
    '#floating-sheet.closing{animation:amShut .2s cubic-bezier(.4,0,1,1) both!important}',
    '@keyframes amPop{from{opacity:0;transform:scale(.6)}55%{opacity:1}to{opacity:1;transform:none}}',
    '@keyframes amShut{from{opacity:1;transform:none}to{opacity:0;transform:scale(.7)}}',
    '#floating-sheet.am-resize{transition:height .38s cubic-bezier(.32,.72,0,1)}',
    '#floating-sheet .sheet-scroll{overflow-x:hidden}',
    '.am-row,.am-tile,.am-site,#amenu .toggle-tile{transition:transform .18s cubic-bezier(.32,.72,0,1),background .18s}',
    '.am-tile:active,.am-site:active,#amenu .am-page[data-page="tab"] .am-row:active,#amenu .am-page[data-page="privacy"] .am-row:active{transform:scale(.96)}',
    '@media (prefers-reduced-motion: reduce){#floating-sheet,#floating-sheet.closing{animation-duration:.01s!important}.am-row,.am-tile,.am-site{transition:none}}'
  ].join('\n');

  var root, pages = {};

  function row(icon, label, run, opts) {
    opts = opts || {};
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'am-row';
    b.innerHTML = (ICON[icon] || '') + '<span class="am-l"></span>' + (opts.value ? '<span class="am-v"></span>' : '') + (opts.sub ? ICON.chev : '');
    b.querySelector('.am-l').textContent = label;
    if (opts.id) b.id = opts.id;
    b.onclick = function (e) { e.stopPropagation(); run(b); };
    return b;
  }
  function tile(icon, label, run, id) {
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'am-tile';
    b.id = id;
    b.innerHTML = (ICON[icon] || '') + '<span class="am-l"></span>';
    b.querySelector('.am-l').textContent = label;
    b.onclick = function (e) { e.stopPropagation(); run(b); };
    return b;
  }
  function grp() { var g = document.createElement('div'); g.className = 'am-grp'; for (var i = 0; i < arguments.length; i++) if (arguments[i]) g.appendChild(arguments[i]); return g; }
  function page(name, title) {
    var p = document.createElement('div');
    p.className = 'am-page';
    p.dataset.page = name;
    if (title) {
      var h = document.createElement('div');
      h.className = 'am-head';
      h.innerHTML = '<button class="am-back" type="button">' + ICON.back + 'Back</button><h3></h3><span></span>';
      h.querySelector('h3').textContent = title;
      h.querySelector('.am-back').onclick = function (e) { e.stopPropagation(); go('main', true); };
      p.appendChild(h);
    }
    pages[name] = p;
    root.appendChild(p);
    return p;
  }
  var curPage = 'main';
  var resizeTimer = null;
  function go(name, back, still) {
    var sheet = document.getElementById('floating-sheet');
    var animate = !still && sheet && curPage !== name && sheet.offsetParent !== null && !(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);
    var h0 = animate ? sheet.getBoundingClientRect().height : 0;
    curPage = name;
    Object.keys(pages).forEach(function (k) { pages[k].classList.toggle('on', k === name); pages[k].classList.toggle('back', !!back && k === name); pages[k].classList.toggle('still', !!still && k === name); });
    refresh();
    if (typeof positionSheet === 'function') positionSheet();
    if (!sheet) return;
    var sc = sheet.querySelector('.sheet-scroll');
    if (sc) sc.scrollTop = 0;
    sheet.scrollTop = 0;
    // The sheet grows or shrinks to the new page's height smoothly (as an iOS sheet does), not in a jump.
    if (animate) {
      var h1 = sheet.getBoundingClientRect().height;
      if (Math.abs(h1 - h0) > 2) {
        clearTimeout(resizeTimer);
        sheet.classList.remove('am-resize');
        sheet.style.height = h0 + 'px';
        void sheet.offsetHeight;
        sheet.classList.add('am-resize');
        sheet.style.height = h1 + 'px';
        resizeTimer = setTimeout(function () { sheet.classList.remove('am-resize'); sheet.style.height = ''; }, 400);
      }
    }
  }
  function click(sel) { var e = document.querySelector('#panel-controls ' + sel) || document.querySelector(sel); if (e) e.click(); }
  function cap(text) { var c = document.createElement('div'); c.className = 'am-cap'; c.textContent = text; return c; }

  function zoomRow() {
    var r = row('zoom', 'Page Zoom', function () {});
    r.style.cursor = 'default';
    var z = document.createElement('span');
    z.className = 'am-zoom';
    z.innerHTML = '<button type="button" aria-label="Zoom out">−</button><button class="pct" type="button" aria-label="Reset zoom">100%</button><button type="button" aria-label="Zoom in">+</button>';
    var bs = z.querySelectorAll('button');
    bs[0].onclick = function (e) { e.stopPropagation(); msg('ZOOM_OUT'); };
    bs[1].onclick = function (e) { e.stopPropagation(); msg('ZOOM_RESET'); };
    bs[2].onclick = function (e) { e.stopPropagation(); msg('ZOOM_IN'); };
    r.appendChild(z);
    r.id = 'am-zoom-row';
    return r;
  }

  function build() {
    var panel = document.getElementById('panel-controls');
    if (!panel || root) return !!root;
    if (!document.getElementById('global-toggles-grid')) return false;
    var s = document.createElement('style');
    s.id = 'shunno-android-menu';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
    root = document.createElement('div');
    root.id = 'amenu';
    root.setAttribute('role', 'menu');
    panel.insertBefore(root, panel.firstChild);

    // ---- Main page
    var main = page('main');
    var site = document.createElement('button');
    site.type = 'button';
    site.className = 'am-site';
    site.id = 'am-site';
    site.innerHTML = '<span class="ic">' + ICON.shield + '</span><span class="tx"><div class="nm"></div><div class="sb"></div></span>' + ICON.chev;
    site.onclick = function (e) { e.stopPropagation(); go('privacy'); };
    site.style.display = 'none';
    main.appendChild(site);
    var tiles = document.createElement('div');
    tiles.className = 'am-tiles';
    tiles.appendChild(tile('share', 'Share', function () { close(); msg('SHARE_PAGE'); }, 'am-share'));
    tiles.appendChild(tile('bookmark', 'Bookmark', function () { close(); if (typeof bookmarkCurrentPage === 'function') bookmarkCurrentPage(); }, 'am-bm'));
    tiles.appendChild(tile('find', 'Find', function () { close(); if (typeof window.__shunnoShortcut === 'function') window.__shunnoShortcut('find'); }, 'am-find'));
    tiles.appendChild(tile('reader', 'Reader', function () { close(); msg('READER_MODE'); }, 'am-reader'));
    main.appendChild(tiles);
    var desk = row('desktop', 'Desktop Site', function () { msg('TOGGLE_SITE:mobile_ua'); }, { id: 'am-desktop' });
    var sw = document.createElement('span');
    sw.className = 'am-sw';
    sw.setAttribute('role', 'switch');
    desk.appendChild(sw);
    main.appendChild(grp(zoomRow(), desk));
    main.appendChild(grp(
      row('save', 'Downloads', function () { if (typeof toggleDrawer === 'function') toggleDrawer('downloads'); }, { id: 'am-dl', value: true }),
      row('library', 'Bookmarks and History', function () { if (typeof toggleDrawer === 'function') toggleDrawer('bookmarks'); }),
      row('hide', 'Full Screen', function () { close(); msg('TOGGLE_FULLSCREEN'); })
    ));
    main.appendChild(grp(
      row('tabs', 'Tabs and Windows', function () { go('tab'); }, { sub: true }),
      row('privacy', 'Privacy and Security', function () { go('privacy'); }, { sub: true }),
      row('settings', 'Settings', function () { go('settings'); }, { sub: true })
    ));

    // ---- Tab Actions
    var tab = page('tab', 'Tabs and Windows');
    tab.appendChild(grp(
      row('newtab', 'New Tab', function () { close(); msg('NEW_TAB'); }),
      row('privtab', 'New Private Tab', function () { close(); msg('NEW_INCOGNITO'); }),
      row('window', 'New Window', function () { close(); msg('NEW_WINDOW'); }),
      row('beside', 'Window Beside', function () { close(); msg('LITTLE_OPEN'); }),
      row('reopen', 'Reopen Closed Tab', function () { close(); msg('REOPEN_CLOSED_TAB'); }, { id: 'am-reopen' })
    ));
    tab.appendChild(grp(
      row('split', 'Split View', function () { close(); msg('TOGGLE_SPLIT_VIEW'); }),
      row('sleep', 'Sleep Other Tabs', function () { msg('SLEEP_INACTIVE_TABS'); close(); }),
      row('speed', 'Playback Speed', function () { if (typeof cycleSpeed === 'function') cycleSpeed(); refresh(); }, { value: true, id: 'am-speed' })
    ));
    tab.appendChild(grp(
      row('save', 'Save Page Offline', function () { close(); msg('SAVE_OFFLINE_HTML'); }),
      row('pdf', 'Save as PDF', function () { close(); msg('PRINT_TO_PDF'); }),
      row('palette', 'Command Palette', function () { close(); if (typeof openPalette === 'function') openPalette(); })
    ));

    // ---- Privacy and Security: shields for this site, then the full panels.
    var cards = [].slice.call(panel.children).filter(function (c) { return c !== root && c.classList.contains('card'); });
    var siteGrid = document.getElementById('site-toggles-grid');
    var siteCard = siteGrid && siteGrid.closest('.card');
    var priv = page('privacy', 'Privacy and Security');
    priv.appendChild(grp(
      row('shield', 'Content Blocker', function () { click('[onclick*="toggleDrawer(\'blocker\'"]'); }, { sub: true }),
      row('lock', 'Site Permissions', function () { click('[onclick*="toggleDrawer(\'permissions\'"]'); }, { sub: true }),
      row('key', 'Passwords', function () { click('[onclick*="toggleDrawer(\'passwords\'"]'); }, { sub: true })
    ));
    if (siteCard) { priv.appendChild(cap('This website')); priv.appendChild(siteCard); }

    // ---- Settings: the rest of the Windows Controls card (appearance, switches, layout, default,
    // reset), then search engines, user scripts and diagnostics.
    var set = page('settings', 'Settings');
    var ctl = cards[0];
    if (ctl) {
      // Sections now in the main list or Tab Actions: This page, Your data, Privacy, Tabs and windows.
      var hideNext = false;
      [].slice.call(ctl.querySelectorAll('.menu-sec, .menu-row')).forEach(function (e) {
        if (e.classList.contains('menu-sec')) hideNext = /^(This page|Your data|Privacy|Tabs and windows|Windows)$/i.test(e.textContent.trim());
        if (hideNext) e.classList.add('am-hide');
      });
      set.appendChild(ctl);
    }
    cards.slice(1).forEach(function (c) { if (c !== siteCard) set.appendChild(c); });

    panel.classList.add('am-on');
    go('main');
    return true;
  }

  // Shorter names for the switch tiles, so each fits on one line beside its switch. (The Windows
  // names too: this runs before adapter.js renames them.)
  var SHORT = [[/Accelerate Downloads/, 'Faster Downloads'], [/Links in (Little Window|Window Beside)/, 'Open Links Beside'], [/Link Preview \(Peek\)|Shift-Click Peek/, 'Link Preview'], [/Darken All Sites/, 'Darken Sites']];
  function shorten() {
    [].slice.call(root.querySelectorAll('.grid-toggles .toggle-tile > span')).forEach(function (sp) {
      if (sp.querySelector('.em')) return;
      var t = sp.textContent.trim();
      for (var i = 0; i < SHORT.length; i++) if (SHORT[i][0].test(t)) { t = t.replace(SHORT[i][0], SHORT[i][1]); break; }
      var m = /^([^A-Za-z0-9]+?)\s+(\S.*)$/.exec(t);
      sp.textContent = '';
      if (m) {
        var em = document.createElement('i');
        em.className = 'em';
        em.setAttribute('aria-hidden', 'true');
        em.textContent = m[1];
        sp.appendChild(em);
        t = m[2];
      }
      sp.appendChild(document.createTextNode(t));
    });
  }
  // Short names for the filter lists (the full name stays in the tooltip and the switch's label).
  var LIST_SHORT = [[/^Peter Lowe.*$/, 'Peter Lowe\u2019s List'], [/^uBlock filters: Badware risks$/, 'uBlock Badware'], [/^uBlock filters: Privacy$/, 'uBlock Privacy'],
    [/^uBlock filters: Unbreak$/, 'uBlock Unbreak'], [/^uBlock filters$/, 'uBlock Filters'], [/^EasyList Cookie List$/, 'EasyList Cookies'], [/^Fanboy.s Social Blocking List$/, 'Fanboy\u2019s Social'],
    [/^Fanboy.s Annoyance List$/, 'Fanboy\u2019s Annoyance'], [/^IndianList.*$/, 'IndianList']];
  function blockerTidy() {
    [].slice.call(document.querySelectorAll('#cb-lists .cb-row .lbl')).forEach(function (l) {
      var n = l.firstChild;
      if (!n || n.nodeType !== 3) return;
      var t = n.nodeValue.trim();
      for (var i = 0; i < LIST_SHORT.length; i++) if (LIST_SHORT[i][0].test(t)) { n.nodeValue = t.replace(LIST_SHORT[i][0], LIST_SHORT[i][1]) + ' '; break; }
    });
    var auto = document.getElementById('cb-auto');
    var grp = auto && auto.closest('.dl-group');
    if (grp && !grp.classList.contains('am-two')) {
      grp.classList.add('am-two');
      var a = auto.closest('.cb-row').querySelector('.lbl'); if (a) a.textContent = 'Auto Update';
      var iv = document.querySelector('#cb-interval-row .lbl'); if (iv) iv.textContent = 'Every';
    }
  }
  // Search engines shown with their address (tapped open); kept across re-renders.
  var openEngines = {};
  function enginesOpen() {
    [].slice.call(document.querySelectorAll('#amenu #search-engines-list .se-row')).forEach(function (r) {
      var t = r.querySelector('.se-txt');
      r.classList.toggle('open', !!(t && openEngines[t.textContent.trim().split(/\s+/)[0]]));
    });
  }
  // No emoji before headings and button words in the sheets: the tiles have none, so neither do these.
  function plainWords() {
    [].slice.call(document.querySelectorAll('#floating-sheet .card-title, #floating-sheet .pill-btn, #floating-sheet .cb-h > span:first-child, #floating-sheet .text-btn')).forEach(function (el) {
      var n = el.firstChild;
      while (n && n.nodeType === 3 && !n.nodeValue.trim()) n = n.nextSibling;
      if (!n || n.nodeType !== 3) return;
      var m = /^\s*([^A-Za-z0-9\s]{1,4})\uFE0F?\s+(?=[A-Za-z0-9])/.exec(n.nodeValue);
      if (m) n.nodeValue = n.nodeValue.slice(m[0].length);
    });
  }
  // Notes that fold to one line.
  function clampNotes() {
    var notes = [document.getElementById('android-us-help'), document.querySelector('#android-diag .meta'),
      document.querySelector('#panel-blocker > .meta:last-child'), document.querySelector('#panel-permissions > .meta:last-child'),
      document.querySelector('#panel-passwords > .meta:last-child')];
    notes.forEach(function (n) { if (n && !n.classList.contains('am-clamp')) { n.classList.add('am-clamp'); n.title = 'Tap to read all'; } });
  }
  function cols(g) { return getComputedStyle(g).gridTemplateColumns.split(' ').filter(Boolean).length; }
  /** In each two column grid of the submenus, a lone last visible tile spans the row. */
  function cut(g) {
    return [].slice.call(g.querySelectorAll('.toggle-tile > span, .am-l, .cb-row .lbl, .se-row:not(.open) .se-txt')).some(function (e) { return e.offsetParent !== null && e.scrollWidth > e.clientWidth + 1; });
  }
  function spanLast() {
    shorten();
    blockerTidy();
    clampNotes();
    plainWords();
    enginesOpen();
    var grids = [].slice.call(root.querySelectorAll('.grid-toggles, .am-page[data-page="tab"] .am-grp, .am-page[data-page="privacy"] .am-grp, #search-engines-list'));
    var cb = document.getElementById('cb-lists');
    if (cb) grids.push(cb);
    grids.forEach(function (g) {
      g.classList.remove('am-one');
      [].slice.call(g.children).forEach(function (k) { k.classList.remove('am-span'); });
      if (g.offsetParent === null) return; // hidden: laid out when shown
      if (cols(g) === 2) {
        // Runs of tiles (a filter list group, or the whole grid): a lone last tile spans the row.
        var run = [];
        var flush = function () { if (run.length % 2 === 1) run[run.length - 1].classList.add('am-span'); run = []; };
        [].slice.call(g.children).forEach(function (k) {
          var shown = getComputedStyle(k).display !== 'none';
          if (k.classList.contains('cb-site')) { if (shown) flush(); return; }
          if (shown) run.push(k);
          // A tile with a value (Playback Speed 1.0×) that does not fit half a row takes a full row.
          // (Not the filter lists: they stay two per row, names shortened.)
          // An opened search engine (its address shown) also takes a full row.
          if (g !== cb && shown && (k.classList.contains('open') || cut(k)) && run[run.length - 1] === k) { run.pop(); flush(); k.classList.add('am-span'); }
        });
        flush();
      }
      // Still a name that does not fit (a wider font): one column for this grid (the filter lists keep
      // two columns and shorten with an ellipsis instead).
      if (g !== cb && cut(g)) {
        g.classList.add('am-one');
        [].slice.call(g.children).forEach(function (k) { k.classList.remove('am-span'); });
      }
    });
  }

  function refresh() {
    var s = st();
    if (!root || !s) return;
    spanLast();
    var z = document.querySelector('#am-zoom-row .pct');
    if (z) z.textContent = Math.round((s.active_zoom || 1) * 100) + '%';
    var url = s.active_url || '';
    var http = /^https?:/i.test(url);
    ['am-share', 'am-bm', 'am-find', 'am-desktop', 'am-zoom-row'].forEach(function (id) { var e = document.getElementById(id); if (e) e.classList.toggle('dim', !http); });
    var site = document.getElementById('am-site');
    if (site) {
      var name = s.active_host || '';
      if (!name) { try { name = new URL(url).hostname; } catch (e) { name = ''; } }
      site.style.display = http && name ? '' : 'none';
      site.querySelector('.nm').textContent = name.replace(/^www\./, '');
      var n = s.blocked_count | 0;
      var on = !s.site || s.site.adblock !== false;
      site.querySelector('.sb').textContent = !on ? 'Ad blocking is off for this site'
        : n === 1 ? '1 ad or tracker blocked' : n ? n + ' ads and trackers blocked' : 'No ads or trackers blocked';
    }
    var bm = document.getElementById('am-bm');
    if (bm) {
      var marked = !!url && (s.bookmarks || []).some(function (b) { return b.url === url; });
      bm.classList.toggle('on', marked);
      bm.querySelector('.am-l').textContent = marked ? 'Bookmarked' : 'Bookmark';
    }
    var r = document.getElementById('am-reader');
    if (r) {
      r.classList.toggle('dim', !s.active_reader_available && !s.active_reader);
      r.classList.toggle('on', !!s.active_reader);
    }
    var sw = document.querySelector('#am-desktop .am-sw');
    if (sw && s.site) {
      var desktop = s.site.mobile_ua === false;
      sw.classList.toggle('on', desktop);
      sw.setAttribute('aria-checked', desktop ? 'true' : 'false');
    }
    var dl = document.querySelector('#am-dl .am-v');
    if (dl) {
      var run = (s.downloads || []).filter(function (d) { return d.status === 'DOWNLOADING' || d.status === 'QUEUED' || d.status === 'MUXING'; }).length;
      dl.textContent = run ? run + ' running' : '';
    }
    var ro = document.getElementById('am-reopen');
    if (ro) ro.classList.toggle('dim', s.has_closed_tabs === false);
    var sp = document.querySelector('#am-speed .am-v'), sb = document.getElementById('menu-speed-btn');
    if (sp && sb) sp.textContent = sb.textContent.replace(/[^0-9.×x]/g, '') || '1.0×';
  }

  // A tap anywhere on a switch tile (or a filter list row) flips its switch: the tile is the touch
  // target, not only the small switch.
  document.addEventListener('click', function (e) {
    var t = e.target;
    var note = t && t.closest && t.closest('.am-clamp');
    if (note && !(note.classList.contains('open') && t.closest('a'))) { note.classList.toggle('open'); return; }
    var se = t && t.closest && t.closest('#amenu .se-txt');
    if (se) {
      var key = se.textContent.trim().split(/\s+/)[0];
      if (openEngines[key]) delete openEngines[key]; else openEngines[key] = true;
      se.parentNode.classList.toggle('open', !!openEngines[key]);
      spanLast();
      return;
    }
    if (!t || !t.closest || t.closest('.switch, select, button, input, a')) return;
    var tile = t.closest('#amenu .toggle-tile, #cb-lists .cb-row');
    if (!tile) return;
    var sw = tile.querySelector('.switch');
    if (sw) sw.click();
  });

  function capHeight() {
    var sheet = document.getElementById('floating-sheet');
    if (!sheet || typeof activeDrawer === 'undefined' || !activeDrawer) return;
    var panel = activeDrawer;
    if (panel === 'tabmenu' || panel === 'groupmenu' || (panel === 'controls' && (curPage === 'main' || curPage === 'tab'))) {
      sheet.style.removeProperty('--am-cap');
      return;
    }
    var cap = Math.max(360, Math.round(window.innerHeight * 0.5));
    var cur = parseInt(sheet.style.maxHeight, 10) || Infinity;
    if (cap < cur) sheet.style.maxHeight = cap + 'px';
  }

  /** Panels opened from the menu get "‹ Menu", which reopens the menu on the page they came from. */
  function returnTo(name, page) {
    [].slice.call(document.querySelectorAll('.am-from')).forEach(function (p) { p.classList.remove('am-from'); });
    if (!name || !page) return;
    var panel = document.getElementById('panel-' + name);
    if (!panel) return;
    var b = panel.querySelector(':scope > .am-ret');
    if (!b) {
      b = document.createElement('button');
      b.type = 'button';
      b.className = 'am-ret';
      b.innerHTML = ICON.back + 'Menu';
      b.onclick = function (e) {
        e.stopPropagation();
        var to = b.dataset.page || 'main';
        if (typeof toggleDrawer === 'function') toggleDrawer('controls', document.getElementById('btn-controls'));
        go(to, true);
      };
      panel.insertBefore(b, panel.firstChild);
    }
    b.dataset.page = page;
    panel.classList.add('am-from');
  }

  function hook() {
    if (!build()) return;
    var td = window.toggleDrawer;
    if (typeof td === 'function' && !td.__amenu) {
      var g = function (name) {
        var prev = typeof activeDrawer === 'undefined' ? null : activeDrawer;
        var from = curPage;
        var opening = name === 'controls' && prev !== 'controls';
        var r = td.apply(this, arguments);
        if (opening) go('main', false, true); // the sheet's own spring is the motion; the page does not slide
        var now = typeof activeDrawer === 'undefined' ? null : activeDrawer;
        returnTo(now, prev === 'controls' && now && now !== 'controls' ? from : null);
        // Grids in a hidden panel measure as one column: lay out the spans again now it shows.
        setTimeout(function () { try { spanLast(); } catch (e) {} }, 0);
        return r;
      };
      g.__amenu = true;
      window.toggleDrawer = g;
      try { toggleDrawer = g; } catch (e) {}
    }
    // Long sheets (Settings, Privacy and Security, Content Blocker, Downloads, ...) take about half
    // the screen and scroll inside; the main menu and Tabs and Windows are short and keep their size.
    var ps = window.positionSheet;
    if (typeof ps === 'function' && !ps.__amenu) {
      var q = function () {
        var r = ps.apply(this, arguments);
        try { capHeight(); } catch (e) {}
        return r;
      };
      q.__amenu = true;
      window.positionSheet = q;
      try { positionSheet = q; } catch (e) {}
    }
    var f = window.renderChromeState;
    if (typeof f === 'function' && !f.__amenu) {
      var h = function () { var r = f.apply(this, arguments); try { refresh(); } catch (e) {} return r; };
      h.__amenu = true;
      window.renderChromeState = h;
    }
    refresh();
  }

  Object.defineProperty(window, '__androidMenu', { value: function (p) { if (build()) go(p || 'main'); }, writable: false, configurable: false });
  // The Back gesture steps back one level (a choice pop-up, then a menu page, then a panel opened from
  // the menu) before it closes the menu. Returns true when it took a step.
  Object.defineProperty(window, '__androidBackStep', {
    value: function () {
      if (window.__androidPicker && window.__androidPicker.close()) return true;
      var d = typeof activeDrawer === 'undefined' ? null : activeDrawer;
      if (!d || !root) return false;
      if (d === 'controls') {
        if (curPage === 'main') return false;
        go('main', true);
        return true;
      }
      var panel = document.getElementById('panel-' + d);
      var ret = panel && panel.classList.contains('am-from') && panel.querySelector(':scope > .am-ret');
      if (ret) { ret.click(); return true; }
      return false;
    },
    writable: false, configurable: false
  });
  // After adapter.js has arranged the Controls cards (it does so on DOMContentLoaded).
  var start = function () { setTimeout(hook, 0); };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
})();
