// What a push says: the variables an event fills in, and the templates they go into.
export const variables = {
  event: '事件', session: '会话标题', device: '设备', project: '项目文件夹', model: '模型', tool: '等待审批的工具',
  duration: '这一轮的用时', time: '时间', error: '失败原因', context: '上下文已用',
  quota5h: '5 小时额度已用', quota5hReset: '它的重置时间', quotaWeek: '每周额度已用', quotaWeekReset: '它的重置时间',
  quotaModel: '按模型计的每周额度已用', quotaModelName: '它的模型', quotaModelReset: '它的重置时间',
};
export const defaultTitle = '{event}：{session}';
export const defaultBody = ['{project} · {device}', '用时：{duration}', '工具：{tool}', '错误：{error}'].join('\n');
// Fills in the {name}s there are; other text in braces is left as it is.
export const fill = (template, values, encode = (value) => value) =>
  template.replace(/\{(\w+)\}/g, (whole, name) => (name in variables ? encode(values[name] ?? '') : whole));
// A line whose variables all have no value is left out.
export const render = (template, values, encode) =>
  template
    .split('\n')
    .filter((line) => {
      const used = [...line.matchAll(/\{(\w+)\}/g)].filter(([, name]) => name in variables);
      return !used.length || used.some(([, name]) => values[name]);
    })
    .map((line) => fill(line, values, encode))
    .join('\n')
    .trim();

// Month, day and time where the user is.
export function when(at, timeZone) {
  const part = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', { timeZone, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
      .formatToParts(new Date(at))
      .map(({ type, value }) => [type, value]),
  );
  return `${part.month}-${part.day} ${part.hour}:${part.minute}`;
}
function lasted(ms) {
  const seconds = Math.round(ms / 1000);
  const minutes = Math.floor(seconds / 60);
  if (minutes < 1) return `${seconds} 秒`;
  if (minutes < 60) return `${minutes} 分 ${seconds % 60} 秒`;
  return `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分`;
}
// claude-opus-5-5 is Opus 5.5; a name of another form is shown as it is.
function modelName(model) {
  const parts = /^claude-([a-z]+)-(\d+)-(\d+)/.exec(model);
  return parts ? `${parts[1][0].toUpperCase()}${parts[1].slice(1)} ${parts[2]}.${parts[3]}` : model;
}
// The weekly windows a plan keeps for one model, and the model each is for.
function modelWindow(name) {
  if (name.startsWith('seven_day:')) return name.slice(10);
  return { seven_day_opus: 'Opus', seven_day_sonnet: 'Sonnet', seven_day_overage_included: '按模型' }[name];
}
// The zone set, or UTC where it is no zone: it is typed in, not picked.
function zoneOf(zone) {
  try {
    new Intl.DateTimeFormat('en', { timeZone: zone || 'UTC' });
    return zone || 'UTC';
  } catch {
    console.error(`时区 ${zone} 不认识，按 UTC 显示`);
    return 'UTC';
  }
}
export function valuesOf(event, heading, config) {
  const zone = zoneOf(config.time_zone);
  const read = (event.quota ?? []).filter((window) => window.utilization !== null);
  const used = (window) => window && `${Math.round(window.utilization)}%`;
  const reset = (window) => (window?.resets_at ? when(window.resets_at, zone) : undefined);
  const named = (name) => read.find((window) => window.name === name);
  const family = event.model && /^claude-([a-z]+)/.exec(event.model)?.[1];
  const perModel = read.filter((window) => modelWindow(window.name)).sort((a, b) => b.utilization - a.utilization);
  const own = perModel.find((window) => modelWindow(window.name).toLowerCase() === family) ?? perModel[0];
  return {
    event: heading,
    session: event.session_title ?? event.device?.name,
    device: event.device?.name,
    project: event.project_path?.split(/[\\/]/).filter(Boolean).at(-1),
    model: event.model && modelName(event.model),
    tool: event.tool_name,
    duration: event.duration_ms === undefined ? undefined : lasted(event.duration_ms),
    time: when(event.timestamp, zone),
    error: event.error?.message,
    context: event.context && `${Math.round((event.context.used_tokens / event.context.window_tokens) * 100)}%`,
    quota5h: used(named('five_hour')),
    quota5hReset: reset(named('five_hour')),
    quotaWeek: used(named('seven_day')),
    quotaWeekReset: reset(named('seven_day')),
    quotaModel: used(own),
    quotaModelName: own && modelWindow(own.name),
    quotaModelReset: reset(own),
  };
}
