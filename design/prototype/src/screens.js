/* What is on the phone: a chat, a sign-in, a form with number fields, and the Crescent app. */
let PAGE;
const F0 = (o) => ({ text: '', caret: 0, kind: 'text', action: 'done', ...o });
const FIELDS = {
  chat: F0({ id: 'chat', hint: 'Message', action: 'send', enter: f => { const t = f.text.trim(); if (!t) return; THREAD.push({ me: 1, t, n: 1 }); f.text = ''; f.caret = 0; f.undo = []; const n = THREAD.length; drawThread(); if (n < 12) setTimeout(() => { THREAD.push({ t: ['Perfect, see you there', 'Ha, of course', 'Got it!'][n % 3], n: 1 }); if (S.screen === 'chat') drawThread(); }, 1300); } }),
  user: F0({ id: 'user', kind: 'email', label: 'Email', action: 'next', fill: 1, enter: () => focusField('pass') }),
  pass: F0({ id: 'pass', kind: 'password', label: 'Password', action: 'go', fill: 1, enter: () => note('Signed in to the sample account') }),
  tel: F0({ id: 'tel', kind: 'phone', label: 'Phone', action: 'next', enter: () => focusField('day') }),
  day: F0({ id: 'day', kind: 'date', label: 'Date', action: 'next', enter: () => focusField('sum') }),
  sum: F0({ id: 'sum', kind: 'number', label: 'Deposit', action: 'next', enter: () => focusField('pin') }),
  pin: F0({ id: 'pin', kind: 'pin', label: 'PIN', action: 'done', enter: () => note('Table booked') }),
  find: F0({ id: 'find', kind: 'text', hint: 'Search settings', action: 'search', on: () => drawFound() }),
};
const THREAD = [{ t: 'Are we still on for Friday?' }, { me: 1, t: 'Yes! 7:30 at the noodle place' }, { t: 'Should I bring anything?' }];

function renderField(f) {
  if (!f || !f.el) return; const on = S.field === f; f.el.classList.toggle('on', on);
  const mask = f.kind === 'password' || f.kind === 'pin', T = mask ? '•'.repeat(f.text.length) : f.text, c = '<span class="caret"></span>';
  if (!T && !f.hear) { f.el.innerHTML = (on ? c : '') + `<span class="ph">${f.hint || ''}</span>`; return; }
  const cuts = new Set([0, T.length, f.caret]); if (f.sel != null) cuts.add(f.sel); if (f.kill != null) cuts.add(f.kill); if (f.flash) f.flash.forEach(v => cuts.add(clamp(v, 0, T.length)));
  const p = [...cuts].sort((a, b) => a - b); let h = '';
  for (let i = 0; i < p.length; i++) {
    if (p[i] === f.caret) h += (f.hear ? `<span class="hear">${f.caret && !/\s$/.test(f.text) ? ' ' : ''}${esc(f.hear)}</span>` : '') + (on ? c : '');
    if (i === p.length - 1) break; const a = p[i], b = p[i + 1], t = esc(T.slice(a, b));
    if (f.kill != null && a >= f.kill && b <= f.caret) h += `<mark>${t}</mark>`;
    else if (f.sel != null && a >= Math.min(f.sel, f.caret) && b <= Math.max(f.sel, f.caret)) h += `<span class="sel">${t}</span>`;
    else if (f.flash && a >= f.flash[0] && b <= f.flash[1]) h += `<span class="fixed">${t}</span>`; else h += t;
  }
  f.el.innerHTML = h; f.el.scrollTop = 1e6;
}
function attach(f, el) {
  f.el = el; el.addEventListener('pointerdown', e => { e.preventDefault(); if (DEMO.on) DEMO.stop(); focusField(f.id); const r = document.caretPositionFromPoint?.(e.clientX, e.clientY) || document.caretRangeFromPoint?.(e.clientX, e.clientY); if (r && f.text) { const n = r.offsetNode || r.startContainer, o = r.offset ?? r.startOffset; let c = 0, w = document.createTreeWalker(el, 4), q; while ((q = w.nextNode())) { if (q === n) { f.caret = clamp(c + o, 0, f.text.length); break; } c += q.data.length; } } f.sel = null; changed(); });
  renderField(f);
}
function focusField(id) {
  const f = FIELDS[id], was = S.field; S.field = f; S.panel = null; S.tools = false; S.selecting = false; S.shift = 0; undoFix = null; if (was && was !== f) { was.sel = null; renderField(was); }
  S.board = PADS[f.kind] ? f.kind : 'letters'; draw(false); neighbours(); changed();
}
const fieldBox = id => `<div class="field" data-f="${id}" tabindex="-1" role="textbox" aria-label="${FIELDS[id].label || FIELDS[id].hint}"></div>`;
const hook = () => $$('[data-f]', PAGE).forEach(e => attach(FIELDS[e.dataset.f], e));

