package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 可复用的 Host 目录选择弹窗（directoryPicker/list）：当前路径、上一级/Home/刷新、子目录列表、
 * 隐藏目录切换、错误重试与「使用此目录」。供自动化任务工作目录等需要选 Host 路径的场景使用。
 */

internal fun hostDirectoryPickerInitialPath(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() && it.startsWith("/") }

@Composable
internal fun HostDirectoryPickerDialog(
    visible: Boolean,
    activity: NativeClientActivity,
    initialPath: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    title: String = "选择 Host 目录",
    confirmLabel: String = "使用此目录",
) {
    val p = LocalDshPalette.current
    var currentPath by remember(visible) { mutableStateOf(hostDirectoryPickerInitialPath(initialPath)) }
    var listing by remember(visible) { mutableStateOf<HostDirectoryListing?>(null) }
    var loading by remember(visible) { mutableStateOf(false) }
    var error by remember(visible) { mutableStateOf<String?>(null) }
    var reload by remember(visible) { mutableIntStateOf(0) }
    var showHidden by remember(visible) { mutableStateOf(false) }

    LaunchedEffect(visible, currentPath, reload) {
        if (!visible) return@LaunchedEffect
        loading = true
        error = null
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.directoryPickerList(currentPath) }.getOrNull()
        }
        val outcome = parseDirectoryListingEnvelope(raw)
        loading = false
        if (outcome.ok && outcome.listing != null) {
            listing = outcome.listing
        } else {
            listing = null
            error = if (raw == null) {
                "无法读取 Host 目录，请检查连接后重试。"
            } else {
                directoryPickerErrorMessage(outcome.errorCode, outcome.errorMessage)
            }
        }
    }

    ChatFadeDialog(visible = visible, onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 440.dp).clip(RoundedCornerShape(20.dp))
                    .background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    MobIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss)
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val crumbs = listing?.crumbs.orEmpty()
                    if (crumbs.size > 1) {
                        HostPickerLink("上一级", enabled = !loading) {
                            currentPath = crumbs[crumbs.size - 2].path
                        }
                    }
                    HostPickerLink("Home", enabled = !loading) {
                        currentPath = null
                    }
                    HostPickerLink("刷新", enabled = !loading) { reload++ }
                    Spacer(Modifier.weight(1f))
                    if (listing != null) {
                        HostPickerLink(
                            if (showHidden) "隐藏隐藏目录" else "显示隐藏目录",
                            enabled = !loading,
                        ) { showHidden = !showHidden }
                    }
                }
                Text(
                    listing?.path ?: currentPath ?: "Host Home",
                    color = p.textPrimary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                )
                error?.takeIf { it.isNotBlank() }?.let { message ->
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(4.dp))
                }
                if (loading) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = p.accent, strokeWidth = 1.8.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在读取目录…", color = p.textTertiary, fontSize = 12.sp)
                    }
                }
                val current = listing
                if (current != null) {
                    val entries = current.entries.filter { showHidden || !it.hidden }
                    if (entries.isEmpty()) {
                        Text("此目录没有子文件夹", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp)) {
                            items(entries, key = { it.path }) { entry ->
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !loading) { currentPath = entry.path }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(painterResource(R.drawable.lucide_ic_folder), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(entry.name, color = p.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (current.truncated) {
                        Text("目录内容较多，仅显示前部分。", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    HostPickerButton("取消", primary = false, enabled = !loading, onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    HostPickerButton(
                        confirmLabel,
                        primary = true,
                        enabled = !loading && current != null,
                        onClick = { current?.path?.let(onPick) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HostPickerLink(text: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) p.accent else p.textDimmed, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun HostPickerButton(text: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        Modifier.height(40.dp).clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    !enabled -> p.elevated
                    primary -> p.primaryButton
                    else -> p.elevated
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = when {
                !enabled -> p.textTertiary
                primary -> p.primaryButtonText
                else -> p.textPrimary
            },
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
