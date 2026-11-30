/* WallKeys layout editor — vanilla JS, served by WallKeys.exe on 127.0.0.1 */
'use strict';

// ------------------------------------------------------------------ state
const S = {
  key: '', cfg: null, server: {}, pageIdx: 0, sel: null, dirty: false,
  undo: [], redo: [], typing: false, clip: null, icons: [],
  ha: { entities: [], services: [], loaded: false, error: '' },
  obs: { scenes: [], inputs: [], loaded: false, error: '' },
  tab: 'layout', drag: null, dragPreset: null, libCat: 'All', libQuery: '',
};

const $ = (s, el = document) => el.querySelector(s);
const PALETTE = ['#2b2d42', '#3a0ca3', '#4361ee', '#4cc9f0', '#2a9d8f', '#06d6a0', '#588157', '#f9c74f',
  '#f77f00', '#d00000', '#9d0208', '#f72585', '#7209b7', '#7b2cbf', '#14213d', '#495057', '#000000', '#e9ecef'];
const EMOJI = {
  'Media & audio': '⏯️ ⏸️ ▶️ ⏹️ ⏺️ ⏭️ ⏮️ ⏩ ⏪ 🔀 🔁 🔊 🔉 🔈 🔇 🎙️ 🎤 🎧 🎵 🎶 📻 🎚️ 🎛️',
  'Streaming & video': '🎬 🎥 📹 📷 📸 📡 🔴 🟢 🟡 ⚫ 💬 📺 🖥️ 🎮 🕹️ 👋 ☕ ⏳ 🚀 ✨ 💾 🎞️',
  'Apps & work': '💻 ⌨️ 🖱️ 🖨️ 📁 📂 📄 📝 ✍️ 📋 ✂️ 🔍 🌐 📧 📨 📅 🧮 📊 📈 🗂️ 🛠️ ⚙️ 🔧 🔒 🔓 🔑 🛡️ 🧹',
  'Home': '💡 🏠 🛋️ 🛏️ 🚪 🪟 🌡️ ❄️ 🔥 💨 🌙 ☀️ 🌅 🍿 🎦 🔌 🔋 🧺 🚿 🍳 🐶 🐱 🚗 🌳 🔔 🔕',
  'Symbols': '⬆️ ⬇️ ⬅️ ➡️ ↩️ ↪️ 🔄 ➕ ➖ ✖️ ✔️ ❌ ⭐ ❤️ ⚠️ ⛔ ✅ ℹ️ ❓ 💯 🔟 1️⃣ 2️⃣ 3️⃣ 4️⃣ 5️⃣',
};
const KINDS = [
  ['none', 'No action'],
  ['hotkey', 'PC · Keyboard shortcut'],
  ['text', 'PC · Type text'],
  ['launch', 'PC · Open app / file'],
  ['url', 'PC · Open website'],
  ['shell', 'PC · Run command'],
  ['power', 'PC · Power (shut down, sleep, lock…)'],
  ['ha', 'Home Assistant'],
  ['obs', 'OBS Studio'],
  ['page', 'Go to page'],
  ['multi', 'Macro (several steps)'],
];
const STEP_KINDS = KINDS.filter(k => k[0] !== 'none' && k[0] !== 'multi').concat([['delay', 'Wait']]);
const OBS_REQ = [
  ['SetCurrentProgramScene', 'Switch scene', 'scene'],
  ['ToggleInputMute', 'Toggle mute (audio input)', 'input'],
  ['ToggleRecord', 'Toggle recording'],
  ['StartRecord', 'Start recording'],
  ['StopRecord', 'Stop recording'],
  ['ToggleRecordPause', 'Pause / resume recording'],
  ['ToggleStream', 'Toggle streaming'],
  ['StartStream', 'Start streaming'],
  ['StopStream', 'Stop streaming'],
  ['SaveReplayBuffer', 'Save replay buffer'],
  ['ToggleReplayBuffer', 'Toggle replay buffer'],
  ['ToggleVirtualCam', 'Toggle virtual camera'],
  ['SetCurrentPreviewScene', 'Set preview scene (studio mode)', 'scene'],
  ['TriggerStudioModeTransition', 'Studio mode: transition'],
  ['__custom', 'Custom request…'],
];
const KEY_PICKS = [
  ['Play/Pause', 'media_play_pause'], ['Next', 'media_next'], ['Prev', 'media_prev'], ['Vol +', 'volume_up'],
  ['Vol −', 'volume_down'], ['Mute', 'volume_mute'], ['Lock', 'win+l'], ['Desktop', 'win+d'],
  ['Snip', 'win+shift+s'], ['Task Mgr', 'ctrl+shift+esc'], ['F13', 'f13'], ['F14', 'f14'], ['F15', 'f15'],
];
const LAUNCH_PICKS = [
  ['Calculator', 'calc.exe'], ['Notepad', 'notepad.exe'], ['File Explorer', 'explorer.exe'],
  ['Sound settings', 'ms-settings:sound'], ['Display settings', 'ms-settings:display'],
  ['Terminal', 'wt.exe'], ['Control Panel', 'control.exe'],
];

// ------------------------------------------------------------------ DOM helper
function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
    else if (k.startsWith('on')) el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'value') el.value = v;
    else if (k === 'checked') el.checked = !!v;
    else if (k === 'html') el.innerHTML = v;
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const kid of kids.flat(Infinity)) {
    if (kid === null || kid === undefined || kid === false) continue;
    el.append(kid instanceof Node ? kid : document.createTextNode(String(kid)));
  }
  return el;
}

function fill(el, ...kids) {
  el.replaceChildren(...kids.flat(Infinity).filter(k => k !== null && k !== undefined && k !== false));
}

function toast(msg, kind = '') {
  const t = h('div', { class: 'toast ' + kind }, msg);
  $('#toasts').append(t);
  setTimeout(() => t.remove(), kind === 'bad' ? 6000 : 3200);
}

async function api(method, path, body) {
  const opts = { method, headers: { 'X-Editor-Key': S.key } };
  if (body !== undefined) {
    if (body instanceof Blob) opts.body = body;
    else { opts.body = JSON.stringify(body); opts.headers['Content-Type'] = 'application/json'; }
  }
  const r = await fetch(path, opts);
  let data = null;
  try { data = await r.json(); } catch (_) { /* empty */ }
  if (!r.ok) throw new Error((data && data.error) || ('HTTP ' + r.status));
  return data;
}

const clone = o => JSON.parse(JSON.stringify(o));
const esc = s => String(s ?? '');

// ------------------------------------------------------------------ model helpers
const pages = () => S.cfg.pages;
const page = () => pages()[S.pageIdx];
const gridOf = p => ({
  cols: +p.columns || +(S.cfg.grid && S.cfg.grid.columns) || 5,
  rows: +p.rows || +(S.cfg.grid && S.cfg.grid.rows) || 3,
});
const isEmptyBtn = b => !b || Object.keys(b).length === 0;
const theme = () => S.cfg.theme || (S.cfg.theme = {});

function btnAt(i) { return (page().buttons || [])[i]; }
function ensureSlot(i) {
  const p = page();
  p.buttons = p.buttons || [];
  while (p.buttons.length <= i) p.buttons.push({});
  return p.buttons;
}
function trimButtons(p) {
  if (!p.buttons) return;
  while (p.buttons.length && isEmptyBtn(p.buttons[p.buttons.length - 1])) p.buttons.pop();
}

function snapshot() { return JSON.stringify({ cfg: S.cfg, pageIdx: S.pageIdx, sel: S.sel }); }
function pushUndo() {
  S.undo.push(snapshot());
  if (S.undo.length > 80) S.undo.shift();
  S.redo = [];
}
function restore(snap) {
  const o = JSON.parse(snap);
  S.cfg = o.cfg; S.pageIdx = Math.min(o.pageIdx, S.cfg.pages.length - 1); S.sel = o.sel;
  markDirty(); renderAll();
}
function undo() { if (!S.undo.length) return; S.redo.push(snapshot()); restore(S.undo.pop()); }
function redo() { if (!S.redo.length) return; S.undo.push(snapshot()); restore(S.redo.pop()); }

/** Structural change: snapshot, mutate, re-render everything. */
function change(fn) { pushUndo(); fn(); markDirty(); renderAll(); }

/** Typing change: one undo snapshot per focus session, light re-render. */
function typed(fn, rerender = 'grid') {
  if (!S.typing) { pushUndo(); S.typing = true; }
  fn(); markDirty();
  if (rerender === 'grid') renderStage();
  if (rerender === 'all') { renderPages(); renderStage(); }
}
document.addEventListener('focusout', () => { S.typing = false; });

function markDirty(d = true) {
  S.dirty = d;
  const b = $('#saveBtn');
  b.disabled = !d;
  b.textContent = d ? 'Save changes' : 'Saved';
  $('#undoBtn').disabled = !S.undo.length;
  $('#redoBtn').disabled = !S.redo.length;
  document.title = (d ? '● ' : '') + 'WallKeys – Layout Editor';
}

function slugify(name) {
  let base = String(name).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'page';
  if (base === 'back') base = 'back-page';
  let id = base, n = 2;
  while (pages().some(p => p.id === id)) id = base + '-' + n++;
  return id;
}

function walkActions(a, fn) {
  if (!a) return;
  fn(a);
  if (a.type === 'multi') (a.steps || []).forEach(s => walkActions(s, fn));
}
function renamePageRefs(oldId, newId) {
  for (const p of pages()) for (const b of p.buttons || []) {
    walkActions(b && b.action, a => { if (a.type === 'page' && a.page === oldId) a.page = newId; });
  }
}

// ------------------------------------------------------------------ boot
async function boot() {
  const m = location.hash.match(/k=([^&]+)/);
  S.key = m ? decodeURIComponent(m[1]) : (sessionStorage.getItem('pdk') || '');
  if (S.key) sessionStorage.setItem('pdk', S.key);
  try {
    const st = await api('GET', '/api/state');
    S.server = st;
    S.cfg = st.config;
    S.cfg.pages.forEach(p => { p.buttons = p.buttons || []; });
    S.icons = await api('GET', '/api/icons');
  } catch (e) {
    fill(document.querySelector('main'), h('div', { class: 'fatal' },
      h('h1', null, 'Editor session not found'),
      h('p', null, 'Open the editor from the WallKeys icon in the Windows system tray (bottom-right of the taskbar).'),
      h('p', { style: { fontSize: '12px' } }, e.message)));
    return;
  }
  wireChrome();
  markDirty(false);
  renderAll();
  if (S.server.needRestart) showRestartBanner();
  pollPairing();
}

// ------------------------------------------------------------------ pairing prompt
async function pollPairing() {
  let list = [];
  try { list = await api('GET', '/api/pair'); } catch (_) { /* editor session gone */ }
  renderPairing(list);
  setTimeout(pollPairing, 1500);
}

