# dsh-handheld

**把 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（`dsh`）装进口袋的 Android 客户端。**

完整 dsh Web 界面 + 内置 SSH 隧道。**服务端零改动**：不用装服务端插件，也不需要 `--host 0.0.0.0`。

```
App（全屏 WebView）
   └─ 内置 SSH 本地端口转发（dropbear dbclient）
        ─▶ 电脑上的 dsh --profile web     ← 服务端视角：请求来自本机回环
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

- **看 dsh 网页** — 全屏 WebView 加载 dsh 官方前端，功能与桌面端一致（Markdown、代码高亮、会话树、设置页、模型管理、自带的终端面板……）。WebView 跨 Activity 重建保持存活，回到 App 不重载。
- **内置 SSH 隧道** — 打包 dropbear `dbclient`（arm64）做进程式本地端口转发，固定 `3080`（被占用时回退 `13080`）。认证支持**密码**与**私钥**，私钥可用系统文件选择器导入。**导入的 OpenSSH 私钥会自动转成 dbclient 能读的 dropbear 格式**（转换器 `dropbearconvert` 随 APK 一起打包）；**带口令的私钥不支持** —— dropbear 结构上解不开（见下文「私钥为什么必须先转换」）。
- **隧道自动重连** — 拨号失败自动退避重试（5s → 15s → 30s → 60s → 120s → 300s 封顶），连接屏显示「第 N 次重试，X 秒后」；网络恢复立即拨号、不干等退避；网页态断线时顶部出现横幅，点一下回连接屏。
- **多主机** — 连接屏有主机列表（新建 / 就地保存 / 删除），切换主机 = 换一台电脑：自动拆旧隧道并连到新主机；密码按主机**分别加密存储**，切回来不用重填；老版单条配置首次启动自动迁移。
- **快速切换主机** — 网页顶部一枚「⇄ 当前主机」胶囊，点开底部弹层、点另一台即切；弹层里每台主机带**上次连接结果**（刚连过 ✓ / N 分钟前 ✓ / 上次失败），切换有 ①断开 ②重拨 ③重载 的进度层，失败时给「换一台」。胶囊可拖动、位置记忆（贴边吸附）。
- **token 全自动** — dsh 0.1.2+ 的浏览器 token 由 App 从服务端自动提取并保存，服务重启后无需手动更新；失败时回退到连接屏手动填写。0.2.0 起抓取改为「收集全部候选 + 逐个验证」，错误页不再被误判为认证成功。
- **任务完成提醒** — dsh 生成结束时 App 自己发通知（0.1.12 起**浮出横幅**），点开回到 App。**默认关闭**，在连接屏「任务完成时提醒我」打开；App 在前台时不打扰。不依赖任何服务端推送配置。
- **语音输入** — 页面里的麦克风按钮可用：App 代你申请系统麦克风权限，且只放行**隧道页面**的音频采集。
- **外链交给系统浏览器** — 聊天里的链接、右栏的「外部打开」、`window.open` 的链接都交给系统浏览器，不会把 dsh 页面导航走；只放行 `http/https`。
- **页面缩放** — 文字默认 85%（字号缩放，布局不动）；双指捏合 / 双击缩放已关闭，防误触。
- **连接屏刻意去术语** — 只出现「电脑地址 / 登录账号 / 电脑登录密码」与主机管理（新建 / 保存 / 删除），主按钮只做一件事：连上并打开 dsh 网页。不暴露 SSH、端口、令牌等概念。

---

## 快速开始

1. **电脑上启动 dsh web**：`dsh --profile web`（默认监听 `http://127.0.0.1:3080`）
2. **手机上安装**：从 [Releases](../../releases) 下载 `dsh-handheld-<版本>.apk`（CI 构建、release 签名；CI 另有 debug artifact 供真机取 WebView 证据）
3. **连接**：打开 App 填三项（只需一次）后点主按钮，隧道由 App 自动建立；多台电脑就在主机列表里逐台添加

| 字段 | 填什么 |
|---|---|
| 电脑地址 | 电脑的局域网 IP（如 `192.168.1.100`）或 Tailscale IP |
| 登录账号 / 密码 | 你在这台电脑上的 SSH 账号密码（隧道用） |
| 端口 | 一般不用改：SSH `22`，dsh `3080` |

