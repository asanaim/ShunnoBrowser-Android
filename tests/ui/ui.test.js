// UI integration tests: the Windows toolbar (assets/windows/chrome.html) with the Android adapter,
// and the Windows page script (content_guard.min.js) with the Android channel shim, in Chromium.
const { chromium } = require('playwright');
const http = require('http');
const fs = require('fs');
const path = require('path');
const assets = path.resolve(__dirname, '../../app/src/main/assets');
const out = path.resolve(__dirname, 'out');
fs.mkdirSync(out, { recursive: true });
let failures = 0;
const check = (name, ok, detail) => { console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: ' + (detail || '')}`); if (!ok) failures++; };

async function toolbar(browser, w, h, dark, touch = true, state = null) {
  const page = await browser.newPage({ viewport: { width: w, height: h }, deviceScaleFactor: touch ? 2 : 1, colorScheme: dark ? 'dark' : 'light', hasTouch: touch, isMobile: touch });
  const errors = [], sent = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.exposeFunction('__androidHost', m => sent.push(m));
  // The Android host exposes `shunnoUi` (WebMessageListener) and runs adapter.js at document start.
  await page.addInitScript(() => { window.shunnoUi = { postMessage: m => window.__androidHost(m) }; });
  await page.addInitScript({ path: path.join(assets, 'android/adapter.js') });
  await page.addInitScript({ path: path.join(assets, 'android/tabgrid.js') });
  await page.addInitScript({ path: path.join(assets, 'android/toolbar.js') });
  await page.addInitScript({ path: path.join(assets, 'android/menu.js') });
  await page.addInitScript({ path: path.join(assets, 'android/picker.js') });
  await page.goto('file://' + path.join(assets, 'windows/chrome.html'));
  await page.addScriptTag({ path: path.join(__dirname, 'state.js') });
  await page.evaluate(s => { window.__gridState = s || {}; window.renderChromeState(Object.assign(makeState(), s || {})); }, state);
  await page.waitForTimeout(300);
  return { page, errors, sent };
}

// A phone with six tabs: a group of two, a pinned tab, a playing tab, a private tab and a New Tab.
function gridState() {
  const tab = (id, title, url, extra) => Object.assign({ id, title, url, incognito: false, pinned: false, playing_audio: false, muted: false, sleeping: false, group: null, favicon: '' }, extra || {});
  return {
    tabs: [
      tab(11, 'Pinned mail', 'https://mail.example/', { pinned: true }),
      tab(12, 'Prothom Alo', 'https://www.prothomalo.com/', { group: 5 }),
      tab(13, 'BBC Bangla', 'https://www.bbc.com/bengali', { group: 5, sleeping: true }),
      tab(14, 'Music <b>video</b>', 'https://www.youtube.com/watch?v=x', { playing_audio: true }),
      tab(15, 'New Tab', 'shunno://newtab'),
      tab(16, 'Secret search', 'https://duckduckgo.com/?q=x', { incognito: true }),
    ],
    tab_groups: [{ id: 5, name: 'News', color: '#30D158', collapsed: false }],
    active_tab: 1, active_url: 'https://www.prothomalo.com/', active_host: 'www.prothomalo.com',
  };
}

async function tabGridChecks(browser, dark) {
  const tag = dark ? 'dark' : 'light';
  const G = await toolbar(browser, 412, 915, dark, true, gridState());
  const p = G.page;
  // Safari: no tab strip. Right end: Tabs (with the count of this kind of tab), then the menu.
  // The search engine is in the address pill, at its start.
  const btn = await p.evaluate(() => { const b = document.getElementById('android-tabs-tb'), cap = document.querySelector('.firefox-capsule'), eng = document.getElementById('engine-logo-btn');
    return b ? { title: b.title, shown: b.offsetParent !== null, strip: getComputedStyle(document.getElementById('tab-bar')).display,
      menuNext: b.nextElementSibling && b.nextElementSibling.id === 'btn-controls' && !b.nextElementSibling.nextElementSibling,
      menuOutside: !cap.contains(document.getElementById('btn-controls')), count: document.getElementById('atb-count').textContent,
      engine: cap.firstElementChild === eng && eng.offsetParent !== null } : null; });
  check(`tab grid ${tag}: no tab strip; Tabs button with the count (5 normal tabs), menu at the right end, search engine in the pill`, btn && btn.shown && btn.strip === 'none' && btn.menuNext && btn.menuOutside && btn.count === '5' && btn.engine && btn.title === '5 tabs', JSON.stringify(btn));
  // Editing the address on a phone: the round buttons give way to Cancel; Cancel restores the address.
  await p.focus('#url-input');
  await p.fill('#url-input', 'typed text');
  const ed = await p.evaluate(() => ({ round: [...document.querySelectorAll('.nav-group > .tb')].filter(b => b.offsetParent !== null).length,
    cancel: document.getElementById('atb-cancel').offsetParent !== null, w: Math.round(document.querySelector('.firefox-capsule').getBoundingClientRect().width) }));
  await p.click('#atb-cancel');
  await p.waitForTimeout(80);
  const ed2 = await p.evaluate(() => ({ focused: document.activeElement === document.getElementById('url-input'), value: document.getElementById('url-input').value,
    round: [...document.querySelectorAll('.nav-group > .tb')].filter(b => b.offsetParent !== null).length, cancel: document.getElementById('atb-cancel').offsetParent !== null }));
  check(`tab grid ${tag}: editing hides the round buttons and shows Cancel; Cancel ends editing and restores the address`, ed.round === 0 && ed.cancel && ed.w > 300 && !ed2.focused && ed2.value === 'https://www.prothomalo.com/' && ed2.round >= 3 && !ed2.cancel, JSON.stringify({ ed, ed2 }));
  await p.click('#engine-logo-btn');
  await p.waitForTimeout(150);
  const em = await p.evaluate(() => { const m = document.getElementById('engine-menu'), c = document.querySelector('.firefox-capsule').getBoundingClientRect(), r = m.getBoundingClientRect();
    return { open: m.classList.contains('open'), under: r.top >= c.bottom && r.top - c.bottom < 20, opts: m.querySelectorAll('.engine-opt').length }; });
  check(`tab grid ${tag}: the search engine button opens the engine list right under the address pill`, em.open && em.under && em.opts > 1, JSON.stringify(em));
  await p.evaluate(() => document.body.click());
  // Swipe along the address pill (Safari): left = next tab of the same kind, past the last = new tab;
  // right = previous; the first tab does not move.
  const swipe = async (dx) => {
    const r = await p.evaluate(() => { const c = document.querySelector('.firefox-capsule').getBoundingClientRect(); return { x: c.left + c.width / 2, y: c.top + c.height / 2 }; });
    await p.evaluate(({ x, y, dx }) => {
      const c = document.querySelector('.firefox-capsule'), t = document.getElementById('atb-host') || c;
      const ev = (type, cx) => c.dispatchEvent(new PointerEvent(type, { bubbles: true, pointerId: 7, pointerType: 'touch', clientX: cx, clientY: y, isPrimary: true }));
      ev('pointerdown', x); for (let i = 1; i <= 6; i++) ev('pointermove', x + dx * i / 6); ev('pointerup', x + dx);
    }, { x: r.x, y: r.y, dx });
    await p.waitForTimeout(80);
  };
  G.sent.length = 0;
  await swipe(-160);
  await p.evaluate(() => window.renderChromeState(Object.assign(makeState(), window.__gridState))); // the host answers (still tab 1 here)
  await p.waitForTimeout(1050);
  await swipe(150);
  await swipe(-20);
  check(`tab grid ${tag}: swipe left on the address pill switches to the next tab, right to the previous, a short drag does nothing`,
    JSON.stringify(G.sent.filter(m => /^(SWITCH_TAB|NEW_)/.test(m))) === '["SWITCH_TAB:2","SWITCH_TAB:0"]', JSON.stringify(G.sent));
  const nb = await p.evaluate(() => { const T = window.__androidToolbar, base = Object.assign(makeState(), window.__gridState);
    const at = i => Object.assign({}, base, { active_tab: i });
    return { lastNext: T.neighbour(at(4), 1), firstPrev: T.neighbour(at(0), -1), privNext: T.neighbour(at(5), 1), privPrev: T.neighbour(at(5), -1), skipPriv: T.neighbour(at(4), 1) }; });
  check(`tab grid ${tag}: swipes stay among tabs of the same kind (private or not)`, nb.lastNext === -1 && nb.firstPrev === -1 && nb.privNext === -1 && nb.privPrev === -1, JSON.stringify(nb));
  await p.evaluate(() => window.renderChromeState(Object.assign(makeState(), window.__gridState, { active_tab: 4, active_url: 'shunno://newtab' })));
  G.sent.length = 0;
  await swipe(-160);
  await swipe(-160);
  check(`tab grid ${tag}: a second swipe before the host answers does nothing (no second new tab)`, G.sent.filter(m => m === 'NEW_TAB').length === 1, JSON.stringify(G.sent));
  await p.evaluate(() => { const c = document.querySelector('.firefox-capsule'), r = c.getBoundingClientRect(), y = r.top + r.height / 2, x = r.left + r.width / 2;
    const ev = (t, cx) => c.dispatchEvent(new PointerEvent(t, { bubbles: true, pointerId: 9, pointerType: 'touch', clientX: cx, clientY: y, isPrimary: true }));
    ev('pointerdown', x); for (let i = 1; i <= 6; i++) ev('pointermove', x + 160 * i / 6); ev('pointercancel', x + 160); });
  check(`tab grid ${tag}: a swipe cancelled by the system changes no tab`, !G.sent.some(m => m.startsWith('SWITCH_TAB')), JSON.stringify(G.sent));
  check(`tab grid ${tag}: swipe left on the last tab opens a new tab`, G.sent.includes('NEW_TAB') && !G.sent.some(m => m.startsWith('SWITCH_TAB')), JSON.stringify(G.sent));
  await p.evaluate(() => window.renderChromeState(Object.assign(makeState(), window.__gridState)));
  G.sent.length = 0;
  await p.click('#android-tabs-tb');
  await p.waitForTimeout(450);
  const g = await p.evaluate(() => {
    const root = document.getElementById('android-tabgrid');
    const cards = [...root.querySelectorAll('.atg-card')];
    const r = root.getBoundingClientRect();
    const cols = new Set(cards.map(c => Math.round(c.getBoundingClientRect().left))).size;
    return {
      shown: getComputedStyle(root).display !== 'none', full: r.width === innerWidth && r.height === innerHeight,
      cards: cards.map(c => +c.dataset.i), cur: cards.filter(c => c.classList.contains('cur')).map(c => +c.dataset.i),
      cols, group: [...root.querySelectorAll('.atg-gh')].map(h => h.textContent.trim()),
      escaped: !root.querySelector('.atg-card b') && root.textContent.includes('Music <b>video</b>'),
      seg: [...root.querySelectorAll('.atg-seg button')].map(b => b.textContent + (b.classList.contains('on') ? '*' : '')),
      badges: { pin: !!cards[0].querySelector('.atg-badge'), mute: !!root.querySelector('.atg-card[data-i="3"] .atg-mute') },
      overflow: root.scrollWidth - innerWidth,
    };
  });
  check(`tab grid ${tag}: opens full screen and tells the host (TAB_GRID:1, closed tabs asked)`, g.shown && g.full && G.sent.includes('TAB_GRID:1') && G.sent.includes('CLOSED_TABS_GET'), JSON.stringify({ g, sent: G.sent }));
  check(`tab grid ${tag}: normal tabs only, two columns on a phone, current tab ringed`, JSON.stringify(g.cards) === '[0,1,2,3,4]' && g.cols === 2 && JSON.stringify(g.cur) === '[1]', JSON.stringify(g));
  check(`tab grid ${tag}: group header, badges, segmented control, titles escaped, no overflow`,
    g.group.length === 1 && /News/.test(g.group[0]) && g.badges.pin && g.badges.mute && g.escaped && g.seg.join() === 'Private · 1,5 Tabs*' && g.overflow <= 0, JSON.stringify(g));
  await p.evaluate(() => window.__setClosedTabs([{ title: 'Closed page', url: 'https://closed.example/a' }]));
  await p.evaluate(() => window.__androidTabThumbs({ 12: 'data:image/jpeg;base64,/9j/4AAQ', 13: 'javascript:alert(1)' }, true));
  await p.waitForTimeout(150);
  const th = await p.evaluate(() => ({ ok: !!document.querySelector('.atg-card[data-i="1"] img.thumb'), bad: !!document.querySelector('.atg-card[data-i="2"] img.thumb'), closed: document.getElementById('atg-closed').textContent }));
  check(`tab grid ${tag}: thumbnails from the host shown, non image data refused, recently closed listed`, th.ok && !th.bad && th.closed.includes('Closed page'), JSON.stringify(th));
  await p.screenshot({ path: path.join(out, `phone-${tag}-tabgrid.png`) });

  // Safari 26: round search and More buttons; recently closed only on request or while searching.
  const top = await p.evaluate(() => ({ s: document.getElementById('atg-sbtn').offsetParent !== null, m: document.getElementById('atg-more').offsetParent !== null,
    field: document.getElementById('atg-q').offsetParent !== null, closed: document.getElementById('atg-closed').offsetParent !== null,
    done: document.getElementById('atg-done').getAttribute('aria-label') }));
  check(`tab grid ${tag}: round Search and More at the top, search field and closed list hidden, Done is a check`, top.s && top.m && !top.field && !top.closed && top.done === 'Done', JSON.stringify(top));
  G.sent.length = 0;
  await p.click('#atg-sbtn');
  await p.fill('#atg-q', 'bangla');
  await p.waitForTimeout(100);
  const found = await p.evaluate(() => [...document.querySelectorAll('.atg-card')].map(c => +c.dataset.i));
  check(`tab grid ${tag}: search filters the cards`, JSON.stringify(found) === '[2]', JSON.stringify(found));
  await p.click('#atg-cancel');
  check(`tab grid ${tag}: Cancel ends the search`, await p.evaluate(() => document.getElementById('atg-q').offsetParent === null && document.querySelectorAll('.atg-card').length === 5));
  await p.click('#atg-more');
  const more = await p.evaluate(() => [...document.querySelectorAll('#android-tabs-menu button')].map(b => b.textContent));
  check(`tab grid ${tag}: More offers Recently Closed Tabs and Close All 5 Tabs`, JSON.stringify(more) === '["Recently Closed Tabs","Close All 5 Tabs"]', JSON.stringify(more));
  await p.click('#android-tabs-menu button:last-child');
  const conf = await p.evaluate(() => [...document.querySelectorAll('#android-tabs-menu button')].map(b => b.textContent));
  await p.click('#android-tabs-menu button:last-child');
  check(`tab grid ${tag}: Close All asks again; Cancel closes nothing`, JSON.stringify(conf) === '["Close All 5 Tabs","Cancel"]' && !G.sent.some(m => m.startsWith('CLOSE_ALL')), JSON.stringify({ conf, sent: G.sent }));
  await p.click('#atg-more');
  await p.click('#android-tabs-menu button:first-child');
  await p.waitForTimeout(150);
  check(`tab grid ${tag}: Recently Closed Tabs shows the list`, await p.evaluate(() => document.getElementById('atg-closed').offsetParent !== null));
  await p.click('.atg-card[data-i="3"] .atg-mute');
  check(`tab grid ${tag}: sound badge sends TOGGLE_MUTE_TAB`, G.sent.includes('TOGGLE_MUTE_TAB:3'), JSON.stringify(G.sent));
  await p.click('.atg-card[data-i="4"] .atg-x');
  await p.waitForTimeout(250);
  check(`tab grid ${tag}: close button sends CLOSE_TAB`, G.sent.includes('CLOSE_TAB:4'), JSON.stringify(G.sent));
  await p.click('.atg-gh');
  check(`tab grid ${tag}: group header collapses the group`, G.sent.includes('GROUP_TOGGLE:5'), JSON.stringify(G.sent));

  // Swipe a card sideways to close it.
  G.sent.length = 0;
  const box = await p.evaluate(() => { const r = document.querySelector('.atg-card[data-i="3"]').getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 3, w: r.width }; });
  await p.mouse.move(box.x, box.y);
  await p.mouse.down();
  for (let k = 1; k <= 8; k++) await p.mouse.move(box.x - k * box.w * 0.08, box.y + 2);
  await p.mouse.up();
  await p.waitForTimeout(300);
  check(`tab grid ${tag}: swipe sideways closes the tab and does not switch to it`, G.sent.includes('CLOSE_TAB:3') && !G.sent.some(m => m.startsWith('SWITCH_TAB')), JSON.stringify(G.sent));

  // Long press opens the tab menu above the grid.
  G.sent.length = 0;
  // Earlier clicks scrolled the grid down; bring the first card back into view.
  const c0 = await p.evaluate(() => { const el = document.querySelector('.atg-card[data-i="0"]'); el.scrollIntoView({ block: 'center' }); const r = el.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; });
  await p.mouse.move(c0.x, c0.y);
  await p.mouse.down();
  await p.waitForTimeout(650);
  await p.mouse.up();
  await p.waitForTimeout(300);
  const menu = await p.evaluate(() => ({ drawer: typeof activeDrawer !== 'undefined' ? activeDrawer : null, text: document.getElementById('tabmenu-body').textContent,
    above: +getComputedStyle(document.getElementById('drawer')).zIndex > +getComputedStyle(document.getElementById('android-tabgrid')).zIndex }));
  check(`tab grid ${tag}: long press opens the tab menu over the grid, no tab switch`, menu.drawer === 'tabmenu' && /Unpin Tab/.test(menu.text) && menu.above && !G.sent.some(m => m.startsWith('SWITCH_TAB')), JSON.stringify({ menu, sent: G.sent }));
  await p.evaluate(() => closeDrawer());
  await p.waitForTimeout(250);

  // Private side.
  G.sent.length = 0;
  await p.click('#atg-seg-p');
  await p.waitForTimeout(100);
  const priv = await p.evaluate(() => ({ cards: [...document.querySelectorAll('.atg-card')].map(c => +c.dataset.i), mode: document.getElementById('android-tabgrid').classList.contains('private-mode') }));
  check(`tab grid ${tag}: Private shows only private tabs`, JSON.stringify(priv.cards) === '[5]' && priv.mode, JSON.stringify(priv));
  await p.screenshot({ path: path.join(out, `phone-${tag}-tabgrid-private.png`) });
  await p.click('#atg-new');
  await p.waitForTimeout(300);
  check(`tab grid ${tag}: + on the Private side opens a private tab and closes the grid`, G.sent.includes('NEW_INCOGNITO') && G.sent.includes('TAB_GRID:0'), JSON.stringify(G.sent));

  // Tap a card: switch to it; Back from the host closes the grid.
  await p.click('#android-tabs-tb');
  await p.waitForTimeout(350);
  G.sent.length = 0;
  await p.click('.atg-card[data-i="2"] .atg-shot');
  await p.waitForTimeout(350);
  check(`tab grid ${tag}: tapping a card switches to it and closes the grid`, G.sent.includes('SWITCH_TAB:2') && G.sent.includes('TAB_GRID:0') && await p.evaluate(() => getComputedStyle(document.getElementById('android-tabgrid')).display === 'none'), JSON.stringify(G.sent));
  await p.click('#android-tabs-tb');
  await p.waitForTimeout(350);
  G.sent.length = 0;
  const back = await p.evaluate(() => window.__androidTabGrid(false));
  await p.waitForTimeout(350);
  check(`tab grid ${tag}: host Back closes the grid`, back === false && G.sent.includes('TAB_GRID:0'), JSON.stringify(G.sent));
  // Long press on the tabs button: Close This Tab, New Private Tab, New Tab (Safari's menu).
  G.sent.length = 0;
  await p.dispatchEvent('#android-tabs-tb', 'pointerdown');
  await p.waitForTimeout(600);
  await p.dispatchEvent('#android-tabs-tb', 'pointerup');
  const lm = await p.evaluate(() => [...document.querySelectorAll('#android-tabs-menu button')].map(b => b.textContent));
  check(`tab grid ${tag}: long press on tabs shows Close This Tab, New Private Tab, New Tab`, JSON.stringify(lm) === '["Close This Tab","New Private Tab","New Tab"]' && G.sent.includes('SHEET:1'), JSON.stringify({ lm, sent: G.sent }));
  await p.click('#android-tabs-menu button:last-child');
  await p.waitForTimeout(200);
  check(`tab grid ${tag}: New Tab from the menu sends NEW_TAB and releases the window`, G.sent.includes('NEW_TAB') && G.sent.includes('SHEET:0') && !(await p.$('#android-tabs-menu')), JSON.stringify(G.sent));
  await p.close();
  // A wide window (tablet, BlueStacks): no desktop tab strip either; the same toolbar and Tabs button.
  const W = await toolbar(browser, 1280, 720, dark, true, gridState());
  const wide = await W.page.evaluate(() => { const c = document.querySelector('.firefox-capsule').getBoundingClientRect();
    return { strip: getComputedStyle(document.getElementById('tab-bar')).display, tb: getComputedStyle(document.getElementById('android-tabs-tb')).display, capW: Math.round(c.width),
      centred: Math.abs((c.left + c.right) / 2 - innerWidth / 2) < 60 }; });
  check(`tab grid ${tag}: wide window has no tab strip, the Tabs button, a centred address pill`, wide.strip === 'none' && wide.tb !== 'none' && wide.capW <= 720 && wide.centred, JSON.stringify(wide));
  await W.page.screenshot({ path: path.join(out, `wide-${tag}-toolbar.png`) });
  await W.page.click('#android-tabs-tb');
  await W.page.waitForTimeout(350);
  check(`tab grid ${tag}: wide window: the Tabs button opens the grid`, W.sent.includes('TAB_GRID:1'), JSON.stringify(W.sent));
  await W.page.close();
  check(`tab grid ${tag}: no script errors`, G.errors.length === 0 && W.errors.length === 0, G.errors.concat(W.errors).join(' | '));
  return;
  check(`tab grid ${tag}: no script errors`, G.errors.length === 0, G.errors.join(' | '));
  await p.close();
}