function renderPairing(list) {
  const back = $('#pairModal');
  if (!list.length) { back.hidden = true; back.dataset.id = ''; return; }
  const r = list[0];
  if (back.dataset.id === r.id && !back.hidden) return;
  back.dataset.id = r.id;
  back.hidden = false;
  const answer = async approve => {
    try {
      await api('POST', '/api/pair/' + encodeURIComponent(r.id), { approve });
      toast(approve ? `✓ ${r.device} connected` : `Denied ${r.device}`, approve ? 'ok' : '');
    } catch (e) { toast(e.message, 'bad'); }
    back.hidden = true; back.dataset.id = '';
  };
  fill(back, h('div', { class: 'modal' },
    h('div', { class: 'big-ic' }, '📱'),
    h('h2', null, 'A tablet wants to connect'),
    h('div', { class: 'dev' }, `${r.device} · ${r.ip}`),
    h('div', { class: 'code' }, r.code),
    h('p', { class: 'help' }, 'Check that this code matches the one shown on the tablet. Allowing gives it this PC\'s WallKeys token.'),
    h('div', { class: 'row' },
      h('button', { class: 'ghost', onclick: () => answer(false) }, 'Deny'),
      h('button', { class: 'primary', onclick: () => answer(true) }, 'Allow')),
    list.length > 1 ? h('p', { class: 'help', style: { margin: '14px 0 0' } }, `+${list.length - 1} more waiting`) : null));
  try { window.focus(); } catch (_) { /* ignore */ }
}

function wireChrome() {
  $('#tabs').addEventListener('click', e => {
    const t = e.target.closest('button[data-tab]');
    if (!t) return;
    S.tab = t.dataset.tab;
    document.querySelectorAll('#tabs button').forEach(b => b.classList.toggle('active', b === t));
    document.querySelectorAll('.tab-panel').forEach(p => { p.hidden = p.id !== 'tab-' + S.tab; });
    if (S.tab === 'layout') renderAll();
    if (S.tab === 'settings') renderSettings();
    if (S.tab === 'activity') renderActivity();
  });
  $('#saveBtn').onclick = save;
  $('#undoBtn').onclick = undo;
  $('#redoBtn').onclick = redo;
  $('#conn').onclick = () => $('#tabs button[data-tab=settings]').click();
  $('#moreBtn').onclick = e => { e.stopPropagation(); $('#moreMenu').hidden = !$('#moreMenu').hidden; };
  document.addEventListener('click', e => {
    if (!e.target.closest('.menu-wrap')) $('#moreMenu').hidden = true;
    if (!e.target.closest('#popover') && !e.target.closest('[data-pop]')) closePopover();
  });
  $('#moreMenu').addEventListener('click', e => {
    const c = e.target.closest('button[data-cmd]');
    if (!c) return;
    $('#moreMenu').hidden = true;
    if (c.dataset.cmd === 'import') $('#importFile').click();
    if (c.dataset.cmd === 'export') exportLayout();
    if (c.dataset.cmd === 'folder') api('POST', '/api/open-folder').catch(err => toast(err.message, 'bad'));
  });
  $('#importFile').onchange = importLayout;
  $('#iconFile').onchange = uploadIcon;

  window.addEventListener('beforeunload', e => { if (S.dirty) { e.preventDefault(); e.returnValue = ''; } });
  document.addEventListener('keydown', e => {
    if (S.recording) return;
    const inField = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName);
    const mod = e.ctrlKey || e.metaKey;
    if (mod && e.key.toLowerCase() === 's') { e.preventDefault(); save(); return; }
    if (inField) return;
    if (mod && e.key.toLowerCase() === 'z' && !e.shiftKey) { e.preventDefault(); undo(); }
    else if (mod && (e.key.toLowerCase() === 'y' || (e.key.toLowerCase() === 'z' && e.shiftKey))) { e.preventDefault(); redo(); }
    else if (S.tab !== 'layout') return;
    else if ((e.key === 'Delete' || e.key === 'Backspace') && S.sel !== null) { e.preventDefault(); deleteButton(); }
    else if (mod && e.key.toLowerCase() === 'c' && S.sel !== null) copyButton();
    else if (mod && e.key.toLowerCase() === 'v') pasteButton();
    else if (mod && e.key.toLowerCase() === 'd' && S.sel !== null) { e.preventDefault(); duplicateButton(); }
    else if (e.key === 'Escape') { S.sel = null; renderStage(); renderInspector(); }
    else if (e.key.startsWith('Arrow') && S.sel !== null) {
      e.preventDefault();
      const { cols, rows } = gridOf(page());
      let i = S.sel;
      if (e.key === 'ArrowLeft') i = Math.max(0, i - 1);
      if (e.key === 'ArrowRight') i = Math.min(cols * rows - 1, i + 1);
      if (e.key === 'ArrowUp') i = Math.max(0, i - cols);
      if (e.key === 'ArrowDown') i = Math.min(cols * rows - 1, i + cols);
      if (e.shiftKey) { moveButton(S.sel, i); } else { S.sel = i; renderStage(); renderInspector(); }
    }
  });
}

function renderAll() {
  renderConn();
  renderPages();
  renderStage();
  renderInspector();
  if (S.tab === 'settings') renderSettings();
}

function renderConn() {
  const ip = (S.server.addresses || [])[0] || 'this-pc';
  fill($('#conn'), 'Tablets connect to ', h('b', null, ip + ' : ' + S.server.port));
}

// ------------------------------------------------------------------ save / import / export
async function save() {
  if (!S.dirty) return;
  const cfg = clone(S.cfg);
  cfg.pages.forEach(trimButtons);
  try {
    const r = await api('PUT', '/api/config', cfg);
    S.server.version = r.version;
    markDirty(false);
    toast('Saved – Tablets will update in a few seconds', 'ok');
    if (r.needRestart) showRestartBanner();
  } catch (e) {
    toast('Not saved: ' + e.message, 'bad');
  }
}

function showRestartBanner() {
  const b = $('#banner');
  b.hidden = false;
  b.className = 'banner';
  b.replaceChildren(
    h('span', null, '⚠ The agent port changed. Restart WallKeys to start listening on the new port (update each tablet\'s settings too).'),
    h('button', { class: 'small', onclick: restartAgent }, 'Restart now'));
}

async function restartAgent() {
  const port = S.cfg.agent.port;
  try { await api('POST', '/api/restart'); } catch (_) { /* expected as it exits */ }
  fill($('#banner'), h('span', null, 'Restarting…'));
  setTimeout(() => { location.href = `http://127.0.0.1:${port}/editor/#k=${encodeURIComponent(S.key)}`; }, 2500);
}

function exportLayout() {
  const blob = new Blob([JSON.stringify(S.cfg, null, 2)], { type: 'application/json' });
  const a = h('a', { href: URL.createObjectURL(blob), download: 'wallkeys-layout.json' });
  document.body.append(a); a.click(); a.remove();
}

async function importLayout(e) {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f) return;
  try {
    const data = JSON.parse(await f.text());
    if (!Array.isArray(data.pages) || !data.pages.length) throw new Error('file has no pages');
    change(() => {
      const agent = S.cfg.agent;
      S.cfg = data;
      S.cfg.agent = agent; // keep this PC's port/token
      S.cfg.pages.forEach(p => { p.buttons = p.buttons || []; if (!p.id) p.id = slugify(p.name || 'page'); });
      S.pageIdx = 0; S.sel = null;
    });
    toast(`Imported ${data.pages.length} page(s). Review, then Save.`, 'ok');
  } catch (err) {
    toast('Import failed: ' + err.message, 'bad');
  }
}

// ------------------------------------------------------------------ pages sidebar
function renderPages() {
  const list = h('div', { class: 'page-list' });
  pages().forEach((p, i) => {
    const n = (p.buttons || []).filter(b => !isEmptyBtn(b)).length;
    const item = h('div', {
      class: 'page-item' + (i === S.pageIdx ? ' active' : ''),
      onclick: () => { S.pageIdx = i; S.sel = null; renderPages(); renderStage(); renderInspector(); },
    }, h('span', { class: 'name' }, p.name || p.id), i === 0 ? h('span', { class: 'start-badge' }, 'start') : null,
      h('span', { class: 'count' }, n));
    // drop a button onto a page to move it there
    item.addEventListener('dragover', e => { if (S.drag !== null && i !== S.pageIdx) { e.preventDefault(); item.classList.add('drop'); } });
    item.addEventListener('dragleave', () => item.classList.remove('drop'));
    item.addEventListener('drop', e => { e.preventDefault(); item.classList.remove('drop'); moveToPage(S.drag, i); });
    list.append(item);
  });

  const p = page();
  const g = gridOf(p);
  const det = h('details', { class: 'page-settings', open: S.pageSettingsOpen ? true : undefined,
    ontoggle: e => { S.pageSettingsOpen = e.target.open; } },
    h('summary', null, 'Page settings'),
    h('div', { class: 'field' }, h('label', null, 'Name'),
      h('input', { type: 'text', value: p.name || '', oninput: e => typed(() => { p.name = e.target.value; }, 'grid'), onchange: () => renderPages() })),
    h('div', { class: 'field' }, h('label', null, 'Page ID (used by “Go to page” buttons)'),
      h('input', { type: 'text', class: 'mono', value: p.id, onchange: e => renamePage(p, e.target.value) })),
    h('div', { class: 'row' },
      h('div', { class: 'field grow' }, h('label', null, 'Columns'),
        h('input', { type: 'number', min: 1, max: 10, value: p.columns || '', placeholder: String(g.cols),
          onchange: e => change(() => { setOpt(p, 'columns', e.target.value); }) })),
      h('div', { class: 'field grow' }, h('label', null, 'Rows'),
        h('input', { type: 'number', min: 1, max: 8, value: p.rows || '', placeholder: String(g.rows),
          onchange: e => change(() => { setOpt(p, 'rows', e.target.value); }) }))),
    h('p', { class: 'help' }, 'Leave blank to use the default grid from Settings.'),
    h('div', { class: 'row', style: { flexWrap: 'wrap' } },
      h('button', { class: 'small', disabled: S.pageIdx === 0, onclick: () => movePage(-1) }, '↑ Move up'),
      h('button', { class: 'small', disabled: S.pageIdx === pages().length - 1, onclick: () => movePage(1) }, '↓ Move down'),
      h('button', { class: 'small danger', disabled: pages().length === 1, onclick: deletePage }, 'Delete')));
  fill($('#pagesPanel'),
    h('h3', null, 'Pages'),
    list,
    h('div', { class: 'row', style: { marginTop: '10px' } },
      h('button', { class: 'small grow', onclick: addPage }, '+ Add page'),
      h('button', { class: 'small', title: 'Duplicate page', onclick: duplicatePage }, '⧉')),
    det,
    libraryPanel());
}

// ------------------------------------------------------------------ key library
function libraryPanel() {
  const q = S.libQuery.trim().toLowerCase();
  const items = PRESETS.filter(p => (S.libCat === 'All' || p.cat === S.libCat) &&
    (!q || (p.label + ' ' + p.cat + ' ' + (p.tile || '')).toLowerCase().includes(q)));
  const groups = [];
  for (const p of items) {
    let g = groups.find(x => x.cat === p.cat);
    if (!g) groups.push(g = { cat: p.cat, items: [] });
    g.items.push(p);
  }
  const search = h('input', { type: 'text', placeholder: 'Search keys', value: S.libQuery,
    oninput: e => { S.libQuery = e.target.value; const pos = e.target.selectionStart; renderPages(); const n = $('#libSearch'); n.focus(); n.setSelectionRange(pos, pos); } });
  search.id = 'libSearch';
  return h('div', { class: 'library' },
    h('div', { class: 'lib-head' }, h('h3', null, 'Key library'), h('span', { class: 'help', style: { margin: 0 } }, 'Drag or click')),
    search,
    h('div', { class: 'lib-cats' }, PRESET_CATS.map(c => h('span', {
      class: 'chip' + (S.libCat === c ? ' on' : ''), onclick: () => { S.libCat = c; renderPages(); },
    }, c))),
    groups.length ? groups.map(g => [
      h('div', { class: 'lib-group' }, g.cat),
      h('div', { class: 'lib-grid' }, g.items.map(presetTile)),
    ]) : h('p', { class: 'help' }, 'No keys match.'));
}

