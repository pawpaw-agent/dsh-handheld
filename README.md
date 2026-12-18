# dsh-handheld

**把 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（`dsh`）装进口袋的 Android 客户端。**

默认使用 **Kotlin Compose 原生界面 + Rust 核心库（SSH 隧道 / dsh 协议 / token / 连接状态机）**；完整 dsh WebView 界面保留为**降级模式**（原生页头部「网页」按钮直达）。
**服务端零改动**：不用装服务端插件，也不需要 `--host 0.0.0.0`。

```
UI：Compose 原生界面（默认，实验状态） + WebView 降级模式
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

### WebView 降级模式

- **看 dsh 网页** — 全屏 WebView 加载 dsh 官方前端，功能与桌面端一致（Markdown、代码高亮、会话树、设置页、模型管理、终端面板等）。
- **内置 Rust SSH 隧道** — `russh` 实现本地端口转发，固定 `3080`（被占用时回退 `13080`）。认证支持**密码**与**私钥**（OpenSSH / PEM，**支持带口令私钥**），私钥可用系统文件选择器导入。
- **隧道自动重连** — 拨号失败自动退避重试（5s → 15s → 30s → 60s → 120s → 300s 封顶），连接屏显示「第 N 次重试，X 秒后」；网络恢复立即拨号；网页态断线时顶部出现横幅。
- **多主机 / 快速切换** — 连接屏主机列表（新建 / 就地保存 / 删除）；网页顶部「⇄ 当前主机」胶囊可拖动、记忆位置，切换带进度层与失败回退。密码按主机分别加密存储。
- **token 全自动** — App 从服务端自动提取并验证启动 token，服务重启后无需手动更新；失败时回退连接屏手动填写。
- **任务完成提醒** — dsh 生成结束时 App 本地发通知（默认关闭，连接屏「任务完成时提醒我」开启）。
- **语音输入** — App 代申请麦克风权限，并只放行隧道页面的音频采集。
- **外链交给系统浏览器** — 仅放行 `http/https`。
- **页面缩放** — 默认 85%，双指/双击缩放关闭防误触。
- **连接屏刻意去术语** — 只出现「电脑地址 / 登录账号 / 电脑登录密码」与主机管理，主按钮只做一件事：连上并打开 dsh 网页。

### 原生模式（Compose，默认入口）

连上隧道并取得 token 后，在连接屏品牌行点 **「原生（实验）」** 进入；WebView 主流程不变，随时「关闭」回到连接屏。
连接成功（手动或冷启动自动恢复）后**默认直接进入原生界面**；连接屏的 **「连接后直接使用原生界面（实验）」** 开关默认开启，关闭后连接成功则改回打开 WebView。原生页头部 **「网页」** 按钮可随时切回 WebView 降级模式（设置页、终端、语音等尚未在原生页实现的功能仍可用网页完成）。

原生页视觉按 dsh web 的深色主题重做（设计 token 取自 MIT 许可的 `@deepseek-ai/dsh-client-ui-theme`）：背景 `#151517`、侧栏 `#1B1B1C`、气泡/输入卡 `#2C2C2E`、选择器 `#353638`、浮起面 `#43454A`、强调蓝 `#7AAAFF`；圆角 12/20/28；用户消息右侧圆角气泡、助手消息全宽 Markdown、工具调用为紧凑灰色行；输入区是 28dp 圆角面板（`+` 附件菜单、发送方式、圆形蓝色发送键），键盘弹出时自动避让；会话列表、搜索、工作区选择、会话菜单、重命名均为独立页面或底部 sheet。