function drawThread() { const t = $('.thread', PAGE); if (!t) return; t.innerHTML = THREAD.slice(-9).map(m => `<div class="msg ${m.me ? 'me' : ''} ${m.n ? 'new' : ''}">${esc(m.t)}</div>`).join(''); THREAD.forEach(m => m.n = 0); }
function fillLogin() { FIELDS.user.text = 'alex@example.com'; FIELDS.pass.text = 'correct-horse'; FIELDS.user.caret = 16; FIELDS.pass.caret = 13; S.sugg = []; renderField(FIELDS.user); renderField(FIELDS.pass); focusField('pass'); note('Filled by your password manager', '', 1800); }

function show(s) {
  S.screen = s; S.map = s === 'app'; S.part = null; S.tools = false; S.note = null; S.panel = null;
  document.body.dataset.screen = s; $$('[data-screen-pick]').forEach(b => b.setAttribute('aria-pressed', b.dataset.screenPick === s));
  if (s === 'chat') { PAGE.innerHTML = `<div class="bar"><div class="av">M</div><div><h3>Maya</h3></div></div><div class="thread"></div><div class="compose">${fieldBox('chat')}</div>`; hook(); drawThread(); focusField('chat'); }
  if (s === 'login') { FIELDS.user.text = FIELDS.pass.text = ''; FIELDS.user.caret = FIELDS.pass.caret = 0; PAGE.innerHTML = `<div class="bar"><h3>Sample sign-in</h3></div><div class="form"><div><label>Email</label>${fieldBox('user')}</div><div><label>Password</label>${fieldBox('pass')}</div></div>`; hook(); focusField('user'); }
  if (s === 'form') { PAGE.innerHTML = `<div class="bar"><h3>Book a table</h3></div><div class="form" style="display:grid;grid-template-columns:1fr 1fr">${['tel', 'day', 'sum', 'pin'].map(i => `<div><label>${FIELDS[i].label}</label>${fieldBox(i)}</div>`).join('')}</div>`; hook(); focusField('tel'); }
  if (s === 'app') { S.field = null; S.board = 'letters'; S.sugg = []; S.shift = 0; appHome(); draw(false); }
}
/** The app above the keyboard takes whatever height the keyboard leaves. */
function fitPage() {
  if (!PAGE) return;
  // parts that are about the word line keep only the top of the keyboard up, so the page has room
  const up = !S.map || !S.part ? KH : S.part === 'about' ? 0 : ['words', 'voice', 'privacy'].includes(S.part) ? Math.min(KH, 128) : KH;
  KB.style.transform = `translateY(${KH - up}px)`; PAGE.style.height = Math.max(120, S.H - 30 - up) + 'px';
}

