// ---------- Usage ----------
/** Read by UsageLimit.kt from what the server lists: a limit the account does not have (for example for Fable) is not shown. */
const limits = () => (state.limits || []).map(l => ({
  ...l, name: l.model || t(l.weekly ? 'week' : 'session'), scope: t(l.weekly ? (l.model ? 'scopeModelLong' : 'scopeWeek') : 'scopeSessionLong'),
  level: l.percent >= state.settings.criticalPercent ? 'critical' : l.percent >= state.settings.warningPercent ? 'warning' : '',
}));
const noLimits = () => t(state.signedIn ? 'noLimits' : 'signIn');
function bar(percent, name) {
  const node = el('div', { className: 'bar', ariaLabel: name, ariaValueMin: '0', ariaValueMax: '100', ariaValueNow: String(percent) }, el('i'));
  node.role = 'meter';
  node.style.setProperty('--percent', `${Math.min(100, percent)}%`);
  return node;
}
const value = percent => el('span', { className: 'value num' }, String(percent), el('small', { textContent: '%' }));

/** The meters of the computer in the dock and in the Usage tab. They stay in place and only get new numbers. */
const loadMeters = [el('span', { className: 'load' }), el('div', { className: 'load' })];
/** What the user picked for the dock. The Usage tab shows everything. */
const pickedLoad = () => state.load.filter(part => part.picked);
function showLoad(parts) {
  const names = list => list.map(part => `${part.name} ${part.picked}`).join(), same = names(parts) === names(state.load);
  state.load = parts;
  const shown = [pickedLoad(), parts];
  if (!same) {
    loadMeters.forEach((meters, place) => meters.replaceChildren(...shown[place].map(({ name }) => el('span', { className: 'meter' }, el('span', { className: 'name', textContent: name }), value(0), bar(0, name), el('small')))));
    drawDock(); drawUsage();
  }
  loadMeters.forEach((meters, place) => shown[place].forEach(({ name, percent, detail, level }, index) => {
    const meter = meters.children[index], line = meter.querySelector('.bar');
    meter.className = `meter ${level}`; meter.title = `${name}: ${percent}% · ${detail}`;
    meter.querySelector('.value').firstChild.data = percent; meter.lastChild.textContent = detail;
    line.style.setProperty('--percent', `${percent}%`); line.ariaValueNow = String(percent);
  }));
}

