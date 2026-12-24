/* The keyboard: boards, geometry and drawing. Key positions are the ones Crescent's own solver produced. */
const MM = 160 / 25.4, NAV = 18, LINE = 46;
const NS = 'http://www.w3.org/2000/svg';
const $ = (s, r = document) => r.querySelector(s), $$ = (s, r = document) => [...r.querySelectorAll(s)];
const esc = s => s.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const ic = (n, c = '') => `<svg class="ic ${c}" viewBox="0 0 24 24" aria-hidden="true"><path d="${ICON[n]}"/></svg>`;
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

const S = {
  theme: 'day', finish: 'moonstone', device: 'cover', mode: { cover: 'FULL', main: 'SPLIT' }, wide: { cover: 'FULL', main: 'SPLIT' },
  board: 'letters', back: 'letters', shift: 0, field: null, panel: null, live: null, note: null, tools: false,
  screen: 'chat', part: null, W: 475, H: 751,
  opt: { suggest: true, fix: true, smart: true, clips: true, inline: true, learnFit: true, still: false, next: true, emoji: true, glide: true, hints: true, popup: true, numrow: false, height: 1, cursor: true, slideDelete: true, dspace: true, hold: 260,
    arc: ['clip', 'emoji', 'voice', 'edit', 'layout'], engine: 'gemini', clean: true, keep: 'all', hide: true, learn: true, caps: true, buzz: 40 },
  clips: [
    { t: 'Table for four, Friday 7:30, name is Alex', pin: false, ago: '2 min' }, { t: '418 Alder Street, back entrance', pin: true, ago: 'Pinned' },
    { t: '••••••••••', secret: true, ago: 'Password, clears in 1 min' }, { t: 'https://example.com/tickets/4471', pin: false, ago: '18 min' }],
};

/* ---------- captions ---------- */
const ch = (t, h, alts = '') => ({ k: 'char', t, h, a: [...(h ? [h] : []), ...alts] });
const LET = {}, SYM = {}, SYM2 = {};
[['r0c', 'qwertyuiop', '1234567890'], ['r1c', 'asdfghjkl', '@#&*-+=()']].forEach(([p, l, h]) => [...l].forEach((c, i) => LET[p + i] = ch(c, h[i])));
[...'zxcvbnm'].forEach((c, i) => LET['r2c' + (i + 1)] = ch(c, '_$"\':;/'[i]));
const ACC = { e: 'éèêëē', u: 'úùûü', i: 'íìîï', o: 'óòôöõø', a: 'áàâäãåæ', s: 'ßš', c: 'ç', n: 'ñ', y: 'ýÿ', x: '€£¥¢' };
Object.values(LET).forEach(k => { if (ACC[k.t]) k.a.push(...ACC[k.t]); });
[...'1234567890'].forEach((c, i) => SYM['r0c' + i] = ch(c, null, ['½¼⅓', '²', '³¾', '⁴', '', '', '', '', '', '°'][i]));
[...'@#$_&-+()'].forEach((c, i) => SYM['r1c' + i] = ch(c, null, ['', '№', '€£¥¢', '', '', '–—·', '±', '<[{', '>]}'][i]));
[...'*"\':;!?'].forEach((c, i) => SYM['r2c' + (i + 1)] = ch(c, null, ['★†', '“”«»', '‘’', '', '', '¡', '¿'][i]));
[...'~`|•√π÷×¶∆'].forEach((c, i) => SYM2['r0c' + i] = ch(c));
[...'£€¥^°={}\\'].forEach((c, i) => SYM2['r1c' + i] = ch(c));
[...'%/[]<>✓'].forEach((c, i) => SYM2['r2c' + (i + 1)] = ch(c));
function shared(m, sym) {
  m.r2c8 = { k: 'delete', i: 'delete', fn: 1 }; m.r3c0 = { k: sym ? 'abc' : 'sym', t: sym ? 'ABC' : '123', fn: 1, lab: 1 };
  m.r3c1 = { k: 'emoji', i: 'emoji', fn: 1 }; m.r3c2 = ch(',', null, sym ? '/\\' : ';:!?\'"');
  m.r3c3 = m.r3c3L = m.r3c3R = { k: 'space' }; m.r3c4 = ch('.', null, '?!…-@/'); m.r3c5 = { k: 'enter', go: 1 };
}
LET.r2c0 = { k: 'shift', i: 'shift', fn: 1 }; SYM.r2c0 = { k: 'sym2', t: '=\\<', fn: 1, lab: 1 }; SYM2.r2c0 = { k: 'sym', t: '123', fn: 1, lab: 1 };
shared(LET); shared(SYM, 1); shared(SYM2, 1);

