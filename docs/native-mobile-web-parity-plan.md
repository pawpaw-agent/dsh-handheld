# 原生 UI 对齐手机 web 与 WebView 移除计划（2026-12-18）

> 目标（用户确认）：只保留原生 Compose UI；先补齐必须保留的 WebView 功能——设置与模型管理、文件/交付物查看与下载、会话归档/删除、终端面板、Jobs/定时任务——UI 完全对齐手机端 dsh web（真实手机端为浅色/跟随系统、左侧抽屉、Hero 首页、右侧全屏工具面板、全屏设置覆盖层、全屏自动化任务页）；然后删除 WebView 降级壳。语音输入、插件市场/Agent Team/Goal 等可砍。

## 调研结论

- **会话删除不存在**：当前 dsh 无 `session/delete` RPC/UI；只有 `workspace/archiveSession` / `unarchiveSession` / `archiveAllSessions`（软隐藏可逆）；`workspace/delete` 只删工作区登记。实现归档/取消归档/筛选/撤销/运行中确认。**决策（2026-12-18，用户确认）：不做会话删除；归档/取消归档为最终能力。**
- **手机 web 默认浅色**：主题偏好为 `system`（`ui-theme` namespace，`preference: light|dark|system`、字号 14/11/13）。原生当前仅深色；需 light/dark/system + exact web tokens。
- **导航**：<768px 无底部栏；左抽屉宽 min(280,vw-48)（品牌/新会话/插件/自动化任务/更多/工作区树/账号菜单）；主区 Hero（鲸鱼+探索未至之境+预览版+工作区/preset+输入卡），会话列表只在抽屉；右侧工具面板全屏（开始指南/文件/终端 tab）；设置全屏横向 tabs；自动化任务全屏页；聊天页右上下拉面板入口。
- **审批/提问**：手机 web 为“接管输入卡”（替换 composer）：审批琥珀色 strip/边框、拒绝左/允许一次右、20 圆角、浅色黑主按钮；提问分页 1/N、跳过/下一题/提交、序号/checkbox、推荐徽标。原生当前为输入框上方卡片。
- **WebView 删除关键回归点**：① 冷启动自动连接当前依赖 `prefs["url"]`（仅 `connectWeb` 写），纯原生新装不会自动连 → 需独立 auto-connect 标记并保留显式断开语义；② token 失败兜底（WebView 令牌页）删除后需原生自动重取/可操作提示；③ 回前台 nudge 目前只在 `MainActivity.onResume` → 原生页加 `onResume` nudge；④ 诊断页父容器用 `webView.parent` → 改 `root`；⑤ HostSwitcher 采用方案 A：保留弹层/失败链接/健康/进度，删网页胶囊与 `HostChipPos`。

## 已确认 API（`DshClient.rpc(method, argsJson)` / `openStream(endpoint,argsJson)`，args 为 payload.args JSON）

### 设置 / 模型
- `settings/describe` `{}` → `{namespaces:{...redacted}}`（含 `ui-theme`、`settings.models` 等）。
- `settings/update` `{ns, patch, expectedRevision?}`；`settings/replace` `{ns, section, expectedRevision?}`；`settings/mutate` `{ns, ops:[{op:"set"|"unset"?, path?, value?}], expectedRevision?}` → `SettingsNamespaceView`（含 revision）。
- `models/catalog` `{}` → `ModelCatalog`（groups/providers/models/default/reasoning/failures）。
- `credentials/describe` `{refs:[...]}`；`credentials/set` `{ref, value}`；`credentials/unset` `{ref}`。
- 设置写回后 `ui-theme` 的 `preference` 决定原生主题；composer 模型/推理选择与 `/model` 共用 catalog。

### 文件 / 交付物（见 `research-files` 报告，已确认）
- `workspaceFiles/list` `{workspaceFileScopeId:<sessionId>, path:<根绝对路径或相对>}` → `{path,entries:[{name,type,size?}],truncated}`（根返回 path `""`）。
- `workspaceFiles/stat` → `{absolutePath,version,bytes?}`；`workspaceFiles/read` `{...,range:{offset,limit}}` → `{text,offset,lines,eof,...}`；`workspaceFiles/search` `{...,request:{query,excludedPaths:[],includeHidden:false,respectGitignore:true}}`。
- 下载：`GET /api/file?path=<绝对路径>&v=<version>`（Cookie；≤50MiB；无 Range）；或 `workspaceFiles/readBytes` `{...,options:{range:{offset,length:<=2MiB}}}`（multipart 二进制）。原生先 `stat` 拿 version；错误需保留 `HTTP 401/403` 触发 Kotlin 重连。
- 交付物：解析 `deliverables/presented` 事件 `{turn,callId,files:[{path,description?}]}`；卡片展示/预览/保存分享。改动文件：`/api/changes.summary?sessionId&seq`、`/api/changes.diff?sessionId&seq&index`（仅 Host 内存存活期可用）。
- 原生安全：文件树仅当前会话根内（`session/list` 的 `projections.values.workingDirectory`/`cwd`）；不接任意绝对路径；下载到 cache/shared → MediaStore Downloads 或 FileProvider ACTION_SEND/VIEW；新增 `cache/shared` file_paths。

### 会话归档 / 置顶（见 `research-files`）
- `workspace/follow` baseline `{items:[...], archivedSessionIds, pinnedSessionIds}` 与增量 `archived`/`pinned` 帧。
- `workspace/archiveSession` `{request:{sessionId, stopActivity?}}` → `{archivedSessionIds}`；活动会话无 stopActivity 返回 `workspace/session-active` details `{sessionId,activity:[{kind:"turn"|"subagent"|"job"|"schedule",...}]}`；`stopActivity:true` 停止工作后归档。
- `workspace/unarchiveSession` `{request:{sessionId}}`；`workspace/archiveAllSessions` `{request:{workspaceId}}`（活动返回 `workspace/sessions-active`）。
- 归档=软隐藏可逆；归档行置灰不可点；默认筛选 `隐藏已归档`，可选 `全部对话（显示已归档）`/`仅显示已归档`。

### 终端（`terminal/*`，见 typert 声明）
- `terminal/shells` `{agentId}` → `TerminalShell[]`；`terminal/environment` `{agentId}` → cwd/limits；`terminal/create` `{agentId, request}` → `WebTerminalInfo`；`terminal/list` `{sessionId}`；`terminal/watch` `{sessionId}` stream；`terminal/rename` `{agentId,id,title}`；`terminal/close` `{agentId,id}`；`terminal/handBack` `{agentId,id,confirmed}`。
- `terminal/attach` `{agentId,id}` 双向流：Host→终端帧（快照/输出/状态），Client→`write`/`resize`/`ack` 命令；`terminal/retain`/`watch` 用于持有/发现。**现有 DshStream 只有 next/shutdown，需给 Rust DshStream 增加发送客户端帧的方法 + 重新生成 UniFFI 绑定**。
- 原生终端：右栏 tab（文件/开始/`>_ bash`），xterm 风格单色等宽文本 + ANSI 基础解析/滚动；输入/回车/退格/粘贴/调整大小；连接断开保留屏幕+重连。

### Jobs / 定时任务（见 typert 声明）
- Jobs：`job/list` `{request:{sessionId}}` stream `JobListFrame`；`job/follow` `{request}` stream；`job/kill` `{request:{sessionId,jobId}}` → `JobKillValue`。原生作为聊天页会话面板（右栏/浮层）的“后台任务”分组：状态/停止两击确认/展开输出。
- 自动化任务：`schedule/list` `{request}` → `{items:ScheduleListResult?}`（含 enabled/paused/ended/全部筛选）；`schedule/view` `{request}`；`schedule/catalog`；`schedule/create` `{request}`；`schedule/edit` `{request}`（pause/resume/rename/rrule/...）；`schedule/run` `{request}`；`schedule/deleteInactive` `{}`；`schedule/history` `{request}`；`schedule/deliveryLimits`。
- 手机 web 全屏页：标题“自动化任务”+`新建` split+筛选 tabs（已开启/已暂停/已结束/全部）+搜索+行（标题/状态·频率·下次计划时间）+详情（规则/运行记录，暂停/恢复/立即运行/删除）。

## 手机 web UI 规范摘要

