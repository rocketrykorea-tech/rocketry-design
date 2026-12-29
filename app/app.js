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
const metric = (name, value, more) => h('div.metric', h('span.dim', name), h('b', value), more && h('span.dim', more));
const fact = (name, value) => h('div.fact', h('span', name), h('span', value));

/** A tappable row: icon, title over a line of text, then an optional value and a symbol at the end. */
const row = (image, title, more, value, end, onclick) => h('button.item', { onclick },
  h('span.symbol', image.startsWith('part_') ? partIcon(image.slice(5), 40) : icon(image, 24)),
  h('span.grow', h('b', title), more && h('span.dim', more)), value && h('span.value', value), end && icon(end, 20));

/** One of several choices, or something that is on or off by itself. */
const chipButton = (text, pressed, onclick) => h('button.chip', { onclick, 'aria-pressed': String(pressed) }, text);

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

const TABS = ['design', 'launch', 'company'];
let S = null;                     // the engine's last snapshot
let tab = 'design', detail = false;
/** Stability when the shown part was opened: the chip shows the change since then. */
let openedStability = null;
let flight = null, previous = null, stale = false;
let dirty = false, busy = false, refused = null;
let ui = {};

/** A message over the page: gone after a moment, unless work is going on. */
let hiding = 0;
function say(text, bad) {
  clearTimeout(hiding);
  ui.status.textContent = text;
  ui.status.classList.toggle('bad', !!bad);
  ui.status.classList.toggle('on', !!text);
  if (!busy) hiding = setTimeout(() => ui.status.classList.remove('on'), bad ? 8000 : 3500);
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
  openSheet([h('h2', tr('Discard unsaved changes?', '저장하지 않은 변경 사항을 버릴까요?')),
    h('p', tr('The current design has changes that are not saved to an ORK file.', '현재 설계에 ORK 파일로 저장하지 않은 변경 사항이 있습니다.'))],
  [[cancelText()], [tr('Discard', '버리기'), action]]);
}

