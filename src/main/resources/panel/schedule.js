// ---------- Schedule ----------
const REPEATS = ['once', 'hourly', 'daily', 'weekdays', 'weekly'];
const CLOUD_TASKS = 'https://claude.ai/code/routines';
const localDate = time => { const d = new Date(time), two = n => String(n).padStart(2, '0'); return `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`; };
const capital = text => text[0].toUpperCase() + text.slice(1);
/** January 1, 2024 was a Monday. */
const weekdayName = day => capital(dateText(new Date(2024, 0, day), { weekday: 'long' }));

function repeatText(task) {
  if (task.repeat === 'once') return capital(moment(new Date(`${task.date}T${task.time}`)));
  if (task.repeat === 'weekly') return t('weeklyAt', weekdayName(task.weekday), task.time);
  return t(`${task.repeat}At`, task.repeat === 'hourly' ? task.time.split(':')[1] : task.time);
}
function taskNote(task) {
  if (!task.enabled) return `${repeatText(task)} · ${t('taskOff')}`;
  if (task.next && task.next < Date.now()) return `${repeatText(task)} · ${t(task.here ? 'now' : 'waitsForProject')}`;
  return task.repeat === 'once' ? repeatText(task) : `${repeatText(task)} · ${t('nextRun', moment(task.next))}`;
}
const OUTCOMES = { done: ['taskDone', 'check'], failed: ['taskFailed', 'warning'], skipped: ['taskSkipped', 'warning'], stopped: ['taskStopped', 'stop'] };
function taskRow(task) {
  const [key, mark] = OUTCOMES[task.outcome] || [];
  const last = task.running ? el('div', { className: 'last run' }, el('span', { className: 'state run' }), t('taskRunning'))
    : !key ? null : el(task.session ? 'button' : 'div', { className: `last ${task.outcome}`, title: task.session ? t('openChat') : '', onclick: () => { if (task.session) { post({ type: 'openSession', id: task.session }); showView('chat'); } } }, icon(mark), t(key, moment(task.last)));
  const run = iconButton('play', t('runNow'), () => post({ type: 'runTask', id: task.id }));
  run.disabled = task.running || !task.here;
  return el('div', { className: `row task ${task.enabled ? '' : 'off'}` },
    el('div', { className: 'about' }, el('button', { type: 'button', className: 'open', title: task.prompt, onclick: () => editTask(task) }, el('b', { textContent: task.title }),
      el('small', { className: 'wrap', textContent: [taskNote(task), task.worktree && `${t('worktree')} ${folderName(task.worktree)}`, !task.here && folderName(task.directory)].filter(Boolean).join(' · ') })), last),
    run, el('label', { className: 'switch' }, toggle(`on-${task.id}`, task.enabled, `${t('taskOn')}: ${task.title}`, on => enableTask(task, on))));
}
function enableTask(task, on) {
  if (!on || !taskProblem(task)) return post({ type: 'enableTask', id: task.id, on });
  editTask(task); // Its only time has passed, so it needs another one.
  state.editing.problem = taskProblem(task);
  drawTaskForm();
}
function drawSchedule() {
  if (state.editing) return drawTaskForm();
  const here = state.tasks.filter(task => task.here), others = state.tasks.filter(task => !task.here);
  const cloud = el('a', { href: '#', textContent: t('cloudTasks') });
  cloud.dataset.link = CLOUD_TASKS;
  redraw($('#schedule .list'),
    el('div', { className: 'plan' }, el('h2', {}, t('schedule'), el('small', { textContent: t('scheduleNote') }))),
    here.length ? group(t('thisProject'), here.map(taskRow)) : others.length ? null : empty(t('noTasks')),
    el('div', { className: 'buttons center' }, actionButton('newTask', () => editTask(null), 'primary')),
    others.length ? group(t('otherProjects'), others.map(taskRow)) : null,
    el('p', { className: 'footnote' }, `${t('scheduleRuns')} `, cloud, '.'));
}

