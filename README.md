# dsh-handheld

**把 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（`dsh`）装进口袋的 Android 客户端。**

> **2026-12-28 方案切换**：默认界面切回 **WebView 壳**（沿用 2026-12-18 移除前最后一版 WebView 连接屏/壳，叠加当前 Rust 核心与连接状态机）；原生 Compose 界面保留为连接屏品牌行「原生（实验）」入口。下文标注「仅原生 / WebView 已移除」的段落是 2026-12-18～12-28 的历史记录，以本说明为准。

默认使用 **WebView 壳 + Rust 核心库（SSH 隧道 / dsh 协议 / token / 连接状态机）**；原生 Compose 界面保留为实验入口。
**服务端零改动**：不用装服务端插件，也不需要 `--host 0.0.0.0`。

```
UI：WebView 默认界面（连接屏/多主机/网页壳；原生 Compose 实验入口）
   └─ Kotlin 编排（连接屏 / 主机 / 通知 / 生命周期）
        └─ UniFFI ─▶ Rust 核心 rust/dsh-core
             ├─ SSH 隧道（russh）与一次性 exec
             └─ dsh Remote API（token 换 Cookie、unary RPC、共享 remote.mux WebSocket）
                  ─▶ 电脑上的 dsh web     ← 服务端视角：请求来自本机回环
```

---

## 为什么是 SSH 隧道

DSH 把**配置平面**（设置页、凭据管理、模型探测、目录选择…）限制为**仅本机回环可访问**，判据是
`isTrustedApiRequest`（Host 必须是回环或在 `trustedHosts` 里，且 Origin 与 Host 同源）。从局域网 IP
访问这些接口只会被拒——这是官方的安全边界，本项目不绕过它。

SSH 本地端口转发让服务端**仍然认为请求来自本机**，因此是既能远程使用、又不破坏官方安全模型的
完整方案，还顺带多一层 SSH 认证。这一切 App 内置了：填一次账号密码，隧道由 App 自己维持。

| | 局域网直连 | **内置 SSH 隧道** |
|---|---|---|
| 对话 / 会话 / 工作区 | ✅ | ✅ |
| 设置页 / 凭据 / 模型探测 | ❌ | ✅ |
| 额外服务端插件 | 需要 | **不需要** |
| 认证 | dsh token | **SSH + dsh token（双重）** |

---

## 功能

### 连接与主机（重新设计版连接屏，2026-12-19）

- **原生 Compose 连接页** — 旧版黑白色 View 连接屏、Spinner 主机列表、HostSwitcher 底部弹层/进度浮层与 UiKit 已全部移除；新页与其余原生界面共用 `DshMobileTheme`（跟随系统浅/深色）：顶部品牌行 + 诊断/连接设置按钮；Hero 状态卡（状态胶囊、标题、当前/目标电脑、连接中进度条、重试倒计时/次数、失败原因/修改入口）；当前电脑卡（打开「我的电脑」弹层）；连接信息卡（折叠摘要 / 展开表单 / 添加电脑 / 保存 / 删除）；贴底动作区（主动作 + 次动作 + 5 秒一次性提示）。
- **主机管理** — 「我的电脑」弹层列出保存的电脑（当前标记、TCP 延迟探针、上次结果、名称/地址），点选即切换：会断开当前隧道/停止旧重试，但**不再自动拨号**（回到连接页点「连接电脑」）；「添加电脑」打开空白表单。表单字段：电脑名称（可选）、电脑地址、登录账号、登录方式（密码/私钥分段）、密码或私钥文件+可选口令、高级设置（SSH 端口 22 / 工作台端口 3080）；私钥可从系统文件选择器导入（仍由 Rust 核心直接解析 OpenSSH / PEM，带口令可用）。保存/删除均带确认；连接信息变化时自动断开旧隧道并停止旧配置的自动重试。**同一台电脑按 `user@host:port` 只保留一条**：读取旧主机列表时自动去重并落盘（优先保留当前主机、补全空白名称），新保存/导入重复端点会更新已有条目而不是多出副本。
- **单一状态机** — `ConnectModels.kt` 定义 `ConnectPhase`（Idle / Connecting / Retrying / Failed / Reconnecting / Connected）、表单校验/与 SshConfig 互转/合并凭据、主次动作表、重试文案；`ConnectController.kt` 持有唯一 `ConnectUiState` 与全部连接意图（协程 + attempt 代数作废迟到结果），UI 是无状态 Compose 页面 + `ConnectActions`；`MainActivity` 只负责沉浸式窗口、生命周期、文件/权限入口、剪贴板与诊断文本收集。旧 MainActivity/HostSwitcher 的连接逻辑（约 2900 行 View 代码）已删除/替换。
- **连接流程** — 手动「连接电脑」强制重建（先 closeTunnel 作废旧拨号/自动重试）；连接中显示进度条 + 说明，主按钮变「取消连接」（作废 attempt 并关闭隧道/重试）；失败后主按钮变「重新连接」，自动重试期间显示「第 N 次重试，X 秒后自动重试 / 正在拨号…」，次动作「停止自动重试」进入 Failed 并保留失败原因；自动重试成功统一取 token 并打开工作台。重试期间展开表单、开始输入或添加电脑会停止旧配置的自动重试，避免被旧主机抢走界面。已连接时展开表单主按钮变为「保存并连接」，只改名称可先「保存」；连接丢失显示「连接已断开 / 正在自动恢复」（Rust supervisor 恢复后回到已连接并可打开工作台）。
- **自动连接偏好（语义更新）** — 改为显式开关（连接设置 →「启动时自动连接」，缺省 true）：打开 App 时隧道活着直接进原生页；否则开关打开且有可用主机 → 自动拨号；关闭/配置不全（主机/账号/认证/私钥文件缺失）→ 停留连接屏。取消连接/断开连接/删除主机不再偷偷清掉该开关；旧版 `prefs["url"]` 启动时迁移成开关 true 并清理。
- **token 全自动** — App 从服务端自动提取并验证启动 token，服务重启后无需手动更新；token 缺失/失效时仍打开原生界面，由原生页在 401/重连时自动刷新换票（不再有网页令牌页）。
- **连接设置 / 诊断 / 通知** — 右上角滑杆打开「连接设置」弹层：启动时自动连接开关、任务完成时提醒我开关（Android 13+ 未授权时弹系统通知权限，拒绝则回退为关并提示）、重置已信任的电脑身份（二次确认，删除 `known_hosts`）、版本号。右上角仪表打开全屏「诊断」：异步收集上次退出原因/当前状态/内存日志/磁盘日志尾部，可全选、一键复制。
- **任务完成提醒** — dsh 生成结束时 App 本地发通知（默认关闭，连接设置里开启）。
- **仅原生模式** — WebView 降级壳、网页按钮、网页开关、网页横幅、cookie/401 令牌页、页面缩放、麦克风权限、WebView 下载/文件选择/拍照 capture 全部移除；设置与模型管理、文件/交付物与下载分享、会话归档/搜索、终端面板、Jobs/自动化任务已完成手机 web 对齐（落地记录与已知缺口见 `docs/native-mobile-web-parity-plan.md`）。语音输入、插件市场、Agent Team、Goal 已明确砍掉。