const D = { k: 'delete', i: 'delete', fn: 1 }, E = { k: 'enter', go: 1 }, A = { k: 'abc', t: 'ABC', fn: 1, lab: 1 };
const n = t => ({ k: 'char', t, a: [], big: 1 }), s = (t, a = '') => ({ k: 'char', t, a: [...a], fn: 1 });
const cmd = (c, i, name) => ({ k: 'cmd', c, i, name, fn: 1 });
const PADS = {
  number: { one: [[n('1'), n('2'), n('3'), D], [n('4'), n('5'), n('6'), s('-', '+*/')], [n('7'), n('8'), n('9'), s(',', ':;')], [A, n('0'), s('.', '%€$'), E]],
    left: [[s('+'), s('-'), s('*')], [s('/'), s('('), s(')')], [s(','), s('.'), s('=')], [A, s('%'), s('$', '€£¥')]] },
  phone: { one: [[n('1'), n('2'), n('3'), D], [n('4'), n('5'), n('6'), s('+')], [n('7'), n('8'), n('9'), s('-', '(),;')], [s('*'), n('0'), s('#'), E]],
    left: [[s('+'), s('('), s(')')], [s('-'), s('/'), s('.')], [s('*'), s('#'), s(',')], [A, s('N'), s(';')]] },
  date: { one: [[n('1'), n('2'), n('3'), D], [n('4'), n('5'), n('6'), s('/')], [n('7'), n('8'), n('9'), s(':')], [A, n('0'), s('-', '.'), E]],
    left: [[s('/'), s('-'), s('.')], [s(':'), s(','), s('a')], [s('p'), s('m'), s(' ')], [A, null, null]] },
  pin: { one: [[n('1'), n('2'), n('3')], [n('4'), n('5'), n('6')], [n('7'), n('8'), n('9')], [D, n('0'), E]], left: [] },
  edit: { one: [[cmd('undo', 'undo', 'Undo'), cmd('redo', 'redo', 'Redo'), cmd('all', 'selectall', 'Select all'), D], [cmd('home', 'wordleft', 'Line start'), cmd('up', 'up', 'Up'), cmd('end', 'wordright', 'Line end'), cmd('cut', 'cut', 'Cut')],
    [cmd('left', 'leftarrow', 'Left'), cmd('select', 'select', 'Select'), cmd('right', 'rightarrow', 'Right'), cmd('copy', 'copy', 'Copy')], [A, cmd('down', 'down', 'Down'), { k: 'space' }, cmd('paste', 'paste', 'Paste')]],
    left: [[cmd('undo', 'undo', 'Undo'), cmd('redo', 'redo', 'Redo'), cmd('all', 'selectall', 'Select all')], [cmd('cut', 'cut', 'Cut'), cmd('copy', 'copy', 'Copy'), cmd('paste', 'paste', 'Paste')], [A, D, { k: 'space' }]],
    right: [[cmd('home', 'wordleft', 'Line start'), cmd('up', 'up', 'Up'), cmd('end', 'wordright', 'Line end')], [cmd('left', 'leftarrow', 'Left'), cmd('select', 'select', 'Select'), cmd('right', 'rightarrow', 'Right')], [cmd('del2', 'delete', 'Delete word'), cmd('down', 'down', 'Down'), E]] },
};
const RIGHT3 = [[n('1'), n('2'), n('3')], [n('4'), n('5'), n('6')], [n('7'), n('8'), n('9')], [D, n('0'), E]];

