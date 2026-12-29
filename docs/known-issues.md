# 已知待修 / 行为记录

> **历史记录：起笔于 0.1.2（versionCode 29）。** 该版把项目从 `dsh-mobile` 更名为
> `dsh-handheld`，并把此前 1.10.0 / 1.11.0 / 1.11.1 的开发迭代号统一归到 0.1.x 公开版本线。
> 背景：1.10.0 把 SSH 隧道所有权上移到 `DshApp`，1.11.0 删除了后台通知与其前台服务，
> 0.1.2 删除了因此变成死代码的 `DshClient` / `Models` / `Rpc`（850 行）与 okhttp3 依赖。
>
> **版本以 `android/app/build.gradle.kts` 与 Releases 为准，本文不抄第二份**（原先这里写死
> 「当前版本是 0.1.8 / versionCode 35」，到 0.1.12 时已经过期四版）。除 §四的行数与计数已按
> 当时那棵树实测外，下面各节都是**写那一刻**的记录：0.1.5 修隧道重建路径的一组真机缺陷
> （§二、§三）；0.1.6 补机内取证入口（§四）；0.1.8 把前台服务加回来做隧道保活（§三）；
> §七 起是 0.1.10 之后的记录。

## 连接与本地页面重构（2026-12-29，0.2.9-webview）

- Rust 的 `Base` 是恢复后可用地址的唯一通知，换端口标志随地址传递。重试成功快照不再触发第二次取票。首拨、后台补票、手动打开和 401 强刷在同一处检查当前请求、活隧道、基址和授权，再按当前页面意愿决定是否导航。
- 主机编辑按同一次事务的提交前后配置决定是否断开和回收私钥，展示字段由 `HostCatalog` 明确列出。桥调用执行前复核文档身份，超时取消尚未执行的排队操作，不打断已开始的保存。
- 修复快速确认删除两台不同电脑时第二次操作被忽略：400 ms 防连点按主机 id 生效。Chrome 回归覆盖同主机去重和不同主机分别提交。
- 本地验证：178 项 JVM 测试、22 项 Chrome 交互测试，Rust 69 项通过、5 项忽略。Android 15 模拟器使用合成 SSH/HTTP 工作台，覆盖 v51 升级、同端口切换、拨号与取票中取消、离线自动恢复、持续 401、渲染进程退出、改名和连续删除后冷启动。未在真机安装 v52，未验证真实工作台事件推送或长时间断网。

## 多主机认证与连接恢复（2026-12-28，0.2.8-webview）

- 曾在 Chrome 复现：主按钮、次按钮同时绑定 `onclick` 与点击监听，一次点击调用两次原生桥。改为单一路由；同一按钮快速连点、状态刚从“连接”切到“取消”的情况也做去重。保存或删除失败不显示成功。
- 列表键存在时以列表为准，空列表不再迁移旧的 `ssh_json`。主机列表、活动项及兼容项统一提交；加密失败不写明文，提交失败尽力恢复原始快照。无法解密或解析的数据不自动重写，检查设备安全存储后重试。旧版本留下的明文仍须等迁移成功才会被替换。
- 拨号在主线程预留代号，旧任务即使迟到也不能发布隧道或登录票。SSH 的恢复节奏由 Rust 管理；事件订阅在后台收尾，明确的认证拒绝触发刷新，网络超时、限流和服务端 5xx 不触发换票。事件流收到 ready 后下次从 3 秒退避开始。
- 应用移除旧全局令牌偏好，网页和事件流只使用本次拨号验证过的票。切换拨号时等共享 Cookie 清理完成后再导航。它不等价于完整浏览器隔离：同一 origin 的站点存储仍可能共用。
- WebView 渲染进程退出后的恢复只覆盖 Android 通知到 `onRenderProcessGone` 的情况，不能恢复整个应用进程被终止或未保存的网页输入。导入密钥限制 256 KiB，只清理应用托管且没有主机引用的文件；不扫描旧根目录、不承诺异常断电后的孤儿文件回收。

- 验证：164 项 JVM 单测、21 项 Chrome 交互回归；Rust 本地 69 项通过、5 项忽略。Android 15 新建模拟器覆盖升级，使用两个只返回合成数据的本机 SSH/HTTP 服务测试同端口切换、跨主机凭据隔离、连续 401 后两次重试回本地、离线重试取消、前后台切换、渲染进程崩溃和删除最后一台电脑后冷启动。未验证真机、真实工作台事件推送及长时间断网。

## 本地诊断重构（2026-12-28）

- 旧版打开诊断会在主线程执行最长约 8 秒的 HTTP 健康探测，超过 JS 桥的 4 秒等待时间。现在直接从已发布状态按白名单取值，启动前日志由写线程预读；主动检测改为独立按钮，异步结果只发送给发起检测的本地页面，切换隧道后标记为失效。
- 普通事件在分发前脱敏，异常栈不再单独交给平台日志；不主动记录主机标签、会话标题、工作目录、下载文件名或导航完整 URL。历史文件读取时再次过滤常见凭据，不回写旧文件。
- 内存时间线按条数和 UTF-8 字节双限额；后台只取待写部分，落盘前逐条检查容量。同目录原子替换上一代，磁盘失败计数并在下批重试，不重放可能部分写入的批次。异常线程单独同步落盘并替换最近一次 Java 崩溃文件，再交回原处理器。
- 验证：50 项 JVM 测试，含并发、实际 256 KiB 限制、多字节截断、轮转失败、崩溃文件替换与脱敏。Android 15 只读模拟器上对主进程 PID 执行 `am crash`，重启及覆盖安装后诊断页仍显示 Java 堆栈；离线隧道检测返回失败。对包名执行相同命令可能命中 WebView 渲染进程，属于原生崩溃，仅有系统退出记录。本轮未验证真机和在线隧道成功路径。

## 原生 UI 对齐与五项功能（2026-12-18，0.2.0 开发线）

> 承接上方「WebView 降级壳移除」；目标与分期见 `native-mobile-web-parity-plan.md`（末尾含落地记录与缺口）。

**本轮完成（已编译 + JVM 单测 + 模拟器人工走查）**

- 浅色优先的手机 web 视觉：`DshMobileTheme.kt` / `DshMobileComponents.kt` / 49 个新增 Lucide 图标；旧深色 Compose UI 与 `DshWebDesign.kt` 删除（字体移至 `DshFonts.kt`）。
- 新壳：Hero + 聊天 + 左抽屉 + 右栏（开始/文件/终端）+ 全屏设置/自动化任务；浅蓝用户气泡、可折叠思考过程、工具行、交付物卡、审批/提问接管卡（testTag 与答案 JSON 契约不变）；composer 权限/模型/推理等级 picker 与附件；模型 badge/effort 自适应；过滤 subagent 会话；工作区中文默认名；冷启动 auto-connect 与原生页回前台 nudge 验证通过。
- 设置/模型（`NativeSettingsScreens.kt`）：账号余额/OAuth 登录/退出、通用设置写回、模型 provider 与 API Key 编辑/清除/自定义删除、Agent 预设设默认/帮助/配置、AnySearch 状态/Key/verify。
- 文件/交付物（`NativeFilesScreens.kt`/`NativeFileStore.kt`）：列目录（根传绝对路径）、搜索、文本/图片预览、二进制提示；2026-12-20 起预览页无标题/底栏，保存/分享仅交付物卡片（见下方「文件预览去标题与底栏按钮」）；保存到 Downloads/DSH Handheld 与交付物卡片；FileProvider 仅暴露 `cache/shared/`。
- 抽屉/归档/搜索（`NativeSessionDrawer.kt`）：工作区树、会话菜单、搜索、视图筛选/排序占位、归档/取消归档（活动会话停止确认 + 6s 撤销）、归档置灰不可打开；与 web 对齐只保留 `…` 行操作。
- 终端（`NativeTerminalScreens.kt`/`NativeTerminalState.kt` + Termux `terminal-emulator` 0.118.1 Apache-2.0）：多 tab、shell 选择、创建/挂载/attach 双工流、输入/键盘/附加键栏、VT 渲染、断线重连；`libtermux.so` 已排除；许可证见 `assets/licenses/Termux-terminal-emulator-Apache-2.0.txt`。**Termux 参考增强**：根 Tab 含「文件」/终端 tabs；长按选词 + 拖动扩展 + 高亮 + 复制/粘贴/全选/取消操作条；光标闪烁；Alt 粘滞键；惯性滚动；双指捏合字号（9–22sp，prefs 持久化）；`terminal/retain` 保活 + `terminal/watch` 同步；隐藏输入框改差异缓冲（修复快速输入重复前缀与粘贴后软键盘退格失效）；`NativeTerminalSelectionTest`(6)/`NativeTerminalInputTest`(7) 通过，模拟器验证长按选区/拖动/复制 20 字符/粘贴/退格、Alt+b 编辑、光标闪烁、滚动、`echo ok` 执行。
- Jobs/自动化任务（`NativeJobsAutomation.kt`）：后台任务实时列表/两击停止/展开 follow 输出；自动化任务列表/筛选/搜索/详情编辑/暂停恢复/立即运行/删除/运行记录/错误映射。
- **会话页对齐手机 web（2026-12-18，`NativeMobileChat.kt`/`NativeChatModel.kt`）**：视图 tabs（对话/轨迹/…）、后台任务 pill、Turn 头（已完成+用时/已停止/处理失败）、上下文注入（source kind，可展开）、折叠思考（摘要+展开全文）、工具根行（活动/描述标题、`×N`、运行/失败态、默认展开「源代码」+「结果」子行）、PTC 子调用嵌套（`tool/ptc-dispatch-start|dispatch` 与根 `tool/call|tool/result` 合并）、助手 Markdown + 操作行（复制/点赞/点踩占位/分支/用量/时间）、运行中「深度求索中，用时 …」实时计时、底部统计条（轮/步/tok/s、总 token/缓存命中、上下文占比，来源 snapshot `projections` 并随事件增量）、composer 对齐（模型名+effort、聊天页隐藏 badge、麦克风占位、紧凑尺寸）、自动贴底跟随（上翻不强拉）、`NativeChatModelTest`(7 项)。真机验证：会话页底部跟随/运行中计时/统计条（66 轮 … tok/s、…M tok、缓存命中 %、上下文 %）、PTC 嵌套过程行、后台任务 pill、模型标签 `DeepSeek V4.1 Flash (latest) High`、轨迹 tab（轮次/调用/子调用开关、搜索、着色图标与 `→` 结果）。
- Rust：`DshStream::send_item`、`DshClient::rpc_envelope`、`DshClient::download_file`（401/403 保留、302 一次、.part+rename）；绑定重新生成；`cargo test -p dsh-core --locked` 通过。

**尚未做 / 已知缺口**

- **会话删除（已拍板不做）**：现网 dsh 没有删除会话 RPC；**2026-12-18 用户确认不做会话删除**，归档/取消归档（可逆软隐藏、6s 撤销、筛选三态）作为最终能力。
- 终端（Termux 参考增强后仍缺）：Agent 终端交还 `handBack`/`Agent`/`沙箱` 徽标、`watch` 自动打开外部新建终端、文本选择手柄（当前为长按选词+拖动，无独立手柄）、URL 长按打开、鼠标上报/括号粘贴；自动重连 3 次后需手动；双指捏合/惯性滚动仅编译与单指手势回归，未做多点触控自动化验证；`retain`/`watch` 的断开重试静默（不阻塞主流程），未做 Host 空闲回收（默认 2h）实测；窄屏模型标签会省略。
- 设置：完整 provider CRUD/baseURL/协议、远程连接、快捷键、AnySearch 路由切换未做；次要通用项裁剪；OAuth 回调依赖 loopback origin。
- 文件：Markdown 纯文本、PDF/Office 不内嵌渲染、无新建/重命名/删除/自动刷新、图片无缩放；未接 `/api/changes.summary|diff`。
- Jobs/自动化：无外部改动实时推送（进入/返回/重试重拉）；运行记录只取首 20 条；复杂 RRULE/Cron 本地仅基础校验；target cwd/agentPreset 不暴露。
- UI 裁剪：语音输入未实现（用户未选，composer 仅显示麦克风占位并提示暂未支持）；插件市场/更多为占位说明；官方字标仍用鲸鱼+文字；会话页仍缺：消息反馈（点赞/点踩仅提示未接入）、空会话显示鲸鱼空态而非 Hero、分支为会话级 fork（非按消息 seq）、旧窗口缺 `turn/start` 时 Turn 头无用时；轨迹视图与视图 tabs 已按用户要求移除（2026-12-19），不做状态栏退避（沉浸式全屏，顶部无状态栏空白）。
- **会话页对齐手机 web（2026-12-18 追加）**：`NativeChatModel.kt` 纯解析/格式化由 `NativeChatModelTest`(7) 覆盖（行顺序、Turn 头、上下文、reasoning、PTC 子调用/结果合并、provenance 统计基线、实事件增量、无 projections 回退、job 计数、token/时长/时钟格式）；真机（Galaxy S23 Ultra，覆盖安装）验证：底部跟随、`深度求索中，用时 …`、统计条、PTC 嵌套行、后台任务 pill、模型 `DeepSeek V4.1 Flash (latest) High`（聊天页无 badge）、轨迹 tab。
- **本地模拟器验证（AVD `dsh-test` x86_64 / Android 15，2026-12-18 23:15）**：`cargo ndk -t x86_64` + `assembleDebug` 安装；adb reverse + test sshd 连接成功，冷启动自动连接 → Hero（浅色主题）→ 抽屉 → 会话页；验证：
  - 对话页：底部跟随与运行中计时（`2分52秒`）、后台任务 pill `1`、统计条（`67 轮 2036 步 · 106 tok/s | 964M tok · 缓存命中 98% | 54%`）、PTC 嵌套过程行/源代码/结果、上下文注入、折叠思考行点击展开全文、浅色主题用户浅蓝气泡 + 时间/复制、助手操作行（复制/点赞/点踩/分支/`用量 530K tok`/时间）；
  - 自动跟随：上翻阅读旧回答后等待新事件（步数 2040→2041）视图保持原位不跳底；
  - 轨迹 tab：轮次分隔、着色图标、`→` 结果、**搜索 `bash` 实时过滤**、`调用` 开关隐藏根工具行、**加载更早历史**（RPC 返回 311 条 → 59 行/118 轨迹项，前插成功且统计基线不重置）；
  - composer：聚焦输入 `abc`、退格清空、键盘弹出时列表/统计条/停止键重新布局，未发送 prompt；
  - 修复：Hero 默认模型缺少推理等级（`models/catalog.default` 未带 `reasoningEffort` 时回退模型 `defaultEffort`），Hero 显示 `DeepSeek V4.1 Flash (latest) High`。
  - 未在模拟器点验：点赞/点踩 toast、分支（避免真实分叉）、归档/重命名、加载更早后的对话页底部、旋转/深色切换（深色已在真机验证）；`NativeChatModelTest` 之外未加 Compose 交互测试。
- **Slash 指令调用（2026-12-19 新增）**：用户反馈「没办法调用指令？」——之前只有 placeholder 提示，没有 `/` 菜单与执行链路。
  - 协议/模型：`NativeClientActivity.loadCommands` 调 `commands/list`（`{agentId}`）解析 `name/definitionId/description/input{hint,attachments}`；`executeCommand` 调 `commands/execute`（`{agentId,line,submittedAttachments}`，返回 `{commandId,result{kind,text}}` 或 null）。`NativeChatModel.kt` 新增 `ChatRowKind.Command`、`command/run` ↔ `command/done` 按 `commandId` 折叠（含仅 done 的兜底与实时回填）、中文标签/别名映射（目标/计划/反馈/压缩/权限/导出→规范名 goal/plan/feedback/compact/permission/export；自定义指令用原名）、`chatCommandInvocation` 解析（中文 token 与英文规范名、保留参数；无 input 指令带参数或未知指令返回 null 按普通消息）；`NativeChatModelTest` 新增 2 项（共 9 项）。
  - UI：输入 `/` 或 `/` 前缀弹出 `CommandPalettePanel`（过滤中文标签/token/英文名/描述、loading/加载失败重试、无匹配提示、可滚动）；`+` 菜单改为 web 式「添加」（图片/文件）+「指令」两区；带 `input.hint` 的指令选中后插入 `/本地化token `（如 `/目标 `）等参数，无参数指令立即执行；附件只对 `input.attachments=true` 的指令随请求上传（否则提示移除附件、保留草稿）；成功清空草稿/附件，error/null/异常保留草稿并 toast；`command/run/done` 渲染 `/目标` 卡片（运行中 spinner/执行中…、完成/失败、结果文本≤2 行、点击展开参数）。`MobTextField` 改用 `TextFieldValue`，程序化插入/清空后光标落在末尾，修复选中 `/目标` 后输入参数变成 `/pause目标` 的选区问题。输入框 placeholder 去掉未实现的 `@ 文件或对话`（聊天页为「发消息或创建任务, / 调用指令」，Hero 为「描述你想要构建的内容」）。
  - 模拟器复验（AVD dsh-test x86_64 Android 15，深色主题）：低风险会话输入 `/` → 面板列出 目标/计划/反馈/压缩（可滚动到 权限/下载日志）；选「目标」插入 `/目标 `，输入 `pause`（光标在末尾）→ 发送执行规范 `/goal pause` → 失败结果卡片 `/目标 · pause` + 服务端错误文本，草稿保留；`/export` 过滤出「下载日志」→ 发送 → `/下载日志` 完成 + `Session log download requested.`；`+` 菜单显示 添加/指令 两区；无崩溃。
  - 未点验：为避免改用户数据，未在现有会话执行 `/compact`（历史压缩）、`/feedback`（写反馈）、`/permission`（改权限）、`/plan`（计划模式）；未测试带附件执行 `/goal`；未实现 `@` 文件/对话引用（placeholder 已移除）；`/export` 仅执行服务端指令并显示回执，未接 ZIP 下载；`/permission` 通过文本参数而非预设弹层；未监听 `commands/change`（仅开面板/失败时重试/刷新）；无 Compose 交互自动化测试。
- **会话页视觉/动效对齐 Web（2026-12-19，feat/chat-visual-parity）**：按用户「只对齐会话页面效果」范围，只改会话页视觉/排版/页面内动效；保留无轨迹/tabs、无状态栏退避、PR #53 指令能力。
  - Markdown（NativeMobileUi.kt + 新 NativeChatMarkdown.kt）：块距 16dp；h1–h3 上 32（首块不额外加）/下 16，h4–h6 16；列表上下由块距承担、项间 6、缩进 18；引用 2px 条 + 左 14、取消斜体；行内代码 0.5 描边/圆角；链接 `p.link` + 500 无下划线；hr 0.5dp + 32；表格 borderL2/透明底/圆角 12/单元格 10、宽表横向滚动；代码块外边距随块距。
  - 代码块：用自定义 codeFence/codeBlock 替换库默认 CODE 头栏——头栏显示「代码块」或受支持语言名 + 自动换行切换（wrap/nowrap 新 vector 图标）+ 复制（1.5s 变勾）；默认自动换行，关闭后横向滚动；Snips 语法高亮保留（LocalInspectionMode 下同步构建以便截图测试；emulator 上 kotlin 高亮验证）。`ChatCodeBlock` 支持测试用 forcedWrapped，`NativeChatVisualScreenshotTest` 覆盖 wrap/nowrap/无语言。
  - 用户消息（新 NativeChatComponents.kt）：附件行在气泡上方（右对齐换行）；文件卡 240×64dp（FileSheetBadge + 文件名 14/22 Medium + 「扩展名 大小」12/15 + inputMajor/borderL2 0.5 + 圆角 16）；图片 gallery 单张自然尺寸（≤300×320dp）/多张 64dp 方块（gap 10、圆角 20、0.5 描边、cover）；点击图片打开全屏 lightbox（Fit、深色 scrim、关闭/点背景返回、系统返回、160ms 淡入）；仅有附件也显示时间/复制行；气泡 max-width 82%（cap 525dp）。ParsedContent/ChatRow 新增 files（NativeFileAttachment(name, bytes)）；parseContent 解析 file block 的 attachment，不再输出 [文件]（旧数据缺 attachment 时回退 [文件]）；FileSheetBadge 改为 internal 复用。
  - Turn 尾操作行（ChatTurnTail/deriveTurnTails）：每个已关闭 Turn 只在最后一行后插一条操作行（复制/点赞/点踩/分支/用量/时间；顺序与图标同 web）；文本/用量/时间取最后一条含文本 Assistant；分支仅最新内容 Turn 可点，其余图标降透明度并提示「仅可从已完成轮次的最后一条消息分支」；运行中 Turn 不产出；ChatAssistantRow 不再各自带操作行。运行中行与 tail 行同高 38dp（28 内容 + 上 8/下 2），Turn 结束 running→actions 等高互换无跳动（模拟器实测 1s/4s/关闭态）。
  - 运行中/Turn 头：runningDivider 仅当前一可见行非 User 时显示（画在顶部 8dp padding 内，不占高度）、14dp 鲸尾、12sp/22 tabular 文案、28dp 槽位、deepDiveText/Shimmer；入场 140ms；Turn 头 33dp 高、14/24、0.5dp borderL2；关闭时淡入+expandVertically 160ms（首次组合的历史 Turn 头不播动画，避免滚动经过时反复展开）。行距按 web：process 4 / response 12 / tail 16。
  - 回到底部（ChatToBottomButton）：内部 derivedStateOf 判断尾部可见（滚动只重组按钮）；34dp 圆钮、end 24dp/bottom 8dp（视觉距 composer 约 18dp）、floatingFill/borderL3/软阴影、fade+scale 进出；点击 animateScrollToItem 循环（长会话高度不均时最多 3 次直到尾部可见）再 scrollBy 校正；上翻不强拉、点按钮平滑回底并隐藏。
  - 页面表面与动效：MobileComposer 圆角 28、0.5 描边、8dp 软阴影、内边距 12；发送按钮颜色 100ms 过渡；会话菜单/重命名/归档确认/附件指令弹层统一用 ChatFadeDialog 淡入+退场淡出（归档确认复用新 MobConfirmCard，MobConfirmDialog 行为不变）；消息/代码复制短暂变勾（代码复制由系统剪贴板预览+勾，不额外 Toast）；tokens 新增 codeBannerBg/link/floatingFill/imageFrameBg/deepDiveText/deepDiveShimmer/runningDivider（浅/深）。
  - 自动化：NativeChatModelTest 12 项（新增 file 附件解析/旧数据回退、扩展名/大小格式化、turn-tail 派生）；新增 NativeChatVisualScreenshotTest 5 项/7 基线（Markdown 浅/深、代码块 wrap/nowrap/无语言、文件卡+操作行浅/深；Robolectric 下语言识别/高亮降级为纯文本代码块，emulator 保留高亮）；`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、check-kotlin-comments 全过。
  - 模拟器复验（AVD dsh-test x86_64 Android 15，host 外观为深色）：会话页用户附件（图片+ui-test-file.txt 文件卡，无 [文件]）、lightbox 打开/返回关闭、代码块「代码块」/「kotlin」头/换行切换/复制判定/系统剪贴板预览、Turn 尾单一操作行/分支禁用态、运行中分隔线与计时、上翻新事件不强拉（readA/readB 帧一致）、回到底部按钮从顶部/运行中上翻位置平滑回底并隐藏、Turn 结束 running→tail 等高切换、重命名/会话菜单/附件菜单淡入淡出均正常无崩溃；浅色通过 Roborazzi 基线验证（host 外观保持深色，未切浅色实机复验）。
  - 未做/差异：设置驱动的工作步骤折叠与收起时机、性能与用量 detailed/统计弹窗、消息反馈后端与 feedback 弹窗、Goal/Plan dock、turn rail（web 窄屏隐藏）、assistant 文本/图片交错顺序（仍文本后 gallery；流式 token 已于 2026-12-20 补齐）、表格 ≤4 列自动铺满（库组件按固定单元格宽滚动）、图片缩放、根壳模型/权限 picker 退场动画、会话头复制 Markdown/下载日志入口；无 Compose 交互自动化测试。
- **会话页工具调用行对齐 Web（2026-12-19，feat/tool-call-parity）**：用户反馈「工具调用还是和网页有区别」。对照 `@deepseek-ai/dsh-client-ui-tool` 的 ToolCallTree/ToolRow/ProgramCallRow/文件/读取/终端卡与 `DisclosureRow` CSS，将原生工具行按 web 结构重做：
  - 行头/排版：统一 24dp 高、16dp 图标盒内 14dp 图标 + 6dp 间距、13sp/24sp 常规字重、全行 `textTertiary`（深色实测 `#ADB2B8` 与 web 一致）、点分隔 2dp/左右 8dp、`×N` 计数 5dp/13sp/24sp caption、失败/停止再点分隔、无 spinner（web 仅 shimmer）；展开时 leading 图标换成 chevron-up（程序根保留活动/通用图标）。嵌套容器对齐 `.nested`：上 4/下 2/左 22dp、0.5dp `borderL2` 竖线、padding-left 8dp（内容起 30dp）、行距 4dp。
  - 标题/摘要（NativeChatModel.kt）：新增 `ToolRowVariant`、`toolTitleLabel`（web `tool.title.*`：读取/读取图片/网页获取/网页搜索/搜索文件内容/查找文件/运行命令/写入/编辑/更新任务清单/提问/目标/任务/子智能体/终端/工作流/Cordis 环境与插件等）、`toolActivityKey/toolActivityLabelFor`（`tool.activity.*`：读取文件/查找文本/编辑文件/运行命令/联网/子智能体/计划/提问/管理任务/读取会话/操作电脑/操作浏览器/消息/加载技能/交付文件/管理插件/工作流）、`toolSummaryBase`（read/read_image/write/edit 用 path，web_fetch 用 url，bash 用 description/command，grep/glob/web_search 用 description/queries/query/pattern，apply_patch 解析 patch 文件头与 `→` 移动）、`toolContentSizeSuffix`（write/edit 的 `ceil(chars/1024)KB`）、`displayToolPath`/`resolveToolPath`、`toolReadContent`（去 `<path>/<content>` envelope）。程序根标题取全部子调用共享活动，任一未知/混合降级「工具调用」；未知直接工具标题「工具调用」且摘要前带 wire 工具名；run_code 无子调用用描述作标题、摘要为空。
  - 图标/结构：程序根活动图标或新 `lucide_ic_hub`（对齐 web hub）；直接/子调用图标按工具（read/read_image/web_fetch→browse、web_search→globe、grep/glob/lsp→search、bash/terminal→terminal、write/edit/apply_patch→pencil、run_code→code、其余按类别，未知→sparkle）。程序根默认展开（对齐当前 web 工作细节模式，含源代码行 + 子调用）；直接工具行默认折叠，不再预展开「源代码/结果」子行。源代码行复用 `ChatCodeBlock`（typescript 高亮/换行/复制，新增 `bannerTitle` 供读取卡片）；直接 read_image 展开图片 gallery+路径；read 展开读取卡；bash 展开终端样式卡（命令+输出）；write/edit 展开输入/输出卡（old/new 以 -/+ 轻量 diff）；search/web 展开输出卡；其余/子调用按名称走同类卡片或 IN/OUT 卡。
  - 路径链接：read/write/edit/read_image 的 path 与 web_fetch 的 URL 显示点状下划线（1dp 圆点/2.5dp 间距、基线 +3dp、仅文字宽度）；摘要从事件流 `ready` 帧解析 `host.home`，按会话 `workingDirectory/cwd` 先 `relativizeToCwd` 再 `abbreviateHomePath`（`~`）；点按路径不触发折叠：文件走 `NativeFilePreviewDialog` 全屏预览，URL 用系统浏览器。
  - 代码块：`ChatCodeBlock` 复制/自动换行内容描述改回 web 的「复制」/「自动换行」（toggle 语义未单独暴露）；新增 `bannerTitle`。
  - 自动化：`NativeChatModelTest` 17 项（新增直接/活动标题、程序共享活动/降级、summary key、路径 relativize/abbrev/resolve、write 大小后缀、read envelope）；新增 `NativeChatToolRowsScreenshotTest` 2 项（`tool_rows_light/dark.png`，覆盖混合程序/同活动程序/直接 read·write·read_image/展开源代码/展开读取子调用）；共 17+7 测试、9 视觉基线；`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 均过。
  - 模拟器复验（AVD dsh-test x86_64 Android 15 深色）：当前会话与 Reply 会话程序头「工具调用 ×2」（hub 图标/计数/描述）、同活动「读取文件」/「计划」头、子调用「读取」「读取图片」「运行命令」「查看目标」、路径 `~/.dsh/attachments/...` 点状下划线、嵌套竖线/行距、展开「源代码」显示 typescript 高亮代码块与 chevron-up、展开「读取图片」显示图片 gallery、点路径打开全屏文件预览、展开「思考」chevron-up；并与 headless Chrome 打开的同会话 web 截图逐项对照（web 源码 DOM/CSS 实测尺寸 24px 行、16/14 图标、13px/24px 字号、22+8 嵌套、~ 与点状下划线）；无崩溃。
  - 仍未完全对齐：读取展开卡无行号/行窗口计数（web ReadBlock）；write/edit 展开为 IN/OUT + -/+ 轻量 diff（无 DiffBlock +N/-N）；grep/glob/web_search/web_fetch 展开为输出/IO 卡（无 SearchBlock/WebBlock）；终端卡无退出码/信号/后台 shell 状态；read_image 无尺寸/字节 meta 行；apply_patch 不逐文件拆链；程序根在 web 工作细节模式不可折叠而原生仍可点击折叠；未建模 stopped 工具态；部分稀有工具标题/图标近似。
- **思考过程机器翻译对齐 Web 实验 bundle（2026-12-19，feat/cot-translation）**：用户反馈「没有思考过程机器翻译功能」；对照 web `dsh-experimental-cot-translation-bundle` / `dsh-experimental-client-ui-cot-translation` / `dsh-experimental-translator` 实现原生版本。
  - 能力：展开「思考」行后通过 Host Remote `cotTranslation/limits` 读取已接受的 `provider`/`targetLanguage`/`maxTextChars`/`availableProviders`，再按 web `reasoningFragments` 的段落与长度分片（保留空行/空白、UTF-16 代理对安全；长段按空白切分）串行调用 `cotTranslation/translate`（`{request:{provider,targetLanguage,text,sessionId}}`，`auto` 在原生中文界面解析为 `zh`）。Host 未启用 bundle/命名空间时工具栏与设置项自动隐藏；翻译结果由 Host translator 按 Session 持久缓存（重新展开/重开复用）。
  - UI：展开的思考正文改为 web 同款紧凑 Markdown（`MobileMarkdown(compact=true)`：13sp/20sp、tertiary、标题 600、块距 4、列表 1、缩进 16、引用左 8/条 2、行内代码/代码块/链接 token；无翻译时也保持该排版）。翻译工具栏对齐 web `TranslationBody`：查看原文/查看译文（失败时禁用）、加载中 14dp spinner、失败文案「翻译暂不可用，已显示原文」+「重试」；失败保留原文；折叠取消当前协程并清空本地展示缓存（Host 请求可能继续完成，重开由持久缓存复用）；原文/译文切换即时。
  - 设置：原生「设置 → 通用 → 会话偏好」新增「思考过程机器翻译」（翻译服务，选项来自 Host `availableProviders` 并显示 `Bing/Google/DeepSeek Flash · 账号（付费）/DeepSeek Flash · 官方 API（付费）`）与「思考翻译目标语言」（跟随界面 auto / 中文 zh / English en / 日本語 ja，保留当前自定义值）；带隐私提示，写回 `settings/mutate` 命名空间 `cot-translation` 的 `provider`/`targetLanguage` 并刷新 limits。
  - 顺带修复：`NativeSettingsState.performWrite` 之前把 `rpcRaw` 的 `settings/mutate|update` 返回（Rust 已解包的 namespace view）误当旧式 `{ok,value}` envelope，导致写回已生效却提示「保存失败」且 UI 不刷新；现兼容 namespace view 与旧 envelope，并保留 `settings/conflict` 重读重试。验证：原生把目标语言改为 zh 后 Host `cordis.patch.yml` 写入生效、UI 刷新为「中文 (zh)」，随后经原生恢复「跟随界面 (auto)」，Host 配置恢复默认无覆盖。
  - 自动化：新增 `NativeCotTranslationTest`（5 项：auto 语言解析、limits/translate 结果解码、段落/长段/代理对/CRLF/空文本分片）；新增 `NativeCotTranslationScreenshotTest`（2 项/2 基线 `cot_reasoning_light/dark.png`：紧凑 Markdown + 译文/原文/失败工具栏；pending 无限 spinner 不纳入截图基线，改由模拟器验证）；`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 全过。
  - 模拟器复验（AVD dsh-test x86_64 Android 15 深色）：展开当前会话思考行，先显示原文+旋转指示，约 4 秒后切换为中文译文并显示「查看原文」；点「查看原文」切回英文且按钮变「查看译文」；展开另一思考行同样翻译（含代码块的 Markdown 保持紧凑排版）；「设置 → 通用」可见翻译服务 Bing 与目标语言跟随界面；将目标语言写为 zh 保存成功并刷新，再恢复 auto 保存成功；Host 配置文件恢复默认；无崩溃。
  - 限制/未做：原生未实现 Web 插件页的启停开关、完整隐私/付费说明、自定义语言代码输入（可在 Web 插件页配置）；未向 Host 传入 AbortSignal，折叠仅停止采用结果；原生推理行现已流式显示原文（2026-12-20），但未做流式增量翻译（web running 时整段/长段前缀翻译）；失败+重试路径未在模拟器强制触发验证；Google/Bing 匿名端点可达性取决于 Host 网络；翻译可能改动 Markdown/代码标识符（与 web 相同）。
- **会话页 Markdown 截图/图片不可见修复（2026-12-19，fix/markdown-images）**：用户反馈「会话页面看不见当前会话的截图」。定位：Mikepenz Markdown 默认 `NoOpImageTransformerImpl` 吞掉 `![alt](path)`；且连续多张纯图片行被解析为同一段落时，行内占位高度会把图片裁成细条（web 通过 `pathImages` 改写本地路径并用 `.imageButton` 渲染/预览）。
  - 新增 `NativeMarkdownImages.kt`：`DshMarkdownImageTransformer` 按 link 在 `@Composable transform` 中异步加载——HTTP(S) 用 `URLConnection`；本地路径（`/tmp/...`、`~/...`、相对路径按会话工作区解析）经 `NativeClientActivity.loadMarkdownImage` 走 `workspaceFiles/stat` + `downloadFile`（复用会话文件作用域，上限 32MB），解码 `Bitmap` 后以 `BitmapPainter` 显示；点击图片进入 `NativeFilePreviewDialog` 全屏预览（URL 用浏览器）；`placeholderConfig` 对齐 web `max-height:360px` 与内容列宽（截图 1080×2400 显示为 162×360dp），data URL/失败加载不显示。
  - `normalizeMarkdownImages`：在代码围栏（``` / ~~~）外把连续纯图片行及同一行的多张图拆成独立段落，修复多图同段裁切；缩进代码/内联图片/普通文本原样透传；`MobileMarkdown` 渲染前应用。
  - 接入：`MobileMarkdown(imageContext)` 传 `imageTransformer`；`ChatAssistantRow` 与 `ChatReasoningRow`（原文/紧凑/译文）从 `NativeMobileChatScreen` 接收 `MarkdownImageContext`（activity/sessionId/cwd/home + 文件预览/URL 回调）；新建 `NativeClientActivity.loadMarkdownImage(sessionId, link)`。原有用户消息附件、工具读取图片（read_image 展开）不受影响。
  - 自动化：新增 `NativeMarkdownImagesTest` 5 项（连续图片行拆段、同一行多图拆段、内联/代码围栏原样、普通文本透传、本地/URL 图片路径解析）；`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 通过；未新增 Roborazzi 图片基线（加载依赖 Host 文件/网络，改由模拟器验证）。
  - 模拟器复验（AVD dsh-test x86_64 Android 15 深色）：打开当前会话滚动到上一条最终回答「截图」段落，`/tmp/cot-expanded2.png`、`/tmp/cot-original.png`、`/tmp/cot-settings2.png` 三张均按 360dp 高完整显示（独立段落纵向排列，不再裁切）；点击首图打开全屏文件预览 `cot-expanded2.png`（图片 350.2KB，可保存/分享/打开方式）；滚动加载、无崩溃；已加载的会话截图现在在消息内可见。
  - 限制/未做：内联在文字段落中的图片/多图仍受行内占位布局约束；加载失败不显示 alt 文本；图片仅在内存与行内展示，重新进入消息会重新从 Host 拉取，不落本地缓存；只支持 Host 文件作用域可访问路径与 HTTP(S)，`data:` 图片不解析，`dsh-resource://`/附件 ID 等特殊协议未映射；思考内容翻译不改写图片链接（图片原样留在译文），翻译文本中若出现图片语法同样按上述规则处理。
- **Markdown 图片展示对齐 Web（2026-12-19，fix/markdown-images-parity）**：用户先问「web图片是不是有两种展示方式」，随后要求「对齐」。按 web `imageButton` + `ImageLightbox` + `imageAlt` 对齐上一轮 `fix/markdown-images` 的三处差异：
  - 纯图片 lightbox：把 `ChatImageLightbox` 的 Dialog/遮罩/图片/关闭抽成共享 `ImageLightboxDialog(bitmap, alt, loading, onDismiss)`；Markdown 图片（图片组和文字内联图片）点击改为打开该 lightbox（全屏暗遮罩 + 居中 Fit + 右上关闭；`图片预览`/`关闭图片预览`；无保存/分享/打开方式工具栏）；附件/工具图片仍复用同一 Dialog；`MarkdownLightboxImage` 状态放在 `NativeMobileChatScreen`，返回/遮罩关闭。图片文件链接仍打开 `NativeFilePreviewDialog`，URL 仍走浏览器；`MarkdownImageContext` 改为 `onOpenImage(ImageBitmap, alt)`。
  - imageButton 行内换行：`normalizeMarkdownImages` 替换为 `splitMarkdownImageGroups`（`MarkdownSegment.Text/Images`）：纯图片行（同行多图或连续多行）归组，代码围栏/缩进/内联图片/普通文本保留文本段；`MobileMarkdown` 有图片组时按顺序拆成 Column（文本段走 MarkdownBlock，图片组走 `MarkdownImageGroup`；段间距 16dp/紧凑 4dp）。图片组 `FlowRow` 水平 4dp、换行 16dp/紧凑 4dp；每张图按 bitmap 尺寸上限 360dp 高、640dp/内容列宽，圆角 12dp，点击 lightbox；图片段之间 16dp 与 web 一致（1080×2400 截图显示 162×360dp，两张并排、第三张换行）。
  - alt/失败回退：图片加载失败或 `data:`/`dsh-resource://` 等不支持协议时显示「图片无法预览 · alt」（斜体 tertiary，标签对齐 web `图片无法预览`），无图片上下文（或图片无法解析场景）退回斜体 alt（空 alt 用目标路径）；文字内联图片保留 ImageTransformer（无失败回退；在链接内的图片仍会开 lightbox）——文档已注明限制。
  - 测试/验证：`NativeMarkdownImagesTest` 扩为 6 项（连续行成组、同行多图、空行分隔两组、内联/代码围栏留在文本段、普通文本、路径解析/不支持协议/alt 回退）；新增 `NativeMarkdownImagesScreenshotTest` 2 项/2 基线 `markdown_images_light/dark.png`（有上下文失败显示「图片无法预览 · alt」；无上下文紧凑 alt 回退；golden 已查看）；全量单测 99 项、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 通过。
  - 模拟器复验（AVD dsh-test x86_64 Android 15 深色，较长的当前会话需「加载更早」）：上一条最终回答「截图」段三张图按 web 布局显示——前两张 162×360dp 并排（水平间距 4dp=11px），第三张换到下一行（垂直间距 16dp=42px）；点击首图打开纯 lightbox（scrim 覆盖聊天、图片居中、右上 X，无保存/分享/打开方式；可访问名 `思考过程中文译文`/`图片预览`/`关闭图片预览`）；返回键关闭回到会话；无崩溃。
  - 限制/未做：文字行内内联图片无失败 alt 回退；图片包在链接里（web 不挂 lightbox）点击仍开 lightbox；不落本地缓存；桌面拖拽图片未实现；lightbox 无缩放/旋转（web 同样只有关闭）；空 alt 失败时显示路径。
- **图片打开移除底栏三按钮（2026-12-19，fix/image-preview-actions）**：用户反馈「打开图片不要下面的三个按钮」。PR #58 已把 Markdown/附件/工具图片改为纯 lightbox、不再有文件工具栏；本轮继续覆盖 `NativeFilePreviewDialog` 的图片类型：`NativeFilePreviewContent` 在 `PreviewKind.IMAGE` 时不渲染 `PreviewActionBar`（保存/分享/打开方式）与操作反馈状态行，仍保留标题栏（返回/重载/标题/「图片 · 大小」）与图片展示；文本/代码/Markdown/二进制/加载失败预览的底栏不变。（2026-12-20 起所有预览的标题文字与底栏按钮均已移除，见下方「文件预览去标题与底栏按钮」。）
  - 验证：`:app:testDebugUnitTest`、`:app:verifyRoborazziDebug`、`:app:assembleDebug`、comments check 通过；模拟器打开图片文件链接（文件预览）确认底部无保存/分享/打开方式三个按钮；无崩溃。
  - 说明：Markdown 图片与附件图片仍走纯 lightbox（PR #58），文件预览里的图片现在也没有底栏按钮；手机 `100.69.165.113:35911` 连接超时，PR #58 与 #59 尚未安装到手机。
- **重新设计连接页面与连接逻辑（2026-12-19，feat/connect-redesign）**：用户提出「重新设计连接页面和逻辑」；保留 SSH 隧道/密码或私钥/多主机/自动重试，但把页面与状态编排整体重做（未改成 Web 地址/配对码直连）。
  - **视觉/结构**：新增 Compose 连接页 `NativeConnectScreen.kt` + `NativeConnectOverlays.kt`，与原生其余页面共用 `DshMobileTheme`（跟随系统浅/深色）：品牌行 + 诊断/连接设置按钮；Hero 卡（状态胶囊/标题/目标电脑/自绘进度条/重试倒计时与次数/失败原因/「修改连接信息」）；当前电脑卡（打开「我的电脑」）；连接信息卡（折叠摘要或展开表单，密码/私钥切换、口令显隐、高级端口、私钥导入按钮、保存/取消/删除）；贴底主动作 + 次动作 + 5 秒一次性提示；主机弹层（当前标记、TCP 延迟探针、HostHealth 结果）、连接设置弹层（自动连接/通知开关/重置信任/版本）、删除与重置确认弹层、全屏诊断覆盖层（等宽文本可选中、复制）。
  - **逻辑收口**：`ConnectModels.kt` 为纯模型（`ConnectPhase` Idle/Connecting/Retrying/Failed/Reconnecting/Connected；`ConnectForm` 校验、与 `SshConfig` 互转、凭据合并、`isHostReady`、主次动作表、重试/失败/探针文案）；`ConnectController.kt` 唯一持有 `ConnectUiState` 与全部连接意图（协程 + attempt 代数作废迟到结果；观察 DshApp 隧道/重试事件；重试 ticker、主机探针、诊断收集、通知与 auto-connect 偏好）；`ConnectActions.kt` 是无状态 UI 回调契约。旧 `MainActivity` View 建立代码（约 1900 行）、`HostSwitcher.kt`、`UiKit.kt` 与旧 `ConnectDecisions` 交互决策已删除；`MainActivity` 改为 `ComponentActivity` 仅保留沉浸窗口/生命周期/文件与权限入口/剪贴板/诊断文本/启动与返回处理。Rust 与 DshApp 仍拥有隧道与自动重试；Token 仍只走 `DshApp.refreshLaunchToken`。
  - **新交互/语义**：① 主机弹层选中另一台会断开当前隧道/停止旧重试并回到 Idle，但**不再自动拨号**，需再点「连接电脑」；② 已连接时展开表单，主按钮变「保存并连接」；表单内可「保存」折叠但不连接；③ 新电脑保存即设为当前，若旧隧道在会先断开；删除当前主机自动切到列表下一台，删空回空白添加表单；④ 连接中主按钮「取消连接」（先 closeTunnel + attempt++，迟到失败丢弃）；失败/自动重试显示「第 N 次重试，X 秒后」与「停止自动重试」；重新连接/重试成功统一取 token、记健康、收起表单并打开工作台；⑤ 重试期间展开表单/开始输入/添加电脑会停止旧配置的自动重试；⑥ 自动连接改为显式开关（连接设置，缺省 true）：取消/断开/删除**不再**改它；旧 `prefs["url"]` 启动时迁移为 true 并清理；⑦ 通知开关 Android 13+ 走系统权限（拒绝回退为关并提示）；⑧ 信任重置带确认；⑨ 连接页主题跟随系统（不依赖 Host 设置）。
  - **测试**：新增 `ConnectModelsTest` 12 项（校验、表单/配置往返、凭据合并、主机就绪、地址/摘要、主次动作、重试/失败文案、探针文案）；新增 `NativeConnectScreenshotTest` 12 项/12 基线（idle/onboarding/edit/errors/retry/connected × 浅/深）；保留 `StartupDecisionTest`/`HostHealthTest`/`TunnelFailureHintsTest`（旧 `ConnectDecisionsTest` 随旧决策删除）。全量单测 112 项、golden verify、assemble、comments check 通过。
  - **模拟器复验（AVD dsh-test x86_64 Android 15；主题跟随系统浅色）**：冷启动自动连接（保存的私钥主机 + adb reverse 2222 测试 sshd）→ 原生页打开；返回连接页显示已连接（「当前：xsj@127.0.0.1:2222」）；断开连接 → Idle + 5s 提示；停掉 sshd 后连接 → 自动重试中（第 2 次重试 14 秒倒计时 + 私钥提示）；「停止自动重试」→ 连接失败态 + 提示；重启 sshd 点「重新连接」→ 成功打开原生页；另测停 sshd 后连接再恢复 sshd，倒计时结束自动重试成功、自动取 token 打开原生页；主机弹层显示探针 2ms/刚连过，选中另一台 → Idle 并提示切换；添加 TestPC（表单输入、保存）→ 新主机成为当前、旧隧道断开、表单折叠；删除 TestPC（确认）→ 回到原主机；连接设置：切换自动连接写入 `auto_connect=false/true`、通知开关拉起系统权限并写入 `notif_turn_done=true/false`、重置信任确认弹层出现（取消）、诊断页显示状态+日志；全程无崩溃。
  - **未实机/未强制验证**：拨号挂起时点「取消连接」的迟到回程（靠 attempt 代数与旧有 cancel 验证，本轮未挂起拨号）、Rust supervisor 稳态重连触发 Reconnecting 的实机路径、通知权限拒绝分支、私钥选择器重新导入（沿用旧实现）、删空全部主机后的首次添加流程（仅有 golden/逻辑）、重试期间编辑停重试路径。这些均已有单元/静态逻辑或界面基线覆盖，待后续补真机回归。
  - **已知边界**：连接页主题跟随系统而非 Host 外观设置；主机列表选中不自动连是行为变更；`remoteHost` 表单不暴露但保留旧值；主机弹层 TCP 探针只测可达/延迟（非 SSH 认证）；诊断文本较大但只读全量日志尾部；自动重试仍由 Kotlin DshApp 驱动（迁移 Rust 仍属后续设计债）。
- **修复「我的电脑」出现两个相同主机（2026-12-20，fix/duplicate-hosts）**：用户截图显示 `xsj@192.168.0.133:22` 出现两条（另一条 `192.168.0.135` 正常）。原因是旧版本主机列表没有端点唯一约束：同一 `user@host:port` 被重复保存/迁移出多份不同 id 的副本（旧 `HostSwitcher` 时代也出现过；新连接页只是如实显示旧数据）。
  - 纯逻辑（`SshConfig.kt`）：`hostEndpointKey` 规范化 `user@host:port`（主机名小写、去两端空白、端口 1..65535，地址/账号缺失返回 null）；`dedupeHosts(hosts, activeId)` 同端点只留一条——重复组里**优先保留当前主机**（id/凭据不变），否则保留第一条；名字为空时从同组借一个非空名称；返回映射后的 activeId（active 失效退第一条）；`upsertHosts(hosts, config, newId)` 新增/更新时按 id 或同端点复用旧 id，清掉同端点其它副本；新增时名字为空保留旧名，编辑当前主机允许清空名字。
  - 落盘：`SshHosts.list(prefs)` 每次读取都去重并在有变化时写回（`ssh_hosts_json`/`ssh_active_host`/`ssh_json` 同步）；`SshHosts.upsert` 改用 `upsertHosts`（重复端点不再多出副本）；`SshHosts.setActive` 在 id 不存在时退到第一条，避免 active 与 `ssh_json` 脱节。旧重复数据会在新版首次读取（冷启动/主机弹层/保存）时自动合并，无需用户手动删除。
  - 测试：新增 `SshHostsDedupeTest` 9 项（端点规范化/非法输入、保留当前重复项、无 active 留第一条与漂移回退、空白名称合并、不同账号/端口/主机与未填全条目不合并、新端点复用旧 id、新主机追加、编辑清名并清副本、按 id 更新并清副本）；全量单测 121 项、verify、assemble、comments check 通过。
  - 模拟器复验：AVD 旧数据里正有两条 `xsj@127.0.0.1:2222`；安装新版后冷启动自动连接、返回连接页打开「我的电脑」只剩一条 `xsj@127.0.0.1`（当前）+ 其他不同主机；active 未变、连接正常。
  - 说明：按 `user@host:port` 去重（同机不同端口/账号仍会分开）；同端点但 remotePort/认证方式不同的副本会以当前/第一条为准（当前主机凭据不动）；被合并副本的 HostHealth 记录不再显示（按 id 键，保留项自己的健康记录继续生效）。
- **会话未读体验补齐：搜索行未读点与「标为已读」（2026-12-22，feat/unread-ux）**：上一轮接入会话未读后，搜索建议行仍不显示未读，会话菜单也无法把已读/未读切换；本轮补齐这两处移动端交互。
  - **文案/状态**：`NativeSessionRead.kt` 新增 `sessionReadToggleLabel(unread)`（未读→「标为已读」，已读→「标为未读」）。
  - **抽屉**：`NativeSessionDrawer` 新增 `onMarkRead: (String) -> Unit`；`DrawerSearchResultRow` 新增 `unread`/`unreadFailed` 参数，在标题后显示与主列表一致的 7dp 未读点（普通 accent、未读 failed 为 error 色），归档按钮与打开/取消归档逻辑不变；`DrawerSessionRow` 增加 `onMarkRead` 并传入 `DrawerSessionMenuContent`；`DrawerSessionMenuContent` 新增 `unread` 与 `onMarkRead`，菜单项文案按 `sessionReadToggleLabel(unread)` 动态显示「标为未读」/「标为已读」，点击分别走 `onMarkUnread`/`onMarkRead`。
  - **MobileDshApp**：抽屉新增 `onMarkRead = { id -> markSessionRead(id, showErrors = true) }`，复用已读 RPC 与乐观/回滚逻辑，失败时 toast；既有标为未读、自动已读、流同步不变。
  - **测试/验证**：`NativeSessionReadTest` 增加 `sessionReadToggleLabel(true/false)` 断言（测试总数仍为 279）；全量 Android **279 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：搜索建议行只有未读点，不能直接长按/菜单标已读（需打开会话）；归档会话菜单不提供阅读状态切换；未读状态未从 baseline 到达前菜单按「已读」展示；标已读错误仅 toast 后回滚，依赖后续流校正；仍无「全部标为已读」/工作区级未读汇总/未读筛选；未在 live Host/真机点验搜索行未读与菜单切换。
- **终端文本选择手柄（2026-12-22，feat/terminal-selection-handles）**：此前终端选区只能长按选词后按住拖动扩展，松手后无法再调整两端；本轮增加可见、可拖动的 Anchor/Focus 手柄。
  - **几何/命中**：`NativeTerminalSelection.kt` 新增 `TerminalSelectionHandle(Anchor, Focus)`、`TerminalHandlePoint`、`terminalSelectionHandleRadius(cellWidthPx)=max(9px, 0.36*cellW)`、`terminalSelectionHandlePoints`（两端分别位于 anchor/focus 单元底边附近，y=行底+0.45*radius，钳制在画布 radius..width/height-radius 内，保持原始 anchor/focus 不 normalized）与 `terminalSelectionHandleAt`（命中半径内返回最近手柄，距 Anchor/Focus 相同优先 Anchor，半径外 null）。
  - **交互/绘制**：`TerminalSurface` 获得 `onSelectionHandleDrag`；用 `rememberUpdatedState` 读取最新 selection/回调；新增首个 pointerInput 手势：按下落在手柄命中区（2.4*radius）时消费事件并持续把指针位置映射为 (row,col) 调用回调；`TerminalTabBody` 收到后按手柄身份直接更新 selection.anchor 或 focus（不规范化，跨过另一端时两端自然互换），清 `selectionBase`、更新 `selectionVersion` 与 `copyHint`；Canvas 在光标之后绘制两个白底 accent 描边的圆形手柄。原有长按选词/拖动、轻点取消、滚动/惯性、捏合缩放保持不变。
  - **测试/验证**：`NativeTerminalSelectionTest` 新增 1 项（半径 10→9、30→10.8；选区 (0,1)-(1,3) 两端坐标 19/28.05、39/48.05；命中 Anchor/Focus、远点 null；右下边界钳制 51/41 与重合时优先 Anchor；全量 **302 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：手柄仅在有选区时显示，位置固定在两端单元格底边；画布底部/右侧靠近边缘时手柄被钳制可能与文本重叠；拖动仅映射到当前视口单元格，不能拖到视口外自动滚动 scrollback；新 pointerInput 依赖消费事件与既有长按/轻点/滚动手势共存，未做 Compose 交互/截图/真机验证；多指触摸与手柄同时操作未验证；未更新 Roborazzi golden；选中后系统输出仍会按既有逻辑清除选区。
- **目录 Provider 清除已保存密钥并切回环境认证（2026-12-22，feat/catalog-clear-key）**：上一轮目录 Provider 编辑只支持补填/替换密钥，留空保留现有密钥；无法从移动端清除受管凭据并让 profile 回到环境认证路径。本轮补齐清除入口。
  - **数据**：`NativeCustomProvider.kt` 新增 `catalogProviderProfileClearingKey(existing)`：复制已有 profile（保留 displayName/headers/models 等高级字段）并移除 `apiKeyEnv`；`existing == null` 返回空对象；不修改原对象。
  - **UI/提交**：`CatalogProviderAddOverlay` 编辑模式新增 `clearKey` 状态与勾选项「清除已保存的 API 密钥（切回环境认证）」（说明「保存后会移除 profile 的 apiKeyEnv 并删除受管凭据。」）；勾选时禁用密钥输入与显示切换、清空已输入密钥、更新 placeholder/说明为清除提示；提交时若 `editing && clearKey`：先 `state.writeSet(row.settingsNs, row.settingsPath, catalogProviderProfileClearingKey(existing))`（失败提示「保存失败：…」），再 `credentials/unset` 到 `row.apiKeyEnv ?: derivedKeyRef`；成功回调「已清除 API 密钥并切回环境认证：…」，删除失败回调「提供商配置已保存，但删除 API 密钥失败：…；请稍后重试。」；非清除的替换/留空/添加流程保持不变。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（清除后 apiKeyEnv 不存在、displayName/headers/models 保留、原对象不变、null profile 返回空对象；全量 **301 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：清除后若 Host 环境未配置对应环境变量，该提供商可能无法调用模型；profile 移除 apiKeyEnv 与 credentials/unset 非事务，删除失败时配置已保存而旧凭据可能残留（提示可重试）；单勾选+保存无二次确认；仅目录 Provider 编辑覆盖层支持，自定义 Provider 表单仍无法清除已有密钥；`credentials/unset` 在无存储凭据时的 Host 行为未 live 验证；未做 Compose/截图/真机验证。
- **收尾验证与剩余工作（2026-12-24，docs/round256-wrapup）**：round 256/256（本轮为自动续跑上限）在设备仍离线的状态下对当前 `main` 做最终验证与范围确认；本轮不把目标标完成（设备验证未完成且仍有已知对齐缺口）。
  - **最终验证（`main` `4527a3a`，含 PR #313–#339）**：Android 全量 **474 项**单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；工作树干净；既有 golden 无变化；Rust 未改。
  - **设备状态**：最后一次安装仍是 2026-12-23 23:38:49 的分支构建（内容 <= #313）；`adb devices` 为空，`adb connect 192.168.0.162:45421` 仍 connection refused；round 230–255 的合并版未装。
  - **剩余工作**：①设备恢复后补装最新 main 并执行 round 254 清单（会话恢复、Launcher「上次会话」、终端查找复制行、工具卡选区、自动化记录复制提示、图片尺寸、HTML/表格样式、transcriptView 部分策略等）真机回归；②Web chat presentation 其余 policy（foldCompletedTurns/stepGrouping/liveProcessDetail/collapseTiming/foldedReplies）；③聊天 Markdown 表格 ≤4 列铺满；④HTML 完整 CSS（margin/width/border-radius/list-style/有序列表字母/罗马/none/caption 粘附等）；⑤Plugin 版本豁免 UI 等；⑥其余长期未真机验证项见上方条目限制。
  - **结论**：核心 Web 对齐与移动体验功能已大幅补齐（474 项单测、覆盖会话恢复/设置/文件预览/HTML/列表/表格/工具卡/自动化/终端等），但目标保持 active 而非 complete。
- **日志系统加固（2026-12-28，fix/logging-hardening）**：用户询问「日志系统健全吗？」审计结论：`DiagLog` 已有内存环形 600 条、磁盘 `diag.log` + 一代 `.1`、`token=` 打码、ApplicationExitInfo 上次退出摘要，但存在明显缺口：无 Java 未捕获异常栈捕获；文件只在启动时轮转（真机 `diag.log` 279KB / `diag.log.1` 410KB，已超 256KB 名义上限）；DSH 前端 console 警告携带整条 ~1.5KB 插件 URL、完整 session summary 刷日志；`NativeBridge` 在 JS 桥线程读 `webView.url` 的线程违规隐患；诊断缺设备/WebView/日志容量；H5 JS 异常未进 native 日志；`saveHost` 失败/probe 无日志。
  - **DiagLog 加固**：新增 `installCrashHandler()`：未捕获异常同步追加 `E/CRASH` 线程名 + 完整 Java 栈到 `diag.log` 与 ring，再链系统 handler；`DshApp.onCreate` 在 `DiagLog.init` 后立即安装；运行期写线程每 256KB 轮转（关旧 writer→`diag.log`→`diag.log.1`→重开），启动轮转保留；单条普通日志 4KB、崩溃栈 16KB 截断；`redact` 扩展 password/passwd/passphrase/secret/cookie/authorization（保留 token=），新增 `DiagLogRedactTest` 2 项；`fileInfo()` 输出当前/上一代大小与内存/队列上限。
  - **降噪与补盲**：`HarnessEventsClient` 会话摘要改为 id/name/origin/parent/cwd/blank/agentAvailable/projAsOf 紧凑字段；`MainActivity.onConsoleMessage` 消息 ≤300 字符、sourceId 去 query 只留尾部 90 字符；`NativeBridge` 用 @Volatile `bridgeAllowed` 替代 JS 线程读取 WebView.url（getState 仅返回缓存状态），新增 `logClient` 桥；H5 `window.onerror`/`unhandledrejection` 与 nativeJson 异常上报 native E 日志；`ConnectionManager` 增加 saveHost 失败/probe 结果日志，诊断新增设备厂商/型号/Android/SDK、WebView 版本与 `DiagLog.fileInfo()`。
  - **验证**：Android 全量 **40 项**单测（含 `DiagLogRedactTest` token/password/cookie/Authorization 打码与幂等、普通文本不变）、`node --check app.js`、comments check 18 个 Kotlin 文件、编译/assembleDebug 通过；`versionCode=49` / `versionName=0.2.6-webview`（8.7MB）已安装真机 `Success`，`lastUpdateTime=2026-12-28 15:28:35`；未人为制造真实崩溃验证 crash handler、未做真机长跑 256KB 轮转实测。
  - **日志审计发现的实际运行问题**：真机 `diag.log`（14:52–14:53）记录后台后 `tunnel state: reconnecting → connecting → connected`，随后 `DshEvents` 多次 `token exchange failed` 按 3s/6s/12s/24s/48s 退避，WebView console `[connection] connection lost, retry #9–#11` 持续；日志完整捕获到该连接生命周期问题（非日志缺失），下一轮可专项排查后台 Wi-Fi/隧道重连；`token=***` 已正确打码；`View.setRequestedFrameRate` 仍只存在于系统 logcat（DiagLog 不记系统日志，无影响）。
  - **剩余限制**：仅机内日志、无远程上报/遥测；仅保留一代轮转文件、内存 600 条；日志无级别过滤开关（仅 CSS 自定义状态告警过滤与 console 截断）；无 H5 自动化日志测试；崩溃处理链依赖系统 prev handler。
- **重新设计 WebView-only 软件逻辑（2026-12-28，refactor/webview-redesign）**：彻底移除原生 UI 后，原 WebView 壳仍沿用 2026-12-18 前 4000+ 行 MainActivity/HostSwitcher/UiKit 旧 View 连接逻辑；本轮重构为“本地 H5 连接页 + ConnectionManager 单一逻辑入口 + WebView 远程页”的 WebView-only 架构，全部连接屏 UI 与主机管理迁入内置 H5，原生层仅保留 WebView 壳/JS 桥与 Android 能力。
  - **逻辑层**：新增 `ConnectionManager.kt`（Phase idle/connecting/connected/retrying/failed；单一 owner 负责主机 CRUD/当前主机/自动连接偏好、`ensureTunnel` 拨号切换取消、`refreshLaunchToken`、Rust 自动重试镜像、tunnel alive/base 事件、401 换票重载、健康记录/TCP 探测、`stateJson` 与诊断文本）；新增 `HostDraft.kt`（`HostDraft.fromJson` + `mergeHostDraft` 纯逻辑，密码/私钥口令留空保留已存密钥、按 id/端点复用、端口校验与中文错误）；`HostDraftTest` 新增 4 项；`DshApp`/Rust 核心/SSH 隧道/token 抓取/事件通知保持。
  - **UI/桥**：内置 `android/app/src/main/assets/ui/{index.html,style.css,app.js}`：深/浅色自适应连接页、状态 hero、自动重试倒计时/进度、主机卡片（当前/认证方式/健康摘要）、连接/编辑/测试/删除、主机编辑底部弹层（密码/私钥文件+口令/高级端口，密钥不回显）、启动自动连接与任务提醒开关、重置信任电脑、运行诊断弹层+复制、版本与隧道地址；`NativeBridge` JSON 方法（ready/getState/refresh/saveHost/deleteHost/connectHost/connectActive/cancel/disconnect/retry/openWeb/setAutoConnect/setNotify/pickKey/probeHost/resetKnownHosts/diagnostics/copyText），仅本地页注入、远程 DSH 页移除/拒绝；远程页 `onBackPressed` 回本地连接页（避开历史栈回到无桥旧页面），本地页返回交由 H5 关弹层或退后台。
  - **MainActivity 精简**：从 3349 行旧 View 连接屏/多主机/诊断/错误页/令牌页/主机胶囊重写为 925 行 WebView 壳：本地 H5/远程页导航、token 交换+cookie 清理、401 自动换票（最多 2 次）、错误回本地页、文件选择/拍照 capture/下载/Mic 权限/Basic Auth/外链/多窗口/WebZoom/沉浸式、保活 WebView 与 context 切换；删除 `HostSwitcher.kt`(1138)、`UiKit.kt`(122)、`LegacyConnectDecisions.kt`(103)、`HostChipPosTest.kt`(126)；Console 过滤 DSH CSS 自定义状态告警噪声；`versionCode=48` / `versionName=0.2.5-webview`。
  - **验证**：编译/`testDebugUnitTest` **38 项**通过（含 `HostDraftTest` 4）、comments check 18 个 Kotlin 文件、`node --check app.js`、`git diff --check` 通过；产物 `apk-dl/dsh-handheld-0.2.5-webview.apk`（8.7MB）。AVD `dsh-test` 端到端验证：安装 v48 覆盖旧版；`adb reverse tcp:2222 tcp:22` + 临时把模拟器已存测试公钥加入本机 `authorized_keys`（测试后已移除，无残留）后，启动自动连接 `xsj@127.0.0.1` → 隧道 `http://127.0.0.1:3080` → autoFetchToken 成功 → 远程 DSH Web UI 加载成功；回退到本地连接页（无重复重载循环）→ 运行诊断弹层显示完整状态/日志并可复制 → 返回关闭弹层 → 打开「添加电脑」编辑弹层截图确认；无崩溃。真机安装 v48 Success（`lastUpdateTime=2026-12-28 11:14:58`），安装时手机锁屏尚未解锁，真机端到端 UI 交互待用户解锁后确认（v46 安装后日志曾显示自动连接+换票+openRemote 发起）。
  - **限制/后续**：旧的网页态可拖动主机胶囊/底部主机弹层被「返回本地连接页切换/打开」取代（远程页返回本地页会重新加载远程 SPA）；本机 SSH 探测为 TCP 连接（不验证认证）；本地 H5 无 Android accessibility 文本节点，uiautomator 无法读取；诊断/添加电脑弹层仅截图验证、保存/删除/私钥选择/通知权限弹窗/401 换票未逐项真机点击；模拟器临时 authorized_keys 已清理，手机已装 v48 但屏幕锁定；无 H5 自动化测试。
- **真机运行 log 检查 + 彻底移除原生 UI（2026-12-28，refactor/webview-only）**：用户在 WebView 版 v44 上要求检查运行 log 并“彻底放弃原生 UI”。本轮完成真机日志排查、删除全部原生 Compose UI 代码/依赖/测试并构建 WebView-only v45 覆盖安装。
  - **真机运行 log 检查（v44，PID 25608）**：`adb logcat` 无 `FATAL EXCEPTION` / `AndroidRuntime` 崩溃 / ANR；`DshHandheld` 显示 `onPageFinished: 正式页面加载完成 → ack=true url=http://127.0.0.1:3080/`，WebView 正常加载当前 DSH Web UI。发现两类非崩溃日志：① 切后台/打开系统文件选择器再回前台时出现 `DshEvents 事件流断开: WebSocket protocol error: Connection reset`、`Transport: token exchange failed` 与页面 console `[connection] connection lost, retry #N`，回前台约 0.2–1s 内 `tunnel state: reconnecting → connecting → connected`、事件流 `事件流就绪`、页面重载成功（隧道随 Activity 暂停被重置的既有行为，未改）；② `I/View setRequestedFrameRate ... WebViewChromium.onDraw` 每帧打印，单次 logcat 约 **52,207** 行（Android System WebView 的系统日志噪声，非 App 代码；`README` 已有 `adb shell setprop log.tag.View W` 降噪提示）。
  - **删除原生 UI**：删除 183 个 Kotlin 源文件（`Native*.kt`、`ConnectController/ConnectModels/ConnectActions/ConnectDecisions` 原生连接页、`AgentPresetPickerDialog`、`HostDirectoryPickerDialog`、`DshFonts/DshMobileTheme/DshMobileComponents` 及全部 `Native*Test`/Roborazzi/Compose 测试）、88 个资源文件（`lucide_ic_*`、字体、shortcuts.xml、screenshots golden、原生 UI 第三方许可证）；移除 Compose/Kotlin Compose/Roborazzi 插件与依赖（compose-bom/activity-compose/markdown-renderer/highlights/jsoup/androidsvg/pdfbox/terminal-emulator/coroutines/Robolectric/AndroidX test），移除 Manifest 中原生入口与快捷键元数据；`MainActivity` 删除「原生（实验）」入口、原生开关与 `EXTRA_OPEN_WEB` 分支；`DshApp` 删除原生会话事件总线/分享草稿/launcher 请求 flow 与 `PREF_LAST_SESSION_ID`；`isAuthRefreshRequired` 从 `NativeClientActivity` 移到 `AuthRefresh.kt`。保留 WebView 壳（`MainActivity`/`HostSwitcher`/`UiKit`/`WebZoom`/`TunnelOrigin`/`LegacyConnectDecisions`）、`DshApp`、`SshConfig`/`TokenFetcher`/`Notifier`/`HostHealth`/`HostChipPos` 与 Rust 核心（当前 `dsh-core` 源未改）。CI `test` job 改为 `:app:testDebugUnitTest`，移除 Roborazzi 报告路径。
  - **构建/验证**：编译通过（仅剩 deprecated 警告）；Android 全量 **43 项**纯 JVM 单测（`DshErrorMappingTest`/`HostChipPosTest`/`HostHealthTest`/`SshConfigTest`/`SshHostsDedupeTest`/`SshHostsTest`/`TunnelFailureHintsTest`）通过；comments check **19 个 Kotlin 文件**、`git diff --check` 通过；APK 从 32MB 降到 **8.7MB**（`versionCode=45 / versionName=0.2.2-webview`，debug 签名；产物 `apk-dl/dsh-handheld-0.2.2-webview.apk`）。真机覆盖安装 v44→v45 `Success`，`lastUpdateTime=2026-12-28 09:57:11`；启动后 WebView 冷启动自动连接 `xsj@192.168.0.133:22` → `http://127.0.0.1:3080/` 并成功加载当前 DSH 页面，无崩溃、无原生界面入口。
  - **限制/后续**：运行 log 中的后台隧道重置重连日志、Android System WebView 的 `setRequestedFrameRate` 帧率日志噪声仍在（非本轮新增）；WebView-only 后无原生实验入口，旧连接屏视图/多主机壳继续沿用；阅读器/终端/插件等能力完全依赖 Host Web UI；本轮未做除启动/加载外的 WebView 交互回归；README 已改为 WebView-only，原 `docs/native-mobile-web-parity-plan.md` 与 archive 作为历史保留。
- **真机验证：WebView 默认方案安装与端到端连接（2026-12-28，docs/webview-real-device）**：用户给出 Wireless debugging 配对信息后完成真机安装与实测，关闭 PR #344 中「真机离线未安装/未打通端到端」的限制。
  - **配对/安装**：`adb pair 192.168.0.162:44255 277748` 输出 `Successfully paired ... [guid=adb-R5CX2236E2M-NK5EDs]`；设备经 mDNS 自动出现（`adb-R5CX2236E2M-NK5EDs._adb-tls-connect._tcp`，mDNS 端口 40191；旧 37441 已 refused）；`adb install -r apk-dl/dsh-handheld-0.2.1-webview.apk` 输出 `Success`；安装前 `versionCode=43 / versionName=0.2.0-webview / lastUpdateTime=2026-12-28 01:54:23`，安装后 `versionCode=44 / versionName=0.2.1-webview / lastUpdateTime=2026-12-28 09:43:58`（保留旧数据，覆盖安装成功）。
  - **启动/连接/WebView 加载**：`am start .MainActivity` 后 `topResumedActivity=com.dshhandheld.app/.MainActivity`；logcat 无 FATAL EXCEPTION；日志显示 `onCreate: savedUrl=http://127.0.0.1:3080 ... retainedWebView=true sshPrefs=true` → `分支2 冷启动重连` → `autoConnectSsh: 冷启动恢复 xsj@192.168.0.133:22 → 远端 127.0.0.1:3080 auth=password` → `ensureTunnel(force=false) → base=http://127.0.0.1:3080` → `autoFetchToken: 收集到 2 个候选 / #1 验证=303 接受 / SUCCESS` → `screen: CONNECT → WEB` → `connectWeb: ... needsToken=true` → `onPageFinished: 正式页面加载完成 → ack=true url=http://127.0.0.1:3080/`。
  - **页面确认**：真机截图（1080×2340）显示 WebView 内为当前 DSH Web UI 会话「手机原生 UI 对齐与 Rust 重构…」，顶部有「对话 / 轨迹」tab 与右上 `⇄ xsj@192.168...` 主机胶囊，聊天内容/工具/思考行正常渲染；截图系统 toast「连接仅用于充电…」来自手机 USB 通知，与 App 无关。
  - **结论**：WebView 默认方案（v44）已在真机覆盖安装并成功端到端加载当前 DSH 0.3.0-rc.5 Web UI；`docs` 条目先前「真机离线未安装」限制已被本条关闭；本轮为文档记录，无产品代码改动。
- **切换回 WebView 默认方案（2026-12-28，feat/webview-default）**：用户在用最新 main 验证子智能体/DSH 0.3.0-rc.5 后，要求把 App 切回 WebView 方案并能覆盖安装当前 debug 版本。本轮**不回退 main 历史、不删除原生代码**：在最新 main 上恢复第 2a3aaba 版（2026-12-18 移除 WebView 前最后一版）连接屏/WebView 壳作为默认界面，原生 Compose 界面保留为连接屏品牌行「原生（实验）」入口；当前 Rust 核心（含子智能体 durable address / 子智能体模型选择等最新协议修复）继续使用。
  - **恢复/整合**：`MainActivity.kt` 恢复旧 WebView 壳（连接屏视图、WebViewClient/WebChromeClient、token 交换 / 401 令牌页、cookie 清理、错误页、下载、文件选择、麦克风权限、拍照 capture、Basic Auth、HostSwitcher 多主机切换/胶囊拖动）；恢复 `HostSwitcher.kt` / `UiKit.kt` / `WebZoom.kt` / `TunnelOrigin.kt` / `HostChipPos` 对象；旧 `ConnectDecisions` API 放入 `LegacyConnectDecisions.kt`（当前 `StartupDecision` 保留，原生页测试不破）；`HostSwitcher` 内旧 `HostHealth` 重复定义删除，继续用当前 `HostHealth.kt`。
  - **DshApp/偏好/Manifest**：`DshApp` 恢复 `retainedWebView` + `MutableContextWrapper` 的 `obtainWebView`/`releaseWebViewContext`、`pageBusy` getter、`PREF_OPEN_NATIVE`/`EXTRA_OPEN_WEB` 常量；WebView 版首次启动一次性把旧 `open_native_shell` 写为 false（以后仍可在连接设置里手动切回原生实验）；连接屏「连接后直接使用原生界面（实验）」开关默认关闭；AndroidManifest 恢复 `RECORD_AUDIO`/`MODIFY_AUDIO_SETTINGS` 与旧 WebView 时代入口（移除本次不消费的原生 launcher 快捷方式元数据与分享/处理文本 filter）；`versionCode=44`、`versionName=0.2.1-webview`，debug 签名与手机/模拟器当前 debug 构建一致（SHA-256 91c9c597…）。
  - **构建产物**：`apk-dl/dsh-handheld-0.2.1-webview.apk`（debug 签名，32MB；当前 Rust 核心重新编译 arm64-v8a + x86_64）；另一份更早的 `apk-dl/dsh-handheld-0.2.0-webview.apk`（v43，仅旧 WebView 基线无当前 Rust 修复）仍保留。
  - **测试/验证**：Android 全量 **485 项**单测（476 + 恢复的 `HostChipPosTest` 9 项）通过、Roborazzi verify、assembleDebug、comments check（110 个 Kotlin 文件）、`git diff --check` 通过；aapt2/apksigner 校验 versionCode 44 / versionName 0.2.1-webview / 包名 com.dshhandheld.app / debug 证书指纹与当前构建一致；AVD `dsh-test` 覆盖安装验证：既有 versionCode 42 → 安装 v44 成功（保留旧数据），启动进入 WebView 连接屏（品牌行含「原生（实验）」「诊断」、连接设置开关默认关闭、旧主机 `xsj@127.0.0.1:2222` 保留），WebView 首次创建成功，日志无 FATAL EXCEPTION；真机安装与端到端验证见「真机验证：WebView 默认方案安装与端到端连接（2026-12-28）」。
  - **限制/后续**：本轮未在模拟器打通到 SSH/DSH 的端到端连接（本机测试 sshd 127.0.0.1:2222 未运行，只有 22/3080），因此 WebView 实际加载当前 DSH Web UI 页面仍需真机/本地 sshd 验证；连接屏/主机切换沿用旧 WebView 版 View 实现（当前 Compose `ConnectController`/`NativeConnectScreen` 仍保留编译与截图测试但不参与启动）；旧壳不消费最新原生 launcher 快捷方式/系统分享/通知会话直达（通知仍会打开 MainActivity，但不会跳到具体会话）；原生实验页返回到 WebView 依赖系统 BACK 回连接屏/重开；无 WebView 真机交互兜底测试。
- **当前 DSH 0.3.0-rc.5 兼容检查 + 子智能体模型选择修复（2026-12-26，fix/subagent-model-selection）**：用户升级当前 DSH 后要求检查 Android 端和当前版本有无 bug。设备当前离线；本机 `dsh --version` 为 `0.3.0-rc.5`（release notes：rc.4→rc.5 仅 pwsh 省略 description 兼容与前台命令超时转后台状态显示）。
  - **协议兼容审计**：从 `android/app/src/main` + `rust/dsh-core/src` 提取全部实际调用的 RPC endpoint（61 个直接/流式方法，含 session/follow/events/prompt、subagents/prompt/interruptByUser、agentTeams/setEnabled、models/catalog、messageFeedback/*、settings/*、terminal/*、workspaceFiles/*、schedule/*、pluginManager/* 等），逐一对照当前 DSH `typert.host.js` descriptor：全部存在；未发现方法被改名/删除（忽略测试/事件/MIME 字符串）。当前 `session/follow` 等子智能体路由已在 PR #341 修复；`session/selectModel` 仍是问题。
  - **发现并修复**：子智能体聊天页模型选择器仍调用 `session/selectModel`，当前 Host `resolveAgent` 会以 `subagent ownership`（`session/agent-busy`）拒绝；新增 `NativeSessionAddress.subagentSelectModelArgsJson(childSessionId,provider,model,reasoningEffort?)` 与 `NativeClientActivity.subagentSelectModel`（`subagents/selectModelByUser`，request 包装，空白 effort 省略）；`NativeMobileUi.applyModel` 对 `origin=subagent` 且有 parentSessionId 的会话改走新接口；`NativeMobileChat` 会话菜单对子会话隐藏「重命名」「归档会话」「设定目标」（Host 对应 session/rename、workspace/archiveSession、goals/create 为普通会话/Agent 路由，当前无 subagent 等价接口），保留复制 Markdown/下载日志/复制 Session ID/返回首页。
  - **测试/验证**：扩展 `NativeSessionAddressTest` 断言 `subagents/selectModelByUser` 请求（childSessionId/provider/model/effort 及空白省略；无新增方法 / 全量 **476 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（105 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：手机离线，本轮未安装/未真机点选子会话模型或验证隐藏菜单；`permissionPresets/set`、`session/updateQueue`、`session/fork` 等子会话行为未逐项真机验证（Host 部分允许 continuable）；DSH 0.4.0-alpha.2（会话全文搜索、工作区多目录、Forge 拆分、workspace/session-stop 参数变化等）未在本轮兼容审计范围；无 Compose 交互测试。
- **真机验证：子智能体会话可打开 + Agent Teams 面板（2026-12-24，docs/subagent-address-verify）**：用户截图反馈子智能体会话底部红色「会话流错误：session/agent-busy: subagent Sessions require their durable parent address」，同时询问多智能体功能是否已加入。设备在 round 256 后重新上线，round 257 完成最新 main 安装与真机抽查。
  - **安装/启动**：`adb devices` 出现 `adb-R5CX2236E2M-NK5EDs._adb-tls-connect._tcp device`；从 `main`（含 PR #313–#341）重新 `cargo ndk` + `:app:assembleDebug` 并 `adb install -r` 输出 Success，`dumpsys package` 为 `versionName=0.2.0`、`lastUpdateTime=2026-12-24 23:37:48`；`am start .MainActivity` 后进入 `NativeClientActivity`，根会话标题「手机原生 UI 对齐与 Rust 重构安装」正常显示。
  - **Agent Teams 面板**：根会话右侧面板 →「开始」→「智能体团队」正常打开；「开启智能体团队协作」开关为开启态；共享任务显示 12 项（已完成、负责人/负责人名等）；向下滚动显示子智能体目录（`impl-drawer`、`审查文件预览改动`、`审查流式与闪烁修复` 等，含「可继续对话 · 创建于 4 天前」）。
  - **子智能体会话打开**：点击子智能体「审查文件预览改动」→ 顶部显示「子智能体 · 来自「手机原生 UI 对齐与 Rust 重构安装」 + 返回父会话」→ 历史记录完整加载（2 轮 27 步、用量 158K tok、12月20日 10:33 等），底部未出现红色会话流错误；`logcat` 无 `follow 流错误`/`agent-busy`/`parent address`/`FATAL EXCEPTION`（期间仅见 uiautomator 的 AndroidRuntime 启动日志）。打开的子会话 id 为 `7ce53718-...`，证明 `NativeSessionAddress` 的 subagent address follow 修复在真机生效（截图中的 `cbe04030-...` 未单独打开）。
  - **未执行**：为避免触发真实 Agent 回合，未在子会话发送消息/上传图片/停止；未验证 `subagents/prompt` 与 `subagents/interruptByUser` 真机链路（已有纯逻辑测试）；子会话模型/权限/预设/队列操作仍走通用 session 路由，未被本轮验证；其余 round 254 清单（冷启动恢复、Launcher「上次会话」、终端查找复制、工具卡选区、自动化记录复制、图片尺寸、transcriptView、HTML 预览样式）仍待逐项回归。
  - **状态**：手机在线并已装最新 main；工作树干净；main 全量 **476 项**单测（含 NativeSessionAddressTest 2 项）通过；本轮为文档记录，无产品代码改动。
- **子智能体会话 durable parent address（2026-12-24，fix/subagent-session-address）**：打开子智能体会话时底部红色「会话流错误：session/agent-busy: subagent Sessions require their durable parent address」；Host `validateAddress` 要求 follow/events 使用 `kind=subagent` 且带 `parentSessionId/childSessionId/mode`，而 Android `openFollow`/`loadOlder` 一直发普通 `kind=session`；子会话 prompt 与停止也分别需要 `subagents/prompt` / `subagents/interruptByUser`（`session/cancel` 会被 subagent ownership 拒绝）。
  - **纯逻辑**：新增 `NativeSessionAddress.kt`：`sessionAddressJson(sessionId,parentSessionId)`（有父→kind=subagent/mode=unknown，无父→kind=session）；`sessionFollowArgsJson`；`sessionEventsArgsJson(beforeSeq,maxMessages=30)`；`subagentPromptArgsJson(sessionId,contentJson,mode,requestId)`（delivery=queue/steer，仅 text/image，file 附件抛「子智能体会话暂不支持文件附件」，空白/非法/空内容抛错）；`subagentInterruptArgsJson(childSessionId)`。
  - **客户端/UI**：`NativeClientActivity.openFollow(sessionId,parentSessionId)` 子会话走 `openRawStream("session/follow", ...)`；`loadOlder(sessionId,beforeSeq,parentSessionId)` 子会话走 `rpcRaw("session/events", ...)`；`sendPrompt/sendPromptContent(..., parentSessionId)` 子会话走 `authed { it.rpc("subagents/prompt", ...) }`；`cancelSession(sessionId,parentSessionId)` 子会话走 `interruptSubagent` (rpcEnvelopeRaw subagents/interruptByUser 并解析 ok/error) 新增 `interruptSubagent`；`NativeAgentTeamPanel` 停止子智能体改用 `interruptSubagent`；`NativeMobileChat` follow LaunchedEffect key 增加 `session.parentSessionId`，follow/send/loadOlder/stop 传递父会话 id，子会话选择文件附件时提前 toast；普通根会话与既有路径保持不变。
  - **测试/验证**：新增 `NativeSessionAddressTest` 2 项（根/子 address、follow/events 参数、prompt delivery/content 过滤与非法 file/空/空白/非法 JSON、interrupt 参数；方法 2 / 全量 **476 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（105 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改；随后设备在线，已安装最新 main 并真机验证见「真机验证：子智能体会话可打开 + Agent Teams 面板（2026-12-24）」。
  - **限制/后续**：子会话 follow 使用 mode=unknown（Host 仅在非 unknown 时校验目录 mode）；子会话文件附件仍不支持（Host prompt schema 仅 text/image）；子会话的队列编辑/模型/权限/预设选择等仍走通用 session 路由，可能被 Host 拒绝；未在真机验证错误消失与子会话可发送/停止；无 Compose 交互测试。
- **HTML 无序列表符号 list-style-type（2026-12-24，feat/html-list-style-type）**：无序列表 marker 固定为实心圆点 `•`，忽略 inline/CSS `list-style-type`（disc/circle/square/none），Web 中的空心圆/方块/无符号列表无法还原。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `listStyleType`（仅 disc/circle/square/none）并在 merge 覆盖；`parseHtmlStyleAttribute` 解析 `list-style-type`（其余值忽略）；`NativeHtmlTable` 新增 `htmlListBullet(styleType)`：circle→`◦`、square→`▪`、none→空、缺省/非法→`•`（trim/忽略大小写）。
  - **UI**：`NativeFilePreviewRenderers` 列表分支读取容器 `listStyleType`，li 的 `list-style-type` 优先于容器；marker 用 `htmlListBullet(...)`，容器 value/倒序/定宽 22dp 与文本/图片布局不变；有序列表编号逻辑不受影响。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `listStyleTypeMapsBulletsAndInherits`（null/disc/circle/square/none、空白/大写、decimal 回退、parser 四值/大小写/非法、merge 覆盖；方法 17 / 全量 **474 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只支持无序列表的 disc/circle/square/none 与列表容器/li inline；有序列表的 lower-alpha/upper-alpha/roman/none 与 `list-style` 简写/list-style-image 未解析；marker 颜色仍固定 textTertiary；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **阶段汇总：round 217–253 真机待回归清单（2026-12-24，docs/round254-wrapup）**：测试手机自 2026-12-23 23:38:49 安装 `feat/session-restore` 分支构建后 adb 离线（`adb devices` 空、`adb connect 192.168.0.162:45421` 一直 connection refused）；round 230–253 的合并版均未安装到设备。
  - **设备已装**：`versionName=0.2.0`、`lastUpdateTime=2026-12-23 23:38:49` 的分支构建（内容 <= PR #313 冷启动恢复上次会话）；#314 起的 caption-side/表格/列表/边框/HR/摘要等 HTML 预览、Launcher「上次会话」快捷方式、终端查找复制行、工具卡选区、自动化记录复制提示词、图片尺寸 HUD、transcriptView 部分策略均未装。
  - **待真机优先回归**：①冷启动/强停重开是否回上次会话（#313；安装后首启尚未选中会话即掉线，真实恢复未实测）；②Launcher 长按第三项「上次会话」与 stale 会话清偏好（#316）；③终端查找复制匹配行按钮/提示（#317）；④工具卡 I/O/终端/diff/grep 长按选区与点击文件/URL 不冲突（#318/#330）；⑤自动化运行记录复制提示词/已复制态（#327）；⑥图片预览 HUD 尺寸与旋转后显示（#334）；⑦《工作步骤展示》简洁/标准/详细/完全展开对 run_code 程序根初始展开与已完成思考摘要的影响（#332/#333）；⑧HTML 预览小表铺满 1–4 列、caption-side: bottom、th 居中、块/列表/details/summary 背景/padding/边框、blockquote 引用条、hr 样式、ol start/reversed/li value、details/pre 样式（#314/#319/#320/#321/#322/#323/#324/#325/#326/#328/#329/#331/#335/#336/#337）。
  - **当前验证（main `a2bd729`）**：Android 全量 **473 项**单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 全部通过；既有 golden 无变化；Rust 未改；工作树干净。
  - **仍存 Web 对齐缺口（未在本阶段实现）**：Web chat presentation 其余 policy（foldCompletedTurns/stepGrouping/liveProcessDetail/collapseTiming/foldedReplies）、聊天 Markdown 表格 ≤4 列自动铺满（库组件固定单元格宽）、HTML margin/width/border-radius/list-style-type/caption 粘附等完整 CSS、Plugin 版本豁免 UI、相机/多图灯箱/设置搜索等部分交互仍缺真机实测（见前述条目限制）。
  - **设备恢复后执行**：`cargo ndk` + `:app:assembleDebug` + `adb install -r`，`dumpsys package` 确认 `lastUpdateTime`，再按上列清单逐项回归；若仍离线则保留该清单待下一次设备在线时使用。
- **HTML summary box 样式（2026-12-24，feat/html-summary-style）**：上一轮 details 已支持背景/padding/边框，但 `<summary>` 行自身 inline/CSS `background`/`padding`/`border` 仍未作为盒样式渲染（仅文字级 span 样式生效），Web 中可点击标题行的底色/边框丢失。
  - **UI**：`NativeFilePreviewRenderers.HtmlDetailsBlock` 把 summary Row 包进 `HtmlBlockStyledBox(parseHtmlStyleAttribute(summary.attr("style")))`；背景/四边 padding/边框复用块样式；箭头与标题文本、clickable 展开/收起、高度/字体/颜色逻辑不变；无样式时直通。
  - **测试/验证**：复用既有 `HtmlBlockStyledBox`；本轮为 Compose 包装改动，无新增纯逻辑/测试方法（全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：summary 的样式来自净化后 summary 自身 style（不继承 details 背景/边框，符合 CSS）；summary 内图片仍按 inline alt，非大图；标记箭头颜色仍固定 textSecondary；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 列表容器 box 样式（2026-12-24，feat/html-list-container-style）**：上轮只给 li 包了 `HtmlBlockStyledBox`；`ul`/`ol` 容器自身的 `background`/`padding`/`border` 仍未应用（Web 列表整体底色/缩进/描边丢失）。
  - **UI**：`NativeFilePreviewRenderers.HtmlBlock` 的 `ul/ol` 分支改为先解析 `listStyle = parseHtmlStyleAttribute(el.attr("style"))`，把整个列表 Column 包进 `HtmlBlockStyledBox(listStyle)`，复用背景/四边 padding/边框（uniform solid / drawBehind）；li 自身样式与 HTML list 属性/编号/隐藏/图片逻辑不变；无样式时直通。
  - **测试/验证**：复用既有 inline 解析/块样式辅助；本轮为 Compose 包装改动，无新增纯逻辑/测试方法（全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：列表容器与 li 各自边框不合并、嵌套列表各自盒模型；marker 颜色/list-style-type 仍固定；不解析 margin/width；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 列表项 box 样式（2026-12-24，feat/html-list-item-style）**：`ul/ol` 列表项 `<li>` 的 inline/CSS `background`/`padding`/`border` 虽由内联解析器保存，但列表渲染只读 hidden，样式未套到列表项（Web 的 markdown/文档列表项高亮、缩进/描边丢失）。
  - **UI**：`NativeFilePreviewRenderers.HtmlBlock` 的列表分支把每个 li 先解析为 `liStyle`，hidden 判定用该结果；li 内容 Row（编号/圆点 + 文本/图片列）整体包进 `HtmlBlockStyledBox(liStyle)`，复用块容器背景/四边 padding/边框逻辑（uniform solid / drawBehind），无样式时直通；编号/倒序/`value`/图片/嵌套内容逻辑不变。
  - **测试/验证**：复用既有 `parseHtmlStyleAttribute`/`htmlBlockBorder`/`HtmlBlockStyledBox`；本轮为 Compose 包装改动，无新增纯逻辑/测试方法（全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：列表容器 `ul/ol` 自身 background/padding/border 未包裹（仅 li 生效）；列表项 marker 颜色/列表符号样式（list-style-type）仍固定；li border 不参与相邻项合并；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **图片预览 HUD 显示像素尺寸（2026-12-24，feat/image-preview-resolution）**：图片/SVG 预览底部 HUD 只有缩放百分比/适应宽度/100%/旋转/复制，手机上看不到原图像素尺寸（选图、判断清晰度/压缩成果时不便）；Web 文件头一般带尺寸信息。
  - **纯逻辑**：`NativeFilePreviewRenderers` 新增 `formatImageResolution(width, height)`：输出 `宽 × 高`，非正数按 1 处理。
  - **UI**：`ZoomableBitmapPreview` 底部 HUD 行在百分比前加入 `formatImageResolution(bitmap.width, bitmap.height)`（`p.textTertiary`、11sp），保留横向滚动与既有全部按钮/手势。
  - **测试/验证**：扩展 `NativeImagePreviewTest`（1200×800、0/-3→1×1、640/0→640×1；无新增方法 / 全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅图片/SVG 预览（PDF/表格无）；显示的是解码后 Bitmap 尺寸（已应用 EXIF 方向/采样，非原文件元数据）；旋转后坐标不换序（仍为原 Bitmap 宽高）；HUD 窄屏多一段文字更紧；无 Compose/真机视觉验证；手机仍离线，本轮未安装。
- **工作步骤展示 compact 隐藏已完成思考预览（2026-12-24，feat/chat-settled-reasoning-preview）**：round 248 仅消费 `ui-chat.transcriptView` 的 `programCallsOpen`；Web `POLICIES.settledReasoningPreview` 在 compact 模式下为 false（已完成的思考头部不显示文本预览），mobile 仍恒显示首行摘要。
  - **纯逻辑**：`NativeChatPresentation` 新增 `transcriptSettledReasoningPreview(raw)`：normalize 后不等于 compact 即 true（standard/detailed/verbose/未知/null 均 true）。
  - **启动/UI**：`MobileBootstrap` 新增 `settledReasoningPreview`（由 transcriptView 推导）；`loadMobileBootstrap` 返回；`NativeMobileUi` 传入 `NativeMobileChatScreen`；`ChatReasoningRow` 新增参数默认 true，摘要改为 `if (running || settledReasoningPreview) 首行摘要 else ""`；已完成且 compact 时折叠头部仅显示「思考」，展开内容/翻译仍可用；running 摘要不变。
  - **测试/验证**：扩展 `NativeChatPresentationTest.transcriptViewControlsProgramCallsOpen`（compact false；standard/detailed/verbose/null/unknown true；无新增方法 / 全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅头部预览隐藏，思考展开后的文本/翻译不受设置影响；running 时仍显示摘要；Web 其余 policy（foldCompletedTurns/stepGrouping/liveProcessDetail/collapseTiming/foldedReplies）仍未接入；设置修改不热更新；无真机/Compose 交互验证；手机仍离线，本轮未安装。
- **工作步骤展示设置驱动程序调用展开（2026-12-24，feat/chat-transcript-program-collapse）**：`ui-chat.transcriptView`（简洁/标准/详细/完全展开）在设置页可改，但聊天页从未消费；程序调用根（run_code/cua_run_code 等）此前恒默认展开，与 Web `POLICIES.programCallsOpen`（仅 verbose 展开、其余收起）不一致。
  - **纯逻辑**：新增 `NativeChatPresentation.kt`：`normalizeTranscriptView(raw)` 归一 compact/standard/detailed/verbose（大小写/空白容忍，normal/expanded/空/未知→detailed）；`transcriptProgramCallsOpen(raw)` 仅 verbose 返回 true。
  - **启动/UI**：`MobileBootstrap` 新增 `programCallsOpen`，`loadMobileBootstrap` 解析 `ui-chat` namespace 的 `transcriptView`（失败回退 detailed/false）；`NativeMobileUi` 把 `bootstrap.programCallsOpen` 传入 `NativeMobileChatScreen`；`ChatToolRootRow` 新增 `programCallsOpen` 参数（默认 true 保持既有截图/测试），初始 `expanded = initialExpanded ?: (isProgram && programCallsOpen)`；两个 tool 调用点（历史/流式）传入聊天页设置；普通工具行初始收起逻辑不变。
  - **测试/验证**：新增 `NativeChatPresentationTest` 1 项（compact/standard/detailed/verbose、空白/大小写、normal/expanded/null/unknown 归一；programCallsOpen 仅 verbose 真；方法 1 / 全量 **473 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（104 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅消费 `programCallsOpen`，Web 其余 policy（foldCompletedTurns/stepGrouping/liveProcessDetail/settledReasoningPreview/collapseTiming/foldedReplies）未接入；默认 detailed 现在程序调用根初始收起（此前展开），展开状态仍按 row.key 记忆；设置修改后在 bootstrap 刷新/重进前不热更新；无真机/Compose 交互验证；手机仍离线，本轮未安装。
- **HTML details/pre 边框样式（2026-12-24，feat/html-details-pre-border）**：round 237 已让 details/pre 读取背景/文字色/padding，但 details 仍固定 0.5dp 边框、pre 无边框；块容器边框模型（htmlBlockBorder）未接入这两类元素，Web 的 details/pre 描边与虚线仍丢失。
  - **UI**：`NativeFilePreviewRenderers`：`details` 计算 `htmlBlockBorder(blockStyle)`，有自定义边框时均匀 solid 用 `Modifier.border(width,color,detailsShape)`，其余用 `drawHtmlBlockBorder`；无边框样式保持默认 0.5dp `borderL2`；`pre` 也读取 `htmlBlockBorder(style)`，均匀 solid 用圆角 10dp 的 border，其余用 `drawHtmlBlockBorder`，无边框时不画；背景/padding/文字色与选区逻辑不变。
  - **测试/验证**：复用 round 238/245 的 `htmlBlockBorder`/`drawHtmlBlockBorder`，无新增纯逻辑/测试方法（全量 **472 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`details` 自定义 non-uniform 边框在 clip 后按矩形画，圆角与虚线角部可能被裁剪；`pre` 的 border-radius/height/margin 未解析；保留 details 默认 0.5dp 边框/pre 默认无边框；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **工具卡 diff/grep 文本可选择（2026-12-24，feat/tool-diff-grep-selection）**：round 234 给通用 I/O、终端、搜索恢复、网页回答与计划卡加了选区；`ToolGrepCard` 的匹配行与 `ToolDiffsCard` 的 +/- 行仍只能查看，无法长按局部复制（diff 只有「展开其余/收起」而无复制）。
  - **UI**：`NativeMobileChat` 给 `ToolGrepCard` 每个匹配 `Row` 包 `SelectionContainer`（文件路径 clickable 行仍不包，保持点击打开文件）；`ToolDiffsCard` 的可见 diff 行 `Column` 整体包 `SelectionContainer`（文件头路径 clickable 与「展开其余/收起」仍在外层）；保留原行前缀/word 高亮/行号/截断逻辑。
  - **测试/验证**：本轮为 Compose 交互包装，无新增纯逻辑/测试方法（全量 **472 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：grep 只能按单行匹配选取，不能跨匹配/跨文件连续选择；glob 路径、read/skill 代码块、web_fetch 状态/URL、todo/auto-review 卡仍未加选区；`SelectionContainer` 与折叠/滚动的长按交互未真机验证；无 Compose 交互测试；手机仍离线，本轮未安装。
- **HTML blockquote 引用条样式（2026-12-24，feat/html-blockquote-bar）**：blockquote 左侧引用条固定 2dp `borderL3` 实线：忽略 `border-left`/`border` 的宽度、颜色与线型；上一轮块边框接入后如果 blockquote 写了 `border-left` 还会同时出现 `HtmlBlockStyledBox` 的左边框与固定竖条（双线）。
  - **纯逻辑**：`NativeHtmlTable` 新增 `HtmlQuoteBar(widthDp, colorArgb, lineStyle, visible)` 与 `htmlQuoteBar(style)`：宽度取 `borderLeftWidthDp ?: borderWidthDp`，缺省 2dp；显式 0/none 时 0dp 并隐藏；颜色取 `borderLeftColor ?: borderColor`；线型取 `borderLeftStyle ?: solid`。
  - **UI**：`NativeFilePreviewRenderers` 抽出 `Modifier.drawHtmlBlockBorder(border, fallback, skipLeft)` 供块边框复用；`HtmlBlockStyledBox` 新增 `skipBorderLeft` 参数（blockquote 传 true，避免与引用条双线）；blockquote 引用条按 `htmlQuoteBar` 用 Box(solid) 或 Canvas(dashed/dotted) 绘制，颜色缺省 `p.borderL3`，默认仍 2dp 实线；子块 padding/背景/边框逻辑保持。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `htmlQuoteBarDefaultsAndUsesLeftBorder`（默认 2dp/无颜色/solid；border-left 4px dashed 红；border 简写 1px solid 绿；border none 隐藏；border-left-width 0 隐藏；width 3px 无边色；方法 16 / 全量 **472 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`border-right/top/bottom` 样式不会影响引用条；引用条宽度固定列宽无 CSS border-image；隐藏条后左侧 start padding 仍为 10dp；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 表格 ≤4 列铺满（2026-12-24，feat/html-table-small-fill）**：HTML 预览表格每列固定 150dp 并按列数横向滚动，窄表（1–4 列）在手机上缩成左侧一小块，空出右侧大片区域；旧计划将其记为「≤4 列自动铺满」缺口。
  - **纯逻辑**：`NativeHtmlTable` 新增 `htmlTableWidthDp(columnCount, viewportWidthDp, preferredCellDp=150)`：1–4 列返回 `max(列数×150dp, 视口宽)`，超过 4 列或非有限视口返回自然宽；`htmlTableCellWidthDp` 为表格宽/列数（至少 1 列）。
  - **UI**：`NativeFilePreviewRenderers.HtmlTable` 用 `BoxWithConstraints` 取可用 `maxWidth`，`tableWidthDp = htmlTableWidthDp(layout.colCount, maxWidth.value)`；内层 Box 宽度从固定 `150dp×列数` 改为 `tableWidthDp.dp`；自定义 Layout 的 cellWidth 改为 `tableWidthDp / colCount`（保留跨列/跨行/边框/表头布局），>4 列或视口更窄仍横向滚动。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `htmlTableFillsSmallColumnTables`（2/3/4 列在 200/320/360/600dp 视口下铺满或保持自然宽、5 列不铺满、0 列、NaN/Infinity 回退；方法 15 / 全量 **471 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只作用于文件预览的 HTML 表格（聊天 Markdown 表格仍由库组件固定单元格宽滚动）；列数为 1–4 时始终等宽铺满，未按内容/CSS width/colspan 百分比分配；嵌套表格/视口等于自然宽边界未截图验证；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **自动化运行记录复制提示词（2026-12-24，feat/schedule-history-copy）**：自动化任务「运行记录」卡展示当次触发 prompt（长文本可展开），但无法复制或局部选中；Web 端 prompt 可直接选中/复制，手机端需要整段重录或去会话里找。
  - **UI**：`NativeJobsAutomation.AutoHistoryCard` 将 prompt `Text` 包进 `SelectionContainer`（支持长按选取）；在展开/收起行同排新增「复制提示词」按钮（`LocalContext` + `ClipboardManager` 写入 `ClipData.newPlainText("自动化任务提示词", prompt)`，成功后标签变「已复制」）；原 3 行截断/展开收起逻辑、时间/送达会话/打开会话等不变。
  - **测试/验证**：本轮为 Compose 交互接入，无新增纯逻辑/测试方法（全量 **470 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只覆盖运行记录里的 prompt，不覆盖任务列表标题/送达会话 id 复制；「已复制」仅本卡内存态，刷新/重组后重置；复制失败无 toast；`SelectionContainer` 与 maxLines 省略号/长按展开交互未真机验证；无 Compose 交互测试；手机仍离线，本轮未安装。
- **HTML ol reversed / li value（2026-12-24，feat/html-ol-value-reversed）**：上轮 `<ol start>` 条目仍缺 `reversed` 与 `<li value>`：白名单未保留这两个属性，渲染器按固定递增计数，无法还原倒序步骤或单项指定编号。
  - **纯逻辑**：`NativeHtmlTable` 新增 `htmlOrderedListValue(raw)`：trim 后解析整数并 clamp 到 ±1,000,000，非法值返回 null。
  - **UI**：`htmlSafelist()` 给 `ol` 放行 `reversed`、给 `li` 放行 `value`；`HtmlBlock` 列表分支：有序列表起始编号为 `start` 属性（若在）或 `reversed` 时可见 li 数量（至少 1）或 1；顺序遍历 li 时若 `value` 有效则覆盖当前编号；每项显示当前编号后按 `reversed` 递减或递增；隐藏 li 仍跳过且不参与可见数量；无序圆点不变。
  - **测试/验证**：扩展 `NativeHtmlTableTest.orderedListStartDefaultsAndClamps` 增加 `htmlOrderedListValue`（null/abc/7.0→null；3、" 3 "→3；-2→-2；±999999999 clamp 到 ±1,000,000；无新增方法 / 全量 **470 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`reversed` 仅按可见 li 数量起算，start+reversed 组合按 start 起算；隐藏 item 不计但不验证浏览器精确编号；li value 之后的续编号按 value±1 继续（与常见浏览器一致但未做多浏览器对照）；仅文本编号；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 有序列表 start（2026-12-24，feat/html-ol-start）**：HTML 预览的有序列表固定从 1 编号，忽略 `<ol start="N">`（白名单也未保留 `start` 属性），Web 中从指定编号开始的步骤/列表无法还原。
  - **纯逻辑**：`NativeHtmlTable` 新增 `htmlOrderedListStart(raw)`：trim 后解析整数，非法/空白/0/负数回退 1，超 1,000,000 clamp 到 1,000,000。
  - **UI**：`NativeFilePreviewRenderers.htmlSafelist()` 为 `ol` 放行 `start` 属性；`HtmlBlock` 的 `ul/ol` 分支计算 `listStart`（有序取 helper、无序为 1），编号文本从 `(index + 1)` 改为 `(listStart + index)`；无序圆点、子项内容/图片/层级逻辑不变。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `orderedListStartDefaultsAndClamps`（null/空/空白/非数字/0/负值→1；3、" 3 "→3；999999999→1,000,000；"7.0" 非法→1；方法 14 / 全量 **470 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：不支持 `reversed` 属性与 `<li value>` 单项覆盖；嵌套 ol 的编号仍由嵌套元素独立按自身 start/1 编号；样式表无法改列表编号；仅做文本编号无 CSS counter/list-style-type（如 a. / i.）；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML hr 边框/背景样式（2026-12-24，feat/html-hr-style）**：HTML 预览的 `<hr>` 固定为 0.5dp `borderL2` 实线，忽略 inline/CSS `border-top`/`border`/`border-*` 与 `background`，Web 的分隔线颜色/线型/粗细无法还原。
  - **纯逻辑**：`NativeHtmlTable` 新增 `HtmlHrLine(widthDp, colorArgb, lineStyle, visible)` 与 `htmlHrLine(style)`：优先 `borderTopWidthDp ?: borderWidthDp`，其次 `background`（1dp）；无宽度默认 0.5dp 实线；显式宽度 0 且无背景则 `visible=false`；颜色取 `borderTopColor ?: borderColor ?: background`；线型取 top/right/bottom/left 中首个 style（缺省 solid）。
  - **UI**：`NativeFilePreviewRenderers.HtmlBlock` 的 `hr` 分支改为读取 style：`visible=false` 不渲染；solid 用 `Box(height=widthDp).background(color)`（颜色缺省 `p.borderL2`）；dashed/dotted 用 `Canvas` 画水平线（dash 4/3dp、dot 1/3dp、Round cap）；普通 `<hr>` 仍保持原 0.5dp 灰色实线。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `htmlHrLineUsesBorderOrBackground`（默认 0.5dp/无颜色/solid；border-top 2px dashed #112233；background 1dp 红；border none 隐藏；border none + background 仍显示；方法 13 / 全量 **469 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍不解析 height/margin/width 属性；`background` 只取纯色，不支持渐变/图片；`border: none` 无背景时完全隐藏（不保留原默认分隔线）；双线/inset 等线型按 solid 近似；仅支持水平线，无 vertical；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML border-*-width 长写（2026-12-24，feat/html-border-width-longhand）**：上轮块边框条目记录限制「`border-*-width` 长写仍不解析」；内联样式解析器只支持 `border-width` 1–4 值简写，`border-top-width`/`border-right-width`/`border-bottom-width`/`border-left-width` 被忽略，Web 表格/块逐边宽度无法还原。
  - **纯逻辑**：`NativeHtmlInlineStyle.parseHtmlStyleAttribute` 新增 `border-top-width`/`border-right-width`/`border-bottom-width`/`border-left-width` 四个分支，复用 `parseCssBorderWidthDp`（px/pt/sp、thin/medium/thick、0..8dp，非法值忽略），仅写对应边 `borderTop/Right/Bottom/LeftWidthDp`，不动其他边与颜色/样式。
  - **测试/验证**：扩展 `NativeHtmlTableTest.blockBorderDefaultsToZeroAndMapsStyle`（原 border + border-left-style: dotted + border-bottom-width: 3px 现在解析正确；新增四条长写 1/2/0/4 与 border-width 四值 bottom 3 断言；无新增方法 / 全量 **468 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅接受 px/pt/sp 与 thin/medium/thick/0；负值/百分比/em/var 等忽略；`border-*-width: 0` 只置宽度 0 不重置 style；应用于单元格与块容器边框共用模型；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 块容器边框（2026-12-24，feat/html-block-border）**：上一轮 `HtmlBlockStyledBox` 只渲染 block background/padding；`div`/`section`/`blockquote` 等块上的 CSS `border`/`border-*` 虽由内联解析器保存，但仍不显示（Web 块的描边丢失）。
  - **纯逻辑**：`NativeHtmlTable` 新增 `htmlBlockBorder(style: HtmlInlineStyle): HtmlTableCellBorder`：复用表格单元格的四边宽度/颜色/样式字段，但缺省宽度 0（普通块无边框），支持 border 简写、四边覆盖、`border-width` 1–4 值与 dashed/dotted/none。
  - **UI**：`NativeFilePreviewRenderers.HtmlBlockStyledBox` 读取该边框并应用：均匀 solid 用 `Modifier.border`；其余用 `drawBehind` 按边画线（dash 4/3dp、dot 1/3dp + Round cap，none/宽度 0 跳过，缺省颜色回退 `p.borderL1`）；背景、四边 padding、无样式直通逻辑保持；`HtmlTable` 单元格仍走自己的边框渲染。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项 `blockBorderDefaultsToZeroAndMapsStyle`（空样式默认 0、border 2px dashed 红 + border-width 四值/left dotted、bottom 3、非 uniform；方法 12 / 全量 **468 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`border-*-width` 长写仍不解析（仅 border/border-width 简写）；border-radius/圆角/双线/inset 等样式仍按 solid 近似；块边框没有像表格那样处理相邻边框合并；仅应用在 blockquote 与 div/section/article/main/header/footer/nav/aside/figure/figcaption，`details` 仍固定 0.5dp 边框；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML details/pre 内联样式（2026-12-24，feat/html-details-pre-style）**：`HtmlDetailsBlock` 只解析 blockStyle 传给子块，details 自身固定 0.5dp 边框与 10/6dp 内边距，忽略 background/padding；`pre` 固定 `p.codeBg`/12/10dp，忽略 style 的 background/color/padding。
  - **UI**：`NativeFilePreviewRenderers`：`pre` 分支读取 `parseHtmlStyleAttribute`，背景取 style.background 回退 `p.codeBg`，文字颜色取 style.color 回退 `p.textPrimary`，padding 四边取 style 值回退原 12/10dp；`details` 的 Column 用 `background + detailsShape(10dp)` 铺块色，padding 四边取 style 值回退原 10/6dp，原有 0.5dp borderL2 边框与展开/收起交互不变。
  - **测试/验证**：本轮为 Compose 样式接入，无新增纯逻辑/测试方法（全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：details/pre 的 border/margin/width 仍不解析；pre 仅纯色背景无圆角之外的 CSS；details background 仅取自身 style（不继承父背景），默认仍固定 0.5dp 边框/圆角 10dp；pre 的 color 只影响整体文本不处理内联 span；无 HTML 截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 块容器背景/padding（2026-12-24，feat/html-block-container-style）**：HTML 预览只把 background/padding 用在表格单元格、caption、图片等特定元素；`div`/`section`/`blockquote` 等普通块的 inline/CSS 级联样式只下传文字样式，背景和 padding 完全不渲染，Web 中整块底色/留白丢失。
  - **UI**：`NativeFilePreviewRenderers.HtmlBlock` 的 `blockquote` 与 `div/section/article/main/header/footer/nav/aside/figure/figcaption` 分支改走新的 `HtmlBlockStyledBox(style)`：读取 `parseHtmlStyleAttribute(el.attr("style"))` 的 `background` 与四边 `padding`（0..48dp），有值时用 `Box(fillMaxWidth + background + padding)` 包裹子块；无背景/无 padding 时直接调用 content 零开销直通，原布局/子块继承样式（`inheritedStyle` 仍传）不变。
  - **测试/验证**：本轮为 Compose 包装改动，无新增纯逻辑/测试方法（全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍不解析 border/margin/width/min-height/border-radius；背景不继承（符合 CSS，但父块背景不会自动传给子块）；`details` 保持固定边框/padding、其自身 background 未应用；`pre`/列表/段落仍按原固定样式；padding 上限 48dp；无 HTML 块截图/Compose 断言；手机仍离线，本轮未安装。
- **HTML 表格 th 默认居中（2026-12-24，fix/html-th-center）**：`HtmlTableCellBody` 的 fallbackAlign 只取 tr 的 htmlTextAlign，`<th>` 未显式对齐时按 `TextAlign.Start` 左对齐，而浏览器 UA 默认 `th` 居中。
  - **UI**：`NativeFilePreviewRenderers.HtmlTable` 传给 `HtmlTableCellBody` 的 `fallbackAlign` 改为 `row?.let { htmlTextAlign(it) } ?: if (header) TextAlign.Center else null`；cell inline style/旧式 align 仍优先；tbody 普通单元格缺省仍 Start；竖向对齐/背景/边框等不变。
  - **测试/验证**：本轮为单行对齐回退改动，无新增纯逻辑/测试方法（全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：th 内含图片时 fallbackAlign 只影响文字列，图片仍按原 Column 布局；head 默认居中无法通过 caption/cell 未解析的 CSS 文本对齐（如 text-align:end 的类/样式表匹配由既有 htmlTextAlign 处理）；无 HTML 表格截图/Compose 断言；手机仍离线，本轮未安装。
- **工具卡片文本可选择（2026-12-24，feat/tool-card-text-selection）**：此前只有用户气泡、上下文注入与助手 Markdown 包了 `SelectionContainer`；工具卡输出/命令/搜索恢复/网页搜索回答/计划正文仍只能整卡复制或无法局部选择。
  - **UI**：`NativeMobileChat` 给 `ToolIoSection` 文本（I/O 通用卡输出，保留 150dp 高限与纵向滚动）、`ToolTerminalCard` 的 command 与 output（保留 224dp 高限）、`ToolSearchRecovery`、`ToolWebSearchCard` 的回答 `MobileMarkdown`、`ToolPlanCard` 的计划 Markdown 与 result 都包上 `SelectionContainer`；可点击路径/URL/来源行不包，避免影响点击打开文件/链接；原有复制按钮/全屏查看不变。
  - **测试/验证**：本轮为 Compose 交互包装，无新增纯逻辑/测试方法（全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：grep/glob 匹配行与路径、read/skill 代码块（仍只有复制按钮）、web_fetch URL/状态、diff/todo/auto-review 等卡未加选区；`SelectionContainer` 与内部纵向滚动/长按点击的交互未真机验证；无 Compose 交互测试；手机仍离线，本轮未安装。
- **终端查找复制匹配行（2026-12-24，feat/terminal-find-copy-line）**：终端查找条只有输入/计数/Aa/上一处/下一处/关闭，找到匹配后只能滚到行并手动选区复制，手机上多一步。
  - **UI**：`NativeTerminalScreens.TerminalTabBody` 搜索条在 `Aa` 与「上一处」之间新增复制 icon（`复制匹配行`，无匹配时禁用）；新增 `copyFindLine()`：取 `findMatches[findCursor.coerceIn(...)]` 的整行 `line` 写入剪贴板（`ClipData.newPlainText("DSH 终端", line)`），成功 `copyHint` 显示「已复制第 X 行 N 个字符」，失败「复制失败」；按行号仍是 transcript 逻辑行号。
  - **测试/验证**：无新增纯逻辑/测试方法（全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：复制整行而非仅匹配子串；空匹配/游标越界安全；搜索条增加一个按钮窄屏更紧；无 Compose/真机验证；手机仍离线，本轮未安装。
- **Launcher 快捷方式「上次会话」（2026-12-24，feat/last-session-shortcut）**：冷启动恢复上次会话已实现，但长按桌面图标只有「新建会话/插件管理」两个入口，不能直接从桌面继续上次会话。
  - **平台**：`NativeAppActions.kt` 新增 `ACTION_OPEN_LAST_SESSION` 与 `isOpenLastSessionAction`；`MainActivity` 新增 `handleOpenLastSessionIntent`：读取 `DshApp.lastSessionId()`，非空则 `requestOpenSession(id)`，否则 `requestNewConversation()` 回首页，action 改为 `ACTION_MAIN` 防重放；onCreate/onNewIntent 的 `openWorkspace` 条件加入该请求。`res/xml/shortcuts.xml` 新增 `open_last_session`（`lucide_ic_clock`、标签「上次会话/继续上次会话」、action → MainActivity），`strings.xml` 增加文案。
  - **UI/行为**：通知/上次会话直达在找不到目标时把提示从「未找到通知对应的会话」改为通用的「未找到对应的会话」，并在目标等于当前 `lastSessionId` 时清空偏好避免下次仍尝试恢复已删除/归档会话。
  - **测试/验证**：扩展 `NativeAppActionsTest`（OPEN_LAST_SESSION 识别、拒绝其他 action/空/null；无新增方法；全量 **467 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅静态快捷方式（共三个），没有最近会话列表/动态图标；无已存会话时回首页；目标已归档/删除时 toast + 清偏好回首页；无真机 launcher 长按截图/自动化；手机仍离线，本轮未安装。
- **补充上次会话偏好持久化测试（2026-12-24，test/last-session-prefs）**：round 230 冷启动恢复上次会话已有 `restoredLastSession` 纯逻辑测试，但 `DshApp` 实际 SharedPreferences 的保存/读取/清空未覆盖；手机离线期间补自动化验证。
  - **测试**：新增 `NativeLastSessionPrefsTest`（Robolectric，sdk 35）：`ApplicationProvider` 取真实 `DshApp`，验证初始为空、空/纯空白 id 忽略、`rememberLastSessionId(" s1 ")` trim 存 `s1`、覆盖为 `s2`、`clearLastSessionId` 后为空；同时运行现有 `NativeSessionRestoreTest` 通过。
  - **验证**：全量 Android **467 项**单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮仅测试文件新增。
  - **限制/后续**：只覆盖偏好读写清空，未覆盖 Compose 启动 effect 的实际 UI 选择/真机强停恢复；手机仍离线，真机回归仍待设备恢复；无新的产品行为变更。
- **HTML caption-side: bottom（2026-12-24，feat/html-caption-side）**：HTML 表格的 `<caption>` 固定在表格上方，忽略 CSS `caption-side: bottom`（Web 支持把标题放到表格下方）。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `captionSide`（仅 top/bottom）并在 merge 覆盖；`parseHtmlStyleAttribute` 解析 `caption-side`（其余值忽略）；`NativeHtmlTable` 新增 `htmlCaptionAtBottom(styleRaw)`。
  - **UI**：`NativeFilePreviewRenderers.HtmlTable` 抽出 `HtmlTableCaptionBlock(caption, atBottom, onOpenUrl)`；`captionAtBottom` 决定标题在表格 Box 前或后渲染，缺省/非法仍顶部；标题默认 padding 在底部时改为 top 6/bottom 0（显式 padding 仍优先）；对齐/背景/内联 span 行为不变；表格本身不变。
  - **测试/验证**：扩展 `NativeHtmlTableTest.parsesCaptionAlignment`（caption-side bottom/top/非法值 + `htmlCaptionAtBottom`；无新增方法；全量 **466 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅支持 top/bottom；不解析 margin/caption 宽度/对齐组合外的 CSS；caption 位于表格垂直滚动外层，滚动表格时标题不粘附；无 caption 截图/Compose 断言；手机仍离线，本轮未安装。
- **冷启动恢复上次会话（2026-12-23，feat/session-restore）**：用户反馈「打开软件不会默认回到上一个会话」；此前 `MobileDshApp` 的 `selectedSession` 初始恒为 null，冷启动/重进原生页固定落在「探索未至之境」首页。
  - **持久化**：`DshApp` 新增 `PREF_LAST_SESSION_ID = "native_last_session_id"` 与 `lastSessionId()/rememberLastSessionId(id)/clearLastSessionId()`（普通 prefs，与自动连接/通知同文件）；`selectSession` 选中会话时写入；显式回首页（返回键/`onBackHome`）、抽屉「新会话」、新会话快捷请求、分享草稿切首页、当前会话被 api-session/removed 移除时清空。
  - **恢复**：`NativeMobileUi` 新增一次性 `didRestoreLastSession` 与 `LaunchedEffect`（loading/loadError/sessions/archivedIds/待直达请求变化时触发）：加载完成且无通知/分享/新会话/插件直达请求、当前无选中会话时读取偏好；归档则清空；先在 sessions 查找，未找到再 `loadSessions(includeSubagents = true)` 支持子智能体会话；找到即 `selectSession`（会写回/已读逻辑），找不到清空偏好回首页。纯逻辑 `NativeSessionRestore.restoredLastSession(storedId, sessions, archivedIds, blocked)` 处理 trim/空/阻塞/归档/匹配。
  - **测试/验证**：新增 `NativeSessionRestoreTest` 1 项（命中、trim、空/空白、归档、缺失、阻塞、其他归档不影响；全量 **466 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（103 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只恢复最后选中的会话 id，不恢复滚动位置/右栏/设置页/输入草稿（草稿另有 store）；恢复相当于重新打开会话（会标记已读）；未找到/归档会清空偏好；显式回首页后下次启动回首页；加载失败的保留策略依赖下次 refresh 重试；分支构建已于 23:38:49 安装，但 adb 随后离线，仅验证了首次启动首页（尚无已存 id），强制停止后自动回 Halogen 会话的真机回归待设备恢复。
- **HTML 表格 border-style 虚线/点线（2026-12-23，feat/html-table-border-style）**：HTML 表格边框只按实线绘制；解析器虽识别 `solid/dashed/dotted/...` 文案，但除了 none/hidden 都没有保存，Web 表格的虚线/点线无法还原。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `borderTopStyle/borderRightStyle/borderBottomStyle/borderLeftStyle` 并在 merge 覆盖；`parseCssBorderStyleToken` 把 none/hidden→none、dashed/dotted 保留、solid/double/groove/ridge/inset/outset→solid（近似）；新增 `parseCssBorderStyleShorthand`（1–4 值）；`parseCssBorderShorthand` 改为返回 `Triple(width, color, style)`；`border` 写四边样式、`border-top/right/bottom/left` 只写对应边、`border-style` 1–4 值展开、新增 `border-*-style` 长写（none 置该边宽度 0）；含 none 的 border-style 仍把四边宽度置 0 保持旧语义。
  - **模型/渲染**：`HtmlTableCellBorder` 增四边样式字段与 `topStyle()/rightStyle()/bottomStyle()/leftStyle()/uniformStyle()`，`isUniform()` 同时比较样式；统一且 solid 仍走 `Modifier.border`；其余情况在 `drawBehind` 按边绘制，dashed 用 `PathEffect.dashPathEffect(4dp/3dp)`、dotted 用 `1dp/3dp` + `StrokeCap.Round`，none/宽度 0 不画；double 等按实线近似。
  - **测试/验证**：扩展 `NativeHtmlTableTest.parsesTableCellBorders`（2px dashed 四边、border-style 三值展开、border-top-style/dotted、bottom none 置宽、border 简写重置样式、double→solid、cell 同/混样式 helper；无新增方法；全量 **465 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：double/groove/ridge/inset/outset 用 solid 近似；虚线/点线节距固定 dp，未做 CSS dash 自定义；混合 border-style 含 none 仍把四边宽度置 0；仅表格单元格；非 uniform 仍四边直线、相邻 cell 可能重叠；无边框截图/Compose 断言/真机验证；手机在线但本轮未重装 APK。
- **修复移动端 UI 协程取消被当作加载错误（2026-12-23，fix/mobile-ui-cancellation）**：真机快速返回首页/刷新时，抽屉曾显示一次红色错误「The coroutine scope left the composition」；logcat 无 crash。
  - **根因**：`MobileDshApp` 的 `LaunchedEffect(refreshKey)` 用 `catch (t: Throwable)` 捕获所有异常并写入 `loadError`；Compose 在刷新/离开组合时取消旧协程，取消异常（message 即 The coroutine scope left the composition）被当成加载失败显示；且 `finally { loading = false }` 可能覆盖新 effect 的 loading=true。
  - **修复**：`NativeMobileUi.kt` 该 effect 在 `catch (Throwable)` 前 `catch (ce: CancellationException) { throw ce }`，移除 `finally`，仅在成功/真实错误路径置 `loading=false`；同样给 `applyModel`、`applyPermission`、首页发送 `scope.launch` 的 catch 加 `CancellationException` 透传，避免取消时弹失败 toast 或残留 sending 状态错误（取消时保持发送态由组合销毁回收）。
  - **测试/验证**：无新增纯逻辑/测试方法（全量 **465 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：本轮仅排查 `NativeMobileUi` 的 catch 点，其它文件 `catch(Throwable)` 是否误捕取消未全量审计；真机错误为快速操作瞬态，未在新构建上复现/回归（手机在线但本轮未重装）；无 Compose 交互自动化测试。
- **HTML 表格 caption 对齐/背景/padding（2026-12-23，feat/html-table-caption-style）**：HTML 预览的 `<caption>` 只作为固定左对齐、2dp/bottom 6dp 的 12sp 文本渲染，忽略 CSS `text-align`/旧式 `align`、`background` 与 `padding`（Web 默认居中且支持样式）。
  - **纯逻辑**：`NativeHtmlTable.kt` 新增 `HtmlCaptionAlign { Start, Center, End }` 与 `htmlCaptionAlign(styleRaw, alignAttr)`：默认 Center（对齐浏览器 UA 默认），inline `text-align` 优先于旧式 `align`，left/start、right/end、其余 center。
  - **UI**：`NativeFilePreviewRenderers.HtmlTable` 把 caption 包进 `Box(fillMaxWidth)`：有 `style.background` 时铺整行背景色；padding 取 style 的 paddingLeft/Right/Top/Bottom，缺省 2/2/0/6 dp；Text 使用 `captionAlign` + `fillMaxWidth`，保留 `htmlInlineAnnotated` 的颜色/字号等 span（并支持 caption 内联 style 的丰富样式）；表格其余部分不变。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项（空/默认、text-align left/center/right、align 属性、inline 优先于 align、start/end；方法 11 / 全量 **465 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：默认 caption 从旧左对齐改为居中（对齐 HTML 默认但可能改变现有窄表观感）；padding 仅读 inline style（经 inherit 合并），缺省仍沿用旧 2/bottom 6；背景只取 caption 自身 style；不支持 `caption-side: bottom`/`text-transform` 等；无 caption 截图/Compose 断言；未真机验证；手机在线但本轮 APK 未重新安装。
- **真机验证：终端查找大小写/多命中（2026-12-23，docs/round226-find-case-verify）**：round 224 留下「Aa 未实际切换、多命中未验证」的缺口，本轮真机补测。
  - **步骤/结果**：Halogen 会话 → 右栏新建终端（bash）→ 键盘输入 `echo Hello hello HELLO` 并回车，终端显示该行；打开查找（自动聚焦）输入 `hello` + Enter，默认忽略大小写计数 `1/3`；点 `Aa`（蓝底选中）后变为 `1/1`（仅小写 hello）；再点 `Aa` 关闭大小写、点两次「下一处」→ 计数 `3/3`，底部提示 `第 3/3 处 · 行 3`；无崩溃。
  - **观察**：`Aa` 选中态/计数转换与多命中循环正常；行号提示从 1 行文本显示为第 3 行（transcript 前导行计入），与实现一致；命中都在同一行，未覆盖跨行滚动定位。
  - **仍待真机**：多行分布命中时的滚动位置（`scrollOffsetForTranscriptLine`）、上一处从首项回绕、长按选区与搜索条互斥、超长 transcript 上限 200；手机保持在线。
- **终端查找自动聚焦（2026-12-23，feat/terminal-find-autofocus）**：真机 round 224 发现打开终端查找搜索条后输入框未聚焦，必须先点一下输入框才会弹键盘、才能输入查询，手机上多一步操作。
  - **UI**：`NativeTerminalScreens.TerminalTabBody` 新增 `findFocusRequester = remember(engine.terminalId) { FocusRequester() }` 与 `LocalSoftwareKeyboardController.current`；`LaunchedEffect(findOpen)` 在查找打开时 `runCatching { findFocusRequester.requestFocus() }` 并 `keyboardController?.show()`；搜索条 `MobTextField` modifier 追加 `.focusRequester(findFocusRequester)`；其余空查询/计数/Aa/上一处下一处/关闭逻辑不变。
  - **真机验证（21:38:33 安装）**：启动应用 → Halogen 会话 → 右栏开始 → 新建终端（bash）→ 点击查找 icon 后，UI dump `EditText focused=true`、`dumpsys input_method` 显示 `mInputShown=true`/`mIsInputViewShown=true`（未再点击输入框）；直接 `input text deepseek` + Enter 后字段 `deepseek`、计数 `1/1`；无 `FATAL EXCEPTION`/`AndroidRuntime`。
  - **验证**：全量 Android **464 项**单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改；`adb install -r` 输出 Success（`lastUpdateTime=2026-12-23 21:38:33`）。
  - **限制/后续**：`requestFocus`/`show` 为 best-effort（`runCatching`），系统拒绝/延迟时仍可能无键盘；长按选区使搜索条暂时隐藏时焦点可能丢失；无 Compose UI 自动化测试（依赖真机 dump）；未验证 `Aa` 大小写实测/多命中；手机保持在线。
- **真机验证：终端查找（2026-12-23，docs/round224-terminal-verify）**：手机恢复在线后继续补真机抽查，验证 round 213/221 的终端查找与大小写切换入口。
  - **路径**：Halogen 更新优化会话 → 右栏「开始」→「新建终端」卡 → 终端页签为 `bash`；右上角查找 icon（`查找终端文本`）打开顶部搜索条（输入框、命中计数、`Aa`、上一处/下一处/关闭）。
  - **操作/结果**：点击输入框（Gboard 弹出，按键栏上移），`input text deepseek` 后需按 Enter 提交 IME composing，字段显示 `deepseek`、计数 `1/1`；点击「下一处」底部显示 `第 1/1 处 · 行 1`；按返回关闭搜索/面板回到会话，logcat 无 `FATAL EXCEPTION`/`AndroidRuntime`。
  - **观察**：真机确认搜索条布局、命中计数、上一处/下一处按钮、`Aa` 按钮存在；本次未实际切换 `Aa` 做大小写对比（单测覆盖 ignoreCase），未验证多命中跳转/滚动位置/复制行；中文 IME composing 时计数不更新，需提交候选后才刷新。
- **真机验证：设备恢复与用量明细/拍照入口（2026-12-23，docs/round223-device-verify）**：自 round 156 起测试手机离线，期间 156–222 的合并版均未安装；本轮设备重新出现在 adb，补齐最新 main 安装与真机抽查。
  - **安装/启动**：`adb devices` 出现 `adb-R5CX2236E2M-NK5EDs._adb-tls-connect._tcp device`（`adb connect 192.168.0.162:45421` 返回 connection refused 但已在线）；从当前 `main` 重新 `cargo ndk` + `:app:assembleDebug`，`adb install -r` 输出 `Success`；`dumpsys package` 为 `versionName=0.2.0`、`lastUpdateTime=2026-12-23 21:08:59`；`am start .MainActivity` 后 `topResumedActivity` 为 `NativeClientActivity`，首页深色「探索未至之境」正常，logcat 无 `FATAL EXCEPTION`/`AndroidRuntime`。
  - **用量明细**：打开「Victory-xmem…」「Halogen 更新优化」会话，Halogen 已完成 Turn 尾部显示「用量 149K tok」；点击后弹出「本轮用量」：`149,139 tok`、提供方/模型 `commandcode / deepseek/deepseek-v4.1-flash`、缓存命中 `99.4%`、未缓存输入 `847 tok`、缓存读取 `148,224 tok`、输出 `68 tok`、底部「关闭」；截图深色卡片、分隔线、右侧数值对齐正常；按返回关闭无崩溃。
  - **拍照入口**：Halogen 会话点击 composer「+」菜单，出现「添加 / 添加图片 / 拍照（使用相机拍摄图片发送）/ 粘贴图片 / 添加文件 / 指令…」；未实际启动系统相机（避免真实拍照操作），相机启动/压缩路径留待后续真机。
  - **更正**：round 222 known-issues 条目写于设备恢复前，其中「手机仍离线，本轮 APK 未安装」已过时，已就地改为真机补充说明；最新 main 版本于 21:08:59 安装并启动验证。
- **Turn 用量明细弹窗（2026-12-23，feat/turn-usage-detail）**：Web 的 TurnUsagePanel 点击「用量」弹出本轮明细（总计/提供方模型/缓存命中/未缓存输入/缓存读写/输出/推理）；此前手机只显示紧凑「用量 N tok」纯文本，无明细入口（旧计划记为「性能与用量 detailed 弹窗未做」）。
  - **模型**：`ChatRow` 新增 `usageInput/usageCacheRead/usageCacheWrite/usageReasoning/usageRoute`（可空/空串，兼容旧数据）；`applyAssistantMessage` 在 `usage` 有对应 key 时记录 input/output/cacheRead/cacheWrite/reasoningTokens，并从 `message.source` 的 provider/model 生成「提供方 / 模型」；`ChatTurnTail` 同字段，`deriveTurnTails` 从最终助手行复制。新增 `formatExactTokenCount(value)`（三位千分位，负数→0）与 `formatCacheHitPercent(cacheReadTokens, promptTokens)`（1 位小数，clamp，不合法/null）。
  - **UI**：`NativeChatComponents.ChatTurnActionsRow` 的用量图标+文字改为可点击小区域（按 anchorRowKey 记忆 `usageOpen`），打开 `ChatTurnUsageDialog`（`ChatFadeDialog` 淡入）：标题「本轮用量」+ 精确总 tok、分隔线、按存在性显示提供方/模型、缓存命中、未缓存输入、缓存读取、缓存写入（非 0）、输出（含「其中推理 N tok」），底部「关闭」；原复制/反馈/分支/朗读/时间行布局不变。
  - **测试/验证**：`NativeChatModelTest` 新增 1 项（精确计数 0/负数/999/1,000/12,345/123,456/1,234,567；缓存命中 1/3、2/2、10/5、0/5、非法负数/0 分母/负 prompt；方法 23 / 全量 **464 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：明细仍取 Turn 尾部最终助手行（非所有步累加，与既有 tail 语义一致）；route 仅在 `message.source` 同时有 provider/model 时显示，流式/缺失时为空；缓存命中按 `max(0,total-output)` 近似、1 位小数、不显示 Web 的精确区分百分位；未接性能统计（TTFT/解码速度）、无复制；缺字段时对应行隐藏；未真机/Compose 截图/交互验证（真机补充见 round 223）；本轮 APK 于合并后设备恢复时安装。
- **终端查找大小写切换（2026-12-23，feat/terminal-find-case）**：上轮终端查找固定忽略大小写，无法按大小写精确匹配（如只在日志/代码中找 `HELLO` 或区分大小写的变量名）。
  - **纯逻辑**：`terminalFindMatches(lines, query, maxMatches = 200, ignoreCase = true)` 新增 `ignoreCase` 参数并传给 `String.indexOf`；默认行为不变。
  - **UI**：`NativeTerminalScreens.TerminalTabBody` 新增 `findCaseSensitive` 状态（按 engine.terminalId remember）；`findMatches` 的 remember key 加入 `findCaseSensitive`，调用时 `ignoreCase = !findCaseSensitive`；搜索条在命中计数前增加「Aa」小按钮（选中时 accent 背景/文字），点击切换；查询/大小写/开关变化重置 `findCursor`；关闭查找时一并重置为忽略大小写。
  - **测试/验证**：扩展 `NativeTerminalSearchTest.findsLiteralTerminalMatches`（ignoreCase=false 下 `hello` 仅行 0/4、`HELLO` 仅行 3，ignoreCase=true 仍 0/1/3/4；无新增方法；全量 **463 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍只支持字面量查找，不支持正则/整词/大小写持久化；无匹配高亮与复制行；搜索条增加一个按钮在窄屏更紧凑；状态按终端 tab 记忆、关闭重置；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **HTML 表格 per-side border color（2026-12-23，feat/html-table-side-colors）**：上轮 per-side border 只补了四边宽度，颜色仍只有统一 `borderColor`；`border-top/right/bottom/left` 的颜色被写到全局、`border-color` 多值 / `border-*-color` 长写被忽略，Web 表格逐边颜色无法还原。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `borderTopColor/borderRightColor/borderBottomColor/borderLeftColor` 并在 merge 覆盖；`splitCssValueTokens` 抽取供 border/border-color 共用（保留 `rgb(...)` 括号内空格）；新增 `parseCssBorderColorShorthand`（1–4 颜色）；`border-top/right/bottom/left` 简写颜色只写对应边不再污染全局 `borderColor`；`border-color` 1 值重置四边覆盖并写 base、2–4 值按 CSS top/right/bottom/left 展开；新增 `border-*-color` 长写；`border` 简写清空四边宽度与颜色；`HtmlTableCellBorder` 增 side color 字段、`topColor()/rightColor()/bottomColor()/leftColor()/uniformColor()`，`isUniform()` 同时要求四边宽度与有效颜色一致；`htmlTableCellBorder` 映射颜色。
  - **渲染**：uniform 路径用 `uniformColor()`（回退 `p.borderL1`）继续 `Modifier.border`；非 uniform 的 `drawBehind` 四边分别取对应有效颜色回退 `p.borderL1` 画线；默认统一边框路径不变。
  - **测试/验证**：扩展 `NativeHtmlTableTest.parsesTableCellBorders`（side 颜色/仅 border-top 不写全局、border-color 2–4 值、border-*-color 长写、border-top-color 覆盖、border-color 重置、border 简写清空 side color、cell 颜色 helper 与同色 uniform；无新增方法；全量 **463 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 parser 支持的 CSS 颜色（hex/named/rgb/hsl 等）与 `border-*-color` 单值；不支持 CSS 变量/渐变坐标；`border-style none` 只置宽度 0、颜色字段保留；不支持 border-collapse；非 uniform 仍是四边直线、相邻 cell 边框重叠；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **后台任务面板搜索（2026-12-23，feat/jobs-search）**：手机端 Jobs 面板（会话后台任务）只有刷新/展开/停止，任务较多时只能滚动逐个看；此前自动化任务页已有搜索，但会话后台任务缺本地过滤。
  - **纯逻辑**：`NativeJobView` 由 private 改 internal；新增 `filterJobViews(jobs, query)`：忽略大小写 trim，匹配 id/kind/label/status/progress/detail 与 `jobStatusLabel(job, effectiveJobStatus(job))`（运行中/正在停止/已完成/已取消/已失败），空查询返回全部。
  - **UI**：`NativeJobsPanel` 新增按 sessionId 的 `jobQuery`；已加载且 jobs 数 ≥4 时在标题下渲染 `MobTextField`（placeholder「搜索后台任务标签、状态或详情」），少于 4 时忽略查询；`shownJobs = filterJobViews(jobs, activeQuery)`，任务流错误条仍在 LazyColumn 顶部，行与停止/展开逻辑不变；无匹配显示「没有匹配的后台任务。」与提示文案。
  - **测试/验证**：`NativeJobsHistoryTest` 新增 1 项（空/空白、中文标签、进度、kind 大小写、detail、已完成/运行中/已失败状态标签、kind 批量、无匹配；全量 **463 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅过滤当前会话后台任务，不影响自动化任务页与 schedule history；加载中/错误空态仍按原逻辑；少于 4 个任务不显示搜索框；无清除/计数/高亮；停止确认与展开状态不随过滤重置；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **文件/聊天图片 EXIF 方向（2026-12-23，feat/preview-image-exif）**：上轮只给系统相机拍照链路加了 EXIF 方向纠正；文件预览图片（`decodeImageFile`）与聊天附件/会话 Markdown 图片（`loadImage`/`loadMarkdownImage`）仍直接 `BitmapFactory` 解码，手机照片可能横竖颠倒（Web `<img>` 按 EXIF 自动旋转）。
  - **逻辑**：`NativeCameraImage.kt` 抽出并 internal 化 `exifOrientationFromFile`、`exifOrientationFromBytes`、`exifOrientationSwapsDimensions`、`applyExifOrientation`，新增 `decodeBitmapBytesWithExif(bytes)` / `decodeBitmapFileWithExif(file)`（解码后按 EXIF 旋转/翻转并回收原 Bitmap）；`readCameraPhoto` 复用 `exifOrientationFromFile/applyExifOrientation`。
  - **接入**：`NativeFilesScreens.decodeImageFile` 采样解码后应用 EXIF 方向并释放原图；`NativeClientActivity.loadMarkdownImage` HTTP 字节与下载文件、`loadImage` 附件 base64 字节改用 `decodeBitmapBytesWithExif/decodeBitmapFileWithExif`；文件预览/聊天图片灯箱/多图导航/Markdown 图片因此统一按方向展示。
  - **测试/验证**：`NativeCameraImageTest` 新增 1 项（NORMAL/180/FLIP H/V/非法→不换宽高；90/270/TRANSPOSE/TRANSVERSE→换宽高；方法 3 / 全量 **462 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只处理标准 EXIF orientation 1–8，不读 XMP 方向；字节解码仍按原文件（上限 32MB）不压缩，超大图 OOM 风险不变；远端/附件图片若解码失败仍回退失败态；HEIC/RAW 等格式仍取决于 BitmapFactory；实际 Bitmap/ExifInterface 路径未 Robolectric/真机验证；手机仍离线，本轮 APK 未安装。
- **Agent Teams 子智能体搜索（2026-12-23，feat/team-subagent-search）**：团队面板此前只给共享任务加了搜索；子智能体目录（含多层下级）仍只能逐条滚动，长团队中难以按名称/模式/上级定位。
  - **纯逻辑**：`NativeAgentTeam.kt` 新增 `filterSubagentNodes(nodes, query)`：忽略大小写 trim，匹配 entry.name/label/id/mode、parentId 与 ancestors 祖先名；空查询返回全部。
  - **UI**：`NativeAgentTeamPanel` 新增按 sessionId 重置的 `subagentQuery`；子智能体节点数 ≥4 时渲染 `MobTextField`（placeholder「搜索子智能体名称、ID、模式或上级」）；`shownNodes = filterSubagentNodes(subagentNodes, query)`，`TeamSectionHeader` 计数为过滤后数量，无匹配显示「没有匹配的子智能体。」；行点击/停止逻辑不变。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（空/空白、名称大小写、中文 label、祖先名、ID、模式、父 id、无匹配；方法 11 / 全量 **461 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅过滤子智能体目录节点，不搜运行中状态/会话标题/创建时间（这些来自 sessions 映射，未纳入过滤）；祖先名命中会带出下级节点；少于 4 个节点不显示搜索框；无清除/计数/高亮；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **拍照图片方向与压缩（2026-12-23，feat/camera-image-compress）**：上一轮拍照入口直接把相机输出按原字节与 4MB 上限校验；现代手机相机 JPG 常超过 4MB 且带 EXIF 旋转方向，导致刚加的拍照入口大图失败或方向错误。
  - **逻辑**：新增 `NativeCameraImage.kt`：`MAX_CAMERA_IMAGE_BYTES=4MB`、`MAX_CAMERA_IMAGE_SIDE=2400`；`cameraImageSampleSize(width,height,maxSide)`（二次幂采样使解码最长边 ≤ maxSide，非法参数→1）；`cameraImageFitSize`（等比 fit 目标宽高，clamp≥1）；`readCameraPhoto(file)` 用 `BitmapFactory` 两段解码（bounds+inSampleSize）→ `ExifInterface` 读取方向并按 ROTATE_90/180/270、FLIP_H/V、TRANSPOSE/TRANSVERSE 用 Matrix 纠正 → 按 2400px 缩放 → JPEG quality 86 起压缩，>4MB 时降到 60 再每次把最长边缩至 3/4，最多 8 次；仍超限抛「图片压缩后仍超过 4MB 上限」；各中间 Bitmap 回收。
  - **UI**：拍照回调改为 `withContext(IO) { readCameraPhoto(file) }`，成功后仍生成 `image/jpeg` + `cameraPhotoName`，`finally` 删除临时文件；首页/会话 composer 的拍照入口行为不变。
  - **测试/验证**：新增 `NativeCameraImageTest` 2 项（采样倍率：非法/2400/2401/4000x3000/8000x6000/10000/等边界；fit 尺寸：非法/不超限/横图/竖图/平板比例、宽高为 1 的 clamp；全量 **460 项**）；`NativeImagePickTest`（3）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（102 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：固定 JPEG/4MB/2400px；重编码会丢失 EXIF 中的 GPS/拍摄信息等（仅保留纠正后的像素）；超大分辨率虽采样仍可能 OOM；不支持 HEIF/RAW 或相机返回 PNG；压缩循环最多 8 次，极端图仍可能失败；无进度 UI；纯逻辑已测但 Bitmap/EXIF 实际路径未 Robolectric/真机验证；手机仍离线，本轮 APK 未安装。
- **Agent Teams 共享任务搜索（2026-12-23，feat/team-task-search）**：手机端智能体团队面板的共享任务为只读列表，任务较多时只能逐条滚动展开；子智能体目录与团队开关也不便于快速定位任务。
  - **纯逻辑**：`NativeAgentTeam.kt` 新增 `filterAgentTeamTasks(tasks, query)`：忽略大小写 trim，匹配 subject/description/ownerId/ownerName/`agentTeamTaskStatusLabel`（已完成/进行中/被依赖阻塞/待处理），空查询返回全部。
  - **UI**：`NativeAgentTeamPanel` 新增按 sessionId 重置的 `taskQuery`；共享任务数 ≥4 时在任务区渲染 `MobTextField`（placeholder「搜索共享任务主题、说明或负责人」）；先 `filterAgentTeamTasks` 再 `groupAgentTeamTasks`，`TeamSectionHeader` 计数为过滤后数量；无匹配显示「没有匹配的共享任务。」；只读说明/子智能体区/开关卡不变。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（空/空白、主题、说明、负责人名、ownerId 大小写、状态标签已完成/进行中/阻塞、agent 批量、无匹配；方法 10 / 全量 **458 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（101 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅过滤共享任务，不过滤子智能体目录/团队信息；状态标签由当前 status/ready/blockedBy 推导，不搜索原始 status 值/blockedBy id；少于 4 个任务不显示搜索框；无清除/计数/高亮；任务仍只读；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **Composer 拍照添加图片（2026-12-23，feat/composer-camera）**：首页与会话页附件菜单只有「添加图片（相册）/粘贴图片/添加文件」；手机端拍完即时发送需要先切到相机再回相册选择，缺拍照入口。
  - **平台/逻辑**：`rememberMobileAttachmentPickers` 返回从 `Pair` 改为 `Triple`（第三项为 `takePhoto`）；新增 `ActivityResultContracts.TakePicture()` + `FileProvider`（`cache/shared/camera_<ts>.jpg` 临时文件，先 createNewFile 再交系统相机写入）；回调读取 ≤4MB 且非空后按 `image/jpeg` 生成 `NativePickedImage`（文件名 `cameraPhotoName(timestamp)` → `photo_<ts>.jpg`），`finally` 删除临时文件；取消/异常清理文件并走 `onError`。`NativeImagePick.kt` 新增 `cameraPhotoName`。
  - **UI**：`MobileComposer` 新增可选 `onTakePhoto: (() -> Unit)?`，附件菜单在「添加图片」下渲染「拍照」项（`lucide_ic_camera`，说明「使用相机拍摄图片发送」）；首页 Hero 与会话 composer 的 `rememberMobileAttachmentPickers` 调用点更新并传入 `onTakePhoto`；新增 camera 矢量图标。
  - **测试/验证**：`NativeImagePickTest` 新增 1 项（`cameraPhotoName(0)`、毫秒时间戳、经 `pickedImageFileName` 保留 `photo_<ts>.jpg`、fallback；方法 3 / 全量 **457 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（101 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：不声明 CAMERA 权限，只委托系统相机应用（无相机应用/被系统拒绝时通过 onError 提示）；拍照取消无提示；固定按 JPEG/≤4MB，不做压缩；临时目录在 cache/shared，超限/异常会清理；未处理系统相机返回的旋转 EXIF（按相机输出字节）；系统杀进程期间结果丢失；未真机/Compose 测试；手机仍离线，本轮 APK 未安装。
- **终端查找（2026-12-23，feat/terminal-find）**：手机端终端（TerminalTabBody）没有查找入口，只能靠手动滚动/选区或「复制全部」找内容；Web/桌面终端常用查找缺失。
  - **纯逻辑**：新增 `NativeTerminalSearch.kt`：`TerminalFindMatch(lineIndex,start,end,line)`；`terminalFindMatches(lines, query, maxMatches=200)`（trim、忽略大小写字面量、非重叠、上限 200）；`terminalScrollForTranscriptLine(lineIndex, activeTranscriptRows, maxScroll)`（仅 scrollback 行可定位到视口顶部，当前屏幕/越界/非法→0）。`NativeTerminalState`：`TerminalEngine` 新增 `transcriptLines()` 与 `scrollOffsetForTranscriptLine()`（core 侧同步，alternate buffer 直接返回 0，maxScroll=activeTranscriptRows）。
  - **UI**：`NativeTerminalScreens.TerminalTabBody` 新增 `findOpen/findQuery/findCursor` 状态；`findMatches` 按 query/renderVersion/screenEpoch/findOpen remember；终端顶部右侧增加查找 icon（无选区且未查找时），打开后顶部居中搜索条（`MobTextField`、命中计数 i/n、上一处/下一处、关闭）；`jumpToFind` 将 `scroll` 设为记录行对应偏移、清除选区并在底部 copyHint 显示「第 i/n 处 · 行 X」；关闭重置查询与游标；选区状态与搜索条互斥展示。
  - **测试/验证**：新增 `NativeTerminalSearchTest` 2 项（字面量忽略大小写/不重叠/上限/空输入/无匹配；行号→scroll 偏移边界与 clamp；全量 **456 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（101 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：终端内不高亮匹配（只滚到行并 copyHint 提示），重复/密集命中需逐条跳转；记录行号按 `getTranscriptTextWithoutJoinedLines` 规范化文本假设与 activeTranscriptRows 对齐（尾随空行/join 行可能偏差，未真机确认）；仅字面量不支持正则/大小写开关；最多显示 200 条；alternate buffer 不滚动；搜索条覆盖终端顶部，搜索 icon 会遮挡右上角点击；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **设置 Agent 预设页搜索（2026-12-23，feat/settings-preset-search）**：设置→Agent 预设页展示内置与自定义预设；自定义预设较多时手机端只能滚动查找，且内置预设显示名由 id 映射，直接按原始 name/id 过滤会漏中文名称。
  - **纯逻辑**：`AgentPresetUi`、`presetDisplayName`、`presetDisplayDescription` 改为 internal；新增 `filterAgentPresets(presets, query)`（trim+忽略大小写，匹配显示名/id/显示描述，空查询返回全部）。
  - **UI**：`PresetsPage` 新增 `presetQuery` 状态；`visible`（开发者工具可见性过滤后）达到 `shouldShowSelectSearch` 阈值（6）时在错误提示后显示 `MobTextField`（placeholder「搜索 Agent 预设名称、ID 或说明」）；`shown = filterAgentPresets(visible, query)` 后分组内置/自定义，无匹配显示「没有匹配的 Agent 预设。」；原有默认/指南/配置/刷新回调不变。
  - **测试/验证**：`NativeSelectSearchTest` 新增 1 项（空/空白、标准模式命中 standard 与描述含该词的 ptc、PTC、中文自定义名、描述、无匹配；方法 5 / 全量 **454 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（100 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：搜索范围是显示名/id/显示描述（含内置描述），同义词查询可能命中多个内置预设；少于 6 个可见预设不显示搜索框；切页会重置查询；无清除/计数/高亮；不搜索 guide/config 详情内容；未真机/Compose 页面测试；手机仍离线，本轮 APK 未安装。
- **桌面快捷方式「插件管理」（2026-12-23，feat/plugin-shortcut）**：上轮新增 Launcher 快捷方式「新建会话」，插件管理页仍只能进应用→抽屉→插件；手机端缺少直达插件管理的快捷入口。
  - **平台**：`NativeAppActions.kt` 新增 `ACTION_OPEN_PLUGINS = com.dshhandheld.app.action.OPEN_PLUGINS` 与 `isOpenPluginsAction`；`DshApp` 新增 `openPluginsRequest` StateFlow 与 `requestOpenPlugins/clearOpenPluginsRequest`；`MainActivity` 新增 `handleOpenPluginsIntent`（写请求、action 改 MAIN 防重放），onCreate/onNewIntent 与分享/新建会话共用的 openWorkspace 条件；`res/xml/shortcuts.xml` 新增 `open_plugins` 快捷方式（插件 icon、标签「插件管理/打开 DSH 插件管理」、action OPEN_PLUGINS → MainActivity），`strings.xml` 增加对应字符串。
  - **UI**：`NativeMobileUi` 收集 `openPluginsRequest`，加载完成后关闭抽屉/设置/自动化/任务/右栏/picker 并打开 `pluginsOpen`（不切走当前会话），随后清空请求。
  - **测试/验证**：扩展 `NativeAppActionsTest` 既有用例（OPEN_PLUGINS 识别、NEW_CHAT/空/null 拒绝）无新增方法；全量 Android **453 项**单测、Roborazzi verify、assembleDebug、comments check（100 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅静态快捷方式，两个固定入口（新建会话/插件管理），无最近会话/动态图标；隧道未连接需等连接完成；无参数/深链；若 NativeClientActivity 已在栈顶，onNewIntent→openWorkspace 可能多开原生页（未真机）；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **桌面快捷方式「新建会话」（2026-12-23，feat/new-chat-shortcut）**：Android Launcher 没有静态快捷方式；用户想直接新建会话只能先打开应用再找新会话入口（手机端快捷入口缺失）。
  - **平台**：新增 `NativeAppActions.kt`（`ACTION_NEW_CHAT = com.dshhandheld.app.action.NEW_CHAT`、`isNewChatAction`）；`AndroidManifest` application 增加 `android.app.shortcuts` meta-data，新增 `res/xml/shortcuts.xml`（new_chat、「新建会话/新建 DSH 会话」、`ic_dsh_whale`，intent action NEW_CHAT → `com.dshhandheld.app.MainActivity`）与 `res/values/strings.xml`；`DshApp` 新增 `newConversationRequest` StateFlow（`requestNewConversation` 用 System.nanoTime id；`clearNewConversationRequest`）；`MainActivity` 新增 `handleNewChatIntent`：识别 action→写入 DshApp→把 action 改为 ACTION_MAIN 防重放，冷启动/onNewIntent 在隧道存活时直接 `openWorkspace`。
  - **UI**：`NativeMobileUi` 收集 `newConversationRequest`，加载完成后清空 selectedSession/subagent/抽屉/设置/自动化/插件/任务/右栏/picker 并清空请求；与分享草稿消费互不干扰。
  - **测试/验证**：新增 `NativeAppActionsTest` 1 项（识别 NEW_CHAT、拒绝 MAIN/空/null；全量 **453 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（100 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅一个静态快捷方式（无动态最近会话/插件等）；隧道未连接时请求留在 DshApp 等连接完成打开原生页才消费；无参数/深链；修改 action 防重放但若 NativeClientActivity 已在栈顶，MainActivity onNewIntent→openWorkspace 可能再开一个原生页（未真机验证）；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **设置模型页提供商搜索（2026-12-23，feat/settings-provider-search）**：设置→模型页列出所有宣称/已声明模型提供商，提供商较多时手机只能滚动查找；此前未提供本地过滤（选择弹层搜索只服务选择器）。
  - **纯逻辑**：`ProviderRowUi` 从 private 改为 internal，新增 `filterProviderRows(rows, query)`：忽略大小写、trim，匹配 provider id/displayName/apiKeyEnv/derivedKeyRef/settingsNs，空查询返回全部。
  - **UI**：`NativeSettingsScreens.ModelsPage` 新增 `providerQuery` 状态；当提供商行数达到 `shouldShowSelectSearch` 阈值（6）时在错误提示后显示 `MobTextField`（placeholder「搜索提供商名称、ID 或 API Key 环境变量」）；列表与空态使用 `filterProviderRows`（空行区提示「暂无可用模型提供商。」或「没有匹配的模型提供商。」）；其余添加/删除/编辑回调不变。
  - **测试/验证**：`NativeSelectSearchTest` 新增 1 项（空/空白查询、DeepSeek API KEY、displayName、derivedKeyRef、中文账号、大小写分组、无匹配；方法 4 / 全量 **452 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅提供商级字段，不搜索模型 id/描述/凭据配置状态/凭据来源；少于 6 个提供商时不显示搜索框；切换设置页签会重置查询（SettingsScreen key 会重建页内状态）；无清除按钮/结果计数/高亮；未真机/Compose 页面测试；手机仍离线，本轮 APK 未安装。
- **插件包列表按 listedByDefault 过滤（2026-12-23，feat/plugin-bundle-visibility）**：`listBundles` 返回的 `listedByDefault=false` 隐藏/内部目录包此前在手机插件页全部展示，未按 Web 的默认可见性隐藏。
  - **纯逻辑**：`NativePlugins.kt` 新增 `isPluginBundleVisible(bundle)`（`listedByDefault || installed || enabled`，保留 selected/profile-installed 可管理行）；`filterPluginBundles` 改为先按可见性过滤再按标题/包名/说明搜索。
  - **UI**：`NativePluginsScreen` 插件包列表与计数/空态使用过滤后的结果，隐藏包仅在已安装或已启用时出现；搜索隐藏名不再命中。
  - **测试/验证**：`NativePluginsTest` 新增 1 项（hidden 被过滤、installed/enabled 保留、listedByDefault 显示、大小写搜索、隐藏名不命中；方法 9 / 全量 **451 项**）；同时移除上一轮无效的 `previewCodeLineCount/Digits/Numbers` helper 与 `NativeFilePreviewModelTest` 对应测试，恢复 `TextPreviewBody` code 分支原样；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：可见性按 listedByDefault/installed/enabled 近似，未读取 Web 的其他列表可见规则；仅插件包页，插件行不受影响；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **更正：代码文件预览行号列（2026-12-23，feat/code-preview-line-numbers）**：上轮说明有误：文件预览 CODE 实际由 `NativeFilePreviewRenderers.CodePreviewBody` 渲染，早已有行号列（`CodeLinesList` 的 Lazy 行 + gutter）；上轮改的是 `NativeFilesScreens.TextPreviewBody` 的 `code` 分支，而唯一调用点固定 `code=false`，该分支未启用。本轮已撤回该无效改动、对应 helper/单测与文档中的错误描述；实际代码预览行号能力保持不变（无新增能力）。
- **多图消息灯箱上一张/下一张（2026-12-23，feat/image-gallery-navigation）**：`ChatImageGallery` 一次只记录 `preview: NativeImageRef?`，多图消息点开一张后只能关闭再点下一张；没有 Web 多图查看的上一张/下一张与页码。
  - **UI**：`ChatImageGallery` 改存 `previewIndex`；`ChatImageLightbox` 改为接收 `images/index/onIndexChange`，按 `ref.attachmentJson` 重新加载并保留失败/重试状态；`ImageLightboxDialog`/`ShareableImageLightboxDialog` 新增可选 `positionLabel`、`onPrevious`、`onNext`：顶部居中显示「i / n」，左右边缘显示上一张/下一张 icon 按钮（仅非空时）；关闭与背景点击关闭不变。
  - **测试/验证**：本轮为 Compose 导航/展示改动，无新增纯逻辑或测试方法（全量 **450 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅左右按钮，无滑动切换/预加载缓存；切换图片会重置缩放/旋转/平移（ImageLightboxDialog 状态随 bitmap 变化）；页码仅计数无缩略图；其他 ShareableImageLightboxDialog 调用方不传导航参数；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **Markdown/HTML 图片加载失败点击重试（2026-12-23，feat/image-inline-retry）**：上轮只为聊天图片灯箱加了重试；Markdown 独立图片组与 HTML 预览 `HtmlBlockImage` 加载失败只显示静态「图片无法预览」文字，用户无法原地重试。
  - **UI**：`NativeMarkdownImages.MarkdownImageAlt` 新增可选 `onClick`（点击修饰）；`MarkdownImageItem` 新增 `reloadKey`/`failed.value=false` 重置，失败时显示「图片无法预览 · alt · 点击重试」并可点击递增 reloadKey 重新 loadMarkdownImage；`NativeFilePreviewRenderers.HtmlBlockImage` 同样新增 reloadKey，`LaunchedEffect` 每次重置 failed（unsupported 仍置 failed），失败文案追加「· 点击重试」并 clickable 重试；加载成功/尺寸/layout/lightbox 点击逻辑不变。
  - **测试/验证**：本轮为 Compose 状态/错误态调整，无新增纯逻辑或测试方法（全量 **450 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅独立 Markdown 图片组与 HTML 块图片有重试；内联 Markdown transformer（DshMarkdownImageTransformer）失败仍只回退 alt，无重试入口；`markdownImageUnsupported`/activity 为 null 时点击重试仍会再次失败；无退避/缓存；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **HTML 表格 per-side border（2026-12-23，feat/html-table-side-borders）**：`border` 只支持简写/统一宽度颜色；`border-top/right/bottom/left` 与多值 `border-width` 被忽略，之前限制文档记录为无 per-side border。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `borderTopWidthDp/borderRightWidthDp/borderBottomWidthDp/borderLeftWidthDp` 并在 merge 中覆盖；`parseHtmlStyleAttribute` 支持 `border-top/right/bottom/left` 简写（宽度+颜色）、`border-width` 1–4 值简写（按 CSS top/right/bottom/left 规则展开）、`border` 简写会清空两侧覆盖、`border-style` none/hidden 把 base 与四边宽度置 0；`NativeHtmlTable.HtmlTableCellBorder` 增加 side 覆盖字段、`top()/right()/bottom()/left()` 与 `isUniform()`；`htmlTableCellBorder` 映射 side 字段。
  - **渲染**：`HtmlTable` 背景 Box 在 uniform 边框继续使用 `Modifier.border`（保持默认 golden）；非 uniform 时用 `drawBehind` 按四边宽度绘制直线（半线宽内缩避免边缘裁剪），颜色仍为 cell 的 borderColor/p.borderL1。
  - **测试/验证**：扩展 `NativeHtmlTableTest` 既有 border 用例（per-side 简写、border-width 1/2/3/4 展开、border 覆盖和 border-top 覆盖次序、border-style none、helper 非 uniform 与 uniform；无新增方法；全量 **450 项**）；`NativeFilePreviewRenderersTest`（19）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅一个统一 borderColor，`border-top-color`/per-side 颜色不支持（任一边声明的颜色都会作为整体颜色）；不解析 border-left-width 等 per-side 长写；无 border-collapse/spacing；非 uniform 用四边直线绘制、相邻 cell 边框可能重叠、corner 用半线宽近似；宽高 0..8 clamp；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **助手 Markdown 可选中文本（2026-12-23，feat/assistant-text-selection）**：上轮只给用户气泡与上下文注入正文包了 `SelectionContainer`；助手回复的 `MobileMarkdown` 仍不可长按选择 / 局部复制（只有整条复制按钮）。
  - **UI**：`NativeMobileChat.ChatAssistantRow` 在自定义 `UriHandler`（文件提及/会话引用）与默认 UriHandler 两条 `MobileMarkdown` 分支外都包 `SelectionContainer`；`streaming = true` 的流式助手行走同一 Composable 因此一并生效；链接/文件提及/会话引用/代码块头栏（复制、换行）未改动。
  - **测试/验证**：本轮为 Compose 交互包装，无新增纯逻辑或测试方法（全量 **450 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：流式 Markdown 在 SelectionContainer 下选区刷新/稳定性和链接点击冲突未真机验证；代码块头栏复制/自动换行按钮与长按选区可能互相干扰；工具卡/推理块/附件未加选区容器；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件安装预检（pluginManager/inspect）（2026-12-23，feat/plugin-install-inspect）**：安装弹层点击「安装」会直接调用 `installBundle`，缺少 Web 在安装前对 spec 的预检（name/version/kind/bundle/description 或拒绝原因）。
  - **纯逻辑**：`NativePlugins.kt` 新增 `PluginInspectOutcome` 与 `parsePluginInspectEnvelope`（`status=accepted` 取 kind/name/version/description/bundle（缺失/null→null，false 区分）、registry/host；`status=refused` 取 problem/reason；envelope error/unknown status/invalid/空）；`pluginInspectProblemLabel` 映射 invalid-spec/already-installed/not-found/not-a-package/not-a-bundle/network/其他。
  - **平台/UI**：`NativeClientActivity` 新增 `inspectPluginBundle(spec)`（pluginManager/inspect，args spec/options={}）；`NativePluginsScreen` 安装流程拆为两步：首次点「检查安装包」调用 inspect，accepted 时在弹层显示「预检通过：name · v · kind · 插件包」与 description 并切换按钮为「确认安装」；refused/非插件包/error 时清空预检并显示映射文案+reason；`bundle == false` 直接拒绝为「该包未声明 dsh.bundle 插件包补丁，无法作为插件包安装。」；spec 修改/重新打开/安装成功都会清空预检；批准构建脚本与安装结果处理沿用。
  - **测试/验证**：`NativePluginsTest` 新增 1 项（accept 字段与 bundle true/false/null、refused、unknown status/非法/缺 value/空、envelope error、problem 标签；方法 8 / 全量 **450 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：inspect options 固定 `{}`、无 registry 选择/saveExact/registries 详情；bundle=false 直接阻止、bundle=null 允许继续；预检与真正 installBundle 之间 spec 未变但 Host 状态/registry 可能变化（无 re-inspect）；仍无 requestId/进度/取消；未连真实 Host 校验 inspect 参数/返回与 pluginInspectProblemLabel 实际错误码；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **用户消息与上下文注入可选中文本（2026-12-23，feat/chat-text-selection）**：用户气泡文本与展开后的「上下文注入」正文只是普通 `Text`，不支持长按选择局部复制（用户气泡仅有整条复制按钮）；手机端想摘取片段只能复制整条消息。
  - **UI**：`NativeMobileChat.ChatUserRow` 的文字 `Text` 外包 `SelectionContainer`（保留原有 session 引用/URL LinkAnnotation 与气泡样式，右侧时间/复制按钮不变）；`ChatContextRow` 展开正文 `Text` 同样包 `SelectionContainer`，其余折叠/摘要逻辑不变。
  - **测试/验证**：本轮为 Compose 交互包装，无新增纯逻辑或测试方法（全量 **449 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅用户气泡与上下文注入正文；助手 Markdown、工具卡、附件文件名未加选区容器（部分已有独立复制/选区）；系统选择手柄/复制菜单与 LinkAnnotation 点击的冲突未真机确认；用户气泡仍保留整条复制按钮；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件包列表支持内置目录安装入口（2026-12-23，feat/offered-plugin-bundle-install）**：`pluginManager/listBundles` 的官方按需目录项带 `installTarget.spec/version`，上轮解析时忽略；未安装的官方可选插件包在手机端无安装入口，只能手输 spec。
  - **纯逻辑**：`NativePluginBundle` 新增 `listedByDefault`（缺省 true）、`installTargetSpec`/`installTargetVersion`（installTarget 对象，缺省空）与 `installable = !installed && !readOnly && installTargetSpec.isNotBlank()`；`parsePluginBundleListEnvelope` 解析这些字段。
  - **UI**：`BundleRowCard` 操作行在 `bundle.installable` 时显示「安装」chip；点击把 `installTargetSpec` 预填到 `PluginBundleInstallDialog` 的 spec 并打开（仍走既有安装/批准构建脚本/错误重试流程）；其他更新/卸载/详情按钮逻辑不变。
  - **测试/验证**：扩展 `NativePluginsTest` 既有包解析用例（gamma 非 installable/listedByDefault/空 target；新增 offered bundle：installable、spec/version、非 readOnly；无新增方法；全量 **449 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅把 installTarget.spec 预填到手动安装弹层，无官方目录专用 UI/inspect/registry/saveExact/取消/进度日志；`listedByDefault` 仅解析未用于隐藏过滤；仍无官方目录版本列表/分类；仅依赖 listBundles 返回结构，未连真实 Host 校验；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **聊天图片灯箱加载失败与重试（2026-12-23，feat/image-lightbox-retry）**：`ChatImageLightbox` 只在 `bitmap == null` 时传 `loading=true`，加载失败后灯箱会永久转圈；`ImageLightboxDialog` 在 bitmap 为空且 loading=false 时只显示黑底空内容，也没有错误文案或重试入口。
  - **UI**：`ImageLightboxDialog` 新增 `errorMessage`/`onRetry` 参数（默认 null）：bitmap 为空且 loading=false 时显示错误文案（默认「图片不可用」）与可选「重试」点击；`ShareableImageLightboxDialog` 透传这两个参数；`ChatImageLightbox` 新增 `failed` 与 `reloadKey` 状态，`LaunchedEffect` 捕获 loadImage 失败并置 failed，灯箱显示「图片加载失败」+重试，重试递增 reloadKey 重新加载并恢复 loading 状态。
  - **测试/验证**：本轮为 Compose 状态/错误态调整，无新增纯逻辑或测试方法（全量 **449 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅聊天图片灯箱有重试；ChatImageTile 缩略图失败仍只显示占位图标无重试；Markdown/文件预览灯箱本身已带 bitmap，其他调用方失败显示默认「图片不可用」且无 retry；重试重新 loadImage 无缓存/退避；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **HTML legacy `align` 属性（2026-12-23，feat/html-legacy-align）**：`htmlTextAlign` 只读 inline style 的 `text-align`，`<td align="right">`/`<tr align="center">` 或标题 `align` 旧式 HTML 属性被忽略，与浏览器旧 HTML 表格对齐不一致。
  - **纯逻辑**：`NativeHtmlInlineStyle.kt` 新增 `htmlLegacyAlignAttribute(raw)`：left/start→left、center→center、right/end→right，其他/空返回 null（trim+lowercase）。
  - **渲染**：`NativeFilePreviewRenderers.htmlTextAlign` 先取 inline style，再回退 legacy align 属性并映射 TextAlign；`HtmlTableCellBody` 新增 `fallbackAlign`，`HtmlTable` 把当前行的 `htmlTextAlign(tr)` 作为 fallback，优先级 cell style/attr → tr align → Start；标题/段落原有 htmlTextAlign 调用自动获得 align 属性支持。
  - **测试/验证**：`HtmlInlineStyleTest` 新增 1 项（left/start/center/right/end、justify/空/null；全量 **449 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 legacy align 的 left/center/right/end，justify 忽略；tr align fallback 仅用于表格单元格，其他块级父元素不向下继承 align；table/caption 的 align 不处理；不解析 CSS `text-align` 之外的对齐来源；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **提问历史选项已选标记 + 插件面板并行加载（2026-12-23，feat/question-options-plugin-parallel）**：上一轮历史提问只在未回答时展示 options，已回答时不列选项、无 selected 标记；插件面板刷新时 `listPlugins` 与 `listPluginBundles` 串行等待。
  - **UI**：`AskQuestionHistoryItem` 无论是否已回答都展示 options：每项用 ●/○ 标记是否在答案 lines 中，已选 label 用主色/加粗，未选次级色，仍显示 description 与「可多选」提示（答案文本仍在选项上方保留）。
  - **性能/UI**：`NativePluginsScreen` 首次/刷新加载改用 `coroutineScope { async(Dispatchers.IO) listPlugins; async(Dispatchers.IO) listPluginBundles }` 并发执行，仍各自解析错误并在全部完成后更新 loading/rows/bundles。
  - **测试/验证**：本轮为 UI/调度调整，无新增纯逻辑或测试方法（全量 **448 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：选项 selected 仅按 label 字符串匹配 lines（自定义答案不落入选项、重复 label 会同时标记）；选项仍无点击交互；插件两路加载需同时完成才退出 loading，单路失败仍显示另一路并保留错误；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **右栏「插件管理」入口 + 历史提问未回答选项（2026-12-23，feat/plugin-entry-question-options）**：右栏开始页「更多工具」一直只 toast「插件市场/扩展页已精简，当前只保留原生核心功能」，而抽屉已有插件管理页；历史 ask_user_question 卡片上一轮解析了 options 但未展示。
  - **UI**：`NativeMobileUi` 右栏 `RightGuideCard` 从「更多工具」（ellipsis 图标）改为「插件管理」+「查看并管理 Host 插件与插件包」+ plugin 图标，回调由 toast 改为关闭右栏并打开 `pluginsOpen`；`NativeMobileChat.AskQuestionHistoryItem` 在未回答（lines 空）时逐项展示 `options` 的 label/description 与「可多选」提示；已回答时仍显示答案文本，并在 multiSelect 时追加「可多选」。
  - **测试/验证**：本轮为 UI 展示/导航调整，无新增纯逻辑或测试方法（复用 `NativeQuestionToolTest`；全量 **448 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：右栏入口打开的是全屏插件页而非侧栏内嵌；历史提问已回答时不展示全部 options，未标出 selected 选项（答案文本已列）；未回答 options 无点击交互；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **提问历史卡片显示 header/detail（2026-12-23，feat/question-history-detail）**：历史 ask_user_question 卡片只显示 id/question/answer；`parseAskQuestionArgs` 丢弃 `header`/`detail`/`multiSelect`/`options`，导致历史审批/计划问题看不到计划全文与元数据（旧文档已记录限制）。
  - **纯逻辑**：`NativeQuestionTool.kt` 新增 `AskQuestionToolOption(label,description)`；`AskQuestionToolQuestion` 扩展 `header/detail/multiSelect/options` 默认值；`parseAskQuestionArgs` 解析可选 string 字段（trim）、multiSelect、options 数组（跳过非对象/空 label，description trim 默认空），原有严格 id/question 校验不变。
  - **UI**：`ToolAskQuestionCard` 抽出 `AskQuestionHistoryItem`：渲染 header 小字、question、回答/未回答；当 detail 非空时显示「计划内容」（再 heuristic：以 # 开头或含 ##）或「详细说明」可点击折叠标题（默认收起），展开后在 max 180dp 可滚动圆角容器中用 `MobileMarkdown(... imageContext=null)` 渲染全文。
  - **测试/验证**：`NativeQuestionToolTest` 新增 1 项（header/detail trim、multiSelect、options 去空 label 与 description、非对象忽略、缺省字段默认；全量 **448 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：历史卡片仍不展示 options/multiSelect 选项（本轮仅解析）；detail 默认折叠、计划内容用启发式判断而非 intent.plan-review；Markdown 图片无 imageContext 回退 alt；仍无 Web reopen/review 面板；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **HTML 表格单元格 CSS border（2026-12-23，feat/html-table-border）**：HTML 预览表格网格线固定 0.5dp `p.borderL1`，忽略元素 inline style/合并 stylesheet 的 `border`/`border-width`/`border-color`/`border-style`，与浏览器表格样式不一致。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `borderWidthDp`/`borderColor` 并在 `mergeHtmlInlineStyle` 合并；`parseHtmlStyleAttribute` 解析 `border` 简写（宽度/颜色/样式 token，`none`/`hidden` 使宽度 0，thin/medium/thick→1/2/4，含括号的 rgb(...) token 会拼回）、`border-width`（px/pt/sp/0、0..8 上限）、`border-color`、`border-style`（none/hidden→0）；`NativeHtmlTable.kt` 新增 `HtmlTableCellBorder(widthDp=0.5,colorArgb=null)` 与 `htmlTableCellBorder(styleRaw)`。
  - **渲染**：`HtmlTable` 新增 placement 边框列表，背景 Box 用 cell 边框宽度/颜色（未设颜色回退 p.borderL1），宽度 0 时不画 border；背景/边框仍铺满 span，padding/行高逻辑沿用。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项（border 简写 1px solid #ff0000、2px dashed rgb(1,2,3)、none 颜色仍保留宽度 0、border-style hidden、border-width/color、thick/100px clamp、0、10% 非法忽略、默认 helper、merge 覆盖；方法 10 / 全量 **447 项**）；`NativeFilePreviewRenderersTest`（19）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 cell inline/已合并 stylesheet border，不解析 per-side（border-top/right/bottom/left）、tr/table/colgroup border 或 border-collapse/spacing；所有非 none 样式（dashed/dotted/double/groove 等）都按实线近似；边框宽度 0..8 clamp，百分比/em/rem 忽略；rgb token 拼接为手写近似，非完整 CSS tokenizer；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **终端「复制全部」历史（2026-12-23，feat/terminal-copy-all）**：终端长按选区操作条只有「复制」（当前选区）/粘贴/全选/取消；想复制整段历史需要手动全选/滚动，手机端不方便。
  - **纯逻辑**：新增 `NativeTerminalTranscript.kt`：`terminalTranscriptForClipboard(raw)` 统一 `\r\n`/`\r` 为 `\n`，逐行去行尾空白，去掉末尾空行，保留行首缩进与中间空行。
  - **平台/UI**：`NativeTerminalState.TerminalEmulatorCore` 新增 `transcriptText()`（`emulator.screen.getTranscriptTextWithoutJoinedLines()`，锁内读取不改变状态）；`TerminalEngine.transcriptText()` 用 helper 归一化；`NativeTerminalScreens` 新增 `copyAllHistory()`（空文本提示「没有可复制的终端记录」，否则写剪贴板 `DSH 终端历史`，`已复制 N 个字符`/复制失败，并清选区）；选区操作条新增 `复制全部`（`terminal-copy-all`）按钮，并给操作条加 `horizontalScroll` 避免小屏挤掉按钮。
  - **测试/验证**：新增 `NativeTerminalTranscriptTest` 1 项（空/空白、单行、中间空行、CRLF/CR、行尾空格/tab、末尾空行、行首缩进；全量 **446 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（99 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：复制 scrollback+当前屏幕全部文本（非仅 scrollback），不做选区排除；逐行 trimEnd 会丢行尾空格，末尾空行不保留；宽字符/折行由库的 WithoutJoinedLines 处理，未真机验证多字节/宽行；alt screen 下文本取决于 emulator；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件包版本检查与更新（2026-12-23，feat/plugin-bundle-update）**：插件包已支持列表/启停/详情/安装/卸载，但 Web 插件管理页还可检查 registry 新版本并升级；手机端缺少版本列表与更新入口。
  - **纯逻辑**：`NativePluginBundle` 解析 `update` 字段为 `updateKind`；新增 `NativePluginVersion`（version/publishedAt/tags/prerelease/deprecated/bundle/incompatible）与 `PluginVersionListOutcome`；`parsePluginVersionListEnvelope` 解析 `listVersions` 的 listed（installed/registry/versions/omitted，跳过空 version，incompatible 存在即 true）与 refused（problem/reason）及 error/invalid；`PluginSetOutcome` 新增 `fromVersion/toVersion/updateStep`；抽出 `parsePluginChangeResult(value)` 并新增 `parsePluginUpdateEnvelope`（`value.result` 为 ChangeResult，附带 from/to/step、pendingBuilds/error）。
  - **平台/UI**：`NativeClientActivity` 新增 `listPluginVersions(packageName)`（pluginManager/listVersions）与 `updatePluginBundle(packageName, version, approvedBuilds)`（pluginManager/updateBundle，options.approvedBuilds）；`BundleRowCard` 对 `updateKind == "registry"` 显示「更新」chip；新增 `PluginBundleUpdateDialog`（加载/错误重试、refused 按 problem 映射文案+reason、版本卡片显示 tags/预发布/非插件包/已弃用/不兼容、omitted 提示、每版本「更新」chip、not-bundle/incompatible/deprecated/busy 禁用、更新中 spinner、pendingBuilds 提示与「批准并更新」、updateError、关闭在更新中禁用）；成功后父层 toast 已更新/需重启 Host/被覆盖/未变化并关闭刷新。
  - **测试/验证**：`NativePluginsTest` 新增 1 项（版本列表 listed/refused/未知 status/非法/缺 value/空、tags 去空、incompatible；更新 applied/from-to-step/pendingBuilds/error/envelope error/缺 result/空；方法 7 / 全量 **445 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（98 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 registry 可更新（git 更新需 spec 未支持，卡片不显示更新 chip）；无 requestId/进度/取消/waitForInstall；更新无二次确认；listVersions 参数固定 name、无 registry 选择；已弃用/不兼容/非插件包版本不可点；pendingBuilds 全批批准后重跑；未连真实 Host 校验 listVersions 返回值与 updateBundle 参数/嵌套 result；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件包安装与构建脚本授权（2026-12-23，feat/plugin-bundle-install）**：上轮插件包可列表/启停/详情/卸载，但 Web 插件管理页可从 npm/Git/本地 spec 安装 bundle；手机端无安装入口。
  - **纯逻辑**：`PluginSetOutcome` 新增 `pendingBuilds: List<String>`；`parsePluginSetEnvelope` 解析 ChangeResult `value.pendingBuilds` 数组（trim、过滤空项）。
  - **平台/UI**：`NativeClientActivity` 新增 `installPluginBundle(spec, approvedBuilds=emptyList())`（pluginManager/installBundle，参数 `spec`/`options`：`enabled=true`，批准时附 `approvedBuilds`）；`NativePluginsScreen` 顶栏新增「安装插件包」+ 按钮，打开 `PluginBundleInstallDialog`（说明、spec 输入、安装中 spinner、错误文本、pendingBuilds 列表 + 「批准后会在 Host profile 中执行其包安装脚本，请确认信任该来源」提示、取消/安装或「批准并安装」）；安装成功按 application toast 已安装/需重启 Host/被覆盖/状态未变化并关闭刷新；pendingBuilds 非空保留弹窗显示授权提示，失败保留弹窗显示错误。
  - **测试/验证**：扩展 `NativePluginsTest` 既有 set envelope 用例（pendingBuilds 过滤空串、普通 failed 无 pending、既有断言），无新增方法；全量 Android **444 项**单测、Roborazzi verify、assembleDebug、comments check（98 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：无 install 前 inspect/preview、registry 选择、saveExact、requestId/进度日志/取消（waitForInstall/cancelInstall 未接）；直接以 `enabled=true` 安装，pendingBuilds 全有或全无批准、不能逐项勾选；RPC 同步可能长时间阻塞且无超时；无版本列表/更新/官网目录安装；未连真实 Host 校验 installBundle 参数/spec 解析与 pendingBuilds 流程；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件包卸载（2026-12-23，feat/plugin-bundle-uninstall）**：上轮插件包页签可启停/看详情，但 Web 插件管理页还可卸载 profile 安装的可移除包；手机端缺少卸载入口。
  - **纯逻辑**：`NativePluginBundle` 新增 `removable: Boolean`（解析 listBundles 的 removable）与 `uninstallable = removable && !readOnly && installed`；其余用既有 `parsePluginSetEnvelope` 解析 removeBundle 的 ChangeResult。
  - **平台/UI**：`NativeClientActivity` 新增 `removePluginBundle(packageName)`（pluginManager/removeBundle，参数 `name`）；`BundleRowCard` 顶部只保留启停 chip，徽标行下新增操作行「详情」+（可移除时）「卸载」，卸载仅在 `!busy && uninstallable` 可点；新增 `PluginBundleRemoveDialog`（标题、包名版本、依赖/配置影响说明、busy spinner、错误文本、取消/卸载 danger 按钮）；确认后后台调用 removeBundle，成功按 application 给出已卸载/需重启 Host（附 restartReason）/被覆盖/未移除 toast，关闭弹窗并刷新；失败保留弹窗并显示错误。
  - **测试/验证**：扩展 `NativePluginsTest` 既有包解析用例（alpha removable→uninstallable、gamma 不可卸载），无新增方法；全量 Android **444 项**单测、Roborazzi verify、assembleDebug、comments check（98 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 removeBundle，无安装/更新/版本列表/registry；卸载条件按 removable && installed && !readOnly 近似，未处理 stop-profile 后转目录安装流程；确认框不展示依赖/受影响插件行，无二次输入确认；卸载中关闭弹窗被禁用；错误仅显示 Host message；未连真实 Host 校验 removeBundle 参数/返回；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **插件包详情弹层（2026-12-23，feat/plugin-bundle-detail）**：上轮插件包页签只有名称/徽标/启停，无法查看 Web 插件管理页的包长说明（README/本地化 detail markdown）。
  - **纯逻辑**：`NativePlugins.kt` 新增 `PluginBundleDetailOutcome` 与 `parsePluginBundleDetailEnvelope`：解析 `pluginManager/readBundleDetail` 的 `value`——`status=found` 取 origin/path/markdown，`status=none` 返回 ok 无文档，未知 status invalid，envelope error 保留 code/message。
  - **平台/UI**：`NativeClientActivity` 新增 `readPluginBundleDetail(packageName, language="zh-CN")`（pluginManager/readBundleDetail，参数 name/language）；`NativePluginsScreen` 的 `BundleRowCard` 增加「详情」chip，点击打开 `PluginBundleDetailDialog`（Dialog：标题+包名/版本、关闭、加载态、found 时显示来源/路径行与 `MobileMarkdown` 滚动正文、none 显示无文档、错误显示重试按钮；`LaunchedEffect(bundle.name, reloadKey, clientGeneration)` 重新读取）。
  - **测试/验证**：`NativePluginsTest` 新增 1 项（found origin/path/markdown、none、未知 status invalid、envelope error、非法 JSON/缺 value/空；方法 6 / 全量 **444 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（98 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：详情 Markdown 图片未加载（MobileMarkdown 无 imageContext，图片按 alt 文本回退），不请求 bundle 详情图片接口；语言固定 zh-CN、无语言选择/offered bundle CDN options；仅列表内 bundle 可看详情，无安装/更新/卸载/版本列表；无文档缓存，每次打开重新请求；未连真实 Host 校验 readBundleDetail 参数/返回；无 Compose/真机验证；手机仍离线，本轮 APK 未安装。
- **`read_image` 工具卡显示附件 meta（2026-12-23，feat/read-image-meta）**：历史文档记录过 read_image 无尺寸/字节 meta 行；此前 `ToolImageResult` 只展示图片 gallery 与路径，未读取 Host attachment 附带的 width/height/bytes/mediaType/originalDimensions。
  - **纯逻辑**：新增 `NativeReadImageMeta.kt`：`NativeReadImageMeta`、`parseReadImageMeta(attachmentJson)`（支持直接 attachment 或嵌套 `attachment` 对象；要求 width/height>0，bytes>=0 才保留，originalDimensions 两维都 >0 才保留）、`readImageMediaLabel`（PNG/JPEG/WEBP/GIF，其余取 MIME 后缀大写）、`formatReadImageBytes`（B/KB/MB，Locale.ROOT 一位小数）、`readImageMetaLabel`（媒体类型 · W×H · 字节，原图尺寸不同追加「原图 W×H」）。
  - **UI**：`NativeMobileChat.ToolImageResult` 从 `images.firstOrNull().attachmentJson` 解析 meta，在 gallery 与路径行后新增一行 meta 文本（无 meta 时保持原样）；路径与 meta 之间 2dp/首行 4dp 间距。
  - **测试/验证**：新增 `NativeReadImageMetaTest` 1 项（直接/嵌套 attachment、name/宽度高度/字节/媒体类型、原图不同追加、原图相同省略、空/非法 JSON/缺宽高/0 宽拒绝、媒体标签、B/KB/MB 格式、未知 MIME；全量 **443 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（98 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅取第一张图片的 meta（read_image 当前单图）；无宽高则整行省略、缺 bytes 省略字节；不显示 name/attachmentId；未知 MIME 取后缀大写；原图尺寸只比较宽高是否不同；未验证真实 Host 的 attachment JSON 字段命名（按 dsh-tool-fs 类型推断）；未真机/Compose 验证；手机仍离线，本轮 APK 未安装。
- **用户气泡 HTTP(S) 链接可点击（2026-12-23，feat/user-message-links）**：用户消息气泡此前只把 `dsh-session:` 引用做成可点击链接，里面的 `http(s)://` URL 仍是纯文本；助手 Markdown 链接可点但用户自己输入的链接无法直接打开。
  - **纯逻辑**：新增 `NativeLinkText.kt`：`WebLinkSegment(text,url)` 与 `webLinkSegments(text)`——按 `https?://` 扫描、大小写不敏感、遇到空白/`<>"'`/中文标点截断，行尾 `. , ; : ! ? ) ] }` 不吞进 URL 而是保留为普通文本片段；仅 `http/https`，非法 scheme 保留普通文本；无链接时返回单段。
  - **UI**：`ChatUserRow` 的 AnnotatedString 在保留原有 session 引用点击逻辑的基础上，对非 session 片段调用 `webLinkSegments`，URL 片段用 `LinkAnnotation.Url`（accent + 下划线）并通过 `LocalUriHandler.openUri` 打开（失败静默）；普通片段/结尾标点原样追加。
  - **测试/验证**：新增 `NativeLinkTextTest` 1 项（空串、纯文本、单链接、多链接与行尾标点保留、中文标点截断、括号包裹、大小写、ftp 不识别；全量 **442 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（97 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅识别 http/https（ftp/mailto/file 不识别）；URL 中带空格/中文引号需截断，路径含成对括号时 trims 行尾 `) ] }` 可能少一字符；仅用户气泡，用户消息中的 Markdown 链接语法仍按纯文本；打开失败静默无 toast；未真机验证焦点击中与 UriHandler；无 Compose 截图/交互测试；手机仍离线，本轮 APK 未安装。
- **插件包标签页：列表与启停（2026-12-23，feat/plugin-bundles）**：上轮插件面板只有单个 Loader 插件行；Web 插件管理页还有「已安装插件」包列表（内置/可选/已安装/包版本与启停），手机端缺少。
  - **纯逻辑**：`NativePlugins.kt` 新增 `NativePluginBundle`（name/title/description/version/enabled/installed/official/optional/availability/readOnlyReason/error、readOnly/toggleable）与 `PluginBundleListOutcome`；`parsePluginBundleListEnvelope` 解析 `pluginManager/listBundles` 的 `value` 数组（meta 本地化、description 回退、error diagnostic/message/code、缺失 name 丢弃）；`filterPluginBundles`（标题/包名/说明大小写不敏感）；`toggleable = !readOnly && installed && availability != missing`。
  - **平台/UI**：`NativeClientActivity` 新增 `listPluginBundles()`（pluginManager/listBundles）与 `setPluginBundleEnabled(packageName, enabled)`（pluginManager/setBundleEnabled，参数 `name`/`enabled`）；`NativePluginsScreen` 改为两个 chip 页签「插件行/插件包」（切换清空搜索、顶部计数 X/Y），首次/刷新同时加载两路并各自保留错误与重试；新增 `BundleRowCard`：标题/包名+版本/说明/内置·可选·已安装·availability 徽标/只读原因/包错误、行内启停 chip（busy 禁用、!toggleable 不可点），结果 toast 区分启停/重启 Host/被覆盖/失败。
  - **测试/验证**：`NativePluginsTest` 新增 2 项（包列表解析+本地化+名称缺失丢弃+readOnly/missing 不可切换+过滤/空白；包错误 envelope/非法 JSON/缺 value/空列表/null；方法 5 / 全量 **441 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（96 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 listBundles/setBundleEnabled，不含安装/卸载/更新/详情/版本列表/registry/版本豁免与 on-demand 目录安装；未展示 bundle rows/插件详情；包开关无二次确认，重启生效需手动重启 Host；`availability` 只按字符串取徽标；两路加载串行（等待一次 listPlugins 后才 listBundles）；listBundles 参数固定 `{}`；未连真实 Host 校验 listBundles 返回结构与 setBundleEnabled 参数名；无 Compose 页面测试；未真机验证；手机仍离线，本轮 APK 未安装。
- **抽屉「插件」面板：Host 插件列表与启停（2026-12-23，feat/native-plugins-panel）**：抽屉「插件」点击一直提示「插件面板暂未开放」占位；Web 端插件面板可查看/启停 Loader 插件行，手机端缺失。
  - **纯逻辑**：新增 `NativePlugins.kt`：`NativePluginRow`/`PluginListOutcome`/`PluginSetOutcome`；`parsePluginListEnvelope`（解析 pluginManager/listPlugins 的 `value` 数组、meta 标题/说明本地化优先 zh-CN→zh→en→任意键、entryId 必需、title 回退 moduleName/entryId、fiberPhase/diagnostic/readOnlyReason）；`filterPluginRows`（标题/模块/说明大小写不敏感）；`pluginPhaseLabel`/`pluginReadOnlyLabel`/`pluginRestartReasonLabel`；`parsePluginSetEnvelope`（applied/restart-required/overridden/failed/cancelled，error code/diagnostic，envelope error）。
  - **平台/UI**：`NativeClientActivity` 新增 `listPlugins()`（pluginManager/listPlugins）与 `setPluginEnabled(entryId, enabled)`（pluginManager/setPluginEnabled，参数 `id`/`enabled`）；新增 `NativePluginsScreen.kt`：标题/返回/刷新、搜索框、加载态、错误与重试、空态、插件卡片（标题、模块、说明、阶段、诊断、只读原因）、行内 `已启用/已停用` chip 点击启停（busy 时全行禁用、只读不可点），结果 toast 区分已启用/已停用/需重启 Host/被覆盖/失败；抽屉「插件」改为回调 `onOpenPlugins`，root 新增 `pluginsOpen` 状态、BackHandler 返回与屏幕切换。
  - **测试/验证**：新增 `NativePluginsTest` 3 项（列表解析+本地化+缺失 entryId 丢弃+过滤+空白/大小写；错误 envelope/非法 JSON/缺 value/空列表/null；set 应用/重启/失败/错误/标签；方法 3 / 全量 **439 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（96 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 listPlugins/setPluginEnabled，不含 bundle 安装/卸载/更新/版本豁免/registry/bundle 详情，也不展示 pluginInventory 的 agentPresets 组合；本地化仅取单语言字段；toggle 无二次确认、失败仅 toast，重启生效需用户手动重启 Host；`setPluginEnabled` 参数按 Host 类型签名 `id` 传 JSON，未连真实 Host 校验 RPC 参数名/错误码映射；只读倍数/状态标签为手写；未真机验证插件面板；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **HTML 表格单元格 CSS padding（2026-12-23，feat/html-table-padding）**：HTML 预览表格单元格固定使用 8dp/6dp 内边距，忽略元素 inline style 的 `padding`/`padding-*`，与浏览器表格排版不一致。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `paddingTopDp/paddingRightDp/paddingBottomDp/paddingLeftDp` 并在 `mergeHtmlInlineStyle` 合并；`parseHtmlStyleAttribute` 解析 `padding` 1–4 值简写与 `padding-top/right/bottom/left`（px/sp 原值、pt×4/3、支持 0、钳制 0..48，非法/百分比忽略，后声明覆盖）；`NativeHtmlTable.kt` 新增 `HtmlTableCellPadding(topDp=6,rightDp=8,bottomDp=6,leftDp=8)` 与 `htmlTableCellPadding(styleRaw)`。
  - **渲染**：`HtmlTable` 的 placement padding 列表在 remember 中解析 cell style；单元格内容 Box 按 top/right/bottom/left 逐边 padding（未设置边回退 6/8dp），背景/边框仍铺满整格，行高随 padding 变化由自定义 Layout 自然测量。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项（4/2/3/1 值与简写、longhand 覆盖/0、非法 token/百分比忽略、48 上限、pt 换算、默认值与部分设置回退；方法 9 / 全量 **436 项**）；原有 `NativeFilePreviewRenderersTest`（19 项）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（94 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅单元格 inline style/已合并 stylesheet 的 padding；表格/tr/thead/tbody 的 padding 不继承（CSS 亦不继承但 row 布局差异未复刻）；不处理 margin/box-sizing/border 宽度/百分比/em/rem；px 与 sp 按同值处理而非严格密度换算，pt 近似 4/3；未真机对比浏览器；无 Compose 表格断言；手机仍离线，本轮 APK 未安装。
- **抽屉「更多」面板替代占位 toast（2026-12-23，feat/drawer-more-panel）**：抽屉「更多」点击一直只显示「更多面板暂未开放」占位提示；手机端缺少应用版本与常用入口集合。
  - **UI**：`NativeSessionDrawer` 新增 `morePanelOpen`/`moreLicensesOpen` 状态与 `DrawerMoreDialog`（Dialog：标题「更多」、`DSH Handheld · v{version}`、刷新会话列表、搜索会话、开源许可）；点击「更多」打开面板；「刷新」关闭面板并调用 `onSessionsChanged`；「搜索会话」关闭面板/视图选项并展开抽屉搜索；「开源许可」关闭面板并复用已改为 internal 的 `AppLicensesDialog`。
  - **测试/验证**：本轮为 UI 接线，无新增纯逻辑/单测；全量 Android **435 项**单测、Roborazzi verify、assembleDebug、comments check（94 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：面板仅提供刷新/搜索/许可/版本，不含重连 Host、诊断或插件管理；刷新无 loading 提示；关闭更多后再开许可需要两次弹层；DrawerMoreDialog 的顶层 Dialog 与 AppLicensesDialog 可嵌套但未真机检查；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **选中文本「处理文本」带入首页草稿（2026-12-23，feat/process-text-share）**：系统分享接收已支持 ACTION_SEND，但 Android 文本选中菜单的「处理文本」（ACTION_PROCESS_TEXT）未注册，用户选中文字后无法直接送到 DSH 草稿。
  - **纯逻辑**：`NativeSharedDraft.kt` 新增常量 `ACTION_SHARE_SEND`/`ACTION_SHARE_PROCESS_TEXT`、`isSharedDraftAction(action)` 与 `sharedDraftText(action, sendText, processText)`（PROCESS_TEXT 读 `EXTRA_PROCESS_TEXT`，SEND 读 `EXTRA_TEXT`，trim）。
  - **平台**：`MainActivity.handleShareIntent` 改用 `isSharedDraftAction`/`sharedDraftText`，仅 SEND 读取 `EXTRA_STREAM`，写入草稿后清理 `EXTRA_TEXT`/`EXTRA_PROCESS_TEXT`/`EXTRA_STREAM`；`AndroidManifest` 为 MainActivity 增加 `ACTION_PROCESS_TEXT` + `text/plain` filter。
  - **测试/验证**：新增 `NativeSharedDraftTest` 1 项（SEND/PROCESS_TEXT 判定、VIEW/null 拒绝、两种入口文本取值/trim/null；方法 1 / 全量 **435 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（94 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只注册 text/plain 的 PROCESS_TEXT，不读 `EXTRA_PROCESS_TEXT_READONLY` 或 HTML/富文本；PROCESS_TEXT 不带图片；与 ACTION_SEND 共用草稿追加/未连接等待/原生页消费逻辑；未真机验证文本菜单显示与冷启动；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **系统分享接收：文本/图片进入首页草稿（2026-12-23，feat/share-receive-draft）**：DSH Handheld 只能向其他应用分享文件，其他应用的 ACTION_SEND 文本/图片无法分享进 DSH；手机端缺少从浏览器/相册等直接带入草稿的入口。
  - **模型/平台**：新增 `SharedDraftRequest(id,text,image)`；`DshApp` 新增 `sharedDraftRequest` StateFlow、`requestSharedDraft`（trim 空内容忽略，System.nanoTime id）与 `clearSharedDraftRequest`；`NativeClipboardImage.kt` 抽出 `readImageFromUri(context,uri,rawMimeHint,fallbackName)` 供剪贴板与分享共用。`MainActivity` 新增 `handleShareIntent`：解析 ACTION_SEND `EXTRA_TEXT` + `EXTRA_STREAM`（读取失败 Toast「无法读取分享的图片」但保留文本），写入 DshApp 后清 extra 防止重放；冷启动/onNewIntent 在隧道已存活时直接 openWorkspace；`AndroidManifest` 为 MainActivity 增加 text/plain 与 image/* 的 SEND filter。
  - **UI**：`MobileDshApp` 收集 `sharedDraftRequest`，加载完成后关闭抽屉/设置/自动化/任务/右栏并切回首页；`MobileHeroScreen` 新增 `sharedDraft`/`onSharedDraftConsumed`，LaunchedEffect 把分享文本以 `voiceTranscriptText` 追加到草稿、图片写入 pickedImage，然后回调清空请求。
  - **测试/验证**：本轮为平台/状态接线，无新增纯逻辑或测试方法（复用 `NativeVoiceInputTest`/`NativeImagePickTest`；全量 **434 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（94 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅接收单条 ACTION_SEND（不接 ACTION_SEND_MULTIPLE/ACTION_VIEW/多图）；忽略 EXTRA_SUBJECT/HTML 文本；图片在 MainActivity 收到时立即解码（依赖临时 URI 授权，provider 异常仅 Toast 丢图）；分享文本追加到现有草稿而非替换；未连接 Host 时草稿留在 DshApp 等连接完成；原生页必须已存在才会消费；未真机验证分享 chooser 冷启动/已有任务/无权限 provider；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **Composer「粘贴图片」从剪贴板添加（2026-12-23，feat/composer-paste-image）**：手机端附件菜单只有「添加图片/添加文件」，用户复制图片后无法直接粘贴进草稿；图片选择器的 MIME/文件名规则也内联在 launcher 中。
  - **纯逻辑**：新增 `NativeImagePick.kt`：`ALLOWED_PICKED_IMAGE_MIMES`、`normalizePickedImageMime`、`pickedImageExtension`、`pickedImageFileName(rawName,mime,fallback)`（空白/纯数字 media id 回退 fallback.ext，保留原显示名并截断 100）；选择器改用这些 helper。
  - **UI/平台**：新增 `NativeClipboardImage.kt` `readClipboardImage(context)`（遍历 ClipData item，取 URI + contentResolver/description/intent MIME，白名单与 4MB 校验，读取 name 与 bytes，Base64 生成 NativePickedImage）；`MobileComposer` 新增 `onPasteImage`/`onPasteImageError` 参数并在附件菜单（已有回调时）显示「粘贴图片」，后台 IO 读取并回调；Hero 与 chat 分别写入 pickedImage/错误。
  - **测试/验证**：新增 `NativeImagePickTest` 2 项（MIME 大小写/白名单/未知/null；扩展名与文件名、media id 回退、截断；全量 **434 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（93 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 未改；Rust 未改。
  - **限制/后续**：只识别 CliptData URI 图片（不读纯 Bitmap/HTML 图片/文本内图片）；MIME 依 resolver/description/intent 推断，无法推断时跳过；粘贴覆盖当前已选图片（不追加多图）；超过 4MB/不支持类型报错；采用 Uri 读取需 provider 授权，部分应用剪贴板可能无权限；未真机验证剪贴板 URI 与系统权限；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **设置页切换页签重置滚动 + 许可正文异步读取（2026-12-23，feat/settings-scroll-license-async）**：历史限制记录设置页切换页签未重置内容滚动位置（共享 SettingsPage 的 rememberScrollState 可能沿用）；上轮「关于」许可正文在组合时同步读 assets。
  - **UI**：`SettingsScreen` 的 `when (selectedTab)` 外包 `key(selectedTab)`，切换页签重建页面状态（包括 SettingsPage 的 rememberScrollState），回到页签时从顶部开始；`AppLicensesDialog` 改用 `produceState<String?>(initialValue=null, current)` + `withContext(Dispatchers.IO)` 读取 assets/licenses/<asset>，读取期间显示「正在读取许可…」进度行，完成后展示正文或「无法读取许可文本」。
  - **测试/验证**：本轮为 UI/线程调整，无新增纯逻辑/单测；全量 Android **432 项**单测、Roborazzi verify、assembleDebug、comments check（91 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`key(selectedTab)` 会同时重置各页内部临时状态（如模型允许列表展开/搜索词、草稿输入）而不只是滚动位置；许可正文仍一次性读完整文件，无取消/分页/复制；未真机验证切换页签回顶与许可加载；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **语音输入接入系统识别（2026-12-23，feat/voice-input）**：Composer 麦克风按钮在 Hero 与会话页一直显示「语音输入暂未支持」占位（旧文档也记录过未选语音/未接语音）；本轮接入系统 `RecognizerIntent`，让麦克风可用。
  - **纯逻辑**：新增 `NativeVoiceInput.kt`：`voiceTranscriptText(existing, spoken)`（trim；空白结果保持原草稿；已有草稿以单空格追加；忽略空白草稿）。
  - **UI**：`NativeMobileUi.kt` 新增 `rememberVoiceInput(onTranscript,onError)`（`ActivityResultContracts.StartActivityForResult` + `RecognizerIntent.ACTION_RECOGNIZE_SPEECH`，默认语言、提示语，成功取首个候选，空白报「未识别到语音内容」，无服务捕获异常报「没有可用的语音识别服务」）；Hero 与 NativeMobileChat 会话页均创建 launcher，结果分别通过 `updateText`/`updateInput` 追加并持久化草稿；错误分别显示在 Hero 下方/聊天 toast 包中。
  - **测试/验证**：新增 `NativeVoiceInputTest` 1 项（空/空白草稿、前后空白、追加空格、空白结果保持、中文；全量 **432 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（91 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：依赖设备系统语音识别服务（无 Google/厂商识别器时会提示无服务）；只用 RecognizeIntent 一次性结果，无局部/流式识别与录音波形；未申请 RECORD_AUDIO（由系统识别 UI 采集）；语言固定 Locale 默认；识别结果只追加到草稿末尾，不保留光标位置；无 Compose/真机验证（手机离线），未测试无服务设备；本轮 APK 未安装。
- **HTML 表格行 style 背景与垂直对齐继承（2026-12-23，feat/html-table-row-style）**：上轮单元格背景与 valign 只读取 cell 的 inline style/`bgcolor`/`valign` 和 tr 的 `bgcolor`/`valign`；`<tr style="background:…; vertical-align:…">` 的 inline/样式表级联结果被忽略。
  - **纯逻辑**：`htmlTableVerticalAlign(cellRaw,rowRaw,styleRaw=null,rowStyleRaw=null)` 与 `htmlTableCellBackground(styleRaw,cellBgcolorRaw,rowBgcolorRaw,header,rowStyleRaw=null)` 增加 tr inline style 回退（valign: cell style → cell attr → tr style → tr attr；背景: cell style → cell bgcolor → tr style → tr bgcolor → header tint）。
  - **渲染**：`HtmlTable` 的对齐与背景列表分别把 `tr.attr("style")` 传入解析；行高/边框/span 逻辑不变。
  - **测试/验证**：扩展 `NativeHtmlTableTest` 既有垂直对齐/背景用例（tr style middle/baseline 回退、tr style background、cell bgcolor 压过 tr style）；无新增方法；全量 Android **431 项**单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 tr/cell inline style（样式表规则由既有 applyHtmlStyleSheet 合并进 style 属性）；不解析 thead/tbody/tfoot/colgroup 的样式继承或 CSS 变量/渐变/背景图；tr 与 cell 的样式优先级按上述顺序手工近似，非完整 CSS 级联；未真机对比浏览器；无 Compose 表格断言；手机仍离线，本轮 APK 未安装。
- **HTML 表格单元格背景色（2026-12-23，feat/html-table-cell-background）**：HTML 预览表格背景此前只按 header 行填 bgSidebar 或透明，单元格 inline `background` 仅作用到文字 span、不铺满 table cell；历史限制已记录 CSS 样式表/背景支持有限。
  - **纯逻辑**：`NativeHtmlTable.kt` 新增 `HtmlTableCellBackground(argb, headerTint)` 与 `htmlTableCellBackground(styleRaw, cellBgcolorRaw, rowBgcolorRaw, header)`：inline style `background` 优先，其次 cell `bgcolor`，再 tr `bgcolor`，最后 header 行底色/透明。
  - **渲染**：`HtmlTable` 的 placement 背景列表在 remember 中解析 tr/cell style/bgcolor；背景/边框 Box 以显式 ARGB 色铺满 span，无显式色时回退 headerTint 的 bgSidebar 或透明；行高/对齐逻辑不变。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项（style 优先、cell bgcolor、row bgcolor、非法 bgcolor 回退、header/body 默认、rgb style 覆盖；方法 8 / 全量 **431 项**）；原有 `NativeFilePreviewRenderersTest`（19 项）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 inline style/HTML bgcolor 属性，不解析 `<style>`/class/继承 CSS 与 CSS 变量；ARGB 颜色不做主题适配或透明度叠加；仅背景色，不支持渐变/背景图/边框色；单元格内 span 的 inline 背景仍会与整格背景叠加；未真机对比浏览器；无 Compose 表格断言；手机仍离线，本轮 APK 未安装。
- **HTML 表格 CSS vertical-align（2026-12-23，feat/html-table-css-valign）**：上轮仅解析 HTML `valign` 属性，rows/cells 的 inline style `vertical-align` 被忽略；此前限制记录为只支持属性、不解析 CSS vertical-align。
  - **纯逻辑**：`HtmlInlineStyle` 新增 `verticalAlign: String?`（top/middle/bottom）并在 `mergeHtmlInlineStyle` 覆盖合并；`parseHtmlStyleAttribute` 解析 `vertical-align`（包含 middle/center/bottom/top 关键字；baseline 等忽略）；`htmlTableVerticalAlign(cellRaw,rowRaw,styleRaw=null)` 增加 inline style 最优先、其次 cell valign、再 tr valign。
  - **渲染**：`HtmlTable` 对齐列表把 cell `style` 传入解析，其余 span 偏移逻辑沿用。
  - **测试/验证**：扩展 `NativeHtmlTableTest` 既有垂直对齐用例（style 覆盖 attr、color+vertical-align 组合、baseline 回退 attr）；全量 **430 项**单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅解析元素 inline style 的 vertical-align，不解析 `<style>`/class 样式表或继承 CSS；baseline/sub/super 等值忽略（回退 attr/默认 top）；值匹配用 contains（同一声明内非常规组合也识别）；未真机对比浏览器；无 Compose 表格断言；手机仍离线，本轮 APK 未安装。
- **文件长按菜单与预览「更多」增加分享（2026-12-23，feat/file-preview-share）**：文件树行内与交付物有分享按钮，但文件长按菜单与预览「更多」只有下载/复制/打开方式，没有系统分享入口；手机端用户需要分享工作区文件时路径不一致。
  - **纯逻辑**：`PreviewMenuCapabilities` 新增 `share: Boolean`，`previewMenuCapabilities` 恒为 true；`NativeFilePreviewModelTest` 补充 text/binary/markdown share 断言。
  - **UI**：`FilesScreen` 新增 `startShare(target)`（downloadToCache → `NativeFileStore.share`，成功后关 dialog，无分享目标 Toast，异常友好化，busy 状态）；`FileActionDialog` 新增「分享」项；预览内容新增 `sharePreviewFile()`（下载缓存并分享、成功后关闭更多菜单），`PreviewMoreDialog` 新增 onShare 与「分享」PreviewOptionRow。
  - **测试/验证**：无新增测试方法（扩展 `NativeFilePreviewModelTest` 断言；全量 **430 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：分享前先下载到 cache/shared（依赖 FileProvider 白名单），不直接流式分享工作区原文件；MIME 按文件名推断；ACTION_SEND 单文件、无多选分享；无分享目标仅返回 false/Toast；长按 dialog 分享期间保持打开 busy；未真机验证系统 chooser；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **查找关闭恢复原预览 renderer（2026-12-23，feat/preview-find-restore-renderer）**：上轮为 Markdown/HTML/CSV/SVG 增加查找入口时，会把 renderer 切到 TEXT 并保持到用户手动切回；文档记录「不会自动切回原 renderer」的限制。
  - **UI**：`NativeFilePreviewContent` 新增 `findReturnRenderer` 状态；从非 CODE/TEXT 的文本 renderer 打开查找前记录原 renderer 再切 TEXT；关闭查找（header 查找按钮或查找栏 X）时 `closeFind()` 清空 query/target 并切回原 renderer；手动通过切换预览方式选择 renderer 时清空 findReturnRenderer（避免关闭查找时错误恢复旧 renderer）；非文本 renderer 的 LaunchedEffect 同样清空。
  - **测试/验证**：本轮为 UI 状态接线，无新增纯逻辑/单测；全量 Android **430 项**单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅在通过查找按钮/栏 X 关闭时恢复；直接返回退出预览不会保留任何状态；恢复 renderer 会触发一次重新读取；若原 renderer 不在当前 renderers 列表中仍会尝试设置；无 Compose 交互测试；未在真机验证 Markdown/CSV 查找关闭恢复；手机仍离线，本轮 APK 未安装。
- **HTML 表格单元格垂直对齐 valign（2026-12-23，feat/html-table-valign）**：rowspan 行高拉伸后单元格内容仍固定顶部对齐，未读取 HTML `valign`（top/middle/bottom）或 tr 上的继承值；此前文档记录为限制。
  - **纯逻辑**：`NativeHtmlTable.kt` 新增 `HtmlVerticalAlign` 与 `htmlTableVerticalAlign(cellRaw, rowRaw)`：cell 优先、空/缺省继承 tr；`middle`/`center`→Middle，`bottom`→Bottom，其余（含 baseline/非法/空）→Top。
  - **渲染**：`HtmlTable` 的 placement 对齐列表在 remember 中解析 tr/cell valign；自定义 Layout 计算内容自然高度与背景 span 高度后，在所跨行区域内按 top/middle/bottom 偏移放置单元格内容（偏移非负钳制），背景/边框仍铺满 span。
  - **测试/验证**：`NativeHtmlTableTest` 新增 1 项（缺省/cell 大小写/middle/bottom/tr 继承/空 cell 回退/baseline/非法；方法 7 / 全量 **430 项**）；原有 `NativeFilePreviewRenderersTest`（19 项）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只解析 HTML `valign` 属性，不解析 CSS vertical-align/样式表；baseline 按 Top 处理且不做基线对齐；单行内多行文本/合并单元格的跨行高度仍按自然高度+均匀分配；行高差小的 bottom/middle 偏移可能为 0；未真机对比浏览器表格；无 Compose 表格断言；手机仍离线，本轮 APK 未安装。
- **设置通用页「关于」：应用版本与开源许可（2026-12-23，feat/settings-about-licenses）**：手机端设置里此前没有应用版本/开源许可入口，`assets/licenses/` 下打包的 Lucide/JetBrains Mono/Montserrat/Termux 许可文本也未被使用。
  - **纯逻辑**：新增 `NativeAboutInfo.kt`：`AppLicenseInfo(title, asset)`、`APP_LICENSE_FILES`（Lucide ISC、JetBrains Mono OFL、Montserrat OFL、Termux terminal-emulator Apache-2.0）与 `appVersionLabel(raw)`（trim，空白回退 0.0.0）。
  - **设置页**：`GeneralPage` 新增 LocalContext 读取 packageManager versionName，并在所有分组后渲染「关于」SettingsGroup：应用版本只读行 + 开源许可行；`AppLicensesDialog` 显示许可标题列表（chevron），点击后读取 assets/licenses/<asset> 展示正文并可返回/关闭。
  - **测试/验证**：新增 `NativeAboutInfoTest` 1 项（版本空/null/空白/trim 与 4 个许可资产名称/标题；全量 **429 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（90 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：许可列表仅为内置 4 个资产，不覆盖全部第三方依赖；许可正文在组合时同步读取 assets（文件很小；大文件需改异步）；版本来自 packageManager versionName（debug 构建）；无许可链接/复制；对话框高度上限 560dp；未真机查看「关于」与许可文本；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **文件复制路径归一化为工作区绝对路径（2026-12-23，feat/file-copy-absolute-path）**：上一轮文件菜单/预览新增「复制路径」，但直接复制当前 path 原样（文件树是相对路径，搜索命中可能是绝对路径），用户拿到的路径不一致；历史限制中已记录。
  - **纯逻辑**：新增 `NativeFilePathCopy.kt`：`fileAbsoluteCopyPath(rootPath, rawPath)`：trim；`/`、盘符、UNC 判定为绝对路径原样返回；相对路径去掉首部 `/`、`./`、`.\` 后拼接工作区根（根尾 `/`/`\` 去掉；Windows 风格根保留 `\` 分隔，否则 `/`）；raw 为空返回根，根为空返回相对路径。
  - **UI**：`FilesScreen.copyFilePath` 改用 `fileAbsoluteCopyPath(rootPath, text)`；`NativeFilePreviewContent` 新增 `rootPath` 参数并由内联文件预览传入，复制预览路径同样归一化；聊天工具预览入口无 rootPath 时保留原路径。
  - **测试/验证**：新增 `NativeFilePathCopyTest` 2 项（相对路径拼接/根尾分隔符/`./`/空根/空 raw；Unix/盘符/正斜杠盘符/UNC 原样；方法 2 / 全量 **428 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（89 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅字符串拼接，不解析 `..`/重复斜杠/符号链接，也不校验路径存在；盘符/UNC 识别仅覆盖常见形式；内联文件预览已传 rootPath，聊天工具预览等无 rootPath 入口仍复制原路径；剪贴板仍 Toast 反馈；未真机验证复制结果；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **文件预览查找扩展到 Markdown/HTML/CSV/SVG（2026-12-23，feat/preview-find-text-fallback）**：预览查找此前只对 CODE/TEXT renderer 开放，Markdown/HTML/CSV/SVG 渲染模式（即使数据同为文本）没有查找入口，用户需手动切到文本渲染再打开查找。
  - **纯逻辑**：`NativeFilePreviewModel.kt` 新增 `previewFindAvailable(renderer, hasTextState, renderers)`（CODE/TEXT 直接可用，或 renderers 含 TEXT fallback 的文本状态可用）与 `previewFindRenderer(renderer)`（CODE 保留，其余切 TEXT）。
  - **UI**：`NativeFilePreviewContent` 的 header 查找按钮改用 `previewFindAvailable` 控制；点查找时若当前为 Markdown/HTML/CSV/SVG 且 renderer 列表有 TEXT fallback，先把 renderer 切到 TEXT 并打开查找（保留代码 CODE 渲染），加载完成后展示查找栏/高亮/跳转；再次点查找仍为关闭并清空 query/target。
  - **测试/验证**：`NativeFilePreviewModelTest` 新增 1 项（CODE/TEXT/MARKDOWN/HTML/CSV/SVG 可用性与 hasText=false、IMAGE/PDF 不可用；`previewFindRenderer` 映射；方法 11 / 全量 **426 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（88 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：切到 TEXT 后不再显示渲染后的 Markdown/表格/HTML 视图，且不会自动切回原 renderer（手动切回会由 LaunchedEffect 关闭查找）；渲染模式本身仍无内联高亮/匹配跳转；切换 renderer 引起的重新读取期间查找栏短暂隐藏；未在真机验证 Markdown/CSV 切换查找；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **文件预览查找上一处/下一处跳转（2026-12-23，feat/preview-find-nav）**：上轮预览查找只高亮已加载文本并显示匹配数，没有跳转/滚动定位；长代码/日志仍需手动找。
  - **纯逻辑**：`NativePreviewFind.kt` 新增 `previewFindLineIndices(text, query)`（按行顺序返回含匹配的 0 起行下标，用于 x/N 行位置与跳转）。
  - **UI**：`NativeFilePreviewContent` 新增 findTarget 状态与 `findMatches`/effective target（越界自动回落首行匹配）；`PreviewFindBar` 改为 position/total + 上一处/下一处按钮（chevron up/down），显示 `当前/N 行` 或 `无匹配`；`CodePreviewBody` 持有 `rememberLazyListState`，目标行变化时 `animateScrollToItem(line)` 并传给 `CodeLinesList`；`TextPreviewBody` 按 code/text 行高（20/23sp）估算像素并 `animateScrollTo`；切换 renderer/关闭查找时重置 query/target；加载更多后匹配行列表更新。
  - **测试/验证**：`NativeFilePreviewModelTest` 新增 1 项（空文本/空查询/大小写/多行/中文/无匹配/单行重复；方法 10 / 全量 **425 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（88 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：导航按「匹配行」而非每个匹配项（同 行多个匹配只停一次，显示 x/N 行）；TextPreviewBody 用固定行高估算滚动位置，长文本折行/不同 renderer 行高可能偏差；Markdown/CSV/HTML/SVG 渲染模式仍无查找；上一处/下一处按列表循环但无首尾提示；无硬件键盘查找；未真机验证输入法与跳转；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **文件预览文本查找高亮（2026-12-23，feat/preview-find）**：文件预览此前没有站内查找；手机上打开长代码/日志只能手动滚动，文档中也记录过预览无搜索的缺口。
  - **纯逻辑**：新增 `NativePreviewFind.kt`：`previewFindRanges(text, query)`（大小写不敏感、非重叠匹配，空/空白/空文本返回空；只匹配已加载文本）与 `previewFindMatchCount`。
  - **UI**：`PreviewHeader` 新增 search 图标（仅 CODE/TEXT 且 PreviewState.Text 时启用）；`NativeFilePreviewContent` 新增 findOpen/findQuery（按 path 重置，切到非 CODE/TEXT renderer 时 LaunchedEffect 关闭）；`PreviewFindBar` 提供输入框、`N 处匹配`/`无匹配` 与关闭按钮；`CodePreviewBody`/`CodeLinesList` 对每行已语法着色 AnnotatedString 叠加 accent 28% 背景查找区间；`TextPreviewBody` 对全文叠加同样高亮；加载更多后匹配数随 state.text 更新。
  - **测试/验证**：`NativeFilePreviewModelTest` 新增 1 项（空查询/空文本/大小写/非重叠/中文/无匹配/计数；方法 9 / 全量 **424 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（88 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只支持 CODE/TEXT 预览的已加载文本，Markdown/CSV/HTML/SVG 渲染模式无查找（可切 TEXT renderer 查）；无上一处/下一处跳转与滚动定位；匹配计数含重复与已加载分页，未跨未加载分页；高亮固定 accent 28%；查询上限 200 字符；未在真机查看长代码高亮与输入法；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **ask_user_question userQuestions 投影状态（2026-12-23，feat/question-projection）**：历史提问卡片此前仅按 result 文本含 `"pending"` 猜测等待回答，不读取 `userQuestions` 投影（active 可回答 / settled 已结算），因此无法区分「仍可回答」「已结束（空批次）」「迟到回答已结算」；此限制在历史文档中已记录。
  - **纯逻辑**：`NativeQuestionTool.kt` 新增 `UserQuestionsProjection(available, activeCallIds, settledAnswers)`、`parseUserQuestionsProjection(value)`（兼容 questions 包裹或直接 active/settled，严格校验 callId 字符串/非空与 answers 结构）、`isAskQuestionPendingResult`（pending:true 且有 callId）、`AskQuestionCardState`、`resolveAskQuestionCardState(...)`（错误态优先；active→「已继续工作，仍可回答」+ pendingDetail；settled 空批次→「已结束」+ closedDetail；有效答案→已回答 x/y；pending 信封在旧快照无投影时回退「等待回答」，投影可用但无 active/settled 时→已结束；默认首项摘要）。
  - **模型/渲染**：`ChatState` 新增 `userQuestions`，`ChatAccumulator.applyProjections` 解析 values.userQuestions（非法回退 available=false）；`ChatToolRootRow`/`ToolSubCallRow` 传递投影，`ToolDetailBody` 新增 `callId`/`userQuestions`；ask 分支计算 activeCall/settled 传入 `ToolAskQuestionCard`，卡片改由 resolver 输出 header/detail/answers，问题列表仍逐题显示答案或「未回答」，无 errorState 且未 closed 时保留错误原文。
  - **测试/验证**：`NativeQuestionToolTest` 新增 2 项（投影两形态解析/非法；pending 信封严格性；resolver active/settled 空及有答案/pending 旧快照与投影可用/错误态/未知结果；方法 6 / 全量 **423 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍无 Web 的提问面板 reopen/review 与输入框接管交互，只展示历史卡片；投影缺失/非法或旧快照回退旧等待/关闭行为；settled 答案优先于 result 直出答案（Web 有 inbox 排队回答合并，Android 未解析 queued reply）；投影状态依赖 Host 帧是否包含 values.userQuestions；未在 live Host/真机验证；无 Compose 卡片测试；手机仍离线，本轮 APK 未安装。
- **会话抽屉搜索结果行操作菜单（2026-12-23，feat/drawer-search-menu）**：历史抽屉搜索行的未读点之前只展示、不能直接操作；Web 搜索结果行带会话行操作菜单（触屏常显 actions），可置顶/重命名/标未读/分叉/复制/归档。
  - **UI**：`DrawerSearchResultRow` 新增 pinned/menuOpen 与完整菜单回调，在标题行加入「…」`DrawerIconButton` + `DropdownMenu`，复用 `DrawerSessionMenuContent`（置顶/取消置顶、重命名、标为未读/已读、分叉、复制 Session ID、归档/取消归档）；`DrawerEntry.SearchResult` 调用点从 `menuSessionId`/`pinnedSet` 取值并接线同一组 request/操作；归档行的快速取消归档按钮保留。
  - **测试/验证**：本轮为 UI 接线，无新增纯逻辑/单测；全量 Android **421 项**单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：搜索行菜单不含上移/下移会话（搜索结果不参与手动排序）；菜单状态与普通会话行共用 `menuSessionId`，跨组开菜单会关闭旧菜单；未在真机/Compose 测试验证搜索结果行菜单布局与点击；手机仍离线，本轮 APK 未安装。
- **todo_write 清单差异（2026-12-23，feat/todo-diff-baseline）**：Web todoDiffModel 按 content 匹配上一份 todo 清单，统计新增/状态变化/顺序调整/移除并显示「首次记录 / 与上次清单相比」与未变化项；Android 之前只展示当前清单快照。
  - **纯逻辑**：`NativeTodoTool.kt` 新增 `TodoDiffChange/TodoDiffRow/TodoDiffResult`、`todoStatusLabel`、`todoDiffChangeLabel`、`buildTodoDiff(current, previous)`（content 匹配、保留顺序比较、状态变化优先于顺序调整、未变化单独收集、摘要「新增 N · 更新 N · 移除 N」/「清单没有变化」、caption 首次记录/与上次清单相比）。
  - **模型/渲染**：`ChatRow` 新增 `todoBaseline: List<TodoToolItem>?`；`ChatAccumulator` 在根 todo_write 工具调用时保存上一份已解析清单并更新 lastTodoItems；`ToolDetailBody` 传 `todoBaseline`；`ToolTodoCard` 展示 `todoToolSummary + diff.summary · caption`，变化行用 `TodoDiffItemRow`（新增/状态变化含「旧 → 新」/顺序调整/移除，移除红色删除线），未变化项折叠为「N 项未变化」可展开/收起；空清单/无变化有对应文案。
  - **测试/验证**：`NativeTodoToolTest` 新增 2 项（首次记录/新增、状态变化+新增+移除、顺序调整、无变化、标签映射；方法 4 / 全量 **421 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只跟踪根 todo_write 调用（PTC 子调用无 baseline）；baseline 仅来自已加载事件窗口，窗口外更早历史时首个调用显示「首次记录」而非 Web 的「旧清单不可用」；重复 content 的条目基线会按标题合并；运行中 streaming todo 行无 baseline；未在真机查看差异卡布局；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **HTML 预览表格 rowspan 拉伸行高（2026-12-23，feat/html-table-rowspan-height）**：`layoutHtmlTable` 已处理 rowspan 的占位跳过，但渲染层仍每行一个 Row，rowspan 单元格只在起始行显示、不贯穿多行（`NativeHtmlTable.kt` 注释明确写着不拉伸行高），与浏览器表格视觉不一致。
  - **纯逻辑**：`NativeHtmlTable.kt` 新增 `htmlTableRowHeights(rowCount, placements, measuredHeights)`（以 rowSpan=1 实测高度为基础行高；跨行单元格更高时把差额按所跨行数平均分配，余数从首行起每行 +1；越界截断/空表安全）与 `htmlTableSpanHeight(rowHeights,row,rowSpan)`（跨行最终高度）。
  - **渲染**：`HtmlTable` 改为自定义 `Layout` + 绝对定位：先一次性测量所有内容单元格（自然高度，`HtmlTableCellBody` 抽取原内容渲染），算出每行高度与行偏移；再测量背景/边框子项为各格最终 span 尺寸并铺底，最后把内容叠放对应位置（避免 Compose Measurable 二次测量异常）；header th 行的单元格背景使用 bgSidebar；保留 caption/横向滚动/固定 150dp 列宽与 HTML 单元格图片、链接解析。
  - **测试/验证**：`NativeHtmlTableTest` 新增 2 项（rowSpan 高度分配、奇数余数、rowSpan 越界、空表；span 高度计算、越界行；全量 **419 项**）；原有 `NativeFilePreviewRenderersTest`（19 项，含 HTML 隐藏元素/表格行/图片占位）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：rowSpan 差额是平均分配而非按内容比例，浏览器级复杂重叠 span 未逐像素对齐；rowSpan 单元格内容仍顶部对齐、不垂直居中/拉伸；跨行单元格背景/边框按其起始行的 header 类型；无 HTML 表格截图/Compose 断言测试；未在真机验证复杂 colspan+rowspan；手机仍离线，本轮 APK 未安装。
- **write/edit diff 词级高亮（2026-12-23，feat/diff-word-highlight）**：上轮 diff 卡片完成折叠/展开，但行内只有整行红绿，未复用现有 `NativeDiffWordHighlight` 的词级变更区间；Web DiffBlock 对修改词有突出显示。
  - **纯逻辑**：`ToolDiffLine` 新增 `wordRanges: List<IntRange> = emptyList()`；`toolDiffStyledRows(oldText,newText)` 在行级 LCS 基础上，对每个非 Context 连续块收集删除行与新增行并按顺序配对，调用 `wordDiffRanges` 写入各自变更区间（多余未配对行保持空）。
  - **渲染**：`ToolDiffsCard` 改用 `toolDiffStyledRows`；逐行 `buildAnnotatedString` 对区间叠加 `SpanStyle(background=...)`（新增绿 22%、删除红 22%、上下文透明），空行/越界区间安全裁剪；前缀/颜色/统计/折叠逻辑不变。
  - **测试/验证**：`NativeToolDiffTest` 新增 1 项（单行替换词区间、相同行无区间、不等量块仅配对前两行、null 旧文本无区间；方法 6 / 全量 **417 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只配对等量删除/新增行（多余行无词级高亮）；词级区间仅标非空白 token（沿用 wordDiffRanges 行为）；diff 行未叠加语法着色；高亮透明度固定；大文本受行级 LCS 退回整段增删影响无词级高亮；未在真机查看高亮对比度；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **write/edit diff 卡片折叠/展开（2026-12-23，feat/diff-fold-expand）**：上轮 diff 卡片硬上限 120 行并把超出部分显示「… 其余 N 行」不可展开，Web DiffBlock 默认折叠后可展开/收起全部；手机上长 write 内容看不到末尾。
  - **纯逻辑/渲染**：`NativeToolDiff.kt` 新增 `TOOL_DIFF_COLLAPSED_LINES = 40`、`visibleToolDiffRows(rows, expanded)`、`hiddenToolDiffRowCount(rows, expanded)`；`ToolDiffsCard` 对每份 diff 用 `remember(diff)` 的 expanded 状态：折叠时显示前 40 行并给出可点击「展开其余 N 行」（accent），展开后行数多于阈值时给出「收起」；统计/头部逻辑不变。
  - **测试/验证**：`NativeToolDiffTest` 新增 1 项（40 行阈值、隐藏计数、展开显示全部、恰好 40 行、空列表；方法 5 / 全量 **416 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：折叠阈值为 40 行而非 Web 的 9 行（移动端折中）；展开状态不持久化，切走/重开会重置；仅按行数折叠无逐 hunk 折叠；仍无词级高亮与行号；LCS 超限退化逻辑不变；未在真机验证展开/收起；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **文件预览/文件操作复制路径与所有类型下载（2026-12-23，feat/preview-copy-path-download）**：预览「更多」里「下载到本机」只对图片/PDF/Excel/Office 显示（实际 downloadPreview 对任意路径都可用），文本/代码/CSV/HTML/SVG 无法从预览保存；文件树长按与预览菜单也没有复制路径入口。
  - **纯逻辑**：`NativeFilePreviewModel.kt` 新增 `PreviewMenuCapabilities` 与 `previewMenuCapabilities(renderer,isTextState)`：copyContent=文本态、copyPath/download/autoRefresh/openWith 恒为 true、wrap=CODE、copyImage=IMAGE。
  - **UI**：`FilesScreen` 新增 `copyFilePath`（剪贴板 + 已复制路径 toast）；`FileActionDialog` 新增「复制路径」（link 图标，复制后关闭）；预览内容新增 `copyPreviewPath` 并传入 `PreviewMoreDialog`；`PreviewMoreDialog` 改用 capabilities 控制各菜单项，「复制路径」所有预览可用，「下载到本机」对所有 renderer（含 BINARY）显示。
  - **测试/验证**：`NativeFilePreviewModelTest` 新增 1 项（CODE/IMAGE/BINARY/MARKDOWN 的菜单能力矩阵；方法 8 / 全量 **415 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：复制的是当前 path 原样（文件树为相对路径、搜索命中可能为绝对路径），未做绝对路径归一化；剪贴板提示用 Toast 非 Snackbar；二进制大文件下载仍走 downloadToCache 可能受大小限制；未在真机验证复制路径/文本下载；无 Compose 交互测试；手机仍离线，本轮 APK 未安装。
- **read 工具卡片使用 meta 行号与窗口（2026-12-23，feat/read-card-meta）**：Web ReadRow 从 `tool/result.meta` 读取 path/offset/lines/totalLines/lang，ReadBlock 显示行号与「显示 N / total 行」窗口；Android ToolReadCard 之前只显示去掉 envelope 的纯文本内容。
  - **纯逻辑**：新增 `NativeReadCard.kt`：`ReadCardLine(number,text)`、`ReadCardMeta(path,offset,lines,totalLines,lang)`；`parseReadMeta` 严格校验 path、offset≥1 整数、totalLines≥0、lines 行号≥1 且递增≤totalLines、text 字符串、可选 lang 字符串；`readWindowLabel`（lines 非空且少于 totalLines 时「显示 N / total 行」）；`formatReadCardLines`（按最大行号宽度 padStart 空格对齐 + 两空格分隔）。
  - **渲染**：`ToolDetailBody` 的 read 分支在非错误时解析 toolMeta；`ToolReadCard(pathLabel, content, meta)` 优先展示格式化带行号内容，meta 无效/空行回退原内容；banner 合并 pathLabel 与窗口标签（「 · 显示 N / total 行」），language 使用 meta.lang（空白为 null）。
  - **测试/验证**：新增 `NativeReadCardTest` 2 项（meta 严格解析/非法 offset、totalLines、重复/越界行号、类型；窗口标签与行号对齐/空行；全量 **414 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（87 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅根 read 行使用 meta（PTC 子调用无）；meta 非法/旧快照回退纯文本；沿用 ChatCodeBlock 12000 字符截断且内容仍为选择文本/只读；行号用空格填充而非零；lines 为空时回退内容；未按 Web 校验 `<path>/<type>file</type>/<content>` envelope；无窗口展开/复制按钮；未真机触发 read 验证；无 Compose 测试；手机离线，本轮 APK 未安装。
- **write/edit 工具行内 diff 卡片（2026-12-23，feat/tool-diff-cards）**：Web FileMutationRow 的 `diffCardModel` 在运行中显示 intended diff、成功后优先显示 `tool/result.meta.diffs`，并以 DiffBlock + 增减统计展示；Android 之前 write/edit 只显示输入/输出文本。
  - **纯逻辑**：新增 `NativeToolDiff.kt`：`ToolDiff(path,oldText,newText)`；`parseAppliedToolDiffs`（diffs 数组、path 字符串、必须存在 oldText 为 null/字符串、newText 字符串；非法 null、空数组为空列表）；`intendedToolDiff`（write content；edit old_string/new_string，空 old_string 归 null；支持 file_path/path）；`resolveToolDiffs`（running→intended；intended 为空时回退非空 applied；isError→null；applied 缺失/空时 write 回退 intended、edit 返回 null；applied 非空时匹配 intended path 归一化）；`toolDiffRows`（行级 LCS，超 250000 行对退化为删除+新增）与 `toolDiffStats`。
  - **渲染**：ToolDetailBody 的 Write/Edit 分支调用 `resolveToolDiffs(running=result空且非错误)`；有 diff 时渲染 `ToolDiffsCard`（路径可点击 onOpenFile、+N/-N 统计、120 行上限与「… 其余 N 行」、前缀 + 绿 / - 红 / 上下文 secondary、等宽 codeBg），否则保留原 ToolIoCard 输入/输出回退。
  - **测试/验证**：新增 `NativeToolDiffTest` 4 项（applied 解析严格性；write/edit intended；running/applied/empty/error 解析决策；行级 diff 行与统计边界；全量 **412 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（86 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：LCS O(n×m)，超限退化为整段删除+新增；行拆分去掉末尾换行；无词级高亮（未复用 NativeDiffWordHighlight）、无行号；无折叠/展开开关，硬上限 120 行；仅根 write/edit 行使用 toolMeta（PTC 子调用无）；running 状态按 result 空白推断；str_replace_editor 未单列；错误路径回退通用输入/输出；未真机触发真实 write/edit 验证；无 Compose 测试；手机离线，本轮 APK 未安装。
- **bash/pwsh 工具卡片退出码/信号状态（2026-12-23，feat/terminal-exit-status）**：Web BashRow 解析输出末尾 `[exit code: N]`/`[killed by signal: SIG]`，剥离后缀并在折叠行显示 ExitCodeBadge、非零退出按失败显示；Android 之前把后缀直接显示在正文里，折叠摘要也不体现失败。
  - **纯逻辑**：新增 `NativeTerminalExit.kt`：`TerminalOutputStatus(output,hasExitCode,exitCode,signal)`、`parseTerminalOutputStatus(raw)`（仅匹配末尾的 signal 或 exit code 整数/null，剥离后缀；0 不算失败不显示徽标）、`failed`、`label`（退出码 N/无退出码/信号 SIG）。
  - **渲染**：`ChatToolRootRow` 对根 bash/pwsh 解析结果，在折叠摘要追加「 · 退出码 N/无退出码/信号 SIG」并以红色 summaryError 显示；`ToolTerminalCard` 解析同一状态：命令行右侧显示红字徽标，剥离文本中的退出后缀，失败时输出正文红色，成功（含 exit code 0）不显示徽标。
  - **测试/验证**：新增 `NativeTerminalExitTest` 2 项（普通/0/非零/负值/null 退出码与信号；仅末尾匹配/无换行不匹配；全量 **408 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（85 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅根 bash/pwsh 工具行（PTC 子调用仍用通用输出）；非零退出不写入 ChatRow.toolError，因此其它错误态/折叠模型不联动；折叠摘要用追加文字代替 Web 独立 badge；exit code 0 不显示徽标（与 Web 一致）；未复刻 Web 的 background/persistent/spilled 终端特例；未在真机触发真实命令验证；无 Compose 测试；手机仍离线，本轮 APK 未安装。
- **grep/glob 截断时显示恢复文本（2026-12-23，feat/search-recovery）**：上轮搜索卡片在 meta.truncated 时只显示截断摘要/已返回的匹配，Web 会把原工具文本作为 `search.recovery` 附在卡片下方，避免截断后丢失更多结果。
  - **纯逻辑/渲染**：`NativeSearchCards.kt` 新增 `searchCardRecovery(truncated, result)`（仅 truncated 时返回 trim 后结果，否则空）；`ToolGrepCard`/`ToolGlobCard` 新增 result 参数，卡片底部渲染 `ToolSearchRecovery`（12000 字符、11sp/17sp 等宽、选择器底色边框、最高 180dp 内滚动）；未截断时不显示恢复区。
  - **测试/验证**：`NativeSearchCardsTest` 新增 1 项（未截断/空白/截断 trim；方法 3 / 全量 **406 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（84 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：恢复文本直接取整个 tool result（可能与前方的结构化匹配重复）；截断 12000 字符且 180dp 内滚动，无展开全部/复制；仅在 meta 有效且 truncated 时显示；未在真机触发真实 grep/glob 截断验证；无 Compose 卡片测试；本轮手机离线，APK 未安装（第 84 轮起累计未安装的表述改以本轮离线状态为准）。
- **grep/glob 搜索结果结构化卡片（2026-12-22，feat/search-tool-cards）**：Web SearchRow 用 `tool/result` 的 meta 渲染匹配文件/行与路径卡片；Android 此前 `grep`/`glob` 仅显示文本输出。
  - **纯逻辑**：新增 `NativeSearchCards.kt`：`GrepMatchLine/GrepFileMatches/GrepCard/GlobCard`；`parseGrepMeta`（shape=matches、truncated 布尔、total≥0 整数、files 每项 path 字符串 + matches 每项 lineNumber≥1 整数 + line 字符串）、`parseGlobMeta`（shape=paths、truncated、total、paths 全字符串）、`grepSearchSummary`（「x 处匹配 · n 个文件」/截断「显示 x / 共 total 处匹配 · n 个文件」）、`globSearchSummary`（「n 个路径」/截断「显示 n / 共 total 个路径」）。
  - **模型/渲染**：复用 `ChatRow.toolMeta`；`ToolDetailBody` 新增 `onOpenFile` 参数（根调用/子调用传入），新增 `grep`/`glob` 分支：meta 有效时渲染 `ToolGrepCard`（摘要头 + 280dp 内滚动列表：文件路径可点击 onOpenFile、行号+等宽代码行）或 `ToolGlobCard`（240dp 内滚动可点击路径）；空结果「无结果」；meta 非法或 isError 回退原通用输出卡片。
  - **测试/验证**：新增 `NativeSearchCardsTest` 2 项（grep meta 严格解析/摘要/空/非法行号/非法 total/非布尔 truncated；glob 解析/摘要/非法 paths/total；全量 **405 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（84 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：meta 非法/旧快照回退通用输出；错误路径不显示 meta；服务端 truncated 时 Web 可回退恢复文本，Android 卡片目前不显示原始恢复输出；列表限高 280/240dp 无展开全部/复制；grep 行只显示单行省略、无关键词高亮；路径打开依赖 onOpenFile 解析；无 Compose 卡片测试；本轮补装到在线手机。
- **web_search / web_fetch 结构化卡片（2026-12-22，feat/web-tool-cards）**：Web 工具行读取 `tool/result` 的 `meta`，展示搜索来源/回答/截断标记与 fetch 的 URL/HTTP 状态/截断；Android 此前忽略 `meta`，只显示文本输出。
  - **纯逻辑**：新增 `NativeWebCards.kt`：`WebSearchSource/WebSearchCard/WebFetchCard`；`toolMetaFromResult(data)` 读取 data.meta（对象/数组转 JSON 字符串）；`parseWebSearchMeta`（严校验 truncated 布尔、sources 数组每项 url 字符串、可选 title/snippet/publishedAt/answer 字符串）、`parseWebFetchMeta`（url 字符串、statusCode 整数、truncated 布尔）、`webSearchSourceTitle`（标题空白回退 URL）。
  - **模型/渲染**：`ChatRow` 新增 `toolMeta`，`applyToolResult` 保存首个非空 meta；`ToolDetailBody` 新增 `toolMeta` 参数（根调用传 row.toolMeta，子调用默认空）；`web_search` 成功且 meta 有效时渲染 `ToolWebSearchCard`（answer 走 MobileMarkdown；来源卡片显示 title/url/snippet/publishedAt，可点击 `LocalUriHandler` 打开；截断「来源列表已截断」；空结果「未找到结果」）；`web_fetch` 成功且 meta 有效时渲染 `ToolWebFetchCard`（HTTP 状态着色、内容已截断、URL 可点击、下方 ToolIoCard 输出）；meta 不合法回退原通用输出卡片，错误/friendly 路径保持原样。
  - **测试/验证**：新增 `NativeWebCardsTest` 3 项（search meta 严格解析/空来源/可选字段类型；fetch meta 校验/整数/非法；toolMeta 提取；全量 **403 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（83 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：meta 非法或旧快照退化通用输出；web_search 失败码仍未做映射；fetch 错误路径不显示结构化 meta；answer 卡片直接渲染 MobileMarkdown 未限高（长回答随页面滚动）；来源列表不限制条数/无分页；URL 打开依赖系统 handler；未在真实工具调用上验证新卡片；无 Compose 卡片测试；本轮补装到在线手机。
- **AnySearch 页引导至网页搜索设置（2026-12-22，feat/anysearch-web-search-link）**：新增「网页搜索」页后，AnySearch 页脚仍写着「web_search / web_fetch 的搜索源路由切换请在 Web 端设置」，与当前能力不符，手机用户也不知道去哪改。
  - **纯逻辑**：`NativeWebSearchSettings.kt` 新增 `anySearchRoutingHint(webSearchPageAvailable)`：可用时提示搜索源路由/DeepSeek API 可在「网页搜索」页调整；否则保留 Web 端说明。
  - **设置页**：`AnySearchPage` 新增可选 `onOpenWebSearch` 回调；页脚改用该提示，并在回调存在时显示「打开「网页搜索」设置」按钮（search 图标）；`SettingsScreen` 在 `webSearchAvailable` 时传入 `{ selectTab(SettingsTab.WebSearch) }`，否则保持旧文案且不显示按钮。
  - **测试/验证**：`NativeWebSearchSettingsTest` 新增 1 项（可用/不可用提示文案差异；方法 6 / 全量 **400 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（82 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：按钮仅切到「网页搜索」页签，不定位具体分组；`webSearchAvailable=false` 时不显示按钮；其它「高级配置可在 Web 端调整」文案仍准确保留；无 Compose 按钮交互测试；本轮补装到在线手机。
- **聊天壳选择器搜索扩展到工作区/预设（2026-12-22，feat/mobile-picker-search）**：模型选择器已有手动搜索（仅 name/id），但工作区与 Agent 预设选择器没有搜索；上一轮的通用搜索仅用于设置选择弹层。本轮给聊天壳的 Workspace/Preset 选择器加搜索并统一过滤逻辑。
  - **实现**：`MobilePickerDialog` 在模型（未进入推理等级前）、工作区、预设三种状态下显示搜索框（占位分别为「搜索模型」「搜索工作区」「搜索预设」）；模型列表改用 `filterSelectOptions` 匹配 name/id/group.name/group.id（可搜提供方）；工作区匹配 title/path/workspaceId（保留空列表时的默认工作区回退）；预设匹配 name/id；无结果显示「没有匹配的工作区」「没有匹配的预设」；模型进入推理等级页后不显示搜索框。
  - **测试/验证**：`NativeSelectSearchTest` 新增 1 项（工作区 title/path/id 大小写、默认回退项、预设 name/id/中文；方法 3 / 全量 **399 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（82 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：权限预设选择器仍无搜索（选项少）；模型推理等级页无搜索；搜索关键词随 kind 重置/对话框重开重建，无高亮/模糊匹配；工作区默认回退项在无匹配时也可能被过滤；无 Compose 选择器交互测试；本轮补装到在线手机。
- **设置选择弹层搜索（2026-12-22，feat/select-sheet-search）**：上轮允许模型列表有搜索，但「子智能体默认模型」仍走无搜索的通用选择弹层；其它选项较多的设置选择（如语言等）也只能滚动。本轮为设置选择弹层加搜索。
  - **纯逻辑**：新增 `NativeSelectSearch.kt`：泛型 `filterSelectOptions(query, options, searchableText)`（忽略大小写/首尾空白，标签/说明/值任一包含查询；空查询返回全部）与 `shouldShowSelectSearch(optionCount, threshold=6)`（达到阈值自动显示搜索框）。
  - **设置页**：`SelectDialogState` 新增 `searchable: Boolean = false`；`SettingsSelectSheet` 在显式 `searchable` 或 `options.size >= 6` 时显示 `ProviderFormInput("搜索选项")`，`query` 按 request 重置，过滤后渲染可见选项、空态「没有匹配的选项」；分隔线按可见选项判断；`SubagentPage.openDefaultModelPicker` 传 `searchable = true`，使默认模型对话框也可搜索。
  - **测试/验证**：新增 `NativeSelectSearchTest` 2 项（标签/说明/值/大小写/空白过滤与无匹配；阈值 5/6、自定义阈值；全量 **398 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（82 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅设置选择弹层（SettingsSelectSheet）有搜索，聊天 model picker/权限弹层等其它选择器未改；过滤后当前选中项可能不在可见列表但保留选中值；无自动聚焦/关键词高亮/模糊匹配；阈值固定 6（可按需求调整）；无 Compose 弹层搜索交互测试；本轮补装到在线手机。
- **子智能体模型列表支持搜索过滤（2026-12-22，feat/subagent-model-search）**：此前「Agent 可选择的模型」只能整表滚动查找，模型多时在手机上难定位；文档中也记录了未做搜索的缺口。本轮在展开列表顶部添加搜索。
  - **纯逻辑**：`NativeSubagentSettings.kt` 新增 `SubagentModelOption(route,title,subtitle)` 与 `filterSubagentModelOptions(query, options)`：query 去首尾空白并忽略大小写；匹配 title/subtitle/route.provider/route.model；空查询返回全部。
  - **设置页**：`SubagentPage` 新增 `modelQuery`（收起列表时清空），展开后在滚动列表上方渲染 `ProviderFormInput("搜索模型或提供方")`；目录模型与已保存不可用路由分别构造 option 过滤，保留 provider 分组与勾选交互；无模型时仍显示空目录提示，有模型但无匹配时显示「没有匹配的模型。」。
  - **测试/验证**：`NativeSubagentSettingsTest` 新增 1 项（空/空白查询、标题大小写、提供方、model id、不可用标签、无匹配；方法 5 / 全量 **396 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（81 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只有允许模型列表有搜索，默认模型选择对话框仍是完整列表；无关键词高亮/模糊或拼音匹配；查询在收起列表时清空，切走页面会随页面状态丢失；匹配基于标题/副标题/原始 provider/model 字符串；无 Compose 搜索交互测试；本轮补装到在线手机。
- **折叠工具行错误摘要对齐 Web（2026-12-22，feat/tool-error-summary）**：上轮把 Auto review/web_fetch/提问取消中断的友好文案用于展开详情，但折叠工具行的 errorLine 仍是原始结果首行；Web 的 errorSummary 在折叠行也使用友好/拒绝摘要。本轮补齐折叠摘要。
  - **纯逻辑/渲染**：`NativeWebFetchFailure.kt` 新增 `toolErrorSummary(errorName, errorCode, errorReason, result)`：优先 `autoReviewDenial` 的 summary（「Auto review 已拒绝」）→ `webFetchFailureLabel(code)` → `askQuestionErrorState(code)` 的 summary（已取消/已中断），否则回退 `toolFirstLine(result)`，空白回退「失败」；`ChatToolRootRow` 对非程序根工具错误行使用该函数生成 errorLine（保留红色 summaryError 样式与原始结果详情）。
  - **验证**：`NativeWebFetchFailureTest` 新增 1 项（Auto review/web_fetch DNS/ASK_CANCELLED/ASK_ABORTED/其它首行/空白；方法 4 / 全量 **395 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（81 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅根工具行错误态（程序调用/PTC 子调用仍用各自摘要或原始错误）；仅携带 errorName/errorCode/errorReason 的行可用友好文案；折叠行仍受 ProcessRowHeader 单行省略限制；非错误行与成功输出逻辑不变；无 Compose 折叠行测试；本轮补装到在线手机。
- **工具错误态：Auto review 拒绝提示与提问取消/中断（2026-12-22，feat/tool-error-states）**：Web 对 `AutoReviewDeniedError`/`AUTO_REVIEW_DENIED` 显示「Auto review 已拒绝」+「工具未执行。原因：…」，对 `ASK_CANCELLED`/`ASK_ABORTED` 的提问行显示「已取消/已中断」而不当作普通失败；Android 此前这些错误只显示原始错误文本。
  - **纯逻辑**：`NativeWebFetchFailure.kt` 新增 `ToolErrorDetails(name,code,reason)` 与 `toolErrorDetailsFromResult(data)`（从 data.error 读取 name/code/reason）、`AutoReviewDenial(summary,message)` 与 `autoReviewDenial(errorName,errorCode,errorReason)`（仅匹配 `AutoReviewDeniedError` + `AUTO_REVIEW_DENIED`；reason 去除首尾空白并把 CR/LF/U+2028/U+2029 替换为空格，空白回退「Auto review 未授权此次操作」，输出固定「工具未执行。原因：…”）；`NativeQuestionTool.kt` 新增 `AskQuestionErrorState(summary,detail)` 与 `askQuestionErrorState`（`ASK_CANCELLED`→已取消/本轮已取消，未提交回答；`ASK_ABORTED`→已中断/本轮已中断，未提交回答）。
  - **模型/渲染**：`ChatRow` 新增 `toolErrorName`/`toolErrorReason`，`applyToolResult` 保存 error details；`ToolDetailBody` 新增 errorName/errorReason 参数（根调用传，PTC 子调用默认空）；进入详情先检查 Auto review 拒绝并渲染 `ToolAutoReviewDeniedCard`（红色摘要 + 说明，不渲染原始工具输出）；`ask_user_question` 分支把 `askQuestionErrorState` 传入 `ToolAskQuestionCard`：标题显示已取消/已中断、下方展示 detail，抑制红色原始错误文本，仍列出问题与「未回答」。
  - **测试/验证**：`NativeWebFetchFailureTest` 新增 1 项（完整 error details、Auto review 匹配/空白回退/不匹配；方法 3）与 `NativeQuestionToolTest` 新增 1 项（ASK_CANCELLED/ASK_ABORTED/未知/空/null；方法 4）；全量 **394 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（81 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：Auto review 仅根工具行携带 name/code/reason（PTC 子调用无）；错误详情仅取 tool/result 顶层 data.error，旧快照退化；reason 规范化只替换换行符保留多空格（与 Web 一致）；提问取消/中断仍逐题展示「未回答」，未像 Web 渲染 unanswered transcript verdict；未处理 userQuestions 投影的 pending/closed 状态；无 Compose 卡片测试；本轮补装到在线手机。
- **web_fetch 失败码中文提示（2026-12-22，feat/web-fetch-failure-labels）**：Web 的 WebRow 把 `WEB_FETCH_*` 错误码映射成明确中文提示（DNS/连接拒绝/超时/证书/中断/不可达/网络错误）；Android 此前只显示原始错误输出，且 `tool/result` 的 error.code 未保存。
  - **纯逻辑**：新增 `NativeWebFetchFailure.kt`：`webFetchFailureLabel(code)` 映射 7 个 Web 错误码到对应中文文案（未知/空白返回 null）；`toolErrorCodeFromResult(data)` 读取 `data.error.code`。
  - **模型/渲染**：`ChatRow` 新增 `toolErrorCode`；`applyToolResult` 从 `data.error.code` 提取并保存（首个非空保留）；`ToolDetailBody` 新增可选 `errorCode` 参数（根调用传 row.toolErrorCode，PTC 子调用走默认空）；`web_fetch`/搜索分支在 isError 且可映射时先显示红色友好提示，再以 ToolIoCard 展示原始输出；未映射时保持原有输出/输入展示。
  - **测试/验证**：新增 `NativeWebFetchFailureTest` 2 项（7 个失败码/未知/空白/null；error.code 提取/缺 error/非对象/null；全量 **392 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（81 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：错误码仅根工具行携带（PTC 子调用 ChatSubCall 无 errorCode）；仅从 `tool/result` 顶层 `data.error.code` 提取，旧快照或缺 error 对象时退回原始输出；折叠摘要仍用原始 toolSummary，未映射到友好文案；仅实现 web_fetch 的 7 个已知码，未覆盖 auto review 等其它错误码；无 Compose 卡片测试；本轮补装到在线手机。
- **设置页签自动滚入完整可见（2026-12-22，feat/settings-tab-autoscroll）**：真机检查设置页时发现，横向可滚页签条中点击右侧部分可见的页签（如网页搜索）后，选中页签仍被裁在屏幕右缘；静态页签条需横向滚动才能完整看到。
  - **实现**：`SettingsTabStrip` 改为 `rememberScrollState()` 复用横向滚动；新增 `BringIntoViewRequester`，`LaunchedEffect(selected) { activeRequester.bringIntoView() }`；仅当前选中 tab 的 Box 附加 `bringIntoViewRequester`。选中变化（含 AnySearch/Subagent/Execution/WebSearch 不可用回退 Account 的程序化切换）都会自动滚动让整枚页签进入视口。
  - **验证**：既有全量 Android **390 项**单测、Roborazzi verify、assembleDebug、comments check（80 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改；组件无新单元测试（纯 Compose 行为，靠真机/编译验证）。
  - **限制/后续**：仅作用于设置页签条，其他横向滚条未改；未自定义 bringIntoView 动画/对齐方式（使用 Compose 默认滚动行为）；无 Compose UI 截图/交互测试；`LaunchedEffect(selected)` 在首次进入时也会触发一次滚动（当前默认 Account 已可见，通常无可见变化）；未重置切换页签后的内容滚动位置；本轮补装到在线手机并目视检查。
- **提问工具历史结果卡片（ask_user_question）（2026-12-22，feat/ask-question-card）**：Web AskQuestionCard 在工具行展开时展示已回答的问答记录（question 列表 + 每个问题的答案，或未回答/取消提示）并可重新打开面板；Android 只有待回答问题接管弹窗，历史 `ask_user_question` 工具行仍展开 raw JSON。
  - **纯逻辑**：新增 `NativeQuestionTool.kt`：`AskQuestionToolQuestion(id,question)`、`AskQuestionToolAnswer(id,selected,custom)`；`parseAskQuestionArgs`（questions 非空、每项对象、id/question 存在且 id 唯一）、`parseAskQuestionAnswers`（answers 数组，id/selected 必填且 selected 全为字符串，custom 仅字符串/null）、`pairAskQuestionAnswers`（数量/id 完全配对，否则 null）、`askQuestionAnsweredCount`（selected 非空或 custom 非空）、`askQuestionSummary`（已回答 x/y，否则首个问题文本或「提问」）。
  - **模型/渲染**：`NativeChatModel.toolSummaryBase` 对 ask_user_question 使用首个问题摘要（回退 description）；`NativeMobileChat.ToolDetailBody` 新增 ask_user_question 分支，解析成功渲染 `ToolAskQuestionCard`（标题「已回答 x/y」/「提问失败」/「等待回答」/「提问」+ 选择器底色卡片逐题显示问题与答案行，无答案显示「未回答」，isError 显示红色结果）；args 非法回退通用 ToolIoCard。
  - **测试/验证**：新增 `NativeQuestionToolTest` 3 项（参数严格解析/空/重复 id/非对象；答案解析与配对/错配/非法类型；已回答计数与摘要）+ `NativeChatModelTest` 新增 1 项；全量 **390 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（80 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：历史卡片不可重新打开提问面板/接管交互（无 Web 侧栏 review/reopen 能力）；不展示 options/detail/header/multi_select，只显示问题与答案文本；pending 仅靠 result 文本包含 `"pending"` 判断；不解析排队 reply/XML 包裹结果；答案 id 与问题错配时配对为 null 但仍按 id 显示可匹配答案；无 Compose 卡片/点击测试；本轮补装到在线手机。
- **任务清单工具卡片（todo_write）显示明细与摘要（2026-12-22，feat/todo-write-card）**：Web 的 todo-toolview 显示「已完成 done/total · 当前任务」摘要并可展开带状态图标的清单/差异；Android 此前把 `todo_write` 当通用工具卡片，展开只有 raw JSON。
  - **纯逻辑**：新增 `NativeTodoTool.kt`：`TodoToolItem(content,status)`、`parseTodoToolItems(argsJson)`（解析 args.todos，严格校验每项为对象且 status ∈ pending/in_progress/completed，任一非法返回 null）、`todoToolSummary(items)`（「已完成 done/total」，附首个 in_progress 内容，多个进行中追加 ` +N`）。
  - **模型/渲染**：`NativeChatModel.toolSummaryBase` 对 todo_write 使用解析摘要（失败回退 description）；`NativeMobileChat.ToolDetailBody` 新增 todo_write 分支，解析成功时渲染 `ToolTodoCard`（摘要头 + 圆角选择器底色列表：completed 用 check+success+删除线/tertiary，in_progress 用 loader+accent，pending 用 circle+tertiary；空列表「暂无任务」；isError 时下方红色结果）；解析失败回退通用 ToolIoCard。
  - **测试/验证**：新增 `NativeTodoToolTest` 2 项（严格解析合法/空/非法 JSON/缺失 todos/未知状态/非对象项；摘要空列表/已完成/首个进行中/多个进行中 +N；全量 **386 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（79 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：未实现 Web 基于 todo 投影历史基线的 added/removed/updated/unchanged 差异视图，只展示当前清单快照；成功结果文本不展示（仅错误时展示）；空 content 仍按空行显示；未知状态/非对象项整卡回退通用 JSON 卡片；无「暂无任务」与图标动画的 Compose 截图/交互测试；本轮补装到在线手机。
- **聊天输入栏计划模式 chip（2026-12-22，feat/plan-mode-chip）**：Web 的计划模式开启时会在输入栏显示「计划」chip，点击退出（`/plan off`）；Android 此前没有任何计划模式状态指示，退出只能手动输入命令。本轮接入 plan projection 并在输入栏显示/退出。
  - **模型/投影**：`ChatState` 新增 `planModeActive`/`planModePending`；`ChatAccumulator.applyProjections`（由 private 改为可调用）读取 `plan` 投影的 `active`/`pending`（兼容 projections.values 或直接对象）；follow 实时 `event` 帧若带 `projections` 也应用；执行 `/plan` 指令成功后 `streamRetry++` 重连取快照确保 chip 状态更新。
  - **输入栏**：`MobileComposer` 新增 `planModeActive`/`planModePending`/`onExitPlanMode` 参数，权限 chip 后在计划模式激活时显示 selected 的「计划」chip（list 图标，pending 时禁用）；`ChatPane` 传入 chatState 状态；新增 `exitPlanModeNow()` 调用 `activity.executeCommand(sessionId, "/plan off", [])`，成功重连刷新，失败 toast「退出计划模式失败：…」。
  - **测试/验证**：`NativeChatModelTest` 新增 1 项（active/pending 投影、缺失 plan、直接 applyProjections 覆盖；方法 21 / 全量 **384 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（78 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只显示「已开启」chip，不提供主动进入计划模式的按钮（仍通过 `/plan` slash 指令或 Web 端）；pending 时仅禁用 chip，active=false 且 pending=true 时 chip 不显示；依赖 `/plan` 成功后重连快照刷新（未做本地乐观状态）；实时 event 帧是否包含 projections 取决于 Host 协议，缺省靠重连；退出失败只 toast 命令文本未细化错误；无 Compose chip 测试；本轮补装到在线手机。
- **技能加载工具卡片（2026-12-22，feat/skill-tool-card）**：Web 的 `client-ui-skill` 为 `skill` 工具提供专用 SkillRow（标题「加载技能」、摘要为技能名、展开后以等宽 pre 展示说明）；Android 此前把 `skill` 视为未知工具（标题「工具调用」，展开显示 raw JSON）。
  - **模型/摘要**：`NativeChatModel.kt` 将 `skill` 标题映射为「加载技能」；`toolSummaryBase` 对 skill 优先取 args.name，其次 description（不再落到通用首字段）。
  - **渲染**：`NativeMobileChat.kt` 的 `ToolDetailBody` 新增 `skill` 分支：读取 args.name，name 或 result 非空时渲染 `ToolSkillCard`（技能名标题 + `ChatCodeBlock` 展示说明，最多 12000 字符、12/19 等宽、bannerTitle「说明」；无输出且 isError 时显示红色「技能加载失败」）；name/result 都为空时回退通用 ToolIoCard。
  - **测试/验证**：`NativeChatModelTest` 新增 1 项（标题映射、args.name 优先于其它字段、description 回退、空参数；方法 20 / 全量 **383 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（78 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：说明经 `ChatCodeBlock` 展示（带复制/折叠等工具栏），与 Web 纯 pre 略有不同；输出截断 12000 字符；无 Web 的「查看」按钮/技能引用 chip 跳转；加载中/准备中只由工具行运行态体现，无独立状态文案；无 Compose 卡片测试；本轮补装到在线手机。
- **网页搜索计费方式尊重高级覆盖字段并自动刷新（2026-12-22，feat/web-search-billing-overrides）**：`web-deepseek-api` 的 `searchBaseURL`/`searchApiKeyEnv`/`fetchBaseURL`/`fetchApiKeyEnv` 设置后，计费方式会被覆盖（Web 禁用对应选择器并提示「已被 … 覆盖」）；Android 此前仍可切换并保存 billing，页面也只依赖进入/重试刷新。
  - **纯逻辑**：`NativeWebSearchSettings.kt` 新增 `WEB_SEARCH_AUTO_REFRESH_MS = 20_000L` 与 `webSearchBillingOverrideFields(value, capability)`（检测 `<capability>BaseURL`/`<capability>ApiKeyEnv` 非空值）。
  - **设置页**：`WebSearchPage` 读取 `web-deepseek-api` 的 value，计算 search/fetch 覆盖字段；被覆盖时计费行仍显示当前值为「已被 searchBaseURL 覆盖；清除这些高级字段后才能在此切换。」并禁用点击，且 `apiDirty` 与 `saveApi` 跳过被锁定的 billing（不会误写）；清除覆盖字段仍需 Web 端/配置文件。
  - **自动刷新**：`NativeSettingsScreen` 增加 `LaunchedEffect(selectedTab, describeLoaded, webSearchAvailable)`：当选中网页搜索页签时每 20 秒调用 `loadWebProviders()` + `refreshWebSearchCredential()`，离开页签自动取消（代替 Web 的 provider/credential 事件订阅）。
  - **测试/验证**：`NativeWebSearchSettingsTest` 新增 1 项（无 value/空值、search/fetch 两个覆盖字段、空白值忽略、常量值；方法 5 / 全量 **382 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（78 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍是 20 秒轮询而非真正事件推送（仅页签激活时运行，未在后台刷新）；被覆盖字段只读展示，Android 不提供清除/编辑入口；提示直接显示字段名（`searchBaseURL` 等）未翻译；`refreshWebSearchCredential` 仅 `web-search-deepseek` 存在时运行；加载函数自身的 loading 防重入可能跳过叠加刷新；`webProvidersLoaded` 重试失败仍保持旧值；无 Compose 页面/轮询测试；本轮补装到在线手机。
- **计划全屏预览补齐安全区与系统分享（2026-12-22，feat/plan-preview-share）**：上上轮计划全屏预览使用固定上下 40dp 内边距，未避让刘海/手势条；且只能复制 Markdown、不能分享给其它应用。本轮修复。
  - **纯逻辑**：新增 `NativePlanShare.kt`：`planShareIntent(title, plan)` 构造 `ACTION_SEND`、`text/plain`、`EXTRA_SUBJECT`（标题空白回退「计划」）、`EXTRA_TEXT`（原始 Markdown）；`sharePlanText(context, title, plan)` 启动 `Intent.createChooser(..., "分享计划")`，非 Activity context 自动加 `FLAG_ACTIVITY_NEW_TASK`，异常/无目标返回 false。
  - **UI**：`NativeMobileChat.kt` 的 `PlanFullScreenDialog` 改用 `windowInsetsPadding(WindowInsets.safeDrawing)` + 16dp 水平/垂直边距替代固定 40dp；标题栏在复制按钮前新增「分享」文本按钮，点击调用 `sharePlanText`，失败 Toast「没有可用的分享目标」；保留复制 Markdown、关闭、全屏滚动 Markdown。
  - **测试/验证**：新增 `NativePlanShareTest` 1 项（ACTION_SEND/text/plain/subject/text 两字段、空标题回退「计划」；全量 **381 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（78 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：分享只在全屏预览标题栏提供（内联工具卡片没有分享按钮）；分享的是原始 Markdown 文本而非渲染后的图片/排版；依赖系统分享选择器与可接收 text/plain 的应用；失败仅系统 Toast；safeDrawing 的对话框行为仅编译/单测验证（Dialog decorFitsSystemWindows=false），未在真机专门检查刘海/手势区；无 Compose UI 测试；本轮补装到在线手机。
- **网页搜索页按提供方类型显示计费方式与刷新（2026-12-22，feat/web-search-provider-kinds）**：真机检查网页搜索页时发现：计费方式行无论提供方是什么都显示（Web 只在明确选择 DeepSeek Search API / DeepSeek Fetch API 时显示）；插件提供方没有提示去对应插件设置；重新进入页面也不刷新提供方列表。本轮对齐这些行为。
  - **纯逻辑**：`NativeWebSearchSettings.kt` 新增 `WebSearchProviderKind`（None/DeepSeek/Legacy/Local/Plugin）与 `webSearchProviderKind(capability, id, providers, providersKnown)`，镜像 Web `searchKind`/`fetchKind`：空 id→None；未注册（providersKnown 时不存在的 id）→None；search 的 deepseek-search-api→DeepSeek、deepseek-official→Legacy；fetch 的 http→Local、deepseek-fetch-api→DeepSeek；已加载的非 DeepSeek 提供方→Plugin；未加载且非固定 id→None。
  - **状态/刷新**：`NativeSettingsState` 新增 `webProvidersLoaded`（成功加载后为 true）；`selectTab` 切到 WebSearch 时重新 `loadWebProviders()` 与 `refreshWebSearchCredential()`。
  - **设置页**：`WebSearchPage` 按草稿中的 search/fetch 提供方计算 kind：仅当对应 kind==DeepSeek 时显示「搜索计费方式」「网页获取计费方式」行；dirty/save 也只包含可见 billing 的变化（隐藏字段不会误写）；两者均非 DeepSeek 时显示「选择 DeepSeek Search API 或 DeepSeek Fetch API 后可配置对应计费方式。」；Plugin 提供方描述为空时显示「该提供方由自身插件提供，请到对应插件设置中配置。」。
  - **测试/验证**：`NativeWebSearchSettingsTest` 新增 1 项（空 id、未加载时固定 id 的 DeepSeek/Legacy/Local、anysearch 未加载 None/已加载 Plugin、缺失 id、未知 capability；方法 4 / 全量 **380 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（77 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仍未订阅 `web/providers-changed`/连接重置/凭据外部更新事件（只在进入页签、重试与凭据保存后刷新）；插件提示只在提供方 description 为空时显示；切换草稿提供方为 DeepSeek 时计费行会立即出现但提供方尚未保存；若后续重试失败 `webProvidersLoaded` 仍为 true，kind 使用缓存列表且选择器已被错误态禁用；提供方显示名回退服务端 id（如 anysearch 保持小写，Web 同样取决于 title）；无 Compose 页面测试；真机已安装合并版并检查过上一版页面，待本轮补装。
- **HTML 表格支持 caption 与 colspan/rowspan 占位（2026-12-22，feat/html-table-spans）**：HTML 预览的表格此前按每行 `tr.children()` 顺序渲染固定 150dp 单元，忽略 `colspan`/`rowspan` 与 `<caption>`，遇到合并单元格会错位/重复空格。本轮加入基本网格占位。
  - **纯逻辑**：新增 `NativeHtmlTable.kt`：`HTML_TABLE_MAX_SPAN = 20`、`HtmlTableCellSpan`/`HtmlTableCellPlacement`/`HtmlTableLayout`、`htmlTableSpan(raw)`（解析并钳制 1..20，非法回退 1）、`layoutHtmlTable(rows, maxSpan)`（逐行从左到右放置，跳过被 rowspan 占用的列，标记 colspan×rowspan 占用格，输出每格 cellIndex/row/col/colSpan/rowSpan 与总列数）。
  - **渲染**：`NativeFilePreviewRenderers.kt` 的 `HtmlTable` 过滤隐藏行，渲染可见 `<caption>`；按单元格 `colspan`/`rowspan` 生成 specs 和布局，逐行用 `placementsByRow` 渲染，缺列用 Spacer 补齐，单元格宽度为 `150dp * colSpan`，保留表格横向滚动、表头背景与图片/富文本内容；隐藏单元格仍占位但内容为空，与旧行为一致。
  - **测试/验证**：新增 `NativeHtmlTableTest` 4 项（span 解析/钳制；基础 2×2；colspan 与 rowspan 跨行占位（第二行跳列、第三行释放）；越界 span 与空行；全量 **379 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（77 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：rowspan 仅通过占位跳过后续行的格子，不拉伸跨行单元格高度（内容只出现在起始行）；`select("tr")` 仍会展平嵌套表格的行；不区分 thead/tbody/tfoot；caption 固定显示在表格上方、不随横向滚动；基础列宽固定 150dp，未读取 CSS width/colspan 百分比；span 上限 20；无 Compose 表格布局测试；未在真机验证（合并后手机通过 ADB TLS 恢复，已补装 round 138 合并版并目视验证首页与设置页）。
- **文件预览更多菜单新增「用其他应用打开」（2026-12-22，feat/file-open-with）**：`NativeFileStore.openWith` 在 2026-12-20 文件预览移除底栏后没有调用入口；Web 有 open-in-app 动作，手机端预览 PDF/Office/图片等常需交给系统应用。本轮在文件预览的「更多」菜单恢复该入口。
  - **实现**：`NativeFilesScreens.kt` 的预览页新增 `openPreviewWith()`：IO 线程 `downloadToCache`（沿用 FileProvider 可见的 cache/shared）后调用 `NativeFileStore.openWith(context, file, displayName)`（ACTION_VIEW + chooser + ClipData/FLAG_GRANT_READ_URI_PERMISSION）；成功关闭「更多」菜单，无可用应用 Toast「没有可用于打开的应用」，异常 Toast「打开失败：…」。`PreviewMoreDialog` 新增 onOpenWith 回调，所有 renderer 均显示「用其他应用打开」选项（external-link 图标），保留图片复制与图片/PDF/Excel/Office 的下载到本机。
  - **测试/验证**：新增 `NativeFileOpenWithTest` 1 项（Robolectric SDK35：缺失文件在生成 FileProvider URI 前直接返回 false，openWith/share 均不崩溃；全量 **375 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（76 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：交给系统 ACTION_VIEW chooser，能否打开取决于设备安装的应用与 MIME 处理能力（不提供内置打开器）；复用 cache/shared 的下载文件，不区分只读/编辑；失败时保持「更多」菜单打开并仅 Toast；无对应应用时 Android 可能仍显示空 chooser/直接返回 false，未细拆异常类型；未新增底部常驻按钮（仍只在更多菜单）；无测试覆盖实际 Activity 启动/URI 授权；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **网页搜索补全 DeepSeek 服务端搜索的 API Key 与 Base URL（2026-12-22，feat/web-search-key-endpoint）**：上轮网页搜索页提示 DeepSeek 服务端搜索的 API Key/Base URL 暂未在手机端编辑；本轮补齐这两个配置入口。
  - **纯逻辑**：`NativeWebSearchSettings.kt` 新增 `OptionalBaseUrl(value,valid)` 与 `parseOptionalBaseUrl(raw)`：留空=使用官方地址（unset/null、valid）；非空须无空白且以 `http://` 或 `https://` 开头，否则 invalid；保留原始路径（不规范化尾斜杠）。
  - **状态**：`NativeSettingsState` 新增 webSearchCredential/loading/error、`webSearchKeyRef()`（`apiKeyEnv` 缺省 `DEEPSEEK_API_KEY`，与模型页共享）与 `refreshWebSearchCredential()`（credentials/describe 单 ref，只读 configured/source/writable，不回显密钥）；describe 后若存在 `web-search-deepseek` 自动加载；`applyCredential` 与 `refreshAfterCredentialChange` 同步更新该凭据状态。
  - **设置页**：`WebSearchPage` 的「DeepSeek 服务端搜索」卡片新增：API Key 行（`installCredentialStatusText` 显示已配置/未配置/环境变量来源，读取失败点击重试，正常点击打开 `CredentialEditorOverlay`；不可写/读取失败状态处理）；Base URL 输入（校验错误/说明，留空保存写 unset）；保存/放弃扩展为同时处理 baseURL 与 maxUses，仅写变化字段；底部说明更新。
  - **测试/验证**：`NativeWebSearchSettingsTest` 新增 1 项（Base URL 空白/http/https 路径/非法协议/无协议/含空白；方法 3 / 全量 **374 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（76 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：API Key 在凭据弹窗中保存即生效，不参与本卡片的放弃/保存草稿；API Key 只支持受管凭据（环境变量只读来源不可改），未暴露 `apiKey` 字面量字段与 `apiKeyEnv` 覆盖；`web-deepseek-api` 的 searchBaseURL/searchApiKeyEnv/fetchBaseURL/fetchApiKeyEnv 高级覆盖字段仍未做；Base URL 仅客户端校验 http(s)/无空白，不规范化尾斜杠，最终由 Host 校验；未订阅提供方/凭据外部事件自动刷新（进入页面或点击重试/凭据成功后刷新）；无 Compose 页面/交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **设置新增「网页搜索」页（2026-12-22，feat/web-search-settings）**：Web 插件配置页 `settings-web-search` 支持网页搜索/获取提供方选择、DeepSeek API 结果数与计费方式、DeepSeek 服务端搜索次数上限；Android 此前只有 AnySearch 页，不能切换网页搜索/获取提供方。本轮新增「网页搜索」tab 覆盖这些常用配置。
  - **纯逻辑**：新增 `NativeWebSearchSettings.kt`：`WebSearchProviderUi`/`WebSearchProviderLists`、`parseWebSearchProviders(root)`（解析 `web/listProviders` 的 search/fetch 数组，跳过空 id、按 id 去重，description 支持字符串或 zh/en/首个本地化文本）、`webSearchProviderLabel(id, providers, missing)`（固定中文标签 deepseek-search-api/deepseek-official/http/deepseek-fetch-api，否则 title/id，missing 追加「（未加载）」）、`OptionalBoundedInt` + `parseOptionalBoundedInt(raw,min,max)`（空白=默认 valid、数字越界/小数/负号 invalid）、`webSearchBillingValue`（auto/account/api-key，其他归一 auto）。
  - **状态/加载**：`NativeSettingsState` 新增 webSearchProviders/webFetchProviders/loading/error 与 `loadWebProviders()`（RPC `web/listProviders`），describe 完成后在 `web` 或 `web-deepseek-api` 命名空间存在时自动加载。`SettingsTab` 新增 WebSearch（「网页搜索」，search 图标），任一 `web`/`web-deepseek-api`/`web-search-deepseek` 命名空间存在时显示，不可用回退账号页。
  - **设置页**：新增 `WebSearchPage`：①「搜索与获取提供方」卡片（web 命名空间）：搜索/获取提供方下拉（自动选择=留空 unset + 已注册提供方 + 已保存但缺失提供方），加载/错误说明、重试加载，保存/放弃只写变化的 searchProvider/fetchProvider；②「DeepSeek API」卡片（web-deepseek-api）：每次搜索结果数 1–50（留空 unset）、搜索/网页获取计费方式（auto/account/api-key，auto=unset），保存/放弃只写变化字段；③「DeepSeek 服务端搜索」卡片（web-search-deepseek）：单次请求最多搜索次数 ≥1（留空 unset），提示 API Key/Base URL 暂未在手机端编辑。只读横幅/校验错误/Toast 与其它设置页一致。
  - **测试/验证**：新增 `NativeWebSearchSettingsTest` 2 项（provider 列表解析/去重/本地化描述/固定标签/missing；count 1–50 与 maxUses ≥1 的空白/边界/越界/非法；billing 归一；方法 2 / 全量 **373 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（76 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：未实现 DeepSeek 服务端搜索的 API Key（凭据编辑）与 Base URL、DeepSeek API 的 searchBaseURL/searchApiKeyEnv/fetchBaseURL/fetchApiKeyEnv 高级覆盖字段（需在 Web 端配置）；计费方式选择器始终显示，Web 仅在明确选择 DeepSeek API 提供方时显示；description 只取 zh/en/首个本地化值；未订阅 `web/providers-changed` 与 connection reset 事件自动刷新（仅进入设置页/点击重试时加载）；无 Compose 页面/保存交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **计划卡片新增复制 Markdown 与全屏查看（2026-12-22，feat/plan-fullscreen-preview）**：上轮 `exit_plan_mode` 工具卡片已在展开区内联渲染计划，但长计划只能在 360dp 视口里滚动，且无法复制 Markdown 原文；本轮增加复制与全屏查看以对齐 Web PlanCard 的预览体验。
  - **卡片操作**：`NativeMobileChat.kt` 的 `ToolPlanCard` 标题行改为 Row：标题（weight 1）+「全屏查看」按钮 + `ChatCopyIconButton`（剪贴板写入 `AnnotatedString(plan)`，复制后图标短暂变 check）；保留 360dp 滚动 Markdown 预览与下方结果文本。
  - **全屏查看**：新增 `PlanFullScreenDialog`（`Dialog` full-width、decorFitsSystemWindows=false，背景 bgBase）：顶栏标题 + 复制按钮 + 关闭 X；下方可滚动 `MobileMarkdown(plan)` 展示完整计划；状态 `fullScreen` 按 plan 重置。
  - **验证**：既有 `NativeChatModelTest` 19 项通过；全量 Android **371 项**单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：全屏预览用固定上下 40dp 内边距，未使用系统安全区 insets（极端刘海/手势条设备可能贴边）；无分享/保存计划按钮；复制反馈只有图标 check，无 toast；全屏 Dialog 无 Compose 测试；长计划全屏 Markdown 性能未特别处理；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **计划工具卡片显示计划标题与 Markdown 预览（2026-12-22，feat/plan-tool-card）**：Plan 模式 `exit_plan_mode` 工具此前在聊天轨迹中被当作未知工具（标题「工具调用」，展开显示 raw JSON），审批弹窗虽然能看计划 detail，但通过后很难在对话里再次查看计划；本轮为该工具提供专用卡片。
  - **模型/摘要**：`NativeChatModel.kt` 将 `exit_plan_mode` 标题映射为「提交计划」；新增 `planMarkdownTitle(plan)`：取首个 `#` 标题，无标题时回退首个非空行（最多 120 字符），再回退「计划」；`toolSummaryBase` 对 exit_plan_mode 使用该标题。
  - **渲染**：`NativeMobileChat.kt` 的 `ToolDetailBody` 新增 `exit_plan_mode` 分支：读取 args.plan，非空时渲染 `ToolPlanCard`（标题 + 最大 360dp 带边框/选择器底色内垂直滚动的 `MobileMarkdown(plan, imageContext=null)` + 下方结果文本/错误红色，截断 2000 字符）；args 无 plan 时回退通用 JSON 输入/输出卡片。
  - **测试/验证**：`NativeChatModelTest` 新增 1 项（标题映射、summary 计划标题、H1/H2/无标题/空计划标题提取；方法 19 / 全量 **371 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：计划预览只在工具行展开后内联显示（Web 为可点击 PlanCard 打开侧栏/独立预览）；预览限高 360dp 内滚动但无复制/保存/分享；工具结果文本截断 2000 字符；无 # 标题的异常 plan 回退首行文本（Web 会拒绝该输入，Android 仍容错显示）；其它计划类工具仍走通用卡片；无 Compose 卡片测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **图片预览/灯箱新增保存到下载（2026-12-22，feat/image-preview-save）**：图片灯箱已有复制/分享，但用户无法直接把图片保存到系统可见下载位置；文件预览图片/SVG 同样只有复制/分享。本轮增加「保存」动作，把当前图片以 PNG 保存到 `Download/DSH Handheld`（旧系统为应用下载目录）。
  - **文件工具**：`NativeFileStore.kt` 新增 `saveImagePngToDownloads(context, bitmap, displayName)`：先 `writeImageToSharedCache` 生成 PNG，再复用 `saveToDownloads`，返回可展示路径或 null。
  - **灯箱/预览**：`ImageLightboxDialog` 新增可选 `onSave` 回调，HUD Row 加 `horizontalScroll` 并在复制/分享后显示「保存」；`ShareableImageLightboxDialog` 实现 onSave（IO 保存，Toast「已保存到 <位置>」/「保存图片失败」），聊天图片与 Markdown 图片灯箱自动获得。`ZoomableBitmapPreview` HUD 同样新增「保存」按钮（文件预览图片与 SVG 渲染位图共用），Toast 结果。
  - **测试/验证**：新增 `NativeImageDownloadTest`（Robolectric SDK28 + N graphics）1 项：2×2 蓝色 Bitmap 保存后路径以 `photo.png` 结尾、文件存在且非空；既有 `NativeImageShareTest` 2 项与 `NativeImageLightboxTest` 1 项通过；全量 **370 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：保存的是原始 Bitmap/SVG 渲染位图，不包含当前旋转/缩放；API 29+ 写 MediaStore Downloads、API 26–28 写 app 专属 Downloads 目录；只保存图片 PNG，不保存原始文件（文件更多菜单仍负责下载原文件）；系统 Toast 而非应用内 toast；缓存 PNG 不清理；强制 `.png`；HUD 按钮更多、依赖横向滚动；无 Compose HUD 按钮测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **图片文件/SVG 预览新增复制/分享（2026-12-22，feat/image-preview-share）**：聊天/Markdown 图片灯箱已有复制与分享，但文件预览中的独立图片（`ImagePreviewBody`）和 SVG 预览（`SvgPreviewBody`）仍只有缩放/旋转；本轮在它们的缩放 HUD 中加入复制与分享。
  - **UI**：`NativeFilePreviewRenderers.kt` 的 `ZoomableBitmapPreview` HUD 在「旋转」后新增「复制」「分享」文本按钮，并在 HUD Row 加入 `horizontalScroll(rememberScrollState())` 以适配窄屏；通过 `NativeFileStore.writeImageToSharedCache(context, bitmap, contentDescription)`（IO）生成 PNG，复制走 `copyImageToClipboard`、分享走系统 `share(..., "image/png")`，Toast 显示结果/失败；`ImagePreviewBody` 与 `SvgPreviewBody` 复用同一组件自动获得动作（SVG 导出的为当前渲染的 1080 宽位图）。
  - **验证**：既有 `NativeImageShareTest` 2 项与 `NativeImageLightboxTest` 1 项通过；全量 Android **369 项**单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：复制/分享导出的是原始 Bitmap/渲染位图，不包含预览当前旋转与缩放；SVG 以 1080 宽 PNG 导出；HTML 图片块仍无；系统 Toast 而非应用内 toast；缓存 PNG 不清理；强制 `.png`；无保存到相册/下载（仍可在文件更多菜单下载原文件）；无 Compose HUD 按钮测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **Markdown 图片灯箱支持复制/分享（2026-12-22，feat/markdown-image-share）**：上轮聊天图片灯箱加入复制/分享，但 Markdown 渲染里的图片灯箱（会话内 Markdown、文件预览 Markdown/HTML 图片）仍是旧 `ImageLightboxDialog` 调用，没有这些动作。本轮抽出共享包装并接入。
  - **组件复用**：`NativeChatComponents.kt` 新增 `ShareableImageLightboxDialog(bitmap, alt, loading, onDismiss)`：使用 `ImageBitmap.asAndroidBitmap()` 将当前图片以 PNG 写入 cache/shared（IO），复制到剪贴板或系统分享并 Toast 结果；`ImageLightboxDialog` 的可选 onCopy/onShare 保持不变；`ChatImageLightbox` 改为委托该包装（去掉重复逻辑）。
  - **接入点**：`NativeMobileChat.kt` 的 `markdownLightbox` 与 `NativeFilesScreens.kt` 的 `markdownLightbox`（文件预览 Markdown/HTML 图片）改用 `ShareableImageLightboxDialog`，因此这些灯箱也显示「复制」「分享」按钮。
  - **验证**：既有 `NativeImageShareTest` 2 项与 `NativeImageLightboxTest` 1 项通过；全量 Android **369 项**单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅聊天附件图片与 Markdown 图片灯箱可复制/分享；文件预览独立大图（ZoomableBitmapPreview）、SVG 预览、HTML 图片块仍无；无保存到相册/下载；系统 Toast 而非应用内 toast；缓存 PNG 不清理；强制 `.png` 与固定 PNG；不包含灯箱当前旋转/缩放；无 Compose 按钮交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **聊天图片灯箱新增复制/分享（2026-12-22，feat/chat-image-share-copy）**：手机端聊天里的图片灯箱此前只能缩放/旋转/关闭，无法把图片复制到剪贴板或通过系统分享发给其它应用；Web 图片有下载/复制等右键动作，Android 需要对应入口。本轮在灯箱 HUD 增加复制与分享。
  - **文件工具**：`NativeFileStore.kt` 新增 `imagePngFileName(raw)`（安全文件名 + 去扩展名强制 `.png`）与 `writeImageToSharedCache(context, bitmap, displayName)`（把 Bitmap 以 PNG 压缩写入 `cacheDir/shared` 供 FileProvider 授权；失败返回 null 并删除半成品）。
  - **灯箱/UI**：`ImageLightboxDialog` 新增可选 `onCopy`/`onShare` 回调，HUD 在「旋转」后按存在情况显示「复制」「分享」文本按钮（其它调用点未传时界面不变）；`ChatImageLightbox` 在图片加载后准备 PNG（IO 线程写入），复制走 `NativeFileStore.copyImageToClipboard(context, file, file.name)` 并 Toast「已复制图片/复制图片失败」，分享走 `NativeFileStore.share(context, file, file.name, "image/png")`，无分享目标时 Toast「没有可用的分享目标」。
  - **测试/验证**：新增 `NativeImageShareTest` 2 项（文件名 sanitize/强制 png/空名/`.jpg`/非法字符；Robolectric 4×4 红色 Bitmap 写入 shared 成功可解码、尺寸/颜色校验、同名覆盖同路径；全量 **369 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅聊天图片灯箱（`ChatImageLightbox`）有复制/分享，Markdown 图片灯箱、文件预览图片、SVG 预览等仍无；使用系统 Toast 而非应用内 toast；写入缓存的 PNG 不清理、复制内容依赖缓存文件；分享固定 PNG 并强制 `.png` 文件名（不保留原格式/文件名）；导出的是原始 Bitmap，不包含灯箱当前旋转/缩放；无「保存到相册/下载」入口；无 Compose 按钮交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **设置新增「执行限制」页（Agent 循环 + Shell）（2026-12-22，feat/execution-limits-settings）**：Web 插件配置页提供 Agent 循环（`agent-loop` 的 maxParallelToolCalls）与 Shell 沙盒（`bash-sandbox`/`pwsh-sandbox` 的 timeoutMs、maxOutputBytes）限制；Android 设置没有这些入口。本轮新增「执行限制」tab 覆盖常用数值限制。
  - **纯逻辑**：新增 `NativeExecutionSettings.kt`：`OptionalPositiveInt(value,valid)` 与 `parseOptionalPositiveInt(raw,min=1)`——空白=使用默认（valid/null），填写须为 ≥min 的十进制整数，0/负数/小数/非数字/溢出/非法文本 invalid；`NativeSettingsState` 新增 `optionalIntValue(ns,path)` 读取可选数值。
  - **设置页**：`SettingsTab` 新增 Execution（「执行限制」，terminal 图标），仅在 `agent-loop`、`bash-sandbox` 或 `pwsh-sandbox` 任一命名空间存在时显示，不可用自动回退账号页。新增 `ExecutionLimitsPage`：「Agent 循环」卡片配置 maxParallelToolCalls；「Bash/PowerShell 沙盒」卡片按 pwsh-sandbox 优先于 bash-sandbox 选择命名空间，配置 timeoutMs 与 maxOutputBytes；留空保存时写 unset 回退默认、填写时 set 整数；字段校验错误/说明/只读隐藏；每组独立放弃/保存（ExecutionSaveRow），通过 `writeChanges`（带 expectedRevision）保存并 toast 成功/失败。
  - **测试/验证**：新增 `NativeExecutionSettingsTest` 1 项（空白/正整数/边界 min=0/0/-1/小数/非数字/溢出；全量 **367 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（75 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：Shell 同时存在 pwsh/bash 时只显示 pwsh 命名空间，另一个需在 Web 端配置；Android 用独立 tab 而非 Web 的插件配置聚合页；仅实现 Agent 循环的 maxParallelToolCalls 与 Shell 两个字段，未覆盖 Web search providers/agent loop 其它配置；无最大/最小业务范围提示（仅 ≥1）；留空通过 unset 回退默认、无单独“恢复 schema 默认”按钮；无 Compose 页面/保存交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **子智能体模型选择设置（2026-12-22，feat/subagent-model-selection-settings）**：设置「子智能体」页上轮只实现运行限制；Web 的 `subagent-model-selection-settings` 命名空间还提供允许模型选择开关、允许模型列表与默认模型，Android 尚未覆盖。本轮补齐。
  - **纯逻辑**：`NativeSubagentSettings.kt` 新增 `SubagentModelRoute(provider,model)`、`SubagentModelSelection(enabled, allowedModels, defaultModel)`（`invalid = enabled && allowedModels.isEmpty()`）、`parseSubagentModelSelection(value)`（enabled、去重排序 allowedModels、可选 defaultModel，跳过空 provider/model）、`subagentModelRouteKey`、`sortedSubagentRoutes`、`toggleSubagentAllowedModel`（切换并保持排序）与 `subagentModelSelectionDirty`（允许模型按集合比较、忽略顺序）。
  - **设置页**：`NativeSettingsState` 新增 `writeChanges(ns, sets, unsets)`（一次 settings/mutate 写 set/unset 混合 ops，带 expectedRevision）；`SubagentPage` 新增「模型选择」卡片：开关「允许 Agent 为子智能体选择模型」、默认模型选择（现有 SelectDialog：与父 Agent 相同 / 模型目录 / 已保存但不可用路由）、启用时展开可勾选的「Agent 可选择的模型」（按 provider 分组，目录模型 + 已保存不可用模型，最多 240dp 内滚动，已授权数量提示）；启用但未选模型时显示错误并禁用保存；保存/放弃单独一组按钮，保存仅写有变化的 `enabled`/`allowedModels`/`defaultModel`（默认模型清空用 unset），toast 成功/失败。子智能体页可见性仍由两个命名空间任一存在决定。
  - **测试/验证**：`NativeSubagentSettingsTest` 新增 2 项（空/解析/enabled/allowed 排序去重/空 default/route key；invalid 规则、toggle 排序、dirty 集合比较；方法 4 / 全量 **366 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（74 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：默认模型不限制必须在允许模型列表中（与 Web 相同的候选来自目录/已保存路由，但行为自由度一致）；不允许在模型列表搜索/筛选，模型目录空时只能操作已保存路由；列表为 240dp 内嵌滚动；默认模型下拉不按 provider 分组显示；模型选择与运行限制各有独立保存按钮（非 Web 的整页原子保存）；Host 外部更新时本地草稿会随 hostSelection 重置（无冲突保留/提示）；无 Compose 页面/交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **设置新增「子智能体」页：运行限制（2026-12-22，feat/subagent-limits-settings）**：Web 设置包含子智能体页（`subagent` 命名空间的 maxDepth / maxActiveSubagents 与后续模型选择）；Android 设置此前只有账号/通用/模型/Agent 预设/AnySearch，无法调整递归深度与并行上限。本轮先加入运行限制配置。
  - **纯逻辑**：新增 `NativeSubagentSettings.kt`：`parseSubagentMaxDepth(raw)`（仅非负整数，0 禁用子智能体）、`parseSubagentMaxActive(raw)`（仅 ≥1 整数）、`subagentLimitsUpdates(currentDepth,currentActive,nextDepth,nextActive)`（只输出变化路径→值，maxDepth 在 maxActiveSubagents 之前）。
  - **设置页**：`NativeSettingsScreens.kt` 的 `SettingsTab` 新增 Subagent（「子智能体」，users 图标），仅在 `subagent` 或 `subagent-model-selection-settings` 命名空间存在时显示，不可用自动回退账号页；`NativeSettingsState` 新增原子 `writeSets(ns, updates)`（一次 settings/mutate 写多个 set ops，带 expectedRevision）。新增 `SubagentPage`：读取 Host 当前 maxDepth/maxActiveSubagents（缺省回退 1/8），两个数字输入 + 校验错误（0+ / 1+）、说明与只读/不可用状态；仅 dirty 且合法可保存，保存/放弃按钮；保存走 writeSets 并 toast 成功/失败。
  - **测试/验证**：新增 `NativeSubagentSettingsTest` 2 项（深度/并发的合法/非法/边界输入；只输出变化字段且顺序 maxDepth→maxActiveSubagents；全量 **364 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（74 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：子智能体模型选择（enabled / allowedModels / defaultModel 及模型目录选择）尚未实现，页面提示将在后续提供；`subagent` 命名空间缺失时隐藏页签；首次读取缺失值回退 1/8（非 schema 默认查询）；只支持十进制整数文本、无数字键盘选项；仅“放弃修改”恢复到 Host 值，无逐字段恢复 schema 默认；单工具 maxDepth 覆盖不展示；无 Compose 页面/保存交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **首页新会话输入草稿持久化（2026-12-22，feat/home-new-chat-draft）**：会话页输入框草稿已按会话持久化，但首页「探索未至之境」的新会话输入仍是纯内存状态；手机切到抽屉/后台或重启后，首页未发送内容会丢失。本轮给首页新会话输入加入同一草稿存储。
  - **存储**：`NativeComposerDraftStore.kt` 新增保留键 `NEW_CHAT_DRAFT_KEY = "__new_chat__"`（真实会话 id 不使用该形态）；复用现有 `load/save/hasDraft`（空文本删除键、空白 key 忽略）；抽屉草稿标记仅遍历会话列表 id，不会显示这条保留键。
  - **首页接入**：`NativeMobileUi.kt` 的 `MobileHeroScreen` 创建 `draftStore = remember(activity) { NativeComposerDraftStore(activity.applicationContext) }`，`text` 初值改为 `draftStore.load(NEW_CHAT_DRAFT_KEY)`；新增 `updateText(value)` 同时更新 state 与存储；`MobileComposer.onTextChange` 改用 `updateText`；创建会话并发送成功后 `updateText("")` 清空（原失败保留输入的行为不变）；附件选择仍不持久化。
  - **测试/验证**：`NativeComposerDraftStoreTest` 新增 1 项（保留键初始空/hasDraft false、保存后读取与 hasDraft true、同时保存会话草稿互不影响、清空保留键不影响会话草稿；方法 3 / 全量 **362 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅持久化首页文本；已选图片/文件附件、工作区/PTC/模型/权限选择不随草稿保存；草稿为单个保留键，不区分工作区/预设/模型组合；发送成功才清空，若创建会话后发送失败仍保留文本（重试会再次创建会话，沿用既有发送逻辑）；抽屉草稿标记不显示首页草稿；无长度/数量上限（仅一条）；明文私有 prefs；无 Compose UI 测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **移动端细节：问题卡片可滚动 + 会话链接跳过代码（2026-12-22，feat/mobile-detail-polish）**：上轮问题接管显示计划 detail 后，整个卡片不可滚动，极长问题/多选项可能在极小屏挤压输入区（已知限制）；另助手 Markdown 裸会话 URI 改写未跳过代码块，代码示例里的 `dsh-session:` 会被误转成链接。本轮一并修正。
  - **问题卡片**：`MobileQuestionTakeover` 外层 Column 改为 `heightIn(max = max(screenHeightDp * 0.62, 400dp))` + clip/背景/边框，内层新增 `verticalScroll` + 16dp padding；常规高度卡片在测试/小屏（470dp 测试屏→400dp 上限）仍完整显示，长内容在约 >645dp 高的屏幕按 62% 屏高滚动，输入区不被过度挤压；详情区自身 200dp 内滚动保留。
  - **会话链接规范化**：`NativeAtMentionCompletion.kt` 的 `normalizeSessionReferencesForMarkdown` 改为按行处理：识别 ```/~~~ 围栏代码块（开/闭同字符且长度≥、闭合行仅余空白才闭合）并整块跳过；普通行用反引号 run 扫描跳过行内代码 span，只对代码外片段做 canonical/裸 URI 转链接；canonical/非法 URI 行为不变。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 1 项（``` 围栏不变、~~~ 围栏不变、单/双反引号行内代码不变、代码外仍转换、混合段落；方法 12 / 全量 **361 项**）；既有 `NativeCardUiTest`（7 项）与 `NativeCardScreenshotTest`（2 项，golden 无变化）通过；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；Rust 未改。
  - **限制/后续**：问题卡片上限最小 400dp，在极矮屏幕（<400dp 高）仍可能超出屏高；卡片滚动与 detail 内部滚动为嵌套滚动，手势优先级由 Compose 决定；仅问题接管滚动，审批卡片未加；围栏/行内代码扫描为简化实现（行级围栏、未处理转义反引号、未闭合反引号按剩余为代码处理、代码内 `dsh-session:` 保持原样）；规范化统一用 `\n` 连接行；无新增卡片滚动 UI 测试；手机仍离线，第 84 轮起累计未安装。
- **模型 compat 常用开关（2026-12-22，feat/model-compat-quick-toggles）**：上轮模型高级参数弹窗支持 compat JSON 编辑，但手机端手动写 JSON 仍不便；本轮加入 8 个常用模型的 compat 布尔三态（默认/开/关）快捷开关，并与 JSON 文本框双向同步。
  - **纯逻辑**：`NativeCustomProvider.kt` 新增 `ModelCompatBooleanField` 与 `MODEL_COMPAT_BOOLEAN_FIELDS`（supportsStore、supportsDeveloperRole、supportsReasoningEffort、supportsUsageInStreaming、supportsFinishReason、supportsStrictMode、requiresToolResultName、requiresThinkingAsText）；`parseModelCompatObject(raw)`（空白=空对象、非法 JSON=null）；`modelCompatBooleanValue(raw,key)`（仅显式布尔返回，缺失/非布尔/非法=null）；`updateModelCompatBoolean(raw,key,value)`（true/false 设置、null 删除键、空白 key 不改、非法 JSON 返回 null）。
  - **UI**：`ModelAdvancedEditorSheet` 在 compat 输入下方新增「常用兼容项（默认 / 开 / 关）」；由 `draft.compatText` 解析当前对象，JSON 无法解析时显示错误并隐藏快捷开关；每个字段一行标签加三个 chip，选中态按「键不存在→默认、值==option→开/关」判断；点击通过 `updateModelCompatBoolean` 更新 `compatText` 并置 `compatTouched`，与上方 JSON 编辑器保持同步。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（非法/空白解析、缺失/非布尔/非法值读取、从空对象打开开关、保留其它字段、关闭、删除回退默认、非法 JSON/数组更新返回 null、字段名单数量与唯一性；方法 18 / 全量 **360 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅 8 个常用布尔字段有快捷开关，其余 compat 字段（枚举/数字/thinkingFormat/maxTokensField/chatTemplate 等）仍需 JSON 手写；非布尔现值在快捷行无选中态，点击会用布尔覆盖；JSON 非法时禁用快捷开关直到修正；快捷修改仍会重排/紧凑化整个 compat JSON（未知字段保留但格式丢失）；无 Compose 快捷开关交互测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **问题接管显示 detail 与计划全文预览（2026-12-22，feat/question-detail-plan-preview）**：Plan 模式的 `exit_plan_mode` 通过 user-questions 提问并附带完整计划 markdown 到 `detail` 字段（选项 Approve/Keep planning）；Android `MobileQuestionTakeover` 此前只显示 question/header/options，忽略 detail，用户无法在手机上看到计划内容就要审批。本轮显示 detail 并提供可折叠计划预览。
  - **UI**：`NativeMobileChat.kt` 的 `MobileQuestionTakeover` 读取 `q.detail`（trim 后非空才显示）：新增 `detailExpanded`（按 interaction.eventId+qid，默认展开）；标题行点击切换，`intent.kind == plan-review` 显示「计划内容」否则「详细说明」，右侧显示「收起/展开全文」；展开时在最大 200dp 的 `selector` 背景/边框容器内 `verticalScroll` 渲染 `MobileMarkdown(detailText, imageContext = null)`；位于 question 之后、options 之前。
  - **测试/验证**：新增 `NativeQuestionTakeoverTest`（Robolectric + Compose）1 项：以 plan-review 请求渲染 detail markdown（计划内容/Plan Title/Plan body line/收起），点击收起后正文消失并显示展开全文，再点击恢复；全量 **359 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：detail 对所有问题生效（非 plan 显示「详细说明」）；预览默认展开且限高 200dp 内滚动，整个接管卡片仍不可滚动（极长 question/选项在极小屏可能挤压输入区）；detail 中图片不加载（imageContext=null）；只显示当前页问题的 detail；无计划专用审批按钮/权限提示，仍复用通用选项提交；测试只覆盖 plan-review 展开/收起；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **模型高级参数支持 compat JSON 编辑（2026-12-22，feat/model-compat-json-editor）**：模型逐项高级编辑此前支持名称/容量/输入/推理档位，但 Web 的模型 `compat`（协议兼容开关）在手机上完全不可编辑，只能留在 Web 调整；本轮在高级参数弹窗加入 compat JSON 编辑，可完整查看/修改任意字段。
  - **模型字段**：`ModelAdvancedFields` 新增 `compatJson: String?`（null=不修改原值、空串=移除 compat、非空=整体写回 JSON 对象）；`applyModelAdvancedFields` 增加 compat 分支（非法 JSON 忽略不写，编辑器会先校验）；`modelAdvancedFromItem` 读取节点 `compat` 对象并转成字符串，未触碰时保持。既有 `ModelAdvancedFields` 调用与 modelOverrides 残留 compat 行为不变。
  - **编辑弹窗**：`ModelAdvancedDraft` 新增 `compatText/compatTouched`；`toDraft` 把初始 compat 格式化为 2 空格 JSON（失败保留原文）或空串；新增多行输入「兼容性 compat（JSON 对象，可选；留空移除并回退协议默认）」与说明；`applyEdits` 中未触碰沿用初始 `compatJson`，空白输出空串，否则 `JSONObject` 校验失败时选回该模型并显示「模型 X：compat 必须是 JSON 对象…」，成功后输出紧凑 JSON；顶部说明更新为 compat 可编辑。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（读取 compat、写名称时保留 compat、整体替换 compat JSON、compatJson=null 保持、空白移除、非法 JSON 不破坏、modelOverrides 中 compat 保留；方法 17 / 全量 **358 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：手机端为 JSON 文本编辑而非 Web 的逐字段开关/下拉（无字段名校验、自动补全、枚举提示或按协议隐藏不适配字段）；修改 compat 会整体替换该模型 compat 对象（未包含的原有字段会丢失，需自行保留）；非法 JSON 由编辑器拦截，非法类型/未知字段不做语义校验（交给 Host/协议）；catalog 模型为 modelOverrides 时初始 compat 来自覆盖对象，列表模式/新模型为空；多行 JSON 在窄屏滚动编辑体验有限；无 UI/Compose 校验测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **助手 Markdown 会话引用可点击（2026-12-22，feat/assistant-session-reference-links）**：上轮用户气泡中的会话引用已可点击打开目标会话，但助手消息里的 `@[label](dsh-session:…)` 仍走默认 URI 打开（无处理器）且裸 `dsh-session:…` 只是普通文本；本轮让助手 Markdown 中的会话引用也通过同一导航回调处理。
  - **纯逻辑**：`NativeAtMentionCompletion.kt` 新增 `normalizeSessionReferencesForMarkdown(text)`：canonical `@[label](dsh-session:…)` 保持原样，裸 canonical `dsh-session:…` 转为 `[sessionId](dsh-session:…)` 供 Markdown 渲染链接，非法/非 canonical 引用保持原样，无 dsh-session 快速返回。
  - **渲染与导航**：`NativeMobileChat.kt` 的 `ChatAssistantRow` 新增 `onOpenSessionRef` 参数；`UriHandler` 现在依次处理 `dsh-file:` 文件提及、`dsh-session:` 会话引用（`decodeCanonicalSessionReferenceUri`）与默认打开；`displayText = normalizeSessionReferencesForMarkdown(rewriteMarkdownFileMentions(row.text, mentionPaths))`；只要存在文件提及回调或会话引用回调就提供自定义 UriHandler（不再要求 mentionPaths 非空）。列表现有助手行、流式助手行与待插入用户消息行（pending steer）均传入 `onOpenSessionRef = onOpenSessionReference`。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 1 项（裸 URI→`[s1](dsh-session:…)`、canonical 原样保留、canonical+裸混合、非法 URI 原样、普通文本/dsh-file 快速路径；方法 11 / 全量 **357 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：bare URI 正则替换未跳过代码块/行内代码（代码里出现裸 `dsh-session:` 也会被改写，canonical markdown 链接不改）；仅助手 Markdown 与用户气泡处理，复制/队列原文/通知/日志仍原样；走本地 `openSessionReference`（依赖 loadSessions 命中，否则 refresh+toast）；无引用预览/卡片；无 Compose 点击测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **用户消息会话引用可点击跳转（2026-12-22，feat/clickable-session-references）**：上轮把用户气泡里的 `@[label](dsh-session:…)` 显示为可读 `@label`，但仍只是纯文本；本轮在气泡内把 canonical 会话引用渲染为可点击链接，点击打开目标会话，进一步对齐 Web 引用交互。
  - **纯逻辑**：`NativeAtMentionCompletion.kt` 新增 `ReadableSessionReferenceSegment(text, sessionId?)` 与 `readableSessionReferenceSegments(text)`：canonical markdown 与裸 `dsh-session:` URI 拆成带目标 sessionId 的引用片段，其余文本合并为普通片段；非法/非 canonical 引用保留原文；无引用时返回单个普通片段。既有 `readableSessionReferenceText` 改为拼接 segments，输出与上轮一致。
  - **气泡与跳转**：`NativeMobileChat.kt` 的 `ChatUserRow` 新增 `onOpenSessionRef`，用 `buildAnnotatedString` 把引用片段渲染为 `LinkAnnotation.Url`（`dsh-open-session:<Uri.encode(sessionId)>`、accent 下划线，interaction listener 直接回调），普通片段原样 append；`NativeMobileChatScreen` 新增 `onOpenSessionReference` 参数，调用处传 `onOpenSessionRef`。`NativeMobileUi.kt` 新增 `openSessionReference(sessionId)`：IO 读取 `loadSessions(includeSubagents = true)`，命中后更新 sessions 并 `selectSession(item)`；未命中则 `refresh()` 并 toast「未找到该会话，可能已删除或尚未加载」。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 1 项（markdown 引用目标/顺序、裸 URI、多个引用、非法引用保持普通片段、无引用单片段；方法 10 / 全量 **356 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅用户气泡中的会话引用可点击；复制按钮仍复制原始 canonical 文本；跳转依赖 `loadSessions` 能列出目标会话，归档/已删除/尚未加载时走 refresh+toast；无返回栈/深链/活动会话高亮处理差异；无引用卡片或跳转前预览；链接仅有下划线 accent 样式、无长按菜单；无 Compose 点击交互测试（仅纯片段测试）；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **会话抽屉显示草稿标记（2026-12-22，feat/drawer-draft-indicator）**：输入框草稿按会话持久化后，会话列表中无法看出哪些会话有未发送内容；本轮在抽屉会话行增加「草稿」标记，方便手机端找回未发送文字。
  - **存储接口**：`NativeComposerDraftStore.kt` 新增 `hasDraft(sessionId)`（sessionId 非空白且 `load` 文本非空白）；`NativeComposerDraftStoreTest` 新增 1 项（空/空白 id false、保存后 true、其他会话 false、清空后 false；该类方法 2 / 全量 **355 项**）。
  - **抽屉 UI**：`NativeSessionDrawer.kt` 在抽屉组合时创建 `draftStore = remember(context) { NativeComposerDraftStore(context) }`，`draftIds = remember(draftStore, sessions)` 按当前会话列表过滤有草稿的 sessionId 集合；`DrawerSessionRow` 新增 `hasDraft` 参数，在标题后、未读点前渲染 accent 色「草稿」小标签（accent 12% 背景、圆角 5dp、10sp）；调用处传 `hasDraft = entry.item.sessionId in draftIds`。
  - **验证**：全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：「草稿」仅基于输入框文本，不表示附件/模型等选择；`draftIds` 在抽屉打开时计算一次（抽屉打开期间无输入变化，关闭后重新打开刷新）；为每个会话各读一次 SharedPreferences（N 次），无错误处理/缓存；空会话（blank）在抽屉中按既有逻辑通常不显示；无草稿预览/字数；无 Compose 抽屉行测试（仅 store hasDraft 单测）；无跨端同步；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **朗读回答：AudioFocus 与分块错误清理（2026-12-22，feat/read-aloud-audio-focus）**：上轮 TTS 仍未申请音频焦点（会与音乐/视频同时播放且不 duck），且中间分块 onError 只处理最后一块的 utteranceId，可能显示“仍在朗读”却不清理状态。本轮补齐。
  - **AudioFocus**：`NativeMobileChat.kt` 新增 `audioManager = context.getSystemService(AUDIO_SERVICE)` 与 `AudioFocusRequest`（`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` + USAGE_MEDIA/CONTENT_TYPE_SPEECH 音频属性，不接受延迟焦点）；开始朗读前请求焦点，未获 GRANTED 则 toast「无法获取音频焦点，暂不能朗读」并返回；主动停止、最后一块正常完成、启动失败和 dispose 时 abandon。焦点变化监听在 LOSS / LOSS_TRANSIENT 时主线程停止引擎并清空 readingAloudKey/FinalId（不自动续播）。
  - **分块错误清理**：`UtteranceProgressListener.onError` 改为：任何以当前 active `readingAloudKey + "#"` 开头的 utteranceId 都会 stop 引擎、清空 active/FinalId 并 abandon 焦点（不再只匹配最后一块）；onDone 仍只在最后一块完成时清理并 abandon；正常切换朗读时先请求焦点再 QUEUE_FLUSH。
  - **测试/验证**：本轮为 AudioManager/TextToSpeech 运行时行为改动，未新增纯逻辑测试（分块/标记清洗纯逻辑沿用上轮 `NativeReadAloudTest` 3 项）；全量 Android **354 项**单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：焦点仅申请 TRANSIENT_MAY_DUCK，DUCK 不调低自身音量；失去焦点直接停止而非暂停/恢复；焦点变化回调与 onClick 存在并发时序；`audioManager==null` 时跳过焦点仍尝试播放；未申请后台播放/前台服务/通知控制；无 AudioFocus/朗读真机或 Robolectric 测试；手机仍离线，第 84 轮起累计未安装。
- **朗读回答增强：长文本分块、音频属性与语言回退、生命周期防护（2026-12-22，feat/read-aloud-chunking）**：上轮 TTS 只把全文截断到 4000 字符后一次性朗读，长回复后半段会被丢弃；且未设置音频属性、语言仅尝试设备默认、初始化回调可能在销毁后写入状态。本轮增强朗读稳定性与覆盖范围。
  - **纯逻辑**：`NativeReadAloud.kt` 新增 `splitSpeechChunks(text, maxChars=3500)`：trim 后按窗口内最后的句末标点（。！？；.!?;）/换行/空格优先切分，块后跳过空白，保证每块不超过 maxChars；空文本或 maxChars<=0 返回空列表。
  - **TTS 播放**：`NativeMobileChat.kt` 的 `toggleReadAloud` 先生成 `stripMarkdownForSpeech(tail.text, maxChars=60_000)` 再按 3500 字符分块；首块 `QUEUE_FLUSH`、后续 `QUEUE_ADD`，utteranceId=`<baseKey>#<index>#<n>`；新增 `readingAloudFinalId` 仅当最后一块 onDone/onError 或主动停止时清空 `readingAloudKey`（旧回调不会清掉新朗读）；任一分块启动失败则 stop 引擎并 toast；继续使用 `QUEUE_FLUSH` 新朗读时旧队列被清空。
  - **音频/语言/初始化**：创建引擎后 `setAudioAttributes(USAGE_MEDIA + CONTENT_TYPE_SPEECH)`；就绪后按设备默认 locale → `zh-CN` → `en-US` 依次尝试，任一可用即置 `readAloudLanguageOk`，全部不可用才提示；TextToSpeech 初始化回调经主线程 Handler 并仅在 `readAloudEngine === engineRef` 时更新 `readAloudReady`，dispose 清空引用避免销毁后状态写入。
  - **测试/验证**：`NativeReadAloudTest` 新增 1 项（句末标点切分、换行切分、超长无标点 9000 字符按 3900 切成 3 块且总长不变、空白文本/maxChars 0 返回空、短文本不切；方法 3 / 全量 **354 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：未申请 AudioFocus（无 duck/暂停其它音频）与后台/通知控制；中间分块 onError 不会主动清空 active 状态（只处理最后一块的完成/错误，极端分块失败可能显示仍在朗读直到用户再点停止）；超过 60_000 字符的清洗后文本仍截断；分块以标点/换行/空格切分，无标点长文本按硬上限切；仍只朗读已完成 Turn 的最终回复；无语言/音色/语速界面；无 Compose/TTS 真机测试；手机仍离线，第 84 轮起累计未安装。
- **朗读回答（TTS）（2026-12-22，feat/read-aloud-tts）**：Web 端包含 read-aloud 插件，Android 聊天页此前没有任何朗读入口。本轮在已完成轮次的尾操作行新增「朗读回答」按钮，使用系统 TextToSpeech 朗读助手最终回复。
  - **纯逻辑**：新增 `NativeReadAloud.kt`：`stripMarkdownForSpeech(markdown, maxChars=4000)` 去除围栏代码块（```/~~~ 不朗读代码）、HTML 标签、图片/链接 URL 保留 alt 与 label、标题/引用/任务列表/无序与有序列表标记、强调符号与行内反引号、表格竖线与分隔行，折叠空白/空行后按 maxChars 截断（空文本/max<=0 返回空）；`readAloudUtteranceId(sessionId,turn,anchorRowKey)` 生成唯一 utteranceId，避免旧朗读 onDone 清掉新状态。
  - **TTS 生命周期与按钮**：`NativeMobileChat.kt` 在 `DisposableEffect(context)` 创建系统 `TextToSpeech` 并在 dispose 时 stop/shutdown；`UtteranceProgressListener` 的 onDone/onError 经主线程 Handler 仅在 utteranceId 匹配时清空 `readingAloudKey`；就绪后 `setLanguage(Locale.getDefault())` 并检查 LANG_MISSING_DATA/LANG_NOT_SUPPORTED 置 `readAloudLanguageOk`，语速 1.05；`toggleReadAloud(tail)`：再次点击同轮按钮则停止，引擎未就绪/不支持语言/无可朗读文本/启动失败给出 toast；正常以 `QUEUE_FLUSH` 与 utteranceId 朗读并记录 active key。新增 `lucide_ic_volume_2` 图标；`ChatTurnActionsRow` 增加可选 `readAloudActive`/`onToggleReadAloud` 参数，在分支按钮后渲染扬声器按钮（active 高亮 accent，contentDescription 朗读回答/停止朗读）。
  - **测试/验证**：新增 `NativeReadAloudTest` 2 项（标题/强调/列表/任务/链接图片/引用/围栏与波浪代码块/行内代码/表格/HTML/空文本；maxChars 3/0/-1 与 utteranceId 唯一性；全量 **353 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（73 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：朗读只覆盖已完成 Turn 的最终回复（不读流式/用户/思考/工具/代码块），用系统引擎与设备默认语言，无音色/语速/语言选择；无语音引擎或不支持当前语言时 toast，代码块跳过；HTML 实体未解码（如 `&amp;` 可能按字面读）、单下划线强调保留、URL 丢弃；4000 字符截断且无分块续读；无音频焦点/AudioAttributes/后台播放/通知控制；TTS 初始化回调与生命周期边界（销毁后回调）未完全防护；无 Compose 按钮/真机朗读验证；手机仍离线，第 84 轮起累计未安装。
- **用户消息中的会话引用可读化（2026-12-22，feat/readable-session-mentions）**：`@` 会话引用插入文本后，发送出的用户消息在 Android 聊天页仍以原始 `@[label](dsh-session:…)` 显示；Web 端通过 `parseSessionReferenceText` 归一化为 `@label`。本轮对齐展示文本。
  - **纯逻辑**：`NativeAtMentionCompletion.kt` 新增 `decodeCanonicalSessionReferenceUri(uri)`（校验 `dsh-session:` 前缀、base64url 字符集、可解码、JSON 为字符串并重新编码等价，否则 null）；新增 `readableSessionReferenceText(text)`：正则同时匹配 `@[label](dsh-session:uri)` 与裸 `dsh-session:[A-Za-z0-9_-]+`，canonical 引用替换为 `@label`/`@sessionId`，label 反斜杠反转义；非法/非 canonical 引用保留原文本不抛出；空 label 与 Web 一样输出 `@`。
  - **渲染接入**：`NativeMobileChat.kt` 的 `ChatUserRow` 显示文本改为 `readableSessionReferenceText(row.text)`，气泡排版/颜色不变；复制按钮仍复制原始 `row.text`（保留 canonical mention）；助手 Markdown、文件提及重写与其它行类型不变。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 1 项（canonical 解码 s1/session_abc-1、非法 base64/非 canonical/错 scheme 返回 null；markdown 引用、转义 label `a\]b\\c`→`a]b\c`、多个引用、裸 URI、空 label、malformed 保留原文、无引用快速返回；方法 9 / 全量 **351 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（72 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅用户气泡显示文本归一化；复制仍为原始 canonical 文本，编辑队列/通知/摘要/助手行仍是原始文本，未做引用卡片/可点击跳转等 Web 展示；非法引用保留原文而非像 Web parser 抛错；裸 URI 正则只匹配合法字符前缀（如带 `=` 后缀的 `dsh-session:InMxIg==` 会把合法前缀转为 `@s1==`）；空 label 输出 `@`；未验证 Host session-reference 上下文快照；无 Compose ChatUserRow 测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **@ 补全优先走 Web 同款引用 RPC（2026-12-22，feat/reference-rpc-completion）**：前两轮 @ 补全用 `workspaceFiles/search` 与 `loadSessions` 近似文件/会话候选，缺少 Web 的 `fileReferences/list` 与 `sessionReferenceResolver/candidates` 语义（目录 kind、canonical mention、displayTitle、Host 排序/限额）。本轮在保留回退的前提下优先调用这两个 Host Remote。
  - **纯逻辑**：`NativeAtMentionCompletion.kt` 为 `SessionMentionCandidate` 增加可选 `mention`；新增 `isCanonicalSessionMention`（校验 `@[`+`](dsh-session:`+`)` 且无换行）；`applySessionMentionSelection` 优先直接使用 Host 返回的 canonical mention，异常时回退本地编码；新增 `parseFileReferenceCandidates(raw, limit=20)`（直接数组或 `{value:[...]}`，`kind` 仅 directory/file，去重/截断；非法返回 null 供回退、空数组返回空列表）与 `parseSessionReferenceCandidates(raw, currentSessionId, limit=10)`（`displayTitle` 优先 label、压缩空白、排除当前会话/空 id、保留 canonical mention、去重/截断；非法返回 null）。
  - **聊天接入**：`NativeMobileChat.kt` 的 @ 防抖块以 `{agentId: currentSessionId, query}` 组装参数：先 `rpcRaw("fileReferences/list")`，解析成功（含空结果）即使用，失败/非法才回退 `searchWorkspaceFiles` 且此时才置「搜索工作区文件失败」；会话先 `rpcRaw("sessionReferenceResolver/candidates")`，成功（含空结果）即使用，失败/非法才回退 `loadSessions(includeSubagents=true)` + `filterSessionMentionCandidates`；`pickSessionMention` 传入 Host mention。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 2 项并扩展替换用例（直接文件数组/`{value}`/kind 过滤/limit/非法 JSON；session displayTitle/mention/排除自身/去重/limit/无效 mention/非法 JSON；canonical mention 优先与非法 mention 回退）；方法 8 / 全量 **350 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（72 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：RPC 参数按 Host wire schema 推断为 `{agentId, query}`，尚未在 live Host 验证；RPC 失败/解析非法时静默回退，不提示已降级；直连返回空数组被视为权威（即使文件系统有匹配也不再回退搜索）；`fileReferences/list` 路径/kind 形态按当前 Host 类型假设，未验证其他 provider；session 候选仅按返回顺序与 displayTitle/label 展示，忽略 `sameWorkspace`/`cwd`/`createdAt` 的额外 UI 展示；`@[label](dsh-session:...)` 上下文快照仍依赖 Host resolver 启用与实际准备；文件/会话搜索与回退仍在同一 IO 块串行；无 Compose 面板测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **输入框 @ 会话引用补全（2026-12-22，feat/session-mention-autocomplete）**：Web 统一的 @ 引用同时支持文件与对话（会话引用为 `@[label](dsh-session:<base64url(JSON(id))>)`）；上轮 Android 只完成 @ 文件/目录补全。本轮在同一 @ 面板加入当前会话列表的会话候选与 Web 同格式的会话引用文本。
  - **纯逻辑**：`NativeAtMentionCompletion.kt` 新增 `SessionMentionCandidate(sessionId,label,title)`；`formatSessionReferenceMention(sessionId,label)` 按 Web grammar 生成 `@[label](dsh-session:<base64url(JSON(sessionId))>)`（label 压缩空白、转义 `\\`/`]`、空 label 回退 sessionId）；`applySessionMentionSelection` 替换尾部活动 @ token（后补空格结束引用）；`filterSessionMentionCandidates` 从会话列表排除当前会话与空 id，按 title/sessionId/cwd/workingDirectory 不区分大小写子串匹配，保持传入顺序并截断 limit=10，空查询返回空。
  - **聊天接入**：`NativeMobileChat.kt` 新增 `sessionMentionResults`；@ 防抖 LaunchedEffect 在同一 IO 块内先查 `searchWorkspaceFiles` 再 `activity.loadSessions(includeSubagents = true)`（失败静默）并过滤会话；无 token/空白查询时清空；`pickSessionMention` 替换输入并清结果，`pickFileMention` 同步清会话结果；`FileMentionPanel` 标题改为「引用文件 / 对话」，新增「对话」分组与 `SessionMentionRow`（消息图标、label 省略、「对话」标签），文件搜索失败时可同时显示会话结果，无匹配文案涵盖文件/对话，最大高度 280dp。
  - **测试/验证**：`NativeAtMentionCompletionTest` 新增 3 项（基准/特殊字符/空白 label 的 canonical URI 编码；尾部未引号与引号 token 替换及非法输入；排除自身/空查询/title/id/cwd 匹配/limit）；全量 **348 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（72 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：会话候选来自 `loadSessions(includeSubagents=true)` 的更新时间顺序列表，未调用专用 `sessionReferenceResolver/candidates` RPC（无 CWD 亲和排序、同工作区标记、subagent creation label、title 模糊排名与分页）；每次 @ 查询都读取会话列表（最多显示 10 条）；会话列表读取失败静默为空；`@[label](dsh-session:...)` 仅在格式上对齐 Web，未验证当前 Host 是否启用 session-reference resolver 或实际引用上下文快照；仍只支持输入末尾 token/不能编辑中间；无 Compose 面板测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **输入框 @ 文件引用补全（2026-12-22，feat/file-mention-autocomplete）**：Web 端输入 `@` 时可搜索并引用工作区文件（`@path` / `@"path with spaces"`）；Android 输入框此前只能展示/重写已有文件引用，没有补全入口。本轮在聊天页加入 @ 触发的工作区文件搜索面板，输出 Host 可识别的纯文本 @ 引用。
  - **纯逻辑**：新增 `NativeAtMentionCompletion.kt`（不改动已有的 `NativeFileMentions.kt` 文件提及渲染）：`ActiveFileMention(start/query/quoted)` 与 `activeFileMention(text)` 仅识别文本尾部活动 token（未加空格的 `@`、`@query` 或未闭合 `@"query`；忽略 email、`@[...]` 会话引用、尾随空格与闭合引号）；`formatFileMention(path,type)`（路径 trim、拒空/引号/换行；目录尾 `/`；含空白用 `@"..."`，目录保留开引号）；`applyFileMentionSelection` 替换尾部 token（文件后补空格、目录不补空格继续筛选）；`parseFileMentionCandidates(raw, limit=20)` 解析 `matches`（去重、跳过空路径/含引号/other，directory/file）。
  - **聊天接入**：`NativeMobileChat.kt` 新增按会话 `mentionResults/mentionLoading/mentionError`、`mentionToken = remember(input) { activeFileMention(input) }`；`LaunchedEffect` 在无 token/ slash 指令面板活跃时清空状态，空查询显示提示，否则 180ms 防抖后 IO 调 `searchWorkspaceFiles(sessionId, query, "[]", includeHidden=false, respectGitignore=true)` 并解析；`pickFileMention` 替换输入并清结果；`FileMentionPanel` 在 GoalDock 上方显示（标题「引用文件」、加载指示、错误/提示/无匹配文案、最多 20 条、232dp 内滚动、文件/目录图标与路径省略、目录标签）；占位符新增「@ 引用文件」。
  - **测试/验证**：新增 `NativeAtMentionCompletionTest` 3 项（尾部 token 边界含 email/闭引号/会话引用、格式与替换含空格文件/目录、候选去重过滤截断与异常 JSON；全量 **345 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（72 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只完成 `@` 文件/目录（未实现会话引用 `@[label](dsh-session:...)` 或单独 `fileReferences/list`）；只支持输入末尾的 token，不能编辑中间位置补全；空查询不发请求，需至少输入 1 个字符；搜索固定 includeHidden=false/respectGitignore=true，未接文件搜索设置；最多 20 条、无高亮匹配；搜索失败仅内联错误无重试按钮；审批/提问接管或 slash 面板显示时隐藏；目录选中保留开引号/斜杠继续搜索依赖 search 语义；发送后依赖 Host file-reference prompt，未验证智能体实际读取；无 Compose 面板测试；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **PDF 预览 HUD：窄屏横向滚动与「清除高亮」（2026-12-22，feat/pdf-hud-clear-highlight）**：PDF 底部 HUD 依次有 −/%/+、适应宽度、搜索、复制本页、页码等控件，窄屏手机可能把右侧按钮挤出可见区域；搜索跳转后的黄色高亮也只能通过重新打开搜索弹窗清除。本轮补上 HUD 横向滑动与显式清除高亮。
  - **布局**：`PdfPreviewBody` 新增 `hudScroll = rememberScrollState()`，底部 HUD Row 在 border 后、padding 前加入 `horizontalScroll(hudScroll)`，使所有控件在小屏可横向滑动查看；原有缩放/适应宽度/搜索/复制本页/页码点击行为不变。
  - **高亮清除**：在「适应宽度」与「搜索」之间，当 `highlightPage != null || highlightQuery.isNotBlank()` 时显示「清除高亮」按钮，点击清空 `highlightPage`、`highlightQuery` 与 `highlightRects`（不再高亮当前/目标页）；搜索按钮仍保持打开弹窗前清空高亮；`PdfTextSearchDialog.onJump` 设置高亮逻辑不变。
  - **测试/验证**：本轮为 PDF HUD Compose 状态/布局改动，未新增纯逻辑测试（高亮状态与 PDF 文档实例绑定）；全量 Android **342 项**单测、Roborazzi verify、assembleDebug、comments check（71 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：窄屏下 HUD 右侧控件需要横向滑动才能看到（无自动换行/两行布局）；「清除高亮」只在有高亮或查询时显示；高亮不跨会话/文件保留，也不随页面滚动自动清除；无 Compose 测试覆盖 HUD 滑动/清除交互；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **输入框草稿按会话持久化（2026-12-22，feat/composer-draft-persistence）**：聊天输入框此前用 `remember(session.sessionId)` 保存文字，切换会话或重启 App 后未发送的草稿会丢失；本轮加入按会话的 SharedPreferences 草稿存储，让切会话/重启后仍能继续输入。
  - **存储**：新增 `NativeComposerDraftStore`（SharedPreferences `dsh-composer-drafts`，key `draft:<sessionId>`）：`load` 空/不存在返回空串，`save` 空文本移除键、非空写入，`clear` 即 save 空串，空 sessionId 忽略；每次使用 `apply()`。
  - **接入**：`NativeMobileChat.kt` 用 `remember(activity) { NativeComposerDraftStore(activity.applicationContext) }`；`input` 初值改为 `composerDrafts.load(session.sessionId)`；新增局部 `updateInput(value)` 同时更新 state 与存储，并替换全部输入变更路径：选择带参数命令的 token 插入、命令成功后按 clearDraft 清空、`/feedback` 清空、普通命令成功清空、发送 prompt 成功后清空、`MobileComposer.onTextChange`；附件/模型/权限等状态保持原样。
  - **测试/验证**：新增 `NativeComposerDraftStoreTest`（Robolectric）1 项（初始空、保存两个会话、新实例读取、覆盖、clear 移除 prefs key、空 sessionId 忽略、空文本移除、最终 prefs 为空；全量 **342 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check（71 个 Kotlin 文件）、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅持久化输入框文本；已选图片/文件附件、模型/权限/推理档位、PTC 模式等不持久化；会话归档/删除后草稿仍保留且无自动过期；无每会话长度/数量上限（SharedPreferences 可能增长）；每次按键 `apply` 写入（磁盘批量异步）；明文存于 App 私有 prefs；草稿在发送/指令成功时清空，失败保留；未做 Compose 切换会话/重启 UI 自动化验证（仅 store 单测）；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：隐藏语义补全（visibility/表格行/summary/body）（2026-12-22，feat/html-hidden-edges）**：上轮加入 hidden/display:none 后，CSS `visibility:hidden`、隐藏表格行 `<tr hidden>`、隐藏的 summary 以及 body 整体隐藏仍未跳过；本轮补齐这些边界。
  - **解析/渲染**：`HtmlInlineStyle` 的 `visibility: hidden|collapse` 也设 `hidden=true`（visible/inherit 不设）；`HtmlTable` 跳过隐藏 `<tr>`（hidden 属性或 style.hidden）；`HtmlDetailsBlock` 的 summary 选择条件增加非隐藏（hidden 属性或 style.hidden），隐藏 summary 不再作为标题行；`HtmlPreviewBody` 计算 bodyHidden（body 自身 hidden 属性或 style.hidden，含 `<style>body{display:none}</style>` 经 CSS 应用后的 style），为真时显示「空页面」而不渲染内容。
  - **测试/验证**：`HtmlInlineStyleTest` 新增 1 项（visibility hidden/COLLAPSE/visible/inherit 与带其它声明）；`NativeFilePreviewRenderersTest` 新增 2 项（Compose：隐藏 tr、hidden 属性 summary、visibility:hidden summary 不显示，可见行与两个 details 正文仍显示；`body { display:none }` 显示「空页面」并隐藏正文；该类方法 19 / 全量 **341 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：`visibility:hidden` 跳过整个子树，子元素 `visibility:visible` 不能覆盖（与浏览器不同）；`collapse` 同 hidden 处理；隐藏 summary 后若 details 无可见 summary，其正文直接渲染（无折叠头）；HTML 白名单不保留 body 标签，body hidden 属性可能被 Jsoup 丢弃，仅 CSS body display:none 生效（仍不完整）；仍不支持 opacity:0/CSS 动态级联/JS；无视觉 golden 断言；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：`hidden` 属性与 `display:none` 隐藏（2026-12-22，feat/html-hidden-display）**：HTML 预览此前忽略元素的 `hidden` 属性与 `style="display:none"`，文档中用于条件隐藏（如非打印/交互草稿/模板）的内容会直接显示；本轮按隐藏语义跳过渲染。
  - **模型/白名单**：`HtmlInlineStyle` 新增 `hidden`（默认 false）；`mergeHtmlInlineStyle` 取 base.hidden OR overlay.hidden；`parseHtmlStyleAttribute` 增加 `display: none`（大小写/空白归一后比较）设 hidden；`htmlInlineStyleHasSpan` 不因 hidden 单独压 span；`htmlSafelist()` 在 `:all` 属性中保留 `hidden`。
  - **渲染跳过**：`htmlInline` 对隐藏元素/子树直接 return（不输出文字）；`HtmlBlock` 顶部遇到 `hidden` 属性或 style.hidden 直接 return（覆盖标题/段落/代码块/blockquote/列表/表格/details/div 等块级）；`ul/ol` 的 `li` 隐藏跳过；`HtmlTable` 单元格隐藏则留空不渲染内容。
  - **测试/验证**：`HtmlInlineStyleTest` 新增 1 项（display none/大小写/带其它声明为 hidden，block/inline/无 display 为 false；merge hidden OR；hidden 不算 span）；`NativeFilePreviewRenderersTest` 新增 2 项（Compose：style display:none 段落、hidden 属性段落、行内 hidden span、隐藏表格单元格与 li 均不显示，可见段落/Before/After/单元格/列表项保留；sanitizer 保留 `div hidden` 属性与 `display:none` 样式）；全量 **338 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅识别精确 `display: none`；不支持 `visibility:hidden`/`opacity:0`/legacy `hidden` 取值；非 hidden 的 display 值忽略；仅对已覆盖的块/行内/li/td 生效（`<tr hidden>`、`<summary>` 自身 hidden、`<body hidden>` 尚未跳过）；隐藏不参与 CSS 级联中的继承（父隐藏仍会跳过子树）；无动态显隐/JS；无视觉 golden 断言；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：`font-family` 等宽族与 `letter-spacing`（2026-12-22，feat/html-font-monospace）**：HTML 内联样式此前不解析 `font-family` 与 `letter-spacing`，`<span style="font-family: monospace">` 或带字距的标题/标签样式会被忽略；本轮补齐这两类常见声明。
  - **样式模型/解析**：`HtmlInlineStyle` 新增 `monospace`（默认 false）与 `letterSpacingSp`；`htmlInlineStyleHasSpan` 与 `mergeHtmlInlineStyle` 纳入（等宽 OR、字距 overlay 覆盖 base）；新增 `isMonospaceFontFamily(raw)`（检测 monospace/mono/courier/consolas/menlo/monaco/source code/fira code/ui-monospace/dejavu sans mono 等子串）与 `parseCssLetterSpacingSp(raw, fontSizeSp)`（支持 px/pt/sp/em/rem 与无单位 0，`em` 相对当前字号，`rem` 相对 16sp，`normal`/未知单位返回 null，结果 clamp -2..20sp）；`parseHtmlStyleAttribute` 新增 `font-family`（仅等宽命中设 monospace）与 `letter-spacing`；`pushHtmlInlineStyle` 在 Compose SpanStyle 中设置 `fontFamily = DshCodeFontFamily` 与 `letterSpacing`。
  - **测试/验证**：`HtmlInlineStyleTest` 新增 1 项（monospace/Menlo+Consolas/Courier New/ui-monospace 命中，Arial/serif 不命中；letter-spacing 1px、0.75pt→1px、0.15em@10px→1.5、0.1rem→1.6、-1px、30px→20、-10px→-2、0、normal>null、1ch null；hasSpan/merge 保留）；全量 **335 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：font-family 仅识别等宽族，非等宽字体名/字号不解析真实字体（仍用 App 默认字体）；不支持 `font` 简写、`font-variant`、`word-spacing`、`text-transform`、`white-space`；letter-spacing 不支持 `%`/`vw`/`calc()`/`var()`；`em`/`rem` 以当前解析顺序字号/16sp 近似；代码/kbd/samp 仍固定代码字体；无 Compose 视觉断言；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：语义内联标签渲染（2026-12-22，feat/html-semantic-inline）**：HTML 白名单此前不含 `mark/del/ins/kbd/samp/var/abbr/cite/q/small/sub/sup`，这些语义标签会被 Jsoup 剥离；即使 `u`/`s` 在白名单内，`htmlInline` 也没有为其压入下划线/删除线样式。本轮保留并按语义渲染。
  - **白名单/内联**：`htmlSafelist()` 加入 mark/del/ins/kbd/samp/var/abbr/cite/q/small/sub/sup；`htmlInline` 对 `code/kbd/samp/var` 统一样式（等宽 + 行内代码底）；`u/ins` 下划线；`s/del` 删除线；`mark` 黄色高亮（Color 0xFFFFEB3B）与深色文字；`small` 以当前字号 0.85 倍；`sub/sup` 0.75 倍字号并分别使用 Compose `BaselineShift.Subscript/Superscript`；`cite` 斜体；`q` 自动包裹中文弯引号「“… ”」（实际为“…”）；`abbr` 原样内联；`HtmlBlock` 顶部内联分组同步扩展，使块级包裹这些标签时也走内联样式。
  - **测试/验证**：`NativeFilePreviewRenderersTest` 新增 2 项——Compose 渲染含全部语义标签的段落并断言各词可见；sanitizer 保留 14 类标签及其文本（US D I MKPVACQL12）（该类方法 15 / 全量 **334 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：样式为简化映射，非浏览器 UA 默认值（如 abbr 无点状下划线、q 不按语言切换引号、del 不区分块级语义）；mark 强制黑字黄底（暗色主题下也如此）；sub/sup 依赖 Compose BaselineShift 渲染；未支持 time/ruby/wbr 等其它标签；测试仅验证文本与标签保留，未断言颜色/字体/基线视觉；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：CSS 颜色函数 hsl()/现代 rgb()/更多命名色与 transparent（2026-12-22，feat/html-color-functions）**：HTML 内联样式此前只支持 #hex、旧式逗号 rgb()/rgba() 与 22 个常用命名色；文档中常见的 `hsl(210 100% 50% / .5)`、现代空格 rgb、`transparent` 及 crimson/lightgreen 等命名色会被忽略，导致主题/高亮样式丢失。
  - **解析**：`NativeHtmlInlineStyle.kt` 的 `parseCssColorValue` 扩展：命名色表扩容（cyan/magenta、darkgreen/darkblue/darkred、lightblue/pink/gold/brown/coral/crimson/tomato、skyblue/royalblue/dodgerblue、seagreen/forestgreen/lightgreen、beige/ivory/wheat/tan/chocolate、lavender/lightyellow/lightcyan/dimgray/slategray/darkslategray 等约 50 项并覆盖 grey 拼写）；`transparent` → 0x00000000；新增通用函数解析（支持逗号与空格语法、`/` alpha、百分比 RGB 通道、alpha 数值或百分比并沿用旧 rgb 的截断取整），`rgb()/rgba()` 支持空格与百分比写法；新增 `hsl()/hsla()`（hue 支持 deg/grad/rad/turn，饱和度/亮度必须为 0..100%，标准 HSL→RGB 转换）；非法值/括号嵌套/参数个数错误返回 null。
  - **测试/验证**：`HtmlInlineStyleTest` 新增 1 项（hsl 0/120/240 与空格写法、turn/grad/rad 单位、hsla 0.5 alpha=0x7F、25% alpha=0x3F、无饱和灰、rgb 空格与 50% alpha、rgba 百分比逗号、transparent=0、crimson/lightgreen/wheat、非法 101%/缺 %/256/参数不足/alpha=2/notacolor；内联样式同时解析 hsl 前景与 20% 背景；方法 4 / 全量 **332 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：不支持 `oklch()/lab()/color()/color-mix()/hwb()/currentColor` 等 CSS Color 4；不支持 calc()/var()/关键字 hue；命名色表仍非完整 148 项；逗号与空格语法不可混用；alpha 用截断取整而非四舍五入（沿用既有 rgba 行为）；颜色函数仅用于 color/background-color/background 声明；未在真机验证；手机仍离线，第 84 轮起累计未安装。
- **自动化任务运行记录前台自动刷新（2026-12-22，feat/automation-history-refresh）**：自动化目录与任务详情已有 5s 轮询，但「任务运行记录」tab 只在首次进入/手动刷新时读取，任务持续运行或外部触发新投递时列表不会自动更新；本轮在该 tab 前台加首屏静默刷新。
  - **规则/数据**：`NativeJobsAutomation.kt` 新增 `shouldAutoRefreshScheduleHistory(loadedRecords, pageLimit=20)`（已加载记录数在 0..pageLimit 时允许自动刷新；已加载更早分页则跳过，避免新页与旧页/保留策略冲突）。
  - **轮询**：`AutoTaskDetail` 新增 `LaunchedEffect(base?.id, detailTab, activity.clientGeneration)`：仅 `detailTab == "records"` 时每 5s 静默拉 `schedule/history`（limit 20，IO）；`historyLoading`/`historyLoadingMore` 中跳过；`historyRecords` 为空或传入 `shouldAutoRefreshScheduleHistory` 返回 false 时跳过；请求前记录 `historyReload` 与 `historyRecords` 快照，响应后若加载态/刷新计数/列表已变化则丢弃；非错误且无 `code` 错误时解析 `parseScheduleHistoryPage`，`page.records` 与当前不同才替换列表，并同步 `nextBefore`/`pruned`/`unavailable`/retention；失败与错误码静默不打扰。
  - **测试/验证**：`NativeJobsHistoryTest` 新增 1 项（0/1/20 true、21/40 false、自定义 pageLimit 5/6；方法 6 / 全量 **331 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅前台运行记录 tab 每 5s 轮询；用户「加载更多」出更早分页后自动刷新停用，需手动刷新回到首屏；retention 仅在记录列表变化时更新（仅保留策略变化不会单独刷新）；失败/错误码静默；首次加载失败（records=null）不自动重试；与手动刷新/加载更多存在在途请求竞态时用快照丢弃；未在 live Host/真机/Compose 验证；手机仍离线，第 84 轮起累计未安装。
- **消息反馈跨端轮询同步（2026-12-22，feat/feedback-live-poll）**：聊天消息点赞/点踩此前只在首次加载、`events/ready` 与 running 切换等feedbackReloadKey 变化时重读 `messageFeedback/list`；其他端修改/取消反馈后，本地评级与 version 不会更新，随后本端操作可能收到 version-conflict 或显示旧状态。
  - **实现**：`NativeMobileChat.kt` 新增 `LaunchedEffect(session.sessionId, activity.clientGeneration)` 每 5s 静默轮询 `activity.messageFeedbackList(session.sessionId)`（IO）；`feedbackTarget != null`（反馈弹窗打开）时跳过；请求前记录 `feedbackReloadKey` 与 `feedbackItems` 快照，响应后若 reloadKey/当前 items 变化或弹窗已打开则丢弃陈旧响应；`parseMessageFeedbackList` 解析后按 messageId 建 map，与当前不同才替换 feedbackItems。既有首次加载、events/ready 重载、本地点击/保存/删除/错误处理保持不变。
  - **测试/验证**：全量 Android **330 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮为 UI 轮询效果改动未新增纯逻辑测试。
  - **限制/后续**：5s 轮询延迟而非推送；聊天页活跃期间每 5s 都请求一次（即使会话无反馈）；反馈弹窗打开时轮询跳过，弹窗期间外部变化关闭后最多再等 5s；静默忽略失败；若本地操作前后 feedbackItems 与 reloadKey 均未变化但有在途轮询（例如保存中原值未变）可能以响应覆盖为最新；无 toast；不处理多个会话并发；未在 live Host/真机/Compose 验证；手机仍离线，第 84 轮起累计未安装。
- **终端鼠标模式：轻点只点击、键盘改为按键栏显式唤起（2026-12-22，feat/terminal-mouse-keyboard-toggle）**：上轮鼠标跟踪激活时轻点会同时发送左键点击并弹出软键盘，键盘经常挡住 TUI 菜单；本轮把两种意图拆开并在按键栏增加「键盘」入口。
  - **手势/UI**：`NativeTerminalScreens.kt` 的 `TerminalSurface` onTap 改为三分支：有选区→调用 `onTapTerminal()`（先取消选区）；无选区且 `engine.mouseTrackingActive()`→仅在 `cellAt(position)` 处 `engine.sendMouseClick(col+1,row+1)`，不自动唤起键盘；否则（普通终端模式）→照旧 `onTapTerminal()` 唤起键盘。`TerminalKeyBar` 新增 `onKeyboard` 参数并在最前加入「键盘」按键（TermKeyPill），调用处传入 `onRequestKeyboard`；滚轮/粘贴/选区/双指缩放不变。
  - **测试/验证**：全量 Android **330 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮为手势/键盘入口改动未新增纯逻辑测试。
  - **限制/后续**：鼠标跟踪模式下用户需点按键栏「键盘」才能输入（按键栏可横向滚动，极窄屏可能需滑）；普通终端/有选区时仍自动弹键盘；仍仅左键单击、无拖动/右键/双击；点击坐标取当前视口单元格；「键盘」pill 始终显示但仅唤软键盘，不切换按键栏；未在 live Host/真机/模拟器会话页验证；手机仍离线，第 84 轮起累计未安装。
- **终端鼠标跟踪：单击转发左键点击（2026-12-22，feat/terminal-mouse-click）**：上两轮在鼠标跟踪激活时把纵向拖动转为滚轮，但轻点终端仍只唤起键盘/取消选区，vim/htop/less 等 TUI 中无法点击菜单项；本轮鼠标跟踪激活且无选区时把轻点按单元格转发为左键按下+抬起。
  - **引擎/协议**：`NativeTerminalState.kt` 的 `TerminalEmulatorCore` 新增 `mouseClickSequence(col, row)`（跟踪未激活返回 null；锁内捕获 `sendMouseEvent(MOUSE_LEFT_BUTTON, col, row, true)` 与 `false` 两个序列并返回，1-based 坐标，不改本地屏幕）；`TerminalEngine` 新增 `sendMouseClick(col, row)`（inputLock 内校验可写/输入预算，发送 `write` typed=true）。
  - **手势/UI**：`NativeTerminalScreens.kt` 的 `TerminalSurface` 轻点手势读取 position；若当前无选区且 `engine.mouseTrackingActive()`，用 `cellAt(position)` 取视口行列并调用 `engine.sendMouseClick(col+1, row+1)`；随后仍调用 `onTapTerminal()`（有选区时先取消选区、无选区时唤起键盘）保持既有键盘操作路径；滚轮、粘贴、长按选区、双指缩放逻辑不变。
  - **测试/验证**：全量 Android **330 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮为终端手势/emulator 序列改动未新增纯逻辑测试（emulator 点击依赖真实 TerminalEmulator 实例，现有单测无法直接断言）。
  - **限制/后续**：仅左键单击（按下+抬起），无右键/中键/按住拖动/移动/双击/三击；每次点击后仍会唤起软键盘（可能挡住 TUI，后续可考虑鼠标模式下抑制键盘并在按键栏提供键盘开关）；有选区时轻点只取消选区不发送点击；坐标取当前视口单元格，本地 scroll 非零时可能与应用不同步；仅鼠标跟踪 DECSET 激活生效；SGR/X10 编码由 Termux emulator 决定；未在 live Host/真机/模拟器会话页验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：`prefers-color-scheme` 暗/亮色媒体查询（2026-12-22，feat/html-dark-scheme）**：HTML 预览已支持屏幕/宽度 @media，但 `(prefers-color-scheme: dark)` 仍被当作未知特性忽略，自带深色主题的 HTML 文档在 App 暗色主题下不会切换；本轮让媒体求值感知 App 主题。
  - **求值/管线**：`NativeHtmlStylesheet.kt` 的 `htmlCssMediaMatches(query, viewportWidthPx, darkTheme=false)` 增加 `(prefers-color-scheme: dark|light)` 求值（dark 随 darkTheme，light 取反，其它值 false），可与 screen/宽度条件用 and 组合；`stripHtmlCssAtRulesAndComments`、`parseHtmlStyleSheet`、`parseHtmlCssCustomProperties`、`applyHtmlStyleSheet` 增加 `darkTheme=false` 参数并递归传递；`sanitizeHtmlPreview(html, viewportWidthPx=400, darkTheme=false)` 透传；`HtmlPreviewBody` 读取 `LocalDshPalette.current.dark` 作为 darkTheme 并 `remember(html, viewportWidthPx, darkTheme)` 重新净化；更新文件头注释。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（matcher：dark 在暗色 true/亮色 false，light 在亮色 true/暗色 false，`screen and prefers-color-scheme`，`no-preference` false；CSS 解析条目数：400px 暗色 2 / 亮色 1、500px 暗色 2、600px 暗色 2；DOM：同一 HTML 暗色主题得到 #ffffff、亮色得到 #000000；方法 14 / 全量 **330 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅识别精确的 `dark`/`light`，不支持 `prefers-contrast`/`prefers-reduced-motion` 等其它偏好；跟随 App 主题而非系统单独设置；样式在净化时一次应用，切换主题需重组重算；仍受既有 @media 仅 screen/all + 宽度 px + and 的语法限制；静默忽略 print/未知特性；未在 live Host/真机验证；手机仍离线，第 84 轮起累计未安装。
- **HTML 预览：details/summary 折叠面板（2026-12-22，feat/html-details-summary）**：HTML 预览白名单此前不包含 `details`/`summary`，常见文档的折叠说明/附录会被 Jsoup 剥离，只剩展开的正文；本轮保留这两类标签并在原生渲染中支持点击展开/收起。
  - **白名单/渲染**：`htmlSafelist()` 的 addTags 加入 `details`、`summary`，`.addAttributes("details", "open")` 保留初始展开状态；`HtmlBlock` 新增 `"details" -> HtmlDetailsBlock(...)` 与 `"summary"` 独立块（加粗内联文本）；新增 `HtmlDetailsBlock`：取第一个 `summary` 作为标题行（▸/▾ + `htmlInlineAnnotated` 文案），其余节点作为正文；`expanded` 状态按 `el.outerHtml()` remember 且初值取自 `hasAttr("open")`；点击标题行切换，折叠时正文不进入组合；外层用圆角边框卡片包裹并沿用 details 的 style 作为正文继承样式；无 summary 时直接渲染正文。
  - **测试/验证**：`NativeFilePreviewRenderersTest` 新增 2 项——Compose 交互：closed `<details>` 不显示正文，点击「More」后显示「Hidden body」；sanitizer：保留 `<details open>` 的 open 属性、summary/p 文本，closed 无 open 属性（该类测试方法 13 / 全量 **329 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：折叠状态是 Compose 本地状态，不是 DOM；`[open]` 等 CSS 动态选择器不会随点击重算（样式在净化时一次应用到元素）；只取第一个 summary 作为标题行，bodyNodes 会过滤全部 summary（多余 summary 被移除而不显示）；summary 内图片仍按内联 alt 文本而非大图；标题行仅 clickable，无 `expanded` 语义角色/键盘展开状态；无展开动画；HTML 重解析后展开状态可能重置；未加 golden/真机验证；手机仍离线，第 84 轮起累计未安装。
- **内置目录 Provider：modelOverrides 逐模型覆盖编辑（2026-12-22，feat/catalog-model-overrides）**：之前目录 Provider 的模型高级参数编辑总是通过填写模型 ID 列表写入 `models`（替换整个内置目录），想只调一个模型的推理档位/上下文等也必须列全部模型，否则其余目录模型会从列表中消失；本轮在模型 ID 留空时改为写入 `profile.modelOverrides`，仅覆盖指定模型。
  - **数据**：`NativeCustomProvider.kt` 把模型高级参数提取重构为 `modelAdvancedFromItem(item)`（`modelAdvancedFromProfile` 复用）；新增 `modelAdvancedFromModelOverrides(profile,id)` 与 `initialCatalogModelOverrideFields(profile,id,pending)`；新增 `applyCatalogProviderModelOverrides(profile, advanced)`：profile 带 models 或 map 为空时不修改；复制现有 `modelOverrides`，逐 ID 读取/新建覆盖条目后 `applyModelAdvancedFields`，清空后的条目移除，最终空 map 则移除 `modelOverrides`；未出现在 advanced 的覆盖条目与 compat 等未知字段保留。
  - **UI/流程**：`CatalogProviderAddOverlay` 把 `catalogModels` 计算提升到 selected 级并新增 `catalogOverrideEdits`、`catalogModelEditorOverridesMode`；高级参数按钮在模型 ID 为空时进入覆盖模式：编辑 ID 列表 = 当前目录模型 ID + profile 已有 override key，初值通过 `initialCatalogModelOverrideFields`；有模型 ID 时仍编辑显式 models 条目；无可编辑 ID 时提示「当前无法读取目录模型，无法编辑 modelOverrides…」；onApply 按模式回填对应 map；清除密钥、未填新密钥、普通保存三个分支在 `applyCatalogProviderModels` 后，若 `modelsText.isBlank()` 再调用 `applyCatalogProviderModelOverrides`；提示文案更新为「留空 → modelOverrides 只覆盖指定模型保留其余目录；填写列表 → 替换目录模型并移除 modelOverrides」。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（override 初值/未显式 reasoning 为 inherit/pending 覆盖；apply 后 m1 新 name/context/input/推理 off=null+high 且保留 compat，m2 清空被删除，m3 新增，m9 未出现在编辑 map 仍保留；部分更新保留 m9；清空唯一覆盖移除 modelOverrides；带 models 时不改；空 map no-op；方法 16 / 全量 **327 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：覆盖模式无独立切换开关/标题提示，仅由模型 ID 是否为空与说明文案体现；编辑列表包含全部目录模型（可能较长）且目录加载失败时无法编辑 overrides；未暴露 modelOverrides 中的 compat/headers 等其它字段；models 列表填写时仍会移除 modelOverrides（仅说明提示，无确认）；编辑 map 中已删除 ID 的旧编辑再次打开可能保留；未在 live Host/真机/Compose 验证；手机仍离线，第 84 轮起累计未安装。
- **PDF 搜索命中高亮（2026-12-22，feat/pdf-search-highlight）**：PDF 搜索此前命中后仅跳转到目标页，页面本身不标出匹配位置（已知限制「命中后仅跳页，不叠加页面高亮」）；本轮用 PDFBox `TextPosition` 坐标计算命中区域并在 PDF 页面上叠加半透明高亮。
  - **定位**：`NativePdfTextSearch.kt` 新增 `PdfHighlightRect(x,y,width,height)`（0..1 归一化，左上原点）、`collapsePdfMatchText`（去空白+小写）与 `readPdfPageHighlights(context,file,pageIndex,query,maxRects=200)`：打开 PDDocument 取目标页 cropBox（无则 mediaBox），按旋转 90/270 交换页宽高；继承 PDFTextStripper 在 `writePage()` 后读取已按 sortByPosition 排序的 `charactersByArticle`，收集非空白字符及 `xDirAdj`、`(yDirAdj - heightDir)`、`widthDirAdj`、`heightDir`；在折叠文本中不重叠查找折叠查询，同一基线的连续字符合并为矩形，再归一化并钳制 0..1；坏文件/越界页/空查询/无匹配返回空列表。
  - **UI**：`PdfPreviewBody` 新增 highlightPage/highlightQuery/highlightRects 状态与 `LaunchedEffect(loader, highlightPage, highlightQuery)`（IO 读取）；点击搜索命中时 `PdfTextSearchDialog` 的 `onJump(pageIndex, query)` 同时设置高亮页与查询并跳页；每页 Image 外包 Box，命中页在 Image 上叠加 `Canvas` 半透明黄色矩形（`0x66FFD54F`，按显示尺寸缩放，最小 1px）；点 HUD「搜索」会清空旧高亮再打开搜索框。
  - **测试/验证**：新增 2 项——`NativePdfTextSearchTest.collapsesPdfMatchTextForHighlightSearch`（空白/大小写/中文）；`NativePdfTextSearchRobolectricTest.locatesPageHighlightRectsForSearchQuery`（真实 PDF "Hello brown fox"：BROWN 矩形非空且 x/y/width/height 归一化范围，x∈0.05..0.45、y∈0.05..0.3；"hello brown" 折叠短语命中；无匹配/空白/越界页/坏文件为空）；全量 **326 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅高亮最近一次跳转命中的那一页（不叠加所有页/所有命中）；匹配忽略空白且小写，折叠流中可能出现跨不同阅读顺序的误匹配；旋转/裁剪/多栏页的坐标映射为近似，未做旋转页测试；多字符 TextPosition 复用同一坐标且每字符同宽；同一行合并容差为 2pt 或 0.6×高度，异常字体可能拆/并；不显示搜索列表内高亮，不提供清除按钮（重开搜索或换文件清除）；高亮只作视觉覆盖，仍不支持 PDF 文字选择/复制选区；未在真机/模拟器会话页验证（手机已离线多轮）。
- **全屏图片灯箱旋转（2026-12-22，feat/lightbox-rotation）**：上轮文件预览位图/SVG 已支持 90° 旋转，但聊天附件与 Markdown 图片共用的全屏 `ImageLightboxDialog` 仍只能缩放/平移，竖拍照片在聊天中无法转正；本轮复用 `imagePreviewFit` 为灯箱加入旋转，使旋转能力覆盖聊天图片与附件。
  - **实现**：`ImageLightboxDialog` 新增按 bitmap remember 的 `rotation` 状态；用 `imagePreviewFit(wPx, hPx, bitmap.width, bitmap.height, rotation)` 计算旋转后 fit 与 baseScale；Image 改为 `fillMaxSize()`（原 `fillMaxWidth().heightIn(max=900.dp)`）并以 graphicsLayer `layerScale = zoom * baseScale`、`rotationZ`、offset 平移；百分比改为 `fit * zoom`（旋转后）；底部 HUD 改为在 bitmap 加载后常显：百分比、「重置」（zoom=1/offset=0/rotation=0）、「旋转」（每次 +90° 并清 offset）；捏合缩放/平移/双击 1x↔2x、遮罩与右上关闭、加载态均保持。
  - **测试/验证**：复用已测的 `nextImageRotation`/`imagePreviewFit`（`NativeImagePreviewTest`）；全量 Android **324 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮 UI 组合改动未新增纯逻辑测试。
  - **模拟器补充**：AVD `dsh-test` 上通过连接设置点「重置已信任的电脑身份」后，host key mismatch 消失，App 反向连接的认证变为 `Permission denied (publickey)`（App 私钥未在本机 sshd 授权），仍停在连接页，未进入会话页；未改主机 sshd 配置。手机 `192.168.0.162:45421` 仍 `No route to host`，第 84 轮起累计未安装。
  - **限制/后续**：仅 90° 顺时针步进，无任意角度/翻转；关闭灯箱/切换 bitmap 后旋转重置，不持久化；HUD 常显可能遮挡图片底部；灯箱图片布局由限高 900dp 改为占满 padded 视口 Fit，极宽/极高图片的初始视觉尺寸会与旧版略有差异；平移边界仍按视口估算；百分比为旋转后 fit×zoom 近似；未做 Compose 交互/截图/真机验证（模拟器因 publickey 未进入会话页）。
- **会话目标前台轮询同步（2026-12-22，feat/goal-live-poll）**：Web 在 running 变化时重读 `goals/get`，并订阅 `goal/activation-changed` 远程事件即时刷新目标；Android 此前仅在 running 切换、`events/ready`、goal 命令/工具轮次/操作后刷新，若其他端在运行中编辑目标、暂停/恢复或切换激活状态，聊天页目标条不会更新（且不会收到 activation 推送）。
  - **实现**：`NativeMobileChat.kt` 新增 `LaunchedEffect(session.sessionId, activity.clientGeneration)` 每 5s 静默轮询 `activity.goalGet(session.sessionId)`（IO）；`goalActionBusy` 时跳过；请求前记录 `goalReloadKey` 与 `goal` 快照，响应后若 busy、reloadKey 变化或 goal 已被本地/其他事件更新则丢弃该响应；解析成功且远端 `NativeGoalView` 与当前不等（含 objective/revision/phase/maxGoalRounds/roundsStarted/blocked/activation 等字段）时替换 goal；远端为 null 时同时清空 goalError。仍保留既有 running 变化、events/ready、命令与操作刷新路径。
  - **测试/验证**：全量 Android **324 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮为 UI 轮询效果改动未新增纯逻辑测试。
  - **限制/后续**：5s 轮询延迟而非推送；无论是否有目标/聊天页是否在前台，只要 composable 活跃就每 5s 发一次 `goals/get`（有网络/电量开销）；响应期间若本地正在执行 goal 操作会被丢弃，下次轮询再同步；外部变化不 toast，错误静默；若已有 goalError，轮询成功但 goal 未变化不会清错；不处理多会话并发；未在 live Host/真机/Compose 验证（手机仍离线；AVD 因 host key mismatch 未能进入会话页）。
- **终端连接与 watch 重试预算提升（2026-12-22，feat/terminal-retry-budget）**：终端 attach 自动重连此前 3 次（约 8.5s）后即停在 Disconnected 需手动重连，watch 目录同步重试 6 次（退避 2s/4s/8s，约 38s）后静默放弃；Host 重启或短时断网恢复较慢时体验不佳；本轮提升重试预算并抽出可测试的退避函数。
  - **重试配置**：`NativeTerminalInput.kt` 新增 `TERMINAL_MAX_AUTO_RECONNECT = 5`、`terminalReconnectDelayMs(attempt)`（1→1s、2→2.5s、否则 5s）、`TERMINAL_WATCH_MAX_RETRIES = 12`、`terminalWatchRetryDelayMs(attempt)`（`1000 shl min(attempt,4)` 上限 15s：2s/4s/8s/15s...）。
  - **接线**：`TerminalEngine.handleTransportFailure` 改为先判 `attempt > TERMINAL_MAX_AUTO_RECONNECT` 再 `delay(terminalReconnectDelayMs(attempt))`，移除旧 companion `MAX_AUTO_RECONNECT=3`；`NativeTerminalScreens` watch 循环改用 `attempt > TERMINAL_WATCH_MAX_RETRIES` 与 `terminalWatchRetryDelayMs(attempt)`（原上限 6、退避上限 8s）。自动重连上限 5 次（约 18.5s 总退避），watch 12 次（约 2.5 分钟）后才停止静默重试；仍不弹错、不阻断主流程。
  - **测试/验证**：`NativeTerminalInputTest` 新增 1 项（常量 5/12；reconnect 1/2/3/5 秒值；watch 1/2/3/4/12 的 2s/4s/8s/15s/15s；方法 10 / 全量 **324 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **模拟器补充（AVD dsh-test）**：最新构建安装成功并启动；`adb reverse tcp:2222 tcp:22` 后 App 反向连接本机 sshd 报「host key mismatch（这台电脑的 SSH 身份和上次不一样）」，信任主机身份与本机当前 sshd 不一致，故仍停在连接页未能进入会话页做 UI 验证（非本轮改动问题）。手机 `192.168.0.162:45421` 仍 `No route to host`，第 84 轮起累计未安装。
  - **限制/后续**：仍为有限次重试（attach 5 次后需手动；watch 12 次后静默停止，需重开面板或手动重试）；退避固定无抖动/无网络状态感知；断线期间可能继续占用请求；watch 恢复后重新订阅；未做真实断网/Host 重启/Compose 自动化验证；手机仍离线未安装。
- **图片文件预览：旋转（2026-12-22，feat/image-preview-rotation）**：文件预览的位图/SVG 预览已有捏合缩放/双击/适应宽度/100%，但竖拍照片或横向截图无法在手机端旋转查看；本轮加入 90° 旋转与旋转后的缩放适配。
  - **数学模型**：`NativeFilePreviewRenderers.kt` 新增 `nextImageRotation(current)`（归一化到 0..359 后 +90）、`ImagePreviewFit(fit, baseScale)` 与 `imagePreviewFit(viewportW, viewportH, imageW, imageH, rotation)`：90/270 交换有效宽高求旋转后 fit；同时求未旋转 originalFit，`baseScale = fit/originalFit` 用于把按原始比例 Fit 绘制的 Image 放大/缩小到旋转后的适应尺寸；视口/图片尺寸做 ≥1 下限与有限值保护。
  - **UI**：`ZoomableBitmapPreview` 新增 `rotation` 状态（按 bitmap remember）；百分比/适应宽度/100% 均基于旋转后 fit 与有效宽度；Image 的 graphicsLayer 改用 `layerScale = zoom * baseScale`、`rotationZ = rotation`、offset 平移；HUD 新增「旋转」按钮（每次 +90° 并清 offset；缩放保持）；捏合缩放、双击、平移、双击复位等逻辑不变；SVG 预览复用同一组件因此也支持旋转。
  - **测试/验证**：新增 `NativeImagePreviewTest` 1 项（nextImageRotation 0/90/270/360/-90/-180；宽图方视口 0° 与 90° fit/baseScale=1；100×200 视口中 100×50 图片旋转 90° fit=baseScale=2；200×100 视口中 100×200 图片 90°/270° fit=1/baseScale=2；-270 归一化与 0/-5 尺寸保护；全量 **323 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **安装/验证状态**：手机 `192.168.0.162:45421` 仍 `No route to host`（第 84 轮起累计未安装）；本轮尝试用 AVD `dsh-test` 做安装/启动验证，结果见下方补充。
  - **限制/后续**：仅文件预览的位图/SVG 支持旋转（聊天附件/Markdown 全屏灯箱、PDF 页面不随此旋转）；仅顺时针 90° 步进，无任意角度/翻转；平移边界仍按视口估算；切换文件/bitmap 后旋转状态重置，不持久化；HUD 按钮增至 4 个，极窄屏可能拥挤；百分比是旋转后 fit×zoom 的近似；未做 Compose 交互/截图级验证。
- **内置目录 Provider：模型高级参数编辑（2026-12-22，feat/catalog-model-advanced）**：目录 Provider 已可手输/芯片选择模型 ID 覆盖列表，但逐模型名称、上下文/输出上限、输入模态与推理档位仍只能在 Web 编辑；本轮复用既有 `ModelAdvancedEditorSheet` 为目录 Provider 打开同一编辑器。
  - **数据**：`applyCatalogProviderModels(profile, modelsText, advanced = emptyMap())` 新增可选 advanced；重建 models 时对每个条目调用 `applyModelAdvancedFields(item, advanced[id])`，旧条目未显式编辑的字段（含兼容性等未暴露字段）保持原值；新条目在 `{id}` 基础上应用字段。
  - **UI**：`CatalogProviderAddOverlay` 增加 `catalogModelEdits`、`catalogModelEditorOpen`、`catalogModelEditorInitial`（按 selectedId remember）；在模型芯片/说明下增加「编辑模型高级参数」按钮（无 ID 时提示先填写；打开时对当前 IDs 以 `initialModelAdvancedFields(profile, id, discovered=null, catalogModelEdits[id])` 生成初值）；复用 `ModelAdvancedEditorSheet`，关闭/应用后回填 map；清除密钥、未填新密钥、常规保存三个分支均把 `catalogModelEdits` 传给 `applyCatalogProviderModels`；模型说明与底部说明更新为「可编辑名称/容量/输入/推理档位，兼容性等其余高级配置仍 Web 端调整」。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（apply 时 new 条目应用 name/contextWindow/maxTokens/input/推理自定义 off=null+high；old 条目改名并保留原 contextWindow；方法 15 / 全量 **322 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 安装见下。
  - **限制/后续**：编辑器仅覆盖名称/上下文/输出上限/输入模态/推理档位；无目录 Provider 的模型发现或元数据展示（新 ID 空初值，未设字段由 Host 按目录补全）；compat/headers/modelOverrides/retryPolicy 等仍只能在 Web 编辑；删除后再加回的模型 ID 会保留此前 `catalogModelEdits` 中的编辑（selectedId 不变时）；仅打开时对当前 IDs 生成初值，打开后改 IDs 需关闭重开；未在 live Host/真机/Compose 交互验证（手机仍离线时未安装）。
- **内置目录 Provider：内置模型快捷加入/移除（2026-12-22，feat/catalog-model-quick-pick）**：上轮目录 Provider 可填写模型 ID 覆盖列表，但用户不知道内置目录里有哪些模型 ID，只能手输/去 Web 对照；本轮基于已加载的 `models/catalog` 提供可点击的内置模型芯片。
  - **数据**：`NativeCustomProvider.kt` 新增 `toggleCatalogModelId(modelsText, modelId)`：去除空白后为空返回原文；已在列表中则移除、否则追加到末尾；按 `parseCustomProviderModelIds` 解析后以换行重排返回。
  - **UI**：`CatalogProviderAddOverlay` 在模型说明下方从 `state.catalogGroups` 找与所选 `row.provider` 匹配的 group（group.id 或 models 的 provider 匹配）并取该 provider 的 `models`；使用 `remember(modelsText) { parseCustomProviderModelIds(modelsText).toSet() }` 标出已选项；以横向滚动 Row 展示芯片「✓ id / id」（选中时 accent 色），点击调用 toggle 并清 `modelsError`/`failure`；芯片上方标题「内置模型快捷加入/移除」、下方提示点击可切换且仍可手动编辑、目录失败时直接填写；目录模型为空时不显示芯片区。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（空串加 a、a 加 b、a\nb 移除 a、追加 c、逗号解析后移除 b、空 id 不改变），方法 14 / 全量 **321 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 安装见下。
  - **限制/后续**：芯片仅来自已加载的 `models/catalog`（加载失败/空目录时无芯片，仅手输）；横向排列无搜索/分组，模型多时需横滑；芯片仅显示模型 ID（不显示名称）；无目录 Provider 的模型发现/高级参数编辑；点击芯片仅改 modelsText，保存时仍按上轮规则重建 models 并移除 modelOverrides；未在 live Host/真机/Compose 交互验证（手机仍离线时未安装）。
- **内置目录 Provider：模型列表覆盖编辑（2026-12-22，feat/catalog-provider-models）**：上轮已让目录 Provider 可改显示名称/Base URL，但仍无法覆盖模型列表；想限制目录 Provider 只暴露部分模型或新增模型 ID 仍需 Web 端；本轮在编辑表单加入可选模型 ID 列表并写入 profile.models。
  - **数据**：`NativeCustomProvider.kt` 新增 `catalogProviderModelsText(profile)`（有显式 models 时按行返回 ID，缺省空串）、`catalogProviderModelsError(modelsText)`（复用 `parseCustomProviderModelIds`，非空时重复 ID 报「模型 ID 重复：X」）、`applyCatalogProviderModels(profile, modelsText)`：留空仅移除 models 并保留 modelOverrides 等字段；非空按输入顺序重建 models——旧条目深拷贝保留其高级参数、新条目仅 `{id}`，并移除 `modelOverrides`（Host 不允许与 models 并存）。
  - **UI**：`CatalogProviderAddOverlay` 增加 `modelsText`/`modelsError`（按 selectedId remember，初值来自所选 profile）；Base URL 后新增多行输入「模型 ID（可选，每行一个）」（2–8 行，占位「留空使用内置目录模型」，重复 ID 用 FieldErrorText）；说明替换内置目录模型、保留旧条目高级参数、新条目仅 ID、填写会移除 modelOverrides；提交时校验并阻止重复 ID；清除密钥、未填新密钥、常规保存三个分支都在写入前调用 applyCatalogProviderModels；切换 Provider 自动重置。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（modelsText 提取/缺省/null/空对象；错误判定 blank/a,b/重复逗号/重复换行；apply 保留旧 a 的 name/contextWindow、新 new-id 仅 id、移除 modelOverrides 且保留 compat/apiKeyEnv；空串移除 models 但保留 modelOverrides；重排保留 reasoningEfforts；方法 13 / 全量 **320 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 安装见下。
  - **限制/后续**：移动端仍无目录 Provider 的「获取可用模型」/模型高级参数编辑入口（填写新 ID 仅含 id，旧条目才保留高级字段；contextWindow 等由 Host 按目录补全）；填写 models 会直接移除既有 modelOverrides 且仅通过说明文字提示、无二次确认；不支持逗号外的中文分隔（沿用 custom parser 的逗号/换行/中文逗号分隔）；初值为打开时 profile 快照；未在 live Host/真机/Compose 验证。
- **内置目录 Provider：显示名称与 Base URL 覆盖编辑（2026-12-22，feat/catalog-provider-basics）**：内置目录 Provider 编辑此前只能写/清 API 密钥，无法覆盖显示名或端点；用官方协议接入代理/兼容网关、或想给目录 Provider 改显示名时只能去 Web 端改 profile；本轮允许编辑这两个基础覆盖字段并保留其余高级配置。
  - **数据**：`NativeCustomProvider.kt` 新增 `CatalogProviderInput(displayName, baseUrl)`、`catalogProviderInputFromProfile(profile)`、`catalogProviderBaseUrlError(value)`（留空合法，非空须 http(s)）；`catalogProviderProfile(existing, keyValue, keyRef, displayName=null, baseUrl=null)` 与 `catalogProviderProfileClearingKey(existing, displayName=null, baseUrl=null)` 增加可选覆盖参数：trim 后非空写入、空串移除字段；清除密钥版本先移除 apiKeyEnv 再应用基础字段；其余 compat/headers/modelOverrides/models 等字段保持不变。
  - **UI/流程**：`CatalogProviderAddOverlay` 在所选 Provider 下新增「显示名称（可选）」（占位当前内置名）与「Base URL（可选）」（占位 https 示例，下方说明留空用目录端点、代理/兼容网关填写保留高级配置）字段；初值来自所选 profile（按 selectedId remember）；提交时校验 Base URL 并显示 FieldErrorText；切换 Provider 清空 apiKey/revealKey/clearKey/错误；编辑态勾选清除密钥时也一并应用显示名/Base URL 修改；编辑态未填新密钥时不再直接返回「配置未修改」，而是写回基础字段（保留原 apiKeyEnv）并提示「已更新模型提供商：{名称}」；成功 toast 使用新显示名（空则回退 row.displayName）；标题副文案更新。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（初值提取；写入 displayName/baseURL 保留 apiKeyEnv/compat/headers/modelOverrides/models；空串移除字段；填写密钥；清除密钥同时改基础字段；Base URL 留空/http 合法、ftp/纯文本报错；方法 12 / 全量 **319 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 安装见下。
  - **限制/后续**：目录 Provider 的 models/modelOverrides/headers/compat/默认容量等高级字段仍未在移动端编辑（编辑时原样保留）；仅支持 displayName/baseURL 覆盖，protocol 仍用目录；Base URL 仅做简单 http(s) 校验不探测连通性；切换 Provider 的初值来自当时 profile（打开后外部变更不刷新）；编辑未改动任何字段也会写回并提示已更新；`displayName` 与目录内置名相同时也会显式写入覆盖；未在 live Host/真机/Compose 交互验证。
- **终端鼠标跟踪：垂直滚动转发为滚轮事件（2026-12-22，feat/terminal-mouse-wheel）**：终端镜像已解析鼠标跟踪模式，但触摸上下拖动此前始终只滚本地 scrollback，在 vim/htop/less 等启用了鼠标跟踪或 alternate buffer 的 TUI 中无法用滚动操作应用；本轮在跟踪激活时把纵向拖动转为滚轮事件发往 PTY。
  - **引擎/协议**：`NativeTerminalState.kt` 将捕获字段 `pasteCapture` 更名为通用 `outputCapture`；`TerminalEmulatorCore` 新增 `mouseTrackingActive()` 与 `mouseWheelSequence(up, col, row)`（跟踪未激活返回 null；在锁内捕获 `sendMouseEvent(terminalMouseWheelButton(up), col, row, true)` 发往 TerminalOutput 的序列并返回，不改本地屏幕）；`TerminalEngine` 新增 `mouseTrackingActive()` 与 `sendMouseWheel(up, col, row)`（inputLock 内校验可写/输入预算，发送 `write` typed=true）。
  - **手势/UI**：`NativeTerminalScreens.kt` 的纵向拖动逻辑在 `engine.mouseTrackingActive()` 时：累加 dragState、按 `lineHeightPx` 换算步数，每步从 `cellAt(change.position)` 取当前视口行列（+1 为 Termux 1-based）并发送滚轮（finger 下拉=上滚 64，上推=下滚 65），单次事件步数上限 8；不再调用 `onScrollByLines` 滚本地 scrollback；`onDragEnd` 的 fling 在鼠标跟踪模式下禁用；非跟踪模式保持原滚动/惯性行为。
  - **测试/验证**：`NativeTerminalInput.kt` 新增 `terminalMouseWheelButton(up)`（64/65）；`NativeTerminalInputTest` 新增 1 项按钮映射（方法 9 / 全量 **318 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 安装见下。
  - **限制/后续**：仅实现滚轮（无点击/拖动/移动鼠标上报、无水平滚轮）；仅在镜像 emulator 收到鼠标跟踪 DECSET 后生效；鼠标跟踪期间触摸纵向滚动不再滚本地 scrollback（改由应用处理滚轮，历史查看需退出鼠标模式/用其他方式）；滚轮坐标取当前视口单元格，若本地 scroll 非零可能与应用视口不一致；每个手势事件最多发 8 步；只发送按下事件（不发送 release），SGR/X10 编码由 Termux emulator 决定；长按选区/双指缩放仍可用；未在 live Host/真机/Compose 交互验证。
- **自动化任务详情：外部更新脏编辑提示 + 最小间隔错误重试（2026-12-22，feat/automation-live-conflict-retry）**：上轮详情轮询在有未保存修改时会完全跳过，用户看不到其他端的更新；`deliveryLimits` 读取失败后也只能关闭重开详情才能重试；本轮补齐两处。
  - **脏编辑外部更新提示**：`AutoTaskDetail` 新增 `remoteChanged` 状态（`clearError()` 同步复位）；详情 5s 轮询仍以 `busy` 跳过，但不再在请求前因草稿脏直接跳过：请求返回并复核 busy/base 身份与 updatedAt 后，计算 `dirtyNow`，按 `automationLivePollOutcome` 处理——UNCHANGED 不动；MISSING 且脏→`remoteChanged=true`，否则 `missing=true/formError=删除`；REFRESH 且脏→`remoteChanged=true`，否则替换 base/draft、清错误、toast；用户保存时仍走既有 `schedule_conflict` 流程。底部提示区在无 `formError` 时若 `remoteChanged` 显示「任务已在其他端更新；你的修改尚未保存。」并带「刷新最新」（调用既有 `reloadLatest()`）；`formError` 存在时优先显示错误/冲突提示。
  - **最小间隔读取重试**：新增 `deliveryLimitsReload` 计数状态，`LaunchedEffect(taskKey, deliveryLimitsReload)` 重跑读取；当错误且非加载中时错误行变为 Row：左侧红字错误、右侧「重试」按钮（`enabled=!busy`）点击递增计数，`!busy` 时可用；否则仍以普通辅助文字展示加载/数值。
  - **测试/验证**：全量 Android **317 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；本轮为 UI 状态/交互改动未新增纯逻辑测试；最新 APK 安装见下。
  - **限制/后续**：详情轮询在编辑期间也会每 5s 拉取目录；`remoteChanged` 仅比较 `updatedAt`（旧记录双 null 仍不触发）；「刷新最新」直接丢弃未保存修改且无二次确认（沿用既有 `reloadLatest()` 行为）；同时有 `formError` 时只显示错误提示，外部更新提示被遮住直至错误清除；`deliveryLimits` 重试无手动取消/超时，只随 LaunchedEffect 生命周期取消；未在 live Host/真机/Compose 交互验证。
- **Agent Teams：停止子智能体时级联停止运行中的下级（2026-12-22，feat/subagent-stop-cascade）**：上轮支持从团队面板停止运行中的子智能体，但只调一次 `session/cancel`，其创建的下级子会话仍会继续运行；本轮按目录树级联停止运行中的下级。
  - **目标排序**：`NativeAgentTeam.kt` 新增 `subagentStopTargets(targetId, nodes, runningIds)`：基于 `parentId` 组树做后序深度优先遍历（更深的下级先于父级，target 始终最后）；`runningIds` 非空时仅保留运行中的下级（target 自身始终包含）；`visited` 防止重复/环；target 不在 nodes 中也会返回自身；`subagentStopConfirmBody(title, sessionId, descendantCount)` 增加可选参数，>0 时正文插入「及其 N 个运行中的下级子会话」，默认 0 保持原文案。
  - **面板停止流程**：`NativeAgentTeamPanel.stopSubagent()` 取 `sessions.filterValues { it.running }.keys` 与 `subagentStopTargets(target.sessionId, subagentNodes, runningIds)`，按顺序逐个 `activity.cancelSession(id)` 并解析错误；全部成功则 toast「已请求停止子智能体及其下级（N 个会话）」（仅 1 个时保持旧文案）并 `reloadKey++`；任一失败则收集「会话尾 6 位：错误」为「部分子会话停止失败：…」显示在确认框 extra 并保持弹窗；确认框正文的 descendantCount 随 sessions 轮询实时重算。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（仅运行下级筛选→c,b,a；不过滤全部→c,b,d,a；target 不存在→仅 x；空节点；a↔b 环防死循环→b,a；既有确认文案用例补充 descendantCount=2）；方法 9 / 全量 **317 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：只级联当前 `subagentNodes` 已展开且在 `session/list` 中标记 running 的下级；external/受 24 次读取、maxDepth 6、maxNodes 100 限制未展开的更深后代不会包含；同层顺序按目录顺序；部分失败时已成功取消的不会回滚，弹窗保留错误，重试可能对已停止会话重复 cancel；失败提示仅显示 sessionId 后 6 位；仍为 3s 轮询更新运行状态；未在 live Host/真机/Compose 交互验证。
- **自动化任务实时静默刷新（2026-12-22，feat/automation-live-refresh）**：Web 通过 `schedule/changed` 推送刷新自动化任务目录/详情，Android 此前只在进入页面、保存/删除、手动重拉时更新（外部创建/暂停/编辑需重新进入或点刷新）；本轮加入前台轮询同步。
  - **结果判定**：`NativeJobsAutomation.kt` 新增 `AutomationLivePollOutcome { UNCHANGED, REFRESH, MISSING }` 与 `automationLivePollOutcome(currentUpdatedAt, remoteFound, remoteUpdatedAt)`：远端不存在→MISSING；`updatedAt` 相同（含都为 null 的旧记录）→UNCHANGED；否则 REFRESH。
  - **目录轮询**：`NativeAutomationScreen` 在 `detailOpen == false` 时 `LaunchedEffect(detailOpen, activity.clientGeneration)` 每 5s 静默拉 `loadScheduleCatalog(activity)`，成功仅更新 `catalog`/清 `loadError`，失败保持旧列表不打扰；进入详情或重连时重启/暂停。
  - **详情轮询**：`AutoTaskDetail` 对已有任务 `LaunchedEffect(taskKey, activity.clientGeneration)` 每 5s 静默拉目录；`busy` 或草稿脏（与当前 base 比较）直接跳过；IO 返回后再次校验 busy、base 未被替换且 updatedAt 未变、草稿仍干净后才应用：MISSING→`missing=true/conflict=false/formError="任务已不存在（可能在其他端被删除）"`；REFRESH→替换 base 与 draft、清错误、`onUpdated(remote)` 并 toast「已同步其他端的任务更新」；UNCHANGED 不做任何事；新建任务不轮询。
  - **测试/验证**：`NativeJobsHistoryTest` 新增 1 项（相同 updatedAt/双 null unchanged，updatedAt 变化/仅远端有值/仅本地有值 refresh，远端缺失 missing；方法 5 / 全量 **316 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：是 5s 轮询而非推送，打开页面/详情期间有周期请求与电量开销，外部变更最多延迟约 5s；目录在详情打开时不轮询，返回时由目录轮询/详情回调更新；用户有未保存修改时不静默覆盖（保存时仍走既有 schedule_conflict 流程），也不提示外部变更；两侧 `updatedAt` 都为空的旧记录不会触发刷新；运行记录（history）不轮询；页面在后台是否继续轮询依赖 Compose 生命周期；未做 live Host/真机/Compose 交互验证。
- **HTML 预览：简单 `@media` 媒体查询与视口宽度求值（2026-12-22，feat/css-media-queries）**：HTML 预览此前把所有 `@media` 块整体丢弃，响应式文档（如 `@media (max-width: 768px)`）的移动端规则完全不生效；本轮支持常用屏幕/宽度条件并按视口宽度求值。
  - **求值**：`NativeHtmlStylesheet.kt` 新增 `htmlCssMediaMatches(query, viewportWidthPx)`：按顶层逗号拆媒体列表（任一分支成立即真）；`not` 前缀直接 false；支持可选 `only`、`screen`/`all` 类型及 `and` 连接的 `(max-width: Npx)`/`(min-width: Npx)`/`(width: Npx)`；空白查询、`print`、`prefers-*`、`orientation` 等未知特性保守返回 false；宽度经 `viewportWidthPx.coerceAtLeast(1)`。
  - **at-rule/管线**：`stripHtmlCssAtRulesAndComments(css, viewportWidthPx=400)` 解析 `@media` prelude 与括号配对内容，匹配时递归剥离内部 at-rule/注释后拼入，不匹配或其它 at-rule（@supports/@import/@font-face 等）忽略；`parseHtmlStyleSheet`、`parseHtmlCssCustomProperties`、`applyHtmlStyleSheet`、`sanitizeHtmlPreview` 增加 `viewportWidthPx` 参数（默认 400）；`HtmlPreviewBody` 用 `LocalConfiguration.current.screenWidthDp - 32`（下限 1）作为视口宽度并 `remember(html, width)` 重新净化；更新文件头注释。旧测试中 `@media screen` 的「不支持媒体应忽略」夹具改为 `@media print`（仍忽略），保留其断言意图。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（css 在 400px 下解析 4 条、800px 下 2 条；matcher：screen/all/only screen and max-width 为真，print/not screen/orientation/窄宽不匹配/空查询为假，逗号媒体列表任一成立；DOM：同 HTML 在 400px 红色、800px 蓝色）；全量 **315 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅支持 `screen`/`all` 与 px 宽度条件（`and` 列表），不支持 `or`/嵌套括号/`orientation`/`prefers-*`/`hover`/`resolution`/`not` 或 range 语法；`@media` 后连续多个块可展开但 @supports/@layer/@import 仍忽略；视口宽度用设备 `screenWidthDp-32` 近似（分屏/平板内侧栏、消息气泡内嵌 HTML 的实际可用宽会偏差）；媒体查询按当前方向/宽度重算依赖重组；未做真机/截图响应式视觉验证。
- **自定义 Provider 清除已保存 API 密钥（2026-12-22，feat/custom-provider-clear-key）**：目录 Provider 编辑已支持「清除已保存的 API 密钥」，但自定义 Provider 编辑页只能填写替换、无法清除已有密钥；本轮补齐对称能力。
  - **数据**：`NativeCustomProvider.kt` 新增 `customProviderProfileClearingKey(existing)`：通过 `JSONObject(existing.toString())` 复制 profile 后仅移除 `apiKeyEnv`，保留 displayName/api/baseURL/models 及未展示的高级字段（compat、retryPolicy、defaultContextWindow 等）；`existing == null` 返回空对象；不修改传入对象。
  - **UI/流程**：`CustomProviderAddOverlay` 增加 `clearKey` 状态与 `shownKeyRef`（`row.apiKeyEnv` 为空时用 `deriveCustomProviderKeyRef(route)`）；编辑态新增勾选行「清除已保存的 API 密钥（切回环境认证）」（点击清空 apiKey/错误并重置失败提示），勾选后密钥标题/占位/提示切换、输入框与显示密钥按钮禁用；提交时编辑态且 clearKey 走单独分支：写入清除后的 profile，失败提示「保存失败：」；成功调用 `credentials/unset`，成功 toast「已清除 API 密钥：{label}」，删除凭据失败则 toast「提供商配置已保存，但删除 API 密钥失败：…；请稍后重试。」；其它字段校验与合并逻辑不变。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（移除 apiKeyEnv；displayName/api/baseURL/compat/retryPolicy/defaultContextWindow/models contextWindow 保留；原对象仍保留 apiKeyEnv；null 与仅含 key 的 profile 清空为空对象；方法 11 / 全量 **314 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：清除无二次确认弹窗（与目录 Provider 清除一致，勾选后需保存才生效）；仅移除 profile.apiKeyEnv 并删除受管凭据，不改环境变量；若环境未配置对应变量或 Gemini 无密钥，清除后该 Provider 将无法调用模型（提示中已说明）；`credentials/unset` 失败时配置修改仍保留但密钥可能残留，仅 toast 提醒；未新增 Compose 交互/截图/真机验证。
- **HTML 预览：`:has()` 关系伪类（2026-12-22，feat/html-has）**：HTML 预览 CSS 已支持 `:not`/`:is`/`:where`，但 `:has(> h2)`、`div:has(.badge)` 等常见容器关系选择器仍被忽略；本轮补齐。
  - **解析**：`parseHtmlCssPseudoList` 增加 `has`：参数按顶层逗号拆成简单复合选择器（`allowNot=false` 禁嵌套 :not）；若所有片段都以 `>` 开头则视为直接子代模式（去掉 `>` 后解析，`argument=">"`），否则按后代模式解析（混合直接/后代片段会解析失败并忽略）。`HtmlCssCompound.matchesPseudos`：`has` 直接模式检查 `element.children().any` 匹配任一 inner，后代模式检查 `element.allElements.drop(1).any`；`pseudoSpecificity` 中 `:has` 与 `:is`/`:not` 一样取内部最高 specificity；更新文件头注释。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（解析 specificity：`article:has(> h2)`=2、`div:has(.badge)`=11、`:has(> span)`=1、`:has(.deep)`=10；DOM：`article:has(> h2)` 仅首个 article 变红且子段落继承、`div:has(.badge)` 仅含 badge 的 div 加粗、`p:has(> span.lead)` 蓝、`section:has(.deep)` 斜体、`p:has(> em)` 黄背景；不含目标元素的兄弟/空容器不命中；全量 **313 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：`:has()` 内部仅支持简单复合选择器列表，不支持组合符/兄弟关系/嵌套 `:has`/`:not`；直接子代（`>`）与后代模式须全参数统一，混合写法会被忽略；不含 `:scope` 语法；`has` specificity 按内部最高近似计算；仍无 @media/外部 CSS/JS；未做真机/截图视觉验证。
- **全屏图片灯箱双指/双击缩放（2026-12-22，feat/lightbox-zoom）**：文件预览图片已有捏合缩放，但聊天附件/Markdown 图片共用的全屏 `ImageLightboxDialog` 只能 Fit/关闭；本轮为灯箱加入缩放、平移与比例 HUD。
  - **缩放/平移模型**：`NativeChatComponents.kt` 新增 `IMAGE_LIGHTBOX_MIN_ZOOM=1f`、`IMAGE_LIGHTBOX_MAX_ZOOM=6f`、`lightboxZoomAfter(current, gestureZoom, maxZoom)`（限制 1..max，max<1 时钳到 1）与 `lightboxPanLimit(zoom, extentPx)`（`(zoom-1)*extent/2`，负值/缩小时为 0）。
  - **灯箱 UI**：`ImageLightboxDialog` 内容区改为 `BoxWithConstraints`，按密度取视口 wPx/hPx；新增按 bitmap remember 的 zoom/offset 状态；`detectTransformGestures` 捏合缩放 + 平移（offset 夹在 `±lightboxPanLimit`，zoom<=1.01 归零）；`detectTapGestures` 双击在 1x/2x 间切换并清偏移；`Image` 通过 graphicsLayer `scaleX/scaleY/translationX/translationY` 变换；zoom>1.01 时底部显示百分比 HUD 与「重置」；原顶部关闭按钮与遮罩点击关闭保留；图片区 tap 被手势消费不再穿透关闭。聊天附件与 Markdown 图片共用该灯箱。
  - **测试/验证**：新增 `NativeImageLightboxTest` 1 项（zoom 1x2=2、0.5 缩到 1、4x0.2 到 1、4x4 到 6、自定义 max=3、max<1 兜底 1；pan limit 1x/0.5x=0、2x=200、6x=1000、负 extent=0；全量 **312 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅缩放/平移，不支持旋转/翻转/下滑关闭；平移上限按整个 padded 视口估算而非图片实际 fitted 尺寸，极端长宽比图片可拖出较多空白；放大后双击固定到 2x（不按图片原尺寸打开到 100%）；HUD 仅在 >1.01x 显示；图片区域轻点不再关闭灯箱（仍可点遮罩/关闭按钮/返回键）；未做 Compose 交互/截图/真机验证。
- **终端括号粘贴与安全多行粘贴（2026-12-22，feat/terminal-bracketed-paste）**：终端粘贴此前直接把剪贴板文本按行拆成 `write` 帧发送，既不会利用应用启用的 bracket paste 模式，也可能把 ESC 等控制字符原样送进 shell；本轮改用 Termux emulator 的 `paste` 规则生成粘贴内容并按括号标记分片。
  - **引擎/协议**：`NativeTerminalState.kt` 的 `TerminalEmulatorCore` 新增 `pasteCapture` 与输出回调分流（粘贴期间捕获而非发回 Host）、`pasteText(text)`（同步锁内调用 `emulator.paste` 捕获应发送文本：剥离 ESC/C1 控制序列、`\r?\n` 统一为 `\r`、若镜像屏幕启用了 bracket paste 则加 `ESC[200~`/`ESC[201~`；不改本地屏幕）；`TerminalEngine.paste(text)` 在 inputLock 内取编码文本、调用 `terminalPasteFrames` 分片并先校验 `inputBytes + 分片总字节 <= maxInputBytes`（超限提示「输入缓冲区已满」），再逐帧 `write`（typed=true）。
  - **分片/UI**：`NativeTerminalInput.kt` 新增 `terminalPasteFrames(encoded, maxChunkChars=2048)`：括号粘贴时剥离首尾标记、内容按 2048 字符分片，首片补 `ESC[200~`、末片补 `ESC[201~`（避免标记跨帧截断），空 body 也保留一对标记；非括号文本直接 chunked。`NativeTerminalScreens.kt` 的 `pasteFromClipboard` 不再手工 CR 归一化与分块，改为 `engine.paste(raw)`；选区操作条/按键条的粘贴入口复用同一路径，`resetHiddenField()` 保持。
  - **测试/验证**：`NativeTerminalInputTest` 新增 1 项（单帧括号粘贴含 `\r`、10 字符按 5 分片保留首尾标记、6 字符按 3 分片、空 body 仅标记、普通文本分片、空串/短文本；方法 8 / 全量 **311 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅剪贴板粘贴走括号粘贴路径（键入/隐藏输入框不受影响）；括号模式取决于镜像 emulator 是否正确收到应用输出的 DECSET 2004 序列；`emulator.paste` 会剔除控制序列，粘贴 ANSI 文本的行为与 Termux 一致；内存预算只校验输入字节总量，未含帧元数据且多帧中途若 Host 拒绝可能出现部分粘贴；仍不支持鼠标上报；未做 Compose 交互/截图/真机验证（无法在真机确认 shell 实际进入括号粘贴模式与多行效果）。
- **`/export` 自动保存会话日志 + 子智能体创建时间（2026-12-22，feat/export-auto-subagent-age）**：Web 在 `/export` 命令成功后自动触发 Session 日志 ZIP 下载，且 Agent Teams 子会话行展示创建时间；Android 此前 `/export` 只显示回执、子智能体行仅有模式/名称/祖先。
  - **`/export` 接线**：`NativeMobileChat.kt` 新增 `chatCommandTriggersSessionExport(commandName)`（仅 `export` 返回 true），`sendNow` 指令成功分支在重载 goal 后调用 `downloadSessionLog()`（复用既有 Session ZIP 保存/失败 toast 流程）；为满足 Kotlin 局部函数先声明后使用，将 `copySessionMarkdown`/`downloadSessionLog` 两个局部函数移至 `sendNow` 之前。
  - **子智能体时间**：`NativeAgentTeam.kt` 新增 `subagentAgeLabel(createdAt, nowMillis)`（createdAt≤0→空；<1 分钟→「刚刚创建」；<60 分钟→「创建于 N 分钟前」；<24 小时→「创建于 N 小时前」；否则「创建于 N 天前」；未来时间按刚刚处理）。`NativeAgentTeamPanel` 增加 `clockNow` 状态并在每轮 3s 轮询时更新，`SubagentRow` 接收 `createdLabel` 并追加到 secondary 文案（与模式/名称/来自并列）。
  - **测试/验证**：`NativeSessionExportTest` 新增 1 项（`/export` 触发自动保存：export/goal/EXPORT/null/空串；方法 2）；`NativeAgentTeamTest` 新增 1 项（createdAt 0/不足 1 分/1 分钟/5 分钟/1 小时/2 小时 59 分/1 天/2 天/未来时间；方法 8）；全量 **310 项**；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：`/export` 自动保存与手动菜单下载无去重（同时操作只由 `sessionExportBusy` 串行/提示）；仅在本地指令执行回执成功时触发，Host 端命令成功但网络导出失败仍只 toast；子智能体年龄仅基于 `createdAt` 与轮询时钟（最多 3s 滞后），不显示运行时长/结束时间/token；无 createdAt 的旧目录项不显示时间；未在 live Host/真机/Compose 交互验证。
- **自动化任务：新会话最小运行间隔提示（2026-12-22，feat/schedule-delivery-limits）**：Web 在新建会话类自动化任务时会通过 `schedule/deliveryLimits` 展示最小运行间隔（加载/失败/数值）；Android 此前完全不显示该限制，用户可能误设过频规则。本轮补齐限制读取与提示。
  - **解析/文案**：`NativeJobsAutomation.kt` 新增 `ScheduleDeliveryLimits(newSessionIntervalSeconds)`、`parseScheduleDeliveryLimits(value: Any?)`（JSON 对象且为正 Int 秒，否则 null）与 `scheduleIntervalLabel(seconds)`（整小时→「N 小时」、整分钟→「N 分钟」、否则「N 秒」、非正→「未知」）。
  - **UI**：`AutoTaskDetail` 新增 deliveryLimits/deliveryLimitsLoading/deliveryLimitsError 状态；`LaunchedEffect(taskKey)` 调 `scheduleRpc(activity, "schedule/deliveryLimits", JSONObject())` 读取并解析（格式异常/失败映射 `scheduleFailureMessage`）；执行位置选择下方当 `targetKind == "new_once" || targetKind == "new"` 时显示「正在读取运行间隔限制…」/「最小运行间隔：X」/红字错误；`session` 关联会话目标不显示；其他任务详情流程不变。
  - **测试/验证**：`NativeJobsHistoryTest` 新增 1 项（60/604800 秒解析；null/非对象/缺字段/0/负数拒绝；标签 1 分钟、15 分钟、2 小时、59 秒、未知；方法 4 / 全量 **308 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：最小间隔仅展示提示，不阻止保存/立即执行（由 Host 校验）；读取失败后表单内无重试按钮（需关闭/重开详情）；只对 `new_once`/`new` 显示，`session` 目标无提示；未实现 Web 的「立即执行需等到某时间」提示与倒计时；`schedule/deliveryLimits` 走 raw envelope 兜底未加 Rust typed 包装；未在 live Host/真机验证加载/错误/不同间隔显示。
- **Agent Teams：从团队面板停止运行中子智能体（2026-12-22，feat/subagent-stop）**：团队面板此前只能点开子会话进入其聊天页再用输入栏停止按钮，缺少子会话专用 Stop 入口；本轮在运行中子智能体行增加停止操作与确认。
  - **协议/文案**：`NativeAgentTeam.kt` 新增 `subagentStopConfirmBody(title, sessionId)`（标题为空回退 sessionId，正文说明仅停止当前回合、会话与历史保留、不归档）与 `parseSubagentStopError(raw)`（解析 session/cancel envelope：ok→null；错误→Host message 或「停止请求被拒绝」；非 JSON/空→「停止响应格式异常」）。
  - **UI/交互**：`NativeAgentTeamPanel` 新增 `onToast` 参数及 stopTarget/stopBusy/stopError 状态；`SubagentRow` 在 `running && onStop != null` 时显示红色 stop_circle 按钮（28dp）；点击不进入会话而弹出 `MobConfirmDialog`「停止子智能体？」（确认「停止」/「正在停止…」、danger、extra 展示 `stopError`、忙碌时禁止关闭）；确认后 `stopSubagent()` 调 `activity.cancelSession(target.sessionId)` 并解析错误，成功清空目标、toast「已请求停止子智能体」、`reloadKey++` 重读投影；`NativeMobileUi` 传入 `showToast`。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（确认文案/标题回退；ok/错误 message/空错误回退/非 JSON/空响应；方法 7 / 全量 **307 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅停止运行中的子智能体（依赖 session/list 提供 running）；external/未加载子会话无停止按钮；不批量停止整棵子智能体树，也不级联停止其自身创建的更下层子会话（Host session/cancel 仅针对该会话）；停止后需等 3s 轮询或手动刷新投影；按钮触摸目标 28dp 偏小；停止错误仅显示在确认框内；未在 live Host/真机/Compose 交互验证。
- **HTML 预览：`:is()`/`:where()` 与函数伪类 specificity（2026-12-22，feat/html-is-where）**：函数伪类此前只支持 `:nth-*` 与 `:not()`，`div:is(.a, .b)`、`p:where(.compact)` 仍被忽略，且 `:where`/`:is`/`:not` 的 specificity 一律按 10 计；本轮补齐并修正权重。
  - **匹配/解析**：`parseHtmlCssPseudoList` 接受 `is`/`where`，与 `not` 共用顶层逗号拆分 + 简单复合选择器解析（内部 `allowNot=false` 禁嵌套 `:not`）；`matchesPseudos` 中 `is`/`where` 为 `inner.any { it.matches(element) }`；`HtmlCssCompound` 新增 `pseudoSpecificity`：`:where` 贡献 0，`:is`/`:not` 取内部选择器最高 specificity（无 inner 为 0），其余伪类仍 10；compound specificity = id 100 + classes/attributes*10 + 各伪类贡献 + tag 1；更新文件头注释。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（解析权重：`:is(.a,#id)`=100、`:where(.b)`=0、`:not(.c)`=10、`div:is(.x,span)`=11、`:is(.a,.b)`=10、`:where(.c,#id)`=0；DOM：`:is(.hot,#special)` 红、`:where(.quiet)` 加粗、`p:not(.skip)` 斜体、`h2:is(.lead,.alt)` 蓝且不被 not 命中、`:where(.w1,.w2)` 黄背景、`:is(p.skip)` 绿；验证 skip 段落不被 `p:not(.skip)` 命中、父级继承影响排除；全量 **306 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：`:is`/`:where` 仅接受简单复合选择器列表（不支持组合符/复杂选择器），内部 `allowNot=false` 故不支持嵌套 `:not`；仍不支持 `:has`/`:hover` 等；`:is`/`:where` 内部出现嵌套函数伪类时可解析但受简单条件限制；sibling/combinator specificity 仍按元素/class 计算；仍无 @media/外部 CSS/JS；未做真机/截图视觉验证。
- **自定义 Provider 推理档位编辑与弹层滚动/键盘避让（2026-12-22，feat/model-reasoning-efforts）**：逐模型高级参数编辑器此前可改名称/上下文/输出上限/输入类型，但仍不能编辑 `reasoningEfforts`，且弹层无滚动/键盘避让；本轮补齐推理档位编辑并修复小屏体验。
  - **模型/写入**：新增 `MODEL_REASONING_LEVELS`（off/minimal/low/medium/high/xhigh/max）与 `ModelReasoningEfforts(mode, levels)`（inherit/disabled/custom）；`ModelAdvancedFields` 增加可空 `reasoning`（null 表示本次不修改，保留原字段）。`applyModelAdvancedFields`：inherit 移除 reasoningEfforts；disabled 写 `false`；custom 写对象（off→null，其余档位值默认与档位名同名，空集合移除字段）；`modelAdvancedFromProfile` 提取：字段缺失→inherit、false→disabled、对象→custom（已知档位按固定顺序，未知键兜底排序）、其它→null；未提供覆盖时 merge/custom 保留原 reasoningEfforts。
  - **UI**：`ModelAdvancedEditorSheet` 的 draft 增加 reasoningMode/reasoningLevels；新增「推理档位（可选）」：三选一「继承默认/关闭思考/自定义」，自定义时展示 off/minimal/low/medium/high/xhigh/max 两行勾选（至少需勾选一个 Off 以外的档位，否则定位到该模型并提示）；输出 `ModelReasoningEfforts`；说明「API 参数值默认与档位名相同，Off 写为 null；自定义 API 值可在 Web 端调整。」；表单区域包在 `weight(1f, fill=false).verticalScroll(...)` 与弹层外层 `imePadding()` 中，小屏/弹出键盘可滚动，模型选择列表保持 LazyColumn 132dp。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（缺省/disabled/自定义提取与档位顺序；apply custom 的 off null/同名值、disabled false、inherit 移除、reasoning 为 null 保留既有；merge 保留原 false 并按覆盖写 custom；方法 10 / 全量 **305 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：非 Off 档位的自定义 API 参数值仍仅 Web 可编辑（移动端统一写档位同名）；未在移动端编辑 compat、defaultContextWindow、headers/retryPolicy 等其余高级字段；未按协议校验档位支持（Host 拒绝时展示错误）；未知 reasoning 档位键在与已知档位共存时会按已知列表重写（不在原样保留）；弹层滚动/键盘避让仅编译与单测，未做 Compose 交互/截图/真机验证；模型列表固定高度 132dp。
- **Goal 轮次上限编辑与创建（2026-12-22，feat/goal-max-rounds）**：此前设定/编辑 Goal 只能填目标内容，`maxGoalRounds` 固定用 Host 默认，无法调大轮次上限或修改预算；本轮补齐轮次上限输入。
  - **协议/校验**：`NativeGoal.kt` 新增 `goalMaxRoundsInputError(raw)`（空白合法；非空必须为 ≥1 的整数，否则「轮次上限需为不小于 1 的整数。」）与 `parseGoalMaxRoundsInput(raw)`（空白/非法返回 null，正整数返回 Int）；`NativeClientActivity.goalEdit` 增加可选 `maxGoalRounds`，仅非 null 时写入 request。
  - **UI**：`GoalEditDialog` 增加 `maxRoundsDraft`/`onMaxRoundsChange` 参数与数字键盘单行输入框「轮次上限（正整数，可选）」；本地校验错误红字显示并禁用保存；placeholder/说明按创建/编辑区分（创建留空用 Host 默认 256；编辑留空保持当前上限；说明调大可为耗尽轮次恢复续跑）；编辑副标题改为「修改长期目标内容与轮次上限；阶段保持不变。」。`NativeMobileChat` 新增 `goalEditMaxRounds`（打开编辑时预填当前 `goal.maxGoalRounds`）与 `goalCreateMaxRounds`（打开创建时清空）；提交编辑校验轮次并仅在数值不同于当前上限时传 `maxGoalRounds`（留空/相同不传），创建校验后传入解析值；本地错误写入对应 error 状态，输入变化清除。
  - **测试/验证**：`NativeGoalTest` 新增 1 项（非法/空白/负数/小数/溢出/合法 256、解析空白/0/abc/null；方法 5 / 全量 **304 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：创建提示把默认上限写死为 256，Host 若配置了其他默认值会与 UI 文案不一致（留空仍交 Host 决定）；编辑留空表示保持当前上限，无法重置回 Host 默认；上限仅受 Int 范围限制（未另行限制最大轮次）；编辑可把上限调低到小于已用轮次，Host 可能拒绝并映射错误；未接 `goal/activation-changed` 实时推送；未做 Compose 交互/截图/真机验证。
- **HTML 预览：函数伪类 :nth-child/:not 与 of-type（2026-12-22，feat/html-functional-pseudos）**：上两轮补齐兄弟/属性选择器后，`li:nth-child(2n+1)`、`li:not(.skip)` 等常用伪类仍被忽略；本轮补齐结构伪类公式族与简单否定伪类。
  - **模型/公式**：新增 `HtmlCssPseudo(name, argument, inner)`（`inner` 用于 :not）；`parseHtmlCssNthFormula` 支持 `odd`/`even`/整数/`An`/`An+B`/`An-B`/`-n+B`/`n`（空白忽略，返回 `(a,b)` 表示 `a*n+b`，非法 null）；`matchesHtmlCssNth(position, formula)` 以 1-based 位置判断是否存在 `n>=0` 整数。匹配新增 `first-of-type`/`last-of-type`/`only-of-type`、`nth-child`、`nth-last-child`、`nth-of-type`、`nth-last-of-type`（按父级 children、同 tag 子项计数）与 `not`（`inner.none { it.matches(element) }`）。
  - **解析**：伪类从正则改为手动列表解析（支持 `:name` 与 `:name(arg)`，参数内括号/引号配对），仅接受上述函数伪类与简单结构伪类；`:not(...)` 参数按顶层逗号拆分并解析为简单复合选择器（`allowNot=false` 禁嵌套 :not）；属性 `[..]` 仅在最外层（括号深度 0）提取，`:not([href])` 可工作；selector 扫描/规则选择器列表拆分增加括号深度与引号处理，支持 `:nth-child(2n+1)`、`:not(.a, .b)`；每个伪类仍按 class 计 10 分 specificity（`:not` 内部选择器不另计）；未知伪类（:hover/:has 等）与非支持状态保持忽略。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（公式解析矩阵 odd/even/3/2n/2n+1/2n-1/-n+3/n/非法；位置匹配矩阵；DOM 中 `ul > li:nth-child(2n+1)` 红、`li:nth-child(2n)` 加粗、`li:not(.skip)` 斜体、`p:not(.note):first-of-type` 蓝、`p.note:last-of-type` 黄背景、`.box > span:nth-of-type(2n)` 绿；规则 specificity 11/10；全量 **303 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：`:not` 仅接受简单复合选择器（不支持组合符/复杂选择器/嵌套 :not）；`nth-*` 不支持 `of <selector>` 语法；未支持 `:is`/`:where`/`:has`/`:hover` 等；伪类 specificity 统一按 10 计，未按 CSS 规范对 `:not` 内部选择器加权；`first/last/only` 仍仅支持 `-child` 与 `-of-type` 版本（`nth-last-of-type` 有）；括号内值需简单公式/逗号拆分，复杂嵌套参数有限；仍无 @media/外部 CSS/JS；未做真机/截图视觉验证。
- **HTML 预览：属性选择器（2026-12-22，feat/html-attribute-selectors）**：`<style>` 选择器此前仍不支持 `[attr]`/`[attr=value]` 等属性选择器；常见邮件/文档中的 `a[href^="https"]`、`[class~="hot"]` 不生效。本轮补齐属性选择器语法与匹配。
  - **模型/匹配**：新增 `HtmlCssAttribute(name, operator, value, caseInsensitive)`；`HtmlCssCompound` 增加 `attributes`，每个属性按 class 计 10 分 specificity。`matchesAttributes` 先检查 `hasAttr`，再按操作符匹配：`=` 精确、`~=` 空白分词、`|=` 相等或前缀 `value-`、`^=`/`$=`/`*=` 前缀/后缀/包含（空 wanted 不匹配）；支持 `i` 大小写不敏感标志；空值 `[attr=""]` 用 `=` 可匹配空属性。
  - **解析**：`parseHtmlCssCompound` 先按引号/括号规则抽出 `[ ... ]` 并解析名称/操作符/引号或裸值/可选 `i`/`s`（反斜杠转义解包），剩余部分继续解析标签/class/id 与四个结构伪类；selector 扫描在方括号深度或引号内不按空格/`>`/`+`/`~` 切分，从而支持 `[class="hello world"]` 等；非法操作符（如 `!=`）、空值、未闭合括号使规则被忽略；预检仍拒绝函数伪类/@ 等。
  - **测试/验证**：`HtmlStylesheetTest` 更新既有选择器断言（`.bad[title]` 现为第 3 条规则 specificity 20；`a + b`/`a ~ b` 仍各 2），新增 1 项（规则 specificity 11/30/21/10；`a[href]`、`^=`/`$=`/`*=`、`=` 精确、`~=`、`|=`、`i` 大小写、`[class="hello world"]` 空格值；`a[bogus!=x]` 忽略；全量 **300 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：属性选择器在 Jsoup 净化后的 DOM 上匹配，净化白名单之外的属性（如 `data-*`、`target` 等）已被移除，规则无法命中；不支持 `!=`、命名空间/通配符属性、属性选择器嵌套在 `:not()`/`:has()` 等函数式中；`s` 标志接受但不改变默认大小写敏感行为；转义仅处理反斜杠后单个字符，复杂 CSS 转义/跨行值未覆盖；值含 `]` 的边界写法与引号未闭合会被忽略；仍无通配符/外部 CSS/JS/iframe；未做真机/截图视觉验证。
- **HTML 预览：兄弟与结构伪类选择器（2026-12-22，feat/html-sibling-pseudo）**：`<style>` 选择器此前仅支持标签/class/id 复合 + 后代/子代组合；`h1 + p`、`h1 ~ p`、`li:first-child`、`li:last-child` 等常见规则被忽略。本轮补齐相邻/通用兄弟组合符与四个结构伪类。
  - **选择器模型**：`HtmlCssCompound` 增加 `pseudos`（`first-child`/`last-child`/`only-child`/`empty`），伪类按 class 计 10 分 specificity；`matchesPseudos` 基于 Jsoup 的 `elementSiblingIndex()`、父级 children 数量与 `children().isEmpty() && text().isEmpty()` 判定。`HtmlCssSelector.matches` 新增相邻兄弟（`+`）与通用兄弟（`~`）回溯；`previousElementSibling` 按父级 children 定位前一个元素兄弟；后代/直接子代匹配逻辑保持不变。
  - **解析**：compound 解析先提取并校验支持的伪类（未知伪类返回 null，含函数伪类/`::` 由预检或解析拒绝），再解析标签/class/id；selector 解析允许 `>` `+` `~` 组合符（前导/尾随/重复组合符仍拒绝），仍拒绝属性 `[]`、通配 `*`、`@` 等；样式表头部注释与级联注释同步更新。
  - **测试/验证**：`HtmlStylesheetTest` 更新既有兄弟忽略断言（`a + b`/`a ~ b` 现得到 2 条规则、specificity 均 2，其余仍为空），新增 1 项（`h1 + p` 首个段落红色、两个段落经 `h1 ~ p` 加粗、`p + p` 斜体；`li:first-child` 蓝色、`li:last-child` 黄色背景、`li:only-child` 绿色；`.box > span:empty` 加粗；未知 `a:hover`/`li::before` 忽略；全量 **299 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：通用兄弟 `~` 采用「从近到远找第一个匹配复合选择器」的贪心回溯，若更早的兄弟才满足更左侧祖先后代条件可能漏匹配（非完整引擎/无回溯栈）；伪类仅支持四个结构伪类，无 `:nth-child`/`:not`/`:has`/`:hover` 等；仅按元素兄弟计算，不涉及文本节点；`:empty` 以 Jsoup `text().isEmpty()` 判定，纯空白文本视为非空；仍无属性选择器、通配符、`@media`、外部样式表、JS/iframe；未做真机/截图视觉验证。
- **自定义 Provider 模型高级参数编辑器（2026-12-22，feat/model-advanced-editor）**：此前自定义 Provider 表单只能编辑模型 ID 列表；名称、上下文窗口、最大输出 token、输入类型只能依赖发现元数据或 Web 端。本轮新增逐模型高级参数编辑弹层。
  - **数据/合并**：`NativeCustomProvider.kt` 新增 `ModelAdvancedFields(name, contextWindow, maxTokens, input)`、`parseModelTokenCapacity`（支持整数/小数 + K/M，K=1024、M=1048576，仅正值，非法/0/负返回 null）、`applyModelAdvancedFields`（空 name/context/max/input 清除对应字段，input 去重；未编辑字段保留原值）、`modelAdvancedFromProfile`、`initialModelAdvancedFields`（已有 profile 元数据 → 发现元数据 → 用户覆盖，后者优先）。`mergeCustomProviderProfile` 与 `customProviderProfile` 新增 `modelAdvanced` 参数，在 `modelMeta` 之后按 ID 应用，保留 reasoningEfforts/compat 等未暴露字段。
  - **UI**：`CustomProviderAddOverlay` 模型 ID 说明下方新增「编辑模型高级参数」按钮（模型列表为空时提示先填写 ID）；打开时按当前 modelsText 计算各模型初值（已有 profile + 「获取可用模型」的 discoveredMeta + 已保存 modelEdits），打开 `ModelAdvancedEditorSheet`：模型列表可切换、显示名称/上下文窗口/最大输出 token 输入、输入类型「文本/图片」多选（全不选恢复继承）、「取消/应用」；应用时逐个校验容量文本，非法时切换到对应模型并提示；应用后写回 `modelEdits` 并在保存时传给 merge/custom 构造；原有保存/密钥/发现流程不变。
  - **测试/验证**：`NativeCustomProviderTest` 新增 2 项（容量解析：131072/256k/1M/1.5M 及 0/abc/-1/1X；初始字段 profile→discovered→override；覆盖应用与清除：m1 覆盖并保留 reasoningEfforts、m2 清空、m3 新建、customProviderProfile d1 元数据、直接 apply 清除 name/context/input 且保留 compat；测试 8 个方法 / 全量 **298 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仍不支持编辑 reasoningEfforts、compat、defaultContextWindow、headers/retryPolicy 等字段（继续在 Web 编辑）；输入类型仅文本/图片两项；容量仅支持数字/K/M，不支持其它单位；弹层内部无 verticalScroll/键盘避让，小屏弹出键盘可能遮挡输入/按钮；编辑结果在保存 Provider 前仅是本地状态，取消/返回会丢失；发现元数据与手动覆盖同时存在时手动覆盖优先；未做 Compose 交互/截图/真机验证。
- **HTML 预览：CSS 自定义属性与 var()（2026-12-22，feat/html-css-vars）**：此前 `<style>` 子集只支持普通声明，`--name: value` 与 `var(--name)` 均被忽略，常见文档/邮件样式（主题色、行高变量）不生效；本轮补齐根级 CSS 变量。
  - **解析**：`NativeHtmlStylesheet.kt` 新增 `parseHtmlCssCustomProperties(css)`：先经既有 `stripHtmlCssAtRulesAndComments`（注释/@media 等跳过），扫描规则块中 selector 列表含 `:root` 或 `html` 的声明，收集 `--name`（`^--[A-Za-z0-9_-]+$`）且 value 非空的属性，后出现覆盖先出现；其他选择器中的自定义属性忽略。新增 `resolveCssVariableValue(value, variables, depth=0)`：匹配 `var(--name)` / `var(--name, fallback)`，变量值递归解析别名（最多 6 层），缺失时使用 fallback，无 fallback 则替换为空；无 `var(` 或变量表为空直接返回原值，最多 12 轮替换。
  - **应用**：`applyHtmlStyleSheet` 先收集变量与规则；即使只有变量没有普通规则也继续处理各元素；对每个元素既解析其现有内联 style 中的 `var()`，也解析匹配规则声明中的 `var()`，再按原级联（规则按 specificity/order 升序在前，内联在后）合并写回 style；后续的继承/字号/行高/背景/对齐解析不变。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（root/html 变量收集、alias 变量、@media 内 root 忽略、非 root 自定义属性忽略；`var(--alias)`/`var(--bg)`、带 fallback、缺失无 fallback 解析；sanitize 后 DOM 中 root 颜色、bold 无 color、fallback 颜色、内联 `color: var(--brand); line-height: var(--line)` 均生效；全量 **296 项**）；全量 Android 单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅支持 `:root`/`html` 上的自定义属性，不支持元素级变量定义、继承/作用域与 `@property`；fallback 只支持简单文本（不含嵌套括号/函数）；`var()` 只在规则声明与内联 style 解析，不处理内联自定义属性定义、`@media` 条件或 `calc()` 等表达式；变量值不做安全校验（仍由 `parseHtmlStyleAttribute` 白名单过滤，url()/expression() 等仍不执行）；未解析变量替换为空（可能留下空声明，由样式解析忽略）；未做 Compose/截图/真机视觉验证。
- **会话导出：复制为 Markdown 与下载 Session 日志（2026-12-22，feat/session-export）**：Web 会话页菜单可复制 Session Markdown（`/api/session.markdown`）和下载整个会话树 ZIP（`/api/session.export?includeDescendants=true`）；Android 此前只有复制 Session ID/重命名/归档。本轮补齐两种导出。
  - **Rust 核心**：`dsh.rs` 新增同源路由校验 `build_host_route_url`（仅允许 `/api/` 开头、拒绝 `//`/`://`/`..`/空白控制字符、origin 必须等于 Host base）、`fetch_route_text(route, max_bytes)`（Cookie 认证、同源最多 2 次重定向、非 2xx 映射 http_error、content-length/流式硬上限、要求 UTF-8）与 `download_route(route, dest_path, max_bytes)`（同源重定向、流式写临时文件、超限删除、flush 后原子 rename、返回 `{dest,bytes,contentType}`）。新增 2 个 Rust 单测（路由校验矩阵；模拟 Host 验证 Cookie、`/api/session.markdown` 文本、`/api/session.export` 二进制写入与元数据）；`scripts/gen-rust-bindings.sh` 重新生成 `dsh_core.kt`（+67 行，`fetchRouteText`/`downloadRoute`），Rust 全量 **69 passed / 5 ignored**。
  - **Android 协议/UI**：`NativeClientActivity` 新增 `fetchSessionMarkdown(sessionId)`（GET `/api/session.markdown?sessionId=...`，8MB 上限）与 `downloadSessionExport(sessionId, destPath)`（GET `/api/session.export?sessionId=...&includeDescendants=true`，128MB 上限），sessionId 用 URLEncoder；`NativeFileStore.sessionExportZipName` 按 Web 规则清洗文件名（非 `[A-Za-z0-9_-]` 替换 `_`）；聊天「更多操作」菜单新增「复制会话为 Markdown」（取回文本后写系统剪贴板：成功 toast「Session 已复制为 Markdown」，空会话「会话内容为空，未复制」，剪贴板写入失败按 Web 文案提示，请求失败 toast「复制 Session 失败：…」）与「下载 Session 日志」（下载到 `cache/shared/dsh-session-*.zip` 后 `saveToDownloads` 保存到 `Download/DSH Handheld`，toast 显示保存路径）；导出期间再次触发提示「正在处理 Session 导出，请稍候」。
  - **测试/验证**：新增 `NativeSessionExportTest` 1 项（文件名清洗：特殊字符、正常 ID、空串；全量 **295 项**）；全量 Android 单测/Roborazzi verify/assembleDebug/comments check、`git diff --check` 通过；Rust 单测 **69 passed / 5 ignored**；既有 golden 无变化；最新 APK（含新原生库）已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：依赖 Host 已加载 session-log-download 插件并提供同源 Cookie 路由，未在 live Host/真机验证实际导出；Markdown 上限 8MB、ZIP 上限 128MB，超出报错；剪贴板大文本受 Android binder 限制，失败只 toast；ZIP 保存到系统 Download 后无分享面板/打开方式；导出无进度条、取消或后台服务，离开会话或进程死亡可能中断；下载失败可能留下临时文件；未做 Compose 交互测试。
- **目录 Provider 密钥编辑同步 profile.apiKeyEnv（2026-12-22，feat/catalog-provider-edit-key）**：上一轮添加目录 Provider 后，卡片「编辑」仍走通用凭据编辑器，只更新受管凭据而不更新 profile 的 apiKeyEnv；通过环境认证添加或缺少 apiKeyEnv 的目录 Provider 在补填密钥后可能仍按环境认证路径解析。本轮让目录 Provider 的「编辑」进入目录编辑覆盖层。
  - **路由**：`SettingsScreen` 的 `onEditProvider` 区分三类：`row.declared && settingsPath 非空` → 自定义 Provider 编辑；`!declared && !isAccount && settingsNs 非空 && settingsPath 非空` → 新增 `catalogProviderEdit` 状态并打开目录 Provider 编辑；其余（已注册但无 settingsPath/账号）→ 原有凭据编辑器。
  - **覆盖层**：`CatalogProviderAddOverlay` 增加 `editingRow: ProviderRowUi?` 参数与编辑模式：标题「编辑模型提供商」、副标题「更新 API 密钥并保留已有配置」、可用列表仅当前行、密钥标签「API 密钥（留空保持现有）」、placeholder「留空保持现有密钥；填写则替换」、保存按钮「保存/保存中…」；提交时若留空：不写配置，回调提示「未填写新的 API 密钥，配置未修改」；若填写：`catalogProviderProfile(existing, key, keyRef)` 保留已有字段并写 `apiKeyEnv`，`state.writeSet(row.settingsNs, row.settingsPath, profile)` 后 `credentials/set` 到 `row.apiKeyEnv ?: derivedKeyRef`；成功回调「已更新模型提供商：…」，密钥写入失败提示保存成功但密钥失败可再编辑；失败前缀区分保存/添加。`SettingsScreen` 在 `catalogProviderOpen || catalogProviderEdit != null` 时渲染该覆盖层，关闭/保存后同时清空两状态并刷新模型与凭据。
  - **验证**：复用 `NativeCustomProviderTest` 既有 `catalogProviderProfile` 断言（保留 displayName/headers/models；填写密钥设置 apiKeyEnv；空密钥不写 apiKeyEnv/保留空 profile）；全量 Android **294 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：目录 Provider 编辑仅更新 API 密钥/apiKeyEnv，仍不能在该界面改 Base URL/模型列表/显示名称等高级配置（继承目录，模型级高级配置需 Web）；留空不会清除已存密钥或切换回环境认证；无法从界面删除目录 Provider 的存储凭据（删除配置时若 Host 保留凭据还需另处清理）；settingsPath 为空的已注册行仍走通用凭据编辑器且不写 profile；未在 live Host 验证「无 apiKeyEnv 的目录 profile 补填密钥后保存生效」；无 Compose/截图/真机验证。
- **模型发现元数据落库：name/contextWindow/maxTokens/input（2026-12-22，feat/discovered-model-metadata）**：上一轮「获取可用模型」只把勾选的 ID 写入 modelsText，发现接口返回的名称/上下文/输出上限/输入模态被丢弃；本轮在更新列表并保存时一并写入 profile。
  - **数据**：`DiscoveredModel` 增加 `inputModalities: List<String>?`（解析 `inputModalities` 字符串数组，跳过空白，空数组视为 null）；新增私有 `applyDiscoveredModelMeta(item, meta)`：非空 name、正数 contextWindow/maxTokens、非空 inputModalities 分别写入模型条目的 `name/contextWindow/maxTokens/input`（JSON 数组），发现未提供或为 0/空的字段不覆盖原有高级配置。
  - **落库**：`mergeCustomProviderProfile(existing, input, keyRef, modelMeta = emptyMap())` 对表单中的每个模型 ID 应用 `modelMeta[id]`，仍保留旧条目的 reasoningEfforts/compat/headers 等字段；`customProviderProfile(input, modelMeta = emptyMap())` 对新 Provider 同样应用元数据。
  - **UI**：`CustomProviderAddOverlay` 增加 `discoveredMeta` 状态；「更新列表」时把本次发现的勾选模型加入 meta 并更新 modelsText；保存时传 `discoveredMeta` 给 merge/custom 构造；模型 ID 说明文案更新为「获取可用模型并更新列表时会把模型名称、上下文/输出上限与输入类型一并写入 models；推理档位、兼容性等其余高级配置仍可在 Web 端调整。」。
  - **测试/验证**：`NativeCustomProviderTest` 的发现解析测试补充 `inputModalities` 断言，并新增 1 项（merge 保留原有 reasoningEfforts/compat，覆盖 name/context/maxTokens/input；contextWindow=0 保留旧 5、maxTokens 新增、无 name 不清旧；新 ID m3 写入 name/context/input 无 maxTokens；customProviderProfile 对 d1 应用元数据、d2 仅 id；displayName 保留、无密钥时不写 apiKeyEnv；方法 6/全量 294）；全量 Android **294 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：只落库 name/contextWindow/maxTokens/input；reasoningEfforts、compat、defaultContextWindow/headers/retryPolicy 等仍仅 Web；发现未提供某字段时不会清除/移除旧高级字段（仅保守覆盖）；用户在应用发现列表后手动改 modelsText 时，已应用 ID 的元数据仍随保存写入（移除 ID 则不写）；不是逐模型高级编辑器；`inputModalities`→profile `input` 字段名按 Host pi-ai 类型推断，未在 live Host 校验保存/回读；未做 Compose/截图/真机验证。
- **模型提供商「获取可用模型」与选择列表（2026-12-22，feat/provider-model-discovery）**：Web 自定义/目录模型提供商可点「获取可用模型」并勾选服务端返回的模型；Android 此前只能手输模型 ID，本轮补齐发现与勾选替换。
  - **协议解析**：`NativeCustomProvider.kt` 将 `isHttpUrl` 放开为 internal；新增 `DiscoveredModel(id,name,contextWindow,maxTokens)`、`ModelDiscoveryOutcome`、`parseModelDiscoveryEnvelope`（解析 `{ok:true,value:[...]}`，跳过空 id、按 id 去重，读取 name/contextWindow/maxTokens >0；失败返回 error code/message；格式异常返回「响应格式异常」）与 `modelDiscoveryErrorMessage`（`llm/model-discovery-rejected` 回退「提供商拒绝或模型列表获取失败」、有 message 显示 message/带 code、无信息回退「获取模型失败，请稍后重试。」）。
  - **表单 UI**：`CustomProviderAddOverlay` 新增 discoveredModels/discoverOpen/discoverSelected/discoverSearch/discoverLoading 状态；模型 ID 标题行右侧新增「获取可用模型」按钮（请求中显示「正在询问提供商…」并禁用）；`fetchModels` 先校验 Base URL 为 http/https，再以 `{baseURL, api=当前协议, provider=editingRow?.provider, apiKey=输入非空时}` 调 `rpcIo(activity, "llm/discoverModels", {settingsNs:"llm-pi-ai", request})`；成功打开 `DiscoveredModelsSheet`（标题「选择模型」、说明「以下是模型提供商的可用模型，勾选的模型即为模型列表。」、空列表提示「该提供商没有列出任何模型，请手动添加。」、搜索 id/name、全选/取消全选（仅当前过滤结果）、已选 N/M、勾选行显示 id/name/上下文与输出 token、未选提示「请至少保留一个勾选的模型。」、取消/更新列表）；点「更新列表」将 modelsText 替换为按发现顺序勾选的 ID（每行一个）并关闭；失败在表单内显示「获取模型失败：…」。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（有效模型 2 个（含 name/context/maxTokens，空 id 跳过、0 容量忽略）；空数组；`llm/model-discovery-rejected` code/message；错误文案映射（message、code+message、拒绝回退、无信息回退）；非法 JSON；测试总数 5/全量 293）；全量 Android **293 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：请求只带表单输入的 apiKey 或 editingRow 的路由提示，编辑时留空密钥依赖适配器已存凭据的路径未在 live Host 验证；无 OAuth 登录引导/设备流；发现请求未传 AbortSignal、无取消按钮（仅本地 loading 禁用）；发现的上下文/输出容量仅展示，不写回 profile（模型仍只写 ID，高级模型字段需 Web）；搜索仅按 id/name 本地过滤，无分页；不同协议/提供商的发现支持与错误由 Host 返回；未做 Compose 交互/截图测试，未真机验证。
- **设置 → 模型：从内置目录添加第三方提供商（2026-12-22，feat/catalog-provider-add）**：上一轮支持自定义 Provider 创建/编辑后，内置目录中尚未添加的 OpenAI/Anthropic 等提供商仍只能通过 Web 或直接改配置；本轮补齐目录 Provider 的移动端添加入口。
  - **数据/校验**：`NativeCustomProvider.kt` 新增 `catalogProviderProfile(existing, keyValue, keyRef)`：以已有 profile 为底保留高级字段；填写密钥时写入 `apiKeyEnv=keyRef`，留空时保留原 profile（或物化空 `{}` profile）；新增 `catalogProviderKeyError`（可留空；非空拒绝 Bearer 前缀、首尾引号、空格/换行）。
  - **UI**：`ModelsPage` 将添加区拆为两个虚线按钮「添加自定义模型 API」（既有）与「从内置目录添加提供商」；新增全屏 `CatalogProviderAddOverlay`：从 `state.providers` 过滤 `!isAccount && !declared && !active && settingsNs 非空 && settingsPath 非空 && 当前无 profile` 的可添加项目，单选列表（显示名称 + ID）；下方可选 API 密钥输入（密码隐藏/显示切换，说明留空使用环境认证，并展示将写入的受管凭据 ref）；提交时调用 `state.writeSet(row.settingsNs, row.settingsPath, profile)` 物化/合并 profile，若填写密钥再 `credentials/set` 到 `row.apiKeyEnv ?: derivedKeyRef`；成功关闭、toast「已添加模型提供商：…」并刷新 `loadModels` + `refreshAfterCredentialChange`；部分失败提示可到列表点「编辑」补填；无可用提供商时显示「目录中的提供商都已添加。」与返回按钮；页脚文案更新。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（空 profile 为空对象；已有 displayName/headers/models 在留空密钥时保留且不写 apiKeyEnv；填写密钥时写入 apiKeyEnv 且保留原字段；空密钥/正常 key/空格/Bearer 校验；测试总数 4 个测试方法/292 项全量）；全量 Android **292 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：可添加判断依赖 `llm/listConfigurableProviders`/`llm/listProviders` 的 active/declared 与 settingsPath/profile 状态，已通过环境激活或路径为空的目录 Provider 不会出现在添加列表；空 profile 物化与 Host schema 的兼容性、留空密钥时的环境认证路径未在 live Host 验证；未支持目录 Provider 的模型发现/OAuth 登录；添加目录 Provider 后其卡片「编辑」仍走 API 密钥编辑（非完整配置编辑，模型级高级字段需 Web）；错误提示直接展示 Host message；未做 Compose 交互测试/真机验证。
- **自动化任务运行记录展开/收起与刷新（2026-12-22，feat/jobs-history-ux）**：运行记录中的 prompt 此前固定 3 行省略且无展开入口，分页游标失效后也只能重新打开页签；本轮对齐 Web 的 delivery.expand/collapse/refresh。
  - **prompt 展开**：`NativeJobsAutomation.kt` 新增 `scheduleHistoryPromptCanExpand(prompt, maxChars=90)`；`AutoHistoryCard` 增加 `promptExpanded` 状态（按 record remember），长 prompt 默认 3 行 Ellipsis，点击「展开」改为不限行/Clip 并显示「收起」；短 prompt 不显示切换按钮；其余时间、送达会话、打开会话逻辑不变。
  - **刷新与游标恢复**：记录列表底部新增常驻「刷新」操作（`historyLoading` 时显示「正在刷新…」禁用，`historyLoadingMore` 时禁用），点击 `historyReload++` 重载第一页（同时重置分页游标/错误/loadingMore）；既有「加载更早记录/重试」项与保留期说明保留；`delivery_cursor_not_found` 文案改为「记录游标已失效，请点击「刷新」后重试」。
  - **测试/验证**：`NativeJobsHistoryTest` 在既有测试中补充 `scheduleHistoryPromptCanExpand` 断言（null/短文本 false、90 字符 false、91 字符 true；测试总数仍 291）；全量 Android **291 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：展开判定按字符数（90）而非实际行宽/换行，短而宽的 prompt 可能仍被截断却不显示按钮；展开后长 prompt 会占满卡片（无最大高度/折叠动画）；展开状态在记录重载后重置；刷新会重新拉第一页并丢失已加载的旧页（需重新加载更早）；刷新进行中未禁用「加载更早」按钮；未做 Compose 交互/截图测试，未在 live Host/真机验证 prompt 展开与刷新。
- **自动化任务推荐模板（2026-12-22，feat/jobs-recommendations）**：Web 自动化任务页提供 8 个推荐模板（每日简报、每周回顾、Issue 扫描、插件兼容检查、主题和论文追踪、分支和 worktree 清理、天气和出行、一周运动计划）；Android 此前只有手动创建/在会话中创建，本轮补齐推荐入口。
  - **模板数据**：新增 `NativeScheduleRecommendations.kt`：`ScheduleRecommendation(title, description, schedule, prompt)` 与 `SCHEDULE_RECOMMENDATIONS` 8 项，文案/计划时间/prompt 对齐 Web `recommendationZh`（每日简报 工作日 9:00、每周回顾 周五 16:00、Issue 扫描 工作日 10:00、插件兼容检查 每天 10:00、主题和论文追踪 每天 9:00、分支和 worktree 清理 周五 17:00、天气和出行 每天 7:30、一周运动计划 周日 20:00），部分 prompt 会先询问用户城市/主题/目标等细节。
  - **UI**：`NativeAutomationScreen` 新建菜单在「在会话中创建」与「手动创建」之间新增「推荐任务」项（sparkle 图标 +「从常用自动化模板开始」），点击打开 `AutoRecommendDialog`：说明「选择后会在新会话中发送对应需求，由智能体按模板创建任务；可再按需微调。」，LazyColumn（最大高 420dp）列出每项标题、计划时间、描述（2 行省略）；点击模板关闭弹窗并调用 `openInSession(recommendation.prompt)`（`openInSession` 改为可传入 prompt，默认仍为「请根据需求创建一个自动化任务。」），创建新会话→发送该 prompt→`onOpenSession` 进入聊天；会话创建/发送逻辑与既有「在会话中创建」共用。
  - **测试/验证**：新增 `NativeScheduleRecommendationsTest` 1 项（数量 8、标题唯一、标题/描述/计划时间非空、prompt 长度与包含「title」及「自动化任务」、首尾项、询问细节模板存在）；全量 Android **291 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：模板硬编码自当前 Web 中文文案，Web/Host 更新或切换语言时不会同步；仅中文，与当前中文界面一致；点击推荐只发送 prompt 到新会话，由智能体/命令创建任务，并非直接写入 schedule（提示中要求先询问细节的模板需用户回应）；`sessionBusy`/创建会话失败沿用既有 toast；未在 prompt 预览完整文案，仅显示标题/时间/描述；未在 live Host/真机验证推荐→新会话→智能体建任务全链路。
- **Goal 设定目标与完成目标（2026-12-22，feat/goal-create-complete）**：此前手机端只能对已有目标编辑/暂停/继续/清除，无法独立设定目标或把目标标记完成；本轮补齐 `goals/create` 与 `goals/complete` 的移动端入口。
  - **协议**：`NativeClientActivity` 新增 `goalCreate(sessionId, objective, maxGoalRounds?)`（`goals/create`，request 仅带 objective，可选 maxGoalRounds）与 `goalComplete(sessionId, goalId, revision)`（`goals/complete`，带 CAS ref），均返回完整 envelope；`NativeGoal.kt` 新增 `goalCanComplete(goal)`（非 complete 且 `goalPhaseLabel` 可见的 active/paused/blocked）。
  - **UI**：`GoalEditDialog` 增加 `creating` 模式（标题「设定目标」/说明长期目标自动续跑/忙碌「正在创建目标…」/按钮「创建目标」）；`GoalDock` 新增「完成」操作（`goalCanComplete` 时显示）；聊天「更多操作」菜单在无当前目标或当前目标为 complete 时显示「设定目标」，打开创建弹窗；提交 `submitGoalCreate` 调 `goals/create`，成功关闭弹窗、`goalReloadKey++` 重载并 toast「目标已创建」，错误按 `goalErrorMessage` 展示，`ALREADY_EXISTS/STALE/NOT_FOUND/no current goal` 时追加重载；`performGoalAction` 支持 `complete`，成功把返回的 complete 目标写回、关闭确认框、toast「目标已完成」并重载；点击「完成」先弹出 `MobConfirmDialog`（标题「完成这个目标？」、正文说明停止自动续跑/目标保留/需重新设定、确认「完成目标」）；既有编辑/暂停/继续/清除逻辑保持。
  - **测试/验证**：`NativeGoalTest` 新增 1 项（goalCanComplete 对 active/paused/blocked/complete/null；`goals/create` 仅返回 ref 的成功 envelope 解析为 ok 且 goal 为空；测试总数 4）；全量 Android **290 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：创建弹窗未暴露 maxGoalRounds（使用 Host 默认 256）；未接 `goal/activation-changed` 实时推送（依赖运行态切换/events/ready/操作后重载）；「设定目标」入口仅根据本地 goal 状态显示（目标读取失败/尚未加载时也可能显示，Host 会拒绝并映射错误）；完成确认仅客户端提示，目标完成后 GoalDock 隐藏；未在 live Host/真机验证 create/complete 往返、ALREADY_EXISTS 冲突与重载；未做 Compose 交互/截图测试。
- **自动化任务「清除已结束任务」批量清理（2026-12-22，feat/jobs-clear-ended）**：Web 自动化任务列表可一次清除全部已结束任务及其运行记录；Android 此前只能逐条进详情删除，本轮补齐 `schedule/deleteInactive` 批量清理。
  - **协议解析**：`NativeJobsAutomation.kt` 新增 `ScheduleDeleteInactiveOutcome` 与 `parseScheduleDeleteInactiveEnvelope`：解析 `{ok:true,value:{deleted:N}}`（兼容 value 为数字）；非 ok 返回 Host message 或「清除任务失败，请稍后重试」；格式异常/空串返回「清除任务响应格式异常」。
  - **列表 UI**：`NativeAutomationScreen` 新增 `endedCount`（catalog 中 status=ended 数量）、`clearingEnded`、`clearEndedConfirm`；结束任务数 >0 时在筛选 tabs 下方显示「清除已结束任务（N）」链接（清理中显示「正在清理已结束任务…」并禁用）；点击打开 `MobConfirmDialog`（标题「清除 N 个已结束任务？」、正文与 Web 一致：任务及运行记录永久删除，不影响开启/暂停任务、原会话与已排队消息、确认「确认清除」、进行中「正在清理…」、危险色）；确认后 IO 调 `activity.rpcEnvelopeRaw("schedule/deleteInactive", "{}")`，成功 toast「已清除 N 个已结束任务」/「没有可清理的已结束任务」/单数文案，并从本地 catalog 先移除 ended 任务后 `reloadKey++` 重载；失败 toast 并关闭确认框；详情页单条删除逻辑不变。
  - **测试/验证**：`NativeJobsHistoryTest` 新增 1 项（deleted 0/3 JSONObject、数字 value、无错误、Host 错误 message、空 error 回退、非法/空响应；测试总数 3）；全量 Android **289 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：入口仅在列表且 endedCount>0 时显示，详情页打开时不显示；批量清理走 raw envelope（未加 Rust typed 包装）；错误仅展示 Host message 或通用回退；成功时先乐观过滤再重载，重载期间列表显示 loading；没有撤销（与 Web 相同永久删除）；未在 live Host 实际生成 ended 任务验证 deleteInactive 返回 deleted 数与刷新；未做 Compose 交互测试/真机验证。
- **终端选区「打开链接」（2026-12-22，feat/terminal-open-url）**：终端长按选词时 URL 会被完整选中，但此前没有打开入口；本轮在选区操作条中识别 http(s) URL 并提供「打开链接」。
  - **URL 识别**：`NativeTerminalSelection.kt` 新增 `terminalUrlFromSelection(text)`：正则匹配 `http(s)://`（大小写不敏感），去除尾随 `.,;:!?` 与不成对的 `)` / `]`，用 `java.net.URI` 校验 host 非空；拒绝 `ftp://`、空地址、无 host 文本；返回原始大小写 URL。
  - **选区 UI**：`TerminalTabBody` 使用 `LocalUriHandler`，对当前选区通过 `engine.snapshot(renderPalette, scroll).selectedText(current)` 计算 URL（`remember(current, renderVersion, scroll)`）；`TerminalSelectionBar` 新增 `url` 与 `onOpenUrl` 参数，仅识别到 URL 时在「复制」前显示「打开链接」操作（testTag `terminal-open-url`）；点击调用系统 URI handler，复用 `copyHint` 气泡反馈「已打开链接」/「无法打开链接」并在 1.5s 后消失；该 bar 的复制/粘贴/全选/取消与长按选词/拖动维持不变。
  - **测试/验证**：`NativeTerminalSelectionTest` 新增 1 项（普通 URL 含 query/hash、文本中 URL、尾随句点、不成对右括号剔除、成对括号保留、大写 scheme、非 URL、ftp、缺 host、空串；测试总数 7）；全量 Android **288 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅识别 http/https（不支持 ftp/mailto/file 等）；一个选区只取首个 URL；采用正则+URI 的启发式解析，未按 RFC 3986 处理所有非法字符；尾随标点/不成对括号会剔除（可能误删合法 URL 末尾的 `.` 或 `)` 场景）；是否显示「打开链接」依赖长按后的选区文本；打开依赖系统 URI handler，失败仅 toast；选区操作条新增一个按钮，极窄屏可能拥挤；无 Compose 交互测试验证 URI 打开与气泡；未做真机点验。
- **终端 watch 自动打开外部新建终端（2026-12-22，feat/terminal-watch-autopen）**：此前 Web/Agent 在其他端新建终端时，手机端已打开的面板只会同步已有 tab 的状态，不会自动出现新终端；本轮 watch 帧中检测新 ID 并自动恢复 tab。
  - **判定逻辑**：`NativeTerminalAgent.kt` 新增 `terminalWatchAutoOpenIds(previousIds, currentIds, openTabIds, excludedIds)`：返回当前 watch 帧中不在已打开 tab、不在排除集合（本地已关闭/正在关闭）且不在上一帧（上一帧为 null 时允许当前所有未打开项）的终端 ID；保证已有 tab、正在关闭、本地刚关闭但 Host 尚未移除的终端不会被重复/复活打开。
  - **面板接入**：`NativeTerminalPanel` 新增 `locallyClosedIds` 状态；`closeTab` 成功移除 tab 时记录该 ID；watch 帧处理顺序改为：更新已有 tab 的 Host info → 标记上一帧存在但当前消失的 tab missing → 对本地已关闭集合与当前 ID 求交（Host 已移除后清理）→ 计算 `externalNewIds`（排除本地关闭/关闭中）→ 对每个新 ID 创建 `TerminalEngine(initialInfo=info, initialEnvironment=bootstrap.environment)`、加入 tabs、将 `activeId` 切到新终端并 `start()`（attach 获取 snapshot）；随后更新 `seen`。watch 失败退避与 local create/restore 逻辑保持。
  - **测试/验证**：`NativeTerminalAgentTest` 新增 1 项（首帧允许打开未在 tab 的新 ID；后续帧仅打开上一帧没有的 ID；已在 tab/被排除的 ID 不打开；全是旧 ID 时为空）；全量 Android **287 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：新外部终端出现时会自动切到该 tab，若用户正在另一终端输入可能被打断（Agent/外部打开优先提示的权衡）；依赖 watch 流，watch 断线超过 6 次退避后不再自动打开；本地关闭成功且 Host 尚未移除时靠 locallyClosedIds 防复活，若面板被关闭重建后同一终端仍在 Host 保留集合则会重新恢复；watch 首帧也会自动打开 bootstrap retained list 未包含的终端；无 Compose 交互测试验证 tab 切换/attach 过程；未在 live Host/真机用真实外部新建终端验证。
- **HTML 预览 line-height 与容器裸文本样式继承（2026-12-22，feat/html-line-height）**：上一轮补齐 font-size 后，正式支持 CSS `line-height`（绝对/倍数/百分比），并修复 div 等容器下直接文本节点不继承容器内联/样式表样式的问题。
  - **解析/继承**：`NativeHtmlInlineStyle.kt` 新增 `lineHeightSp`（绝对 px/pt/sp，钳制 10..72）与 `lineHeightMultiplier`（unitless 或百分比，限制 0.8..3.0），两者互斥，后出现的 line-height 声明会清掉另一种；`mergeHtmlInlineStyle` 中任一覆盖值存在则整体覆盖祖先 line-height；`parseCssLineHeightSp` / `parseCssLineHeightMultiplier`；`em/rem/normal/calc` 等忽略；`NativeHtmlStylesheet.kt` 的继承声明加入 line-height（绝对值用 `cssNumberText(...)+"px"`，倍数直接数字），新增 `cssNumberText` 复用字号/行高格式化。
  - **渲染**：`HtmlBlockChildren` 增加 `inheritedStyle`，直接 `TextNode` 现在按容器有效样式构建 AnnotatedString（颜色/背景/粗斜体/下划线/字号）并按容器样式计算 base 字号、line-height 与 text-align；`HtmlPreviewBody`、blockquote、div/section/article/main/header/footer 及 nav/aside/figure/figcaption（并入块容器分支）、兜底块容器调用处均传入父元素 `parseHtmlStyleAttribute(el.attr("style"))`；`<p>` 使用块级 line-height（绝对/倍数/默认 fontSize×1.64）；标题按块级字号与 line-height（未指定时保持原层级/有块字号时 ×1.35）；新增 `htmlAlignOf` / `htmlLineHeightSp` 公共 helper。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（line-height 30px、unitless 1.5、150%、1.5em 忽略、5 越界忽略、1px/200px 钳制 10/72；样式表 .lead 的 30px 行高连同红色/18px/粗体/居中被继承；子级内联 line-height:1.8 覆盖继承绝对值并清空 lineHeightSp；测试总数 6）；全量 Android **286 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：line-height 绝对钳制 10..72sp、倍数限制 0.8..3.0；仅段落/标题/块容器裸文本/body 直文消费块级 line-height，列表项目符号、表格单元格与行内 span 仍沿用各自基础行高估算；`line-height: normal`、`em/rem/calc` 忽略；直文继承仅覆盖直接 TextNode，嵌套行内元素仍走既有 htmlInline 样式处理；含 `font-size` 的容器直文与子块继承已支持但表格/列表局部对齐仍有限；仍无 JS/iframe/外部 CSS，完整 CSS 需 WebView；未做真机/截图视觉验证。
- **HTML 预览 font-size 支持（2026-12-22，feat/html-font-size）**：原生 HTML 预览此前只消费颜色/粗斜体/下划线/对齐，无法表达字号层级；本轮为内联 style 与 `<style>` 样式表加入绝对字号与继承，提升移动端阅读层级还原。
  - **解析/继承**：`NativeHtmlInlineStyle.kt` 的 `HtmlInlineStyle` 新增 `fontSizeSp`；`parseCssFontSizeSp` 仅接受绝对单位 `px` / `pt`（×4/3）/ `sp`，统一映射到 sp 并钳制 `8..48`，忽略 `em/rem/%/关键字`；`mergeHtmlInlineStyle` 支持覆盖继承字号，`htmlInlineStyleHasSpan` 计入字号；`NativeHtmlStylesheet.kt` 的 `inheritedCssDeclarations` 新增 `font-size`（`cssFontSizeHex` 格式化），父级有效字号可下传子元素且子级声明覆盖。
  - **渲染**：`pushHtmlInlineStyle` 把字号压入 `SpanStyle(fontSize=...)`，所有行内文本/标题/列表/表格单元格/根元素样式均生效；`<p>` 按块级 `font-size` 设置 base 字号（默认 14sp）与 lineHeight（字号×1.64）；`h1-h6` 按块级字号覆盖默认标题字号、lineHeight 取字号×1.35（无 font-size 时保持原有 22→13sp 层级）。
  - **测试/验证**：`HtmlStylesheetTest` 新增 1 项（px/pt/钳制 8/48、em/%/large 忽略、内联 18px、样式表 .box 18px 与 .big 22px 继承/覆盖、span 12px；测试总数 5）；全量 Android **285 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅绝对 px/pt/sp，不支持 em/rem/%/关键字/`font` 简写；字号钳制 8..48sp；未支持 `line-height` 属性（正文/标题使用估算倍数）；列表项目符号、表格单元格与行内 span 的基础 lineHeight 仍按默认字号估算，超大字号可能略拥挤；直接位于 div 等容器下的裸 TextNode 尚不继承容器内联样式（子元素继承已支持）；无 font-family/font-stretch 等；未做真机/截图视觉验证。
- **设置 → 模型：编辑自定义 Provider 基础配置（保留高级字段）（2026-12-22，feat/custom-provider-edit）**：上一轮支持添加自定义模型 API 后，自定义提供商卡片「编辑」仍只能修改 API 密钥；本轮扩展为可编辑协议 / Base URL / 模型 ID / 密钥，同时保留手机端表单未暴露的高级 profile 字段。
  - **编辑/合并逻辑**：`NativeCustomProvider.kt` 的 `validateCustomProvider` 增加 `editing` 参数（编辑时 Google Gemini 允许密钥留空以保留现有凭据，新建仍必填）；新增 `customProviderInputFromProfile(route, profile)` 回填表单（name/api/baseURL/models 仅 id/密钥留空）；新增 `mergeCustomProviderProfile(existing, input, keyRef)`：以现有 profile 深拷贝为底，移除/更新 `displayName`（清空即删除）、更新 `api`/`baseURL`、按输入模型 ID 顺序重建 `models` 并保留同 id 模型的原有高级字段（新 id 仅写 id；被移除的模型丢弃）、密钥非空时写入 `apiKeyEnv=keyRef`（留空保留原值），其余 headers/retry/模型元数据等高级字段原样保留。
  - **UI**：`CustomProviderAddOverlay` 增加 `editingRow` 编辑模式：以现有 profile 预填 Provider ID（只读）/显示名称/协议/Base URL/模型 ID，API 密钥留空并提示「留空保持现有密钥」；标题/说明/按钮（保存中…/保存）/底部提示按编辑态切换；提交时写回 `row.settingsNs` 的 `row.settingsPath`（合并 profile），密钥写 `row.apiKeyEnv`（缺省派生 ref）；成功后回调关闭、toast「已更新模型提供商：…」并刷新模型/凭据。`ModelsPage` 的编辑回调对 `declared && settingsPath 非空` 的自定义 Provider 打开配置编辑，内置/目录 Provider 仍走原 API 密钥编辑；页脚说明同步。
  - **测试/验证**：`NativeCustomProviderTest` 新增 1 项（从现有 profile 回填表单；合并保留 headers/retry/同 id 模型 name/contextWindow/reasoningEfforts，移除模型丢弃、新模型仅 id，清空 displayName 删除，密钥留空保留 apiKeyEnv/填写更新；编辑态 Gemini 空 key 通过、新建仍必填）；全量 Android **284 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：协议列表仍硬编码四种；Provider ID 编辑不可改（需新路由请重新添加）；模型级高级字段（显示名/上下文/输出上限/推理档位/输入模态）在手机端不可编辑，但同 id 保留；模型重排仅通过文本顺序，改 id 会丢失旧模型高级字段；清空 displayName 会删除该字段；密钥留空且原 profile 无 apiKeyEnv 时不会自动补 apiKeyEnv；`merge` 基于打开时读取的 profile，若期间 Web 端修改高级字段后保存可能覆盖（并发窗口）；未在 live Host/真机验证编辑写入、Host schema 拒绝、凭据失败与刷新；内置 Provider 的高级编辑仍仅 Web 端；未新增删除流程改动。
- **设置 → 模型：添加自定义模型 API 提供商（2026-12-22，feat/custom-provider-add）**：此前「添加模型提供商」只有占位说明，本轮对齐 Web 的 CustomProviderCard，提供手机端创建自定义 Provider 的最小表单（创建后仍可在卡片编辑 API 密钥或 Web 端调整高级模型参数）。
  - **校验/载荷**：新增 `NativeCustomProvider.kt`：`CustomProviderInput` / `CustomProviderErrors`；`validateCustomProvider` 校验 Provider ID（小写字母开头、仅小写字母数字与连字符、不能与现有 routes 重复）、协议（四种已知协议）、Base URL（http/https 且 host 非空）、模型 ID（逗号/换行/中文逗号分割、非空、去重、重复报错）、API 密钥（可留空但 Google Gemini 必填；拒绝空格/Bearer 前缀/首尾引号）；`parseCustomProviderModelIds`、`deriveCustomProviderKeyRef`（route 大写非字母数字转下划线 + `_API_KEY`）、`customProviderProfile` 生成 `{displayName?, apiKeyEnv?, api, baseURL, models:[{id}]}`。
  - **设置 UI**：`ModelsPage` 的「添加模型提供商」由占位 info 改为打开全屏 `CustomProviderAddOverlay`：Provider ID、显示名称（可选）、四种协议单选行、Base URL、API 密钥（密码隐藏+显示切换、可留空说明）、模型 ID 多行输入，逐字段错误、失败信息与取消/添加按钮；提交时合并 `state.providers` 与 `llm-pi-ai` 当前 `providers` 键判重；先通过 `state.writeSet("llm-pi-ai", ["providers", route], profile)` 写入完整 profile（沿用 settings/mutate 与 expectedRevision/冲突重读），如填写密钥再 `credentials/set` 到派生 ref；成功后回调父层关闭、toast、`state.loadModels()` + `refreshAfterCredentialChange(ref)`；若配置写入成功但密钥保存失败，提示提供商已添加并可到卡片「编辑」补填密钥。页面底部说明高级配置仍建议 Web 端。
  - **测试/验证**：新增 `NativeCustomProviderTest` 2 项（校验矩阵：空/非法/已存在 route、协议/URL/模型重复、Gemini 必填 key、Bearer/引号/空格 key；模型分割、key ref 派生、profile 含可选 displayName/apiKeyEnv 与 models 仅 id）；全量 Android **283 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅创建，不提供自定义 Provider 的完整编辑（已有提供商仍仅 API 密钥编辑/删除；模型显示名、上下文/输出上限、推理档位、输入模态、headers 等高级字段需 Web 端）；协议列表硬编码四种常见 pi-ai 协议，未从 Host 校验证书动态发现；模型项只写 id，不做模型发现/筛选；非 Gemini 协议密钥可留空（可能产生未配置凭据的提供商，需之后再填）；依赖 `llm-pi-ai` 命名空间与设置 schema；`writeSet` 冲突重读后重试未再次检查 route 是否被占用（极小并发窗口）；未在 live Host/真机验证创建、Host schema 拒绝提示、冲突与凭据失败路径；未新增删除/编辑高级配置。
- **HTML 样式表：后代/子代选择器、文本样式继承与语义容器标签（2026-12-22，feat/html-css-combinators）**：继续完善原生 HTML 预览的安全 CSS 子集，支持 `div p` / `div > p` 组合选择器、父级文本样式继承，并放行常见语义容器标签，避免 `<section>` 等被 Jsoup 净化时扁平化。
  - **选择器/级联**：`NativeHtmlStylesheet.kt` 改为 `HtmlCssCompound` + `HtmlCssPart(combinatorFromPrev=null/" "/">") + `HtmlCssSelector`；支持标签/class/id 复合的连写及空格后代与 `>` 直接子代组合，specificity 为各复合权重之和；拒绝兄弟 `+~`、伪类 `:`、属性 `[]`、通配 `*`、前导/尾随/连续组合器；匹配从右向左对父/祖先链回溯；`applyHtmlStyleSheet` 遍历 `body.allElements`（含 body），使 body 级样式也可下传继承。
  - **样式继承**：新增 `inheritHtmlStyles`：按前序把父元素有效样式（已含样式表与内联）中的 `color` / `font-weight` / `font-style` / `text-decoration` / `text-align` 以声明形式前置到子元素 style（`background` 不继承；子元素自身样式仍在后覆盖）；颜色转为 `#RRGGBB` 声明（alpha 不保留）。在 `sanitizeHtmlPreview` 中样式表应用后无条件调用，父级容器文本色/对齐等可下传子块。
  - **语义标签**：`htmlSafelist` 放行 `section/article/main/header/footer/nav/aside/figure/figcaption`（仍不允许 style/script/iframe/事件属性），渲染器既有块级/递归分支自然处理；`<section>` 嵌套不再被扁平化。
  - **测试/验证**：`HtmlStylesheetTest` 新增/调整 2 项（原始数 2 → 4）：后代/子代选择器直接子级 vs 深层子级差异、兄弟/伪类/属性/非法组合器忽略；父级颜色/粗体/居中对齐继承、背景不继承、子级内联覆盖；原有样式表级联、at-rule 忽略、class/id 解析断言随新选择器模型更新；全量 Android **281 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：不支持兄弟 `+~`、伪类、属性、通配选择器与 `@media`/`@supports`；继承仅限 color/font-weight/font-style/text-decoration/text-align（无 background、font-size、line-height 等），继承色 alpha 丢失；`normal/none` 不能重置祖先的粗斜体/下划线；新增 nav/aside/figure/figcaption 仅按通用块/行内容器渲染，无专门语义样式；仍无外部 `<link>` CSS、CSS 变量、JS/iframe，完整浏览器 CSS 仍需 WebView 决策；未做真机/截图视觉验证。
- **HTML 预览安全样式表子集（`<style>`/class/id 选择器）（2026-12-22，feat/html-stylesheet）**：上一轮支持元素内联 style 后，本轮加入 `<style>` 标签的简单选择器与级联，提升 Web 端 HTML 文档预览的对齐度，同时不引入 CSS/JS 引擎。
  - **样式表解析**：新增 `NativeHtmlStylesheet.kt`：`HtmlCssSelector`（tag/id/classes + specificity）；`parseHtmlCssSelector` 仅接受标签、`.class`、`#id` 及连写组合（如 `p.note`、`.a.b`、`p.note#lead`），拒绝含空白/后代/子代/兄弟/伪类/属性选择器及 `@`；`stripHtmlCssAtRulesAndComments` 按花括号平衡跳过注释与 `@media/@supports/@font-face/@import` 等 at-rule 整块，避免内部规则泄漏；`parseHtmlStyleSheet` 解析逗号分隔选择器列表与声明文本；`applyHtmlStyleSheet` 对 `body` 下元素匹配规则，按 specificity 升序、同权重按顺序拼接声明并前置到元素原有 `style` 属性（原有内联声明仍在最后覆盖）。
  - **净化/渲染接入**：`sanitizeHtmlPreview` 在 Jsoup.clean 前用 `Jsoup.parse(html).select("style")` 抽取样式表文本，clean 后对 body 调用 `applyHtmlStyleSheet`；`htmlSafelist` 对 `:all` 放行 `style/class/id`（class/id 仅用于样式表匹配，不执行脚本/DOM 查询）；脚本、iframe、事件属性、外部资源仍被清除；后续渲染继续由 `parseHtmlStyleAttribute` 消费白名单属性（颜色/背景/粗斜体/下划线/删除线/对齐），`url()/expression()/var()` 等声明即使保留在 style 属性中也会被忽略。
  - **测试/验证**：新增 `HtmlStylesheetTest` 2 项（含标签/类/id/复合选择器/逗号列表的级联、内联 style 覆盖、style/script 移除、子代/伪类/@media 不生效；解析仅保留合法选择器与 specificity、忽略复杂/属性/@media 选择器与不安全声明）；全量 Android **279 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：不支持后代/子代/兄弟/伪类/属性选择器与 `@media/@supports`；无外部 `<link>` CSS、无 CSS 变量/继承/动画；仅消费与内联 style 相同的白名单属性；不支持 normal/none 覆盖祖先粗斜体/下划线；容器 div/列表/引用上的颜色与对齐不下传子块；class/id 会保留在净化后的 DOM 中（仅样式匹配使用）；`style` 属性内可保留未识别声明文本但不执行；样式表嵌套/字符串含特殊花括号等边缘 CSS 可能被忽略；仍无任何 JS/iframe，完整浏览器 CSS 需 WebView 决策；未做真机/截图视觉验证。
- **PDF 预览「复制本页」文本（2026-12-22，feat/pdf-copy-page）**：PDF 预览此前只能看/搜索/缩放，无法把当前页文字带到别处；本轮在 HUD 增加「复制本页」，适配手机无文本选区/Ctrl-C 的使用场景。
  - **文本提取**：`NativePdfTextSearch.kt` 新增 `PdfPageTextResult`（Text/Empty/Unavailable）与 `readPdfPageText(context,file,pageIndex)`：每次独立 `PdfTextSearcher` 打开并在 finally 关闭；`available=false` 返回 Unavailable；`pageText` 为空或页码越界返回 Empty；成功返回 `Text(normalized)`；沿用 PDFBox-Android 对空白折叠后的页面文本。
  - **预览 UI**：`PdfPreviewBody` 增加 `LocalContext`、`copyBusy`、`copyHint`（1.8s 自动消失）；HUD 在「搜索」后新增「复制本页」按钮（忙碌时「复制中…」且 disabled）；点击后在工作线程读取当前页（`currentPage-1`），成功用 `ClipboardManager.setPrimaryClip(ClipData.newPlainText("PDF 第 N 页", text))` 复制，并在 HUD 上方气泡反馈「已复制第 N 页文本」；空页/不可用/失败分别提示「此页没有可复制的文本」「无法读取此 PDF 的文本（可能已加密或损坏）」「复制失败：…」；缩放/搜索/页码跳转/渲染逻辑保持不变。
  - **测试/验证**：`NativePdfTextSearchRobolectricTest` 新增 1 项（真实 PDF 两页：首页返回 Text 且包含原文；空白页与越界页码返回 Empty；非 PDF 文件返回 Unavailable）；全量 Android **277 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅复制当前整页（normalize 后文本），无按选区/多页范围/表格结构复制；扫描图片型 PDF 无文本层（无 OCR）会得到空或不可用；加密/损坏 PDF 可能不可用；每次复制重新打开 PDDocument；HUD 按钮增多，极窄屏可能偏挤；仅读当前可见首页（滚动后以首可见项为准）；未做真机/截图交互验证。
- **会话未读状态与标记未读（2026-12-22，feat/session-unread）**：接入 Host `sessionStatus`，在手机端显示未读圆点、把会话菜单「标为未读」落地，并在打开/前台查看会话时自动已读。
  - **协议/状态**：新增 `NativeSessionRead.kt`：`SessionReadState`（completedTurn/failed/readTurn/manualUnread；`unread = manualUnread || completedTurn > readTurn`）；`SessionStatusFrame` baseline/changed；`parseSessionStatusFrame` 兼容 `{type,baseline items}/{type,changed state}` 与 value 包裹形态，忽略空 sessionId/格式异常；`applySessionStatusFrame` baseline 全量替换、changed 单项 upsert；`sessionUnreadIds` / `sessionUnreadFailedIds`；`sessionReadActionArgs(sessionId,type,throughTurn)`（unread 不带 throughTurn，read 带）；`parseSessionMarkEnvelope` 将 `session-status/not-found` 映射「会话已不存在。」、`session-status/unavailable` 映射「未读状态暂不可用，请稍后重试。」、其他用 Host message 或「更新未读状态失败，请稍后重试。」；`followSessionReadStatus(activity, onFrame)` 经 `activity.openRawStream("sessionStatus/follow")` 在 IO 阻塞读取、Error/End/Closed 3s 后重连、取消时 shutdown。
  - **MobileDshApp 集成**：新增 `sessionReadStates`、`autoReadAcked` 与 `appResumed`（Lifecycle observer 同步）；按 `activity.clientGeneration` 启动 follow 流；`selectSession` 统一调用 `markSessionRead`（乐观清 manualUnread 并把 readTurn 推进到 completedTurn，实际发 `sessionStatus/mark` type=read；失败回滚）；抽屉「标为未读」调用 `markSessionUnread`（乐观置 manualUnread、发 type=unread，失败回滚并 toast）；`LaunchedEffect(selectedSession, sessionReadStates, appResumed)` 在应用 RESUMED、非手动未读且 completedTurn>readTurn 时自动已读，每个 completedTurn 只自动尝试一次避免失败重试循环；通知打开、Fork 子会话、Agent Team 子会话、自动化打开会话均改走 `selectSession`。
  - **抽屉 UI**：`NativeSessionDrawer` 新增 `unreadIds`/`unreadFailedIds`/`onMarkUnread`；`DrawerSessionRow` 在标题后显示 7dp 未读点（普通 accent、未读且 failed 用 error 色）；会话菜单「标为未读」不再占位提示；既有 running/pinned/archived 状态位与排序/归档/重命名等逻辑不变。
  - **测试/验证**：新增 `NativeSessionReadTest` 2 项（baseline/changed 解析含 value 包裹与空 id、unread/failed 规则、apply 替换与 upsert；read/unread action 参数与 mark envelope 各错误码/回退）；全量 Android **276 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：sessionStatus/follow 走 raw stream（未加 typed 包装）；`selectSession` 时若未读 baseline 尚未到达则不会立即发 read，后续 completedTurn 变化由自动已读处理，但手动未读可能保留到再次打开；应用后台不自动已读（与 Web 可见性门控一致，但未监听浏览器 focus 等更细粒度）；未读点只显示在主抽屉会话行，搜索建议行/其他页面不显示；仅用「打开」清手动未读，无独立「标为已读」菜单；follow 断线固定 3s 重连无退避；未在 live Host/真机点验未读往返、失败回退与流重连。
- **xlsx 条件格式 dxf 边框（2026-12-22，feat/xlsx-dxf-border）**：条件格式的 differential style 之前只解析填充/文字色/粗体，仅有边框的 dxf 规则会被跳过；本轮补齐 dxf 边框颜色与线型。
  - **解析/应用**：`NativeSpreadsheetModel` 抽公共 `xlsxBorderSide(border, name, theme)`（读取 side 的 `style` 与 `color`；`none`/缺 style 忽略；颜色用 `parseExcelColor`，缺省黑色；线型走 `parseSpreadsheetBorderStyle` 的 Thin/Medium/Thick/Dashed/Dotted/Double）；普通单元格边框解析改用它，行为不变；`XlsxDxfStyle` 新增 top/right/bottom/left 与 `hasVisibleStyle`（填充/文字色/粗体/任一边框任一存在即注册规则）；`parseConditionalRules` 不再跳过 border-only dxf；`applyConditionalFormatting` 命中单元格时把 dxf 各边颜色与线型覆盖到 `SpreadsheetCell.borderTop/Right/Bottom/Left` 及对应 `border*Style`，dxf 未定义的边保留单元格原有边框，填充/文字色/粗体逻辑保持。
  - **渲染**：单元格视图已按 `SpreadsheetCell` 的边框颜色与 `spreadsheetBorderDashPattern` 绘制（含虚线/点线/双线），dxf 边框随填充/文字色一起自然显示，无需新增视图代码。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 1 项与 `dxfBorderFixture`（两张 dxf：四边不同颜色/线型的 border-only dxf；红字+粗下边框 dxf；cellXfs 默认无边框与仅上边框两种单元格样式）：断言 border-only 规则生效、不匹配单元格不应用、B1 保留原上边框且被 dxf 叠加红字/粗下边框、未定义边保持 null；全量 Android **274 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：仅支持 top/right/bottom/left，忽略 diagonal 与复杂 dxf 属性（如数字格式等）；dxf 边框缺色时与普通边框一致按黑色处理；线型沿用近似归类映射；dxf 填充仍只支持 solid；规则仍按既有优先级顺序逐条覆盖，不模拟 Excel 全部合并语义；未做真机/截图视觉验证；`xls` 仍不支持。
- **Agent 终端徽标与交还控制权 handBack（2026-12-22，feat/terminal-handback）**：补齐 Web 终端面板的 Agent/沙箱标识与「交还给 Agent」操作，解决此前 Agent 打开终端但手机端无法识别/交还的问题。
  - **协议/状态**：新增 `NativeTerminalAgent.kt`：`TerminalAgentNotice` 与 `terminalAgentNotice(info, phase)`：`showAgentBadge` 为 `origin=agent && control=agent`；`sandboxLabel` 仅在 `origin=agent` 时按 `sandboxMode` 映射「只读沙箱」/「工作区沙箱」（`danger-full-access`、user 终端为 null）；`returnable` 要求 `phase=Connected && state=running && origin=agent && control=user && !agentReleased`；无徽标且不可交还时返回 null；提示文案沿用 Web 中文（agent/sandbox/handBack hints）。`TerminalHandBackResult` + `parseTerminalHandBackEnvelope` 解析 `{ok:true,value:"returned|needs-confirmation|unavailable"}`、裸结果字符串与 `{ok:false,error}`：`terminal/unavailable` 映射「此终端已不存在，可能已关闭。」，其他错误取 Host message 或「交还终端失败，请稍后重试。」，未知/空/格式异常给出明确错误。
  - **引擎**：`TerminalEngine.handBack(confirmed)` 通过 `activity.rpcEnvelopeRaw("terminal/handBack", {agentId,id,confirmed})` 在 IO 调用（现有 typed 包装未覆盖该 Remote 方法），捕获异常；`returned` 时本地把 `info.control` 乐观更新为 `agent`，随后由 Host watch 帧确认。
  - **终端 UI**：`TerminalTabBody` 在状态条后按 `terminalAgentNotice` 渲染 `TerminalAgentBar`：Agent 强调色徽标 + 沙箱中性徽标；移动端无悬停 tooltip，直接在条内展示对应提示（最多 2 行省略）；仅可交还时右侧显示「交还给 Agent」按钮（忙碌时「正在交还…」），点击先发 `confirmed=false`；返回 `needs-confirmation` 时弹出 MobConfirmDialog（标题「把终端交还给 Agent？」、正文「终端里可能有程序正在运行。交还后，Agent 的输入会直接发给它。」、确认「交还给 Agent」），确认后发 `confirmed=true`；`returned` 清确认态，`unavailable` 与 RPC 失败在条内以红字展示（如「此终端当前无法交还给 Agent（可能已退出、不是 Agent 打开的或 Agent 已放弃）。」）。Tab 项对 `origin=agent` 终端增加 6dp 状态点（Agent 控制=强调色、用户控制=灰），非活跃 tab 也可见来源提示。
  - **测试/验证**：新增 `NativeTerminalAgentTest` 2 项（徽标/可交还矩阵：agent 控制+只读、user 控制+工作区、未连接、agentReleased、danger-full-access、exited、user/null 终端；handBack envelope：三种 outcome、裸字符串、terminal/unavailable 映射、通用错误 message、缺字段回退、未知结果、空/格式异常）；全量 Android **273 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改；最新 APK 已安装到手机 `192.168.0.162:45421`（安装时间见 adb 输出）。
  - **限制/后续**：terminal/handBack 走 raw envelope（未加 Rust typed 包装）；移动端沙箱徽标直接写「只读沙箱」/「工作区沙箱」而非 Web 的通用「沙箱」+tooltip；提示文本在条内 2 行省略；徽标/交还条仅活跃 tab 显示，非活跃 tab 仅状态点；`needs-confirmation` 才弹二次确认，`unavailable` 与失败仅在条内显示红字；`returned` 乐观更新 control 依赖 Host watch 校正；未在 live Host 用真实 Agent 终端验证 handBack 往返与确认流程；未做真机交互/截图回归。
- **HTML 预览安全内联样式（2026-12-21，feat/html-inline-style）**：在不引入 WebView/CSS 引擎的前提下，让 HTML 预览支持常见内联样式，提升文档页的 Web 对齐效果与手机可读性。
  - **安全样式解析**：新增 `NativeHtmlInlineStyle.kt`：`HtmlInlineStyle`（color/background/bold/italic/underline/strikeThrough/align）；`parseHtmlStyleAttribute` 按声明的 key/value 解析：颜色/背景色支持命名色、#rgb/#rrggbb/#rrggbbaa、rgb()/rgba()；`font-weight: bold/bolder/>=600`；`font-style: italic/oblique`；`text-decoration(-line)` 的 underline/line-through；`text-align: left/start/center/right/end`；忽略 `url()`、`expression()`、`var()`、背景图、未知属性与 normal/none 等不受支持的语义。`mergeHtmlInlineStyle` 支持继承：子级覆盖 color/background/align，粗斜体/下划线/删除线取并集；`htmlInlineStyleHasSpan` 判断是否有可绘制文本样式。
  - **渲染接入**：`htmlSafelist` 对 `:all` 放行 `style` 属性（Jsoup 仍清除 script/iframe 等危险标签）；`htmlInline` 改为逐层继承合并样式并把 color/background/fontWeight/fontStyle/textDecoration 压入 `AnnotatedString` SpanStyle，再保留 strong/em/code/a 及链接样式；`htmlInlineAnnotated` 也应用根元素自身 style；段落 `<p>`、标题 `h1-h6`、表格 `th/td` 应用 `text-align`，标题改为带内联样式的 `AnnotatedString`（不再丢弃标题内的粗体/颜色）；图片/列表/引用等既有逻辑保持。
  - **测试/验证**：新增 `HtmlInlineStyleTest` 3 项（支持属性与 hex/rgb/rgba/start/end/!important；忽略 url/expression/var/未知属性及样式继承合并；`sanitizeHtmlPreview` 保留 style 同时清除 script/iframe）；全量 Android **271 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。手机已通过用户提供的无线调试地址 `192.168.0.162:45421` 连接并安装最新 APK（安装时间见 adb 输出；包含本轮及之前已合并功能）。
  - **限制/后续**：仅解析元素 `style` 属性，不支持 `<style>` 块、class/标签选择器、外部 CSS、CSS 变量与任何 JS/iframe（完整 HTML 仍需 WebView 拍板）；属性集合有限（不支持 font-size/padding/margin/width/display/position 等）；颜色不支持 hsl/inherit/currentColor；容器 div/列表/引用上的对齐与颜色不会下传到子块；normal/none 无法覆盖祖先粗斜体/下划线；`style` 属性原样保留在 Jsoup DOM 中（解析器只消费白名单子集、不执行）；未真机/截图验证样式视觉效果。
- **自动化任务 Agent 预设选择弹窗（2026-12-21，feat/jobs-preset-picker）**：上一轮新增的 Agent 预设文本输入补上可点选弹窗，手机端不再需要手输预设 id。
  - **通用弹窗/解析**：新增 `AgentPresetPickerDialog.kt`：`parseAgentPresets(raw)` 解析 `agentPresets/list` 的 `presets`（id/name/description/broken/isDefault，空 id 跳过；非法 JSON 返回 null，缺少 presets 返回空列表）；`agentPresetDisplayName` 缺 name 时回退 id；`ChatFadeDialog` 模态内 IO 读取 `activity.agentPresetsList()`（打开/刷新时），展示「使用默认预设」（选中返回空串）与各预设行（名称+（默认）、id·描述、broken 标红且不可点、当前选中 check），含加载中、错误、刷新与取消；点击某行即回填并关闭。
  - **Jobs 接入**：`AutoTaskDetail` 的「Agent 预设（可选）」标签行右侧增加「选择预设」链接（busy 禁用），以当前 `draft.targetAgentPreset` 作为选中值打开弹窗；选中后写回 `targetAgentPreset`（默认项写回空串）、清除表单错误并关闭；`session` 目标仍隐藏该区域；纯文本输入保留。
  - **测试/验证**：`NativeScheduleTargetTest` 新增 1 项（解析 presets/缺 id 跳过/默认/broken/name 回退/缺 presets 空列表/非法 JSON/null 与显示名回退）；全量 Android **268 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：未在 live Host/真机点验弹窗（`agentPresets/list` 已在设置页使用，本轮复用同 API）；自定义/未知预设 id 不在列表时弹窗不会选中任何行（仍可取消并保留文本输入值）；预设名称直接取 Host `name`（未像设置页内置预设那样做本地化兜底）；broken 预设仅显示不可用原因且禁用；未接预设详情/读取；仅用于自动化任务目标，未改会话创建预设选择。
- **自动化任务工作目录 Host 目录选择器（2026-12-21，feat/jobs-cwd-picker）**：上一轮新增的 cwd 文本输入在手机端不便手输，本轮接入可复用的 Host 目录浏览弹窗，点击「选择目录」即可选远端目录。
  - **通用弹窗**：新增 `HostDirectoryPickerDialog.kt`（`ChatFadeDialog` 模态卡片）：标题/关闭；导航链接「上一级」（按 crumbs）、「Home」、「刷新」与「显示/隐藏隐藏目录」；当前 Host 路径；子目录 `LazyColumn`（过滤 hidden、空目录提示）；加载中/错误文案（复用 `directoryPickerErrorMessage`）与截断提示；底部「取消」/可配置确认按钮（默认「使用此目录」）。数据复用 `NativeClientActivity.directoryPickerList` 与 `parseDirectoryListingEnvelope`；`hostDirectoryPickerInitialPath` 仅接受以 `/` 开头的绝对初始路径，其余从 Host home 开始；不包含新建文件夹（仅 Add Workspace 浏览器保留该能力）。
  - **Jobs 接入**：`AutoTaskDetail` 的「工作目录（可选）」标签行右侧增加「选择目录」链接（`busy` 时禁用），点击打开弹窗并以当前 `draft.targetCwd` 作为初始路径；选中后把路径写入 `targetCwd`、清除表单错误并关闭；`session` 目标仍隐藏该区域；文本输入路径保留。
  - **测试/验证**：`NativeWorkspaceDirectoryTest` 新增 1 项（`hostDirectoryPickerInitialPath` 绝对路径 trim、相对路径/空白/null 返回 null）；全量 Android **267 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：弹窗内不支持新建文件夹（否则要去掉 Add Workspace 浏览器已有能力复用）；初始路径无效时显示错误并可通过 Home/刷新恢复，但不自动回退 home；只列目录不列文件；仅上一级 crumb 跳转，无完整面包屑/多级跳转；Job 的 Agent 预设仍为纯文本输入；目录 API 已在 Add Workspace 轮次 live 验证，但 Jobs 弹窗本身未在真机/live 流程点验。
- **自动化任务执行位置 cwd/Agent 预设（2026-12-21，feat/jobs-target-fields）**：自动化任务新建/编辑不再只能选「执行位置」种类，可填写新会话的 Host 工作目录与 Agent 预设。
  - **模型/协议**：`AutoDraft` 新增 `targetCwd` / `targetAgentPreset`；`draftFromEntry` 在非 `session` 目标时从 `NativeScheduleEntry.targetCwd/targetAgentPreset` 回填；`draftTargetKey` 改用内部 `scheduleTargetFingerprint(kind, sessionId, cwd, agentPreset)`（非 session 含 trim 后 cwd/preset，session 只含 sessionId），因此修改 cwd/preset 会触发 dirty 与 `schedule/edit` 的 target patch；`buildTargetPayload` 改为调用内部 `scheduleTargetPayload`：非 session 的 `create` 对象仅在非空时写入 trim 后的 `cwd`/`agentPreset`，session 目标只写 `sessionId` 并忽略 cwd/preset，空 kind 归一为 `new_once`。
  - **UI**：`AutoTaskDetail` 的「执行位置」区块在 `targetKind != "session"` 时显示两个 AutoTextField：「工作目录（可选）」占位 `/path/to/workspace（留空使用默认目录）`，说明「新会话创建时使用的工作目录；Host 会校验目录是否存在。」；「Agent 预设（可选）」占位「留空使用默认 Agent 预设」，说明「新会话使用的 Agent 预设 id；留空由 Host 使用默认预设。」；输入即更新 draft 并清除表单错误；切换为关联会话时隐藏字段且不参与 payload/dirty。
  - **测试/验证**：新增 `NativeScheduleTargetTest` 2 项（payload：cwd/preset trim 写入、空白省略、session 只写 sessionId、空 kind 默认 new_once；fingerprint：cwd/preset/kind 变化、trim 归一、session 忽略 cwd/preset）；全量 Android **266 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：工作目录是纯文本输入，未接 Host 目录选择/校验绝对路径（Host 校验失败时沿用通用 `scheduleFailureMessage`）；Agent 预设是纯文本输入，未接 `agentPresets/catalog` 选择器与预设存在性预检；清空既有 cwd/preset 会省略覆盖字段（由 Host 使用默认）；未在 live Host 实际创建/编辑含 cwd/agentPreset 的任务验证 Host 接受与校验文案；未真机验证。
- **自动化任务运行记录分页（schedule/history before 游标）（2026-12-21，feat/jobs-history-paging）**：自动化任务运行记录不再只加载首 20 条，可点「加载更早记录」按 Host `nextBefore` 游标继续翻页。
  - **协议/解析**：`NativeJobsAutomation` 新增内部 `ScheduleHistoryPage`、`parseScheduleHistoryPage`（records + `nextBefore` + `earlierRecordsPruned` + `earlierRecordsUnavailable`，缺字段安全默认）、`appendScheduleHistory`（旧页追加到当前较新记录后）与 `scheduleHistoryRequest(id, limit=20, before?)`（空/空白 before 不写入）；`scheduleRpc` 的 `schedule/history` 在带非空 `before` 时走 `activity.rpcEnvelopeRaw("schedule/history", args)`（现有 Rust typed 包装只接收 id+limit），无游标时仍走 typed `scheduleHistory`。
  - **UI/状态**：`AutoTaskDetail` 新增 `historyNextBefore` / `historyLoadingMore` / `historyMoreError`；首次读取重置分页状态并解析 page，保存 `nextBefore`；新增 `loadMoreHistory()`：以当前游标请求下一页，成功后追加旧记录、更新 `nextBefore`、OR 更新 pruned/unavailable 标记，失败显示 `scheduleFailureMessage`（`schedule_not_found`「任务已不可用」/`delivery_cursor_not_found`「记录游标已失效，请重新打开运行记录后重试」/异常）；列表底部新增「加载更早记录」/「正在加载更早记录…」/「重试加载更早记录」按钮与内联错误；列表改用 `itemsIndexed`（避免多页合并后旧复合 key 撞车），保留保留期/清理说明。
  - **测试/验证**：新增 `NativeJobsHistoryTest` 2 项（解析 records/prompt/nextBefore/pruned/unavailable、空对象/null；append 顺序；`scheduleHistoryRequest` 首屏无 before、带 before 写入、空白 before 省略）；全量 Android **264 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：每页固定 20 条、仅追加无去重/跳页；`delivery_cursor_not_found` 仅提示重新打开页签；加载更多失败时只能点重试（无整体刷新按钮）；列表移除稳定 key 后追加依赖位置；未在 live Host 生成超过 20 条记录验证 before/nextBefore 实际往返（按 Host `ScheduleDeliveryHistoryRequest/Page` schema 实现并由单测覆盖），未真机验证。
- **子智能体会话面包屑与返回父会话（2026-12-21，feat/subagent-breadcrumb）**：打开子智能体会话时显示来源面包屑并可返回父会话，补齐 Web 子会话面包屑导航的最小移动端形态。
  - **元数据补齐**：`NativeAgentTeamPanel` 打开子项时若 `session/list` 摘要缺失 `origin`/`parentSessionId`，用子智能体目录树的 `node.parentId` 与 `subagent` 补齐后传给 `onOpenSubagent`。
  - **父会话解析**：`MobileDshApp` 新增 `subagentParent` 状态；`LaunchedEffect(selectedSession id/origin/parentSessionId, loading)` 对 `origin=="subagent"` 且 `parentSessionId` 非空的会话，先在已加载 `sessions` 查找，找不到则 IO 调 `loadSessions(includeSubagents=true)` 查找；`mobileSessionParentTitle` 对空标题/标题等于 id 的父会话回退「父会话」；硬件返回键在子会话且有父会话时先返回父会话，否则回首页。
  - **聊天页 UI**：`NativeMobileChatScreen` 新增 `subagentParentTitle` 与 `onOpenSubagentParent`；当 `session.origin == "subagent"` 时在顶栏下方显示一条可点击面包屑（users 图标 +「子智能体 · 来自「父会话名」」+ 右侧「返回父会话」），点击父会话经 `selectSession` 切换并关闭抽屉/右栏/Jobs；父会话尚未解析时显示静态「子智能体会话」不可点。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（`mobileSessionParentTitle` 正常/空标题/标题等于 id 回退父会话）；全量 Android **262 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅单级来源面包屑 + 返回父会话，未实现 Web 的同级切换器/完整祖先链下拉；依赖 `origin=="subagent"` 与 `parentSessionId`（从通知打开的孤儿子会话若摘要无 parent 则不显示返回）；父会话若不在根会话列表会额外拉一次全量会话；子会话仍无继续对话专门 UI、Stop 专用入口、耗时/tokens 统计；面包屑未做 Compose 交互测试，未在 live Host/真机用真实子会话验证。
- **改动审查 diff 词级高亮（2026-12-21，feat/diff-word-highlight）**：在既有整行红绿底 + 语法着色之上，为删除/新增配对行叠加词级差异背景，补齐 review 体验。
  - **算法**：新增 `NativeDiffWordHighlight.kt`：`diffWordTokens` 按连续空白/词字符/标点切分（可无损还原）；`wordDiffRanges(oldText,newText)` 先剥离公共前后缀，再对中间 token 做 LCS DP（中间乘积超过 250k 时退化为整段中间均变化），忽略纯空白变化，合并相邻/重叠字符区间；`collectWordHighlights(entries, split)` 对 unified 的连续 Del/Add 块按顺序配对（遇 context/HunkHeader 刷新）、对 split 的 `SplitRow` 左 Del/右 Add 配对；`applyDiffWordHighlights(base,text,ranges,background)` 在原有语法 `AnnotatedString` 上叠加 `SpanStyle(background=...)` 背景，保留前景语法色与文本。
  - **UI**：`NativeChangesReview` 的 `ChangesDiffView` 按 entries/split 计算 `DiffWordHighlights` 并传入 `DiffLazyList`；`UnifiedDiffRow` 按 Add/Del 行取 new/old 行区间，`SplitDiffCell` 取对应侧区间，以半透明 success/error 背景（深色 0.40/0.42、浅色 0.28）绘制；整行底色、行号、复制文本、diff 解析与分栏/换行/语法高亮逻辑保持不变。
  - **测试/验证**：新增 `NativeDiffWordHighlightTest` 4 项（token 切分/还原；插入 brave、替换 a/1→b/2、相同、纯空白、删除前缀区间；unified/split 收集与未配对/context 分隔；背景叠加保留语法前景 span）；全量 Android **261 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：配对按变更块内顺序而非相似度（unified 中 Del/Add 行数不等时可能错配）；纯空白差异不高亮；标点逐字符为 token、不做 camelCase 拆分；LCS 超阈值时整段中间均标记；未新增差分界面截图测试/真机验证；词级高亮仅覆盖 Del/Add 行，context 行不变。
- **xlsx 垂直合并单元格（rowspan）（2026-12-21，feat/xlsx-vertical-merge）**：表格预览不再只支持横向合并；垂直合并单元格现在真正跨行显示为一个单元格。
  - **模型**：新增 `spreadsheetRowBlocks(merges, rowCount)`：把所有跨行合并（`rowEnd > rowStart`）涉及的连续行合并成块；重叠/链式合并继续扩展块范围，水平合并忽略；`rowEnd` 钳制到表尾；普通表每行仍是单独块。
  - **渲染**：`SpreadsheetTable` 按 `rowBlocks` 作为 LazyColumn items，每个块用固定高度的 Box 包裹多行 Column；行内跳过属于垂直合并（含跨行+跨列）的列，块内按合并锚点用 `Modifier.offset` 叠加一个 `SpreadsheetCellView` overlay，宽=跨列宽、高=跨行行高之和；抽取共用 `SpreadsheetCellView`（条纹背景、数据条、边框线型、图标集、对齐/字号/截断、点击选中）同时服务行内与 overlay；行头与其余单元格保持原布局；点击合并区域选中锚点，查看弹窗显示完整合并范围（如 A1:A2）。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 1 项（重叠链分组 0..0/1..1/2..5/6..6、水平合并不分组、越界 rowEnd 钳制、空合并/空表）；`NativeSpreadsheetViewTest` 新增 1 项（垂直合并 `Span` 只显示一次、相邻单元格可见、点击后弹窗引用 A1:A2）；既有 `mergedCellShowsOnceAndDialogUsesRangeReference` 含垂直合并继续通过；全量 Android **257 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：含垂直合并的行块会在单个 Lazy item 内一次性组合该块全部行（普通表仍逐行懒加载；极高跨行合并可能增加首屏组合量）；合并区域只绘制锚点单元格的边框（被合并覆盖的邻格边框仍不合并）；overlay 垂直居中（沿用单元格内容对齐方式）；仍不支持 xlsx 插入/删除行列；视觉效果未做截图 golden/真实 Excel/真机验证。
- **Agent Teams 子智能体递归目录（2026-12-21，feat/team-subagent-tree）**：多智能体面板从仅展示直接子项，补齐为递归展开所有可达后代（对齐 Web 展平 Subagents）。
  - **模型**：`NativeAgentTeam` 新增 `NativeSubagentNode(entry, parentId, depth, ancestors)` 与 `flattenSubagentCatalog(rootId, catalogs, maxDepth=6, maxNodes=100)`：DFS 先序展平；根会话 id 预先放入 seen 防回环，重复 entry id 跳过；`external` 不展开后代；`ancestors` 记录祖先显示名（不含根）；`subagentAncestorLabel` 生成「A / B」路径。
  - **面板**：`NativeAgentTeamPanel` 每轮刷新（3s/手动/重连）除根 `session/projections` 与 `session/list(includeSubagents=true)` 外，按 BFS 读取非 external 且存在于会话列表的子会话 `session/projections`（每次刷新最多 24 个、去重、跳过已读/未知会话），收集各自 `subagentCatalog` 后调用 `flattenSubagentCatalog`；`SubagentRow` 改为接收节点：按 `depth` 左缩进（最大 30dp），显示 label/name、模式、`来自：祖先路径`，运行中 spinner 仍按子会话 `running`；点击本地存在的子会话仍打开该会话；共享任务/团队开关逻辑不变。
  - **测试/验证**：`NativeAgentTeamTest` 新增 1 项（DFS 顺序 a→b→c→ext、depth/parent/ancestors 与路径文案、maxDepth=2 截断、maxNodes=2、external 后代不展开、重复 id 去重、根回环跳过、空目录）；全量 Android **255 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：递归读取只针对 `session/list` 中已加载且非 external 的子会话，每次刷新最多 24 次 RPC（3s 轮询下可能增加请求量）；子会话投影读取失败时该节点仍展示但更深后代缺失；深度上限 6、总数上限 100；仍未实现 Web 的父级面包屑/同级切换、子会话耗时/tokens 用量、子会话继续对话专门 UI；`subagentCatalog` 非空嵌套目录未在 live Host/真机实测（仅空目录与团队开关在 live Host 验证，嵌套结构由单测覆盖）；未真机验证。
- **xlsx 单元格边框线型（2026-12-21，feat/xlsx-border-styles）**：补齐表格预览对 Excel 边框线型的解析与渲染，不再全部画成细实线。
  - **解析/模型**：新增 `SpreadsheetBorderStyle`（Thin/Medium/Thick/Dashed/Dotted/Double），`SpreadsheetCell` 四边各增样式字段（默认 Thin，不破坏既有构造/相等断言）；`styles.xml` 解析改为 `XlsxBorderSide(color, style)`，映射 `medium→Medium`、`thick→Thick`、`double→Double`、`dashed/mediumDashed/dashDot/mediumDashDot/dashDotDot/mediumDashDotDot/slantDashDot→Dashed`、`dotted→Dotted`、`thin/hair` 及其他→Thin；`XlsxStyleCell` 保留每边颜色+样式。提供纯函数 `spreadsheetBorderDashPattern`（Dashed 6/4、Dotted 2/3，其余 null）。
  - **渲染**：`NativeSpreadsheetView` 抽出 `DrawScope.drawSpreadsheetBorderSide` 按上/右/下/左分别绘制：Thin/Dashed/Dotted 1.5dp、Medium 2.5dp、Thick 3.5dp；Dashed/Dotted 用 `PathEffect.dashPathEffect`；Double 画两条 1dp 线（距边 1dp 与 3.5dp）；颜色保持原有边框色与主题解析；其余单元格背景/数据条/图标集保持原逻辑。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 1 项（四边颜色+线型、mediumDashed/dashDot 归 Dashed、hair 归 Thin、thick/medium/double、dash pattern 纯函数）；既有 `parsesCellBorders` 继续验证默认 Thin；`NativeSpreadsheetViewTest` 新增 1 项（带四种线型边框的单元格仍正常渲染内容）；全量 Android **254 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：线型为近似归类，dashDot/mediumDashDot 等统一画成虚线，hair 仍按细线；Double 固定两条 1dp 线；不支持 diagonal 边框与边框颜色渐变；条件格式 dxf 中的 border 仍未解析（dxf 仅 fill/text/bold）；合并单元格仅左上角单元格绘制边框（已有行为）；线型视觉效果未做截图 golden/真机验证。
- **xlsx 条件格式图标集（iconSet）（2026-12-21，feat/xlsx-icon-set）**：继续补齐表格预览条件格式，支持 Excel 图标集规则与渲染。
  - **解析/模型**：`NativeSpreadsheetModel` 在 `parseConditionalRules` 增加 `type=iconSet`（小写 `iconset`）分支；`parseIconSetRule` 支持集合名 3Arrows/3ArrowsGray/3Flags/3TrafficLights1/3TrafficLights2/3Signs/3Symbols/3Symbols2/4Arrows/4ArrowsGray/4RedToBlack/4Rating/4TrafficLights/5Arrows/5ArrowsGray/5Rating/5Quarters（缺省 `3TrafficLights1`，未知集合忽略）；要求 `cfvo` 数等于图标数，支持 min/max/num/percent/percentile/formula（数值字面量），解析 `showValue` 与 `reverse`；沿用规则 priority 应用顺序。`SpreadsheetCell` 新增 `iconSet/iconSetLevel/iconSetCount/iconSetShowValue`；`applyIconSet` 按范围数值求 min/max/percent/percentile 阈值并分级，`reverse` 反转级别；文本/无原始数值的单元格不套图标；`iconSetLevelFor` 与 `spreadsheetIconVisual` 为纯函数。
  - **渲染**：`NativeSpreadsheetView` 在单元格内容区先画图标字形再按原对齐显示原值（`Row(fillMaxWidth)` 保持左/中/右对齐）；`showValue=0` 隐藏原值但文本仍保留可复制；图标字形/颜色映射：3 箭头 ↓→↑、4 箭头 ↓←→↑、5 箭头 ↓↘→↗↑、箭头灰色集用灰阶、红绿灯 ●（TrafficLights1 红黄绿 / TrafficLights2 绿黄红）、Flags ⚑、Symbols/Signs ×!✓、Rating ★、Quarters ●；未知集合回退 ●；级别越界钳制；颜色按红/黄/绿 severity 映射。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 2 项（iconSet 解析：3Arrows percent 阈值分级、3TrafficLights1 showValue=0/reverse、3Symbols num 阈值、文本/未知集合忽略；字形与颜色映射/越界钳制/阈值判定）；`NativeSpreadsheetViewTest` 新增 1 项（showValue=false 隐藏原值同时显示 ↑ 图标、普通单元格仍显示 77 与 ↓）；全量 Android **252 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：只支持基础 OOXML 图标集，不识别 x14 扩展集合（如 3Triangles/5Boxes）；图标为 Unicode 近似字形/近似色，不是 Excel 原版图标资源，4RedToBlack 用灰阶而非红黑渐变；`cfvo formula` 仅支持数值字面量；只对数值单元格生效；图标不影响复制/查看单元格文本；图标没有 accessibility 描述；与数据条/色阶/单元格规则重叠时沿用既有优先级覆盖语义；未在真实 Excel 文件或真机上验证。
- **任务完成通知增强：空闲去抖 + 点击直达会话（2026-12-21，feat/turn-notify-improve）**：针对「任务完成通知有用吗」的评估，保留现有通知并在 Goal/多智能体场景下减少误报、提升可操作性。
  - **现状**：`HarnessEventsClient` 订阅 Host `api-session/status`，`DshApp.onHostTurnStatus` 在后台 + 连接屏开关开启 + 通知权限/渠道可用时调 `Notifier.turnDone`（HIGH 渠道 `dsh-turn-hi`，固定通知 id=2，点击打开 MainActivity）；此前全局只记一个 `runningSession`，每轮结束立即通知，Goal 自动续跑会每轮弹一次，且点击不能直达会话，关闭开关也不撤回待发/已显示通知。
  - **改动**：`DshApp` 改为主线程 `Handler` 上维护 `runningSessions` 集合与 `pendingTurnNotifications`：running=true 取消该会话待发通知并加入集合；running=false 后等待 `TURN_NOTIFY_IDLE_GRACE_MS = 3000ms` 再确认（会话仍空闲、开关仍开、App 仍后台）才 `Notifier.turnDone`；Goal 自动续跑下一轮在 3s 内 running=true 即取消；多会话并行不再互相覆盖。新增 `openSessionRequest` StateFlow 与 `requestOpenSession/clearOpenSessionRequest/cancelPendingTurnNotifications`。`Notifier.turnDone(context,title,sessionId)` 在 PendingIntent 放 `EXTRA_SESSION_ID` + 通知 BigText 第二行「点击打开对应会话」，Intent 加 `SINGLE_TOP|CLEAR_TOP|NEW_TASK`；`ConnectController.setTurnNotify(false)` 取消待发并 `Notifier.cancelTurn`。`MainActivity` onCreate/onNewIntent 消费 extra 写入 DshApp（移除 extra 防重建重放），onNewIntent 在隧道仍存活时直接重新打开原生页，隧道断开则留在连接屏等重连后消费。`MobileDshApp` 收集 StateFlow，在会话加载完成后优先从 `sessions` 匹配，找不到则 `loadSessions(includeSubagents=true)` 查子智能体会话，命中后选中并关闭抽屉/右栏/Jobs，找不到 toast「未找到通知对应的会话」并清空请求。
  - **测试/验证**：全量 Android **249 项**单测、Roborazzi verify、assembleDebug、comments check、`git diff --check` 通过；Rust 未改；本次无新增单测（Handler 3s 调度、PendingIntent extra、MainActivity/Compose 消费链路难以用 JVM 单测覆盖）。手机已重新连接并安装最新 APK（`lastUpdateTime 2026-12-21 21:03:53`，包含 PR #113 Goal、#114 Agent Teams 及本次通知改动）；未在真机实际制造后台回合/Goal 轮次来验证 3s 去抖与通知点击直达，未触碰用户 3080 Host；Phase/Goal 状态由用户恢复为 active。
  - **限制/后续**：仍只有一个通知 id（多会话几乎同时完成时后一条覆盖前一条）；子智能体会话结束也会进入通知（可能覆盖根会话通知）；通知仍是通用「dsh 做完了」，没有 Goal 完成/受阻/暂停专属文案；Goal 两轮之间若空闲超过 3s 仍可能多弹一次；App 进程被杀或事件流断线期间结束的回合不会补发；通知点击时若隧道已断开，会停留在连接屏直到重连成功；点击后查子会话会拉一次全量 `session/list`；未真机验证。
- **Agent Teams（多智能体）面板：共享任务板 + 子智能体 + 团队开关（2026-12-21，feat/agent-team-ui）**：补齐 Web Session panel 的 Agent Teams 体验；右侧「开始」面板新增「智能体团队」入口。
  - **协议/模型**：新增 `NativeAgentTeam`：解析 `session/projections` 的 `agentTeam`（enabled/tasks/failure；忽略 deleted；task 的 id/revision/subject/description/status/ownerId/ownerName/blockedBy/ready）与 `subagentCatalog`（id/createdAt/mode/label/name）；`groupAgentTeamTasks` 按进行中→待处理→已完成（倒序）；`agentTeamTaskStatusLabel`（待处理/进行中/已完成/被依赖阻塞）、`agentTeamTaskOwnerLabel`（ownerName→ownerId→未分配）、`subagentDisplayName`/`subagentModeLabel`（可继续对话/一次性/外部任务/子智能体）；`parseAgentTeamSetEnvelope` 与 `agentTeamErrorMessage`（`session/not-found`、`gateway/bad-request`、通用文案）。`NativeClientActivity.loadSessions(includeSubagents = false)` 支持包含子会话；复用 `agentTeams/setEnabled`（`rpcEnvelope`）与会话投影读取。
  - **UI**：新增 `NativeAgentTeamPanel`（右侧面板新 `MobileRightTab.Team`，`MobileRightPanelStart` 增「智能体团队」卡片，仅会话打开时可用）：打开后每 3s 轮询并在手动刷新/切换/重连时立即读取；根会话显示「开启智能体团队协作」开关（开启态/关闭、Web 同款说明；关闭走 Web 同款确认弹窗文案：停止共享任务工具与团队协调指令、缓存/成本/协作效果警告，确认后调 `agentTeams/setEnabled(false)`）；子智能体会话仅显示说明卡，不提供开关；`agentTeam` 投影缺失时提示 Host 未加载插件。共享任务区：数量徽标、`failure` 错误条、状态图标（进行中 spinner/已完成 check/待处理 clock）、subject、状态文案、负责人、点击展开 description（只读，无 claim/update 控件，对齐 Web）；「共享任务由会话中的智能体通过团队工具创建与更新；手机端为只读视图」提示。子智能体区：列出当前会话 `subagentCatalog` 直接子项，按 `session/list` 的 running 显示 spinner，点击本地存在的子会话会打开该会话（关闭右侧面板；external/未加载项不可点）。
  - **真实 Host 验证**：隔离 Host（3099）：`agentTeams/setEnabled {agentId, enabled:true}` → `{ok:true}`；`session/projections` 的 `value.values` 含 `agentTeam:{enabled:true,tasks:[]}` 与 `subagentCatalog:[]`；`enabled:false` 后 `agentTeam.enabled=false`；缺失会话 → `session/not-found`（映射「会话不存在或已结束，请刷新后重试。」）；`agentTeams/get` 不存在（Not found）。非空任务板/真实子智能体目录未通过模型工具在 live Host 生成（由 Host 类型与单测样例覆盖）；临时 Host/目录已清理，3080 未触碰。
  - **测试/验证**：新增 `NativeAgentTeamTest` 4 项（投影任务/deleted 过滤/failure/子智能体目录、缺投影/非法数据、分组排序与状态/负责人/子智能体文案、setEnabled envelope 与错误映射）；全量 Android **249 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：子智能体仅展示当前会话 `subagentCatalog` 的直接子项，不递归展开更深层后代；共享任务只读（与 Web 一致）；面板以 3s 轮询而非 `session/projection` 实时推送；关闭团队开关一律确认（Web 仅在已记录模型请求后确认）；打开子会话后无 Web 的父级面包屑/同级切换器，也没有子会话继续对话（send_message）专门 UI；external/未加载子项不可导航；`agentTeam` 缺失时无开关；未真机验证。
- **Goal（长期目标）会话浮条与生命周期操作（2026-12-21，feat/goal-ui）**：补齐 Web GoalBar 对应的移动端目标 UI；用户可通过既有 `/goal` 指令或模型工具创建目标，浮条展示并按 CAS 编辑/清除/暂停/继续。
  - **协议/解析**：新增 `NativeGoal`：解析 `goals/get`（`{ok:true}` 无 value 表示无目标；GoalView 的 id/revision/objective/phase/maxGoalRounds/roundsStarted/activation/blockedReason/createdAt/updatedAt），解析 `goals/edit|pause|resume|clear`（成功时 edit/pause/resume 带回新 GoalView，clear 仅回 GoalRef）；`goalPhaseLabel`（进行中的目标/待继续的目标/已暂停的目标/受阻的目标；complete 隐藏）、`goalCanPause`/`goalCanResume`、`goalRoundLabel`（第 x / y 轮）、`goalErrorMessage`（GOAL_STALE_REVISION/NOT_FOUND/ALREADY_EXISTS/INVALID_OBJECTIVE/INVALID_MAX_ROUNDS/INVALID_EDIT/INVALID_TRANSITION/AGENT_NOT_LIVE/STATE_CORRUPT/INVALID_BLOCK_REASON，以及 `gateway/internal: no current goal` 中文映射）。`NativeClientActivity` 新增 `goalGet/goalEdit/goalPause/goalResume/goalClear`（均走 `rpcEnvelope`，参数 flat `agentId`/`ref`/`request`），并预留 `loadSessionProjections(sessionId)` 与 `agentTeamSetEnabled(sessionId, enabled)` 供后续 Agent Team UI 使用。
  - **UI**：新增 `NativeGoalUi`：`GoalDock` 在聊天输入区上方（队列条之前，对齐 Web composer-context 顺序）显示阶段标签、`第 x / y 轮`、目标正文（最多 2 行）、阻塞原因与操作错误；提供「编辑」「清除」「暂停」（仅 active+armed）「继续」（paused/blocked/active disarmed），busy 单飞；`GoalEditDialog` 多行目标编辑弹窗（保存走 `goals/edit`，错误内联）。`NativeMobileChat` 在会话打开、`api-session/status` running 变化、`events/ready` 重连、`/goal` 指令成功执行、目标 mutation 成功后重读 `goals/get` 并更新浮条；目标 id 变化重置编辑/错误状态。
  - **真实 Host 验证**：隔离 Host（3099）新会话：`goals/get` → `{ok:true}`（无 value）；`goals/create {agentId, request:{objective,maxGoalRounds:10}}` → `{ref:{id,revision:1}}`；`goals/get` → GoalView `phase:active,activation:armed`；`goals/edit` → revision 2 新 objective；`goals/pause` → `paused/disarmed` revision 3；`goals/resume` → `active/armed` revision 4；`goals/clear` → `{id,revision:6}`；clear 后 `goals/get` 再次 `{ok:true}`；对已清除目标调用 `goals/clear` → `gateway/internal: no current goal`（映射为目标不存在）；与解析/映射一致；临时 Host 随后已清理，3080 未触碰。
  - **测试/验证**：新增 `NativeGoalTest` 3 项（get 无目标/active/blocked/缺字段/错误；mutation 成功/clear GoalRef/STALE；phase/actions/round 与错误中文映射）；全量 Android **245 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：浮条只在聊天页显示（空白 Hero 不显示）；无独立「完成目标」按钮（Web GoalBar 同样只有编辑/清除/暂停/继续；complete 由模型工具触发后隐藏）；创建目标依赖 `/goal` 指令或模型工具，无独立创建入口；仅一个目标；编辑用弹窗而非 Web 内联编辑器；未订阅 `goal/activation-changed` 推送，激活/轮次在运行状态、重连、命令完成或 mutation 后刷新；错误文案采用中文映射（未知错误保留原文与 code）；未真机验证。
- **预览自动刷新主线程 ANR 修复（2026-12-21，fix/preview-watch-anr）**：根据手机 dropbox/ANR 日志定位并修复文件预览自动刷新导致的输入分发超时。
  - **日志证据**：`adb logcat -b crash -d` 为空；dropbox 有两条：2026-12-18 22:40 `data_app_crash`（旧包，`NoClassDefFoundError: uniffi.dsh_core.UniffiLib`，根因 `libdsh_core.so not found`，属早期缺 native 库的安装）；当前安装（`lastUpdateTime 2026-12-21 07:26:45`）后 07:27:22 出现 `data_app_anr`（PID 24511）：`Subject: Input dispatching timed out (... NativeClientActivity is not responding. Waited 10001ms for FocusEvent(hasFocus=false))`；主线程栈为 `uniffi.dsh_core.DshStream.next` ← `NativeFilesScreensKt$NativeFilePreviewContent$2$1.invokeSuspend(NativeFilesScreens.kt:1648)`，native 侧 `uniffi_dsh_core_fn_method_dshstream_next`。
  - **根因**：`NativeFilePreviewContent` 的 `LaunchedEffect` 自动刷新循环直接运行在 Compose Main 调度器，循环内调用阻塞的 `activity.openWorkspaceFilesChanges(...)` 与 `stream.next(500)`（JNA 阻塞等待，每 500ms 返回 Timeout 后立即继续下一轮，期间不挂起），导致主线程持续被占用而触发 ANR。
  - **修复**：把该 watch 循环整体包进 `launch(Dispatchers.IO)`，阻塞 open/next/shutdown 均离开主线程；仅在收到文件变更后通过 `withContext(Dispatchers.Main) { reloadTick++ }` 回到主线程触发重载（150ms 防抖保留）。同时审计其余 `stream.next` 调用：文件树目录 watch 已用 `launch(Dispatchers.IO)`，终端 `NativeTerminalState` scope 为 IO，Jobs/聊天/终端屏幕均包 `withContext(Dispatchers.IO)`，工作区快照加载在 IO 块内；未发现其余主线程阻塞点。
  - **测试/验证**：`app:testDebugUnitTest`（**242 项**）、`verifyRoborazziDebug`、`assembleDebug`、comments check、`git diff --check` 全部通过；既有 golden 无变化；Rust 未改。本次未新增单测（Compose 调度线程问题难以用 JVM 单测覆盖）；新 APK 已安装到手机，预览自动刷新修复尚未通过真机复现确认（需重新打开文件预览观察是否再 ANR）。
  - **后续**：若仍出现 ANR/崩溃，请提供新的 `adb logcat -b crash` 或 `dumpsys dropbox --print` 条目；旧 12-18 崩溃已随当前含 `libdsh_core.so` 的 APK 不再适用；自动刷新取消时可能等待当前 500ms `next` 返回。
- **添加工作区：Host 目录浏览器（directoryPicker list/createDirectory）（2026-12-21，feat/workspace-directory-browser）**：添加工作区不再只能手输绝对路径；可在手机端浏览 Host 目录、创建子文件夹并选用当前目录。
  - **协议/解析**：新增 `NativeWorkspaceDirectory`：解析 `directoryPicker/list` 的 `value`（`path/home/crumbs/entries/truncated`；子目录 `name/path/hidden`，无效项跳过）与 `directoryPicker/createDirectory` 返回的新目录路径；解析错误码并给出中文映射（`directory-picker/unreadable`、`directory-picker/exists`、`directory-picker/create-failed`、`gateway/bad-request`、通用文案，同时兼容无 `-picker` 前缀别名）。`NativeClientActivity` 增 `directoryPickerList(path?)`（args `{}`/`{path}`）与 `directoryPickerCreateDirectory(path,name)`，走 `rpcEnvelope`。
  - **UI**：添加工作区模态新增「浏览 Host 目录」：进入浏览器后 IO 读取 `list(null)` 从 Host home 开始；显示当前路径、「上一级」（按 crumbs）、刷新、子目录列表（默认隐藏 dot 目录，可切换显示隐藏文件夹；空目录/截断提示）、加载中/错误（重试）；内联「新建文件夹」（自动聚焦名称、Done 提交，成功后进入新目录并刷新）；「使用此目录」直接调用 `workspace/create` 并关闭；取消/返回与 BackHandler 均正确重置浏览/新建状态；保留手动输入绝对路径路径。
  - **真实 Host 验证**：隔离 Host（3099）：`directoryPicker/list {}` → 返回 home `/home/xsj` 的 crumbs/entries/hidden；`list {path:/tmp/dsh-dir-probe}` → 返回 `sub` 子目录；不存在路径 → `directory-picker/unreadable` + ENOENT；`createDirectory(/tmp/dsh-dir-probe,newdir)` → 返回 `/tmp/dsh-dir-probe/newdir`；重复创建 → `directory-picker/exists`；非法名称 → `gateway/bad-request`；与解析/错误映射一致；临时 Host/目录已清理，3080 未触碰。
  - **测试/验证**：新增 `NativeWorkspaceDirectoryTest` 3 项（listing 的 crumbs/entries/hidden/truncated 与无效项、listing/create 失败/缺字段/非法 JSON、错误中文映射）；全量 Android **242 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：未使用 `directoryPicker/pick`（Host 桌面 OS 选择器；远程/手机端不适用）；浏览器只列出目录不列文件；隐藏目录需手动切换；`truncated` 仅提示，无分页/末尾加载；新建名称只允许单段（Host 校验）；每次刷新重新读取，无缓存；未真机验证。
- **侧栏手动排序（工作区/会话上移下移）（2026-12-21，feat/sidebar-manual-order）**：替换视图选项「手动排序暂未支持」占位；提供适合手机操作的上移/下移菜单，而不是拖拽。
  - **排序模式**：新增 `DrawerOrderMode`（Manual/Updated），视图选项「手动排序」/「最近更新」可切换并显示选中；`orderGroup(items, workspace)` 在手动模式下对非置顶会话按 `workspace.sessionIds` 顺序排列（置顶会话仍按 pinnedOrder 在前、空白会话在前；未分组/单列表/搜索结果回退最近更新）；`localWorkspaces` 用于 mutation 后的即时顺序覆盖，`workspaces` 刷新时清除。
  - **工作区移动**：工作区菜单在有前后邻居时显示「上移工作区」/「下移工作区」；调用 `workspace/insertBefore`（上移 anchor=前一个 workpaceId；下移 anchor=后两个 workpaceId，末尾省略 anchor 表示移到末尾），解析 `value.workspaceIds`，更新本地顺序、`onSessionsChanged()` 并提示「已调整工作区顺序」。
  - **会话移动**：仅手动模式且会话确实归属当前工作区（`ws.sessionIds` 包含）且非置顶/非隐藏时，会话菜单显示「上移会话」/「下移会话」；以可见非置顶同工作区会话为邻居调用 `workspace/insertSessionBefore`（anchor=前一个；下移=后两个或省略），解析 `value.workspace.sessionIds`，更新本地 sessionIds、刷新并提示「已调整会话顺序」；`orderMutationBusy` 防重复提交，错误用 `workspace/move-invalid` 等中文映射。
  - **真实 Host 验证**：隔离 Host（3099）创建 A/B 两个工作区：`insertBefore(B→before A)` 返回 `workspaceIds:[B,A]`、`insertBefore(B, no anchor)` 返回 `[A,B]`；A 内 s1/s2、B 内 s3：`insertSessionBefore(A, s2 before s1)` 返回 `workspace.sessionIds:[s2,s1]`，`insertSessionBefore(A, s1)` 仍 `[s2,s1]`；跨工作区 `insertSessionBefore(A, s3 before s1)` 返回 `workspace/move-invalid`；与解析/错误映射一致；临时环境已清理，3080 未触碰。
  - **测试/验证**：`NativeWorkspaceAddTest` 新增 2 项（reorder envelope workspace/session/缺字段/move-invalid/非法 JSON；错误中文映射）；全量 Android **239 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：手机端用手动菜单上移/下移，不支持拖拽；置顶会话固定在前不可手动移动；手动排序模式仅本地 remember，每次打开应用默认最近更新；单列表/搜索/未分组回退最近更新；移动需要会话被工作区 accounting（仅 cwd 创建的会话可能无上移/下移）；刷新清空本地覆盖；未真机验证。
- **工作区归档全部会话（workspace/archiveAllSessions）（2026-12-21，feat/workspace-archive-all）**：工作区操作菜单增加「归档全部会话」，一次归档该工作区所有未归档会话。
  - **协议/解析**：`NativeWorkspaceAdd` 新增 `parseWorkspaceArchiveAllEnvelope`（成功校验 `value.newlyArchivedSessionIds` 并计数；缺字段/非法安全失败）、`workspaceArchiveAllErrorMessage`（`workspace/sessions-active` 提示仍有运行中工作、`workspace/not-found`、`gateway/bad-request`、通用文案）；`NativeClientActivity.workspaceArchiveAllSessions(workspaceId)` 走 `rpcEnvelope`。
  - **UI**：工作区省略号菜单增加「归档全部会话」；确认模态说明「将归档该工作区全部未归档会话；不删除目录/工作区登记/会话数据，可在已归档筛选中恢复；若任一未归档会话仍有进行中的工作，本次不会归档任何会话」；提交中/内联错误/取消/归档全部；成功后关闭、`onSessionsChanged()` 刷新，并按 `newlyArchivedSessionIds` 数量提示「已归档 N 个会话」或「工作区内没有需要归档的会话」；BackHandler 覆盖该模态。
  - **真实 Host 验证**：隔离 Host（3099）：创建 workspace 后经 `workspaceId` 创建的 session 被正确归属；`workspace/archiveAllSessions` 返回 `{archivedSessionIds:[...],newlyArchivedSessionIds:[session-…]}`；对已全部归档/无归属会话的 workspace 再次调用返回 `newlyArchivedSessionIds:[]`；缺失 workspace 返回 `workspace/not-found`；与解析器/错误映射一致；临时 Host/目录已清理，3080 未触碰。
  - **测试/验证**：`NativeWorkspaceAddTest` 新增 2 项（archiveAll 成功/空新归档/缺字段/sessions-active/非法、错误中文映射）；全量 Android **237 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：Host `archiveAllSessions` 无 stopActivity 选项，存在运行中会话时只提示失败，不提供“停止并归档全部”；未做批量取消归档；该接口按工作区会话归属（通过 workspaceId 创建的 session 才计入，仅 cwd 创建的会话可能不归属）；成功依赖刷新列表；未真机验证。
- **工作区重命名/删除（workspace/rename|delete）（2026-12-21，feat/workspace-rename-delete）**：在工作区头部补齐操作菜单：重命名、删除登记；继续对齐 Web 侧栏工作区管理。
  - **协议/解析**：`NativeWorkspaceAdd` 新增 `parseWorkspaceMutationEnvelope`（rename/delete 成功仅需 ok，失败保留错误码/消息）与 `workspaceMutationErrorMessage`（`workspace/not-found`、`workspace/name-conflict`、`gateway/bad-request`、通用文案）；`NativeClientActivity` 增 `workspaceRename(workspaceId,title)`/`workspaceDelete(workspaceId)`，均走 `rpcEnvelope`。
  - **UI**：`DrawerWorkspaceRow` 给真实 `workspaceId` 的组加省略号菜单（未分组无菜单），菜单项「重命名工作区」「删除工作区（危险色）」；重命名模态显示原名、自动聚焦输入框、Done 提交、提交中/内联错误/取消/重命名；删除确认模态说明「仅移除侧栏工作区登记，不删除磁盘目录或会话，会话回到未分组」、提交中/内联错误/取消/删除（危险）；成功后关闭模态、调用 `onSessionsChanged()` 刷新并提示「已重命名工作区 / 已删除工作区」；BackHandler 覆盖菜单与两模态。
  - **真实 Host 验证**：隔离 Host（3099）创建两个工作区后：rename → `{ok:true,value:{workspace:{...title:"Renamed A"...}}}`；改为另一工作区标题 → `workspace/name-conflict`；delete → `{deleted:true}`；再次 delete 与 rename 已删除 id → `workspace/not-found`；与解析器/错误映射一致；临时 Host/目录已清理，3080 未触碰。
  - **测试/验证**：`NativeWorkspaceAddTest` 新增 2 项（mutation envelope 成功/not-found/name-conflict/非法；错误中文映射）；全量 Android **235 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：未做工作区拖动/手动排序与工作区级归档全部会话；删除仅移除登记（不会删除文件夹或会话）；重命名/删除成功后依赖列表刷新（无本地乐观更新）；未分组无菜单；未真机验证。
- **侧栏添加工作区（workspace/create）（2026-12-21，feat/add-workspace）**：替换抽屉「添加工作区暂未支持」占位，支持输入 Host 目录绝对路径注册/复用工作区并刷新会话树。
  - **协议/解析**：新增 `NativeWorkspaceAdd`：`parseWorkspaceCreateEnvelope` 解析 `workspace/create` 响应（成功校验 `value.workspace.workspaceId`、读取 `created`；失败保留 error code/message，非法/缺字段安全返回）；`workspaceAddErrorMessage` 将 `workspace/invalid-path` 映射为路径不存在/不是目录、`gateway/bad-request`、`workspace/not-found` 与通用失败文案；`NativeClientActivity.workspaceCreate(path)` 走 `rpcEnvelope` 以保留业务错误。
  - **抽屉 UI**：文件夹加号按钮打开「添加工作区」模态（`DrawerModalCard`）：说明只能注册已有目录、Host 绝对路径输入框（自动聚焦、Done 提交）、取消/添加按钮、提交中「正在添加工作区…」、内联错误；成功后关闭、调用 `onSessionsChanged()` 刷新工作区/会话树，并按 `created` 提示「已添加工作区」或「已找到现有工作区」。
  - **真实 Host 验证**：隔离 Host（3099）调用 `/api/workspace/create`：已存在目录 `/tmp/dsh-ws-probe` → `{ok:true,value:{workspace:{workspaceId,path,title,sessionIds,createdAt,updatedAt},created:true}}`；不存在目录 → `{ok:false,error:{code:"workspace/invalid-path",message:"... ENOENT ...",details:{path}}}`，与解析器/错误映射假设一致；临时 Host 与目录已清理，3080 未触碰。
  - **测试/验证**：新增 `NativeWorkspaceAddTest`（创建/已存在/缺字段/非法 JSON、错误文案映射）；全量 Android **233 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：仅注册 Host 上已有目录，未使用 `directoryPicker` 浏览/新建目录；需手动输入绝对路径（不展开 `~`/环境变量）；未支持工作区重命名/删除/排序；成功后依赖刷新列表，网络慢时可能短暂显示旧列表；未真机验证。
- **PDF 文本搜索（PDFBox-Android）（2026-12-21，feat/pdf-text-search）**：补齐 PDF 预览的全文搜索与按页定位（渲染仍由系统 PdfRenderer；新增 Apache-2.0 依赖 `com.tom-roush:pdfbox-android:2.0.27.0` 仅用于文本提取）。
  - **文本提取/搜索**：新增 `NativePdfTextSearch`：`normalizePdfText` 折叠换行/连续空白；`pdfSnippetFor`/`pdfSnippetsInText`/`pdfSearchSnippets` 做大小写不敏感、字面量（非正则）匹配并生成前后省略号上下文片段（默认半径 28），支持一页多次出现与 `maxHits` 截断；`PdfTextSearcher` 用 `PDFBoxResourceLoader.init` + `PDDocument.load` 打开，按页用 `PDFTextStripper` 提取并缓存，搜索上限 2000 页/100 处，`close` 释放；损坏/加密 PDF 安全失败。
  - **UI**：`PdfPreviewBody` 底部 HUD 增加「搜索」入口；`PdfTextSearchDialog`：关键词输入（至少 2 个字符，250ms 防抖，IO 线程搜索）、结果列表「第 N 页 + 片段」、点击 `listState.scrollToItem(pageIndex)` 跳页并关闭；含读取中/搜索中/未找到/失败状态与关闭按钮；搜索器通过 `produceState` 加载并由 `DisposableEffect` 关闭。
  - **测试/验证**：`NativePdfTextSearchTest`（空白归一化、大小写不敏感片段与省略号、无匹配/空白查询、跨页多次命中与 maxHits 截断、查询空白归一）；`NativePdfTextSearchRobolectricTest` 用 PDFBox 真实生成含「Hello brown fox」的 PDF，验证 `PdfTextSearcher` 可提取文本、搜索 BROWN 命中 1 处第 1 页、缺失词无结果；全量 Android **231 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；APK 28,014,211 bytes；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：扫描/图片型 PDF 无文本层（无 OCR）；加密/损坏 PDF 仅提示无法读取；复杂排版提取文本的空白/换行可能与视觉不一致；搜索不解析正则、不做变音/连字归一；命中后仅跳页，不叠加页面高亮；未提供整页文本复制；大 PDF 首次提取可能较慢（仅在 IO 线程）；PDFBox 依赖增大 APK；未真机验证。
- **xlsx 数据条条件格式（dataBar）（2026-12-21，feat/xlsx-data-bar）**：在 cellIs/文本/色阶之后，支持 xlsx 数据条并在手机端单元格内绘制。
  - **模型/解析**：`SpreadsheetCell` 增加 `dataBarFraction`/`dataBarColor`/`dataBarShowValue`（默认 null/true，不影响既有构造与相等断言）；`cfRule type="dataBar"` 解析内嵌 `<dataBar>`：两个 `cfvo`（min/max/num/percent/percentile，num/percent/percentile 需 val）、`<color>`（复用 theme 解析）、`showValue`（默认 true；`0`/`false` 隐藏原值）、`minLength`/`maxLength`（0–100 钳制）。
  - **应用**：按每个 `sqref` 范围已加载单元格的原始数值计算阈值；`fraction=(value-start)/(end-start)` 钳制 0..1，再按 `minLength + (maxLength-minLength)*fraction` 映射为条长占比；写入 `dataBarFraction/dataBarColor/dataBarShowValue`；不覆盖单元格填充/文字/粗体，可与 dxf/色阶规则并存；仍按 priority 从低到高应用。
  - **UI**：`NativeSpreadsheetView` 在单元格背景上用 `drawBehind` 绘制半透明（alpha 0.42）数据条，文本叠在上方；`showValue=false` 时隐藏网格内文本（内容仍保留在模型中）；合并覆盖格不绘制；选中/复制逻辑保持不变。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `dataBarFixture`/`appliesDataBarConditionalFormatting`（A 列 min/max 色条 0/50/100 → fraction 0/0.5/1、颜色 0xFF638EC6、showValue=true；B 列 num0/max + minLength20/maxLength80 → 0.2/0.5/0.8、颜色 0xFF00AA00、showValue=false，文本仍为 "50"）；`NativeSpreadsheetViewTest` 新增 `dataBarHidesValueWhenShowValueDisabled`（隐藏 "50"、保留 "Shown"）；全量 Android **228 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：不处理负值轴/负值条/渐变方向与 dxf 数据条配色；条为半透明纯色近似而非 Excel 渐变/边框；`showValue=false` 时网格无文本但模型保留；iconSet 仍未支持；未真机验证。
- **xlsx 色阶条件格式（colorScale）（2026-12-21，feat/xlsx-color-scale）**：在上一轮 cellIs/文本条件格式基础上，支持 2–3 色（及多色）色阶填充。
  - **解析**：`cfRule type="colorScale"` 解析内嵌 `<colorScale>` 的 `cfvo`（min/max/num/percent/percentile；num/percent/percentile 需 val，其余 null）与 `color`（复用 styles theme 的 `parseExcelColor`，支持 rgb/theme+tint/indexed）；至少 2 个 stop；`dxfId` 不再必需；范围仍按 `sqref` 解析并按 maxRows/maxCols 钳制。
  - **应用**：按每个 `sqref` 范围内已加载单元格的原始数值计算 min/max（或 num/percent/percentile 阈值），对色阶中的值做 RGB 线性插值并写入 `fillColor`（含 alpha 插值）；首/末阈值外取端色；同一单元格多规则仍按 priority 从低到高应用（数字越小越优先）；色阶不改文字/粗体/格式。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `colorScaleFixture`/`appliesColorScaleConditionalFormatting`：A1:A3（0/50/100）三色色阶 min 红 / num 50 黄 / max 绿；B1:B3 两色色阶红→绿在 0/50/100 得到红 / `0xFF808000`（线性中点）/ 绿；原始文本不变；全量 Android **226 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：`cfvo type="formula"`/custom 公式未支持；色阶范围按当前加载的单元格计算（与 Excel 对隐藏/空单元格的精确语义可能不同）；percentile 使用线性插值近似；dataBar/iconSet 等仍未支持；未真机验证。
- **xlsx 条件格式（cellIs/文本规则）（2026-12-21，feat/xlsx-conditional-formatting）**：xlsx 预览开始应用工作表条件格式的差异样式（dxf），常见的高亮/阈值规则可上屏。
  - **解析/匹配**：`styles.xml` 解析 `<dxfs>`（font color/bold、solid fill 颜色，复用 rgb/theme/indexed 解析）；工作表解析 `<conditionalFormatting sqref>` 范围与 `<cfRule>`：支持 `cellIs`（greaterThan/lessThan/>=/<=/equal/notEqual/between/notBetween）与 `containsText`/`notContainsText`/`beginsWith`/`endsWith`/`containsBlanks`/`notContainsBlanks`；数值规则使用单独保留的原始数值（`t` 为空/n 的 `<v>`），因此格式化后的日期/百分比/千分位仍按原始数比较；文本规则大小写不敏感；规则按 priority 从低到高应用（数字越小优先级越高，后应用覆盖低优先级已写入的颜色，dxf 未指定的属性保留原样式）。
  - **应用**：仅对已存在的单元格生效；范围按 maxRows/maxCols 钳制；公式引用/函数等无法解析为常量时跳过该规则（不支持动态公式求值）；支持 `dxfs` 中颜色/粗体覆盖 `fillColor`/`textColor`/`bold`，UI 无需改动（既有样式渲染复用）。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `conditionalFixture`/`appliesConditionalFormattingRulesWithPriorityAndText`：A1/A3=150 同时命中 priority 2（黄底红字）与 priority 1（绿底）→ 最终绿底红字；A2=50 不变；B 列 <10 粗体蓝字；C1「Hello World」containsText 大小写不敏感命中绿底、C2 不变；全量 Android **225 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。
  - **限制/后续**：不支持 colorScale/dataBar/iconSet/duplicateValues/top10/expression/timePeriod 等规则与动态公式引用；`stopIfTrue` 未处理；空白单元格不渲染条件样式；范围受加载行列上限钳制；未真机验证。
- **分支后自动进入子会话 + 反馈列表重连重载（2026-12-21，feat/fork-nav-feedback-resync）**：补上按 Turn 分支与消息反馈的两个手机端收尾体验。
  - **分支自动进入**：`NativeMobileChatScreen` 增加 `onSessionForked(childId)` 回调；`forkSession(atSeq)` 捕获 `session/fork` 返回的子会话 id，提示「已创建分支会话」后交给父页面（不再只 `onSessionsRefresh`）。`MobileDshApp` 在 IO 线程重新 `loadSessions()`，用 `findForkedSession(sessions, childId)` 找到子会话后设置 `sessions`/`selectedSession` 并关闭抽屉/右栏/Jobs；若列表尚未包含子会话则 `refresh()` 退回清单选择。
  - **反馈列表重连重载**：聊天页新增 `feedbackReloadKey`，`messageFeedback/list` 的 `LaunchedEffect` 以 `session.sessionId/activity/feedbackReloadKey` 为 key；App 级事件流收到 `events/ready` 时递增 key 重新读取反馈索引（失败保留旧索引），对齐 Web `connection/reset` 时对非 cold 反馈做 resync。
  - **测试/验证**：新增 `NativeForkedSessionSelectionTest`（命中子会话、空 id、列表未包含、空列表）；全量 Android **224 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed / 5 ignored）。上一轮已在真实隔离 Host 上验证 `session/fork atSeq=19` 返回子会话仅含 Turn1；本轮新增的 `loadSessions` 自动选择逻辑基于 Host 会话列表与本地纯函数测试。
  - **限制/后续**：子会话若在 `loadSessions` 返回时尚未出现，只刷新列表不自动选中；反馈 resync 仅由 App 事件流 `events/ready` 触发，聊天 follow 流单独重连不触发；分支无 `session/fork` 权限门控；未真机点击验证。
- **`/feedback` 会话级反馈弹窗（2026-12-21，feat/session-feedback）**：对齐 Web 的浏览端反馈装饰：裸 `/feedback`（菜单或发送）打开同一反馈弹窗记录会话级反馈；带参数仍走 Host `/feedback <text>` 指令。
  - **弹窗复用**：`NativeFeedbackTarget` 增加 `sessionWide`；`NativeFeedbackDialog` 在会话模式下调用 `activity.sessionFeedbackRecord(sessionId, text?, category?)`（`sessionFeedback/record` RPC）并把空文本/空分类省略；成功关闭并提示「感谢你的反馈」，`session-not-found` 映射「会话已不可用，无法记录反馈」并保留草稿；消息模式沿用既有 `put`/`ifVersion`/冲突逻辑。新增 `parseSessionFeedbackRecord` 兼容服务结果与嵌套包层；`feedbackErrorMessage` 增加 `session-not-found`。
  - **指令拦截**：`shouldOpenSessionFeedback(invocation)` 判断 `feedback` 命令且 `canonicalLine.trim() == "/feedback"`；发送裸 `/feedback` 或 `/反馈` 清空输入并打开会话级弹窗，带附件时提示不接受附件；`/反馈 做得不错` 等带参数行继续执行 Host 指令；指令菜单选中「反馈」直接打开弹窗（不再插入/执行）。
  - **真实 Host 验证**：隔离 Host（3099）创建会话后实际调用 `sessionFeedback/record`：带 `text`+`category` 与空 body 两次均返回 `{ok:true,value:{recorded:true}}`，与 `parseSessionFeedbackRecord` 假设一致；临时 Host 已停止清理，3080 未触碰。
  - **测试/验证**：`NativeMessageFeedbackTest` 新增 `parsesSessionFeedbackRecordAndNotFound`（成功/嵌套/`session-not-found`/非法 JSON/错误文案）；`NativeChatModelTest` 断言裸 `/feedback`、`/反馈` 打开弹窗，带参数与 `/compact` 不拦截；全量 Android **223 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（67 passed/5 ignored）。
  - **限制/后续**：仅验证成功响应，未在真实 Host 上验证 `session-not-found` 业务错误路径；会话级反馈无列表/撤回（Host 为 log-only，不提供查询）；未真机验证；`feedbackErrorMessage` 对未知码仍回退「反馈保存失败」。
- **按 Turn 分支（2026-12-21，feat/branch-at-turn）**：对齐 Web 的完成轮次尾部操作行：任何已完成 Turn 只要以助手文本回复收尾都可按该 Turn 的 `turn/end` seq 分支，不再仅限最新一轮。
  - **模型/规则**：`ChatRow` 增加 `turnEndSeq`，`closeTurnHeader` 记录 `turn/end` 的 seq；`ChatTurnTail` 增加 `branchSeq`；`deriveTurnTails` 按 Web `TurnTailNodeView` 规则计算 `branchable`：最终助手回复文本非空、是 Turn 内最后一项对话内容（User/Assistant/Reasoning/Tool/Context/Command；交付物与改动卡片是 tail 扩展不计入）、结束原因非 `error`、且 turn/end seq > 0；不再要求最新 Turn。
  - **调用链**：`NativeClientActivity.forkSession(sessionId, atSeq = null)` 把 `atSeq` 传给 `session/fork`；聊天页 `forkSession(atSeq)` 由 `onBranch` 传入 `tail.branchSeq`（会话抽屉的默认分支仍传 null，选择最新完成轮）。Web 的不可用文案「仅可从已完成轮次的最后一条消息分支」保持不变。
  - **真实 Host 验证**：隔离 Host（3099）+ 假 OpenAI 兼容模型（18090）跑两个完成 Turn（`turn/end` seq 分别为 19/27）；`session/fork` 携带 `atSeq=19` 返回子会话；子会话事件只包含 Turn 1（turn/start、assistant/message、turn/end seq 19）与 `session/end-seed {inherited:true}`，不包含 Turn 2，验证按 Turn 切分；临时 Host/模型已清理，3080 未触碰。
  - **测试/验证**：`NativeChatModelTest` 更新既有 tail 测试（Turn 1 现在可分支、branchSeq=901、messageId=m-final；最终回复后追加工具行则不可分支；Turn 2 可分支 branchSeq=1401），新增 `branchAvailabilityMatchesWebTurnTailRules`（历史 Turn 有交付物/改动卡片仍可分支；error 结束不可；后续 tool 不可；无助手文本不可）；全量 Android **222 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改。
  - **限制/后续**：仅校验 `branchable`/atSeq 与真实 fork 响应，未在真机 UI 点击走查；分支后仍只提示并刷新列表，不自动跳转到子会话（沿用原行为）；无 `session/fork` 权限门控/禁用文案与 Web 的 access 检查尚未接入；未真机验证。
- **消息反馈（Like/Dislike + 弹窗 + 撤回）（2026-12-21，feat/message-feedback）**：替换 Turn 尾「消息反馈暂未接入」占位，接入 Host 的 `messageFeedback/list|put|delete`，对齐 Web 的最终助手消息反馈、分类/详情弹窗与同评级撤回。
  - **目标识别**：`ChatTurnTail` 增加 `messageId`（最终持久助手消息 id），`applyAssistantMessage` 将 `message.id` 写入 Assistant 行；`ChatTurnActionsRow` 的 Like/Dislike 接受当前评级：已选显示「取消标记」并用强调色，未选显示「好的回答 / 有问题的回答」；回调带 `positive|negative`。
  - **协议/状态**：新增 `NativeMessageFeedback`：解析 `messageFeedback/list`（服务结果或外层再包一层均兼容）、`put` 成功项/`version-conflict.current`/`note-too-large`/`note-blank`/`target-not-found`、`delete` 成功或冲突；分类 7 项中文标签；错误文案与 Web 对应；`NativeClientActivity` 增 `messageFeedbackList/Put/Delete` wrapper（`{request:{…}}`、`ifVersion` null/字符串、note/category 按需携带）。
  - **聊天页**：进入会话时在 IO 线程读取反馈列表并按 messageId 建索引（失败静默）；点击与已记录相同的评级 → `delete(ifVersion)` 并移除/提示「已取消标记」；点击不同或未记录评级 → `NativeFeedbackDialog`（分类 chips 单选可取消、可空详情多行输入与 Web 提示、提交中/失败保留草稿、取消/提交）；`put` 成功更新索引、关闭并提示「感谢你的反馈」；`version-conflict` 用返回的最新 current 更新索引并提示「这条反馈已在别处改动，已显示最新状态」；空白 messageId 提示不支持。
  - **真实 Host 验证**：隔离 Host（端口 3099）+ 假 OpenAI 兼容模型（18090）生成 finalized 助手消息；实际调用 `messageFeedback/list`（`{ok:true,value:{items:[]}}`）、`put`（positive + note「great」+ category「task-result」→ 返回带 version/createdAt/updatedAt 的 item）、再次 list、`delete(ifVersion)`（`{ok:true,value:{absent:true}}`）与清空后 list 均符合解析器假设；临时 Host/模型已停止清理，3080 未触碰。
  - **测试/验证**：新增 `NativeMessageFeedbackTest`（list 两种包层/损坏数据、put 成功/冲突/过长/目标缺失/非法 rating、delete/错误文案、空白工具）；新增 `NativeMessageFeedbackUiTest`（已选评级的「取消标记」描述、点另一评级回报 negative、未选时「好的回答」回报 positive）；`NativeChatModelTest` 验证 `messageId` 进入 tail；全量 Android **221 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化；Rust 未改（沿用 67 passed/5 ignored）。
  - **限制/后续**：反馈列表每会话进入时读取一次，重连/其他端修改不主动 resync（仅冲突回包更新）；`/feedback` 会话级反馈弹窗未接入（仅消息级）；`note` 不在客户端预检 8192 字节上限，靠 Host `note-too-large`；无 messageId 的旧/合成 Turn 仍显示按钮但点击提示不支持；未真机验证。
- **真实 Host 改动审查端到端（2026-12-21，feat/live-changes-review）**：首次在隔离真实 DSH Host 上走通模型回合 → 文件工具编辑 → `workspace/changes` → `changes.summary`/`changes.diff` → 手机端解析器，验证改动卡片/审查所依赖的完整数据链路（不改用户 3080 实例）。
  - **环境**：独立 `DSH_HOME` 的 `dsh --profile web --patch`（端口 3099）+ 本地假 OpenAI 兼容模型服务（18090，`mocklocal`/`mock-1`，`apiKeyEnv: MOCK_KEY` 由启动环境提供，`agent-default-model` 指向它）；临时 git 仓库 `/tmp/dsh-changes-repo`，初始提交 `hello.txt`。
  - **过程/发现**：创建 session（cwd=仓库）并 prompt；假模型首轮返回 `write` 工具调用写 `hello.txt`，第二轮返回结束文本；回合完成。若模型只回文本、没有文件工具调用，外部改动不会产生 `workspace/changes`（recorder 以工具结果/turn-stopping 记录）；未配置 API key 时回合以 `PI_AI_ERROR: No API key for provider: mocklocal` 结束并给出排查线索。修正 `apiKeyEnv` 后拿到 `workspace/changes` seq=24、turn=1。
  - **真实响应**：`/api/changes.summary?sessionId=…&seq=24` → `{"turn":1,"cwd":"/tmp/dsh-changes-repo","files":[{"path":"hello.txt","display":"hello.txt","added":1,"deleted":0}],"total":1,"added":1,"deleted":0}`；`/api/changes.diff?sessionId=…&seq=24&index=0` → `{"kind":"text","path":"hello.txt","display":"hello.txt","before":true,"after":true,"hunks":[{"oldStart":1,"oldLines":1,"newStart":1,"newLines":2,"lines":[" alpha","+beta"]}],"coarse":false}`；字段与 `NativeChangesModel` 解析/审查 UI 单测假设一致，无需改生产代码。
  - **测试沉淀**：Rust 新增 ignored live 测试 `live_changes_review_smoke`（需 `DSH_LIVE_BASE`/`DSH_LIVE_TOKEN`/`DSH_LIVE_SESSION_ID`/`DSH_LIVE_CHANGES_SEQ`；断言 summary turn/total/files path/display 与 diff kind/path/hunks 及新增行），手动对临时 Host 运行通过；`NativeChangesModelTest` 新增 `parsesLiveHostSummaryAndDiffFixtures` 精确回放真实 summary/diff。Rust 全量 **67 passed / 5 ignored**；Android 全量 **216 项**单测、Roborazzi verify、assembleDebug、comments check 通过；本轮未改 Android 生产代码，未重装手机包；既有 golden 无变化。
  - **限制/后续**：仅验证数据链路，未跑手机 App→隔离 Host 的 UI 端到端；假模型未覆盖审批/长回合/二进制/超大文件/删除/重命名等真实 diff 变体；summary/diff 仅在 Host 进程存活期间可读（原有限制）；临时 Host/模型/仓库已停止并清理，3080 未触碰。
- **PDF 双指缩放与页码跳转（2026-12-21，feat/pdf-pinch-pagejump）**：补齐 PDF 预览的手机端手势与长文档导航（对齐 Web PDF 查看器的缩放手感/页码入口）。
  - **双指缩放**：每页 Box 增加 `awaitEachGesture` 双指检测（仅按下指针 >1 且 `calculateZoom` 有变化时消费事件并更新缩放，单指仍交给 LazyColumn 垂直滚动/页面横向滚动）；`pdfZoomAfterPinch` 钳制 0.5–3 倍；HUD 的 −/+ 沿用同一范围（上限由 2.5 提升到 3）；双击仍切换 1/2 倍；缩放后按容器宽度重渲染（480–2600px），页面宽度随 zoom 变化并可横向滚动。
  - **页码跳转**：底部页码指示「n / N」改为可点击，打开 `PdfPageJumpDialog`：数字键盘输入（过滤非数字、最多 6 位）、显示总页数、`clampPdfPage` 钳制 1..N、非法输入禁用「跳转」、键盘 Go 可直接跳转；跳转通过 `listState.scrollToItem(page-1)` 并关闭弹窗；取消按钮。
  - **测试/验证**：新增 `NativePdfPreviewTest`（双指缩放乘算与 0.5/3 钳制；页码输入 5/99/0/-3/abc/空/pageCount=0）；新增 `NativePdfPreviewUiTest`（弹窗标题/总页数/输入 99 后点击跳转回报 10）；全量 Android **215 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：Robolectric 无法验证真实双指手势与 PdfRenderer 渲染，仅验证缩放数学与弹窗；缩放时不支持双指平移（松手后用单指横向滚动）；重载后缩放重置；高倍缩放受 2600px 渲染上限影响清晰度；PDF 文字层/选择/搜索仍不做；未真机验证。
- **xlsx 单元格边框 + HTML 标题/表格图片（2026-12-21，feat/borders-html-heading-table-images）**：继续补齐预览细节：xlsx 自定义边框上屏；HTML 标题与表格单元格内的图片不再只显示 alt。
  - **xlsx 边框**：解析 `styles.xml` 的 `<borders>`（left/right/top/bottom 的 style 与颜色，颜色走 rgb/theme+tint/indexed 同一解析，未指定颜色默认黑色；style 为空/none 视为无边框），`cellXfs` 通过 `borderId` 绑定；`SpreadsheetCell` 增加 borderTop/Right/Bottom/Left，`styleSpreadsheetCell` 一并复制；UI 在非覆盖单元格上用 `drawWithContent` 叠加 1.5dp 彩色边线（保留原有浅网格），合并区域由左上角单元格的边框绘制；默认浅网格仍覆盖无自定义边框的单元格。
  - **HTML 标题/表格图片**：`h1`–`h6` 提取后代 `img`，克隆移除图片后渲染标题文字，图片在标题下方走 `HtmlBlockImage`（链接优先/否则 lightbox）；`HtmlTable` 接收 `imageContext`，单元格含图片时克隆移除后显示文字 + 图片列（仍受 150dp 单元格宽度约束）。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `parsesCellBorders`（四边颜色/无边框默认）；`NativeFilePreviewRenderersTest` 新增 `htmlHeadingAndTableCellImagesShowPlaceholders`；全量 Android **212 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：边框仅记录颜色并按 1.5dp 实线绘制（不区分 thin/medium/thick/虚线/双线/斜线）；HTML 表格内图片在窄单元格中可能较高；不应用 CSS/布局；未真机验证。
- **Office 缺失字体提示 + HTML 列表图片（2026-12-21，feat/office-fonts-list-images）**：继续补齐文件预览的手机端体验：Office 转 PDF 后提示 Host 缺失字体；HTML 列表项内图片不再只显示 alt。
  - **Office 缺失字体**：`PreviewState.Pdf` 增加 `missingFonts`；OFFICE 分支捕获 `officeRenderPdf` 返回的 metadata 并 `parseOfficeMissingFonts`（去空、忽略非字符串、保持顺序）；PDF 预览顶部显示提醒条「缺少 N 个字体，版式可能与原文档不同」，点击打开 `OfficeMissingFontsDialog`：列出可选中字体名、数量、说明、复制字体列表与在 Host 安装后重读的提示；普通 PDF 无提醒；对齐 Web Office FontNotice 的告警与详情。
  - **HTML 列表图片**：`ul`/`ol` 的 `li` 提取后代 `img`，克隆移除图片后渲染条目文字，图片在条目文字下方用 `HtmlBlockImage` 展示；链接图片仍走 `onOpenUrl`，否则 lightbox。
  - **测试/验证**：`NativeOfficePreviewTest` 新增 `parseOfficeMissingFontMetadataSafely`；新增 `NativeOfficeFontNoticeUiTest`（提醒条数量文案/点击回调、详情弹窗字体列表/数量/复制按钮）；`NativeFilePreviewRenderersTest` 新增 `htmlListKeepsTextAndImagePlaceholders`；全量 Android **210 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：提醒仅在 Office→PDF 结果中出现，普通 PDF 不检测；字体需用户在 Host 手动安装，App 不自动安装；提醒条占用顶部高度；HTML 标题/表格单元格图片仍为 alt 占位；未真机验证。
- **xlsx 主题色/色调与行高（2026-12-21，feat/xlsx-theme-rowheights）**：继续补齐真实 xlsx 工作簿的视觉保真：主题色（多数 Excel 文件的填充/字体色用 theme 索引）、tint 与自定义行高。
  - **颜色解析**：读取 `xl/theme/theme1.xml` 的 `clrScheme`（lt1/dk1/lt2/dk2/accent1–6/hlink/folHlink 按 Office 主题槽位映射到索引 0–11）；`parseExcelColor` 支持 `rgb`、`theme`+`tint`、常见 `indexed`（0–7）；`tint` 用线性 RGB 近似（负值压暗、正值提亮）；字体色与纯色填充均走同一解析。
  - **行高**：解析 `<row ht="..." customHeight="...">`，`SpreadsheetSheet` 增加 `rowHeights`（与 rows 同长，Excel 点，0=默认）；UI 将点换算为 dp（×1.333，钳制 42–240dp，保留移动端最小触控高度），高行允许 3 行文本。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `resolvesThemeColorsTintsAndRowHeights`（theme 字体色 tint → 0xFFA2B9E2、theme 填充 accent1 → 0xFF4472C4、行高 [30,18]）；全量 Android **206 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：tint 为线性 RGB 近似而非 HLS；仅读取 `theme1.xml` 标准主题；indexed 只支持基础 0–7；条件格式/主题覆盖/边框/垂直合并 rowspan 未解析；`xls` 不支持；未真机验证。
- **HTML 混合段落图片与链接图片（2026-12-21，feat/html-mixed-images）**：继续补齐 HTML 预览图片能力：含文字的段落不再只显示图片 alt 占位，图片单独加载展示；被链接包裹的图片点击打开链接。
  - **渲染**：`HtmlBlock` 的 `<p>` 提取后代 `img`：克隆段落并移除图片后渲染正文文字（不再输出行内 alt 占位），图片在文字下方以块级 `HtmlBlockImage` 展示；直接 `img` 同路径；`htmlAnchorHref` 向上查找最近的 `<a href>`（到 p/div/section/article/body 停止），`HtmlBlockImage` 有链接时点击交给 `onOpenUrl`，否则打开 lightbox；`<p><a href><img></a></p>` 也能点击链接。
  - **测试/验证**：`NativeFilePreviewRenderersTest` 新增 `htmlMixedParagraphKeepsTextAndImagePlaceholder`（混合段落保留前后文字 + 图片占位、不泄露 src）；全量 Android **205 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：列表项/标题/表格单元格内的图片仍显示 alt 占位；图文并非真正行内混排（图片堆叠在文字下方）；不应用 CSS/布局/脚本；远程图片直连、无缓存；未真机验证。
- **xlsx 合并单元格/列宽/颜色/斜体/对齐（2026-12-21，feat/xlsx-layout-styles）**：延续 xlsx 预览对齐 Web FortuneSheet 的布局与视觉信息，手机端表格更接近原表。
  - **解析模型**：`NativeSpreadsheetModel` 解析字体斜体/颜色、纯色填充 `fills`、`cellXfs` 的对齐方式（left/start、center、right/end），`SpreadsheetCell` 增加 italic/textColor/fillColor/align；解析工作表 `<cols>` 列宽与 `<mergeCells>`（`SpreadsheetMerge`，0 起含首尾），`SpreadsheetSheet` 增加 `columnWidths`/`merges`，`rowCount`/`columnCount` 计入合并范围；保留既有数字/日期格式与加粗。
  - **UI**：`NativeSpreadsheetView` 按 `<cols>` 字符宽度换算列宽（56–320dp，默认 14 字符），列头/单元格按列宽布局；水平合并单元格跨列渲染、被覆盖格跳过；垂直合并保留左上角内容并在后续行留空占位（无 rowspan/行高调整）；应用 Excel 填充色/文字色/斜体/加粗/对齐（无显式对齐时数值右对齐/文本左对齐），斑马纹取合并起始行；点按单元格弹窗标题显示合并范围（如 A1:C1）。修复 while 循环内 `col` 被点击 lambda 捕获导致点到最后一列的真实 bug（改为不可变 `cellCol`）。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增 `parsesMergesColumnWidthsColorsItalicAndAlignment`（列宽、多项合并、行/列计数、斜体/颜色/填充/对齐/加粗）；`NativeSpreadsheetViewTest` 新增 `mergedCellShowsOnceAndDialogUsesRangeReference`（合并内容只显示一次、被覆盖格不显示、合并范围弹窗），既有 `cellDialogShowsFullContent` 同时捕捉到列捕获 bug；全量 Android **204 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：垂直合并无 rowspan/行高合并；行高、边框、条件格式、主题色（theme 索引）与文本换行未解析；合并范围只按现有列宽近似；`xls` 仍不支持；未真机验证。
- **xlsx 数字/日期/加粗格式（2026-12-21，feat/xlsx-formats）**：xlsx 预览不再把日期显示为序列号、把百分比/千分位显示为原始数字，并按字体信息显示加粗。
  - **样式解析**：`NativeSpreadsheetModel` 纳入 `xl/styles.xml`（ZIP 过滤/上限不变）；解析自定义 `numFmts`、`fonts`（`<b>`/`val`）、`cellXfs`（numFmtId/fontId）；单元格 `s` 索引取样式，`SpreadsheetCell` 新增 `bold`；`formatExcelNumber` 在数值单元格中应用格式，日期/数字/百分比结果仍右对齐；字体加粗在表格单元格 `FontWeight.SemiBold` 显示。
  - **格式化**：内建格式 0–4/9–11/14–22/45–47/49；自定义格式分段（正/负/零）、千分位、小数位、百分比、科学计数、货币前缀（`[$$-409]` 等）、括号负数段；日期时间按 Excel 1900 序列转换（含 1900 闰年偏移处理），支持 y/m/d/h/s、月份/星期英文名、12/24 小时、AM/PM、`[h]/[m]/[s]` 累计与 m 月/分上下文消歧；General/未知回退原始值。
  - **测试/验证**：`NativeSpreadsheetModelTest` 新增内建/自定义数字与日期格式断言（千分位、百分比、1/1/24、2026-12-21、12:00 PM、1:30:05 PM、货币、括号负数、General）与带 styles 的工作簿解析（日期/自定义格式/百分比/时间/加粗/General）；全量 Android **202 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：1904 日期系统未处理；本地化/Asian 内建日期格式与复杂条件格式/文本段/`#` 尾零省略/分数格式为子集；合并单元格、列宽、颜色/对齐/边框/条件格式未解析；`xls` 旧格式仍不支持；未真机验证。
- **HTML 预览块级图片加载（2026-12-21，feat/html-block-images）**：HTML 预览不再一律把图片降级为 alt 占位，块级图片按文档目录加载并可点开 lightbox；仍为静态安全渲染（无 CSS/JS/iframe）。
  - **白名单/安全**：Jsoup Safelist 保留 `img[src,alt]`，协议仅 http/https，并 `preserveRelativeLinks(true)` 保留工作区相对路径；`javascript:`/`data:` 等仍被剥离，`script`/`iframe`/事件属性仍移除；抽取 `sanitizeHtmlPreview` 供测试。
  - **图片渲染**：`HtmlPreviewBody` 新增 `imageContext`（预览页按文档目录构造，复用 Markdown 图片上下文/lightbox）；直接位于 body/div 的 `img` 和仅含空白+图片的 `<p>`（含被净化展开的 figure 内容）走 `HtmlBlockImage`：经 `markdownImageSource` + `loadMarkdownImage` 异步加载，最大宽度铺满、高度上限 360dp、圆角，点击打开 lightbox；加载中显示进度，失败显示「[图片无法预览 · alt]」；无上下文回退「[图片: alt]」。修正仅含图片的 HTML 被误判为「空页面」的问题。
  - **测试/验证**：`NativeFilePreviewRenderersTest` 增加 sanitize 图片源/去 active content 测试与仅图片段落 alt 占位测试；全量 Android **200 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：混合文字段落/链接内的行内图片与表格内图片仍显示 alt 占位；`srcset`/`picture` 忽略；不应用 CSS/布局/脚本；远程图片由 App 直接加载（同 Markdown 图片）；不缓存图片；无上下文时无法加载；HTML 完整渲染仍需受限 WebView（待拍板）。
- **真实 Host 端到端审计（2026-12-21，feat/live-host-audit）**：用隔离 Host 验证近期 Rust/协议/流式实现，不改动用户 3080 实例。
  - **环境**：`DSH_HOME=/tmp/dsh-audit-home dsh web --no-open --host 127.0.0.1 --port 3099`（独立 profile/数据），临时工作区 `/tmp/dsh-audit-workspace`，含 `watch.txt` 与最小 `audit.docx`。
  - **结果**：既有 `live_dsh_server_smoke` 通过（连接/session list/search/空事件流）。新增 `live_workspace_watch_and_office_smoke`（ignored，需 `DSH_LIVE_BASE`/`DSH_LIVE_TOKEN`，可选 `DSH_LIVE_AUDIT_DIR`）：`session/create` 成功；`workspaceFiles/list` 成功；`workspaceFiles/changes` 真实帧为 `{"kind":"ready"}` 与 `{"kind":"change","change":{"absolutePath":...,"version":...}}`，与 Kotlin `NativeFileWatch` 解析及单测一致；`changes.summary` 无事件时返回 `/api/changes.summary HTTP 404`（对应缺失提示）；`officeKit/render` 返回 `multipart/form-data`（`bytes-0` + metadata），metadata 顶层 `attachments` 路径 `["data"]`，Rust `office_render` 正确写出 11118 字节 `%PDF` 文件并返回 `missingFonts`/generation 元数据。真实响应确认了 #87 对顶层 attachments 的修正与 `bytes-0` 命名假设。
  - **测试**：Rust 全量 `cargo test -p dsh-core --locked` **67 passed / 4 ignored**（新增 1 项 live ignored）；Android 代码本轮未改（沿用 198 项通过）。
  - **限制/后续**：真实 Host 上未产生带 `workspace/changes` 事件的模型回合，因此 summary/diff 成功路径、改动卡/审查 UI 的 Host 联动仍未端到端；手机 App 仍只连接用户 Host，未在真实 Host 上跑 App UI；OfficeKit 可用性依赖 Host profile；live 测试默认 ignored，需环境变量手动运行。
- **聊天行内文件引用对齐 Web（2026-12-21，feat/file-mentions）**：助手消息里用行内代码引用的本轮产出/交付文件，在手机端可直接点开预览。
  - **解析/重写**：新增 `NativeFileMentions.kt`：`fileMentionPathsByTurn` 从每个 Turn 成功的 write/edit/str_replace_editor 调用参数（按 Web mutationPath 规则校验 content/file_text/old/new/command/insert_line 等）与 deliverables/presented 文件收集路径；解析规则对齐 Web（精确路径或唯一 basename，歧义/未知行内代码保持惰性）；`rewriteMarkdownFileMentions` 只改写围栏代码块外的行内代码 token（支持多反引号、Markdown 元字符转义、保留末尾换行），替换为 `dsh-file:` 百分号编码 URI 的 Markdown 链接；`encode/decodeDshFileUri`。
  - **聊天接入**：`NativeMobileChat` 用 `mentionPathsByTurn = remember(rows)` 计算每 Turn 路径，传给 durable 助手行的 `ChatAssistantRow`；后者用 `CompositionLocalProvider(LocalUriHandler provides mentionHandler)` 包裹 `MobileMarkdown`，拦截 `dsh-file:` 链接并打开既有 `NativeFilePreviewDialog`（经 `resolveToolPath` 解析工作区相对/绝对路径），普通链接仍交给原 UriHandler；流式行不启用 mention（durable 后生效）。手机端点击引用文件直接全屏预览，无需右键或侧栏。
  - **测试/验证**：新增 `NativeFileMentionsTest` 4 项（路径收集/精确与唯一 basename 解析/围栏与多反引号改写/URI 编解码）与 `NativeFileMentionsUiTest` 2 项（Markdown 链接经注入 UriHandler 打开、改写后的 mention 点击打开）；全量 Android **198 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：仅处理 durable 助手 Markdown；用户消息/思考块/流式文本不做 mention；路径素材来自 tool 参数与 deliverables，不读取 tool result meta 的 `argumentPath`；校验逻辑为 Web 子集；链接样式为普通 Markdown 链接而非行内代码 chip；工作区外路径预览受 Host 读权限限制；未在真实 Host 上端到端验证。
- **Office 文档经 Host OfficeKit 转 PDF 预览（2026-12-21，feat/office-kit-preview）**：补齐 doc/docx/ppt/pptx 预览（xlsx 走原生表格，xls 仍二进制）。
  - **Rust/协议**：`DshClient` 新增 `call_rpc_binary`（POST server-response、支持 JSON 与 `multipart/form-data` 二进制响应；解析 metadata JSON 顶层 `attachments`、按 part 取字节，兼容旧嵌套）；UniFFI 导出 `office_render(sessionId, path, priority, destPath)`：调用 Host `officeKit/render`，将附件 PDF 以临时文件+rename 原子写入目标路径并返回元数据；非 2xx/Remote 错误保留 `details.reason` 到消息（便于移动端文案映射）；新增 Rust `office_render_reads_multipart_binary_and_errors` 单测（Cookie/请求参数/二进制 PDF/错误信封/参数校验）。重新生成 Kotlin bindings（`officeRender`）。
  - **Kotlin 预览接入**：`NativeClientActivity.officeRenderPdf` 包装（401 自动换票重试）；`FileRenderer.OFFICE`（Office）；`doc/docx/ppt/pptx` 默认走 Office 渲染器；`loadPreview` 按 `sessionId+path` SHA-256 定位缓存 PDF，调用 Host 转换后进入既有 `PreviewState.Pdf`，复用 PDF 逐页渲染/缩放/页码/自动刷新（重载会重新转换同一路径）；转换期间显示「正在转换 Office…」；失败按原因映射中文（过大/无法解析/超时/繁忙/源变化/Host 未提供转换/其他），可重试；更多菜单可下载原始文件。
  - **测试/验证**：新增 `NativeOfficePreviewTest`（错误文案映射）；`NativeFilePreviewModelTest` 增加 doc/docx/ppt/pptx 渲染器断言；全量 Android **192 项**单测、Roborazzi verify、assembleDebug、comments check 通过；Rust **67 passed / 3 ignored**；既有 golden 无变化。
  - **限制/后续**：依赖 Host 启用 officeKit 与转换引擎（缺失时显示未提供转换，不静默降级）；Office 被转为 PDF，丢失可编辑/Office 原生帧/公式交互；不展示缺失字体提示（元数据未上屏）；转换耗时受 Host 限制，Kotlin 侧为阻塞 IO；xls 旧格式未接；缓存仅按 session+path 哈希，失效由文件变化/重载触发；尚未在真实 Host 上做 Office 端到端真机验证；行内文件引用、HTML 完整渲染/WebView、PDF 文字层仍未做。
- **xlsx 只读表格预览（2026-12-21，feat/xlsx-preview）**：对齐 Web 的 Excel/表格预览，移动端也可读 xlsx 工作簿（xls 仍二进制提示）。
  - **解析模型**：新增 `NativeSpreadsheetModel.kt`：仅读取 xlsx ZIP 中 workbook/rels/sharedStrings/worksheets（条目数/单条目/总字节上限，超限标记 truncated）；DOM XML 禁用 DTD/外部实体并清空返回；解析工作簿 sheet 顺序/关系/目标路径归一化、共享字符串（含富文本 run）、行/单元格引用（稀疏行列自动补空）、单元格类型 shared/inlineStr/str/bool/error/数值/公式缓存值（无缓存显示 `=公式`）；行/列/单元格上限（默认 1000/100/30000）；列字母 A/AA 转换。
  - **UI**：新增 `NativeSpreadsheetView.kt`：多工作表横向 tab（选中主色）、列头纵向固定（横向随表滚动）、行号列、横向+纵向滚动（`LazyColumn` 懒渲染行）、数字右对齐、错误值红色；单元格最多两行截断，点按弹出单元格详情（完整文本可选中+复制内容）；内容过多时提示 truncated；空表提示。
  - **渲染器接入**：`FileRenderer` 增加 `EXCEL`（表格）；`xlsx/xlsm/xltx/xltm` 默认走 EXCEL 渲染器（无源码切换）；`loadPreview` 下载缓存（>32MB 直接提示）后解析，成功进 `PreviewState.Spreadsheet`，失败显示解析错误+重试；更多菜单提供下载到本机；预览自动刷新沿用 watcher，重载保持工作表选择/滚动。`xls` 仍走二进制提示。
  - **测试/验证**：新增 `NativeSpreadsheetModelTest` 5 项（多表/共享字符串/富文本/数值/布尔/错误/公式/空行、行列截断、列字母、坏 ZIP/缺 workbook、列上限）；`NativeSpreadsheetViewTest` 4 项（tab/表头/单元格、切表、单元格详情、截断提示）；`NativeFilePreviewModelTest` 增加 xlsx/xls 渲染器断言；全量 Android **191 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：不解析样式/日期序列/合并单元格/列宽/隐藏行列与工作表；公式只显示缓存值或 `=公式`，不计算；xls（旧 BIFF）不支持；不执行宏；行号列随横向滚动（未冻结）；大批量单元格截断；无区域选择/编辑；未真机验证；doc/docx/pptx 仍走 OfficeKit→PDF 的后续批次。
- **diff 语法高亮 + 审查页整文件预览（2026-12-21，feat/diff-highlight-preview）**：补齐上轮改动审查的两个限制，并复用既有文件预览。
  - **diff 语法高亮**：`ChangesDiffView` 从当前统一/左右布局的 entries 收集旧/新侧行号与文本（`collectDiffSide`），整文件侧一次走 `rememberCodeHighlights`（按 `diff.path` 走 `previewSyntaxLanguage`），按行拆回并映射行号；统一 diff 新增行取新侧、删除/上下文取旧侧，左右 diff 左栏取旧侧/右栏取新侧；增删底色、行号、选区保持不变；未知语言退回纯文本。
  - **整文件预览**：审查的文件选择对话框每行增加「预览整个文件」图标；用 `resolveChangesPath(cwd, file.path)` 解析出绝对/相对路径后打开既有 `NativeFilePreviewDialog`（复用 Markdown/代码/图片/PDF/CSV/HTML/SVG 渲染器、自动刷新、菜单），关闭后回到审查页。
  - **测试/验证**：`NativeChangesModelTest` 增 `collectsDiffSidesForSyntaxHighlighting`（统一/左右两侧行号与文本）；全量 Android **182 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：diff 仅整行语法高亮（无词级差异高亮）；语言映射覆盖 Highlights 支持的常见语言；整文件预览对工作区外文件取决于 Host `workspaceFiles/read` 权限；无 `changes.open` 宿主桌面打开；真机端到端（改动事件→卡片→diff→整文件预览）与 OfficeKit 预览仍待做。
- **本轮改动卡片与 diff 审查对齐 Web（2026-12-21，feat/changes-review）**：补齐 `/api/changes.summary|diff` 与 turn 尾改动文件卡/只读 diff 审查，并按手机端调整默认布局。
  - **宿主访问**：Rust `DshClient` 新增 `api_get_json` 通用认证 GET 与 UniFFI 导出的 `changes_summary(sessionId, seq)` / `changes_diff(sessionId, seq, index)`（带 Cookie、URL 查询参数、非 2xx 映射 Http/Unauthorized/Forbidden/404）；重新生成 Kotlin bindings（`changesSummary`/`changesDiff`）；`NativeClientActivity` 增加 401 自动换票重试的包装。Rust 新增 `changes_routes_authenticate_with_cookie_and_query` 单测。
  - **聊天事件/设置**：`NativeChatModel` 处理 `workspace/changes` 事件（只取 turn；按 turn 保留最新一条，替换旧行并 reindex；`ChatRowKind.Changes` + `changesSeq`，记录进入 snapshot seed 与 live 事件）；`MobileBootstrap` 读取 `ui-settings.enabled`（默认 true）→ `showCodeDiff`，关闭「显示代码工作视图」时隐藏改动卡片，对齐 Web developerTools 门控。
  - **模型/校验**：新增 `NativeChangesModel.kt` 严格解析/校验 summary 与 diff（字段类型/安全整数/turn≥1/path/display 非空/binary|oversized 只能为 true/行前缀 +/-空格），`diffRows`/`splitRows`（删除段与新增段成对）、`renderableDiffHunks` 5000 行截断、`resolveChangesPath`（含 Windows 分隔符）；`NativeChangesModelTest` 5 项。
  - **卡片/审查 UI**：新增 `NativeChangesReview.kt`。卡片 `NativeChangesSection`：单文件/多文件标题、+/- 行数、二进制/过大标签、>4 折叠、点标题/文件行进入审查、摘要缺失/404 时卡片不显示（对齐 Web）；`NativeChangesReviewDialog` 全屏，标题「第 N 轮改动」+ 当前文件显示名、文件选择对话框、单栏/左右切换、换行切换；统一 diff 显示旧/新行号、+/- 标记、增删底色、可选中行文本；左右 diff 双栏配对；创建/删除/未变化/coarse/截断提示；二进制/过大提示；加载/缺失/错误+重试；手机默认单栏+自动换行（Web 默认左右+不换行，按手机宽度调整）。
  - **测试/验证**：`NativeChangesModelTest` 5 项 + `NativeChangesReviewUiTest` 3 项（统一 diff 行号/文本/hunk 头、左右 diff+提示、二进制提示）；全量 Android **181 项**单测、Roborazzi verify、assembleDebug、comments check 通过；Rust `cargo test -p dsh-core --locked` **66 passed / 3 ignored**；既有 golden 无变化。
  - **限制/后续**：diff 暂未做语法高亮（等宽+增删底色）；审查页未提供「在侧边栏打开整个文件」/chmod/`changes.open` 宿主桌面打开；左右对比为固定宽度整体横向滚动，非双列同步滚动；选区按行独立；摘要/对比仅在 Session 存活期可读（Host 重启后旧轮次无卡片/对比，与 Web 一致）；`ui-settings.enabled` 修改后同 busyEnter 需重进会话/刷新 bootstrap；移动端默认单栏+换行是有意偏离 Web 默认；尚未在真实 Host 上做改动事件→卡片→diff 的端到端真机验证；下一批：OfficeKit→PDF、diff 语法高亮、行内文件引用/文件提及、真机验证。
- **文件预览细节对齐 Web + 手机体验（2026-12-21，feat/preview-mobile-polish）**：承接预览渲染器 PR，清零 A 类限制中的可原生实现项，并针对手机交互优化。
  - **Markdown frontmatter**：`NativeFilePreviewModel` 新增 `splitFrontmatter`（对齐 Web `frontmatter.ts`：首行 ---（可带 BOM）、---或...结束、未闭合不算、空块折叠）与轻量顶层 YAML 映射解析 `parseFrontmatterFields`（标量/单双引号转义/注释/`|`、`>` 块标量/块集合/flow 集合与别名；非法或非映射返回 null 回退 verbatim）；`MarkdownPreviewBody` 在正文前渲染对齐 Web 的元数据盒（layer1 背景、0.5dp 边框、键等宽 secondary、值可选中；block 值等宽；空映射不显示）。
  - **HTML 链接与图片占位**：Safelist 允许 `a[href]`（http/https/mailto，保留协议白名单）并保留 `img[alt]`（去掉 src，不加载外部图片/CSS/JS）；`htmlInline` 用 `LinkAnnotation.Url` + `LinkInteractionListener` 经 `LocalUriHandler` 打开链接（URL 在点击命中区域生效，已加 Robolectric URI 点击测试）；图片显示 `[图片: alt]` 斜体占位，不再整段丢弃；顶层 `a`/`img`/inline 标签也走同一渲染。
  - **CSV/TSV**：表格包 `SelectionContainer` 支持长按选择/复制单元格；点击表头按列升/降序（数值按数值、文本按小写，保留表头、稳定排序），表头显示 ↑/↓；增加手机端提示「点表头排序 · 长按选择单元格复制 · 左右滑动查看更多列」；新增纯函数 `sortCsvRows` 与测试。
  - **代码预览**：行号改成独立 gutter 列（不参与选区），代码正文每行一个 `SelectionContainer`；去掉行号拼接，选中/复制只含代码；`LazyColumn` 逐行渲染；自动换行时行号与首行对齐，不换行时按最长行估算宽度做整体横向滚动；语言标签与加载更多保留，更多菜单仍可复制原始代码。
  - **PDF**：双击页面在 1× / 2× 之间切换缩放（HUD 缩放按钮与页码保留）；仍不支持双指缩放/文字选择。
  - **测试/验证**：`NativeFilePreviewModelTest` 增至 7 项（新增 frontmatter 切分/映射解析/CSV 排序）；`NativeFilePreviewRenderersTest` 增至 6 项（新增 frontmatter 渲染/回退、HTML 链接点击、HTML 图片 alt、CSV 表头排序交互）；全量 Android **173 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **仍未解决**：HTML 仅静态净化（不应用 CSS、不加载图片、不执行 JS；完整交互仍需受限 WebView，待拍板）；PDF 文字层/选择/搜索需额外库或 Host 文本层，双指缩放未做；SVG 受 AndroidSVG 能力限制；代码选区按行独立（跨行选择依赖更多菜单复制全文）；Markdown 复杂 YAML（锚点/合并/多行 plain scalar）走 verbatim 回退；OfficeKit/xls/xlsx 与 changes summary/diff 未接；预览 watcher/复制图片仍待真机逐项验证。
- **文件预览渲染器对齐 Web（2026-12-20，feat/file-preview-renderers）**：承接文件面板 P0，补齐 Web documentpreview 的主要只读渲染器与预览菜单。
  - **模型/依赖**：新增 `NativeFilePreviewModel.kt`（`FileRenderer`：TEXT/CODE/MARKDOWN/IMAGE/PDF/CSV/HTML/SVG/BINARY；按扩展名给渲染器列表/默认项；Highlights 语言映射；RFC 4180 风格 CSV/TSV 解析）；新增依赖 `org.jsoup:jsoup:1.21.2`（MIT，HTML 净化）与 `com.caverock:androidsvg-aar:1.4`（Apache-2.0，SVG）。
  - **渲染器**（`NativeFilePreviewRenderers.kt` + `NativeFilesScreens`）：Markdown 用 MobileMarkdown 渲染，按文档目录解析相对图片并可点开 lightbox；代码用 Highlights 高亮 + 行号，支持自动换行切换/加载更多；CSV/TSV 渲染只读表格（引号/转义/多行/CRLF/不等长行）；HTML 用 Jsoup 白名单静态渲染（h1–h6/段落/列表/引用/pre/表格/行内粗斜体/代码/链接样式；移除 script/img/iframe 等外部资源）；SVG 用 AndroidSVG 渲染为位图；PDF 用 Android `PdfRenderer` 逐页懒渲染（HUD 缩放/适应宽度/页码）；图片与 SVG 支持双指缩放/平移/双击、适应宽度/100%/百分比 HUD。
  - **菜单/自动刷新**：预览顶部保持无标题/无底栏，仅有返回、切换预览方式（多渲染器时）、重新读取、更多；更多菜单含复制内容、代码自动换行、自动刷新开关、图片复制/下载、PDF 下载。预览通过 `workspaceFiles/changes` watcher 自动刷新，同一 renderer 刷新手动/自动均保留旧内容直到新结果回来（滚动位置保留），切 renderer 才 Loading；watcher 断流静默退避。文件面板与预览的图片复制均用 `NativeFileStore.copyImageToClipboard`。
  - **测试/验证**：新增 `NativeFilePreviewModelTest` 4 项（renderer 选择/默认项/TSV 分隔符、CSV 引号/多行/CRLF/不等长/尾换行、语言映射）与 `NativeFilePreviewRenderersTest` 4 项（Markdown 标题段落、代码+行号、CSV 单元格、HTML 去 script/img 后渲染）；全量 Android **168 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：Markdown YAML frontmatter 未做专门键值展示（按普通 Markdown 处理）；HTML 忽略 CSS/图片/脚本且链接仅样式不可点、单页最多 1000 行可加载更多；代码选择复制含行号，原始复制用更多菜单；CSV 不可选单元格/排序；PDF 不支持文字选择/双指缩放（HUD 按钮缩放），每页横向滚动；SVG 依赖 AndroidSVG 支持范围、超过一页可能不完整；图片 100% 以像素映射近似；预览自动刷新/长按复制图片未做真机并发验证；Office (doc/docx/xls/xlsx/ppt/pptx) 经 OfficeKit 转 PDF、xls/xlsx 表格未接；changes summary/diff 审查与行内文件引用仍未做。
- **文件面板对齐 Web P0（2026-12-20，feat/file-panel-parity）**：承接用户此前「文件查看没有 web 端功能全」，先完成文件面板/搜索/自动刷新/动作层对齐。
  - **树形浏览/隐藏开关**：`NativeFilesPanel` 从单层目录+返回上级改为根目录懒加载树：目录点击展开/折叠并按相对路径懒读子目录，目录优先+名称排序，加载中/失败+重试/空目录/隐藏项未显示/截断提示行；眼睛按钮切换隐藏项（与搜索共用 showHidden）。
  - **搜索偏好**：新增 `NativeFileSearchPrefs.kt` 对齐 Web `search-rules.ts`/`search-preferences.ts`：默认排除列表（.git/.hg/.next/.pnpm-store/.svn/.turbo/.yarn/build/coverage/dist/node_modules/.DS_Store/.Spotlight-V100/.Trashes/.fseventsd/Thumbs.db/desktop.ini/$RECYCLE.BIN/System Volume Information）、normalizeRulePath 校验（空/NUL/绝对/./../通配符）、add（置顶并启用、去重）/remove/按规则启用/还原默认/enabledPaths/isDefault、按工作区根 key 持久化（SharedPreferences，只存非默认字段，全默认删除条目；读回逐字段容错、丢弃非法/重复规则）；搜索请求真实传入 enabledPaths/includeHidden/respectGitignore；空结果按 hidden/excluded/ignored 组合解释。新增 `NativeFileSearchSettings.kt` 全屏设置（显示隐藏项、遵循 .gitignore、规则开关/删除/添加校验/恢复默认、已启用计数）。
  - **自动刷新**：`NativeClientActivity.openWorkspaceFilesChanges` 用 raw stream 打开 `workspaceFiles/changes`（workspaceFileScopeId+path）；`NativeFileWatch.kt` 解析 ready/change/absent 帧（兼容 direct kind 与 value 包装）；文件面板对根和所有已展开目录各起 watcher（`activity.clientGeneration` 变化时重建），change 后 200ms 防抖 `loadDir`，不可 watch/断流静默退避重连，不把树变成错误页；手动刷新仍可重读根与全部已展开目录。
  - **长按动作**：文件行/搜索结果文件行 `combinedClickable` 长按打开动作对话框：下载到本机（复用 downloadToCache + NativeFileStore.saveToDownloads）；图片额外「复制图片」（NativeFileStore.copyImageToClipboard，FileProvider URI + image MIME 写系统剪贴板）。搜索命中目录会展开祖先并关闭搜索定位到树。
  - **测试/验证**：新增 `NativeFileSearchPrefsTest` 5 项（默认值/规则校验与保留字符、规则增删启停/重复置顶、JSON 只存差异字段/容错读回、工作区 key/空结果提示）；`NativeFileWatchTest` 2 项（ready/change/absent direct 与包装帧）；全量 Android **160 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/后续**：本轮只做文件面板/搜索/自动刷新/动作；预览渲染器仍为现有文本/代码/Markdown 纯文本/图片 Fit/二进制提示，PDF/Office/HTML/SVG/CSV 未接、图片无缩放、预览页不自动刷新；含通配符/Host watch-unsupported 的差异按上述降级；「复制图片」依赖目标应用能读取 FileProvider URI；chmod 等改动未做。下一批继续预览渲染器、PDF/Office/CSV/HTML/SVG、图片缩放与预览自动刷新，再接 changes summary/diff 审查与行内文件引用。
- **手机/Web 会话状态实时同步修复（2026-12-20，fix/session-state-sync）**：用户反馈「手机和 web 端会话状态不同步」。
  - **根因**：Host 的 api-session/added|removed|status|activity|error 事件经 App 级 HarnessEventsClient 到达，但此前只把 api-session/status 交给 DshApp.onHostTurnStatus 做任务完成通知、api-session/added 只取会话名；原生 UI 没有消费这些事件。首页/抽屉的 sessions 只在初次加载、手动操作或重进时 loadSessions()，条目的 running/updatedAt/标题/新增/移除都不会随 Web 或其它客户端变化刷新；活跃会话的运行中状态也只靠 session/follow 的 turn/start|end，follow 重连/漏事件时会与 Web 不一致。NativeClientActivity 里还留着未接线的 NativeListState/applyListEvent。Web 端 api-session-controller 则是直接 $on('api-session/...') 实时更新列表（added/removed/status/activity/error）。
  - **修复**：HarnessEventsClient 新增 onSessionEvent（转发任意 api-session 系列原始 event+args）与 onReady（事件流 ready/重连）；DshApp 提供 hostSessionEvents: SharedFlow<HostSessionEvent>（事件线程 tryEmit、128 缓冲 DROP_OLDEST），ready 时发 events/ready。NativeClientActivity 用纯函数 applySessionListEvent(sessions, eventName, args) 取代死代码：added 插入/替换并过滤 subagent 按 updatedAt 排序、removed 过滤、status 更新 running 且清除 blank、activity 更新 updatedAt 重新排序；parseSessionSummary 开放为 internal。
  - **UI 接线**：NativeMobileUi.MobileDshApp 收集 hostSessionEvents：实时更新 sessions 与 selectedSession，收到 added/removed/events-ready 时再 refresh() 拉权威快照补全 workspace 归属/archived/pinned（事件流重连可能漏通知）；首次之后每次 ON_RESUME 也补拉一次；初次加载后按最新列表同步 selectedSession。selectedSession 的模型/权限/预设/effort 变化会刷新 composer 选择。NativeMobileChatScreen 订阅同一事件流，api-session/status 对当前会话直接更新 running；跟进全局 session.title 变化同步标题。
  - **测试/验证**：新增 NativeSessionSyncTest 5 项（summary 解析、status/blank、activity 排序、added/替换/过滤 subagent、removed/畸形 args no-op）；全量 Android **153 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无变化。
  - **限制/未做**：会话消息正文仍依赖 session/follow（follow 收到事件会追加；重连走 snapshot baseline）；本次补的是列表/运行状态/标题/模型权限等会话摘要级状态。selectedSession 被 removed 时回首页；若 Host 只发 activity 而列表里没有该会话（漏 added），需等 refresh/ready 兜底。未做双端真机并发录屏验证，手机安装与 PR/CI 结果见提交。
- **参考 Web 端移植流式 Markdown 渲染（2026-12-20，feat/streaming-markdown-web-port）**：用户要求「完全参考 web 移植」。核对了本机 DSH Web 端 `dsh-client-ui-primitives/src/client/markdown/`（`incremental.ts`、`MarkdownText.tsx`、`parse.ts`、`render.tsx`、`highlight.ts`、`CodeBlock.tsx`），在原生 Compose 上按同一设计补齐。
  - **流式解析/冻结块**：Web 用 `IncrementalMarkdownParser` 冻结前缀、尾留 2 块，源码 offset 做稳定 key；原生仍用 mikepenz 0.46 `StreamingMarkdownState`（JetBrains `StreamingMarkdownFile` 的 `stableChildren` + `unstableTail`）作为等价增量解析底座。新增 `MobileStreamingMarkdownSuccess`（`MobileMarkdownStreamingBlock` 的 `success` 槽）按 web `StreamingRenderer` 分 frozen/tail 两段渲染：顶层块按 `startOffset/endOffset` 稳定 key；`endOffset < content.length` 的冻结块缓存首次源串，尾部块与仍可能增长（`endOffset == content.length`）的块每快照重新取源串（修正 `StringBuilder` 同一实例导致 remember 失效的问题）。
  - **开放代码围栏修复**：对照 web 的 open-fence frontier，发现 0.46 `MarkdownCodeFence` 假定围栏闭合——未闭合时代码取到 `children[size-2]` 会丢掉最后一个 `CODE_FENCE_CONTENT` 子节点（流式每行内容只到倒数第二行）。在 `ChatCodeFenceBlock` 对无 `CODE_FENCE_END` 的围栏改为取开围栏行之后的全部源文本（保留语言/`.replaceIndent()`），闭合围栏仍走库实现；流式代码逐行增长恢复。
  - **双高亮臂**：参考 web streaming/settled 两套高亮，新增 `LocalMobileMarkdownStreaming`；`ChatCodeFenceBlock` 把 streaming 标记传给 `ChatCodeBlock`。流式臂 `rememberStreamingCodeHighlights` 为同一代码块复用单个 `Highlights` 实例（其内部 `CodeSnapshot` 对 append 后缀做增量分析），并修掉旧 `produceState` 保留旧 `AnnotatedString` 导致代码滞后/旧内容的问题；最终 durable 行走最终臂 `rememberCodeHighlights`（代码变化时先显示当前纯文本、后台完整高亮后替换）。
  - **测试/验证**：`NativeMarkdownStreamingTest` 新增流式代码块用例（open fence 逐行 append、非前缀 reset 旧代码不残留），共 3 项；全量 Android **148 项**单测、Roborazzi verify、assembleDebug、comments check 通过；既有 golden 无需变更。
  - **Web 中未移植/差异**：Web 的 Shiki TextMate 逐行语法状态缓存无法直接搬到 `Highlights`（无 grammar-state API），原生用其内置增量快照近似，保留「流式增量 / 最终完整」两臂；Web 的流式/最终双语法（数学公式仅 settled、文件 mention/引用目标延迟）在本项目当前无数学/mention 功能，GFM 引用定义在流式期可能显示为字面文本并在最终 durable 全量解析自愈（与 Web 文档所述的引用冻结偏差同类）；Web 也不做 DOM 虚拟化，原生保持 `Column` 渲染，但按 web 思路缓存冻结块源串并让 Compose strong skipping 跳过旧块；独立图片行流式仍回退静态保留路径；未引入 compose-markdown 的 `holdUnsettledLines`。
- **流式 Markdown 增量渲染升级（2026-12-20，feat/markdown-streaming-upgrade）**：用户要求按 GitHub 成熟方案「升级」。承接上一轮：0.38.1 的 `retainState=true` 只解决重解析期间 Loading 空白，仍是每个发布节拍全量解析。
  - **升级矩阵**：KGP 通过顶级 `buildscript { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }` 覆盖 AGP 9.4 内置的 2.2.10，`org.jetbrains.kotlin.plugin.compose` 同步 2.4.21；构建/JVM 测试 JDK 17 → **21**；`compileSdk` 36 → **37**、`buildToolsVersion=37.0.0`（CI 安装 `platforms;android-37.0` 与 `build-tools;37.0.0`）；Compose BOM 2026.06.01 → 2026.08.00（解析 Compose 1.12.1）；coroutines-android 1.10.2 → 1.11.0；markdown-renderer m3/-code 0.38.1 → **0.46.0**。`targetSdk` 仍显式 35、`core-ktx` 仍 1.18.0 未动。
  - **升级依据**：markdown-renderer 0.46.0 的 AAR `minCompileSdk=37`、POM 要求 `kotlin-stdlib:2.4.21` / `compose.foundation:1.12.1`，且 AAR 为 Java 21 字节码（class 65；Robolectric 在 JDK 17 下抛 `UnsupportedClassVersionError`）；`StreamingMarkdownState`（0.43+）提供 `rememberStreamingMarkdownState()` + `Markdown(streamingMarkdownState=...)`，只解析不稳定尾部。`ImageTransformer.placeholderConfig` 在 0.46 改为 `(link, density, containerSize, imageWidth, imageSize, imageSizeChanged)` 且返回 dp 尺寸，已按原 360dp 限高/容器限宽语义适配。
  - **代码**：`MobileMarkdown` 增加 `streaming` 参数；静态内容仍走 `rememberMarkdownState(retainState=true)`；流式纯文本走 `MobileMarkdownStreamingBlock`：文本为上一版本前缀时只 `append` 新增后缀，重连/回退等非前缀更新或图片拆段切换时用 `key(generation)` 重建状态（同时把 `Markdown(streamingMarkdownState=...)` 放进同一 key，避免 `collectAsState` 暂留旧 snapshot 配空 content 的 `StringIndexOutOfBoundsException`）；含独立图片行的流式内容回退静态保留路径。`ChatAssistantRow` 的 streamRows 调用传 `streaming=true`，`ChatReasoningRow` 传 `streaming=running`；durable 行保持 `streaming=false`。
  - **测试/基线**：`NativeMarkdownStreamingTest` 增加流式用例（append-only 更新出现新文本；非前缀重置后无旧文本残留），与静态 retain 用例共 2 项；全量 Android **147 项**单测、Roborazzi verify、assembleDebug、comments check 通过。升级导致 3 张 golden 变化并重新录制：`chat_codeblock_light.png`（现在识别 `kotlin` 并显示语法高亮/语言名，旧基线为「代码块」无高亮，按 web CodeCard 语义接受）与 `cot_reasoning_light/dark.png`（失败态工具栏在 Compose 1.12 下 2px 位移，内容无缺失）；人工检查 diff 后保留。
  - **文档/CI**：README 版本与依赖、docs/releasing 工具链/升级上限更新；CI test/build job 改 JDK 21 + SDK 37/build-tools 37；本地命令需 `JAVA_HOME` 指向 JDK 21（JDK 17 只能跑旧构建）。
  - **限制/后续**：仍只在流式纯文本分支做增量解析，含独立图片组/最终 durable 消息走静态保留路径；未引入 compose-markdown 的 `holdUnsettledLines`/分块懒渲染（需要换库，本项目保留 mikepenz）；markdown 0.46 的 streaming state 无 reset API，重置依赖 key 重建；CI/手机安装与 PR 结果见提交。
- **流式 Markdown 闪烁修复（2026-12-20，fix/markdown-streaming-flicker）**：用户反馈「流式响应还是有问题」，此前连接层已无 follow Closed/自动重连日志；继续排查定位到渲染层根因。
  - **根因**：`MobileMarkdownBlock` 直接调用 `mikepenz m3.Markdown(content=text)`，默认 `retainState=false`。0.38.1 的 `rememberMarkdownState` 在内容变化时 `updateInput()` 会把 StateFlow 设回 `State.Loading`（默认 loading 槽为空 Box），随后在 `Dispatchers.Default` 全量重解析；聊天 32ms 合并发布每个 assistant-stream chunk 都触发一次 Loading 空白帧，内容反复消失再出现 → 屏幕持续闪烁。
  - **GitHub 成熟方案调研**：mikepenz/multiplatform-markdown-renderer 文档明确 `rememberMarkdownState(..., retainState=true)` 在异步重解析期间保留上一版内容，避免旧内容与 loading 状态之间的闪烁；其 0.43+ 新增 `rememberStreamingMarkdownState()` 只重解析不稳定尾部；adamglin0/compose-markdown 使用可恢复块解析器/稳定块缓存、`holdUnsettledLines` 防表格/标记行结构跳变、`LazyListScope.markdown` 分块懒渲染。
  - **取舍**：当前工程固定 Kotlin 2.2.10 / compileSdk 36 / markdown-renderer 0.38.1（0.39+ 需 Kotlin 2.3/2.4，0.42+ 需 compileSdk 37；compose-markdown 需 compileSdk 37/Compose 1.12），本轮先用当前版本已有官方能力：`MobileMarkdownBlock` 显式 `rememberMarkdownState(content=text, retainState=true)` 并把 `markdownState` 传给 `m3.Markdown`；不改其他 UI/绑定。
  - **回归测试**：新增 `NativeMarkdownStreamingTest.updatingMarkdownRetainsPreviousContentDuringAsyncReparse`：先渲染 old 标记，再切到超大新文档并用 `waitForIdle` 检查 old/new 至少一个仍可见；实测 `retainState=false` 时测试失败（Markdown blanked while re-parsing），`retainState=true` 通过；全量 Android 单测（146 项）/verify/assemble/comments/CI 见提交。
  - **限制/后续**：目前仍是每个发布节拍全量后台重解析 + 保留旧内容（不空白），超大文档的 CPU/长列表渲染成本仍随块数增长；未引入 0.43+ incremental streaming state、稳定块懒列表或 `holdUnsettledLines`（若后续仍见结构跳变/长流卡顿，需要升级 Kotlin/compileSdk/依赖或引入 compose-markdown 分块方案）。代码块高亮仍按版本异步更新，未改。
- **原生审批卡中文显示修复（2026-12-20，fix/approval-card-localization）**：用户反馈「审批怎么是英文；web 显示是中文，手机 App 是英文」。
  - **根因**：Host approval/request 同时带 `reason`（审计/旧回退用英文）与 `displayReason`（本地化文案 `en`/`zh`）；Web ApprovalPanel 优先按当前语言显示 `displayReason`，没有时才回退 `reason`，再没有才用本地化兜底模板。原生 `MobileApprovalTakeover` 却把英文 `reason` 当主标题，`displayReason.zh` 只当次要描述，并在右上角直接显示原始 `toolName`（如 `bash`）。
  - **修复**：新增纯函数 [NativeApprovalPresentation.kt](</home/xsj/Documents/deepseek-harness/default-workspace/dsh-handheld/android/app/src/main/java/com/dshhandheld/app/NativeApprovalPresentation.kt>)：标题取 `displayReason.zh` → `displayReason.en` → `reason` → 中文兜底「工具 <中文工具名> 请求越权执行」；工具标签用现有 `toolTitleLabel`（bash/pwsh→运行命令、write→写入等，未知保留原名）；`displayReason` 存在时不再显示英文 `reason` 主/次行。`MobileApprovalTakeover` 改用该结果；保留「等待审批/拒绝/允许一次」、testTag 与回执 JSON（allowed-once/rejected）不变。
  - **测试**：新增 `NativeApprovalPresentationTest`（zh 优先、缺 zh 用 en、无 displayReason 回退 reason、全空中文模板、工具名映射/未知保留）；`NativeCardUiTest` 新增带 displayReason 的用例并断言中文标题/工具标签且英文 reason 不出现，旧用例改用「运行命令」；`NativeCardScreenshotTest` 审批样例加入中英 displayReason，重新录制 `android/app/src/test/screenshots/approval_card.png`（图中「等待审批 / 运行命令 / 以完全权限运行命令：验证原生审批卡片 / 拒绝 / 允许一次」）。
  - **验证/限制**：定向测试（NativeApprovalPresentationTest + NativeCardUiTest）与重新录制通过；全量 Android 单测/verify/assemble/comments/CI 与手机安装见提交。若 Host 完全没有 `displayReason` 且 `reason` 为英文，原生与 Web 均只能显示英文 `reason`（不客户端翻译审计原因）；本次未改动提问卡（Host question 文案若也为英文需另查）。
- **流式响应持续闪烁修复（2026-12-20，fix/stream-backpressure-flicker）**：用户反馈「流式响应屏幕一直在闪」。定位到上一批 mux 背压改动的缺陷：每流队列上限 256，`deliver_stream_event` 在队列满时直接移除该流（无日志）；`DshStream::next` 排空已入队帧后返回 `Closed`，`NativeMobileChat` 的 `Closed` 分支置 `streamDown=true` 并触发自动重连/重取 snapshot baseline；assistant-stream 突发或手机端消费者稍慢时反复断开重连 → 屏幕持续闪。
  - **Rust 修复（dsh.rs）**：队列仍为 256 有界，但满时不再丢弃流；`deliver_stream_event` 改为 async，队列满则等待 1ms 重试直到消费者腾出槽位（真背压）；仅当流被取消/已关闭/registry 移除时退出；terminal 帧等待空间后投递并从 registry 移除。这样保持内存上限且不会因瞬时积压静默断开流。
  - **Kotlin 诊断**：`NativeMobileChat` 的 follow/`$events` 流错误、End/Closed 与自动重连新增 DiagLog（`follow 流结束/关闭`、`流断开自动重连 #N ok=...` 等），方便后续若仍闪可取证；不改 UI 结构、不改 UniFFI 签名。
  - **回归测试**：改写 `slow_stream_consumer_backpressure_preserves_stream_and_events`（容量 1，第二条投递等待而不移除流，顺序保持、流仍在 registry）；新增 `burst_stream_backpressure_preserves_order_without_disconnect`（mock WS 一次发送 600 条 item > 256 队列，消费者延迟 200ms，仍按序收齐 600 条并正常收到 End；旧实现会在约 256 条后断开为 Closed）。`cargo test -p dsh-core --locked` 65 passed / 3 ignored。
  - **限制/未做**：未在用户手机录屏/日志中直接抓到断开重连证据（此前 NativeMobileChat 对 Closed/重连无日志），本修复基于代码路径与可复现单测；若用户设备仍闪，可查看新加的 follow/events/重连 DiagLog。背压等待期间同一 mux 的其它流读取会暂缓（消费者恢复后继续）；未做真实手机长流压力测试。Android 全量 139 项单测/verify/assemble 与手机安装见提交验证。
- **Rust 核心后续功能·收尾验证（2026-12-20）**：目标剩余的真实 sshd/live smoke 已完成并全部通过（未触碰用户 127.0.0.1:3080 的 dsh web）。
  - **环境**：本地测试 sshd `127.0.0.1:2222`（`/tmp/sshd_test/sshd_config`，client_key）；独立 `DSH_HOME=/tmp/dsh-live-home` 的临时 `dsh web --profile web --no-open --host 127.0.0.1 --port 3099`；临时 token 从启动输出抽取，隔离 profile 不共享用户配置。
  - **命令**：`DSH_SSH_TEST_PORT=2222 DSH_SSH_TEST_USER=xsj DSH_SSH_TEST_KEY=/tmp/sshd_test/client_key DSH_SSH_TEST_KNOWN_HOSTS=/tmp/sshd_test/smoke_known_hosts DSH_SSH_TEST_REMOTE_PORT=3099 DSH_LIVE_BASE=http://127.0.0.1:3099 DSH_LIVE_TOKEN=<temp> cargo test -p dsh-core --locked -- --ignored --nocapture --test-threads=1`。
  - **结果**：`live_dsh_server_smoke` ok（`session/list` 0 sessions、`session/search` 0 items，走 `DshClient::connect`/typed `session_list`/`session_search`）；`ssh::smoke_against_local_sshd` ok（known_hosts 学习、exec、start_forward 回环、shutdown）；`tunnel::smoke_tunnel_manager_against_local_sshd` ok（token fetch: candidates=3 statuses=["401","401","303"] verified=true len=43；Base/health/exec/typed token 路径）；共 **3 passed / 0 failed**。
  - **清理**：临时 web、测试 sshd、`/home/xsj/.dsh/run/web-smoke.log`、`/tmp/dsh-live-home` 均清理；用户 dsh web 仍返回 HTTP 401（未被停/重启）；`jniLibs` 已移除；工作树干净。
  - **说明**：`live_dsh_server_smoke` 的 session/search 在空隔离 profile 中为 0；`cargo test` 默认仍跳过这 3 项（需上面环境变量）；本轮 `--ignored` 命令作为 live 验证单独执行，CI 仍跑 64 passed / 3 ignored（默认忽略 live 依赖）。
- **Rust 核心后续功能·第五批（2026-12-20，feat/rust-core-p1-typed-api-2）**：typed UniFFI API 收口第二批，`rpcRaw` 基本降为设置页专用逃生舱（团队：lead 负责 `dsh.rs`/`NativeClientActivity`/绑定；`kt-typed-settings` 迁移 UI/设置；`kt-typed-jobs` 迁移 Jobs）。
  - **新增 Rust typed 方法**：`settings_describe`、`settings_mutate(ns, ops, expectedRevision?)`、`settings_update(ns, patch, expectedRevision?)`、`settings_open_document`；`models_catalog`、`permission_presets_catalog/set`、`agent_presets_list/select`、`session_select_model(sessionId, provider, model, reasoningEffort?)`；`cot_translation_limits/translate`；Jobs：`job_list`、`job_follow(sessionId, jobId, from)`、`job_kill`（返回完整 envelope）。参数/数组/对象/非空校验；UniFFI 绑定重新生成。
  - **Kotlin 迁移**：`NativeClientActivity` 新增全部包装并迁移 `cotTranslation` 与 `loadBusyEnterMode`；`NativeMobileUi` 的 settings/models/permissionPresets/agentPresets/session selectModel 调用全部 typed；`NativeSettingsScreens.rpcIo` 对 settings describe/mutate/update/open、models/catalog、permissionPresets/catalog、agentPresets/list、cotTranslation/limits 分发 typed（account/credentials/llm/anysearchStatus/agentPresets/read 继续逃生舱默认分支）；`NativeJobsAutomation` 的 job/list、job/follow 流与 job/kill 分发 typed（scheduleRpc else 保留逃生舱）。
  - **测试**：`cargo test -p dsh-core --locked` 64 passed / 3 ignored（新增 settings/models/presets/cot/job-kill mock-server wire roundtrip 13 调用；typed job/list+job/follow mock WS 端点/参数断言；扩展参数校验测试）；Android 139 项单测、verify、assemble、comments check 通过；手机安装最新 APK。
  - **剩余 raw**：仅 `NativeSettingsScreens.rpcIo` 默认分支里的 `llm/*`、`credentials/*`、`account/*`、`anysearchStatus/*`、`agentPresets/read`（以及 `scheduleRpc` 未命中分支）；`rpcRaw`/`rpcEnvelopeRaw`/`openRawStream` 仍作为逃生舱保留。
  - **限制**：typed 流 endpoint 仅新增 job/list、job/follow 断言（terminal/watch、terminal/retain、terminal/attach、workspace/follow 复用前批 open_stream 测试，未逐条名称断言）；Android 层为编译+全量单测验证，本轮未做模拟器 UI 走查；真实 sshd/live smoke 已见顶部「收尾验证」条目（3 项通过）。
- **Rust 核心后续功能·第四批（2026-12-20，feat/rust-core-p1-typed-api）**：typed UniFFI API 收口第一批（团队：lead 负责 `dsh.rs`/`NativeClientActivity`/queue、commands、workspace archive+绑定；`kt-typed-terminal` 迁移终端/文件；`kt-typed-schedule` 迁移 schedule）。
  - **新增 Rust typed 方法（UniFFI 导出）**：queue/inbox：`update_queue_item`、`session_projections`、`session_inbox`；workspaceFiles：`workspace_files_stat/read/list/search`；terminal：`terminal_environment/shells/list/create/close/rename` + `terminal_watch/retain/attach` 流；commands：`commands_list/execute`；schedule：`schedule_catalog/create/edit/run/history`（返回完整 result envelope，保留 schedule_conflict/details 等 UI 错误码）；workspace：`workspace_follow`、`workspace_archive_session`、`workspace_unarchive_session`、`workspace_pin_session`。参数校验与 wire 形状与旧 raw 调用一致；UniFFI 绑定重新生成。
  - **Kotlin 迁移**：`NativeClientActivity` 增加 typed 包装并替换 queue/inbox、workspace stat/read/list/search/download、commands/list/execute、workspace follow/archive/unarchive/pin、terminal RPC 与流、schedule RPC；`NativeTerminalState/Screens`、`NativeFilesScreens`、`NativeJobsAutomation`（scheduleRpc 分发；job/kill 仍走 rpcEnvelopeRaw 逃生舱）、`NativeSessionDrawer`、`NativeMobileChat` 对应替换；`rpcRaw`/`rpcEnvelopeRaw`/`openRawStream` 保留为逃生舱。
  - **测试**：`cargo test -p dsh-core --locked` 62 passed / 3 ignored（新增 typed 参数校验 + mock-server wire roundtrip：workspaceFiles stat/read/list/search、updateQueue/projections/inbox、terminal env/create/rename、commands list/execute、schedule catalog/create/history、workspace archive/unarchive/pin 等）；Android 139 项单测、Roborazzi verify、assemble、comments check 通过。
  - **剩余 raw（后续轮次）**：`settings/describe` 与 settings mutate、`models/catalog`、`permissionPresets/catalog|set`、`agentPresets/list|select`、`session/selectModel`、`cotTranslation/limits|translate`、`job/list|follow` 流与 `job/kill`；本轮列出的五个高优先 namespace 已全部走 typed。
  - **限制**：typed 流方法（terminal/watch|retain|attach、workspace/follow）复用现有 open_stream/mux 路径，未逐条做 mock WS 名称断言；Android 层以编译 + 全量单测验证，本轮未新增模拟器 UI 走查；未对真实 Host 全 namespace 做 live smoke。
- **Rust 核心后续功能·第三批（2026-12-20，feat/rust-core-p1-retry-owner）**：初始失败自动重试所有权迁入 Rust（团队分工：lead 实现 Rust `tunnel.rs` 与 Kotlin 适配；`rust-tunnel-retry` 被叫停后未改文件）。
  - **Rust `TunnelPolicy`/`Retry`**：新增 UniFFI `TunnelPolicy`（单次拨号 3 次；探针 30s/重试 5s/连续 4 misses；稳态退避 5/15/45s；初始退避 5/15/30/60/120/300s；初始上限 40；`TunnelManager::policy()` 返回）。新增 `RetryPhase`（Waiting/Dialing/Succeeded/Exhausted）、`RetrySnapshot`（phase/attempt/next_in_ms/last_error/base）、`TunnelEvent::Retry` 与 `TunnelManager::retry_snapshot()`；`TunnelManager::start()` 首轮失败仍返回 0，但不再放弃：同步发布 Waiting(attempt=1, 5s)，后台初始重试 supervisor 按档位拨号/发布 Dialing/Waiting，成功发 Succeeded 后转入原稳态 supervisor；40 次耗尽发 Exhausted 并置 `running=false`（nudge 不会自行重启，手动连接新建 manager）；`shutdown()` 清 retry_snapshot 并打断初始等待；初始等待期间 `nudge_now()` 立即拨号并把下一档重置回 5s。
  - **Kotlin 只保留 UI 适配**：删除 `DshApp` 旧引擎（`RETRY_BACKOFF_MS`/`RETRY_MAX_ATTEMPTS`/`retryExecutor`/`retryTask`/`retryEpoch`/`retryCfg`/`retryStep`/`scheduleRetryAfterFailure`/`retryNow`/`startRetryDial`）；`ensureTunnel` 首轮失败时发布隧道对象并同步首个 Waiting 快照，`currentRetryState()` 由 Rust 快照驱动；`handleRustRetrySnapshot` 映射 Waiting→倒计时、Dialing→拨号中、Succeeded→清除并触发 `onAutoRetryConnected`（补齐 token/落盘/开屏）、Exhausted→失败并保留最后错误；网络恢复回调只调用 `sshTunnel.nudgeNow()`（含初始重试中的隧道）。`SshTunnel` 新增 `onRetryEvent` 转发与 `retrySnapshot()`；`ConnectController.applyRetryState(0)` 用最后错误刷新失败提示。UniFFI 绑定重新生成。
  - **验证**：`cargo test -p dsh-core --locked` 59 passed / 3 ignored（新增策略默认值、初始 5/15/30/60/120/300s 档位、manager policy/空快照、127.0.0.1:1 首轮失败后 Waiting 事件且 manager 保持重试；原有稳态/探针测试保留）；Android 139 项单测、verify、assemble、comments 通过。
  - **模拟器实测（AVD dsh-test + 测试 sshd，2026-12-20 12:53）**：sshd 关停冷启动 → 首轮失败进入「自动重试中」，Rust 日志 attempt=1 nextInMs=5000 → 实际拨号 5s 后失败，attempt=2 nextInMs=15000 → 30s 档；12:53:44 恢复 sshd 并把 App 拉回前台（onResume nudge）→ 立即跳过剩余 30s 等待 → attempt=3 拨号成功、Base 更新、事件流就绪、自动取 token → `自动重试：Rust 第 3 次拨号成功` → `finishConnected` → 原生 NativeClientActivity 成为 topResumedActivity。
  - **限制/未测**：40 次耗尽（Exhausted）路径仅靠逻辑/策略单测与代码审查，未在模拟器跑到 40 次；后台上网回调触发的 nudge 未单独模拟（前台 resume nudge 已验证）；初始 3 次拨号仍同步阻塞 `ensureTunnel` 后台线程（等价旧最坏 90s）；重复 Waiting 快照已做去重（避免倒计时被重置），未对进程被杀后重试恢复单独验证；真实 sshd/live smoke 仍 ignored。
- **Rust 核心后续功能·第二批（2026-12-20，feat/rust-core-p1-mux）**：mux WebSocket 心跳、失活检测与每流有界背压（lead 实施，无 UniFFI/Kotlin 签名变化）。
  - **心跳**：writer 任务每 20s 发送 WS Ping（`MUX_PING_INTERVAL`）；reader 收到任何帧（含 Pong/控制帧）刷新 `last_activity`；watchdog 每 5s 检查（`MUX_WATCHDOG_INTERVAL`），超过 60s 无活动（`MUX_IDLE_TIMEOUT`）则置 `alive=false`、将所有活跃流以 `gateway/heartbeat: stream mux heartbeat timed out` 失败、发送 Close，之后 `open_stream` 自动重建 mux。`connect_mux_with` 可注入三个间隔用于测试（零间隔拒绝），生产 `connect_mux` 使用默认常量。
  - **背压**：每流队列从无界改为 `sync_channel(256)`（`STREAM_QUEUE_CAPACITY`）；reader 用 `try_send` 投递，Full/Disconnected 只移除该流并丢弃 sender（消费者排空已入队事件后 `next()` 得 `Closed`，由 Kotlin follow/attach 的 Closed 路径重连/重同步），避免慢消费者导致无界内存增长；terminal 帧照旧投递后移除；shutdown/广播改用 `try_send`，不会因满队列阻塞。
  - **测试**：新增 `slow_stream_consumer_is_disconnected_instead_of_unbounded_queue`（容量 1 溢出仅断开该流、不再接收）、`mux_heartbeat_ping_keeps_idle_mux_alive`（mock WS 服务器回 Pong，超过 idle 超时仍 alive 且收到 Ping）、`mux_heartbeat_watchdog_fails_silent_mux_and_streams`（静默服务器不读 Ping 时 watchdog 判死并给流 `gateway/heartbeat` 错误）；`cargo test -p dsh-core --locked` 55 passed / 3 ignored。
  - **限制**：20s/60s 生产间隔未对真实 Host 长跑验证（mock 用毫秒级间隔）；依赖 Host 对 Ping 回 Pong（Node ws 默认支持）；慢流是断开而非断点续传，错误帧不丢失但溢出时该流会缺少后续帧，依赖 Kotlin 重连取新 baseline；未改变 `DshStream::next` 签名/绑定。
- **Rust 核心后续功能·第一批（2026-12-20，feat/rust-core-p1）**：新目标「补全功能」第一包：流关闭/超时语义与 SSH 错误结构化（团队分工：lead 负责 `dsh.rs`/Kotlin 迁移/绑定，teammate `rust-ssh-error` 负责 `ssh.rs`/`token.rs`/`tunnel.rs`）。
  - **DshStream 明确结果**：`DshStreamEvent` 新增 `Timeout`（请求窗口内无帧、流仍打开）与 `Closed`（已结束/已关闭/transport 断开）；`DshStream::next(timeout_ms)` 改为直接返回 `DshStreamEvent`（不再 `Option`；End/Error 后标 closed，后续返回 Closed）。
  - **Kotlin 全量迁移（10 处消费点）**：NativeClientActivity workspace/follow（2）、NativeMobileChat follow/$events（2）、HarnessEventsClient（1）、NativeTerminalScreens watch（1）、NativeTerminalState retain/attach（2）、NativeJobsAutomation job/list/follow（2）；轮询循环遇到 Timeout 继续等待，End/Closed 按原语义结束/抛错，所有 when 加 Timeout 分支保证穷尽（attach 中 Closed 归入 Ended/Exited 路径）。
  - **SshError 结构化**：`SshError` 改为 UniFFI 枚举 `Auth/HostKey/Timeout/Transport/Closed/Failed`（`detail` 字段、Display 保持历史文本）；`ssh.rs` 按认证/主机密钥/超时/断连/关闭/参数分类映射，`token.rs`/`tunnel.rs` 适配；`fail(...)` 兜底 Failed；新增 5 项测试（变体渲染、私钥口令映射、connect 超时/主机密钥/传输分类、channel/auth 分类、无会话 token 错误）。
  - **验证**：`cargo test -p dsh-core --locked` 52 passed / 3 ignored（含 lead 新增 stream Timeout/Closed 测试、SshError 5 项）；UniFFI 绑定重新生成；Android `compileDebugKotlin` 通过；全量 Android 单测 139 项、verify、assemble、comments check、CI 见 PR。
  - **本目标剩余（后续 PR）**：mux ping/pong 心跳与失活检测、有界背压；初始失败自动重试迁入 Rust `TunnelPolicy/Retry`，删除 Kotlin `DshApp` 初始退避引擎；typed UniFFI API 收口（queue/inbox、workspaceFiles、terminal、commands/schedule）；真实 sshd/live smoke 验证。限制：`DshException`/`SshException` 生成的 Kotlin `message` 带字段前缀（`detail=...`），旧子串判断仍可命中；3 个 live smoke 仍 ignored。
- **Rust 核心 P0 加固·第二批（2026-12-20，fix/rust-core-p0-errors）**：完成本目标的认证错误模型与显式关闭部分。
  - **结构化 `DshError`**：改为 UniFFI 错误枚举 `Unauthorized/Forbidden/Timeout/Transport/Protocol/Http/Remote/Failed`（字段用 `detail` 避免 Kotlin `Throwable.message` 冲突；Display 保持历史文本，如 `RPC HTTP 401`、`token exchange rejected: HTTP 403`、`{code}: {message}`）；RPC 401/403→Unauthorized/Forbidden、其他 HTTP→Http、reqwest 超时→Timeout、连接/读写错误→Transport、非法 JSON/envelope→Protocol、RPC `ok:false`→Remote、连接 token exchange 403 与 mux 握手 HTTP 401/403 也会分类；`DshClient::connect`/download/stream 同步映射。
  - **Kotlin 类型化恢复**：`NativeClientActivity.isUnauthorized` 先匹配 `DshException.Unauthorized`/`Forbidden`（覆盖 RPC 401/403、token exchange、以及以前字符串匹配漏掉的 mux 握手 403），保留旧字符串 fallback 兼容旧 native 库/包装异常；重新生成 UniFFI Kotlin 绑定（`scripts/gen-rust-bindings.sh`）。
  - **显式 `DshClient::shutdown`**：`DshClient` 增加 closed 原子标记；shutdown 幂等，关闭时拒绝后续 rpc/open_stream/download，取走 mux、把活跃流转成 `gateway/transport: client shut down` 错误并清空 streams、向 WebSocket 发送 Close；`NativeClientActivity.onDestroy/ensureClient(forceReconnect)` 与 `HarnessEventsClient` 先 `shutdown()` 再 `close()`。
  - **验证**：`cargo test -p dsh-core --locked` 46 passed / 3 ignored（新增 401/403 typed、RPC Remote typed+legacy Display、shutdown 流错误/后续调用拒绝/幂等、连接 403、下载 cap/临时文件、并发 RPC、dead mux 等）；新增 `DshErrorMappingTest` 3 项（typed Unauthorized/Forbidden 需换票、其它 typed 错误不误触发、包装异常/旧字符串 fallback）；Android 全量 139 项单测、verify、assemble、comments check 通过；CI 见 PR。
  - **未做（后续轮次）**：`DshStream::next` 仍用 `None` 同时表示 timeout/closed（新增 `next_event`/Timeout/Closed 需改全部 Kotlin 调用点）；SshError 仍为 flat 字符串；mux ping/pong 与有界背压、`TunnelPolicy` 所有权迁移、typed API 收口未做。限制：结构化错误生成的 Kotlin `message` 会带字段前缀（`detail=...`），既有子串判断仍可命中；Rust 三个 live/sshd smoke 仍 ignored。
- **Rust 核心 P0 加固·第一批（2026-12-20，fix/rust-core-p0）**：用户「设定目标并执行」后按团队审查结论开始加固 `dsh-core`（团队分工：lead 负责 `dsh.rs`，`rust-ssh-token` 负责 `ssh.rs`/`token.rs`/`TokenFetcher.kt`）。
  - **SSH 锁外网络 I/O**：`Inner.runtime` 改为 `Option<Arc<Runtime>>`；`exec` 在锁内只克隆 runtime/handle 后释放锁再 `block_on`（`exec_command` 对整段 exec 施加超时，超时返回明确错误）；`is_alive` 只短锁克隆 handle，锁外查 `is_closed`；`start_forward` 新增 `forward_lock` 串行化并发启动，端口绑定/探测在锁外，绑定后短锁复查会话未关闭再 spawn/登记；`shutdown` 锁内取出 handle/runtime/forward_task，锁外 abort/带 1s 上限 disconnect/runtime 最后一个引用关闭，避免死锁与泄漏。
  - **DshClient**：新增 `connection()` 快照（base/cookie/client/runtime）后完全释放 `inner` 锁再执行网络；`rpc`/`rpc_envelope` 共用 `call_rpc_result`；并发 RPC 不再被客户端锁串行（mock server 测试验证第二请求能在第一请求响应前到达）；`connect_mux` 加 15s 总超时；`MuxHandle.alive` 由 reader/writer 在关闭/错误时置 false，`open_stream` 发现死 mux 后重新连接（不把握手放在客户端锁内），发送 open 失败也标死并清理流；`DshStream::next` 收到 `End`/`Error` 后标 closed，`send_item` 拒绝再写。
  - **下载**：`download_file` 不再持锁、不再把响应体整块读入内存；改用 `reqwest` 流式 `bytes_stream` + `max_bytes` 边读边计数、超限立刻中止；临时文件改为目标旁唯一 `.part.<uuid>`，失败/flush/rename 失败清理，不与其他下载互相覆盖；`Cargo.toml` 给 reqwest 加 `stream` feature（`Cargo.lock` 增加 `tokio-util`/`wasm-streams`）。
  - **token 抓取**：`token.rs` 加总预算 15s（每步超时取单步上限与剩余预算的 min），collect 失败/超时返回带上下文 `Err` 不再吞成空候选，验证到首个 200/303 即停，全部未验证时 `token=None`（不返回首候选）；`TokenFetchOutcome`/UniFFI 签名不变，`TokenFetcher.kt` 对 null 与 `!verified` 双重拒绝写入；抽 `fetch_launch_token_with` 注入 fake executor/时钟补总预算、失败保持、非法状态等单测。
  - **验证**：`cargo test -p dsh-core --locked` 43 passed / 3 ignored（新增 download 上限与临时文件、唯一 temp、dead-mux 重连、并发 RPC、rpc_envelope 错误、token 14 项、ssh 关闭快失败等；3 个 live/sshd smoke 仍 ignored）；Android `compileDebugKotlin`、comments、diff check 通过；本批尚未实机验证 SSH 超时/并发真实路径。
  - **仍待本目标后续（第二批已完成结构化错误与 `DshClient::shutdown`，见上方条目）**：`DshStream::next` 区分 Timeout/Closed；mux 心跳/背压；P1 所有权与 typed API 收口。限制：`SshSession::exec` 超时语义由 Ok(部分输出) 变为 Err（仓内仅 TunnelManager/ token 使用，行为更安全）；token 15s 预算可能使慢 curl 后回退 `token=None`；未实机压测并发 shutdown/exec/真实超时。
- **团队复审后续：流式帧重同步与用户上翻优先（2026-12-20，fix/audit-followups）**：用户问「怎么不用团队智能体」后，用 Agent Teams 派 `audit-stream`/`audit-preview` 两个只读复审发现下列问题并修复（预览文档/死代码清理见下一条预览条目）。
  - **流式 rebaseline**：`ChatAccumulator.applyAssistantFrame` 现校验 Host `revision` 连续（`streamExpectedRevision = baseline.revision + 1`）；chunk index 缺口、end index 不匹配、活跃流中出现另一 attempt 的 start 时返回 rebaseline 信号；`NativeMobileChat` 记录诊断日志、置「流式帧不连续，正在重新同步…」并 `streamRetry++` 重开 follow 取 snapshot `assistantStream` baseline（不再静默丢弃整段流）；end 后/durable 后的迟到帧按 Web 语义忽略。
  - **block-end/稳定工具 key**：`block-end` 按 Host BlockAssembler 语义作为权威完整 block 处理（text/reasoning 无 delta 也创建或覆盖；tool-call 补全 id/name/args）；流式工具行 key 固定用 content block index，`toolCallId` 晚到不再换 key 导致整行重建。
  - **用户拖动优先**：新增 `DragInteraction` 监听 `userDragging`；`snapshotFlow` 的贴底意图更新在用户拖动中即使恰逢 `programmaticScroll` 窗口也生效，collector 遇拖动立即停止补底；重连 snapshot 的 sticky 改为 `firstSnapshot || wasNearBottom || streamStickToBottom`（不再在跟随中误关）；发送/贴底事件/回到底部仍恢复跟随。
  - **测试**：`NativeChatStreamTest` 扩到 9 项（新增真实 Host 顺序 durable 先于 end、revision 跳号、重复/新 attempt start、end index 不匹配、block-end-only 与权威覆盖、toolCallId 晚到 key 稳定、rebaseline 后继续流）；全量 Android 单测 136 项、verify、assemble、comments check 通过；AVD dsh-test 同包实测发送 `List seven facts about coffee...` 流式正常完成，诊断日志无「帧序不连续」重连触发；未实机手动点验运行中上翻交互；文件预览用同包尝试复验时因键盘遮挡未重新打开成功（以 PR #65 实机结果 + 本包全量测试/编译为准）。
  - **仍未处理（复审记录）**：重连 snapshot 仍会 `olderRows = emptyList()` 丢弃已加载更早历史；流式思考在 durable 后 `ChatReasoningRow` 按行 key 记忆导致展开状态折叠；abandon 的思考不进入翻译流程；快速 fling 上翻的极端时序未实机；流式 UI 滚动/节流无 Compose 交互测试。
- **文件预览去标题与底栏按钮（2026-12-20，fix/file-preview-chrome）**：用户要求「文件查看都不要下面的按钮和标题显示」。
  - `NativeFilesScreens.kt`：`NativeFilePreviewContent`（右侧文件面板预览与交付物全屏预览共用）移除 `PreviewHeader` 的文件名/副标题文字（仅保留顶部返回、重新读取图标）；移除所有非图片预览的 `PreviewActionBar`（保存/分享/打开方式）及操作反馈行；同步删除 `onSave`/`onShare`/`onOpen`/`busy`/`feedback` 状态、`PreviewActionBar`/`PreviewActionItem`/`previewSubtitle` 与未使用的 `FileActionIcons.open`。图片/文本/代码/Markdown/二进制/加载/失败预览均无底栏按钮与标题文字；二进制占位页同时去掉居中的文件名与「类型 · 大小」标题（仅保留扩展名徽标图标 + 原因提示）。并清理仅用于副标题/大小展示的死代码：删除 `formatBytes`、`PreviewState` 的 `bytes` 字段、`FileStatInfo`/`statWorkspaceFile` 与预览中的 `workspaceFiles/stat` 调用（`downloadToCache` 直接返回 `File`）；`NativeFileStore.openWith` 保留并注明当前无预览入口、供未来入口使用（AndroidManifest/file_paths 的 ACTION_VIEW 声明不动）。
  - 二进制提示与图片解码失败文案去掉「可保存/分享/使用其它应用打开」承诺；文本「加载更多」、返回、重载、失败重试保持不变；交付物卡片（聊天内）仍保留保存/分享按钮。
  - 验证：全量 Android 单测 136 项（含团队复审后续修复）、verify、assemble、comments check、CI 三项通过；模拟器（AVD dsh-test x86_64，深色）打开文件面板 `aftercache.py` 文本预览：顶部仅返回/重载图标、无文件名/副标题，底部无保存/分享/打开方式按钮，代码等宽显示、返回可回到列表；打开 `12d_AP-L1-SL- Directory structure & UNIX commands.pdf` 二进制预览：无标题/类型·大小文字、无底栏按钮，仅 PDF 徽标 + 「PDF 暂不支持应用内预览。」；无崩溃。（图片预览共用同一标题/底栏逻辑；交付物全屏预览同一 composable。复审清理 `formatBytes`/`bytes`/`workspaceFiles/stat` 后仅跑全量测试与编译，未重新实机打开预览。）
  - 限制：二进制不可预览页仅保留扩展名徽标图标 + 原因提示（不显示文件名/类型·大小）；预览页与交付物全屏预览不再提供保存/分享/打开方式；保存/分享仅在聊天内交付物卡片可用——工具路径链接或文件面板打开的预览不再有这些操作，只有该文件同时以交付物卡片出现在聊天中时才可保存/分享；文本加载更多/返回/重载/失败重试保留。
- **流式闪烁修复（2026-12-20，fix/stream-flicker）**：用户反馈「流式响应疯狂闪烁」。根因：① 每个 `assistant-stream` chunk 都 `forceScrollTick++`，触发自动跟随 effect 在每个 token 都执行 `scrollToItem(尾 spacer)` + `scrollBy(200_000)`，整页反复跳尾/补底；② 每 chunk `publishChat` 全页重组；③ 临时行 key 用过滤后的 list index，块显隐会换 key 导致整行重建；④ 新内容增高到补底之间 `ChatToBottomButton` 反复闪现。
  - **发布合并**：chunk 只更新 `ChatAccumulator`，经 `MutableStateFlow` 信号由 collector 每 ~32ms `publishChat` 一次（~30fps），不再逐 token 重组；`start`/`end` 仍立即发布。
  - **跟随**：流式贴底改 `scrollBy` 轻量补底，不再走 `forceScrollTick` 的 `scrollToItem(尾 spacer)`；引入 sticky `streamStickToBottom`（发送/贴底事件/回到底部置 true；用户拖动/惯性上翻时由 `snapshotFlow { chatAtBottom() to isScrollInProgress }` 更新，程序化滚动用 `programmaticScroll` 标记避免误判；自动跟随/`jumpToBottomNow` 同样包标记）。
  - **稳定 key/按钮**：`ChatStreamingBlock.index` 记录 Host content block index，`streamingChatRows` key 用 `stream:<attempt>:<type>:<block index>`；`streamStickToBottom && streaming != null` 期间禁用「回到底部」按钮，用户上翻即恢复。
  - **验证**：`NativeChatStreamTest` 增加 block index/key 断言；全量 Android 单测 132 项、verify、assemble、comments check 通过；AVD 录屏复验：仅合并发布但仍用 `chatAtBottom` 判定时，帧 7.5s 仍捕获到「回到底部」按钮覆盖流式文字（已据此改 sticky）；最终包 `flicker8` 帧 6.5s/6.8s（运行计时 5s）回答 Markdown 在底部逐段增长、无回到底部按钮；亮度分析无近空帧/无黑屏闪烁；完成后无重复；无崩溃。
  - **限制/未实机**：用户运行中上翻时按钮恢复与再次滑到底部恢复跟随仅代码路径验证，未实机点验；~32ms 合并在高频 token 下最多滞后 1–2 行；`programmaticScroll` 为普通布尔数组（两协程均在 Main 线程协作）；无 Compose 交互自动化测试。
- **原生流式响应补齐（2026-12-20，fix/native-assistant-stream）**：用户反馈「好像没有流式响应」。根因：native `session/follow` 请求未 opt-in `assistantStream: true`，且 `NativeMobileChat` 忽略 `assistant-stream` 帧、`NativeChatModel` 不解析 baseline/帧，只等 durable `assistant/message` 整段落库后显示。
  - Rust `session_follow_args` 加 `assistantStream: true`（`rust/dsh-core/src/dsh.rs`，单测断言）；Android UniFFI 绑定签名不变，仅重建 `.so`。
  - `NativeChatModel`：`ChatStreamingBlock/ChatStreamingState` 按 content block index 累积 reasoning/text/tool-call 参数；`applyAssistantBaseline` 展开 compact `text-chunks/reasoning-chunks/tool-call-chunks/chunk` 并恢复 `nextIndex`；`applyAssistantFrame` 处理 start/chunk/end（密集 index 校验、committed assistant/message 先保留 settled 临时行）；durable assistant/message、assistant/attempt、step/end、turn/end 清理临时行；`streamingChatRows` 映射为现有 Reasoning/Tool/Assistant 行。
  - `NativeMobileChat`：follow snapshot 应用 baseline；实时 `assistant-stream` 帧逐批 publish + 贴底跟随；运行行上方渲染流式行（思考 `running=true` shimmer 原文、工具参数、assistant Markdown）；`chatTailIndex`/空态同步；重连重新应用 baseline。
  - `ChatReasoningRow` 增加 `running`：流式思考不发起翻译/隐藏翻译工具栏，显示原文；durable 后走原翻译流程。
  - 验证：`NativeChatStreamTest` 5 项（baseline 压缩展开/续流、live start/chunk/end 与 durable 去重、abandoned/assistant-attempt 清理、assistant/attempt/turn-end 清理、baseline 替换/空块过滤）；`cargo test -p dsh-core` 23 项过；全量 Android 单测 132 项、verify、assemble、comments check 通过；AVD scratch 会话 `Write essay on tea history` 实测运行中 5s/9s/12s 思考行出现、随后 assistant 英文 Markdown 逐段增长（39s 时显示到半句、运行计时仍 39s），完成后整段仅出现一次无重复（UI dump 首段文本计数 0 重复）。未实机验证断线重连半截 baseline、工具调用流式逐参数、流式思考展开、流式翻译（明示不译）。
  - 限制：流式行无操作行/复制，durable 后才出现；流式工具仅名称/参数；流式 Markdown 每 chunk 重算可能增加长回答耗电；翻译只对 durable 思考；无 Compose 交互自动化测试；已知丢帧会清空临时行并依赖重连 snapshot baseline 恢复（窗口极短）。scratch 会话仍保留。
- **发送对话对齐 Web（2026-12-20，fix/chat-send-parity）**：用户反馈「好像发送对话和 web 端不一样」，并要求检查日志。对照 web composer：native 之前把 `ui-conversation.busyEnter` 设置只做了设置页读写却不生效，运行中永远发 `queue`；且未解析 inbox projection / `agent/inbox/spliced`，没有排队条、编辑/删除/插话、pending 插话气泡与本地回显，发送/队列操作也不写日志。
  - **发送模式**：`NativeClientActivity.loadBusyEnterMode()` 读 `settings/describe` 的 `ui-conversation.busyEnter`（bootstrap 与聊天页打开/重连时读取）；`resolvePromptMode(running, busyEnter)` 对齐 web `resolveSubmitMode(enter)`：仅运行中且偏好 steer 时发 `steer`，否则 `queue`；`sendPrompt(..., mode)` / `sendPromptContent(..., mode)` 透传。发送按钮可访问文案随模式变「排队发送/插话发送」。
  - **inbox/队列 UI**：`NativeChatModel` 解析 snapshot `projections.values.inbox`、`replaceInbox`、实时 `agent/inbox/spliced`（splice 语义同 Host fold）；`ChatState.queuedInputs`（next-turn）与 `pendingSteering`（next-step 且 source.kind=user）。新增 `ChatQueueDock`（web QueueDock）：单条直接显示、多条折叠「N 条排队消息」；纯文本可编辑（含非文本禁用编辑）、删除、插话发送（仅 running 可用）→ `session/updateQueue`（`{request:{sessionId,itemId,action}}`，edit/remove/steer；steer 的 `session/steer-unavailable`/`session/queue-item-not-found` 按 web 静默收敛，其它失败 toast）。next-step 用户消息以 pending 用户气泡显示在运行行之前，durable `user/message` 到达后按 message id 过滤重复。发送/队列操作后 `loadSessionInbox`（`session/projections`）对账兜底。
  - **诊断/日志**：发送与队列操作写 `sendNow` / `queueUpdate` / 失败日志（仅模式、长度、附件布尔、item 短 id，不含正文）。日志检查另发现：① 04:30:58 三个并发 401 触发三次 token 抓取（NativeClient 每个 401 都重建客户端）+ 后续 401 重试；已加 `clientEpoch` single-flight：并发 401 只第一个请求换票/重建，其余复用新客户端重试（未实机强复现）。② 日志显示手机后台/锁屏后隧道 `reconnecting` 与 `DshEvents` 反复 token exchange failed + 退避（04:29/04:30/04:47），属连接中断期间事件流重试噪音/网络保活问题，本轮未改；恢复前台/隧道重连后事件流可重新就绪。③ 旧主机去重日志确认生效（`3 条 → 2 条，当前=55ae8ebf`）。④ 无崩溃/异常栈；此前 native 不记录发送，无法从旧日志还原具体操作，本次已补。
  - **验证**：新增 `NativeChatQueueTest` 6 项（inbox 解析/附件/可编辑性、snapshot 种子、实时 splice 增改删/steer、durable 去重、replaceInbox、busyEnter 归一化与模式解析）；全量单测 127 项、verify、assemble、comments check 通过。模拟器（AVD x86_64 Android 15 深色，新建 scratch 会话 `Run bash sleep commands` 跑 sleep 120/90）：运行中发送 → 发送按钮可访问名「排队发送」、队列条出现；编辑排队文本 → `session/updateQueue` 成功刷新为「third queued edited」（首次因 args 缺 `request` 包装失败，日志明确报 `gateway/arguments-invalid`，修正后成功）；点插话发送 → 队列条消失、pending 气泡「third queued edited」出现在运行行上方；排队消息在下一轮被消费并回复（first/second queued）；无崩溃。
  - **未验证/限制**：busyEnter=steer 的完整发送路径仅纯逻辑验证未实机切偏好（队列条手动 steer 已实机验证）；无本地乐观「发送中」队列行/pending 样式；编辑仅纯文本；`busyEnter` 在会话重开/重连/设置关闭刷新时才更新；401 single-flight 未实机并发复现；后台隧道掉线/token exchange 重试噪音未处理；scratch 会话保留在默认工作区（标题 `Run bash sleep commands`）。
- **按用户要求移除轨迹视图 + 不做状态栏退避（2026-12-19）**：
  - 会话页：移除「轨迹」视图、整条视图 tabs（仅剩对话，不再保留空 tab 栏）与视图 `…` 菜单；同时移除 `ChatTrajectoryKind`/`ChatTrajectoryItem`、模型里的轨迹累积与 `ChatState.trajectory`，`NativeChatModelTest` 去掉轨迹断言（仍 7 项）；聊天页结构简化为「顶栏 → 对话列表 → 错误条/接管卡或 composer → 统计条」。
  - 全屏：`NativeClientActivity` 增加与连接屏 `MainActivity` 相同的 `applyImmersive()`（隐藏状态栏/导航栏，`onWindowFocusChanged` 自动恢复，保留老系统 `systemUiVisibility` 兜底）；根壳改为 `windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))`，去掉顶部状态栏退避空白，仍保留底部与键盘 IME 避让。
  - 模拟器复验（x86_64 Android 15）：冷启动 Hero 顶栏贴近屏幕上沿（无状态栏带/空白、无系统栏图标），抽屉也从 y=0 开始；打开运行中会话后顶部直接是标题栏+对话（无 tabs/轨迹）；底部运行中行/停止键/统计条/composer 正常；点输入框弹出键盘后运行中行、停止键、统计条仍在键盘上方；收起键盘无崩溃。坐标变化：顶栏按钮 y≈65（原 ~160），抽屉内会话首行约 y≈1070。
  - 说明：轨迹相关历史验证条目保留为 2026-12-18/19 之前版本记录，现已不再适用；手机安装验证待合并后重装。
- **动画/键盘卡顿与 web 动画对齐（2026-12-19 追加）**：
  - 卡顿根因：键盘弹出动画期间 `WindowInsets.ime` 逐帧变化在会话页顶层被读取，导致整页（含 LazyColumn）每帧重组；且 `forceScrollTick` 每帧自增会反复取消/重启滚底 effect；运行中计时 `nowMs` 也放在会话页顶层，每秒整页重组。
  - 修复：新增独立 `ChatImeScrollBridge`（只重组观察者；打开时快速贴底 + 高度稳定 140ms 后校正一次）；`ChatRunningRow` 计时与 shimmer 状态只在该行内；展开/折叠用 `animateContentSize(160ms)`；运行中文字/运行中工具行用 `TextShimmer` 风格扫光 + web 同款鲸尾轮廓呼吸动画；tab 颜色/下划线 140ms 过渡；右侧面板/后台任务面板改为从右侧滑入/滑出；菜单/弹层/确认框/文件预览/自动化弹窗加 160ms 淡入（`graphicsLayer` 绘制阶段刷新，不触发重组）。
  - 模拟器复验（x86_64 Android 15）：键盘弹出 2s 期间 gfxinfo `Total frames rendered 132 / Janky frames 1 (0.76%) / Missed Vsync 0 / Slow UI thread 0`，95th 26ms；运行中行鲸尾 shader 图标与 shimmer 正常显示，前后帧在运行行区域像素差异 6318（动画在动）；键盘打开时底部运行中行/停止键可见、收起后仍在底部；右侧面板滑入/返回关闭、后台任务面板滑入/关闭、会话菜单淡入/关闭、轨迹 tab 切换均正常无崩溃。
  - 仍缺：根壳/其他页面弹层退场动画（会话页菜单/确认/附件弹层已于视觉轮补齐）、设置/自动化全屏页与右栏内 tab 切换无转场（web 全屏路由本身也基本即时）、自动跟随仍为即时滚底（回到底部按钮已补，平滑跟随曲线未改）；轨迹视图已按用户要求于 2026-12-19 移除。
- **键盘弹出遮挡最底部会话（2026-12-19 修复 + 模拟器复验）**：根因：键盘弹出使聊天页高度收缩，但列表未重新落到底部，尾部消息/运行中行被挤到 composer/键盘下方。修复：用 `WindowInsets.ime.getBottom` 监听键盘可见与高度变化（含弹出动画/候选栏），以及带键盘切回「对话」tab 时递增 `forceScrollTick`，统一触发滚底（等布局+`canScrollForward`/`scrollBy` 校正）；键盘高度不变时新事件仍按 `chatAtBottom()` 判断是否跟随，不影响上翻阅读。模拟器复验：运行中 Mobile 会话点输入框弹出键盘后，`深度求索中，用时 3分14秒 …` 行与停止键均在键盘上方可见；已完成 Victory 会话弹键盘后最终回答末尾+操作行（`用量 144K tok 09:00`）完整可见；收起键盘后仍停在底部，无崩溃。
- **打开会话默认到底部（2026-12-19 修复 + 模拟器复验）**：用户反馈打开会话不总是底部。根因：① 切换会话时 `rememberLazyListState` 复用旧滚动位置；② `scrollToItem(tail)` 对超长 Markdown 行先按预估行高布局，`canScrollForward` 短暂为 false，之后真实行高重排时才暴露出更多内容，导致停在长回答中段（Victory 会话 39699 长回答即复现）。修复：`key(session.sessionId)` 重建整页/滚动状态；首次 snapshot 无条件触发滚底；`chatAtBottom()` 以尾部 spacer 可见为准（长行内部滚动不会误判贴底）；事件追加前记录是否贴底用于跟随；滚底后再等最多 20 帧 + `canScrollForward`/`scrollBy` 二次校正到真正末尾。模拟器复验（x86_64 Android 15）：Mobile（运行中）打开/切回均在底部且运行中计时/停止键可见；Victory 超长回答打开后停在最终操作行（`用量 144K tok 09:00`）；上翻阅读后新事件到达步数/统计增长但阅读位置不动；再次切换会话后新事件继续贴底跟随。注：在已打开的会话上再次点抽屉里同一行不会重置滚动（仍是原阅读位置）；切到别的会话再切回会到底部。
- 测试：审批/提问卡有 Roborazzi golden 与交互单测并已重录浅色基线；其它新页面尚无 Robolectric 回归；真机（尤其终端 IME/旋转/重连）待全面回归。
- 模拟器验证约束：未发送新 prompt、未改归档/重命名/设置写回等真实数据（保护用户会话与配置）；归档确认/撤销、设置写入、终端重连等写路径需在隔离环境或真机补测。


---

## WebView 降级壳移除（2026-12-18）与历史说明

> ⛔ **WebView 降级壳已整体移除，App 只保留原生 Compose UI。** 目标与分期见
> [`native-mobile-web-parity-plan.md`](native-mobile-web-parity-plan.md)；连接生命周期/令牌/回前台
> nudge 的收口见 [`connection-lifecycle-audit.md`](connection-lifecycle-audit.md)「第六步已落地」。

**删除清单（本轮）**

- `MainActivity` 的 WebView 字段/创建/设置、`WebViewClient`/`WebChromeClient`/`DownloadListener`、
  cookie/431 清空、`connectWeb`、401 令牌页 `showTokenPromptPage`/`reFetchTokenAndReload`、
  错误覆盖页 `showOverlay`/`showErrorPage`、页面加载重试 `scheduleLoadRetry`、网页断线横幅、
  外链、文件选择/拍照 capture/麦克风权限/下载/BasicAuth、网页 BACK 阶梯、`EXTRA_OPEN_WEB`
  `onNewIntent`、`onPause` 的 `pauseTimers`；`WebZoom.kt`、`TunnelOrigin.kt` 及
  `HostChipPosTest`/`TunnelOriginTest`。
- `DshApp` 的保活 WebView/ContextWrapper（`obtainWebView`/`releaseWebViewContext`/`retainedWebView`）
  与 `pageBusy`；`HostSwitcher` 的网页胶囊、拖拽位置记忆 `HostChipPos`、`onWebScreen`/`onPageLoaded`
  （方案 A：保留底部弹层/健康记录/延迟探针/失败「换一台」/进度层）。
- Manifest 的 `RECORD_AUDIO`/`MODIFY_AUDIO_SETTINGS` 与语音注释；连接屏「原生（实验）」入口、
  「连接后直接使用原生界面（实验）」开关、`preferNativeShell()`/`PREF_OPEN_NATIVE` 分支。
- **保留**：FileProvider + `res/xml/file_paths.xml`（改给原生文件分享用；`cache/capture` 兼容项由
  文件任务清理）、`INTERNET`/`ACCESS_NETWORK_STATE`/`POST_NOTIFICATIONS`/`networkSecurityConfig`、
  连接屏全部原生视图、`DshApp` 隧道/自动重试/事件流/通知/观察者、`lucide_ic_globe`（旧原生页死代码
  仍引用，待 root 清理）、`PREF_OPEN_NATIVE`/`EXTRA_OPEN_WEB` 常量（旧 `NativeClientActivity` 死代码
  仍引用，待 root 清理）。

**行为变化 / 回归修复**

1. **冷启动自动连接不再依赖 WebView**：新增持久标记 `DshApp.PREF_AUTO_CONNECT` 与纯逻辑
   `StartupDecision`（`ConnectDecisions.kt`，`StartupDecisionTest`）。连接成功（手动/冷启动/自动重试
   统一走 `finishConnectedUi`）置 true；显式「断开连接」/取消连接/删除主机清 false。冷启动：
   `liveTunnel()!=null` → 直接打开原生；否则 auto-connect 或旧 `prefs["url"]` 非空且 SSH 配置可用 →
   `autoConnectSsh()`；否则停留连接屏。旧 `url` 键在迁移/显式清理时删除，避免断开后自动连接「复活」。
2. **连接成功固定原生**：移除「网页」实验分支；主按钮/引导文案改为「连上并打开原生界面 / 打开原生界面 /
   ③ 打开原生界面」；`ConnectDecisions` 的 `OPEN_WEB`→`OPEN_NATIVE`，删除 `pageAlive` 与
   `TUNNEL_LOST_HINT`。
3. **令牌失败 UX**：网页 401 令牌页/错误页删除；`connectViaSsh`/`finishConnectedUi` 在 token 为空时
   仍打开原生界面，由原生页在 401/重连时经 `DshApp.refreshLaunchToken` 自动换票（原生侧改动）。
4. **诊断页**：`showDiagPage()` 改挂 `root`（不再 `webView.parent`）；删 WebView/`prefs[url]` 行、
   删 WebView 远程调试开关（`PREF_WEBVIEW_DEBUG`）；新增「自动连接」状态行；复制/关闭保留。
5. **回前台 nudge**：`MainActivity.onResume` 保留 `nudgeTunnelOnForeground()`（Rust `nudgeNow` +
   `syncEventsClient()`）；原生页的回前台 nudge 由原生页接入。
6. **HostSwitcher 方案 A**：网页胶囊与 `HostChipPos` 删除；底部弹层仍可从失败「换一台」与进度层
   「换一台」打开；进度层第 ③ 步改为「打开原生界面」，由 `onNativeOpened()` 收尾。
7. **已知未清残留（root 收尾）**：旧 `NativeClientActivity` 内「网页」按钮/`onWeb` 死代码及
   `DshApp.EXTRA_OPEN_WEB`/`PREF_OPEN_NATIVE` 常量引用、`lucide_ic_globe`、`HarnessEventsClient` KDoc
   里的 `pageBusy` 链接、`DiagLog`/`SshTunnel` 注释中的 WebView 措辞、`res/xml/file_paths.xml` 的
   `capture` 兼容项。

**历史记录索引**：下面 §一「App 重新打开时的判定逻辑（现状）」、§二「断开连接后重开白屏」、
§三 及更早的真机记录描述的是 WebView 壳时代；其中启动判定与页面/同 origin/断线横幅等行为已按上面
第 1–7 条改写，保留作历史取证与根因记录。

---

## 真机验证记录（2026-09-12，SM-G7810 / Android 13）

设备 `192.168.0.186`，release 包 0.1.4，**经 SSH 隧道**（服务端视角为回环）。
逐项截图取证，**无 FATAL、无 ANR**。

### Web 模式

| 环节 | 结果 |
|---|---|
| 连接屏 → 隧道 | `tunnel state: connecting → connected` |
| token 自动获取 | `autoFetchToken: cmd#0 rc=len=43 → SUCCESS` |
| 页面加载 | `onPageFinished: 正式页面加载完成 → ack=true` |
| 数据面 | 工作区、会话列表、Agent 模式列表均从服务端载入 |
| **配置平面** | **设置页可用**（权限/语言/外观/字号/对话显示） |
| **凭据平面** | **模型页可用**（提供方列表、编辑/删除、添加提供方） |
| 移动端适配 | 抽屉式侧栏（非常驻）、底部弹出选择器、无横向溢出 |

中间两项是关键：它们属于 `PRIVILEGED_METHODS`，**LAN 直连必然 403**，只有经 SSH 端口
转发才通（`docs/archive/dsh-protocol.md` §2.5）—— 这是「为什么必须走 SSH 隧道」的实证。
移动端适配的 DOM 层另有独立取证（`docs/mobile-ui-verification.md`）。

### 终端模式

> ⛔ **2026-09-25：原生终端已整体移除。** 起因是 dsh 的 web 界面自带终端面板
> （右栏 → 新建终端，`dsh-client-ui-sidebar-terminal`，xterm + WebSocket，WebView 直接可用）。
> 随之删掉：`TuiActivity`、`DshTerminalExtraKeys`、vendored 的 `com.termux.*`、
> `terminal-view` 依赖、`terminal-conformance` 模块与 CI 的 conformance 任务、
> 连接屏的「看网页 / 开终端」切换。**下面这一节保留为历史记录。**


| 环节 | 结果 |
|---|---|
| SSH 连接 + 提示符 | `xsj@rasp:~$`，**彩色**（`TERM=xterm-256color` 生效） |
| 窗口尺寸 | `stty size` → **21 × 40**，与屏幕一致 |
| pty 契约 | `stty -a` 实测 **`iutf8` 已开、`-ixon -ixoff` 已关** |
| **Ctrl+S 不冻结输出** | 按下后输出**继续渲染**（行为验证，非仅看设置） |
| 键排派发 | `—` 输入字面 `-`；CTRL → `c` 得 `^C`；↑ 召回上条命令 |
| 修饰键自动复位 | CTRL 用过即失效（随后 `-` 是字面量而非 Ctrl+-） |
| KEYBOARD 跨行 | uiautomator 实测该键框 `[945,1224]–[1080,1374]`，**纵跨两行**（`rowSpan: 2` 生效） |
| 软键盘 | 进入终端自动弹出 |

**一处观感小瑕疵（非功能问题，未修）**：修饰键用过后，按钮的**高亮背景**偶尔不跟着复位
（曾见 ALT 持续高亮）。已实测确认**功能上没有锁住** —— 之后输入 `xyz` 得到的是字面 `xyz`，
不是修饰序列。属上游 Termux `ExtraKeysView` 的按钮背景未在自动复位后重新同步。

### 仍未覆盖

- **换端口后的页面跟随**：0.1.5 让端口不再漂移（重建前先回收旧 owner 再选端口），
  但「WebView 在 `onLocalBaseChanged` 之后真的重载并恢复视图状态」仍未上机确认
- 默认终端尺寸计算：实测 21×40 是**软键盘弹出后**的结果，键盘收起时未复测
- 应用内 JS 对话框（若有）、长按连发、复制/粘贴
- WebView context 释放在多窗口 / 字号变更下的行为
- **熄屏保活**：0.1.8 起由 `TunnelService`（前台服务）保活，但**真机上还没验过**
  「后台放几分钟后隧道是否仍活着、断线是否自愈」——见 §三

---

## 一、App 重新打开时的判定逻辑（现状）

> ⛔ **已过时（2026-12-18）**：WebView 壳移除后，启动判定改为 `StartupDecision` +
> `DshApp.PREF_AUTO_CONNECT`（见顶部「WebView 降级壳移除」第 1 条），不再读保活 WebView 的
> `currentUrl`/`baseMatch`。本节保留为历史记录。

`MainActivity.onCreate`（实测 `178-337` 行，三分支判定块 `312-336`）三分支，状态源只有两个 SharedPreferences 键：

```
savedUrl   = prefs["url"]           ← 最后一次 connectWeb 写下的 http://127.0.0.1:<port>
currentUrl = retainedWebView?.url   ← 进程内保活 WebView 的当前地址
baseMatch  = currentUrl 以 savedUrl 开头
```

| 条件 | 行为 |
|---|---|
| `currentUrl` 已是 http 页且匹配 `savedUrl` | 连接屏 `GONE`，直接回网页：不重连、不重载、不换 token |
| 有 `savedUrl`、不匹配、且 `ssh_json` 完整 | `autoConnectSsh()`：重建隧道 + 重新捞 token + 带 `?token=` 加载 |
| 其余（无 `url` / 无 ssh 配置） | 停在连接屏 |

- **进程活着**（退后台未被杀）：复用 `DshApp.retainedWebView` 与 `DshApp.sshTunnel`，零成本。
- **进程被杀**（1.11.0 起无前台服务，这是常态）：完整冷启动重连（1-3s 拨号 + 页面重载）。
  端口优先 3080、被占时退到 13080（`SshTunnel.PORT_CANDIDATES`）；只要这次拿到的端口与
  上次相同，origin 就不变，localStorage/IndexedDB 状态不丢。
- **BACK 语义**：网页有历史先退历史；无历史回连接屏 Step 2 且**隧道保持**；连接屏再 BACK
  = `moveTaskToBack`，隧道**仍然保持**。隧道只由「断开连接」或进程结束关闭。

---

## 二、待修：`断开连接` 后重开可能白屏死路

> **状态：已修（0.1.5）。** `MainActivity.onCreate` 现在判的是
> `} else if (currentUrl?.startsWith("http") == true) {`，并在原处留了注释说明
> `about:blank` 为什么不能再命中这一支。下面保留原始分析作为记录。

**症状**：`断开连接` 后若 Activity 被系统销毁而**进程仍存活**（"不保留活动"、后台回收
Activity 而保留进程等），重新打开 App 是一个空白 WebView，既没有连接屏入口，按 BACK 也
只会 `moveTaskToBack`。

**根因**：`断开连接` 删掉 `prefs["url"]` 并把 WebView 载向 `about:blank`。重开时

- `savedUrl == null` → 第二个分支（自动重连）跳过；
- `currentUrl == "about:blank"` **非空** → `else if (!currentUrl.isNullOrBlank())` 命中 →
  `connectView.visibility = GONE`。

**修法**（一行，落在 `MainActivity.kt:331`）：

```kotlin
// MainActivity.onCreate
} else if (!currentUrl.isNullOrBlank()) {          // ← 对 about:blank 也成立
} else if (currentUrl?.startsWith("http") == true) { // ← 收紧为正式页面
```

**影响面**：窄，但一旦命中就是死路（无 UI 出口），修复零风险。等 1.11.0 上机验证后一起改。
（0.1.5 已按此修法落地。）

---

## 三、后台掉线 / 熄屏冻结 / 同端口重建时不自动重载

### 现象

`SshTunnel` 的看门狗线程（`ssh-tunnel-watchdog`）重建 dbclient 时，若候选端口 3080 仍空闲
就会重新绑回 3080 → `localBaseUrl` 未变 → **不触发** `onLocalBaseChanged` → `MainActivity`
不重载页面。回前台看到的是掉线前的旧页面（origin 未变，localStorage 不受影响）。

- 页面自身若重连（前端 SSE/WS 重试）则无感；
- 否则需要用户手动刷新。

### 更根本的一层：熄屏后整个进程被冻结（2026-09-12 实测）

> ⚠️ **2026-10-07 更正**：下面这段结论**已过时** —— 现在**有**前台服务
> （`TunnelService`，`foregroundServiceType="specialUse"`，通知渠道 `dsh-tunnel`，
> 重要性 MIN），它正是为「熄屏/后台不被冻结」而加的。所以「进程被冻住」这条根因
> **不再成立**，但「同端口重建不触发重载」那一半仍待真机复验（见迭代计划 B9）。
> 原文保留为 0.1.x 时期的记录。

**这个 App 没有前台服务**（1.11.0 起刻意删掉了后台通知与其前台服务），所以熄屏后它就是一个
cached 进程，会被 Android 冻结：

```
mWakefulness=Dozing
/proc/<pid>/cgroup → 7:freezer:/frozen
```

关键的一条：**dbclient 是它的子进程，继承同一个 frozen cgroup，一起被冻在 `connect()` 里。**
解冻瞬间三个残留进程同时报 `Connect failed: Software caused connection abort` —— 那不是
网络问题（同一时刻 `nc` 能拿到 sshd 的 banner），是它们根本没跑起来过。

后果：冻结期间看门狗不运行 → 隧道必死；而当时的 `isAlive()` 只问"进程活着 + 端口能连"
（残留进程正好能满足它），于是**假 connected 会一直持续**（实测 1h33m 零日志），回到前台
看到的是一个永远加载不完的页面。

### 0.1.5 的处理

- `MainActivity.onResume` → `revalidateTunnel()`：用**真流量探针**（往隧道里发一个 HTTP
  请求）校验，不健康就 `ensureTunnel(force = true)` 重建。
  **0.1.9 起同 origin 重建不再重载页面**（见下面「整页重载的流量代价」）；origin 变了才重走
  token 交换 + 重载。
- `SshTunnel.isHealthy()` 同样换成真探针（原来只看端口能连）。
- **前台服务** ✅ **0.1.8 加回来了**（`TunnelService`，`specialUse` 类型）：进程不再进
  cached 队列，既不冻结、oom_adj 也低得多，后台断线因此能自愈。刻意**不申请**
  `POST_NOTIFICATIONS`，所以 Android 13+ 上不显示常驻通知（Android 12 及以下会显示一条
  最低重要性的静默通知）。隧道建立时启动、`closeTunnel()` 时停止。
  注：1.11.0 删掉的那个前台服务宿主是 `AgentMonitorService`（dropbox 里 36 条崩溃全是它），
  与隧道保活不是一回事。

### 「添加附件」点了没反应：WebView 的 onShowFileChooser 从来没实现（2026-09-14）

真机复现：点输入区的 `+`（或回形针）只把输入框聚焦、弹出软键盘，**不弹任何选择器**。

原因不是 dsh：它的两个入口都是 `fileInputRef.current.click()`，点的是页面里那个
`<input type=file multiple accept=…>`。而 Android WebView 只能通过
`WebChromeClient.onShowFileChooser` 把这类请求交给宿主 —— `MainActivity` 的
WebChromeClient 此前**只实现了 `onProgressChanged`**，默认实现返回 false，
于是既不报错也不弹选择器，用户看到的就是「按钮坏了」。

修法：实现 `onShowFileChooser`，把 dsh 写在 input 上的 `accept` 与多选原样透传给
`ACTION_OPEN_DOCUMENT`，选完在 `onActivityResult` 里用
`WebChromeClient.FileChooserParams.parseResult` 回填。两条纪律：**上一次没回话的回调要
先作废、取消也要回 null** —— 否则页面那个 input 会永远卡在等待选择，之后再也弹不出来。

App 自己的「导入私钥」是另一条路径（`pickSshKey()` + `ACTION_OPEN_DOCUMENT` + REQ_PICK_KEY），
两者用不同的 requestCode 分开。

### 手动「断开连接 → 重新连接」也不再重载（2026-09-14）

用户报的「断开重连之后还是会重新加载网页」：`disconnectCurrent()` 原本会
`loadUrl("about:blank")` 把页面丢掉，重连时 `connectViaSsh` 无条件 `connectWeb(base)`
→ 整页重载（实测日志：`disconnectCurrent: … 载入 about:blank` → `connectWeb: url=…` →
`onPageFinished: 正式页面加载完成`）。

改法（与上面 0.1.9「同 origin 重建不重载」同一条思路）：

1. `disconnectCurrent()` **不再清成 about:blank**，只 `stopLoading()` —— 页面留着，连接屏盖在上面；
2. `connectViaSsh()` 里如果隧道仍落在**同一个 origin** 且 WebView 上那页还在同 origin，
   就只切回网页、不重载；同时补齐 `lastUrl` / `prefs[url]` 两处簿记（401 恢复与冷启动自动重连要用）；
3. 顺手推一下页面的重连：`dsh-client-connection` 监听 `online/offline` 并据此调
   `controller.setNetworkAvailable()`；隧道掉线期间 `navigator.onLine` 一直是 true，
   所以只发 `online` 是空操作 —— 必须先 `offline` 再 `online` 造出状态跃迁。

端口漂了（origin 变了）仍然照旧重载：服务端 cookie 名含 authority，必然失效，得重走 token 交换。

### 整页重载的流量代价（0.1.9 实测）

用户反馈「每次都要重新加载网页浪费太多流量」，于是量了一次冷加载（临时 dsh 实例，不动在用的那个）：

| 资源 | 传输 | 缓存指令 |
|---|---|---|
| `/assets/index-*.js` | 214 KB | **无 `Cache-Control` / 无 `ETag` / 无 `Last-Modified`** |
| `/assets/vendor-*.js` | 210 KB | 同上 |
| `/assets/index-*.css` + `vendor-*.css` | 21 KB | 同上 |
| `/plugins/??…`（51 个模块合并包） | **4.33 MB** | ✅ `public, max-age=31536000, immutable` |
| **合计** | **≈4.68 MB** | |

两个事实：

1. 4.33 MB 那个包是**可缓存**的（`immutable`）→ 重载能命中 WebView 缓存；
2. 但 **~446 KB 的 JS/CSS 没有任何验证器** —— 文件名明明带内容哈希（`index-BKQ_L1z6.js`），
   本该永久缓存，却按 HTTP 语义**每次重载都要重新下载**。这是 dsh 静态资源那侧的缺口：
   `/plugins/` 设了头，`/assets/` 没设。

而 0.1.5 曾把它变得更糟：`rebuildTunnel` 里显式 `connectWeb(base)`，于是**每次隧道重建都
整页重载**（端口没变也一样），还顺带清 cookie、重走 token 交换；重载后 SPA 还要把会话历史
重新拉一遍 —— 对长会话那才是真正的大头。

0.1.9 改法：`rebuildTunnel` 比较重建前后的 origin，**相同就不重载**（cookie 仍有效、缓存仍
命中，页面自己的重试会把后续请求接到新隧道上），只在 origin 变化时重载。
代价：同 origin 重建后页面上那条已断的流不会自己恢复，需要手动刷新
（连接屏的「回到网页」就是一次重载）。

**仍未做**：那 446 KB 只能靠 dsh 侧补缓存头，或在 App 里自建 `/assets/*` 磁盘缓存
（`shouldInterceptRequest` 拦下自己发，绕过 WebView 缓存）。属于独立改动。

---

## 四、日志体系：关键路径 + 机内取证入口（0.1.6 补齐）

### 补日志之前的实况（1.11.1 之前）

全项目只有 **28 处** `Log.*`，`Log.d`/`Log.v` 各 0 处，分布在 4 个 TAG
（`DshHandheld` / `DshApp` / `SshTunnel` / `TuiActivity`）。按文件看问题很集中
（行数用 `wc -l`，取自 `17e3e03^`；当时包名还是 `com.dshmobile`）：

| 文件 | 行数 | 补前 Log |
|---|---|---|
| `SshTunnel.kt` | 303 | 10 |
| `TuiActivity.kt` | 409 | 9 |
| `DshApp.kt` | 157 | 5 |
| `MainActivity.kt` | 1375 | **4** |

规律：**有日志的 `SshTunnel` 是唯一被成功定位过的那一层**（双 dbclient 抢 3080 就是靠它
一条 warn 直接定性的）；而 431、白屏、回退后停 Step3 这些只能靠 CDP 手工挖的问题，
全都落在当时零日志的 `MainActivity` 里。

### 现状（0.1.4 实测）

| 文件 | 行数 | `Log.*` |
|---|---|---|
| `SshTunnel.kt` | 303 | 10 |
| `TuiActivity.kt` | 412 | 9 |
| `DshApp.kt` | 157 | 5 |
| `MainActivity.kt` | 1432 | 36 |
| `SecurePrefs.kt` | 157 | 6 |
| `DshTerminalExtraKeys.kt` | 29 | 0 |
| **合计** | **2490** | **66** |

`Log.d` / `Log.v` 仍各 0 处，TAG 仍是那 4 个（`SecurePrefs` 复用 `DshHandheld`）。
旧表写的「`MainActivity` 补后 **29**」在 git 里复现不出来：那次补日志的提交 `17e3e03`
里该文件已经是 **1436 行 / 36 处**——29 在写文档当天就已经过期。

### 1.11.1 补了什么（commit `2609b445`，远端）

**只加日志与注释，行为零变化**：`onCreate` 三分支判定、`onPageFinished` 的 ack 迁移、
`onReceivedError`/`onReceivedHttpError` 的原始 code/desc/reason、`connectWeb` 的
`needsToken`/`tokenLen`/是否清 cookie jar、`connectViaSsh`+`autoConnectSsh` 的配置与
`ensureTunnel` 结果、`handleUnauthorized` 的两段回退、五个生命周期回调与 `onBackPressed`
四个分支、`disconnectCurrent`/`showConnectScreen`/`refreshConnectState` 的按钮可见性。

**安全**：去掉 `autoFetchToken` 的 `token.take(8)` 令牌前缀泄漏；`TuiActivity` 的
`env` 改为只记键名（原 `it.take(8)` 恰好只截到 `DROPBEAR` 这个键名而侥幸没漏密码）。

### 仍未做（当时评估为可延后；已完成的单列标注）

- **应用内日志查看器** ✅ **已完成（0.1.6）**：`DiagLog`（内存环形缓冲 600 条 + 后台线程
  追加到 `filesDir/diag.log`，超 256 KB 时旋转一代）+ 连接屏头部的「诊断」入口。
  页面显示：**上次退出原因**（读系统落盘的 `ApplicationExitInfo`，所以「上次是被低内存杀的
  还是崩的」不用猜）+ 本次运行日志 + 磁盘日志尾部，可一键复制。
  为什么必须自己记而不能去读 logcat —— 见下一节。
- **分级与开关**：仍无 `Log.d/v`，想临时加详细日志 = 改代码 + CI + 安装（十几分钟），
  所以实际上没人会为一次排查去做。
- **`BuildConfig.DEBUG` 守卫**：release 里日志照留。对本项目**有意保留**——用户只装
  debug 包，release 日志反而是资产。
- **清理死代码** ✅ **已完成（0.1.2，commit `b8199cc`）**：`protocol/DshClient.kt`(505) +
  `Models.kt`(237) + `Rpc.kt`(108) 与 `okhttp3` 依赖一并删除，共 850 行。当前 `protocol/`
  下只剩 `SshTunnel.kt`，`grep -r okhttp android/` 零命中。

### 手机上到底「保存」了什么日志（0.1.6 实测）

这是最容易误判的一件事，所以单列。三类完全不同的东西：

| 类型 | 存在哪 | 重启后 | 应用自己能读吗 |
|---|---|---|---|
| **logcat**（`Log.*` 的输出） | 内存环形缓冲（本机实测 `main` 只有 **5 MiB**） | ❌ 丢 | ❌ **读不到** —— `READ_LOGS` 是 `signature\|privileged` |
| **dropbox**（崩溃/ANR/tombstone 事件） | `/data/system/dropbox`，实测 236 条 / 上限 1000 | ✅ 在 | ❌ 要 `DUMP` 权限，只有 adb shell 能看 |
| **ApplicationExitInfo**（进程退出历史） | 由 ActivityManager 落盘（实测 18:58 刚写过一次） | ✅ 在 | ✅ **可以**（API 30+，读自己那个包） |

推论：

- 「应用内看日志」**只能靠自己记**（读不到 logcat）——这就是 `DiagLog` 的做法；
- 「上次为什么没了」不用自己记，系统已经落盘了，`DshApp.reportLastExit()` 直接读；
- **adb 的 logcat 也不能全信**：本机实测三星的 `View.setRequestedFrameRate` 在 WebView
  持续重绘时以 **662 条/10 秒**（约 1.1 MB/分钟）刷屏，5 MiB 撑不到 5 分钟 ——
  我们的行会被冲得一条不剩（0.1.5 那次就是这样，一度误以为「没打日志」）。

**所以用 adb 排查前先压掉那个刷屏**（非持久属性，重启自动失效；撤销把 `W` 换回 `I`）：

```sh
adb shell setprop log.tag.View W     # 实测 662 条/10s → 1 条/10s
```

一条真实收获：`dropbox` 里 **36 条 `data_app_crash` 全部**是旧包名 `com.dshmobile.app`
（v1.5.1 → v1.9.2），栈全是 `AgentMonitorService.startMonitor → DshClient.start →
DshClient.handshakeLoop`，另有一条 `ForegroundServiceDidNotStartInTimeException`；
而改名后的 `com.dshhandheld.app` **一条都没有**。这种跨重启的历史，logcat 里留不住。

### 排查备忘：验证 APK 里的日志字符串

app 自身的类在 **`classes6.dex`**（不是 `classes.dex`，那里是 Kotlin/AndroidX）：

```bash
unzip -p app-debug.apk classes6.dex | grep -a -o "onCreate: savedUrl" | wc -l
# 1 = 含 1.11.1 的日志；v1110 为 0，且 v1110 的 prefix= 命中 1、v1111 命中 0
# （证明 token 前缀泄漏确实被移除）
```

因此该包即使 `versionCode` 与 1.11.0 同为 28，也能靠 `onCreate: savedUrl` 是否存在自我标识。

---

## 五、全 UI 走查（2026-09-13，SM-S9280 / Android 16，release 0.1.9）

方法：`uiautomator dump` 取无障碍树拿到每个元素的精确 `bounds`，**把 bounds 画回截图核对
1:1 对齐**（先验证过坐标空间），再用 `input tap` 驱动；每一步都有截图 + 无障碍树双证据。
不依赖 debuggable。

### 正常

抽屉（按钮开 / 遮罩关 / 收起）、新会话、会话切换、会话搜索（过滤 + 提示 + 清除）、视图选项
（分组 / 排序，实时生效）、设置页（通用设置 / 模型 / 插件，含可展开表单）、`⋯` 菜单、
**文件预览**（会话里的文件链接点开 → 右侧栏文档预览浮层，全屏态带「退出全屏」）、
原生连接屏 + 诊断面板、BACK 从网页回连接屏。

### 修掉的问题

| # | 现象 | 根因 | 修法 |
|---|---|---|---|
| 1 | 点后台任务胶囊，箭头翻转但**菜单在屏幕外** | 上游插件把胶囊 `_root` 降级为 `position: static`，弹层的包含块上溯到整屏高的 frame，`top: calc(100% + 5px)` 落到屏外 | 自研层直接不降级 `_root`，弹层改 `right: 0` 展开 |
| 2 | **导出会话日志提示成功，文件不落地** | `MainActivity` 从未 `setDownloadListener`；Android WebView 对没有 listener 的下载**静默丢弃** | 新增 `enqueueDownload()`：转交 DownloadManager，显式带 Cookie（隧道后面是 cookie 认证），API 29+ 落公共 Downloads |
| 3 | **文件浏览是死按钮**（头部 + 抽屉两处） | 它只给 frame 打 `data-aionui-explorer-open`，靠第三方 dsh-web-ui/aionui 套件的 explorer 列变浮层；该套件**不是 dsh 自带**，本机 grep `data-aionui-explorer-col` 等 4 个标记全部 0 命中 适配层不再提供这个入口（自研层不含 explorer 集成） |
| 4 | **添加工作区**：手机按下无反应，对话框开在电脑上 | web bundle 挂的是 `directory-picker-auto`，boot 采样判定为 native（回环绑定 + 非 SSH 启动 + 有 DISPLAY/WAYLAND + zenity 在 PATH）→ 在**主机桌面**弹 GTK 对话框 适配层在手机上直接隐藏这个入口（做不到就不留）。宿主侧钉 `-browse` 也能让它可用，但那要改服务端 composition，超出本项目边界 |

第 4 条的取证最直接：手机按下后主机上出现了
`zenity --file-selection --directory --title=Select Workspace Directory` 进程；杀掉它，
手机才弹「无法打开文件夹 / directory picker failed: Command failed: zenity …」。

**关于第 4 条的一个来回，记在这里免得重复走**：2026-09-13 当天先在主机侧
`~/.dsh/profiles/web/cordis.patch.yml` 里把交互钉成了 `-browse`（禁用 `directory-picker`、
改挂 `dsh-host-directory-picker-browse` + `dsh-client-ui-directory-picker-browse`），并真机确认
「手机弹出应用内目录对话框」。随后按用户要求**回滚**：不在主机端动 composition。回滚后磁盘
配置与改动前逐字节一致（md5 `0e07e4a4…`）。注意 live patch 的**「加」生效、「撤」不生效** ——
已挂上的两个 Loader 条目要到 `dsh-web` 下次重启才掉（进程内模块表仍列着
`dsh-client-ui-directory-picker-browse`）。


### 顺手清掉的第三个「宿主侧入口」

会话头右上角那枚「在 文件管理器 中打开工作目录」（`dsh-client-ui-open-in-app` 的分屏按钮 +
它的下拉）也是**在电脑上**动作：宿主探测本机装了哪些编辑器/Git GUI/终端/文件管理器
（本机 `GET /open-in-app/apps` 返回 `{"apps":["filemanager"]}`），点击调 `/open-in-app/open`，
效果是电脑桌面上弹出文件管理器窗口 —— 手机上按下去什么都不发生。同一条原则：去掉
（适配层里按类名 `header [class*="_split"]` 隐藏；本 dsh 语料里另两处 `_split` 都不在会话头）。

### 又去掉一个：会话头那枚「⋯」（= 下载 Session 日志）

它由 `dsh-session-log-export` 注册进 `conversation.session.header.utilities` 槽，
内容是「省略号图标 + 只有一个菜单项的菜单」（`menu.download` = 下载 Session 日志）。
这枚按钮存在的唯一目的就是它，所以整枚去掉 —— 手机上不再提供会话日志下载入口。
判据：该插件本版唯一的类名是 `<hash>_moreButton`，全 dsh 安装里只有它一个模块定义这个名字。

（抽屉底部那个「导出会话日志」是旧 vendored 插件加的，已随插件删除；`/export` 斜杠命令仍在，
那属于宿主自己的能力，不在界面入口之列。）

结论：**手机端「添加工作区」与「文件浏览」都按「做不到就不留」处理**，
不再依赖任何主机侧改动；2026-09-13 适配层自研后，这两条是自研层的原生行为，
不再是「打在别人代码上的补丁」。

### 设置页「关不掉」：抽屉的「点一下收起来」把模态一起冻住了（2026-09-14，插件 rev 1.0.12）

现象：设置页打开后，点右上角 ✕ 没有反应；点左边四个分区也不切换；**点页面里任何地方
都像隔着玻璃**。用户的原话就是「设置页面无法关闭」。

定位三步（都在 SM-S9280 / `192.168.0.175:46255`，release 包上做，不依赖 debuggable）：

1. 无障碍树里 ✕ 有正常 bounds（`[1248,420][1361,525]`，clickable=true），坐标没问题；
2. 点 ✕ 不关，点「模型」分区也不切 —— 但**点设置页背后的输入框，软键盘起来了**：
   说明这一笔不是被谁吃掉，而是**穿透**到了背后的页面；
3. 于是查「谁能把整棵子树的命中测试关掉」：自研层里只有一条
   `[data-handheld="frame"][data-sidebar-collapsed] > [class*="_sidebarCol"] { pointer-events: none }`
   —— 抽屉收起时让出指针。而设置对话框**恰好住在侧栏里**（`SettingsRoot` 注册进
   `sidebar.settings` 槽），它虽然 `position: fixed` 盖满整屏，却照样继承这条 `none`。

那么抽屉为什么会在设置页开着的时候收起？它在侧栏里装了一个「捕获阶段的点击」启发式：
抽屉里点到非表单元素（会话行、工作区行那种）＝「选完了」→ 收抽屉。设置对话框的空白处、
某行说明文字、`_options` 容器都不是 button，点一下就命中这条启发式 → 收抽屉 →
`pointer-events: none` 生效 → 对话框当场变成一张点不动的画。

一条链上有两个独立的缺陷，所以两边都堵（只堵一个，另一个还会以别的形式冒出来）：

| 层 | 改法 |
|---|---|
| 触发端（插件 JS） | 抽屉里挂着模态时，那条启发式**整个让位**：`col.querySelector('[role="dialog"][aria-modal="true"]')` 非空就直接 return。另外菜单 / 下拉（`[role=menu]` / `[role=listbox]`）里的点击本来也不该算「选完了」 |
| 兜底（插件 CSS） | 抽屉里只要挂着模态，整列照旧吃指针：`…:has([role="dialog"][aria-modal="true"]) > [class*="_sidebarCol"] { pointer-events: auto }`。`pointer-events` 是继承属性，遮罩与面板自动跟随 |

**判据为什么必须放在祖先范围上**（这是 1.0.11 装到真机上才补的一课）：第一版把判据写成
`target.closest('[role=dialog]')`，只挡住了「对话框**内部**的点击」。而设置对话框的遮罩是
面板的**兄弟**（`_overlay > _mask + _panel`）：点遮罩时 `closest()` 从遮罩往上找不到
`[role=dialog]`，于是「点遮罩 = 关对话框」这一笔照样把抽屉收了。真机上表现为
「对话框关了，但抽屉也没了」—— 不致命，却说明判据是错的：**遮罩点击的本意是关对话框，
不该顺手改变抽屉状态**。真正危险的是另一半：万一某个模态不因遮罩点击而关闭，
这一笔就会把它变成下一张「点不动的画」。改成按祖先范围判定后，模态开着时整条启发式停用。

顺带把「手机上怎么关掉这一屏」补齐，BACK 变成三级阶梯（`MainActivity.handleWebBack()`）：
**模态 → 抽屉 → 原语义**。① 有 `[role=dialog][aria-modal=true]` 时派发一次 `keydown Escape`
（dsh 的模态就是在 document 上监听 Escape 的），240ms 后复查 —— 复查是必须的：有的模态
不监听 Escape，不能把 BACK 变成空操作；② 模态没了但抽屉开着，就点我们自己的遮罩收起它
（开合的真相始终在页面侧那一份状态里）；③ 都没有才走原来的语义，一个字没改。

同一轮还把设置面板的留白从每边 8px 改成 16px：8px 在 384px 视口上只有 30 设备像素
≈ 2.1mm，**「点外面关掉」这条路径实际是点不到的**（复验时我得精确点到 x=4 CSS px）。
16px = 60 设备像素 ≈ 4.2mm，够一根手指；代价只是面板窄了 16px（352 而非 368）。
✕ 与 BACK 仍是主要关闭路径，点外面是"顺手也能关"。

复验（同一台机，release 包，每步 `uiautomator dump` + `logcat -s DshHandheld` 双证据）：

| 动作 | 1.0.11 | 1.0.12 |
|---|---|---|
| 开设置 → 点对话框里一行说明文字（非按钮）→ 再点「模型」分区 | 分区**切换成功** ✓（修复前：抽屉被收、对话框冻住，这一下必然无效） | 同左 ✓ |
| 接着点 ✕ | 对话框关闭 ✓，抽屉保持打开 ✓ | 同左 ✓ |
| 开设置 → 直接点对话框外的遮罩 | 对话框关闭 ✓，**但抽屉也被收了** ✗ ← 这一笔让判据的洞暴露出来 | 对话框关闭 ✓，抽屉保持打开 ✓ |
| 开着设置页按系统 BACK | 对话框关闭 ✓（`logcat`：`BACK: 关掉网页模态（Esc）`），没有跳到连接屏 ✓ | 同左 ✓ |
| 抽屉开着（无模态）按 BACK | 网页历史/连接屏那条老路 ✗ ← 1.0.13 里补成第二级 | 抽屉收起 ✓（`logcat`：`BACK: 收起目录抽屉`），页面不动 ✓ |
| 抽屉里点会话行（`android.view.View`，非按钮） | 仍然照旧收起抽屉并切会话 ✓（启发式本身没坏） | 同左 ✓ |
| 抽屉收起后点输入框 | 软键盘照常弹出 ✓（兜底规则没有把整列变成常驻可点） | 同左 ✓ |
| 设置页四周的遮罩条 | 每边 8px = 30 设备像素，**点不到**（复验时得点到 x=4 CSS px） | 每边 16px = 60 设备像素：点 `x=45 设备像素`（12 CSS，旧面板内、现在是遮罩）→ 关闭 ✓；点面板内部 `x=200` → 不关 ✓ |

FATAL EXCEPTION：0。

**这个 bug 为什么值得单独记一笔**：它不是「某个选择器写错了」，而是两个**各自都合理**的
设计撞在一起 —— 「收起抽屉时让出指针」和「模态住在侧栏里」。任何只测「元素在不在、
坐标对不对」的验证都发现不了它：盒子模型全程正常，坏的是命中测试。所以本仓库的本地渲染
回环（`scripts/css-lab.mjs`）现在也量这一项：`elementFromPoint` 的命中栈 +
`pointer-events` 计算值，见 `docs/mobile-ui-verification.md`。

### 右侧边栏在手机上多一个「收起」（2026-09-14，插件 rev 1.0.14）

用户报告：「右侧边栏有两个收起按钮」。**两个按钮都是宿主的**，不是我们加的
（`dsh-client-ui-sidebar-right` 的 `PanelChrome`）：

```
button[data-sidebar-right-mode]     全屏 / 退出全屏
button[data-sidebar-right-toggle]   收起右侧边栏
```

为什么在手机上等于重复 —— 宿主自己的代码就是判据：

```js
const autoFullscreen = viewportWidth < 768;
const fullscreen = autoFullscreen || surface?.layout.mode === "fullscreen";
// 模式按钮：
onClick: () => { if (fullscreen && autoFullscreen) actions.setExpanded(sessionId, false); actions.setMode(sessionId, next); }
```

本机视口 384px ⇒ 面板只要打开就必然 `fullscreen` ⇒ 那一笔走的就是
`setExpanded(false)` —— **和「收起」同一个动作**。真机复现：在面板里点「退出全屏」，
面板直接关掉，与点「收起」没有可见区别。多出来的只有副作用：它顺手把持久化的
`mode` 写成 `push`，用户回到电脑上打开同一个 dsh 时，面板的初始形态被改掉了。

修法：只在 `fullscreen` 状态下隐藏那个模式按钮（纯 CSS，判据用宿主写的
`data-sidebar-right-panel="fullscreen"` + `button[data-sidebar-right-mode]`，
不依赖 aria-label 的语种）。两个钩子已进契约，本机完整检查（4 个钩子）全在。

复验（`uiautomator`，面板打开时）：

| | 修前 | 修后 |
|---|---|---|
| 面板右上 | `(1173,33)-(1286,146) 退出全屏` + `(1308,33) 收起右侧边栏` | 只剩 `(1308,33) 收起右侧边栏` |

顺带确认了**分栏**不是同类问题：面板里点「分栏」会真的分成两格（384px 下每格 ≈192px），
分完那一格的分栏按钮自己消失（「已达两格上限」），「收起」仍在原位。也就是说这一屏
任何时候都只有一个出口，没有被新 UI 堵住。

### 仍未覆盖

- **终端模式**本轮未复测（切用途要重走一次连接、会动到正在用的隧道）；上一次逐项记录见
  本文开头 2026-09-12 那张表。
- P4 的「套件装上后按钮回来」这一支本机无法验证（没有套件可装）。
- `断开连接` 会走 §二 那条路径，本轮刻意没点。

## 六、逻辑审计（2026-09-14）：不靠谱的地方与处置

方法：三个人分头读 —— 一个审并发/进程生命周期（`SshTunnel` / `TunnelService` / `DshApp`），
一个审适配层与验证脚本，我自己通读 `MainActivity`（1924 行）。**每条结论都回读代码或真机验证过**，
最后单列「查了但排除」，免得下次重复怀疑同一批。

### 已修（本轮）

| # | 问题 | 证据 | 修法 |
|---|---|---|---|
| A1 | `rebuildTunnel` 在 `onUi { }` 里调 `autoFetchToken(t)` → 主线程跑最多 4 条 SSH 命令（`execOnce` 每条默认 8s）= **最长 32s 冻结 / ANR** | `MainActivity.kt:1631`（原）；同函数另三个调用点都在后台线程 | 令牌在 worker 线程取好再回主线程重载。负对照：脚本扫「`onUi` 体内出现阻塞调用」修复前命中 1 处、修复后 0 处 |
| A2 | `ensureTunnel` 把**整段拨号**放在 `synchronized(tunnelLock)` 里，而主线程的「断开连接」→ `closeTunnel()` 要拿同一把锁 → 拨号期间点断开，主线程卡几十秒（ANR） | `DshApp.kt` 原 `222-258` vs `262-269`；拨号最坏 3×15s + 探针 4.5s | 拆两把锁：`tunnelLock` 只做字段级短临界区（主线程可安全拿）、`dialLock` 串行化拨号且长阻塞只在后台；新增 `dialGeneration`（拨号期间断开 → 丢弃这次结果，「断开」必须赢）与 `pendingClose`（回收丢后台，下次拨号前 join，端口稳定仍成立） |
| A3(半) | 探针要跑 1.5–4.5s，迟到的那条回调会把用户刚「断开连接」的隧道又建回来（断开被逆转、`prefs["url"]` 被写回） | `MainActivity.kt:1578-1597` + `beginConnect`(`1795`) 与 `disconnectCurrent`(`1848`) 无互斥、无代数 | 回调先比对「我探的那条隧道还是当前这条吗」，不是就丢弃。A2 的 `dialGeneration` 挡住另一半（拨号结果不发布） |
| B1 | 适配层 17 个 `[class*="_…"]` 判据**没有任何金丝雀**，上游改个 localName 就静默失效 | 同左 | `check-mobile-hooks.mjs` 现在也提取类名后缀，并按来源分两份清单：`classHooks`（核心包，找不到即失败）与 `classHooksPlugin`（可选插件提供，如 `dsh-session-log-export` 的 `_moreButton`，只提示）。负对照：把 `_turnStatus` 改名 → 完整检查报「这条适配规则已经空转」、契约模式报「不一致」 ✓ |

### 待修（按建议顺序）

| # | 问题 | 位置 | 后果 |
|---|---|---|---|
| A4 | `persistSshConfig(...)` 写在 `onUi { }` 里（Activity 销毁就永不执行），落盘还是空 catch | `MainActivity.kt:1204-1208`、`1273-1279` | 拨号期间 Activity 被销毁 → 隧道已发布但 `ssh_json` 没落盘 → 下次冷启动走「无 ssh 配置」分支，可能停在指向死端口的旧页面上；`revalidateTunnel` 只查隧道健康、**从不比对 origin**，没有恢复路径 |
| A5 | 前台服务与隧道状态两个方向都不同步：失败路径不 `stop`（假「已连接到 X」常驻）；复用分支不补 `start`（首次在后台拨号被 Android 12+ 拒后**永远不再保活**） | `DshApp.kt:226-229 / 245-249 / 267`、`TunnelService.kt:112-116` | 通知说谎 + 进程优先级与设计意图相反 |
| B2 | `MutationObserver`（`subtree: true`）永不停；标记打上后仍每帧一次全 DOM 查询 | `dsh-handheld-mobile.js` 标记兜底 effect | 流式输出时白烧 CPU |
| B3 | `addDocumentStartJavaScript` 每次 Activity 重建都加一份（WebView 保活 → N 份累积） | `MainActivity.kt:324-337`（返回值丢弃） | N 份脚本白跑；功能上仍只补一条 entry（`defineProperty` 覆盖式重定义），但依赖「最后一次定义生效」这一微妙性质 |
| B4 | 验证工具的「绿」比说的弱：`css-lab.mjs` 只打印不判定（文档却写成「断言」）；`ui-verify` / `device-ui-verify` 不在 CI 跑（标记已过期过一次）；CI 的 `--contract` 只保证「插件与契约一致」，**不保证钩子仍在 dsh 里**；完整检查用子串计数（`data-phase` 会被 `data-phase-count` 满足），且扫到注释也算 | `scripts/*` | 适配层最怕的那类失效恰好不在覆盖范围内 |
| B5 | `device-tunnel-verify.mjs` 的「日志里没有 bind 失败」在没有日志时判 ✓（`log=''` → 0 次），而紧邻那条却严格区分「无法判定 → –」 | `scripts/device-tunnel-verify.mjs:131-134` | 最常见的取证条件下静默变绿 |
| B6 | `mobile-bootstrap.js` 的占位符是**直接拼进双引号 JS 字面量**，两侧只查「有没有残留」 | `assets/plugins/mobile-bootstrap.js:31-43` | 值里出现 `"` 或 `\` → 整段 bootstrap 变 SyntaxError、`__DSH_BOOT__` 不再被钩住、插件静默不加载（`new Function(bootstrap)` 一行就能当哨兵） |

### 查了但排除（不要再怀疑）

- **跨进程幽灵 dbclient 占着 3080**：真机 `am force-stop` 实测 —— 子进程随 App 一起消失
  （`ps -A` 里没有 dbclient），随后冷启动日志仍是 `base=http://127.0.0.1:3080`，**没有漂移**。
- **`close()` 漏杀刚 `pb.start()` 的进程**：`connectOnce` 在 `waitForLocal` 之后有 `started`
  复查 + `reap`（`SshTunnel.kt:320-324`），漏网进程百毫秒级被回收；两条独立推演都到同一结论。
- **看门狗抢注导致端口漂移**：理论窗口存在，但 dbclient **认证完才 bind `-L`**（0.5–3s），
  回收在 ~100ms 内发生 → 实际到不了。
- **`isPortFree` 的试绑竞态**：后果只是「白拆一次隧道」，不单列。
- **Activity 泄漏**：`MutableContextWrapper` 换入换出、观察者 `CopyOnWriteArrayList` + `onDestroy`
  移除，均正确。

## 七、连接屏重设计（0.1.10 / 2026-09-14）：从「三步向导」改到「状态优先」

### 为什么要改（都有实物证据）

起点是 §六 那次审计时的真机截图（`SM-S9280`、release 包、连接中）：

1. **三个同权重的整宽按钮挤在同一列**：`返回修改` / `回到网页` / `断开连接`。主操作要靠
   读文案分辨，而这一屏最该一眼看到的是「连上没有」和「点哪里」。
2. **「回到网页」在连接中是残留状态**（真实缺陷，见下）。它指向的是**上一轮**的页面：
   隧道正在重建，那一刻页面是死的。点下去等于把用户送到一个打不开的页面。
3. **优先级反了**：这一屏每天的实际用法是「看一眼连上没有 / 点一下回网页」，
   而 9 个输入框（地址/端口/账号/登录方式/密码/私钥路径/口令/dsh 端口）每次都摊在最前面，
   还要先过一道「你想做什么？」的模式选择。

### 现在的样子

```
ScrollView（可滚动）
  品牌行（图标 + 名字 + 诊断）
  状态块       ● 已连上电脑 / 未连接 / 连接中… / 连不上你的电脑
               副标题报**电脑**：连着时 xsj@192.168.0.135，没连时「上次连的是 …」
               （原来这里报隧道基址 http://127.0.0.1:3080 —— 127.0.0.1 是手机自己，
                 用户看一眼只会以为连到了本机；隧道地址在诊断页里）
  ①②③ 进度行   仅「连接中」与「刚失败还没重试」时显示
  连接设置卡   折叠：user@host · 密码（非默认端口才多一段）
               展开：全部输入框 + 就地报错
贴底动作区（不随内容滚动）
  状态条       全局提示，一枚**居中的胶囊**（就地错误在字段下面）：
               一次性回执 5 秒自隐；失败原因常驻；空着也**占位**（主按钮不跳）
  看 dsh 网页 / 打开终端      ← 模式从「独立一步」降级成分段控件
  主按钮       连上并打开 dsh 网页 / 打开 dsh 网页 / 打开终端 / 取消连接
  断开连接     文字链（隧道活着才出现）
```

**折叠判据是「配置完不完整」而不是「上次展开过吗」**（`savedConfigUsable()`）：少一个要
持久化的状态，也少一类「展开了却是空的」故障。

**唯一的状态入口是 `syncConnectUi()`**：主按钮文案、按钮可见性、状态块、进度行全部由它按
（相位、失败标志、隧道、页面）四个事实重算，任何分支都不再"记住上一次画了什么"。
相位只有三个：`IDLE`（常态）/ `EDIT`（在改配置）/ `CONNECTING`（在连）。

### 顺手修掉的两个缺陷

| # | 缺陷 | 证据 | 修法 |
|---|---|---|---|
| 1 | **连接中显示「回到网页」**：`connectViaSsh` 一进来就把状态条写成「SSH 隧道建立中…」，但**不刷新按钮可见性**（失败路径反而刷新了，注释还写着为什么必须刷新）→ 按钮停留在上一轮「隧道活着 + 页面在」的可见状态 | 真机截图（连接中，同时可见状态条「SSH 隧道建立中…」与「回到网页」）+ `MainActivity.kt` 两个分支不对称 | 按钮可见性只由 `syncConnectUi()` 从事实推导；「回到网页」这个按钮本身被删掉——主按钮在「隧道活着 + 页面在」时就是它 |
| 2 | **选中态分段控件是白底白字**：`segment()` 给 `RadioButton` 挂 `OnCheckedChangeListener` 改字色，而 `RadioGroup.addView` 会用自己内部的监听器**覆盖**子控件上的监听器（AOSP `RadioGroup.PassThroughHierarchyChangeListener.onChildViewAdded`），挂在子控件上的回调等于没挂 | 按 AOSP 源码判定（待真机复验：切到「私钥」看字色） | 字色改成 `res/color/segment_text.xml` 这个 selector（`state_checked`），不再依赖任何回调 |

### 真机验证（2026-09-14，SM-S9280 / Android 16，release 0.1.10）

逐条做过，结果是**两处改动**：一处是设计确认，一处是真机截图才暴露的错位。

| 项 | 结果 |
|---|---|
| 折叠态（配置齐全） | ✓ 状态块「● 已连上电脑」+ 电脑地址；摘要 `xsj@192.168.0.135 · 密码`；贴底只有「打开 dsh 网页」+ 一条「断开连接」 |
| 展开态 | ✓（截图）—— 同时暴露出**两轮**才修对的错位：「收起」比「连接设置」高 16dp。第一轮只改了左列（让它 48dp + 居中），真机一看**还差 16dp** —— 因为右边那个 TextView 自己高 48dp 且默认把文字画在顶部，光居中容器不够；第二轮给它本身设 `gravity=CENTER_VERTICAL` 才对齐。教训：给控件定高当触摸目标时，「容器居中」与「文字居中」是两件事 |
| 就地报错 | ✓ 地址清空后点主按钮：输入框红框 + 下方红字「请填写电脑地址」+ 自动滚到可见位置；**没有**启动终端。重新输入后红框红字立刻消失（`doAfterTextChanged`） |
| 分段控件选中态 | ✓ 选中段是白底深字（`state_checked` selector 生效）。旧写法（挂在 `RadioButton` 上的监听器）是否真的失效，只按 AOSP 源码判定过，没做旧包对比复现 |
| 连接中（冷启动自动恢复） | ✓ 用主机侧 `iptables` 只丢这台手机的新建 SSH 连接，把拨号挂住 31s：黄点「连接中…」+ ①②③ + 主按钮「取消连接」。**同时只有一个动作** —— 旧版这里会同时出现「回到网页」（缺陷 1） |
| 取消 | ✓ `18:54:08.762 cancelConnect`（点下去同刻处理）→ 状态块「未连接」+ 状态条「已取消连接」+ 主按钮回「连上并打开 dsh 网页」 |
| 迟到的拨号回程 | ✓ 拨号 `18:54:35.496` 才失败，`18:54:35.497` 日志「这次尝试已被取消/取代，丢弃失败回调」；27s 后的截图仍是「已取消连接」，**没有被覆盖**。`ps -A | grep -c dbclient` = **0**（没有孤儿进程） |
| 键盘 | ✓ 聚焦输入框后贴底动作区被顶到键盘上方（截图），输入框不被遮住 |
| 收尾 | ✓ `iptables` 残留规则 0；重新点主按钮 → `base=http://127.0.0.1:3080`、页面回来 |

两条过程记录，免得下次重踩：

- **`adb shell input text` 在中文输入法下会把 IP 打乱**（`192.168.0.135` → `1.92168..0135`）。
  清理办法不是再打一遍，而是**重启 App**：输入框是启动时从 `prefs[ssh_json]` 预填的，
  而校验失败不会落盘，所以重启即回到正确值。
- **首轮 CI 只报一条编译错误**：`buildDiagText` 里还留着 `connectStep`。改名时按
  `ConnectStep`（枚举）搜过，漏了 `connectStep`（字段）—— 大小写不同的标识符要分别搜。

### 底部状态条（`notice()` 与 `status()` 分寿命）

连接屏贴底动作区最上面那条状态条是这一屏唯一的**全局提示位**：字段级错误走输入框下面那两行，
它只管「刚才那一下怎么样了」。此前有三个毛病，都能只读代码复现：

| # | 毛病 | 改法 |
|---|---|---|
| 1 | `connectWeb()` 第一行 `status("连接中… $url")` 泄露隧道基址 `127.0.0.1`，且下一行就切到网页屏，只在按 BACK 回连接屏时露出来，与顶部「已连上电脑」自相矛盾 | 删掉这句（改成 `status("")`）；「正在连 / 正在打开」由顶部状态块 + ①②③ 讲 |
| 2 | 一次性提示永不消失：`status()` 只有「被下一句替换」这一种清空方式 | 按**寿命**分两个入口：`notice()`（一次性回执，5 秒自隐）与 `status()`（常驻：失败原因、要用户照着做的提示）。已开启/已关闭提醒、已断开、已取消连接、正在连接中都改走 `notice()` |
| 3 | 状态条宽度是 `MATCH_PARENT`、空/非空用 `GONE`：3 个字被撑成整宽横条，且提示出现/消失时主按钮上下跳一行 | 宽度跟着字走 + 水平居中；空着用 `INVISIBLE` 占位（不是 `GONE`），主按钮位置恒定 |

同一层顺手清掉的术语文案：`自动获取令牌…` → `正在重新确认网页访问权限…`；
`尚无 SSH 隧道，请先连接` → `还没连上电脑，请先连接`；
`私钥路径为空，请到连接屏重新填写` → `私钥路径为空，请点「导入」重新选择私钥`。

**形状与寿命尚未真机验证**（本机不编译，只按布局与 Handler 语义推导）：装包后要看提示出现/消失时
主按钮不动、长文案自动折行不截断、一次性回执到点真的空了。

---

## 私钥从「两个都假」到真的能用

用户用私钥登录**无论怎么填都连不上**，屏幕永远是一句「连不上你的电脑（检查地址/账号/私钥）」。
根因有两层：

1. **口令收集了却无处可去**：连接屏有「私钥口令（可选）」输入框，值一路加密落盘到 `SshConfig.keyPass`，
   然后 `SshTunnel.buildArgs()` 只把它写成一条 `DiagLog.w`，从不传给 dbclient。
2. **dbclient 根本读不了 OpenSSH 密钥**：`-i` 只认 dropbear 自有格式（`buf_get_priv_key()` 把文件当
   裸的 length-prefixed 结构读），拿 `ssh-keygen` 的密钥会在连接之前退出：`Exited: String too long`。

处置：

| # | 改动 | 位置 |
|---|---|---|
| 1 | 打包 `dropbearconvert`（`BUILD_ONLY` 加一项，CI 放进 `jniLibs` 并纳入断言） | `scripts/build-dropbear.sh`、`.github/workflows/ci.yml` |
| 2 | 导入时就地转换 OpenSSH → dropbear；按字节判格式（`-----BEGIN ` vs 4 字节长度 + `ssh-*`） | 新增 `SshKeyImport.kt`、`MainActivity.onActivityResult` |
| 3 | 消费端兜底转换/判定：隧道（`DshApp.resolveAuth`）也过一次 —— 旧版本存下来的 `keyPath` 指向的还是 OpenSSH 原文件 | `DshApp.kt` |
| 4 | **删掉口令输入框**，把限制写成提示（带口令 → 给出 `ssh-keygen -p -N ""` 的可执行命令） | `MainActivity.createConnectView` |
| 5 | 失败原因透到 UI：`SshTunnel.lastError` → `DshApp.lastTunnelError` → 连接屏按签名翻成人话（见 `MainActivity.tunnelFailureHint`） | `SshTunnel.kt`、`DshApp.kt`、`MainActivity.kt` |
| 6 | 新增「重置已信任的电脑身份」：删 `filesDir/.ssh/known_hosts` —— 主机密钥变更后手机上唯一的出口 | `MainActivity.resetKnownHosts` |

**仍未做**：带口令的私钥仍然不支持（需要实现 OpenSSH 私钥解密，或换成 JSch/sshj 这类库）；
未上真机验证「导入 OpenSSH 密钥 → 隧道建立成功」这条路径。

## 八、任务完成通知（0.1.11 / 2026-09-14）：App 自己发，不再靠服务端推送

### 为什么

`DshApp` 的类注释里留着这段历史：**原本的 agent 完成通知已在 1.11.0 移除，改由服务端
经微信推送**。也就是说，想在手机上知道「dsh 干完活了」，得让电脑把消息发到微信、再由微信
叫你 —— 要服务端配合，消息还要绕出 App 再绕回来。现在改回 App 自己发。

### 怎么做的

```
页面（适配插件 1.0.15）
  MutationObserver 盯 dsh 的「深度求索中…」指示器（_turnStatus）
    出现 → postMessage({type:"turn-start"})
    消失 → postMessage({type:"turn-done", title, ms})
        ↓  WebView 消息通道（androidx.webkit 的 addWebMessageListener，
           origin 只放行 127.0.0.1:3080 / 13080；在 DshApp 里注册一次，不随 Activity 重建叠加）
DshApp.onPageMessage
  三道闸门：用户开关 → 是否在前台 → 系统权限（Notifier.allowed）
        ↓
Notifier.turnDone → 渠道 dsh-turn-hi（IMPORTANCE_HIGH，会弹横幅），点开回到 App
```

开关在连接屏「任务完成时提醒我」（默认关闭，打开时才申请 `POST_NOTIFICATIONS`）。
**为什么默认关闭**：这个 App 之前的立场是「除了隧道保活不发任何通知」，通知属于打扰，
让用户自己决定要不要。

三条不显然的地方（都写进代码注释了）：

1. **`onPause` 里的 `webView.pauseTimers()` 与这个功能直接冲突**。它是全局的（"layout,
   parsing, and JavaScript timers"），而「这一轮结束了」这个信号要靠页面重新渲染出来 ——
   定时器一停，渲染与观察者都可能推迟到用户回到 App 才跑，通知永远不会响。
   现在只**在页面空闲时**暂停（`DshApp.pageBusy`，由 `turn-start`/`turn-done` 维护）。
2. **后台不能用 rAF / 定时器**：rAF 在后台根本不跑，`setTimeout` 被节流到分钟级。
   判据改成 `MutationObserver`（微任务，跟着 JS 任务走）+ `isConnected`（O(1)）。
3. **通知权限是全 App 一次性的**：用户为了任务完成提醒批准之后，隧道那条常驻通知
   （`IMPORTANCE_MIN`，静默）也会跟着出现在通知栏里 —— 系统规则，不能只批一半。

### 「它在等你选」也算需要你（同版追加）

第一版只报「这一轮结束了」。但**一轮卡住等你点一下**（批准一次工具调用、回答一个问题）
时那一轮根本没结束 —— 用户却在等一个不会自己来的结果。这一条比「做完了」更该叫人回来，
所以补了第二个判据：

| 场景 | 钩子（宿主自己写的） |
|---|---|
| 工具审批 | `[data-approval-key]`（dsh-client-ui-approval） |
| 提问 / 计划确认 | `[data-question-key]` / `[data-plan-review-key]`（dsh-client-ui-user-questions） |

值就是这一次交互的 key：卡片挂载时提醒一次、重渲染不重复、回答后卡片卸载、下次出现再提醒。
通知走**另一个渠道** `dsh-ask`（`IMPORTANCE_HIGH`，会浮到屏幕上）——「等你选择」比「做完了」
急；两个渠道用户可以分别调重要性。开关面板上的文案也随之改成「dsh 需要你时提醒我」。

### 怎么验证（真机）

1. 连接屏打开「任务完成时提醒我」→ 系统权限对话框 → 允许
2. 回网页，发一条会跑十几秒的消息，**立刻按 HOME**（App 进后台）
3. 等这一轮结束，通知栏应出现「dsh 做完了 / <会话标题>」
4. 反向：留在 App 前台做同样的事 —— **不应该**有通知（`turn-done` 会记进
   `DiagLog`：「App 在前台，不发通知」）
5. 取证不必看屏幕：`adb shell dumpsys notification --noredact | grep -A3 dsh-turn-hi`

### 2026-09-17：漏掉的是「一条 turn-done 都没有」——判据取错了节点（1.0.19）

用户报「完成后没有收到弹窗提醒」。先排除掉最容易误判的三项，全部正常：
`POST_NOTIFICATIONS=granted`、`appops` 默认允许、`dsh-turn` 渠道存在（当时是 importance 3）、
App 内的开关 `notif_turn_done=true`（日志里 `开关=true`）。

真机日志（`adb logcat -s DshApp`，0.1.11 + 插件 1.0.18）：

```
00:22:33  页面报告：一轮生成开始（pageBusy=true）
00:28:41  页面报告：一轮生成结束（367948ms，…，前台=true）→ App 在前台，不发通知
00:29:57  页面报告：一轮生成开始（pageBusy=true）
（此后一整小时没有第二条「页面报告」—— 那一轮早就结束了，用户也回来看过了）
```

所以不是「通知被系统吃了」，是**页面根本没报结束**：适配层的观察者在第一轮之后卡死。
根因是判据取节点的方式：`document.querySelector('[class*="_turnStatus"]')` 只拿**第一个**，
而对话与轨迹两个面板各挂一份同名节点 —— 隐藏的那份 `isConnected` 永远为真，
于是 `running` 停在 true，此后再不会有「从有到无」的跃迁。

改法（1.0.19）：`pick()` / `live()` 都要求 `isConnected && getClientRects().length > 0`，
两个面板谁可见认谁；另外每 60s 发一条 `{"type":"turn-state","nodes":N}` 心跳，App 记进日志
（兜底分支现在会打印消息内容）—— 这类故障的形态就是「一声不响地不再报」，
没有心跳事后连「观察者死了」还是「它看错了节点」都分不出来。

教训一句话：**判「在不在」不能只看 `isConnected`，要看它是否真的被布局出来**
（`getClientRects().length`）—— 同一份 UI 被挂两份是这个前端里的常态。

### 同日追加：通知到了，但只躺在通知栏、不弹横幅

修完上一条，用户的下一条反馈是「有通知但不是弹出横幅通知」。原因在**渠道重要性**：
`dsh-turn` 建的时候是 `IMPORTANCE_DEFAULT`（3）——当初的设计是「响一声就够」，
而**只有 `IMPORTANCE_HIGH`（4）及以上才允许 heads-up（浮到屏幕上）**。

Android 的渠道重要性**创建之后 App 改不动**（只有用户能在设置里改），所以修法是换 id 重建：

| | 旧 | 新 |
|---|---|---|
| id | `dsh-turn` | `dsh-turn-hi` |
| 重要性 | `IMPORTANCE_DEFAULT` | `IMPORTANCE_HIGH` |
| 表现 | 通知栏里躺着 | 浮到屏幕上（横幅） |

`ensureChannels(CHANNEL_TURN)` 里顺带 `deleteNotificationChannel("dsh-turn")` ——
留着只会让设置页多一条永远不会响的「任务完成」。这条只动渠道 id/重要性，
页面侧与消息格式一个字没改。

> 还有一层是**系统设置**，App 管不着：One UI 的「通知弹出风格」要开着（简要/详细），
> 且该渠道没被单独关掉横幅。渠道建出来是 `mImportance=4` 之后，剩下的就归系统与用户。

---

## 九、targetSdk 35 真机验证清单（2026-09-22）

`targetSdk` 从 34 升到 **35**。这条改动**只动一个数字**，但它打开的是 Android 15 的
**强制 edge-to-edge**（系统栏区域不再自动让位）—— 属运行时行为变更，必须真机回归。

### 为什么预期影响很小

本 App **一直是主动 opt-in edge-to-edge 的**：`MainActivity.applyImmersive()` 从第一版就调了
`setDecorFitsSystemWindows(false)`，那正是「关闭系统自动让位」本身。所以 35 强制的行为我们
早就在做，框架接手后**退化为幂等**，布局结果不变。

确定会变、且**已知无害**的一处：`statusBarColor` / `navigationBarColor` 自 35 起 deprecated
且 no-op —— 但设的值本来就是 `TRANSPARENT`，而 edge-to-edge 下的默认值也是透明，结果相同。

### ⚠️ 真正要盯的是**终端模式**（⛔ 本节已作废：原生终端 2026-09-25 已移除）

> 终端已不在 App 里（改用 dsh web 界面自带的终端面板），下面 A1–A6 全部无从复验。
> 保留原文只为记录「targetSdk 35 强制 edge-to-edge 对**字符网格**类界面意味着什么」。
> 主界面（WebView 壳）那几条仍然有效 —— 见本节末尾的 F/C/B 组清单。

`TuiActivity` **既不调 `applyImmersive()`，也不消费任何 inset**，此前靠主题的
`windowFullscreen=true` 全屏。35 起 edge-to-edge 强制生效后，终端字符网格会铺到系统栏底下。

这不是留白问题 —— **终端是字符网格，被系统栏盖住就是真的看不见那几行**。

### 清单

设备要求：**Android 15（API 35）或更高**。低版本设备验不出本次变更。

#### A. 终端模式（重点，独立于主界面）

| # | 动作 | 通过判据 |
|---|---|---|
| A1 | 进终端，执行 `stty size` | 行列数与**未被遮挡的可见区域**一致 |
| A2 | 看首行提示符 | 提示符**没有被状态栏压在底下** |
| A3 | 看末行 | 最后一个提示符没被导航栏/手势条盖住 |
| A4 | 执行 `seq 1 100` 再 `clear` | 清屏后首行不乱、不叠字 |
| A5 | 弹出/收起软键盘 | 行列数（`stty size`）跟着变，且不残留空白 |
| A6 | 与 targetSdk 34 的旧包对比 `stty size` | **若行列数变化，确认是变好而不是变坏** |

> A1 是关键判据。此前真机记录是 `21 × 40`（软键盘弹出后），升级后若变成别的值，
> 要判断是「多用了被系统栏盖住的空间」（坏）还是「正确用满了整屏」（好）。

#### B. 主界面 / WebView

| # | 动作 | 通过判据 |
|---|---|---|
| B1 | 打开网页，看会话头顶部 | 顶部仍是 ~12px 压缩，**没有退回 35px 大片留白** |
| B2 | 看右侧边栏面板头 | 不被系统状态条遮挡（这是 rev 1.0.50 修过的） |
| B3 | 左抽屉展开 | 内容不被状态栏盖住（`padding-top: env(safe-area-inset-top)`） |
| B4 | 挖孔/刘海区域 | 顶部内容避开挖孔，且不多留白 |
| B5 | 滚动到底 | 最后一行内容不被手势条盖住 |

#### C. 系统栏行为（三星 ROM 重点关注）

| # | 动作 | 通过判据 |
|---|---|---|
| C1 | 进入 App | 状态栏/导航栏**隐藏**（沉浸式仍生效） |
| C2 | 从边缘上滑 | 系统栏临时出现、样式是**透明叠加**而非黑条 |
| C3 | 切后台再回来 | 沉浸式自动恢复（`onWindowFocusChanged` → `applyImmersive`） |
| C4 | 熄屏再亮 | 同上，且隧道仍活着（**顺带补 0.1.8 起一直未验的熄屏保活**） |

> C1–C3 是在验 `systemUiVisibility` 那套 deprecated 兜底标志在 targetSdk 35 下是否还有效。
> 代码注释说「部分 One UI / 老 WebView 依赖它才能真正全屏」—— 这条路径本次必须复验。

#### D. 顺带补做（审计 §一·补 要求的冒烟，一直没做）

| # | 动作 | 通过判据 |
|---|---|---|
| D1 | 网页能开 | 会话列表、工作区从服务端载入 |
| D2 | 终端能连 | 出现彩色提示符 |
| D3 | 会话日志能导出 | 走 DownloadManager，文件真的落盘 |

> D1–D3 是审计 L6/L7/L8 改了网络与注入边界（明文收窄到回环、`shouldInterceptRequest`
> 收紧到回环 origin + 插件 id、注入脚本 origin 收窄）之后**明确要求**的冒烟，至今未做。

#### E. 通知（回归，预期不受本次影响）

| # | 动作 | 通过判据 |
|---|---|---|
| E1 | 后台短退（<30s）一轮结束 | 收到横幅通知 |
| E2 | 后台长退（>6min）一轮结束 | **仍**收到通知（靠 `HarnessEventsClient` 那条路） |
| E3 | 前台一轮结束 | **不**打扰 |

#### F. 版本与签名核对

| # | 动作 | 通过判据 |
|---|---|---|
| F1 | `aapt2 dump badging` | `targetSdkVersion:'35'` |
| F2 | 同上 | `application-debuggable` **不存在**（release 包） |

### 失败时的退路

35 还留着 `R.attr#windowOptOutEdgeToEdgeEnforcement` 可以临时 opt-out。
**但 36 会把它废弃并禁用** —— 所以退路只在 35 这一档有效，不能靠它长期拖着。

若终端那一半（A 组）不通过，**先修 `TuiActivity` 的 inset 处理再考虑升 36**：
它需要把系统栏 inset 折进 PTY 的行列数，而不只是给容器加 padding（padding 不改变
`stty size`，字符网格依然会错位）。

**2026-09-22 实测：A 组确实不通过**（`stty size` 44 行 vs 可见 28.4 行），且升 35 另带一条
新缺陷（附加键栏被软键盘盖住）——见下一节。

---

### 2026-09-22 真机回归结果（SM-S9280 / Android 16 / API 36，0.1.14）

设备 `192.168.0.175:38467`，release 包（CI run `35702958429`，versionCode 41 / targetSdk 35）。
取证目录 `/home/xsj/dsh-verify/`（全程截图 + `logcat.txt`）。下表的数字都是**量出来的**。

| 组 | 项 | 结果 |
|---|---|---|
| F1/F2 | targetSdk 35 / 无 `application-debuggable` | ✅ `versionCode=41 targetSdk=35`；grep debuggable 无输出 |
| C1 | 沉浸式（系统栏隐藏） | ✅ `vsysui=0x1706`（正是 `applyImmersive` 那 6 个标志）+ `Requested non-default-visibility types: statusBars navigationBars captionBar`；截图顶部 0–8 行零非背景像素 |
| C2 | 边缘上滑 → 临时系统栏 | ⚠️ 未能单独复现：手势导航下短滑（58px）无反应，长滑直接进桌面 / 通知栏 |
| C3 | 切后台再回来 → 沉浸式恢复 | ✅ 回前台后 `vsysui` 仍 `0x1706`；`revalidateTunnel: 探针通过，复用现有隧道` |
| C4 | 熄屏再亮 → 沉浸式 + 隧道保活 | ⚠️ 半通过，见**发现 3** |
| B1 | 会话头顶部 ~12px 压缩 | ✅ 顶部首个内容行 y=77 设备px = **20.5 CSS px**（不是 35px 那片）；窗口 `w384dp h832dp` |
| B2 | 右侧栏面板头不被状态条遮挡 | ✅ 面板首行 y=169 = **45.1 CSS px**，在挖孔带（0–34.1）之下 |
| B3 | 左抽屉内容不被状态栏盖住 | ✅ 首行 **62.9 CSS px** |
| B4 | 挖孔区域 | ⚠️ 见**发现 4**（几何重叠；物理孔未取证） |
| B5 | 滚到底最后一行不被手势条盖住 | ✅ 末行距屏底 8 CSS px；沉浸式下**不画**手势条 |
| A1 | `stty size` 与可见区一致 | ❌ **44 行 vs 可见 28.4 行** |
| A2 | 首行提示符不被压 | ✅ 提示符本身可见（首两行落在挖孔带里，见发现 4） |
| A3 | 末行不被导航栏/手势条盖住 | ⚠️ 终端自己的末行（y 2838–2904）在导航栏区（2940 起）之上 ✅；**附加键栏第二排落在导航栏区里**，手势条压在键标上 |
| A4 | `seq 1 100` + `clear` 不乱 | ✅ 清屏后首行干净、不叠字 |
| A5 | 键盘弹出/收起 → 行列数跟着变 | ❌ **不变**：`mInputShown` true/false 两种状态 `stty size` 都是 `44 42`，`TuiActivity` 窗口 frame 始终 `[0,0][1440,3120]` |
| A6 | 与 targetSdk 34 旧包对比 | ✅ 做了，**结论被它翻过来**（见 A/B 表） |
| D1 | 网页能开（冷启动） | ✅ `分支2 冷启动重连` → `autoFetchToken: SUCCESS` → `onPageFinished: ack=true` |
| D2 | 终端能连 | ✅ `xsj@rasp:~$` 彩色提示符 |
| D3 | 会话日志导出落盘 | – 手机端**无入口**：插件有意隐藏了会话头那枚「⋯」（§五），App 侧 `enqueueDownload` 因此不可达 |
| E3 | 前台一轮结束不打扰 | ✅ `一轮生成结束…前台=true` → `App 在前台，不发通知`（两次） |
| E1/E2 | 后台短退/长退仍收到通知 | ✅ **E2 通过**：退后台 **7 分 21 秒**（页面侧心跳早已停）后一轮结束 —— `DshNotifier: 已发任务完成通知：查看 dsh hand 项目`（17:14:53），`dumpsys notification` 里 id=2 / channel `dsh-turn-hi` / `AUTO_CANCEL` 在栏，用户侧确认**弹了横幅**；E1（<30s）未单独验 |

#### A/B：targetSdk 34 vs 35

装法：CI 两版 release 包同 versionCode 41、同签名，`adb install -r -d` 覆盖装，**数据保留**。

| 测量项（软键盘弹出时） | targetSdk 34 | targetSdk 35 |
|---|---|---|
| `stty size` | **45 × 42** | **44 × 42** |
| `TuiActivity` 窗口 frame | `[0,129][1440,3120]` | `[0,0][1440,3120]` |
| 附加键栏 a11y bounds | `y 1688–1875`（键盘上沿 1875） | `y 2933–3120`（键盘上沿 1874） |
| 终端首行 | y=154（状态栏带之下） | y=25（**进了状态栏/挖孔带**） |

**`stty size` 与可见区不一致两版都有** —— 既有缺陷，不是这次升出来的。
这次升 35 真正改掉的是**附加键栏的位置**。

#### 发现 1（本次升级引入）：软键盘一弹，附加键栏整条被盖住

34 上 ESC/TAB/CTRL/方向键浮在键盘上方（a11y `y 1688–1875`，贴着键盘上沿）；
35 上同一批节点跑到 `y 2933–3120`，而**键盘从 1874 开始盖** —— 整条看不见、也点不到。
两版节点数一样（各 7 个），所以变的是**位置**，不是键栏没建。
用户侧后果：打字时用不了 ESC / TAB / CTRL / 方向键。

> 根因见下方「2026-09-22 交叉验证」：**同一个包在 Android 13 上这条不出现**（附加键栏完整可见）。

#### 发现 2（既有，不是 35 引入）：PTY 不跟软键盘

清单里是 `adjustResize`，`mAttrs` 也是 `adjust=resize`，但 `mInputShown` 从 false 变 true
时窗口 frame 一动不动，`stty size` 也不变。终端 44 行（2904px），可见只有 28.4 行（键盘上沿 1874px）：
`seq 1 40` 之后**第 26 行往后连同提示符全在键盘底下**（`16-seq40.png`）。
`TuiActivity` 不消费任何 IME inset —— 与本节开头预警的「字符网格被盖住就是真的看不见」同一件事，
只是盖它的是键盘而不是系统栏。

> 根因见下方「2026-09-22 交叉验证」：**同一个包在 Android 13 上 PTY 精确跟随键盘**（39 → 21 行，
> 收缩量 = 键盘高度 981px），所以这条是 API 35+ 强制 edge-to-edge 的后果，不是行列计算写错了。

#### 发现 3：长熄屏后 dbclient 会消失（0.1.8 起一直没验的那条）

- 熄屏 **12s**：`mWakefulness=Dozing`，dbclient 仍在（1 个），回前台 `vsysui` 仍 `0x1706` ✅
  （这一档连 `onPause` 都没触发 —— 三星 AOD 下 Activity 没停）
- 熄屏 **60s**：**dbclient 归零**（应用进程还在、前台服务还在），锁屏 `showing=true`
- 解锁回前台：watchdog 自动重建 —— `dbclient tune #1` → `tunnel state: connected` →
  `ensureTunnel: 已建立 http://127.0.0.1:3080` → `rebuildTunnel: 同 origin → 不重载页面`，
  隧道不变量脚本 5/5 全绿

即**「前台服务保活」没保住子进程，但恢复路径是好的**（用户侧：回前台约 1s 后页面照常用）。
要复现「熄屏冻结」那条链，熄屏时长得 ≥60s。

#### 发现 4：终端首行进了挖孔带（35 起窗口从 y=0 开始）

34 上终端网格从 y=129 起（状态栏之下），35 上从 y=0 起 —— 第 0 行（0–66）与第 1 行（66–132）
落在系统声明的挖孔带（`insets=Rect(0,128,0,0)`，孔 `Rect(686,0 - 754,128)`）里。
宿主那条 mode 图标同理：a11y 实测 `[701,75][757,135]`，与挖孔矩形重叠 53×53 设备px。

> ⚠️ **系统给的是包围盒，不等于物理孔的可见范围**，改不改要由「真机看着挡没挡」定
> —— 本次没取到物理孔几何（adb 拿不到，截图里孔不是画出来的）。

#### 发现 5：右侧栏文件面板没有可用出口（与 rev 1.0.49–1.0.52 的探针同一条）

面板打开后 `文件 关闭 [33,165][416,277]`、`收起右侧边栏 [1308,165][1421,277]`（a11y 都标
`clickable=true`），但**实测点不动**：插件自己的点击追踪在 y=57 这条带上从 x=20 打到 x=364，
`at` 全是 `div._tabStrip_17p4l_156`（`atTop=35 atH=38`）—— **标签条压在按钮上面吃掉了这一笔**。
面板是全屏（`P3OORG_panel` 铺满 832px），App 头部那两个抽屉开关也在它下面：
打开文件面板后**没有任何可点的出口**，BACK 还会直接回连接屏（面板仍开着）。

**2026-09-22 追加（A13 交叉验证 + 出口穷举）**：

- 同一现象在 SM-G7810（Android 13，360 CSS px 宽）上**逐字复现**，命中的还是
  `div._tabStrip_17p4l_156`（`atTop=30 atH=38`；面板自己的标签行在 CSS `y 40–68`）→
  **与屏宽密度、与 API 级别都无关**。
- **出口穷举**（全部在 A13 真机实测）：

  | 尝试 | 结果 |
  |---|---|
  | 点 `文件 关闭` / `收起右侧边栏`（a11y 都 `clickable=true`） | ❌ 被标签条吃掉 |
  | `input keyevent 111`（ESC） | ❌ 无效 |
  | `input keycombination 113 30`（Ctrl+B）、`113 8`（Ctrl+H） | ❌ 无效 |
  | BACK | 回连接屏，**面板仍开着**；再进网页还是它 |
  | 断开连接 → 重新连接（整页重载） | ❌ **面板照旧**，重载前后截图**逐像素相同**（宿主把面板状态持久化了） |
  | App 内「诊断」视图 | 只有「关闭」，没有清页面状态的动作 |

  即：**打开右侧文件面板后 App 内没有任何恢复路径**，只剩清应用数据或宿主侧修。
- 因此 **B3（左抽屉）在 A13 上没能复测** —— App 头部那枚 `打开目录 [36,42][120,126]` 就在面板底下。
- ✅ **竖屏之外的出口：横屏**。转横屏后宿主把面板收成右侧一列，标签条不再压在上面，
  `收起右侧边栏` 落回面板自己手里 —— 点击追踪从 `div._tabStrip_17p4l_156` 变成
  `button.P3OORG_iconButton`（`panelLeft=500`），**点一下就关掉了**，转回竖屏面板保持关闭。
  即现阶段的应急出口是：**横屏 → 点收起 → 转回竖屏**（面板状态是宿主持久化的，重载/重连都不清）。

#### ✅ 已修（2026-09-22，插件 rev 1.0.53 → 1.0.58）

用户报「右侧边栏打开后无法关闭，里面的按钮都用不了」后重新取证，把上面那条**根因订正了**：

> 压住面板按钮的**不是宿主那条对话标签条**，而是**面板自己 DOM 里的一层**。

证据是新增的 `panelOwns` 位图（命中栈每一层「是否在 `[data-sidebar-right-panel]` 内」）：

```
点 CSS(340,54) 命中 button.P3OORG_iconButton   panelOwns=11110000
  0. button.P3OORG_iconButton      ← 修好后最上层就是它
```

修之前同一笔是 `div._tabStrip_17p4l_156` 在最上层、按钮在第 1 层 —— 而 `panelOwns` 显示
**前 4 层全在面板自己的 DOM 里**（`_tabStrip_` / `_surface_` / `_pane_` / `P3OORG_panelBody`），
所以此前按类名去关「面板外那条标签条」的做法（`open` 判对了、`peOff` 却恒为 0）根本打不中。

**现在的做法（不认类名）**：面板铺满视口时，在它顶部工具栏那条带子上取 3×4 个点，
用 `elementsFromPoint` 从最上层往下走，**第一个「面板内的可交互元素」（`button`/`a`/`[role]`/
`[tabindex]`）或面板根才算目标**，它上面的都算遮挡，逐个加 `pointer-events:none`（记在数组里，
面板收起后原样还回）。两条保险：页面根不碰；**目标控件的祖先不碰**。

⚠️ 中间踩过一个坑（rev 1.0.57 → 1.0.58）：一刀切会把 `_surface_` / `_pane_` / `P3OORG_panelBody`
这些**整块内容容器**一起关掉，实测点文件夹只命中 `div.P3OORG_panel`、文件列表整块失效。
补了一条带子过滤：**只关「整块落在面板顶部 `[top, top+84]` 之内」的薄层**（那条遮挡实测 30→68）。

真机结果（SM-G7810 / Android 13，同一台）：

| 动作 | 修之前命中的 | 修之后命中的 |
|---|---|---|
| 点 `收起右侧边栏` | `div._tabStrip_17p4l_156` | **`button.P3OORG_iconButton`** → 面板真的关掉 |
| 点 `文件` 标签的 ✕ | `div._tabStrip_17p4l_156` | **`button._tabClose_17p4l_314`** → 标签关掉（最后一个关掉时面板收起）|
| 点 `＋` 新标签页 | `div._tabStrip_17p4l_156` | **`button._addTab_17p4l_346`** |
| 点文件行（回归项） | `button.k-1LKG_row` ✓ | **`button.k-1LKG_row`** ✓ 没被误伤 |

遮挡层数从 5 降到 2（同一份自证日志：`{"open":true,"n":2,"at":[]}` —— 标完之后这些点已经
不再命中它们）。**横屏那条应急出口仍然有效**，但不再是唯一出路。

#### 附带修掉的两处诊断缺陷（同一天，都在插件里）

1. **`right-probe` 从来没发出来过**：`look()` 里写的是 `window.clearTimeout(timer)`，而 `timer`
   在该作用域**从未声明**（全文件只有 `runRowAction` 里那个同名局部变量）。`look()` 跑在
   MutationObserver / `setInterval` 回调里，ReferenceError 被静默吞掉 —— 于是「为这个问题专门
   写的探针」一次都没跑过，日志里当然什么都看不到。修好后三次采样正常（页面加载时
   `rect.left=360` = 面板元素本来就在、只是滑出屏外）。
2. **点击追踪补报命中栈**：`tap-trace` 现在带 `stack`（`elementsFromPoint` 的前 8 层，
   每层 class / 位置 / 尺寸 / z-index / pointer-events / position）、`peOff`（被让开的元素数）、
   `panelGeo`（面板 left/width/innerWidth/判定值）、`panelOwns`（每层是否在面板内）。
   「按钮点不动」这类问题从此一次点击就能定位，不用再猜。

#### 复现命令

```sh
D=192.168.0.175:38467
adb -s $D shell input keyevent 4                 # 回连接屏（隧道保留）
adb -s $D shell input tap 1054 2558              # 「打开终端」分段
adb -s $D shell input tap 720 2790               # 主按钮
adb -s $D shell input tap 720 1500               # 唤出软键盘
adb -s $D shell input text 'stty%ssize'; adb -s $D shell input keyevent 66
adb -s $D shell 'dumpsys window windows' | awk '/TuiActivity}/{f=1} f&&/Frames:/{print; exit}'
adb -s $D shell 'uiautomator dump /sdcard/ui.xml' && adb -s $D pull /sdcard/ui.xml .
```

#### 本次没验到的

- **E1**：后台短退（<30s）一轮结束 —— 只验了 E2 那条更难的（>6min、页面心跳已停）路
- **C2**：手势导航下「边缘上滑只出临时系统栏」这一档，没找到不误触的滑法
- **物理挖孔**：包围盒有了，物理孔可见范围取不到

### 2026-09-22 交叉验证：同一个包装在 Android 13 上（SM-G7810 / API 33）

发现 1、2 都指向同一句话「`TuiActivity` 不消费 IME inset」，但在 Android 16 上分不清是
**targetSdk 35 的强制 edge-to-edge** 还是**应用一直就没处理**。换一台 Android 13 装**同一个
APK**（同 versionCode 41 / targetSdk 35），如果缺陷消失，根因就只能是平台在 API 35+ 的强制行为。

装法：原机 0.1.9 / versionCode 36 / targetSdk 34 → `adb install -r -d ts35/app-release.apk`
→ 0.1.14 / versionCode 41 / targetSdk 35，**数据保留**（同一签名）。

| 测量项 | SM-S9280（A16 / API 36） | SM-G7810（A13 / API 33） |
|---|---|---|
| `stty size` 软键盘**收起** | 44 × 42 | **39 × 40** |
| `stty size` 软键盘**弹出** | 44 × 42（**不变**） | **21 × 40**（跟随） |
| 终端视图高度 IME↓ → IME↑ | 3120 → 3120（不变） | 2117 → 1136（**−981**） |
| 键盘高度（设备px） | 3120−1874 = 1246 | 2355−1374 = **981** |
| 附加键栏 a11y bounds（IME↑） | `y 2933–3120`（键盘上沿 1874 → 整条被盖） | `y 1224–1374`（键盘上沿 1374 → **完整可见**） |
| 附加键栏 a11y bounds（IME↓） | — | `y 2205–2355` |
| `TuiActivity` window frame | `[0,0][1440,3120]`（两态相同） | `[0,88][1080,2400]`（两态相同） |
| `mAppBounds` | 满屏 | `[0,88][1080,2355]`（挖孔 88 + 导航条 45 都排除） |
| 终端首行 | IME↑ 时 y=25（**进了挖孔带**） | y=107（在挖孔带之下） |
| 附加键第二行 vs 导航条带 | 落在手势条带里、手势柄压字 | 条带外（`mAppBounds` 已排除 45px），不压 |

#### 根因（现在可以下定论）

**同一个 APK 在 Android 13 上终端完全正常**，两处关键算术都是精确闭合的：

- 内容区 `mAppBounds` = 88→2355 = **2267px** = 终端视图 2117 + 附加键栏 150 ✅
- 键盘弹出后可见内容 = 88→1374 = **1286px** = 终端视图 1136 + 附加键栏 150 ✅
- 收缩量 2355−1374 = **981px = 键盘高度**，PTY 行数 39 → 21（981/53 = 18.5 ≈ 18 行差）✅

也就是说：**Android 13 上系统照旧替应用 resize（`adjust=resize` 生效），应用的行列计算本身是对的**；
Android 15+ 因为 targetSdk ≥ 35 被强制 edge-to-edge，系统不再替应用让位，而 `TuiActivity`
又不消费 `Type.ime()` inset —— 于是键盘**盖**在内容上，附加键栏被顶到屏幕底部（发现 1）、
PTY 保持全高（发现 2）。

推论：
1. 发现 1、2 **不是本次代码退化，是 API 35+ 的强制行为**，修法只有一个：终端自己
   `setDecorFitsSystemWindows(false)` + 消费 `WindowInsetsCompat.Type.ime()`（或改用
   `WindowInsetsAnimationCompat`）把 IME 高度算进终端视图高度，然后 `stty`/SIGWINCH 重新下发。
2. 发现 4（终端首行进挖孔带）同理：顶边也得由应用显式处理 —— Android 13 上窗口自己从 y=88 起，
   Android 16 上从 y=0 起，同一个包两种表现。
3. A3（附加键第二行落在导航条带、手势柄压字）也只在 Android 16 上出现。

#### 其它实测细节（Android 13）

- 字格 **53px 行距 / 27px 字宽**（1080 / 40 列 = 27 ✅）；换算 53/3.0 = **17.7dp**，与 SM-S9280 的
  66/3.75 = 17.6dp 一致 —— 字号没差，差的只是视图高度。
- 末列**没有**被切：整行亮像素 x 5→1076 < 1080。
- 终端**进入即自动弹键盘**（`mInputShown=true`，`mShowExplicitlyRequested=false` → 走的是
  `windowSoftInputMode` 而不是 `showSoftInput()`）。
- 附加键栏第二行在 IME 收起时 a11y bounds 全是 `[0,0][0,0]`（dump 伪影，**不是**点不到）：
  实测 `12345` → 点两次 `←` → 输 `Z` = **`123Z45`**，第二行按键正常工作。
- `⌨` 键（`[945,1224][1080,1374]`，IME↑ 时）可收起键盘；**BACK 在 `TuiActivity` 里直接回连接屏**
  （两台设备一致，键盘弹着也一样）。

#### 交叉验证的复现命令

```sh
D=192.168.0.186:40351
adb -s $D shell input tap 789 1964                 # 「打开终端」分段
adb -s $D shell input tap 540 2135                 # 主按钮（进入即带键盘）
adb -s $D shell input text 'stty%ssize'; adb -s $D shell input keyevent 66   # → 21 40
adb -s $D shell input tap 1012 1299                # ⌨ 收起键盘
adb -s $D shell input text 'stty%ssize'; adb -s $D shell input keyevent 66   # → 39 40
adb -s $D shell 'dumpsys window windows' | grep -m1 -A3 'Frames: parent=\[0,88\]'
```

#### 主界面在 Android 13 上的抽样（B1/B2 通过，发现 5 复现）

| 测量项 | SM-S9280（A16，384 CSS px 宽） | SM-G7810（A13，360 CSS px 宽） |
|---|---|---|
| WebView 视口 | 满屏 `3120` | `[0,0][1080,2267]`（沉浸式从 y=0 起，底部留 133px） |
| 会话头/标签条容器顶边 | 首个内容行 20.5 CSS px | **`[0,36][1080,216]` → 36 设备px = 12.0 CSS px** ✅ 正是判据要的「~12px 压缩」 |
| B3 左抽屉首个可见内容（logo 行） | 62.9 CSS px（挖孔带 0–34.1） | **57.7 CSS px**（挖孔带 0–29.3）—— 两者都在挖孔带之下约 **28.5 CSS px**，与屏宽无关 ✅ |
| 发现 5：面板出口 | 点不动，`at=div._tabStrip_17p4l_156`（`atTop=35 atH=38`） | **同样点不动**，同一元素（`atTop=30 atH=38`）；**横屏可关** |

Android 13 上的点击追踪原文（`adb logcat | grep 点击追踪`）：

```
x:340 y:54 inPanel:true panelTop:0 panelLeft:0
  at:"div._tabStrip_17p4l_156" atTop:30 atH:38 pe:"auto"     ← 点「收起右侧边栏」
x:60  y:54 inPanel:true panelTop:0 panelLeft:0
  at:"div._tabStrip_17p4l_156" atTop:30 atH:38 pe:"auto"     ← 点「文件 关闭」
```

面板自己的标签行在 CSS `y 40–68`，宿主标签条在 CSS `y 30–68` —— **整段重叠**，两次点击都进了标签条，
两颗按钮（a11y 都标 `clickable=true`）点完面板纹丝不动。两种屏宽、两个 Android 大版本都一样，
所以发现 5 **与密度、与 API 级别都无关**，是宿主标签条压在面板控制之上。

### 2026-09-22 修复：终端自己消费 inset（发现 1/2/4 一起消失）

根因就是上一节那句：**Android 15 起 targetSdk ≥ 35 强制 edge-to-edge，系统不再替应用让位**。
所以修法不是「让系统回来」，而是终端自己把内容区算出来 —— `TuiActivity.applyInsetsHandling()`：

- `WindowCompat.setDecorFitsSystemWindows(window, false)`，**必须在 `setContentView` 之前**调用；
  只对 API ≥ 30 生效（那以下 `adjustResize` 本来有效，而且没有 `WindowInsets.Type`）。
- 在根 View 上消费 inset：**顶边** = `systemBars | displayCutout` 的 top，**底边** = `max(systemBars.bottom, ime.bottom)`，
  用 padding 收缩整列，然后返回 `CONSUMED` —— 子 View 不再各让一次。
- `TerminalView` 在 `onSizeChanged` 里重算行列并给远端发 SIGWINCH，所以 PTY 跟着键盘走
  （与 Android 13 上系统替我们 resize 时**同一条路**）。
- 顶边取并集而不是只取状态栏，是因为两台机器窗口位置不同：Android 13 上窗口本来就在挖孔带之下
  （窗口内 cutout inset = 0，不会重复让位），Android 16 上窗口盖住挖孔（这时它才是 128）。
- 顺带加了 `insets:` / `layout:` 两条诊断日志 —— 真机取证不用再靠 a11y 反推。

#### 修复前 → 修复后（SM-S9280 / Android 16 / API 36，同一 targetSdk 35）

| 测量项 | 修复前 | 修复后 |
|---|---|---|
| 附加键栏（键盘**弹出**） | `y2933–3120`（键盘上沿 1874，整条被盖） | **`y1688–1875`**（贴着键盘上沿 1875）✅ 发现 1 |
| `stty size` 键盘收起 / 弹出 | `44 42` / `44 42`（不动） | **`41 42` / `23 42`**（跟随）✅ 发现 2 |
| 终端视图顶 `termTop` | 0（落在 128px 挖孔带里） | **128** ✅ 发现 4 |
| 终端首行 | y=25 | **y=151** |
| 附加键栏（键盘**收起**） | `y2933–3120`（在手势条带里、手势柄压字） | **`y2877–3064`**（让开 56px 导航条带）✅ A3 |

机内诊断原文（`adb logcat | grep -aE "insets: padTop|layout: root="`）：

```
insets: padTop=128 padBottom=0    (bars=128/0  cutout=128 ime=0)
insets: padTop=128 padBottom=56   (bars=128/56 cutout=128 ime=0)
insets: padTop=128 padBottom=1245 (bars=128/56 cutout=128 ime=1245)
layout: root=1440x3120 pad=128/1245 termTop=128 termH=1560 extraKeysH=187   → 1560/66 = 23.6 → 23 行
layout: root=1440x3120 pad=128/56   termTop=128 termH=2749 extraKeysH=187   → 2749/66 = 41.6 → 41 行
```

#### 无回归（SM-G7810 / Android 13 / API 33，同一个包）

| 测量项 | 修复前 | 修复后 |
|---|---|---|
| `padTop` / `cutout` | — | **`0` / `0`**（窗口本来就在挖孔带之下，没重复让位）|
| `termTop` | 88 | **88** |
| `termH` 键盘收起 / 弹出 | 2117 / 1136 | **2117 / 1136** |
| `stty size` 收起 / 弹出 | `39 40` / `21 40` | **`39 40` / `21 40`** |
| 附加键栏 a11y bounds（键盘弹出） | ESC `[0,1224][135,1299]`、CTRL `[135,1299][270,1374]` | **逐字节相同** |
| 横屏（新代码路径） | — | 窗口自身让开左侧挖孔（root 2312 宽、屏幕起点 x=88），键栏 `y291–441` 贴键盘上沿 441，`stty` = **`5 85`**（291/53 = 5.5 → 5 行；2312/27 = 85.6 → 85 列）|

**Android 13 上逐像素不变，Android 15+ 上三条缺陷一起消失。** 取证包 = CI run `35714155240`（head `3cd3a17`，
versionCode 仍是 41 —— 版本号按本项目惯例留给单独的 `chore(release)` 提交）。

#### 修复验证的复现命令

```sh
D=192.168.0.186:40351            # Android 13：无回归
adb -s $D shell input tap 540 2135                       # 主按钮进终端（进入即带键盘）
adb -s $D logcat -d | grep -aE "insets: padTop|layout: root="   # 直接读内容区与键盘 inset
adb -s $D shell input text 'stty%ssize'; adb -s $D shell input keyevent 66
adb -s $D shell input tap 1012 1299                      # ⌨ 收键盘，再量一次
```

> ⚠️ 取证时若**终端开着**，`ps` 里会有**两个** `libdbclient.so`：一个 `-q -N … -L 127.0.0.1:3080`
> （隧道），一个 `-y -t`（终端会话）。`scripts/device-tunnel-verify.mjs` 的「dbclient 进程只有 1 个」
> 会把后者也算进去而报红 —— **那不是泄漏**，退出终端即恢复 1 个。

### 2026-09-22 会话行动作按钮「点谁都作用到最后一行」（插件 rev 1.0.59，已修）

用户报「会话的归档/分支/修改按钮逻辑有问题」。真机复现（设备 1 / SM-S9280）：
点**第一行**「查看 dsh hand 项目」的「重命名」，弹出来的却是**第三行**
「光刻机光罩台1330Hz共振研究」—— 动作对了，**会话错了**。

根因是 `injectRowActions`（把宿主 ⋯ 菜单里的动作摊平成行内按钮那一段）的注入循环：

```js
for (var i = 0; i < rows.length; i++) {
  var row = rows[i];                                  // var → 函数作用域
  btn.addEventListener("click", (function (idx) {     // 只绑了 idx
    return function (ev) { runRowAction(row, idx); };  // row 恒等于最后一行
  })(k));
}
```

`row` 是 `var`、被所有行的按钮**共享**，循环结束后指向最后一行 —— 于是每一行的
归档/分叉/重命名都会作用到列表最后那个会话。改成把 `rowEl` 与 `idx` 一起绑进闭包：

```js
})(row, k)   // 并把形参改成 (rowEl, idx)
```

真机验证（设备 1）：点第一行「重命名」→ 对话框里是 **`查看 dsh hand 项目`**（修前是第三行）；
点第一行「归档」→ 从列表消失的正是第一行那个会话、第三行还在。

> 顺带扫了全文件同类写法（循环里 `addEventListener` 捕获 `var` 循环变量），只有这一处是真问题
> （另一处是 `report("load")`，不引用循环变量）。

> ⚠️ 宿主的归档是**幂等添加、没有取消接口**（`dsh-workspace`：`if (archivedSessionIds.includes(id)) return`，
> API 侧也是 `if (!includes) push`）。真机验证归档那一步把当前会话archived 掉了，
> 只能改状态文件撤：`~/.dsh/storages/workspace.json` 的 `global.archivedSessionIds` 删掉该 id
> （**注意**同一 id 在 `tables.workspaces.*.sessionIds` 里还有一份，那是工作区顺序，**不能删**），
> 且服务端把状态缓存在内存里 —— 改动要**下次重启 harness** 才生效。

### 2026-09-22 键盘弹出时顶部标题被顶出屏幕（插件 rev 1.0.60，已修）

用户报「会话页面键盘弹出时上面标题看不见」。真机取证（设备2 / SM-G7810 / Android 13）：

| 测量项 | 键盘收起 | 键盘弹出（`mInputShown=true`）|
|---|---|---|
| 会话头（`打开目录` / 会话名 / `创造模式`）| y 42–126 | **整条从可见树里消失** |
| `对话` / `轨迹` | y 138–213 | 同上 |
| 正文节点 `深度求索中…` | y 1872 | y 846 |
| 输入框 `EditText` | y 2043 | y 1017 |
| 按钮行 | y 2187 | y 1161 |

即键盘一弹**整页上滚 1026px —— 正好是键盘高度**，顶部那条被等比顶出屏幕。
根因：宿主把会话头放在**滚动流**里（`header.wSkVaW_header` 是 `position: relative`，不是 sticky），
浏览器把聚焦的输入框滚进视野时标题跟着上去了。

修法（插件 CSS，跟着已有的窄屏表头规则走，不新增选择器）：

```css
[data-handheld="frame"] [data-phase] header:has([class*="_titleRow"]) {
  position: sticky !important;
  top: 0 !important;
  z-index: 6 !important;
  background: var(--dsw-alias-bg-base, #151517) !important;
}
```

背景必须**不透明**，否则正文会从标题底下透出来（实测底色 `#151517`，与宿主该 token 的暗色值一致）；
`z-index: 6` 压住正文，但低于左抽屉与右侧栏面板的 `z-index: 40` —— 那两个仍然正常盖住表头。

真机验证（同一台，修好后）：键盘弹着时 `打开目录` / 会话名 / `创造模式` 仍在 **y 42**、
`对话/轨迹` 仍在 **y 138**，与键盘收起时**逐像素一致**；正文照旧从下面滚过，截图确认无透出。

#### 追记：修这条时按下了葫芦起了瓢（插件 rev 1.0.60 → 1.0.61 → 1.0.62）

三版都在真机上量过，值得记下来 —— 它们暴露的是同一个病根：

| 版本 | 做法 | 真机结果（键盘弹着，键盘上沿 y=1374）|
|---|---|---|
| 1.0.59 | 无 | 整页上滚 **1026px = 键盘高度** → 标题被顶出屏幕 ✗ |
| 1.0.60 | 只给会话头加 `position: sticky` | 上滚只有 498px → 标题在了 ✓，但 composer 停在键盘底下 ✗（四个节点全是 `[x,1374][x,1374]`，高度 0 = 被钳在可视边界外）|
| 1.0.61 | 再补 `scrollIntoView({block:"end"})` | 文档被滚够 1026px → composer 可见 ✓，**表头又被带走** ✗ —— sticky 只在内层滚动容器里生效，滚文档它跟着走 |
| 1.0.62 | 外壳高度绑视觉视口 + 禁文档级滚动 | 表头仍在 **y42 / y138**、composer 在 **y1017–1125** —— 两项同时成立 ✓✓ |

**病根**：键盘弹起后页面仍按整屏高度布局，composer 落在可视区之外，只能靠「滚文档」去够 ——
而滚文档必然带走 sticky 表头。所以两个症状是同一个原因的两面，单修哪一面都会把另一面弄坏。

**1.0.62 的修法**：

```
JS ：visualViewport.resize / scroll 时写 --dsh-handheld-vh = round(visualViewport.height)
CSS：html[data-dsh-cover], html[data-dsh-cover] body { height: var(--dsh-handheld-vh, 100vh); overflow: hidden }
     html[data-dsh-cover] [class*="_frame"]:has([data-phase]) { height: var(--dsh-handheld-vh, 100vh) }
```

键盘弹起 → 页面按**可见高度**重排 → composer 自然落在底部 ✓、消息列表自己滚 ✓、
表头 sticky 在容器内钉住 ✓，三者不再互相打架。

### 2026-09-23 左右侧边栏不再退避状态栏（插件 rev 1.0.63，已修）

用户要求：「左右侧边栏有状态栏退避，要修改成会话页面一样全屏显示」。

三处 `env(safe-area-inset-top)` 都在**插件自己的 CSS** 里，其中两处正是两个侧边栏：

| 位置 | 选择器 | 改前 | 改后 |
|---|---|---|---|
| 左抽屉 | `[data-handheld="frame"] > [class*="_sidebarCol"]` | `padding-top: env(safe-area-inset-top)` | `padding-top: 12px` |
| 右面板 | `[data-sidebar-right-panel="fullscreen"]` | 同上 | `padding-top: 12px` |

会话页那条早被压到 12px（`[class*="_frame"]:has([data-phase]) { padding-top: 12px }`），
所以侧栏比它多退了 `safe-area − 12px` 那一截。底部**照旧保留** `env(safe-area-inset-bottom)`
（手势条不该被内容压住）。

⚠️ 右面板那条安全区有历史包袱：它原本是为修「面板头落在系统吃触摸的带子（约 0~32 CSS px）
里、最顶部点不动」才加上的（见第 8 节）。这次改成 12px 后必须复验 —— 真机结果（设备 1 /
SM-S9280，safe-area 35px）：

| 测量项 | 改前 | 改后 | 复验 |
|---|---|---|---|
| 左抽屉 `收起侧边栏` | y210（CSS 56）| **y123（CSS 33）** | 点一下抽屉正常收起 ✓ |
| 右面板 `收起右侧边栏` | y210（CSS 56）| **y78（CSS 21）** | 点一下命中 `button.P3OORG_iconButton`、面板正常收起 ✓ |

即：面板头虽然升到了 CSS 21–51（按钮中心约 y36，离那条 0~32 的带子很近），
**仍然点得到** —— 那条带子的边界比注释里记的更靠上，而且第 7 节那套「让开遮挡」的逻辑
（`peOff=4`）也在同一时刻生效。若日后换机型出现点不动，把这两处的 12px 调到约 20px 即可。

---

## 十、交互逻辑审核与优化（2026-10-08）

一次系统走查：连接屏状态机、BACK 阶梯、生命周期三分支、多主机、通知、错误覆盖层、
文件选择、权限、外链、IME。**逐条都读了代码**，不是凭印象。修完的记结果，未做的记原因。

### 已修（每条都有代码注释与提交）

| # | 现象 | 根因 | 修法 |
|---|---|---|---|
| A1 | 重连失败但旧隧道还活着时：顶部红字「连不上你的电脑」，主按钮却是**可点**的「打开 dsh 网页」 | 文案分支里 `connectFailed` 排在 `tunneled` 前面 | **隧道事实优先**：`tunneled` 成立标题就是「已连上电脑」，失败原因降级为状态条一行说明 |
| A2 | 连接屏按 BACK **恒为退到后台** —— 表单展开时也没法用 BACK 收起表单 | `screen == CONNECT` 分支没细分表单状态 | `formOpen && !connecting` → 收起表单（复用「收起」那套路径）；连接中不收 |
| A3 | 在网页上隧道死掉，**App 内零提示**（状态条画在连接屏上；唯一信号是通知栏少一条） | `onTunnelAliveChanged` 只更新连接屏控件 | 网页态浮出**顶部横幅**「连接已断开，点这里回连接屏」（一行高、不遮挡、不注入页面），由 `refreshTunnelBanner()` 唯一驱动 |
| B1 | 切主机**没有连接中保护**（别处都有）→ 作废在飞拨号 + 状态条与引导行来回跳 | 主机下拉漏了 `CONNECTING && !connectFailed` 判据 | 用**同一判据**拒绝 + 提示 + 下拉视觉回退 |
| B2 | 切主机后靠固定 **700ms 魔法延时**等隧道拆完 | 用延时代替事实 | `waitTunnelReleasedThen(2000)` 轮询 `liveTunnel() == null`；超时也继续但写日志 |
| C1 | 回合完成通知恒为「回到 App 看结果」，**说不出是哪个会话** | 会话名原先由注入层提供 | 事件流增订 `api-session/added`，`pickSessionName()` 取名并缓存；取不到退回「会话 …后6位」 |
| C2 | 外链打不开时用户看不到（只写日志） | `openExternally` 失败无 UI 反馈 | 失败弹 Toast（点链接时用户在网页上，状态条看不见） |
| D1 | `<input capture>`（拍照）被忽略 → 打开的是文档选择器 | `isCaptureEnabled()` 未用 | 相机 + FileProvider（只暴露 `cache/capture/`），无相机 App 回退文档选择器 |
| E1 | A1/A2/B1 这类「多事实 → 一个动作」的判据散在三处 UI 里 | —— | 抽 `ConnectDecisions`（纯函数）+ `connectFacts()` 唯一取法 + 10 个单测 |

### 结论：这三处最容易再犯

A1/A2/B1 是同一类错误 —— **同一个事实在多个地方各判一遍**，改一处漏一处（B1 就是这么漏的）。
现在判据集中在 `ConnectDecisions`，并进了 CI 的 `test` job；以后加交互先看那里有没有该加的判据。

### 待真机复验（设备可用后）

A1 构造失败态看标题 · A2 BACK 收表单 · A3 杀掉隧道看横幅 · B1 连接中切主机 ·
C1 两个会话先后跑完看通知能否区分 · D1 构造 `capture` 页面看是否打开相机。

> C1 的日志探针已就位：真机日志里会出现 `会话摘要：{...}`；若同时出现
> `会话名：<id> → <name>` 说明 summary 里有名字，否则走计划里的第二步
> （用 WebView 的 cookie 走隧道取会话列表）。

---

## 十一、Web UI 改动：恢复适配层（纯注入版，2026-10-08）

用户：「把 web ui 也改一下吧」+「还是用注入」。

### 为什么旧版会失效（这次查清的机制）

旧版由 `mobile-bootstrap.js` 往 `window.__DSH_BOOT__` 补一条**插件条目**，让宿主引导
循环去 create 它。dsh **0.1.7-rc.2** 起，客户端加载器按**服务端清单**回收这类条目
（`tearDownEntryFiber` + `removeOwnedStyles`）→ 适配层在真机上被拆掉，只能靠看门狗
一轮轮自愈（真机日志 `heals:1` 就是那一轮）。

### 这一版：不注册插件

| | 旧版 | 现在 |
|---|---|---|
| 进入方式 | 补 `__DSH_BOOT__` 条目 → 宿主 create | App 在 document-start **直接注入** |
| 插件条目 | 有（会被回收） | **无** —— 加载器没有东西可回收 |
| 样式归属 | `data-plugin`（会被 `removeOwnedStyles` 删） | **不带**该属性 |
| 插件上下文 | `ctx` 由宿主给 | **ctx 桩**：`effect(fn)` 立即执行、`get()` 返回 undefined、`slots`/`layout` 为 null |
| 浮层（浮动入口 + 遮罩） | 走 `slots.inject("shell.overlay")` | **不再渲染** —— 宿主 0.2.0 自己就有侧栏开关，那层浮层是多余的 |
| 会话列表刷新 / 重连 | 调宿主服务 | 退化为 no-op（层里每处都有守卫） |

移植策略是**给桩而不是外科式删代码**：2782 行里其余部分一个字不动，风险最低。

### 宿主契约已对着 0.2.0-rc.2 复核

`node scripts/check-mobile-hooks.mjs`（完整模式，需本机装 dsh）：

```
适配契约完好：12 个 dsh 钩子 + 48 个类名后缀全部存在 ✓
```

契约文件 `verifiedAgainst` 已更新为 `0.2.0-rc.2 / 2026-10-08`。CI 的 `test` job 增加
`--contract` 一步（完整检查需要 dsh，CI 里没有）。

### 金丝雀的三条新不变量

旧的「插件 id 一致」「占位符可替换」守的是**已删掉的机制**。换成：

1. 适配层**不含**插件注册机制（`__ModuleLoader__` / `__DSH_BOOT__` / `module.exports` /
   `exports.apply`）—— 谁写回来谁红；
2. 适配层样式**不带 `data-plugin`**；
3. 引导脚本**不含占位符**（App 逐字读入）。

检查只看代码、忽略注释。

### 待真机复验

层的视觉结果（留白 / 头部 / 输入区 / 统计行 / 命中区）逐项截图对比；层自证日志
（`注入时序` / `JS 开销`）应与旧版量级一致。**设备仍需端口。**

---

## 十二、重新设计注入：钩子 + 修复集 + 运行器（2026-10-08）

用户：「重新设计注入」。上一节是把旧巨石恢复成纯注入版（能跑，但结构是旧的）。

### 旧巨石的四类设计债（量出来的）

层 121.7 KB / 2811 行里：注释 40 KB（32%）、CSS 33 KB、**去插件化后真死的功能 ~26 KB**
（原生桥 17 KB、服务复健 5.8 KB、外壳浮层、会话头 slot 按钮）、**一次性诊断 ~20 KB**
（手指档体检/右侧栏探针/点击追踪/布局与环境诊断）、自愈看门狗 5.8 KB（为「会被拆」而生）。
真正在干活的只有 CSS 与 5 条修复。

### 新结构

```
assets/plugins/handheld/
  bootstrap.js   document-start 补 viewport-fit=cover（唯一职责）
  hooks.js       宿主 DOM 钩子的**唯一出处**（契约金丝雀从这里生成）
  styles.css     全部 CSS（从旧层原样抽出；注释只在仓库里给人看，注入前剥掉）
  diag.js        自证与开销 —— **默认关闭**，关闭时全是零成本替身
  fixes.js       修复集：{id, why, needs:[钩子名], body}
  runner.js      挂样式 / 观察 DOM / 按需应用 / 单条隔离 / 轻量自愈
```

| 指标 | 旧（恢复版） | 新 |
|---|---|---|
| 注入总量 | 159.9 KB | **77.5 KB**（其中 CSS 注释 34 KB 注入前剥掉 → 实际 ~43 KB） |
| JS | ~110 KB | **28.9 KB** |
| 契约钩子 | 12 个 dsh 钩子 + 48 个类名后缀 | **4 + 9** |
| 死代码 | 有（靠 ctx 桩静默 no-op） | 无（真删） |
| 诊断开销 | 每次加载都跑 | 默认零 |

### 三条设计原则

1. **修复即数据**：每条修复只声明「我要哪些钩子」+「拿到之后做什么」，互不干扰、幂等；
   runner 在钩子齐了之后调用，单条抛异常只隔离它自己。
2. **钩子唯一出处**：`hooks.js` 是唯一写选择器的地方，契约从它生成 —— 不再人肉同步。
3. **诊断默认关**：一次性诊断（手指档体检等）**不进新层**（结论已在归档文档里），
   只留注入时序与开销计数，且要 `window.__dshHandheldDiag = true` 才启用。

### 有意丢掉的三条（不是遗漏）

- **外壳浮层（遮罩 + 浮动入口）**：走 `slots.inject`；宿主 0.2.0 自己就有侧栏开关
  `button[class*="_toggle"]`，那层浮层是多余的（也是用户当初不喜欢的悬浮按钮）；
- **会话头的目录按钮**：同上，slot 版按钮随 fiber 死，宿主自己有；
- **「连接 / 会话列表」复健**：调宿主 `connection`/`sessions` 服务，纯注入拿不到；
- **任务完成 / 需要你选择 → 通知 App**：App 已改用事件流（`api-session/*`），桥已删。

### 金丝雀的两处改进

- 扫描新目录的**全部**文件（修复体里也有内联选择器，一样进契约）；
- 提取前**剥注释**（注释里解释「不能用 data-plugin」「示例 `_xxx`」，那些不是依赖）；
- 新增 `--force-update-contract`：结构性重写时显式重写契约（默认仍要求 0 失败，
  防「层坏了却把契约改小」这种自欺）。

对着本机 dsh **0.2.0-rc.2**：`适配契约完好：4 个 dsh 钩子 + 9 个类名后缀全部存在 ✓`

---

## 十三、用虚拟环境验证交互（headless Chromium + **file:// fixture**，2026-10-08）

### 是什么

`scripts/ui-verify.mjs`（零依赖：自带极简 CDP 客户端）在**真实宿主 CSS** 上跑一份
**fixture 页面**，按**与 App 完全相同的顺序**注入 `assets/plugins/handheld/` 那 6 段，
然后断言**交互**而不只是"看起来对"。10 条断言：

| # | 断言 |
|---|---|
| V1 | 注入确实发生（hooks/fixes/css 都在，且生产路径不带诊断） |
| V1b | 生产路径不带诊断 |
| V2 | `[data-handheld="frame"]` + `<html class="dsh-handheld-mobile">` |
| V3 | 样式生效（与不注入的基线 A/B 比几何） |
| V4 | `--dsh-handheld-vh` 与 `visualViewport.height` 一致 |
| V5 | 键盘弹起 → `scrollIntoView` 被调用（页面侧 spy） |
| V6 | 右侧栏工具栏**真的点得到**（`elementFromPoint` 命中面板自身） |
| **V6b** | **负对照**：不注入时同一条带子**点不到** —— 否则 V6 是自证 |
| V7 | 无横向溢出 |
| V8 | 桌面档下**整层不生效** |

用法（不需要 dsh 在跑、不需要 token、不需要网络）：

```sh
node scripts/ui-verify.mjs            # 产出截图 + report.json 到 ~/dsh-verify/ui-verify-<时间>
```

**fixture 的真实性从哪来**：class 名与宿主 CSS **从已安装的 dsh 产物里读**
（`node_modules/@deepseek-ai/dsh-client-…/lib/client.js`，与 `check-mobile-hooks.mjs` 同一套定位），
当前抽出 51 个包 / 97 段 / 265 KB CSS；DOM 按适配层钩子需要的最小嵌套手工搭。
**fixture 是模型**：几何、层叠、命中测试可信，**视觉不可信**（最终判据仍是真机截图）。

### 为什么是 `file://` 而不是真实 dsh 页面

这台机器上 **chromium 无法渲染 http 页面**：`Page.navigate` 到任何 `http://`
（哪怕一个平凡的本地 python 服务）都卡在**创建渲染进程之前**，而 `file://` 与 `data:` 正常。
这不是新发现 —— 仓库里被归档的两个实验脚本（`css-lab.mjs` / `composer-stats-lab.mjs`）
的注释里写着同一件事，它们当年也是用 **file:// fixture** 跑的：

> 沙箱里 Chromium 发不出 HTTP，所以页面是 file:// 的 fixture（真实 class 名 + 真实 CSS）。

**排除过的假设**（都不是原因）：

| 假设 | 实测 | 结论 |
|---|---|---|
| DSH 文件策略 / 沙箱 | `Seccomp: 0`、无 `LD_PRELOAD`、AppArmor `enabled: N`、`ulimit -u=64696`、无 cgroup pids 上限 | ✗ 排除 |
| 地址 / 解析 | `curl` 与 `node fetch` 到 `127.0.0.1:3080` 均 401；`ss` 确认监听 | ✗ 排除 |
| 16K 页内核（Pi 5 默认 `PAGESIZE=16384`） | 装了**树莓派基金会自己**的 `chromium 1:154.0.8037.92-1~deb13u1+rpt1` → 症状一字不差 | ✗ 推翻 |
| **内核版本回归**（09-27 由 6.18.39 升到 6.18.50） | **真回退到 6.18.39 重启验证** → 仍然卡死 | ✗ **排除** |
| headless 专属 / 共享内存路径 | `xvfb-run` 有头模式、去掉 `--disable-dev-shm-usage` → 同样卡死 | ✗ 排除 |
| 渲染器本身 | `data:`/`about:blank` 正常渲染、`Runtime.evaluate` 正常 | 渲染器没问题 |

**精确症状**（netlog 地面真相）：网络层是**成功**的 ——

```
TCP_CONNECT {"address_list": ["127.0.0.1:18099"]}
SOCKET_BYTES_SENT 27 次 / SOCKET_BYTES_RECEIVED 70 次
URL_REQUEST_DELEGATE_RESPONSE_STARTED / URL_REQUEST_JOB_BYTES_READ
```

但发起 http 导航后**渲染进程根本没被创建**（12 秒采样 6 次 `renderer=0`），
浏览器进程与网络服务进程**双双空闲** → 卡点在「导航请求 → 创建渲染进程」之间。
两个 chromium 构建 × 约 16 组开关 × headless/有头，症状一字不差；**机制未定位**。

> 副作用：诊断时装了系统包 `chromium`（`+rpt1`）与 `xvfb`，不需要可
> `sudo apt-get remove chromium xvfb`。内核回退**配置已还原**（`config.txt` 里的
> `kernel=kernel_61839.img` 已删除，下次重启回到默认内核），备份
> `config.txt.bak-20261008` 与 `kernel_2712.img.61850.bak` 仍在 `/boot/firmware/`。

### 它当场抓到的一个真缺陷（这就是它的价值）

第一次跑，10 条里红了 6 条。根因在**层自己**：

```
TypeError: Cannot read properties of null (reading 'appendChild')
  at injectStyles (<anonymous>:37:49)
```

`runner.js` 在 **document-start** 执行时，`document.head` 与 `document.documentElement`
**都还是 null**（Chromium 的 `addScriptToEvaluateOnNewDocument` 早于解析器建 `<html>`；
Android 的 `addDocumentStartJavaScript` 时机由版本决定，同样不保证）。旧写法
`(document.head || document.documentElement).appendChild(...)` 直接抛异常 →
**整个 runner 死掉** → 样式与四条修复**全部静默失效**，而且因为诊断默认关闭，
真机上只会表现为"适配层没生效"，没有任何报错。

修法：DOM 未就绪时**不抛**、返回 false 由下一轮 sweep 重试；`MutationObserver` 同样延后到
`documentElement` 可用时再挂；并补 `DOMContentLoaded` 兜底。诊断日志现在能看到这条自愈路径：

```
[handheld] 样式：DOM 尚未就绪，等下一轮
…
[handheld] 样式：已挂载 14718 字符
```

**反向验证**（证明 harness 有回归价值）：把上面的修法**故意还原**成 bug 版 → 10 条里
**6 条红**（V1/V2/V3/V4/V5/V6）；改回修复版 → **10 条全绿**。

### 顺手补的一条设计缺口：手机档门（V8）

层的样式表本来就只在 `(max-width:1023px) and (pointer:coarse)` 下生效，但 **JS 侧**
（打标记、写 `--vh`、跑修复）原先没有同样的条件 —— 在桌面浏览器上会做一堆
**没有样式配合**的徒劳改动。现在 `runner.js` 用同一个媒体查询做门，
`matchMedia` 取不到时按手机处理（App 里永远是手机，宁可多做事也不要静默不做事），
并在 `resize` 时重新评估（转屏）。

### 仍然做了的（不依赖浏览器，已进 CI）

`scripts/check-injection-parity.mjs`：比对 **App 的 Kotlin 注入列表** ↔ **harness 的
`SEGMENTS`**（顺序 + 内容 + 文件存在 + 样式两边都读）。harness 自己**不进 CI**
（需要本机装 dsh 才有真实 CSS 可抽）。

### 这套验证**不能**替代的

- 真实 Android WebView 的渲染差异（本机是 Debian chromium 154 / Playwright chromium）；
- 真实 dsh 页面的完整 DOM（fixture 是模型）；
- 真实软键盘与 IME（V5 只证明监听与滚动调用被触发）；
- 真实手指的命中半径（V6 用 `elementFromPoint` 近似）；
- App 侧与隧道相关的一切（权限/外链/通知/多主机）—— 仍需真机。

---

## 十四、重新设计注入（第二轮）：抢时机 / 两段式 / 自证信标 / 断言进 CI（2026-10-08）

用户：「重新设计注入」。这一轮不是改结构（上一轮已经把层拆成 hooks/styles/fixes/runner/diag ✓），
而是修**三个实测出来的接缝**，全部有证据。

### 起因：一次静默失效

上一轮的重设计刚落地，`scripts/ui-verify.mjs`（当时还是 http 版）第一次跑就红了 6 条。
根因在层自己：

```
TypeError: Cannot read properties of null (reading 'appendChild')
  at injectStyles
```

`document-start` 时 `document.head` 与 `document.documentElement` **都还是 null**，
而 `injectStyles` 顶层直接 append → 抛 → **整个 runner 死掉** → 样式与四条修复全不生效。
**而真机上只会表现为「适配层没生效」**，与「样式本来就没写好」无法区分。

更糟的是**连一行日志都没有**：层的诊断走 `console.log`，而 App 的 `onConsoleMessage`
**只收 WARNING 及以上**（`MainActivity` 里写着理由：dsh 页面 console 很密，全记会淹掉有用的
那几条）→ 连接屏右上「诊断」页里看不到层的一个字。

### 四个接缝

**接缝 1：document-start 只允许"定义"** —— 新增 `boot.js`：
`window.__dshHandheldBoot(fn)` 注册任务，用 `MutationObserver` 盯 `document`
（`document` 对象在 document-start 就存在，`documentElement` 才是 null 的那个），
**`<html>` 一被创建就执行** —— 在解析期、在宿主页面自己的脚本之前；observer 首次成功后
**立刻断开**（不做常驻观察者，不跟宿主 SPA 的每次 mutation 起舞）。
`bootstrap.js`（viewport 补丁）也改成这条路：补丁必须赶在宿主那条 meta **之前**，
而 `DOMContentLoaded` 已经晚了 —— 它现在还带一个只盯到成功为止的短命 observer（`<head>` 比 `<html>` 晚一步）。
信标里 `dom=early` 就是这条的实测结果。

**接缝 2：呈现型工作统一在 boot 之后** —— `runner.js` 顶层只注册，挂样式/打标记/跑修复/观察
全部进 boot 任务；`injectStyles` 即使被提前调用也只返回 false、不抛。于是那次事故的形态
**在结构上不可能再发生**（而不是靠每个调用点自觉判空）。

**接缝 3：自证信标** —— 每次加载产出一行状态，两条通道互补：

| 通道 | 内容 | 谁读 |
|---|---|---|
| `console.warn("[handheld] …")` | `ok styles=ok(14.4KB) fixes=4/4 mobile=yes dom=early cover=early:ok cost=61.7ms` | App 的 `onConsoleMessage`（**WARNING 级**才能穿过现有门槛 ✓）→ `DiagLog` → 诊断页 |
| `<html data-handheld-status="…">`（紧凑 JSON） | 同上，机读 | 诊断页那一行、harness、将来任何脚本 |

失败时写 `FAILED stage=fix:harness-boom err=harness-boom fixes=4/5 pending=[…]`。
信标只在**签名变化或失败**时发 warn（不淹诊断页），且自身绝不抛。

**接缝 4：断言进 CI** —— harness 从 10 条扩到 **13 条**，新增：

| # | 断言 |
|---|---|
| V9 | **注入期间零未捕获异常**（今天那次事故的直接判据） |
| V10 | 信标合法（`<html>` 属性 + `console.warn` 一行，证明能穿过 App 的 WARNING 门槛） |
| V11 | **失败负对照**：喂一条必定抛异常的修复 → 信标必须 `FAILED`，且其余修复照常应用 |

CI 的 `test` job 现在会装 `@deepseek-ai/dsh@0.2.0-rc.2`（真机同版本，抽真实 CSS）
+ Playwright chromium，跑 harness，并上传截图与 `report.json` 作为工件。

### App 侧三处小改

1. 注入列表加 `boot.js`（**必须最先**，bootstrap 依赖它拿最早时机）；
2. `onConsoleMessage`：带 `[handheld]` 前缀的行**无论级别**都收进 `DiagLog`（其余仍只收
   WARNING+，保持日志干净）—— 只认前缀不认级别，免得哪天层改了级别又静默丢失；
3. **诊断页顶上多一行「适配层：…」**，读 `<html data-handheld-status>`。这是这次重设计的
   兑现方式：真机上「层到底跑没跑」从"靠肉眼猜"变成"诊断页第一行写着 `4/4` 或 `FAILED`"。

顺便删掉 `bootstrap.js` 里 `window.dshNative.postMessage` 那段**死桥**（App 早已移除该 JS 接口）。

### 验证

- harness **13 条全绿**（手机档基线/适配 + 桌面档 + 失败负对照四趟运行）：
  `styles=ok(14.4KB) fixes=4/4 mobile=yes dom=early cover=early:ok`
- **反向验证**：把 runner 退回原始写法（顶层 append、无兜底）→ **9 条红**，
  其中 V9/V10 正是"未捕获异常"与"信标"这两条新断言 —— 也就是说，那次事故以后
  **既会被 CI 拦住，也会在手机诊断页上显示成 FAILED**；
- 桌面档：`styles=skipped skipped=non-mobile fixes=0/0`，整层不做事（V8）。
- **CI 上也跑通了**（`test` job：装 dsh 0.2.0-rc.2 + Playwright chromium → 跑 harness → 上传截图与
  report.json）：13/13 绿。CI 上信标写的是 `dom=ready-state`（本机是 `dom=early`）——
  说明"解析期"这个最早时机**并非在所有环境都拿得到**，boot 队列的兜底是必要的；
  而**手机上信标会自己报出它走的是哪一条**（`cover=early:ok` vs `cover=dcl:ok`），
  这正是做信标想要的效果：把"不确定"变成"诊断页上读得到"。

### 仍未解决的

`right-panel-obstructions` 那条修复仍是移植来的自制节流（2 秒节流 + 轮转采样 + cursor 约 150 行）。
行为不动（它编码了真机教训：工具栏带子在 CSS y≈40–68、"面板内内容不能被误关"）——
先用 harness 量出开销，**量不出问题就不动**。

---

## 十五、优化注入 UI：先建 UI 预算表，再按表改（2026-10-08）

用户：「优化注入 ui」。做法不是凭观感改，而是**先量化**。

### 工具：`node scripts/ui-verify.mjs --audit`

在真实宿主 CSS 上跑 fixture（会话头 / 侧栏抽屉含工作区与会话行 / 消息区 / 输入区 /
全屏右栏 / 设置对话框），三趟读数：**360 抽屉收起 / 360 抽屉展开 / 412**，输出：

- **竖向预算**：头部 + 消息区 + 输入区各占多少、固定占视口百分之几；
- **横向利用**：正文卡 / 代码块 / 输入卡 / 消息区内容宽 vs 视口；
- **有效命中区**：元素盒子 ∪ 它的 `::after`（层就是用 `::after` 扩命中区的），再 ∩ 视口
  —— **只看盒子会低估**（这一点第一版审计就量错过）；
- **截断**：`scrollWidth > clientWidth` 的叶子节点；
- **负对照**：扩展出来的命中区是否**咬到邻居的可见盒子**（那才是误触）。

怎么读：**宿主 CSS 决定的量**（标题行、统计行、正文留白、按钮尺寸）是真机量级；
fixture 脚手架自己给的尺寸不是。所以这张表主要用于 ① 前后对比（delta 永远可信）
② 找"明显不对"的项。

### 第一张表的结论：屏上 12 个可点元素，**全部 < 44px**

| 元素 | 视觉 | 有效命中区（改前） |
|---|---|---|
| 会话头搜索 | 26×21 | 38×33 |
| **目录开关 `_toggle`** | 30×20 | **30×20 —— 完全没扩** |
| 行内 `⋯` `_iconButton` ×3 | 20×20 | 32×32 |
| 统计胶囊 `_pill` ×2 | 162×24 | 162×24 |
| 面板工具 ×3 | 27×21 | 39×33 |
| 侧栏行展开箭头 `_chevron` | 5×21 | **5×21** |

### 本轮改动（一条）

层的 `::after` 命中区扩展从 `inset: -8px` 改成 **`-12px`**，并把 **`button[class*="_toggle"]`**
纳入名单（它此前**完全没有扩展**）。

| 元素 | 改前 | 改后 |
|---|---|---|
| 会话头搜索 | 38×33 | **46×41** |
| 目录开关 | 30×20 | **50×40** |
| 行内 `⋯` | 32×32 | **40×40** |
| 面板工具 | 39×33 | **45–49×41** |

13 条断言仍全绿；契约与注入列表一致性守卫照旧。

### 三条**结构性**限制（不是层舍不得给，是给不了）

1. **统计胶囊**（162×24）：它住在那条 `height:16px; overflow:hidden` 的固定细带里 ——
   `overflow:hidden` **同时裁掉绘制与命中测试**，所以给胶囊加 `::after` 一点用都没有。
   要扩大只能加竖向空间，而用户明确要这条带子薄（2026-09-25「移到最顶部」）。
   → **不改**，记在这里。
2. **侧栏行展开箭头 `_chevron`**（5×21）：要凑到 44 宽需要左右各 ±19.5px，那会把**整行**
   吃掉 —— 而整行本身是可点的（打开会话），等于把"点不准"换成"点错"。
   → **不改**。
3. **屏幕/抽屉边缘**：顶部按钮的命中区在 `y<0` 处被视口裁掉，实测上限约 **41**；
   抽屉右侧的 `⋯` 上限 **40**。差的那几 px 是屏幕边界，不是层的问题。

### 审计本身的一条局限（如实记下）

负对照第一版用"两个命中区几何相交"，结果把**相邻控件之间的空隙**也算成问题（其实那是
好事：空隙不再是死区）。改成"咬到邻居可见盒子"后，fixture 里又混进**跨层假阳性** ——
全屏右栏与会话头被塞进同一屏，而真机上两者不同时可见（面板铺满时下面的按钮根本点不到）。
→ 这条**只能当提示，不能当判据**；要当判据得让 fixture 能表达"互斥视图"。

### 还没做的那一条（等你拍板）

为省 29px 竖向空间，`[class*="_tabs"]`（对话 / 轨迹）被整条隐藏 —— 代价是
**「轨迹」在本 App 里没有入口**（详细背景见本文件第十二节与归档的 1.0.73 段）。
三个选项：保持隐藏 / 恢复页签（+29px）/ 折中（页签压成一行，或把「轨迹」放进头部弹层）。

---

## 十六、设备 1 真机验证（2026-10-08，0.1.14 → 0.2.0）

设备：`100.112.49.59:38359`（Tailscale）＝ **SM-S9280** / Android 16 / API 36 / 1440×3120 @600。
装的是 **CI 产物**（run `37756032036`，headSha `575fefd` ＝ 当时本地 HEAD），
`adb install -r` 直接覆盖 ✓（debug 与 release 都签 debug 密钥，**配置未丢** ✓），
版本 0.1.14(41) → **0.2.0(42)** ✓。

### 通过项（都有硬证据）

| 项 | 证据 |
|---|---|
| **层自证信标**（本次重设计的核心） | logcat `DshHandheld`：`[handheld] ok styles=ok(14.4KB) fixes=4/4 mobile=yes dom=injected cover=early:ok cost=865.1ms` —— 证明**信标穿过了 App 的 WARNING 门槛**、样式挂载、四条修复全应用 |
| **viewport 补丁抢到时机** | 同一行的 `cover=early:ok` —— 这是此前标注"需真机确认"的那一点 |
| **统计行搬到最顶部** | 无障碍树里 `64 轮 1894 步 · 140 tok/s` 在 **[30,0][562,60]**（屏幕最顶），宿主默认在输入框上方 |
| **键盘弹出时标题钉住** | 键盘弹出后（`mInputShown=true`）无障碍树里标题仍在 **[165,75][667,187]** |
| **返回阶梯第一级** | BACK 后 `mInputShown=false`，焦点仍在 App（只收键盘，不离开页面） |
| **右侧栏工具栏点得到**（层最大的那条修复） | 点「收起右侧边栏」（`[1308,105][1421,213]`）→ 面板真的收起（0.22s 动画后树里该项消失） |
| 冷启动链路 | `autoConnectSsh: 冷启动恢复 xsj@192.168.0.135:22` → `autoFetchToken: SUCCESS len=43` → `screen: CONNECT → WEB` ✓ |

### 本次新增的两条**真机事实**（与桌面 chromium 不同）

1. **`dom=injected`**：Android WebView 的 `addDocumentStartJavaScript` 执行时，
   `document.documentElement` **已经存在**（桌面 Chromium 的 `addScriptToEvaluateOnNewDocument`
   则是 `dom=early`）→ 也就是说那个 `appendChild of null` 的原始 bug **在真机上未必会触发**；
   但 boot 队列与兜底仍然是对的（CI 上是 `ready-state`，三种时机都覆盖了）。
2. **信标一次加载会发 2–3 行**（`2/4 → 3/4 → 4/4`，因为签名随修复落地而变）。
   诊断页会看到三条而不是一条 —— **可接受但偏啰嗦**，后续可只发最终态。

### 尚未验的（下次上机）

命中区手感（会话行 ⋯ / 目录开关 / 头部按钮）、抽屉开合与遮罩、切换主机的重连、
外链外跳、附件选择、语音输入；以及 native-feel 基线取证（白闪 / 边界辉光 / 长按选择菜单）。

---

## 十七、设备 1 上「一堆问题」的现场清点（2026-10-08/09）

用户：「有一堆问题」。以下是**在真机上量出来的**（无障碍树给精确 bounds，那比看图猜硬）。

### P1 ✗✗ 新会话页（hero）打不开会话列表 —— **已修并验证** ✅

**取证**：hero 页的无障碍树里只剩一颗可点元素「打开右侧边栏」；宿主那颗
「打开侧边栏」**存在但 bounds 是 [0,0][0,0]**（连 `新建会话`/`添加工作区`/`搜索会话`
也都是 0×0）—— 被层的单列布局压成了零尺寸，于是**新会话页没有任何入口能进会话列表**。

**根因**：上一轮重设计的副作用 —— 旧版靠注入层的浮动入口兜底，重设计时浮层随 `slots`
一起删掉，但 CSS 第 6 节（`[data-handheld="fab"]`）**还留着**，成了没有任何 JS 创建的死规则。

**修法**：新增修复 `hero-drawer-entry`（repeat）—— 造那颗浮动按钮（标记 `data-handheld="fab"`，
由既有 CSS 按 `[data-phase]` 显隐），点它时对**宿主那颗 0×0 的按钮**派发 `click`
（程序化 click 不受尺寸/可见性限制）。harness 新增 **V12** 钉住显隐契约。

**真机验证** ✓：装 0.2.0（含修）后 logcat 显示 `fixes=5/5`；左上角出现 ☰；
点开后抽屉起来了，里面列出「进行中 查看 dsh hand 项目 11分钟」——**就是当前这个会话**。

### P2 ✗ hero 页竖向大浪费（未修，待做）

无障碍树实测：标题「探索未至之境」在 **y=1196**（屏高 3120 → **38% 处**）；
输入卡下沿 y=2025，**再往下到屏底空了 1095 设备 px ＝ 365 CSS px**。
即：内容只占中间一条，上下各一大片空白 —— 历史抱怨「顶部大片留白」的同一根因（宿主按桌面视口做垂直居中）。

### P3 ✗ 模型名被截断（未修，待做）

输入卡里那颗模型选择钮 `DeepSeek V4.1 Flash（GOAT 加成 $60）…` 只显示到
`DeepSeek V4.1 Fla…`（按钮 bounds 约 592 设备 px ＝ 197 CSS px）。

### 用不上的那条路（记下来，免得再试）

想在真机上拿**真实 DOM** 就得开 WebView 调试 ⇒ 要装 **debug** 变体；而 CI 的 release
是**用 release keystore 签的**（`hasReleaseSigning=true`），与 debug 签名**不匹配** ⇒
`adb install -r` 报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，只能卸载（**会丢 SSH 配置**）。
所以真机取证目前靠 **截图 + 无障碍树 + logcat**（够用：上面三条都是这么量的）。

### 本机不能构建 Android 应用（2026-10-08 实测，别再试）

这台机器是 **aarch64**（树莓派 5）。JDK 那半边没问题（Debian 的 `openjdk-21` 是 arm64 原生），
但**构建工具里有原生二进制**，而本机 SDK 里那些是 **x86-64**：

```
/usr/lib/android-sdk/build-tools/34.0.0/aapt2      ELF 64-bit x86-64
/usr/lib/android-sdk/build-tools/34.0.0/zipalign   ELF 64-bit x86-64
$ aapt2 version
bash: .../aapt2: 无法执行二进制文件：可执行文件格式错误
```

而且系统**没有 qemu-user binfmt 兜底**（`/proc/sys/fs/binfmt_misc` 里只有 `jar` 与 `python3.13`）；
平台版本也只有 `android-34/35`，AGP 9 要的是 `android-36`。

**结论**：构建只能走 CI（实测 **3.0–3.8 分钟/次**）⇒ 因此**按批改、按批复验**，
不要为单条改动起一次构建。装 JDK 解决不了问题（它只管 JVM 那半边）。

### 第十八节 · 2026-10-09 夜：真机审计上线 + 新需求交接

**尺子（`scripts/device-audit.mjs` + `scripts/lib/audit-probe.mjs`）**
经 adb forward 连手机 App 自己的 WebView（CDP），与 fixture 共用探针。修了三处不可信：
选择器改宿主类名后缀、重叠判据限定同一裁剪容器（仍不稳 ⇒ **降级为提示**，判据以 <44px 清单为准）、
测量前跑 `RESET_JS` 归一化状态。**尺子一修就改了一条结论**：hero 竖向浪费
从「输入区 252px / 34.1%」修正为 **174px / 24.8%**（旧数是被污染读数）。

**已落并真机确认**（批 1，commit `877838e`）：`[data-handheld="fab"]` 40→44；
`button[class*="_searchButton"]` 纳入扩张名单 —— 活页面读数确认它的 `::after` 已是 **60×60**
（此前完全没有扩张）。fixture 14 条断言、契约、注入一致性全绿。

**真机清单（可信那部分，384px 档）**：hero 81 个可点里 **50 个 <44px**；抽屉 109 个里 **52 个 <44px**。
点名：抽屉 `_iconButton` 28 高（**被行的 overflow 裁住** ⇒ 扩 `::after` 天然无效，得改真实尺寸）、
`_brand`(新建会话) 24 高、回合头按钮 20–33 高（会话里最常点）、发送 34×34、加号 28×28、
系统胶囊 28 高；截断 hero 7 处 / 抽屉 12 处（含抽屉会话标题 126>93、模型名 42>1）。

**新需求（用户 00:5x）：「会话页面底部的上下文占用也移上去」**
- 现场：会话页最底部一条，真机无障碍读数 `上下文已用 48%`，设备 y=3015–3078
  ⇒ **CSS y≈804–821**（视口 832，即在最底 ✓）。
- 这是**同一类需求的第三件**：用户此前要求把统计行搬到最顶部（已做：
  `[data-composer-stats]{position:fixed;top:0;height:16px}`）。上下文占用应当照同一套路走。
- ⚠️ 但**不能直接塞进那条 16px 细带**：它已经是 `justify-content:space-between` +
  两个胶囊（各约 162/159px）⇒ 在 384px 视口上只剩 ~60px，再加一项会挤压/换行
  （层里那条规则明确写了"换行会让底部多占一行，用户明确不要"）。
  三条候选：① 与统计行合并成一条三段式（缩字号/间距）；② 单独一条更细的带（+16px 竖向）；
  ③ 折进标题行右侧。**要先在真机上用 `--css` A/B 量过再定**。
- 定位手段提示：按文字/无障碍标签搜会被**消息正文**淹没（会话滚到底时整屏都是正文），
  改成按**几何**找：`r.top > vh*0.85 && r.top < vh` 且**限定在 composer 子树内**
  （`[class*="_composerSeat"]` 或 `_dock` 的祖先链），别全文档扫。

**调试口仍开着**（便于续做）：App → 连接屏右上「诊断」→「关掉调试口」可关；
关掉后套接字消失，`device-audit.mjs` 会明确报"没找到可调试页面"。

---

## 第二十节：页面适配层整体移除（2026-10-15）

**决定：取消全部页面注入。** 此前 App 在 document-start 向页面注入 7 段资产
（`assets/plugins/handheld/`：boot / bootstrap / hooks / diag / fixes / runner + styles.css，
共 1865 行），修窄屏排版与交互。现整体移除，页面交回 dsh 自己的响应式布局。

### 背景：这一层经历了两次生死

| 时间 | 事件 |
|---|---|
| 2026-09-25 | 移除。宿主加载器按服务端清单 reconcile，把注入的插件 entry 拆掉（fiber 销毁 + 删样式） |
| 2026-10-08 | 以**纯注入**形式恢复（不注册 dsh 插件，加载器无可回收之物） |
| 2026-10-15 | **整体取消**（本次） |

根因不是某一次具体故障，而是成本结构：适配依赖一批**没有版本契约**的宿主 DOM 钩子
（`data-*` 属性取值、CSS 模块类名后缀），宿主每次升级都要重新对齐，而失效是**静默的**
—— 只能在真机上肉眼发现。为此建的三道防线（13 条断言的 fixture harness、契约金丝雀、
注入列表一致性检查）本身也成了要跟随宿主演进的负担。

### 本次一并删除

- 注入资产 7 个文件：`android/app/src/main/assets/plugins/handheld/`
- 验证与契约工具 5 个：`check-injection-parity.mjs`、`check-mobile-hooks.mjs`、
  `mobile-hooks-contract.json`、`ui-verify.mjs`、`device-audit.mjs`
- 孤儿库 2 个：`scripts/lib/cdp.mjs`、`scripts/lib/audit-probe.mjs`（仅被上面两个脚本消费）
- CI 中 3 个步骤：注入列表一致性、适配契约、fixture harness（含 chromium 安装与产物上传）
- Kotlin：注入装配块、`injectionRemover` 句柄、`HANDHELD_MARK` 信标、`JS_HANDHELD_STATUS`、
  `tunnelOrigins()`、诊断页「适配层」行、console 信标接收钩子、两处未使用导入、
  以及 `DshApp` 里两处历史遗留的孤立 KDoc

### 保留不动（重要）

系统 BACK 阶梯、网页模态 Esc、抽屉收起判定**全部保留** —— 它们早已改用宿主自己的选择器
（`data-sidebar-collapsed`、`button[class*="_toggle"]`、`[role=dialog][aria-modal=true]`），
不依赖注入层。`evaluateJavascript` 仍剩 3 处，都是这套 BACK 逻辑，不是注入。

### 验证边界（诚实记录）

本机**无法构建 Android 应用**（aapt2 是 x86-64、无 binfmt 兜底，gradle 亦未安装），
所以本次改动**未经编译验证**，只做了：全仓残留扫描、Kotlin 括号/结构平衡校验（脚本剥离
注释与字符串后比对 HEAD）、CI YAML 解析校验。最终以 CI 的 `test` 与 `build` 两作业为准。

---

## 第二十一节：手机端可用性研究 —— 触控目标基线审计与原型补丁（2026-10-16）

目标：「研究怎么在手机上好用」。本节记录**第一轮实测基线**与一个**已在真机验证的原型**。

### 测量环境（可复现）

| 项 | 值 |
|---|---|
| 设备 | Samsung SM-S9280（Galaxy S24 Ultra） |
| 系统 | Android 16 / API 36 / arm64-v8a |
| 屏幕 | 1440×3120 物理像素 |
| **CSS 视口** | **384×832**，dpr **3.75** |
| dsh | 0.2.0-rc.2（`dsh-web-frontend/dist`） |
| App | 0.2.0 (42)，注入层已移除版（`d93c5cd`） |
| 测量手段 | adb 无线调试 + WebView devtools（`localabstract:webview_devtools_remote_<pid>`）+ CDP `Runtime.evaluate` |

### 基线结论：视口内 30/30 个可点元素**全部小于 44px**

注入层在时，这些尺寸靠它的 `::after` 命中区扩张补到 40-50px（第十五节）。**注入移除后问题全部回归**，
且此时「有效命中区 == 元素盒子」（实测无任何伪元素扩张）。

| 元素 | 选择器（真机实测） | 补丁前 | 补丁后 |
|---|---|---|---|
| 侧栏开合 / 新建 / 插件 | `.hHd-Xa_toggle` `.hHd-Xa_newSession` `.hHd-Xa_panelRow` | 36×36 | **40×40** |
| 顶栏紧凑按钮 | `._sm_1rv3m_28` | 28×28 | **40×40** |
| 右栏收起 / 分栏 | `.P3OORG_iconButton` `._iconButton_6nhg2_511` | 28×28 | **40×40** |
| 目标操作（暂停/编辑/清除） | `.nLMEza_iconBtn` | 28×28 | **40×40** |
| 输入区附件 | `.uV2eYG_add` | 28×28 | **40×40** |
| 输入区发送 | `.uV2eYG_primary` | 34×34 | **40×40** |
| 模式 / 模型触发器 | `.iWlSmW_trigger` `._7KE1Ra_trigger` | 44×28 / 123×28 | 44×**40** / **46×40** |
| 页签（对话/轨迹） | `.wSkVaW_tab` | 25×25 | 25×**40** |

### 实现位置与原因（重要）

真正被浏览器加载的是**构建产物** `dsh-web-frontend/dist/assets/index-<hash>.css`（74.5 KB）。
源码 CSS 模块（`dsh-client-ui-primitives/lib/*.module.css`）虽然可读可改，但**改它不重建不生效** ——
而且类名把值写进了哈希（`._sm_1rv3m_28` 里的 28 就是原高度），改值会让类名与内容不一致。

所以原型做法是：**在 dist CSS 末尾追加一段带标记的 `@media (pointer: coarse)` 覆盖块**。
可逆（`index-<hash>.css.orig` 是原始备份），且只在粗指针设备生效，桌面不受影响。

补丁文件：`docs/mobile-touch-patch.css`（生成器可重跑）。

### 真机验证（不是推断）

- 14/14 选择器在真实页面上命中 ≥1 个元素（`document.querySelectorAll` 计数）；
- 补丁由**样式表**提供（`patchServedByStylesheet: true`），不是临时探针；
- 横向溢出：`scrollWidth 384 == clientWidth 384`，**无溢出**；
- 输入区总高 228px，抬高按钮后未挤压正文；
- 截图确认视觉无破坏。

### 已知取舍

- **页签宽 25px 改不了**：它由 `display:grid` 的列固有宽度决定，只能给高度。25×40 仍不达 44，但
  竖向命中已翻倍。真正的修法是宿主把页签做宽（或折叠进头部弹层 —— 见第十五节末尾那条待拍板）。
- **统计胶囊（22px 高）未动**：它住在 `height:16px` + `overflow:hidden` 的固定细带里，抬高会被裁掉并
  挤掉正文 —— 第十五节限制 1 在注入移除后依然成立。

### 这条路的上游风险（必须记住）

改 dist 产物**会被 dsh 升级覆盖**。所以这只是**原型**，用于验证「值多少收益」；要长期成立有两条路：

1. **上游化**：把这段 `@media (pointer: coarse)` 规则提给 dsh 官方，落在对应包的 `*.module.css` 里；
2. **社区插件包**：dsh 有原生插件机制（页面加载 `/plugins/??@deepseek-ai/dsh-client-*/client.js`），
   而 2026-10-08 的教训是**注册插件 entry 会被服务端清单 reconcile 拆掉** —— 所以走插件路线前必须先
   验证新版加载器是否仍会回收，否则会重演旧注入层的失败。

### 下一步（按收益排序，待做）

1. 页签宽度 / 「轨迹」入口（第十五节遗留决策，仍未拍板）；
2. 消息区行内元素（`_row` 24px 高）—— 它们是展开/折叠的点击目标；
3. 长按选择、滚动惯性等其他手机手感项（尚未测量）；
4. 决定「上游化」还是「插件包」，再决定是否把原型转正。

### 第二轮补充（2026-10-16）：离线分析与路线判断

本轮设备中途离线（`192.168.0.175` 从 ARP 表变 FAILED，ping 100% 丢包；本机网络正常，
网关与同网段其他设备都可达）—— **正是第十三节记录的「锁屏/休眠后连不上」现象在线复现**。
所以本轮只做不依赖设备的工作。

#### ① 补丁生成器已固化并修正两处自身缺陷

`tools/gen-mobile-touch-patch.py`（可重跑、可 `--apply` / `--revert`）：

- **修掉路径 bug**：原先 `../../` 算多一级，把补丁写到了仓库外的工作区根部；
- **修掉核验假阳性**：原先拿**已打补丁的** dist CSS 去核验选择器「是否存在」，必然全过；
  改为优先对着未打补丁的 `.orig` 核验。这条教训值得记住 —— 校验基准必须是未改动的那个。

#### ② 选择器归属查清了（这决定了补丁该怎么落）

实测的分成两类，**只有第一类在 dist 产物里**：

| 类名 | 归属 | 生效方式 |
|---|---|---|
| `_sm_1rv3m_28`、`_iconButton_6nhg2_511`、`_row_jhda5_16` | **dist 产物** | 直接覆盖 |
| `hHd-Xa_*`、`nLMEza_*`、`wSkVaW_*`、`uV2eYG_*`、`iWlSmW_*`、`P3OORG_*` | **插件内联样式**（`/plugins/` 注入的 `<style>`） | 靠 `!important` 赢过层叠顺序 |

这解释了「为什么把补丁追加到 dist CSS 末尾，插件类也照样生效」：`!important` 与插入位置无关，
只与选择器是否命中有关。**同时也说明**：真正的上游化要改的是**两个地方**（bundle 里的模块 CSS
+ 各插件的样式），不是一处。

#### ③ 新增一条补丁：消息区可折叠行

`._row_jhda5_16` 是「思考 / 代码 / 命令预览」那一行的容器 —— `height: calc(24px + ...)`，
`[data-expandable]` 时 `cursor:pointer`，即**可点但只有 24px 高**。手机上是高频点击目标，
因此抬高到 40px。

⚠️ **本条尚未真机验证**（设备离线时加的）：`[data-expandable]` 属性名来自 dist CSS 的规则
（`._row_jhda5_16[data-expandable]{cursor:pointer}`），逻辑上成立，但**没在真实 DOM 上确认过命名**。
设备回来后第一件事就是核验它。

#### ④ 路线判断：上游化 vs 插件包

读了 dsh 安装产物：`/plugins/??…client.js` 由 **profile + bundle** 机制驱动
（`@deepseek-ai/dsh-plugin-manager` + `@deepseek-ai/dsh-app-boot`，入口 `lib/plugin-BGnVfe_D.js`），
与工作区里已在用的 `commandcode-provider`（`package.json` 的 `dsh.bundle.patch` → `cordis.patch.yml`）
是**同一套机制**。这给出一条比「注入」正当得多的路：

| 路线 | 做法 | 优点 | 风险 |
|---|---|---|---|
| **A. 上游化** | 把这段 `@media (pointer: coarse)` 提给 dsh 官方，落进各包 `*.module.css` | 一次到位、对所有手机用户生效、无维护负担 | 依赖上游接受；周期不可控 |
| **B. 社区 bundle/插件** | 做成 dsh bundle（`dsh.bundle.patch`）进用户 profile | 自己可控、可随 dsh 版本维护 | 必须走**服务端清单**这条路；2026-10-08 的教训是**客户端自行注册的 entry 会被 reconcile 拆掉**（第十三节） |
| **C. 改 dist 产物（当前原型）** | 直接改 dist CSS | 立即可验证、零依赖 | **dsh 升级即失效**，只适合原型 |

**判断**：先用 C 量化收益（已做，30/30 → 40px），再按 B 落地（可控），同时把结论提给上游（A）。
**明确不走**「客户端注入注册插件 entry」那条 —— 那是已经失败过一次的路。

#### 下一轮要做（按顺序）

1. 设备回来后：核验 `[data-expandable]` 是否真实存在 + 行元素补丁的实际高度；
2. 量「有效命中区」是否随行高增加而增加（滚动容器里的行可能被裁剪）；
3. 评估竖向代价：一屏内若同时出现多个可展开行，多出来的高度是否影响阅读（需要取舍阈值）；
4. 页签宽度 / 「轨迹」入口（第十五节遗留决策，仍未拍板）；
5. 决定是否把原型改造成 bundle（路线 B）。

### 第三轮补充（2026-10-16）：审计工具固化 + 保活缺口排查

设备仍未回来（`.175` 连续 5 次探测全丢包，ARP 仍 FAILED；顺带发现 `.174` 在线但不是同一台）。
本轮做的是**离线可完成、且设备回来即用**的交付。

#### ① 审计工具固化：`tools/mobile-audit.mjs`

第一轮的测量是一次性内联脚本，现已固化成可复用工具，设备一回来**一条命令出全量报告**：

```sh
# 前置三步（缺一步都连不上）
adb connect <ip>:<port>                       # 手机开无线调试
PID=$(adb shell ps -A | grep dshhandheld | awk '{print $2}')
adb forward tcp:9222 localabstract:webview_devtools_remote_$PID

# 出报告（并可存档 / 对比）
node tools/mobile-audit.mjs --json before.json
node tools/mobile-audit.mjs --diff before.json      # 改完再跑，直接看增量
```

报告含四块：**视口与粗指针**、**竖向预算**（头部/消息区/输入区各占多少，带条形图）、
**触控目标**（有效命中区 = 盒子 ∪ 伪元素 ∩ 视口，按最小边排序）、**消息区可折叠行**统计。
无设备时它不会静默失败，而是打印那三条前置命令 —— 这点是特意做的。

#### ② 页面内测量表达式已离线验证（`tools/verify-audit-expr.mjs`）

这段表达式是在**手机上**由 CDP 求值的，语法或运行时错误只会在设备上才暴露 —— 所以先离线验：

1. `new Function` 解析（语法）；
2. 在极简 DOM 桩上真跑一遍（运行时，含 `getComputedStyle` / `matchMedia` / 伪元素分支）；
3. 断言返回字段完整。

实测：表达式 4587 字符，三项全过，采样值与第一轮真机数据吻合（视口 384×832、胶囊 90×22、
可折叠行 24px）—— 说明桩的保真度够用。**这是「设备不在也能验证」的正确用法。**

#### ③ 保活缺口：找到了两个具体缺失（值得优先查）

第三轮掉线的现象是**整机从局域网消失**（不只是 App 断），所以查了 App 的保活实现。现状：

| 机制 | 现状 | 说明 |
|---|---|---|
| 前台服务 | ✅ 有（`TunnelService` + `IMPORTANCE_MIN` 通知） | 走的是正确的基本盘 |
| `FOREGROUND_SERVICE_SPECIAL_USE` 权限 | ✅ 有 | — |
| **`WAKE_LOCK` 权限** | ❌ **无** | 想拿 `WifiLock`/`WakeLock` 也拿不到 |
| **电池优化白名单** | ❌ **未申请** | 无 `isIgnoringBatteryOptimizations` / `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` |
| `WifiLock` / `WakeLock` | ❌ 完全未使用 | 代码里没有 `WifiManager`/`PowerManager` 调用 |

**推断（尚未证实）**：屏幕锁定后 Wi-Fi 进入省电/断开，隧道随之失效；Samsung 的额外电池优化
还可能把前台服务一起收掉。这与 `.175` 整机不可达的现象一致。

**但这只是推断** —— 设备可能只是被关机/手动断网/离开 Wi-Fi 范围，本轮**不能**当成结论。
设备回来后要做的判定：

1. 复现时看 `adb shell dumpsys deviceidle` 与 `dumpsys wifi` 的省电状态；
2. 看 `TunnelService` 是否仍在（`dumpsys activity services | grep dshhandheld`）；
3. 只在**确认是休眠导致**之后，才谈要不要加 `WAKE_LOCK` + 白名单申请 ——
   那是会明显增加耗电的改动，不该凭推断就上。

#### 下一轮（设备回来后按序）

1. 跑 `node tools/mobile-audit.mjs --json baseline.json` 取**打补丁后的完整基线**；
2. 核验 `._row_jhda5_16[data-expandable]` 是否真实存在（第二轮加的补丁至今未验）；
3. 判定掉线根因（见上「3 步」），再决定保活改动；
4. 页签宽度 / 「轨迹」入口（第十五节遗留决策）；
5. 决定原型是否改造成 bundle（路线 B）。

### 第四轮补充（2026-10-16）：侧栏宽度根因 + CSS 补丁的能力边界

设备仍未回来。本轮从**宿主源码**里挖出了「窄屏侧栏挤占内容」的根因，并划清了一个重要边界。

#### ① 宿主的列宽算法（读 `dsh-client-ui-layout/lib/client.js`）

```js
const s = sidebar === 0 ? collapsedWidth : clampWidth(sidebar, 264, 420);
const available = viewport - s - 400;
const r = rightbar === 0 || available < 300 ? 0 : Math.min(available, clampWidth(rightbar, 300, viewport * RIGHTBAR_MAX_RATIO));
```

关键常量：`collapsedWidth = 56`、侧栏 clamp **[264, 420]**、右栏 clamp **[300, viewport*0.7]**、
`SIDEBAR_AUTO_COLLAPSE = 1024`。窄屏走独立分支：

```js
const narrow = viewport < SIDEBAR_AUTO_COLLAPSE;          // 384 < 1024 => true
const sidebarCollapsed = narrow ? !layoutInfo.narrowExpanded : layoutInfo.sidebar === 0;
const sidebarPreference = sidebarCollapsed ? 0 : layoutInfo.sidebar === 0 ? 280 : layoutInfo.sidebar;
```

代入真机视口 **384px**：

| 场景 | 侧栏 | 中心区 | 中心占比 |
|---|---|---|---|
| 侧栏收起（图标轨道） | 56px | 328px | 85% |
| **侧栏展开（点一下开关）** | **264px** | **120px** | **31%** |
| 侧栏展开 + 右栏 | 264px | 120px | 31%（右栏实际开不了：`available = 384-264-400 < 300`） |
| 对照：桌面 1440px 侧栏展开 | 264px | 1176px | 82% |

**结论**：窄屏确实有折叠机制（不挤占），但**一旦展开就按桌面宽度 264px** —— 在 384px 视口上占 69%，
内容区只剩 31%。这正是旧注入层要解决的「侧栏常驻挤占内容」的根因，现在有了确切数字。

宿主**没有为这个做移动端适配**：布局包的媒体查询只有 `prefers-reduced-motion` / `prefers-reduced-transparency`，
没有任何宽度覆盖。所以这是上游的空白，不是配置问题。

#### ② 重要边界：**这个问题 CSS 修不了**

列宽是**内联样式**落上去的：

```js
gridTemplateColumns: `${cols.sidebar}px minmax(${cols.rightbar === 0 ? 0 : 400}px, 1fr) minmax(0px, ${rightbarMax}px)`
```

而**内联样式在层叠中优先于样式表规则**（内联 `!important` 又高于样式表 `!important`）。
所以对 `gridTemplateColumns` 而言，**往样式表里写任何选择器都没用** —— 包括带 `!important` 的。

我也核过宿主的变量通道：`--dsh-windows-sidebar-width` 只在
`document.documentElement.hasAttribute("data-windows-titlebar")` 时才设置，Android 上不存在这个属性，
因此那条路也不通。

**所以侧栏宽度只能从 JS 侧解决**：

| 做法 | 可行性 |
|---|---|
| 给宿主提窄屏分支（`narrow` 时把侧栏 clamp 到 ~86vw 或 ≥240px 上限） | ✅ 正道，属上游化 |
| 客户端插件在 render 后覆盖 frame 的内联 grid（需同时维护 UI 状态一致） | ⚠️ 可行但脆，属重演旧注入层 |
| 纯 CSS 补丁 | ❌ **不可能**（内联样式优先） |

#### ③ 这条边界对整体方案的意义

前几轮的触控目标补丁之所以 CSS 能做，是因为那些尺寸来自**样式表**（dist 产物或插件内联 `<style>`），
`!important` 有效。而**布局类**问题（列宽、轨道）走内联样式，**CSS 一律无效**。所以：

- **CSS 路线**适合：尺寸、间距、命中区、字号 —— 已做，已验证；
- **JS 路线**必须解决：列宽、窄屏布局、面板开合策略 —— 尚未做，且只能上游化或插件化。

这个分野应作为后续判断「某问题能不能用补丁修」的第一道筛子。

#### ④ 新增工具：`tools/check-mobile-patch.mjs`（带自测）

补丁写在 dist 产物里，而类名含构建哈希 —— dsh 一升级会**静默失效**（文件名哈希变→补丁段整个没了；
类名哈希变→选择器再也匹配不到）。这个守卫主动查这三件事：

1. dist CSS 是否还带补丁标记；
2. 补丁依赖的选择器是否还在（对着未打补丁的 `.orig` 核验，避免自我验证）；
3. 是否有多个 `index-*.css`（升级残留信号）。

退出码分流：`0` 正常 / `3` 补丁未应用 / `4` dsh 升级导致失效 / `5` 找不到 dist。

**它自带 `--selftest`**：喂合成输入验证「ok / not-applied / stale」三种判定都正确（6/6 通过）。
检查器本身如果不灵，检查结果就没有意义 —— 这是从第二轮那次「拿已打补丁的文件当核验基准」
的假阳性里学到的。

#### 下一轮

1. 设备回来 → 跑 `node tools/mobile-audit.mjs --json baseline.json`；
2. 核验 `._row_jhda5_16[data-expandable]`（第二轮补丁至今未真机验证）；
3. 实测侧栏展开后的真实中心区宽度（验证上面的 264/120 推算）；
4. 就「侧栏窄屏宽度」写一份上游 issue 草稿（属正道，且有确切数字支撑）。

---

## 第二十二节：401 死锁 —— token 抓取位置错 + 错误页被误判为认证成功（2026-10-18）

**现象**：手机打不开网页，WebView 里只有一行英文 `dsh web authentication required;
reopen the URL printed by dsh web.`；App 每 60 秒重试事件流并持续报
「尚无 dsh-auth cookie（页面还没完成 token 交换）」。用户描述为「设备验证未通过」。

### 定位过程（每一步都有日志实证）

1. 手机本地访问隧道端口 → **HTTP 401**，隧道本身是通的，问题在认证；
2. CDP 读 WebView → `url=http://127.0.0.1:3080/`、**无 `?token=`**、页面就是那行 401 文本；
3. 拉 App 的诊断日志（`files/diag.log`，release 包 logcat 里看不到 DiagLog）→ 关键序列：

```
autoFetchToken: SUCCESS len=43                      ← 抓取「成功」
connectWeb: ack=false tokenLen=43 needsToken=true   ← 确实带上了 token
onReceivedHttpError: HTTP 401 url=.../?token=***    ← 服务端拒绝
401: 带 token 页失败 → 回退干净 URL 重试
401: 干净 URL 仍失败 → 令牌提示页
onPageFinished: 正式页面加载完成 → ack=true          ← 把 401 页当成了成功页
```

4. 在服务端比对两个 token：

| 来源 | 前 8 位 | 判定 |
|---|---|---|
| journald（App 的候选①） | `LUJ4VIQb…` | **过期**（时间戳 2026-10-15T22:26） |
| `~/.dsh/run/web-20261017T165831.log`（实际在用） | `nFlT9TH4…` | **正确** |

两串 token **长度都是 43**，所以 `length >= 40` 的校验照样通过 —— App 一直以为自己抓对了。

### 根因（两个独立缺陷叠加成死锁）

**缺陷 1：token 抓取的位置列表里没有当前版本的实际位置。**

`~/.dsh/web-server.log` 显示 dsh web 是**手动脚本**重启的：

```
stopping pid 2484002 on port 3080
started pid 2484103, stdout -> /home/xsj/.dsh/run/web-20261017T165831.log
open: http://127.0.0.1:3080/?token=nFlT9TH4…
```

新 token **只写进 `~/.dsh/run/web-<时间戳>.log`，不进 journald**。而 `autoFetchToken` 的候选是
「journal 优先、文件兜底」，文件候选里又只有 `~/.dsh/web.log` / `~/.dsh/web_log` / `~/.dsh/dsh-web.log`
（**三个都不存在**）。于是候选①在 journal 里抓到 10-15 的旧 token 就返回了，永远走不到文件候选。

**缺陷 2：`onPageFinished` 把 401 错误页当成「正式页面加载完成」。**

原判据是「URL 是 http 且不带 `?token=`」——而 **401 的响应体恰好也满足这个形状**。
于是一次 401 之后 `sshTokenAck = true`，token 交换被**永久跳过**，即使服务端恢复也不会自动重连，
必须杀进程重开。这解释了为什么故障会「粘住」。

（另外「需要访问令牌」覆盖层也没留在屏上：`hideErrorPage()` 在 `navFailed` 为 false 时把它盖掉了，
而 `navFailed` 又被 `onPageStarted` 清掉 —— 401 回退恰好是「清掉 → 又 401 → finished」这个序列。）

### 修法（commit `1d8fc56`）

1. **候选重排 + 补位置**：新增 `~/.dsh/run/web-*.log` 并**按 mtime 取最新那个**（多次重启也能拿对），
   文件优先、journal 降为兜底，老路径保留；
2. **新增 `mainFrameAuthFailed` 标记**：`onReceivedHttpError` 收到主框架 401 时置位，
   `onPageFinished` **优先判它** → 不置 ack；`connectWeb` 时重置。
   刻意不用 `navFailed`（它被 `onPageStarted` 清掉，靠不住）；
3. **认证失败时保留覆盖层**，不再 `hideErrorPage()`。

### 验证（真机）

新抓取命令在本机实测拿到 `nFlT9TH4…` = 服务端在用（旧命令仍是 `LUJ4VIQb…` 过期）。
CI 单测 + APK 构建全绿，装到 SM-S9280 后重启：

| 指标 | 修复前 | 修复后 |
|---|---|---|
| 页面标题 | （空） | 关闭lightrag部署 — DeepSeek Harness |
| 页面内容 | 401 文本 | 真实会话 + 侧栏 + 输入区 |
| 事件流 | 每 60s 报错 | 已连接、已就绪 |
| 401 | 持续 | 无 |

### 教训

- **「抓到了」不等于「抓对了」**：只看长度的校验会把过期凭据放过去。凭据类的东西应当校验来源的新鲜度
  （这里用的是「按文件 mtime 取最新」），而不是只看形状。
- **错误响应体是「合法的页面形状」**：凡是用「URL/形状」判断成功的判据，都要问一句「错误响应会不会也长这样」。
- **release 包的 logcat 看不到 `DiagLog`**（它写私有目录 `files/diag.log`）。这次排查靠的是
  `run-as` 拉那个文件 —— 这条通道值得记住。

### 第二十三节：零注入后的真机可用性基线（2026-10-18）

修完 401 死锁后，用 `tools/mobile-audit.mjs` 在**当前版本（零注入、dsh 0.2.1-rc.1）**上取了一份基线。
设备 SM-S9280 / CSS 视口 384×832 / dpr 3.75 / 粗指针。

#### 竖向预算：健康

| 区域 | 高度 | 占比 |
|---|---|---|
| 头部 | 30px | 3.6% |
| **消息区** | **674px** | **81.0%** |
| 输入区 | 128px | 15.4% |

**横向溢出：无**（`scrollWidth 384 == clientWidth 384`）。

这条值得记下来：零注入之后，宿主自己的响应式布局在 384px 上是**站得住的** ——
内容区拿到 81%，输入区 15%，头部只占 3.6%。此前担心的「窄屏挤成一团」在**收起侧栏**时并未发生。

#### 触控目标：仍是唯一的大面积缺口

视口内 **35 个可点元素，35 个偏小**（最小边 < 44px）。最小的几个：

| 有效命中区 | 元素 | 类别 |
|---|---|---|
| **17×23** | 「更多打开方式」`OMoRSG_chevron` | 展开箭头 |
| 23×23 | 「用 文件管理器 打开」`OMoRSG_main` | 操作入口 |
| 103×22 / 102×22 | 统计胶囊 `bOPqQW_pill` ×2 | 只读，非点击重点 |
| 60×22 | 「上下文已用 31%」`JObwrW_trigger` | 触发器 |
| 257×24 | 可折叠行（思考 / 命令） | **高频点击** |

这与第二十一节第一次真机测量的结论一致（当时是 30/30 偏小），说明**触控目标问题是宿主的、
与注入层无关**。按本仓库现行方向（零注入），它属于**报上游**的范畴，见
[`docs/upstream-issue-narrow-sidebar.md`](upstream-issue-narrow-sidebar.md)。

#### 结案：第二轮那条「未真机验证」的补丁

第二十一节第二轮曾加过一条 `.\_row_jhda5_16[data-expandable]` 的补丁，并标注「尚未真机验证」。
本次审计给出了结论：

- **属性名是真的**：47 个可折叠行**全部**带 `data-expandable`；
- **类名已漂移**：`_row_jhda5_16` 在 0.2.1-rc.1 里不存在了，现在是 `_row_k7ery_26` / `_row_1alm6_55`；
- **高度仍是 24px**：高度分布 `[24]`，即宿主没改这一处。

所以那条补丁**在当时的 0.2.0-rc.2 上本会生效**（选择器命中、属性存在），但随 dsh 升级已失效，
且按零注入决定**不再恢复**。它的价值在于验证了「判断依据（属性名）是对的」—— 这条结论已入档。

#### 顺带修正一处记录

第二十一节说「补丁只对 `[data-expandable]` 的行抬高」。本次实测 47/47 行都可展开，
即那个约束在当前页面形态下**几乎不产生差别**（所有行都是可展开的）。原判断不算错，但收益会更大。

### 第二十四节：性能与资源基线（2026-10-18）

在 SM-S9280 上实测当前版本（零注入 / dsh 0.2.1-rc.1）。这是本项目第一次有完整的性能基线。

#### 冷启动时间线（进程起到页面可交互）

| 相对时刻 | 阶段 |
|---|---|
| 0 ms | `DshApp.onCreate` |
| 143 ms | WebView 就绪 |
| 374 ms | 开始连接 |
| 613 ms | 隧道连上 |
| 618 ms | 隧道可用 |
| 653 ms | 事件流就绪 |
| 924 ms | token 拿到 |
| **931 ms** | **切到网页（用户可见）** |
| 1749 ms | 页面加载完成 |

**结论：进程起到切到网页 931 ms，页面完全就绪 1749 ms。**

其中隧道拨号只占 239 ms（374→613），比源码注释里估计的「~1-3s」快得多 ——
因为连的是本机 SSH（`xsj@192.168.0.133:22`），跳数少。跨网络会更慢。

#### 内存与进程

| 项 | 值 |
|---|---|
| PSS 总量 | 约 119 MB |
| Native Heap | 41.8 MB（WebView 的 Chromium 是大头） |
| Dalvik Heap | 21.0 MB |
| GL mtrack | 12.4 MB |
| 进程数 | 1 个 App 进程 + 1 个 `libdbclient.so` 子进程 |

隧道子进程常驻约 2.5 MB RSS —— 很轻。这也说明**当前没有明显的内存浪费**：
主体开销是 WebView 本身，App 自己那层很薄（Kotlin 侧 7 个类，最大的是 MainActivity）。

#### 由此得出的优化判断（诚实记录）

**App 自身已经不属于「值得优化」的范畴：**

- 冷启动 931 ms 到可见、1749 ms 完全就绪 —— 用户感知是「点了就开」，没有优化空间上的痛点；
- 内存主体是 WebView（Chromium），压它等于换内核，不是本项目的活；
- 进程结构干净（1 + 1），隧道子进程 2.5 MB。

**仍然存在的、但不在 App 侧的问题：**触控目标（第二十三节，35/35 偏小）与侧栏列宽，
两者都属宿主，按零注入方向应报上游。

**一处仍未证实的：**401 时的「需要访问令牌」覆盖层现在是否**真的显示**。
第二十二节的修复解决了「把它盖掉」的那条路径（`hideErrorPage` 不再在认证失败时执行），
按代码推演应当显示；但**没有实测到它显示**（当前 token 正常，构造 401 需要改服务端状态）。
这条如实留作未验证。

---

## 第二十五节：401 第二次复发 —— token 落在哪儿取决于 dsh web 怎么启动（2026-10-23）

**现象**：手机又打不开网页，`contentType: text/plain`、`els=5`、正文就是那行 401 英文。

### 关键事实：介质跟着「启动方式」走

| 启动方式 | token 写到哪儿 |
|---|---|
| 手动脚本（`nohup` / 自己的 restart 脚本） | 只写到 `~/.dsh/run/web-<时间戳>.log` |
| **systemd**（`systemctl --user start dsh-web`） | **只写到 journald** |

两次故障恰好是**同一类错误的两个方向**：

| 日期 | 当时的部署 | 我在代码里认定的优先级 | 结果 |
|---|---|---|---|
| 2026-10-18 | 手动脚本启 | journal 优先 | 文件里是新 token → **拿到过期** |
| 2026-10-23 | systemd 启（`ActiveEnterTimestamp` = 10-23 00:17:54） | 文件优先（我上次改的） | journal 里是新 token → **又拿到过期** |

**两次 token 长度都是 43**，所以 `length >= 40` 的形状校验一次都没拦住。

### 结论：不该赌「哪个来源优先」

改成**收集候选 + 逐个向服务端验证**：`?token=` 返回 303/200 才采用。
验证是安全的 —— 实测同一 token 连续两次请求都是 303，验证不会把它用掉。

### 中间还踩了一个坑（值得记）

第一版验证代码收集了 **12 个候选全 401**。原因：journal 的 token 按**时间正序**输出，
最新那条在**最后**，而 Kotlin 侧 `take(12)` 在到达它之前就截断了 —— 验证机制没机会救场。

修法：每个来源只取**最新几条**（journal `tail -2`、运行日志各取最后 1 条），
并把 systemd 的 journal 提到最前。裸环境实测：5~7 个候选，有效 token 出现在 **#0 或 #1**，
即第 1~2 个就被采用。

### 真机验证

```
autoFetchToken: 收集到 5 个候选
autoFetchToken: 候选#0 验证=401 跳过        ← 过期 token
autoFetchToken: 候选#1 验证=303 接受        ← 服务端现在认的那个
autoFetchToken: SUCCESS（已验证）len=43
connectWeb: ack=false tokenLen=43 needsToken=true
onPageFinished: 正式页面加载完成 → ack=true
```

页面完整渲染：标题 `GitHub 与 SSH 及手机浏览器调试 — DeepSeek Harness`、
`sidebar=true`、`composer=true`、DOM 元素 **5485** 个。

### 一个顺带得到的教训（排查方法）

排查时容易误判：`adb exec-out screencap` 拍到的是**手机当前前台 App**，
当时前台是抖音，于是看到封面就以为「页面正常」。所以看页面状态要区分三件事：

1. **WebView DOM**（CDP 读）—— 页面自己渲染成什么样；
2. **前台 Activity**（`dumpsys activity activities`）—— 用户眼前到底是哪个 App；
3. **WebView 是否被节流**（App 退到后台会 `pauseTimers`，DOM 会停在半渲染状态）。

这次三者都对上之后才得到可信结论。

---

## 第二十六节：401 第三次复发 —— journal 查询窗口把 token 行挤出了（2026-10-26）

**现象**：又报「获取令牌不行」。手机装的是 10-23 的「收集 + 验证」版，机制本身在跑，
但日志显示：

```
autoFetchToken: 收集到 3 个候选
autoFetchToken: 候选#0 验证=401 跳过
autoFetchToken: 候选#1 验证=401 跳过
autoFetchToken: 候选#2 验证=401 跳过
autoFetchToken: 无一验证通过，回退首候选
```

**根因**：`dsh-web.service` 的 unit journal 当时共 **568 行**，而查询窗口写的是 `-n 400`。

token 是**进程启动时**写的那一条，之后 dsh 还会持续写日志（模型列表、请求等）。
日志一多，启动那行就被挤出「最后 400 行」的窗口 —— 于是**三条 journal 分支全部返回空**，
候选只剩 `~/.dsh/run/` 里那 3 个过期文件 token。

实测对比（裸环境，模拟 SSH 非交互会话）：

| 查询方式 | 结果 |
|---|---|
| `journalctl _SYSTEMD_USER_UNIT=dsh-web.service -n 400` | **空** |
| `journalctl _SYSTEMD_USER_UNIT=dsh-web.service`（不设窗口） | `nhiu6nud…` / `WQdiyQ2I…` |
| `-n 20000` | 同上 |

其中 `WQdiyQ2I…` 经 curl 验证返回 **303**，就是当前进程的 token。

**修法**：窗口 `-n 400` / `-n 500` → `-n 20000`。按 unit 过滤后 journal 本身很小，全扫也不慢。

**真机验证**：

```
autoFetchToken: 收集到 5 个候选
autoFetchToken: 候选#0 验证=401 跳过
autoFetchToken: 候选#1 验证=303 接受
autoFetchToken: SUCCESS（已验证）len=43
onPageFinished: 正式页面加载完成 → ack=true
```

页面完整渲染：6723 个 DOM 元素、`sidebar=true`、`composer=true`。

### 三次复发的共同模式（值得总结）

| 次 | 日期 | 断在哪 | 教训 |
|---|---|---|---|
| 1 | 10-18 | **来源优先级**（journal 优先，但 token 在文件里） | 别赌来源 |
| 2 | 10-23 | **来源优先级**（文件优先，但 token 在 journal 里） | 别赌来源 → 改成收集+验证 |
| 3 | 10-26 | **查询窗口**（journal 里有，但被窗口挤出） | 「查了」不等于「查到了」 |

三次都不是「认证逻辑错了」，而是「**取 token 的这一段**在某个部署形态下看不到 token」。
而三次的症状完全一样（同一个 401 文本），所以**每次都得看 `diag.log` 里那几行
`autoFetchToken: 候选#N 验证=...` 才能分辨**断在哪一环。

这条日志（每个候选的验证状态码）是 10-23 加的，现在成了最有价值的诊断信息 ——
如果没有它，这次只会看到「全 401」，无法判断是「没收集到」还是「收集到但都不对」。

### 仍未解决的体感问题

`autoFetchToken` 最坏要走完所有候选（每个一次 curl，约 300ms），本次实测
从启动到页面完成 `09:49:38 → 09:49:52` = **14 秒**（含 SSH 拨号与页面加载）。
这个耗时只在「token 失效后首次连接」时出现，日常冷启动仍是 ~1s（见第二十四节）。
## 27. 熄屏/待机后整条 Wi-Fi 掉线（2026-10-30）

### 现象

手机放在那儿不动，过一阵就「连不上」。重开 App 也没用。

### 定位（这次有明确判据）

PC 侧三条证据：

```
18:48:54 sshd: Accepted password for xsj from 192.168.0.175   ← 手机当时还连得上
ping 192.168.0.175          → 不通
ip neigh 192.168.0.175      → incomplete（ARP 都回不了）
```

`incomplete` 是**决定性**的：它说明手机**根本不在 Wi-Fi 上**，不是「连着但隧道断了」。
所以隧道看门狗再勤快也没用——它只能重连，不能让射频回来。

顺带排除掉的：PC 侧 Wi-Fi 正常（RSSI -45dBm）、`dsh-web` 服务 active、
20 分钟内没有其它异常日志。

### 修法（两条，互补）

| 问题 | 修法 |
|---|---|
| 熄屏后射频进省电 / AP 清掉空闲客户端 → 整条 Wi-Fi 掉 | 前台服务持有 **WiFiLock**（`WIFI_MODE_FULL_LOW_LATENCY`，Q 以下退回 `HIGH_PERF`）|
| 网回来了却还要干等 45s 退避 | 注册 `registerDefaultNetworkCallback`，网络一可用就 `nudgeNow()` 清零退避并**打断睡眠** |

退避原本是 5s / 15s / **45s**（`SshTunnel.backoffMs`）。那个 45 秒与网络状态无关，
正是「网明明回来了还是连不上」的直接来源。

### 注意

- WiFiLock 需要 `android.permission.WAKE_LOCK`（清单已加）。
- 拿不到锁时只记日志、不影响隧道建立（个别 ROM 会拒绝）。
- 没有加 CPU 级 WakeLock：那能进一步保证看门狗在深度休眠里也跑，但耗电明显，
  暂不默认开启。若仍偶发「熄屏久了断」，再考虑作为开关提供。

### 27.1 同一现场的第二个成因：重启后没人去连（2026-10-30）

把 Wi-Fi 修好之后手机 ping 通了，但 SSH 依然没有任何连接 —— PC 侧证据：

```
ping 192.168.0.175          → 通
ip neigh                    → 3a:c8:51:41:f5:59（手机的正常 MAC，确实在 Wi-Fi 上）
sshd 近 15 分钟              → 零条 Accepted（没有人在连）
手机端口扫描 30000-50000     → 全闭（无线调试也关着，说明大概率重启过）
```

结论：**手机重启后 App 没在运行，而 App 没有开机自启** —— 没有任何人会去连电脑。
这解释了「怎么都连不上，而且毫无线索」。

修法：新增 `BootReceiver`（`BOOT_COMPLETED` / `QUICKBOOT_POWERON` / `MY_PACKAGE_REPLACED`），
在**用户上次确实连着**时（`PREF_WAS_CONNECTED`）自动把隧道接回来：

- 只恢复隧道（协议层），不启动界面 —— Android 12+ 限制后台启动 Activity，
  而且打开界面本来不必要：用户点开 App 时隧道已就绪，直接就是快的；
- 先把进程抬成前台（`TunnelService.start`）再建连，避免后台建连被冻结/省电打断；
- 标志只跟用户意图绑：连接成功置 true、**手动断开**置 false；临时掉线不清，
  因为那正是需要自动接回来的场景。

顺带解决覆盖安装：`MY_PACKAGE_REPLACED` 让每次装新 APK 后隧道也能自动回来。

### 27.2 定量结论：手机 Wi-Fi 省电（2026-10-30 19:30 实测）

同一时刻对比两条链路（各 40 包）：

| 链路 | 最小 | 中位 | 最大 | >50ms 占比 |
|---|---|---|---|---|
| PC ↔ 路由器（网关 .1） | 0.7ms | **4.0ms** | 81ms | 8% |
| PC ↔ 手机（.175） | 6.8ms | **134ms** | 406ms | **80%** |

路由器那段是健康的，问题只在**手机那段 Wi-Fi**。再做判定实验（同一台手机，间隔 2 秒两次测量）：

```
空闲（1 包/秒）            → 中位  46.6 ms（尖峰 119ms）
持续施加流量（20 包/秒 UDP）→ 中位   6.9 ms
```

**-85%**。这是 Wi-Fi 省电模式的教科书特征：空闲时射频休眠、等 DTIM 周期才醒
（本 AP `dtim period 2`、`beacon 100ms`，即约 200ms 一个唤醒窗口），
一有流量就保持清醒立刻降到 7ms。所以**不是信号弱、不是干扰、不是路由器排队**。

### 与「连不上」的因果链

1. 手机空闲 → 射频休眠，延迟上百毫秒（可忍受，但说明省电很激进）；
2. 长时间空闲 → 关联被 AP 老化清除（PC 侧 ARP 变 `incomplete`，实测到过）；
3. 隧道随之断掉；此时手机不在网上，任何重连逻辑都无从谈起；
4. 用户点亮手机 → 网回来了 → App 重连（19:48 前后 PC 日志里 25 秒内 3 次 `Accepted` 正是这次重连）；
5. 再次空闲 → 循环回到第 1 步。

### 修法

App 侧：前台服务持 **WiFiLock**（低延迟档优先，拿不到自动退到 HIGH_PERF）。
WiFiLock 的作用就是**关闭 Wi-Fi 省电**，直接消除上面的环节 1。

⚠️ 注意实现细节：被系统拒绝时 `acquire()` 通常**不抛异常**，只是 `isHeld` 仍为 false。
所以必须验证 `isHeld`，否则会「以为关掉了省电，其实什么都没做」。

路由器侧（可选，治环节 2）：开启 **Multicast to Unicast**（无线组播转单播），
空闲客户端就不必等 DTIM 窗口，关联也更不容易被老化清除。

## 28. 放弃保活，改为「重连可靠」（2026-10-31）

### 决定

用户明确：**这个软件不需要保活，只要重连可靠**。

### 移除

| 措施 | 原用途 | 为什么移除 |
|---|---|---|
| `TunnelService`（前台服务） | 让进程不进 cached 队列，隧道在后台存活 | 不保活就不需要；且它引入的「连接中无 FGS → 后台被冻结卡死」是新故障源 |
| `WiFiLock`（HIGH_PERF + LOW_LATENCY） | 关掉 Wi-Fi 省电，减少熄屏掉线 | 同上；且 Android 10+ 把 HIGH_PERF 映射成 LOW_LATENCY，`mPowerSaveDisableRequests` 始终为 0，本来就关不掉 |
| `FOREGROUND_SERVICE*` / `WAKE_LOCK` 权限 | 上述两者 | 无人使用 |
| 通知渠道 `dsh-tunnel` | 前台服务凭据 | 顺手在 `Notifier.ensureChannels` 里删掉设备上的残壳 |

### 保留并加强（重连可靠）

| 常量 | 原值 | 新值 | 理由 |
|---|---|---|---|
| `PROBE_TIMEOUT_MS` | 3s | **8s** | 探针要穿 SSH 隧道往返；链路 400ms 延迟 + TCP 重传时 3s 不够 |
| `PROBE_MISS_LIMIT` | 2 | **4** | 原值 + 3s 间隔 = **12 秒**就拆隧道，日志里出现过「连上 12 秒被自己拆掉」的死循环 |
| `PROBE_RETRY_MS` | 3s | **5s** | 配合同期放宽，单次抖动不再触发重建 |
| `LOCAL_READY_TIMEOUT_MS` | 15s | **30s** | 注释里自己写着「链路吃紧时见过 9–14s」，15s 会把已连上的拨号判死（`tune #N 未就绪（alive）`） |

另外保留：网络恢复立即重试（`nudgeNow`）、回到前台用真流量探针确认并重建。

### 预期行为

- App 在后台被冻结/回收：**视为正常**，回前台自动重建；
- 链路抖动几秒：不再拆隧道；
- 真断（持续约 40–50 秒不通）：重建。

## 29. 展开侧边栏时「跳变」（2026-10-31）

### 现象

点悬浮按钮展开侧栏时，内容区/会话栏先**闪一下再滑回来**。

### 根因（用无头 Chrome 按帧采样定位）

宿主的展开动画是**对 `grid-template-columns` 做过渡**：

```css
.pI_x6G_frame[data-animating]{
  transition: grid-template-columns var(--ds-transition-duration-slow) var(--ds-ease-in-out)
}
```

而我们的实现是「用 JS 把内联样式里的第一列改写成 0px」。两边改同一个属性，于是：

| 时刻 | 侧栏 x | 内容列 x | 说明 |
|---|---|---|---|
| 39–193ms | -287（屏外） | **280** | 宿主把第一列拉到 280px，内容被推走 |
| 212ms | 开始滑入 | 280 → 0 | 我们的 `dshhh-open` 才生效，内容滑回来 |

**为什么我们的状态晚了约 200ms**：`MutationObserver` 绑在 rail 节点上，
而宿主展开时会**替换**这个节点 —— 观察器从此监听的是一个游离节点，再也不触发，
只能等 500ms 的兜底轮询。

### 修法

1. **栅格覆盖改成纯 CSS，且只作用于窄屏**：

   ```css
   @media (max-width:520px){
     [class*=frame]{grid-template-columns: 0 minmax(0px,1fr) 0 !important; transition: none !important}
   }
   ```

   值恒定不变 → 宿主再怎么改内联样式，计算值也不变 → **栅格永远不动**，
   不再依赖任何 JS 时序；`transition:none` 顺手关掉宿主那套我们已经在对抗的动画。
2. **观察器改挂 `document.documentElement`（subtree + class 过滤）**：节点被替换也不受影响。
3. **轮询 500ms → 250ms**（兜底更快）。
4. 两处 `transform` 加 `!important`：宿主可能写内联 transform，会把我们的滑动顶掉。

### 验证（无头 Chrome，384×832，逐帧）

| | 修复前 | 修复后 |
|---|---|---|
| 内容列 x | 0 → **280** → 滑回 0 | **恒为 0** |
| `dshhh-open` 生效 | 延迟约 200ms | 首帧 |
| 侧栏滑动 | -287 → 0 | -287 → 0（约 190ms 平滑）|