function presetTile(p) {
  const t = theme();
  const el = h('div', {
    class: 'lib-key' + ((t.style || 'raised') === 'raised' ? ' raised' : ''), draggable: 'true',
    title: describe(p.action) + (p.tile ? ' · live ' + p.tile : '') + (p.hint ? ' — ' + p.hint : ''),
    style: { background: p.color || t.button || '#2b2d42', color: p.text || t.text || '#fff' },
    onclick: () => addPreset(p, null),
  },
  p.tile ? h('span', { class: 'lib-badge' }, 'Live') : (p.confirm ? h('span', { class: 'lib-badge' }, '2-tap') : null),
  h('span', { class: 'ic' }, p.icon), h('span', { class: 'lb' }, p.label));
  el.addEventListener('dragstart', e => { S.dragPreset = p.id; e.dataTransfer.effectAllowed = 'copy'; e.dataTransfer.setData('text/plain', 'preset:' + p.id); });
  el.addEventListener('dragend', () => { S.dragPreset = null; });
  return el;
}

function buttonFromPreset(p) {
  const b = { label: p.label, icon: p.icon };
  if (p.color) b.color = p.color;
  if (p.text) b.text_color = p.text;
  if (p.tile) b.tile = p.tile;
  if (p.confirm) b.confirm = true;
  if (p.action) b.action = clone(p.action);
  if (b.action && b.action.type === 'page' && !b.action.page) {
    b.action.page = (pages().find((x, i) => i !== S.pageIdx) || pages()[0]).id;
  }
  return b;
}

function addPreset(p, slot) {
  const { cols, rows } = gridOf(page());
  if (slot === null) {
    if (S.sel !== null && isEmptyBtn(btnAt(S.sel))) slot = S.sel;
    else for (let i = 0; i < cols * rows; i++) if (isEmptyBtn(btnAt(i))) { slot = i; break; }
  }
  if (slot === null) { toast('This page is full – drag the key onto a button to replace it, or add a page', 'bad'); return; }
  change(() => { ensureSlot(slot)[slot] = buttonFromPreset(p); S.sel = slot; });
  if (p.needs) toast(p.needs + ' on the right →');
  else if (p.hint) toast(p.hint);
}

function setOpt(o, k, v) { const n = parseInt(v, 10); if (n > 0) o[k] = n; else delete o[k]; }

function addPage() {
  change(() => {
    const name = 'Page ' + (pages().length + 1);
    pages().push({ id: slugify(name), name, buttons: [] });
    S.pageIdx = pages().length - 1; S.sel = null;
  });
  setTimeout(() => { const el = $('#pagesPanel input[type=text]'); el && el.select(); }, 0);
}
function duplicatePage() {
  change(() => {
    const p = clone(page());
    p.name = (p.name || p.id) + ' copy';
    p.id = slugify(p.name);
    pages().splice(S.pageIdx + 1, 0, p);
    S.pageIdx++; S.sel = null;
  });
}
function deletePage() {
  const p = page();
  if (!confirm(`Delete page “${p.name || p.id}” and its ${(p.buttons || []).filter(b => !isEmptyBtn(b)).length} buttons?`)) return;
  change(() => { pages().splice(S.pageIdx, 1); S.pageIdx = Math.max(0, S.pageIdx - 1); S.sel = null; });
}
function movePage(d) {
  change(() => {
    const ps = pages(), i = S.pageIdx, j = i + d;
    [ps[i], ps[j]] = [ps[j], ps[i]];
    S.pageIdx = j;
  });
}
function renamePage(p, raw) {
  const id = String(raw).trim().toLowerCase().replace(/[^a-z0-9_-]+/g, '-');
  if (!id || id === p.id) { renderPages(); return; }
  if (id === 'back' || pages().some(x => x !== p && x.id === id)) { toast(`Page ID “${id}” is taken`, 'bad'); renderPages(); return; }
  change(() => { renamePageRefs(p.id, id); p.id = id; });
}

// ------------------------------------------------------------------ stage (tablet preview)
function iconSrc(name) {
  return /^https?:\/\//.test(name) ? name : `/icons/${encodeURIComponent(name)}?k=${encodeURIComponent(S.key)}`;
}

function renderStage() {
  const p = page();
  const { cols, rows } = gridOf(p);
  const t = theme();
  const grid = h('div', { class: 'grid', style: { gridTemplateColumns: `repeat(${cols}, 1fr)`, gridTemplateRows: `repeat(${rows}, 1fr)` } });
  for (let i = 0; i < cols * rows; i++) grid.append(renderCell(btnAt(i), i, t));

  const extra = (p.buttons || []).slice(cols * rows).filter(b => !isEmptyBtn(b)).length;
  const sel = S.sel !== null && !isEmptyBtn(btnAt(S.sel));
  fill($('#stage'),
    h('div', { class: 'stage-toolbar' },
      h('span', { class: 'hint' }, 'Click a square to add or edit a button · drag to rearrange · drop onto a page to move it there'),
      h('button', { class: 'small', disabled: !sel, onclick: copyButton, title: 'Ctrl+C' }, 'Copy'),
      h('button', { class: 'small', disabled: !S.clip || S.sel === null, onclick: pasteButton, title: 'Ctrl+V' }, 'Paste'),
      h('button', { class: 'small', disabled: !sel, onclick: duplicateButton, title: 'Ctrl+D' }, 'Duplicate'),
      h('button', { class: 'small danger', disabled: !sel, onclick: deleteButton, title: 'Delete' }, 'Delete')),
    h('div', { class: 'device' },
      h('div', { class: 'screen', style: { background: t.background || '#101014', '--tab': t.text || '#fff' } },
        h('div', { class: 'screen-top' },
          pages().map((pg, i) => h('span', {
            class: 'screen-tab' + (i === S.pageIdx ? ' sel' : ''),
            onclick: () => { S.pageIdx = i; S.sel = null; renderPages(); renderStage(); renderInspector(); },
          }, pg.name || pg.id)),
          h('span', { class: 'screen-status' }, '● Connected')),
        grid)),
    extra ? h('div', { class: 'overflow-note' }, `⚠ ${extra} button(s) on this page don't fit the ${cols}×${rows} grid and won't show on the tablet. Increase the grid size.`) : null,
  );
}