- **主题**：浅色 `bgBase #FFFFFF`、`bgSidebar #F9FAFB`、`layer2 #FFFFFF`、`selector #F5F6F7`、`inputMajor #FFFFFF`、用户气泡 `#EDF3FE`；文字 primary `#0F1115` / secondary `#61666B` / tertiary `#81858C` / caption `#ADB2B8`；accent/link `#4176E6`，infoFill `#4176E6`；border L1..L4 黑 4/10/12/16%；scrim 24%。深色沿用现有 web dark tokens（bg `#151517`、sidebar `#1B1B1C`、bubble/input `#2C2C2E`、selector `#353638`、elevated `#43454A`、primary `#F9FAFB`、accent `#7AAAFF`、border 白 6/12/16/20%、scrim 50%）。圆角 4/8/12/16/20/28；动效 300ms 抽屉/面板、120ms 菜单。
- **图标**：Lucide 线框；需补 panel-left/panel-right、folder-open、clock、sliders、folder-plus、pin、archive/archive-restore、branch、paper-plane、log-out、compass、terminal、database、network、mic、download、share、file-code/file-pdf/file-json 等；文件类型彩色图标。
- **抽屉**：品牌行 60（官方字标或 `DSH 本地构建`）；新会话 38 圆角12 outlined elevated；插件/自动化任务/更多 32；工作区头 36（搜索/视图/添加）；工作区行 32；会话行 32 单行标题14/20+状态点/时间/待处理标签+`…` 菜单（置顶/重命名/已读未读/分叉/复制ID/归档）；触屏动作常显；归档行置灰不可点 toast；默认 5 条 + 展开其余 N。
- **Hero**：居中鲸鱼+`探索未至之境`26/32/500+`预览版`胶囊；工作区/preset 行 28；composer 圆角28 InputMajor，`+`32、权限 chip、预设 chip、模型 chip（标签/模型/effort）、发送/停止 32 圆；占位「描述你想要构建的内容, / 调用指令, @ 文件或对话」。
- **聊天**：头部高 50（菜单/标题/utility/右侧栏）；用户气泡右对齐 `#EDF3FE` max82% 14/24 圆角20 10/16；助手全宽 14/24 Markdown；过程分组/工具行可折叠；running 状态 shimmer“深度求索中…”；停止=发送键替换（running 且空草稿）；尾动作复制/分支/时间/用量；审批/提问接管输入卡。
- **设置**：全屏；标题 16/24/500 + `打开配置文件` + X；横向 tabs 账号与余额/通用设置/模型/Agent 预设/远程连接/AnySearch（40 高、active `#EBEEF2` 圆角12）；卡圆角20 白底 0.5 边框；行标14/22+说明13/20；外观三瓦片浅/深/跟随系统；默认权限、工作步骤展示、收起时机、个性化推荐、代码工作视图、性能用量等。
- **右栏**：tab strip 38（`文件`、`开始`、`>_ bash`、X、+；手机合并为返回/关闭）；文件页头路径+刷新/搜索/动作；文件树行 13px 彩色类型图标；预览文本/代码/MD/图片；终端全屏。

## 实施分期

1. **主题与基础组件**：light/dark/system palette、tokens、图标、基础控件/浮层/抽屉/面板组件；更新 Roborazzi golden。
2. **壳层与导航**：Activity 根壳切换为 Hero/聊天/设置/自动化任务 + 左抽屉 + 右栏；现有会话/聊天/审批/提问/附件迁移到新壳并按 web 对齐（接管卡、浅色气泡、发送/停止、composer chips、动作行、过程分组）。
3. **数据与功能**：Rust 新增文件下载/流发送/`rpc_envelope`；原生设置/模型、文件/交付物、归档、终端、Jobs/自动化任务；对应交互/截图回归。
4. **WebView 移除**：Phase 1 隐藏入口 + 重写冷启动判定 + token 失败 UX + 原生 onResume nudge；Phase 2 删除 WebView 栈/权限/FileProvider/capture/测试/文档（HostSwitcher 方案 A）。
5. **验证与收尾**：模拟器/真机关键路径、CI、docs/README/known-issues/release note、合并。

## 待确认/风险

- 会话删除：现网无 Host API；用户已确认**不做删除**，归档/取消归档为最终能力（可逆软隐藏）。
- 终端需扩展 Rust DshStream send 与 ANSI 仿真，风险最高；可在 P1 先完成基础交互。
- `workspaceFiles/readBytes` multipart、`/api/file` 302/413 需本地假服务/Rust 测试验证；`archiveSession` 活动错误 details 需 `rpc_envelope` 保留。
- 官方字标 `deepseek HARNESS` SVG 目前仅 official build 提供；原生可先用现有鲸鱼+文字回退，后续替换。
- 触控目标：web 行高 28–32px，但 Android 最小点击区建议 44–48dp；采用视觉对齐 + 扩大点击热区。

## 落地记录：WebView 移除（2026-12-18，task-12 / webview-remove）

- **已完成**：删除 WebView 栈（MainActivity 字段/Client/ChromeClient/DownloadListener/WebZoom/cookie/
  connectWeb/401 令牌页/错误覆盖页/页面加载重试/断线横幅/外链/文件选择/拍照/麦克风/下载/BasicAuth/
  网页 BACK 阶梯/`EXTRA_OPEN_WEB onNewIntent`/`onPause pauseTimers`）；DshApp 删保活 WebView、
  ContextWrapper、pageBusy；HostSwitcher 方案 A（删网页胶囊 + HostChipPos，保留底部弹层/健康/探针/
  失败「换一台」/进度层）；Manifest 删 RECORD_AUDIO/MODIFY_AUDIO_SETTINGS，保留 FileProvider 与
  file_paths 给原生文件分享；`WebZoom.kt`/`TunnelOrigin.kt` 及对应测试删除。
- **启动/auto-connect**：`DshApp.PREF_AUTO_CONNECT` + `StartupDecision`（纯逻辑）：
  连接成功置 true（`finishConnectedUi` 统一出口）；显式断开/取消/删除主机清 false；冷启动按
  `liveTunnel()!=null` → 打开原生、auto-connect（或旧 `prefs["url"]`）且配置可用 → `autoConnectSsh()`、
  否则连接屏。旧 `url` 键迁移后清除。单测：`StartupDecisionTest`、更新后的 `ConnectDecisionsTest`。
- **连接成功固定原生**：删 `preferNativeShell()`/`PREF_OPEN_NATIVE` 分支/「原生（实验）」入口/开关卡片；
  文案改「连上并打开原生界面」「打开原生界面」「③ 打开原生界面」；`OPEN_WEB`→`OPEN_NATIVE`，
  删 `pageAlive`/`TUNNEL_LOST_HINT`。token 为空仍打开原生，由原生页自动刷新（原生侧）。
- **诊断/回前台**：诊断页挂 `root`，删 WebView/url 行与 WebView 调试开关；`onResume` 保留
  `nudgeTunnelOnForeground()`；原生页回前台 nudge 由原生侧接入。
- **文档/CI**：README 改为「仅原生模式」并更新能力/限制与砍掉项（语音/插件市场/Agent Team/Goal）；
  `docs/connection-lifecycle-audit.md` 新增第六步；`docs/known-issues.md` 顶部加移除说明与历史索引；
  CI/build.gradle 注释去掉 WebView 描述。
- **待 root 收尾的旧引用**：`NativeClientActivity.kt` 内「网页」按钮/`onWeb` 死代码
  （`EXTRA_OPEN_WEB`、`lucide_ic_globe`）；`DshApp.PREF_OPEN_NATIVE`/`EXTRA_OPEN_WEB` 常量待删；
  `HarnessEventsClient.kt` KDoc 的 `pageBusy` 链接；`DiagLog.kt`/`SshTunnel.kt` 注释 WebView 措辞；
  `res/xml/file_paths.xml` 的 `capture` 兼容项（文件任务）；`lucide_ic_globe.xml`（旧 UI 引用）。
- **验证**：`:app:compileDebugKotlin` 在本任务改动文件无报错；并行任务原生页文件未就绪产生的无关
  编译错误见集成报告；`ConnectDecisionsTest`/`StartupDecisionTest` 为纯 JVM 逻辑（尚待整仓可编译后统一
  跑 `:app:testDebugUnitTest` / `verifyRoborazziDebug`）。

## 落地记录：原生 UI 对齐 + 五项功能（2026-12-18，task-6..11）

