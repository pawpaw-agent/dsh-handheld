# 连接生命周期审计（2026-12-17，基线 d2ce425）

> 目的：为“收口 Kotlin/Rust 重复的重连、退避与 token 刷新所有权”留档。当前仍是三个半所有权：Rust `TunnelManager`（稳态 SSH 探针/重连）、Kotlin `DshApp` 初始失败退避引擎、`MainActivity` 回前台探针/强制重建，以及事件流/原生页各自的重试循环。
>
> **2026-12-18 更新**：WebView 降级壳已整体移除（见下「第六步已落地」）。第三/五步里面向 WebView 的
> `connectWeb`、同 origin `offline→online` 唤醒、HTTP 401 令牌页/错误覆盖页、页面加载重试与保活 WebView 均已删除；
> 那些小节保留为历史记录，当前行为以「第六步」与「当前所有权」为准。

## 高优先级发现

| # | 问题 | 关键位置 | 影响 |
|---|---|---|---|
| F1 | `TunnelEvent::Base.changed` 在 `BaseCleared` 后永远为 false | `rust/dsh-core/src/tunnel.rs` | 稳态重连若本地端口漂移（3080→13080），WebView 与事件流仍连旧基址，UI 却显示已连接 |
| F2 | Kotlin 自动重试成功后不完成连接流程 | `DshApp.startRetryDial` / `MainActivity.onRetryStateChanged(0)` | 不取 token、不打开原生/网页，相位卡在「连接中…」；手动失败后用新配置重试成功也不落盘 |
| F3 | 事件流订阅未跟隧道/Token 生命周期同步 | `DshApp.syncEventsClient`、`HarnessEventsClient` | 离线时切通知开关后永久停摆；端口漂移/Token 刷新后仍连旧基址或白等退避 |
| F4 | 原生页恢复能力不足（本次已部分修复） | `NativeClientActivity.kt` | 401 自动换票 + 客户端世代重启 + 手动重试已实现；缺自动流重连、隧道/基址观察、前后台生命周期 |
| F5 | 原生页在前台时 `visibleActivities` 仍为 0 | `NativeClientActivity` 未调 `onActivityStarted/Stopped` | 开启通知时，用户看着原生页回合结束也会弹「任务完成」通知 |
| F6 | Rust supervisor 与 `MainActivity.revalidateTunnel` 两套健康/重建 | `MainActivity`、`tunnel.rs` | 回前台可能打断正在进行的 Rust 重连/退避；原生页默认路径不触发探针 |
| F7 | Token 刷新点分散、端口错配、`SshSession` 长锁 | `TokenFetcher`、`MainActivity`、原生页、`ssh.rs` | 401/服务重启后恢复不完整；手动改 remotePort 时验证错端口；token 抓取期间可能阻塞 `liveTunnel()`/探针 |

## 分步收口计划（先行为等价，再切换所有权）

