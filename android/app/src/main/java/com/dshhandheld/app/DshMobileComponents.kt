package com.dshhandheld.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/*
 * 手机端 dsh web 对齐的基础 UI 控件（浅色为主，自动适配深色）。
 *
 * 约定：
 * - 颜色一律取自 `LocalDshPalette.current`（DshMobileTheme.kt），禁止使用旧 DshColors。
 * - 圆角/字号走 web 规范：4/8/12/16/20/28，正文 13/14/16sp，输入框 16sp（粗指针友好）。
 * - web 视觉尺寸偏小（行高 28–36dp），但 Android 触控热区尽量 >= 44dp：
 *   视觉尺寸与热区尺寸分离，热区用可选的 `minTouchTarget` 调小（如紧凑行内传 32.dp）。
 * - 所有控件都带 enabled 语义；点击态用 hover/active/ripple，与手机 web 的浅色交互一致。
 */

/** 图标按钮：视觉尺寸 [size]，点击热区默认扩张到 44dp（[minTouchTarget]）；圆角 10。 */
@Composable
internal fun MobileIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalDshPalette.current.textSecondary,
    size: Dp = 32.dp,
    iconSize: Dp = 18.dp,
    background: Color = Color.Transparent,
    minTouchTarget: Dp = 44.dp,
) {
    val touch = maxOf(size, minTouchTarget)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(touch)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(background),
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
}

/**
 * 按钮：视觉高 36dp、圆角 12；外层触摸热区 44dp 高（视觉居中，布局占 44dp）。
 * - primary：黑底白字（palette.primaryButton / primaryButtonText）
 * - outline：白底（layer2）+ borderL3 + 主文字
 * - danger：文字 error；primary 且 danger 时为红底白字，outline 且 danger 时为 errorBg + errorBorder
 */
@Composable
internal fun MobileButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    iconRes: Int? = null,
    danger: Boolean = false,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(DshRadius.md.dp)
    val bg: Color
    val fg: Color
    val borderColor: Color?
    when {
        !enabled -> {
            if (primary) {
                bg = (if (danger) p.error else p.primaryButton).copy(alpha = 0.35f)
                fg = p.primaryButtonText.copy(alpha = 0.75f)
                borderColor = null
            } else {
                bg = p.selector
                fg = if (danger) p.error.copy(alpha = 0.5f) else p.textTertiary
                borderColor = p.borderL2
            }
        }
        danger && primary -> {
            bg = p.error
            fg = p.onAccent
            borderColor = null
        }
        danger -> {
            bg = p.errorBg
            fg = p.error
            borderColor = p.errorBorder
        }
        primary -> {
            bg = p.primaryButton
            fg = p.primaryButtonText
            borderColor = null
        }
        else -> {
            bg = p.layer2
            fg = p.textPrimary
            borderColor = p.borderL3
        }
    }
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(shape)
                .background(bg)
                .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * 输入框：圆角 12、inputMajor 底、borderL4 边，聚焦时描 accent，错误时描 error。
 * 单行最小高 44dp；多行按 [minLines]/[maxLines] 撑开（行高 22sp + 上下 10dp）。
 * [leadingIcon] 可选前置图标；[trailing] 可选尾部自定义内容（如清除/显隐按钮）。
 */
@Composable
internal fun MobileTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 4,
    enabled: Boolean = true,
    fontSize: TextUnit = 16.sp,
    leadingIcon: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(DshRadius.md.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor = when {
        isError -> p.error
        !enabled -> p.borderL2
        focused -> p.accent
        else -> p.borderL4
    }
    val bg = if (enabled) p.inputMajor else p.selector
    val textColor = if (enabled) p.textPrimary else p.textTertiary
    val lineHeight = 22.sp
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines.coerceAtLeast(1),
        maxLines = if (singleLine) 1 else maxLines.coerceAtLeast(minLines.coerceAtLeast(1)),
        textStyle = TextStyle(
            color = textColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = FontWeight.Normal,
        ),
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        cursorBrush = SolidColor(if (enabled) p.accent else p.textTertiary),
        interactionSource = interactionSource,
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(shape)
                    .background(bg)
                    .border(
                        width = if (focused || isError) 1.5.dp else 1.dp,
                        color = borderColor,
                        shape = shape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leadingIcon != null) {
                    Icon(
                        painter = painterResource(leadingIcon),
                        contentDescription = null,
                        tint = if (enabled) p.textTertiary else p.textCaption,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            color = if (enabled) p.textTertiary else p.textCaption,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            maxLines = if (singleLine) 1 else minLines.coerceAtLeast(1),
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
                if (trailing != null) {
                    Spacer(Modifier.width(6.dp))
                    trailing()
                }
            }
        },
    )
}