### 交付
- **主题/组件/图标**：`DshMobileTheme.kt`（浅色为默认视觉：bg `#FFFFFF`、sidebar `#F9FAFB`、bubble `#EDF3FE`、accent/infoFill `#4176E6`、primaryButton `#0F1115`；深色沿用原 dark token；跟随系统）；`DshMobileComponents.kt`（MobileButton/IconButton/TextField/Card/Chip/Switch/Modal/DialogCard/FullscreenOverlay/TopBar/ListItem）；新增 49 个 Lucide vector（来源 `artwork.ts` 转换 + 手写等价）。旧 `DshWebDesign.kt` 与 NativeClientActivity 旧深色 UI 已删除，仅保留字体定义于 `DshFonts.kt`。
- **根壳/聊天**（`NativeMobileUi.kt`/`NativeMobileChat.kt`）：浅色 Hero 首页（鲸鱼+探索未至之境+预览版、工作区/预设 chips、composer 权限/模型 chip/附件/发送/停止）、左抽屉、右栏（开始指南/文件/终端）、全屏设置/自动化页；顶栏（抽屉/标题/后台任务/更多/右栏）；用户浅蓝气泡、助手 Markdown + 可折叠思考过程、工具行、交付物卡、加载更早、复制/分叉/重命名/归档菜单；composer 模型 badge/effort（width 自适应防截断）、权限 picker、模型 provider/推理等级 picker、危险权限确认；审批/提问改为手机 web 接管卡（保留 `approval-allow|reject`、`question-option-*|question-submit|question-custom-*` testTag 与答案 JSON 契约）；过滤 subagent 会话、工作区标题归一化「默认工作区」、冷启动自动连接与回前台 nudge 在原生页生效。
- **设置与模型**（`NativeSettingsScreens.kt`）：全屏设置 + 横向 tabs（账号与余额/通用设置/模型/Agent 预设/AnySearch 按可用性显示）；账号 OAuth（浏览器+轮询+取消）/退出确认/余额与充值/用量链接；通用设置写回（语言/外观/字号/默认权限/步骤展示/收起时机/折叠回复/性能用量/忙时 Enter/可选开关，revision+冲突重读）；模型 provider 列表（已登录/未配置/自定义）、API Key 编辑/清除、删除自定义 provider、添加占位；Agent 预设卡片/设默认/帮助/配置查看；AnySearch Key 与 verify/status。凭据只写不回显、不落日志。
- **文件/交付物**（`NativeFilesScreens.kt`/`NativeFileStore.kt`，`file_paths.xml` 仅暴露 `cache/shared/`）：根目录传会话工作区绝对路径（列目录要求非空 path）、子目录相对路径、路径头/返回上级/刷新/搜索（去抖+高亮+truncated 提示）；目录优先、隐藏项提示、彩色类型 sheet；文本/代码/MD 纯文本预览（分页/选中复制）、图片预览（`/api/file` 下载后解码）、二进制保存/分享/打开方式；保存到 Downloads（MediaStore API29+ / 旧版应用目录）、FileProvider 分享；聊天 `deliverables/presented` 使用 `NativeDeliverablesSection`（单/两列、>4 折叠、预览/保存/分享）。
- **抽屉/归档/搜索**（`NativeSessionDrawer.kt`）：品牌/新会话/插件占位/自动化任务/更多/工作区树/搜索/视图选项（按工作区/按工作区树/单列表；手动排序占位/最近更新；隐藏已归档/全部对话/仅显示已归档）；会话行（状态点/spinner/置灰归档、标题单行、仅 `…` 菜单以对齐 web）、会话菜单（置顶/重命名/标为未读/分叉/复制 Session ID/归档/取消归档）、活动会话「停止并归档」确认（解析 `workspace/session-active` details.activity）、归档成功 6s 撤销 toast、归档行不可打开提示、只显示 5 条 + 展开其余 N、搜索/过滤/骨架/错误重试。
- **终端**（`NativeTerminalScreens.kt`/`NativeTerminalState.kt`；`build.gradle.kts` 新增 `com.github.termux.termux-app:terminal-emulator:0.118.1` 并排除 `libtermux.so`）：多 tab（`>_ bash`、关闭、+、长按重命名、横向滚动）、开始页/Shell 选择、挂载 `terminal/list` 恢复、`terminal/create|attach|close|rename` 双向流（`DshStream.sendItem` 发送 write/resize；sequence/ack/inputWindow 流控；断线重连不重放输入）；Termux emulator 纯 Java VT + Compose Canvas（SGR 16/256/truecolor、粗体/斜体/下划线/反显、scrollback/备用屏/宽字符/组合字符、光标块/线、OSC 颜色）；隐藏输入框 + IME/硬件键/附加键栏（Ctrl 粘滞、方向/Home/End/PgUp/PgDn、粘贴）；状态条中文文案；许可证 `assets/licenses/Termux-terminal-emulator-Apache-2.0.txt`。
- **Jobs / 自动化任务**（`NativeJobsAutomation.kt`）：会话面板「后台任务」（`job/list` 流、行状态/耗时、两击停止 armed 4s + `job/kill` + already-finished/失败、展开 `job/follow` 输出（chunks/next/lossy/gapBefore、200k 上限、自动续传、复制）；全屏自动化任务页（`schedule/catalog`、四筛选、搜索、列表摘要/时区、新建 split（手动/会话中创建）、详情编辑（名称/内容/执行位置/重复仅一次/每 N 分/时/每天/每周/每月/自定义 RRULE+Cron/时间/时区/关联会话）、保存 create/edit（只提交变更字段+expectedUpdatedAt）、暂停/恢复、立即运行、删除确认、运行记录、错误码中文映射。不写本地猜测的下一次时间（用 Host scheduledAt/deliveryFloorEndsAt）。
- **Rust**（`rust/dsh-core/src/dsh.rs`）：`DshStream::send_item`（terminal 上行）、`DshClient::rpc_envelope`（保留 error.details）、`DshClient::download_file`（`GET /api/file?path&v`，Cookie，同源 302 一次，.part 写入后 rename；保留 HTTP 401/403）；绑定已 `gen-rust-bindings.sh` 重新生成；`cargo test -p dsh-core --locked` 通过。
- **WebView 移除/启动**（见上条 + 本轮收尾）：删除旧 `NativeClientActivity` 网页按钮/旧深色 UI、`DshApp.PREF_OPEN_NATIVE/EXTRA_OPEN_WEB`、`HarnessEventsClient` pageBusy 引用；`file_paths.xml` 去掉 capture；诊断页挂 root；冷启动 auto-connect 已验证；原生页 onResume nudge + syncEvents；token 为空时 ensureClient 自动刷新重试。
- **验证**：`:app:compileDebugKotlin` BUILD SUCCESSFUL；`:app:testDebugUnitTest` 通过（含 ConnectDecisions/StartupDecision/Ssh*/NativeCardUiTest）；`:app:recordRoborazziDebug` 重新录制浅色审批/提问卡片（`android/app/src/test/screenshots/{approval,question}_card.png`）；模拟器（dsh-test x86_64 + test sshd 127.0.0.1:2222 + adb reverse）验证：冷启动 auto-connect → Hero（默认工作区/PTC 模式/模型标识）、抽屉（真实会话/运行 spinner/视图选项/会话菜单）、设置（账号余额/通用/模型/预设）、文件（根目录→repo→README 预览→保存到 Downloads/DSH Handheld）、终端（新建 bash→ls 彩色输出+键盘/附加键栏）、Jobs（后台任务列表→展开 follow）、自动化任务（列表/详情/编辑表单）；未发送新 prompt、未改归档/重命名/设置写回等真实数据（保护用户会话与配置）。

### 已知缺口 / 后续
- 会话删除：用户已确认**不做**；仅保留归档/取消归档（可逆）。
- 终端：见下方「Termux 参考增强」；已补 retain/watch、文件 tab、选区复制粘贴、光标闪烁、Alt、惯性滚动、捏合字号；仍缺 Agent 终端 handBack/徽标/沙箱提示、watch 自动打开外部终端、选择手柄/URL 打开/鼠标上报/括号粘贴；自动重连 3 次后需手动；双指缩放/惯性滚动待真机多点触控验证。
- 设置：provider 完整 CRUD/baseURL/协议、远程连接、快捷键、AnySearch 路由切换未做；次要通用项裁剪；OAuth 回调依赖 loopback 隧道 origin。
- 文件：Markdown 纯文本、PDF/Office 不内嵌渲染、无新建/重命名/删除/自动刷新、图片无缩放；交付物/改动文件仅支持 presented 文件，未接 `/api/changes.summary|diff`。
- Jobs/自动化：外部改动的实时推送未接（进入/返回/重试时重拉）；运行记录只取首 20 条；复杂 RRULE/Cron 本地只做基础结构校验；编辑时 target 的 cwd/agentPreset 不暴露。
- UI：语音输入按钮未显示（按用户多选未选语音）；插件市场/更多为占位说明；官方字标未替换（仍鲸鱼+文字）；部分窄屏 360dp 模型标签会省略；聊天工具行未按 web 过程分组折叠（transcriptView=完全展开时接近）。
- 测试：仅审批/提问卡有 Roborazzi golden 与交互单测；设置/文件/终端/抽屉/自动化/壳层尚无 Robolectric 截图/交互测试；真机全面回归（尤其终端 IME、旋转、断线重连、滚动性能）待做。

## 落地记录：终端参考 Termux 增强（2026-12-18，feat/terminal-termux-reference）

> 用户指示「终端参考 termux」：保留 web 对齐的多 tab/右栏结构，按 Termux 的终端交互与可靠性补齐。

