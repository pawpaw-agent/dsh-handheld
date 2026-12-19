package com.dshhandheld.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * 手机端 dsh web（0.3.0-rc.1）主题的 Compose 移植。
 * 真实手机 web 默认 preference=system；跟随系统时浅色。token 取自
 * @deepseek-ai/dsh-client-ui-theme/src/styles/design-platform.css（MIT）的 light/dark 语义别名：
 * light: bg #FFFFFF / sidebar #F9FAFB / bubble #EDF3FE / text #0F1115 / accent #4176E6；
 * dark : bg #151517 / sidebar #1B1B1C / bubble #2C2C2E / text #F9FAFB / accent #7AAAFF。
 */

internal enum class DshThemeMode { System, Light, Dark }

@Immutable
internal data class DshPalette(
    val dark: Boolean,
    val bgBase: Color,
    val bgSidebar: Color,
    val layer1: Color,
    val layer2: Color,
    val layer3: Color,
    val selector: Color,
    val elevated: Color,
    val inputMajor: Color,
    val userBubble: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textCaption: Color,
    val textDimmed: Color,
    val onAccent: Color,
    val accent: Color,
    val accentStrong: Color,
    val infoFill: Color,
    val primaryButton: Color,
    val primaryButtonText: Color,
    val success: Color,
    val successSecondary: Color,
    val warn: Color,
    val warnSecondary: Color,
    val warnTertiary: Color,
    val error: Color,
    val errorSoft: Color,
    val errorBg: Color,
    val errorBorder: Color,
    val borderL1: Color,
    val borderL2: Color,
    val borderL3: Color,
    val borderL4: Color,
    val hover: Color,
    val active: Color,
    val hoverDanger: Color,
    val scrim: Color,
    val menuSurface: Color,
    val codeBg: Color,
    val inlineCodeBg: Color,
    // 会话页新增：对齐 web markdown / 浮动按钮 / 运行态 token
    val codeBannerBg: Color,
    val link: Color,
    val floatingFill: Color,
    val imageFrameBg: Color,
    val deepDiveText: Color,
    val deepDiveShimmer: Color,
    val runningDivider: Color,
)

internal val DshPaletteLight = DshPalette(
    dark = false,
    bgBase = Color(0xFFFFFFFF),
    bgSidebar = Color(0xFFF9FAFB),
    layer1 = Color(0xFFFFFFFF),
    layer2 = Color(0xFFFFFFFF),
    layer3 = Color(0xFFFFFFFF),
    selector = Color(0xFFF5F6F7),
    elevated = Color(0xFFFFFFFF),
    inputMajor = Color(0xFFFFFFFF),
    userBubble = Color(0xFFEDF3FE),
    textPrimary = Color(0xFF0F1115),
    textSecondary = Color(0xFF61666B),
    textTertiary = Color(0xFF81858C),
    textCaption = Color(0xFFADB2B8),
    textDimmed = Color(0xFFE1E5EE),
    onAccent = Color(0xFFFFFFFF),
    accent = Color(0xFF4176E6),
    accentStrong = Color(0xFF5686FE),
    infoFill = Color(0xFF4176E6),
    primaryButton = Color(0xFF0F1115),
    primaryButtonText = Color(0xFFFFFFFF),
    success = Color(0xFF22C55E),
    successSecondary = Color(0xFF4ED17E),
    warn = Color(0xFFF59E0B),
    warnSecondary = Color(0xFFF7AD31),
    warnTertiary = Color(0xFFFEF5E7),
    error = Color(0xFFEC1313),
    errorSoft = Color(0xFFF25A5A),
    errorBg = Color(0x14EC1313),
    errorBorder = Color(0x33EC1313),
    borderL1 = Color(0x0A000000),
    borderL2 = Color(0x1A000000),
    borderL3 = Color(0x1F000000),
    borderL4 = Color(0x29000000),
    hover = Color(0x0F263148),
    active = Color(0x1A263148),
    hoverDanger = Color(0x0DEC1313),
    scrim = Color(0x3D000000),
    menuSurface = Color(0xB3FCFDFE),
    codeBg = Color(0xFFF9FAFB),
    inlineCodeBg = Color(0xFFFAFAFA),
    codeBannerBg = Color(0xFFF9FAFB),
    link = Color(0xFF4176E6),
    floatingFill = Color(0xFFFFFFFF),
    imageFrameBg = Color(0xFFF1F3F5),
    deepDiveText = Color(0xFF345EBA),
    deepDiveShimmer = Color(0xFF243D80),
    runningDivider = Color(0x0E000000),
)