function renderCell(b, i, t) {
  if (isEmptyBtn(b)) {
    const c = h('div', { class: 'cell empty' + (S.sel === i ? ' selected' : ''), onclick: () => addButtonAt(i), title: 'Add a button' }, '+');
    dropTarget(c, i);
    return c;
  }
  const color = b.color || t.button || '#2b2d42';
  const txt = b.text_color || t.text || '#ffffff';
  const kind = kindOf(b.action);
  const remote = b.action && b.action.type === 'pc' && b.action.pc;
  const badge = (b.confirm ? '✋ ' : '') + (b.tile && kind === 'none' ? 'live' : remote ? '🖥️ ' + pcName(b.action.pc).slice(0, 10) : ({ ha: '🏠', obs: '🎬', page: '📄', multi: '⚡', none: '' }[kind] ?? '💻'));
  const c = h('div', {
    class: 'cell filled' + (S.sel === i ? ' selected' : '') + ((t.style || 'raised') === 'raised' ? ' raised' : ''), draggable: 'true',
    style: { background: color, color: txt, outline: b.state_entity ? `2px solid ${b.on_color || t.on || '#f9c74f'}55` : '' },
    onclick: () => { S.sel = i; renderStage(); renderInspector(); },
    title: describe(b.action),
  },
  h('span', { class: 'badge' }, badge),
  b.tile ? [h('span', { class: 'tile-ic' }, b.icon || ''), h('span', { class: 'tile-val' }, TILE_SAMPLE[b.tile] || '—')]
    : (b.image ? h('img', { src: iconSrc(b.image), alt: '' }) : (b.icon ? h('span', { class: 'ic' }, b.icon) : null)),
  b.label ? h('span', { class: 'lb' }, b.label) : null,
  b.tile && PC_TILES.includes(b.tile) && b.tile !== 'uptime' && b.tile !== 'gpu_temp'
    ? h('span', { class: 'tile-bar' }, h('span', { style: { width: (parseInt(TILE_SAMPLE[b.tile], 10) || 50) + '%', background: b.on_color || t.on || '#f9c74f' } })) : null,
  b.show_state ? h('span', { class: 'stl' }, 'state') : null);
  c.addEventListener('dragstart', e => { S.drag = i; c.classList.add('dragging'); e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', String(i)); });
  c.addEventListener('dragend', () => { S.drag = null; c.classList.remove('dragging'); });
  dropTarget(c, i);
  return c;
}

function dropTarget(el, i) {
  el.addEventListener('dragover', e => { if (S.drag !== null || S.dragPreset) { e.preventDefault(); el.classList.add('dragover'); } });
  el.addEventListener('dragleave', () => el.classList.remove('dragover'));
  el.addEventListener('drop', e => {
    e.preventDefault(); el.classList.remove('dragover');
    if (S.dragPreset) {
      const p = PRESETS.find(x => x.id === S.dragPreset);
      S.dragPreset = null;
      if (p) addPreset(p, i);
      return;
    }
    if (S.drag !== null && S.drag !== i) moveButton(S.drag, i);
  });
}

function moveButton(from, to) {
  change(() => {
    const bs = ensureSlot(Math.max(from, to));
    [bs[from], bs[to]] = [bs[to], bs[from]];
    S.sel = to;
  });
}
function moveToPage(from, pageIdx) {
  if (from === null) return;
  change(() => {
    const b = page().buttons[from];
    page().buttons[from] = {};
    const target = pages()[pageIdx];
    target.buttons = target.buttons || [];
    const { cols, rows } = gridOf(target);
    let slot = target.buttons.findIndex(isEmptyBtn);
    if (slot === -1 || slot >= cols * rows) slot = Math.min(target.buttons.length, cols * rows - 1);
    while (target.buttons.length <= slot) target.buttons.push({});
    if (!isEmptyBtn(target.buttons[slot])) target.buttons.splice(slot, 0, b); else target.buttons[slot] = b;
    S.pageIdx = pageIdx; S.sel = slot;
  });
  toast('Moved to page “' + (pages()[pageIdx].name || pages()[pageIdx].id) + '”');
}
function addButtonAt(i) {
  change(() => {
    ensureSlot(i)[i] = { label: 'New button', icon: '⭐', action: { type: 'pc', action: 'hotkey', keys: '' } };
    S.sel = i;
  });
  setTimeout(() => { const el = $('#inspector input[data-focus=label]'); el && el.select(); }, 0);
}
function deleteButton() {
  if (S.sel === null || isEmptyBtn(btnAt(S.sel))) return;
  change(() => { page().buttons[S.sel] = {}; });
}
function copyButton() {
  if (S.sel === null || isEmptyBtn(btnAt(S.sel))) return;
  S.clip = clone(btnAt(S.sel));
  toast('Copied “' + (S.clip.label || 'button') + '”');
  renderStage();
}
function pasteButton() {
  if (!S.clip || S.sel === null) return;
  change(() => { ensureSlot(S.sel)[S.sel] = clone(S.clip); });
}
function duplicateButton() {
  if (S.sel === null || isEmptyBtn(btnAt(S.sel))) return;
  const { cols, rows } = gridOf(page());
  let slot = -1;
  for (let j = S.sel + 1; j < cols * rows; j++) if (isEmptyBtn(btnAt(j))) { slot = j; break; }
  if (slot === -1) for (let j = 0; j < S.sel; j++) if (isEmptyBtn(btnAt(j))) { slot = j; break; }
  if (slot === -1) { toast('No empty square on this page', 'bad'); return; }
  change(() => { ensureSlot(slot)[slot] = clone(btnAt(S.sel)); S.sel = slot; });
}

// ------------------------------------------------------------------ action helpers
const PC_KINDS = ['hotkey', 'text', 'launch', 'url', 'shell', 'power'];
const POWER_OPS = [['shutdown', 'Shut down'], ['restart', 'Restart'], ['sleep', 'Sleep'], ['hibernate', 'Hibernate'],
  ['lock', 'Lock'], ['signout', 'Sign out'], ['monitor_off', 'Turn screens off']];
const linkedPCs = () => S.cfg.pcs || [];
const thisPCName = () => S.server.hostname || 'This PC';
function pcName(id) {
  if (!id) return thisPCName();
  const p = linkedPCs().find(x => x.id === id);
  return p ? (p.name || p.id) : id + ' (missing)';
}
function keepPC(prev, next) {
  if (next && next.type === 'pc' && prev && prev.type === 'pc' && prev.pc) next.pc = prev.pc;
  return next;
}
function runOnField(a) {
  if (!linkedPCs().length && !a.pc) return null;
  return F('Run on', h('select', { onchange: e => change(() => { if (e.target.value) a.pc = e.target.value; else delete a.pc; }) },
    h('option', { value: '' }, '💻 ' + thisPCName() + ' (this PC)'),
    linkedPCs().map(p => h('option', { value: p.id, selected: a.pc === p.id ? true : undefined }, '🖥️ ' + (p.name || p.id))),
    a.pc && !linkedPCs().some(p => p.id === a.pc) ? h('option', { value: a.pc, selected: true }, a.pc + ' (not linked)') : null));
}

function kindOf(a) {
  if (!a || !a.type) return 'none';
  if (a.type === 'pc') return a.action || 'hotkey';
  return a.type;
}
function newAction(kind) {
  const firstOther = (pages().find((p, i) => i !== S.pageIdx) || pages()[0]).id;
  return ({
    none: null,
    hotkey: { type: 'pc', action: 'hotkey', keys: '' },
    text: { type: 'pc', action: 'text', text: '' },
    launch: { type: 'pc', action: 'launch', path: '' },
    url: { type: 'pc', action: 'url', url: 'https://' },
    shell: { type: 'pc', action: 'shell', command: '' },
    power: { type: 'pc', action: 'power', op: 'shutdown' },
    ha: { type: 'ha', service: '', data: {} },
    obs: { type: 'obs', request: 'SetCurrentProgramScene', data: { sceneName: '' } },
    page: { type: 'page', page: firstOther },
    multi: { type: 'multi', steps: [] },
    delay: { type: 'delay', ms: 500 },
  })[kind];
}
function describe(a) {
  const k = kindOf(a);
  if (a && a.type === 'pc' && a.pc) return describeBase(a, k) + ' on ' + pcName(a.pc);
  return describeBase(a, k);
}
function describeBase(a, k) {
  switch (k) {
    case 'none': return 'No action';
    case 'hotkey': return 'Press ' + (a.keys || '(no keys)');
    case 'text': return 'Type text';
    case 'launch': return 'Open ' + (a.path || '…');
    case 'url': return 'Open ' + (a.url || '…');
    case 'shell': return 'Run ' + (a.command || '…');
    case 'power': return ((POWER_OPS.find(o => o[0] === a.op) || [0, a.op])[1]) + ' PC';
    case 'ha': return 'Home Assistant: ' + (a.service || '…') + (a.data && a.data.entity_id ? ' ' + a.data.entity_id : '');
    case 'obs': return 'OBS: ' + (a.request || '…');
    case 'page': return a.page === 'back' ? 'Go back' : 'Go to page ' + a.page;
    case 'multi': return `Macro (${(a.steps || []).length} steps)`;
    case 'delay': return `Wait ${a.ms} ms`;
  }
  return k;
}
function needsCountdown(a) {
  let yes = false;
  walkActions(a, x => { if (x.type === 'pc' && (x.action === 'hotkey' || x.action === 'text')) yes = true; });
  return yes;
}

// ------------------------------------------------------------------ inspector
function renderInspector() {
  const ins = $('#inspector');
  const b = S.sel !== null ? btnAt(S.sel) : null;
  if (S.sel === null || isEmptyBtn(b)) {
    fill(ins, h('div', { class: 'empty-insp' },
      h('div', { class: 'big' }, '👆'),
      h('h3', null, 'No button selected'),
      h('p', null, 'Click an empty square in the preview to create a button, or click an existing one to edit it.'),
      h('h3', null, 'Shortcuts'),
      h('p', { class: 'help', style: { margin: 0 } },
        h('span', { class: 'kbd' }, 'Ctrl+S'), ' save · ', h('span', { class: 'kbd' }, 'Ctrl+Z'), ' undo · ',
        h('span', { class: 'kbd' }, 'Ctrl+C / V / D'), ' copy, paste, duplicate · ', h('span', { class: 'kbd' }, 'Del'), ' delete · ',
        h('span', { class: 'kbd' }, 'Arrows'), ' select · ', h('span', { class: 'kbd' }, 'Shift+Arrows'), ' move')));
    return;
  }
  const t = theme();

  const iconPrev = h('div', { class: 'icon-preview' },
    b.image ? h('img', { src: iconSrc(b.image) }) : (b.icon || ''));

  fill(ins,
    h('h3', null, 'Appearance'),
    h('div', { class: 'field' }, h('label', null, 'Label'),
      h('input', { type: 'text', 'data-focus': 'label', value: b.label || '', placeholder: 'Shown under the icon',
        oninput: e => typed(() => { b.label = e.target.value; }) })),
    h('div', { class: 'field' }, h('label', null, 'Icon'),
      h('div', { class: 'row' }, iconPrev,
        h('input', { type: 'text', class: 'grow', value: b.icon || '', placeholder: 'Emoji or short text', disabled: !!b.image,
          oninput: e => typed(() => { b.icon = e.target.value; iconPrev.textContent = e.target.value; }) }),
        h('button', { class: 'small', 'data-pop': '1', onclick: e => emojiPopover(e.currentTarget, b) }, '😀'),
        h('button', { class: 'small', 'data-pop': '1', onclick: e => imagePopover(e.currentTarget, b) }, 'Image…'))),
    b.image ? h('div', { class: 'chips' }, h('span', { class: 'chip', onclick: () => change(() => { delete b.image; }) }, '✕ Remove image (' + b.image + ')')) : null,
    h('div', { class: 'field' }, h('label', null, 'Button color'),
      h('div', { class: 'row' },
        h('input', { type: 'color', value: normHex(b.color || t.button || '#2b2d42'), oninput: e => typed(() => { b.color = e.target.value; }) }),
        swatches(b.color, c => change(() => { b.color = c; })))),
    h('div', { class: 'field' }, h('label', null, 'Text color'),
      h('div', { class: 'row' },
        h('input', { type: 'color', value: normHex(b.text_color || '#ffffff'), oninput: e => typed(() => { b.text_color = e.target.value; }) }),
        h('span', { class: 'chips', style: { margin: 0 } },
          h('span', { class: 'chip', onclick: () => change(() => { delete b.text_color; }) }, 'White'),
          h('span', { class: 'chip', onclick: () => change(() => { b.text_color = '#111111'; }) }, 'Dark')))),

    h('div', { class: 'section' }),
    h('h3', null, 'Live data'),
    tileEditor(b),
    h('div', { class: 'section' }),
    h('h3', null, 'When pressed'),
    actionEditor(b, 'action', 0),
    b.action ? h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: !!b.confirm,
      onchange: e => change(() => { if (e.target.checked) b.confirm = true; else delete b.confirm; }) }),
    'Require a second tap to confirm (good for power keys)') : null,

    b.action && b.action.type === 'ha' ? stateLightEditor(b) : null,

    h('div', { class: 'insp-actions' },
      h('button', { class: 'primary', onclick: () => testAction(b.action) }, '▶ Test'),
      h('button', { class: 'small', onclick: duplicateButton }, 'Duplicate'),
      h('button', { class: 'small danger', onclick: deleteButton }, 'Delete button')),
  );
}

function tileEditor(b) {
  const out = [F('Show on the key', h('select', { onchange: e => change(() => { if (e.target.value) b.tile = e.target.value; else { delete b.tile; delete b.tile_pc; } }) },
    TILE_KINDS.map(([v, l]) => h('option', { value: v, selected: (b.tile || '') === v ? true : undefined }, l))))];
  if (b.tile && PC_TILES.includes(b.tile) && linkedPCs().length) {
    out.push(F('Stats from', h('select', { onchange: e => change(() => { if (e.target.value) b.tile_pc = e.target.value; else delete b.tile_pc; }) },
      h('option', { value: '' }, '💻 ' + thisPCName() + ' (this PC)'),
      linkedPCs().map(p => h('option', { value: p.id, selected: b.tile_pc === p.id ? true : undefined }, '🖥️ ' + (p.name || p.id))))));
  }
  if (b.tile === 'weather' && !(S.cfg.weather && S.cfg.weather.lat !== undefined)) {
    out.push(h('div', { class: 'warn-box' }, 'Set your location in Settings → Weather.'));
  }
  if (b.tile) out.push(h('p', { class: 'help' }, 'The value updates live on the tablet. The key can still have an action too.'));
  return out;
}

