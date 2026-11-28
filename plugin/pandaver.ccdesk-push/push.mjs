import { readFileSync } from 'node:fs';
import { config } from './config.mjs';
import { defaultBody, defaultTitle, render, valuesOf } from './message.mjs';

// One event to WxPusher, whose App takes it through the phone maker's own push channel; a tap on the notification
// opens the CC Desk app at the event's session.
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
const message = {
  summary: title.slice(0, 100),
  content: body || title,
  contentType: 1,
  url: `${scheme}://open${event.session_id ? `?session=${encodeURIComponent(event.session_id)}` : ''}`,
};

// An app of one's own names itself in the notification; without one, WxPusher's simple push names its own.
let url, request;
if (config.app_token) {
  if (!/^AT_\w+$/.test(config.app_token)) fail('appToken 应以 AT_ 开头');
  const uids = (config.uid ?? '').split(/[,，\s]+/).filter(Boolean);
  if (!uids.length || uids.some((uid) => !/^UID_\w+$/.test(uid))) fail('UID 应以 UID_ 开头，几个用逗号隔开');
  url = 'https://wxpusher.zjiecode.com/api/send/message';
  request = { ...message, appToken: config.app_token, uids };
} else if (config.spt) {
  if (!/^SPT_\w+$/.test(config.spt)) fail('SPT 应以 SPT_ 开头');
  url = 'https://wxpusher.zjiecode.com/api/send/message/simple-push';
  request = { ...message, spt: config.spt };
} else fail('没有填 appToken 和 UID，也没有填 SPT');

let reply;
try {
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(request),
    signal: AbortSignal.timeout(10_000),
  });
  reply = await response.json().catch(() => undefined);
  if (!response.ok && !reply) fail(`WxPusher 失败：HTTP ${response.status}`);
} catch (error) {
  fail(`WxPusher 失败：${error.cause?.code ?? error.cause?.message ?? error.message}`);
}
// WxPusher answers a refused message with HTTP 200 and a code of its own; what it says is kept short, as the rest may
// repeat what the request was sent with.
if (reply?.code !== 1000) fail(`WxPusher 失败：${String(reply?.msg ?? reply?.code ?? '没有接受这条消息').slice(0, 200)}`);
console.error('已推送');
