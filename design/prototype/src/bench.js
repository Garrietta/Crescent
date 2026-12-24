/* The workbench: device frame, demonstrations, states, logos. */
function setTheme(t) { S.theme = t; document.documentElement.dataset.look = t; document.body.classList.toggle('dark', t !== 'day'); draw(true); syncBench(); }
function setFinish(f) { S.finish = f; document.documentElement.dataset.finish = f; draw(true); syncBench(); }
function setDevice(d) { S.device = d; sizeDevice(); const dev = $('.device'); dev.classList.toggle('main', d === 'main'); if (S.panel === 'layout') S.panel = null; draw(false); neighbours(); if (S.field) changed(); syncBench(); }
function sizeDevice() {
  const d = $('.device'), st = $('.stage'), small = innerWidth <= 1080, W = S.device === 'main' ? 911 : 475, H = S.device === 'main' ? 687 : 751;
  if (small) { const z = Math.min(1.25, innerWidth / W); S.W = W; S.H = Math.round(clamp(innerHeight / z, S.device === 'main' ? 600 : 640, S.device === 'main' ? 760 : 900)); d.style.transform = `scale(${z})`; d.style.transformOrigin = '0 0'; st.style.height = S.H * z + 'px'; d.style.width = W + 'px'; zoom = z; }
  else { S.W = W; S.H = H; const pad = S.device === 'main' ? 24 : 22, z = Math.min(1.12, (st.clientWidth - 48) / (W + pad), (innerHeight - 48) / (H + pad)); d.style.transform = `scale(${z})`; d.style.transformOrigin = 'center'; d.style.width = W + pad + 'px'; st.style.height = ''; zoom = z; }
  const s = $('.screen'); s.style.width = W + 'px'; s.style.height = S.H + 'px';
}
function syncBench() { $$('[data-set]').forEach(b => { const [k, v] = b.dataset.set.split(':'); b.setAttribute('aria-pressed', ({ theme: S.theme, finish: S.finish, device: S.device, mode: S.mode[S.device] })[k] === v); if (k === 'mode') b.hidden = v === 'SPLIT' && S.device === 'cover'; }); }