function normHex(c) {
  if (/^#[0-9a-f]{6}$/i.test(c)) return c;
  if (/^#[0-9a-f]{3}$/i.test(c)) return '#' + [...c.slice(1)].map(x => x + x).join('');
  if (/^#[0-9a-f]{8}$/i.test(c)) return '#' + c.slice(3); // Android #AARRGGBB
  return '#2b2d42';
}

function swatches(current, pick) {
  return h('div', { class: 'swatches grow' }, PALETTE.map(c =>
    h('span', { class: 'swatch' + (normHex(current || '') === c ? ' on' : ''), style: { background: c }, title: c, onclick: () => pick(c) })));
}

/** Renders the editor for holder[prop] (an action object). */
function actionEditor(holder, prop, depth) {
  const a = holder[prop];
  const kind = kindOf(a);
  const kinds = depth === 0 ? KINDS : STEP_KINDS;
  const wrap = h('div');
  if (depth === 0) {
    wrap.append(h('div', { class: 'field' }, h('label', null, 'Action'),
      kindSelect(kinds, kind, k => change(() => { holder[prop] = keepPC(holder[prop], newAction(k)); if (!holder[prop]) delete holder[prop]; if (k !== 'ha') { delete holder.state_entity; delete holder.show_state; } }))));
  }
  wrap.append(...actionFields(a, kind, depth));
  return wrap;
}

function kindSelect(kinds, kind, onPick) {
  return h('select', { onchange: e => onPick(e.target.value) },
    kinds.map(([k, label]) => h('option', { value: k, selected: k === kind ? true : undefined }, label)));
}

function F(label, input, help) {
  return h('div', { class: 'field' }, label ? h('label', null, label) : null, input, help ? h('div', { class: 'help', style: { margin: '2px 0 0' } }, help) : null);
}

function actionFields(a, kind, depth) {
  const out = actionFieldsBase(a, kind, depth);
  if (PC_KINDS.includes(kind)) out.unshift(runOnField(a));
  return out;
}

function actionFieldsBase(a, kind, depth) {
  switch (kind) {
    case 'none': return [h('p', { class: 'help' }, 'This button does nothing yet — handy as a label or spacer.')];

    case 'hotkey': {
      const input = h('input', { type: 'text', class: 'mono grow', value: a.keys || '', placeholder: 'e.g. ctrl+shift+m',
        oninput: e => typed(() => { a.keys = e.target.value.toLowerCase(); }) });
      const rec = h('button', { class: 'small record-btn', onclick: () => recordKeys(rec, input, a) }, '⏺ Record');
      return [
        F('Keys', h('div', { class: 'row' }, input, rec)),
        h('div', { class: 'chips' }, KEY_PICKS.map(([l, k]) => h('span', { class: 'chip', onclick: () => change(() => { a.keys = k; }) }, l))),
        h('p', { class: 'help' }, 'Combine with ', h('code', null, '+'), ': ctrl, shift, alt, win, a–z, 0–9, f1–f24, enter, esc, tab, space, arrows, media_play_pause, volume_up… ',
          'Tip: bind ', h('code', null, 'f13'), '–', h('code', null, 'f24'), ' in apps like Discord or OBS — no real keyboard has them, so they never clash.'),
        F('Hold for (ms, optional)', h('input', { type: 'number', min: 0, max: 5000, value: a.hold_ms || '', placeholder: '0',
          oninput: e => typed(() => { setOpt(a, 'hold_ms', e.target.value); }) })),
      ];
    }

    case 'text':
      return [F('Text to type', h('textarea', { rows: 4, value: a.text || '', placeholder: 'Typed into whatever window has focus. New lines press Enter.',
        oninput: e => typed(() => { a.text = e.target.value; }) }))];

    case 'launch': {
      const path = h('input', { type: 'text', class: 'mono grow', value: a.path || '', placeholder: 'C:\\Program Files\\App\\app.exe',
        oninput: e => typed(() => { a.path = e.target.value; }) });
      return [
        F('Program, shortcut, file, folder or URI', h('div', { class: 'row' }, path,
          a.pc ? null : h('button', { class: 'small', onclick: () => browse(a, path) }, 'Browse…'))),
        h('div', { class: 'chips' }, LAUNCH_PICKS.map(([l, p]) => h('span', { class: 'chip', onclick: () => change(() => { a.path = p; }) }, l))),
        F('Arguments (one per line)', h('textarea', { rows: 2, value: (a.args || []).join('\n'),
          oninput: e => typed(() => { const v = e.target.value.split('\n').filter(x => x.trim() !== ''); if (v.length) a.args = v; else delete a.args; }) })),
        F('Start in folder (optional)', h('input', { type: 'text', class: 'mono', value: a.cwd || '',
          oninput: e => typed(() => { if (e.target.value) a.cwd = e.target.value; else delete a.cwd; }) }), '%USERPROFILE% style variables work.'),
      ];
    }

    case 'url':
      return [F('Web address', h('input', { type: 'url', value: a.url || '', oninput: e => typed(() => { a.url = e.target.value; }) }),
        'Opens in the default browser on the PC.')];

    case 'shell':
      return [
        S.cfg.agent && S.cfg.agent.allow_shell ? null : h('div', { class: 'warn-box' }, 'Shell commands are turned off. Enable “Allow shell commands” in Settings for this to work.'),
        F('Command (runs with cmd.exe)', h('textarea', { rows: 2, value: a.command || '', placeholder: 'ipconfig /flushdns',
          oninput: e => typed(() => { a.command = e.target.value; }) })),
        F('Start in folder (optional)', h('input', { type: 'text', class: 'mono', value: a.cwd || '',
          oninput: e => typed(() => { if (e.target.value) a.cwd = e.target.value; else delete a.cwd; }) })),
        h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: !!a.show_window,
          onchange: e => change(() => { if (e.target.checked) a.show_window = true; else delete a.show_window; }) }), 'Show the console window'),
      ];

    case 'power':
      return [
        F('What to do', h('select', { onchange: e => change(() => { a.op = e.target.value; }) },
          POWER_OPS.map(([v, l]) => h('option', { value: v, selected: a.op === v ? true : undefined }, l)))),
        ['shutdown', 'sleep', 'hibernate'].includes(a.op) ? h('p', { class: 'help' },
          'With “Sleep with PC” on (Settings → Tablet display), tablets go dark when the PC turns off and wake when it’s back.') : null,
      ];

    case 'ha': return haFields(a);
    case 'obs': return obsFields(a);

    case 'page':
      return [F('Page', h('select', { onchange: e => change(() => { a.page = e.target.value; }) },
        h('option', { value: 'back', selected: a.page === 'back' ? true : undefined }, '↩ Back (previous page)'),
        pages().map(p => h('option', { value: p.id, selected: a.page === p.id ? true : undefined }, p.name || p.id))))];

    case 'delay':
      return [F('Wait (milliseconds)', h('input', { type: 'number', min: 0, max: 60000, step: 100, value: a.ms ?? 500,
        oninput: e => typed(() => { a.ms = Math.max(0, parseInt(e.target.value, 10) || 0); }) }))];

    case 'multi': return multiFields(a, depth);
  }
  return [h('p', { class: 'help' }, 'Unknown action type — edit config.json directly.')];
}

// ---- Home Assistant
function datalist(id, items) {
  return h('datalist', { id }, items.map(it => typeof it === 'string'
    ? h('option', { value: it })
    : h('option', { value: it.entity_id, label: (it.name ? it.name + ' · ' : '') + it.state })));
}

async function loadHA(force) {
  const ha = S.cfg.homeassistant || {};
  if (!ha.url || !ha.token) { S.ha.error = 'Set the Home Assistant URL and token in Settings.'; return; }
  if ((S.ha.loaded || S.ha.loading) && !force) return;
  S.ha.loading = true;
  try {
    const r = await api('POST', '/api/ha/entities', ha);
    S.ha = { entities: r.entities || [], services: r.services || [], loaded: true, error: '' };
  } catch (e) {
    S.ha = { entities: [], services: [], loaded: false, error: e.message };
  }
}

function haFields(a) {
  a.data = a.data || {};
  const domain = (a.data.entity_id || '').split('.')[0];
  const status = h('div', { class: 'help' });
  const setStatus = () => {
    status.textContent = S.ha.error ? '⚠ ' + S.ha.error
      : S.ha.loaded ? `${S.ha.entities.length} entities loaded from Home Assistant.` : 'Loading entities…';
  };
  setStatus();
  if (!S.ha.loaded && !S.ha.error && !S.ha.loading) loadHA().then(() => { renderInspector(); });

  const extra = clone(a.data); delete extra.entity_id;
  const extraTa = h('textarea', { rows: 3, class: 'mono', value: Object.keys(extra).length ? JSON.stringify(extra, null, 2) : '',
    placeholder: '{ "brightness_pct": 50 }',
    oninput: e => {
      const v = e.target.value.trim();
      try {
        const parsed = v ? JSON.parse(v) : {};
        typed(() => { const id = a.data.entity_id; a.data = parsed; if (id) a.data.entity_id = id; });
        e.target.style.borderColor = '';
      } catch (_) { e.target.style.borderColor = 'var(--danger)'; }
    } });

  const svcChips = domain ? ['toggle', 'turn_on', 'turn_off'].map(s =>
    h('span', { class: 'chip', onclick: () => change(() => { a.service = domain + '.' + s; }) }, domain + '.' + s)) : [];
  return [
    F('Entity', h('div', null,
      h('input', { type: 'text', class: 'mono', list: 'ha-entities', value: a.data.entity_id || '', placeholder: 'light.office',
        oninput: e => typed(() => { if (e.target.value) a.data.entity_id = e.target.value; else delete a.data.entity_id; }),
        onchange: e => {
          const d = e.target.value.split('.')[0];
          if (d && !a.service) change(() => { a.service = (d === 'scene' || d === 'script' ? d + '.turn_on' : d + '.toggle'); });
          else renderInspector();
        } }),
      datalist('ha-entities', S.ha.entities))),
    h('div', { class: 'row', style: { marginTop: '-6px', marginBottom: '8px' } }, status,
      h('button', { class: 'small', onclick: () => { S.ha.loaded = false; S.ha.error = ''; loadHA(true).then(renderInspector); } }, 'Refresh')),
    F('Service', h('div', null,
      h('input', { type: 'text', class: 'mono', list: 'ha-services', value: a.service || '', placeholder: 'light.toggle',
        oninput: e => typed(() => { a.service = e.target.value; }) }),
      datalist('ha-services', S.ha.services))),
    svcChips.length ? h('div', { class: 'chips' }, svcChips) : null,
    F('Extra service data (JSON, optional)', extraTa),
  ];
}

function stateLightEditor(b) {
  const ent = b.action.data && b.action.data.entity_id;
  const on = !!b.state_entity;
  return h('div', null,
    h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: on, disabled: !ent && !on,
      onchange: e => change(() => { if (e.target.checked) b.state_entity = ent; else { delete b.state_entity; delete b.show_state; delete b.on_color; } }) }),
    'Light up the button while the entity is on'),
    on ? h('div', { style: { paddingLeft: '24px' } },
      F('Watch entity', h('input', { type: 'text', class: 'mono', list: 'ha-entities', value: b.state_entity,
        oninput: e => typed(() => { b.state_entity = e.target.value; }) })),
      h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: !!b.show_state,
        onchange: e => change(() => { if (e.target.checked) b.show_state = true; else delete b.show_state; }) }), 'Show the state text (on / off / playing)'),
      F('“On” highlight color', h('div', { class: 'row' },
        h('input', { type: 'color', value: normHex(b.on_color || theme().on || '#f9c74f'), oninput: e => typed(() => { b.on_color = e.target.value; }) }),
        h('span', { class: 'help', style: { margin: 0 } }, 'Counts as on: ', (b.on_states || ['on', 'playing', 'open']).join(', ')))),
    ) : null);
}

// ---- OBS
async function loadOBS(force) {
  const o = S.cfg.obs || {};
  if (!o.host) { S.obs.error = 'Set the OBS host in Settings.'; return; }
  if ((S.obs.loaded || S.obs.loading) && !force) return;
  S.obs.loading = true;
  try {
    const r = await api('POST', '/api/obs/lists', o);
    S.obs = { scenes: r.scenes || [], inputs: r.inputs || [], loaded: true, error: '' };
  } catch (e) {
    S.obs = { scenes: [], inputs: [], loaded: false, error: e.message };
  }
}

