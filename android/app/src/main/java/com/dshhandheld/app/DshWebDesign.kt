package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownHighlightedCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownHighlightedCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownPadding

/*
 * dsh web 深色主题的 Compose 移植。
 * 颜色/圆角/字号取自 @deepseek-ai/dsh-client-ui-theme（MIT）的 dark token：
 * bg-base #151517、sidebar #1B1B1C、input/bubble #2C2C2E、selector #353638、
 * elevated #43454A、accent #7AAAFF / #5686FE、border = 白 6%~20%。
 */
internal object DshColors {
    val BgBase = Color(0xFF151517)
    val BgSidebar = Color(0xFF1B1B1C)
    val Sidebar = BgSidebar
    val Surface = Color(0xFF2C2C2E)
    val Selector = Color(0xFF353638)
    val Elevated = Color(0xFF43454A)
    val TextPrimary = Color(0xFFF9FAFB)
    val TextSecondary = Color(0xFFCFD3D6)
    val TextTertiary = Color(0xFFADB2B8)
    val TextCaption = Color(0xFF81858C)
    val TextDim = Color(0xFF43454A)
    val Accent = Color(0xFF7AAAFF)
    val AccentStrong = Color(0xFF5686FE)
    val Green = Color(0xFF4ED17E)
    val Error = Color(0xFFF25A5A)
    val ErrorSoft = Color(0xFFF6C7C7)
    val ErrorBg = Color(0x1FF25A5A)
    val ErrorBorder = Color(0x38F25A5A)
    val BorderL1 = Color(0x0FFFFFFF)
    val BorderL2 = Color(0x1FFFFFFF)
    val BorderL3 = Color(0x29FFFFFF)
    val BorderL4 = Color(0x33FFFFFF)
    val Hover = Color(0x14FFFFFF)
    val Scrim = Color(0xB3000000)
    val CodeBg = BgSidebar
    val InlineCodeBg = Selector
}

internal val DshBrandFontFamily = FontFamily(
    Font(R.font.montserrat_semibold, FontWeight.SemiBold),
    Font(R.font.montserrat_medium, FontWeight.Medium),
)
internal val DshCodeFontFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
)

private val DshTypography = Typography(
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, color = DshColors.TextPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, color = DshColors.TextPrimary),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = DshColors.TextTertiary),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
)

@Composable
internal fun DshTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = DshColors.Accent,
            onPrimary = Color(0xFF0B0F1A),
            primaryContainer = DshColors.Surface,
            onPrimaryContainer = DshColors.TextPrimary,
            secondary = DshColors.TextSecondary,
            onSecondary = DshColors.BgBase,
            tertiary = DshColors.AccentStrong,
            onTertiary = Color.White,
            background = DshColors.BgBase,
            onBackground = DshColors.TextPrimary,
            surface = DshColors.Surface,
            onSurface = DshColors.TextPrimary,
            surfaceVariant = DshColors.Selector,
            onSurfaceVariant = DshColors.TextTertiary,
            surfaceContainer = DshColors.Surface,
            surfaceContainerHigh = DshColors.Selector,
            surfaceContainerHighest = DshColors.Elevated,
            surfaceContainerLow = DshColors.BgSidebar,
            surfaceContainerLowest = DshColors.BgBase,
            outline = DshColors.BorderL3,
            outlineVariant = DshColors.BorderL2,
            error = DshColors.Error,
            onError = Color(0xFF1A0505),
            scrim = DshColors.Scrim,
        ),
        typography = DshTypography,
        content = content,
    )
}

@Composable
internal fun DshWhaleMark(
    modifier: Modifier = Modifier,
    width: Dp = 26.dp,
    tint: Color = DshColors.TextPrimary,
) {
    Icon(
        painter = painterResource(R.drawable.ic_dsh_whale),
        contentDescription = null,
        tint = tint,
        modifier = modifier.width(width).height(width * 0.76f),
    )
}

@Composable
internal fun DshIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = DshColors.TextSecondary,
    background: Color = Color.Transparent,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 顶栏胶囊：透明底 + hairline 边，如「网页」「排队」等轻量操作。 */
