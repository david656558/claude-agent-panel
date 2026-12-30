// ---------- Settings ----------
const REFRESH_MINUTES = [1, 2, 5, 10, 15, 30, 60];
let settingProblem = '';
function drawSettings() {
  const values = state.settings;
  if (!values.author) return; // Not received yet.
  const set = (name, value) => { settingProblem = ''; values[name] = value; post({ type: 'set', name, value }); drawSettings(); };
  const flag = (name, key, note) => setting(t(key), el('label', { className: 'switch' }, toggle(`set-${name}`, values[name], t(key), on => set(name, on))), note);
  const choice = (name, key, options, note) => setting(t(key), select(`set-${name}`, t(key), options, values[name], value => set(name, value)), note);
  const percent = (name, key) => {
    const field = el('input', { type: 'text', id: `set-${name}`, className: 'short num', inputMode: 'numeric', maxLength: 3, value: values[name], ariaLabel: t(key) });
    field.addEventListener('change', () => {
      const number = parseInt(field.value, 10), next = { ...values, [name]: number };
      if (!(number >= 1 && number <= 100)) return drawSettings();
      if (next.warningPercent >= next.criticalPercent) { settingProblem = name; return drawSettings(); }
      set(name, number);
    });
    return setting(t(key), el('span', { className: 'unit' }, field, '%'), '', settingProblem === name ? t('redAfterYellow') : '');
  };
  const command = el('input', { type: 'text', id: 'set-terminalCommand', className: 'wide', value: values.terminalCommand, ariaLabel: t('terminalCommand'), spellcheck: false });
  command.addEventListener('change', () => set('terminalCommand', command.value.trim() || 'claude'));
  const look = setting(t('look'), segmented([[false, t('rings'), 'look-rings'], [true, t('lines'), 'look-lines']], values.lines, on => set('lines', on)));
  const side = setting(t('terminalButton'), segmented([[false, t('onLeft'), 'terminal-left'], [true, t('onRight'), 'terminal-right']], values.terminalButtonRight, right => set('terminalButtonRight', right)), t('terminalButtonNote'));
  redraw($('#settings .list'),
    group(t('general'), [choice('language', 'language', [{ value: 'ide', label: t('languageIde') }, { value: 'en', label: 'English' }, { value: 'ru', label: 'Русский' }])]),
    group(t('newChats'), [choice('model', 'model', modelItems()), choice('permissionMode', 'mode', modeItems()), flag('remoteControl', 'remoteAlways')]),
    group(t('usage'), [choice('refreshMinutes', 'refreshEvery', REFRESH_MINUTES.map(value => ({ value, label: value < 60 ? t('minutes', value) : t('oneHour') })), t('refreshNote')), percent('warningPercent', 'yellowFrom'), percent('criticalPercent', 'redFrom')]),
    group(t('whichLimits'), [flag('showSession', 'showSession'), flag('showWeek', 'showWeek'), flag('showModels', 'showModels')]),
    el('p', { className: 'footnote', textContent: t('showNote') }),
    group(t('computer'), [flag('showLoad', 'showLoad', t('showLoadNote')), ...(values.showLoad ? [flag('showCpu', 'showCpu'), flag('showGpu', 'showGpu', t('gpuNote')), flag('showMemory', 'showMemory')] : [])]),
    values.showLoad ? el('p', { className: 'footnote', textContent: t('computerNote') }) : null,
    group(t('where'), [flag('inPanel', 'underChat'), flag('inStatusBar', 'inStatusBar'), ...(values.inStatusBar ? [flag('statusBarIcon', 'pluginIcon'), flag('statusBarCaptions', 'captions'), look] : [])]),
    group(t('terminal'), [side, el('div', { className: 'setting column' }, el('div', { className: 'about' }, el('span', { textContent: t('terminalCommand') }), el('small', { textContent: t('terminalNote') })), command)]),
    el('footer', {}, el('div', {}, el('a', { href: '#', textContent: t('writeReview'), onclick: event => { event.preventDefault(); post({ type: 'openLink', url: values.reviews }); } })), el('div', { textContent: `Claude Agent Panel ${values.version || ''}` }), el('div', { textContent: t('author', values.author) }), el('div', { textContent: values.mail })));
}
