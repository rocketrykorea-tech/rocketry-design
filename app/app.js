// SPDX-License-Identifier: GPL-3.0-or-later
// The screens of the iOS app, with the same structure and texts as the Android app (DesignActivity,
// MotorPicker, FinEditor, ExamplesScreen, CompanyPage). All calculations are made by the engine.
'use strict';

// ---- The app around the page: the iOS app (AppController.swift), the Windows app (work/windows/RocketryDesign.cs)
// or a web browser. "?test" gives the checks (ui-check.js) a browser that only pretends to open and save.

const host = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.rocketry;
const windows = !host && window.chrome && window.chrome.webview;
const testing = new URLSearchParams(location.search).has('test');
const browser = {
  load: () => {
    const kept = sessionStorage.getItem('kept');
    const chosen = new URLSearchParams(location.search).get('lang') || sessionStorage.getItem('language');
    return { languages: chosen ? [chosen] : navigator.languages, version: 'test', kept: kept ? JSON.parse(kept) : null };
  },
  keep: data => { sessionStorage.setItem('kept', JSON.stringify(data.design)); return true; },
  language: data => { sessionStorage.setItem('language', data.tag); return true; },
  open: () => browser.nextFile || null,
  save: data => { browser.saved = data; return true; },
  link: data => { browser.opened = data.url; return !browser.noApps; }
};

/** The Windows app answers each message with {id, result} or {id, error}. */
const asked = new Map();
let lastAsk = 0;
if (windows) {
  windows.addEventListener('message', event => {
    const answer = event.data, waiting = asked.get(answer && answer.id);
    if (!waiting) { if (answer && answer.file) window.rocketryOpenFile(answer.file); return; }
    asked.delete(answer.id);
    if (answer.error) waiting.reject(new Error(answer.error)); else waiting.resolve(answer.result);
  });
}
const askWindows = message => new Promise((resolve, reject) => {
  const id = ++lastAsk;
  asked.set(id, { resolve, reject });
  windows.postMessage({ id, ...message });
});

/** In a web browser: the design and the language stay in this browser; files are chosen and saved by the person. */
const LARGEST_FILE = 8 * 1024 * 1024;
const store = {
  get: key => { try { return localStorage.getItem('rocketry.' + key); } catch { return null; } },
  set: (key, value) => { try { localStorage.setItem('rocketry.' + key, value); return true; } catch { return false; } }
};
const toBase64 = bytes => {
  let text = '';
  for (let i = 0; i < bytes.length; i += 0x8000) text += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(text);
};
const fromBase64 = text => Uint8Array.from(atob(text), c => c.charCodeAt(0));
const web = {
  load: () => {
    const chosen = new URLSearchParams(location.search).get('lang') || store.get('language');
    let kept = null;
    try { kept = JSON.parse(store.get('kept')); } catch { /* none */ }
    const version = document.querySelector('meta[name=version]');
    return { languages: chosen ? [chosen, ...navigator.languages] : navigator.languages, version: version ? version.content : 'web', platform: 'Web', kept };
  },
  keep: data => store.set('kept', JSON.stringify(data.design)),
  language: data => {
    store.set('language', data.tag);
    // The language in the address would win over the new choice.
    const address = new URL(location.href);
    if (address.searchParams.has('lang')) { address.searchParams.delete('lang'); history.replaceState(null, '', address); }
    return true;
  },
  open: () => new Promise(resolve => {
    const input = h('input', { type: 'file', accept: '.ork,application/octet-stream,application/zip,text/xml' });
    input.addEventListener('cancel', () => resolve(null));
    input.addEventListener('change', async () => {
      const file = input.files[0];
      if (!file) { resolve(null); return; }
      if (file.size > LARGEST_FILE) { resolve({ error: 'large' }); return; }
      try { resolve({ data: toBase64(new Uint8Array(await file.arrayBuffer())) }); } catch { resolve({ error: 'read' }); }
    });
    input.click();
  }),
  save: async data => {
    const blob = new Blob([fromBase64(data.data)], { type: 'application/octet-stream' });
    if (window.showSaveFilePicker) {
      let handle;
      try {
        handle = await showSaveFilePicker({ suggestedName: data.name, types: [{ description: 'OpenRocket (ORK)', accept: { 'application/octet-stream': ['.ork'] } }] });
      } catch (error) {
        if (error.name === 'AbortError') return false;
        throw error;
      }
      const writer = await handle.createWritable();
      await writer.write(blob);
      await writer.close();
      return true;
    }
    // Other browsers save it where they save downloads.
    const link = h('a', { href: URL.createObjectURL(blob), download: data.name });
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 60000);
    return true;
  },
  link: data => {
    if (!/^(https:|tel:|mailto:)/.test(data.url)) return false;
    // With noopener the browser gives no window back, so there is nothing to check.
    if (data.url.startsWith('https:')) window.open(data.url, '_blank', 'noopener');
    else h('a', { href: data.url }).click();
    return true;
  }
};

/** Asks the app: load, keep, language, open, save or link. */
const ask = async (action, data = {}) => host ? host.postMessage({ action, ...data })
  : windows ? askWindows({ action, ...data }) : (testing ? browser : web)[action](data);

/** A web page that can be installed works offline too (sw.js, only in the web version). */
if (!host && !windows && !testing && 'serviceWorker' in navigator && document.querySelector('link[rel=manifest]')) {
  addEventListener('load', () => navigator.serviceWorker.register('sw.js').catch(error => console.error('No offline use', error)));
  // An installed web app can be chosen to open ORK files (file_handlers in the manifest).
  if ('launchQueue' in window) {
    launchQueue.setConsumer(async parameters => {
      const handle = parameters.files && parameters.files[0];
      if (!handle) return;
      try {
        const file = await handle.getFile();
        window.rocketryOpenFile(file.size > LARGEST_FILE ? { error: 'large' } : { data: toBase64(new Uint8Array(await file.arrayBuffer())) });
      } catch (error) { window.rocketryOpenFile({ error: 'read' }); }
    });
  }
}

// ---- Engine and texts

let info = null;

function call(command, ...args) {
  const answer = JSON.parse(rocketryEngine([command, ...args].map(a => String(a).replaceAll('\u0001', '')).join('\u0001')));
  if (answer.error !== undefined) throw new Error(answer.error);
  return answer;
}

/** Korean and English are written here, the other languages are in work/android/l10n/texts.tsv. */
function tr(english, korean) {
  if (info.language === 'ko') return korean;
  const text = english.trim();
  return Object.hasOwn(info.texts, text) ? english.replace(text, () => info.texts[text]) : english;
}

// On Android, these two come from the system.
const SYSTEM = { ko: ['취소', '확인'], en: ['Cancel', 'OK'], ja: ['キャンセル', 'OK'], 'zh-Hans': ['取消', '好'],
  es: ['Cancelar', 'Aceptar'], fr: ['Annuler', 'OK'], de: ['Abbrechen', 'OK'] };
const cancelText = () => SYSTEM[info.language][0];
const okText = () => SYSTEM[info.language][1];

const fixed = (value, digits) => value === null ? '–' : value.toFixed(digits);
const millimeters = meters => meters === null ? '–' : (meters * 1000).toFixed(1) + ' mm';
const measured = (value, unit) => value === null ? '–' : `${value.toFixed(2)} ${unit}`.trim();

// ---- Building blocks

/** An element: h('div.card', {onclick}, children…). Texts are always set as text, never as HTML. */
function h(tag, ...rest) {
  const [name, ...classes] = tag.split('.');
  const element = document.createElement(name);
  if (classes.length) element.className = classes.join(' ');
  if (name === 'button') element.type = 'button';
  for (const item of rest.flat(Infinity)) {
    if (item === null || item === undefined || item === false) continue;
    if (item instanceof Node) element.append(item);
    else if (typeof item === 'object') {
      for (const [key, value] of Object.entries(item)) {
        if (key.startsWith('on')) element.addEventListener(key.slice(2), value);
        else if (key.startsWith('aria-') || key === 'role' || key === 'for') element.setAttribute(key, value);
        else element[key] = value;
      }
    } else element.append(String(item));
  }
  return element;
}

/** An icon from icons.js (made from the Android app's icons). */
function icon(name, width, height) {
  const source = ICONS[name];
  if (!source) throw new Error('No icon ' + name);
  const holder = document.createElement('template');
  holder.innerHTML = `<svg viewBox="0 0 ${source.w} ${source.h}" aria-hidden="true">${source.body}</svg>`;
  const svg = holder.content.firstChild;
  svg.setAttribute('width', width || source.w);
  svg.setAttribute('height', height || width || source.h);
  return svg;
}

const partIcon = (name, width = 50) => { const svg = icon('part_' + name, width, width * 0.8); svg.classList.add('part-icon'); return svg; };
const button = (text, kind, onclick, image) => h('button.button.' + kind, { onclick }, image && icon(image, 22), h('span', text));
const iconButton = (image, label, onclick) => h('button.icon', { onclick, 'aria-label': label }, icon(image, 24));
const tool = (image, label, onclick) => h('button.tool', { onclick }, icon(image, 24), h('span', label));
const metric = (name, value, more, big) => h(big ? 'div.metric.big' : 'div.metric', h('span.dim', name), h('b', value), more && h('span.dim', more));
const fact = (name, value) => h('div.fact', h('span', name), h('span', value));

/** A full-screen page over the tabs; returns its content. */
function openScreen(title, fixedContent, back) {
  const before = document.activeElement;
  const content = h(fixedContent ? 'div.content.fixed' : 'div.content');
  const close = () => { screen.remove(); if (before && before.isConnected) before.focus({ preventScroll: true }); };
  const leave = () => { if (back) back(close); else close(); };
  const name = h('h2.grow', title);
  const backButton = iconButton('ic_back', tr('Back to the previous screen', '이전 화면으로'), leave);
  const screen = h('div.screen', { role: 'dialog', 'aria-modal': 'true', 'aria-label': title }, h('div.row', backButton, name), content);
  document.body.append(screen);
  backButton.focus({ preventScroll: true });
  return { content, close, leave, screen };
}