/* ---------- geometry ---------- */
const lay = () => LAYOUTS[S.device].modes[S.mode[S.device]];
const isSplit = () => S.mode[S.device] === 'SPLIT';
let K = [], KH = 0, TOP = 0, ISL = null;

function solve() {
  const scr = LAYOUTS[S.device], md = S.mode[S.device], L = lay(), f = S.opt.height, mm = [];
  const caps = { letters: LET, sym: SYM, sym2: SYM2 }[S.board];
  if (caps) {
    for (const [id, x, y, rot, w, h, c] of L.keys) {
      let cap = caps[id.replace('d', '')]; if (!cap) continue;
      if (S.board === 'letters' && S.field && (S.field.kind === 'email' || S.field.kind === 'url')) {
        if (id === 'r3c2') cap = ch('@', null, '_-+'); if (id === 'r3c4') cap = ch('.', null, ['com', 'net', 'org', '-', '_', '/']);
      }
      mm.push({ id, cap, x, y: y * f, rot, w, h: h * f, c });
    }
    if (S.opt.numrow && S.board === 'letters') for (const k of mm.filter(k => /^r0c\d$/.test(k.id))) {
      const h = k.h * .74, a = (k.rot + 90) * Math.PI / 180, o = k.h / 2 + h / 2;
      mm.push({ id: 'n' + k.id.slice(3), cap: { ...ch(k.cap.h), small: 1 }, x: k.x + Math.cos(a) * o, y: k.y + Math.sin(a) * o, rot: k.rot, w: k.w, h, c: k.c });
    }
  } else {
    const P = PADS[S.board], rh = L.py * f * (S.device === 'cover' ? 1.02 : 1.1);
    const put = (rows, x0, cw, c, tag) => rows.forEach((r, i) => r.forEach((cap, j) => cap && mm.push({ id: tag + i + j, cap, x: x0 + cw * (j + .5), y: 2.2 + rh * (rows.length - i - .5), rot: 0, w: cw, h: rh, c: c ?? (j < r.length / 2 ? 0 : 1) })));
    if (md === 'SPLIT') {
      const cw = 14.4;
      if (P.left.length) put(P.left, 1.4, cw, 0, 'gl');
      put(P.right || RIGHT3, scr.w - 1.4 - 3 * cw, cw, 1, 'gr');
    } else {
      const cols = P.one[0].length, span = S.device === 'cover' ? scr.w - (md === 'FULL' ? 2.4 : 9) : 62, cw = span / cols;
      const x0 = md === 'ONE_LEFT' ? 1.2 : md === 'ONE_RIGHT' ? scr.w - 1.2 - span : (scr.w - span) / 2;
      put(P.one, x0, cw, md === 'ONE_LEFT' ? 0 : md === 'ONE_RIGHT' ? 1 : null, 'g');
    }
  }
  let top = 0;
  for (const k of mm) { const a = Math.abs(k.rot) * Math.PI / 180; top = Math.max(top, k.y + Math.cos(a) * k.h / 2 + Math.sin(a) * k.w / 2); }
  TOP = top * MM; KH = Math.round(NAV + TOP + 8 + LINE + 5);
  const zx = S.W / (scr.w * MM);
  const piv = [scr.pl, scr.pr];
  K = mm.map(k => {
    const side = md === 'ONE_LEFT' ? 0 : md === 'ONE_RIGHT' ? 1 : k.c;
    const dx = piv[side][0] - k.x, dy = piv[side][1] - k.y;
    return { ...k, side, px: k.x * MM * zx, py: KH - NAV - k.y * MM, hw: k.w * MM * zx / 2 - 2.5, hh: k.h * MM / 2 - 3, dist: Math.hypot(dx, dy), la: Math.atan2(-dy, dx) + k.rot * Math.PI / 180 };
  });
  for (const side of [0, 1]) {
    const g = K.filter(k => k.side === side); if (!g.length) continue;
    const a = Math.min(...g.map(k => k.dist)), b = Math.max(...g.map(k => k.dist));
    for (const k of g) k.t = 5.6 - 3.9 * Math.pow((k.dist - a) / Math.max(1, b - a), .75);
  }
  if (S.finish === 'pebble') for (const k of K) { k.la = -Math.PI / 2 + k.rot * Math.PI / 180; k.t = 1.5; }
  // in the empty side of a one-thumb layout: over to the other thumb, and back to both
  if (caps && (md === 'ONE_LEFT' || md === 'ONE_RIGHT')) {
    const right = md === 'ONE_RIGHT', end = r => K.filter(k => k.id[0] === 'r' && k.id[1] == r).reduce((a, k) => !a || (right ? k.px < a.px : k.px > a.px) ? k : a, null), e = [end(0), end(1)];
    const back = S.wide[S.device] === 'SPLIT' ? 'layout' : 'curved', x = S.device === 'main' ? 34 : 26;
    if (Math.min(...e.map(k => (right ? k.px : S.W - k.px) - k.hw)) > 60) [{ id: 'wide', cap: { k: 'wide', i: back, fn: 1 } }, { id: 'flip', cap: { k: 'flip', i: right ? 'left' : 'right', fn: 1 } }]
      .forEach((a, i) => K.push({ ...a, aside: 1, c: 0, side: right ? 1 : 0, px: right ? x : S.W - x, py: e[i].py, hw: 19, hh: 20, rot: 0, la: S.finish === 'pebble' ? -Math.PI / 2 : Math.PI / 2, t: S.finish === 'pebble' ? 1.5 : 1.7 }));
  }
  ISL = null;
  if (md === 'SPLIT') {
    const l = K.filter(k => k.c === 0), r = K.filter(k => k.c === 1);
    ISL = { l: l.length ? Math.max(...l.map(k => k.px + k.hw)) + 16 : 0, r: r.length ? Math.min(...r.map(k => k.px - k.hw)) - 16 : S.W };
  }
}
function pebble(hw, hh, q = .86) {
  const r = Math.min(hw, hh) * q, k = r * .34, f = v => v.toFixed(1);
  return `M${f(-hw + r)} ${f(-hh)}H${f(hw - r)}C${f(hw - k)} ${f(-hh)} ${f(hw)} ${f(-hh + k)} ${f(hw)} ${f(-hh + r)}V${f(hh - r)}C${f(hw)} ${f(hh - k)} ${f(hw - k)} ${f(hh)} ${f(hw - r)} ${f(hh)}H${f(-hw + r)}C${f(-hw + k)} ${f(hh)} ${f(-hw)} ${f(hh - k)} ${f(-hw)} ${f(hh - r)}V${f(-hh + r)}C${f(-hw)} ${f(-hh + k)} ${f(-hw + k)} ${f(-hh)} ${f(-hw + r)} ${f(-hh)}Z`;
}
const dir16 = a => ((Math.round(a / (Math.PI / 8)) % 16) + 16) % 16;

