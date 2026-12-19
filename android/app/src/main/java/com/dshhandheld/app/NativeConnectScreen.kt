package com.dshhandheld.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.RowScope

/**
 * 连接页（全新设计）：单一滚动内容区 + 贴底动作区。
 * 顶部品牌/诊断/连接设置；状态 Hero 卡（含自动重试倒计时与错误指引）；当前电脑卡（打开主机弹层）；
 * 连接信息卡（折叠摘要 / 展开表单，支持添加、保存、删除）；底部主动作 + 次动作 + 5s 一次性提示。
 * 所有事实来自 ConnectUiState，所有操作通过 ConnectActions 回控制器 —— 无 View、无手绘浮层。
 */
@Composable
internal fun NativeConnectScreen(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .imePadding(),
        ) {
            ConnectHeader(actions)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                HeroCard(state, actions)
                HostCard(state, actions)
                FormCard(state, actions)
                Spacer(Modifier.height(2.dp))
            }
            BottomActions(state, actions)
        }
        if (state.hostPickerOpen) HostPickerModal(state, actions)
        if (state.preferencesOpen) PreferencesModal(state, actions)
        if (state.pendingDeleteHost != null) DeleteHostConfirmModal(state.pendingDeleteHost!!, actions)
        if (state.pendingResetTrust) ResetTrustConfirmModal(actions)
        if (state.diagnosticsOpen) DiagnosticsOverlay(state, actions)
    }
}

@Composable
private fun ConnectHeader(actions: ConnectActions) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(p.primaryButton),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_dsh_whale),
                contentDescription = null,
                tint = p.primaryButtonText,
                modifier = Modifier.width(23.dp).height(18.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text("DSH Handheld", fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
            Text("连接你的电脑工作台", fontSize = 12.sp, lineHeight = 16.sp, color = p.textTertiary)
        }
        MobileIconButton(
            iconRes = R.drawable.lucide_ic_gauge,
            contentDescription = "诊断",
            onClick = actions.onOpenDiagnostics,
        )
        MobileIconButton(
            iconRes = R.drawable.lucide_ic_sliders,
            contentDescription = "连接设置",
            onClick = actions.onOpenPreferences,
        )
    }
}

private data class PhaseStyle(val label: String, val color: Color, val background: Color, val icon: Int)

@Composable
private fun phaseStyle(phase: ConnectPhase): PhaseStyle {
    val p = LocalDshPalette.current
    return when (phase) {
        ConnectPhase.Idle -> PhaseStyle("未连接", p.textSecondary, p.selector, R.drawable.lucide_ic_monitor)
        ConnectPhase.Connecting -> PhaseStyle("连接中", p.accent, p.accent.copy(alpha = 0.14f), R.drawable.lucide_ic_loader)
        ConnectPhase.Retrying -> PhaseStyle("自动重试中", p.warn, p.warnTertiary, R.drawable.lucide_ic_refresh_cw)
        ConnectPhase.Failed -> PhaseStyle("连接失败", p.error, p.errorBg, R.drawable.lucide_ic_triangle_alert)
        ConnectPhase.Reconnecting -> PhaseStyle("自动恢复中", p.warn, p.warnTertiary, R.drawable.lucide_ic_refresh_cw)
        ConnectPhase.Connected -> PhaseStyle("已连接", p.success, p.success.copy(alpha = 0.14f), R.drawable.lucide_ic_check_circle)
    }
}

private fun heroSubtitle(state: ConnectUiState): String {
    val current = state.currentHost
    val target = when {
        current == null -> "新电脑 · " + formAddressText(state.form)
        state.editingNewHost -> if (state.form.name.trim().isNotEmpty()) {
            "新电脑 · " + state.form.name.trim() + " · " + formAddressText(state.form)
        } else {
            "新电脑 · " + formAddressText(state.form)
        }
        else -> hostDisplayWithAddress(current)
    }
    return when (state.phase) {
        ConnectPhase.Idle -> if (current == null && state.hosts.isEmpty()) {
            "还没有添加电脑，填写下方连接信息开始使用"
        } else if (state.editingNewHost) {
            "准备连接 " + target
        } else {
            "上次连的是 " + target
        }
        ConnectPhase.Connecting -> "正在连接 " + target
        ConnectPhase.Retrying, ConnectPhase.Failed -> "目标：" + target
        ConnectPhase.Reconnecting -> target + " 的连接中断了"
        ConnectPhase.Connected -> current?.let { "当前：" + hostDisplayWithAddress(it) } ?: "当前：" + target
    }
}

