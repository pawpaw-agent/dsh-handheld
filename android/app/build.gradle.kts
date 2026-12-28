plugins {
    id("com.android.application")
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
        versionCode = 50
        versionName = "0.2.7-webview"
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
    // WebView-only 构建：只保留 Android 基础库 + Rust 核心的 UniFFI/JNA 桥。
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    // 纯逻辑单测（JVM，不进 APK）。org.json 在 Android 上由框架提供，单测里需要真实实现。
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