function drawDock() {
  const dock = $('#dock'), { showSession, showWeek, showModels, inPanel } = state.settings, all = limits();
  const shown = all.filter(l => l.model ? showModels : l.weekly ? showWeek : showSession);
  // The Usage tab shows the same limits in full.
  const none = all.length > 0 && !shown.length, load = pickedLoad(), computer = load.length > 0;
  dock.hidden = !inPanel || !$('#usage').hidden || (none && !computer);
  const fill = (label, ...meters) => {
    dock.replaceChildren(...(meters.length ? [el('span', { className: 'limits' }, ...meters)] : []), ...(computer ? [loadMeters[0]] : []));
    dock.ariaLabel = [label, ...load.map(part => `${part.name}: ${part.percent}%`)].join('. ');
  };
  if (none) return fill(t('usage'));
  if (!shown.length) {
    const text = state.limits ? noLimits() : state.limitsFailed ? t('usageRetry') : '';
    return fill(text || t('usageLoading'), ...(text ? [el('span', { className: 'note', textContent: text })] : [0, 1, 2].map(() => el('span', { className: 'loading' }))));
  }
  fill(`${t('usage')}. ` + shown.map(l => `${l.name}: ${l.percent}%${l.resets ? `, ${t('resets', t('in', left(l.resets)))}` : ''}`).join('. '), ...shown.map(l => el('span', { className: `meter ${l.level}` },
    el('span', { className: 'name' }, l.name, l.level ? icon('warning') : null), value(l.percent), bar(l.percent, l.name),
    l.resets ? el('span', { className: 'left num', title: t('resets', moment(l.resets)) }, icon('refresh'), left(l.resets)) : null)));
  requestAnimationFrame(() => dock.classList.add('still')); // The bars fill up only the first time.
}
function limitCard(l) {
  const notice = l.percent >= 100 ? t('limitUsedUp') : l.runsOut ? t('limitRunsOut', moment(l.runsOut)) : l.level ? t('limitAlmostUsed') : '';
  return el('div', { className: `limit meter ${l.level}` },
    el('div', { className: 'head' }, el('div', {}, el('b', { textContent: l.name }), el('small', { textContent: l.scope })), value(l.percent)),
    bar(l.percent, l.name),
    el('div', { className: 'foot' }, ...(l.resets ? [el('small', { textContent: t('resets', moment(l.resets)) }), el('small', { className: 'num', textContent: t('in', left(l.resets)) })] : [])),
    notice ? el('div', { className: 'notice' }, l.level ? icon('warning') : null, el('span', { textContent: notice })) : null);
}
const TIPS = { long_context: 'tipContext', subagent_heavy: 'tipAgents', cron: 'tipLong', high_parallel: 'tipParallel' };
/** Claude writes the other tips in English, with the name of what to change. */
const tipText = ({ key, title }) => TIPS[key] ? t(TIPS[key]) : language !== 'ru' ? title : title.replace(/^Trim /, 'Сократите ').replace(/^Make (\S+) use less$/, 'Сделайте $1 экономнее');
const share = (name, percent, note) => el('div', { className: 'share' }, el('div', {}, el('span', { textContent: name }), el('span', { className: 'num', textContent: `${percent}%` })), note ? el('small', { textContent: note }) : null);
function drawUsage() {
  const list = $('#usage .list'), { usage } = state;
  if (!state.limits) {
    list.replaceChildren(empty(t(state.limitsFailed ? 'usageFailed' : 'loading')));
    if (state.limitsFailed) list.append(el('div', { className: 'buttons center' }, actionButton('tryAgain', () => post({ type: 'refreshUsage' }), 'primary')));
    return;
  }
  const shown = limits(), used = usage?.behaviors?.[state.period] || {}, { plan } = state, models = state.active?.models || [];
  const cost = usage?.session?.total_cost_usd, fact = (number, key) => el('div', {}, el('b', { className: 'num', textContent: number ?? '—' }), el('small', { textContent: t(key) }));
  const model = ({ name, pct }) => { const row = share(models.find(m => m.value !== 'default' && m.resolvedModel === name)?.displayName || name, pct); row.append(bar(pct, name)); return row; };
  const kinds = [['skills', 'kindSkill'], ['agents', 'kindAgent'], ['plugins', 'kindPlugin'], ['mcp_servers', 'kindMcp']];
  const parts = kinds.flatMap(([key, kind]) => (used[key] || []).map(item => ({ ...item, kind }))).sort((a, b) => b.pct - a.pct).slice(0, 8);
  const tips = (used.recommendations || []).map(tip => share(tipText(tip), tip.pct));
  const refresh = iconButton('refresh', t('refresh'), () => { refresh.classList.add('turning'); post({ type: 'refreshUsage' }); });
  refresh.id = 'refresh';
  redraw(list,
    el('div', { className: 'plan' }, el('h2', {}, plan ? `Claude ${plan[0].toUpperCase()}${plan.slice(1)}` : t('usage'), el('small', { textContent: t(state.limitsFailed ? 'notUpdated' : 'updatedAt', clock(state.limitsAt)) })), refresh),
    shown.length ? group('', shown.map(limitCard)) : empty(noLimits()),
    state.load.length ? group(t('computer'), [loadMeters[1]]) : null,
    group(t('usedFor'), [el('div', { className: 'facts' }, fact(used.request_count, 'requests'), fact(used.session_count, 'sessionsCount'), fact(cost == null ? null : `$${cost.toFixed(2)}`, 'thisChat')), ...(used.models || []).map(model)],
      segmented([['day', t('day'), 'period-day'], ['week', t('week'), 'period-week']], state.period, period => { state.period = period; drawUsage(); })),
    ...(tips.length ? [group(t('howToSave'), tips)] : []), ...(parts.length ? [group(t('skillsAndTools'), parts.map(item => share(item.name, item.pct, t(item.kind))))] : []),
    el('p', { className: 'footnote', textContent: t('percentNote') }));
  if (!$('#usage').hidden) requestAnimationFrame(() => list.classList.add('still'));
}
$('#dock').addEventListener('click', () => showView('usage'));
setInterval(drawDock, 15000); // The time left. New numbers come from the plugin.
