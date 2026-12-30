// ---------- Sections ----------
const tabs = $$('header [role=tab]');
const DRAW = { sessions: drawSessions, worktrees: drawWorktrees, skills: drawSkills, schedule: drawSchedule, usage: drawUsage, settings: drawSettings };
function showView(name) {
  closeMenu(); state.deleting = null;
  for (const tab of tabs) { const on = tab.dataset.view === name; tab.ariaSelected = String(on); tab.tabIndex = on ? 0 : -1; }
  for (const section of $$('main > section')) section.hidden = section.id !== name;
  drawDock();
  if (name === 'usage') $('#usage .list').classList.remove('still');
  DRAW[name]?.();
  if (['sessions', 'worktrees', 'usage'].includes(name)) post({ type: name });
  if (name === 'chat') {
    if (state.active) { state.active.alert = ''; drawTabs(); }
    input.focus();
  }
}
tabs.forEach((tab, index) => {
  tab.addEventListener('click', () => showView(tab.dataset.view));
  tab.addEventListener('keydown', event => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    if (!step) return;
    event.preventDefault();
    const next = tabs[(index + step + tabs.length) % tabs.length];
    showView(next.dataset.view); next.focus();
  });
});
function drawEverything() {
  translate();
  drawChat(); drawSessionLists(); drawWorktrees(); drawSkills(); drawSchedule(); drawUsage(); drawSettings(); drawDock();
}

// ---------- Messages from the plugin ----------
const handlers = {
  theme(theme) {
    const root = document.documentElement.style;
    for (const name of ['bg', 'fg', 'code', 'size']) root.setProperty(`--${name}`, theme[name]);
    root.setProperty('--font', `"${theme.font}", sans-serif`);
    root.setProperty('--mono', `"${theme.mono}", monospace`);
    root.colorScheme = theme.scheme;
    document.documentElement.classList.toggle('light', theme.scheme === 'light');
  },
  chat(data) {
    const tab = state.chats.get(data.id) || newTab(data.id);
    chat = tab;
    resetTab(tab, data);
    tab.loading = true;
    for (const row of data.history || []) row.type === 'assistant' ? onAssistant(row) : onUser(row, true);
    endTurn();
    tab.loading = false;
    if (!tab.pane.children.length) drawWelcome();
    if (data.show || !state.active) activate(tab); else drawChat();
    tab.pane.scrollTop = tab.pane.scrollHeight;
    const focus = data.focus && [...tab.pane.children].find(node => node.said?.id === data.focus);
    if (focus) { focus.scrollIntoView({ block: 'center' }); focus.querySelector('.versions button:enabled')?.focus(); }
    // The form for a new worktree has done its work.
    if (data.show && state.tree?.creating) { if (state.tree.draft && input.value === state.tree.draft) { input.value = ''; resize(); } state.tree = null; showView('chat'); }
  },
  show() { activate(chat); showView('chat'); },
  closed({ id }) {
    const closing = state.chats.get(id), open = [...state.chats.values()], at = open.indexOf(closing);
    if (!closing) return;
    closing.pane.remove();
    state.chats.delete(id);
    if (state.active === closing) { state.active = null; const next = open[at + 1] || open[at - 1]; if (next) activate(next); }
    drawChat(); drawSessionLists();
  },
  info(info) {
    chat.commands = visibleCommands(info.commands); chat.models = info.models || [];
    chat.model = chat.models.some(m => m.value === info.selectedModel) ? info.selectedModel : 'default';
    chat.remoteAvailable = info.remote_control_available !== false;
    selectMode(info.current_permission_mode || 'default');
    drawSkills();
  },
  message: onMessage,
  prompt: ({ pictures, ...said }) => onPrompt({ ...said, pictures: pictureUrls(pictures) }),
  tool: onTool,
  toolCancelled({ id }) { const box = document.getElementById(`ask-${id}`); if (box) closeAsk(box); },
  remote(remote) { chat.remote = remote; drawRemote(); },
  pictures(pictures) {
    addPictures(pictures.map(({ type, data }) => new Blob([Uint8Array.from(atob(data), char => char.charCodeAt(0))], { type })), chat);
  },
  pictureProblem({ text }) { chat.pictureProblem = text; drawPictures(chat); },
  load: showLoad,
  sessions(list) { state.sessions = list; drawSessionLists(); drawChat(); },
  versions(groups) {
    if (JSON.stringify(groups) === JSON.stringify(state.versions)) return;
    state.versions = groups; $$('.said').forEach(drawVersions);
  },
  worktrees(found) { state.trees = found; drawChat(); drawWelcomes(); drawTreesInView(); if (!$('#schedule').hidden && !state.editing) drawSchedule(); },
  worktreeProblem({ path, text }) {
    const view = state.tree;
    if (!view || (view.isNew ? path !== '' : path !== view.path)) return;
    Object.assign(view, { problem: text, creating: false }); drawWorktrees();
    $('#worktrees .list').scrollTop = 0;
  },
  notDeleted({ id, text }) { state.deleting = { id, text }; drawSessionLists(); },
  usage(usage) { state.usage = usage; drawUsage(); },
  limits({ failed, at, plan, limits, signedIn }) {
    state.limitsFailed = failed;
    if (limits) Object.assign(state, { limits, plan, signedIn, limitsAt: at });
    drawDock(); drawUsage();
  },
  tasks(tasks) { state.tasks = tasks; if (!state.editing) drawSchedule(); },
  files({ query, paths }) { const word = currentWord(); if (word === null || word[0] !== '@' || word.slice(1).toLowerCase() !== query) return; showSuggestions(paths.map(path => ({ value: `@${path} `, label: path }))); },
  /** The IDE has taken Shift+Enter, see PanelBridge. */
  newLine() { if (document.activeElement.matches('textarea')) document.execCommand('insertText', false, '\n'); },
  /** Ctrl+Enter, taken in the same way. */
  sendNow() { if (document.activeElement === input) submit(true); },
  insert({ text }) { showView('chat'); input.setRangeText(text, input.selectionStart, input.selectionEnd, 'end'); resize(); },
  settings(settings) {
    state.settings = settings;
    if (settings.currentLanguage === language) { drawDock(); drawUsage(); drawSkills(); if (!menuOwner) drawSettings(); }
    else { language = settings.currentLanguage; drawEverything(); }
  },
  error({ text, ended }) {
    if (ended) { setBusy(false); returnQueue(); }
    chat?.pane.querySelectorAll('.editor').forEach(editor => { editor.inert = false; });
    if (chat === state.active) showView('chat'); showError(text); alertTab('done');
  },
  exit({ text }) { setBusy(false); returnQueue(); showError('claudeExited', text); alertTab('done'); },
};
window.receive = ({ type, data, chat: id }) => {
  if (id) chat = state.chats.get(id);
  // A closed tab can still get late messages.
  if (chat || !id || type === 'chat') handlers[type]?.(data);
  chat = state.active;
};
window.addEventListener('focus', () => { if (!$('#worktrees').hidden) post({ type: 'worktrees' }); });
translate(); updateSend(); drawPills(); drawSkills(); drawDock(); drawUsage();
post({ type: 'ready' });