(async () => {
  const browser = await chromium.launch();

  // ---- Toolbar on a phone ----
  const { page, errors, sent } = await toolbar(browser, 412, 915, false);
  check('toolbar renders without script errors', errors.length === 0, errors.join(' | '));
  check('adapter provides window.ipc (CHROME_H reaches the host)', sent.some(m => m.startsWith('CHROME_H:')), JSON.stringify(sent));
  const hidden = await page.evaluate(() => [...document.querySelectorAll('.win-btn, #import-card, [onclick*="INSTALL_FFMPEG"], [onclick*="EXT_ADD"]')].every(e => getComputedStyle(e).display === 'none'));
  check('desktop only controls hidden on Android', hidden);
  const pipUi = await page.evaluate(() => {
    const btn = document.querySelector('[onclick*="TRIGGER_PIP"]');
    const sw = document.querySelector('#global-toggles-grid [onclick*="TOGGLE_GLOBAL:auto_pip\'"]');
    const tile = sw && sw.closest('.toggle-tile');
    return { btn: !!btn && getComputedStyle(btn).display === 'none', tile: !!tile && getComputedStyle(tile).display === 'none' };
  });
  check('no Picture-in-Picture on Android: menu PiP button and Auto-PiP setting hidden', pipUi.btn && pipUi.tile, JSON.stringify(pipUi));
  check('window.ipc cannot be replaced by later script', await page.evaluate(() => { try { window.ipc = null; } catch (e) {} return !!window.ipc && typeof window.ipc.postMessage === 'function'; }));
  await page.screenshot({ path: path.join(out, 'phone-light-toolbar.png') });
  check('phone layout uses the device width (viewport)', await page.evaluate(() => window.innerWidth === 412), String(await page.evaluate(() => window.innerWidth)));

  sent.length = 0;
  await page.click('#btn-controls');
  await page.waitForTimeout(400);
  check('the menu button keeps Shunno\'s three dots', await page.evaluate(() => document.querySelectorAll('#btn-controls svg circle').length === 3));
  check('the menu button opens the menu', sent.includes('DRAWER_OPEN:controls'), JSON.stringify(sent));
  check('Windows folder path is replaced in UI text', await page.evaluate(() => !document.body.innerText.includes('LOCALAPPDATA')));
  await page.screenshot({ path: path.join(out, 'phone-light-controls.png') });
  // The page menu: Shunno's layout (site card, action tiles, grouped lists), not a copy of Safari's list.
  const rowsOf = pg => page.evaluate(pg => [...document.querySelectorAll(`#amenu .am-page[data-page="${pg}"] .am-row .am-l`)].map(e => e.textContent), pg);
  const mainRows = await rowsOf('main');
  check('menu main lists: Zoom, Desktop Site; Downloads, Bookmarks and History, Full Screen; Tabs and Windows, Privacy and Security, Settings', JSON.stringify(mainRows) === JSON.stringify(['Page Zoom', 'Desktop Site', 'Downloads', 'Bookmarks and History', 'Full Screen', 'Tabs and Windows', 'Privacy and Security', 'Settings']), JSON.stringify(mainRows));
  const top = await page.evaluate(() => ({ tiles: [...document.querySelectorAll('#amenu .am-tile .am-l')].map(e => e.textContent), site: document.querySelector('#am-site .nm').textContent,
    blocked: document.querySelector('#am-site .sb').textContent, siteShown: document.getElementById('am-site').offsetParent !== null,
    oneRow: new Set([...document.querySelectorAll('#amenu .am-tile')].map(t => Math.round(t.getBoundingClientRect().top))).size === 1 }));
  check('menu top: this site (name, blocked count), then Share, Bookmark, Find, Reader tiles in one row', top.siteShown && top.site && /blocked|off/.test(top.blocked) && JSON.stringify(top.tiles) === '["Share","Bookmark","Find","Reader"]' && top.oneRow, JSON.stringify(top));
  sent.length = 0;
  await page.evaluate(() => document.getElementById('am-desktop').click());
  check('Desktop Site switch sends TOGGLE_SITE:mobile_ua and keeps the menu open', sent.includes('TOGGLE_SITE:mobile_ua') && await page.evaluate(() => activeDrawer === 'controls'), JSON.stringify(sent));
  await page.evaluate(() => document.getElementById('am-site').click());
  check('the site card opens Privacy and Security', await page.evaluate(() => document.querySelector('#amenu .am-page.on').dataset.page === 'privacy'));
  await page.evaluate(() => window.__androidMenu('main'));
  await page.waitForTimeout(300); // the page slide-in animation
  const mfit = await page.evaluate(() => { const s = document.getElementById('floating-sheet').getBoundingClientRect(); const rows = [...document.querySelectorAll('#amenu .am-page.on .am-row')];
    return { bad: rows.filter(r => { const b = r.getBoundingClientRect(); return !(b.left >= s.left && b.right <= s.right + 1); }).map(r => r.textContent + Math.round(r.getBoundingClientRect().right) + '/' + Math.round(s.right)), fit: rows.every(r => { const b = r.getBoundingClientRect(); return b.left >= s.left && b.right <= s.right + 1; }), tall: rows.every(r => r.getBoundingClientRect().height >= 40), grid: [...document.querySelectorAll('#panel-controls > .card')].filter(c => c.offsetParent !== null).length,
      zoom: document.querySelector('#am-zoom-row .pct').textContent };
  });
  check('menu rows fit the sheet, compact but at least 40 px tall; the old button grid is gone; zoom shows 100%', mfit.fit && mfit.tall && mfit.grid === 0 && mfit.zoom === '100%', JSON.stringify(mfit));
  sent.length = 0;
  await page.evaluate(() => document.querySelector('#am-zoom-row .am-zoom button:last-child').click());
  check('Page Zoom + sends ZOOM_IN and keeps the menu open', sent.includes('ZOOM_IN') && await page.evaluate(() => activeDrawer === 'controls'), JSON.stringify(sent));
  await page.evaluate(() => window.__androidMenu('tab'));
  const tabRows = await rowsOf('tab');
  check('Tabs and Windows submenu', JSON.stringify(tabRows) === JSON.stringify(['New Tab', 'New Private Tab', 'New Window', 'Window Beside', 'Reopen Closed Tab', 'Split View', 'Sleep Other Tabs', 'Playback Speed', 'Save Page Offline', 'Save as PDF', 'Command Palette']), JSON.stringify(tabRows));
  const tabCols = await page.evaluate(() => { const r = [...document.querySelectorAll('#amenu .am-page[data-page="tab"] .am-row')];
    return { cols: new Set(r.map(t => Math.round(t.getBoundingClientRect().left))).size, cut: r.filter(t => { const l = t.querySelector('.am-l'); return l.scrollWidth > l.clientWidth + 1; }).length }; });
  check('Tabs and Windows: actions in a grid (two per row where names fit), no label cut off', tabCols.cols >= 1 && tabCols.cols <= 2 && tabCols.cut === 0, JSON.stringify(tabCols));
  // Wider fonts (they differ by phone): the grid falls back to one column instead of cutting names.
  const big = await page.evaluate(() => { const st = document.createElement('style'); st.id = 't-big'; st.textContent = '#amenu .am-row{font-size:22px!important}'; document.head.appendChild(st);
    window.__androidMenu('tab'); const r = [...document.querySelectorAll('#amenu .am-page[data-page="tab"] .am-row')];
    const out = { cols: new Set(r.map(t => Math.round(t.getBoundingClientRect().left))).size, cut: r.filter(t => { const l = t.querySelector('.am-l'); return l.scrollWidth > l.clientWidth + 1; }).length };
    st.remove(); window.__androidMenu('tab'); return out; });
  check('Tabs and Windows: with a wider font the tiles go to one column and no name is cut', big.cols === 1 && big.cut === 0, JSON.stringify(big));
  await page.screenshot({ path: path.join(out, 'phone-light-menu-tabs.png') });
  await page.evaluate(() => window.__androidMenu('privacy'));
  const priv = await page.evaluate(() => ({ rows: [...document.querySelectorAll('#amenu .am-page[data-page="privacy"] .am-row .am-l')].map(e => e.textContent),
    site: !!document.querySelector('#amenu .am-page[data-page="privacy"] #site-toggles-grid .toggle-tile') }));
  check('Privacy and Security: blocker, permissions, passwords, then this site\'s switches', JSON.stringify(priv.rows) === JSON.stringify(['Content Blocker', 'Site Permissions', 'Passwords']) && priv.site, JSON.stringify(priv));
  // Panels opened from the menu have "‹ Menu", which goes back to the page they came from.
  await page.evaluate(() => [...document.querySelectorAll('#amenu .am-page.on .am-row')].find(r => r.textContent.includes('Content Blocker')).click());
  await page.waitForTimeout(300);
  const ret = await page.evaluate(() => { const b = document.querySelector('#panel-blocker > .am-ret'); return { drawer: activeDrawer, shown: !!b && b.offsetParent !== null }; });
  const cbg = await page.evaluate(() => { const r = [...document.querySelectorAll('#cb-lists .cb-row')];
    return { n: r.length, rows: new Set(r.map(x => Math.round(x.getBoundingClientRect().top))).size, cols: new Set(r.map(x => Math.round(x.getBoundingClientRect().left))).size }; });
  check('Content Blocker: filter lists two per row (half as many rows), no group headings', cbg.n === 0 || (cbg.cols === 2 && cbg.rows === Math.ceil(cbg.n / 2)), JSON.stringify(cbg));
  await page.evaluate(() => document.querySelector('#panel-blocker > .am-ret').click());
  await page.waitForTimeout(300);
  const back = await page.evaluate(() => ({ drawer: activeDrawer, page: document.querySelector('#amenu .am-page.on').dataset.page }));
  check('Content Blocker opened from the menu shows "‹ Menu", which returns to Privacy and Security', ret.drawer === 'blocker' && ret.shown && back.drawer === 'controls' && back.page === 'privacy', JSON.stringify({ ret, back }));
  await page.evaluate(() => closeDrawer());
  await page.waitForTimeout(350);
  await page.evaluate(() => toggleDrawer('blocker'));
  await page.waitForTimeout(300);
  check('Content Blocker opened elsewhere has no "‹ Menu"', await page.evaluate(() => { const b = document.querySelector('#panel-blocker > .am-ret'); return activeDrawer === 'blocker' && (!b || b.offsetParent === null); }));
  await page.evaluate(() => { closeDrawer(); });
  await page.waitForTimeout(350);
  await page.evaluate(() => { toggleDrawer('controls', document.getElementById('btn-controls')); });
  await page.waitForTimeout(300);
  await page.evaluate(() => window.__androidMenu('settings'));
  await page.waitForTimeout(250);
  const oneLine = await page.evaluate(() => [...document.querySelectorAll('#amenu .am-page.on .toggle-tile > span')].filter(e => e.offsetParent && e.scrollWidth > e.clientWidth + 1).map(e => e.textContent));
  check('Settings: every switch name fits on one line', oneLine.length === 0, JSON.stringify(oneLine));
  // Settings takes about half the screen and scrolls; search engines two per row; long notes one line.
  const half = await page.evaluate(() => { const sh = document.getElementById('floating-sheet'), sc = sh.querySelector('.sheet-scroll');
    return { h: Math.round(sh.getBoundingClientRect().height), vh: innerHeight, scrolls: sc.scrollHeight > sc.clientHeight + 20 }; });
  check('Settings sheet is about half the screen and scrolls', half.h <= Math.max(360, Math.round(half.vh * 0.5)) + 2 && half.scrolls, JSON.stringify(half));
  const se = await page.evaluate(() => { const r = [...document.querySelectorAll('#amenu #search-engines-list .se-row')];
    return { n: r.length, cols: new Set(r.map(x => Math.round(x.getBoundingClientRect().left))).size, urlHidden: r.every(x => { const m = x.querySelector('.se-txt .meta'); return !m || m.offsetParent === null; }) }; });
  check('Search engines: two per row, addresses hidden until tapped', se.n >= 2 && se.cols === 2 && se.urlHidden, JSON.stringify(se));
  await page.evaluate(() => document.querySelector('#amenu #search-engines-list .se-row .se-txt').click());
  await page.waitForTimeout(80);
  await page.evaluate(() => window.renderChromeState(lastState));
  const seOpen = await page.evaluate(() => { const r = document.querySelector('#amenu #search-engines-list .se-row'); const m = r.querySelector('.se-txt .meta'); const x = r.querySelector('.pill-red'); return { open: r.classList.contains('open'), url: !!m && m.offsetParent !== null, del: !x || x.offsetParent !== null }; });
  check('Search engines: tapping a name shows its address and delete, and they stay shown after the list updates', seOpen.open && seOpen.url && seOpen.del, JSON.stringify(seOpen));
  await page.evaluate(() => document.querySelector('#amenu #search-engines-list .se-row .se-txt').click());
  const note = await page.evaluate(() => { const n = document.getElementById('android-us-help'); const one = n.getBoundingClientRect().height < 24; n.click(); const two = n.getBoundingClientRect().height > 30; n.click(); return { one, two, diag: document.querySelector('#android-diag .meta').classList.contains('am-clamp') }; });
  check('User Scripts and Diagnostics notes: one line, a tap shows the whole text', note.one && note.two && note.diag, JSON.stringify(note));
  sent.length = 0;
  await page.evaluate(() => { const t = [...document.querySelectorAll('#amenu .am-page.on .toggle-tile')].find(x => x.offsetParent && x.querySelector('.switch')); t.querySelector('span').click(); });
  check('Settings: tapping a switch tile\'s name flips its switch', sent.some(m => m.startsWith('TOGGLE_GLOBAL:')), JSON.stringify(sent));
  const sz = await page.evaluate(() => { const r = document.getElementById('floating-sheet').getBoundingClientRect(); return { w: Math.round(r.width), anim: getComputedStyle(document.getElementById('floating-sheet')).animationName }; });
  check('compact sheet (at most 372 px wide) with the spring open animation', sz.w <= 372 && sz.anim === 'amPop', JSON.stringify(sz));
  // Choices (Bar, Idle tabs, ...) open Shunno's pop-up, not Android's system list, at the menu's text size.
  sent.length = 0;
  await page.evaluate(() => document.getElementById('android-bar-select').scrollIntoView({ block: 'center' }));
  await page.click('#android-bar-select');
  await page.waitForTimeout(250);
  const pk = await page.evaluate(() => { const m = document.getElementById('apick'); if (!m) return null;
    const b = [...m.querySelectorAll('button')]; return { items: b.map(x => x.textContent.trim()), size: getComputedStyle(b[0]).fontSize, on: b.findIndex(x => x.classList.contains('on')) }; });
  check('a choice (Bar) opens Shunno\'s pop-up with its items at the menu\'s text size and a check on the current one', pk && JSON.stringify(pk.items) === '["Top","Bottom"]' && parseFloat(pk.size) >= 13 && pk.on === 0, JSON.stringify(pk));
  check('Back closes the choice pop-up first', await page.evaluate(() => window.__androidBackStep() === true && !document.getElementById('apick-scrim') && activeDrawer === 'controls'));
  await page.waitForTimeout(200);
  await page.click('#android-bar-select');
  await page.waitForTimeout(250);
  await page.evaluate(() => [...document.querySelectorAll('#apick button')].find(b => b.textContent.trim() === 'Bottom').click());
  await page.waitForTimeout(250);
  check('picking Bottom in the pop-up sets the choice (ANDROID_BAR:bottom)', sent.includes('ANDROID_BAR:bottom'), JSON.stringify(sent));
  await page.evaluate(() => { const s = document.getElementById('android-bar-select'); s.value = 'top'; });
  // One type scale: every switch name in Settings at the same size as the Tabs and Windows tiles.
  const sizes = await page.evaluate(() => [...new Set([...document.querySelectorAll('#amenu .am-page.on .toggle-tile > span, #amenu .am-page[data-page="tab"] .am-l')].map(e => getComputedStyle(e).fontSize))]);
  check('switch names and action tiles share one text size', sizes.length === 1, JSON.stringify(sizes));
  // The Back gesture steps out of a submenu to the main menu, then closes it.
  const bk = await page.evaluate(() => { const a = window.__androidBackStep(); const p = document.querySelector('#amenu .am-page.on').dataset.page; const b = window.__androidBackStep(); return { a, p, b }; });
  check('Back from a submenu returns to the main menu; from the main menu it lets the menu close', bk.a === true && bk.p === 'main' && bk.b === false, JSON.stringify(bk));
  await page.evaluate(() => window.__androidMenu('settings'));
  await page.waitForTimeout(250);
  const menu = await page.evaluate(() => {
    const pg = document.querySelector('#amenu .am-page[data-page="settings"]');
    const keys = document.getElementById('menu-keys');
    const tiles = [...pg.querySelectorAll('#global-toggles-grid .toggle-tile')].filter(t => t.offsetParent !== null);
    return { reset: [...pg.querySelectorAll('button')].some(b => b.offsetParent !== null && /Reset/.test(b.textContent)), keysShown: keys && getComputedStyle(keys).display !== 'none',
      ext: !!document.querySelector('#panel-controls [onclick*="toggleDrawer(\'extensions\'"]:not([style*="none"])') && [...document.querySelectorAll('#panel-controls [onclick*="toggleDrawer(\'extensions\'"]')].some(e => e.offsetParent !== null),
      cols: tiles.length > 5 ? new Set(tiles.map(t => Math.round(t.getBoundingClientRect().left))).size : 0,
      tabCols: new Set([...document.querySelectorAll('#amenu .am-page[data-page="tab"] .am-row')].map(t => Math.round(t.getBoundingClientRect().left))).size,
      cut: tiles.filter(t => { const sp = t.querySelector('span'); return sp && sp.scrollWidth > sp.clientWidth + 1; }).length,
      pip: tiles.some(t => /PiP/.test(t.textContent)),
      pcText: /this PC|Windows Hello|Ctrl\+Alt\+N|Win\+Shift|Little Window|Shift-Click/.test(document.body.innerText) };
  });
  check('Settings submenu: switches in a grid (two per row where names fit), none cut off, no PiP switch', menu.cols >= 1 && menu.cols <= 2 && menu.cut === 0 && !menu.pip, JSON.stringify(menu));
  check('menu has no Extensions button on Android', !menu.ext);
  check('Reset Settings is in Settings', menu.reset);
  check('shortcut list hidden without a hardware keyboard', !menu.keysShown);
  check('no Windows only text in the menu', !menu.pcText, JSON.stringify(menu));
  await page.screenshot({ path: path.join(out, 'phone-light-controls-settings.png') });
  await page.evaluate(() => window.__androidKeyboard(true));
  const kb = await page.evaluate(() => { const k = document.getElementById('menu-keys'); return { shown: getComputedStyle(k).display !== 'none', ctrlSlash: /Ctrl\+\//.test(k.textContent), save: /Ctrl\+S/.test(k.textContent) }; });
  check('with a hardware keyboard the shortcut list shows (Android keys, Ctrl+/)', kb.shown && kb.ctrlSlash && kb.save, JSON.stringify(kb));
  await page.evaluate(() => window.__androidKeyboard(false));
  await page.evaluate(() => document.querySelector('#amenu .am-page.on .am-back').click());
  check('Back returns to the main list', await page.evaluate(() => document.querySelector('#amenu .am-page.on').dataset.page === 'main'));
  sent.length = 0;
  await page.evaluate(() => window.renderChromeState(Object.assign(makeState(), { active_reader_available: true })));
  await page.evaluate(() => document.getElementById('am-reader').click());
  check('Reader tile sends READER_MODE', sent.includes('READER_MODE'), JSON.stringify(sent));
  await page.evaluate(() => { if (activeDrawer) closeDrawer(); });
  await page.waitForTimeout(300);
  await page.evaluate(() => { const s = makeState(); s.tabs[0].url = s.active_url = 'https://github.com/asanaim/ShunnoBrowser-Android/blob/main/app/src/main/java/io/github/asanaim/shunno/host/MainActivity.kt'; window.renderChromeState(s); });
  await page.waitForTimeout(200);
  const field = await page.evaluate(() => {
    const i = document.getElementById('url-input'), c = i.closest('.firefox-capsule'), b = document.getElementById('btn-bookmark');
    const ri = i.getBoundingClientRect(), rc = c.getBoundingClientRect(), rb = b && b.offsetParent ? b.getBoundingClientRect() : null;
    return { inputRight: Math.round(ri.right), capRight: Math.round(rc.right), bmLeft: rb ? Math.round(rb.left) : null, clip: getComputedStyle(c).overflow, ellipsis: getComputedStyle(i).textOverflow, long: i.value.length > 40 };
  });
  check('long address stays inside the field (clipped, ellipsis), not under the Bookmark button', field.long && field.inputRight <= field.capRight && field.clip === 'hidden' && field.ellipsis === 'ellipsis' && (field.bmLeft === null || field.capRight <= field.bmLeft), JSON.stringify(field));
  await page.screenshot({ path: path.join(out, 'phone-long-address.png') });
  await page.evaluate(() => { if (activeDrawer !== 'controls') toggleDrawer('controls', document.getElementById('btn-controls')); });
  await page.waitForTimeout(400);
  // Address bar at the bottom (Android setting), in Settings.
  await page.evaluate(() => window.__androidMenu('settings'));
  await page.waitForTimeout(250);
  sent.length = 0;
  const lay = await page.evaluate(() => {
    const a = document.getElementById('android-bar-select'), c = document.getElementById('auto-archive-select');
    const ra = a.closest('.toggle-tile').getBoundingClientRect(), rc = c.closest('.toggle-tile').getBoundingClientRect();
    const order = [...document.querySelectorAll('#amenu .am-page[data-page="settings"] > .card')].map(x => x.id || (x.querySelector('.card-title') || {}).textContent);
    return { sameRow: Math.abs(ra.top - rc.top) < 2, order, help: !!document.getElementById('android-us-help') };
  });
  check('address bar and idle tabs settings are shown in Settings', await page.evaluate(() => ['android-bar-select', 'auto-archive-select'].every(id => document.getElementById(id).offsetParent !== null)), JSON.stringify(lay));
  check('Settings order: controls, search engines, user scripts, diagnostics', /Search/.test(lay.order[1]) && /User Scripts/.test(lay.order[2]) && lay.order[3] === 'android-diag', JSON.stringify(lay.order));
  check('user scripts card explains what a user script is', lay.help);
  await page.selectOption('#android-bar-select', 'bottom');
  check('Address bar setting sends ANDROID_BAR:bottom', sent.includes('ANDROID_BAR:bottom'), JSON.stringify(sent));
  sent.length = 0;
  await page.evaluate(() => window.__androidBar(true));
  await page.waitForTimeout(300);
  const bb = await page.evaluate(() => { const r = document.querySelector('.chrome-shell').getBoundingClientRect(); return { bottom: Math.round(r.bottom), h: Math.round(r.height), vh: window.innerHeight, on: document.getElementById('android-bar-select').value === 'bottom' }; });
  const reported = sent.filter(x => x.startsWith('CHROME_H:')).map(x => +x.slice(9)).pop();
  check('bottom mode pins the toolbar to the bottom edge', bb.bottom === bb.vh && bb.on, JSON.stringify(bb));
  check('bottom mode reports the toolbar height, not its bottom edge', reported === bb.h && reported < 200, `${reported} vs ${bb.h}`);
  const sheet = await page.evaluate(() => { const r = document.getElementById('floating-sheet').getBoundingClientRect(); const b = document.getElementById('btn-controls').getBoundingClientRect(); return { sheetBottom: Math.round(r.bottom), btnTop: Math.round(b.top), sheetTop: Math.round(r.top) }; });
  check('bottom mode opens Controls upward from its button', sheet.sheetBottom <= sheet.btnTop - 4 && sheet.sheetTop >= 0, JSON.stringify(sheet));
  await page.screenshot({ path: path.join(out, 'phone-address-bar-bottom.png') });
  await page.evaluate(() => closeDrawer());
  await page.waitForTimeout(350);
  await page.evaluate(() => toggleDrawer('downloads', document.getElementById('btn-downloads')));
  await page.waitForTimeout(400);
  const dl = await page.evaluate(() => {
    const s = document.getElementById('floating-sheet').getBoundingClientRect(), b = document.getElementById('btn-downloads').getBoundingClientRect();
    const c = document.querySelector('#floating-sheet .sheet-caret').getBoundingClientRect();
    return { gap: Math.round(b.top - s.bottom), caretBelowSheet: c.bottom > s.bottom - 2, caretX: Math.round(c.left + c.width / 2), btnX: Math.round(b.left + b.width / 2) };
  });
  check('bottom mode: Downloads opens just above its button, caret pointing down at it', dl.gap >= 4 && dl.gap <= 16 && dl.caretBelowSheet && Math.abs(dl.caretX - dl.btnX) <= 3, JSON.stringify(dl));
  await page.screenshot({ path: path.join(out, 'phone-bottom-downloads.png') });
  await page.evaluate(() => closeDrawer());
  await page.waitForTimeout(350);
  await page.evaluate(() => { const b = document.getElementById('btn-bookmark'); if (b) b.click(); });
  await page.waitForTimeout(400);
  const bm = await page.evaluate(() => {
    const card = document.getElementById('ask-card'), b = document.getElementById('btn-bookmark');
    if (!card || !b || b.offsetParent === null) return { skipped: true };
    const r = card.getBoundingClientRect(), br = b.getBoundingClientRect();
    return { gap: Math.round(br.top - r.bottom), top: Math.round(r.top), anchoredBottom: card.style.bottom !== '' && card.style.top === 'auto' };
  });
  check('bottom mode: bookmark popup is anchored by its bottom edge (grows upward)', bm.skipped || bm.anchoredBottom, JSON.stringify(bm));
  // New Tab page: the bookmark button is hidden, so "Add to Favorites" hangs from the address field.
  await page.evaluate(() => { const c = document.querySelector('#ask-scrim .cancel'); if (c) c.click(); });
  await page.waitForTimeout(300);
  const fav = await page.evaluate(() => {
    const b = document.getElementById('btn-bookmark'); if (b) b.style.display = 'none';
    promptAddFavorite();
    const r = document.getElementById('ask-card').getBoundingClientRect();
    const f = document.getElementById('url-input').parentElement.getBoundingClientRect();
    if (b) b.style.display = '';
    return { top: Math.round(r.top), bottom: Math.round(r.bottom), fieldTop: Math.round(f.top), vh: window.innerHeight };
  });
  check('bottom mode: Add to Favorites (no bookmark button) stays on screen above the address field', fav.top >= 0 && fav.bottom <= fav.fieldTop, JSON.stringify(fav));
  await page.evaluate(() => { const c = document.querySelector('#ask-scrim .cancel'); if (c) c.click(); });
  await page.waitForTimeout(300);
  check('bottom mode: bookmark popup opens above its button', bm.skipped || (bm.gap >= 4 && bm.gap <= 16 && bm.top >= 0), JSON.stringify(bm));
  await page.screenshot({ path: path.join(out, 'phone-bottom-bookmark.png') });
  await page.evaluate(() => { try { askClose(false); } catch (e) {} });
  await page.waitForTimeout(300);
  await page.evaluate(() => toggleDrawer('controls', document.getElementById('btn-controls')));
  await page.waitForTimeout(400);
  await page.evaluate(() => window.__androidBar(false));
  await page.waitForTimeout(200);
  check('top mode restores the toolbar at the top', await page.evaluate(() => Math.round(document.querySelector('.chrome-shell').getBoundingClientRect().top) === 0));
  // Bug in 1.1.8: the bottom anchoring stayed after moving the bar back up, so the sheet stretched
  // to the bottom of the screen (a full height sheet, mostly empty).
  await page.evaluate(() => { closeDrawer(); });
  await page.waitForTimeout(350);
  await page.evaluate(() => toggleDrawer('downloads', document.getElementById('btn-downloads')));
  await page.waitForTimeout(400);
  const fit = await page.evaluate(() => { const sh = document.getElementById('floating-sheet'), r = sh.getBoundingClientRect(), sc = sh.querySelector('.sheet-scroll');
    return { bottomStyle: sh.style.bottom, h: Math.round(r.height), content: Math.round(sc.scrollHeight), vh: innerHeight }; });
  check('after moving the bar back to the top, a sheet is as tall as its content (not stretched to the screen bottom)', !fit.bottomStyle && fit.h <= fit.content + 30 && fit.h < fit.vh - 150, JSON.stringify(fit));
  await page.evaluate(() => { closeDrawer(); });
  await page.waitForTimeout(350);
  await page.evaluate(() => toggleDrawer('controls', document.getElementById('btn-controls')));
  await page.waitForTimeout(400);
  await page.evaluate(() => window.__androidMenu('settings'));
  await page.waitForTimeout(250);
  sent.length = 0;
  const diag = await page.$('#android-diag button');
  if (diag) await diag.click();
  check('Diagnostics card in Controls sends ANDROID_DIAG', !!diag && sent.includes('ANDROID_DIAG'), JSON.stringify(sent));
  await page.evaluate(() => closeDrawer());

  // Touch: closing a tab must not leave the others squeezed (no mouseleave on a phone).
  const unlocked = await page.evaluate(async () => {
    const els = [...document.querySelectorAll('#tabs-container .tab:not(.closing)')];
    if (els.length < 2) return { skipped: true };
    closeTabFromStrip(els[0], 0);
    const lockedNow = tabWidthsLocked;
    await new Promise(r => setTimeout(r, 1700));
    return { lockedNow, lockedLater: tabWidthsLocked, inline: [...document.querySelectorAll('#tabs-container .tab:not(.closing)')].some(e => e.style.maxWidth) };
  });
  check('tab widths are released after a close on touch', unlocked.skipped || (unlocked.lockedNow && !unlocked.lockedLater && !unlocked.inline), JSON.stringify(unlocked));
  await page.evaluate(s => window.renderChromeState(Object.assign(makeState(), s || {})), null);
  await page.waitForTimeout(300);

  sent.length = 0;
  await page.evaluate(() => toggleDrawer('downloads'));
  await page.waitForTimeout(400);
  check('Downloads drawer opens', sent.includes('DRAWER_OPEN:downloads'), JSON.stringify(sent));
  const segText = await page.evaluate(() => document.body.innerText.includes('ubuntu.iso'));
  check('download list shows the host task', segText);
  await page.screenshot({ path: path.join(out, 'phone-light-downloads.png') });

  // Downloads on a phone: the sliders button opens the settings inline under the link field (as in
  // 1.1.2) as one compact Cupertino block; the filters and the list stay visible below.
  const dlMain = await page.evaluate(() => {
    const shown = e => !!e && e.offsetParent !== null;
    return { link: shown(document.getElementById('dl-url-input')), filters: shown(document.getElementById('dl-status-bar')),
      settings: shown(document.getElementById('dl-settings')), list: shown(document.getElementById('downloads-list')),
      labels: [...document.querySelectorAll('#dl-status-bar button')].map(b => b.firstChild.textContent.trim()),
      cut: [...document.querySelectorAll('#dl-status-bar button')].filter(b => b.firstChild.textContent.trim() && b.scrollWidth > b.clientWidth + 1).length };
  });
  check('downloads main view: link field, filters and list; settings closed', dlMain.link && dlMain.filters && dlMain.list && !dlMain.settings, JSON.stringify(dlMain));
  check('status filter: All, Active, Done, Paused, Failed, none cut off', JSON.stringify(dlMain.labels) === '["All","Active","Done","Paused","Failed"]' && dlMain.cut === 0, JSON.stringify(dlMain));
  await page.click('#btn-dl-settings');
  await page.waitForTimeout(250);
  const dlSet = await page.evaluate(() => {
    const shown = e => !!e && e.offsetParent !== null;
    const ids = ['dl-threads-select', 'dl-delay-select', 'max-conc-select', 'speed-limit-select', 'on-complete-select', 'custom-dl-dir-input'];
    const box = document.getElementById('dl-settings').getBoundingClientRect();
    const s = document.getElementById('floating-sheet').getBoundingClientRect();
    const caps = [...document.querySelectorAll('#dl-settings .dlc-cap')].map(e => e.textContent.trim());
    const ctl = [...document.querySelectorAll('#dl-settings .dlc-cell select, #dl-settings .dlc-folder')];
    return { caps, missing: ids.filter(id => !shown(document.getElementById(id))),
      inline: shown(document.getElementById('dl-url-input')) && shown(document.getElementById('downloads-list')) && shown(document.getElementById('dl-status-bar')),
      inCard: !!document.getElementById('dl-settings').closest('.card'),
      height: Math.round(box.height), btn: document.getElementById('btn-dl-settings').className,
      moreClosed: !document.querySelector('#dl-settings .dlc-more-box').classList.contains('show'),
      inSheet: ctl.every(r => { const b = r.getBoundingClientRect(); return b.left >= s.left && b.right <= s.right; }),
      tall: ctl.every(r => r.getBoundingClientRect().height >= 30) };
  });
  check('settings open inline under the link field; filters and list stay', dlSet.inline && dlSet.inCard, JSON.stringify(dlSet));
  check('settings captions: Connections, Start, At once, Speed, When done', JSON.stringify(dlSet.caps) === '["Connections","Start","At once","Speed","When done"]', JSON.stringify(dlSet.caps));
  check('every download option is shown in the settings', dlSet.missing.length === 0, JSON.stringify(dlSet.missing));
  check('settings button stays a round icon, tinted when open', dlSet.btn === 'icon-btn on', dlSet.btn);
  check('settings block is compact (under 200 px), fits the sheet, More closed', dlSet.height < 200 && dlSet.inSheet && dlSet.tall && dlSet.moreClosed, JSON.stringify(dlSet));
  await page.screenshot({ path: path.join(out, 'phone-light-download-settings.png') });
  sent.length = 0;
  await page.selectOption('#max-conc-select', '2');
  await page.selectOption('#speed-limit-select', '2097152');
  await page.selectOption('#on-complete-select', 'OPEN_FOLDER');
  await page.fill('#custom-dl-dir-input', 'Music');
  await page.press('#custom-dl-dir-input', 'Enter');
  await page.click('#dl-settings [onclick*="SET_DOWNLOAD_DIR:"]');
  await page.click('#dl-settings .dlc-more-btn');
  await page.waitForTimeout(150);
  await page.click('#dl-settings [onclick*="EXPORT_DL_CSV"]');
  await page.fill('#mux-video-input', 'https://a.example/v.mp4');
  await page.fill('#mux-audio-input', 'https://a.example/a.m4a');
  await page.click('#dl-settings [onclick*="startDashMux"]');
  const want = ['SET_MAX_CONCURRENT:2', 'SET_SPEED_LIMIT:2097152', 'SET_ON_COMPLETE:OPEN_FOLDER', 'SET_DOWNLOAD_DIR:Music', 'SET_DOWNLOAD_DIR:', 'EXPORT_DL_CSV', 'MUX_DASH:https://a.example/v.mp4|https://a.example/a.m4a'];
  check('settings controls send the same host messages', want.every(m => sent.includes(m)), JSON.stringify(sent));
  await page.screenshot({ path: path.join(out, 'phone-light-download-settings-more.png') });
  await page.selectOption('#dl-threads-select', '4');
  await page.selectOption('#dl-delay-select', '60');
  sent.length = 0;
  await page.fill('#dl-url-input', 'https://a.example/f.zip');
  await page.click('#panel-downloads [onclick="startManualDownload()"]');
  check('Download uses the chosen connections and start time', sent.includes('ENQUEUE_SCHED:4|60|https://a.example/f.zip'), JSON.stringify(sent));
  await page.evaluate(() => closeDrawer());
  await page.waitForTimeout(350);
  await page.evaluate(() => toggleDrawer('downloads'));
  await page.waitForTimeout(400);
  check('Downloads reopens with settings closed', await page.evaluate(() => document.getElementById('dl-settings').style.display === 'none' && document.getElementById('dl-url-input').offsetParent !== null));
  check('downloads redesign runs without script errors', errors.length === 0, errors.join(' | '));
  await page.evaluate(() => closeDrawer());

  sent.length = 0;
  const url = await page.$('#url-input, input[type=text]');
  await page.evaluate(() => { const i = document.querySelector('#url-input') || document.querySelector('input'); i.focus(); i.value = 'example.com'; i.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); });
  await page.waitForTimeout(200);
  check('address field sends NAV', sent.some(m => m.startsWith('NAV:example.com')), JSON.stringify(sent));

  sent.length = 0;
  await page.evaluate(() => window.__shunnoShortcut('new-tab'));
  await page.waitForTimeout(200);
  check('New Tab shortcut sends NEW_TAB', sent.includes('NEW_TAB'), JSON.stringify(sent));

  // Home page (New Tab) state.
  await page.evaluate(() => { window.renderChromeState(makeState({ active_tab: 1, active_url: 'shunno://newtab', active_host: '' })); window.__showHomeNow && window.__showHomeNow(); });
  await page.waitForTimeout(400);
  await page.screenshot({ path: path.join(out, 'phone-light-newtab.png') });
  check('New Tab page renders without errors', errors.length === 0, errors.join(' | '));

  // Permission prompt and duplicate alert from host state.
  await page.evaluate(() => window.renderChromeState(makeState({ perm_prompt: { id: 7, origin: 'https://meet.example', host: 'meet.example', kind: 'camera', label: 'use your camera', icon: '📷', private: false } })));
  await page.waitForTimeout(300);
  sent.length = 0;
  const allowed = await page.evaluate(() => { const b = [...document.querySelectorAll('button')].find(x => /allow/i.test(x.textContent) && x.offsetParent); if (b) b.click(); return !!b; });
  await page.waitForTimeout(200);
  check('permission prompt answers PERM_DECIDE', allowed && sent.some(m => m.startsWith('PERM_DECIDE:7|allow')), JSON.stringify(sent));
  await page.close();

  // ---- Tab overview (android/tabgrid.js, Safari style grid) ----
  await tabGridChecks(browser, false);
  await tabGridChecks(browser, true);

  // ---- Dark theme and tablet ----
  const dark = await toolbar(browser, 412, 915, true);
  await dark.page.evaluate(() => window.renderChromeState(makeState({ global: Object.assign(makeState().global, { full_dark_mode: true, theme_mode: 'dark' }) })));
  await dark.page.evaluate(() => toggleDrawer('controls'));
  await dark.page.waitForTimeout(400);
  await dark.page.screenshot({ path: path.join(out, 'phone-dark-controls.png') });
  await dark.page.evaluate(() => toggleDrawer('downloads'));
  await dark.page.waitForTimeout(400);
  await dark.page.screenshot({ path: path.join(out, 'phone-dark-downloads.png') });
  await dark.page.click('#btn-dl-settings');
  await dark.page.waitForTimeout(250);
  await dark.page.screenshot({ path: path.join(out, 'phone-dark-download-settings.png') });
  check('dark theme renders without errors', dark.errors.length === 0, dark.errors.join(' | '));
  await dark.page.close();
  const tab = await toolbar(browser, 1024, 768, false);
  await tab.page.screenshot({ path: path.join(out, 'tablet-light-toolbar.png') });
  check('tablet layout renders without errors', tab.errors.length === 0, tab.errors.join(' | '));

  // ---- Large screens: tablets and Chromebooks (mouse, no touch, resizable windows) ----
  for (const [name, w, h, touch] of [['tablet-portrait', 800, 1280, true], ['tablet-landscape', 1280, 800, true], ['chromebook', 1366, 768, false], ['chromebook-narrow-window', 600, 700, false], ['desktop-window', 1920, 1080, false]]) {
    const L = await toolbar(browser, w, h, false, touch);
    const m = await L.page.evaluate(() => {
      const field = document.querySelector('#url-input') || document.querySelector('input');
      const r = field.getBoundingClientRect();
      return { overflow: document.documentElement.scrollWidth - window.innerWidth, field: Math.round(r.width), fieldVisible: r.width > 0 && r.right <= window.innerWidth + 1 };
    });
    const chromeH = L.sent.filter(x => x.startsWith('CHROME_H:')).map(x => +x.slice(9)).pop();
    check(`${name} ${w}x${h}: no errors`, L.errors.length === 0, L.errors.join(' | '));
    check(`${name}: no horizontal overflow`, m.overflow <= 0, JSON.stringify(m));
    check(`${name}: address field visible and usable (>= 240px)`, m.fieldVisible && m.field >= 240, JSON.stringify(m));
    check(`${name}: toolbar height reported to the host`, chromeH > 30 && chromeH < 200, String(chromeH));
    await L.page.screenshot({ path: path.join(out, `${name}-toolbar.png`) });
    if (name === 'chromebook') {
      await L.page.evaluate(() => toggleDrawer('downloads'));
      await L.page.waitForTimeout(400);
      await L.page.screenshot({ path: path.join(out, 'chromebook-downloads.png') });
    }
    await L.page.close();
  }

  // ---- YouTube qualities in the Windows Streams drawer (rows the host adds after resolving) ----
  const spec = 'https://www.youtube.com/watch?v=jNQXAC9IVRw#shunno-yt=299+140';
  const Y = await toolbar(browser, 412, 915, false, true, { streams: [
    { url: spec, name: '1080p60 MP4 · Me at the zoo', size_label: '245.7 MB' },
    { url: 'https://www.youtube.com/watch?v=jNQXAC9IVRw#shunno-yt=251', name: 'Audio Opus 140 kbps (.webm) · Me at the zoo', size_label: '3.1 MB' },
  ] });
  await Y.page.evaluate(() => toggleDrawer('streams'));
  await Y.page.waitForTimeout(400);
  check('Streams drawer lists YouTube qualities', await Y.page.evaluate(() => document.body.innerText.includes('1080p60 MP4') && document.body.innerText.includes('Audio Opus')));
  await Y.page.screenshot({ path: path.join(out, 'phone-youtube-qualities.png') });
  Y.sent.length = 0;
  await Y.page.click('#streams-list .list-row button');
  await Y.page.waitForTimeout(200);
  check('tapping a quality sends ENQUEUE_DL with the spec URL', Y.sent.includes('ENQUEUE_DL:16|' + spec), JSON.stringify(Y.sent));
  await Y.page.close();
  await tab.page.close();

  // ---- Page script with the Android shim ----
  const server = http.createServer((req, res) => {
    res.setHeader('Content-Type', 'text/html');
    res.end('<!doctype html><title>Test Page</title><body><div class="ad-banner" id="top-ad">AD</div><p class="content">Hello</p><video src="/v.mp4" style="width:320px;height:180px;display:block"></video></body>');
  }).listen(0);
  const port = server.address().port;
  const token = 'tok' + Date.now();
  const guard = fs.readFileSync(path.join(assets, 'windows/content_guard.min.js'), 'utf8')
    .replace('__SHUNNO_IPC_TOKEN__', token).replace('__SHUNNO_POLICY_TABLE__', '{}').replace('__SHUNNO_POLICY_DEFAULT__', '[true,true,true,false,true]')
    .replace('__SHUNNO_BG_MEDIA__', 'true').replace('__SHUNNO_FULL_DARK__', 'false').replace('__SHUNNO_PEEK__', 'true').replace('__SHUNNO_FP_SESSION__', 'abcd');
  const p2 = await browser.newPage({ viewport: { width: 412, height: 800 }, isMobile: true, hasTouch: true });
  const perr = [], got = [];
  p2.on('pageerror', e => perr.push(e.message));
  await p2.exposeFunction('__androidPage', m => got.push(m));
  await p2.addInitScript(() => { window.shunnoNative = { postMessage: m => window.__androidPage(m) }; });
  // The host fills the shim's placeholders (MainActivity.pageShim()).
  await p2.addInitScript(fs.readFileSync(path.join(assets, 'android/page_shim.js'), 'utf8').replace('__SHUNNO_IPC_TOKEN__', token).replace(/__SHUNNO_NET_FN__/g, '__shunnoNetTest'));
  await p2.addInitScript(guard);
  await p2.goto(`http://127.0.0.1:${port}/`);
  await p2.waitForTimeout(1500);
  check('page script runs without errors', perr.length === 0, perr.join(' | '));
  check('page messages carry the launch token', got.length > 0 && got.every(m => m.startsWith(token + '|')), JSON.stringify(got.slice(0, 5)));
  const cos = got.filter(m => m.startsWith(token + '|COSMETIC:')).find(m => m.includes('ad-banner'));
  check('page reports class and id names for element hiding', !!cos && cos.includes('ad-banner'), String(cos).slice(0, 200));
  await p2.evaluate(() => window.__shunnoApplyCosmetic('.ad-banner{display:none!important}'));
  check('host CSS hides the element', await p2.evaluate(() => getComputedStyle(document.querySelector('.ad-banner')).display === 'none'));
  check('page cannot replace the channel', await p2.evaluate(() => { try { window.chrome.webview = null; } catch (e) {} return typeof window.chrome.webview.postMessage === 'function'; }));
  // Touch: a tap over the video becomes a hover, so the Windows download pill appears.
  await p2.evaluate(() => { window.__moves = 0; document.addEventListener('mousemove', e => { if (!e.isTrusted) window.__moves++; }, true); });
  const vbox = await p2.locator('video').boundingBox();
  await p2.touchscreen.tap(vbox.x + vbox.width / 2, vbox.y + vbox.height / 2);
  await p2.waitForTimeout(400);
  check('tap over a video shows the download pill (synthetic hover)', await p2.evaluate(() => window.__moves) === 1);
  await p2.screenshot({ path: path.join(out, 'phone-tap-download-pill.png') });
  await p2.evaluate(() => { window.__moves = 0; });
  await p2.touchscreen.tap(20, 20);
  await p2.waitForTimeout(300);
  check('tap elsewhere sends no synthetic hover', await p2.evaluate(() => window.__moves) === 0);
  // No Picture-in-Picture on Android: the pill's root was caught (style hides its PiP button) and the
  // page's own attachShadow and pause are the browser's again.
  const natives = await p2.evaluate(() => ({
    host: !!document.getElementById('shunno-float-host'),
    attach: /\[native code\]/.test(Function.prototype.toString.call(Element.prototype.attachShadow)),
    pause: /\[native code\]/.test(Function.prototype.toString.call(HTMLMediaElement.prototype.pause)),
    hooks: ['__shunnoPipHold', '__shunnoHostPause', '__shunnoSetPip'].filter(k => k in window)
  }));
  check('no PiP on Android: pill caught, attachShadow and pause untouched, no PiP hooks', natives.host && natives.attach && natives.pause && natives.hooks.length === 0, JSON.stringify(natives));
  check('request helper exists only on YouTube', await p2.evaluate(() => typeof window.__shunnoNetTest === 'undefined'));
  // Notification previous/next reach the page's own media session handlers.
  const mh = await p2.evaluate(() => { window.__nextCalls = 0; navigator.mediaSession.setActionHandler('nexttrack', () => { window.__nextCalls++; });
    const ok = window.__shunnoMediaAction('nexttrack'); return { ok, calls: window.__nextCalls, none: window.__shunnoMediaAction('previoustrack') }; });
  check('notification Next calls the page media session handler; missing handler reports false', mh.ok && mh.calls === 1 && mh.none === false, JSON.stringify(mh));
  // Background play on YouTube: the page never learns it lost focus (as Brave).
  const p3 = await browser.newPage({ viewport: { width: 412, height: 800 }, isMobile: true, hasTouch: true });
  await p3.route('https://m.youtube.com/**', r => r.fulfill({ contentType: 'text/html', body: '<!doctype html><title>yt</title><body>yt</body>' }));
  await p3.addInitScript(() => { window.shunnoNative = { postMessage: () => {} }; });
  await p3.addInitScript(fs.readFileSync(path.join(assets, 'android/page_shim.js'), 'utf8').replace('__SHUNNO_IPC_TOKEN__', token).replace(/__SHUNNO_NET_FN__/g, '__shunnoNetTest').replace("'__SHUNNO_BG__'", "'true'"));
  await p3.goto('https://m.youtube.com/watch?v=x');
  const bg = await p3.evaluate(() => {
    let blurs = 0;
    window.addEventListener('blur', () => blurs++);
    window.dispatchEvent(new Event('blur'));
    return { blurs, focus: document.hasFocus(), webkitHidden: document.webkitHidden };
  });
  check('YouTube with Background Play: blur hidden from the page, focus reported', bg.blurs === 0 && bg.focus === true && bg.webkitHidden === false, JSON.stringify(bg));
  await p3.close();
  // Background play follows unmuting (m.youtube.com starts muted; a tap unmutes without a new play event).
  got.length = 0;
  await p2.evaluate(() => {
    const v = document.querySelector('video');
    let muted = true;
    Object.defineProperty(v, 'paused', { get: () => false, configurable: true });
    Object.defineProperty(v, 'videoWidth', { get: () => 1280, configurable: true });
    Object.defineProperty(v, 'videoHeight', { get: () => 720, configurable: true });
    Object.defineProperty(v, 'muted', { get: () => muted, set: x => { muted = x; }, configurable: true });
    v.dispatchEvent(new Event('play'));
    setTimeout(() => { muted = false; v.dispatchEvent(new Event('volumechange')); }, 50);
  });
  await p2.waitForTimeout(300);
  const states = got.filter(m => m.startsWith(token + '|MEDIA_STATE:')).map(m => JSON.parse(m.slice((token + '|MEDIA_STATE:').length)));
  check('muted play is reported as not audible', states.length >= 1 && states[0].p === true && states[0].a === false && states[0].v === true, JSON.stringify(states));
  check('unmuting is reported as audible (no new play event needed)', states.length >= 2 && states[states.length - 1].a === true, JSON.stringify(states));
  await p2.evaluate(() => { const v = document.querySelector('video'); delete v.paused; delete v.muted; delete v.videoWidth; delete v.videoHeight; });
  await p2.evaluate(() => window.__shunnoSetMuted(true));
  check('tab mute mutes media', await p2.evaluate(() => document.querySelector('video').muted === true));
  await p2.close();
  server.close();

  await browser.close();
  console.log(failures === 0 ? 'ALL PASSED' : `${failures} FAILED`);
  process.exit(failures === 0 ? 0 : 1);
})();