/** A small window. actions: [text, what to do]; the first one is also done by tapping outside. */
function openSheet(children, actions) {
  const before = document.activeElement;
  const close = () => { shade.remove(); if (before && before.isConnected) before.focus({ preventScroll: true }); };
  const buttons = actions.map(([text, action]) => button(text, 'plain', () => { close(); if (action) action(); }));
  const sheet = h('div.sheet', { role: 'dialog', 'aria-modal': 'true', tabIndex: -1 }, h('div.body', children), h('div.actions', buttons));
  const shade = h('div.shade', { onclick: event => { if (event.target === shade) buttons[0].click(); } }, sheet);
  document.body.append(shade);
  sheet.focus({ preventScroll: true });
  return close;
}

// ---- State

const TABS = ['design', 'parts', 'launch', 'company'];
let S = null;                     // the engine's last snapshot
let tab = 'design', detail = false;
let flight = null, previous = null, stale = false;
let dirty = false, busy = false, refused = null;
let ui = {};

function say(text, bad) {
  ui.status.textContent = text;
  ui.status.classList.toggle('bad', !!bad);
}

const fail = error => say(tr('Could not complete. ', '완료하지 못했습니다. ') + (error && error.message || error), true);

/** Runs a long task after the screen has shown that the app is busy. The engine blocks the page. */
function job(message, task, done) {
  if (busy) return;
  refused = null;
  commitPending();
  if (refused) { fail(fieldMessage(refused)); return; }
  busy = true;
  say(message);
  controls();
  let started = false;
  const run = () => {
    if (started) return;
    started = true;
    let result, problem = null;
    try { result = task(); } catch (error) { problem = error; }
    busy = false;
    controls();
    if (problem) { console.error(problem); fail(problem); } else done(result);
  };
  // After the next frame; while the app is in the background there are no frames.
  requestAnimationFrame(() => setTimeout(run, 30));
  setTimeout(run, 200);
}

/** A field that was typed in is applied before anything else happens: leaving it runs its change. */
function commitPending() {
  const focus = document.activeElement;
  if (focus && focus.matches('[data-field]')) focus.blur();
}

/** One change of the design. */
function edit(command, args = [], changed = null) {
  if (busy || !S) return;
  commitPending();
  let answer;
  try { answer = call(command, ...args); } catch (error) { console.error(error); fail(error); return; }
  if (answer.snapshot.fieldError) refused = answer.snapshot.fieldError;
  if (answer.done) {
    dirty = true;
    stale = !!flight;
  }
  show(answer.snapshot);
  const error = answer.snapshot.fieldError;
  if (!answer.done && error && error.startsWith('FinPoints: ')) say(finMessage(error.slice(11)), true);
  if (answer.done) keepSoon();
  if (answer.done && changed) changed();
}

/** The app keeps the open design, so it is there again after the app was closed. */
let keeping = 0;
function keepSoon() {
  clearTimeout(keeping);
  keeping = setTimeout(keepNow, 800);
}
async function keepNow() {
  clearTimeout(keeping);
  if (!S) return;
  if (busy) { keepSoon(); return; }
  try {
    await ask('keep', { design: { ork: call('export').ork, language: info.language, dirty, tab } });
  } catch (error) { console.error('Design not kept', error); }
}
/** The Windows app calls this before its window closes, and closes once it is done. */
window.rocketryClosing = async () => {
  if (!S) return;
  commitPending();
  if (busy) return;
  await keepNow();
};
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState !== 'hidden' || !S) return;
  commitPending();
  keepNow();
});

/** New, open and examples replace the design: asks first when it has changes that were not saved. */
function confirmDiscard(action) {
  if (busy) return;
  commitPending();
  if (!dirty) { action(); return; }
  openSheet([h('h2', tr('Discard unsaved changes?', '저장하지 않은 변경을 버릴까요?')),
    h('p', tr('The current design has changes that are not saved to an ORK file.', '현재 설계에 ORK 파일로 저장하지 않은 변경이 있습니다.'))],
  [[cancelText()], [tr('Discard', '버리기'), action]]);
}

function adopt(message, source, done) {
  job(message, source, answer => {
    flight = previous = null;
    stale = dirty = detail = false;
    show(answer.snapshot);
    showTab('design');
    ui.pages.design.scrollTop = 0;
    say(done);
    keepSoon();
  });
}

const startHint = () => tr('Start with the nose cone and add a body tube.', '노즈콘에서 시작합니다. 동체를 추가해 보세요.');
const newDesign = () => adopt(tr('Starting a new design…', '새 설계를 시작하는 중…'), () => call('blank'), startHint());
const openData = ork => adopt(tr('Opening the file…', '파일을 여는 중…'), () => call('open', ork, ''), tr('File opened.', '파일을 열었습니다.'));

async function openFile() {
  try {
    const file = await ask('open');
    if (!file) return;
    if (file.error) fail(fileProblem(file.error)); else openData(file.data);
  } catch (error) { fail(error); }
}

const fileProblem = problem => problem === 'large' ? tr('The ORK file is larger than 8 MB.', 'ORK 파일이 8 MB보다 큽니다.')
  : tr('Cannot read the file.', '파일을 읽을 수 없습니다.');

/** Called by the app when an ORK file is opened from Files or another app: {data} or {error}. */
let waitingFile = null;
window.rocketryOpenFile = file => {
  if (!S || busy || document.querySelector('.shade')) { waitingFile = file; setTimeout(openWaiting, 300); return; }
  if (file.error) fail(fileProblem(file.error)); else confirmDiscard(() => openData(file.data));
};
function openWaiting() {
  if (!waitingFile) return;
  const file = waitingFile;
  waitingFile = null;
  window.rocketryOpenFile(file);
}

function saveFile() {
  if (!S) return;
  job(tr('Preparing ORK…', 'ORK 준비 중…'), () => call('export').ork, async ork => {
    say('');
    try {
      if (!await ask('save', { name: 'rocketry-design.ork', data: ork })) return;
      dirty = false;
      say(tr('ORK saved.', 'ORK를 저장했습니다.'));
      keepSoon();
    } catch (error) {
      console.error(error);
      fail(tr('Cannot write the file.', '파일을 저장할 수 없습니다.'));
    }
  });
}

function chooseLanguage() {
  if (busy) return;
  commitPending();
  const options = info.languages.map(language => h('button.option', {
    lang: language.tag, 'aria-selected': String(language.tag === info.language),
    onclick: async () => {
      close();
      if (language.tag === info.language) return;
      await keepNow();
      await ask('language', { tag: language.tag });
      location.reload();
    }
  }, language.name));
  const close = openSheet([h('h2', icon('ic_language', 24), tr('Language', '언어')),
    h('p.dim', tr('The app restarts to change the language. Your design is kept; results and undo steps are cleared.',
      '언어를 바꾸면 앱을 다시 시작합니다. 설계는 유지되고, 계산 결과와 실행 취소 기록은 지워집니다.')), options], [[cancelText()]]);
}

// ---- Frame

function build() {
  document.documentElement.lang = info.language;
  ui = { pages: {}, tabs: {}, undo: [], redo: [] };
  ui.title = h('h1', 'Rocketry Design');
  ui.create = tool('ic_new', tr('New', '새 설계'), () => confirmDiscard(newDesign));
  ui.open = tool('ic_open', tr('Open', '열기'), () => confirmDiscard(openFile));
  ui.open.setAttribute('aria-label', tr('Open ORK', 'ORK 열기'));
  ui.save = tool('ic_save', tr('Save', '저장'), saveFile);
  ui.save.setAttribute('aria-label', tr('Save ORK', 'ORK 저장'));
  ui.language = tool('ic_language', info.languages.find(l => l.tag === info.language).name, chooseLanguage);
  const logo = h('div', { role: 'img', 'aria-label': 'ROCKETRY' });
  const showLogo = () => logo.replaceChildren(icon(isDark() ? 'brand_logo_dark' : 'brand_logo', 103, 24));
  showLogo();
  matchMedia('(prefers-color-scheme: dark)').onchange = showLogo;
  ui.status = h('div', { id: 'status', role: 'status' });
  ui.busy = h('div', { id: 'busy' });

  // The drawing stays above the design page; on short windows it scrolls with it.
  ui.rocket = new RocketSketch({ pick: id => edit('select', [id || '']), fit: tr('Fit', '맞춤') });
  ui.side = h('button', { onclick: () => showView('side') }, tr('Side', '측면도'));
  ui.back = h('button', { onclick: () => showView('back') }, tr('Back', '후면도'));
  ui.quick = h('b.grow');
  ui.quick.style.textAlign = 'right';
  ui.figure = h('div.card', { id: 'figure' }, h('div.row', h('div.segments', ui.side, ui.back), ui.quick), ui.rocket.canvas);
  ui.figure.firstChild.style.marginBottom = '8px';

  for (const name of TABS) ui.pages[name] = h('main.page', { role: 'tabpanel', hidden: name !== 'design' });
  buildDesign(ui.pages.design);
  buildParts(ui.pages.parts);
  buildLaunch(ui.pages.launch);
  buildCompany(ui.pages.company);
  const names = { design: tr('Design', '설계'), parts: tr('Parts', '부품'), launch: tr('Launch', '발사'), company: tr('ROCKETRY', '로켓트리') };
  const images = { design: 'ic_design', parts: 'ic_parts', launch: 'ic_launch', company: 'ic_brand' };
  for (const name of TABS) {
    ui.tabs[name] = h('button', { role: 'tab', onclick: () => { if (name === 'parts' && tab === 'parts') showList(); showTab(name); } },
      icon(images[name], 24), h('span', names[name]));
  }
  const pages = h('div', { id: 'pages' }, TABS.map(name => ui.pages[name]));
  ui.frame = document.getElementById('app');
  ui.frame.replaceChildren(h('header', h('div.grow', logo, ui.title), ui.create, ui.open, ui.save, ui.language),
    ui.status, ui.busy, ui.figure, pages, h('nav', { role: 'tablist' }, TABS.map(name => ui.tabs[name])));
  placeFigure();
  showView('side');
  showTab('design');
}