当前原生页已实现：
- **会话列表** — `session/list` 加载，订阅 `$events` 实时应用 `api-session/added|removed|status|activity` 事件；支持手动刷新。
- **会话聊天** — `session/follow` WebSocket 流解析 snapshot / event，渲染 user / assistant / tool 消息；助手消息用 [multiplatform-markdown-renderer](https://github.com/mikepenz/multiplatform-markdown-renderer)（Material3 / GFM）渲染，代码块由 [Highlights](https://github.com/SnipMeDev/Highlights) 语法高亮（带语言标签与复制按钮）。
- **发送与停止** — 输入框调用 `session/prompt(queue/steer)`；按 `turn/start` / `turn/end` 跟踪生成状态，运行中可「停止」调用 `session/cancel`。
- **会话失效自愈** — dsh API cookie 失效导致 RPC 401 时，原生页自动刷新 launch token、重建 Rust `DshClient`，并让列表 / `session/follow` / `$events` 流按客户端世代重启；流错误时显示可点「重试」的错误横幅（模拟器验证：杀 SSH 会话 → 错误横幅 → Rust 隧道自动重连 → 重试刷新 token 后恢复）。
- **连接恢复（所有权收口第一步）** — 初始失败自动重试成功后统一走 token / 配置落盘 / 开屏收尾（不再停在「连接中…」）；Rust `TunnelManager` 跨 `BaseCleared` 记住上次基址（端口漂移仍触发 `Base.changed`）、成功重连清错误与失败计数、`nudgeNow` 跳过 4 次 miss 立即重连；每次 `Base` 更新即同步/唤醒 `HarnessEventsClient`；原生页计入 `visibleActivities`（原生页在前台时不再弹「任务完成」通知）；`TokenFetcher` 串行化并使用本次连接的真实远端端口。
- **Token 刷新单一入口** — `DshApp.refreshLaunchToken(tunnel, remotePortOverride)` 统一串行抓取、写 SecurePrefs、递增 tokenGeneration 并同步事件流；冷启动/手动连接/自动重试/401 与原生页（401 自动换票/手动重试）不再直接调用 `TokenFetcher`。
- **回前台/网络恢复单一入口** — `MainActivity` 不再自行跑探针与强制重建（`revalidateTunnel`/`rebuildTunnel` 已删除）；回前台统一调用 Rust `SshTunnel.nudgeNow()`（打断退避、探针不健康则跳过 4 次 miss 直接重连）并 `syncEventsClient()`；WebView 同 origin 恢复时推 `offline→online` 唤醒页面，异 origin 由 `Base.changed` 重载且不抢屏（模拟器验证：杀 SSH 会话后回前台 ≈0.5s 内 `reconnecting → connected`，事件流随即恢复）。
- **断线自愈（原生页）** — `session/follow` 或 `$events` 任一流断开后，页面显示「会话流断开，正在自动重试…」并等待 Rust 隧道恢复；隧道可用后自动刷新 token、重建 `DshClient` 并重启两个流（模拟器验证：杀 SSH 会话 ≈18s 后隧道恢复，随后自动重连/刷新会话，无需点「重试」；错误横幅与「重试」仍保留为兜底）。pending 审批/提问在新 `$events` 流上由 Host 重投；断开期间提交会提示「事件通道尚未就绪」。会话列表页（空闲态）的 `$events` 也走同样的自动恢复：隧道恢复后自动刷新 token/重建 client 并重载列表，补齐断线期间漏掉的会话（模拟器验证：杀 SSH 会话 ≈38s 后隧道恢复、`DshEvents` 被 Base 更新立即唤醒，≈3s 后列表自动重载）。
- **历史分页** — 按 snapshot 的 `hasMore` / `cursor`，顶部「加载更早」通过 `session/events(beforeSeq)` 前插旧消息。
- **审批与用户提问** — 订阅 `$events` 的 waterfall，显示「允许一次 / 拒绝」或问题选项/自由文本卡片，通过 `$events/result` 回执；其它 waterfall 自动回 `next`。模拟器端到端验证：沙箱升级审批卡片（允许一次 → 命令执行 → `approval/decided: allowed-once`）与单选提问卡片（选项高亮 → 提交 → 模型收到 answers 并续跑）。
- **新建会话** — 读取 `workspace/follow` baseline 选择工作区（或默认目录）后 `session/create`。
- **会话操作** — 打开会话先读 `session/state` 初始 running；「⋯」菜单支持重命名（`session/rename`）与复制会话（`session/fork` 最新完整轮次前缀）。
- **搜索** — `session/search` 内容搜索；服务端未启用索引时回退本地标题/路径匹配并提示。
- **附件** — `+` 菜单选择图片（base64 `image` part，发送后在消息中通过 `session/attachment` 拉取并渲染）与文件（`fileUploads/upload` 取 `receiptId` 后用 `file` part）。模拟器端到端验证：图片 + 文本文件同时发送，模型可看到图片与文件内容；PhotoPicker 只暴露数字媒体 id 时附件名会规范为 `image.<ext>`。

已知限制：原生模式仍需先在连接屏建立隧道与 token；语音、终端、设置页等仍依赖 WebView 降级；初始失败后的自动退避重试仍由 Kotlin `DshApp` 引擎驱动（已明确为该阶段唯一所有者；后续可迁入 Rust `TunnelPolicy`/`Retry` 事件，见 `docs/connection-lifecycle-audit.md` 的「当前所有权」与「后续设计债」）；尚未在真机全面回归。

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

工具链：AGP 9.4（内置 Kotlin 2.2.10）、JDK 17、compileSdk 36、targetSdk 35、minSdk 26。

- Compose 原生 UI：Compose BOM 2026.06.01、activity-compose 1.12.4、Material3、coroutines-android 1.10.2。
- 原生 UI 开源组件（均按当前 AGP 9 内置 Kotlin 2.2.10 选版本，升级前先验证 Kotlin metadata 兼容性）：
  - `com.mikepenz:multiplatform-markdown-renderer-m3:0.38.1` + `multiplatform-markdown-renderer-code:0.38.1`（Apache-2.0；0.39+ 由 Kotlin 2.3/2.4 编译，当前工具链不可消费）
  - `dev.snipme:highlights:1.2.0`（Apache-2.0，Markdown 代码块语法高亮）
  - 图标：从 `com.composables:icons-lucide-android:2.2.1`（ISC）中只抽取所需 Lucide VectorDrawable 到 `res/drawable/lucide_ic_*.xml`，不引入整包依赖
  - 字体：Montserrat SemiBold/Medium（品牌字）与 JetBrains Mono Regular（代码），SIL OFL 1.1；许可证文本见 `android/app/src/main/assets/licenses/`
- 原生 UI 回归测试（test 依赖，不进 APK）：Robolectric 4.18.1、Compose `ui-test-junit4`、Roborazzi 1.82.0（Apache-2.0）+ `ui-test-manifest`。JVM 上真实渲染审批/提问卡片并校验点击/回执 JSON（`NativeCardUiTest`）与截图 golden（`NativeCardScreenshotTest`，基线在 `android/app/src/test/screenshots/`）。CI 的 `test` job 运行 `:app:verifyRoborazziDebug`；更新截图基线用 `:app:recordRoborazziDebug`。
- `androidx.core:core-ktx:1.18.0`（compileSdk 36 下的上限；1.19.0 需要 compileSdk 37，单列一步升级）。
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

> **决定：WebView 模式不做任何页面注入，页面交给 dsh 原版；原生模式使用自研 Compose UI。**

历史上的注入层已整体移除（最后一次 2026-11-05），根因是宿主 DOM 无版本契约、升级即静默失效。详见 [`docs/archive/mobile-adaptation.md`](docs/archive/mobile-adaptation.md) 与 [`docs/archive/mobile-ui-verification.md`](docs/archive/mobile-ui-verification.md)（历史记录）。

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
      app/                     # MainActivity（连接屏 + WebView 壳）/ NativeClientActivity（Compose 原生页）/ DshWebDesign（web 风格设计系统与组件）/ DshApp / HostSwitcher / SshConfig+SshHosts / TokenFetcher / WebZoom …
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

选它的**历史理由**是当时 vendored 了 7 个 GPLv3-only 的 Termux `terminal/io/*` 文件 —— 那些文件与原生终端已于 2026-09-25 一并删除；是否换许可证由版权人决定，且换许可不追溯已发布的旧版本。核对见 [`docs/releasing.md`](docs/releasing.md)「许可」一节。

APK 里实际打包的第三方组件（当前）：

| 组件 | 许可证 | 位置 |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | Gradle 依赖 |
| Compose / activity-compose / coroutines | Apache-2.0 | Gradle 依赖 |
| JNA (`net.java.dev.jna:jna`) | Apache-2.0 / LGPL-2.1 双许可 | Gradle 依赖 |
| `multiplatform-markdown-renderer` / `-code` / `org.jetbrains:markdown` | Apache-2.0 | Gradle 依赖 |
| `dev.snipme:highlights` | Apache-2.0 | Gradle 依赖 |
| Lucide icons（只抽取所需 VectorDrawable） | ISC | `res/drawable/lucide_ic_*.xml`、`assets/licenses/License-Lucide-ISC.txt` |
| Montserrat | SIL OFL 1.1 | `res/font/montserrat_*.ttf`、`assets/licenses/OFL-Montserrat.txt` |
| JetBrains Mono | SIL OFL 1.1 | `res/font/jetbrains_mono_regular.ttf`、`assets/licenses/OFL-JetBrainsMono.txt` |
| Rust 核心及其 crates | 本项目 GPL-3.0；第三方 crates 许可证见 `rust/Cargo.lock` 与各自包内声明 | `libdsh_core.so` |

旧版随 APK 打包的 Dropbear 二进制及其许可证文本已随 Rust SSH 内核替换移除。