internal val DshPaletteDark = DshPalette(
    dark = true,
    bgBase = Color(0xFF151517),
    bgSidebar = Color(0xFF1B1B1C),
    layer1 = Color(0xFF232324),
    layer2 = Color(0xFF2C2C2E),
    layer3 = Color(0xFF353638),
    selector = Color(0xFF353638),
    elevated = Color(0xFF43454A),
    inputMajor = Color(0xFF2C2C2E),
    userBubble = Color(0xFF2C2C2E),
    textPrimary = Color(0xFFF9FAFB),
    textSecondary = Color(0xFFCFD3D6),
    textTertiary = Color(0xFFADB2B8),
    textCaption = Color(0xFF81858C),
    textDimmed = Color(0xFF43454A),
    onAccent = Color(0xFF0B0F1A),
    accent = Color(0xFF7AAAFF),
    accentStrong = Color(0xFF5686FE),
    infoFill = Color(0xFF7AAAFF),
    primaryButton = Color(0xFFF9FAFB),
    primaryButtonText = Color(0xFF0F1115),
    success = Color(0xFF22C55E),
    successSecondary = Color(0xFF4ED17E),
    warn = Color(0xFFF59E0B),
    warnSecondary = Color(0xFFF7AD31),
    warnTertiary = Color(0xFF27241F),
    error = Color(0xFFF25A5A),
    errorSoft = Color(0xFFF6C7C7),
    errorBg = Color(0x1FF25A5A),
    errorBorder = Color(0x38F25A5A),
    borderL1 = Color(0x0FFFFFFF),
    borderL2 = Color(0x1FFFFFFF),
    borderL3 = Color(0x29FFFFFF),
    borderL4 = Color(0x33FFFFFF),
    hover = Color(0x14FFFFFF),
    active = Color(0x24FFFFFF),
    hoverDanger = Color(0x26F25A5A),
    scrim = Color(0x80000000),
    menuSurface = Color(0xA3303136),
    codeBg = Color(0xFF1B1B1C),
    inlineCodeBg = Color(0xFF292929),
    codeBannerBg = Color(0xFF2C2C2E),
    link = Color(0xFF7AAAFF),
    floatingFill = Color(0xFF2C2C2E),
    imageFrameBg = Color(0x14FFFFFF),
    deepDiveText = Color(0xFF7D9ADE),
    deepDiveShimmer = Color(0xFF8ABCFE),
    runningDivider = Color(0x13FFFFFF),
)

internal val LocalDshPalette = staticCompositionLocalOf { DshPaletteLight }

private val MobileTypography = Typography(
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
)

@Composable
internal fun DshMobileTheme(mode: DshThemeMode = DshThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) {
        DshThemeMode.System -> isSystemInDarkTheme()
        DshThemeMode.Light -> false
        DshThemeMode.Dark -> true
    }
    val palette = if (dark) DshPaletteDark else DshPaletteLight
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.accent, onPrimary = palette.onAccent, background = palette.bgBase,
            onBackground = palette.textPrimary, surface = palette.layer2, onSurface = palette.textPrimary,
            surfaceVariant = palette.selector, onSurfaceVariant = palette.textSecondary,
            outline = palette.borderL3, error = palette.error, scrim = palette.scrim,
        )
    } else {
        lightColorScheme(
            primary = palette.accent, onPrimary = palette.onAccent, background = palette.bgBase,
            onBackground = palette.textPrimary, surface = palette.layer2, onSurface = palette.textPrimary,
            surfaceVariant = palette.selector, onSurfaceVariant = palette.textSecondary,
            outline = palette.borderL3, error = palette.error, scrim = palette.scrim,
        )
    }
    CompositionLocalProvider(LocalDshPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = MobileTypography, content = content)
    }
}

// 手机 web 圆角：4/8/12/16/20/28；触控视觉对齐 web 但点击热区尽量 >= 44dp。
internal object DshRadius {
    val xs = 4
    val sm = 8
    val md = 12
    val lg = 16
    val xl = 20
    val panel = 28
}