/**
 * 卡片：layer2 底（浅色白底）、圆角 20、1dp borderL2（近似 web 0.5px 描边）。
 * [onClick] 非空时可点：按下态底色切 selector、描边切 borderL3，形成可见点击反馈（无 ripple）。
 * 默认 [contentPadding] 为 0，由内容自行控制内边距（例如整行列表 / 带分隔线的设置卡）。
 */
@Composable
internal fun MobileCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(DshRadius.xl.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedNow = onClick != null && pressed
    val bg = if (pressedNow) p.selector else p.layer2
    val borderColor = if (pressedNow) p.borderL3 else p.borderL2
    Column(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(contentPadding),
        content = content,
    )
}

/**
 * 胶囊 chip / 筛选 tab：视觉高 [height]（默认 32dp，可用 28dp），圆角 8，13sp。
 * selected：selector 底 + 主文字 + Medium；未选中：透明底 + 次文字。
 * 点击热区默认 44dp（[minTouchTarget] 可调小）。[trailingChevron] 在尾部加 14dp chevron-down。
 */
@Composable
internal fun MobileChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    trailingChevron: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 32.dp,
    minTouchTarget: Dp = 44.dp,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(DshRadius.sm.dp)
    val touchHeight = maxOf(height, minTouchTarget)
    val fg = when {
        !enabled -> p.textTertiary.copy(alpha = 0.5f)
        selected -> p.textPrimary
        else -> p.textSecondary
    }
    val iconTint = when {
        !enabled -> p.textTertiary.copy(alpha = 0.5f)
        selected -> p.textPrimary
        else -> p.textSecondary
    }
    Box(
        modifier = modifier
            .height(touchHeight)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(height)
                .clip(shape)
                .background(if (selected) p.selector else Color.Transparent)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingChevron) {
                Spacer(Modifier.width(2.dp))
                Icon(
                    painter = painterResource(R.drawable.lucide_ic_chevron_down),
                    contentDescription = null,
                    tint = p.textTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/**
 * web 风格开关：轨道 36×20（圆角全圆），滑块 16dp；选中轨道用 primaryButton、滑块用 primaryButtonText，
 * 未选中轨道用 borderL3。点击热区默认 44×44（[minTouchTarget] 可调小）。
 */
@Composable
internal fun MobileSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = 44.dp,
) {
    val p = LocalDshPalette.current
    val touchW = maxOf(36.dp, minTouchTarget)
    val touchH = maxOf(20.dp, minTouchTarget)
    val trackColor by animateColorAsState(
        targetValue = if (checked) p.primaryButton else p.borderL3,
        animationSpec = tween(durationMillis = 120),
        label = "mobileSwitchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            checked -> p.primaryButtonText
            p.dark -> p.textCaption
            else -> p.layer2
        },
        animationSpec = tween(durationMillis = 120),
        label = "mobileSwitchThumb",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = tween(durationMillis = 120),
        label = "mobileSwitchThumbOffset",
    )
    Box(
        modifier = modifier
            .size(touchW, touchH)
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp, 20.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(trackColor),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(thumbColor),
            )
        }
    }
}

/**
 * 弹层/菜单入场淡入（web MenuSurface/Modal 的 opacity enter 动画，约 160ms）。
 * 返回读取当前 alpha 的 lambda，配合 graphicsLayer { alpha = dialogAlpha() } 只在绘制阶段刷新，不触发整页重组。
 */