### 已完成
- **选区/复制粘贴（Termux 式）**：长按终端先选整词（空白/符号格单格），拖动扩展（左拖固定词尾、右拖固定词头；跨行；宽字符整格）；蓝色选区高亮；顶部操作条「复制 / 粘贴 / 全选 / 取消」；复制后提示「已复制 N 个字符」并清选区；轻点有选区时先取消选区。纯逻辑抽出 `NativeTerminalSelection.kt`（rowCells/selectedText/wordSelectionAt/selectAll/adjustSelection）并用 JVM 单测覆盖宽字符/换行/反向选区。
- **隐藏输入修复（重要）**：原 sentinel 每次输入后重置，快速键入（IME/ADB）产生前缀重复（`echo ok` 变 `echhoho ook`），且清空后软键盘退格无法删除粘贴文本。改为「哨兵 + 持久缓冲 + 差异计算」：`NativeTerminalInput.kt` 的 `terminalInputDelta`/`terminalInputAction` 只发送与上一缓冲的差异；删除哨兵（空输入框退格）时额外发一个 DEL 并恢复哨兵；输入法替换/清空自动补哨兵；回车/功能键/粘贴后重置/压缩缓冲。`NativeTerminalInputTest` 7 项通过；模拟器验证 `echo ok`→`ok`、软键盘退格 `abc`→`a`、粘贴后软键盘退格可删。
- **附加键栏参考 Termux**：`Esc / Ctrl / Alt / Tab / ^C / ←↑↓→ / Home / End / PgUp / PgDn / 粘贴`；Alt 粘滞（下一输入字符前加 ESC；硬件 Alt+字符同样支持），`Alt+b` 在 bash 中移动光标并插入验证 (`foo bar`→`foo Xbar`)。
- **光标闪烁**：约 530ms 翻转；选区激活时隐藏；图像差分验证交替出现。
- **惯性滚动**：拖拽结束按平滑速度衰减滚动（16ms 步进，遇边界停止；新拖动取消）。
- **双指捏合字号**：`fontSizeSp` 9–22sp（`terminal_font_size_sp` 持久化），TerminalMetrics/网格随之重算并 fit；单指手势已回归，多点触控未做自动化验证。
- **「文件」tab**：终端 strip 左侧常驻「文件」入口（`onOpenFiles`），开始页保留「工作区文件」卡。
- **会话可靠性**：`terminal/retain` 流在终端运行期间持有（防 Host 无人值守回收；失败退避重试、卸载/关闭释放）；`terminal/watch` 流同步 Host 端终端集合（更新现有 tab 标题/状态/退出；外部关闭的 tab 进入 MissingTerminal；watch 失败静默退避，不影响 attach）。修复/验证期间关闭 4 个测试终端 tab 成功（会走 watch/closing 协同）。
- **测试**：`NativeTerminalSelectionTest` 6 项、`NativeTerminalInputTest` 7 项通过；`:app:testDebugUnitTest` / `:app:verifyRoborazziDebug` 通过。模拟器走查：新建/恢复终端、长按选词、拖动跨行选区、复制 20 字符、粘贴、粘贴后软键盘退格、Alt+b、光标闪烁、`seq 1 80` 滚动、文件 tab、关闭全部 tab。
- 文档：README / known-issues / 本计划更新；保留既有许可证（Termux terminal-emulator Apache-2.0）。

### 仍缺 / 后续
- Agent 终端交还（`terminal/handBack`、`Agent`/`沙箱` 徽标、`agentReleased`）；
- `terminal/watch` 不自动打开外部新建终端；外部重命名/关闭的同步已实现但未做自动化测试；
- 文本选择无独立手柄/放大镜；URL 长按打开、鼠标上报、括号粘贴、光标形状/闪烁偏好、Termux 会话抽屉（改为保留 web 多 tab + 抽屉由全局左栏承担）；
- 双指缩放/惯性滚动仅编译与单指回归；`retain` 的空闲回收（默认 2h）未实测；watch/retain 失败仅静默重试。

## 落地记录：会话页对齐手机 web（2026-12-18，feat/chat-page-web-parity）

> 用户反馈真机「会话页面还是不一样」。对照当前 dsh web 移动端（含运行中会话）逐项对齐会话页；保留既有右侧面板/抽屉/审批提问卡。

### 已完成
- **结构**：顶栏（后台任务 pill 显示活动 job 数）、视图 tabs「对话 / 轨迹 / …」+ 蓝色下划线 + 分隔线。
- **数据模型**（新增 `NativeChatModel.kt`）：把 `session/follow` snapshot 记录、实时 `event` 与 `projections` 折叠为行/统计/轨迹；Turn 头、用户气泡、上下文注入、折叠思考、工具根（`run_code` 根标题按子调用活动或 description；直连工具按工具标签；`×N`）、PTC 子调用（`tool/ptc-dispatch-start` / `tool/ptc-dispatch` 关联根调用，成功/失败/输出合并）、`tool/call|result` 合并、deliverables、compaction 占位、job 计数；不再把 `tool-call` 块拼进助手正文（原 `[调用 run_code]` 泄漏消除）。
- **渲染**（重写 `NativeMobileChat.kt`）：
  - Turn 头「已完成，用时 1分2秒」/「已停止」/「处理失败」，仅结束后显示并位于用户消息之后、过程行之前；
  - 过程行单行 24–28dp：图标 + 标题 + 点分隔 + 摘要省略 + 计数/运行 spinner/失败；根工具默认展开「# 源代码」（run_code 直接显示代码）+「结果/读取」及 PTC 子调用；子调用点击展开参数/输出；嵌套行有左侧引导线与 22/34dp 缩进；
  - 助手 Markdown + 操作行（复制、点赞/点踩图标（提示「消息反馈暂未接入」）、仅已完成 Turn 最后一条回答显示分支、`用量 N tok`、时间）；用户气泡右侧 + 时间/复制；
  - 运行中「深度求索中，用时 1小时23分10秒 …」实时计时（`runningTurnStart` 优先 turn/start，回退 `sessionListMetadata.lastPromptAt`）；
  - 底部统计条来自 snapshot `projections`：sessionStats（轮/步/decode token/ms 算 tok/s）、tokenUsage（总 token/缓存命中）、contextPressure（占比），实时事件增量；格式与 web 一致（517 / 41.7K / 121K / 923M；时长 1分2秒）；
  - **轨迹 tab（简化版）**：轮次分隔、上下文/思考/工具根/子调用行（紫 sparkle / 琥珀 wrench 着色图标、`# run_code`/子调用名、摘要、`→` 结果预览、展开详情）、轮次/调用/子调用开关、带图标搜索框、加载更早历史；不含 web 的时长/token 条带与滚动定位；
  - 自动贴底：初次打开等 LazyColumn 布局后跳到底部；新事件到达且用户贴底时即时跟随；上翻时不强拉；加载更早不跳底；
  - composer 对齐：模型名+effort（修复 catalog `reasoning.efforts` 为对象数组的解析，默认/会话 effort 显示名；聊天页隐藏 badge；Hero 保留 badge）、紧凑尺寸（24dp 圆角、32dp /发送、30dp 麦克风占位、点按提示语音暂未支持）、会话页每 6dp 边距；模型标签 13→12sp 后完整显示 `DeepSeek V4.1 Flash (latest) High`。
- **模型元数据**：snapshot `modelSelection` + 最新 `request/header` config（provider/model/reasoningEffort）回调根壳更新 `MobileModelChoice`，修复真机之前显示错误模型（1214 badge / 无 effort）。
- **测试**：`NativeChatModelTest` 7 项；`:app:testDebugUnitTest` / `:app:verifyRoborazziDebug` / `:app:assembleDebug` 通过。真机覆盖安装验证见 known-issues。

### 仍缺 / 后续
- 消息反馈（点赞/点踩）未接 `messageFeedback/*`，仅占位提示；
- 空会话仍渲染 tabs + 鲸鱼空态，未做成 web Hero；分支仍为会话级 fork（不按消息 seq 精确切）；
- 轨迹缺少时长/token 条带、滚动定位与 web 的完整筛选维度；未记录本地消息级展开状态持久化；
- 旧窗口不含 `turn/start` 时 Turn 头只有「已完成」无用时（可考虑自动加载前一页或请求带 turnWindow）；
- 未对用户真实会话执行归档/重命名/分叉/设置写回；未测试旋转、深浅主题、加载更早后的统计一致性、轨迹搜索输入中文。

## 追加：本地模拟器验证与 Hero 默认 effort 修复（2026-12-18）

- 在 AVD `dsh-test`（x86_64 / Android 15）用 x86_64 构建安装验证会话页（与真机深色互补，模拟器为浅色主题）：
  - 对话页底部跟随、运行中用时、统计条、PTC 嵌套过程行、上下文/思考展开、用户浅蓝气泡、操作行；
  - 上翻阅读时新事件到达不跳底（步数 2040→2041 视图保持）；
  - 轨迹 tab 搜索 `bash`、`调用` 开关、加载更早（311 条 → 59 行/118 轨迹项，统计不重置）；
  - composer 输入/退格/键盘避让（未发送）；`loadOlder` 调试日志确认后移除。
- 发现并修复：Hero 默认模型不显示推理等级。根因：`models/catalog.default` 无 `reasoningEffort`，而模型声明了 `reasoning.defaultEffort: "high"`；修复为回退 `defaultEffort` + 展示名，Hero 现显示 `DeepSeek V4.1 Flash (latest) High`。
- 仍未在模拟器点验：点赞/点踩 toast、分支（避免真实分叉）、归档/重命名、旋转、对话页加载更早后的定位；未加 Compose 交互自动化测试。

## 追加：打开会话默认落到底部（2026-12-19）

用户反馈「打开会话不是默认到最底部吗？」。复现与修复：
- 根因 A：会话切换时 rememberLazyListState 没按 sessionId 重建，沿用上一个会话的滚动位置；修复：根壳 key(session.sessionId) 包裹 NativeMobileChatScreen，整页状态按会话重建。
- 根因 B：scrollToItem(last) 面对超长 Markdown 行（如 Victory 39699 长回答，单行 2378px 超过一屏）先按预估行高布局，canScrollForward 短暂为 false；待真实行高重排后内容继续向下，原先只等 2 帧/单次检查会停在回答中段。修复：首次 snapshot 无条件滚底；chatAtBottom() 改为「尾部 spacer 可见」判断（避免长行内滚动误判贴底）；事件追加前先记录是否贴底再决定跟随；scrollToItem(tail) 后等待最多 20 帧暴露可滚动空间，再用 canScrollForward + scrollBy 循环校正到真正底部；回连 snapshot 仅在原本贴底时滚底。
- 模拟器验证（AVD dsh-test x86_64 / Android 15，浅色）：Mobile 运行中会话打开/切回落到底部（运行中计时/停止键可见）；Victory 长回答打开后停在最终回答末尾与操作行（用量 144K tok 09:00）；上翻阅读时新事件到达（2095→2096 步、999M→1000M tok）视图不跳；切走再切回后新事件继续贴底跟随（2098 步、1001M tok）。
- 说明：在已打开会话上再次点同一会话行不会重置滚动位置；切换会话/重新打开才会滚到底部。