/* ---------- drawing ---------- */
function defs() {
  let d = '';
  const lg = (id, a, b) => `<linearGradient id="${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" style="stop-color:var(${a})"/><stop offset="1" style="stop-color:var(${b})"/></linearGradient>`;
  d += lg('g-letter', '--stone1', '--stone2') + lg('g-fn', '--fn1', '--fn2') + lg('g-go', '--peach1', '--peach2') + lg('g-down', '--down1', '--down2');
  for (let i = 0; i < 16; i++) {
    const a = i * Math.PI / 8, x = Math.cos(a), y = Math.sin(a), p = v => (.5 + v).toFixed(3);
    d += `<linearGradient id="r${i}" x1="${p(-x * .5)}" y1="${p(-y * .5)}" x2="${p(x * .5)}" y2="${p(y * .5)}"><stop offset=".35" style="stop-color:var(--edge)"/><stop offset=".62" style="stop-color:var(--sheen)"/><stop offset="1" style="stop-color:var(--sheen2)"/></linearGradient>`;
    d += `<linearGradient id="p${i}" x1="${p(-x * .5)}" y1="${p(-y * .5)}" x2="${p(x * .5)}" y2="${p(y * .5)}"><stop offset=".35" style="stop-color:var(--peach-edge)"/><stop offset=".75" style="stop-color:var(--peach-lit)"/></linearGradient>`;
    d += `<radialGradient id="w${i}" cx="${p(x * .56)}" cy="${p(y * .56)}" r=".72"><stop offset="0" style="stop-color:var(--glow)"/><stop offset="1" style="stop-color:var(--glow);stop-opacity:0"/></radialGradient>`;
  }
  return d;
}
const ACTION = { send: 'Send', next: 'Next', go: 'Go', search: 'Search', done: 'Done', line: '' };
function keyInner(k) {
  const c = k.cap, i = dir16(k.la), t = k.t, far = .8;
  const lx = Math.cos(k.la), ly = Math.sin(k.la), ihw = k.hw - (Math.abs(lx) * t + (2 - Math.abs(lx)) * far) / 2, ihh = k.hh - (Math.abs(ly) * t + (2 - Math.abs(ly)) * far) / 2;
  const ox = -lx * (t - far) / 2, oy = -ly * (t - far) / 2, P = pebble(k.hw, k.hh), Q = pebble(ihw, ihh, .84);
  let face = '';
  const cap = S.shift && S.board === 'letters' && c.t && c.t.length === 1 ? c.t.toUpperCase() : c.t;
  if (c.k === 'cmd' && !/^(up|down|left|right)$/.test(c.c)) face = `<path class="icon" d="${ICON[c.i]}" transform="translate(-11 -19) scale(.92)"/><text class="lab" font-size="12" y="17">${c.name}</text>`;
  else if (c.i) face = `<path class="icon" d="${ICON[c.i]}" transform="translate(-12 -12)"/>`;
  else if (c.k === 'space') {
    let dots = ''; for (let j = 0; j < 5; j++) { const a = (-150 + j * 30) * Math.PI / 180; dots += `<circle cx="${(Math.cos(a) * 17).toFixed(1)}" cy="${(Math.sin(a) * 9 + 5).toFixed(1)}" r="${j === 2 ? 2.3 : 1.7}"/>`; }
    face = `<g class="arcdots">${dots}</g>`;
  } else if (c.k === 'enter') {
    const l = ACTION[S.field ? S.field.action : 'done'];
    face = l ? `<text class="lab" font-size="${l.length > 5 ? 14 : 16}" y="5.500">${l}</text>` : `<path class="icon" d="${ICON.enter}" transform="translate(-12 -12)"/>`;
  } else if (c.lab) face = `<text class="lab" font-size="15.500" y="5.500">${esc(c.t)}</text>`;
  else {
    const fs = c.big ? 27 : c.small ? 18 : 23;
    face = `<text class="cap" font-size="${fs}" y="${(fs * .35).toFixed(1)}">${esc(cap === ' ' ? '␣' : cap)}</text>`;
    if (c.h && S.opt.hints && !(S.opt.numrow && /^r0/.test(k.id))) face += `<text class="hint" font-size="11" x="${(k.hw - 9.5).toFixed(1)}" y="${(-k.hh + 14).toFixed(1)}">${esc(c.h)}</text>`;
  }
  return `<path class="shadow" d="${P}" style="transform:translate(${(-lx * 1.6).toFixed(1)}px,${(-ly * 1.2 + 1.8).toFixed(1)}px)"/><path class="rim" d="${P}" fill="url(#${c.go ? 'p' : 'r'}${i})"/><g class="stone" style="transform:translate(${ox.toFixed(2)}px,${oy.toFixed(2)}px);--sx:${(1 - 2.6 / ihw).toFixed(3)};--sy:${(1 - 2.6 / ihh).toFixed(3)}"><path class="body" d="${Q}"/><path class="glow" d="${Q}" fill="url(#w${i})"/></g>${face}`;
}
const NAMES = { flip: 'Move the keys to the other thumb', wide: 'Back to both thumbs', delete: 'Delete', shift: 'Shift', space: 'Space', enter: 'Enter', emoji: 'Emoji', sym: 'Numbers and symbols', sym2: 'More symbols', abc: 'Letters' };
function keyClass(k) {
  const c = k.cap; let s = 'key' + (c.fn ? ' fn' : '') + (c.go ? ' go' : '') + (c.k === 'space' ? ' space' : '') + (c.k === 'delete' ? ' delete' : '');
  if (c.k === 'shift') s += S.shift === 1 ? ' half' : S.shift === 2 ? ' full' : '';
  if (c.c === 'select' && S.selecting) s += ' lock';
  if (S.part && partOf(k) === S.part) s += ' hot';
  return s;
}
let KB, SVG, TOPS, GK, GO;
function mountKeyboard(root) {
  KB = root; KB.innerHTML = `<svg class="keys"><defs>${defs()}</defs><g class="plates"></g><g class="gk"></g></svg><div class="lines"></div><div class="panels"></div><svg class="keys top"><g class="over"></g></svg>`;
  SVG = $('svg.keys', KB); TOPS = $('svg.top', KB); GK = $('.gk', KB); GO = $('.over', KB);
}
let shownBoard = '';
function draw(animate = true) {
  solve();
  const have = new Map($$('.key', GK).map(e => [e.dataset.k, e])), tag = S.device + S.mode[S.device] + S.board;
  for (const v of [SVG, TOPS]) { v.setAttribute('viewBox', `0 0 ${S.W} ${KH}`); v.style.height = KH + 'px'; } KB.classList.toggle('map', !!S.map); KB.classList.toggle('focus', !!(S.map && ['words', 'voice', 'privacy', 'moves'].includes(S.part))); KB.classList.toggle('paneled', !!S.panel); KB.style.height = KH + 'px';
  $('.plates', KB).innerHTML = ISL ? island(0, ISL.l) + island(S.W, ISL.r) : `<rect class="plate" x="-2" y="0" width="${S.W + 4}" height="${KH + 4}"/>`;
  for (const k of K) {
    let e = have.get(k.id); const fresh = !e;
    if (fresh) { e = document.createElementNS(NS, 'g'); e.dataset.k = k.id; GK.append(e); }
    have.delete(k.id);
    if (fresh || !animate) e.classList.add('enter-now');
    const down = e.classList.contains('down');
    e.setAttribute('class', keyClass(k) + (fresh || !animate ? ' enter-now' : '') + (down ? ' down' : ''));
    e.style.transform = `translate(${k.px.toFixed(1)}px,${k.py.toFixed(1)}px) rotate(${(-k.rot).toFixed(2)}deg)`;
    e.innerHTML = keyInner(k);
    e.setAttribute('role', 'button'); e.setAttribute('aria-label', k.cap.name || NAMES[k.cap.k] || k.cap.t);
    k.el = e;
  }
  have.forEach(e => e.remove());
  shownBoard = tag;
  requestAnimationFrame(() => requestAnimationFrame(() => $$('.enter-now', GK).forEach(e => e.classList.remove('enter-now'))));
  drawLine(); drawPanel(); fitPage();
}
function island(x0, x) {
  const d = x0 ? -1 : 1, H = KH + 4, e = x0 ? S.W + 2 : -2;
  return `<path class="plate" d="M${e} 0H${x - d * 46}C${x - d * 8} 0 ${x + d * 14} ${H * .16} ${x + d * 16} ${H * .44}C${x + d * 18} ${H * .74} ${x - d * 26} ${H * .92} ${x - d * 78} ${H}H${e}Z"/>`;
}
/** Only the legends change (shift, enter label): no layout, no re-solve. */
function relabel() { for (const k of K) { if (!k.el) continue; k.el.innerHTML = keyInner(k); k.el.setAttribute('class', keyClass(k) + (k.el.classList.contains('down') ? ' down' : '')); } }