@Composable
private fun HeroCard(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    val style = phaseStyle(state.phase)
    MobileCard(contentPadding = PaddingValues(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(style.background)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(style.color))
                Spacer(Modifier.width(6.dp))
                Text(style.label, color = style.color, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.weight(1f))
            Icon(
                painter = painterResource(style.icon),
                contentDescription = null,
                tint = style.color,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(retryTitle(state.phase), color = p.textPrimary, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(heroSubtitle(state), color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        if (state.phase == ConnectPhase.Connecting) {
            Spacer(Modifier.height(16.dp))
            ConnectProgressBar()
            Spacer(Modifier.height(10.dp))
            Text(
                if (state.form.usesKey) "正在建立安全通道，并确认私钥登录…" else "正在建立安全通道，并确认账号登录…",
                color = p.textTertiary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
        if (state.phase == ConnectPhase.Retrying || state.phase == ConnectPhase.Failed || state.phase == ConnectPhase.Reconnecting) {
            Spacer(Modifier.height(14.dp))
            val countdown = retryCountdownText(state.retryAttempt, state.retrySecondsLeft, state.retryDialing)
            if (countdown != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.lucide_ic_refresh_cw), null, tint = p.warn, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(countdown, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(8.dp))
            }
            state.failureHint?.let { hint ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.padding(top = 2.dp).size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(hint, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
            if (!state.formExpanded && !state.editingNewHost && state.hosts.isNotEmpty() && state.canManageHosts) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "修改连接信息",
                    color = p.accent,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { actions.onToggleForm() }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
            if (state.phase == ConnectPhase.Failed && state.retryAttempt == 0) {
                Spacer(Modifier.height(8.dp))
                Text("自动重试已停止，可检查信息后手动重新连接。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}

/** 自绘极简进度条：inspection 模式下停在固定位置，保证 Roborazzi 截图可复现。 */
@Composable
private fun ConnectProgressBar() {
    val p = LocalDshPalette.current
    val inspection = LocalInspectionMode.current
    val shift = if (inspection) {
        0.28f
    } else {
        val transition = rememberInfiniteTransition(label = "connectProgress")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "connectProgressShift",
        )
        value
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)).background(p.borderL2),
    ) {
        val barWidth = maxWidth * 0.32f
        Box(
            Modifier.width(barWidth).height(3.dp)
                .offset(x = maxWidth * 0.68f * shift)
                .clip(RoundedCornerShape(999.dp))
                .background(p.accent),
        )
    }
}

@Composable
private fun HostCard(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    val current = state.currentHost
    val hasHosts = state.hosts.isNotEmpty()
    val canManage = state.canManageHosts && hasHosts
    val title = when {
        state.editingNewHost -> "新电脑（未保存）"
        current != null -> current.label
        else -> "添加你的第一台电脑"
    }
    val subtitle = when {
        state.editingNewHost -> if (hasHosts) "正在添加新电脑，切换可取消" else "填写下方连接信息开始使用"
        current != null -> hostAddressText(current)
        else -> "还没有保存过的电脑"
    }
    MobileCard(
        onClick = if (canManage) actions.onOpenHostPicker else null,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.alpha(if (state.canManageHosts) 1f else 0.55f),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(p.selector),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (state.editingNewHost || current == null) R.drawable.lucide_ic_plus_circle else R.drawable.lucide_ic_monitor),
                    contentDescription = null,
                    tint = p.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = p.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (canManage) {
                Spacer(Modifier.width(8.dp))
                Text("切换", color = p.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                Icon(painterResource(R.drawable.lucide_ic_chevron_right), null, tint = p.textTertiary, modifier = Modifier.size(16.dp))
            } else if (!state.canManageHosts) {
                Text("连接中", color = p.textTertiary, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
}

@Composable
private fun LabeledField(
    label: String,
    modifier: Modifier = Modifier,
    optional: Boolean = false,
    error: String? = null,
    helper: String? = null,
    content: @Composable () -> Unit,
) {
    val p = LocalDshPalette.current
    Column(modifier) {
        Text(
            text = label + if (optional) "（可选）" else "",
            color = p.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        content()
        if (error != null) {
            Spacer(Modifier.height(4.dp))
            Text(error, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
        } else if (helper != null) {
            Spacer(Modifier.height(4.dp))
            Text(helper, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun RowScope.AuthTab(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier.weight(1f).height(32.dp).clip(shape)
            .background(if (selected) p.layer2 else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, p.borderL2, shape) else Modifier)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) p.textPrimary else p.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun FormCard(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    val form = state.form
    val errors = state.formErrors
    val editingNew = state.editingNewHost
    val expanded = state.formExpanded || editingNew
    val canEdit = state.canManageHosts
    var passwordVisible by remember(state.activeHostId, editingNew) { mutableStateOf(false) }
    var keyPassVisible by remember(state.activeHostId, editingNew) { mutableStateOf(false) }
    var advancedOpen by remember(state.activeHostId, editingNew) { mutableStateOf(false) }

    MobileCard(contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (editingNew) "添加电脑" else "连接信息",
                        color = p.textPrimary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (!expanded && !editingNew) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            formSummary(form),
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                when {
                    editingNew && state.hosts.isNotEmpty() -> {
                        Text(
                            "取消",
                            color = if (canEdit) p.textSecondary else p.textTertiary.copy(alpha = 0.5f),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = canEdit) { actions.onCancelNewHost() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    !editingNew -> {
                        Text(
                            if (expanded) "收起" else "编辑",
                            color = if (canEdit) p.accent else p.accent.copy(alpha = 0.4f),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = canEdit) { actions.onToggleForm() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            if (expanded) {
                Spacer(Modifier.height(14.dp))
                LabeledField(label = "电脑名称", optional = true, error = errors.name) {
                    MobileTextField(
                        value = form.name,
                        onValueChange = { actions.onFormChange(form.copy(name = it)) },
                        placeholder = "例如：书房台式机",
                        enabled = canEdit,
                        leadingIcon = R.drawable.lucide_ic_monitor,
                    )
                }
                Spacer(Modifier.height(12.dp))
                LabeledField(label = "电脑地址", error = errors.host) {
                    MobileTextField(
                        value = form.host,
                        onValueChange = { actions.onFormChange(form.copy(host = it)) },
                        placeholder = "IP 或域名，例如 192.168.1.10",
                        enabled = canEdit,
                        leadingIcon = R.drawable.lucide_ic_globe,
                        isError = errors.host != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
                Spacer(Modifier.height(12.dp))
                LabeledField(label = "登录账号", error = errors.user) {
                    MobileTextField(
                        value = form.user,
                        onValueChange = { actions.onFormChange(form.copy(user = it)) },
                        placeholder = "电脑的登录账号",
                        enabled = canEdit,
                        leadingIcon = R.drawable.lucide_ic_user,
                        isError = errors.user != null,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("登录方式", color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.selector).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AuthTab("密码", selected = !form.usesKey, enabled = canEdit) {
                        actions.onFormChange(form.copy(authType = SshConfig.AUTH_PASSWORD))
                    }
                    AuthTab("私钥", selected = form.usesKey, enabled = canEdit) {
                        actions.onFormChange(form.copy(authType = SshConfig.AUTH_KEY))
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (form.usesKey) {
                    LabeledField(
                        label = "私钥文件",
                        error = errors.keyPath,
                        helper = "支持 OpenSSH / PEM 私钥，带口令的也可以",
                    ) {
                        MobileTextField(
                            value = form.keyPath,
                            onValueChange = { actions.onFormChange(form.copy(keyPath = it)) },
                            placeholder = "导入或粘贴私钥文件路径",
                            enabled = canEdit,
                            leadingIcon = R.drawable.lucide_ic_file_code,
                            isError = errors.keyPath != null,
                            trailing = {
                                MobileIconButton(
                                    iconRes = R.drawable.lucide_ic_file_plus,
                                    contentDescription = "导入私钥",
                                    onClick = actions.onImportKey,
                                    enabled = canEdit,
                                    size = 28.dp,
                                    minTouchTarget = 36.dp,
                                )
                            },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LabeledField(label = "私钥口令", optional = true) {
                        MobileTextField(
                            value = form.keyPass,
                            onValueChange = { actions.onFormChange(form.copy(keyPass = it)) },
                            placeholder = "没有口令可留空",
                            enabled = canEdit,
                            leadingIcon = R.drawable.lucide_ic_shield_alert,
                            visualTransformation = if (keyPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailing = {
                                MobileIconButton(
                                    iconRes = if (keyPassVisible) R.drawable.lucide_ic_eye_off else R.drawable.lucide_ic_eye,
                                    contentDescription = if (keyPassVisible) "隐藏私钥口令" else "显示私钥口令",
                                    onClick = { keyPassVisible = !keyPassVisible },
                                    enabled = canEdit,
                                    size = 28.dp,
                                    minTouchTarget = 36.dp,
                                )
                            },
                        )
                    }
                } else {
                    LabeledField(
                        label = "电脑登录密码",
                        error = errors.password,
                        helper = "只保存在本机，用于登录这台电脑",
                    ) {
                        MobileTextField(
                            value = form.password,
                            onValueChange = { actions.onFormChange(form.copy(password = it)) },
                            placeholder = "电脑的登录密码",
                            enabled = canEdit,
                            leadingIcon = R.drawable.lucide_ic_shield_alert,
                            isError = errors.password != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailing = {
                                MobileIconButton(
                                    iconRes = if (passwordVisible) R.drawable.lucide_ic_eye_off else R.drawable.lucide_ic_eye,
                                    contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                    onClick = { passwordVisible = !passwordVisible },
                                    enabled = canEdit,
                                    size = 28.dp,
                                    minTouchTarget = 36.dp,
                                )
                            },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
                        .clickable { advancedOpen = !advancedOpen }
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.lucide_ic_sliders), null, tint = p.textTertiary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("高级设置", color = p.textSecondary, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (advancedOpen) "收起" else "端口设置",
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                    Icon(
                        painterResource(if (advancedOpen) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down),
                        null,
                        tint = p.textTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (advancedOpen) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LabeledField(label = "SSH 端口", modifier = Modifier.weight(1f), error = errors.sshPort) {
                            MobileTextField(
                                value = form.sshPort,
                                onValueChange = { actions.onFormChange(form.copy(sshPort = it)) },
                                placeholder = "22",
                                enabled = canEdit,
                                isError = errors.sshPort != null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                        LabeledField(label = "工作台端口", modifier = Modifier.weight(1f), error = errors.workspacePort) {
                            MobileTextField(
                                value = form.workspacePort,
                                onValueChange = { actions.onFormChange(form.copy(workspacePort = it)) },
                                placeholder = "3080",
                                enabled = canEdit,
                                isError = errors.workspacePort != null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("通常保持默认即可：SSH 端口 22，工作台端口 3080。", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MobileButton(
                        text = "保存",
                        onClick = actions.onSaveForm,
                        primary = false,
                        enabled = canEdit,
                        iconRes = R.drawable.lucide_ic_check,
                        modifier = Modifier.weight(1f),
                    )
                    if (editingNew && state.hosts.isNotEmpty()) {
                        MobileButton(
                            text = "取消",
                            onClick = actions.onCancelNewHost,
                            primary = false,
                            enabled = canEdit,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (!editingNew) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "删除这台电脑",
                        color = if (canEdit) p.error else p.error.copy(alpha = 0.4f),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = canEdit) { actions.onDeleteHost() }
                            .padding(vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomActions(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    val primaryIcon = when (state.primaryAction) {
        ConnectPrimaryAction.CancelConnect -> R.drawable.lucide_ic_x
        ConnectPrimaryAction.OpenWorkspace -> R.drawable.lucide_ic_arrow_up_right
        ConnectPrimaryAction.Connect -> when (state.phase) {
            ConnectPhase.Retrying, ConnectPhase.Failed, ConnectPhase.Reconnecting -> R.drawable.lucide_ic_refresh_cw
            else -> R.drawable.lucide_ic_link
        }
    }
    Column(Modifier.fillMaxWidth().background(p.bgBase)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 20.dp), contentAlignment = Alignment.Center) {
                if (state.notice != null) {
                    Text(
                        text = state.notice,
                        color = if (state.noticeIsError) p.error else p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            MobileButton(
                text = state.primaryLabel,
                onClick = actions.onPrimary,
                primary = true,
                iconRes = primaryIcon,
                modifier = Modifier.fillMaxWidth(),
            )
            state.secondaryLabel?.let { label ->
                Spacer(Modifier.height(8.dp))
                MobileButton(
                    text = label,
                    onClick = actions.onSecondary,
                    primary = false,
                    danger = state.secondaryAction == ConnectSecondaryAction.Disconnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