## 追加：键盘弹出不再遮挡最底部会话（2026-12-19）

用户反馈「键盘弹出会挡住最底部的会话」。
- 根因：IME 弹出使聊天页高度收缩，列表仍按旧视口位置渲染，尾部消息/运行中行被挤到 composer/键盘下方；此前自动跟随只在 snapshot/新事件/会话切换时触发，未响应 IME inset 变化。
- 修复：会话页读取 WindowInsets.ime.getBottom；LaunchedEffect(imeBottom, chatView) 在 ime>0 且处于「对话」tab 时递增 forceScrollTick（覆盖键盘弹出动画逐帧增高、候选栏高度变化、带键盘切回对话）；统一走现有滚底链路（首次/强制滚底 + 等真实行高 + canScrollForward/scrollBy 校正）。键盘高度不变时新事件仍按 chatAtBottom() 决定是否跟随，上翻阅读不被强拉。
- 模拟器验证（AVD dsh-test x86_64 / Android 15，浅色）：运行中 Mobile 会话弹出键盘后，深度求索中计时行、停止键、统计条均在键盘上方可见；已完成 Victory 会话弹出键盘后，最终回答末尾与操作行（用量 144K tok 09:00）完整可见；收起键盘后仍停在底部且无崩溃。


## 追加：动画/键盘卡顿优化与 web 动画对齐（2026-12-19）

用户反馈「这个动画效果有点卡，还有其他地方 web 端的动画有差距」。
- 卡顿根因：① IME inset 逐帧变化在会话页顶层读取，键盘动画期间整页（含 LazyColumn）每帧重组；② `forceScrollTick` 每帧自增反复取消/重启滚底 effect；③ 运行中计时 `nowMs` 放在页面顶层，每秒整页重组。
- 优化：独立 `ChatImeScrollBridge` 仅在自身 scope 读取 WindowInsets.ime 并合并为「打开即滚底 + 140ms 稳定后校正」两次触发；`ChatRunningRow` 内持有计时/无限动画；滚动 effect 只响应 force/lastRowKey 等必要 key。
- web 动画对齐：1300ms shimmer（延迟 300ms 的扫光）用于运行中文案与运行中工具根/子调用标题摘要；web `RunningWhaleTail` 轮廓 + 呼吸动画替换通用 spinner；`animateContentSize(160ms, FastOutSlowInEasing)` 用于上下文/思考/工具根/源代码/子调用/结果/轨迹行展开折叠；tab 文本与下划线 140ms 颜色过渡；右侧面板与后台任务面板 240ms 从右滑入/220ms 滑出；会话菜单/视图菜单/重命名/确认/选择器/附件菜单/文件预览/自动化弹窗 160ms 淡入（绘制阶段 alpha，不触发重组）。
- 模拟器验证（AVD dsh-test x86_64 / Android 15 浅色）：键盘弹出 2s gfxinfo `132 frames / 1 janky (0.76%) / 0 missed vsync / 0 slow UI thread`，95th 26ms，99th 34ms；运行行鲸尾+shimmer 前后 0.45s 帧差 6318 像素；键盘开/收底部保持；右侧面板/后台任务面板滑入退出、菜单淡入、轨迹/对话切换正常无崩溃。
- 仍缺：菜单/弹层退场动画、设置/自动化全屏页与右栏 tab 切换转场、轨迹额外转场、自动跟随/回到底部平滑动画与回到底部按钮；未做 Compose 动画自动化测试。


## 追加：按用户要求移除轨迹视图 + 不做状态栏退避（2026-12-19）

用户指示：「不需要看轨迹，不需要状态栏退避」。这是对 2026-12-18/19 web 对齐方案的两处明确裁剪：
- **移除轨迹**：会话页删掉「轨迹」视图、整条「对话 / 轨迹 / …」视图 tabs（仅剩对话时不保留空 tab 栏）与视图 `…` 菜单；模型 `NativeChatModel.kt` 删除 `ChatTrajectoryKind`/`ChatTrajectoryItem`/`ChatState.trajectory` 及累积索引；`NativeChatModelTest` 删除轨迹断言（其余 7 项保留）。历史分页仍按 `olderRows` 前插行，不再拼轨迹。
- **不做状态栏退避**：`NativeClientActivity` 增加与连接屏一致的 `applyImmersive()`（`WindowCompat.setDecorFitsSystemWindows(false)` + 隐藏 statusBars/navigationBars + `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` + 传统 systemUiVisibility 兜底，`onWindowFocusChanged` 恢复）；根壳 `Box` 的 inset padding 由 `safeDrawing` 改为 `safeDrawing.only(Horizontal + Bottom)`，顶部不再为状态栏留白，仍保留键盘 IME/底部避让。
- 模拟器验证（AVD dsh-test x86_64 Android 15 浅色）：Hero/抽屉/会话页顶栏贴近屏幕上沿（无状态栏带、无系统栏图标）；会话页无 tabs/轨迹，标题栏下直接是对话；底部运行中行/停止键/统计条/composer 正常；键盘弹出时运行中行/停止键/统计条仍在键盘上方、收起后无崩溃。顶栏按钮坐标变为 y≈65（原 ~160），抽屉内会话首行约 y≈1070。
- 遗留：其余页面（设置/自动化/文件预览等）如仍使用 `WindowInsets.safeDrawing` 全量 padding，可能仍保留顶部/底部安全区；当前仅根壳与连接屏按需求去掉状态栏退避。


## 追加：Slash 指令调用（2026-12-19）

用户反馈「没办法调用指令？」——此前只有 placeholder 提示，缺少 `/` 菜单与执行链路。
- 协议：`commands/list` 拉取当前会话 Agent 的指令目录；`commands/execute` 执行完整行（`agentId`/`line`/`submittedAttachments`），返回值 `{commandId,result{kind,text}}` 或 null。服务端 `parseCommand` 只接受规范英文名 `/^\/[a-z][a-z0-9_-]*/`，因此中文输入（`/目标`）在客户端映射为规范行（`/goal`）再发送。
- 模型：`ChatRowKind.Command` + `command/run`/`command/done` 按 `commandId` 配对折叠（快照与实时、只有 done 的兜底）；中文标签/token/描述映射（目标/计划/反馈/压缩/权限/导出），自定义指令原名；`chatCommandInvocation` 解析中文/英文 token、保留参数、无 input 指令带参数/未知指令回退普通消息；`NativeChatModelTest` 9 项。
- UI：输入 `/` 弹出可过滤指令面板；`+` 菜单分「添加」「指令」两区；带参数指令插入 `/本地化token ` 并把光标放到末尾（`MobTextField` 改用 `TextFieldValue`）；无参数指令选中即执行；附件仅随声明接受的指令上传，否则提示并保留草稿；`/目标` 等生命周期渲染为对话卡片（运行中/完成/失败、结果文本、参数展开）。placeholder 去掉未实现的 `@ 文件或对话`。
- 验证（AVD dsh-test x86_64 Android 15 深色）：`/` 面板、过滤 `/export`→下载日志、`+` 菜单两区；`/目标` 选中后补 `pause` → 光标正确 → 服务端执行 `/goal pause` 并返回错误卡片、草稿保留；`/export` 执行成功；无崩溃。
- 未做/限制：`/compact`、`/feedback`、`/permission`、`/plan` 未在现有用户会话执行；带附件指令未点验；`@` 引用未实现；`/export` ZIP 下载未接；`/permission` 无预设弹层；未监听 `commands/change`；无 Compose 交互测试。

## 追加：发送与排队对齐 Web（2026-12-20，fix/chat-send-parity）

用户反馈「发送对话和 web 端不一样」并要求检查日志。此前 native 忽略 `ui-conversation.busyEnter`（永远 queue）、不解析 inbox、没有队列条/编辑/删除/插话/pending 插话气泡；旧诊断日志另见 401 并发重复换票与后台隧道重连噪音。

- **发送模式**：`NativeClientActivity.loadBusyEnterMode()`（`settings/describe` 的 ui-conversation.busyEnter）；`resolvePromptMode` 对齐 web resolveSubmitMode(enter)；`sendPrompt/sendPromptContent` 透传 mode；发送按钮 busy 文案「排队发送/插话发送」；`MobileBootstrap` 也带 busyEnter，设置关闭刷新后聊天页同步更新。
- **inbox/队列 UI**：`NativeChatModel` 解析 snapshot projections.inbox + 实时 `agent/inbox/spliced`；`ChatState.queuedInputs/pendingSteering`；`NativeChatQueueDock.kt` 对齐 web QueueDock（单条/折叠多条、编辑纯文本、删除、插话发送 → `session/updateQueue` with request 包装）；next-step 用户消息显示为 pending 用户气泡（durable user/message 到达后按 message id 去重）；发送/队列操作后 `session/projections` 对账兜底。
- **日志/401**：sendNow/queueUpdate 写无正文诊断日志；`NativeClientActivity` 增加 `clientEpoch` 401 single-flight（并发 401 只一次换票/重建）。
- **验证**：`NativeChatQueueTest` 6 项；全量 127 项测试、verify、assemble、comments check 通过；AVD scratch 会话实机验证运行中发送→排队条→编辑/插话→pending 气泡→下一轮消费；busyEnter=steer 完整发送、本地乐观队列行、后台重连噪音与 401 并发未实机覆盖（见 known-issues）。


