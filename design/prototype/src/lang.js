/* Words: a small port of Crescent's corrector, next-word table and swipe decoder. */
const DICT = new Map(), BYLEN = [], PRE = new Map(), CTX = new Map(), EMO = [];
for (const l of WORDS.split('\n')) {
  const i = l.lastIndexOf(' '), w = l.slice(0, i), f = +l.slice(i + 1) * 4;
  DICT.set(w, f); (BYLEN[w.length] ||= []).push(w);
  for (let n = 1; n <= Math.min(4, w.length); n++) { const p = w.slice(0, n); let a = PRE.get(p); if (!a) PRE.set(p, a = []); a.push(w); }
}
for (const l of NEXT.split('\n')) { const [c, v] = l.split('|'); CTX.set(c, v.split(',')); }
for (const l of EMOJI.split('\n')) { const [e, c, k] = l.split('|'); EMO.push({ e, c: +c, k: k.split(',') }); }
const FIXED = { i: 'I', im: "I'm", ive: "I've", dont: "don't", doesnt: "doesn't", didnt: "didn't", isnt: "isn't", arent: "aren't", wasnt: "wasn't", cant: "can't", couldnt: "couldn't", shouldnt: "shouldn't", wouldnt: "wouldn't", havent: "haven't", wont: "won't", youre: "you're", youve: "you've", theyre: "they're", thats: "that's", whats: "what's", theres: "there's", hes: "he's", shes: "she's", weve: "we've", teh: 'the' };
const PROPER = { monday: 'Monday', tuesday: 'Tuesday', wednesday: 'Wednesday', thursday: 'Thursday', friday: 'Friday', saturday: 'Saturday', sunday: 'Sunday', january: 'January', february: 'February', april: 'April', june: 'June', july: 'July', august: 'August', september: 'September', october: 'October', november: 'November', december: 'December', crescent: 'Crescent', "i'm": "I'm", "i've": "I've", "i'll": "I'll", "i'd": "I'd", i: 'I' };

