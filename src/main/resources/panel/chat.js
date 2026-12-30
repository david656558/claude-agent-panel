// ---------- Chat tabs ----------
/** The chat being drawn: the one on screen, except while a message for another one is handled. */
let chat = null;

function newTab(id) {
  const pane = el('div', { className: 'messages', hidden: true });
  $('#panes').append(pane);
  const tab = { id, pane, commands: [], models: [], model: 'default', mode: 'default', draft: '', queue: [], pictures: [], pictureProblem: '', alert: '' };
  state.chats.set(id, tab);
  return tab;
}
/** Makes the tab show a new chat or a saved one. */
function resetTab(tab, { session, title, directory }) {
  Object.assign(tab, { sessionId: session || null, title: title || '', directory, busy: false, loading: false, alert: '', live: new Map(), tools: new Map(), sent: [], queue: [], direct: false, opening: null, point: null, suggestion: '', remote: { state: 'off' }, remoteAvailable: true, atBottom: true, scroll: 0 });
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
  drawTabs(); drawPills(); drawQueue(); drawHint(); updateSend();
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
/** The button over the messages that leads to the last one. It is there only while that one is out of sight. */
const toEnd = $('#to-end button');
function drawToEnd() { toEnd.hidden = !state.active || nearBottom(state.active) || !!state.active.pane.querySelector('.welcome'); }
toEnd.addEventListener('click', () => {
  const { pane, busy } = state.active;
  // While Claude writes, the end moves on, and a slow scroll would stop short of it.
  pane.scrollTo({ top: pane.scrollHeight, behavior: busy || matchMedia('(prefers-reduced-motion:reduce)').matches ? 'instant' : 'smooth' });
  input.focus();
});
// Scrolled, resized, or changed: a new message, an opened step, another tab.
$('#panes').addEventListener('scroll', drawToEnd, true);
new ResizeObserver(drawToEnd).observe($('#panes'));
new MutationObserver(drawToEnd).observe($('#panes'), { childList: true, subtree: true, attributes: true, attributeFilter: ['open', 'hidden'] });
function add(node) {
  if (!chat.loading) node.classList.add('enter');
  keepBottom(() => { chat.pane.querySelector('.welcome')?.remove(); chat.pane.append(node); });
  return node;
}
function setBusy(busy) {
  chat.busy = busy;
  if (!busy) chat.pane.querySelectorAll('.state.run').forEach(mark => { mark.className = 'state'; });
  chat.pane.querySelectorAll('.idle').forEach(button => { button.disabled = busy || button.classList.contains('end'); });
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

/** What a chat that starts again in this tab keeps. */
const choices = tab => ({ model: tab.model, mode: tab.mode });
const toPlugin = urls => urls.map(url => ({ type: url.slice(5, url.indexOf(';')), data: url.slice(url.indexOf(',') + 1) }));
const pictureUrls = pictures => pictures.map(({ type, data }) => `data:${type};base64,${data}`);
/** The page has no randomUUID, as it does not come from a server. */
const newId = () => '10000000-1000-4000-8000-100000000000'.replace(/[018]/g, digit => (digit ^ crypto.getRandomValues(new Uint8Array(1))[0] & 15 >> digit / 4).toString(16));

/** Shows a message of the user: { id, text, pictures, partial }. */
function showSaid(said) {
  const node = el('div', { className: 'said' });
  Object.assign(node, { said, tab: chat });
  drawSaid(node);
  return add(node);
}
function drawSaid(node) {
  const { said, tab } = node, { id, text, pictures, partial } = said;
  const change = id && !partial ? keyButton('pencil', 'editMessage', () => editSaid(node), 'change idle') : null;
  if (change) change.disabled = tab.busy;
  node.replaceChildren(...(pictures.length ? [el('div', { className: 'pictures' }, ...pictures.map(pictureButton))] : []),
    el('div', { className: 'line' }, change, text ? el('div', { className: 'user', innerHTML: withLinks(text, url => `<a href="#" data-link="${url}">${url}</a>`) }) : null));
  drawVersions(node);
}
/** The way from a message to what it was before the user changed it, and back. */
function drawVersions(node) {
  const { said: { id }, tab } = node, group = state.versions.find(group => group.includes(id));
  node.querySelector('.versions')?.remove();
  if (!group || node.querySelector('.editor')) return;
  const at = group.indexOf(id);
  const button = (key, step, className) => {
    const other = group[at + step], arrow = keyButton('chevron', key, () => post({ type: 'openVersion', chat: tab.id, message: id, version: other, ...choices(tab) }), `idle ${className} ${other ? '' : 'end'}`);
    arrow.disabled = tab.busy || !other;
    return arrow;
  };
  node.append(el('div', { className: 'versions' }, button('previousVersion', -1, 'back'), el('span', { className: 'num', textContent: `${at + 1}/${group.length}` }), button('nextVersion', 1, '')));
}
/** Turns a message into a field. What is sent from it becomes another version, see ClaudePanel.edit. */
function editSaid(node) {
  const { said, tab } = node;
  const field = el('textarea', { rows: 1, value: said.text, ariaLabel: t('editMessage') });
  const fit = () => { field.style.height = 'auto'; field.style.height = `${field.scrollHeight}px`; };
  const cancel = () => { drawSaid(node); node.querySelector('.change').focus(); };
  const send = () => {
    const text = field.value.trim();
    if (tab.busy || editor.inert || (!text && !said.pictures.length)) return;
    editor.inert = true; // Until the chat starts again or an error comes.
    post({ type: 'edit', chat: tab.id, message: said.id, id: newId(), text, pictures: toPlugin(said.pictures), ...choices(tab) });
  };
  const editor = el('div', { className: 'editor' }, field, say(el('small'), 'editNote'), el('div', { className: 'buttons' }, actionButton('cancel', cancel), actionButton('send', send, 'primary')));
  field.addEventListener('input', fit);
  field.addEventListener('keydown', event => {
    if (event.isComposing) return;
    if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); send(); }
    else if (event.key === 'Escape') { event.preventDefault(); cancel(); }
  });
  node.querySelector('.line').replaceWith(editor);
  node.querySelector('.versions')?.remove();
  fit(); field.focus(); field.setSelectionRange(field.value.length, field.value.length);
}
/** Ends an answer with a button to go on from here in another tab. */
function endTurn() {
  const tab = chat, upTo = tab.point;
  tab.point = null;
  if (upTo) add(el('div', { className: 'turn' }, keyButton('branch', 'branchHere', () => post({ type: 'branch', chat: tab.id, upTo, ...choices(tab) }))));
}