### 原生界面（Compose，唯一界面）

连接成功（手动、冷启动自动恢复或自动重试成功）后**固定直接进入原生界面**；不再有 WebView 降级模式、网页按钮或实验开关。从原生页返回连接屏时，主按钮显示「打开工作台」；隧道活着时点它直接进入。

原生页视觉与交互按**手机端 dsh web** 重做（浅色为主，深色/跟随系统自适应；token 取自 MIT 许可的 `@deepseek-ai/dsh-client-ui-theme`）：浅色背景 `#FFFFFF`、侧栏 `#F9FAFB`、用户气泡 `#EDF3FE`、强调蓝 `#4176E6`、主按钮 `#0F1115`；主区为 Hero/聊天页，左侧抽屉（工作区树、会话行/状态点、搜索、视图筛选、会话菜单、归档/撤销），右侧全屏面板（开始指南/文件/终端），设置与自动化任务为全屏覆盖页；用户消息为右侧圆角气泡（附件行在气泡上方）；会话页含 Turn 完成头、上下文注入/折叠思考（展开为 13/20 紧凑 Markdown；Host 启用 Web 实验 `cot-translation` bundle 时按所选翻译服务/目标语言机器翻译，工具栏支持查看原文/查看译文、翻译中指示、失败提示与重试）、工具调用行（按 web 对齐：24dp 行高、16dp 图标盒、活动/工具标题、`~`/工作区相对路径点状下划线、嵌套竖线与 4dp 行距、`×N` 计数、失败/停止点分隔、运行中 shimmer、展开 chevron-up；run_code 程序头 + 源代码行 + 子调用；源代码以代码块展开，读取/图片/终端/输入输出卡片展开；路径点击全屏文件预览）、助手全宽 Markdown（块距 16、标题/列表/引用/行内代码/表格、链接/加粗对齐 web；消息内 `![alt](path)` 图片/截图按 Host 文件作用域或 HTTP(S) 加载，高度上限 360dp；连续/同行图片按 web imageButton 行内换行（水平 4dp、换行 16dp/紧凑 4dp）；点击打开纯图片 lightbox（暗遮罩+关闭，对齐 web ImageLightbox）；加载失败显示「图片无法预览 · alt」，无上下文时退回斜体 alt）、代码块头栏（代码块或语言名、自动换行切换、复制/已复制勾、保留语法高亮）、用户消息附件行（文件卡 + 图片单图/图块，点击全屏预览）、每 Turn 尾部单一操作行（复制/点赞/点踩/分支/用量/时间）、运行中分隔线与计时、回到底部浮动按钮、底部统计条；输入区圆角面板（`+` 菜单含「添加」图片/文件与「指令」列表、输入 `/` 弹出指令面板、权限/模型+effort chips、语音占位、发送/停止键），键盘弹出自动避让；按用户要求不做状态栏退避（原生页与连接屏一样沉浸全屏、隐藏系统栏，内容顶到屏幕上沿，仅保留键盘/底部避让）；轨迹视图与视图 tabs 已于 2026-12-19 按用户要求移除；设计 token/组件在 `DshMobileTheme.kt`/`DshMobileComponents.kt`，各功能页在 `Native*Screens.kt`。

