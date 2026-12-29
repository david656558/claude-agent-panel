// ---------- Chat tabs ----------
/** The chat being drawn: the one on screen, except while a message for another one is handled. */
let chat = null;

function newTab(id) {
  const pane = el('div', { className: 'messages', hidden: true });
  $('#panes').append(pane);
  const tab = { id, pane, commands: [], models: [], model: 'default', mode: 'default', draft: '', pictures: [], pictureProblem: '', alert: '' };
  state.chats.set(id, tab);
  return tab;
}
/** Makes the tab show a new chat or a saved one. */
function resetTab(tab, { session, title, directory }) {
  Object.assign(tab, { sessionId: session || null, title: title || '', directory, busy: false, loading: false, alert: '', live: new Map(), tools: new Map(), sent: [], remote: { state: 'off' }, remoteAvailable: true, atBottom: true, scroll: 0 });
  tab.pane.replaceChildren();
}
function tabTitle(tab) {
  return state.sessions.find(session => session.id === tab.sessionId)?.title || tab.title || t('newChat');
}
function activate(tab) {
  const before = state.active;
  if (before && before !== tab) {
    Object.assign(before, { draft: input.value, atBottom: nearBottom(before), scroll: before.pane.scrollTop });
    before.pane.hidden = true;
  }
  state.active = chat = tab;
  tab.alert = '';
  tab.pane.hidden = false;
  if (before !== tab) {
    closeMenu(); hideSuggestions();
    input.value = tab.draft; resize(); drawPictures();
    tab.pane.scrollTop = tab.atBottom ? tab.pane.scrollHeight : tab.scroll;
    toChat({ type: 'activate' });
    drawSkills();
  }
  drawChat();
}
/** Everything around the messages of the chat on screen. */
function drawChat() {
  drawTabs(); drawPills(); updateSend();
  const tab = state.active;
  $('#working').hidden = !tab?.busy;
  const title = $('#title');
  title.hidden = !tab || state.chats.size > 1 || tabTitle(tab) === t('newChat');
  if (tab) { title.textContent = tabTitle(tab); title.title = tab.directory || ''; }
}
function drawTabs() {
  const strip = $('#chats'), tabs = [...state.chats.values()], focused = strip.contains(document.activeElement);
  strip.hidden = tabs.length < 2;
  strip.replaceChildren(...tabs.map(tab => {
    const on = tab === state.active, title = tabTitle(tab);
    const mark = tab.alert ? 'alert' : tab.busy ? 'busy' : '', away = awayName(tab.directory);
    const button = el('button', { type: 'button', role: 'tab', className: 'open', ariaSelected: String(on), tabIndex: on ? 0 : -1, title: away ? `${title}\n${t('worktree')}: ${away}` : title, onclick: () => { activate(tab); showView('chat'); } },
      mark ? el('i', { className: mark, role: 'img', ariaLabel: t(tab.alert === 'ask' ? 'notifyAsks' : tab.alert ? 'done' : 'working') }) : away ? icon('branch') : null, el('span', { textContent: title }));
    button.addEventListener('keydown', event => {
      const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
      if (step) { event.preventDefault(); activate(tabs[(tabs.indexOf(tab) + step + tabs.length) % tabs.length]); }
      else if (event.key === 'Delete') closeTab(tab, button);
    });
    const close = iconButton('cross', t('closeChat', title), () => closeTab(tab, close));
    if (!on) close.tabIndex = -1;
    return el('div', { className: `chat-tab ${on ? 'on' : ''}` }, button, close);
  }));
  const current = strip.querySelector('[aria-selected=true]');
  if (focused) current?.focus();
  current?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  $('#tab-chat').classList.toggle('alert', tabs.some(tab => tab.alert));
  drawTreesInView();
}
function closeTab(tab, owner) {
  const close = () => post({ type: 'closeChat', chat: tab.id });
  if (!tab.busy) return close();
  openMenu(owner, null, [{ value: true, label: t('stopAndClose'), note: t('chatStaysSaved') }, { value: false, label: t('keepOpen'), note: t('stillWorking') }], '', [], stop => stop && close());
}
/** Something happened in a tab that is not on screen. */
function alertTab(kind) {
  if (chat !== state.active || $('#chat').hidden) chat.alert = kind;
  drawTabs();
}

