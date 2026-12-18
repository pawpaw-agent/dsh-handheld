package com.dshhandheld.app

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** 品牌字体（Montserrat）与等宽字体（JetBrains Mono）；字体文件与 OFL 许可见 assets/licenses 与 res/font。 */
internal val DshBrandFontFamily = FontFamily(
    Font(R.font.montserrat_semibold, FontWeight.SemiBold),
    Font(R.font.montserrat_medium, FontWeight.Medium),
)

internal val DshCodeFontFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
)
