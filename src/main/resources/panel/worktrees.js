// ---------- Worktrees ----------
const TREES_HELP = 'https://code.claude.com/docs/en/worktrees#copy-gitignored-files-into-worktrees';
const trees = () => state.trees?.items || [];
const inside = (path, folder) => path === folder || !!path && /[\\/]/.test(path[folder.length]) && path.startsWith(folder);
/** The working copy that holds a folder. A worktree can be inside of the main folder, so the innermost counts. */
const treeOf = directory => trees().filter(tree => inside(directory, tree.path)).sort((a, b) => b.path.length - a.path.length)[0];
/** The name of the worktree in which a chat works, or '' for the project. One that is just being made is not listed yet. */
function awayName(directory) {
  const tree = treeOf(directory), fresh = directory?.slice(tree?.path.length || 0).match(/^[\\/]\.claude[\\/]worktrees[\\/]([^\\/]+)/);
  return fresh ? fresh[1] : !tree || tree.here ? '' : treeName(tree);
}
const mainTree = () => trees().find(tree => tree.main);
const treeName = tree => tree.here ? t('thisProject') : tree.main ? t('mainFolder') : tree.name;
const tabsIn = tree => [...state.chats.values()].filter(tab => treeOf(tab.directory) === tree);
const sessionsIn = tree => state.sessions.filter(session => treeOf(session.directory) === tree);
const branchName = tree => tree.branch || t('noBranch');

/** What Claude does in a worktree now, or the last chat there. */
function treeStatus(tree) {
  const tabs = tabsIn(tree), asks = tabs.find(tab => tab.alert === 'ask' || tab.pane.querySelector('.ask')), busy = tabs.find(tab => tab.busy), done = tabs.find(tab => tab.alert);
  const line = (className, mark, text, tab) => el(tab ? 'button' : 'div', { type: 'button', className: `last ${className}`, title: tab ? t('openChat') : '', onclick: () => tab && showTab(tab) }, mark, text);
  if (!tree.exists) return line('failed', icon('warning'), t('treeFolderGone'));
  if (asks) return line('failed', icon('warning'), t('notifyAsks'), asks);
  if (busy) return line('run', el('span', { className: 'state run' }), t('working'), busy);
  if (done) return line('done', icon('check'), t('treeDone', tabTitle(done)), done);
  if (tree.elsewhere) return line('', icon('terminal'), t('treeElsewhere'));
  return null;
}
/** The branch goes without saying when Claude named it after the worktree. */
const treeFacts = tree => [tree.branch === `worktree-${tree.name}` ? '' : branchName(tree), tree.exists && !tree.changed && !tree.commits ? t('treeClean') : '', tree.changed ? t('changedFiles', tree.changed) : '', tree.commits ? t('newCommits', tree.commits) : ''].filter(Boolean).join(' · ');
function showTab(tab) { activate(tab); showView('chat'); }
/** Goes back to the work in a worktree: its open chat, its last saved one, or a new chat. */
function openTree(tree) {
  const tab = tabsIn(tree).sort((a, b) => (b === state.active) - (a === state.active))[0], saved = sessionsIn(tree)[0];
  if (tab) return showTab(tab);
  post(saved ? { type: 'openSession', id: saved.id } : { type: 'newChat', path: tree.path });
  showView('chat');
}
function treeRow(tree) {
  const chatButton = iconButton('chat', t('openChatIn', treeName(tree)), () => openTree(tree));
  chatButton.disabled = !tree.exists;
  return el('div', { className: 'row task tree' },
    el('div', { className: 'about' }, el('button', { type: 'button', className: 'open', id: `tree-${tree.path}`, title: tree.path, onclick: () => showTree(tree) },
      el('b', { textContent: treeName(tree) }), el('small', { className: 'wrap', textContent: treeFacts(tree) })), treeStatus(tree)),
    chatButton, el('span', { className: 'next', ariaHidden: 'true' }, icon('chevron')));
}
function drawWorktrees() {
  const view = state.tree;
  if (!state.trees) return redraw($('#worktrees .list'), empty(t('loading')));
  if (view?.isNew) return drawTreeForm();
  if (view) { const tree = trees().find(tree => tree.path === view.path); if (tree) return drawTree(tree); state.tree = null; }
  const head = el('div', { className: 'plan' }, el('h2', {}, t('worktrees'), el('small', { textContent: t('treesNote') })));
  const create = el('div', { className: 'buttons center' }, actionButton('newTree', () => newTree(), 'primary'));
  if (!state.trees.git || !state.trees.commits) return redraw($('#worktrees .list'), head, empty(t(state.trees.git ? 'noCommits' : 'noGit')));
  const rest = trees().filter(tree => !tree.here);
  redraw($('#worktrees .list'), head, card(...trees().filter(tree => tree.here).map(treeRow)), create,
    rest.length ? group(t('otherFolders'), rest.map(treeRow)) : el('p', { className: 'footnote center', textContent: t('noTrees') }));
}
/** After something happened in a chat. What is being typed stays as it is. */
function drawTreesInView() { if (!$('#worktrees').hidden && !state.tree?.isNew && !state.tree?.deleting) drawWorktrees(); }