function placeFigure() {
  if (!ui.figure) return;
  const pinned = screenHeight >= 600, parent = pinned ? ui.frame : ui.pages.design;
  if (ui.figure.parentNode !== parent) {
    if (pinned) ui.frame.insertBefore(ui.figure, document.getElementById('pages')); else parent.prepend(ui.figure);
  }
  ui.figure.hidden = !S || tab !== 'design';
  // Wide windows put the drawing beside the page (style.css).
  ui.frame.classList.toggle('beside', pinned && !ui.figure.hidden);
}

// The height without the keyboard: it only changes when the width does, or when it grows.
let screenHeight = innerHeight, screenWidth = innerWidth;
addEventListener('resize', () => {
  const typing = document.activeElement && document.activeElement.matches('input:not([type=checkbox])');
  if (innerWidth !== screenWidth || !typing || innerHeight > screenHeight) screenHeight = innerHeight;
  screenWidth = innerWidth;
  placeFigure();
});
// While typing, the tabs make room for the keyboard.
document.addEventListener('focusin', event => {
  if (event.target.matches('.page input:not([type=checkbox])')) document.body.classList.add('typing');
});
document.addEventListener('focusout', () => document.body.classList.remove('typing'));

function showView(view) {
  ui.rocket.setView(view);
  ui.side.setAttribute('aria-pressed', String(view === 'side'));
  ui.back.setAttribute('aria-pressed', String(view === 'back'));
}

function showTab(name) {
  commitPending();
  tab = name;
  for (const t of TABS) {
    ui.pages[t].hidden = t !== name;
    ui.tabs[t].setAttribute('aria-selected', String(t === name));
  }
  placeFigure();
}

function undoPair(list = true) {
  const undo = iconButton('ic_undo', tr('Undo', '실행 취소'), () => edit('undo'));
  ui.undo.push(undo);
  if (!list) return [undo];
  const redo = iconButton('ic_redo', tr('Redo', '다시 실행'), () => edit('redo'));
  ui.redo.push(redo);
  return [undo, redo];
}

function controls() {
  if (!ui.frame) return;
  const idle = !busy && !!S, on = (element, enabled) => { element.disabled = !enabled; };
  ui.busy.classList.toggle('on', busy);
  for (const element of [ui.create, ui.open, ui.save]) on(element, idle);
  on(ui.language, !busy);
  for (const name of ['parts', 'launch']) on(ui.tabs[name], !!S);
  if (!S) return;
  for (const element of ui.undo) on(element, idle && S.canUndo);
  for (const element of ui.redo) on(element, idle && S.canRedo);
  const row = selectedRow();
  on(ui.chosenDetails, idle);
  on(ui.chosenDelete, idle && S.canDelete);
  on(ui.previousPart, idle && row > 0);
  on(ui.nextPart, idle && row >= 0 && row < S.rows.length - 1);
  on(ui.addHere, idle && S.add.some(o => o.enabled));
  on(ui.deletePart, idle && S.canDelete);
  on(ui.moveUp, idle && S.canMoveUp);
  on(ui.moveDown, idle && S.canMoveDown);
  on(ui.motorChoose, idle && !!S.motor);
  on(ui.motorRemove, idle && !!(S.motor && S.motor.digest));
  on(ui.calculate, idle && 'body' in S.built && 'motor' in S.built);
  // Typing during a calculation would be lost.
  for (const element of document.querySelectorAll('[data-field]')) on(element, idle);
}

const selectedRow = () => S.rows.findIndex(r => r.id === S.selected);
const described = row => (row.name === row.type ? '' : row.type + (row.size ? '  ·  ' : '')) + row.size;

// ---- Showing the design

function show(next) {
  S = next;
  const chosen = S.rows[selectedRow()];
  const fresh = Object.keys(S.built).join() === 'nose' && S.rows.length === 3;
  ui.rocket.set(S.figure, S.selected);
  ui.examplesCard.hidden = !fresh;
  ui.examplesButton.hidden = fresh;
  if (fresh) loadTiles();
  bindSummary();
  bindSteps();
  bindPalette();
  // On the first screen the steps come first; the nose cone's step opens the same page.
  ui.chosenCard.hidden = !chosen || fresh;
  if (chosen) {
    ui.chosenName.replaceChildren(partIcon(chosen.icon, 40), h('span', chosen.name));
    ui.chosenSize.textContent = described(chosen);
    ui.detailName.replaceChildren(partIcon(chosen.icon, 40), h('span', chosen.name));
    ui.detailSize.textContent = described(chosen);
  }
  ui.tree.replaceChildren(...S.rows.map(row => {
    const more = described(row);
    const item = h('button.item', { onclick: () => openPart(row.id) }, partIcon(row.icon),
      h('span.grow', h('b', row.name), more && h('span.dim', more)), icon('ic_next', 22));
    item.style.paddingLeft = 8 + 14 * row.depth + 'px';
    item.dataset.id = row.id;
    return item;
  }));
  ui.detailSketch.set(S.figure, S.selected);
  ui.settings.bind(S.selected, S.fields, S.fieldError);
  ui.conditions.bind('conditions', S.conditions, S.fieldError);
  ui.finCard.hidden = !S.fin;
  bindMotor();
  bindLaunch();
  ui.staleNote.hidden = !stale;
  layoutParts();
  placeFigure();
  controls();
}

// ---- Design

function buildDesign(page) {
  ui.chosenName = h('h2');
  ui.chosenSize = h('div.dim');
  ui.chosenDetails = button(tr('Edit details', '세부 설정'), 'tonal.auto', () => openPart(S.selected));
  ui.chosenDelete = iconButton('ic_delete', tr('Delete', '삭제'), () => edit('delete'));
  ui.chosenCard = h('div.card.row', { hidden: true }, h('div.grow', ui.chosenName, ui.chosenSize), ui.chosenDetails, ui.chosenDelete);
  ui.chosenDetails.style.flex = 'none';

  ui.exampleTiles = {};
  const tiles = info.examples.filter(e => e.file).map(example => {
    const sketch = ui.exampleTiles[example.key] = new RocketSketch({ sheet: false, marks: false });
    sketch.canvas.setAttribute('aria-hidden', 'true');
    return h('button.example', { onclick: () => openExamples(example) }, sketch.canvas, h('span', example.name));
  });
  ui.examplesCard = h('div.card', { hidden: true },
    h('div.row', h('h2.grow', tr('OpenRocket example designs', 'OpenRocket 예시 설계')), h('button.plain', { onclick: () => openExamples(null) }, tr('See all', '모두 보기'))),
    h('div.strip', tiles));
  ui.examplesButton = button(tr('See example rockets', '예시 로켓 보기'), 'tonal', () => openExamples(null), 'ic_design');
  ui.examplesButton.style.marginBottom = '12px';

  ui.steps = h('div');
  ui.palette = h('div');
  ui.warnings = h('div.note');
  ui.stability = h('div.card');
  page.append(ui.chosenCard, ui.examplesCard, ui.examplesButton,
    h('div.card', h('div.row', h('h2.grow', tr('Build your rocket', '로켓 조립 순서')), undoPair()), ui.steps),
    h('div.card', h('h2', tr('Add a part', '부품 추가')),
      h('p.dim', tr('Each part goes where it belongs. Change its size on the Parts tab.', '부품은 알맞은 위치에 들어갑니다. 크기는 부품 탭에서 바꾸세요.')), ui.palette),
    ui.warnings, ui.stability);
}

function bindSummary() {
  const s = S.figure.summary;
  ui.title.textContent = s.name;
  // Stability means little before there are fins and a motor.
  const judged = s.calibers !== null && 'fins' in S.built && 'motor' in S.built, low = judged && s.calibers < 1;
  for (const sketch of [ui.rocket, ui.detailSketch]) {
    sketch.showCp = judged;
    sketch.canvas.setAttribute('aria-label', `${tr('Side', '측면도')}, CG ${millimeters(s.cgX)}` + (judged ? `, CP ${millimeters(s.cpX)}` : ''));
  }
  ui.rocket.draw();
  const margin = judged ? s.calibers.toFixed(2) + ' cal' : '–', look = low ? 'low' : judged ? 'good' : 'dim';
  ui.quick.textContent = tr('Stability', '안정성') + ' ' + margin;
  ui.quick.className = 'grow ' + look;
  const bar = h('div.bar');
  if (judged) {
    const marker = h('i');
    marker.style.left = Math.max(0, Math.min(4, s.calibers)) * 25 + '%';
    bar.append(marker);
  }
  const labels = h('div.bar-labels', [0, 1, 2, 3, 4].map(n => {
    const label = h('span', n === 4 ? '4 cal' : n);
    label.style.left = n * 25 + '%';
    return label;
  }));
  const note = judged ? tr('%.1f %% of length  ·  at Mach %.2f', '길이의 %.1f %%  ·  Mach %.2f 기준')
    .replace('%.1f', s.percent.toFixed(1)).replace('%%', '%').replace('%.2f', s.mach.toFixed(2))
    : tr('Shown once there are fins and a motor.', '날개와 모터를 추가하면 표시됩니다.');
  ui.stability.replaceChildren(h('div.dim', tr('Stability margin', '안정성 여유')), h(low ? 'div.big-number.low' : 'div.big-number', margin),
    bar, labels, h('p.dim', note),
    h('div.pair', metric(tr('CG from tip', '무게중심 CG'), millimeters(s.cgX)), metric(tr('CP from tip', '압력중심 CP'), judged ? millimeters(s.cpX) : '–'),
      metric(tr('Length', '길이'), millimeters(s.length)), metric(tr('Max diameter', '최대 지름'), millimeters(s.diameter)),
      metric(tr('Mass with motor', '질량 (모터 포함)'), (s.mass * 1000).toFixed(1) + ' g'), metric(tr('Motor', '모터'), s.motors || tr('None', '없음'))));
  setNote(ui.warnings, [low && tr('Margin is below 1 caliber: consider larger fins or more nose weight.',
    '안정성 여유가 1 cal 미만입니다. 날개를 키우거나 노즈 쪽 무게를 늘리는 것을 검토하세요.'), ...s.warnings].filter(Boolean).join('\n'));
}