// ---------- Messages ----------
const nearBottom = ({ pane }) => pane.scrollHeight - pane.scrollTop - pane.clientHeight < 80;
function keepBottom(change, tab = chat) {
  const visible = tab.pane.clientHeight > 0, atBottom = visible ? nearBottom(tab) : tab.atBottom;
  change();
  if (visible && atBottom) tab.pane.scrollTop = tab.pane.scrollHeight;
}
function add(node) {
  if (!chat.loading) node.classList.add('enter');
  keepBottom(() => { chat.pane.querySelector('.welcome')?.remove(); chat.pane.append(node); });
  return node;
}
function setBusy(busy) {
  chat.busy = busy;
  if (!busy) chat.pane.querySelectorAll('.state.run').forEach(mark => { mark.className = 'state'; });
  drawChat();
}
function updateSend() {
  const send = $('#send'), blank = !input.value.trim() && !state.active?.pictures.length, busy = !!state.active?.busy, stop = busy && blank;
  send.disabled = blank && !busy;
  send.classList.toggle('stop', stop);
  send.title = send.ariaLabel = t(stop ? 'stop' : 'send');
  send.querySelector('use').setAttribute('href', stop ? '#i-stop' : '#i-send');
}
const showError = (key, ...values) => add(say(el('div', { className: 'error', role: 'alert' }), key, ...values));
const showUser = text => add(el('div', { className: 'user', innerHTML: withLinks(text, url => `<a href="#" data-link="${url}">${url}</a>`) }));

function drawWelcome() {
  if (chat.pane.childElementCount && !chat.pane.querySelector('.welcome')) return;
  const away = awayName(chat.directory);
  const recent = state.sessions.filter(session => away ? inside(session.directory, chat.directory) : session.here).slice(0, 3);
  chat.pane.replaceChildren(el('div', { className: 'welcome' }, icon('logo'), say(el('h2'), 'welcome'), away ? say(el('p'), 'welcomeAway', away) : say(el('p'), 'welcomeNote'),
    recent.length ? group(t('continue'), recent.map(sessionRow)) : null));
}
function drawWelcomes() {
  const drawn = chat;
  for (chat of state.chats.values()) if (chat.pane.querySelector('.welcome')) drawWelcome();
  chat = drawn;
}

const TOOL_ICONS = { Bash: 'terminal', Read: 'file', Write: 'pencil', Edit: 'pencil', NotebookEdit: 'pencil', Grep: 'search', Glob: 'search', WebFetch: 'globe', WebSearch: 'globe', Agent: 'claude', Task: 'claude' };
function toolDetail(name, args) {
  return args.file_path || args.notebook_path || args.command || args.pattern || args.query || args.url || args.skill || args.description || '';
}
function toolBody(name, args) {
  if (args.old_string != null || (name === 'Write' && args.content != null)) {
    const pre = el('pre');
    const part = (text, kind, mark) => text && text.split('\n').forEach(line => pre.append(el('span', { className: kind, textContent: `${mark} ${line}` })));
    part(args.old_string, 'del', '-');
    part(args.new_string ?? args.content, 'add', '+');
    return pre;
  }
  if (args.command) return el('pre', { textContent: args.command });
  return el('pre', { textContent: JSON.stringify(args, null, 2) });
}
function toolCard(block) {
  const args = block.input || {}, detail = toolDetail(block.name, args), id = chat.id;
  const body = el('div', { className: 'body' }, toolBody(block.name, args));
  if (args.file_path) body.prepend(actionButton('openFile', () => post({ type: 'openFile', path: args.file_path, chat: id })));
  const details = el('details', {}, el('summary', { title: detail }, icon(TOOL_ICONS[block.name] || 'tool'), el('b', { textContent: block.name }),
    el('span', { className: 'detail', textContent: args.file_path ? detail.split('/').pop() : detail }), el('span', { className: `state ${chat.loading ? '' : 'run'}` })), body);
  chat.tools.set(block.id, details);
  return details;
}
function blockNode(block) {
  if (block.type === 'text') { const node = el('div', { className: 'text' }); node.innerHTML = markdown(block.text); return node; }
  if (block.type === 'thinking') return block.thinking ? el('details', { className: 'thinking' }, el('summary', {}, icon('logo'), say(el('span'), 'thinking')), el('div', { className: 'body', textContent: block.thinking })) : null;
  if (block.type === 'tool_use') return toolCard(block);
  return null;
}
function finishTool(block) {
  const details = chat.tools.get(block.tool_use_id);
  if (!details) return;
  const text = Array.isArray(block.content) ? block.content.map(part => part.text || '').join('\n') : String(block.content ?? '');
  const mark = details.querySelector('.state');
  mark.className = `state ${block.is_error ? 'bad' : 'ok'}`;
  mark.role = 'img'; mark.ariaLabel = t(block.is_error ? 'failed' : 'done');
  mark.replaceChildren(icon(block.is_error ? 'cross' : 'check'));
  if (text) details.querySelector('.body').append(el('pre', { textContent: text.length > 4000 ? text.slice(0, 4000) + '\n…' : text }));
}