function obsFields(a) {
  const preset = OBS_REQ.find(r => r[0] === a.request);
  const mode = preset ? preset[0] : '__custom';
  const status = h('div', { class: 'help' }, S.obs.error ? '⚠ ' + S.obs.error
    : S.obs.loaded ? `${S.obs.scenes.length} scenes, ${S.obs.inputs.length} inputs loaded from OBS.` : 'Loading from OBS…');
  if (!S.obs.loaded && !S.obs.error && !S.obs.loading) loadOBS().then(() => { renderInspector(); });

  const out = [F('Command', h('select', {
    onchange: e => change(() => {
      const v = e.target.value;
      const p = OBS_REQ.find(r => r[0] === v);
      if (v === '__custom') { a.request = a.request && !preset ? a.request : 'GetVersion'; a.data = {}; return; }
      a.request = v;
      if (p[2] === 'scene') a.data = { sceneName: (a.data && a.data.sceneName) || S.obs.scenes[0] || '' };
      else if (p[2] === 'input') a.data = { inputName: (a.data && a.data.inputName) || '' };
      else delete a.data;
    }),
  }, OBS_REQ.map(([v, l]) => h('option', { value: v, selected: v === mode ? true : undefined }, l))))];

  if (preset && preset[2] === 'scene') {
    a.data = a.data || {};
    out.push(F('Scene', h('div', null,
      h('input', { type: 'text', list: 'obs-scenes', value: a.data.sceneName || '', placeholder: 'Exact scene name',
        oninput: e => typed(() => { a.data.sceneName = e.target.value; }) }),
      datalist('obs-scenes', S.obs.scenes))));
  } else if (preset && preset[2] === 'input') {
    a.data = a.data || {};
    out.push(F('Audio input', h('div', null,
      h('input', { type: 'text', list: 'obs-inputs', value: a.data.inputName || '', placeholder: 'e.g. Mic/Aux',
        oninput: e => typed(() => { a.data.inputName = e.target.value; }) }),
      datalist('obs-inputs', S.obs.inputs))));
  } else if (!preset) {
    out.push(
      F('Request type', h('input', { type: 'text', class: 'mono', value: a.request || '',
        oninput: e => typed(() => { a.request = e.target.value; }) }), 'Any OBS WebSocket v5 request, e.g. SetSceneItemEnabled.'),
      F('Request data (JSON)', h('textarea', { rows: 4, class: 'mono', value: a.data ? JSON.stringify(a.data, null, 2) : '',
        oninput: e => { try { const v = e.target.value.trim(); const d = v ? JSON.parse(v) : null; typed(() => { if (d) a.data = d; else delete a.data; }); e.target.style.borderColor = ''; } catch (_) { e.target.style.borderColor = 'var(--danger)'; } } })));
  }
  out.push(h('div', { class: 'row', style: { marginTop: '-6px', marginBottom: '10px' } }, status,
    h('button', { class: 'small', onclick: () => { S.obs.loaded = false; S.obs.error = ''; loadOBS(true).then(renderInspector); } }, 'Refresh')));
  return out;
}

// ---- Macro
function multiFields(a, depth) {
  a.steps = a.steps || [];
  const list = h('div', { class: 'steps' });
  a.steps.forEach((step, i) => {
    const k = kindOf(step);
    list.append(h('div', { class: 'step' },
      h('div', { class: 'step-head' },
        h('span', { class: 'step-num' }, i + 1),
        kindSelect(STEP_KINDS, k, nk => change(() => { a.steps[i] = keepPC(a.steps[i], newAction(nk)); })),
        h('button', { class: 'small', disabled: i === 0, title: 'Move up', onclick: () => change(() => { [a.steps[i - 1], a.steps[i]] = [a.steps[i], a.steps[i - 1]]; }) }, '↑'),
        h('button', { class: 'small', disabled: i === a.steps.length - 1, title: 'Move down', onclick: () => change(() => { [a.steps[i + 1], a.steps[i]] = [a.steps[i], a.steps[i + 1]]; }) }, '↓'),
        h('button', { class: 'small danger', title: 'Remove step', onclick: () => change(() => { a.steps.splice(i, 1); }) }, '✕')),
      actionFields(step, k, depth + 1)));
  });
  return [
    h('p', { class: 'help' }, 'Steps run in order. Mix PC, Home Assistant and OBS steps, with waits in between.'),
    list,
    h('div', { class: 'row', style: { marginBottom: '12px' } },
      h('select', { id: 'addStepKind' }, STEP_KINDS.map(([k, l]) => h('option', { value: k }, l))),
      h('button', { class: 'small', onclick: () => change(() => { a.steps.push(newAction($('#addStepKind').value)); }) }, '+ Add step')),
  ];
}

// ---- hotkey recorder
const CODE_MAP = {
  Escape: 'esc', Enter: 'enter', NumpadEnter: 'enter', Tab: 'tab', Space: 'space', Backspace: 'backspace', Delete: 'delete',
  Insert: 'insert', Home: 'home', End: 'end', PageUp: 'pageup', PageDown: 'pagedown', ArrowUp: 'up', ArrowDown: 'down',
  ArrowLeft: 'left', ArrowRight: 'right', PrintScreen: 'printscreen', Pause: 'pause', CapsLock: 'capslock',
  Minus: 'minus', Equal: 'equals', Comma: 'comma', Period: 'period', Slash: 'slash', Semicolon: 'semicolon',
  Quote: 'quote', BracketLeft: 'bracketleft', BracketRight: 'bracketright', Backslash: 'backslash', Backquote: 'backtick',
  NumpadMultiply: 'multiply', NumpadAdd: 'add', NumpadSubtract: 'subtract', NumpadDecimal: 'decimal', NumpadDivide: 'divide',
  MediaPlayPause: 'media_play_pause', MediaTrackNext: 'media_next', MediaTrackPrevious: 'media_prev', MediaStop: 'media_stop',
  AudioVolumeUp: 'volume_up', AudioVolumeDown: 'volume_down', AudioVolumeMute: 'volume_mute', ContextMenu: 'apps',
};
function codeToKey(code) {
  if (CODE_MAP[code]) return CODE_MAP[code];
  let m;
  if ((m = code.match(/^Key([A-Z])$/))) return m[1].toLowerCase();
  if ((m = code.match(/^Digit(\d)$/))) return m[1];
  if ((m = code.match(/^Numpad(\d)$/))) return 'num' + m[1];
  if ((m = code.match(/^F(\d{1,2})$/))) return 'f' + m[1];
  return null;
}
function recordKeys(btn, input, a) {
  if (S.recording) return;
  S.recording = true;
  btn.classList.add('recording');
  btn.textContent = 'Press keys…';
  input.value = '';
  const stop = () => {
    S.recording = false;
    document.removeEventListener('keydown', onKey, true);
    btn.classList.remove('recording');
    btn.textContent = '⏺ Record';
  };
  const onKey = e => {
    e.preventDefault(); e.stopPropagation();
    if (['Control', 'Shift', 'Alt', 'Meta', 'OS'].includes(e.key)) {
      input.value = [e.ctrlKey && 'ctrl', e.shiftKey && 'shift', e.altKey && 'alt', e.metaKey && 'win'].filter(Boolean).join('+') + '+…';
      return;
    }
    const k = codeToKey(e.code);
    if (!k) { toast('That key isn\'t supported — type it instead', 'bad'); stop(); return; }
    const combo = [e.ctrlKey && 'ctrl', e.shiftKey && 'shift', e.altKey && 'alt', e.metaKey && 'win', k].filter(Boolean).join('+');
    stop();
    change(() => { a.keys = combo; });
  };
  document.addEventListener('keydown', onKey, true);
  setTimeout(() => { if (S.recording) { stop(); input.value = a.keys || ''; } }, 8000);
}

async function browse(a, input) {
  try {
    const r = await api('POST', '/api/browse');
    if (r.path) change(() => { a.path = r.path; });
  } catch (e) { toast(e.message, 'bad'); input.focus(); }
}

// ---- test
async function testAction(a) {
  if (!a) { toast('This button has no action'); return; }
  if (needsCountdown(a)) {
    for (let n = 3; n > 0; n--) {
      toast(`Sending keys in ${n}… click the window you want them to go to`);
      await new Promise(r => setTimeout(r, 1000));
    }
  }
  try {
    await api('POST', '/api/test', {
      action: a, homeassistant: S.cfg.homeassistant || {}, obs: S.cfg.obs || {},
      allow_shell: !!(S.cfg.agent && S.cfg.agent.allow_shell),
      pcs: linkedPCs(),
    });
    toast('✓ ' + describe(a), 'ok');
  } catch (e) {
    toast('✕ ' + e.message, 'bad');
  }
}

// ------------------------------------------------------------------ popovers
function openPopover(anchor, content) {
  const pop = $('#popover');
  fill(pop, content);
  pop.hidden = false;
  const r = anchor.getBoundingClientRect();
  const w = pop.offsetWidth, ht = pop.offsetHeight;
  pop.style.left = Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w)) + 'px';
  pop.style.top = (r.bottom + ht + 8 > window.innerHeight ? Math.max(8, r.top - ht - 6) : r.bottom + 6) + 'px';
}
function closePopover() { $('#popover').hidden = true; }

function emojiPopover(anchor, b) {
  const box = h('div');
  for (const [cat, list] of Object.entries(EMOJI)) {
    box.append(h('div', { class: 'pop-title' }, cat),
      h('div', { class: 'emoji-grid' }, list.split(' ').map(e => h('button', {
        onclick: () => { closePopover(); change(() => { b.icon = e; delete b.image; }); },
      }, e))));
  }
  box.append(h('div', { class: 'help', style: { margin: '10px 2px 0' } }, 'More: press ', h('span', { class: 'kbd' }, 'Win + .'), ' in the icon box for the Windows emoji panel.'));
  openPopover(anchor, box);
}

let iconTarget = null;
function imagePopover(anchor, b) {
  iconTarget = b;
  const grid = h('div', { class: 'icon-grid' }, S.icons.map(name => h('div', {
    class: 'icon-tile', title: name,
    onclick: () => { closePopover(); change(() => { b.image = name; }); },
  }, h('img', { src: iconSrc(name) }),
  h('button', { class: 'del', title: 'Delete this image', onclick: async ev => {
    ev.stopPropagation();
    if (!confirm('Delete ' + name + ' from the icons folder?')) return;
    await api('DELETE', '/api/icons/' + encodeURIComponent(name));
    S.icons = await api('GET', '/api/icons');
    imagePopover(anchor, b);
  } }, '✕'))));
  openPopover(anchor, h('div', { style: { width: '360px' } },
    h('div', { class: 'pop-title' }, 'Your images'),
    S.icons.length ? grid : h('p', { class: 'help' }, 'No images yet. PNG with a transparent background looks best (128–256 px).'),
    h('div', { class: 'row', style: { marginTop: '10px' } },
      h('button', { class: 'small', onclick: () => $('#iconFile').click() }, '⬆ Upload image…'),
      h('button', { class: 'small', onclick: () => {
        const u = prompt('Image URL (http/https):');
        if (u) { closePopover(); change(() => { b.image = u.trim(); }); }
      } }, 'Use a URL…'))));
}

async function uploadIcon(e) {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f) return;
  try {
    const r = await api('POST', '/api/icons?name=' + encodeURIComponent(f.name), f);
    S.icons = await api('GET', '/api/icons');
    closePopover();
    if (iconTarget) change(() => { iconTarget.image = r.name; });
    toast('Uploaded ' + r.name, 'ok');
  } catch (err) { toast('Upload failed: ' + err.message, 'bad'); }
}

