# dsh-handheld 0.2.9-webview

> 安装、许可、依赖上限的公共部分见 [`releasing.md`](releasing.md)。本页只写本版差异。

`v0.2.0` 之后 0.2.1–0.2.8 未单独发版。本版是这条开发线的最终状态：**WebView-only** 架构定案，
SSH 内核从 dropbear 换成 Rust，连接页改为本地 H5，并完成多主机凭据隔离、连接恢复与诊断加固。
versionCode 52。

## 🧭 界面：WebView-only 定案

- 全屏 WebView 加载 dsh 官方前端，页面零注入；远程页不注入 `NativeBridge`，BACK 回到本地连接页（切换/编辑电脑、打开网页、断开连接）。
- 本地 H5 连接页（`assets/ui/index.html`）：深/浅色自适应；连接状态、自动重试倒计时、主机卡片、主机编辑底部弹层（名称/地址/SSH 端口/账号/密码或私钥文件+口令/高级端口）、删除确认、TCP 测试、启动自动连接、任务完成提醒、重置信任主机、运行诊断（可复制）、版本信息。
- 0.2.1–0.2.8 期间开发过的原生 Compose 界面（聊天/设置/文件/终端/Jobs/自动化/插件/Agent Teams/Goal）及相关依赖已整体移除；页面能力交回 dsh 自身。

## 🦀 SSH 内核：dropbear → Rust

- Rust `TunnelManager` 接管完整隧道状态机：russh 连接、密码与私钥认证（OpenSSH/PEM，支持带口令私钥）、known_hosts 校验与 TOFU、本地端口转发。
- 真流量健康探针：30s/5s 节奏、连续 4 次失败重建、5s/15s/45s 退避、`nudge` 立即重试、网络恢复唤醒、失败原因与事件队列。
- token 自动获取：收集 journald/运行日志候选并逐个回环验证；`DshClient` 完成 unary RPC（会话列表/事件/创建/提示/取消等），并在共享 `/api/remote.mux` WebSocket 上按 `streamId` 多路复用（`session/follow`、`$events`、`workspace/follow`）。
- 旧 dropbear 二进制、构建脚本与许可证资产删除；Rust 核心仅构建 arm64-v8a（APK 内 `libdsh_core.so` 只有 arm64-v8a，JNA 的 `libjnidispatch.so` 仍包含其自带各 ABI）。

## 🔐 连接、认证与多主机

- 多主机凭据隔离：主机列表、活动项与兼容项作为同一快照提交；密码、私钥口令和主机列表用 AndroidKeyStore AES-GCM（`enc.v1.`）加密，加密失败不降级写明文；无法解密或解析的数据不自动重写；旧明文仅在迁移成功后替换。
- 每次拨号先预留代号；取消或切换电脑立即使旧结果失效；UI 与连接管理器共同去重。
- 只使用本次拨号验证过的启动令牌；移除旧全局 `server_token`；切换拨号时等待共享 Cookie 清理后再导航。
- 401 与明确的认证拒绝触发换票/刷新，网络超时、限流与服务端 5xx 不触发；事件订阅跟随可用隧道与令牌，收到 ready 后重置退避。
- 主机编辑按提交前后配置决定是否断开与回收不再引用的私钥；桥调用执行前复核文档身份，超时只取消尚未执行的排队操作。
- 修复快速确认删除两台不同电脑时第二次操作被忽略：400 ms 防连点按主机 id 生效。
- WebView 渲染进程退出后重建视图并返回连接页（仅覆盖 `onRenderProcessGone`，不覆盖整个应用进程被杀）。

## 📊 诊断与日志

- 诊断快照直接从已发布状态按白名单取值，不再在主线程做最长约 8 秒的 HTTP 探测；主动检测改为独立按钮，异步结果只发送给发起检测的本地页面，切换隧道后失效。
- 普通事件在分发前脱敏；不主动记录主机标签、会话标题、工作目录、下载文件名或完整导航 URL；历史文件读取时再次过滤常见凭据；不自动上传。
- 内存时间线按条数（最多 600 条）与 UTF-8 字节（96 KiB）双限额；`diag.log` 每代 256 KiB、保留一代 `.1`，使用 `.part` 原子替换；最近一次未捕获的 Java 异常单独写入 `diag.crash`，不随普通日志轮转。

## 🌐 WebView 能力

- 顶部加载进度条；`http/https` 外链交给系统浏览器；下载走 DownloadManager（带 cookie/UA）；`<input type=file>` 文件选择/拍照 capture；麦克风权限（`RECORD_AUDIO`，仅放行隧道页面）与语音输入；Basic Auth；页面缩放（默认 85%，关闭双指/双击缩放）；多窗口探针；沉浸式全屏；跨 Activity 保活的进程级 WebView。
- 明文流量仅允许设备回环；`allowBackup="false"`；发布包不可调试；签名材料只经 CI 注入、不入库。

## 🧪 验证

- 本地验证记录见 [known-issues.md](known-issues.md) 2026-12-29 节：178 项 JVM 测试、22 项 Chrome 交互测试、Rust 69 项通过 / 5 项忽略。
- Android 15 模拟器使用合成 SSH/HTTP 工作台覆盖：v51 升级、同端口切换、拨号与取票中取消、离线自动恢复、持续 401、渲染进程退出、改名与连续删除后冷启动。
- **尚未完成**：未在真机安装 v52；未验证真实工作台事件推送与长时间断网。真机验证后再按需补记。

## 📦 升级

- 签名与 0.1.3 起的正式版一致（`a9401663…78e7`），可直接覆盖安装 0.1.3 及以上的正式发布版（含 0.2.0）；versionCode 52。
- minSdk 26 / targetSdk 35 / compileSdk 37；Rust 核心仅支持 arm64-v8a。
- 依赖：`androidx.core:core-ktx:1.18.0`、JNA 5.19.1、Rust 核心（russh/tokio/reqwest/tokio-tungstenite/UniFFI 等）。详见 [releasing.md](releasing.md)。