function drawWelcome() {
  if (chat.pane.childElementCount && !chat.pane.querySelector('.welcome')) return;
  const away = awayName(chat.directory);
  const recent = savedChats().filter(session => away ? inside(session.directory, chat.directory) : session.here).slice(0, 3);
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
const isChange = (name, args) => args.old_string != null || (name === 'Write' && args.content != null);
function toolBody(name, args) {
  if (isChange(name, args)) {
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
  // As in the terminal, a changed file is shown at once and everything else on demand.
  const details = el('details', { open: isChange(block.name, args), className: isChange(block.name, args) ? 'change-card' : '' }, el('summary', { title: detail }, icon(TOOL_ICONS[block.name] || 'tool'), el('b', { textContent: block.name }),
    el('span', { className: 'detail', textContent: args.file_path ? detail.split('/').pop() : detail }), el('span', { className: `state ${chat.loading ? '' : 'run'}` })), body);
  chat.tools.set(block.id, details);
  return details;
}
function blockNode(block) {
  if (block.type === 'text') { const node = el('div', { className: 'text' }); node.innerHTML = markdown(block.text); return node; }
  if (block.type === 'thinking') return block.thinking ? el('details', { className: 'thinking', open: true }, el('summary', {}, icon('logo'), say(el('span'), 'thinking')), el('div', { className: 'body', textContent: block.thinking.trimEnd() })) : null;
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
  // The change itself says more than that it was made.
  if (text && (block.is_error || !details.matches('.change-card'))) details.querySelector('.body').append(el('pre', { textContent: text.length > 4000 ? text.slice(0, 4000) + '\n…' : text }));
}

function onStream(event) {
  if (event.type === 'message_start') {
    chat.live.clear(); chat.opening = null;
    if (!chat.busy) setBusy(true); // Asked from another device.
  } else if (event.type === 'content_block_start' && ['text', 'thinking'].includes(event.content_block.type)) {
    chat.live.set(event.index, { type: event.content_block.type, text: '', node: null, drawing: false });
  } else if (event.type === 'content_block_delta' && ['text_delta', 'thinking_delta'].includes(event.delta.type)) {
    const live = chat.live.get(event.index), tab = chat;
    if (!live) return;
    live.text += event.delta.text ?? event.delta.thinking;
    if (!live.text) return; // Some models do not tell what they think.
    if (!live.node) { live.node = add(blockNode({ type: live.type, [live.type]: live.text })); return; }
    if (live.drawing) return;
    live.drawing = true;
    requestAnimationFrame(() => {
      live.drawing = false;
      if (live.node.isConnected) keepBottom(() => { if (live.type === 'text') live.node.innerHTML = markdown(live.text); else live.node.querySelector('.body').textContent = live.text.trimEnd(); }, tab);
    });
  }
}
function onAssistant({ uuid, message: { content } }) {
  for (const block of typeof content === 'string' ? [{ type: 'text', text: content }] : content) {
    const node = blockNode(block);
    if (!node) continue;
    const shown = [...chat.live.entries()].find(([, live]) => live.node && live.type === block.type && block[block.type].startsWith(live.text));
    if (!shown) { add(node); continue; }
    if (block.type === 'thinking') { node.open = shown[1].node.open; node.className = shown[1].node.className; }
    chat.live.delete(shown[0]);
    keepBottom(() => shown[1].node.replaceWith(node));
  }
  chat.point = uuid;
}
function onUser(message, showText) {
  const { content } = message.message, blocks = typeof content === 'string' ? [{ type: 'text', text: content }] : content;
  for (const block of blocks) if (block.type === 'tool_result') { keepBottom(() => finishTool(block)); chat.point = message.uuid; }
  if (!showText) return;
  const text = blocks.filter(block => block.type === 'text').map(block => visibleText(block.text)).filter(Boolean).join('\n'), pictures = picturesIn(blocks);
  if (!text && !pictures.length) return;
  if (!chat.busy && !message.midTurn) endTurn();
  showSaid({ id: message.uuid, text, pictures, partial: message.partial });
}
/** Saved prompts also hold notes that Claude Code adds for the model. */
function visibleText(text) {
  if (text.startsWith('[Request interrupted by user')) return '';
  const tag = name => text.match(new RegExp(`<${name}>([^<]*)</${name}>`))?.[1] || '';
  const visible = tag('command-name') ? `${tag('command-name')} ${tag('command-args')}` : text.replace(/<(system-reminder|local-command-[a-z]+|command-[a-z]+|ide_[a-z_]+)>[\s\S]*?<\/\1>/g, '');
  return visible.trim();
}
/** With remote control on, a prompt can also come from another device. What was typed here is on screen already. */
function isFromElsewhere(message) {
  if (chat.remote.state === 'off' || message.isSynthetic || message.isMeta) return false;
  const content = message.message.content, text = typeof content === 'string' ? content : content.map(block => block.text || '').join('');
  const typed = chat.sent.findIndex(said => said.id === message.uuid || said.text === text);
  if (typed >= 0) chat.sent.splice(typed, 1);
  return typed < 0;
}
function onMessage(message) {
  if (message.parent_tool_use_id) return; // A subagent's own steps: its result arrives with the tool.
  if (message.type === 'stream_event') onStream(message.event);
  else if (message.type === 'assistant') onAssistant(message);
  else if (message.type === 'user') onUser(message, isFromElsewhere(message));
  else if (message.type === 'system') onSystem(message);
  else if (message.type === 'command_lifecycle') onProgress(message);
  else if (message.type === 'prompt_suggestion') { if (!chat.busy) { chat.suggestion = message.suggestion || ''; drawHint(); } }
  else if (message.type === 'result') {
    endTurn(); chat.opening = null;
    setBusy(false);
    // Stopped by the user.
    if (message.is_error && !message.terminal_reason?.startsWith('aborted')) showError(message.result || (message.errors || []).join('\n') || 'claudeError');
    // Otherwise Claude goes on at once with what waits.
    if (!chat.queue.length) alertTab('done');
  }
}
function onSystem(message) {
  if (message.subtype === 'init') {
    chat.sessionId = message.session_id;
    // An older claude does not tell when it reads a message, so there it is shown as soon as it is sent.
    chat.direct = !message.capabilities?.includes('msg_lifecycle_v1');
    if (chat.direct) { chat.queue.forEach(showSaid); chat.queue = []; drawQueue(); }
  }
  if (message.subtype === 'commands_changed') { chat.commands = visibleCommands(message.commands); drawSkills(); }
  if (message.subtype === 'bridge_state' && chat.remote.state !== 'off') {
    chat.remote.state = ['ready', 'connected'].includes(message.state) ? 'on' : 'lost';
    drawRemote();
  }
  if ((message.subtype === 'init' || message.subtype === 'status') && message.permissionMode) selectMode(message.permissionMode);
}

// ---------- Messages that wait while Claude works ----------
/** Claude reads them when the running tools have finished, or after the answer. Only then do they appear in the chat. */
function drawQueue() {
  const tab = state.active, box = $('#queue'), waiting = tab ? tab.queue.filter(item => !item.back) : [];
  if (box.hidden && !waiting.length) return;
  keepBottom(() => {
    box.hidden = !waiting.length;
    box.replaceChildren(el('div', { className: 'head' }, say(el('span'), 'waiting'), actionButton('sendNow', () => toChat({ type: 'sendWaiting' }))),
      ...waiting.map(item => el('div', { className: 'item' }, ...item.pictures.map(url => el('img', { src: url, alt: t('picture') })), el('span', { textContent: item.text, title: item.text }),
        iconButton('pencil', t('takeBack'), () => takeBack([item], true)), iconButton('cross', t('dontSend'), () => takeBack([item], false)))));
  }, tab);
}
/** Claude answers with "cancelled", or with "started" when it was faster. With [edit] the text goes back into the question. */
function takeBack(items, edit) {
  for (const item of items) { item.back = edit; toChat({ type: 'takeBack', id: item.id }); }
  drawQueue(); input.focus();
}
/** Puts what was taken back in front of what is typed, as soon as Claude has let go of all of it. */
function returnTaken(tab) {
  const taken = tab.queue.filter(item => item.back);
  if (!taken.length || !taken.every(item => item.free)) return;
  const onScreen = tab === state.active, text = [...taken.map(item => item.text), onScreen ? input.value : tab.draft].filter(Boolean).join('\n');
  tab.queue = tab.queue.filter(item => !item.back);
  tab.pictures = [...taken.flatMap(item => item.pictures).map(url => ({ url, ready: Promise.resolve() })), ...tab.pictures];
  if (!onScreen) { tab.draft = text; return; }
  input.value = text; drawPictures(); resize();
}
/** Claude is gone and will not read what waits. */
function returnQueue() {
  for (const item of chat.queue) item.back = item.free = true;
  returnTaken(chat); drawQueue();
}
function onProgress({ command_uuid: id, state: progress }) {
  const item = chat.queue.find(item => item.id === id);
  if (!item) return;
  if (progress === 'queued') { if (item.now) post({ type: 'sendWaiting', chat: chat.id }); return; }
  if (progress === 'cancelled' && item.back) item.free = true;
  else chat.queue = chat.queue.filter(other => other !== item);
  if (progress === 'started' || progress === 'completed') read(item);
  returnTaken(chat); drawQueue();
}
/** Claude has begun with a message that waited. Those it begins an answer with together it also saves as one. */
function read({ id, text, pictures }) {
  if (chat.opening) {
    const { said } = chat.opening;
    chat.opening.said = { id, text: [said.text, text].filter(Boolean).join('\n'), pictures: [...said.pictures, ...pictures] };
    return keepBottom(() => drawSaid(chat.opening));
  }
  const node = showSaid({ id, text, pictures });
  if (chat.busy) return;
  chat.opening = node; chat.suggestion = '';
  setBusy(true);
}
const visibleCommands = commands => (commands || []).filter(command => !command.name.startsWith('__'));

// ---------- Questions from Claude ----------
function onTool({ id, request }) {
  const args = request.input || {}, box = el('div', { className: 'ask', id: `ask-${id}` }), buttons = el('div', { className: 'buttons' }), tab = chat;
  // The question shows the same change, so once is enough.
  box.card = chat.tools.get(request.tool_use_id);
  if (box.card?.open) box.card.open = false; else box.card = null;
  const answer = extra => { post({ type: 'tool', id, chat: tab.id, ...extra }); closeAsk(box); };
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

function closeAsk(box) {
  if (box.card) box.card.open = true;
  box.remove();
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
/** While Claude works, the message waits. With [now] Claude reads it at once. */
function submit(now = false) {
  const text = input.value.trim(), tab = state.active, urls = tab.pictures.map(picture => picture.url);
  if (!text && !urls.length) { if (now ? tab.queue.length : tab.busy) toChat({ type: now ? 'sendWaiting' : 'stop' }); return; }
  // Pasted a moment ago.
  if (urls.includes('')) { Promise.all(tab.pictures.map(picture => picture.ready)).then(() => { if (tab === state.active) submit(now); }); return; }
  const said = { id: newId(), text, pictures: urls };
  if (tab.busy && !tab.direct) { tab.sent.push(said); tab.queue.push({ ...said, now }); drawQueue(); }
  else onPrompt(said);
  tab.pane.scrollTop = tab.pane.scrollHeight;
  toChat({ type: 'send', id: said.id, text, pictures: toPlugin(urls) });
  tab.pictures = []; tab.pictureProblem = ''; drawPictures();
  input.value = ''; hideSuggestions(); resize();
}
/** A prompt on its way to Claude, typed here or taken from a scheduled task. */
function onPrompt(said) {
  if (!chat.title) chat.title = said.text.split('\n')[0].slice(0, 80) || t('picture');
  chat.sent.push(said);
  chat.suggestion = '';
  showSaid(said);
  setBusy(true);
}
/** What Claude expects the user to say next stands in the empty field, and Tab takes it. */
function drawHint() {
  const suggestion = state.active?.suggestion;
  input.placeholder = suggestion ? t('suggestion', suggestion) : t('ask');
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
  } else if (event.key === 'Enter') {
    event.preventDefault();
    // Only the button stops Claude, not one Enter too many.
    if (input.value.trim() || chat.pictures.length) submit();
  } else if (event.key === 'Escape' && chat.busy) toChat({ type: 'stop' });
  else if (event.key === 'Tab' && !event.shiftKey && !input.value && chat.suggestion) { event.preventDefault(); input.value = chat.suggestion; resize(); }
  else if (event.key === 'ArrowUp' && chat.queue.length && input.selectionStart === input.selectionEnd && !input.value.slice(0, input.selectionStart).includes('\n')) { event.preventDefault(); takeBack(chat.queue, true); }
});
$('#composer').addEventListener('submit', event => { event.preventDefault(); submit(); });
$('#new').addEventListener('click', () => { post({ type: 'newChat' }); showView('chat'); });
document.addEventListener('click', event => {
  const link = event.target.closest('[data-link]'), copy = event.target.closest('[data-copy]'), step = event.target.closest('.messages summary')?.parentElement;
  // Every step opened by hand stays marked, and the last one stands out. The click has not changed `open` yet.
  if (step) { step.closest('.messages').querySelector('.active')?.classList.remove('active'); for (const mark of ['opened', 'active']) step.classList.toggle(mark, !step.open); }
  if (link) { event.preventDefault(); const url = link.dataset.link; toChat(/^https?:/.test(url) ? { type: 'openLink', url } : { type: 'openFile', path: url.replace(/(#L\d+.*|:\d+.*)$/, '') }); }
  if (copy) { post({ type: 'copy', text: copy.previousElementSibling.textContent }); say(copy, 'copied'); setTimeout(() => say(copy, 'copy'), 1500); }
});
