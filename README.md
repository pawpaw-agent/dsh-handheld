# dsh-handheld

**把 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（`dsh`）装进口袋的 Android 客户端。**

> **2026-12-28 WebView-only**：App 只保留 **WebView 壳 + Rust 核心库（SSH 隧道 / dsh 协议 / token / 连接状态机）**；原生 Compose UI、原生连接页、设置/文件/终端/Jobs 等原生界面代码与 Compose/Robolectric/Roborazzi/第三方 UI 依赖已在本轮彻底删除。下文标注「原生界面」的历史段落已归档（见 `docs/native-mobile-web-parity-plan.md`）。

**服务端零改动**：不用装服务端插件，也不需要 `--host 0.0.0.0`。

```
UI：WebView 壳（旧 View 连接屏/多主机/网页壳）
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

### WebView 壳（唯一界面）

- **全屏 WebView** — 加载 dsh 官方前端（对话/轨迹、设置、插件、Agent Teams、Goal、语音、终端、文件、交付物等直接与桌面 Web 一致）；页面零注入。
- **连接屏与多主机** — 旧版黑白色 View 连接屏 + UiKit + HostSwitcher：多主机列表/新增/保存/删除、TCP 延迟探针、上次结果、网页态可拖动主机胶囊、底部主机弹层与快速切换、失败换一台。
- **SSH + token 双重认证** — 密码/私钥登录（Rust 核心解析 OpenSSH/PEM 与 known_hosts TOFU）；自动提取并验证 dsh 启动 token，服务重启自动换票；401/431 自动清 cookie jar 后重新走 token 交换。
- **隧道可靠重连** — Rust `TunnelManager` 状态机（连接/认证/本地转发、真流量探针、退避重试、nudge 立即重试）；网络恢复/回前台立即拨号；隧道端口漂移时自动重载 WebView，同 origin 恢复时推 `offline→online` 让页面自行重连。
- **WebView 能力** — 顶部加载进度条、错误页（重试/换服务器/诊断）、Basic Auth 弹窗、外链交给系统浏览器、下载走 DownloadManager（带 cookie/UA）、`<input type=file>` 选择与拍照 capture、麦克风权限（`RECORD_AUDIO` + WebView 授权）、页面缩放（WebZoom）、多窗口探针。
- **连接设置 / 诊断 / 通知** — 连接设置（启动时自动连接、任务完成提醒、重置已信任电脑身份、版本号）；全屏诊断（上次退出原因、当前状态、内存/磁盘日志、复制）；任务完成通知（默认关闭，Android 13+ 运行时权限）。
- **已移除** — 原生 Compose 连接页/界面层、原生聊天/设置/文件/终端/Jobs/自动化/插件/Agent Teams/Goal、Compose 依赖、markdown-renderer、Highlights、jsoup、AndroidSVG、PDFBox、Termux terminal-emulator、Robolectric/Roborazzi 及全部 golden；WebView 页面注入层自 2026-11-05 起已移除。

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

工具链：AGP 9.4（内置 Kotlin 2.2.10）、JDK 21、compileSdk 37、targetSdk 35、minSdk 26。

- UI：仅 Android View 连接屏（`MainActivity`/`UiKit`/`HostSwitcher`）+ 系统 WebView；无 Compose、markdown-renderer、Highlights、jsoup、AndroidSVG、PDFBox、Termux terminal-emulator 等原生 UI 依赖。
- `androidx.core:core-ktx:1.18.0`（FileProvider/Compat）。
- Rust core：UniFFI 0.33、russh、tokio、reqwest、tokio-tungstenite、serde_json、uuid；JNA AAR 加载 `libdsh_core.so`。
- 单测（test 依赖，不进 APK）：JUnit 4 + `org.json`；纯 JVM 逻辑测试，无 Robolectric/Compose/Roborazzi。CI `test` job 运行 `:app:testDebugUnitTest`。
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

> **2026-12-28 最终决定：WebView-only；原生 Compose UI 已彻底删除。** 历史：注入层 2026-11-05 移除（宿主 DOM 无版本契约，升级即静默失效）；WebView 壳 2026-12-18 移除、2026-12-28 切回；原生 UI 代码/依赖/测试 2026-12-28 全部移除。历史记录见 `docs/archive/mobile-adaptation.md`、`docs/archive/mobile-ui-verification.md` 与 `docs/native-mobile-web-parity-plan.md`。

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
  app/                         # App 本体（唯一模块，WebView-only）
    src/main/java/com/dshhandheld/
      app/                     # MainActivity（View 连接屏 + WebView 壳）/ DshApp（隧道/重试/事件流/通知）/ HostSwitcher+UiKit+WebZoom+TunnelOrigin+HostChipPos / HostHealth / SshConfig+SshHosts / TokenFetcher / Notifier / DiagLog
      core/                    # RustCore：UniFFI 生成绑定的薄包装
      uniffi/                  # 生成的 Kotlin 绑定（scripts/gen-rust-bindings.sh，勿手改）
      protocol/                # SshTunnel（Rust SshSession 编排）/ HarnessEventsClient
      diag/                    # DiagLog
    src/test/                  # 纯 JVM 单测（SshConfig/SshHosts/HostHealth/HostChipPos/token 错误映射/隧道提示）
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

选它的**历史理由**是当时 vendored 了 7 个 GPLv3-only 的 Termux `terminal/io/*` 文件 —— 那些文件与原生终端已于 2026-09-25 一并删除；原生 Compose UI 与 terminal-emulator 依赖亦已于 2026-12-28 全部移除。是否换许可证由版权人决定，且换许可不追溯已发布的旧版本。

APK 里实际打包的第三方组件（当前）：

| 组件 | 许可证 | 位置 |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | Gradle 依赖 |
| JNA (`net.java.dev.jna:jna`) | Apache-2.0 / LGPL-2.1 双许可 | Gradle 依赖 |
| Rust 核心及其 crates | 本项目 GPL-3.0；第三方 crates 许可证见 `rust/Cargo.lock` 与各自包内声明 | `libdsh_core.so` |

旧版随 APK 打包的 Dropbear 二进制及其许可证文本已随 Rust SSH 内核替换移除。