## 追加：连接页与连接逻辑重新设计（2026-12-19，feat/connect-redesign）

用户提出「重新设计连接页面和逻辑」。经检查旧连接屏是仅存的黑白色 View 页面（MainActivity 约 1900 行 View 代码 + HostSwitcher 约 740 行自绘弹层/进度层 + UiKit），连接状态散布在 Activity 多个布尔/相位字段；保留 SSH 隧道、密码/私钥、多主机、自动重试与 Rust/DshApp 所有权，整体重做为现代 Compose 页面 + 单一状态机。

- **页面**：`NativeConnectScreen.kt`（Header、HeroCard、HostCard、FormCard、BottomActions）+ `NativeConnectOverlays.kt`（HostPickerModal、PreferencesModal、删除/重置确认、DiagnosticsOverlay）；复用 `DshMobileTheme` 与 `DshMobileComponents`（跟随系统浅/深色），无黑白色旧控件。
- **模型/控制器**：`ConnectModels.kt`（ConnectPhase/ConnectForm/校验+互转+凭据合并/isHostReady/主次动作/文案/状态）、`ConnectController.kt`（唯一 ConnectUiState、协程拨号与 token、attempt 代数、重试 ticker、主机探针与 HostHealth、通知/自动连接偏好、诊断/诊断文本收集、返回键处理）、`ConnectActions.kt`（无状态回调）。`MainActivity` 改为 ComponentActivity + Compose，只保留窗口/生命周期/文件与权限/剪贴板/诊断文本/启动返回。
- **行为变更**：主机弹层选中另一台不自动连；编辑表单展开时已连接主按钮为「保存并连接」；新增显式「保存」、删除确认、停止自动重试、取消连接、重试期间编辑即停旧自动重试；自动连接改为显式偏好（缺省 true，取消/断开/删除不再改写）；旧 `url` 迁移为偏好；通知权限流程；移除 `HostSwitcher.kt`/`UiKit.kt`/旧 `ConnectDecisions` 交互决策。
- **测试/验证**：`ConnectModelsTest` 12 项 + `NativeConnectScreenshotTest` 12 项/12 基线；全量 112 项测试、verify、assemble、comments check 通过；AVD 实机验证自动连接/断开/失败→停止重试→重连/自动重试成功/主机切换/清测添加保存删除/设置开关与权限/诊断，详见 known-issues。
- **后续**：初始失败自动重试仍由 Kotlin DshApp 持有（迁 Rust TunnelPolicy 仍为设计债）；真机补回归取消挂起拨号、Reconnecting supervisor 路径、权限拒绝/私钥导入/删空主机等。


## 追加：图片预览去掉底栏三按钮（2026-12-19，fix/image-preview-actions）

用户反馈「打开图片不要下面的三个按钮」。PR #58 已将 Markdown/附件/工具图片改为纯 lightbox（无底栏按钮）；本轮补齐文件预览（`NativeFilePreviewDialog`）中的图片类型：

- `NativeFilePreviewContent` 在 `kind == PreviewKind.IMAGE` 时不渲染 `PreviewActionBar`（保存/分享/打开方式）与操作反馈状态行；标题栏（返回/重载/文件名/「图片 · 大小」）和 Bitmap 展示不变；文本/代码/Markdown/二进制/加载失败预览的底栏保持原样。
- 测试：`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 全过（99 项单测不变）。
- 模拟器：工作区文件搜索 `cot_reasoning_light.png` → 打开图片预览，确认底部无保存/分享/打开方式；README 预览（Markdown 文件）仍有底栏三按钮，无崩溃。
- 手机 `100.69.165.113:35911` 仍连接超时，PR #58/#59 未安装；等设备上线后补装。


## 追加：Markdown 图片展示对齐 Web imageButton/ImageLightbox（2026-12-19，fix/markdown-images-parity）

用户确认「web 图片有两种展示方式」后要求对齐；在上一轮 `fix/markdown-images` 之上补齐三处：

- **共享 lightbox**：`NativeChatComponents.ImageLightboxDialog(bitmap, alt, loading, onDismiss)` 从 `ChatImageLightbox` 抽出；Markdown 图片（组图与内联）点击不再走文件预览，而是全屏暗遮罩 + Fit + 右上关闭（`图片预览`/`关闭图片预览`），无保存/分享/打开方式；`MarkdownImageContext` 改为 `onOpenImage`，`NativeMobileChatScreen` 持有 `MarkdownLightboxImage?` 并在尾部渲染 Dialog；附件/工具图片继续复用；图片文件链接仍 `NativeFilePreviewDialog`，URL 仍浏览器。
- **多图行内换行**：`splitMarkdownImageGroups` + `MarkdownSegment.Text/Images` 取代 `normalizeMarkdownImages`；纯图片行/同行多图成组，代码围栏、缩进、内联图与普通文本保留文本段；`MobileMarkdown` 在含图片组时按顺序拆成 Column（文本段 `MobileMarkdownBlock`，图片组 `MarkdownImageGroup`，段距 16dp/紧凑 4dp）；`MarkdownImageGroup` 用 FlowRow（水平 4dp；换行 16dp/紧凑 4dp），单张上限 360dp 高、640dp/内容列宽、圆角 12dp、点击 lightbox（1080×2400 → 162×360dp，并排两张、第三张换行）。
- **失败/alt 回退**：图片组加载失败或不支持协议（`data:`/`dsh-resource://`）显示「图片无法预览 · alt」斜体 tertiary；无 `imageContext` 时退回 alt 斜体文本（空 alt 用 destination）；标签对齐 web locale（图片预览/图片无法预览/关闭图片预览）。
- **测试**：`NativeMarkdownImagesTest` 6 项；新增 `NativeMarkdownImagesScreenshotTest` 2 项/2 基线（`markdown_images_light/dark.png`，有上下文失败回退 + 无上下文紧凑 alt 回退）；全量 99 项单测、golden verify、assemble、comments check 通过。
- **模拟器**：当前会话加载更早历史后滚到「截图」段：三张图行内换行布局正确；点击首图纯 lightbox（无文件工具栏、关闭 X、返回关闭）正常；无崩溃。
- **限制**：文字行内内联图片无失败 alt 回退、包在链接内也开 lightbox；不缓存；无桌面拖拽/缩放；空 alt 失败显示路径。


## 追加：会话页 Markdown 截图/图片渲染（2026-12-19，fix/markdown-images）

用户反馈「会话页面看不见当前会话的截图」。web 通过 `pathImages` 把 Markdown 本地文件改写为图片并在消息内渲染/预览；原生 Mikepenz 默认 `NoOpImageTransformerImpl` 把 `![alt](path)` 丢弃，且连续图片行同处一段落时行内占位裁切。

- 新增 `NativeMarkdownImages.kt`：`MarkdownImageContext`、`markdownImageSource`（HTTP(S) 保留；`file://` 去前缀；本地 `/tmp`、`~/`、相对会话工作区路径解析）、`DshMarkdownImageTransformer`（@Composable transform 异步加载 Host 文件/URL 为 BitmapPainter；失败返回 null）、`placeholderConfig` 对齐 web max-height 360px/列宽（1080×2400 截图显示 162×360dp）、点击文件→全屏预览/URL→浏览器；`normalizeMarkdownImages` 在代码围栏外拆分连续/同行纯图片为独立段落（缩进代码/内联图片/普通文本不动）。
- `NativeClientActivity.loadMarkdownImage(sessionId, link)`：本地路径走 `workspaceFiles/stat` + `downloadFile`（32MB 上限，临时缓存文件解码后删除）；HTTP(S) 用 URLConnection（8s/15s 超时）。
- 接入：`MobileMarkdown(imageContext)` → `imageTransformer`；`ChatAssistantRow` / `ChatReasoningRow`（原文/紧凑/译文）接收 `MarkdownImageContext`（activity/sessionId/cwd/home/预览与 URL 回调）；`NativeMobileChatScreen` 用 `remember` 创建并复用；点击预览复用 `toolPreviewPath` → `NativeFilePreviewDialog`。
- 测试/验证：`NativeMarkdownImagesTest` 5 项；全量单测 96 项、golden verify、assemble、comments check 通过；AVD 深色当前会话滚动到「截图」：3 张 `/tmp/cot-*.png` 完整显示（360dp 高，纵向独立段落），点击首图打开 350.2KB 文件预览；无崩溃。未新增 Roborazzi 图片基线（依赖 Host 文件加载）。
- 限制：内联在文字段落中的多图仍受行内占位约束；加载失败无 alt 回退；不落本地缓存，重进消息会重新拉取；不支持 `data:`/附件 ID/`dsh-resource://` 等特殊协议；翻译不重写图片链接。