function onStream(event) {
  if (event.type === 'message_start') {
    chat.live.clear();
    if (!chat.busy) setBusy(true); // Asked from another device.
  } else if (event.type === 'content_block_start' && event.content_block.type === 'text') {
    chat.live.set(event.index, { text: '', node: add(el('div', { className: 'text' })), drawing: false });
  } else if (event.type === 'content_block_delta' && event.delta.type === 'text_delta') {
    const live = chat.live.get(event.index), tab = chat;
    if (!live) return;
    live.text += event.delta.text;
    if (live.drawing) return;
    live.drawing = true;
    requestAnimationFrame(() => { live.drawing = false; if (live.node.isConnected) keepBottom(() => { live.node.innerHTML = markdown(live.text); }, tab); });
  }
}
function onAssistant(blocks) {
  for (const block of blocks) {
    const node = blockNode(block);
    if (!node) continue;
    const shown = block.type === 'text' && [...chat.live.entries()].find(([, live]) => block.text.startsWith(live.text));
    if (shown) { chat.live.delete(shown[0]); keepBottom(() => shown[1].node.replaceWith(node)); }
    else add(node);
  }
}
function onUser(content, showText) {
  if (typeof content === 'string') { if (showText) showPrompt(content); return; }
  if (showText) showPictures(picturesIn(content));
  for (const block of content) {
    if (block.type === 'tool_result') keepBottom(() => finishTool(block));
    else if (block.type === 'text' && showText) showPrompt(block.text);
  }
}
// Saved prompts also hold notes that Claude Code adds for the model.
function showPrompt(text) {
  const tag = name => text.match(new RegExp(`<${name}>([^<]*)</${name}>`))?.[1] || '';
  const visible = tag('command-name') ? `${tag('command-name')} ${tag('command-args')}` : text.replace(/<(system-reminder|local-command-[a-z]+|command-[a-z]+|ide_[a-z_]+)>[\s\S]*?<\/\1>/g, '');
  if (visible.trim()) showUser(visible.trim());
}
/** With remote control on, a prompt can also come from another device. What was typed here is on screen already. */
function isFromElsewhere(message) {
  if (chat.remote.state === 'off' || message.isSynthetic || message.isMeta) return false;
  const content = message.message.content, text = typeof content === 'string' ? content : content.map(block => block.text || '').join('');
  const typed = chat.sent.indexOf(text);
  if (typed >= 0) chat.sent.splice(typed, 1);
  return typed < 0;
}
function onMessage(message) {
  if (message.parent_tool_use_id) return; // A subagent's own steps: its result arrives with the tool.
  if (message.type === 'stream_event') onStream(message.event);
  else if (message.type === 'assistant') onAssistant(message.message.content);
  else if (message.type === 'user') onUser(message.message.content, isFromElsewhere(message));
  else if (message.type === 'system') onSystem(message);
  else if (message.type === 'result') {
    setBusy(false);
    if (message.is_error) showError(message.result || (message.errors || []).join('\n') || 'claudeError');
    alertTab('done');
  }
}
function onSystem(message) {
  if (message.subtype === 'init') chat.sessionId = message.session_id;
  if (message.subtype === 'commands_changed') { chat.commands = visibleCommands(message.commands); drawSkills(); }
  if (message.subtype === 'bridge_state' && chat.remote.state !== 'off') {
    chat.remote.state = ['ready', 'connected'].includes(message.state) ? 'on' : 'lost';
    drawRemote();
  }
  if ((message.subtype === 'init' || message.subtype === 'status') && message.permissionMode) selectMode(message.permissionMode);
}
const visibleCommands = commands => (commands || []).filter(command => !command.name.startsWith('__'));

