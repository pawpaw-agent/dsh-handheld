// Top-level build file for the dsh-handheld Android app
//
// 这里只声明插件：AGP 9.4（内置 Kotlin 默认 KGP 2.2.10）+ Compose 编译器插件。
// `org.jetbrains.kotlin.android` 不能再出现在 plugins{} —— AGP 9 起内置 Kotlin 编译
// （`android.builtInKotlin` 默认 true），再应用它会直接构建失败：
//   The 'org.jetbrains.kotlin.android' plugin is no longer required for Kotlin
//   support since AGP 9.0.
//
// 内置 Kotlin 顺带解决了一件事：`android.kotlinOptions{ jvmTarget }` 不再需要，
// 它默认取 `android.compileOptions.targetCompatibility`（本项目是 17）。
//
// 2026-12-20 流式 Markdown 升级：markdown-renderer 0.46 需要 Kotlin 2.4.21；
// 比 AGP 自带 2.2.10 更高的 KGP 只能通过顶级 buildscript classpath 覆盖（不能写进
// plugins{}），同时 compose 编译器插件也必须升到同一版本 2.4.21。
// 库的 Java 21 字节码与 JDK 21 运行测试/构建要求见 docs/releasing.md。
// 迁移说明：https://developer.android.com/build/migrate-to-built-in-kotlin
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // 覆盖 AGP 9.4 内置的 KGP 2.2.10：markdown-renderer 0.46 需要 Kotlin 2.4.21。
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    // JVM 截图回归（Robolectric native graphics + Compose）；仅测试期使用。
    id("io.github.takahirom.roborazzi") version "1.82.0" apply false
}