// ------------------------------------------------------------------ settings tab
function renderSettings() {
  const c = S.cfg;
  c.agent = c.agent || {}; c.grid = c.grid || {}; c.homeassistant = c.homeassistant || {}; c.obs = c.obs || {};
  const ag = c.agent, ha = c.homeassistant, obs = c.obs, t = theme();
  const ips = S.server.addresses || [];
  let showToken = false;
  const tokenV = h('span', { class: 'v' }, '•'.repeat(12));
  const setTok = () => { tokenV.textContent = showToken ? ag.token : '•'.repeat(12); };
  setTok();

  const haRes = h('div', { class: 'result' });
  const obsRes = h('div', { class: 'result' });
  const set = (o, k, conv = v => v) => e => typed(() => {
    o[k] = conv(e.target.type === 'checkbox' ? e.target.checked : e.target.value);
    if (o === ha) S.ha = { entities: [], services: [], loaded: false, error: '' };
    if (o === obs) S.obs = { scenes: [], inputs: [], loaded: false, error: '' };
  }, 'none');

  fill($('#tab-settings'), h('div', { class: 'settings-grid' },
    h('div', { class: 'card' },
      h('h2', null, '📱 Connect a tablet'),
      h('p', { class: 'sub' }, 'Easiest: open WallKeys on the tablet, tap this PC in the list, then click Allow when the prompt appears here. To connect by hand instead (⚙ → Enter address manually), use:'),
      h('div', { class: 'conn-big' }, h('div', { class: 'kv' },
        h('span', { class: 'k' }, 'IP address'), h('span', { class: 'v' }, ips.join('  or  ') || 'unknown'), h('span'),
        h('span', { class: 'k' }, 'Port'), h('span', { class: 'v' }, S.server.port), h('span'),
        h('span', { class: 'k' }, 'Token'), tokenV,
        h('span', { class: 'row' },
          h('button', { class: 'small', onclick: () => { showToken = !showToken; setTok(); } }, 'Show'),
          h('button', { class: 'small', onclick: () => { navigator.clipboard.writeText(ag.token); toast('Token copied'); } }, 'Copy')))),
      h('p', { class: 'help' }, 'Windows Firewall must allow inbound TCP ', h('code', null, S.server.port), ' on private networks. The first time Windows asks, click “Allow”.'),
      h('div', { class: 'row', style: { marginBottom: '14px' } },
        h('button', { class: 'small danger', onclick: () => {
          if (!confirm('Generate a new token? Every tablet will need the new token entered.')) return;
          const arr = new Uint8Array(18); crypto.getRandomValues(arr);
          change(() => { ag.token = btoa(String.fromCharCode(...arr)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); });
          toast('New token generated – click Save to apply');
        } }, 'Generate new token'))),

    h('div', { class: 'card' },
      h('h2', null, '🔲 Grid & look'),
      h('p', { class: 'sub' }, 'Defaults for every page (each page can override its grid in the Layout tab).'),
      h('div', { class: 'row' },
        F('Columns', h('input', { type: 'number', min: 1, max: 10, value: c.grid.columns || 5, oninput: set(c.grid, 'columns', v => Math.max(1, +v || 1)) })),
        F('Rows', h('input', { type: 'number', min: 1, max: 8, value: c.grid.rows || 3, oninput: set(c.grid, 'rows', v => Math.max(1, +v || 1)) }))),
      h('div', { class: 'row' },
        F('Background', h('input', { type: 'color', value: normHex(t.background || '#101014'), oninput: set(t, 'background') })),
        F('Default button', h('input', { type: 'color', value: normHex(t.button || '#2b2d42'), oninput: set(t, 'button') })),
        F('“On” highlight', h('input', { type: 'color', value: normHex(t.on || '#f9c74f'), oninput: set(t, 'on') }))),
      F('Home Assistant state refresh (seconds)', h('input', { type: 'number', min: 1, max: 60, value: c.state_poll_seconds || 3,
        oninput: set(c, 'state_poll_seconds', v => Math.max(1, +v || 3)) }))),

    h('div', { class: 'card' },
      h('h2', null, '🏠 Home Assistant'),
      h('p', { class: 'sub' }, 'Tablets call Home Assistant directly. Create a token in Home Assistant under your profile → Security → Long-lived access tokens.'),
      F('URL', h('input', { type: 'url', value: ha.url || '', placeholder: 'http://homeassistant.local:8123', oninput: set(ha, 'url') }),
        'Use an address the tablets can reach (an IP is safest).'),
      F('Long-lived access token', h('input', { type: 'password', class: 'mono', value: ha.token || '', oninput: set(ha, 'token') })),
      h('div', { class: 'row', style: { marginBottom: '12px' } }, h('button', { class: 'small', onclick: async () => {
        haRes.className = 'result'; haRes.textContent = 'Testing…';
        await loadHA(true);
        haRes.className = 'result ' + (S.ha.error ? 'bad' : 'ok');
        haRes.textContent = S.ha.error ? '✕ ' + S.ha.error : `✓ Connected – ${S.ha.entities.length} entities`;
      } }, 'Test connection')),
      haRes),

    h('div', { class: 'card' },
      h('h2', null, '🎬 OBS Studio'),
      h('p', { class: 'sub' }, 'In OBS: Tools → WebSocket Server Settings → Enable. Tablets connect to OBS directly.'),
      h('div', { class: 'row' },
        h('div', { class: 'grow' }, F('Host / IP', h('input', { type: 'text', value: obs.host || '', placeholder: ips[0] || '192.168.1.50', oninput: set(obs, 'host') }),
          'The PC\'s LAN IP — not localhost.')),
        h('div', { style: { width: '110px' } }, F('Port', h('input', { type: 'number', value: obs.port || 4455, oninput: set(obs, 'port', v => +v || 4455) })))),
      F('Password', h('input', { type: 'password', value: obs.password || '', oninput: set(obs, 'password') })),
      h('div', { class: 'row', style: { marginBottom: '12px' } },
        ips[0] && !obs.host ? h('button', { class: 'small', onclick: () => { change(() => { obs.host = ips[0]; }); renderSettings(); } }, 'Use this PC (' + ips[0] + ')') : null,
        h('button', { class: 'small', onclick: async () => {
          obsRes.className = 'result'; obsRes.textContent = 'Testing…';
          await loadOBS(true);
          obsRes.className = 'result ' + (S.obs.error ? 'bad' : 'ok');
          obsRes.textContent = S.obs.error ? '✕ ' + S.obs.error : `✓ Connected – scenes: ${S.obs.scenes.join(', ') || 'none'}`;
        } }, 'Test connection')),
      obsRes),

    themeCard(),
    displayCard(),
    weatherCard(),
    otherPCsCard(),

    h('div', { class: 'card' },
      h('h2', null, '💻 This PC'),
      h('div', { class: 'toggle-row' },
        h('div', null, h('div', null, 'Start with Windows'), h('div', { class: 'help', style: { margin: 0 } }, 'Runs in the tray when you sign in.')),
        h('input', { type: 'checkbox', checked: !!S.server.autostart, onchange: async e => {
          try { const r = await api('POST', '/api/autostart', { enabled: e.target.checked }); S.server.autostart = r.autostart; toast(r.autostart ? 'Will start with Windows' : 'Won\'t start with Windows', 'ok'); }
          catch (err) { e.target.checked = !e.target.checked; toast(err.message, 'bad'); }
        } })),
      h('div', { class: 'toggle-row' },
        h('div', null, h('div', null, 'Allow shell commands'), h('div', { class: 'help', style: { margin: 0 } }, 'Lets “Run command” buttons execute cmd.exe commands. Anyone with the token could run commands — keep the token private.')),
        h('input', { type: 'checkbox', checked: !!ag.allow_shell, onchange: e => change(() => { ag.allow_shell = e.target.checked; }) })),
      h('div', { class: 'row' },
        h('div', { style: { width: '130px' } }, F('Agent port', h('input', { type: 'number', min: 1, max: 65535, value: ag.port || 8765, onchange: e => change(() => { ag.port = +e.target.value || 8765; }) }))),
        h('div', { class: 'grow help', style: { marginTop: '6px' } }, 'Changing the port needs a restart and new settings on each tablet.')),
      F('Layout file', h('div', { class: 'row' },
        h('input', { type: 'text', class: 'mono grow', value: S.server.configPath || '', readonly: true }),
        h('button', { class: 'small', onclick: () => api('POST', '/api/open-folder') }, 'Open folder')),
        'You can also edit this file by hand — changes are picked up automatically. Build ' + (S.server.build || '') + '.'),
    ),
  ));
}

// ------------------------------------------------------------------ themes, display, weather
function themeCard() {
  const t = theme();
  const current = THEMES.find(x => x.background === t.background && x.button === t.button && x.on === t.on);
  return h('div', { class: 'card' },
    h('h2', null, '🎨 Theme'),
    h('p', { class: 'sub' }, 'Colours for every tablet. Buttons with their own colour keep it.'),
    h('div', { class: 'theme-grid' }, THEMES.map(th => h('div', {
      class: 'theme-swatch' + (current && current.id === th.id ? ' on' : ''), title: th.name,
      onclick: () => { change(() => { Object.assign(theme(), { background: th.background, button: th.button, on: th.on, text: th.text, style: th.style }); }); },
    },
    h('div', { class: 'theme-prev', style: { background: th.background } },
      [0, 1, 2, 3].map(i => h('span', { style: { background: i === 1 ? th.on : th.button, boxShadow: th.style === 'raised' ? 'inset 0 -3px 0 rgba(0,0,0,.35)' : 'none' } }))),
    h('div', { class: 'theme-name' }, th.name)))),
    h('div', { class: 'row', style: { margin: '14px 0 2px' } },
      h('div', { class: 'grow' }, F('Key style', h('select', { onchange: e => change(() => { t.style = e.target.value; }) },
        h('option', { value: 'raised', selected: (t.style || 'raised') === 'raised' ? true : undefined }, 'Raised (3D)'),
        h('option', { value: 'flat', selected: t.style === 'flat' ? true : undefined }, 'Flat')))),
      F('Text', h('input', { type: 'color', value: normHex(t.text || '#ffffff'), oninput: e => typed(() => { t.text = e.target.value; }, 'none') }))));
}

function displayCard() {
  const d = S.cfg.display || (S.cfg.display = {});
  return h('div', { class: 'card' },
    h('h2', null, '🌙 Tablet display'),
    h('p', { class: 'sub' }, 'Tablets can follow this PC: dark when it shuts down or sleeps, awake again when WallKeys starts back up.'),
    h('div', { class: 'toggle-row' },
      h('div', null, h('div', null, 'Sleep with PC'), h('div', { class: 'help', style: { margin: 0 } }, 'Turns the tablet screen off while this PC is unreachable.')),
      h('input', { type: 'checkbox', checked: !!d.sleep_with_pc, onchange: e => change(() => { d.sleep_with_pc = e.target.checked; }) })),
    d.sleep_with_pc ? [
      F('Go dark after the PC has been unreachable for (seconds)', h('input', { type: 'number', min: 10, max: 600, value: d.sleep_after_seconds || 30,
        oninput: e => typed(() => { d.sleep_after_seconds = Math.max(10, +e.target.value || 30); }, 'none') })),
      h('div', { class: 'toggle-row' },
        h('div', null, h('div', null, 'Wake-on-LAN button'), h('div', { class: 'help', style: { margin: 0 } }, 'Shows “Turn on PC” on the dark screen. Needs Wake-on-LAN enabled in the PC’s BIOS and network adapter.')),
        h('input', { type: 'checkbox', checked: d.wol !== false, onchange: e => change(() => { d.wol = e.target.checked; }) })),
      h('p', { class: 'help' }, 'Turn on Start with Windows so the tablet wakes as soon as you sign in.'),
    ] : null);
}

