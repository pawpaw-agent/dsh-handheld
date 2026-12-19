package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 主机选择弹层：列表 + 探针延迟 + 上次结果 + 当前标记；底部「添加电脑」。 */
@Composable
internal fun HostPickerModal(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    val now = remember(state.hostPickerOpen) { System.currentTimeMillis() }
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.42f).dp
    MobileModal(onDismiss = actions.onCloseHostPicker) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("我的电脑", color = p.textPrimary, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                val caption = when (state.phase) {
                    ConnectPhase.Connected, ConnectPhase.Reconnecting -> "切换电脑会断开当前连接。"
                    ConnectPhase.Retrying -> "切换电脑会停止正在进行的自动重试。"
                    ConnectPhase.Connecting -> "正在连接，稍后再切换电脑。"
                    else -> "选择后回到连接页，点击「连接电脑」开始。"
                }
                Spacer(Modifier.height(2.dp))
                Text(caption, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
            }
            MobileIconButton(
                iconRes = R.drawable.lucide_ic_x,
                contentDescription = "关闭电脑列表",
                onClick = actions.onCloseHostPicker,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.hosts.isEmpty()) {
                Text(
                    "还没有保存过电脑，点下方「添加电脑」开始。",
                    color = p.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                )
            }
            state.hosts.forEach { host ->
                val active = host.id == state.activeHostId
                val probe = state.hostProbes[host.id]
                val probeText = hostProbeText(probe, active, state.phase == ConnectPhase.Connected)
                val probeColor = when (probe) {
                    is HostProbe.Reachable -> p.success
                    is HostProbe.Unreachable -> p.error
                    else -> if (active) p.success else p.textTertiary
                }
                val health = if (active) "" else HostHealth.summary(state.hostHealth[host.id], now)
                val subtitle = hostAddressText(host) + if (health.isNotBlank()) " · " + health else ""
                MobileListItem(
                    title = host.label,
                    subtitle = subtitle,
                    iconRes = R.drawable.lucide_ic_monitor,
                    selected = active,
                    enabled = state.canManageHosts,
                    onClick = { actions.onSelectHost(host.id) },
                    trailing = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = probeText,
                                color = probeColor,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            if (active) {
                                Spacer(Modifier.height(2.dp))
                                Text("当前电脑", color = p.success, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        MobileButton(
            text = "添加电脑",
            onClick = actions.onStartAddHost,
            primary = false,
            enabled = state.canManageHosts,
            iconRes = R.drawable.lucide_ic_plus,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PreferenceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(10.dp))
        MobileSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 连接设置弹层：自动连接 / 任务完成提醒 / 重置信任 / 版本。 */
@Composable
internal fun PreferencesModal(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    MobileModal(onDismiss = actions.onClosePreferences) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "连接设置",
                color = p.textPrimary,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            MobileIconButton(
                iconRes = R.drawable.lucide_ic_x,
                contentDescription = "关闭连接设置",
                onClick = actions.onClosePreferences,
            )
        }
        Spacer(Modifier.height(8.dp))
        PreferenceSwitchRow(
            title = "启动时自动连接",
            subtitle = "打开 App 时自动连接当前电脑；断开连接不会关闭这个开关",
            checked = state.autoConnect,
            onCheckedChange = actions.onToggleAutoConnect,
        )
        PreferenceSwitchRow(
            title = "任务完成时提醒我",
            subtitle = "后台任务结束时发送通知",
            checked = state.notifyTurn,
            onCheckedChange = actions.onToggleNotify,
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
        Spacer(Modifier.height(4.dp))
        MobileListItem(
            title = "重置已信任的电脑身份",
            subtitle = "电脑重装系统或 SSH 身份变了以后使用",
            iconRes = R.drawable.lucide_ic_shield_alert,
            trailingIconRes = R.drawable.lucide_ic_chevron_right,
            onClick = actions.onRequestResetTrust,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "DSH Handheld " + state.versionName,
            color = p.textTertiary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun DeleteHostConfirmModal(host: SshConfig, actions: ConnectActions) {
    val p = LocalDshPalette.current
    MobileModal(onDismiss = actions.onDismissDeleteHost) {
        Text("删除「" + host.label + "」？", color = p.textPrimary, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "会删除这台电脑的连接信息；如果正在使用，也会先断开连接。",
            color = p.textSecondary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MobileButton(
                text = "取消",
                onClick = actions.onDismissDeleteHost,
                primary = false,
                modifier = Modifier.weight(1f),
            )
            MobileButton(
                text = "删除",
                onClick = actions.onConfirmDeleteHost,
                primary = true,
                danger = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun ResetTrustConfirmModal(actions: ConnectActions) {
    val p = LocalDshPalette.current
    MobileModal(onDismiss = actions.onDismissResetTrust) {
        Text("重置已信任的电脑身份？", color = p.textPrimary, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "下次连接会重新确认电脑身份。只有电脑重装系统或 SSH 身份变化后才需要这样做。",
            color = p.textSecondary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MobileButton(
                text = "取消",
                onClick = actions.onDismissResetTrust,
                primary = false,
                modifier = Modifier.weight(1f),
            )
            MobileButton(
                text = "重置",
                onClick = actions.onConfirmResetTrust,
                primary = true,
                danger = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 诊断全屏覆盖层：等宽只读文本 + 复制 + 关闭。 */
@Composable
internal fun DiagnosticsOverlay(state: ConnectUiState, actions: ConnectActions) {
    val p = LocalDshPalette.current
    MobileFullscreenOverlay(onDismiss = actions.onCloseDiagnostics) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobileIconButton(
                iconRes = R.drawable.lucide_ic_chevron_left,
                contentDescription = "关闭诊断",
                onClick = actions.onCloseDiagnostics,
            )
            Text(
                "诊断",
                color = p.textPrimary,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            MobileIconButton(
                iconRes = R.drawable.lucide_ic_copy,
                contentDescription = "复制诊断信息",
                onClick = actions.onCopyDiagnostics,
                enabled = !state.diagnosticsLoading && state.diagnosticsText != null,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
        if (state.diagnosticsLoading && state.diagnosticsText == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.width(24.dp).height(24.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在收集诊断信息…", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        } else {
            SelectionContainer {
                Text(
                    text = state.diagnosticsText ?: "（暂无诊断信息）",
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}