function setNote(element, text) {
  element.textContent = text;
  element.hidden = !text;
}

function bindSteps() {
  const texts = {
    nose: [tr('Nose cone', '노즈콘'), tr('The front of the rocket', '로켓의 맨 앞부분'), 'nosecone'],
    body: [tr('Body tube', '동체'), tr('Holds all the other parts', '다른 부품이 들어가는 몸통'), 'bodytube'],
    fins: [tr('Fins', '날개'), tr('Keep the rocket flying straight', '로켓이 똑바로 날게 함'), 'trapezoidfin'],
    motor: [tr('Motor', '모터'), tr('Choose one (default: Estes A3-4T)', '모터 고르기 (기본: Estes A3-4T)'), 'innertube'],
    recovery: [tr('Recovery', '회수 장치'), tr('Parachute or streamer', '낙하산 또는 스트리머'), 'parachute']
  };
  let found = false;
  const rows = Object.entries(texts).map(([step, [name, hint, image]], i) => {
    const part = S.built[step], now = !part && !found;
    found = found || now;
    let more = hint, shown = image;
    const row = S.rows.find(r => r.id === part);
    if (row) {
      shown = row.icon;
      more = (row.name === name ? '' : row.name + (row.size ? '  ·  ' : '')) + row.size;
    }
    const mount = step === 'motor' && S.mounts.find(m => m.id === part);
    if (mount) more = mount.motor.name;
    const item = h(now ? 'button.item.now' : 'button.item', {
      onclick: () => doStep(step),
      'aria-label': `${name}, ${part ? tr('done', '완료') : tr('Add', '추가')}, ${more}`
    }, h(part ? 'span.badge.done' : 'span.badge', part ? '✓' : i + 1), partIcon(shown, 40),
    h('span.grow', h('b', name), h('span.dim', more)), icon(part ? 'ic_next' : 'ic_add', 22));
    item.dataset.step = step;
    return item;
  });
  if (!found) rows.push(button(tr('Ready: go to Launch', '조립 완료! 발사 탭으로'), 'tonal', () => showTab('launch'), 'ic_check'));
  ui.steps.replaceChildren(...rows);
}

function doStep(step) {
  if (busy) return;
  if (S.built[step]) { openPart(S.built[step]); return; }
  const body = 'body' in S.built;
  if (step === 'nose') buildPart('Nosecone');
  else if (step === 'body') buildPart('Bodytube');
  else if (!body) buildPart('Parachute'); // says what is missing
  else if (step === 'fins') chooseKind(tr('Choose the fins', '날개 모양 선택'), ['Trapezoidal', 'Elliptical', 'Freeform', 'Tubefin']);
  else if (step === 'recovery') chooseKind(tr('Choose the recovery device', '회수 장치 선택'), ['Parachute', 'Streamer']);
  else if (S.mounts.length) chooseMotor(S.mounts[0].id, S.mounts[0].motor);
  else addMotor();
}

/** Component tiles in the desktop's groups. */
function tiles(options, grouped, action) {
  const box = h('div');
  let group = null, grid = null;
  for (const option of options) {
    if (!grid || (grouped && option.group !== group)) {
      group = option.group;
      if (grouped) box.append(h('div.dim', group));
      box.append(grid = h('div.tiles'));
    }
    const tile = h('button.tile', { onclick: () => action(option.key) }, partIcon(option.icon, 60), h('span', option.label));
    tile.dataset.key = option.key;
    grid.append(tile);
  }
  return box;
}

function bindPalette() {
  if (!ui.palette.firstChild) ui.palette.append(tiles(S.add, true, buildPart));
  for (const option of S.add) ui.palette.querySelector(`[data-key="${option.key}"]`).setAttribute('aria-disabled', String(!option.place));
}

function chooseTile(title, options, grouped, action) {
  const close = openSheet([h('h2', title), tiles(options, grouped, key => { close(); action(key); })], [[cancelText()]]);
}

const chooseKind = (title, keys) => chooseTile(title, S.add.filter(o => keys.includes(o.key)), false, buildPart);

/** Adds a part where it belongs. */
function buildPart(key) {
  if (busy) return;
  if (!S.add.find(o => o.key === key).place) {
    say(tr('Add a body tube first.', '먼저 동체를 추가하세요.'), true);
    return;
  }
  edit('build', [key], () => {
    added();
    if (key === 'Freeform') editFin();
  });
}

function added() {
  const row = S.rows[selectedRow()];
  if (row) say(tr('Added: ', '추가했습니다: ') + row.name);
}

// ---- Parts

function buildParts(page) {
  ui.tree = h('div');
  ui.list = h('div', h('div.card', h('div.row', h('h2.grow', tr('Parts list', '부품 목록')), undoPair()),
    h('p.dim', tr('Tap a part to open its settings.', '부품을 누르면 세부 설정이 열립니다.')), ui.tree));

  ui.previousPart = iconButton('ic_previous', tr('Previous part', '이전 부품'), () => stepPart(-1));
  ui.nextPart = iconButton('ic_next', tr('Next part', '다음 부품'), () => stepPart(1));
  ui.detailName = h('h2');
  ui.detailSize = h('div.dim');
  ui.detailSketch = new RocketSketch({ focus: true, pick: id => { if (id) openPart(id); }, fit: tr('Fit', '맞춤') });
  ui.addHere = tool('ic_add', tr('Add here', '안에 추가'), () => {
    commitPending();
    chooseTile(tr('Add here', '안에 추가'), S.add.filter(o => o.enabled), true, key => edit('add', [key]));
  });
  ui.deletePart = tool('ic_delete', tr('Delete', '삭제'), () => { commitPending(); detail = false; edit('delete'); });
  ui.moveUp = tool('ic_up', tr('Up', '위로'), () => edit('up'));
  ui.moveDown = tool('ic_down', tr('Down', '아래로'), () => edit('down'));
  const undo = tool('ic_undo', tr('Undo', '실행 취소'), () => edit('undo'));
  ui.undo.push(undo);
  const bar = h('div.row', iconButton('ic_back', tr('Parts list', '부품 목록'), showList),
    h('button.plain.grow', { onclick: showList }, tr('Parts list', '부품 목록')), ui.previousPart, ui.nextPart);
  const top = h('div.card.detail', bar, ui.detailName, ui.detailSize, ui.detailSketch.canvas,
    h('div.tools', ui.addHere, ui.deletePart, ui.moveUp, ui.moveDown, undo));
  ui.finCard = h('div.card', { hidden: true }, h('h2', partIcon('freeformfin', 40), tr('Fin shape', '날개 모양')),
    button(tr('Edit the points', '점을 옮겨 모양 바꾸기'), 'filled', editFin));
  ui.motorText = h('b');
  ui.motorNote = h('p.dim');
  ui.motorNote.style.whiteSpace = 'pre-line';
  ui.motorChoose = button(tr('Choose motor', '모터 선택'), 'tonal', () => chooseMotor(S.selected, S.motor));
  ui.motorRemove = button(tr('Remove', '모터 제거'), 'plain', () => edit('removeMotor'));
  ui.motorCard = h('div.card', { hidden: true }, h('h2', icon('ic_motor', 24), tr('Motor', '모터')), ui.motorText, ui.motorNote,
    h('div.row', ui.motorChoose, ui.motorRemove));
  ui.settings = new FieldPanel((key, value) => edit('set', [key, value]));
  ui.detail = h('div', { hidden: true }, top, ui.finCard, ui.motorCard, ui.settings.advanced, ui.settings.box);
  page.append(ui.list, ui.detail);
}

function layoutParts() {
  const page = detail && selectedRow() >= 0;
  ui.list.hidden = page;
  ui.detail.hidden = !page;
}

function showList() {
  commitPending();
  detail = false;
  layoutParts();
  ui.pages.parts.scrollTop = 0;
}

function openPart(id) {
  if (busy || !S || !id) return;
  const same = tab === 'parts' && detail;
  commitPending();
  detail = true;
  edit('select', [id]);
  showTab('parts');
  if (!same) ui.pages.parts.scrollTop = 0;
}

function stepPart(by) {
  commitPending();
  const row = S.rows[selectedRow() + by];
  if (row) openPart(row.id);
}

function bindMotor() {
  const motor = S.motor;
  ui.motorCard.hidden = !motor;
  if (!motor) return;
  ui.motorText.textContent = motor.name || tr('None', '없음');
  const delay = motor.delay === 'P' ? 'P' : `${Number(motor.delay)} s`;
  ui.motorNote.textContent = (motor.digest ? tr('Delay ', '지연 ') + delay + '  ·  ' : '')
    + `${info.labels['TCMotorSelPan.MotorMountDimensions']} ${(motor.diameter * 1000).toFixed(1)} × ${(motor.length * 1000).toFixed(1)} mm`
    + (motor.mount ? '' : '\n' + tr('Not a motor mount yet: choosing a motor makes it one.', '아직 모터 마운트가 아닙니다. 모터를 고르면 마운트로 바뀝니다.'));
}

function fieldMessage(error) {
  const reason = error.slice(error.indexOf(':') + 1).trim();
  if (reason === 'not a number') return tr('Enter a number', '숫자를 입력하세요');
  if (reason === 'empty') return tr('Enter a value', '내용을 입력하세요');
  return reason.replace('range ', tr('Allowed range: ', '입력 범위: '));
}

/**
 * Component settings and launch conditions. Rebuilt only when another owner or other fields are
 * shown; otherwise refreshed in place, so the field that is typed in keeps its focus.
 */
class FieldPanel {
  constructor(apply) {
    this.apply = apply;
    this.box = h('div');
    this.views = new Map();
    this.all = [];
    this.keys = '';
    this.switch = h('input', { type: 'checkbox', onchange: () => { commitPending(); this.bind(this.owner, this.all, null); controls(); } });
    this.advanced = h('label.check', { hidden: true }, h('span', tr('Advanced settings', '고급 설정')), this.switch);
    this.advanced.style.padding = '0 8px';
  }