1. **Rust 事件/策略**：新增 `TunnelPolicy`（连接尝试、探针节奏、初始/稳态退避序列与上限）、`RetryPhase`、`RetrySnapshot`、`TunnelEvent::Retry`；默认值等于现有常量；修正 `Base.changed`（跨 `BaseCleared` 记住上次报告基址）、成功后清 `last_error` 并重置失败计数；初始失败不 spawn 无主 supervisor。
2. **Rust `request_check_or_reconnect`**：前台/网络恢复统一调用：先做一次真流量探针，不健康则跳过 4 次 miss 直接重连；nudge 语义从“唤醒但还要等约 15s”改为立即检查/重连。
3. **DshApp 连接协调层**：统一 `PendingConnect` 与 `completeConnect`（失败自动重试成功也取 token、落盘、打开原生/网页、重置相位）；`refreshLaunchToken` 单飞（API cookie 过期只需用当前 token 重新 `/connect`，launch token 轮换才重抓）；`TokenFetcher` 使用真实 remotePort，未验证候选不覆盖有效 token；事件流生命周期挂 `Base` 更新/恢复/nudge，而非 `connected`。
4. **原生页自动恢复与前台计数**：`ensureClient` 以 `(base, token generation)` 为 key；观察 `DshApp` 连接/Token 世代，自动重开列表 events、follow、`$events`；pending 审批断开时清 `clientId` 并禁用提交，重连后由 Host 重投并按 eventId 去重；补 `onStart/onStop` 到 `DshApp`，原生页加断线/重连状态横幅。
5. **所有权收敛**：Rust `TunnelManager` 承接初始失败自动重试与倒计时事件；删除 Kotlin `DshApp` 初始退避引擎（`RETRY_*`/`retryTask`/`retryExecutor`）、`MainActivity.revalidateTunnel/rebuildTunnel`；Kotlin 只保留连接意图、pending 配置、token 协调、事件流与 UI 观察者；`ensureTunnel` 失败不再立即 `close()`。
6. **验证矩阵**：初始失败→自动重试成功（有倒计时+自动开屏+落盘）；持续失败到上限；稳态断线/端口漂移/nudge；断线期间切通知开关；原生页断线→自动恢复且审批卡只出现一次；服务重启 token 轮换；取消/断开/切主机必须赢；原生页前台不弹通知。

## 第二步已落地（`fix/connection-lifecycle-slice`）

- **F1**：`TunnelState` 新增 `last_reported_base`，`Base.changed` 跨 `BaseCleared` 比较上次报告基址；首次仍为 false；新增 Rust 单测。
- **F12**：`connect_once` 成功时清 `last_error`/`consecutive_failures`；supervisor 重连成功后按正常 30s 探针节奏继续。
- **F10（nudge）**：`nudge_now` 置 `force_reconnect`，supervisor 下一次循环若探针不健康则跳过 4 次 miss 直接 `connect_once`。
- **F1/F3（传播）**：`SshTunnel` 新增 `onBaseUpdated`（每次 Base 事件，含 changed=false）；`DshApp` 在已发布隧道上收到 Base 即 `syncEventsClient(base)`（同基址则 `HarnessEventsClient.nudgeNow()`，不同基址则重建订阅）；`syncEventsClient` 加 `@Synchronized` 防并发起两条事件流。
- **F2**：`DshApp.TunnelObserver` 新增 `onAutoRetryConnected(cfg, base)`；自动重试成功时通知观察者；`MainActivity` 抽出统一 `finishConnectedUi(base, label, persist)`，手动连接与自动重试成功共用 token/落盘/开屏收尾。修复 Spinner 首次 `onItemSelected` 异步回调被误判为「切换主机」从而取消自动重试的问题。
- **F5**：`NativeClientActivity` 接入 `onStart/onStop` → `DshApp.onActivityStarted/Stopped()`，原生页前台时 `visibleActivities=1`（模拟器日志确认）。
- **F7（部分）**：`TokenFetcher.fetch` 增加 `remotePortOverride`（手动连接传表单端口、自动恢复传保存端口、重建传 `cfg.remotePort`）并 `@Synchronized` 串行化；删除 `MainActivity` 重复的 `PREF_SERVER_TOKEN`。
- **模拟器验证**：杀测试 sshd → 冷启动失败显示「第 1 次重试，5 秒后」→ 恢复 sshd → 自动重拨成功 → 取 token → 落盘/开屏 → 原生界面打开；日志确认 `Activity started（可见数 2）` → `stopped（可见数 1）`。
- **原生页自动流重开（PR `fix/native-auto-reconnect`）**：`streamDown` 由 follow / `$events` 任一流断开置位；显示「会话流断开，正在自动重试…」，隧道不可用时每 3s 轮询（最多约 75s），可用后按 1.5→8s 退避 `reconnectClient()`（刷新 token + 重建 client + `clientGeneration++` 重启两流）；断开时清 `eventsClientId`，提交回执提示「事件通道尚未就绪」。模拟器验证：杀 SSH 会话 → 错误横幅/自动重试提示 → ≈18s Rust 隧道恢复、Base 更新唤醒 `DshEvents` → ≈4s 后原生自动刷新 token/重开流 → 状态回到「已连接会话流」、无横幅。

