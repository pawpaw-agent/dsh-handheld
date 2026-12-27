plugins {
    id("com.android.application")
    // 不再声明 `org.jetbrains.kotlin.android`：AGP 9 内置 Kotlin，见顶级 build.gradle.kts。
    // Compose 编译器插件（版本与 AGP 内置 Kotlin 2.2.10 对齐）。
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

// ── 发布签名 ────────────────────────────────────────────────────────────────
// 签名材料经环境变量注入（CI 从 GitHub Secrets 解出），**不入库**：公开仓库里的
// 签名密钥等于任何人都能签出可覆盖安装的“升级包”。
//
// 缺失时回退 debug 签名，使 fork / 本地构建 / PR 构建仍可产出 APK。这种产物**同样不可
// 调试**（release 变体显式 isDebuggable = false），但签的是公开的 debug 密钥 ——
// 任何人都能签出可覆盖安装的“升级包”，因此不得对外分发。CI 会对此告警。
val releaseStorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")
val releaseStorePassword: String? = System.getenv("SIGNING_STORE_PASSWORD")
val releaseKeyAlias: String? = System.getenv("SIGNING_KEY_ALIAS")
val releaseKeyPassword: String? = System.getenv("SIGNING_KEY_PASSWORD")
val hasReleaseSigning: Boolean = releaseStorePath != null &&
    file(releaseStorePath).exists() &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrEmpty() &&
    !releaseKeyPassword.isNullOrEmpty()

android {
    namespace = "com.dshhandheld.app"
    // compileSdk 37：markdown-renderer 0.46 的 AAR 元数据要求 minCompileSdk=37（Compose 1.12.1
    // 亦随之上调）；targetSdk 仍显式固定 35，见 docs/releasing.md「依赖升级上限」。
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storeType = "PKCS12"
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.dshhandheld.app"
        minSdk = 26
        // targetSdk 显式写死（**不跟着 compileSdk 走**）。
        //
        // AGP 9 起 `android.sdk.defaultTargetSdkToCompileSdkIfUnset` 默认为 true，不写这个
        // 字段就会自动跟随 compileSdk —— targetSdk 是**运行时行为**开关，必须显式声明。
        //
        // ── 34 → 35（2026-09-22）────────────────────────────────────────────
        // Android 15 起对 targetSdk ≥ 35 的 App **强制 edge-to-edge**（系统栏区域不再自动
        // 让位）。此前这里停在 34 是为了把这条运行时变更单列出来真机回归。
        //
        // 升上来之后实际影响**比预期小得多**，因为本 App 一直是主动 opt-in 的：
        // MainActivity.applyImmersive() 从第一版就调了 `setDecorFitsSystemWindows(false)`
        // —— 那正是「关闭系统自动让位」本身。所以 35 强制的行为，我们早就在做，框架接手后
        // 只是变成幂等，布局结果不变。
        //
        // 确定会变（且**无害**）的一处：`statusBarColor` / `navigationBarColor` 自 35 起
        // deprecated 且 no-op（见 themes.xml 与 applyImmersive 的注释）—— 但我们设的值本来
        // 就是 TRANSPARENT，而 edge-to-edge 下的默认值也是透明，结果相同。
        //
        // 真正需要在真机上盯的是**终端模式**（已移除）：TuiActivity 既不调 applyImmersive 也不消费任何
        // inset，此前靠主题的 `windowFullscreen` 全屏。35 起 edge-to-edge 强制生效后，终端
        // 字符网格会铺到系统栏底下 —— 那是「真的看不见那几行」，不是留白问题。
        // 待办见 docs/known-issues.md「targetSdk 35 真机验证清单」。
        //
        // 另注：36 会把 `windowOptOutEdgeToEdgeEnforcement` 一并废弃并禁用（没有回头路），
        // 所以 35→36 之前必须先确认终端那一半是好的。
        targetSdk = 35
        versionCode = 44
        versionName = "0.2.1-webview"
    }

    testOptions {
        unitTests {
            // 纯逻辑单测仍保持 false；Robolectric + Compose UI 测试需要 Android 资源。
            isReturnDefaultValues = false
            isIncludeAndroidResources = true
            all {
                // Robolectric 运行期会下载 android-all-instrumented；本地可指向镜像，CI 默认 Maven Central。
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    System.getenv("ROBOLECTRIC_REPO_URL") ?: "https://repo1.maven.org/maven2",
                )
            }
        }
    }

    buildFeatures {
        compose = true
    }

    lint {
        // release 构建默认会跑 lintVitalRelease，而它会解析一整套 lint 工具依赖；
        // GitHub Actions 上多次遇到 Maven Central 返回 429（Too Many Requests）导致
        // release 构建偶发失败。项目没有把 lint 当门禁，这里关掉 release 的 lint 任务，
        // 避免外部仓库限流拖垮 APK 构建。普通 lint 任务仍可手动运行。
        checkReleaseBuilds = false
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // 发布包必须不可调试：debuggable=true 会让 `run-as` 无需 root 就能读走
            // 应用私有目录（含凭据）。
            isDebuggable = false
            // R8 暂不开启：release 变体从未构建过，首次同时启用压缩/混淆与签名，
            // 一旦 R8 裁掉反射用到的类将无法在本机复现（且当前无法真机验证）。
            // 作为独立的后续项处理。见 README「版本与升级」。
            isMinifyEnabled = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    packaging {
        jniLibs {
            // terminal-emulator 的 AAR 自带 libtermux.so（本地 pty）。原生面板只用它的 Java 状态机，
            // 不引入本地 PTY/JNI，因此把该 so 从 APK 中排除。
            excludes += "**/libtermux.so"
            // 等价于原先写在 AndroidManifest 里的 android:extractNativeLibs="true"。
            // AGP 9 起在 manifest 里**显式**写那个属性会直接构建失败：
            //   android:extractNativeLibs is set to "true" in AndroidManifest.xml. Avoid
            //   setting android:extractNativeLibs="true" explicitly in AndroidManifest.xml,
            //   and instead set android.packagingOptions.jniLibs.useLegacyPackaging to true
            //   in the build script.
            //
            // 这里保持 true：Rust 核心（libdsh_core.so）由 JNA 加载，需要文件系统上的
            // 真实路径。useLegacyPackaging=false 时原生库不再解包出来（直接以页对齐方式
            // 留在 APK 里），JNA 无法按 nativeLibraryDir 路径加载，Rust 隧道与 dsh 客户端
            // 都会在启动时失败。
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 这里原先有一个 `kotlinOptions { jvmTarget = "17" }`，AGP 9 起被移除：
    // 内置 Kotlin 的 `kotlin.compilerOptions.jvmTarget` 默认就取上面的
    // `compileOptions.targetCompatibility`（17），显式再写一遍是多余的。
    // 不显式写还有一个好处：两边不会各自漂移。
}

dependencies {
    // 升级上限受**两个**独立约束，二者都必须满足：
    //
    // 1) AAR 元数据的 minCompileSdk —— 不得超过当前 compileSdk 37
    //    core 1.13.1 → 34；1.15.0 → 35；1.17.0/1.18.0 → 36；1.19.0 → 37（并要求 AGP ≥ 9.1.0）
    //    实测方法：解包 AAR 看 META-INF/com/android/build/gradle/aar-metadata.properties
    //
    // 2) 传递依赖的 kotlin-stdlib metadata 版本 —— 不得高于 Kotlin 编译器可读上限。
    //    这条曾把项目锁死：Kotlin 1.9.22 只能读到 metadata 2.0.0，而 core-ktx 1.16 起
    //    引入 kotlin-stdlib 2.1.20（metadata 2.1.0），一升就编译失败：
    //      "Module was compiled with an incompatible version of Kotlin"
    //    2026-12-20 起 KGP 覆盖为 2.4.21（markdown-renderer 0.46 要求），编译上限已足够；
    //    core-ktx 暂仍 pin 在 1.18.0（compileSdk 37 已打开 1.19.0 的升级路径，单独变更）。
    implementation("androidx.core:core-ktx:1.18.0")
    // Compose 原生 UI（当前唯一的界面层；WebView 降级壳已移除）。
    // BOM 2026.08.00 解析为 Compose 1.12.1（0.46 markdown-renderer 的 Compose 1.12.1 依赖对齐）；
    // Compose 1.12 + markdown 0.46 的 Android 产物要求 compileSdk 37。
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // 参考 dsh web 重做原生 UI 所需的开源组件（版本兼容性见 docs）：
    // - markdown-renderer 0.46.0：Kotlin 2.4.21 / compileSdk 37 / Java 21 字节码；m3 模块提供
    //   Markdown(streamingMarkdownState) 流式重载，只重解析不稳定尾部（rememberStreamingMarkdownState）；
    //   静态内容仍用 rememberMarkdownState(retainState=true) 避免重解析 Loading 空白。
    //   -code 模块内部用 Highlights 做代码高亮。
    // - highlights 1.2.0：Kotlin 2.2.0 编译，兼容。
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
    implementation("com.mikepenz:multiplatform-markdown-renderer-code:0.46.0")
    implementation("dev.snipme:highlights:1.2.0")
    // 文件预览渲染器：HTML 静态净化（MIT）与 SVG 矢量渲染（Apache-2.0）。
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("com.caverock:androidsvg-aar:1.4")
    // PDF 文本搜索（Apache-2.0，PDFBox-Android 2.0.27.0）：PDF 页面文本提取/搜索，不参与 PDF 渲染。
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // 终端 VT 状态机（Apache-2.0，Termux terminal-emulator 0.118.1，JitPack）：只用纯 Java 的
    // `TerminalEmulator` / `TerminalBuffer` 解析 ANSI（SGR/光标/清屏/scrollback/备用屏），屏幕由
    // Compose Canvas 自绘。不启动本地 PTY、不调用 `TerminalSession`/JNI；打包时排除 libtermux.so。
    // 许可：terminal-emulator 属 Termux 仓库 LICENSE.md「Exceptions」列出的 Apache-2.0 模块；
    // 随附许可证文本需同步补进 assets/licenses。
    implementation("com.github.termux.termux-app:terminal-emulator:0.118.1")
    // Rust 核心的 UniFFI Kotlin 绑定运行在 JNA 上；AAR 自带 Android 侧的 libjnidispatch。
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    // 单测（JVM，不进 APK）。org.json 是**必须**的：它在 Android 上是框架提供的类，
    // 单测里的 android.jar 只是抛异常的桩，不引真实实现则 JSON 往返测试全红。
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // Compose UI 交互回归：Robolectric + Compose UI Test（JVM 运行，无需模拟器）。
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.82.0")
    // 2026-09-25：旧的原生终端（TUI 模式）依赖已移除（Termux terminal-view / vendored
    // com.termux.*）；终端面板现由原生 Compose 实现承接（WebView 壳已移除）。
}