  bind(owner, all, error) {
    this.all = all;
    this.advanced.hidden = all.every(f => f.basic);
    const fields = this.switch.checked ? all : all.filter(f => f.basic);
    const keys = JSON.stringify(fields.map(f => [f.key, f.choices]));
    if (owner !== this.owner || keys !== this.keys) {
      this.owner = owner;
      this.keys = keys;
      this.views.clear();
      this.box.replaceChildren();
      this.card = this.half = null;
      for (const field of fields) this.add(field);
    } else {
      for (const field of fields) this.views.get(field.key).refresh(field);
    }
    if (!error) return;
    const view = this.views.get(error.split(':')[0]);
    if (!view) return;
    if (view.mark) view.mark();
    say(tr('Not applied: ', '적용하지 않음: ') + fieldMessage(error), true);
  }

  add(field) {
    if (field.kind === 'HEADER' || !this.card) {
      this.card = h('div.card');
      this.half = null;
      this.box.append(this.card);
    }
    const wide = element => { this.half = null; this.card.append(element); };
    let view = { refresh() {} };
    if (field.kind === 'HEADER') {
      wide(h('h2', field.label));
    } else if (field.kind === 'INFO') {
      const row = fact(field.label, '');
      view = { refresh: f => { row.lastChild.textContent = `${f.value} ${f.unit}`.trim(); } };
      wide(row);
    } else if (field.kind === 'TOGGLE') {
      const input = h('input', { type: 'checkbox', onchange: () => this.apply(field.key, String(input.checked)) });
      view = { refresh: f => { input.checked = f.choice === 1; } };
      input.dataset.field = field.key;
      wide(h('label.check', h('span', field.label), input));
    } else if (field.kind === 'CHOICE') {
      const input = h('select', { onchange: () => this.apply(field.key, input.value) },
        field.choices.map((choice, i) => h('option', { value: String(i) }, choice)));
      view = { refresh: f => { input.value = String(f.choice); } };
      input.dataset.field = field.key;
      wide(h('label.input', h('span', field.label), h('div.box', input, icon('ic_chevron', 20))));
    } else {
      view = this.input(field, wide);
    }
    this.views.set(field.key, view);
    view.refresh(field);
  }

  input(field, wide) {
    const number = field.kind !== 'TEXT';
    let applied = field.value;
    const input = h('input', {
      type: 'text', autocomplete: 'off', spellcheck: false, enterKeyHint: 'done',
      // The decimal keyboard has no minus sign, which positions and angles need.
      inputMode: field.kind === 'INTEGER' ? 'numeric' : number && !field.signed ? 'decimal' : 'text',
      onkeydown: event => { if (event.key === 'Enter' && !event.isComposing) input.blur(); },
      onchange: () => {
        const text = input.value.trim();
        if (text !== applied) this.apply(field.key, text);
      }
    });
    input.setAttribute('autocapitalize', 'off');
    input.dataset.field = field.key;
    const box = h('div.box', input, field.unit && h('span.dim', field.unit));
    const label = h('label.input', h('span', field.label), box);
    // Short number fields share a row in pairs.
    if (!number || field.label.length > 16) wide(label);
    else if (this.half) { this.half.append(label); this.half = null; }
    else { this.half = h('div.pair', label); this.card.append(this.half); }
    return {
      refresh: f => {
        applied = f.value;
        input.value = f.value;
        box.classList.remove('bad');
        input.removeAttribute('aria-invalid');
      },
      // The refused text is gone (the field shows its value again), so it only has to be pointed out.
      mark: () => { box.classList.add('bad'); input.setAttribute('aria-invalid', 'true'); }
    };
  }
}

// ---- Motors

/** Chooses the motor first; its tube is then made to fit. Nothing is added without a choice. */
function addMotor() {
  // Motor data is nominal: half a millimetre less keeps motors that only just exceed the space out.
  const room = S.motorRoom - 0.0005;
  if (room < 0.0055) {
    say(tr('There is no room for a motor tube in the body tube.', '동체 안에 모터 튜브가 들어갈 공간이 없습니다.'), true);
    return;
  }
  pickMotor(room, true, null, null, (digest, delay) => edit('buildMotor', [digest, delay], added));
}

/** For any mount; the part that is selected stays selected. */
function chooseMotor(mount, motor) {
  if (busy || !motor) return;
  pickMotor(motor.diameter, false, motor.digest, motor.delay, (digest, delay) => edit('setMotor', [mount, digest, delay]));
}

function selectInput(label, names, onchange) {
  const input = h('select', { onchange }, names.map((name, i) => h('option', { value: String(i) }, name)));
  return { input, view: h('label.input', h('span', label), h('div.box', input, icon('ic_chevron', 20))) };
}

/** room: the diameter is the space for a motor tube that is made to fit the motor. */
function pickMotor(diameter, room, current, currentDelay, choose) {
  commitPending();
  const label = key => info.labels[key], all = tr('All', '전체');
  const { content, close } = openScreen(label('TCMotorSelPan.lbl.Selrocketmotor'));
  let chosen = null;
  const title = h('h2', tr('Tap a motor in the list below.', '아래 목록에서 모터를 누르세요.'));
  const curve = new PlotSketch(tr('Show all', '전체 보기'));
  curve.canvas.style.height = '170px';
  const data = h('div');
  const delay = selectInput(label('TCMotorSelPan.lbl.Ejectionchargedelay'), [], () => { title.textContent = chosen.delays[delay.input.value].name; });
  const use = button(tr('Use this motor', '이 모터 사용'), 'filled', () => {
    if (!chosen) return;
    close();
    choose(chosen.digest, chosen.delays[delay.input.value].value);
  });
  const chosenBox = h('div', { hidden: true }, curve.canvas, data, delay.view, use);
  const search = h('input', { type: 'search', autocomplete: 'off', spellcheck: false, enterKeyHint: 'search', oninput: () => refresh(),
    onkeydown: event => { if (event.key === 'Enter') search.blur(); } });
  const maker = selectInput(label('TCurveMotorCol.MANUFACTURER'), [all, ...info.manufacturers], () => refresh());
  const impulse = selectInput(label('TCurveMotorCol.TOTAL_IMPULSE'), [all, ...info.classes], () => refresh());
  const size = selectInput(label('TCurveMotorCol.DIAMETER'), [all, ...info.diameters.map(d => (d * 1000).toFixed(0) + ' mm')], () => refresh());
  const fits = h('input', { type: 'checkbox', checked: true, onchange: () => refresh() });
  const count = h('p.dim');
  const list = h('div');
  content.append(h('div.column.card', title, chosenBox),
    h('div.column.card', h('label.input', h('span', label('TCMotorSelPan.lbl.Search')), h('div.box', search)), maker.view,
      h('div.pair', impulse.view, size.view),
      // With "room", nothing larger can be built.
      h('label.check', { hidden: room }, h('span', `${label('TCMotorSelPan.checkbox.limitdiameter')} (${(diameter * 1000).toFixed(1)} mm)`), fits),
      count, list));

  function refresh() {
    let found;
    try {
      found = call('motors', Number(maker.input.value) ? info.manufacturers[maker.input.value - 1] : '',
        Number(impulse.input.value) ? info.classes[impulse.input.value - 1] : '', Number(size.input.value) - 1, fits.checked ? diameter : '', search.value);
    } catch (error) { count.textContent = error.message; return; }
    count.textContent = `${label('TCMotorSelPan.lbl.nrOfMotors')} ${found.count}` + (found.count > found.limit ? '  ·  '
      + tr('First %d shown, narrow the filters', '처음 %d개만 표시, 필터를 좁히세요').replace('%d', found.limit) : '');
    list.replaceChildren(...found.rows.map(row => {
      const item = h('button.item', { onclick: () => { select(row.digest, null); content.scrollTop = 0; },
        'aria-selected': String(!!chosen && chosen.digest === row.digest) },
      h('span.badge.class', row.class), h('span.grow', h('b', row.name),
        row.digest === info.defaultMotor && h('span.default', tr('Default motor', '기본 모터')),
        h('span.dim', `${(row.diameter * 1000).toFixed(0)} × ${(row.length * 1000).toFixed(0)} mm  ·  ${row.impulse.toFixed(1)} N·s`)));
      item.dataset.digest = row.digest;
      return item;
    }));
  }

  function select(digest, preferred) {
    chosen = call('motor', digest);
    curve.set(chosen.time, [], [{ name: tr('Thrust', '추력'), unit: 'N', values: chosen.thrust, before: [], color: 3 }], []);
    const name = key => label('TCMotorSelPan.lbl.' + key);
    data.replaceChildren(fact(name('Totalimpulse'), `${chosen.impulse.toFixed(2)} N·s (${chosen.class})`),
      fact(name('Avgthrust'), chosen.average.toFixed(2) + ' N'), fact(name('Maxthrust'), chosen.max.toFixed(2) + ' N'),
      fact(name('Burntime'), chosen.burn.toFixed(2) + ' s'), fact(name('Launchmass'), (chosen.launchMass * 1000).toFixed(1) + ' g'),
      fact(name('Emptymass'), (chosen.emptyMass * 1000).toFixed(1) + ' g'), fact(name('Motortype'), chosen.type),
      ...(chosen.propellant ? [fact(name('Propinfo'), chosen.propellant)] : []));
    delay.input.replaceChildren(...chosen.delays.map((d, i) => h('option', { value: String(i) }, d.label)));
    const at = Math.max(0, chosen.delays.findIndex(d => d.value === preferred));
    delay.input.value = String(at);
    title.textContent = chosen.delays[at].name;
    chosenBox.hidden = false;
    refresh();
  }

  // An empty mount starts with the default motor when it fits.
  if (current) select(current, currentDelay);
  else if (diameter > 0.0125) select(info.defaultMotor, info.defaultDelay);
  else refresh();
}