当前原生页已实现：
- **左抽屉 / 会话列表** — `session/list` + `workspace/follow` baseline 加载并过滤 subagent 会话；侧栏展示工作区树、会话状态点/运行 spinner、置顶/归档置灰、搜索、视图选项（分组/排序/筛选已归档）与「展开其余 N 个会话」；支持新建会话、重命名、标为未读、分叉、复制 Session ID、置顶、归档/取消归档（活动会话二次确认「停止并归档」，归档成功后 6s 撤销）。
- **会话聊天（对齐手机 web）** — `session/follow` WebSocket 流解析 snapshot / event / projections / assistant-stream（`NativeChatModel.kt`；follow 请求 opt-in `assistantStream`）：运行中按 block index 实时流式渲染 assistant Markdown、折叠思考摘要（shimmer；展开显示原文，durable 后翻译）与工具调用参数；断线重连由 snapshot `assistantStream` baseline 恢复半截内容；`assistant/message` / `assistant/attempt` / `step/end` / `turn/end` 到达时清理临时行避免重复。行顺序为「用户气泡（时间/复制）→ Turn 头（已完成/用时、已停止、处理失败）→ 上下文注入（source kind 摘要，可展开）→ 折叠思考行（单行摘要，展开全文）→ 工具根行 → 助手回答 → 操作行」；工具根行按活动/描述显示标题（`运行命令`、`读取文件`、`读取图片`、`编辑文件`、`工具调用`…）、`×N` 与运行/失败态，默认展开「源代码」与「结果」子行；PTC 的 `tool/ptc-dispatch-start|tool/ptc-dispatch` 折叠为根下的子调用行（可展开参数/输出），独立 `tool/call`/`tool/result` 也合并到根行；助手正文用 [multiplatform-markdown-renderer](https://github.com/mikepenz/multiplatform-markdown-renderer)（Material3 / GFM）渲染，代码块由 [Highlights](https://github.com/SnipMeDev/Highlights) 语法高亮；操作行含复制/点赞/点踩（目前提示未接入）/分支（仅已完成 Turn 最后一条回答）/`用量 N tok`/时间；运行中底部显示鲸尾图标 + 扫光 shimmer 的「深度求索中，用时 … …」实时计时（计时状态仅在行内更新），运行中的工具根/子调用标题与摘要同样 shimmer；底部统计条显示 `轮 步 · tok/s`、`总 token · 缓存命中%`、上下文占用%，来自 snapshot projections 并随实时事件增量；打开/切换会话默认落到底部（超长 Markdown 行会二次校正到真正底部）；键盘弹出/高度变化或带键盘切回对话时保持最底部会话可见（在键盘上方，IME 观察独立重组并合并滚动触发）；贴底跟随新事件，用户上翻时不强拉；加载更早时不跳底；展开/折叠 160ms 动画、tab 颜色过渡、右侧面板/后台任务面板滑入滑出、菜单/弹层淡入入场；顶部后台任务 pill 显示活动 job 数；`…` 菜单（复制 Session ID/重命名/归档/返回首页）。
- **发送与停止** — 对齐 web 发送语义：空闲/不可插话时 `queue`；运行中按 Host `ui-conversation.busyEnter`（「繁忙时的发送行为」：排队/插话）调用 `session/prompt(queue|steer)`，发送按钮的可访问文案相应为「排队发送/插话发送」。解析 follow snapshot `projections.inbox` 与实时 `agent/inbox/spliced`：队列消息在输入框上方显示 web 同款排队条（单条直接展示，多条可折叠；可编辑纯文本 / 删除 / 插话发送，调用 `session/updateQueue`）；已插话等待下一步消费的 next-step 用户消息以 pending 用户气泡显示，durable `user/message` 到达后按 message id 去重。发送/队列操作后额外拉 `session/projections` 对账；运行中可「停止」调用 `session/cancel`（保留队列）。发送/队列操作写 `sendNow` / `queueUpdate` 诊断日志（不含正文）。
- **会话失效自愈** — dsh API cookie 失效导致 RPC 401 时，原生页自动刷新 launch token、重建 Rust `DshClient`，并让列表 / `session/follow` / `$events` 流按客户端世代重启；流错误时显示可点「重试」的错误横幅（模拟器验证：杀 SSH 会话 → 错误横幅 → Rust 隧道自动重连 → 重试刷新 token 后恢复）。
- **连接恢复（所有权收口第一步）** — 初始失败自动重试成功后统一走 token / 配置落盘 / 开屏收尾（不再停在「连接中…」）；Rust `TunnelManager` 跨 `BaseCleared` 记住上次基址（端口漂移仍触发 `Base.changed`）、成功重连清错误与失败计数、`nudgeNow` 跳过 4 次 miss 立即重连；每次 `Base` 更新即同步/唤醒 `HarnessEventsClient`；原生页计入 `visibleActivities`（原生页在前台时不再弹「任务完成」通知）；`TokenFetcher` 串行化并使用本次连接的真实远端端口。
- **Token 刷新单一入口** — `DshApp.refreshLaunchToken(tunnel, remotePortOverride)` 统一串行抓取、写 SecurePrefs、递增 tokenGeneration 并同步事件流；冷启动/手动连接/自动重试/401 与原生页（401 自动换票/手动重试）不再直接调用 `TokenFetcher`。
- **回前台/网络恢复单一入口** — `MainActivity` 不再自行跑探针与强制重建（`revalidateTunnel`/`rebuildTunnel` 已删除）；回前台统一调用 Rust `SshTunnel.nudgeNow()`（打断退避、探针不健康则跳过 4 次 miss 直接重连）并 `syncEventsClient()`；恢复后由 Rust `Base`/connected 事件驱动原生页与事件流（模拟器验证：杀 SSH 会话后回前台 ≈0.5s 内 `reconnecting → connected`，事件流随即恢复）。
- **断线自愈（原生页）** — `session/follow` 或 `$events` 任一流断开后，页面显示「会话流断开，正在自动重试…」并等待 Rust 隧道恢复；隧道可用后自动刷新 token、重建 `DshClient` 并重启两个流（模拟器验证：杀 SSH 会话 ≈18s 后隧道恢复，随后自动重连/刷新会话，无需点「重试」；错误横幅与「重试」仍保留为兜底）。pending 审批/提问在新 `$events` 流上由 Host 重投；断开期间提交会提示「事件通道尚未就绪」。会话列表页（空闲态）的 `$events` 也走同样的自动恢复：隧道恢复后自动刷新 token/重建 client 并重载列表，补齐断线期间漏掉的会话（模拟器验证：杀 SSH 会话 ≈38s 后隧道恢复、`DshEvents` 被 Base 更新立即唤醒，≈3s 后列表自动重载）。
- **Slash 指令** — 会话内 `commands/list` 拉取当前 Agent 的指令目录：输入 `/` 或 `/` 开头的查询弹出指令面板（中文标签/别名、描述、参数 hint、过滤、加载/失败重试），`+` 菜单也提供「指令」区；选中带参数的指令插入本地化 token（如 `/目标 `）并把光标放到末尾，无参数指令直接执行。发送时按规范名执行 `commands/execute`（`/目标 完成` → `/goal 完成`），未知/无 input 指令带参数/不匹配时按普通消息发送；附件只传给声明接受附件的指令（否则保留草稿并提示），成功后清空草稿/附件，失败保留草稿；`command/run` + `command/done` 在对话流里折叠为 `/指令` 卡片（运行中/完成/失败、结果文本、参数展开，按 `commandId` 配对）。`/export` 目前只执行服务端指令并显示回执，不代下 ZIP。`@` 文件/对话引用尚未接入（输入框占位已移除该提示）。
- **历史分页** — 按 snapshot 的 `hasMore` / `cursor`，顶部「加载更早」通过 `session/events(beforeSeq)` 前插旧消息；旧页只补行，不重算统计基线。
- **审批与用户提问** — 订阅 `$events` 的 waterfall，显示「允许一次 / 拒绝」或问题选项/自由文本卡片，通过 `$events/result` 回执；其它 waterfall 自动回 `next`。模拟器端到端验证：沙箱升级审批卡片（允许一次 → 命令执行 → `approval/decided: allowed-once`）与单选提问卡片（选项高亮 → 提交 → 模型收到 answers 并续跑）。
- **Hero / 新建会话** — Hero 首页可选择工作区/Agent 预设（默认 PTC）、模型与权限（`models/catalog`、`permissionPresets/catalog`），发送时 `session/create` + 应用 `session/selectModel`/`agentPresets/select` 后提交 `session/prompt`（排队）；`+` 支持图片与文件附件（`fileUploads/upload` receipt）。
- **设置与模型管理** — 全屏设置页对齐手机 web：账号与余额（登录态/余额/用量/充值链接/退出登录/浏览器 OAuth 登录）、通用设置（语言、外观三瓦片、字号、默认权限、步骤展示/收起时机/折叠回复/用量详情、忙时 Enter、可选开关）、模型（provider 列表、API Key 编辑/清除/自定义 provider 删除、添加占位）、Agent 预设（只读帮助/配置、设默认）、AnySearch（按部署可见性：API Key 与状态验证）；写入走 `settings/mutate`/`settings/update` + revision，冲突重读重试，凭据只写不回显。
- **文件 / 交付物** — 右栏全屏文件面板：会话工作区根/子目录浏览（目录优先、隐藏项提示）、搜索（`workspaceFiles/search`）、文本/代码/Markdown 纯文本预览（分页/选中复制）、图片预览、PDF/二进制提示；预览页不显示标题/副标题/二进制居中文件名文字与底栏保存/分享/打开方式按钮，仅保留顶部返回/重新读取图标（二进制仅扩展名徽标+原因提示；PDF/Office 不内嵌渲染）；保存/分享仅在聊天内交付物卡片提供（保存到 `Download/DSH Handheld`，MediaStore，API 29+；分享走 FileProvider `cache/shared`），工具路径链接或文件面板打开的预览不再提供保存/分享/打开方式，仅当该文件同时以交付物卡片出现在聊天中才可保存/分享；聊天中 `deliverables/presented` 渲染交付物卡片并可预览/保存/分享。
- **终端面板（参考 Termux 交互）** — `terminal/create|list|attach|close|rename` 双向流；Termux `terminal-emulator` 纯 Java VT 状态机 + Compose Canvas 渲染（SGR 颜色/滚动/备用屏/宽字符）；多 tab、shell 选择、断线重连、窗口尺寸自适应；Termux 式交互：长按选词 + 拖动扩展选区 + 高亮 + 复制/粘贴/全选/取消、光标闪烁、附加键栏 Esc/Ctrl/Alt/Tab/^C/方向/Home/End/PgUp/PgDn/粘贴（Alt 粘滞）、惯性滚动、双指捏合调整字号 9–22sp 并持久化；顶部「文件」tab；`terminal/retain` 持有防 Host 空闲回收 + `terminal/watch` 同步外部关闭/改名/退出；隐藏输入框按缓冲差异发送（快速键入不重复前缀，软键盘退格也能删除粘贴内容）；详见 `docs/native-mobile-web-parity-plan.md`。
- **Jobs / 自动化任务** — 会话面板「后台任务」：`job/list` + `job/follow` 实时输出、`job/kill` 两击确认与错误提示；全屏自动化任务页：`schedule/catalog` 列表/四筛选/搜索、新建（手动或会话中创建）、编辑名称/内容/重复规则/时区/目标、暂停/恢复、立即运行、删除、运行记录与错误映射。
- **搜索** — 抽屉内 `session/search` 内容搜索，结果含标题/工作区/摘要；服务端未启用索引时回退本地标题/路径匹配并提示。
- **附件** — `+` 菜单选择图片（base64 `image` part，发送后在消息中通过 `session/attachment` 拉取并渲染）与文件（`fileUploads/upload` 取 `receiptId` 后用 `file` part）。模拟器端到端验证：图片 + 文本文件同时发送，模型可看到图片与文件内容；PhotoPicker 只暴露数字媒体 id 时附件名会规范为 `image.<ext>`。

已知限制：仅原生界面，不再有 WebView 降级兜底；**不提供会话删除**（现网 dsh 无删除 API，已确认不做），以**归档/取消归档**作为软隐藏能力（可撤销、默认隐藏已归档、归档行置灰不可打开，可在会话菜单随时取消归档或切换筛选查看）；文件面板支持文本/代码/Markdown 纯文本预览、图片预览与二进制提示（预览页不显示标题/副标题/二进制居中文件名文字与底栏保存/分享/打开方式按钮，仅保留顶部返回/重新读取图标；二进制只显示扩展名徽标+原因提示；保存/分享仅交付物卡片支持，工具路径链接或文件面板打开的预览不再提供，仅当文件同时以交付物卡片出现在聊天中才可保存/分享；PDF/Office 不内嵌渲染）；终端 VT 由 Termux `terminal-emulator` 0.118.1（Apache-2.0，纯 Java 状态机，无本地 PTY/JNI）渲染，已参考 Termux 实现长按选词/拖动选区/复制粘贴/全选、光标闪烁、Alt 粘滞键、惯性滚动、双指捏合字号、文件 tab 与 `retain`/`watch`；未实现 Agent 终端交还（`handBack`/`Agent`/`沙箱` 徽标）、`watch` 自动打开外部新建终端、选择手柄/URL 打开/鼠标上报/括号粘贴，自动重连 3 次后需手动；双指捏合未在模拟器脚本中直接验证；设置页模型仅支持 API Key 编辑/清除与自定义 provider 删除，完整 provider CRUD/远程连接/快捷键/AnySearch 路由切换未做；AnySearch 仅展示状态与 API Key；语音输入、插件市场、Agent Team、Goal 等已砍；初始失败后的自动退避重试仍由 Kotlin `DshApp` 引擎驱动（已明确为该阶段唯一所有者；后续可迁入 Rust `TunnelPolicy`/`Retry` 事件，见 `docs/connection-lifecycle-audit.md`）；会话页另缺：消息反馈（点赞/点踩）只显示按钮并提示未接入；空会话仍显示鲸鱼空态而非 Hero（新建会话请用 Hero/「新会话」）；分支为会话级 fork（不按具体消息 seq 精确切）；轨迹视图与视图 tabs 已按用户要求移除（2026-12-19）；`@` 文件/对话引用尚未实现（`+` 附件与 `/` 指令可用）；旧窗口缺少 `turn/start` 时 Turn 头只显示「已完成」无用时；WebView 时代的「语音输入」未做（composer 显示麦克风占位并提示暂未支持）；Markdown 图片仅支持 Host 文件作用域可访问的本地路径与 HTTP(S)（`data:`/附件 ID/`dsh-resource://` 按失败回退；每次进入重新拉取，不落本地缓存；文字行内的内联图片仍走 ImageTransformer：无失败 alt 回退，包在链接里的图片点击也打开 lightbox；图片文件链接仍是文件预览）；思考过程机器翻译依赖 Host 已启用 `dsh-experimental-cot-translation-bundle`（未启用时工具栏自动隐藏，设置页也不显示对应项）；翻译由 Host translator 调用所选服务（默认 Bing、`auto` 跟随界面语言，原生界面固定中文因此解析为 zh），Google/Bing 匿名端点可能拒绝请求或不可达；原生设置→通用只暴露翻译服务与目标语言（自定义语言代码、完整隐私/付费说明和启停开关仍在 Web 插件页）；流式思考不翻译（显示原文，工具栏隐藏），等 durable 落库后按既有逻辑翻译；流式行不显示操作行/复制，durable 后出现；流式工具仅名称/参数；流式 UI 以 ~32ms 合并发布，贴底跟随用 `scrollBy` 轻量补底；用户拖动（DragInteraction）优先于程序化滚动，重连保留跟随意图，帧 revision/index 不连续时重开 follow 取 snapshot baseline（滑回底部恢复跟随未实机验证）；Markdown 合并后重算可能增加长回答耗电；折叠/重开复用 Host 持久译文，但原生未向 Host 传递取消信号（折叠后停止采用结果，请求可能在 Host 继续完成）；失败+重试路径已实现但未在模拟器强制触发；发送排队：未做 web 的本地乐观「发送中」队列行（依赖 Host inbox 事件/对账，通常 <1s），pending 插话气泡无「发送中」文案，编辑仅支持纯文本（与 web 一致），`busyEnter` 在聊天页打开/重连/设置页关闭刷新时读取（Web 端改设置后需重进会话或刷新），未实现 Cmd/Ctrl+Enter 另一行为手势。会话页视觉仍缺：工具调用展开卡片的精细度（读取无行号/行窗口计数、编辑 diff 为 -/+ 轻量近似无 +N/-N、搜索/联网为输出卡近似、终端无退出码/信号徽标、read_image 无尺寸字节行、apply_patch 不逐文件拆链、程序根在 web 工作细节模式不可折叠而原生可折叠、无 stopped 工具态）、设置驱动的工作步骤折叠/收起时机/折叠回复（默认全展开与 web 一致）、性能与用量 detailed 模式及统计弹窗、消息反馈后端与 feedback 弹窗、Goal/Plan dock、turn rail（web 窄屏隐藏）、assistant 文本/图片交错顺序（沿用文本后图片 gallery）、表格 ≤4 列铺满（库按固定单元格宽横向滚动）、图片缩放、根壳模型/权限 picker 退场动画、会话头复制 Markdown/下载日志入口；模拟器已验证主要路径（冷启动自动连接、Hero、抽屉/菜单/视图、设置各页、文件浏览/预览/保存、终端输入输出、Jobs、自动化列表/详情、审批/提问卡片；2026-12-18 追加：会话页对话/轨迹/搜索过滤/加载更早/展开思考/自动跟随不跳底/composer 输入与键盘避让，见 known-issues），真机已安装验证冷启动/Hero/抽屉/会话页（对话与轨迹、PTC 嵌套过程、运行中计时、统计条、composer）与模型 badge/effort 显示，尚未真机全面回归（旋转、旧消息分页、分叉/归档/设置写回等真实写操作未在用户数据上执行）。

## Rust 核心

[rust/dsh-core](rust/dsh-core) 通过 UniFFI 导出给 Kotlin，包含：
- `SshSession`：russh 连接 / 私钥与密码认证 / known_hosts 校验与 TOFU / `exec` / `start_forward`。
- `token`：在现有 SshSession 上收集 journald/运行日志候选并逐个 curl 验证启动 token（`fetch_launch_token`，Kotlin 只保存结果与写诊断日志）。
- `DshClient`：`/connect` token 换取 API Cookie、unary RPC（`session/list` / `events` / `create` / `prompt` / `cancel` 等）、单个共享 `/api/remote.mux` WebSocket 上按 `streamId` 多路复用多个流（`session/follow`、`$events`、`workspace/follow`）、`$events/result` 回执。
- `TunnelManager`：完整 SSH 隧道连接状态机（连接/认证/本地转发、真流量健康探针、30s/5s 探测节奏、连续 4 次失败重建、5s/15s/45s 退避、`nudge` 立即重试、失败原因与事件队列）；Kotlin `SshTunnel` 只转发回调。
- `DshStream`：阻塞式 `next(timeout)` / `shutdown()`。
- 事件客户端：`HarnessEventsClient` 通过 Rust `DshClient.eventsStream()` 订阅 Host `api-session/status` / `api-session/added`，用于任务完成通知与 `pageBusy`，并自动把其他 waterfall 回 `next`。

旧的 dropbear `dbclient` / `dropbearkey` / `dropbearconvert` 子进程方案已随 Rust SSH 内核替换而移除；APK 不再打包这些二进制。当前仅构建 **arm64-v8a**（Rust core 与 APK 均只含 arm64）。

---

## 快速开始

1. **电脑上启动 dsh web**：`dsh --profile web`（默认监听 `http://127.0.0.1:3080`）
2. **手机上安装**：从 [Releases](../../releases) 下载 `dsh-handheld-<版本>.apk`（CI 构建、release 签名；CI 另有 debug artifact）
3. **连接**：打开 App 填三项后点主按钮，隧道由 App 自动建立；多台电脑就在主机列表里逐台添加

| 字段 | 填什么 |
|---|---|
| 电脑地址 | 电脑的局域网 IP（如 `192.168.1.100`）或 Tailscale IP |
| 登录账号 / 密码 | 你在这台电脑上的 SSH 账号密码（隧道用） |
| 端口 | 一般不用改：SSH `22`，dsh `3080` |

跨网络：用 [Tailscale](https://tailscale.com/) 等组网后填其 IP，隧道照常生效。

---

## 私钥与认证

- 私钥通过系统文件选择器导入后原样复制到应用私有目录 `filesDir/ssh_private_key`，由 Rust SSH 核心读取。
- 支持 OpenSSH / PEM 格式，**支持带口令的私钥**（连接设置里填写口令）。
- 旧版本把 OpenSSH 私钥转换成 dropbear 格式的用户数据仍会自动迁移回原始导入文件（见 `DshApp.resolveAuth`）。
- host key 校验使用 `filesDir/.ssh/known_hosts`：未知主机按 TOFU 信任；主机身份变化时需要「重置已信任的电脑身份」。

---

## 凭据与安全

- SSH 密码与 dsh token 经 **AndroidKeyStore** AES-GCM 加密后落盘（`SecurePrefs.kt`，`enc.v1.` 前缀）；主机列表（含每台主机的密码）走同一通道。Keystore 失效时按「未配置」处理并让你重新输入，不是崩溃。
- **私钥文件本身不做应用层加密**：它在 `filesDir/ssh_private_key`，保护来自应用私有权限与 `android:allowBackup="false"`；Rust SSH 需要明文文件才能读。
- **发布包不可调试**：CI 硬校验 APK 中不存在 `application-debuggable`。
- 签名材料只经 CI 注入、**不入库**。
- `usesCleartextTraffic="false"` + `networkSecurityConfig`：明文 HTTP 只允许设备本地回环 `127.0.0.1` / `localhost`（隧道内的流量已由 SSH 加密）。
- **仅 arm64-v8a**：Rust core / APK 目前只为 arm64 构建，32 位与 x86 设备不适用。
- 不在威胁模型内：已 root 且能在应用进程内执行代码的攻击者。

---

## 版本与依赖

工具链：AGP 9.4（内置 Kotlin 默认 2.2.10；通过顶级 `buildscript` classpath 覆盖为 KGP 2.4.21 并配套 Compose 编译插件 2.4.21）、JDK 21、compileSdk 37、targetSdk 35、minSdk 26。

- Compose 原生 UI：Compose BOM 2026.08.00（解析 Compose 1.12.1）、activity-compose 1.12.4、Material3、coroutines-android 1.11.0。
- 原生 UI 开源组件（Java 21 字节码 / Kotlin 2.4.21；升级前先验证 AAR 的 `minCompileSdk` 与 Kotlin metadata 兼容性）：
  - `com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0` + `multiplatform-markdown-renderer-code:0.46.0`（Apache-2.0；`rememberStreamingMarkdownState()` 增量流式解析，静态内容 `rememberMarkdownState(retainState=true)` 防 Loading 空白闪烁）
  - `dev.snipme:highlights:1.2.0`（Apache-2.0，Markdown/代码预览语法高亮）
  - `org.jsoup:jsoup:1.21.2`（MIT，HTML 文件预览白名单静态净化）与 `com.caverock:androidsvg-aar:1.4`（Apache-2.0，SVG 文件预览）
  - `com.github.termux.termux-app:terminal-emulator:0.118.1`（Apache-2.0，纯 Java VT 状态机；仅用于原生终端渲染，无本地 PTY/JNI，打包时排除其 `libtermux.so`，许可证见 `assets/licenses/Termux-terminal-emulator-Apache-2.0.txt`）
  - 图标：从 `com.composables:icons-lucide-android:2.2.1`（ISC）中只抽取所需 Lucide VectorDrawable 到 `res/drawable/lucide_ic_*.xml`，不引入整包依赖
  - 字体：Montserrat SemiBold/Medium（品牌字）与 JetBrains Mono Regular（代码），SIL OFL 1.1；许可证文本见 `android/app/src/main/assets/licenses/`
- 原生 UI 回归测试（test 依赖，不进 APK）：Robolectric 4.18.1、Compose `ui-test-junit4`、Roborazzi 1.82.0（Apache-2.0）+ `ui-test-manifest`。JVM 上真实渲染审批/提问卡片并校验点击/回执 JSON（`NativeCardUiTest`）与截图 golden（`NativeCardScreenshotTest`，基线在 `android/app/src/test/screenshots/`）。CI 的 `test` job 运行 `:app:verifyRoborazziDebug`；更新截图基线用 `:app:recordRoborazziDebug`。
- `androidx.core:core-ktx:1.18.0`（compileSdk 37 已打开 1.19.0 的升级路径，暂未随本次升级变更）。
- Rust core：UniFFI 0.33、russh、tokio、reqwest、tokio-tungstenite、serde_json、uuid；JNA AAR 加载 `libdsh_core.so`。
- `targetSdk`/`compileSdk`/R8 等历史升级记录与限制见 [`docs/known-issues.md`](docs/known-issues.md) 与 [`docs/releasing.md`](docs/releasing.md)。

---

## 发布与签名

发布产物由 CI 用 **release 签名**构建；secrets 缺失时（fork / PR）回退 debug 签名并告警，该产物**不可对外分发**。

| GitHub Secret | 内容 |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | PKCS12 keystore 的 base64 |
| `SIGNING_STORE_PASSWORD` | keystore 口令 |
| `SIGNING_KEY_ALIAS` | 密钥别名 |
| `SIGNING_KEY_PASSWORD` | 密钥口令 |

> ⚠️ **务必备份 keystore 与口令。** 丢失后无法再发布可覆盖安装的升级包，只能让所有用户卸载重装。

安装说明、许可与依赖上限的公共部分在 [`docs/releasing.md`](docs/releasing.md)，各版本差异在 `docs/release-notes-*.md`，版本号在 `android/app/build.gradle.kts`。

---

## 移动端界面适配

> **2026-12-28 已切回 WebView 默认方案（见顶部说明）**；以下保留 2026-12-18 至 12-28 的「只用原生 UI、WebView 已移除」历史决策记录。

历史上的 WebView 注入层更早时候已移除（最后一次 2026-11-05），根因是宿主 DOM 无版本契约、升级即静默失效；WebView 壳本体随后按 `docs/native-mobile-web-parity-plan.md` 分两期删除（先隐藏入口与重写启动/令牌回归，再删栈与权限/文档）。详见 [`docs/archive/mobile-adaptation.md`](docs/archive/mobile-adaptation.md) 与 [`docs/archive/mobile-ui-verification.md`](docs/archive/mobile-ui-verification.md)（历史记录）。

---

## 出问题时怎么拿证据

- **手机上**：连接屏右上角 **「诊断」** —— 上次进程退出原因、本次运行日志、磁盘上含上次运行的日志尾部，可一键复制。
- **连着电脑时**：

  ```sh
  adb shell setprop log.tag.View W
  adb logcat | grep -E "DshApp|DshHandheld|SshTunnel|DiagLog"
  ```

已知问题与历次真机验证见 [`docs/known-issues.md`](docs/known-issues.md)。

---

## 项目结构

```
android/
  app/                         # App 本体（唯一模块）
    src/main/java/com/dshhandheld/
      app/                     # MainActivity（连接页宿主，Compose 入口）/ NativeConnectScreen+NativeConnectOverlays+ConnectController+ConnectModels（连接页与单一状态机）/ NativeClientActivity（Compose 原生页）/ DshMobileTheme+DshMobileComponents（设计系统与组件）/ DshApp（隧道/重试/事件流）/ HostHealth / SshConfig+SshHosts / TokenFetcher / ConnectDecisions（含 StartupDecision）…
      core/                    # RustCore：UniFFI 生成绑定的薄包装
      uniffi/                  # 生成的 Kotlin 绑定（scripts/gen-rust-bindings.sh，勿手改）
      protocol/                # SshTunnel（Rust SshSession 编排）/ HarnessEventsClient
      diag/                    # DiagLog
    src/test/                  # JVM 单测（配置/多主机/token/隧道） + Robolectric Compose 交互/截图回归
rust/
  dsh-core/                    # Rust 核心：SSH 隧道 + dsh 协议客户端（UniFFI 导出）
  dsh-core/src/bin/            # uniffi-bindgen
scripts/                       # gen-rust-bindings.sh、device-tunnel-verify.mjs、lan-proxy.mjs、API 推送脚本
tools/                         # 真机取证 / 静态守卫（check-kotlin-comments.py 是 CI 门禁）
docs/                          # 已知问题、发布说明、历史记录 archive/
.github/workflows/ci.yml       # 三个 job：build-rust（含 Rust 单测）→ test（JVM 单测）→ build（release/debug APK + 校验）
```

---

## License

**GPL-3.0**（[GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0.html)）。

选它的**历史理由**是当时 vendored 了 7 个 GPLv3-only 的 Termux `terminal/io/*` 文件 —— 那些文件与原生终端已于 2026-09-25 一并删除；2026-12-18 原生终端重新接入时只使用 Termux 仓库中 Apache-2.0 的 `terminal-emulator` 纯 Java 状态机（不引入 `termux-shared`/GPL-only 文件/本地 PTY），版权与许可说明见 [`docs/releasing.md`](docs/releasing.md)「许可」一节。是否换许可证由版权人决定，且换许可不追溯已发布的旧版本。

APK 里实际打包的第三方组件（当前）：

| 组件 | 许可证 | 位置 |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | Gradle 依赖 |
| Compose / activity-compose / coroutines | Apache-2.0 | Gradle 依赖 |
| JNA (`net.java.dev.jna:jna`) | Apache-2.0 / LGPL-2.1 双许可 | Gradle 依赖 |
| `multiplatform-markdown-renderer` / `-code` / `org.jetbrains:markdown` | Apache-2.0 | Gradle 依赖 |
| `dev.snipme:highlights` | Apache-2.0 | Gradle 依赖 |
| `org.jsoup:jsoup:1.21.2` | MIT | Gradle 依赖（HTML 预览白名单静态净化） |
| `com.caverock:androidsvg-aar:1.4` | Apache-2.0 | Gradle 依赖（SVG 预览） |
| Lucide icons（只抽取所需 VectorDrawable） | ISC | `res/drawable/lucide_ic_*.xml`、`assets/licenses/License-Lucide-ISC.txt` |
| Montserrat | SIL OFL 1.1 | `res/font/montserrat_*.ttf`、`assets/licenses/OFL-Montserrat.txt` |
| JetBrains Mono | SIL OFL 1.1 | `res/font/jetbrains_mono_regular.ttf`、`assets/licenses/OFL-JetBrainsMono.txt` |
| Termux `terminal-emulator` 0.118.1 | Apache-2.0 | Gradle 依赖（纯 Java VT 状态机；`libtermux.so` 已排除，不打包）；`assets/licenses/Termux-terminal-emulator-Apache-2.0.txt` |
| Rust 核心及其 crates | 本项目 GPL-3.0；第三方 crates 许可证见 `rust/Cargo.lock` 与各自包内声明 | `libdsh_core.so` |

旧版随 APK 打包的 Dropbear 二进制及其许可证文本已随 Rust SSH 内核替换移除。