## 第三步已落地（`fix/rust-owned-foreground`）

- **F6**：删除 `MainActivity.revalidateTunnel` / `rebuildTunnel`（约 100 行 Duplicate 真流量探针 + 强制重建）；`onResume` 改为 `nudgeTunnelOnForeground()`：`app.sshTunnel?.nudgeNow()` + `app.syncEventsClient()`。熄屏/冻结后回前台由 Rust supervisor 统一检查/重连；`nudgeNow` 现在会立即检查并在不健康时跳过 miss 直接重连（Step 2 的 `force_reconnect`）。
- **F8（部分）**：`onTunnelBaseChanged` 改为 `connectWeb(base, switchScreen = (screen == Screen.WEB))`，连接屏/原生页不再被抢屏；`onTunnelAliveChanged(true)` 且当前在网页屏时推送 `offline→online` 唤醒页面自身重连（同 origin 不整页重载）。
- **模拟器验证**：杀测试 sshd 会话 → 回前台（resume + nudge）→ ≈0.5s 内 `reconnecting → connecting → connected`、`tunnel base updated`、事件流重新订阅/就绪、`refreshConnectState` 回到 tunneled=true。

## 第四步已落地（`fix/native-list-recovery`）

- 原生会话列表（空闲态）新增 `listStreamDown` 自动恢复：列表 `$events` 流断开后等 `DshApp.liveTunnel()` 恢复（每 3s，最多约 75s），再按 1.5→8s 退避 `reconnectClient()` 并 `refreshKey++` 重载会话列表；同时补齐断线期间漏掉的 `api-session/*` 事件。
- 模拟器验证：杀 SSH 会话 → ≈38s 后 Rust 隧道恢复、`Base` 更新唤醒处于 24s 退避中的 `HarnessEventsClient`（8ms 内重新 ready）→ ≈3s 后原生列表自动刷新 token/重建 client 并重载 21 条会话；全程未手动点刷新。

## 第五步已落地（`fix/token-coordinator`）

- 新增 `DshApp.refreshLaunchToken(tunnel, remotePortOverride)` 作为 launch token 刷新唯一入口：串行抓取（`TokenFetcher.fetch` 同步）→ 写 SecurePrefs → 递增 `tokenGeneration` → `syncEventsClient()`；所有 `TokenFetcher.fetch` 调用（冷启动/手动连接/自动重试收尾/401 重取/原生页 401 自动换票）改走该入口。
- 模拟器验证：冷启动 token 刷新日志 `token: 刷新成功（generation=1），同步事件流`，事件流仅订阅一次并正常就绪，原生界面打开。

## 第六步已落地（WebView 降级壳移除，2026-12-18）