// ---- Freeform fins

const finMessage = problem => problem === 'cross' ? tr('The lines must not cross or touch each other.', '선이 서로 교차하거나 닿으면 안 됩니다.')
  : problem === 'order' ? tr('The last point must be behind the first one.', '마지막 점은 첫 번째 점보다 뒤에 있어야 합니다.')
    : tr('The points are too close together or too far apart.', '점 사이가 너무 가깝거나 너무 멉니다.');

function editFin() {
  if (busy || !S.fin) return;
  commitPending();
  const { id, flat } = S.fin;
  const start = JSON.stringify(S.fin.points), points = JSON.parse(start);
  const { content, close } = openScreen(tr('Fin shape', '날개 모양'), true, done => {
    if (JSON.stringify(sketch.points) === start) { done(); return; }
    openSheet([h('h2', tr('Close without applying the new shape?', '바꾼 모양을 적용하지 않고 닫을까요?'))],
      [[cancelText()], [tr('Discard', '버리기'), done]]);
  });
  const sketch = new FinSketch(points, flat, tr('Body tube', '동체'), () => refresh());
  sketch.canvas.setAttribute('aria-label', tr('Fin shape', '날개 모양'));
  const which = h('b'), problem = h('p.low');
  const number = (label, axis) => {
    const input = h('input', {
      type: 'text', autocomplete: 'off', enterKeyHint: 'done',
      onkeydown: event => { if (event.key === 'Enter') input.blur(); },
      onchange: () => {
        const value = Number(input.value.trim().replace(',', '.')), p = sketch.points[sketch.chosen];
        if (!input.value.trim() || !Number.isFinite(value)) { refresh(); problem.textContent = tr('Enter a number', '숫자를 입력하세요'); return; }
        sketch.move(sketch.chosen, axis ? p[0] : value, axis ? value : p[1], true);
      }
    });
    return { input, view: h('label.input', h('span', label), h('div.box', input, h('span.dim', 'mm'))) };
  };
  const back = number(tr('From the front', '앞에서부터'), 0), height = number(tr('Height', '높이'), 1);
  const add = button(tr('Add point', '점 추가'), 'tonal', () => {
    // Halfway to the next point, or to the previous one from the last.
    const i = Math.min(sketch.chosen, sketch.points.length - 2), a = sketch.points[i], b = sketch.points[i + 1];
    sketch.points.splice(i + 1, 0, [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]);
    sketch.chosen = i + 1;
    refresh();
    sketch.draw();
  }, 'ic_add');
  const remove = button(tr('Delete point', '점 삭제'), 'tonal', () => {
    sketch.points.splice(sketch.chosen, 1);
    sketch.chosen = Math.min(sketch.chosen, sketch.points.length - 2);
    refresh();
    sketch.draw();
  }, 'ic_delete');
  const apply = button(tr('Apply', '적용'), 'filled', () => {
    const text = sketch.points.map(p => p.join(',')).join(';');
    close();
    edit('setFin', [id, text]);
  }, 'ic_check');
  function refresh() {
    const i = sketch.chosen, p = sketch.points[i];
    which.textContent = tr('Point %d of %d', '점 %d / %d').replace('%d', i + 1).replace('%d', sketch.points.length)
      + (i === 0 ? '  ·  ' + tr('fixed', '고정') : sketch.last(i) ? '  ·  ' + tr('moves along the body', '동체를 따라 이동') : '');
    const shown = v => String(Math.round(v * 1000) / 1000);
    back.input.value = shown(p[0]);
    height.input.value = shown(p[1]);
    back.input.disabled = i === 0;
    height.input.disabled = i === 0 || sketch.last(i);
    remove.disabled = i === 0 || sketch.last(i) || sketch.points.length <= 3;
    const reason = call('finProblem', sketch.points.map(q => q.join(',')).join(';')).problem;
    problem.textContent = reason ? finMessage(reason) : '';
    apply.disabled = !!reason;
  }
  content.append(sketch.canvas, h('div.column',
    h('p.dim', tr('Drag a point to change the shape, or type its position.', '점을 끌어 모양을 바꾸거나 위치를 입력하세요.')),
    which, h('div.pair', back.view, height.view), problem, h('div.row', add, remove), apply));
  content.lastChild.style.width = '100%';
  apply.style.marginTop = '8px';
  refresh();
}

// ---- Examples

const exampleCache = new Map();
function exampleOf(key) {
  if (!exampleCache.has(key)) exampleCache.set(key, call('example', key));
  return exampleCache.get(key);
}

/** One drawing after the other, so that taps are answered in between. */
function drawTiles(sketches, alive) {
  const rest = Object.entries(sketches).filter(([, sketch]) => !sketch.figure);
  const next = () => {
    if (!rest.length || !alive()) return;
    if (busy) { setTimeout(next, 200); return; }
    const [key, sketch] = rest.shift();
    try { sketch.set(exampleOf(key).figure, null); } catch (error) { console.error('Example ' + key, error); }
    setTimeout(next, 40);
  };
  setTimeout(next, 300);
}

let tilesStarted = false;
function loadTiles() {
  if (tilesStarted) return;
  tilesStarted = true;
  drawTiles(ui.exampleTiles, () => true);
}

/** The gallery, or the page of one example. */
function openExamples(only) {
  if (busy || !S) return;
  commitPending();
  if (only) { openExample(only, () => {}); return; }
  const { content, close, screen } = openScreen(tr('Example rockets', '예시 로켓'));
  const sketches = {};
  const gallery = (title, examples) => [h('h2.column', title), h('div.column.gallery', examples.map(example => {
    const sketch = sketches[example.key] = new RocketSketch({ sheet: false, marks: false });
    return h('button.example', { onclick: () => openExample(example, close) }, sketch.canvas, h('span', example.name));
  }))];
  content.append(...gallery(tr('OpenRocket example designs', 'OpenRocket 예시 설계'), info.examples.filter(e => e.file)),
    ...gallery(tr('Rockets for the Estes A3-4T', 'Estes A3-4T 로켓'), info.examples.filter(e => !e.file)));
  drawTiles(sketches, () => screen.isConnected);
}

function openExample(example, opened) {
  let item;
  try { item = exampleOf(example.key); } catch (error) { fail(error); return; }
  const { content, close, screen } = openScreen(example.name);
  const hint = h('span.dim.grow', tr('Tap a part to see its name', '부품을 누르면 이름이 나옵니다'));
  const sketch = new RocketSketch({ fit: tr('Fit', '맞춤'), pick: id => {
    const row = item.rows.find(r => r.id === id);
    sketch.set(item.figure, row ? id : null);
    hint.textContent = row ? row.name : tr('Tap a part to see its name', '부품을 누르면 이름이 나옵니다');
  } });
  const view = name => { sketch.setView(name); side.setAttribute('aria-pressed', String(name === 'side')); back.setAttribute('aria-pressed', String(name === 'back')); };
  const side = h('button', { onclick: () => view('side') }, tr('Side', '측면도'));
  const back = h('button', { onclick: () => view('back') }, tr('Back', '후면도'));
  const s = item.figure.summary, wait = tr('Calculating…', '계산 중…'), facts = h('div.pair');
  const bind = (apogee, landing) => facts.replaceChildren(metric(tr('Apogee', '최고 고도'), apogee), metric(tr('Landing speed', '지면 도달 속력'), landing),
    metric(tr('Stability', '안정성'), fixed(s.calibers, 2) + ' cal'), metric(tr('Motor', '모터'), s.motors || tr('None', '없음')),
    metric(tr('Length', '길이'), (s.length * 1000).toFixed(0) + ' mm'), metric(tr('Mass with motor', '질량 (모터 포함)'), (s.mass * 1000).toFixed(1) + ' g'));
  const open = button(tr('Open this rocket', '이 로켓 열기'), 'filled', () => confirmDiscard(() => {
    close();
    opened();
    adopt(tr('Opening the example…', '예시를 여는 중…'), () => call('open', item.ork, ''),
      tr('Example opened. Change anything you like.', '예시를 열었습니다. 자유롭게 바꿔 보세요.'));
  }), 'ic_open');
  open.style.marginBottom = '12px';
  const bar = h('div.row', hint, h('div.segments', side, back));
  bar.style.marginBottom = '8px';
  content.append(h('div.column.card.detail', bar, sketch.canvas), h('div.column.card', facts), h('div.column', open),
    h('div.column.card', h('h2', tr('Components', '로켓 구성')), item.rows.map(row => {
      const line = h('div.item', partIcon(row.icon, 40), h('span.grow', h('b', row.name), h('span.dim', described(row))));
      line.style.paddingLeft = 8 + 14 * row.depth + 'px';
      return line;
    })));
  view('side');
  sketch.set(item.figure, null);
  const landed = () => bind(fixed(item.flight.apogee, 1) + ' m', fixed(item.flight.landing, 2) + ' m/s');
  if (item.flight) { landed(); return; }
  bind(wait, wait);
  setTimeout(() => {
    if (!screen.isConnected) return;
    try {
      item.flight = call('exampleFlight', example.key);
      landed();
    } catch (error) { bind('–', '–'); console.error(error); }
  }, 350);
}

// ---- Launch