// One worktree
function showTree(tree) { state.tree = { path: tree.path, prompt: '' }; drawWorktrees(); $('#worktrees .list').scrollTop = 0; $('#tree-back').focus(); }
function leaveTree() {
  const from = state.tree;
  state.tree = null; drawWorktrees();
  document.getElementById(`tree-${from?.path}`)?.focus();
}
function backTitle(text, note) {
  const back = iconButton('chevron', t('back'), leaveTree, 'back');
  back.id = 'tree-back';
  return el('div', { className: 'plan' }, back, el('h2', {}, text, note ? el('small', { textContent: note }) : null));
}
const problemText = (text = state.tree?.problem) => text ? el('div', { className: 'error', role: 'alert', textContent: text }) : null;
/** A row that does something, with an icon in front. */
const actionRow = (name, label, note, onclick) => el('div', { className: 'row action' }, el('button', { type: 'button', className: 'open', onclick: () => { state.tree.problem = ''; onclick(); } }, icon(name), el('span', {}, el('b', { textContent: label }), note ? el('small', { className: 'wrap', textContent: note }) : null)));
function taskField(id, view, label, hint, rows = 3) {
  const field = el('textarea', { id, className: 'prompt', rows, value: view.prompt, placeholder: hint, ariaLabel: label, oninput: () => { view.prompt = field.value; view.onprompt?.(); } });
  return field;
}
function drawTree(tree) {
  const view = state.tree, main = mainTree(), send = type => post({ type, path: tree.path });
  const start = actionButton('giveTask', () => {
    if (!view.prompt.trim()) return $('#tree-prompt').focus();
    post({ type: 'newChat', path: tree.path, prompt: view.prompt }); view.prompt = ''; showView('chat');
  }, 'primary');
  // Claude does it, so it can ask about conflicts and files without a commit. The user sends the text or changes it first.
  const ask = (path, draft) => { post({ type: 'newChat', path, draft }); showView('chat'); };
  const into = main && branchName(main), saved = sessionsIn(tree).slice(0, 5);
  redraw($('#worktrees .list'), backTitle(treeName(tree), treeFacts(tree)), problemText(), treeStatus(tree),
    tree.exists ? el('div', { className: 'group' }, el('h3', { textContent: t('taskHere') }), taskField('tree-prompt', view, t('taskHere'), t('taskPromptHint')),
      el('div', { className: 'buttons' }, start, actionButton('emptyChat', () => { post({ type: 'newChat', path: tree.path }); showView('chat'); }))) : null,
    tree.exists && !tree.main ? group(t('result'), [
      actionRow('diff', t('showChanges'), t('showChangesNote', into), () => send('worktreeChanges')),
      tree.branch && main ? actionRow('merge', t('mergeInto', into), t('mergeNote'), () => ask(main.path, t('mergeDraft', tree.branch, into, tree.path))) : null,
      tree.branch && state.trees.server ? actionRow('upload', t('pullRequest'), t('pullRequestNote'), () => ask(tree.path, t('pullRequestDraft', tree.branch, state.trees.server.replace(/^origin\//, '')))) : null,
    ].filter(Boolean)) : null,
    tree.exists ? group(t('openIn'), [
      tree.here ? null : actionRow('window', t('newWindow'), t('newWindowNote'), () => send('worktreeWindow')),
      actionRow('terminal', t('terminalWithClaude'), '', () => send('worktreeTerminal')),
      actionRow('folder', t('openFolder'), tree.path, () => send('worktreeFolder')),
    ].filter(Boolean)) : null,
    saved.length ? group(t('chatsHere'), saved.map(sessionRow)) : null,
    tree.main || tree.here ? null : view.deleting ? card(confirmTree(tree)) : el('div', { className: 'buttons' }, actionButton('deleteTree', () => { view.deleting = true; view.problem = ''; drawWorktrees(); $('#worktrees .confirm button').focus(); }, 'quiet-danger')));
}
/** Says what happens to the work in it, so nobody has to guess. */
function confirmTree(tree) {
  const open = tabsIn(tree).length;
  const facts = [tree.changed ? t('changedToTrash', tree.changed) : '', tree.commits && tree.branch ? t('branchStays', tree.branch, tree.commits) : '', open ? t('chatsClose', open) : '', !tree.changed && !tree.commits ? t('nothingLost') : ''].filter(Boolean).join(' ');
  const stay = () => { state.tree.deleting = false; drawWorktrees(); };
  const row = confirmRow(t('deleteThisTree'), facts, actionButton('cancel', stay), actionButton('delete', () => { state.tree.deleting = false; post({ type: 'deleteWorktree', path: tree.path }); drawWorktrees(); }, 'danger'));
  row.classList.add('long');
  row.addEventListener('keydown', event => { if (event.key === 'Escape') { event.stopPropagation(); stay(); } });
  return row;
}

// A new worktree
const LATIN = { а: 'a', б: 'b', в: 'v', г: 'g', д: 'd', е: 'e', ё: 'e', ж: 'zh', з: 'z', и: 'i', й: 'y', к: 'k', л: 'l', м: 'm', н: 'n', о: 'o', п: 'p', р: 'r', с: 's', т: 't', у: 'u', ф: 'f', х: 'h', ц: 'c', ч: 'ch', ш: 'sh', щ: 'sch', ъ: '', ы: 'y', ь: '', э: 'e', ю: 'yu', я: 'ya' };
const SMALL_WORDS = /(?<!\p{L})(?:a|an|the|to|of|in|on|for|by|at|and|or|with|from|в|во|на|по|и|или|с|со|для|из|к|ко|о|об|от|до|за|у)(?!\p{L})/giu;
/** A name for the folder and the branch from the first words of the task. */
function nameFor(text) {
  const words = [...text.replace(SMALL_WORDS, ' ').toLowerCase()].map(letter => LATIN[letter] ?? letter).join('').split(/[^a-z0-9]+/).filter(Boolean);
  let name = '';
  for (const word of words.slice(0, 4)) { if (name.length + word.length > 28) break; name += (name && '-') + word; }
  name ||= words[0]?.slice(0, 28) || 'task';
  const taken = state.trees.taken;
  if (!taken.includes(name)) return name;
  let number = 2;
  while (taken.includes(`${name}-${number}`)) number++;
  return `${name}-${number}`;
}
/** `tab` is a chat that moves into the new worktree. A `prompt` comes from the message field and leaves it when it is sent. */
function newTree(tab, prompt = '') {
  state.tree = { isNew: true, draft: prompt, chat: tab?.id, title: tab && tabTitle(tab), prompt, name: '', base: 'head', model: '', mode: tab?.mode || '' };
  showView('worktrees');
  $('#worktrees .list').scrollTop = 0;
  $('#tree-prompt').focus();
}
function treeProblem(view) {
  const name = view.name || nameFor(view.prompt);
  if (!/^[A-Za-z0-9]([A-Za-z0-9._-]*[A-Za-z0-9])?$/.test(name) || name.includes('..') || name.endsWith('.lock')) return t('badName');
  return state.trees.taken.includes(name) ? t('nameTaken', name) : '';
}
function createTree() {
  const view = state.tree;
  if (view.creating) return;
  if (state.chats.get(view.chat)?.busy) { view.problem = t('placeBusy'); return drawTreeForm(); }
  view.nameProblem = treeProblem(view); view.problem = '';
  if (view.nameProblem) { drawTreeForm(); return $('#tree-name').focus(); }
  view.creating = true;
  const { chat: tab, prompt, base, model, mode } = view;
  post({ type: 'createWorktree', name: view.name || nameFor(prompt), base, prompt, model, mode, chat: tab });
  drawTreeForm();
}
function drawTreeForm() {
  const view = state.tree, main = mainTree(), change = values => { Object.assign(view, values); drawTreeForm(); };
  const name = el('input', { type: 'text', id: 'tree-name', className: 'wide', value: view.name, placeholder: nameFor(view.prompt), ariaLabel: t('treeName'), spellcheck: false, maxLength: 60, oninput: () => { view.name = name.value.trim(); drawNote(); } });
  const note = el('small', {}), create = actionButton('create', createTree, 'primary');
  const drawNote = () => { note.textContent = t('treeNameNote', `worktree-${view.name || nameFor(view.prompt)}`); say(create, view.creating ? 'creating' : view.prompt.trim() ? 'createAndStart' : 'create'); };
  view.onprompt = () => { name.placeholder = nameFor(view.prompt); drawNote(); };
  drawNote();
  create.disabled = !!view.creating;
  const bases = [{ value: 'head', label: branchName(main), note: t('baseHeadNote') }, ...(state.trees.server ? [{ value: 'fresh', label: state.trees.server, note: t('baseFreshNote') }] : [])];
  const model = view.model || state.settings.model || 'default', mode = view.mode || state.settings.permissionMode || 'default';
  const help = el('a', { href: '#', textContent: t('more') });
  help.dataset.link = TREES_HELP;
  const label = t(view.chat ? 'nextTask' : 'taskPrompt');
  redraw($('#worktrees .list'), backTitle(t('newTree'), view.chat ? t('chatWillMove', view.title) : t('newTreeNote')), problemText(),
    el('div', { className: 'group' }, el('h3', { textContent: label }), taskField('tree-prompt', view, label, t(view.chat ? 'nextTaskHint' : 'newTreeHint'), 4)),
    group('', [el('div', { className: 'setting column' }, el('div', { className: 'about' }, el('span', { textContent: t('treeName') }), note, view.nameProblem ? el('small', { className: 'bad', role: 'alert', textContent: view.nameProblem }) : null), name),
      setting(t('treeBase'), select('tree-base', t('treeBase'), bases, view.base, base => change({ base })), view.base === 'head' && main.changed ? t('notCommitted', main.changed) : '')]),
    group('', [setting(t('model'), select('tree-model', t('model'), modelItems(), model, value => change({ model: value }))),
      setting(t('mode'), select('tree-mode', t('mode'), modeItems(), mode, value => change({ mode: value })))]),
    el('div', { className: 'buttons' }, create, actionButton('cancel', leaveTree)),
    el('p', { className: 'footnote' }, `${t('ignoredFiles', '.worktreeinclude')} `, help, '.'));
}
$('#worktrees').addEventListener('keydown', event => {
  if (!state.tree) return;
  if (event.key === 'Escape') leaveTree();
  else if (event.key === 'Enter' && (event.ctrlKey || event.metaKey || event.target.id === 'tree-name')) {
    event.preventDefault();
    if (state.tree.isNew) createTree(); else if (event.target.id === 'tree-prompt') $('#worktrees .button.primary').click();
  }
});

// Where the chat on screen works
const isBlank = tab => !tab.pane.childElementCount || !!tab.pane.querySelector('.welcome');
function drawPlace() {
  const button = $('#place'), tab = state.active;
  button.hidden = !state.trees?.commits || !tab;
  if (button.hidden) return;
  const away = awayName(tab.directory);
  button.classList.toggle('on', !!away);
  button.querySelector('span').textContent = away;
  button.disabled = tab.busy;
  button.title = button.ariaLabel = tab.busy ? t('placeBusy') : `${t('place')}: ${away || t('thisProject')}`;
}
$('#place').addEventListener('click', event => {
  const tab = state.active, now = treeOf(tab.directory), blank = isBlank(tab);
  // Claude takes a chat back to the worktree where it was, so from there only a copy moves on.
  const effect = tree => blank || tree === now ? '' : t(tree.own && now?.main ? 'chatMoves' : 'chatCopies');
  const items = trees().filter(tree => tree.exists).map(tree => ({ value: tree.path, label: treeName(tree), note: [branchName(tree), effect(tree)].filter(Boolean).join(' · ') }));
  openMenu(event.currentTarget, now?.path, [...items, { value: '', label: t('newTreeMenu'), note: t(blank ? 'newTreeMenuNote' : 'newTreeMoves') }], '', [], path => {
    if (path === now?.path) return input.focus();
    if (path) { post({ type: 'moveChat', chat: tab.id, path, mode: tab.mode }); return input.focus(); }
    newTree(blank ? null : tab, blank && !tab.pictures.length ? input.value : '');
  });
});
