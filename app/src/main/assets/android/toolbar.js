// Android toolbar after Safari's compact tab bar (iOS 26): a round Back button, one address pill
// (search engine on the left, as before and still changeable; the site name in the middle; Reload on
// the right), then a round Tabs button with the tab count and the round menu button at the right
// end. While the address is edited on a phone the round buttons give way to Cancel. There is no tab strip at any width: tabs are managed in the overview (tabgrid.js) and
// by swiping along the address pill, as in Safari:
//   - swipe left: the next tab; past the last tab a new tab opens;
//   - swipe right: the previous tab.
// Swipes stay among tabs of the same kind (private or not).
//
// Loaded after adapter.js and tabgrid.js on the toolbar page (windows/chrome.html, used unchanged).
// The Windows buttons are moved, not copied, so their handlers and state updates keep working:
//   - the "…" menu button (#btn-controls) goes to the right end, with a page menu glyph;
//   - Reload goes to the pill's right end;
//   - Forward shows only when the page can go forward (state.can_go_forward);
//   - Downloads shows only while downloads run (its progress ring);
//   - Bookmark and the Bookmarks / History button are in the page menu instead.
(function () {
  'use strict';
  if (window.__androidToolbar) return;

  function st() { return (typeof lastState !== 'undefined' && lastState) || null; }
  function msg(m) { if (typeof send === 'function') send(m); }

  var css = [
    'html.sbar #tab-bar{display:none!important}',
    'html.sbar #android-tabs-tb{display:inline-flex!important;align-items:center;justify-content:center}',
    'html.sbar .chrome-shell{background:var(--bg)}',
    'html.sbar .nav-bar{display:flex!important;align-items:center;justify-content:center;gap:6px;height:auto!important;padding:7px 8px!important}',
    'html.sbar .nav-group{gap:6px!important;flex:0 0 auto}',
    'html.sbar #btn-library,html.sbar #btn-bookmark,html.sbar #ext-bar{display:none!important}',
    'html.sbar #btn-forward.gone{display:none!important}',
    'html.sbar #btn-downloads:not(.active){display:none!important}',
    // Round buttons and the pill: one raised surface on the bar, as Safari's glass buttons.
    'html.sbar .nav-group > .tb{width:38px;height:38px;border-radius:50%;background:var(--surface-solid);',
    '  box-shadow:0 1px 4px rgba(0,0,0,.12),0 0 0 .5px rgba(0,0,0,.06);opacity:1}',
    'body.dark .nav-group > .tb{box-shadow:0 1px 4px rgba(0,0,0,.5),0 0 0 .5px rgba(255,255,255,.08)!important}',
    'html.sbar .nav-group > .tb > svg{width:20px;height:20px}',
    'html.sbar #btn-back.off{color:var(--muted)}',
    'html.sbar .firefox-capsule{position:relative;flex:1 1 auto;max-width:720px;height:40px!important;border-radius:20px!important;padding:0 3px!important;gap:0!important;',
    '  background:var(--surface-solid)!important;border:0!important;box-shadow:0 1px 4px rgba(0,0,0,.12),0 0 0 .5px rgba(0,0,0,.06)!important;',
    '  transition:transform .28s cubic-bezier(.32,.72,0,1),opacity .2s}',
    'body.dark .firefox-capsule{box-shadow:0 1px 4px rgba(0,0,0,.5),0 0 0 .5px rgba(255,255,255,.08)!important}',
    'html.sbar .firefox-capsule.editing{box-shadow:0 0 0 2px var(--blue)!important}',
    'html.sbar .firefox-capsule.drag{transition:none}',
    'html.sbar .firefox-capsule:not(.editing){touch-action:pan-y}',
    'html.sbar .firefox-capsule > .tb{width:34px;height:34px;border-radius:50%;flex:0 0 auto;background:transparent;opacity:1}',
    'html.sbar .firefox-capsule > .tb > svg{width:19px;height:19px}',
    'html.sbar .firefox-capsule .engine-logo-btn{margin:0 4px 0 3px}',
    'html.sbar .firefox-capsule.editing > #btn-reload{display:none!important}',
    // The tab count in the Tabs button (a rounded square with the number, as before).
    'html.sbar #android-tabs-tb > svg{display:none}',
    '#atb-count{min-width:20px;height:20px;padding:0 3px;box-sizing:border-box;border:1.8px solid currentColor;border-radius:6px;',
    '  font:700 11.5px/16.5px -apple-system,"SF Pro Text",Roboto,system-ui,sans-serif;text-align:center}',
    // Editing on a phone: the field takes the bar; Cancel ends editing.
    '#atb-cancel{display:none;flex:0 0 auto;height:40px;padding:0 4px 0 2px;border:0;background:transparent;color:var(--blue);font:inherit;font-size:16px;cursor:pointer}',
    'html.sbar.url-edit.phone .nav-group > .tb,html.sbar.url-edit.phone #android-tabs-tb{display:none!important}',
    'html.sbar.url-edit.phone #atb-cancel{display:block}',
    'html.sbar #url-input{font-size:16px!important;text-align:left;padding:0 6px}',
    // The site name over the field while it is not being edited (Safari shows the domain only).
    'html.sbar #atb-host{position:absolute;left:36px;right:38px;top:0;bottom:0;display:none;align-items:center;justify-content:center;gap:5px;',
    '  pointer-events:none;font-size:15.5px;font-weight:500;color:var(--text);white-space:nowrap;overflow:hidden}',
    'html.sbar #atb-host span{overflow:hidden;text-overflow:ellipsis}',
    'html.sbar #atb-host svg{flex:0 0 auto;width:12px;height:13px;color:var(--muted)}',
    'html.sbar .firefox-capsule.hosted:not(.editing) #atb-host{display:flex}',
    'html.sbar .firefox-capsule.hosted:not(.editing) #url-input{color:transparent!important;caret-color:transparent}',
    'html.sbar .firefox-capsule.hosted:not(.editing) #reader-btn,html.sbar .firefox-capsule.hosted:not(.editing) #zoom-badge{position:relative;z-index:1}',
    // A private tab: the pill turns dark, as Safari's does in Private Browsing.
    'html.sbar.priv .firefox-capsule{background:#3a3a3c!important}',
    'html.sbar.priv .firefox-capsule,html.sbar.priv .firefox-capsule #atb-host,html.sbar.priv .firefox-capsule #url-input:focus{color:#f5f5f7!important}',
    'html.sbar.priv .firefox-capsule > .tb{color:#f5f5f7}',
    '@media (prefers-reduced-motion: reduce){html.sbar .firefox-capsule{transition:none}}'
  ].join('\n');

  var GLYPH = {
    menu: '<svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M3.5 5.5h13M3.5 10h13M3.5 14.5h8"/></svg>',
    lock: '<svg viewBox="0 0 12 14" fill="currentColor"><path d="M3 6V4.5a3 3 0 0 1 6 0V6h.5A1.5 1.5 0 0 1 11 7.5v5A1.5 1.5 0 0 1 9.5 14h-7A1.5 1.5 0 0 1 1 12.5v-5A1.5 1.5 0 0 1 2.5 6zm1.5 0h3V4.5a1.5 1.5 0 0 0-3 0z"/></svg>'
  };

  var built = false, cap = null, host = null;

  function build() {
    if (built) return true;
    var nav = document.querySelector('.nav-bar');
    var left = nav && nav.querySelector('.nav-group.left');
    var right = nav && nav.querySelector('.nav-group.right');
    cap = nav && nav.querySelector('.firefox-capsule');
    var ctl = document.getElementById('btn-controls');
    var rel = document.getElementById('btn-reload');
    var input = document.getElementById('url-input');
    if (!left || !right || !cap || !ctl || !rel || !input) return false;
    var s = document.createElement('style');
    s.id = 'shunno-android-toolbar';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);

    var back = left.querySelector('[onclick="send(\'BACK\')"]');
    var fwd = left.querySelector('[onclick="send(\'FORWARD\')"]');
    if (back) { back.id = 'btn-back'; back.setAttribute('aria-label', 'Back'); }
    if (fwd) { fwd.id = 'btn-forward'; fwd.setAttribute('aria-label', 'Forward'); fwd.classList.add('gone'); }

    // Reload at the pill's end; the search engine stays at its start.
    ctl.innerHTML = GLYPH.menu;
    ctl.title = 'Menu';
    ctl.setAttribute('aria-label', 'Menu');
    cap.appendChild(rel);
    rel.setAttribute('aria-label', 'Reload');

    host = document.createElement('div');
    host.id = 'atb-host';
    host.setAttribute('aria-hidden', 'true');
    cap.appendChild(host);

    // Right end: Downloads (while running), Tabs, Menu; Cancel while editing on a phone.
    var dl = document.getElementById('btn-downloads');
    if (dl) right.appendChild(dl);
    var tabs = document.getElementById('android-tabs-tb');
    if (tabs) {
      var c = document.createElement('span');
      c.id = 'atb-count';
      c.textContent = '1';
      tabs.appendChild(c);
      right.appendChild(tabs);
    }
    right.appendChild(ctl);
    var cancel = document.createElement('button');
    cancel.type = 'button';
    cancel.id = 'atb-cancel';
    cancel.textContent = 'Cancel';
    // Keeps the field focused until the click, so the bar does not change under the finger.
    cancel.addEventListener('pointerdown', function (e) { e.preventDefault(); });
    cancel.addEventListener('mousedown', function (e) { e.preventDefault(); });
    cancel.onclick = function () {
      var s0 = st();
      if (s0) input.value = /^shunno:/.test(s0.active_url || '') ? '' : (s0.active_url || '');
      input.blur();
    };
    nav.appendChild(cancel);
    // Same for the search engine button while editing.
    var eng = document.getElementById('engine-logo-btn');
    if (eng) {
      eng.addEventListener('pointerdown', function (e) { if (cap.classList.contains('editing')) e.preventDefault(); });
      eng.addEventListener('mousedown', function (e) { if (cap.classList.contains('editing')) e.preventDefault(); });
      // The engine list opens right under the pill (the Windows bar is taller; bottom mode: adapter.js).
      eng.addEventListener('click', function () {
        var m = document.getElementById('engine-menu');
        if (m && m.classList.contains('open') && !document.documentElement.classList.contains('bar-bottom')) {
          m.style.top = Math.round(cap.getBoundingClientRect().bottom + 8) + 'px';
          m.style.left = Math.max(8, Math.round(cap.getBoundingClientRect().left)) + 'px';
        }
      });
    }

    document.documentElement.classList.add('sbar');
    swipe();
    built = true;
    return true;
  }

  function siteName(url) {
    try {
      var u = new URL(url);
      if (/^https?:$/.test(u.protocol)) return { name: u.hostname.replace(/^www\./, ''), secure: u.protocol === 'https:' };
    } catch (e) {}
    return { name: url, secure: false };
  }

  function refresh() {
    var s = st();
    if (!built || !s) return;
    var url = s.active_url || '';
    var isHome = !url || /^shunno:|^about:blank$/i.test(url) || url === 'about:newtab';
    var input = document.getElementById('url-input');
    var editing = document.activeElement === input;
    if (!editing) {
      var show = !isHome && !!input.value;
      cap.classList.toggle('hosted', show);
      if (show) {
        var n = siteName(url);
        var key = n.name + (n.secure ? '1' : '0');
        if (host.dataset.key !== key) {
          host.dataset.key = key;
          host.innerHTML = (n.secure ? GLYPH.lock : '') + '<span></span>';
          host.querySelector('span').textContent = n.name;
        }
      }
    }
    var cur = s.tabs && s.tabs[s.active_tab];
    document.documentElement.classList.toggle('priv', !!(cur && cur.incognito));
    var fwd = document.getElementById('btn-forward');
    if (fwd) fwd.classList.toggle('gone', s.can_go_forward !== true);
    var back = document.getElementById('btn-back');
    if (back) back.classList.toggle('off', s.can_go_back === false);
    var cnt = document.getElementById('atb-count');
    if (cnt) {
      var n = (s.tabs || []).filter(function (t) { return !!t.incognito === !!(cur && cur.incognito); }).length;
      var label = n > 99 ? '∞' : String(n);
      if (cnt.textContent !== label) cnt.textContent = label;
      var tb = document.getElementById('android-tabs-tb');
      var what = cur && cur.incognito ? (n === 1 ? ' private tab' : ' private tabs') : (n === 1 ? ' tab' : ' tabs');
      if (tb) { tb.title = n + what; tb.setAttribute('aria-label', 'Tabs, ' + n + what.replace(/s$/, '') + (n === 1 ? '' : 's') + ' open'); }
    }
  }

  /** The tab [dir] steps away (1 next, -1 previous) among tabs of the active tab's kind, or -1. */
  function neighbour(s, dir) {
    var tabs = s.tabs || [];
    var cur = tabs[s.active_tab];
    if (!cur) return -1;
    for (var i = s.active_tab + dir; i >= 0 && i < tabs.length; i += dir) if (!!tabs[i].incognito === !!cur.incognito) return i;
    return -1;
  }

  function swipe() {
    var start = null, swallow = 0;
    // The last swipe's request, until the host's state shows another active tab (or 1 s passes):
    // a second swipe in that window would repeat it (or open a second new tab).
    var pending = null;
    var input = document.getElementById('url-input');
    cap.addEventListener('pointerdown', function (e) {
      if (e.pointerType === 'mouse' && e.button !== 0) return;
      if (cap.classList.contains('editing')) return;
      if (e.target.closest && e.target.closest('button')) return;
      start = { x: e.clientX, y: e.clientY, id: e.pointerId, horiz: null, dx: 0 };
    });
    cap.addEventListener('pointermove', function (e) {
      if (!start || e.pointerId !== start.id) return;
      var dx = e.clientX - start.x, dy = e.clientY - start.y;
      if (start.horiz === null && (Math.abs(dx) > 8 || Math.abs(dy) > 8)) start.horiz = Math.abs(dx) > Math.abs(dy);
      if (!start.horiz) return;
      start.dx = dx;
      cap.classList.add('drag');
      cap.style.transform = 'translateX(' + Math.max(-110, Math.min(110, dx * 0.55)) + 'px)';
    });
    function end(e, cancelled) {
      if (!start || (e && e.pointerId !== start.id)) return;
      var dx = start.dx, horiz = start.horiz;
      start = null;
      cap.classList.remove('drag');
      cap.style.transform = '';
      if (cancelled || !horiz || Math.abs(dx) < 56) return;
      swallow = Date.now();
      var s = st();
      if (!s) return;
      if (pending && s.active_tab === pending.from && s.tabs.length === pending.count && Date.now() - pending.at < 1000) return;
      pending = { from: s.active_tab, count: (s.tabs || []).length, at: Date.now() };
      var dir = dx < 0 ? 1 : -1;
      var to = neighbour(s, dir);
      if (to < 0 && dir < 0) return; // first tab: the pill springs back
      if (to < 0) {
        var cur = s.tabs && s.tabs[s.active_tab];
        msg(cur && cur.incognito ? 'NEW_INCOGNITO' : 'NEW_TAB');
      } else msg('SWITCH_TAB:' + to);
      // The pill comes in from the side of the new tab.
      cap.classList.add('drag');
      cap.style.transform = 'translateX(' + (dir * 46) + 'px)';
      cap.style.opacity = '0.35';
      requestAnimationFrame(function () { requestAnimationFrame(function () {
        cap.classList.remove('drag');
        cap.style.transform = '';
        cap.style.opacity = '';
      }); });
    }
    cap.addEventListener('pointerup', end);
    // Cancelled by the system (a scroll took over, the app lost focus): no tab change.
    cap.addEventListener('pointercancel', function (e) { end(e, true); });
    // A swipe is not a tap: no focus on the field and no click on a button right after it.
    cap.addEventListener('click', function (e) { if (Date.now() - swallow < 400) { e.preventDefault(); e.stopPropagation(); input.blur(); } }, true);
    // Editing state by the field's own focus (not :focus-within: a focused menu button would count).
    input.addEventListener('focus', function () { cap.classList.add('editing'); document.documentElement.classList.add('url-edit'); });
    input.addEventListener('blur', function () { cap.classList.remove('editing'); document.documentElement.classList.remove('url-edit'); setTimeout(refresh, 0); });
  }

  function hook() {
    if (!build()) return;
    var f = window.renderChromeState;
    if (typeof f === 'function' && !f.__atb) {
      var g = function () { var r = f.apply(this, arguments); try { refresh(); } catch (e) {} return r; };
      g.__atb = true;
      window.renderChromeState = g;
    }
    refresh();
  }

  Object.defineProperty(window, '__androidToolbar', { value: { neighbour: neighbour, refresh: function () { refresh(); } }, writable: false, configurable: false });
  // After tabgrid.js has added the Tabs button (it does so on DOMContentLoaded).
  var go = function () { setTimeout(hook, 0); };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', go, { once: true });
  else go();
})();