function buildLaunch(page) {
  ui.motorRows = h('div');
  ui.missing = h('div.note');
  ui.calculate = button(tr('Run simulation', '시뮬레이션 실행'), 'filled', simulate, 'ic_play');
  ui.calculate.style.marginBottom = '12px';
  ui.staleNote = h('div.note', tr('The design or conditions have changed. Run the simulation again to update these results.',
    '설계나 발사 조건이 바뀌었습니다. 아래는 바뀌기 전 결과이니 다시 실행하세요.'));
  ui.flightWarnings = h('div.note');
  ui.headline = h('div.card');
  ui.variables = h('div.pair.variables');
  ui.beforeNote = h('p.dim', tr('Gray: previous run', '회색: 이전 계산'));
  ui.noVariables = h('p.dim', tr('Tick at least one item.', '하나 이상 선택하세요.'));
  ui.plot = new PlotSketch(tr('Show all', '전체 보기'));
  ui.enlarge = button(tr('Full-screen plot', '그래프 크게 보기'), 'tonal', fullPlot, 'ic_expand');
  ui.results = h('div', { hidden: true }, ui.staleNote, ui.flightWarnings, ui.headline,
    h('div.card', h('h2', icon('ic_results', 24), tr('Plot', '그래프')),
      h('p.dim', tr('Choose what to plot. Everything you tick is shown together.', '볼 데이터를 모두 선택하세요. 선택한 데이터가 한 번에 표시됩니다.')),
      ui.variables, ui.beforeNote, ui.noVariables, ui.plot.canvas,
      h('p.dim', tr('Pinch to zoom, drag to move, tap to read values.', '두 손가락으로 확대하고, 끌어서 이동하고, 누르면 값이 나옵니다.')), ui.enlarge));
  // Rarely needed, so closed at first: the rod, wind, site and atmosphere.
  ui.conditions = new FieldPanel((key, value) => edit('condition', [key, value]));
  const box = h('div', { hidden: true }, ui.conditions.advanced, ui.conditions.box);
  const toggle = h('input', { type: 'checkbox', onchange: () => { commitPending(); box.hidden = !toggle.checked; } });
  page.append(h('div.card', h('h2', icon('ic_motor', 24), tr('Motor', '모터')), ui.motorRows), ui.missing, ui.calculate, ui.results,
    h('div.card', h('label.check', h('span', tr('Change launch conditions (optional)', '발사 조건 바꾸기 (선택)')), toggle)), box);
}

function bindLaunch() {
  ui.motorRows.replaceChildren(...S.mounts.map(mount => {
    const change = button(mount.motor.digest ? tr('Change', '변경') : tr('Choose motor', '모터 선택'), 'tonal.auto', () => chooseMotor(mount.id, mount.motor));
    change.style.flex = 'none';
    return h('div.row', h('div.grow', h('b', mount.motor.name || tr('None', '없음')), h('div.dim', mount.name)), change);
  }));
  if (!S.mounts.length) {
    ui.motorRows.append(h('p.dim', tr('No motor yet.', '아직 모터가 없습니다.')),
      button(tr('Choose motor', '모터 선택'), 'tonal', () => doStep('motor'), 'ic_add'));
  }
  const names = { body: tr('Body tube', '동체'), fins: tr('Fins', '날개'), motor: tr('Motor', '모터'), recovery: tr('Recovery', '회수 장치') };
  const absent = Object.keys(names).filter(step => !(step in S.built)).map(step => names[step]);
  setNote(ui.missing, absent.length ? tr('Still missing: ', '아직 없는 부품: ') + absent.join(', ') : '');
  if (!flight) ui.results.hidden = true;
}

function simulate() {
  if (busy || !S) return;
  const before = flight;
  job(tr('Running the simulation…', '시뮬레이션 실행 중…'), () => call('simulate'), result => {
    flight = result;
    previous = before;
    stale = false;
    ui.staleNote.hidden = true;
    setNote(ui.flightWarnings, flight.warnings.join('\n'));
    // Rows of the desktop simulation table that help most.
    const names = [[0, tr('Apogee', '최고 고도')], [1, tr('Peak speed', '최고 속력')], [6, tr('Landing speed', '지면 도달 속력')],
      [5, tr('Flight time', '비행 시간')], [7, tr('Speed leaving the rod', '발사봉 이탈 속력')], [9, tr('Best delay', '권장 지연 시간')]];
    const shown = names.map(([row, name], i) => {
      const now = flight.stats[row], old = previous && previous.stats[row];
      const change = !old ? null : tr('Before ', '이전 ') + measured(old.value, old.unit)
        + (old.value === null || now.value === null ? '' : `  (${now.value - old.value < 0 ? '−' : '+'}${Math.abs(now.value - old.value).toFixed(2)})`);
      return metric(name, measured(now.value, now.unit), change, i === 0);
    });
    ui.headline.replaceChildren(shown[0], h('div.pair', shown.slice(1)));
    ui.beforeNote.hidden = !previous;
    if (!ui.variables.firstChild) {
      flight.series.forEach((series, i) => {
        if (!series) return;
        const input = h('input', { type: 'checkbox', checked: i < 2, onchange: updatePlot });
        input.dataset.series = i;
        ui.variables.append(h('label.check', input, h('span', series.name)));
      });
    }
    ui.results.hidden = false;
    updatePlot();
    say(tr('Simulation finished.', '시뮬레이션을 마쳤습니다.'));
    ui.pages.launch.scrollTo({ top: ui.results.offsetTop - 4, behavior: 'smooth' });
    keepSoon();
  });
}

function plotted() {
  const lines = [];
  for (const input of ui.variables.querySelectorAll('input')) {
    const i = Number(input.dataset.series), series = flight.series[i]; // each variable keeps its colour
    if (input.checked && series) lines.push({ ...series, before: previous && previous.series[i] ? previous.series[i].values : [], color: i });
  }
  return lines;
}

const fillPlot = (plot, lines) => plot.set(flight.time, previous ? previous.time : [], lines, flight.events);

function updatePlot() {
  const lines = plotted();
  ui.noVariables.hidden = !!lines.length;
  ui.plot.canvas.hidden = !lines.length;
  ui.enlarge.disabled = !lines.length;
  ui.plot.canvas.style.height = PlotSketch.height(lines) + 'px';
  fillPlot(ui.plot, lines);
}

function fullPlot() {
  const { content } = openScreen(tr('Plot', '그래프'), true);
  const plot = new PlotSketch(tr('Show all', '전체 보기'));
  content.append(plot.canvas);
  fillPlot(plot, plotted());
}

// ---- ROCKETRY. The same links as in the Android app (CompanyPage.java; Make-Web.ps1 compares them).

const SITE = 'https://rocketryindustry.com/';
const LINKS = {
  PRODUCTS: SITE + 'product/list.html?cate_no=24',
  PROGRAMS: SITE + 'board/product/list.html?board_no=8',
  ABOUT: SITE + '_sub/sub1.html',
  INQUIRY: SITE + '_sub/education.html',
  KAKAO: 'https://pf.kakao.com/_xoxkvfG/chat',
  INSTAGRAM: 'https://www.instagram.com/rocketry_korea/',
  YOUTUBE: 'https://www.youtube.com/@rocketry_korea',
  BLOG: 'https://blog.naver.com/rocketry_korea',
  SOURCE: 'https://github.com/rocketrykorea-tech/rocketry-design-ios',
  PRIVACY: 'https://rocketrykorea-tech.github.io/rocketry-design/privacy.html',
  EMAIL: 'help@rocketryindustry.com',
  PHONE: '010-2889-3950',
  PHONE_ABROAD: '+82 10-2889-3950'
};

/** Opens another app; nothing about the design is passed on. */
async function openLink(url) {
  commitPending();
  keepNow();
  let done = false;
  try { done = await ask('link', { url }); } catch (error) { console.error(error); }
  if (!done) say(tr('No app can open this: ', '열 수 있는 앱이 없습니다: ') + url.replace(/^(tel|mailto):|[?]subject=.*/g, ''), true);
}

function buildCompany(page) {
  const korean = info.language === 'ko';
  const link = (image, title, more, action) => {
    const row = h('button.item', { onclick: typeof action === 'string' ? () => openLink(action) : action },
      icon(image, 24), h('span.grow', h('b', title), h('span.dim', more)), icon('ic_external', 18));
    row.firstChild.classList.add('part-icon');
    if (typeof action === 'string') row.dataset.url = action;
    return row;
  };
  const channel = (title, logo, url) => {
    const tile = h('button', { onclick: () => openLink(url) }, logo, h('span', title));
    tile.dataset.url = url;
    return tile;
  };
  const phone = korean ? LINKS.PHONE : LINKS.PHONE_ABROAD;
  const label = h('div.row', icon('ic_brand', 28), h('small', 'VISION'));
  const sky = h('canvas.sky', { 'aria-hidden': 'true' });
  new ResizeObserver(() => paintSky(sky)).observe(sky);
  const legal = [[tr('Engine & license', '엔진 및 라이선스'), license], [tr('Privacy', '개인정보 안내'), privacy]]
    .map(([text, action]) => h('button.button.plain', { onclick: action }, text));
  const legalRow = h('div.row', legal);
  legalRow.style.justifyContent = 'center';
  page.append(
    h('section.vision', sky, label, h('h2', tr('Rockets,|closer to everyone', '로켓을,|모두의 가까이에').replace('|', '\n')), h('hr'),
      h('p', tr('From a rocket that fits in your pocket, we make rockets that anyone can build and launch with ease.',
        '주머니 속에 들어가는 로켓부터, 누구나 쉽게 만들고 직접 발사할 수 있는 로켓을 만듭니다.'))),
    h('div.card', h('h2', tr('Discover ROCKETRY', '로켓트리 둘러보기')), h('div.links',
      link('ic_kit', tr('Kits and launch equipment', '키트·발사 장비'), tr('See rockets you can build and launch', '직접 만들고 발사하는 로켓 보기'), LINKS.PRODUCTS),
      link('ic_school', tr('Classes and events', '교육·행사 기록'), tr('See programs with schools and institutions', '학교·기관과 함께한 활동 보기'), LINKS.PROGRAMS),
      link('ic_design', tr('About ROCKETRY', '회사 소개'), tr('Our story and the Rocket in Pocket brand', '로켓트리와 로켓인포켓 이야기'), LINKS.ABOUT))),
    h('div.card', h('h2', tr('Contact us', '연락하기')),
      h('p.dim', tr('Weekdays 09:00–18:00 (lunch 12:00–13:00), Korea time. Closed on weekends and holidays.',
        '평일 09:00~18:00 (점심 12:00~13:00) · 주말·공휴일 휴무')),
      h('div.links', link('ic_phone', tr('Call', '전화하기'), phone, 'tel:' + phone.replace(/[ -]/g, '')),
        link('ic_mail', tr('Email', '이메일 보내기'), LINKS.EMAIL, chooseTopic),
        korean && link('ic_chat', '카카오톡 상담', '로켓트리 채널에서 상담하기', LINKS.KAKAO),
        link('ic_language', tr('Classes, partnerships and bulk orders', '교육·제휴·대량구매 문의'), tr('Open the inquiry page', '홈페이지 문의 페이지 열기'), LINKS.INQUIRY))),
    h('div.card', h('h2', tr('Follow ROCKETRY', '로켓트리 소식')), h('div.channels',
      channel(tr('Website', '홈페이지'), h('span.site', icon('ic_brand', 36)), SITE),
      channel('Instagram', icon('logo_instagram', 56), LINKS.INSTAGRAM), channel('YouTube', icon('logo_youtube', 56), LINKS.YOUTUBE),
      channel(tr('Naver Blog', '네이버 블로그'), icon('logo_naver', 56), LINKS.BLOG))),
    h('p.dim.center', (korean ? '' : tr('The website is in Korean.', '홈페이지는 한국어로 제공됩니다.') + ' ')
      + tr('Links open in your browser, phone or mail app. Your design is not sent.', '버튼을 누르면 브라우저·전화·메일 앱이 열립니다. 설계는 전송되지 않습니다.')),
    legalRow);
}