- **冷启动判定**：新增纯逻辑 `StartupDecision`/`StartupFacts`（`ConnectDecisions.kt`，单测 `StartupDecisionTest`）与持久标记 `DshApp.PREF_AUTO_CONNECT`。冷启动：`liveTunnel()!=null` → 直接打开原生；否则 auto-connect 标记（或迁移旧版 `prefs["url"]` 非空）且保存的 SSH 配置可用 → `autoConnectSsh()`；否则停留连接屏（首次安装不复连）。连接成功统一在 `finishConnectedUi` 置 true；显式「断开连接」/取消连接/删除主机清 false（同时清旧 `url` 键，避免自动连接被旧键复活）。
- **连接成功固定原生**：删除 `preferNativeShell()`/`PREF_OPEN_NATIVE` 分支、连接屏「原生（实验）」入口与「连接后直接使用原生界面（实验）」开关；`autoConnectSsh`/`connectViaSsh`/`completeAutoRetryConnection`/`finishConnectedUi` 统一 `openNativeShell()`；主按钮/引导文案改为「连上并打开原生界面」「打开原生界面」「③ 打开原生界面」；`ConnectDecisions` 的 `OPEN_WEB` → `OPEN_NATIVE`、移除 `pageAlive`。
- **MainActivity WebView 栈删除**：WebView 创建/配置/Client/ChromeClient/DownloadListener、`WebZoom`、cookie/431 清空、`connectWeb`、401 令牌页 `showTokenPromptPage`/`reFetchTokenAndReload`、错误页覆盖层 `showOverlay/showErrorPage`、页面加载重试 `scheduleLoadRetry`、断线横幅、外链、文件选择/拍照 capture/麦克风权限/下载/BasicAuth、网页 BACK 阶梯、`EXTRA_OPEN_WEB onNewIntent`、`onPause` `pauseTimers` 全部移除；`root` 提升为字段，诊断页 `showDiagPage()` 改挂 `root`，`buildDiagText()` 删 WebView/`prefs[url]` 行、新增 auto-connect 状态。`WebZoom.kt`/`TunnelOrigin.kt` 及对应测试删除。
- **令牌失败 UX（原生侧）**：MainActivity 不再有网页令牌页；`connectViaSsh`/`finishConnectedUi` 在 token 为空时仍打开原生界面（行为保留），由原生页在 401/重连时走 `DshApp.refreshLaunchToken` 自动换票并提示。原生侧自动刷新与回前台 nudge 由原生页改动承接。
- **HostSwitcher 方案 A**：删除网页态胶囊、拖拽/位置记忆 `HostChipPos`（及 `HostChipPosTest`）、`onWebScreen`/`onPageLoaded`；保留底部主机弹层、健康记录、延迟探针、失败「换一台」、切换进度层；`STEP_LABELS` 的「③ 重新加载页面」改「③ 打开原生界面」，连接成功由 `onNativeOpened()` 标记完成。
- **回前台 nudge**：`MainActivity.onResume` 保留 `nudgeTunnelOnForeground()`（`app.sshTunnel?.nudgeNow()` + `syncEventsClient()`）；原生页自身的回前台 nudge 由原生页同批接入。
- **资源/Manifest**：删除 `RECORD_AUDIO`/`MODIFY_AUDIO_SETTINGS` 及语音相关注释；保留 `INTERNET`/`ACCESS_NETWORK_STATE`/`POST_NOTIFICATIONS`/`networkSecurityConfig`；FileProvider 保留（改用 `cache/shared` 给原生文件分享，`file_paths.xml` 由文件任务处理；MainActivity 拍照 capture 代码已删）。
- **编译验证**：`:app:compileDebugKotlin` 在本任务改动范围内无报错（并行中的其它原生页文件若未就绪会产生无关错误，见集成报告）。

## 第七步已落地（初始失败自动重试迁入 Rust，2026-12-20）

- **Rust**：`TunnelPolicy`（单次拨号 3 次 / 探针 30s、重试 5s、4 misses / 稳态 5-15-45s / 初始 5-15-30-60-120-300s、上限 40）作为唯一策略来源；`TunnelEvent::Retry` + `RetrySnapshot`（Waiting/Dialing/Succeeded/Exhausted、attempt、next_in_ms、last_error、base）+ `retry_snapshot()` 导出。`TunnelManager::start()` 首轮失败后保持 manager 存活并运行初始重试 supervisor；成功后转稳态 supervisor；Exhausted 后 `running=false` 等手动连接；`nudge_now()` 在初始等待中立即拨号并重置下一档为 5s。
- **Kotlin**：删除 `DshApp` 的 `RETRY_*`/`retryTask`/`retryExecutor`/`retryEpoch` 与整个初始退避引擎；`ensureTunnel` 首轮失败时发布隧道对象并同步首个 Waiting 快照；`DshApp` 把 `RetrySnapshot` 映射为原有 `TunnelObserver.onRetryStateChanged/onAutoRetryConnected`；`SshTunnel` 转发 `TunnelEvent.Retry`；网络恢复只调用 `nudgeNow()`；`ConnectController` 在 Exhausted 时刷新失败提示。
- **模拟器验证（12:53）**：关停测试 sshd 冷启动 → 界面「自动重试中 / 第 N 次重试」→ 5s、15s、30s 档依次触发；恢复 sshd 后回前台 nudge 立即跳过剩余 30s 等待，attempt=3 成功 → 事件流就绪 → 自动刷新 token → 打开原生页（NativeClientActivity topResumed）。
- **未测**：40 次 Exhausted 实机路径、后台上网回调 nudge、进程被杀期间重试恢复；详见 `docs/known-issues.md` 第三批限制。