## 追加：思考过程机器翻译（2026-12-19，feat/cot-translation）

用户反馈「没有思考过程机器翻译功能」，且 web profile 已装载并启用 `@deepseek-ai/dsh-experimental-cot-translation-bundle`（translator + client-ui-cot-translation）。原生按 web 试用同一 Host 能力：

- **协议**：`NativeClientActivity.cotTranslationLimits()` 调 `cotTranslation/limits`（`{}`）解析 `{maxTextChars, preferences:{provider,targetLanguage}, availableProviders}`；`cotTranslationTranslate(sessionId, config, text)` 调 `cotTranslation/translate`，参数 `{request:{provider, targetLanguage, text, sessionId}}`，`auto` 在原生中文界面解析为 `zh`；结果从 result.value JSON 字符串解码。bundle 未启用/limits 失败时隐藏工具栏与设置项。
- **翻译语义**：`NativeCotTranslation.kt` 移植 web `reasoningFragments`（段落按空行、长段按 maxTextChars/空白/UTF-16 代理对切分，保留空白；running 尾段不译）；`ChatReasoningRow` 展开后串行翻译缺失片段，逐段更新译文并保留缓存；折叠取消协程/清空本地缓存（Host 持久缓存重新展开复用）；失败显示原文+重试，重试只请求未缓存片段；查看原文/查看译文互切。
- **排版**：`MobileMarkdown(compact=true)` 对齐 web `MarkdownText variant=compact`（13/20 tertiary、标题 600、块距 4、列表缩进 16、引用左 8、行内代码/代码块/链接 token）；展开思考正文始终使用紧凑 Markdown（启用翻译时译文/原文共用）。
- **工具栏**：`ReasoningTranslationToolbar` 对齐 web TranslationBody——查看原文/查看译文（failed 禁用）、14dp spinner、失败文案「翻译暂不可用，已显示原文」、重试；置于思考正文上方，正文左缩进 22dp。
- **设置**：原生设置 → 通用 → 会话偏好新增「思考过程机器翻译」（服务来自 availableProviders）与「思考翻译目标语言」（auto/zh/en/ja + 当前自定义值），写回 `settings/mutate` 的 `cot-translation` 命名空间并刷新 limits。顺带修复 `NativeSettingsState.performWrite` 对 `rpcRaw` 返回 namespace view 的解析（之前写回生效但提示失败且不刷新状态），兼容旧 envelope 与 conflict 重试。
- **测试/验证**：`NativeCotTranslationTest` 5 项 + `NativeCotTranslationScreenshotTest` 2 项/2 基线（cot_reasoning_light/dark.png；pending spinner 不入基线）；全量单测/golden/assemble/comments check 通过。AVD 复验：展开思考→spinner→中文译文→查看原文/查看译文切换；另一思考行译文（含代码块）；设置页服务 Bing/目标 auto，写 zh 成功并恢复 auto，Host cordis.patch.yml 恢复默认；无崩溃。
- **限制/未做**：Web 插件页的启停、完整隐私/付费说明、自定义语言代码输入未搬进原生（引导 Web 插件页）；原生日志未带 AbortSignal（折叠后 Host 可能继续完成请求）；推理行非流式，未做 running 前缀增量翻译；失败+重试路径未强制触发验证；Google/Bing 可达性取决于 Host 网络；翻译可能改写 Markdown/代码（与 web 相同）。


## 追加：工具调用行对齐 Web（2026-12-19，feat/tool-call-parity）

用户反馈「工具调用还是和网页有区别」。对照 web `dsh-client-ui-tool`（ToolCallTree/ToolRow/ProgramCallRow/ReadBlock/TerminalBlock/FileMutationRow/WebRow 与 DisclosureRow CSS），把会话页工具调用行的默认/展开呈现、标题、摘要、路径、图标、折叠与细节对齐：

- **行头/嵌套**：24dp 高、16dp 图标盒内 14dp 图标+6dp 间距、13sp/24sp 常规字重、全行 textTertiary；点分隔 2dp/8dp；`×N` 5dp/13sp/24sp caption；失败/停止点分隔；去掉工具行 spinner（仅 shimmer）；展开 chevron-up 替换 leading（程序根保持活动/hub 图标）；嵌套上 4/下 2/左 22dp、0.5dp borderL2 竖线、padding-left 8、行距 4。
- **模型**：`ToolRowVariant`、`toolTitleLabel`（tool.title.*）、`toolActivityKey/LabelFor`（tool.activity.*，程序根共享全部子调用否则「工具调用」）、`toolSummaryBase`（web SUMMARY_KEYS + apply_patch 目标）、`toolContentSizeSuffix`、`toolSummaryPath/Url`、`displayToolPath/resolveToolPath`、`toolReadContent`；未知直接工具标题「工具调用」+ wire 名摘要前缀；run_code 无子调用用描述作标题。
- **结构/展开**：程序根默认展开，源代码行（ChatCodeBlock typescript + bannerTitle/复制/换行/输出卡）+ 子调用；直接工具行默认折叠，read_image→图片 gallery+路径、read→读取卡（去 envelope）、bash→终端样式卡、write/edit→IN/OUT+轻量 -/+ diff、search/web→输出卡、其余→IN/OUT；read_image/未知直接工具图标对齐 browse/sparkle；新增 `lucide_ic_hub`。
- **路径/链接**：事件流 ready 帧解析 `host.home`，会话 `workingDirectory/cwd` 先相对化再 `~` 缩写；路径/URL 点状下划线（1dp 圆点、2.5dp 间距、基线+3dp）；点按文件用 `NativeFilePreviewDialog` 全屏预览、URL 用系统浏览器，不触发行折叠。
- **测试**：NativeChatModelTest 17 项；新增 NativeChatToolRowsScreenshotTest 2 项（tool_rows_light/dark.png，7 类代表行）；全量 17+7 测试、9 基线；`:app:testDebugUnitTest`/`:app:verifyRoborazziDebug`/`:app:assembleDebug`/comments check 通过。
- **模拟器验收（AVD dsh-test x86_64 Android 15 深色）**：当前会话与 Reply 会话逐项核对程序头（hub/活动图标、×N、描述）、子调用标题（读取/读取图片/运行命令/查看目标）、`~` 路径与点状下划线、嵌套/间距、展开源代码 typescript 代码块与 chevron-up、读取图片 gallery、路径→文件预览、思考行展开 chevron-up；与 headless Chrome 同会话 web 截图/DOM/CSS 对照一致；无崩溃。浅色由 golden 覆盖。
- **未完全对齐**：ReadBlock 行号/行窗口计数、DiffBlock +N/-N、SearchBlock/WebBlock 专用卡、TerminalBlock 退出码/信号/后台 shell 状态、read_image 尺寸/字节 meta、apply_patch 逐文件链接、web 工作细节模式下程序根不可折叠（原生可折叠）、stopped 工具态、稀有工具标题/图标近似；文件预览为原生全屏对话框（web 为右栏面板）。


## 追加：仅会话页面视觉效果对齐（2026-12-19，feat/chat-visual-parity）

用户指示：「只对齐会话页面效果」。在已批准计划范围内只做会话页视觉/排版/附件呈现/页面内动效；不做输入区 slash/@/导出扩展、不恢复轨迹 tabs、不恢复状态栏退避、不做设置驱动折叠/反馈弹窗/Goal Dock/turn rail/根壳转场等。