// ---------- Questions from Claude ----------
function onTool({ id, request }) {
  const args = request.input || {}, box = el('div', { className: 'ask', id: `ask-${id}` }), buttons = el('div', { className: 'buttons' }), tab = chat;
  const answer = extra => { post({ type: 'tool', id, chat: tab.id, ...extra }); box.remove(); };
  const button = (key, onclick, className) => buttons.append(actionButton(key, onclick, className));
  if (request.tool_name === 'AskUserQuestion') {
    const readers = (args.questions || []).map((question, index) => {
      const fields = el('fieldset', {}, el('legend', { textContent: question.question }));
      for (const option of question.options) {
        fields.append(el('label', {}, el('input', { type: question.multiSelect ? 'checkbox' : 'radio', name: `q${id}${index}`, value: option.label }),
          el('span', {}, option.label, el('small', { textContent: option.description || '' }))));
      }
      const other = el('input', { type: 'text', placeholder: t('ownAnswer'), ariaLabel: t('ownAnswer') });
      fields.append(other);
      box.append(fields);
      return () => [question.question, other.value.trim() || [...fields.querySelectorAll('input:checked')].map(i => i.value).join(', ')];
    });
    button('answer', () => {
      const answers = readers.map(read => read());
      if (answers.every(([, value]) => value)) answer({ decision: 'allow', input: { ...args, answers: Object.fromEntries(answers) } });
    }, 'primary');
    button('skip', () => answer({ decision: 'deny', reason: 'The user skipped the question.' }));
  } else if (request.tool_name === 'ExitPlanMode') {
    const plan = el('div', { className: 'text' });
    plan.innerHTML = markdown(args.plan || '');
    box.append(say(el('h3'), 'planReady'), plan);
    button('runPlan', () => answer({ decision: 'allow' }), 'primary');
    button('keepPlanning', () => answer({ decision: 'deny', reason: 'The user wants to keep planning.' }));
  } else {
    box.append(say(el('h3'), 'allowTool', request.display_name || request.tool_name));
    if (args.file_path) box.append(el('code', { textContent: args.file_path }));
    box.append(toolBody(request.tool_name, args));
    button('allow', () => answer({ decision: 'allow' }), 'primary');
    if (request.permission_suggestions?.length) button('dontAskAgain', () => answer({ decision: 'always' }));
    button('deny', () => answer({ decision: 'deny' }));
    if (args.file_path && (args.old_string != null || args.content != null)) button('openDiff', () => post({ type: 'showDiff', id, chat: tab.id }));
  }
  box.append(buttons);
  if (chat === state.active) showView('chat');
  add(box);
  box.scrollIntoView({ block: 'nearest' });
  alertTab('ask');
}

// ---------- Model, permission mode and remote control ----------
const MODES = { default: 'modeAsk', acceptEdits: 'modeEdits', plan: 'modePlan', auto: 'modeAuto' };
const modeName = mode => MODES[mode] ? t(MODES[mode]) : mode;
const modeItems = () => Object.keys(MODES).filter(mode => mode !== 'auto' || !state.active?.models.length || state.active.models.some(m => m.supportsAutoMode))
  .map(value => ({ value, label: modeName(value), note: t(`${MODES[value]}Note`) }));
const MODEL_NOTES = {
  'For complex work and everyday tasks': 'modelComplex', 'For your toughest challenges': 'modelToughest', 'Most efficient for simpler tasks': 'modelSimple', 'Fastest for quick answers': 'modelFastest',
};
const modelName = model => model.value === 'default' ? model.description.split(' · ')[0] : model.displayName;
function drawPills() {
  const tab = state.active, model = tab?.models.find(m => m.value === tab.model);
  $('#model span').textContent = model ? modelName(model) : t('model');
  $('#mode span').textContent = modeName(tab?.mode || 'default');
  drawPlace();
  drawRemote();
}
function selectMode(mode) { chat.mode = mode; drawPills(); }