/* A ghost thumb that uses the same touch code as your finger. */
const DEMO = { on: null, stop() { this.on = null; $('.thumb').classList.remove('show'); for (const id of [...F.keys()]) up(id, true); $$('.tries button.on').forEach(b => b.classList.remove('on')); } };
const wait = ms => new Promise(r => setTimeout(r, ms));
async function ghost(run, btn) {
  if (DEMO.on) { DEMO.stop(); await wait(60); } const tok = DEMO.on = {}; btn && btn.classList.add('on'); const th = $('.thumb'), alive = () => { if (DEMO.on !== tok) throw 0; };
  const top = () => S.H - KH, at = (x, y) => { th.style.left = x + 'px'; th.style.top = top() + y + 'px'; };
  const G = {
    key: t => K.find(k => t === ' ' ? k.cap.k === 'space' && (!isSplit() || k.c === 1) : k.cap.t === t || k.cap.k === t),
    async to(x, y) { alive(); at(x, y); th.classList.add('show'); await wait(120); },
    down(x, y) { alive(); at(x, y); th.classList.add('show'); down('g', x, y); this.p = [x, y]; },
    async slide(x, y, ms = 420) { const [a, b] = this.p, n = Math.max(6, Math.round(ms / 16)); for (let i = 1; i <= n; i++) { alive(); const e = i / n, s = e < .5 ? 2 * e * e : 1 - 2 * (1 - e) * (1 - e), X = a + (x - a) * s, Y = b + (y - b) * s; at(X, Y); move('g', X, Y); await wait(16); } this.p = [x, y]; },
    up() { alive(); up('g'); },
    async tap(t, ms = 70) { const k = this.key(t); if (!k) return; this.down(k.px, k.py); await wait(ms); this.up(); await wait(75); },
    async type(s) { for (const c of s) { if (/[A-Z]/.test(c) && !S.shift) await this.tap('shift'); await this.tap(c.toLowerCase()); } }, wait: async ms => { await wait(ms); alive(); },
  };
  try { await run(G); await wait(500); } catch (e) { if (e) console.error(e); } if (DEMO.on === tok) DEMO.stop();
}
const chat = async t => { if (S.screen !== 'chat') show('chat'); else if (S.board !== 'letters' || S.panel) setBoard('letters'); const f = FIELDS.chat; if (S.live) voiceStop(false); f.text = t ?? ''; f.caret = f.text.length; f.sel = null; S.field = f; changed(); await wait(260); };
const TRY = [
  ['mic', 'Flick up from space', 'Voice opens in one move. No reaching for a button.', async g => { await chat(''); const k = g.key(' '); g.down(k.px, k.py); await g.slide(k.px, k.py - 96, 170); await g.wait(120); g.up(); $('.thumb').classList.remove('show'); while (S.live) await g.wait(100); }],
  ['layout', 'Hold space for the arc', 'Five tools bloom around your thumb. Slide to one and let go.', async g => { await chat('See you at '); const k = g.key(' '); g.down(k.px, k.py); await g.wait(620); const a = d => [k.px + Math.cos(d * Math.PI / 180) * 92, k.py + Math.sin(d * Math.PI / 180) * 92]; for (const d of [-90, -57, -24, -57, -90, -123, -156]) { await g.slide(...a(d + (ARC ? ARC.tilt : 0)), 240); await g.wait(200); } g.up(); await g.wait(900); }],
  ['edit', 'Slide on space', 'The keys go quiet and the space bar steers the cursor.', async g => { await chat('Dinner on Friday at seven'); const k = g.key(' '); g.down(k.px, k.py); await g.slide(k.px - 96, k.py, 800); await g.wait(250); await g.slide(k.px - 30, k.py, 500); await g.wait(200); g.up(); }],
  ['delete', 'Slide left on delete', 'Picks whole words. Slide back if you went too far.', async g => { await chat('I can probably make it around eight or so'); const k = g.key('delete'); g.down(k.px, k.py); await g.slide(k.px - 104, k.py, 900); await g.wait(420); await g.slide(k.px - 56, k.py, 500); await g.wait(420); g.up(); }],
  ['check', 'Type with mistakes', 'Space fixes the word. Delete right after brings yours back.', async g => { await chat(''); await g.type('thnaks fir '); await g.wait(200); await g.type('tje invite '); await g.wait(700); await g.tap('delete', 90); await g.wait(600); }],
  ['send', 'Swipe a word', 'Draw through the letters without lifting.', async g => { await chat('Say '); for (const w of ['hello', 'friday']) { let p = null; for (const c of w) { const k = g.key(c); if (!p) { g.down(k.px, k.py); p = 1; } else await g.slide(k.px, k.py, 170); } g.up(); await g.wait(420); } }],
  ['more', 'Hold a letter', 'Accents and symbols, picked by sliding.', async g => { await chat('Meet at the caf'); const k = g.key('e'); g.down(k.px, k.py); await g.wait(520); await g.slide(k.px + 34, k.py - 20, 260); await g.wait(320); g.up(); await g.wait(500); }],
  ['key', 'Sign in', 'Your password manager fills the form from the word line.', async g => { show('login'); await g.wait(500); const c = $('.chip', KB), r = c.getBoundingClientRect(), s = SVG.getBoundingClientRect(); await g.to((r.left - s.left + r.width / 2) * S.W / s.width, (r.top - s.top + r.height / 2) * KH / s.height); await g.wait(300); fillLogin(); await g.wait(900); }],
];
/* ---------- logos ---------- */
const MASKS = { squircle: '', circle: '<circle cx="54" cy="54" r="36"/>', rounded: '<rect x="18" y="18" width="72" height="72" rx="12"/>' };
let mask = 'squircle', uid = 0;
const L3 = [['a', 'Sheen key', 'One key, lit from the corner where your thumb rests. The light gathers into a crescent on the near side.'], ['b', 'Thumb arc', 'Seven keys along the sweep of a thumb. Together they draw the moon, and the peach one is being pressed.'], ['c', 'Caret moon', 'A crescent that is also a C, with the text cursor standing in its opening. This one is on the app icon.']];
function iconSvg(k, size, layer) {
  const L = LOGO[k], id = 'm' + ++uid, re = s => s.replace(/(id=")([a-c]\w)(")/g, `$1$2_${id}$3`).replace(/url\(#([a-c]\w)\)/g, `url(#$1_${id})`), m = mask === 'squircle' ? `<path d="${LOGO.sq}"/>` : MASKS[mask];
  if (layer === 'safe') return `<svg width="${size}" height="${size}" viewBox="0 0 108 108" role="img" aria-label="Adaptive icon with safe zone"><defs>${re(L.d)}</defs>${re(L.bg + L.fg)}<g fill="none" stroke="#E0526A" stroke-width=".7"><circle cx="54" cy="54" r="33" stroke-dasharray="2 1.6"/><g stroke="#2F6BFF">${m}</g></g></svg>`;
  return `<svg width="${size}" height="${size}" viewBox="18 18 72 72" role="img" aria-label="App icon"><defs>${re(L.d)}<clipPath id="${id}">${m}</clipPath></defs><g clip-path="url(#${id})">${re(L.bg + L.fg)}</g></svg>`;
}
const glyph = (k, s, c = 'currentColor') => `<svg width="${s}" height="${s}" viewBox="24 24 60 60" style="color:${c}" role="img" aria-label="Glyph">${LOGO[k].gl}</svg>`;
function drawLogos() {
  $('.lrows').innerHTML = L3.map(([k, t, d]) => `<div class="lrow"><div><h3>${t}</h3><p>${d}</p></div><div class="lset"><figure>${iconSvg(k, 132)}<figcaption>Icon</figcaption></figure><figure>${glyph(k, 104)}<figcaption>One colour</figcaption></figure><figure>${iconSvg(k, 150, 'safe')}<figcaption>Dashed: safe zone. Blue: mask</figcaption></figure><figure><div class="sizes">${iconSvg(k, 56)}${iconSvg(k, 36)}${iconSvg(k, 24)}${glyph(k, 24)}${glyph(k, 16)}</div><figcaption>Small sizes</figcaption></figure></div></div>`).join('');
}

/* ---------- start ---------- */
function start() {
  document.documentElement.dataset.look = S.theme; document.documentElement.dataset.finish = S.finish;
  if (innerWidth > 700 && innerWidth <= 1080 && innerWidth > innerHeight * .9) S.device = 'main';
  PAGE = $('.page'); sizeDevice(); mountKeyboard($('.kb')); $('.device').classList.toggle('main', S.device === 'main');
  bindTouch(); bindPanels(); bindApp(); show('chat'); syncBench();
  $('.tries').innerHTML = TRY.map((t, i) => `<li><button data-try="${i}">${ic(t[0])}<b>${t[1]}</b><span>${t[2]}</span></button></li>`).join('');
  document.addEventListener('click', e => {
    const b = e.target.closest('[data-set],[data-try],[data-screen-pick],[data-state],[data-mask]'); if (!b) return; const d = b.dataset;
    if (d.set) { const [k, v] = d.set.split(':'); if (k === 'theme') setTheme(v); if (k === 'finish') setFinish(v); if (k === 'device') setDevice(v); if (k === 'mode') { S.mode[S.device] = v; S.panel = null; draw(true); neighbours(); if (S.field) changed(); syncBench(); } }
    if (d.screenPick) { DEMO.stop(); show(d.screenPick); }
    if (d.try) { const small = innerWidth <= 1080; if (small) $('.stage').scrollIntoView({ block: 'start', behavior: 'smooth' }); setTimeout(() => ghost(TRY[+d.try][3], b), small ? 420 : 0); }
    if (d.state) stateDemo(d.state);
    if (d.mask) { mask = d.mask; $$('[data-mask]').forEach(x => x.setAttribute('aria-pressed', x === b)); drawLogos(); }
  });
  addEventListener('resize', () => { sizeDevice(); draw(false); }); drawLogos(); $('.brandmark').innerHTML = iconSvg('c', 44);
}
function stateDemo(s) {
  const need = () => { if (S.screen !== 'chat') show('chat'); if (S.board !== 'letters' || S.panel) setBoard('letters'); };
  if (s === 'rest') { need(); S.shift = 0; relabel(); $$('.key.down').forEach(e => e.classList.remove('down')); }
  if (s === 'press') { need(); for (const t of ['g', 'delete', 'enter', ' ']) { const k = K.find(k => t === ' ' ? k.cap.k === 'space' : k.cap.t === t || k.cap.k === t); press(k, true); setTimeout(() => press(k, false), 1500); } }
  if (s === 'shift') { need(); S.shift = 1; relabel(); } if (s === 'caps') { need(); S.shift = 2; relabel(); }
  if (s === 'clip') { need(); FIELDS.chat.text = ''; FIELDS.chat.caret = 0; S.fresh = '418 Alder Street, back entrance'; const f = S.fresh; changed(); S.fresh = f; drawLine(); }
  if (s === 'edit') { need(); setBoard('edit'); } if (s === 'symbols') { need(); setBoard('sym'); }
  if (s === 'voice') { need(); voiceStart(); }
}
start();
