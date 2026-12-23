package com.dshhandheld.app

/** 设置「关于」页展示的应用版本与内置开源许可资产。 */
internal data class AppLicenseInfo(val title: String, val asset: String)

internal val APP_LICENSE_FILES: List<AppLicenseInfo> = listOf(
    AppLicenseInfo("Lucide 图标", "License-Lucide-ISC.txt"),
    AppLicenseInfo("JetBrains Mono 字体", "OFL-JetBrainsMono.txt"),
    AppLicenseInfo("Montserrat 字体", "OFL-Montserrat.txt"),
    AppLicenseInfo("Termux terminal-emulator", "Termux-terminal-emulator-Apache-2.0.txt"),
)

internal fun appVersionLabel(raw: String?): String = raw?.trim()?.takeIf { it.isNotBlank() } ?: "0.0.0"