/* ---------- panels ---------- */
function drawPanel() {
  const host = $('.panels', KB); if (!S.panel) { host.innerHTML = ''; return; }
  const top = KH - NAV - TOP - 8, h = KH - top, foot = `<div class="foot"><button class="lbl" data-p="abc">ABC</button><span class="sp"></span><button class="tool" data-p="space" aria-label="Space" style="width:150px;background:var(--fn1);box-shadow:inset 0 0 0 1px var(--edge)">${'<svg width="40" height="14"><path d="M4 3q16 12 32 0" fill="none" stroke="var(--hint)" stroke-width="2" stroke-linecap="round"/></svg>'}</button><span class="sp"></span><button class="tool" data-p="del" aria-label="Delete">${ic('delete')}</button></div>`;
  let body = '';
  if (S.panel === 'emoji') {
    const main = S.device === 'main', n = main ? (isSplit() ? 6 : 16) : 8, C = ['Smileys', 'People', 'Animals and nature', 'Food', 'Travel', 'Activities', 'Objects', 'Symbols'], cols = isSplit() ? `repeat(${n},1fr) 270px repeat(${n},1fr)` : `repeat(${n},1fr)`;
    const cell = x => `<button data-e="${x}">${x}</button>`, rows = l => isSplit() ? l.map((x, i) => (i % (2 * n) === n ? '<span></span>' : '') + cell(x)).join('') : l.map(cell).join('');
    body = `<div class="scroll"><div class="egrid" style="grid-template-columns:${cols}">${(S.recentE?.length ? '<h4>Recent</h4>' + rows(S.recentE.slice(0, 2 * n)) : '') + C.map((c, i) => `<h4>${c}</h4>` + rows(EMO.filter(e => e.c === i).map(e => e.e))).join('')}</div></div>`;
  }
  if (S.panel === 'clip') body = `<div class="scroll"><div class="clips">${S.clips.map((c, i) => `<button class="clip ${c.pin ? 'pinned' : ''}" data-c="${i}"><span>${esc(c.t.length > 64 ? c.t.slice(0, 62) + '…' : c.t)}<small>${c.ago}</small></span>${ic(c.secret ? 'secret' : 'pin')}</button>`).join('')}</div></div>`;
  if (S.panel === 'layout') {
    const M = S.device === 'main' ? [['SPLIT', 'layout', 'Split'], ['FULL', 'curved', 'Curved'], ['ONE_LEFT', 'left', 'Left thumb'], ['ONE_RIGHT', 'right', 'Right thumb']] : [['FULL', 'curved', 'Curved'], ['ONE_LEFT', 'left', 'Left thumb'], ['ONE_RIGHT', 'right', 'Right thumb']];
    const g = M.map(([m, i, t]) => `<button class="clip" data-m="${m}" style="display:grid;place-items:center;padding:12px;min-height:84px;${S.mode[S.device] === m ? 'box-shadow:inset 0 0 0 2.500px var(--peach2)' : ''}"><svg class="ic" style="position:static;width:32px;height:32px;color:var(--legend)" viewBox="0 0 24 24"><path d="${ICON[i]}"/></svg><span>${t}</span></button>`).join('');
    body = `<div class="scroll" style="display:grid;align-content:center"><div class="clips" style="grid-template-columns:repeat(${M.length},minmax(0,170px));justify-content:center">${g}</div></div>`;
  }
  host.innerHTML = `<div class="panel" style="top:${top}px;height:${h}px;padding-bottom:${NAV - 4}px">${body}${foot}</div>`;
}
function bindPanels() {
  KB.addEventListener('click', e => {
    const b = e.target.closest('[data-p],[data-e],[data-c],[data-m]'); if (!b) return; const d = b.dataset, f = S.field;
    if (d.p === 'abc') setBoard(home()); if (d.p === 'space') space(); if (d.p === 'del') del();
    if (d.e && f) { S.recentE = [d.e, ...(S.recentE || []).filter(x => x !== d.e)]; put(f, d.e); }
    if (d.c != null) { const c = S.clips[+d.c]; if (e.target.closest('.ic') && !c.secret) { c.pin = !c.pin; c.ago = c.pin ? 'Pinned' : 'Just now'; drawPanel(); } else if (c.secret) note('Kept hidden. Paste it from the password field'); else if (f) { put(f, c.t); setBoard(home()); } }
    if (d.m) { S.mode[S.device] = d.m; S.panel = null; draw(true); neighbours(); if (f) changed(); syncBench(); }
  });
}