## 当前所有权（2026-12-20 更新）

| 职责 | 唯一所有者 | 说明 |
|---|---|---|
| SSH 建连 / 转发 / 真流量探针 / 稳态重连与退避 / nudge / 基址事件 | Rust `TunnelManager` | 每次拨号最多 3 次；稳态 5/15/45s 退避；`Base.changed` 跨清除记住上次基址 |
| 初始失败后的自动重试序列（6 档 / 40 次 / 倒计时 / 取消） | Rust `TunnelManager`（`TunnelPolicy` + `Retry` 事件/快照） | Kotlin `DshApp` 只把 `RetrySnapshot` 映射成 `TunnelObserver` 状态；失败 manager 保持存活；耗尽后 `running=false` 等手动重连 |
| 回前台 / 网络恢复触发 | Rust nudge（`DshApp` 转发） | `MainActivity.onResume` 保留 nudge + `syncEventsClient()`；原生页回前台 nudge 由原生页接入；不再自跑探针/强制重建 |
| Token 刷新 | `DshApp.refreshLaunchToken` | 唯一入口；`TokenFetcher` 同步串行 + 真实 `remotePort` |
| App 级事件流订阅 | `DshApp.syncEventsClient` | 加锁防重复；同基址 nudge 长退避，异基址重建订阅 |
| 连接屏（含诊断页、主机管理、通知开关） | `ConnectController` + `NativeConnectScreen`/`NativeConnectOverlays`（`MainActivity` 仅窗口/生命周期/系统入口） | 不自行重建隧道；冷启动走 `StartupDecision`（显式自动连接开关，缺省 true / 旧 url 迁移）；连接成功固定打开原生界面；诊断由 `buildConnectDiagnostics` 提供 |
| 令牌失败 UX / 401 重取 | `NativeClientActivity`（1.5 步）+ `DshApp.refreshLaunchToken` | MainActivity 不再有网页令牌页；token 为空仍打开原生，由原生页自动换票/重试 |
| `session/follow` / `$events` / 列表自动恢复 | `NativeClientActivity` | 断线后等隧道恢复，再重建 client/重开流；待审批提交在通道未就绪时提示 |
| 审批 / 提问卡片 | `NativeClientActivity` | 真实 waterfall 渲染 + `$events/result` 回执；Host 重投 pending 按 eventId 去重 |

## 后续设计债（非阻塞，按需推进）

- ~~初始失败退避序列迁入 Rust~~（第七步已完成）：Rust `TunnelPolicy` + `Retry` 事件/快照，Kotlin 旧 `RETRY_*`/`retryTask`/`retryExecutor` 已删除。
- `DshApp` 统一 `PendingConnect`/`completeConnect`（当前仅自动重试成功路径统一走 `finishConnectedUi`）。
- 原生页自动刷新 launch token 与回前台 nudge（与第六步配套，原生侧完成）。
- Token：区分 API cookie 过期（用当前 token 重新 `/connect`）与 launch token 轮换（才重抓）；未验证候选不覆盖有效 token；`SshSession` 长锁优化。
- 原生页：观察 `DshApp` 连接/Token 世代替代错误后 3s 自轮询；待审批卡片断开期间禁用态；首次列表加载失败自动重试。
- 真机回归矩阵（当前为模拟器 + JVM CI 验证）。

