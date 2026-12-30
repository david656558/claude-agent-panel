// ---------- Sessions ----------
function dayName(time) {
  const today = startOfToday();
  return t(time >= today ? 'today' : time >= today - DAY ? 'yesterday' : time >= today - 6 * DAY ? 'lastWeek' : 'earlier');
}
const shortTime = time => time >= startOfToday() - DAY ? clock(time) : dateText(time, { day: 'numeric', month: 'short' });
/** Without the chats that are only an older version of another one, see Versions. */
const savedChats = () => state.sessions.filter(session => !session.older);
const folderName = path => path.split(/[\\/]/).pop() || path;
function drawSessionLists() { drawSessions(); drawWelcomes(); drawTreesInView(); }
function askToDelete(session) {
  state.deleting = session && { id: session.id };
  drawSessionLists();
  document.querySelector('section:not([hidden]) .confirm button')?.focus();
}
/** Takes the place of a row, so nothing is deleted by one wrong click. */
function confirmRow(question, name, ...buttons) {
  const row = el('div', { className: 'row confirm', ariaLabel: question }, el('div', { className: 'question' }, el('b', { textContent: question }), el('small', { textContent: name })), el('div', { className: 'buttons' }, ...buttons));
  row.role = 'alertdialog';
  return row;
}
function deleteRow(session) {
  const { text } = state.deleting;
  const row = confirmRow(text || t('deleteThisChat'), session.title, ...(text ? [actionButton('ok', () => askToDelete(null))] : [actionButton('cancel', () => askToDelete(null)),
    actionButton('toTrash', () => { state.deleting = null; post({ type: 'deleteSession', id: session.id }); drawSessionLists(); }, 'danger')]));
  row.addEventListener('keydown', event => { if (event.key === 'Escape') askToDelete(null); });
  return row;
}
function sessionRow(session) {
  if (state.deleting?.id === session.id) return deleteRow(session);
  const isOpen = [...state.chats.values()].some(tab => tab.sessionId === session.id);
  return el('div', { className: `row ${isOpen ? 'current' : ''}` },
    el('button', { className: 'open', type: 'button', title: `${session.title}\n${session.directory}`, onclick: () => { post({ type: 'openSession', id: session.id }); showView('chat'); } },
      el('b', { textContent: session.title }), el('small', { textContent: [shortTime(session.updatedAt), folderName(session.directory), session.branch === `worktree-${folderName(session.directory)}` ? '' : session.branch].filter(Boolean).join(' · ') })),
    iconButton('terminal', t('toTerminal'), () => post({ type: 'openInTerminal', id: session.id })),
    el('button', { type: 'button', className: 'icon-button delete', title: t('deleteChat'), ariaLabel: t('deleteChatNamed', session.title), onclick: () => askToDelete(session) }, icon('trash')));
}
/** `folder` is a path, 'here' for the open project or '' for all. */
const inFolder = (session, folder) => !folder || (folder === 'here' ? session.here : session.directory === folder);
function folderItems() {
  const count = folder => String(savedChats().filter(session => inFolder(session, folder)).length);
  // Sessions are sorted by time, so the folders used last come first.
  const folders = [...new Set(savedChats().map(session => session.directory))];
  return [{ value: '', label: t('allFolders'), badge: count('') }, { value: 'here', label: t('thisProject'), badge: count('here') },
    ...folders.map(folder => ({ value: folder, label: folderName(folder), note: folder, badge: count(folder) }))];
}
function drawSessions() {
  if (!['', 'here'].includes(state.folder) && !savedChats().some(session => session.directory === state.folder)) state.folder = '';
  const picked = $('#folder');
  picked.classList.toggle('on', !!state.folder);
  picked.querySelector('span').textContent = state.folder === 'here' ? t('thisProject') : state.folder ? folderName(state.folder) : t('allFolders');
  picked.ariaLabel = `${t('folder')}: ${picked.textContent.trim()}`;
  const query = $('#sessions input').value.toLowerCase();
  const shown = savedChats().filter(s => inFolder(s, state.folder) && `${s.title} ${s.directory} ${s.branch || ''}`.toLowerCase().includes(query));
  redraw($('#sessions .list'), ...(shown.length ? [...groupBy(shown, s => dayName(s.updatedAt))].map(([name, items]) => group(name, items.map(sessionRow))) : [empty(t('noSessions'))]));
}
$('#sessions input').addEventListener('input', drawSessions);
$('#folder').addEventListener('click', event => openMenu(event.currentTarget, state.folder, folderItems(), '', [], folder => { state.folder = folder; drawSessions(); }));

// ---------- Skills ----------
const isStarred = command => state.settings.starred.includes(command.name);
function star(command) {
  const { starred } = state.settings;
  state.settings.starred = isStarred(command) ? starred.filter(name => name !== command.name) : [...starred, command.name];
  drawSkills();
  post({ type: 'set', name: 'starred', value: state.settings.starred });
}
/** Claude writes the source of a skill into its description, for example " (project)". */
const skillNote = ({ description = '', descriptionEnding = '' }) => descriptionEnding && description.endsWith(descriptionEnding) ? description.slice(0, -descriptionEnding.length) : description;
function skillRow(command, place) {
  const on = isStarred(command), note = skillNote(command), title = t(on ? 'unstar' : 'star', `/${command.name}`);
  const button = iconButton('star', title, () => star(command), `star ${on ? 'on' : ''}`);
  button.id = `star-${place}-${command.name}`; button.ariaPressed = String(on);
  return el('div', { className: 'row' },
    el('button', { className: 'open', type: 'button', title: note, onclick: () => { showView('chat'); input.value = `/${command.name} `; resize(); input.focus(); } },
      el('b', { textContent: `/${command.name.split(':').pop()}` }), note ? el('small', { className: 'wrap', textContent: note }) : null), button);
}
function drawSkills() {
  const commands = state.active?.commands || [], query = $('#skills input').value.toLowerCase();
  const shown = commands.filter(c => `${c.name} ${c.description || ''}`.toLowerCase().includes(query));
  const rows = (items, place) => items.map(command => skillRow(command, place));
  const project = shown.filter(c => c.source === 'project'), starred = shown.filter(isStarred);
  const others = shown.filter(c => c.source !== 'project' && !isStarred(c));
  const groups = [...groupBy(others, c => c.name.includes(':') ? c.name.split(':')[0] : '')].sort(([a], [b]) => a.localeCompare(b));
  const none = el('div', { className: 'note', textContent: t('noProjectSkills', '.claude/skills') });
  redraw($('#skills .list'), ...(!commands.length ? [empty(t('loadingSkills'))] : !shown.length ? [empty(t('noSkills'))] : [
    project.length || !query ? group(t('projectSkills'), project.length ? rows(project, 'project') : [none]) : null,
    starred.length ? group(t('starred'), rows(starred, 'starred')) : null,
    ...groups.map(([name, items]) => group(name || t('skillsAndCommands'), rows(items, 'all'))),
  ].filter(Boolean)));
}
$('#skills input').addEventListener('input', drawSkills);
