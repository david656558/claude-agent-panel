'use strict';
// TEXTS, LANGUAGES and `language` are set by the plugin, see PanelBridge.
const post = message => window.postToHost(message);
const toChat = message => post({ ...message, chat: state.active?.id });
const $ = selector => document.querySelector(selector);
const $$ = selector => [...document.querySelectorAll(selector)];
const input = $('#input'), suggestions = $('#suggestions'), menu = $('#menu');
const state = {
  chats: new Map(), active: null, sessions: [], versions: [], folder: '', deleting: null, tasks: [], editing: null,
  trees: null, tree: null, usage: null, load: [], limits: null, plan: '', signedIn: true, limitsAt: 0, limitsFailed: false, period: 'day',
  settings: { showSession: true, showWeek: true, showModels: true, showLoad: true, showCpu: true, showGpu: true, showMemory: true, inPanel: true, warningPercent: 75, criticalPercent: 90, starred: [], knownModels: {} },
};

// ---------- Texts ----------
/** Anything that is not a key, such as an error from Claude, stays as it is. */
const t = (key, ...values) => !Object.hasOwn(TEXTS, key) ? key : TEXTS[key][LANGUAGES.indexOf(language)].replace(/\{(\d)\}/g, (_, index) => values[index]);
/** Writes a text that changes with the language as long as it is on screen. */
function say(node, key, ...values) {
  node.dataset.t = key;
  if (values.length) node.dataset.values = JSON.stringify(values);
  node.textContent = t(key, ...values);
  return node;
}
function translate() {
  document.documentElement.lang = language;
  for (const node of $$('[data-t]')) node.textContent = t(node.dataset.t, ...JSON.parse(node.dataset.values || '[]'));
  for (const node of $$('[data-name]')) node.ariaLabel = t(node.dataset.name);
  for (const node of $$('[data-title]')) node.title = node.ariaLabel = t(node.dataset.title);
  for (const node of $$('[data-hint]')) node.placeholder = t(node.dataset.hint);
}

// ---------- Building blocks ----------
function el(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children.filter(child => child != null));
  return node;
}
function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  svg.setAttribute('class', 'icon'); svg.setAttribute('aria-hidden', 'true'); use.setAttribute('href', `#i-${name}`);
  svg.append(use);
  return svg;
}
const actionButton = (key, onclick, className = '') => say(el('button', { type: 'button', className: `button ${className}`, onclick }), key);
const iconButton = (name, title, onclick, className = '') => el('button', { type: 'button', className: `icon-button ${className}`, title, ariaLabel: title, onclick }, icon(name));
/** An icon button that stays on screen, so its title follows the language. */
function keyButton(name, key, onclick, className) {
  const button = iconButton(name, t(key), onclick, className);
  button.dataset.title = key;
  return button;
}
const empty = (...children) => el('div', { className: 'empty' }, ...children);
const card = (...children) => el('div', { className: 'card' }, ...children);
const group = (title, rows, side) => el('div', { className: 'group' }, title ? el('h3', {}, title, side) : null, card(...rows));
const groupBy = (items, key) => items.reduce((groups, item) => groups.set(key(item), [...(groups.get(key(item)) || []), item]), new Map());
function toggle(id, checked, label, onchange) {
  const box = el('input', { type: 'checkbox', id, checked, ariaLabel: label, onchange: () => onchange(box.checked) });
  box.setAttribute('role', 'switch');
  return box;
}
function segmented(options, current, choose) {
  return el('div', { className: 'segmented' }, ...options.map(([value, textContent, id]) =>
    el('button', { type: 'button', id: id || '', ariaSelected: String(value === current), ariaPressed: String(value === current), textContent, onclick: () => choose(value) })));
}
/** A button that shows the picked option and opens a menu with all of them. */
function select(id, label, options, current, choose) {
  const picked = options.find(option => option.value === current);
  const button = el('button', { type: 'button', id, className: 'pill filled', title: label, ariaLabel: `${label}: ${picked?.label ?? current}`, ariaExpanded: 'false', onclick: () => openMenu(button, current, options, '', [], choose) },
    el('span', { textContent: picked?.label ?? current }), icon('updown'));
  button.setAttribute('aria-haspopup', 'menu');
  return button;
}
/** Replaces the contents of a list and keeps the scroll position and the focus. */
function redraw(list, ...nodes) {
  const top = list.scrollTop, before = document.activeElement, focused = list.contains(before) && before.id;
  const typing = focused && before.matches('textarea,input[type=text]') ? [before.selectionStart, before.selectionEnd] : null;
  list.replaceChildren(...nodes.filter(node => node != null));
  list.scrollTop = top;
  const again = focused && document.getElementById(focused);
  if (!again) return;
  again.focus();
  if (typing) again.setSelectionRange(...typing);
}