跨网络：用 [Tailscale](https://tailscale.com/) 等组网后填其 IP，隧道照常生效。

---

## 私钥为什么必须先转换

dbclient 的 `-i` **只认 dropbear 自有格式**。拿 `ssh-keygen` 生成的 OpenSSH 密钥直接喂给它，
dbclient 会在**连接之前**就退出：

```
-----BEGIN OPENSSH PRIVATE KEY-----   ← 被当成 4 字节长度读，值是天文数字
./dbclient: Exited: String too long
```

上游 README 的说明是：*"you will have to convert OpenSSH style keys to Dropbear format,
or use dropbearkey to create them."*

所以本项目把转换器一并打包（`scripts/build-dropbear.sh` 的 `BUILD_ONLY` 里
`dropbearconvert`，CI 放进 `jniLibs/`），并且**在导入时就转**：

| 你给什么 | App 做什么 |
|---|---|
| OpenSSH 私钥（`-----BEGIN` 开头，不含口令） | 导入时自动转成 dropbear 格式，存转换后的路径 |
| 已是 dropbear 格式的私钥 | 原样使用 |
| **带口令的私钥** | **不支持**，导入时会说明；`dropbearconvert` 同样解不开（`openssh_read()` 的 passphrase 参数是 `UNUSED`） |
| 不是私钥的文件 | 导入时直接说清楚，不再拖到连接阶段变成一句「检查私钥」 |

带口令的私钥想用，只能先在电脑上去掉口令再导入：

```sh
ssh-keygen -p -f ~/.ssh/id_ed25519 -N ""     # 去掉口令
```

旧配置里遗留的私钥路径（指向 OpenSSH 原文件）也会在拨号前自动转换一次。

---

## 凭据与安全

- SSH 密码与 dsh token 经 **AndroidKeyStore** AES-GCM 加密后落盘（`SecurePrefs.kt`，`enc.v1.` 前缀）；主机列表（含每台主机的密码）走同一通道。密钥不可导出，把应用私有目录整个复制到另一台设备也解不开。Keystore 失效（设备策略变更等）时按「未配置」处理并让你重新输入，不是崩溃。不用已废弃的 `androidx.security:security-crypto`，直接按官方指引用平台 Keystore。
- **私钥文件本身不做应用层加密**：它由 App 拷进应用私有目录（`filesDir/ssh_private_key`；OpenSSH 格式的会就地转成 `filesDir/id_dropbear_converted`），保护来自 `filesDir` 的应用私有权限与 `android:allowBackup="false"`。加密它没有意义 —— dbclient 需要明文文件才能读。
- **发布包不可调试**：CI 有一道硬校验——APK 里出现 `application-debuggable` 就直接构建失败（`debuggable=true` 会让 `run-as` 无需 root 读到应用私有目录，并使 WebView 远程调试对整个局域网开放）。
- 签名材料只经 CI 注入、**不入库**（公开仓库里的签名密钥 = 任何人都能签出可覆盖安装的升级包）。
- `usesCleartextTraffic="true"`：隧道里的流量已由 SSH 加密，明文只存在于设备本地回环。
- **仅 arm64-v8a**：`dbclient` 目前只为 arm64 构建，32 位与 x86 设备不适用。
- 不在威胁模型内：已 root 且能在应用进程内执行代码的攻击者——此时应用自身必须能解密，任何应用侧加密都无济于事。

---

## 版本与依赖

工具链与依赖上限的一览表（Gradle / AGP / Kotlin / JDK / compileSdk / minSdk、库的升级上限）
在 [`docs/releasing.md`](docs/releasing.md)；结论是 **compileSdk 36 + `core-ktx` 1.18.0**
为当前上限，升级受两条独立约束（AAR 元数据的 `minCompileSdk` ≤ 36、传递依赖的 `kotlin-stdlib`
metadata 版本 ≤ 编译器可读上限）。

待办（各自单列一步，不宜混在依赖升级里）：

- **`targetSdk` 35 已落地并回归完毕（2026-09-22）**：主界面（WebView）那一半真机通过 ——
  沉浸式、顶部压缩、左右抽屉/侧栏安全区都量过，Android 16 与 Android 13 都验过。当时清单里
  重点盯的终端那一半，随原生终端于 2026-09-25 整体移除而作废，原文保留为历史记录。清单、
  A/B 数据与前后对照见 [`docs/known-issues.md`](docs/known-issues.md) §九。
- **`compileSdk` 36 → 37**：解锁 `core-ktx` 1.19.0，连带 build-tools 37 与 `platforms;android-37.0`。
- **启用 R8**：`release` 目前 `isMinifyEnabled = false`，首次启用需真机验证（可能裁掉运行期才引用的类）。

---

## 发布与签名

发布产物由 CI 用 **release 签名**构建；secrets 缺失时（fork / PR）回退 debug 签名并告警，该产物
**不可对外分发**。

| GitHub Secret | 内容 |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | PKCS12 keystore 的 base64 |
| `SIGNING_STORE_PASSWORD` | keystore 口令 |
| `SIGNING_KEY_ALIAS` | 密钥别名 |
| `SIGNING_KEY_PASSWORD` | 密钥口令 |

> ⚠️ **务必备份 keystore 与口令。** 丢失后无法再发布可覆盖安装的升级包，只能让所有用户卸载重装。

安装说明、许可与依赖上限的公共部分在 [`docs/releasing.md`](docs/releasing.md)，各版本差异在
`docs/release-notes-*.md`，版本号在 `android/app/build.gradle.kts`。

---

## 移动端界面适配

> **决定（2026-10-18）：本项目不做任何注入，页面交给 dsh 原版。**
>
> 手机端不注入、不补样式、不改 dsh 前端产物。App 的职责只有：连上隧道 + 显示官方页面。
> 因此 `tools/` 里的两个「补丁」工具（生成器与失效守卫）**保留作研究记录，但不再使用**；
> 与之配套的补丁文件已删除。
>
> 宿主在窄屏上的适配问题**应报给上游**，而不是在本地打补丁 —— 那条路本项目走过三轮
> （2026-09-25 移除、2026-10-08 以纯注入恢复、2026-10-15 再次移除、2026-10-30 以 App 侧注入
> 短暂恢复、2026-11-05 彻底移除），结论是成本大于收益：
> 宿主一升级类名哈希就变，补丁静默失效，且只能靠真机发现。
>
> 已记录的上游问题与建议见 [docs/upstream-issue-narrow-sidebar.md](docs/upstream-issue-narrow-sidebar.md)。
> 手机端实测方法与基线数据仍有效（`tools/mobile-audit.mjs`），用途是**取证报上游**，不是本地修。

**2026-11-05 起本仓库不再注入任何东西 —— 页面适配层已整体移除。**

### 移除的是什么

此前 App 在 `document-start` 往页面注入 7 段资产
（`android/app/src/main/assets/plugins/handheld/`：boot / bootstrap / hooks / diag / fixes / runner
共 6 个 JS + `styles.css`），用来修 dsh Web UI 在窄屏上的一批排版与交互问题：侧栏抽屉、顶部细带、
命中区尺寸、输入区高度、hover-only 控件等。它与宿主 DOM 之间**没有版本契约**
（依赖 `data-*` 属性与 CSS 模块类名后缀），宿主一改版就静默失效，只能在手机上肉眼发现。

### 为什么移除

这一层前后经历了多轮生死：2026-09-25 因宿主加载器会按服务端清单 reconcile、把注入的插件 entry
整个拆掉而移除；2026-10-08 改成**纯注入**（不注册 dsh 插件）后恢复；2026-10-15 整体取消；
2026-10-30 又以 App 侧注入短暂恢复；最终于 2026-11-05 彻底移除 —— 那时 dsh 0.2.2 已自带
移动端 UI（抽屉侧栏、行内归档/置顶）。最后一轮的来龙去脉见
[docs/handheld-injection-sidebar.md](docs/handheld-injection-sidebar.md)。
根因是这类适配的成本结构：每一次宿主升级都要重新对齐一批无名契约，而失效是静默的。
现在页面**完全交给 dsh 自己的响应式布局**。

### 随层一并删除的东西

- 注入资产：`android/app/src/main/assets/plugins/handheld/`（7 个文件，1865 行）
- 契约金丝雀与 UI 验证台：`scripts/check-injection-parity.mjs`、`scripts/check-mobile-hooks.mjs`、
  `scripts/mobile-hooks-contract.json`、`scripts/ui-verify.mjs`、`scripts/device-audit.mjs`
- CI 里的两道注入门禁（注入列表一致性、适配契约）与 fixture harness 步骤
- 页面侧信标、诊断页「适配层」行、`DshApp.injectionRemover` 句柄

保留不动的：系统 BACK 阶梯、网页模态 Esc、抽屉收起判定 —— 它们早已改用**宿主自己的**选择器
（`data-sidebar-collapsed`、`button[class*="_toggle"]`），不依赖注入层。

### 历史

设计取舍与能力边界见 [`docs/archive/mobile-adaptation.md`](docs/archive/mobile-adaptation.md)，验证方式（本地渲染回环、
真机取证、A/B 断言）见 [`docs/archive/mobile-ui-verification.md`](docs/archive/mobile-ui-verification.md)。两者都是
**已移除模块的历史记录**，方法仍可借鉴，但其中的选择器与脚本路径均已失效。

---

## 出问题时怎么拿证据

- **手机上**：连接屏右上角 **「诊断」** —— 上次进程退出原因（低内存被杀 / 崩溃 / 被用户停止）、本次
  运行日志、磁盘上含上次运行的日志尾部，可一键复制。不需要电脑。普通应用**读不到 logcat**，所以必须自己记。
- **连着电脑时**：先压掉三星每帧一条的刷屏，否则 5 MiB 的 logcat 缓冲撑不到 5 分钟、我们的行会被冲光：

  ```sh
  adb shell setprop log.tag.View W     # 实测 662 条/10s → 1 条/10s；重启自动失效
  adb logcat | grep -E "DshApp|DshHandheld|SshTunnel|DiagLog"
  ```

已知问题、行为记录与历次真机验证见 [`docs/known-issues.md`](docs/known-issues.md)。

---

## 项目结构

```
android/
  app/                         # App 本体：连接屏 + WebView 壳 + 隧道编排（唯一模块）
    src/main/java/com/dshhandheld/
      app/                     # MainActivity / DshApp / HostSwitcher / SshConfig+SshHosts / TokenFetcher / WebZoom …
      core/                    # RustCore：UniFFI 生成绑定的薄包装
      uniffi/                  # 生成的 Kotlin 绑定（由 scripts/gen-rust-bindings.sh 生成，勿手改）
      protocol/                # SshTunnel（dbclient 进程编排）/ HarnessEventsClient
      diag/                    # DiagLog（机内取证日志）
    src/main/assets/licenses/  # dropbear 许可证文本（随 APK 打包；CI 用与二进制同源的那份覆盖）
    src/main/jniLibs/arm64-v8a/ # dbclient / dropbearkey / dropbearconvert（CI 阶段构建后放入，不入库）
    src/test/                  # JVM 单测：配置序列化、多主机、{token 候选解析 / 失败原因提示}
                               #   隧道 origin 判定、胶囊位置、主机健康记录
rust/dsh-core/                 # Rust 核心（UniFFI 导出：SSH 隧道 / dsh 协议 / 状态机，迁移中）
scripts/                       # dropbear 交叉编译、Rust 绑定生成、隧道校验、API 推送
tools/                         # 真机取证与守卫脚本（背景见 docs/known-issues.md 第二十一节起）
  mobile-audit.mjs             # 真机审计：连 WebView 的 CDP，量触控目标/竖向预算/溢出
  verify-audit-expr.mjs        # 离线校验上面那个页面内表达式（设备不在也能验）
  check-token-candidates.py    # token 候选顺序的回归守卫
  check-zoom-metrics.py / web-zoom-probe.mjs / zoom-harness.mjs
                               # 缩放实验的探针、门禁与本地回环（docs/web-zoom-experiment.md）
  verify-switch-design.py      # 多主机切换设计稿的一致性校验
  verify-upstream-draft.py     # 上游 Issue 草稿校验
  check-kotlin-comments.py     # 静态守卫：Kotlin 块注释嵌套（CI 门禁）
  gen-mobile-touch-patch.py / check-mobile-patch.mjs
                               # 【保留不再使用】曾经的样式补丁生成器与失效守卫
docs/                          # 已知问题、发布说明；docs/archive/ 是已移除模块的历史记录
.github/workflows/ci.yml       # 三个 job：build-dropbear → test（JVM 单测）→ build（校验 release APK）
```

---

## License

**GPL-3.0**（[GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0.html)）。

选它的**历史理由**是当时 vendored 了 7 个 GPLv3-only 的 Termux `terminal/io/*` 文件 ——
**那些文件与原生终端已于 2026-09-25 一并删除**，现在**没有**「必须 GPL」的技术约束了。
是否换许可证由版权人决定，且换许可不追溯已发布的旧版本。完整核对（含那 7 个文件的来龙去脉）
见 [`docs/releasing.md`](docs/releasing.md)「许可」一节与
[`docs/archive/terminal-rewrite-plan.md`](docs/archive/terminal-rewrite-plan.md) 附录 B。

APK 里实际打包的第三方组件：

| 组件 | 许可证 | 位置 |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | Gradle 依赖 |
| Dropbear `dbclient` / `dropbearkey` / `dropbearconvert` | MIT 风格（多组件混合，见其 LICENSE） | `jniLibs/arm64-v8a/`（CI 构建放入） |

Dropbear 的许可证文本作为资源打进 APK（`assets/licenses/dropbear-LICENSE.txt`），CI 有断言
守着 —— 这条合规缺口已于 2026-10-07 补上：此前它被拷进 `jniLibs/`，而 AGP 只打包那里的 `.so`，
`.txt` 根本进不了 APK。