function adopt(message, source, done) {
  job(message, source, answer => {
    flight = previous = null;
    stale = dirty = detail = false;
    openedStability = null;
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

function showMenu() {
  if (busy || !S) return;
  const option = (image, text, action) => h('button.option', { onclick: () => { close(); action(); } }, icon(image, 24), text);
  const language = info.languages.find(l => l.tag === info.language).name;
  const close = openSheet([option('ic_new', tr('New design', '새 설계'), () => confirmDiscard(newDesign)),
    option('ic_open', tr('Open a file (ORK)', '파일 열기 (ORK)'), () => confirmDiscard(openFile)),
    option('ic_design', tr('Example rockets', '예시 로켓'), () => openExamples(null)),
    option('ic_language', tr('Language', '언어') + ': ' + language, chooseLanguage)], [[cancelText()]]);
}

// ---- Frame

function build() {
  document.documentElement.lang = info.language;
  ui = { pages: {}, tabs: {} };
  // One line: the design's name, undo, redo, save, and everything else in a menu.
  ui.title = h('button.title.grow', { onclick: () => { if (S) openPart(S.rows[0].id); } }, h('h1', 'Rocketry Design')); // the rocket's own name
  ui.undo = iconButton('ic_undo', tr('Undo', '실행 취소'), () => edit('undo'));
  ui.redo = iconButton('ic_redo', tr('Redo', '다시 실행'), () => edit('redo'));
  ui.save = iconButton('ic_save', tr('Save ORK', 'ORK 저장'), saveFile);
  ui.menu = iconButton('ic_more', tr('Menu', '메뉴'), showMenu);
  ui.status = h('div', { id: 'status', role: 'status', onclick: () => ui.status.classList.remove('on') });
  ui.busy = h('div', { id: 'busy' });

  // The rocket with its main numbers stays above the parts list and a part's settings.
  ui.rocket = new RocketSketch({ sheet: false, pick: id => { if (id) openPart(id); }, fit: tr('Fit', '맞춤') });
  ui.stability = h('button.stability', { onclick: showStability });
  ui.length = h('span.dim');
  ui.mass = h('span.dim');
  ui.expand = iconButton('ic_expand', tr('Larger drawing', '그림 크게 보기'), showBig);
  ui.figure = h('div', { id: 'figure', hidden: true }, ui.rocket.canvas, h('div.facts', ui.stability, ui.length, ui.mass, ui.expand));

  for (const name of TABS) ui.pages[name] = h('main.page.' + name, { role: 'tabpanel', hidden: name !== 'design' });
  buildDesign(ui.pages.design);
  buildLaunch(ui.pages.launch);
  buildCompany(ui.pages.company);
  // The page's main action stays in reach.
  ui.addPart = button(tr('Add a part', '부품 추가'), 'tonal', chooseAnyPart, 'ic_add');
  ui.calculate = button(tr('Run simulation', '시뮬레이션 실행'), 'filled', simulate, 'ic_play');
  ui.bottom = h('div', { id: 'bottom' }, ui.addPart, ui.calculate);
  const names = { design: tr('Design', '설계'), launch: tr('Launch', '발사'), company: tr('ROCKETRY', '로켓트리') };
  const images = { design: 'ic_design', launch: 'ic_launchpad', company: 'ic_brand' };
  for (const name of TABS) {
    // The design tab itself always leads to the list.
    ui.tabs[name] = h('button', { role: 'tab', onclick: () => { commitPending(); if (name === 'design') detail = false; showTab(name); } },
      icon(images[name], 24), h('span', names[name]));
  }
  ui.frame = document.getElementById('app');
  ui.nav = h('nav', { role: 'tablist' }, TABS.map(name => ui.tabs[name]));
  ui.frame.replaceChildren(h('header', icon('ic_brand', 26), ui.title, ui.undo, ui.redo, ui.save, ui.menu), ui.busy, ui.figure,
    h('div', { id: 'pages' }, TABS.map(name => ui.pages[name]), ui.status), ui.bottom, ui.nav);
  showTab('design');
}

/** Whether the drawing is beside the page (style.css). */
const wideScreen = matchMedia('(min-width: 1000px) and (min-height: 600px)');

/** Lays the page out for the tab, for the list or an open part, and for the window. */
function layout() {
  if (!ui.figure) return;
  const pinned = screenHeight >= 600, open = partOpen(), parent = pinned ? ui.frame : ui.pages.design;
  if (ui.figure.parentNode !== parent) {
    if (pinned) ui.frame.insertBefore(ui.figure, document.getElementById('pages')); else parent.prepend(ui.figure);
  }
  // On short windows the drawing scrolls with the page, and the main action stands beside the tabs.
  if (pinned !== (ui.bottom.parentNode === ui.frame)) {
    if (pinned) ui.frame.insertBefore(ui.bottom, ui.nav); else ui.nav.append(ui.bottom);
  }
  ui.figure.hidden = !S || tab !== 'design';
  ui.list.hidden = open;
  ui.detail.hidden = !open;
  ui.addPart.hidden = tab !== 'design';
  ui.calculate.hidden = tab !== 'launch';
  ui.bottom.hidden = tab === 'company' || (tab === 'design' && open);
  ui.frame.classList.toggle('beside', pinned && !ui.figure.hidden);
  ui.rocket.sheet = wideScreen.matches;
  ui.rocket.selected = open ? S.selected : null;
  ui.rocket.draw();
}

const partOpen = () => detail && !!S && selectedRow() >= 0;

// The height without the keyboard: it only changes when the width does, or when it grows.
let screenHeight = innerHeight, screenWidth = innerWidth;
addEventListener('resize', () => {
  const typing = document.activeElement && document.activeElement.matches('input:not([type=checkbox])');
  if (innerWidth !== screenWidth || !typing || innerHeight > screenHeight) screenHeight = innerHeight;
  screenWidth = innerWidth;
  layout();
});
// While typing, only the drawing and the page are left above the keyboard.
document.addEventListener('focusin', event => {
  if (event.target.matches('.page input:not([type=checkbox])')) document.body.classList.add('typing');
});
document.addEventListener('focusout', () => document.body.classList.remove('typing'));

function showTab(name) {
  commitPending();
  tab = name;
  for (const t of TABS) {
    ui.pages[t].hidden = t !== name;
    ui.tabs[t].setAttribute('aria-selected', String(t === name));
  }
  layout();
}

function controls() {
  if (!ui.frame) return;
  const idle = !busy && !!S, on = (element, enabled) => { element.disabled = !enabled; };
  ui.busy.classList.toggle('on', busy);
  for (const element of [ui.save, ui.menu, ui.addPart, ui.title]) on(element, idle);
  on(ui.tabs.launch, !!S);
  if (!S) return;
  on(ui.undo, idle && S.canUndo);
  on(ui.redo, idle && S.canRedo);
  const at = listed().findIndex(r => r.id === S.selected);
  on(ui.previousPart, idle && at > 0);
  on(ui.nextPart, idle && at >= 0 && at < listed().length - 1);
  on(ui.addHere, idle && S.add.some(o => o.enabled));
  on(ui.deletePart, idle);
  ui.deletePart.hidden = !S.canDelete;
  on(ui.moveUp, idle && S.canMoveUp);
  on(ui.moveDown, idle && S.canMoveDown);
  on(ui.motorChoose, idle && !!S.motor);
  on(ui.motorRemove, idle && !!(S.motor && S.motor.digest));
  on(ui.calculate, idle && 'body' in S.built && 'motor' in S.built);
  // Typing during a calculation would be lost.
  for (const element of document.querySelectorAll('[data-field], [data-step]')) on(element, idle);
}

const selectedRow = () => S.rows.findIndex(r => r.id === S.selected);
const described = row => (row.name === row.type ? '' : row.type + (row.size ? '  ·  ' : '')) + row.size;

/** The parts, without the rocket itself and its only stage. */
function listed() {
  const stages = S.rows.filter(r => r.depth === 1).length;
  return S.rows.filter(r => r.depth > (stages > 1 ? 0 : 1));
}

// ---- Showing the design

function show(next) {
  S = next;
  const chosen = S.rows[selectedRow()];
  const fresh = Object.keys(S.built).join() === 'nose' && S.rows.length === 3;
  ui.rocket.set(S.figure, detail ? S.selected : null);
  ui.examplesCard.hidden = !fresh;
  if (fresh) loadTiles();
  bindSummary();
  if (chosen) {
    ui.detailName.textContent = chosen.name;
    ui.detailMass.textContent = chosen.mass;
  }
  bindList();
  bindNext();
  ui.settings.bind(S.selected, S.fields, S.fieldError);
  ui.conditions.bind('conditions', S.conditions, S.fieldError);
  ui.finCard.hidden = !S.fin;
  bindMotor();
  bindLaunch();
  ui.staleNote.hidden = !stale;
  layout();
  controls();
}

// ---- Design

function buildDesign(page) {
  ui.warnings = h('div.note');
  ui.tree = h('div');
  ui.next = h('div');
  ui.exampleTiles = {};
  const tiles = info.examples.filter(e => e.file).map(example => {
    const sketch = ui.exampleTiles[example.key] = new RocketSketch({ sheet: false, marks: false });
    sketch.canvas.setAttribute('aria-hidden', 'true');
    return h('button.example', { onclick: () => openExamples(example) }, sketch.canvas, h('span', example.name));
  });
  ui.examplesCard = h('div.examples', { hidden: true },
    h('div.row', h('h2.grow', tr('Start from an example rocket', '예시 로켓으로 시작')), h('button.plain', { onclick: () => openExamples(null) }, tr('See all', '모두 보기'))),
    h('div.strip', tiles));
  ui.list = h('div', ui.warnings, ui.tree, ui.next, ui.examplesCard);
  ui.detail = buildDetail();
  page.append(ui.list, ui.detail);
}

/** Stability means little before there are fins and a motor. */
const judged = () => S.figure.summary.calibers !== null && 'fins' in S.built && 'motor' in S.built;

function bindSummary() {
  const s = S.figure.summary, known = judged(), low = known && s.calibers < 1;
  ui.title.firstChild.textContent = s.name;
  ui.rocket.showCp = known;
  ui.rocket.canvas.setAttribute('aria-label', `${tr('Side', '측면도')}, CG ${millimeters(s.cgX)}` + (known ? `, CP ${millimeters(s.cpX)}` : ''));
  const change = known && partOpen() && openedStability !== null ? s.calibers - openedStability : 0;
  const value = (known ? s.calibers.toFixed(2) + ' cal' : '–') + (Math.abs(change) >= 0.005 ? ` (${change < 0 ? '−' : '+'}${Math.abs(change).toFixed(2)})` : '');
  const full = (low ? tr('Low stability', '안정성 낮음') : tr('Stability', '안정성')) + ' ' + value;
  ui.stability.className = 'stability' + (low ? ' low' : known ? ' good' : '');
  ui.stability.setAttribute('aria-label', full);
  // Long words must not push the length and mass aside: then without "low", then without any.
  for (const text of [full, tr('Stability', '안정성') + ' ' + value, value]) {
    ui.stability.replaceChildren(...(low && text !== full ? [icon('ic_warning', 16), text] : [text]));
    if (ui.stability.offsetWidth <= ui.figure.offsetWidth * 0.5) break;
  }
  ui.length.textContent = (s.length * 1000).toFixed(0) + ' mm';
  ui.mass.textContent = (s.mass * 1000).toFixed(1) + ' g';
  setNote(ui.warnings, s.warnings.join('\n'));
}

function showStability() {
  if (!S) return;
  const s = S.figure.summary, known = judged();
  const bar = h('div.bar');
  if (known) {
    const marker = h('i');
    marker.style.left = Math.max(0, Math.min(4, s.calibers)) * 25 + '%';
    bar.append(marker);
  }
  const labels = h('div.bar-labels', [0, 1, 2, 3, 4].map(n => {
    const label = h('span', n === 4 ? '4 cal' : n);
    label.style.left = n * 25 + '%';
    return label;
  }));
  openSheet([h('h2', tr('What is stability?', '안정성이란?')),
    h('p', tr('A rocket flies straight when its center of gravity (CG) is ahead of its center of pressure (CP). The distance between them, divided by the body diameter, is the stability in calibers (cal).',
      '무게중심(CG)이 압력중심(CP)보다 앞에 있어야 로켓이 똑바로 납니다. 그 거리를 동체 지름으로 나눈 값이 안정성(cal)입니다.')), bar, labels,
    h('p.dim', !known ? tr('Shown once there are fins and a motor.', '날개와 모터를 추가하면 표시됩니다.')
      : s.calibers < 1 ? tr('Margin is below 1 caliber: consider larger fins or more nose weight.',
        '안정성이 1 cal보다 낮습니다. 날개를 키우거나 노즈콘 쪽을 더 무겁게 해 보세요.')
        : tr('1 cal or more is the usual rule for a stable flight.', '보통 1 cal 이상이면 안정적으로 난다고 봅니다.')),
    known && h('p.dim', tr('%.1f %% of length  ·  at Mach %.2f', '길이의 %.1f %%  ·  Mach %.2f 기준')
      .replace('%.1f', s.percent.toFixed(1)).replace('%%', '%').replace('%.2f', s.mach.toFixed(2))),
    fact(tr('CG from tip', '무게중심 CG'), millimeters(s.cgX)), fact(tr('CP from tip', '압력중심 CP'), known ? millimeters(s.cpX) : '–'),
    fact(tr('Max diameter', '최대 지름'), millimeters(s.diameter)), fact(tr('Mass with motor', '무게 (모터 포함)'), (s.mass * 1000).toFixed(1) + ' g'),
    fact(tr('Mass without motor', '무게 (모터 제외)'), (s.massEmpty * 1000).toFixed(1) + ' g')], [[okText()]]);
}

/** Side view with the nose at the top, and the view from behind. Tapping a part opens its settings. */
function showBig() {
  if (!S) return;
  const s = S.figure.summary, known = judged();
  const { content, close } = openScreen(s.name, true);
  const pick = id => { if (id) { close(); openPart(id); } };
  const side = new RocketSketch({ upright: true, pick, fit: tr('Fit', '맞춤') }), back = new RocketSketch({ pick, fit: tr('Fit', '맞춤') });
  back.view = 'back';
  side.showCp = known;
  side.canvas.setAttribute('aria-label', tr('Side', '측면도'));
  back.canvas.setAttribute('aria-label', tr('Back', '후면도'));
  content.append(h('p.dim', tr('Pinch to zoom, tap a part to open its settings.', '두 손가락으로 확대하고, 부품을 누르면 설정이 열립니다.')),
    h('div.big', side.canvas, h('div', h('div.dim', tr('Back', '후면도')), back.canvas, h('b.cg', 'CG ' + millimeters(s.cgX)),
      known && h('b.cp', 'CP ' + millimeters(s.cpX)), h('div.dim', tr('from the nose tip', '노즈콘 끝에서 잰 거리')))));
  side.set(S.figure, null);
  back.set(S.figure, null);
}

function setNote(element, text) {
  element.textContent = text;
  element.hidden = !text;
}

/** Every motor follows its mount. */
function bindList() {
  const rows = listed(), top = rows.length ? rows[0].depth : 0, items = [];
  const add = (item, depth, key) => {
    item.style.paddingLeft = 8 + 14 * Math.min(4, depth) + 'px';
    item.dataset.id = key;
    items.push(item);
  };
  for (const part of rows) {
    add(row('part_' + part.icon, part.name, described(part), part.mass, 'ic_next', () => openPart(part.id)), part.depth - top, part.id);
    const mount = S.mounts.find(m => m.id === part.id);
    if (!mount) continue;
    add(row('ic_motor', mount.motor.name || tr('No motor yet.', '아직 모터가 없습니다.'), mount.motor.digest ? tr('Motor', '모터') : tr('Choose motor', '모터 선택'),
      mount.motor.mass, 'ic_next', () => chooseMotor(mount.id, mount.motor)), part.depth - top + 1, 'motor ' + part.id);
  }
  ui.tree.replaceChildren(...items);
}

/** What to add next, and what follows; nothing once the rocket is complete. */
function bindNext() {
  const texts = {
    nose: [tr('Nose cone', '노즈콘'), tr('The front of the rocket', '로켓의 맨 앞부분'), 'part_nosecone'],
    body: [tr('Body tube', '동체'), tr('Holds all the other parts', '다른 부품이 들어가는 부분'), 'part_bodytube'],
    fins: [tr('Fins', '날개'), tr('Keep the rocket flying straight', '로켓이 똑바로 날게 함'), 'part_trapezoidfin'],
    motor: [tr('Motor', '모터'), tr('Choose one (default: Estes A3-4T)', '모터 고르기 (기본: Estes A3-4T)'), 'ic_motor'],
    recovery: [tr('Recovery', '회수 장치'), tr('Parachute or streamer', '낙하산 또는 스트리머'), 'part_parachute']
  };
  const left = Object.keys(texts).filter(step => !S.built[step]);
  ui.next.replaceChildren();
  if (!left.length) return;
  const [name, hint, image] = texts[left[0]];
  const next = row(image, tr('Add: %s', '%s 추가').replace('%s', name), hint, '', 'ic_add', () => doStep(left[0]));
  next.classList.add('now');
  next.dataset.next = left[0];
  ui.next.append(next);
  if (left.length > 1) ui.next.append(h('p.dim.then', tr('Then: ', '그다음: ') + left.slice(1).map(step => texts[step][0]).join(' → ')));
}

function doStep(step) {
  if (busy) return;
  const body = 'body' in S.built;
  if (step === 'nose') buildPart('Nosecone');
  else if (step === 'body') buildPart('Bodytube');
  else if (!body) buildPart('Parachute'); // says what is missing
  else if (step === 'fins') chooseKind(tr('Choose the fins', '날개 모양 선택'), ['Trapezoidal', 'Elliptical', 'Freeform', 'Tubefin']);
  else if (step === 'recovery') chooseKind(tr('Choose the recovery device', '회수 장치 선택'), ['Parachute', 'Streamer']);
  else if (S.mounts.length) chooseMotor(S.mounts[0].id, S.mounts[0].motor);
  else addMotor();
}

/** Component tiles in groups; faded ones have no place yet. */
function tiles(options, grouped, placed, action) {
  const box = h('div');
  let group = null, grid = null;
  for (const option of options) {
    if (!grid || (grouped && option.group !== group)) {
      group = option.group;
      if (grouped) box.append(h('div.dim', group));
      box.append(grid = h('div.tiles'));
    }
    const tile = h('button.tile', { onclick: () => action(option.key) }, partIcon(option.icon, 50), h('span', option.label));
    tile.dataset.key = option.key;
    if (placed) tile.setAttribute('aria-disabled', String(!option.place));
    grid.append(tile);
  }
  return box;
}

function chooseTile(title, options, grouped, placed, action) {
  commitPending();
  const close = openSheet([h('h2', title), tiles(options, grouped, placed, key => { close(); action(key); })], [[cancelText()]]);
}

const chooseAnyPart = () => { if (S && !busy) chooseTile(tr('Add a part', '부품 추가'), S.add, true, true, buildPart); };
const chooseKind = (title, keys) => chooseTile(title, S.add.filter(o => keys.includes(o.key)), false, true, buildPart);

/** Adds a part where it belongs and opens its settings. */
function buildPart(key) {
  if (busy) return;
  if (!S.add.find(o => o.key === key).place) {
    say(tr('Add a body tube first.', '먼저 동체를 추가하세요.'), true);
    return;
  }
  edit('build', [key], () => {
    added();
    openPart(S.selected);
    if (key === 'Freeform') editFin();
  });
}

function added() {
  const part = S.rows[selectedRow()];
  if (part) say(tr('Added: ', '추가했습니다: ') + part.name);
}

// ---- One part

function buildDetail() {
  ui.previousPart = iconButton('ic_previous', tr('Previous part', '이전 부품'), () => stepPart(-1));
  ui.nextPart = iconButton('ic_next', tr('Next part', '다음 부품'), () => stepPart(1));
  ui.detailName = h('h2.grow');
  ui.detailMass = h('span.dim');
  const bar = h('div.part-bar', iconButton('ic_back', tr('Parts list', '부품 목록'), showList), ui.detailName, ui.detailMass, ui.previousPart, ui.nextPart);
  ui.finCard = button(tr('Edit the points', '점을 옮겨 모양 바꾸기'), 'tonal', editFin, 'ic_design');
  ui.motorText = h('b');
  ui.motorNote = h('p.dim');
  ui.motorChoose = button(tr('Choose motor', '모터 선택'), 'tonal', () => chooseMotor(S.selected, S.motor));
  ui.motorRemove = button(tr('Remove', '모터 제거'), 'plain', () => edit('removeMotor'));
  ui.motorCard = h('div.box-card', { hidden: true }, h('div.dim', tr('Motor', '모터')), ui.motorText, ui.motorNote, h('div.row', ui.motorChoose, ui.motorRemove));
  ui.settings = new FieldPanel((key, value, more) => edit('set', [key, value, more ? 'more' : '']));
  ui.addHere = button(tr('Add a part inside', '이 부품 안에 추가'), 'tonal', () =>
    chooseTile(tr('Add a part inside', '이 부품 안에 추가'), S.add.filter(o => o.enabled), true, false,
      key => edit('add', [key], () => { added(); openPart(S.selected); })), 'ic_add');
  ui.moveUp = button(tr('Up', '위로'), 'tonal', () => edit('up'), 'ic_up');
  ui.moveDown = button(tr('Down', '아래로'), 'tonal', () => edit('down'), 'ic_down');
  ui.settings.extras.append(ui.addHere, h('div.row', ui.moveUp, ui.moveDown));
  ui.deletePart = button(tr('Delete this part', '이 부품 삭제'), 'plain.delete', () => { commitPending(); detail = false; edit('delete'); });
  return h('div', { hidden: true }, bar, ui.finCard, ui.motorCard, ui.settings.view, ui.deletePart);
}

function showList() {
  commitPending();
  detail = false;
  openedStability = null;
  bindSummary();
  layout();
  ui.pages.design.scrollTop = 0;
}

/** Shows a part's settings below the drawing. */
function openPart(id) {
  if (busy || !S || !id) return;
  commitPending();
  const same = partOpen() && id === S.selected;
  if (!same) openedStability = judged() ? S.figure.summary.calibers : null;
  detail = true;
  edit('select', [id]);
  showTab('design');
  if (!same) ui.pages.design.scrollTop = 0;
}

function stepPart(by) {
  commitPending();
  const rows = listed(), next = rows[rows.findIndex(r => r.id === S.selected) + by];
  if (next) openPart(next.id);
}

function bindMotor() {
  const motor = S.motor;
  ui.motorCard.hidden = !motor || !motor.mount;
  if (!motor) return;
  ui.motorText.textContent = motor.name || tr('None', '없음');
  const delay = motor.delay === 'P' ? 'P' : `${Number(motor.delay)} s`;
  ui.motorNote.textContent = (motor.digest ? tr('Delay ', '지연 ') + delay + '  ·  ' : '')
    + `${info.labels['TCMotorSelPan.MotorMountDimensions']} ${(motor.diameter * 1000).toFixed(1)} × ${(motor.length * 1000).toFixed(1)} mm`;
}

function fieldMessage(error) {
  const reason = error.slice(error.indexOf(':') + 1).trim();
  if (reason === 'not a number') return tr('Enter a number', '숫자를 입력하세요');
  if (reason === 'empty') return tr('Enter a value', '내용을 입력하세요');
  return reason.replace('range ', tr('Allowed range: ', '입력 범위: '));
}

/**
 * Component settings and launch conditions, one per line: the usual ones, then a switch for all
 * others. Rebuilt only when another owner or other fields are shown; otherwise refreshed in place,
 * so the field that is typed in keeps its focus.
 */
class FieldPanel {
  constructor(apply) {
    this.apply = apply;
    this.box = h('div');
    this.more = h('div');
    this.extras = h('div.extras', { hidden: true });
    this.views = new Map();
    this.all = [];
    this.keys = '';
    this.switch = h('input', { type: 'checkbox', onchange: () => {
      commitPending();
      this.extras.hidden = !this.switch.checked;
      this.bind(this.owner, this.all, null);
      controls();
    } });
    this.advanced = h('label.check', { hidden: true }, h('span', tr('Advanced settings', '고급 설정')), this.switch);
    this.view = h('div', this.box, this.advanced, this.more, this.extras);
  }

  /** The basic fields or the others, with only the section headers that have fields below them. */
  static part(all, basic) {
    const fields = [];
    let header = null;
    for (const field of all) {
      if (field.kind === 'HEADER') { header = field; continue; }
      if (field.basic !== basic) continue;
      if (header) fields.push(header);
      header = null;
      fields.push(field);
    }
    return fields;
  }

  bind(owner, all, error) {
    this.all = all;
    const basic = FieldPanel.part(all, true), others = FieldPanel.part(all, false);
    this.advanced.hidden = !others.length;
    const more = this.switch.checked ? others : [], keys = JSON.stringify([basic, more].map(list => list.map(f => [f.key, f.choices])));
    if (owner !== this.owner || keys !== this.keys) {
      this.owner = owner;
      this.keys = keys;
      this.views.clear();
      this.box.replaceChildren(...basic.map(field => this.add(field)));
      this.more.replaceChildren(...more.map(field => this.add(field)));
    } else {
      for (const field of [...basic, ...more]) this.views.get(field.key).refresh(field);
    }
    if (!error) return;
    const view = this.views.get(error.split(':')[0]);
    if (!view) return;
    if (view.mark) view.mark();
    say(tr('Not applied: ', '적용되지 않았습니다: ') + fieldMessage(error), true);
  }

  add(field) {
    let view = { refresh() {} }, element;
    if (field.kind === 'HEADER') {
      element = h('h2.section', field.label);
    } else if (field.kind === 'INFO') {
      element = h('div.setting', h('span.grow.dim', field.label), h('b'));
      view = { refresh: f => { element.lastChild.textContent = `${f.value} ${f.unit}`.trim(); } };
    } else if (field.kind === 'TOGGLE') {
      const input = h('input', { type: 'checkbox', onchange: () => this.apply(field.key, String(input.checked)) });
      view = { refresh: f => { input.checked = f.choice === 1; } };
      input.dataset.field = field.key;
      element = h('label.check', h('span', field.label), input);
    } else if (field.kind === 'CHOICE') {
      const input = h('select', { onchange: () => this.apply(field.key, input.value) },
        field.choices.map((choice, i) => h('option', { value: String(i) }, choice)));
      view = { refresh: f => { input.value = String(f.choice); } };
      input.dataset.field = field.key;
      element = h('label.setting', h('span.grow', field.label), h('span.control.wide', input, icon('ic_chevron', 20)));
    } else {
      [element, view] = this.input(field);
    }
    this.views.set(field.key, view);
    view.refresh(field);
    return element;
  }

  input(field) {
    const number = field.kind !== 'TEXT';
    let applied = field.value, size = field.step;
    const input = h('input', {
      type: 'text', autocomplete: 'off', spellcheck: false, enterKeyHint: 'done',
      // The decimal keyboard has no minus sign, which positions and angles need.
      inputMode: field.kind === 'INTEGER' ? 'numeric' : number && !field.signed ? 'decimal' : 'text',
      'aria-label': field.unit ? `${field.label} (${field.unit})` : field.label,
      onfocus: () => { if (number) setTimeout(() => { if (document.activeElement === input) input.select(); }); },
      onkeydown: event => { if (event.key === 'Enter' && !event.isComposing) input.blur(); },
      onchange: () => {
        const text = input.value.trim();
        if (text !== applied) this.apply(field.key, text);
      }
    });
    input.setAttribute('autocapitalize', 'off');
    input.dataset.field = field.key;
    /** One press; more: the button stays down, so it goes with the change before. */
    const press = (direction, more) => {
      const value = Number(input.value.trim().replace(',', '.'));
      if (busy || !input.value.trim() || !Number.isFinite(value)) return false;
      let next = Math.round((value + direction * size) * 1e4) / 1e4;
      if (value > 0 && next < 0) next = 0;
      if (next === value) return false;
      this.apply(field.key, String(next), more);
      return true;
    };
    const control = !number ? h('span.control.wide', input) : h('span.control.stepper',
      FieldPanel.stepButton('ic_remove', field.label + ' −', -1, press),
      h('span.value-box', { onclick: () => input.focus() }, input, field.unit && h('small', { 'aria-hidden': 'true' }, field.unit)),
      FieldPanel.stepButton('ic_add', field.label + ' +', 1, press));
    return [h('div.setting', h('span.grow', field.label), control), {
      refresh: f => {
        applied = f.value;
        size = f.step;
        input.value = f.value;
        control.classList.remove('bad');
        input.removeAttribute('aria-invalid');
      },
      // The refused text is gone (the field shows its value again), so it only has to be pointed out.
      mark: () => { control.classList.add('bad'); input.setAttribute('aria-invalid', 'true'); }
    }];
  }

  /** Holding the button down repeats it. */
  static stepButton(image, label, direction, press) {
    let timer = 0, held = false;
    const stop = () => { clearTimeout(timer); timer = 0; };
    const element = iconButton(image, label, () => { if (!held) press(direction, false); held = false; });
    element.dataset.step = direction;
    element.addEventListener('pointerdown', event => {
      if (event.button) return;
      held = false;
      stop();
      const again = () => {
        if (!element.isConnected || element.disabled) return;
        const more = held;
        held = true;
        if (press(direction, more) || more) timer = setTimeout(again, 90);
      };
      timer = setTimeout(() => { commitPending(); again(); }, 400);
    });
    for (const name of ['pointerup', 'pointercancel', 'pointerleave']) element.addEventListener(name, stop);
    element.addEventListener('contextmenu', event => event.preventDefault());
    return element;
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

/** room: the diameter is the space for a motor tube that is made to fit the motor. */
function pickMotor(diameter, room, current, currentDelay, choose) {
  commitPending();
  const label = key => info.labels[key], all = tr('All', '전체');
  const { content, close } = openScreen(tr('Choose motor', '모터 선택'), true);
  content.classList.add('picker');
  let chosen = null, delay = 0, only = '';
  const select = (name, names) => {
    const input = h('select', { 'aria-label': name, onchange: () => refresh() }, names.map((text, i) => h('option', { value: String(i) }, text)));
    return { input, view: h('span.control', input, icon('ic_chevron', 20)) };
  };
  const search = h('input', { type: 'search', placeholder: tr('Search by name', '모터 이름 검색'), autocomplete: 'off', spellcheck: false, enterKeyHint: 'search',
    'aria-label': tr('Search by name', '모터 이름 검색'), oninput: () => refresh(), onkeydown: event => { if (event.key === 'Enter') search.blur(); } });
  const maker = select(label('TCurveMotorCol.MANUFACTURER'), [tr('All makers', '모든 제조사'), ...info.manufacturers]);
  const classes = h('div.chips');
  // Off, larger motors are listed too, and then the diameter can be chosen.
  const size = select(label('TCurveMotorCol.DIAMETER'), [label('TCurveMotorCol.DIAMETER') + ': ' + all, ...info.diameters.map(d => (d * 1000).toFixed(0) + ' mm')]);
  size.view.hidden = true;
  const fits = h('input', { type: 'checkbox', checked: true, onchange: () => {
    size.view.hidden = fits.checked;
    if (fits.checked) size.input.value = '0';
    refresh();
  } });
  const count = h('p.dim'), list = h('div.motors');
  const use = button(tr('Tap a motor in the list.', '목록에서 모터를 누르세요.'), 'filled', () => {
    if (!chosen) return;
    close();
    choose(chosen.digest, chosen.delays[delay].value);
  });
  use.disabled = true;
  content.append(h('div.column.filters', h('div.row', h('span.control.grow', search), maker.view), classes,
    // With "room", nothing larger can be built.
    h('label.check', { hidden: room }, h('span', `${label('TCMotorSelPan.checkbox.limitdiameter')} (${(diameter * 1000).toFixed(1)} mm)`), fits), size.view, count),
  list, h('div.column.use', use));

  /** Runs the filters again: only classes that have a motor are offered. */
  function refresh() {
    let found;
    try {
      found = call('motors', Number(maker.input.value) ? info.manufacturers[maker.input.value - 1] : '', only,
        Number(size.input.value) - 1, fits.checked ? diameter : '', search.value, chosen ? chosen.digest : '');
    } catch (error) { count.textContent = error.message; return; }
    only = found.class;
    const pickClass = name => () => { only = name; refresh(); list.scrollTop = 0; };
    classes.replaceChildren(chipButton(all, !only, pickClass('')), ...found.classes.map(name => chipButton(name, name === only, pickClass(name))));
    count.textContent = `${label('TCMotorSelPan.lbl.nrOfMotors')} ${found.count}` + (found.count > found.limit ? '  ·  '
      + tr('First %d shown, narrow the filters', '%d개까지만 표시합니다. 조건을 좁혀 보세요').replace('%d', found.limit) : '');
    list.replaceChildren(...found.rows.map(motor => {
      const open = !!chosen && chosen.digest === motor.digest;
      const item = h('button.item', { onclick: () => { if (!open) take(motor.digest, null); }, 'aria-expanded': String(open) },
        h('span.badge.class', motor.class), h('span.grow', h('b', motor.name),
          h('span.dim', `${(motor.diameter * 1000).toFixed(0)} × ${(motor.length * 1000).toFixed(0)} mm  ·  ${motor.impulse.toFixed(1)} N·s`)),
        motor.digest === info.defaultMotor && h('span.default', tr('Default motor', '기본 모터')));
      const holder = h(open ? 'div.motor.open' : 'div.motor', item, open && details());
      holder.dataset.digest = motor.digest;
      return holder;
    }));
  }

  /** The chosen motor's thrust curve, data and delays, in its place in the list. */
  function details() {
    const curve = new PlotSketch(tr('Show all', '전체 보기')), name = key => label('TCMotorSelPan.lbl.' + key);
    curve.set(chosen.time, [], [{ name: tr('Thrust', '추력'), unit: 'N', values: chosen.thrust, before: [], color: 3 }], []);
    const number = (key, value) => h('div', h('span.dim', name(key)), h('b', value));
    const chips = h('div.chips', chosen.delays.map((d, i) => chipButton(d.label, i === delay, () => {
      delay = i;
      [...chips.children].forEach((chip, k) => chip.setAttribute('aria-pressed', String(k === i)));
      title();
    })));
    return h('div.details', curve.canvas, h('div.numbers', number('Avgthrust', chosen.average.toFixed(1) + ' N'), number('Maxthrust', chosen.max.toFixed(1) + ' N'),
      number('Burntime', chosen.burn.toFixed(2) + ' s')),
    h('div.dim', [`${name('Launchmass')} ${(chosen.launchMass * 1000).toFixed(1)} g`, `${name('Emptymass')} ${(chosen.emptyMass * 1000).toFixed(1)} g`,
      chosen.type, chosen.propellant].filter(Boolean).join('  ·  ')), h('div.dim', name('Ejectionchargedelay')), chips);
  }

  // As printed on the motor, with the chosen delay.
  const title = () => { use.lastChild.textContent = tr('Use %s', '%s 사용').replace('%s', chosen.delays[delay].name); };

  function take(digest, preferred) {
    chosen = call('motor', digest);
    delay = Math.max(0, chosen.delays.findIndex(d => d.value === preferred));
    use.disabled = false;
    title();
    refresh();
    const open = list.querySelector('.open');
    if (!open) return;
    const above = open.getBoundingClientRect().top - list.getBoundingClientRect().top;
    if (above < 0 || preferred !== null) list.scrollTop += above; // the one before it may have closed above it
  }

  // An empty mount starts with the default motor when it fits.
  if (current) take(current, currentDelay);
  else if (diameter > 0.0125) take(info.defaultMotor, info.defaultDelay);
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
  const bind = (apogee, landing) => facts.replaceChildren(metric(tr('Apogee', '최고 고도'), apogee), metric(tr('Landing speed', '착지 속도'), landing),
    metric(tr('Stability', '안정성'), fixed(s.calibers, 2) + ' cal'), metric(tr('Motor', '모터'), s.motors || tr('None', '없음')),
    metric(tr('Length', '길이'), (s.length * 1000).toFixed(0) + ' mm'), metric(tr('Mass with motor', '무게 (모터 포함)'), (s.mass * 1000).toFixed(1) + ' g'));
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
      const line = h('div.item', partIcon(row.icon, 40), h('span.grow', h('b', row.name), h('span.dim', described(row))), row.mass && h('span.value', row.mass));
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
  ui.conditionsRow = h('div');
  // Rarely needed, so closed at first: the rod, wind, site and atmosphere.
  ui.conditions = new FieldPanel((key, value) => edit('condition', [key, value]));
  ui.conditionsBox = h('div.box-card', { hidden: true }, ui.conditions.view);
  ui.missing = h('div.note');
  ui.staleNote = h('div.note', tr('The design or conditions have changed. Run the simulation again to update these results.',
    '설계나 발사 조건이 바뀌었습니다. 아래는 바뀌기 전 결과이니 다시 실행하세요.'));
  ui.flightWarnings = h('div.note');
  ui.apogee = h('div.hero');
  ui.variables = h('div.chips');
  ui.beforeNote = h('p.dim', tr('Gray: previous run', '회색: 이전 계산'));
  ui.noVariables = h('p.dim', tr('Tick at least one item.', '하나 이상 선택하세요.'));
  ui.plot = new PlotSketch(tr('Show all', '전체 보기'));
  ui.enlarge = button(tr('Full-screen plot', '그래프 크게 보기'), 'tonal', fullPlot, 'ic_expand');
  ui.numbers = h('div.numbers-list');
  ui.results = h('div', { hidden: true }, ui.staleNote, ui.flightWarnings, ui.apogee, ui.variables, ui.noVariables, ui.plot.canvas, ui.beforeNote,
    h('p.dim', tr('Pinch to zoom, drag to move, tap to read values.', '두 손가락으로 확대하고, 끌어서 이동하고, 누르면 값이 나옵니다.')), ui.enlarge, ui.numbers);
  page.append(ui.motorRows, ui.conditionsRow, ui.conditionsBox, ui.missing, ui.results);
}

/** The launch conditions in one line; tapping it opens them below. */
function bindConditions() {
  const value = key => { const field = S.conditions.find(f => f.key === key); return field ? field.value : ''; };
  const model = S.conditions.find(f => f.key === 'WindModelType');
  const wind = model && model.choice > 0 ? tr('Wind by altitude', '고도별 바람')
    : value('Average') === '0' ? tr('No wind', '바람 없음') : `${tr('Wind', '바람')} ${value('Average')}\u00a0m/s`;
  const text = `${wind}  ·  ${tr('Rod', '발사봉')}\u00a0${value('LaunchRodLength')}\u00a0m, ${value('LaunchRodAngle')}°`;
  const line = row('ic_launchpad', text, tr('Change launch conditions', '발사 조건 바꾸기'), '', 'ic_chevron', () => {
    commitPending();
    ui.conditionsBox.hidden = !ui.conditionsBox.hidden;
    bindConditions();
  });
  line.setAttribute('aria-expanded', String(!ui.conditionsBox.hidden));
  ui.conditionsRow.replaceChildren(line);
}

function bindLaunch() {
  ui.motorRows.replaceChildren(...S.mounts.map(mount => row('ic_motor', mount.motor.name || tr('No motor yet.', '아직 모터가 없습니다.'),
    (mount.motor.digest ? tr('Change the motor', '모터 바꾸기') : tr('Choose motor', '모터 선택')) + (S.mounts.length > 1 ? '  ·  ' + mount.name : ''),
    '', 'ic_next', () => chooseMotor(mount.id, mount.motor))));
  if (!S.mounts.length) {
    ui.motorRows.append(row('ic_motor', tr('No motor yet.', '아직 모터가 없습니다.'), tr('Choose motor', '모터 선택'), '', 'ic_add', () => doStep('motor')));
  }
  bindConditions();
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
    const names = [[0, tr('Apogee', '최고 고도')], [1, tr('Peak speed', '최대 속도')], [6, tr('Landing speed', '착지 속도')],
      [5, tr('Flight time', '비행 시간')], [7, tr('Speed leaving the rod', '발사봉 이탈 속도')], [9, tr('Best delay', '권장 지연 시간')]];
    const shown = names.map(([at, name]) => {
      const now = flight.stats[at], old = previous && previous.stats[at];
      const change = !old ? null : tr('Before ', '이전 ') + measured(old.value, old.unit)
        + (old.value === null || now.value === null ? '' : `  (${now.value - old.value < 0 ? '−' : '+'}${Math.abs(now.value - old.value).toFixed(2)})`);
      return { name, value: measured(now.value, now.unit), change };
    });
    ui.apogee.replaceChildren(h('div.dim', shown[0].name), h('b', shown[0].value), ...(shown[0].change ? [h('div.dim', shown[0].change)] : []));
    ui.numbers.replaceChildren(...shown.slice(1).map(s => h('div.setting', h('span.grow.dim', s.name), h('span.right', h('b', s.value), s.change && h('span.dim', s.change)))));
    ui.beforeNote.hidden = !previous;
    if (!ui.variables.firstChild) {
      flight.series.forEach((series, i) => {
        if (!series) return;
        const chip = chipButton(series.name, i < 2, () => { chip.setAttribute('aria-pressed', String(chip.getAttribute('aria-pressed') !== 'true')); updatePlot(); });
        chip.dataset.series = i;
        ui.variables.append(chip);
      });
    }
    ui.results.hidden = false;
    updatePlot();
    say(tr('Simulation finished.', '시뮬레이션을 마쳤습니다.'));
    ui.pages.launch.scrollTo({ top: ui.conditionsBox.hidden ? 0 : ui.results.offsetTop - 4, behavior: 'smooth' });
    keepSoon();
  });
}

function plotted() {
  const lines = [];
  for (const chip of ui.variables.children) {
    const i = Number(chip.dataset.series), series = flight.series[i]; // each variable keeps its colour
    if (chip.getAttribute('aria-pressed') === 'true' && series) lines.push({ ...series, before: previous && previous.series[i] ? previous.series[i].values : [], color: i });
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