// ---------- Menus ----------
let menuOwner = null;
function closeMenu(refocus) {
  if (!menuOwner) return;
  menuOwner.ariaExpanded = 'false';
  if (refocus) menuOwner.focus();
  menuOwner = null; menu.hidden = true;
}
/** Shows [content] next to [owner], where there is more room. */
function openPopup(owner, role, ...content) {
  closeMenu(); hideSuggestions();
  menuOwner = owner; owner.ariaExpanded = 'true';
  menu.role = role; menu.ariaLabel = owner.title;
  menu.replaceChildren(...content);
  menu.hidden = false;
  placeMenu();
}
function placeMenu() {
  const at = menuOwner.getBoundingClientRect(), width = Math.min(330, innerWidth - 20), gap = 6;
  const below = innerHeight - at.bottom - gap - 10, above = at.top - gap - 10, up = above > below && below < 320;
  Object.assign(menu.style, {
    width: `${width}px`, left: `${Math.max(10, Math.min(at.left, innerWidth - width - 10))}px`, maxHeight: `${Math.min(400, up ? above : below)}px`,
    top: up ? 'auto' : `${at.bottom + gap}px`, bottom: up ? `${innerHeight - at.top + gap}px` : 'auto',
  });
}
/** Items after a `fold` title stay hidden until it is opened. */
function openMenu(owner, current, items, fold, folded, choose) {
  if (menuOwner === owner) return closeMenu(true);
  const option = item => el('button', { type: 'button', role: 'menuitemradio', ariaChecked: String(item.value === current), onclick: () => { closeMenu(true); choose(item.value); } },
    icon('check'), el('span', { className: 'label' }, el('b', { textContent: item.label }), item.note ? el('small', { textContent: item.note }) : null),
    item.badge ? el('span', { className: 'badge num', textContent: item.badge }) : null);
  const content = items.map(option);
  if (folded.length) {
    const rest = el('div', { hidden: !folded.some(item => item.value === current) }, ...folded.map(option));
    const opener = el('button', { type: 'button', role: 'menuitem', className: 'fold', ariaExpanded: String(!rest.hidden), onclick: () => { rest.hidden = !rest.hidden; opener.ariaExpanded = String(!rest.hidden); } }, icon('chevron'), fold);
    content.push(opener, rest);
  }
  openPopup(owner, 'menu', ...content);
  (menu.querySelector('[aria-checked=true]') || menu.firstElementChild)?.focus();
}
menu.addEventListener('keydown', event => {
  const items = [...menu.querySelectorAll('button,input')].filter(item => item.offsetParent !== null || item === document.activeElement), at = items.indexOf(document.activeElement);
  const next = { ArrowDown: at + 1, ArrowUp: at - 1, Home: 0, End: items.length - 1 }[event.key];
  if (next != null) { event.preventDefault(); items[(next + items.length) % items.length].focus(); }
  else if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); closeMenu(true); }
  else if (event.key === 'Tab' && menu.role === 'menu') closeMenu();
});
document.addEventListener('pointerdown', event => { if (menuOwner && !menu.contains(event.target) && !menuOwner.contains(event.target)) closeMenu(); });
window.addEventListener('blur', () => closeMenu());
window.addEventListener('resize', () => closeMenu());

// ---------- Times ----------
const DAY = 86400000;
const startOfToday = () => new Date().setHours(0, 0, 0, 0);
const clock = time => new Date(time).toLocaleTimeString(language, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const dateText = (time, options) => new Date(time).toLocaleDateString(language, options);
function dayText(time) {
  const today = startOfToday(), day = new Date(time).setHours(0, 0, 0, 0), days = Math.round((day - today) / DAY);
  return days === 0 ? t('todaySmall') : days === 1 ? t('tomorrowSmall') : days === -1 ? t('yesterdaySmall') : dateText(time, { weekday: 'short', day: 'numeric', month: 'long' });
}
const moment = time => t('momentAt', dayText(time), clock(time));
function left(until) {
  const minutes = Math.ceil((until - Date.now()) / 60000), hours = Math.floor(minutes / 60), days = Math.floor(hours / 24);
  if (minutes <= 0) return t('now');
  return days ? t('timeDays', days, hours % 24) : hours ? t('timeHours', hours, minutes % 60) : t('timeMinutes', minutes);
}