/* ---------- the app ---------- */
const KEPT = { h: 'Clips for an hour', d: 'Clips for a day', all: 'Clips kept' };
const PARTS = [['words', 'Words', () => S.opt.fix ? 'Typos fixed' : 'No autocorrect'], ['keys', 'Keys and look', () => ({ day: 'Day', night: 'Night', newmoon: 'New moon' }[S.theme]) + ', ' + (S.finish === 'pebble' ? 'Pebble' : 'Moonstone')], ['moves', 'Space and delete', () => S.opt.cursor && S.opt.slideDelete ? 'Arc and slides' : 'Arc'], ['voice', 'Voice', () => ({ gemini: 'Gemini', whisper: 'Whisper', phone: 'The phone' }[S.opt.engine])], ['fit', 'Fit', () => ({ SPLIT: 'Split', FULL: 'Curved', ONE_LEFT: 'Left thumb', ONE_RIGHT: 'Right thumb' }[S.mode[S.device]])], ['privacy', 'Clipboard and privacy', () => KEPT[S.opt.keep]], ['about', 'Updates and help', () => 'Build 45']];
function appHome() {
  S.part = null; KB.classList.remove('focus');
  PAGE.innerHTML = `<div class="bar"><h3 style="flex:1">Crescent</h3><button class="tool" data-g="find" aria-label="Search settings">${ic('search')}</button></div><div class="home"><h2>Touch the part you want to change</h2><div class="doors">${PARTS.map(([k, t, v]) => `<button data-g="${k}"><b>${t}</b><span>${v()}</span></button>`).join('')}</div></div>`;
}
const tog = (k, t, d) => `<button class="row" role="switch" aria-checked="${!!S.opt[k]}" data-t="${k}"><div>${t}${d ? `<small>${d}</small>` : ''}</div><div class="sw"></div></button>`;
const seg = (k, v, o) => `<div class="seg">${o.map(([a, b]) => `<button data-s="${k}" data-v="${a}" aria-pressed="${v === a}">${b}</button>`).join('')}</div>`;
const row = (t, c, d) => `<div class="row"><div>${t}${d ? `<small>${d}</small>` : ''}</div>${c}</div>`;
const rng = (k, a, b, st) => `<input type="range" aria-label="${k}" data-r="${k}" min="${a}" max="${b}" step="${st}" value="${S.opt[k]}">`;
const head = t => `<h4 class="grp">${t}</h4>`;
const opt = (k, v, t, d) => `<button class="row one" role="radio" aria-checked="${S.opt[k] === v}" data-s="${k}" data-v="${v}"><i class="dot"></i><div>${t}<small>${d}</small></div></button>`;
const SHEET = {
  words: () => tog('fix', 'Fix typos', 'Delete right after a fix puts your own word back') + tog('suggest', 'Suggest words') + tog('next', 'Suggest the next word', 'And phrases you often use') + tog('emoji', 'Suggest emoji') + tog('caps', 'Start sentences with a capital') + tog('smart', 'Smart touch', 'A tap on the border of two letters goes to the one that fits') + head('Swiping') + tog('glide', 'Swipe to type', 'Slide from letter to letter without lifting') + head('Your words') + row('Words you taught it', `<button class="act" data-x="${S.learned?.size ? [...S.learned].slice(0, 4).join(', ') : 'None yet'}">Look</button>`) + row('Bring words from Gboard', '<button class="act" data-x="Opens the file picker">Choose</button>'),
  keys: () => row('Theme', seg('theme', S.theme === 'newmoon' ? 'night' : S.theme, [['day', 'Day'], ['night', 'Night']])) + `<button class="row" role="switch" aria-checked="${S.theme === 'newmoon'}" data-s="theme" data-v="${S.theme === 'newmoon' ? 'night' : 'newmoon'}"><div>New moon<small>True black instead of night blue</small></div><div class="sw"></div></button>` + row('Finish', seg('finish', S.finish, [['moonstone', 'Moonstone'], ['pebble', 'Pebble']])) + head('Size') + row('Key height', rng('height', .85, 1.25, .01)) + tog('numrow', 'Number row') + head('On the keys') + tog('hints', 'Symbols on the letters') + tog('popup', 'Show the key I press') + head('Feel') + row('Vibration strength', rng('buzz', 0, 100, 5)),
  moves: () => `<div class="row" style="display:block"><div>Tools on the arc<small>Touch a place to change what is there</small></div><div class="slots" style="margin-top:10px">${S.opt.arc.map((t, i) => `<button data-slot="${i}" aria-label="${TOOLS[t][1]}">${ic(TOOLS[t][0])}</button>`).join('')}</div></div>` + row('How long to hold', rng('hold', 160, 460, 20)) + tog('cursor', 'Slide on space to move the cursor', 'Keep going up or down to change lines') + tog('slideDelete', 'Slide left on delete to pick words') + tog('dspace', 'Two spaces make a full stop'),
  voice: () => opt('engine', 'gemini', 'Gemini', 'Writes clean text as you would have typed it') + opt('engine', 'whisper', 'Whisper', 'Through Groq, OpenAI or your own server') + opt('engine', 'phone', 'The phone', 'Free, and can work offline') + head('How it is written') + tog('clean', 'Tidied up', 'Takes out “um”, adds punctuation') + row('Gemini API key', '<button class="act" data-x="Keys stay on this phone and out of its backups">Change</button>'),
  fit: () => row('Layout', `<div class="seg">${(S.device === 'main' ? [['SPLIT', 'Split'], ['FULL', 'Curved'], ['ONE_LEFT', 'Left'], ['ONE_RIGHT', 'Right']] : [['FULL', 'Curved'], ['ONE_LEFT', 'Left'], ['ONE_RIGHT', 'Right']]).map(([a, b]) => `<button data-s="mode" data-v="${a}" aria-pressed="${S.mode[S.device] === a}">${b}</button>`).join('')}</div>`) + row('Typing test', '<button class="act" data-x="Eight short lines, in its own screen">Start</button>', '6 so far on this screen. Each one adds to the ones before') + row('Measure my thumbs', '<button class="act" data-x="Two sweeps with each thumb">Start</button>', 'Two sweeps with each thumb, about 30 seconds') + row('Undo the last change to my keys', '<button class="act" data-x="The keys are back where they were">Undo</button>') + tog('learnFit', 'Keep learning', 'Between sessions, keys creep toward where you hit them') + tog('still', 'Hold the keys still'),
  privacy: () => tog('clips', 'Keep what I copy') + row('Keep clips for', seg('keep', S.opt.keep, [['h', '1 hour'], ['d', '1 day'], ['all', 'Always']])) + tog('hide', 'Hide copied passwords', 'Shown as dots, and never kept') + head('Passwords') + tog('inline', 'Sign in from the keyboard', 'Your password manager’s logins, above the keys') + head('What it knows') + row('Delete everything it has learned', '<button class="act red" data-x="It asks once more, in the line itself">Delete</button>'),
  about: () => row('You have build 45', '<button class="act" data-x="That is the newest">Check now</button>', 'Looked an hour ago') + row('Crash reports', '<span style="color:var(--ink2)">None</span>') + row('Export my typing log', '<button class="act" data-x="Saved in Downloads/Crescent">Export</button>', 'Your layouts and tests. Never your keys or what you typed'),
};
function openPart(k) {
  if (S.screen !== 'app') return; S.part = k; if (!PARTS.find(p => p[0] === k)) return;
  PAGE.innerHTML = `<div class="bar"><button class="tool" data-g="home" aria-label="Back">${ic('back')}</button><h3>${PARTS.find(p => p[0] === k)[1]}</h3></div><div class="home part">${SHEET[k]()}</div>`; draw(true);
}
const INDEX = [['words', 'Fix typos', 'autocorrect spelling correction'], ['words', 'Smart touch', 'accuracy near miss'], ['words', 'Suggest words', 'suggestions predictions'], ['words', 'Suggest the next word', 'prediction'], ['words', 'Suggest emoji', ''], ['words', 'Swipe to type', 'glide gesture typing'], ['words', 'Words you taught it', 'dictionary personal learned gboard import'], ['keys', 'Theme', 'dark light colour color day night'], ['keys', 'New moon', 'oled black dark amoled'], ['keys', 'Finish', 'pebble moonstone look'], ['keys', 'Key height', 'size bigger smaller'], ['keys', 'Number row', 'digits'], ['keys', 'Symbols on the letters', 'hints'], ['keys', 'Vibration', 'haptic buzz sound'], ['moves', 'Tools on the arc', 'space menu shortcuts'], ['moves', 'Slide on space to move the cursor', 'trackpad'], ['moves', 'Slide left on delete', 'backspace words'], ['voice', 'Who listens', 'dictation gemini whisper groq microphone'], ['voice', 'Tidied up', 'cleanup filler'], ['voice', 'Gemini API key', 'groq'], ['fit', 'Layout', 'split curved one hand thumb'], ['fit', 'Typing test', 'train learn accuracy'], ['fit', 'Measure my thumbs', 'setup reach'], ['privacy', 'Keep clips for', 'clipboard history'], ['privacy', 'Hide copied passwords', 'sensitive'], ['privacy', 'Sign in from the keyboard', 'autofill password manager'], ['privacy', 'Delete everything it has learned', 'reset privacy'], ['about', 'Updates', 'version build install'], ['about', 'Crash reports', 'bug error']];
function appFind() { S.map = false; S.part = null; KB.classList.remove('focus'); PAGE.innerHTML = `<div class="bar" style="padding-right:22px"><button class="tool" data-g="home" aria-label="Back">${ic('back')}</button>${fieldBox('find')}</div><div class="home found"></div>`; FIELDS.find.text = ''; FIELDS.find.caret = 0; hook(); focusField('find'); drawFound(); }
function drawFound() {
  const h = $('.found', PAGE); if (!h) return; const q = FIELDS.find.text.trim().toLowerCase().split(/\s+/).filter(Boolean);
  const r = INDEX.filter(([p, t, k]) => q.every(w => (t + ' ' + k + ' ' + p).toLowerCase().includes(w)));
  h.innerHTML = `<div class="doors" style="grid-template-columns:1fr">${r.slice(0, 7).map(([p, t]) => `<button data-g="${p}"><b>${t}</b><span>${PARTS.find(x => x[0] === p)[1]}</span></button>`).join('') || '<p class="lead">Nothing by that name. Try “theme” or “voice”.</p>'}</div>`;
}
function bindApp() {
  PAGE.addEventListener('click', e => {
    const b = e.target.closest('button'); if (!b) return; const d = b.dataset;
    if (d.g === 'home') { S.map = true; S.field = null; S.sugg = []; appHome(); draw(false); } else if (d.g === 'find') appFind(); else if (d.g) { S.map = true; S.field = null; S.sugg = []; openPart(d.g); }
    if (d.t) { S.opt[d.t] = !S.opt[d.t]; refreshSheet(); }
    if (d.s) { if (d.s === 'theme') setTheme(d.v); else if (d.s === 'finish') setFinish(d.v); else if (d.s === 'mode') { S.mode[S.device] = d.v; syncBench(); } else S.opt[d.s] = d.v; refreshSheet(); }
    if (d.slot != null) { const a = ['clip', 'emoji', 'voice', 'edit', 'layout', 'settings', 'hide'], i = +d.slot, cur = a.indexOf(S.opt.arc[i]); let n = cur; do { n = (n + 1) % a.length; } while (S.opt.arc.includes(a[n]) && n !== cur); S.opt.arc[i] = a[n]; refreshSheet(); }
    if (d.x) toast(d.x);
  });
  PAGE.addEventListener('input', e => { const r = e.target.dataset.r; if (r) { S.opt[r] = +e.target.value; if (r === 'height') draw(false); } });
}
function refreshSheet() { const h = $('.home', PAGE), y = h.scrollTop; h.innerHTML = SHEET[S.part](); h.scrollTop = y; draw(true); }
function toast(t) { const o = $('.toast'); o && o.remove(); const d = document.createElement('div'); d.className = 'toast'; d.textContent = t; d.style.bottom = KH + 12 + 'px'; $('.screen').append(d); setTimeout(() => d.remove(), 1900); }