function weatherCard() {
  const w = S.cfg.weather || {};
  const res = h('div', { class: 'result' });
  const results = h('div');
  const q = h('input', { type: 'text', placeholder: 'City, e.g. Chicago', value: w.name || '' });
  const search = async () => {
    res.className = 'result'; res.textContent = 'Searching…'; fill(results);
    try {
      const r = await fetch('https://geocoding-api.open-meteo.com/v1/search?count=6&language=en&format=json&name=' + encodeURIComponent(q.value.trim()));
      const data = await r.json();
      const list = data.results || [];
      res.textContent = list.length ? 'Pick your location:' : 'No matches.';
      fill(results, list.map(p => h('div', { class: 'pc-row', style: { cursor: 'pointer' }, onclick: () => {
        change(() => { S.cfg.weather = { name: p.name, lat: p.latitude, lon: p.longitude, units: (S.cfg.weather && S.cfg.weather.units) || 'fahrenheit' }; });
        toast('Weather location: ' + p.name, 'ok');
      } }, '📍 ', h('div', { class: 'grow' }, p.name, h('div', { class: 'help', style: { margin: 0 } }, [p.admin1, p.country].filter(Boolean).join(', '))))));
    } catch (e) { res.className = 'result bad'; res.textContent = 'Search failed: ' + e.message; }
  };
  q.addEventListener('keydown', e => { if (e.key === 'Enter') search(); });
  return h('div', { class: 'card' },
    h('h2', null, '⛅ Weather'),
    h('p', { class: 'sub' }, 'For Weather keys. Tablets fetch it from Open-Meteo (free, no account).'),
    w.lat !== undefined ? h('p', { class: 'help' }, `Current: ${w.name || ''} (${(+w.lat).toFixed(2)}, ${(+w.lon).toFixed(2)})`) : null,
    h('div', { class: 'row', style: { marginBottom: '10px' } }, h('div', { class: 'grow' }, q), h('button', { class: 'small', onclick: search }, 'Search')),
    res, results,
    F('Units', h('select', { onchange: e => change(() => { S.cfg.weather = Object.assign(S.cfg.weather || {}, { units: e.target.value }); }) },
      h('option', { value: 'fahrenheit', selected: (w.units || 'fahrenheit') === 'fahrenheit' ? true : undefined }, '°F'),
      h('option', { value: 'celsius', selected: w.units === 'celsius' ? true : undefined }, '°C'))));
}

// ------------------------------------------------------------------ other PCs
const pcStatus = {};      // id -> {ok, error}
let linkState = null;     // null | {phase:'scan'|'found'|'pair'|'manual', ...}

function checkPCs() {
  for (const p of linkedPCs()) {
    if (pcStatus[p.id] && pcStatus[p.id].pending) continue;
    pcStatus[p.id] = { pending: true };
    api('POST', '/api/pcs/check', p).then(r => { pcStatus[p.id] = r; }, e => { pcStatus[p.id] = { ok: false, error: e.message }; })
      .then(() => { if (S.tab === 'settings') refreshPCCard(); });
  }
}
function refreshPCCard() {
  const old = $('#pcCard');
  if (old) old.replaceWith(otherPCsCard(true));
}

function otherPCsCard(noCheck) {
  if (!noCheck) checkPCs();
  const list = linkedPCs();
  const usage = id => { let n = 0; for (const p of pages()) for (const b of p.buttons || []) walkActions(b && b.action, x => { if (x.pc === id) n++; }); return n; };
  return h('div', { class: 'card', id: 'pcCard' },
    h('h2', null, '🖥️ Other PCs'),
    h('p', { class: 'sub' }, 'Link other PCs running WallKeys.exe (e.g. a streaming PC). Then pick “Run on” for any PC button. Tablets talk to each PC directly.'),
    list.length ? h('div', { class: 'pc-list' }, list.map(p => {
      const st = pcStatus[p.id] || {};
      const dot = st.pending || st.ok === undefined ? 'var(--muted)' : st.ok ? 'var(--ok)' : 'var(--danger)';
      return h('div', { class: 'pc-row' },
        h('span', { class: 'dot', style: { background: dot } }),
        h('div', { class: 'grow' },
          h('input', { type: 'text', value: p.name || p.id, title: 'Display name', oninput: e => typed(() => { p.name = e.target.value; }, 'none') }),
          h('div', { class: 'help', style: { margin: '4px 0 0' } },
            `${p.host}:${p.port || 8765} · id “${p.id}” · ${usage(p.id)} button(s)` + (st.ok === false ? ' · ⚠ ' + st.error : st.ok ? ' · online' : ''))),
        h('button', { class: 'small danger', onclick: () => {
          const n = usage(p.id);
          if (!confirm(`Unlink ${p.name || p.id}?` + (n ? ` ${n} button(s) still point at it and will stop working.` : ''))) return;
          change(() => { S.cfg.pcs = linkedPCs().filter(x => x !== p); if (!S.cfg.pcs.length) delete S.cfg.pcs; });
        } }, 'Unlink'));
    })) : null,
    linkPanel());
}

function linkPanel() {
  const st = linkState;
  if (!st) {
    return h('div', { class: 'row', style: { margin: '4px 0 14px' } },
      h('button', { class: 'small', onclick: () => startScan() }, '+ Add a PC'),
      h('button', { class: 'small', onclick: () => { linkState = { phase: 'manual' }; refreshPCCard(); } }, 'Add manually…'));
  }
  const cancel = h('button', { class: 'small', onclick: () => { linkState = null; refreshPCCard(); } }, 'Cancel');
  if (st.phase === 'scan') return h('div', { class: 'link-box' }, h('p', { class: 'help', style: { margin: 0 } }, 'Searching the network for PCs running WallKeys…'), cancel);
  if (st.phase === 'found') {
    const known = new Set(linkedPCs().map(p => p.host));
    const rows = st.found.filter(f => !known.has(f.host));
    return h('div', { class: 'link-box' },
      rows.length ? rows.map(f => h('div', { class: 'pc-row' },
        h('span', null, '🖥️'),
        h('div', { class: 'grow' }, h('div', null, f.name), h('div', { class: 'help', style: { margin: 0 } }, `${f.host}:${f.port}`)),
        f.pairing ? h('button', { class: 'small primary', onclick: () => startLink(f) }, 'Link')
          : h('button', { class: 'small', onclick: () => { linkState = { phase: 'manual', host: f.host, port: f.port }; refreshPCCard(); } }, 'Link with token…')))
        : h('p', { class: 'help', style: { margin: '0 0 10px' } }, 'No other PCs found. Install and start WallKeys.exe on the other PC (and allow it through its firewall), or add it manually.'),
      h('div', { class: 'row' }, h('button', { class: 'small', onclick: () => startScan() }, 'Search again'), cancel));
  }
  if (st.phase === 'pair') {
    return h('div', { class: 'link-box' },
      h('div', null, `Click `, h('b', null, 'Allow'), ` on `, h('b', null, st.pc.name), ` — the prompt there shows this code:`),
      h('div', { class: 'code small-code' }, st.code || '····'),
      h('p', { class: st.error ? 'result bad' : 'help', style: { margin: '0 0 10px' } }, st.error || 'Waiting for approval…'),
      cancel);
  }
  // manual
  const hostI = h('input', { type: 'text', class: 'mono', value: st.host || '', placeholder: '192.168.1.60' });
  const portI = h('input', { type: 'number', value: st.port || 8765 });
  const tokI = h('input', { type: 'password', class: 'mono', placeholder: 'Token from that PC’s Settings' });
  const res = h('div', { class: 'result' });
  return h('div', { class: 'link-box' },
    h('div', { class: 'row' }, h('div', { class: 'grow' }, F('Host / IP', hostI)), h('div', { style: { width: '100px' } }, F('Port', portI))),
    F('Token', tokI), res,
    h('div', { class: 'row', style: { marginBottom: '6px' } },
      h('button', { class: 'small primary', onclick: async () => {
        const pc = { host: hostI.value.trim(), port: +portI.value || 8765, token: tokI.value.trim() };
        res.className = 'result'; res.textContent = 'Checking…';
        try {
          const r = await api('POST', '/api/pcs/check', pc);
          if (!r.ok) throw new Error(r.error || 'not reachable');
          addLinkedPC(r.name || pc.host, pc.host, pc.port, pc.token);
        } catch (e) { res.className = 'result bad'; res.textContent = '✕ ' + e.message; }
      } }, 'Check & add'), cancel));
}

async function startScan() {
  linkState = { phase: 'scan' }; refreshPCCard();
  try {
    const found = await api('POST', '/api/pcs/scan', { port: 8765 });
    if (linkState && linkState.phase === 'scan') { linkState = { phase: 'found', found }; refreshPCCard(); }
  } catch (e) { toast(e.message, 'bad'); linkState = null; refreshPCCard(); }
}

async function startLink(f) {
  const st = linkState = { phase: 'pair', pc: f };
  refreshPCCard();
  try {
    const r = await api('POST', '/api/pcs/pair', { host: f.host, port: f.port });
    st.code = r.code; refreshPCCard();
    const until = Date.now() + 180000;
    while (linkState === st && Date.now() < until) {
      await new Promise(res => setTimeout(res, 1500));
      const s = await api('POST', '/api/pcs/pair-status', { host: f.host, port: f.port, id: r.id });
      if (s.status === 'approved') { addLinkedPC(f.name, f.host, s.port || f.port, s.token); return; }
      if (s.status === 'denied' || s.status === 'expired') throw new Error(s.status === 'denied' ? 'Denied on ' + f.name : 'The request expired');
    }
    if (linkState === st) throw new Error('Timed out waiting for approval');
  } catch (e) {
    if (linkState === st) { st.error = '✕ ' + e.message; refreshPCCard(); }
  }
}

function addLinkedPC(name, host, port, token) {
  let base = String(name).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'pc';
  let id = base, n = 2;
  while (linkedPCs().some(p => p.id === id)) id = base + '-' + n++;
  const existing = linkedPCs().find(p => p.host === host && (p.port || 8765) === port);
  change(() => {
    S.cfg.pcs = S.cfg.pcs || [];
    if (existing) { existing.token = token; existing.name = existing.name || name; }
    else S.cfg.pcs.push({ id, name, host, port, token });
  });
  linkState = null;
  save();
  toast(`✓ Linked ${name}. Pick it under “Run on” for any PC button.`, 'ok');
  refreshPCCard();
}

// ------------------------------------------------------------------ activity tab
let actTimer = null;
async function renderActivity() {
  clearTimeout(actTimer);
  if (S.tab !== 'activity') return;
  let rows = [];
  try { rows = await api('GET', '/api/activity'); } catch (_) { /* ignore */ }
  fill($('#tab-activity'),
    h('h3', { style: { maxWidth: '1100px', margin: '0 auto 12px' } }, 'Recent button presses (live)'),
    rows.length ? h('table', { class: 'act' },
      h('thead', null, h('tr', null, h('th', null, 'Time'), h('th', null, 'From'), h('th', null, 'Action'), h('th', null, 'Result'))),
      h('tbody', null, rows.map(r => h('tr', null,
        h('td', null, r.time), h('td', null, r.source), h('td', null, r.what),
        h('td', null, h('span', { class: 'dot', style: { background: r.ok ? 'var(--ok)' : 'var(--danger)' } }), r.ok ? 'OK' : r.error)))))
      : h('p', { class: 'help', style: { textAlign: 'center', marginTop: '60px' } }, 'Nothing yet. Press a PC button on a tablet and it will show up here. (Home Assistant and OBS buttons go straight from the tablet, so they don\'t appear.)'));
  actTimer = setTimeout(renderActivity, 2500);
}

boot();
