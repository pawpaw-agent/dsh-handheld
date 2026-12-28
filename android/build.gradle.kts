// Top-level build file for the dsh-handheld Android app
//
// WebView-only app: only AGP is declared. Kotlin comes from AGP 9 built-in Kotlin
// (KGP 2.2.10); native Compose UI, Compose compiler plugin, Roborazzi and
// markdown-renderer were removed on 2026-12-28.
plugins {
    id("com.android.application") version "9.4.0" apply false
}