$('#model').addEventListener('click', event => {
  const tab = state.active;
  const item = model => {
    const limit = limits().find(l => l.model && model.displayName.startsWith(l.model)), note = model.value === 'default' ? modelName(model) : MODEL_NOTES[model.description] ? t(MODEL_NOTES[model.description]) : model.description;
    return { value: model.value, label: model.value === 'default' ? t('default') : model.displayName, note, badge: limit ? t('limitBadge', limit.percent) : '' };
  };
  openMenu(event.currentTarget, tab.model, tab.models.filter(m => !m.overflow).map(item), t('olderModels'), tab.models.filter(m => m.overflow).map(item),
    value => { tab.model = value; drawPills(); toChat({ type: 'setModel', value }); });
});
$('#mode').addEventListener('click', event => openMenu(event.currentTarget, state.active.mode, modeItems(), '', [], value => { selectMode(value); toChat({ type: 'setMode', value }); }));

const REMOTE_TEXTS = { off: 'remoteOff', connecting: 'remoteConnecting', on: 'remoteOn', lost: 'remoteLost' };
function drawRemote() {
  const button = $('#remote'), remote = state.active?.remote || { state: 'off' };
  button.className = `pill remote ${remote.state}`;
  button.ariaLabel = `${t('remote')}: ${t(REMOTE_TEXTS[remote.state])}`;
  if (menuOwner === button) fillRemote();
}
function fillRemote() {
  const tab = state.active, { remote } = tab, on = remote.state !== 'off', focused = menu.contains(document.activeElement);
  const change = checked => { tab.remote = { state: checked ? 'connecting' : 'off' }; drawRemote(); post({ type: 'setRemote', on: checked, chat: tab.id }); };
  const flip = toggle('remote-switch', on, t('remote'), change);
  flip.disabled = !on && !tab.remoteAvailable;
  const status = remote.error ? t('remoteFailed', remote.error) : !on && !tab.remoteAvailable ? t('remoteUnavailable') : t(REMOTE_TEXTS[remote.state]);
  menu.replaceChildren(el('div', { className: 'remote-card' },
    el('label', { className: 'switch' }, el('span', {}, el('b', { textContent: t('remote') }), el('small', { className: remote.error ? 'bad' : '', role: 'status', textContent: status })), flip),
    el('p', { textContent: t('remoteNote') }),
    remote.url ? el('div', { className: 'buttons' }, actionButton('openInBrowser', () => post({ type: 'openLink', url: remote.url })), actionButton('copyLink', event => { post({ type: 'copy', text: remote.url }); say(event.target, 'copied'); })) : null));
  if (focused) flip.focus();
}
$('#remote').addEventListener('click', event => {
  if (menuOwner === event.currentTarget) return closeMenu(true);
  openPopup(event.currentTarget, 'dialog');
  fillRemote(); placeMenu();
  menu.querySelector('input').focus();
});

