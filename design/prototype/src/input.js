/* Typing and touch: what a finger does, and what that does to the text. */
let undoFix = null, spaceAt = 0;
const before = f => f.text.slice(0, f.caret), after = f => f.text.slice(f.caret);
const hist = f => { (f.undo ||= []).push([f.text, f.caret]); if (f.undo.length > 80) f.undo.shift(); f.redo = []; };
function put(f, t, keep) { if (f.sel != null) dropSel(f); if (!keep) hist(f); f.text = before(f) + t + after(f); f.caret += t.length; S.fresh = null; changed(); }
function cut(f, nChars) { f.text = f.text.slice(0, Math.max(0, f.caret - nChars)) + after(f); f.caret = Math.max(0, f.caret - nChars); }
function dropSel(f) { const [a, b] = [Math.min(f.sel, f.caret), Math.max(f.sel, f.caret)]; f.text = f.text.slice(0, a) + f.text.slice(b); f.caret = a; f.sel = null; S.selecting = false; }
function autoShift() {
  const f = S.field; if (!f || S.shift === 2) return; const b = before(f);
  const want = S.opt.caps && f.kind === 'text' && (!b || /[.!?]\s+$|\n$/.test(b)) ? 1 : 0;
  if (want !== S.shift) { S.shift = want; relabel(); }
}
function changed() {
  const f = S.field; if (!f) return;
  autoShift(); S.sugg = f.sel != null ? [] : suggest(before(f)); renderField(f); drawLine(); f.on && f.on();
}
function type(c) {
  const f = S.field; if (!f) return; undoFix = null;
  if (S.shift && S.board === 'letters') c = c.toUpperCase();
  if (/^[.,!?;:)]$/.test(c) && /\S $/.test(before(f)) && f.auto) { hist(f); cut(f, 1); f.text = before(f) + c + ' ' + after(f); f.caret += 2; f.auto = false; changed(); return; }
  if (/^[.,!?;:)]$/.test(c)) commitFix(f);
  f.auto = false; put(f, c, c.length === 1 && /\w/.test(c) && /\w$/.test(before(f)));
  if (S.shift === 1 && S.board === 'letters') { S.shift = 0; relabel(); }
}
/** What space (or punctuation) does to the word before it. */
function commitFix(f) {
  const m = before(f).match(/[A-Za-z']+$/); if (!m || f.kind !== 'text') return false;
  const g = S.sugg || [], b = g[1]; if (!b || !b.will || b.t === m[0]) return false;
  hist(f); cut(f, m[0].length); f.text = before(f) + b.t + after(f); f.caret += b.t.length;
  undoFix = { raw: m[0], now: b.t }; f.flash = [f.caret - b.t.length, f.caret]; setTimeout(() => { f.flash = null; }, 1100); return true;
}
function space() {
  const f = S.field; if (!f) return; const now = performance.now();
  if (S.opt.dspace && f.kind === 'text' && / $/.test(before(f)) && /\w $/.test(before(f)) && now - spaceAt < 420) { hist(f); cut(f, 1); f.text = before(f) + '. ' + after(f); f.caret += 2; spaceAt = 0; changed(); return; }
  const fixed = commitFix(f); f.auto = false; put(f, ' ', true); if (!fixed) undoFix = null; spaceAt = now;
}
function del() {
  const f = S.field; if (!f) return; if (f.sel != null) { hist(f); dropSel(f); changed(); return; }
  if (undoFix && before(f).endsWith(undoFix.now + ' ')) { hist(f); cut(f, undoFix.now.length + 1); f.text = before(f) + undoFix.raw + after(f); f.caret += undoFix.raw.length; (S.learned ||= new Set()).add(undoFix.raw.toLowerCase()); DICT.set(undoFix.raw.toLowerCase(), 400); undoFix = null; changed(); return; }
  if (!f.caret) return; const cp = [...before(f)].pop().length; f.undo?.length || hist(f); cut(f, cp); undoFix = null; changed();
}
function enter() {
  const f = S.field; if (!f) return; if (f.kind === 'text') commitFix(f);
  if (f.enter) f.enter(f); changed();
}
function pick(i) {
  const f = S.field, w = (S.sugg || [])[i]; if (!w || !w.t || !f) return; const m = before(f).match(/[A-Za-z']+$/);
  hist(f); if (m && !w.e) cut(f, m[0].length); const t = (w.raw ?? w.t); if (w.raw) DICT.set(w.raw.toLowerCase(), 400);
  f.text = before(f) + t + ' ' + after(f); f.caret += t.length + 1; f.auto = true; undoFix = null; changed();
}
function wordStarts(f) { const b = before(f), out = []; const re = /\S+\s*/g; let m; while ((m = re.exec(b))) out.push(m.index); return out; }
function command(c) {
  const f = S.field; if (!f) return; const L = f.text.length, move = p => { if (S.selecting) { f.sel ??= f.caret; } else f.sel = null; f.caret = clamp(p, 0, L); };
  const row = d => { const cpl = Math.max(12, Math.floor((f.el.clientWidth - 32) / 8.4)); move(f.caret + d * cpl); };
  const sel = () => f.sel == null ? '' : f.text.slice(Math.min(f.sel, f.caret), Math.max(f.sel, f.caret));
  switch (c) {
    case 'left': move(f.caret - 1); break; case 'right': move(f.caret + 1); break; case 'up': row(-1); break; case 'down': row(1); break;
    case 'home': move(f.text.lastIndexOf('\n', f.caret - 1) + 1); break; case 'end': { const e = f.text.indexOf('\n', f.caret); move(e < 0 ? L : e); break; }
    case 'select': S.selecting = !S.selecting; if (!S.selecting) f.sel = null; else f.sel = f.caret; relabel(); break;
    case 'all': f.sel = 0; f.caret = L; S.selecting = true; relabel(); break;
    case 'copy': case 'cut': { const t = sel(); if (t) { S.clips.unshift({ t, ago: 'Just now' }); note(c === 'copy' ? 'Copied' : 'Cut'); if (c === 'cut') { hist(f); dropSel(f); relabel(); } } else note('Select something first'); break; }
    case 'paste': put(f, S.clips.find(x => !x.secret)?.t || ''); return;
    case 'del2': { const w = wordStarts(f).pop(); if (w != null) { hist(f); cut(f, f.caret - w); } break; }
    case 'undo': { const u = f.undo?.pop(); if (u) { (f.redo ||= []).push([f.text, f.caret]); [f.text, f.caret] = u; } else note('Nothing to undo'); break; }
    case 'redo': { const u = f.redo?.pop(); if (u) { f.undo.push([f.text, f.caret]); [f.text, f.caret] = u; } else note('Nothing to redo'); break; }
  }
  changed();
}
let noteT; function note(t, c, ms = 1200) { S.note = { t, c }; drawLine(); clearTimeout(noteT); noteT = setTimeout(() => { S.note = null; drawLine(); }, ms); }

/* ---------- keys ---------- */
function setBoard(b) { S.board = b; S.panel = null; if (b !== 'edit') { S.selecting = false; if (S.field && S.field.sel != null) { S.field.sel = null; renderField(S.field); } } draw(false); neighbours(); }
function setMode(m) { S.mode[S.device] = m; if (m === 'SPLIT' || m === 'FULL') S.wide[S.device] = m; S.panel = null; draw(true); neighbours(); if (S.field) changed(); syncBench(); }
const home = () => S.field && PADS[S.field.kind] ? S.field.kind : 'letters';
function act(k) {
  const c = k.cap;
  switch (c.k) {
    case 'char': if (c.t) type(c.t); if (S.board === 'sym' && c.t === "'") setBoard('letters'); break;
    case 'space': space(); if (S.board === 'sym' || S.board === 'sym2') setBoard('letters'); break;
    case 'delete': del(); break; case 'enter': enter(); break;
    case 'sym': setBoard('sym'); break; case 'sym2': setBoard('sym2'); break; case 'abc': setBoard(S.board === home() ? 'letters' : home()); break;
    case 'emoji': openPanel('emoji'); break; case 'cmd': command(c.c); break;
    case 'flip': setMode(S.mode[S.device] === 'ONE_RIGHT' ? 'ONE_LEFT' : 'ONE_RIGHT'); break; case 'wide': setMode(S.wide[S.device]); break;
    case 'shift': { const t = performance.now(); S.shift = S.shift === 2 ? 0 : t - (S.shiftAt || 0) < 350 ? 2 : S.shift ? 0 : 1; S.shiftAt = t; relabel(); break; }
  }
}
function tool(a) {
  S.tools = false;
  switch (a) {
    case 'voice': voiceStart(); break; case 'stop': voiceStop(true); break; case 'cancel': voiceStop(false); break;
    case 'clip': openPanel('clip'); break; case 'emoji': openPanel('emoji'); break; case 'edit': setBoard('edit'); break;
    case 'layout': openPanel('layout'); break; case 'settings': show('app'); break; case 'hide': note('Swipe up on the text to bring it back'); break;
    case 'tools': S.tools = !(S.wasTools); drawLine(); break;
    case 'fill': fillLogin(); break; case 'pasteFresh': put(S.field, S.fresh); break;
  }
}
function openPanel(p) { S.panel = p; if (PADS[S.board]) S.board = 'letters'; draw(false); }

/* ---------- the arc ---------- */
let ARC = null;
function arcOpen(x, y, held) {
  const tilt = clamp((S.W / 2 - x) / (S.W / 2), -1, 1) * (x < 150 || x > S.W - 150 ? 30 : 12);
  ARC = { x, y, tilt, on: -1, held }; KB.classList.add('arcing');
  const P = (a, r) => [x + Math.cos(a) * r, y + Math.sin(a) * r], rad = d => d * Math.PI / 180;
  const cells = S.opt.arc.map((t, i) => { const a = rad(-90 + tilt + (i - 2) * 33), [cx, cy] = P(a, 92); return `<g class="cell" data-i="${i}" style="--bx:${(x - cx).toFixed(0)}px;--by:${(y - cy).toFixed(0)}px;animation-delay:${Math.abs(i - 2) * 14}ms"><g transform="translate(${cx.toFixed(1)} ${cy.toFixed(1)})"><circle r="25"/><path d="${ICON[TOOLS[t][0]]}" transform="translate(-12 -12)"/></g></g>`; }).join('');
  // the band is a crescent: full at the top, closing to points at both ends
  const o = 124, up = rad(-90 + tilt), p0 = P(rad(-90 + tilt - 106), o), p1 = P(rad(-90 + tilt + 106), o), c2 = [x - Math.cos(up) * 60, y - Math.sin(up) * 60], r2 = Math.hypot(p0[0] - c2[0], p0[1] - c2[1]);
  GO.innerHTML = `<g class="arc"><path class="band" d="M${p0}A${o} ${o} 0 1 1 ${p1}A${r2} ${r2} 0 0 0 ${p0}Z"/>${cells}<g class="tag"></g></g>`;
}
function arcMove(x, y) {
  const dx = x - ARC.x, dy = y - ARC.y, r = Math.hypot(dx, dy); let on = -1;
  if (r > 32) { const a = Math.atan2(dy, dx) * 180 / Math.PI + 90 - ARC.tilt, q = ((a + 540) % 360) - 180; if (Math.abs(q) < 100) on = clamp(Math.round(q / 33) + 2, 0, 4); }
  if (on === ARC.on) return; ARC.on = on; if (on >= 0) buzz();
  $$('.cell', GO).forEach((e, i) => e.classList.toggle('on', i === on));
  const t = on >= 0 ? TOOLS[S.opt.arc[on]][1] : ''; const w = t.length * 9 + 28, ty = ARC.y - 146;
  $('.tag', GO).innerHTML = t ? `<rect class="plaque" x="${clamp(ARC.x - w / 2, 6, S.W - w - 6)}" y="${ty - 21}" width="${w}" height="32" rx="12"/><text class="name" x="${clamp(ARC.x, w / 2 + 6, S.W - w / 2 - 6)}" y="${ty + 1}">${t}</text>` : '';
}
function arcClose(go) { const on = ARC.on; ARC = null; GO.innerHTML = ''; KB.classList.remove('arcing'); if (go && on >= 0) tool(S.opt.arc[on]); return on; }

/* ---------- fingers ---------- */
const F = new Map(); const buzz = () => { if (S.opt.buzz && navigator.vibrate) try { navigator.vibrate(6); } catch { } };
function hit(x, y) {
  let b = null, bd = 1e9;
  for (const k of K) { const a = k.rot * Math.PI / 180, dx = x - k.px, dy = y - k.py, u = dx * Math.cos(a) - dy * Math.sin(a), v = dx * Math.sin(a) + dy * Math.cos(a), d = Math.max(Math.abs(u) - k.hw, Math.abs(v) - k.hh); if (k.aside && d > 0) continue; if (d < bd) { bd = d; b = k; } }
  return bd < 26 ? b : null;
}
const press = (k, on) => k && k.el && k.el.classList.toggle('down', on);
function bubble(k) {
  if (!S.opt.popup || !k.cap.t || k.cap.k !== 'char') { return; }
  const t = S.shift && S.board === 'letters' ? k.cap.t.toUpperCase() : k.cap.t, w = 27, y = k.py - k.hh - 40, x = clamp(k.px, w + 4, S.W - w - 4);
  GO.innerHTML = `<g class="pop"><path class="box" transform="translate(${x} ${y})" d="${pebble(w, 30)}"/><text x="${x}" y="${y + 10}">${esc(t)}</text></g>`;
}
function alts(p) {
  const k = p.k, a = k.cap.a, up = S.shift && S.board === 'letters'; if (!a || !a.length) return false; const cw = 42, w = a.length * cw + 12, x = clamp(k.px - cw / 2 - 6, 4, S.W - w - 4), y = k.py - k.hh - 42;
  p.alt = { a, x: x + 6, cw, i: clamp(Math.floor((p.x - x - 6) / cw), 0, a.length - 1), y, w, x0: x };
  p.alt.draw = () => { GO.innerHTML = `<g class="pop"><rect class="box" x="${x}" y="${y - 29}" width="${w}" height="58" rx="20"/><path class="sel" transform="translate(${x + 6 + cw * (p.alt.i + .5)} ${y})" d="${pebble(cw / 2 - 1, 24)}"/>${a.map((c, i) => `<text class="${i === p.alt.i ? 'on' : ''}" x="${x + 6 + cw * (i + .5)}" y="${y + (c.length > 1 ? 6 : 10)}" style="font-size:${c.length > 1 ? 17 : 26}px">${esc(up ? c.toUpperCase() : c)}</text>`).join('')}</g>`; };
  p.alt.draw(); p.mode = 'alts'; buzz(); return true;
}
function down(id, x, y) {
  const k = hit(x, y); if (!k) return;
  if (S.map) { openPart(partOf(k)); return; }
  const p = { id, k, x, y, x0: x, y0: y, mode: 'tap', t: performance.now(), path: [[x, y]] }; F.set(id, p); press(k, true); buzz();
  if (k.cap.k === 'char') { bubble(k); p.timer = setTimeout(() => alts(p), 330); }
  if (k.cap.k === 'space') p.timer = setTimeout(() => { p.mode = 'arc'; press(k, false); arcOpen(p.x0, p.y0, true); }, S.opt.hold);
  if (k.cap.k === 'delete') { let n = 0; const rep = () => { p.mode = 'repeat'; if (++n > 18) { const f = S.field, w = f && wordStarts(f).pop(); if (w != null) { hist(f); cut(f, f.caret - w); changed(); } } else del(); p.timer = setTimeout(rep, n > 18 ? 170 : n > 8 ? 42 : 68); }; p.timer = setTimeout(rep, 400); }
}
function move(id, x, y) {
  const p = F.get(id); if (!p) return; p.x = x; p.y = y; const dx = x - p.x0, dy = y - p.y0, c = p.k.cap.k, f = S.field;
  if (p.mode === 'arc') { arcMove(x, y); return; }
  if (p.mode === 'alts') { const i = clamp(Math.floor((x - p.alt.x) / p.alt.cw), 0, p.alt.a.length - 1); if (i !== p.alt.i) { p.alt.i = i; p.alt.draw(); buzz(); } return; }
  if (p.mode === 'tap') {
    if (c === 'space') {
      if (dy < -20 && Math.abs(dy) > Math.abs(dx) * .9) { clearTimeout(p.timer); p.mode = 'arc'; press(p.k, false); arcOpen(p.x0, p.y0); arcMove(x, y); return; }
      if (S.opt.cursor && Math.abs(dx) > 14 && f) { clearTimeout(p.timer); p.mode = 'cursor'; p.cx = x; p.cy = y; KB.classList.add('trackpad'); f.el.classList.add('moving'); S.note = { t: 'Moving the cursor', c: 'live' }; drawLine(); }
    } else if (c === 'delete' && S.opt.slideDelete && dx < -16 && f) { clearTimeout(p.timer); p.mode = 'delete'; p.n = 0; KB.classList.add('deleting'); }
    else if (c === 'char' && S.opt.glide && S.board === 'letters' && f && f.kind === 'text' && Math.hypot(dx, dy) > lay().px * MM * .62 && /[a-z]/.test(p.k.cap.t)) { clearTimeout(p.timer); GO.innerHTML = ''; press(p.k, false); p.mode = 'glide'; }
    else if (c !== 'char' && Math.hypot(dx, dy) > 40) { /* slid off: nothing */ }
  }
  if (p.mode === 'cursor') {
    const st = 9; while (Math.abs(x - p.cx) >= st) { const d = Math.sign(x - p.cx); f.caret = clamp(f.caret + d, 0, f.text.length); p.cx += d * st; buzz(); }
    while (Math.abs(y - p.cy) >= 24) { const d = Math.sign(y - p.cy); p.cy += d * 24; const cpl = Math.max(12, Math.floor((f.el.clientWidth - 32) / 8.4)); f.caret = clamp(f.caret + d * cpl, 0, f.text.length); }
    renderField(f);
  }
  if (p.mode === 'delete') { const ws = wordStarts(f), n = clamp(Math.floor((-dx - 6) / 24), 0, ws.length); if (n !== p.n) { p.n = n; f.kill = n ? ws[ws.length - n] : null; renderField(f); buzz(); S.note = { t: n ? `Let go to delete ${n} ${n === 1 ? 'word' : 'words'}` : 'Slide left to pick words', c: n ? 'bad' : '' }; drawLine(); } }
  if (p.mode === 'glide') { const l = p.path[p.path.length - 1]; if (Math.hypot(x - l[0], y - l[1]) > 3) { p.path.push([x, y]); trail(p.path); } }
}
function trail(path) {
  const t = path.slice(-34), L = [], R = [], m = t.length; if (m < 3) return;
  t.forEach((q, i) => { const a = t[Math.max(0, i - 1)], b = t[Math.min(m - 1, i + 1)], l = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1, w = 5.5 * Math.pow(i / m, .7); L.push([q[0] - (b[1] - a[1]) / l * w, q[1] + (b[0] - a[0]) / l * w]); R.unshift([q[0] + (b[1] - a[1]) / l * w, q[1] - (b[0] - a[0]) / l * w]); });
  const e = t[m - 1]; GO.innerHTML = `<g class="trail"><path d="M${L.concat(R).map(q => q.map(v => v.toFixed(1))).join('L')}Z"/><circle cx="${e[0]}" cy="${e[1]}" r="6"/></g>`;
}
function up(id, cancel) {
  const p = F.get(id); if (!p) return; F.delete(id); clearTimeout(p.timer); press(p.k, false); const f = S.field;
  if (p.mode === 'arc') { const on = arcClose(!cancel); if (on < 0 && !cancel) space(); return; }
  if (p.mode === 'cursor') { KB.classList.remove('trackpad'); f.el.classList.remove('moving'); S.note = null; undoFix = null; changed(); return; }
  if (p.mode === 'delete') { KB.classList.remove('deleting'); const k = f.kill; f.kill = null; S.note = null; if (k != null && !cancel) { hist(f); cut(f, f.caret - k); } undoFix = null; changed(); return; }
  if (p.mode === 'glide') { GO.innerHTML = ''; if (cancel) return; const w = swipe(p.path); if (w.length) { const b = before(f), g = PROPER[w[0]] || (S.shift ? w[0][0].toUpperCase() + w[0].slice(1) : w[0]); hist(f); const t = (b && !/\s$/.test(b) ? ' ' : '') + g + ' '; f.text = b + t + after(f); f.caret += t.length; f.auto = true; if (S.shift === 1) S.shift = 0; relabel(); changed(); } else note('No word there. Try again slower'); return; }
  GO.innerHTML = '';
  if (cancel) return;
  if (p.mode === 'alts') { const c = p.alt.a[p.alt.i]; const u = S.shift && S.board === 'letters' ? c.toUpperCase() : c; put(f, u); if (S.shift === 1) { S.shift = 0; relabel(); } return; }
  if (p.mode === 'tap') act(p.k);
}
let zoom = 1;
function bindTouch() {
  const at = e => { const r = SVG.getBoundingClientRect(); return [(e.clientX - r.left) * S.W / r.width, (e.clientY - r.top) * KH / r.height]; };
  KB.addEventListener('pointerdown', e => {
    if (DEMO.on) DEMO.stop();
    const w = e.target.closest('[data-w]'), a = e.target.closest('[data-a]');
    if (w && !S.map) { w.classList.add('press'); e.preventDefault(); const i = +w.dataset.w; const u = () => { w.classList.remove('press'); pick(i); }; window.addEventListener('pointerup', u, { once: true }); return; }
    if (w && S.map) { openPart('words'); return; }
    if (a) { e.preventDefault(); if (S.map) { openPart(a.dataset.a === 'voice' ? 'voice' : 'privacy'); return; } S.wasTools = S.tools; tool(a.dataset.a); return; }
    if (e.target.closest('.panel')) return;
    const [x, y] = at(e); if (S.map && y < KH - NAV - TOP - 4) { openPart('words'); return; } if (S.map && !hit(x, y)) { openPart('fit'); return; }
    KB.setPointerCapture(e.pointerId); down(e.pointerId, x, y);
  });
  KB.addEventListener('pointermove', e => { if (F.has(e.pointerId)) move(e.pointerId, ...at(e)); });
  KB.addEventListener('pointerup', e => up(e.pointerId)); KB.addEventListener('pointercancel', e => up(e.pointerId, true));
  KB.addEventListener('contextmenu', e => e.preventDefault());
}

/* ---------- voice ---------- */
const SPEECH = ["running", "ten", "minutes", "late,", "um,", "could", "you", "order", "me", "a", "lemonade"];
let vT, tideRAF, tideL = 0;
function voiceStart() { if (S.live) return; S.live = 1; S.panel = null; const f = S.field; draw(false); let i = 0; if (f) f.hear = ''; clearInterval(vT); vT = setInterval(() => { tideL = 1; if (f && i < SPEECH.length) { f.hear += (i ? ' ' : '') + SPEECH[i++]; renderField(f); } else if (i++ > SPEECH.length + 3) voiceStop(true); }, 300); }
function voiceStop(keep) {
  if (!S.live) return; clearInterval(vT); cancelAnimationFrame(tideRAF); S.live = 0; const f = S.field, h = f && f.hear; if (f) f.hear = null;
  if (keep && h) { let t = S.opt.clean ? h.replace(/ um,/g, '') : h; t = t[0].toUpperCase() + t.slice(1); if (S.opt.clean) t = t.replace('late,', 'late.').replace('. could', '. Could') + (/lemonade/.test(t) ? '?' : ''); const b = before(f); put(f, (b && !/\s$/.test(b) ? ' ' : '') + t + ' '); note(S.opt.clean ? 'Tidied: took out “um”, added punctuation' : 'Written as you said it', '', 1700); } else { if (f) renderField(f); drawLine(); }
}
function tideStart() {
  const c = $('.tide canvas', KB); if (!c) return; const g = c.getContext('2d'), w = c.width = c.clientWidth * 2, h = c.height = c.clientHeight * 2, cs = getComputedStyle(document.documentElement); cancelAnimationFrame(tideRAF);
  const col = getComputedStyle(KB).getPropertyValue('--sheen').trim() || '#8DB0FF'; let lv = .2;
  const step = t => { tideL *= .95; lv += (.16 + tideL * .62 - lv) * .12; g.clearRect(0, 0, w, h); for (let l = 0; l < 3; l++) { g.globalAlpha = [.28, .42, .75][l]; g.fillStyle = col; g.beginPath(); g.moveTo(0, h); for (let x = 0; x <= w; x += 8) { const e = Math.sin(Math.PI * x / w); g.lineTo(x, h * (.86 - lv * .5 * e) + Math.sin(x / (70 + l * 26) + t / (420 - l * 90) + l * 2) * h * .13 * (lv + .25) * (1 + l * .15)); } g.lineTo(w, h); g.fill(); } tideRAF = requestAnimationFrame(step); };
  tideRAF = requestAnimationFrame(step);
}
