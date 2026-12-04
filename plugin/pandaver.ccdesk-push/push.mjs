import { readFileSync } from 'node:fs';
import { config } from './config.mjs';
import { defaultBody, defaultTitle, render, valuesOf } from './message.mjs';

// One event to the phone, through WxPusher, whose App takes it through the phone maker's own push channel, or XPush, a
// service of one's own that shows it as the CC Desk app's own notification; a tap opens the app at the event's session.
const event = JSON.parse(readFileSync(0, 'utf8'));
// The switch each event goes by, and how it is called.
const kind = {
  ApprovalRequested: ['push_approval', '等待审批'],
  QuestionAsked: ['push_question', '有问题要问你'],
  TerminalWaiting: ['push_terminal', '终端等待确认'],
  BackgroundOnly: ['push_background', '本轮已回答，后台任务仍在运行'],
  DeviceOnline: ['push_online', '电脑上线'],
  DeviceOffline: ['push_offline', '电脑下线'],
  completed: ['push_done', '任务完成'],
  failed: ['push_failed', '任务失败'],
  cancelled: ['push_cancelled', '任务已停止'],
}[event.status ?? event.hook_event_name];
if (!kind) process.exit(0);
const [key, heading] = kind;
// Said in the log, so that a trial that sends nothing says why.
if (!config[key]) {
  console.error(`设置里没有打开“${heading}”的推送`);
  process.exit(0);
}

const fail = (message) => {
  console.error(message);
  process.exit(1);
};
const values = valuesOf(event, heading, config);
// Typed on one line, a template writes a line break as a backslash and n.
const template = (text) => text?.replaceAll('\\n', '\n');
const title = render(template(config.title) || defaultTitle, values).split('\n')[0] || heading;
const body = render(template(config.body) || defaultBody, values);
const scheme = (config.scheme || 'ccdesk').trim();
if (!/^[a-z][a-z0-9+.-]*$/.test(scheme)) fail(`应用的 scheme 不对：${scheme}`);
const link = `${scheme}://open${event.session_id ? `?session=${encodeURIComponent(event.session_id)}` : ''}`;

async function post(name, url, request, headers = {}) {
  let response, reply;
  try {
    response = await fetch(url, {
      method: 'POST',
      headers: { 'content-type': 'application/json', ...headers },
      body: JSON.stringify(request),
      signal: AbortSignal.timeout(10_000),
    });
    reply = await response.json().catch(() => undefined);
  } catch (error) {
    throw new Error(`${name} 失败：${error.cause?.code ?? error.cause?.message ?? error.message}`);
  }
  // WxPusher answers a refused message with HTTP 200 and a code of its own; what a service says is kept short, as the
  // rest may repeat what the request was sent with.
  if (response.ok && (name !== 'WxPusher' || reply?.code === 1000)) return;
  const said = String(reply?.msg ?? reply?.error ?? reply?.code ?? '').slice(0, 200);
  throw new Error(`${name} 失败：${[response.ok ? '' : `HTTP ${response.status}`, said].filter(Boolean).join(' ') || '没有接受这条消息'}`);
}

// An app of one's own names itself in the notification; without one, WxPusher's simple push names its own.
function wxpusher() {
  const message = { summary: title.slice(0, 100), content: body || title, contentType: 1, url: link };
  if (config.app_token) {
    if (!/^AT_\w+$/.test(config.app_token)) throw new Error('appToken 应以 AT_ 开头');
    const uids = (config.uid ?? '').split(/[,，\s]+/).filter(Boolean);
    if (!uids.length || uids.some((uid) => !/^UID_\w+$/.test(uid))) throw new Error('UID 应以 UID_ 开头，几个用逗号隔开');
    return post('WxPusher', 'https://wxpusher.zjiecode.com/api/send/message', { ...message, appToken: config.app_token, uids });
  }
  if (!/^SPT_\w+$/.test(config.spt)) throw new Error('SPT 应以 SPT_ 开头');
  return post('WxPusher', 'https://wxpusher.zjiecode.com/api/send/message/simple-push', { ...message, spt: config.spt });
}

// A session's notification replaces the one before it, so that a session that asked and then finished shows only that
// it finished.
function xpush() {
  if (!/^https?:\/\/\S+$/.test(config.xpush_url)) throw new Error('XPush 服务地址应以 http:// 或 https:// 开头');
  if (!config.xpush_token) throw new Error('没有填 XPush 的 Token');
  const to = (config.xpush_to ?? '').trim();
  if (!/^[A-Za-z]\w*(\.[A-Za-z]\w*)+$/.test(to)) throw new Error('XPush 的应用包名应形如 com.example.app');
  return post(
    'XPush',
    `${config.xpush_url.replace(/\/+$/, '').replace(/\/api\/send$/, '')}/api/send`,
    {
      to,
      title: title.slice(0, 256),
      ...(body ? { body: body.slice(0, 4096) } : {}),
      link,
      ...(event.session_id ? { collapse_id: event.session_id.slice(0, 64) } : {}),
      channel: 'CC Desk',
    },
    { authorization: `Bearer ${config.xpush_token}` },
  );
}

const channels = [
  ...(config.app_token || config.spt ? [['WxPusher', wxpusher]] : []),
  ...(config.xpush_url ? [['XPush', xpush]] : []),
];
if (!channels.length) fail('没有填 WxPusher 的 appToken 和 UID 或 SPT，也没有填 XPush 的服务地址');
const results = await Promise.allSettled(
  channels.map(async ([name, send]) => {
    try {
      await send();
      console.error(`${name} 已推送`);
    } catch (error) {
      console.error(error.message.startsWith(name) ? error.message : `${name} 失败：${error.message}`);
      throw error;
    }
  }),
);
if (results.some(({ status }) => status === 'rejected')) process.exitCode = 1;