let SLIP = {};
/** Which letters are easy to hit by mistake, from the keys on screen now. */
function neighbours() {
  SLIP = {}; const g = K.filter(k => /^[a-z]$/.test(k.cap.t || ''));
  const pitch = lay().px * MM * S.W / (LAYOUTS[S.device].w * MM);
  for (const a of g) for (const b of g) if (a !== b && a.cap.t !== b.cap.t && !(isSplit() && a.c !== b.c)) {
    const d = Math.hypot(a.px - b.px, a.py - b.py) / pitch, v = d <= 1.42 ? .55 : d <= 1.8 ? .8 : 1, q = a.cap.t + b.cap.t;
    if (v < (SLIP[q] ?? 1)) SLIP[q] = v;
  }
}
const slip = (a, b) => a === b ? 0 : SLIP[a + b] ?? 1;
function dist(t, c, max) {
  const n = t.length, m = c.length; let p2 = [], p = [0], u;
  const ins = j => c[j] === "'" ? .2 : j && c[j - 1] === c[j] ? .45 : 1, del = i => i && t[i - 1] === t[i] ? .4 : (i && slip(t[i - 1], t[i]) < 1) || (i + 1 < n && slip(t[i + 1], t[i]) < 1) ? .7 : 1;
  for (let j = 1; j <= m; j++) p[j] = p[j - 1] + ins(j - 1);
  let pm = 0;
  for (let i = 1; i <= n; i++) {
    u = [p[0] + del(i - 1)]; let r = u[0];
    for (let j = 1; j <= m; j++) {
      let v = Math.min(p[j - 1] + slip(t[i - 1], c[j - 1]), p[j] + del(i - 1), u[j - 1] + ins(j - 1));
      if (i > 1 && j > 1 && t[i - 1] === c[j - 2] && t[i - 2] === c[j - 1]) v = Math.min(v, p2[j - 2] + .6);
      u[j] = v; if (v < r) r = v;
    }
    if (r > max && pm > max) return 9; pm = r; p2 = p; p = u;
  }
  return p[m];
}
function fixes(t, nMax, max) {
  const out = [], sp = max >= 1.5 ? 2 : 1;
  for (let l = Math.max(1, t.length - sp); l <= t.length + sp; l++) for (const w of BYLEN[l] || []) {
    if (w === t || (w[0] !== t[0] && slip(w[0], t[0]) >= 1 && w[0] !== t[1])) continue;
    const d = dist(t, w, max); if (d <= max) out.push({ w, s: d * 3 - DICT.get(w) / 100, d });
  }
  return out.sort((a, b) => a.s - b.s).slice(0, nMax);
}
const maxCost = l => l <= 2 ? .45 : l <= 3 ? .65 : l <= 5 ? 1.15 : l <= 8 ? 1.6 : 2;
function correct(t) {
  if (!S.opt.fix) return null;
  if (FIXED[t]) return FIXED[t]; if (PROPER[t]) return PROPER[t];
  if (t.length < 2) return null;
  const own = DICT.get(t) || 0, lim = maxCost(t.length);
  if (!own) {
    const b = fixes(t, 1, lim)[0];
    // two words run together: "inthe"
    let sp = null; for (let i = 1; i < t.length; i++) { const a = t.slice(0, i), c = t.slice(i), v = Math.min(DICT.get(a) || 0, DICT.get(c) || 0); if (v > 560 && (!sp || v > sp.v) && !((a.length === 1 && !/[ai]/.test(a)) || (c.length === 1))) sp = { v, w: a + ' ' + c }; }
    if (sp && (!b || b.d > .9)) return sp.w;
    return b && DICT.get(b.w) >= 250 ? b.w : null;
  }
  if (own > 380) return null;
  const b = fixes(t, 1, .65)[0]; return b && DICT.get(b.w) >= own + 200 ? b.w : null;
}
const caseLike = (src, w) => /^[A-Z]/.test(src) ? (src.length > 1 && src === src.toUpperCase() ? w.toUpperCase() : w[0].toUpperCase() + w.slice(1)) : w;
const known = w => { w = w.toLowerCase(); return DICT.has(w) || S.learned?.has(w); };
function emojiFor(w) { w = w.toLowerCase(); if (w.length < 3) return null; const h = EMO.find(x => x.k.some(k => k === w || (w.length > 3 && k.split(' ').includes(w)))); return h ? h.e : null; }
function context(before) {
  const seg = before.split(/[.!?\n]/).pop(), w = seg.toLowerCase().match(/[a-z']+/g) || [];
  return [w.length > 1 ? w[w.length - 2] : w.length ? '^' : '', w.length ? w[w.length - 1] : '^'];
}
/** Three words for the line: [as typed or another, the one space commits, another], then an emoji. */
function suggest(before) {
  const f = S.field; if (!S.opt.suggest || !f || f.kind === 'password' || PADS[f.kind]) return [];
  const m = before.match(/[A-Za-z']+$/), pre = m ? m[0] : '';
  if (!pre) {
    if (!S.opt.next) return [];
    const [a, b] = context(before), out = [];
    for (const c of [a + ' ' + b, b]) for (const w of CTX.get(c) || []) if (!out.includes(w)) out.push(w);
    for (const w of b === '^' ? ['i', 'the', 'thanks'] : ['the', 'and', 'to']) if (out.length < 3 && !out.includes(w)) out.push(w);
    const cap = w => PROPER[w] || (b === '^' ? w[0].toUpperCase() + w.slice(1) : w);
    const last = before.match(/([A-Za-z']+) $/), e = S.opt.emoji && last ? emojiFor(last[1]) : null;
    const g = [out[1], out[0], out[2]].map(w => ({ t: cap(w) }));
    if (e) g[3] = { t: e, e: 1 };
    return g;
  }
  const t = pre.toLowerCase(), fix = correct(t);
  const comp = (PRE.get(t.slice(0, 4)) || []).filter(w => w !== t && w.startsWith(t)).slice(0, 6);
  const [a, b] = context(before.slice(0, -pre.length)), likely = [...(CTX.get(a + ' ' + b) || []), ...(CTX.get(b) || [])].filter(w => w.startsWith(t) && w !== t);
  const pool = [...new Set([...likely, ...comp, ...fixes(t, 4, Math.min(1.3, maxCost(t.length))).map(x => x.w)])].filter(w => w !== fix);
  const C = w => PROPER[w] || caseLike(pre, w);
  const g = fix ? [{ t: '“' + pre + '”', raw: pre }, { t: caseLike(pre, fix), will: 1 }, { t: C(pool[0] || comp[0] || t) }]
    : [{ t: pool[1] ? C(pool[1]) : '' }, { t: PROPER[t] || pre, will: PROPER[t] && PROPER[t] !== pre }, { t: pool[0] ? C(pool[0]) : '' }];
  const e = S.opt.emoji ? emojiFor(t) : null; if (e) g[3] = { t: e, e: 1 };
  return g;
}
/** Swipe typing: compare the finger's path with the path through each likely word's keys. */
function swipe(path) {
  const keys = {}; for (const k of K) if (/^[a-z]$/.test(k.cap.t || '')) (keys[k.cap.t] ||= []).push(k);
  const kw = lay().px * MM * 1.0, N = 32;
  const re = p => { let L = [0]; for (let i = 1; i < p.length; i++) L[i] = L[i - 1] + Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]); const T = L[L.length - 1] || 1, o = []; let j = 1; for (let i = 0; i < N; i++) { const d = T * i / (N - 1); while (j < p.length - 1 && L[j] < d) j++; const s = L[j] - L[j - 1] || 1, f = clamp((d - L[j - 1]) / s, 0, 1), a = p[j - 1], b = p[j] || a; o.push([a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f]); } return [o, T]; };
  const [u, ul] = re(path), near = p => Object.keys(keys).filter(c => keys[c].some(k => Math.hypot(k.px - p[0], k.py - p[1]) < kw * 1.25));
  const A = near(path[0]), B = near(path[path.length - 1]), out = [];
  for (const a of A) for (const w of PRE.get(a) || []) {
    const l = w.replace(/'/g, ''); if (l.length < 2 || !B.includes(l[l.length - 1])) continue;
    let pr = path[0]; const poly = []; for (const c of l) { if (!keys[c]) { poly.length = 0; break; } const k = keys[c].reduce((x, y) => Math.hypot(x.px - pr[0], x.py - pr[1]) < Math.hypot(y.px - pr[0], y.py - pr[1]) ? x : y); pr = [k.px, k.py]; const q = poly[poly.length - 1]; if (!q || q[0] !== pr[0] || q[1] !== pr[1]) poly.push(pr); }
    if (poly.length < 2) continue; const [v, vl] = re(poly); if (vl > ul * 1.9 + kw || vl < ul * .45 - kw) continue;
    let d = 0; for (let i = 0; i < N; i++) d += Math.hypot(u[i][0] - v[i][0], u[i][1] - v[i][1]); d /= N * kw;
    if (d < 1.5) out.push({ w, s: d * .62 + Math.abs(vl - ul) / (ul + kw) * .25 - DICT.get(w) / 100 * .055 });
  }
  return out.sort((x, y) => x.s - y.s).slice(0, 3).map(x => x.w);
}
