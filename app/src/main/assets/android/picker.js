// Choice pop-up for <select> on the toolbar page (Bar, Idle tabs, Every, the download pickers, the
// bookmark folder). Android draws a select's list in its own system dialog, with system sized
// text that does not match the rest of Shunno. This replaces that dialog with a small pull-down
// in Shunno's style (as an iOS pull-down menu): the same text size as the tiles, a check before
// the chosen item, opening from the control with a spring. The <select> stays the source of truth:
// a choice sets its value and fires "change", so the Windows handlers run unchanged. Keyboard use
// (a hardware keyboard on a focused select) is left to the native control.
//
// Also: window.__androidPicker.close() returns true if a pop-up was open (the Back gesture).
(function () {
  'use strict';
  if (window.__androidPicker) return;

  var css = [
    '#apick-scrim{position:fixed;inset:0;z-index:2147483600;background:transparent}',
    '#apick{position:fixed;z-index:2147483601;min-width:150px;max-width:260px;max-height:min(60vh,360px);overflow-y:auto;padding:5px;border-radius:13px;',
    '  background:color-mix(in srgb,var(--surface-solid) 97%,transparent);-webkit-backdrop-filter:blur(24px) saturate(1.6);backdrop-filter:blur(24px) saturate(1.6);',
    '  box-shadow:0 10px 34px rgba(0,0,0,.22),0 0 0 .5px rgba(0,0,0,.1);color:var(--text);',
    '  animation:apickIn .34s cubic-bezier(.2,.95,.3,1.08) both}',
    '#apick.out{animation:apickOut .16s cubic-bezier(.4,0,1,1) both}',
    '@keyframes apickIn{from{opacity:0;transform:scale(.6)}50%{opacity:1}to{opacity:1;transform:none}}',
    '@keyframes apickOut{to{opacity:0;transform:scale(.8)}}',
    '#apick button{display:flex;align-items:center;gap:8px;width:100%;min-height:36px;padding:0 12px 0 8px;border:0;border-radius:8px;background:transparent;',
    '  color:inherit;font:inherit;font-size:13.5px;text-align:left;white-space:nowrap;cursor:pointer;-webkit-tap-highlight-color:transparent}',
    '#apick button:active,#apick button:focus-visible{background:rgba(120,120,128,.16);outline:none}',
    '#apick button{position:relative}',
    '#apick button + button::before{content:"";position:absolute;left:8px;right:8px;top:0;height:1px;background:var(--border);transform:scaleY(.5)}',
    '#apick .ck{flex:0 0 auto;width:15px;height:15px;color:var(--blue);visibility:hidden}',
    '#apick button.on .ck{visibility:visible}',
    '#apick button.on{font-weight:600}',
    '#apick button:disabled{opacity:.4}',
    '@media (prefers-reduced-motion: reduce){#apick,#apick.out{animation-duration:.01s}}'
  ].join('\n');

  var CHECK = '<svg class="ck" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 8.5l3.2 3.2L13 4.8"/></svg>';
  var open = null, lastOpen = 0, styled = false;

  function style() {
    if (styled) return;
    styled = true;
    var s = document.createElement('style');
    s.id = 'shunno-android-picker';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
  }

  function close(choice) {
    if (!open) return false;
    var o = open;
    open = null;
    o.scrim.remove();
    o.menu.classList.add('out');
    setTimeout(function () { o.menu.remove(); }, 170);
    if (choice != null && o.sel.value !== choice) {
      o.sel.value = choice;
      o.sel.dispatchEvent(new Event('input', { bubbles: true }));
      o.sel.dispatchEvent(new Event('change', { bubbles: true }));
    }
    return true;
  }

  function show(sel) {
    if (sel.disabled || Date.now() - lastOpen < 350) return;
    lastOpen = Date.now();
    close();
    style();
    var scrim = document.createElement('div');
    scrim.id = 'apick-scrim';
    var menu = document.createElement('div');
    menu.id = 'apick';
    menu.setAttribute('role', 'listbox');
    if (sel.title) menu.setAttribute('aria-label', sel.title);
    [].slice.call(sel.options).forEach(function (op) {
      if (op.hidden) return;
      var b = document.createElement('button');
      b.type = 'button';
      b.setAttribute('role', 'option');
      b.setAttribute('aria-selected', op.selected ? 'true' : 'false');
      b.className = op.selected ? 'on' : '';
      b.disabled = op.disabled;
      b.innerHTML = CHECK + '<span></span>';
      b.querySelector('span').textContent = op.textContent.trim();
      b.onclick = function (e) { e.stopPropagation(); close(op.value); };
      menu.appendChild(b);
    });
    scrim.addEventListener('pointerdown', function (e) { e.preventDefault(); close(); });
    document.body.appendChild(scrim);
    document.body.appendChild(menu);
    // Under the control, right edges aligned; above it when there is no room below.
    var r = sel.getBoundingClientRect(), w = Math.max(menu.offsetWidth, r.width), h = menu.offsetHeight;
    var left = Math.min(Math.max(8, r.right - w), innerWidth - w - 8);
    var below = r.bottom + 6 + h <= innerHeight - 8 || r.top - 6 - h < 8;
    var top = below ? Math.min(r.bottom + 6, innerHeight - h - 8) : r.top - 6 - h;
    menu.style.minWidth = Math.round(r.width) + 'px';
    menu.style.left = Math.round(left) + 'px';
    menu.style.top = Math.round(Math.max(8, top)) + 'px';
    menu.style.transformOrigin = (r.left + r.width / 2 - left) + 'px ' + (below ? '0' : '100%');
    open = { sel: sel, menu: menu, scrim: scrim };
    var on = menu.querySelector('button.on');
    if (on) on.scrollIntoView({ block: 'nearest' });
  }

  function target(e) {
    var t = e.target;
    return t && t.tagName === 'SELECT' && !t.multiple ? t : null;
  }
  var touchMoved = false, touchStart = null;
  document.addEventListener('touchstart', function (e) {
    if (!target(e)) return;
    var p = e.touches[0];
    touchMoved = false;
    touchStart = { x: p.clientX, y: p.clientY };
  }, { capture: true, passive: true });
  document.addEventListener('touchmove', function (e) {
    if (!touchStart || !target(e)) return;
    var p = e.touches[0];
    if (Math.abs(p.clientX - touchStart.x) > 8 || Math.abs(p.clientY - touchStart.y) > 8) touchMoved = true;
  }, { capture: true, passive: true });
  // touchend: no system dialog, no synthesized mouse events; a scroll that began on the control is
  // left alone.
  document.addEventListener('touchend', function (e) {
    var sel = target(e);
    if (!sel) return;
    touchStart = null;
    if (touchMoved) return;
    if (e.cancelable) e.preventDefault();
    show(sel);
  }, true);
  // Mouse (an emulator, a mouse on a tablet): no native list on mousedown; open on click.
  document.addEventListener('mousedown', function (e) { if (target(e)) e.preventDefault(); }, true);
  document.addEventListener('click', function (e) {
    var sel = target(e);
    if (!sel) return;
    e.preventDefault();
    show(sel);
  }, true);
  document.addEventListener('keydown', function (e) {
    if (!open) return;
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); }
  }, true);
  window.addEventListener('resize', function () { close(); });

  Object.defineProperty(window, '__androidPicker', {
    value: { close: function () { return close(); }, isOpen: function () { return !!open; } },
    writable: false, configurable: false
  });
})();