function editTask(task) {
  const soon = new Date(Date.now() + 3600000);
  state.editing = task ? { ...task } : { prompt: '', repeat: 'daily', time: '09:00', date: localDate(soon), weekday: soon.getDay() || 7, model: '', mode: '', catchUp: true };
  if (!state.editing.date) state.editing.date = localDate(soon);
  drawSchedule();
  $('#schedule .list').scrollTop = 0;
  $('#task-prompt').focus();
}
function leaveTask() { state.editing = null; drawSchedule(); }
function taskProblem(task) {
  if (!task.prompt.trim()) return ['task-prompt', 'needPrompt'];
  if (!/^([01]?\d|2[0-3]):[0-5]\d$/.test(task.time)) return ['task-time', task.repeat === 'hourly' ? 'needMinute' : 'needTime'];
  if (task.repeat === 'once' && new Date(`${task.date}T${task.time.padStart(5, '0')}`) <= new Date()) return ['task-time', 'timePassed'];
  return null;
}
function saveTask() {
  const task = state.editing;
  const problem = taskProblem(task);
  task.problem = problem;
  if (problem) { drawTaskForm(); document.getElementById(problem[0]).focus(); return; }
  const { id, prompt, repeat, date, weekday, model, mode, catchUp, worktree } = task;
  post({ type: 'saveTask', task: { id: id || '', prompt, repeat, time: task.time.padStart(5, '0'), date, weekday, model, mode, catchUp, worktree: worktree || '' } });
  leaveTask();
}
const setting = (label, control, note, problem) => el('div', { className: 'setting' }, el('div', { className: 'about' }, el('span', { textContent: label }), note ? el('small', { textContent: note }) : null, problem ? el('small', { className: 'bad', role: 'alert', textContent: problem }) : null), control);
function modelItems() {
  return [{ value: 'default', label: t('default') }, ...Object.entries(state.settings.knownModels).map(([value, label]) => ({ value, label }))];
}
function drawTaskForm() {
  const task = state.editing, change = values => { Object.assign(task, values, { problem: null }); drawTaskForm(); };
  const problem = id => task.problem?.[0] === id ? t(task.problem[1]) : '';
  const prompt = el('textarea', { id: 'task-prompt', className: 'prompt', rows: 4, value: task.prompt, placeholder: t('taskPromptHint'), ariaLabel: t('taskPrompt'), oninput: () => { task.prompt = prompt.value; } });
  const hourly = task.repeat === 'hourly';
  const time = el('input', { type: 'text', id: 'task-time', className: 'short num', inputMode: 'numeric', maxLength: hourly ? 2 : 5, value: hourly ? task.time.split(':')[1] : task.time, ariaLabel: t(hourly ? 'taskMinute' : 'taskTime'),
    oninput: () => { task.time = hourly ? `00:${time.value.padStart(2, '0')}` : time.value.trim().replace('.', ':'); } });
  const dates = Array.from({ length: 31 }, (_, day) => { const at = new Date(); at.setDate(at.getDate() + day); return { value: localDate(at), label: capital(dayText(at)) }; });
  if (task.repeat === 'once' && !dates.some(item => item.value === task.date)) task.date = dates[0].value;
  // The worktrees of other projects are not known here.
  const known = task.id && !task.here ? [] : trees().filter(tree => !tree.here && tree.exists);
  const places = [{ value: '', label: t(task.id && !task.here ? 'projectFolder' : 'thisProject') }, ...known.map(tree => ({ value: tree.path, label: treeName(tree), note: branchName(tree) }))];
  if (task.worktree && !places.some(item => item.value === task.worktree)) places.push({ value: task.worktree, label: folderName(task.worktree), note: task.worktree });
  const model = task.model || state.settings.model || 'default', mode = task.mode || state.settings.permissionMode || 'default';
  const rows = [
    setting(t('taskWhen'), select('task-repeat', t('taskWhen'), REPEATS.map(value => ({ value, label: t(value) })), task.repeat, repeat => change({ repeat }))),
    task.repeat === 'once' ? setting(t('taskDate'), select('task-date', t('taskDate'), dates, task.date, date => change({ date }))) : null,
    task.repeat === 'weekly' ? setting(t('taskDay'), select('task-day', t('taskDay'), [1, 2, 3, 4, 5, 6, 7].map(day => ({ value: day, label: weekdayName(day) })), task.weekday, weekday => change({ weekday }))) : null,
    setting(t(hourly ? 'taskMinute' : 'taskTime'), time, '', problem('task-time')),
    setting(t('catchUp'), el('label', { className: 'switch' }, toggle('task-late', task.catchUp, t('catchUp'), catchUp => { task.catchUp = catchUp; }))),
  ].filter(Boolean);
  redraw($('#schedule .list'),
    el('div', { className: 'plan' }, el('h2', { textContent: t(task.id ? 'editTask' : 'newTask') })),
    el('div', { className: 'group' }, el('h3', { textContent: t('taskPrompt') }), prompt, problem('task-prompt') ? el('small', { className: 'bad', role: 'alert', textContent: problem('task-prompt') }) : null),
    group('', rows),
    group('', [places.length > 1 ? setting(t('place'), select('task-place', t('place'), places, task.worktree || '', worktree => change({ worktree }))) : null,
      setting(t('model'), select('task-model', t('model'), modelItems(), model, value => change({ model: value }))),
      setting(t('mode'), select('task-mode', t('mode'), modeItems(), mode, value => change({ mode: value })), t('taskModeNote'))].filter(Boolean)),
    task.deleting ? card(confirmRow(t('deleteThisTask'), task.title, actionButton('cancel', () => change({ deleting: false })), actionButton('delete', () => { post({ type: 'deleteTask', id: task.id }); leaveTask(); }, 'danger')))
      : el('div', { className: 'buttons' }, actionButton('save', saveTask, 'primary'), actionButton('cancel', leaveTask), task.id ? actionButton('deleteTask', () => change({ deleting: true }), 'quiet-danger') : null));
}
$('#schedule').addEventListener('keydown', event => {
  if (!state.editing) return;
  if (event.key === 'Escape') leaveTask();
  else if (event.key === 'Enter' && (event.target.id === 'task-time' || event.ctrlKey)) { event.preventDefault(); saveTask(); }
});