- **Markdown**：`MobileMarkdown` 改 14/24、块距 16、标题 32/16、列表 16/6/缩进 18、引用条 2dp+左 14 无斜体、行内代码 0.5 描边、链接 `link` 500 无下划线、表格 borderL2/透明底/圆角 12/单元格 10；新增 `NativeChatMarkdown.kt`：`ChatCodeBlock` 头栏「代码块」/语言名 + 自动换行切换（`lucide_ic_wrap/nowrap`）+ 复制 1.5s 变勾，默认换行、关闭横向滚动，保留 Snips 高亮（`LocalInspectionMode` 同步构建）；h1–h6/setext/hr 自定义组件。
- **用户消息**：`ParsedContent.files`/`ChatRow.files`（`NativeFileAttachment(name, bytes)`）；parseContent 解析 file attachment，旧数据无 attachment 回退 `[文件]`。新 `NativeChatComponents.kt`：附件行在气泡上方；`ChatFileCard` 240×64dp/圆角 16/`FileSheetBadge`/名称 14-22 Medium/扩展名+大小 12-15/0.5 border；`ChatImageGallery` 单张自然尺寸（≤300×320dp）或多张 64dp 方块（gap 10/圆角 20/cover）；`ChatImageLightbox` 全屏 Dialog、Fit、160ms 淡入、关闭/背景/返回；仅附件也显示时间/复制行；气泡 82% max 525dp。`FileSheetBadge` internal。
- **Turn 尾操作行**：`ChatTurnTail`/`deriveTurnTails` 仅从关闭的 Turn 派生；每 Turn 末尾一条（复制/点赞/点踩/分支/用量/时间）；文本/用量/时间取最后含文本 Assistant；anchor 为该 Turn 最后非 TurnHeader/Command 行；分支仅最新内容 Turn 可点，其余降透明度并可提示；运行中无 tail；`ChatAssistantRow` 不再自带操作行；running 行与 tail 行同为 38dp（28 + 8/2），Turn 结束等高互换。
- **运行中/头**：`ChatRunningRow(startTime, showDivider)`：前一行非 User 时顶部 4dp 处画 0.5dp `runningDivider`（在 8dp padding 内不占高）、14dp 鲸尾、12sp/22 tabular 文案、28dp 高、deepDive token、140ms 入场；`ChatTurnHeaderRow` 33dp/0.5dp 边/14-24；`ChatTurnHeaderReveal` 关闭时 fadeIn+expandVertically 160ms，历史首次组合跳过动画避免滚动重播。
- **回到底部**：`ChatToBottomButton`（derivedStateOf 仅按钮重组，34dp、floatingFill/borderL3/软阴影、24/8 padding、进出淡入淡出）；`jumpToBottomNow` 等待 item 展开后 `animateScrollToItem` 循环最多 3 次（长会话高度不均会提前停）+ `scrollBy` 校正；上翻不自拉。
- **表面/动效**：`MobileComposer` 圆角 28、0.5 描边、8dp 软阴影、内边距 12、发送色 100ms；新 `ChatFadeDialog` 用于会话菜单/重命名/附件指令弹层/归档确认（`MobConfirmCard` 拆出复用，`MobConfirmDialog` 保持）；`ChatCopyIconButton`、代码复制短暂变勾；`DshPalette` 新增 codeBannerBg/link/floatingFill/imageFrameBg/deepDiveText/deepDiveShimmer/runningDivider。
- **测试**：`NativeChatModelTest` 12 项（+file 附件、+格式、+tail 派生）；新增 `NativeChatVisualScreenshotTest` 5 项/7 基线（markdown 浅/深、code block wrap/nowrap/无语言、文件卡+tail 浅/深；Robolectric 下语言查询降级为纯文本代码块）；`:app:testDebugUnitTest`/`:app:verifyRoborazziDebug`/`:app:assembleDebug`/`check-kotlin-comments.py` 全过。
- **模拟器验收（AVD dsh-test x86_64 Android 15，深色）**：用户附件图+文件卡（TXT 49B）在气泡上方、无 `[文件]`；lightbox 打开/返回关闭；代码块「代码块」/「kotlin」、换行切换、复制→勾+系统剪贴板预览；Turn 尾单操作行/旧 Turn 分支禁用；running 分隔线+计时；上翻新事件不位移；回到底部按钮从顶部与运行中上翻位置平滑回底并隐藏；`Reply ok` 实发观察 1s/4s running→5s 关闭后 tail 等高替换且无跳底；重命名/会话菜单/附件菜单进出正常；无崩溃。浅色经 Roborazzi 基线验证（host 外观设置保持深色，未实机切浅色）。
- **未做/差异**：设置驱动过程折叠/收起时机、性能与用量 detailed 弹窗、消息反馈后端/feedback 弹窗、Goal/Plan dock、turn rail、assistant 图片与文本交错顺序（流式渲染已于 2026-12-20 补齐）、≤4 列表格铺满、图片缩放、根壳 picker 退场动画、会话头复制 Markdown/下载日志菜单；无 Compose 交互自动化测试。

## 追加：原生流式响应（2026-12-20，fix/native-assistant-stream）

用户反馈「好像没有流式响应」。根因：native `session/follow` 未 opt-in `assistantStream: true`，且 stream 解析忽略 `assistant-stream` 帧、模型不解析 `assistantStream` baseline/帧，只等 durable `assistant/message` 整段出现。

- **协议**：Rust `session_follow_args` 加 `assistantStream: true`；Host follow snapshot 返回 `assistantStream` baseline（activeAttempt.stream 压缩记录 + nextIndex），实时帧 `{type:"assistant-stream", frame:{type:"start"|"chunk"|"end"}}`。
- **模型**：`ChatStreamingState/ChatStreamingBlock` 按 content block index 聚合 reasoning/text/tool-call-delta；`applyAssistantBaseline` 展开 `text-chunks/reasoning-chunks/tool-call-chunks/chunk` 并恢复 nextIndex；`applyAssistantFrame` 校验密集 index；`end(committed assistant/message)` 保留 settled 临时行到 durable `assistant/message` 落库（按 turn/step 清理），`abandoned`/`assistant/attempt` 立即清理；`step/end`/`turn/end` 兜底清理；`streamingChatRows` 复用 Reasoning/Tool/Assistant 行。
- **UI**：follow loop 处理 snapshot baseline 与 assistant-stream 帧，每批 publish 并在贴底时跟随；流式行渲染在 durable 行之后、pending 插话/running 行之前；`chatTailIndex`/空态/运行行分隔线同步；`ChatReasoningRow` 增加 `running`，流式思考显示原文+shimmer、隐藏翻译工具栏且不请求翻译；工具调用流式显示部分参数；assistant 文本走现有 MobileMarkdown。
- **验证**：`NativeChatStreamTest` 5 项、`cargo test -p dsh-core` 23 项；模拟器实测 `Write essay on tea history` 运行中思考行先出现、assistant 英文 Markdown 逐段增长（39s 时仍在运行并显示半句），完成后整段只出现一次；无崩溃。
- **限制/未实机**：断线重连半截 baseline 恢复、工具调用逐参数流式、流式思考展开、流式翻译未实机验证；流式行无操作行/复制、durable 后才有；流式工具仅名称/参数；流式 Markdown 合并后重算；丢帧会清空临时行依赖重连恢复；无 Compose 交互自动化测试。

## 追加：流式闪烁修复（2026-12-20，fix/stream-flicker）

用户反馈「流式响应疯狂闪烁」。根因：每 chunk `forceScrollTick++` 触发 `scrollToItem(尾 spacer)` + `scrollBy`、每 chunk 全页 publish、临时行 key 用过滤后 list index、`ChatToBottomButton` 在增高与补底之间闪现。

- **节流发布**：chunk 累积到 `ChatAccumulator`，`MutableStateFlow` 信号由 collector 每 ~32ms 调用一次 `publishChat`；`start`/`end` 立即发布；不再每 chunk 走 `forceScrollTick`。
- **sticky 跟随**：`streamStickToBottom` 记录用户是否想贴底（发送/贴底事件/回到底部置 true；`snapshotFlow { chatAtBottom to isScrollInProgress }` 在用户拖动/惯性时更新，程序化滚动用 `programmaticScroll` 标记排除）；流式补底仅 `scrollBy(200_000)` + 2 帧布局等待，不走 `scrollToItem(尾)`；`jumpToBottomNow`/自动跟随包程序化标记。
- **稳定 key/按钮**：`ChatStreamingBlock.index` 为 Host chunk content block index，transient 行 key 用 block index；`streamStickToBottom && streaming != null` 时禁用「回到底部」按钮，用户上翻恢复。
- **验证**：`NativeChatStreamTest` 增加 index/key 断言；全量 132 项测试、verify、assemble、comments 通过；AVD 录屏：中间版本仍抓到回到底部按钮（7.5s 帧），改 sticky 后最终包 6.5s/6.8s 帧回答在底部、按钮不出现；亮度曲线无近空帧/无黑屏闪烁；完成后无重复。
- **限制/未实机**：运行中上翻时按钮恢复与滑回底部恢复跟随未实机点验；~32ms 合并最多滞后 1–2 行；`programmaticScroll` 为普通布尔数组（Main 线程协作）；无 Compose 交互自动化测试。

## 追加：Agent Teams 复审修复（2026-12-20，fix/audit-followups）

用户询问为何不用团队智能体后，派 `audit-stream`/`audit-preview` 并发只读复审 PR #62–#65；流式高/中风险项由 lead 修复，预览文档与死代码由 `audit-preview` 修复后统一验证。

- **流式帧连续性**：`ChatAccumulator` 校验 Host `revision`、chunk index、end index 与活跃 attempt；异常返回 rebaseline，`NativeMobileChat` 以 `streamRetry++` 重开 follow 取 snapshot baseline，不再静默丢弃剩余流。
- **block-end/工具 key**：`block-end` 权威创建/覆盖 text/reasoning/tool-call block；流式工具行 key 改为 content block index。
- **用户上翻优先**：`DragInteraction` 跟踪 `userDragging`；拖动时即使处于程序化跟随窗口仍更新 sticky 并中止补底；重连 snapshot 保留已有 `streamStickToBottom`。
- **预览跟随**：README/known-issues 描述统一为「预览无标题/无底栏保存分享打开方式；保存/分享仅交付物卡片；工具路径/文件面板预览无此操作」；清理 `formatBytes`/`PreviewState.*.bytes`/`FileStatInfo`/`statWorkspaceFile`/`workspaceFiles/stat`，`downloadToCache` 返回 `File`；`openWith` 保留并注明供未来入口。
- **验证**：`NativeChatStreamTest` 9 项、全量 136 项测试、verify、assemble、comments check 通过；AVD 实测流式正常、无 rebaseline 日志。仍遗留：`olderRows` 重连清空、流式思考展开跨 durable 折叠、abandon 思考未翻译、fling 边缘时序、无 Compose 滚动交互测试。