@Composable
internal fun rememberDialogEntranceAlpha(): () -> Float {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        alpha.animateTo(1f, animationSpec = tween(160, easing = FastOutSlowInEasing))
    }
    return { alpha.value }
}

/**
 * 居中弹层：全屏 scrim + 390dp 宽、圆角 28、layer2、24dp 内边距的卡片（web 重命名/确认弹层样式）。
 * 使用 Dialog 窗口：系统返回键/点击遮罩关闭；安全区与输入法 insets 自动避让。
 */
@Composable
internal fun MobileModal(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(p.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            MobileDialogCard(content = content)
        }
    }
}

/**
 * 弹层卡片本体（不含遮罩/Dialog 窗口）。用于自定义容器的弹层，或嵌套在 [MobileModal] 之外。
 * 圆角 28、layer2、borderL2、padding 24，最大宽 390dp；拦截空白处点击，避免穿透到遮罩关闭。
 */
@Composable
internal fun MobileDialogCard(
    modifier: Modifier = Modifier,
    maxWidth: Dp = 390.dp,
    contentPadding: PaddingValues = PaddingValues(24.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(DshRadius.panel.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = maxWidth)
            .clip(shape)
            .background(p.layer2)
            .border(1.dp, p.borderL2, shape)
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .padding(contentPadding),
        content = content,
    )
}

/**
 * 全屏覆盖层（设置页、文件/终端/自动化任务等全屏面板）：Dialog 铺满整屏，背景默认 bgBase，
 * 内容自动避让安全区；系统返回键触发 [onDismiss]。
 */
@Composable
internal fun MobileFullscreenOverlay(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = LocalDshPalette.current.bgBase,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(background),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                content = content,
            )
        }
    }
}

/**
 * 顶部栏：高 50dp，左侧可选 [onMenu]（panel-left 图标，打开侧边栏），中间标题 16sp Medium，
 * 右侧 [actions] 插槽（通常放 MobileIconButton）。背景沿用 bgBase。
 */
@Composable
internal fun MobileTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onMenu: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .background(p.bgBase)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMenu != null) {
            MobileIconButton(
                iconRes = R.drawable.lucide_ic_panel_left,
                contentDescription = "打开侧边栏",
                onClick = onMenu,
            )
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = title,
            color = p.textPrimary,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = actions,
        )
    }
}

/**
 * 分组小标题（如设置页「常规」「会话偏好」、抽屉「工作区」）。
 * 默认 13sp Medium 次文字色；[fontSize]/[color] 可按场景覆盖；[trailing] 可放右侧操作。
 */
@Composable
internal fun MobileSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalDshPalette.current.textSecondary,
    fontSize: TextUnit = 13.sp,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/**
 * 列表行（设置项、菜单项、自动化任务行等）：最小高 44dp、圆角 10、左右 12dp。
 * [selected] 用 selector 底；[danger] 文字/图标用 error；[trailingText]/[trailingIconRes]/[trailing] 三选多。
 * [iconRes] 为前置 18dp 图标；[subtitle] 为 12sp 次文字说明。onClick 为 null 时不可点。
 */
@Composable
internal fun MobileListItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconRes: Int? = null,
    iconTint: Color = LocalDshPalette.current.textSecondary,
    trailingText: String? = null,
    trailingIconRes: Int? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(10.dp)
    val titleColor = when {
        !enabled -> p.textTertiary.copy(alpha = 0.6f)
        danger -> p.error
        else -> p.textPrimary
    }
    val iconColor = when {
        !enabled -> p.textTertiary.copy(alpha = 0.6f)
        danger -> p.error
        else -> iconTint
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(if (selected) p.selector else Color.Transparent)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = if (enabled) p.textTertiary else p.textCaption,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailingText,
                color = if (enabled) p.textTertiary else p.textCaption,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 1,
            )
        }
        if (trailingIconRes != null) {
            Spacer(Modifier.width(8.dp))
            Icon(
                painter = painterResource(trailingIconRes),
                contentDescription = null,
                tint = if (enabled) p.textTertiary else p.textCaption,
                modifier = Modifier.size(16.dp),
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}