// ---------- Composer ----------
const mirror = $('#mirror');
let picks = [], picked = 0, wordStart = 0;
function currentWord() {
  const before = input.value.slice(0, input.selectionStart), match = before.match(/(^|\s)([@/][^\s]*)$/);
  if (!match || (match[2][0] === '/' && before.trim() !== match[2])) return null;
  wordStart = before.length - match[2].length;
  return match[2];
}
function suggest() {
  const word = currentWord();
  if (!word) return hideSuggestions();
  const query = word.slice(1).toLowerCase();
  if (word[0] === '@') return post({ type: 'files', query });
  const found = state.active.commands.filter(c => c.name.toLowerCase().includes(query)), rank = c => isStarred(c) ? 0 : c.source === 'project' ? 1 : 2;
  showSuggestions(found.sort((a, b) => rank(a) - rank(b)).slice(0, 12).map(c => ({ value: `/${c.name} `, label: `/${c.name}`, note: c.description, starred: isStarred(c) })));
}
function hideSuggestions() { picks = []; suggestions.hidden = true; }
function showSuggestions(items) {
  picks = items; picked = 0;
  suggestions.replaceChildren(...items.map((item, index) => el('div', { role: 'option', ariaSelected: String(index === 0), onmousedown: event => { event.preventDefault(); pick(index); } },
    item.starred ? icon('star') : null, item.label, ' ', el('span', { textContent: item.note || '' }))));
  suggestions.hidden = !items.length;
}
function movePick(step) {
  suggestions.children[picked].ariaSelected = 'false';
  picked = (picked + step + picks.length) % picks.length;
  suggestions.children[picked].ariaSelected = 'true';
  suggestions.children[picked].scrollIntoView({ block: 'nearest' });
}
function pick(index) {
  input.setRangeText(picks[index].value, wordStart, input.selectionStart, 'end');
  hideSuggestions(); resize();
}
function resize() { input.style.height = 'auto'; input.style.height = `${input.scrollHeight}px`; drawLinks(); updateSend(); }
/** A text field has one colour, so a text with links is drawn again under it. */
function drawLinks() {
  const linked = linksIn(input.value).length > 0;
  mirror.hidden = !linked;
  input.classList.toggle('linked', linked);
  input.title = linked ? t('openLinkHint') : '';
  // A line break at the very end only counts when something follows it.
  mirror.innerHTML = linked ? `${withLinks(input.value, url => `<span>${url}</span>`)}\n` : '';
  mirror.scrollTop = input.scrollTop;
}
function submit() {
  const text = input.value.trim(), tab = state.active, urls = tab.pictures.map(picture => picture.url);
  if (!text && !urls.length) { if (chat.busy) toChat({ type: 'stop' }); return; }
  // Pasted a moment ago.
  if (urls.includes('')) { Promise.all(tab.pictures.map(picture => picture.ready)).then(() => { if (tab === state.active) submit(); }); return; }
  onPrompt({ text, pictures: urls });
  chat.pane.scrollTop = chat.pane.scrollHeight;
  toChat({ type: 'send', text, pictures: urls.map(url => ({ type: url.slice(5, url.indexOf(';')), data: url.slice(url.indexOf(',') + 1) })) });
  tab.pictures = []; tab.pictureProblem = ''; drawPictures();
  input.value = ''; hideSuggestions(); resize();
}
/** A prompt on its way to Claude, typed here or taken from a scheduled task. */
function onPrompt({ text, pictures = [] }) {
  if (!chat.title) chat.title = text.split('\n')[0].slice(0, 80) || t('picture');
  chat.sent.push(text);
  showPictures(pictures);
  if (text) showUser(text);
  setBusy(true);
}
input.addEventListener('input', () => { resize(); suggest(); });
input.addEventListener('blur', hideSuggestions);
input.addEventListener('scroll', () => { mirror.scrollTop = input.scrollTop; });
input.addEventListener('click', event => {
  if (!event.ctrlKey && !event.metaKey) return;
  const at = input.selectionStart, link = linksIn(input.value).find(link => link.at <= at && at <= link.end);
  if (link) toChat({ type: 'openLink', url: link.url });
});
input.addEventListener('keydown', event => {
  if (event.isComposing) return;
  if (event.key === 'Enter' && event.shiftKey) return;
  if (picks.length && ['ArrowDown', 'ArrowUp', 'Enter', 'Tab', 'Escape'].includes(event.key)) {
    event.preventDefault();
    if (event.key === 'ArrowDown') movePick(1); else if (event.key === 'ArrowUp') movePick(-1);
    else if (event.key === 'Escape') hideSuggestions(); else pick(picked);
  } else if (event.key === 'Enter') { event.preventDefault(); submit(); }
  else if (event.key === 'Escape' && chat.busy) toChat({ type: 'stop' });
});
$('#composer').addEventListener('submit', event => { event.preventDefault(); submit(); });
$('#new').addEventListener('click', () => { post({ type: 'newChat' }); showView('chat'); });
document.addEventListener('click', event => {
  const link = event.target.closest('[data-link]'), copy = event.target.closest('[data-copy]');
  if (link) { event.preventDefault(); const url = link.dataset.link; toChat(/^https?:/.test(url) ? { type: 'openLink', url } : { type: 'openFile', path: url.replace(/(#L\d+.*|:\d+.*)$/, '') }); }
  if (copy) { post({ type: 'copy', text: copy.previousElementSibling.textContent }); say(copy, 'copied'); setTimeout(() => say(copy, 'copy'), 1500); }
});
