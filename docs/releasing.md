# 发布说明的公共部分

本文件是各版本发布说明（`docs/release-notes-0.1.*.md`）共用内容的**唯一出处**。
发布说明只写本版差异，安装 / 许可 / 依赖上限一律链到此处，避免三份逐字重复而各自漂移。

## 安装

1. 从对应 Release 的 Assets 下载 APK（文件名形如 `dsh-handheld-<版本>.apk`）。
2. 在电脑上启动 dsh web：

   ```sh
   dsh --profile web
   # 默认监听 http://127.0.0.1:3080
   ```

3. 打开 App，填写**电脑地址**（局域网 IP 或 Tailscale IP）、**登录账号**、
   **电脑登录密码**（隧道用）即可。

**签名兼容性**：0.1.2 及更早用 debug 签名，0.1.3 起改用独立 release 签名（证书 SHA-256
`a9401663…78e7`，0.1.4 至 0.1.13 / 0.2.0 一直是同一个）。签名不同的包
Android 不允许覆盖安装，必须先卸载旧版（已保存的连接配置会一并清除）；0.2.0
（versionCode 42）可直接覆盖安装 0.1.3 及以上的任意版本。

## 许可

**本仓库自身：GPL-3.0**（见 `LICENSE`）。

选它的**历史理由**是当时 vendored 了 7 个 GPLv3-only 的 Termux `terminal/io/*` 文件
（`termux-shared` 主许可；其 MIT 例外逐文件列举，不含 `terminal/io/*`）。**那些文件已于
2026-09-25 随原生终端一起删除** —— 也就是说，现在**没有**「必须 GPL」的技术约束了。
换不换许可由版权人决定，且换许可不追溯已发布的旧版本。历史核对（含那 7 个文件
「哪几个被本地改过、为什么当时必须 vendoring」）见
[`docs/archive/terminal-rewrite-plan.md`](archive/terminal-rewrite-plan.md) 附录 B 与
[`docs/consolidation-audit.md`](consolidation-audit.md) §4.1。

**APK 里实际打包的第三方组件（当前）**：

| 组件 | 许可 | 来源 |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | Gradle 依赖 |
| Compose / activity-compose / coroutines | Apache-2.0 | Gradle 依赖 |
| JNA (`net.java.dev.jna:jna`) | Apache-2.0 / LGPL-2.1 双许可 | Gradle 依赖 |
| `com.github.termux.termux-app:terminal-emulator:0.118.1` | Apache-2.0 | Gradle 依赖（JitPack，仅纯 Java VT 状态机；`libtermux.so` 已从 APK 排除，不引入 `termux-shared`/GPL-only 文件/本地 PTY）；许可证文本见 `android/app/src/main/assets/licenses/Termux-terminal-emulator-Apache-2.0.txt` |
| `org.jsoup:jsoup:1.21.2` | MIT | Gradle 依赖（HTML 预览白名单静态净化） |
| `com.caverock:androidsvg-aar:1.4` | Apache-2.0 | Gradle 依赖（SVG 预览） |
| Rust 核心及其 crates | 本项目 GPL-3.0；第三方 crates 各自声明 | `rust/Cargo.lock`、`libdsh_core.so` |

电脑上的 dsh web **不在 APK 里**：App 通过 Rust SSH 隧道 + Remote API 访问它，**不再用 WebView 加载网页**（WebView 降级壳已于 2026-12-18 整体移除）。
手机端适配层的注入前后移除过多轮：2026-09-25 首次移除，2026-10-08 以纯注入恢复，
2026-10-15 再次移除；2026-10-30 曾以 App 侧注入短暂恢复，**2026-11-05 起彻底零注入**
（最后一轮见 `docs/handheld-injection-sidebar.md`）；2026-12-18 移除 WebView 壳。更早 vendored 的第三方
dsh-web-mobile 及其许可证已于 2026-09-13 删除。

### Dropbear 移除

Dropbear 的 `dbclient` / `dropbearkey` / `dropbearconvert` 二进制、`scripts/build-dropbear.sh`、
`localoptions.h` 以及随 APK 打包的 `assets/licenses/dropbear-LICENSE.txt` 已随 Rust SSH 内核
（russh）替换而全部移除；CI 不再构建 dropbear，也不再断言该许可证文件。Rust 核心本身的源码
许可与第三方 crates 的许可声明见上表。

> 各版本附带组件与许可结论一致，版本之间没有差异。

## 依赖升级上限（结论）

工具链：Gradle **9.7.1** + AGP **9.4.0** + **KGP 2.4.21**（通过顶级 buildscript classpath 覆盖 AGP 内置的 2.2.10）+ Compose 编译插件 **2.4.21** + **JDK 21**，
`compileSdk` **37** / `targetSdk` **35**（2026-09-22 从 34 升上来，见下）/ `minSdk` 26。`org.jetbrains.kotlin.android`
插件已移除：AGP 9 起 `android.builtInKotlin` 默认 true，再应用它会直接构建失败。同理
`android.kotlinOptions{}` 也没了（内置 Kotlin 的 `jvmTarget` 默认取 `compileOptions.targetCompatibility`，
本项目仍编译到 Java 17 字节码）。要换比 AGP 自带的 2.2.10 更高的 KGP，只能走顶级 build 文件的
`buildscript { classpath(...) }` —— **不能**再用 `plugins{}` 块（AGP 9 起 KGP 是 AGP 的运行时依赖，
在 `plugins{}` 里声明它是非法组合）。

2026-12-20 流式 Markdown 升级已采用该方式：markdown-renderer **0.46.0** 要求 Kotlin 2.4.21、
`minCompileSdk=37`、Compose 1.12.1 和 Java 21 字节码；因此 KGP/Compose 插件升到 2.4.21、
JDK 升到 **21**（构建与 JVM 测试运行）、`compileSdk` 升到 37、`buildToolsVersion=37.0.0`，
Compose BOM 升到 2026.08.00（解析 Compose 1.12.1）；`targetSdk` 仍显式固定 35，未跟随。

依赖升级上限受**两个独立约束**，必须同时满足：① AAR 元数据的 `minCompileSdk` ≤ 当前
`compileSdk`（37）；② 传递依赖的 `kotlin-stdlib` metadata 版本 ≤ Kotlin 编译器可读上限
（当前 KGP 2.4.21）。第②条曾把项目锁死 —— Kotlin 1.9.22 最多读到 metadata 2.0.0，而
`core-ktx` 从 1.16 起引入 `kotlin-stdlib:2.1.20`（metadata 2.1.0），一升就编译失败
（`Module was compiled with an incompatible version of Kotlin`）；2.4.21 下限制已解除。
`core-ktx` 仍 pin 在 **1.18.0**（1.19.0 的 compileSdk 37 门槛现已满足，留作单独变更）。

> **`targetSdk` 为什么不跟着 `compileSdk` 一起升**：`compileSdk` 只决定能调用哪些 API，
> `targetSdk` 决定系统按哪一版的行为对待 App，后者是运行时行为变更，每一步都要真机回归。
> 34→35（Android 15 起强制 edge-to-edge）**已于 2026-09-22 落地**：本项目主界面是一整个
> WebView，且从第一版就主动 opt-in edge-to-edge（`setDecorFitsSystemWindows(false)`），
> 主界面那一半真机回归通过（清单与数据见 `docs/known-issues.md` §九）。注意 AGP 9 起不写
> `targetSdk` 会自动跟随 `compileSdk`，故必须显式写死。

> 同一约束在 `android/app/build.gradle.kts` 的 `dependencies` 注释里有展开，README 只留结论
> 并指回本节；结论以本节为准。