@Composable
internal fun DshHeaderPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    enabled: Boolean = true,
    color: Color = DshColors.TextSecondary,
    background: Color = Color.Transparent,
    borderColor: Color = DshColors.BorderL1,
) {
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (iconRes != null) {
            Icon(painter = painterResource(iconRes), contentDescription = null, tint = color.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = color.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun DshTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = DshColors.TextSecondary,
    enabled: Boolean = true,
    fontSize: Int = 13,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color.copy(alpha = if (enabled) 1f else 0.4f), fontSize = fontSize.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun DshPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconRes: Int? = null,
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) DshColors.TextPrimary else DshColors.Selector)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(painter = painterResource(iconRes), contentDescription = null, tint = if (enabled) DshColors.BgBase else DshColors.TextCaption, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = if (enabled) DshColors.BgBase else DshColors.TextCaption, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun DshSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconRes: Int? = null,
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(DshColors.Selector)
            .border(1.dp, DshColors.BorderL2, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(painter = painterResource(iconRes), contentDescription = null, tint = DshColors.TextPrimary.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = DshColors.TextPrimary.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun DshErrorBanner(
    text: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = "重试",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DshColors.ErrorBg)
            .border(1.dp, DshColors.ErrorBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter = painterResource(R.drawable.lucide_ic_triangle_alert), contentDescription = null, tint = DshColors.Error, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = DshColors.ErrorSoft, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
        if (onRetry != null) {
            Spacer(Modifier.width(6.dp))
            DshTextAction(retryLabel, onRetry, color = DshColors.ErrorSoft, fontSize = 12)
        }
    }
}

@Composable
internal fun DshTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else 6,
    textStyle: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, color = DshColors.TextPrimary),
    placeholderColor: Color = DshColors.TextCaption,
    cursorColor: Color = DshColors.Accent,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        textStyle = textStyle,
        cursorBrush = SolidColor(cursorColor),
        singleLine = singleLine,
        maxLines = maxLines,
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, color = placeholderColor, style = textStyle.copy(color = placeholderColor), maxLines = if (singleLine) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

@Composable
internal fun DshSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DshColors.Scrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(DshColors.Surface)
                .border(1.dp, DshColors.BorderL2, RoundedCornerShape(20.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            content = content,
        )
    }
}

@Composable
internal fun DshSheetTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = DshColors.TextTertiary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier.padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
internal fun DshSheetAction(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = DshColors.TextPrimary,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter = painterResource(iconRes), contentDescription = null, tint = tint.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = tint.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** Assistant 内容：Mikepenz Markdown（GFM）+ Highlights 代码高亮，按 web 的 Markdown 字号阶梯。 */
@Composable
internal fun DshMarkdown(text: String, modifier: Modifier = Modifier) {
    val colors = markdownColor(
        text = DshColors.TextPrimary,
        codeBackground = DshColors.CodeBg,
        inlineCodeBackground = DshColors.InlineCodeBg,
        dividerColor = DshColors.BorderL2,
        tableBackground = Color(0x0FFFFFFF),
    )
    val base = TextStyle(fontSize = 14.sp, lineHeight = 24.sp, color = DshColors.TextPrimary)
    val typography = markdownTypography(
        h1 = TextStyle(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = DshColors.TextPrimary),
        h2 = TextStyle(fontSize = 19.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = DshColors.TextPrimary),
        h3 = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = DshColors.TextPrimary),
        h4 = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = DshColors.TextPrimary),
        h5 = TextStyle(fontSize = 14.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = DshColors.TextSecondary),
        h6 = TextStyle(fontSize = 13.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = DshColors.TextTertiary),
        text = base,
        paragraph = base,
        ordered = base,
        bullet = base,
        list = base,
        quote = base.copy(color = DshColors.TextSecondary, fontStyle = FontStyle.Italic),
        code = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 19.sp, color = DshColors.TextSecondary),
        inlineCode = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 13.sp, lineHeight = 22.sp, color = DshColors.TextPrimary),
        table = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, color = DshColors.TextSecondary),
        textLink = TextLinkStyles(style = SpanStyle(color = DshColors.Accent, textDecoration = TextDecoration.Underline)),
    )
    val padding = markdownPadding(
        block = 7.dp,
        list = 4.dp,
        listItemTop = 2.dp,
        listItemBottom = 2.dp,
        listIndent = 12.dp,
        codeBlock = PaddingValues(0.dp),
        blockQuote = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        blockQuoteText = PaddingValues(vertical = 2.dp),
        blockQuoteBar = PaddingValues.Absolute(left = 2.dp, top = 2.dp, right = 2.dp, bottom = 2.dp),
    )
    val dimens = markdownDimens(
        dividerThickness = 1.dp,
        codeBackgroundCornerSize = 12.dp,
        blockQuoteThickness = 2.dp,
        tableCellPadding = 10.dp,
        tableCornerSize = 10.dp,
    )
    Markdown(
        content = text,
        modifier = modifier.fillMaxWidth(),
        colors = colors,
        typography = typography,
        padding = padding,
        dimens = dimens,
        components = markdownComponents(
            codeFence = { MarkdownHighlightedCodeFence(content = it.content, node = it.node, style = it.typography.code, showHeader = true) },
            codeBlock = { MarkdownHighlightedCodeBlock(content = it.content, node = it.node, style = it.typography.code, showHeader = true) },
        ),
    )
}

@Composable
internal fun DshTag(text: String, modifier: Modifier = Modifier, color: Color = DshColors.TextCaption) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}