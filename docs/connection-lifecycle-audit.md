# 连接生命周期审计（2026-12-17，基线 d2ce425）

> 目的：为“收口 Kotlin/Rust 重复的重连、退避与 token 刷新所有权”留档。当前仍是三个半所有权：Rust `TunnelManager`（稳态 SSH 探针/重连）、Kotlin `DshApp` 初始失败退避引擎、`MainActivity` 回前台探针/强制重建，以及事件流/原生页各自的重试循环。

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

## 已知边界

- 不要重启/停止用户当前 `127.0.0.1:3080` 的 dsh web；token 轮换与服务重启验证应使用临时实例或隔离 profile。
- `$events` 为 owner stream：重开时 Host 会重投 pending waterfall；多客户端间先回 `result` 者结算，其余收 `cancel`。后台 `HarnessEventsClient` 的 `next` 只撤回自己的投递，不影响原生页卡片。
- 审批瀑布的可复现触发：会话 `workspace-write` + `approval=ask`，prompt 明确要求 `run_code` `timeoutMs=600000`，先让 bash 写入工作区外文件被拒，再带 `sandbox_permissions: danger-full-access` + `justification` 重试。提问瀑布：`tools.ask_user_question(...)`（web preset 为 legacy 阻塞模式，无 `wait` 字段）。

## 本次已落地（PR fix/native-followup）

- 原生页 RPC 401/403：刷新 launch token + 重建 `DshClient` 后重试一次；`clientGeneration` 递增驱动列表 / follow / `$events` 流重启。
- 流错误横幅的「重试」会强制重建客户端与 token 后再重启流（模拟器验证：杀 SSH 会话 → 错误横幅 → Rust 隧道自动重连 → 重试恢复）。
- 图片/文件附件端到端验证；PhotoPicker 数字媒体 id 规范为 `image.<ext>`；附件图片固定 280dp 宽、限高 240dp；附件 chip 出现时自动滚到底。
- 审批/提问卡片真实 waterfall 端到端验证；测试用 scratch 会话 `session-a4054505-fe9a-4862-b595-fdd3acb050be` 保留，测试文件已删除。