/* ---------- word line ---------- */
const TOOLS = { voice: ['mic', 'Voice'], clip: ['clip', 'Clipboard'], emoji: ['emoji', 'Emoji'], edit: ['edit', 'Edit'], layout: ['layout', 'Layout'], settings: ['sliders', 'Settings'], hide: ['hide', 'Hide'] };
function drawLine() {
  const host = $('.lines', KB), top = KH - NAV - TOP - 8 - LINE;
  const seg = (l, w, html, cls = '') => `<div class="line ${cls}" style="left:${l}px;width:${w}px;top:${top}px">${html}</div>`;
  const moon = `<button class="tool moon ${S.tools ? 'on' : ''} ${S.part === 'privacy' ? 'hot' : ''}" data-a="tools" aria-label="${S.tools ? 'Back to words' : 'Show tools'}">${ic(S.tools ? 'close' : 'moon')}</button>`;
  const mic = `<button class="tool mic ${S.part === 'voice' ? 'hot' : ''}" data-a="voice" aria-label="Voice">${ic('mic')}</button>`;
  const words = lineWords(), hot = S.part === 'words' ? 'hot' : '';
  const special = lineSpecial();
  if (ISL) {
    const lw = ISL.l - 14, rx = ISL.r + 8, rw = S.W - rx - 6;
    if (S.live) host.innerHTML = seg(6, lw, special[0]) + seg(rx, rw, special[1]);
    else if (special) host.innerHTML = seg(6, lw, moon + (special[2] || '<div class="words"></div>')) + seg(rx, rw, `<div class="chips">${special[0]}</div>` + mic);
    else if (S.tools) host.innerHTML = seg(6, lw, moon + toolRow(['clip', 'emoji', 'edit'])) + seg(rx, rw, toolRow(['layout', 'settings', 'hide']) + mic);
    else host.innerHTML = seg(6, lw, moon + `<div class="words ${hot}">${words.slice(0, 1).join('') + (words[3] || '')}</div>`) + seg(rx, rw, `<div class="words ${hot}">${words.slice(1, 3).join('')}</div>` + mic);
  } else {
    let mid;
    if (S.live) mid = null; else if (special) mid = `<div class="chips">${special[0]}${special[2] && !special[3] ? special[2] : ''}</div>`;
    else if (S.tools) mid = toolRow(['clip', 'emoji', 'edit', 'layout', 'settings', 'hide']); else mid = `<div class="words ${hot}">${words.join('')}</div>`;
    host.innerHTML = seg(6, S.W - 12, S.live ? special[0] + special[1] : moon + mid + mic);
  }
  if (S.live) tideStart();
}
const toolRow = a => `<div class="words" style="justify-content:space-evenly">${a.map(t => `<button class="tool" data-a="${t}" aria-label="${TOOLS[t][1]}">${ic(TOOLS[t][0])}</button>`).join('')}</div>`;
function lineSpecial() {
  if (S.live) return [`<button class="tool" data-a="cancel" aria-label="Cancel">${ic('close')}</button><div class="tide"><canvas></canvas><span>Listening</span></div>`, `<button class="done" data-a="stop">Done</button>`];
  if (S.note) return [`<div class="note ${S.note.c || ''}">${esc(S.note.t)}</div>`];
  const f = S.field;
  if (S.part || S.map) return null;
  if (f && f.fill && !f.text) return [`<button class="chip" data-a="fill">${ic('key')}<span>${f.kind === 'password' ? 'Password for sample account' : 'alex@example.com'}</span></button>`, null, null, 1];
  if (S.fresh && f && !f.text && f.kind === 'text') return [`<button class="chip" data-a="pasteFresh">${ic('paste')}<span>${esc(S.fresh)}</span></button>`, null, null, 1];
  return null;
}
function lineWords() {
  const g = S.sugg || [];
  return g.map((w, i) => `<button class="word ${i === 1 && !w.e ? 'best' : ''} ${i === 1 && w.will ? 'will' : ''} ${w.e ? 'emo' : ''}" data-w="${i}">${esc(w.t)}</button>`);
}

/* ---------- parts of the keyboard, as doors into the app ---------- */
function partOf(k) { const c = k.cap.k; return c === 'space' || c === 'delete' ? 'moves' : c === 'emoji' ? 'words' : c === 'sym' || c === 'flip' || c === 'wide' ? 'fit' : 'keys'; }
