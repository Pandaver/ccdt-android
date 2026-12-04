# ccdt-android

把 [CC Desk Tunnel](https://github.com/sun168567/cc-desk-tunnel) 的网页做成安卓应用，配一个推送插件。用上之后：

- 手机桌面上有一个 CC Desk 应用，打开就是你的会话，没有浏览器地址栏，登录一次后不再掉线。
- Claude 等你审批、问你问题、做完或失败时，手机弹出通知，应用没开着、被划掉了也照样收到。
- 点通知直接打开 CC Desk，停在那个会话上，马上就能批准或回复。

## 先决条件

- 服务端是 CC Desk Tunnel 0.3.22 或更新的版本（插件从这一版起才有）。
- 已经开启浏览器访问：桌面客户端“设置 → 浏览器访问”里打开，手机浏览器能用 https 地址打开并登录。应用装的就是这个网页，没开就用不了。

## 1. 打包应用

1. Fork 这个仓库。
2. Settings → Secrets and variables → Actions，新建 `SITE_URL`，填上面浏览器访问的地址，如 `https://example.com/`。
3. Actions → Build APK → Run workflow，跑完在 Artifacts 里下载 apk，装到手机上，登录一次。

应用只是个壳，网页内容每次打开都是最新的，平时不用重新打包。包名、应用名在运行时可以改，默认 `io.github.pandaver.ccdt`、`CC Desk`。

## 2. 准备 WxPusher

1. 手机装 [WxPusher](https://wxpusher.zjiecode.com/) App，打开它的通知权限，并在 App 设置里打开“点击通知直接打开”。
2. 登录 [WxPusher 后台](https://wxpusher.zjiecode.com/admin/main)，右上角“当前应用” → 创建新的应用：

   ![创建新的应用](docs/create-app.png)

3. 应用名字会出现在通知里，比如填 CC Desk，填完点创建：

   ![填写应用信息](docs/app-form.png)

4. 应用管理 → 关注订阅，用 WxPusher App 扫“通用二维码”订阅：

   ![扫码订阅](docs/subscribe.png)

5. 应用管理 → appToken 复制 appToken；用户管理里找到你自己的 UID。

## 3. 安装插件

把 `plugin/pandaver.ccdesk-push` 文件夹放到服务端数据目录的 `plugins/` 下（Docker 部署是 `/data/state/plugins/`），或者把这个仓库地址发给会话里的 AI 让它装。

然后在客户端“设置 → 插件 → CC Desk 推送”里启用，填 appToken 和 UID，在“试跑”里点 RunEnded，手机收到通知就好了。

自己搭了 XPush 推送服务的，也可以不用 WxPusher：填 XPush 的服务地址、Token 和打包时的应用包名，通知就以 CC Desk 应用自己的名义弹出，同一会话的新通知替换旧的。两边都填时两边都推。

## 其他

- 推送哪些事、标题和正文都在插件设置里改。可用 `{event}` `{session}` `{project}` `{device}` `{duration}` `{tool}` `{error}` `{time}` `{context}` `{quota5h}` `{quotaWeek}`，正文里 `\n` 换行。
- 点通知打开的是 `ccdesk://open?session=<会话 id>`。打包时改了 scheme，插件里的“应用的 scheme”也要改成一样。
- 服务凭据加密存在手机上，在应用里退出登录就删掉；开了两步验证时不会自动登录。

## 许可证

[Apache-2.0](LICENSE)