/** Night sky with thin orbits and one flight path that rises to a bright point. */
function paintSky(canvas) {
  const w = canvas.clientWidth, height = canvas.clientHeight, ratio = devicePixelRatio || 1;
  if (!w || !height) return;
  canvas.width = w * ratio;
  canvas.height = height * ratio;
  const c = canvas.getContext('2d');
  c.scale(ratio, ratio);
  for (let i = 0; i < 4; i++) {
    c.strokeStyle = `rgba(255,255,255,${(34 - 5 * i) / 255})`;
    c.beginPath(); c.arc(w, height * 0.62, 110 + 62 * i, 0, 2 * Math.PI); c.stroke();
  }
  const x = w - 44, y = 34, x0 = w * 0.45, y0 = 68;
  const trail = c.createLinearGradient(x0, y0, x, y);
  trail.addColorStop(0, 'rgba(240,138,28,0)');
  trail.addColorStop(1, '#f08a1c');
  c.strokeStyle = trail;
  c.lineWidth = 3;
  c.lineCap = 'round';
  c.beginPath(); c.moveTo(x0, y0); c.quadraticCurveTo(w * 0.74, 66, x, y); c.stroke();
  const glow = c.createRadialGradient(x, y, 0, x, y, 26);
  glow.addColorStop(0, 'rgba(255,194,122,.56)');
  glow.addColorStop(1, 'rgba(255,194,122,0)');
  c.fillStyle = glow;
  c.beginPath(); c.arc(x, y, 26, 0, 2 * Math.PI); c.fill();
  c.fillStyle = '#fff';
  c.beginPath(); c.arc(x, y, 4, 0, 2 * Math.PI); c.fill();
}

/** The topic becomes the mail subject (also in Korean, for the people who answer). */
function chooseTopic() {
  const korean = info.language === 'ko';
  const topics = [['kit', tr('Buying a kit', '키트 구매'), '키트 구매'], ['class', tr('School or group classes', '학교·단체 교육'), '학교·단체 교육'],
    ['partner', tr('Partnership', '협력'), '협력'], ['app', tr('App problem', '앱 오류'), '앱 오류']];
  const close = openSheet([h('h2', icon('ic_mail', 24), tr('What is your message about?', '어떤 문의인가요?')), h('p'),
    topics.map(([key, label, inKorean]) => h('button.option', { onclick: () => {
      close();
      const subject = '[Rocketry Design] ' + (korean ? label : `${label} (${inKorean})`);
      // Only a problem report carries anything beyond the subject: the app version.
      const body = key === 'app' ? `\n\n${tr('App version:', '앱 버전:')} ${info.version} (${info.platform})` : '';
      openLink(`mailto:${LINKS.EMAIL}?subject=${encodeURIComponent(subject)}` + (body ? '&body=' + encodeURIComponent(body) : ''));
    } }, label))], [[cancelText()]]);
}

function license() {
  openSheet([h('h2', tr('Engine & license', '엔진 및 라이선스')), h('p', 'Rocketry Design\n\nSimulation engine, design drawing and component icons based on OpenRocket 24.12\n'
    + 'Copyright © Sampo Niskanen and contributors\nGPL-3.0-or-later\nhttps://github.com/openrocket/openrocket\n\n'
    + tr('This is an independent app based on OpenRocket, not an official OpenRocket app.',
      'OpenRocket을 기반으로 만든 별도의 앱이며, OpenRocket 공식 앱이 아닙니다.') + '\n\n'
    + tr('Source code', '소스 코드') + ': ' + LINKS.SOURCE + '\n\n'
    + tr('This program comes with no warranty. You may share and change it under the GPL.',
      '이 프로그램은 어떠한 보증도 제공하지 않으며, GPL에 따라 공유하고 수정할 수 있습니다.') + '\n\n'
    + tr('Predictions are estimates that depend on the design and launch conditions. They do not show that a launch is safe.',
      '예측값은 설계와 발사 조건에 따라 달라지는 추정값이며, 발사가 안전하다는 뜻이 아닙니다.'))],
  [[okText()], [tr('Read the license', '라이선스 전문'), () => openSheet([h('h2', tr('Read the license', '라이선스 전문')), h('pre', LICENSES)], [[okText()]])]]);
}

// Only the web version is loaded from the internet. Not shared with the Android app, so not in texts.tsv (AI translations).
const WEB_PRIVACY = {
  ko: '이 앱은 개인정보를 수집하거나 공유하지 않으며, 광고·사용 분석 기능이 없습니다. 웹 버전은 GitHub Pages에서 받으며, GitHub가 접속 기록(IP 주소 등)을 남길 수 있습니다. 설계와 계산은 이 브라우저 안에서만 처리되고 전송되지 않습니다.',
  en: 'This app does not collect or share personal data. It has no ads or analytics. The web version is loaded from GitHub Pages, which may keep access logs such as IP addresses. Designs and calculations stay in this browser and are not sent.',
  ja: 'このアプリは個人情報を収集・共有せず、広告や利用分析の機能もありません。ウェブ版は GitHub Pages から読み込まれ、GitHub が IP アドレスなどのアクセス記録を残す場合があります。設計と計算はこのブラウザー内だけで行われ、送信されません。',
  'zh-Hans': '本应用不收集或分享个人数据，也没有广告或使用分析功能。网页版从 GitHub Pages 加载，GitHub 可能会保留 IP 地址等访问记录。设计和计算只在此浏览器中进行，不会被发送。',
  es: 'Esta app no recopila ni comparte datos personales, y no tiene anuncios ni análisis de uso. La versión web se carga desde GitHub Pages, que puede guardar registros de acceso como direcciones IP. Los diseños y cálculos se quedan en este navegador y no se envían.',
  fr: 'Cette app ne collecte ni ne partage de données personnelles, et n’a ni publicité ni analyse d’utilisation. La version web est chargée depuis GitHub Pages, qui peut conserver des journaux d’accès comme les adresses IP. Les conceptions et les calculs restent dans ce navigateur et ne sont pas envoyés.',
  de: 'Diese App erhebt und teilt keine personenbezogenen Daten und hat weder Werbung noch Nutzungsanalyse. Die Webversion wird von GitHub Pages geladen, das Zugriffsprotokolle wie IP-Adressen speichern kann. Entwürfe und Berechnungen bleiben in diesem Browser und werden nicht gesendet.'
};

function privacy() {
  openSheet([h('h2', tr('Privacy', '개인정보 안내')),
    h('p', (info.platform === 'Web' ? WEB_PRIVACY[info.language] || WEB_PRIVACY.en
      : tr('This app does not collect or share personal data. It has no internet access, ads or analytics.',
        '이 앱은 개인정보를 수집하거나 공유하지 않으며, 인터넷 연결·광고·사용 분석 기능이 없습니다.')) + '\n\n'
      + tr('Designs stay on your device unless you save them somewhere else. The app reads and saves files only where you choose.',
        '설계는 다른 곳에 저장하지 않는 한 기기에만 보관됩니다. 파일은 직접 선택한 위치에서만 열고 저장합니다.') + '\n\n'
      + tr('Links, calls and email open in other apps, which follow their own privacy policies. If you contact us, we receive what you send.',
        '링크·전화·이메일은 다른 앱에서 열리며, 해당 앱과 서비스의 개인정보 처리방침이 적용됩니다. 문의하시면 보내신 내용이 로켓트리에 전달됩니다.')
      + '\n\n' + LINKS.EMAIL + '\n' + LINKS.PRIVACY)],
    [[okText()], [tr('Privacy policy', '개인정보처리방침'), () => openLink(LINKS.PRIVACY)]]);
}

// ---- Start

async function start() {
  const loaded = await ask('load');
  main([], error => { if (error) console.error(error); });
  info = call('start', loaded.languages.join(','));
  info.version = loaded.version;
  info.platform = loaded.platform || 'iOS';
  build();
  const kept = loaded.kept;
  let shown = null;
  if (kept && kept.ork) {
    try { shown = call('open', kept.ork, kept.language || ''); } catch (error) { console.error('Design not restored', error); }
  }
  dirty = !!shown && !!kept.dirty;
  show((shown || call('blank')).snapshot);
  if (shown && TABS.includes(kept.tab)) showTab(kept.tab);
  if (!shown) say(startHint());
  document.body.dataset.ready = 'true';
  openWaiting();
}

addEventListener('load', () => {
  const script = document.createElement('script');
  script.src = 'engine.js';
  script.onload = () => start().catch(showFailure);
  script.onerror = () => showFailure(new Error('engine.js'));
  document.head.append(script);
});

function showFailure(error) {
  console.error(error);
  document.getElementById('app').replaceChildren(h('div.starting', { role: 'alert' }, 'Rocketry Design: ' + (error && error.message || error)));
}