## 已知边界

- 不要重启/停止用户当前 `127.0.0.1:3080` 的 dsh web；token 轮换与服务重启验证应使用临时实例或隔离 profile。
- `$events` 为 owner stream：重开时 Host 会重投 pending waterfall；多客户端间先回 `result` 者结算，其余收 `cancel`。后台 `HarnessEventsClient` 的 `next` 只撤回自己的投递，不影响原生页卡片。
- 审批瀑布的可复现触发：会话 `workspace-write` + `approval=ask`，prompt 明确要求 `run_code` `timeoutMs=600000`，先让 bash 写入工作区外文件被拒，再带 `sandbox_permissions: danger-full-access` + `justification` 重试。提问瀑布：`tools.ask_user_question(...)`（web preset 为 legacy 阻塞模式，无 `wait` 字段）。

## 第一步已落地（PR #37 `fix/native-followup`）

- 原生页 RPC 401/403：刷新 launch token + 重建 `DshClient` 后重试一次；`clientGeneration` 递增驱动列表 / follow / `$events` 流重启。
- 流错误横幅的「重试」会强制重建客户端与 token 后再重启流（模拟器验证：杀 SSH 会话 → 错误横幅 → Rust 隧道自动重连 → 重试恢复）。
- 图片/文件附件端到端验证；PhotoPicker 数字媒体 id 规范为 `image.<ext>`；附件图片固定 280dp 宽、限高 240dp；附件 chip 出现时自动滚到底。
- 审批/提问卡片真实 waterfall 端到端验证；测试用 scratch 会话 `session-a4054505-fe9a-4862-b595-fdd3acb050be` 保留，测试文件已删除。

## 连接页与连接逻辑重新设计（2026-12-19，feat/connect-redesign）

用户提出「重新设计连接页面和逻辑」。隧道的唯一所有者（Rust `TunnelManager`）、初始失败自动重试（Kotlin `DshApp`）、token 刷新（`DshApp.refreshLaunchToken`）均不变；收口的是「连接屏」这一层的 UI 状态与交互编排：

- 删除旧 `MainActivity` 的 View 建立/更新代码（约 1900 行）、`HostSwitcher`（弹层/进度层/探针/健康记录 UI，约 740 行）、`UiKit` 与旧 `ConnectDecisions` 交互决策；`HostHealth` 抽为独立 `HostHealth.kt`；`MainActivity` 改为 `ComponentActivity` + Compose，仅保留沉浸窗口、生命周期、文件/通知权限入口、剪贴板与诊断文本落地。
- 新增 `ConnectModels.kt`（单一 `ConnectUiState` + `ConnectPhase` + 表单校验/转换、动作表、文案）、`ConnectController.kt`（连接意图、attempt 代数、隧道/重试观察者、重试 ticker、主机探针/健康记录、自动连接/通知偏好、诊断收集、返回键处理）、`ConnectActions.kt`、`NativeConnectScreen.kt`/`NativeConnectOverlays.kt`。
- 行为变化（有意）：主机弹层选中另一台只切换并断开旧连接/旧重试，不再自动拨号；已连接时展开表单主按钮为「保存并连接」，另有「保存」可只落盘；自动连接改为显式开关（缺省 true），取消/断开/删除不再改写它；旧 `url` 迁移为 true 后清理；重试期间编辑/添加会停旧自动重试；连接页主题跟随系统。
- 仍属设计债：初始失败自动重试仍由 Kotlin `DshApp` 驱动（迁 Rust `TunnelPolicy`/`Retry` 事件未做）；UI 取消只作废本地 attempt 并 `closeTunnel()`，挂起拨号迟到回程已有代数守卫但本轮未实机挂起验证；Rust supervisor 稳态重连的 `Reconnecting` 路径未实机强制触发。
