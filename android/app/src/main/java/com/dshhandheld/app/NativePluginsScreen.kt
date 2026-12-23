package com.dshhandheld.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* 原生「插件」页：只读列出 Host Loader 插件行，支持搜索与可寻址行的启用/停用。 */

@Composable
internal fun NativePluginsScreen(
    activity: NativeClientActivity,
    onClose: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<NativePluginRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reloadKey by remember { mutableIntStateOf(0) }
    var busyEntryId by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastIsError by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey, activity.clientGeneration) {
        loading = true
        error = null
        val raw = withContext(Dispatchers.IO) { runCatching { activity.listPlugins() }.getOrNull() }
        if (raw == null) {
            error = "无法连接 Host，请稍后重试。"
        } else {
            val outcome = parsePluginListEnvelope(raw)
            if (outcome.ok) {
                rows = outcome.rows
            } else {
                error = outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "加载插件列表失败。"
            }
        }
        loading = false
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }
    BackHandler(onBack = onClose)
    val filtered = remember(rows, query) { filterPluginRows(rows, query) }

    fun toggle(row: NativePluginRow) {
        if (busyEntryId != null || row.readOnly) return
        busyEntryId = row.entryId
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.setPluginEnabled(row.entryId, !row.enabled) }.getOrNull()
            }
            if (raw == null) {
                toast = "无法连接 Host，请稍后重试。"
                toastIsError = true
            } else {
                val outcome = parsePluginSetEnvelope(raw)
                if (outcome.ok) {
                    val target = if (row.enabled) "已停用" else "已启用"
                    toast = when (outcome.application) {
                        "restart-required" -> target + "；需要重启 Host 后生效（" + pluginRestartReasonLabel(outcome.restartReason) + "）"
                        "overridden" -> target + "，但被更高优先级配置覆盖，当前未生效"
                        else -> if (outcome.changed) target else "插件状态未变化"
                    }
                    toastIsError = false
                } else {
                    toast = "切换插件状态失败：" + (outcome.errorMessage?.takeIf { it.isNotBlank() } ?: "请稍后重试。")
                    toastIsError = true
                }
            }
            busyEntryId = null
            reloadKey++
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MobIconButton(R.drawable.lucide_ic_chevron_left, "返回", onClose, size = 40.dp, iconSize = 20.dp)
                Text("插件", color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                MobIconButton(R.drawable.lucide_ic_refresh_cw, "刷新插件列表", { reloadKey++ }, size = 38.dp, iconSize = 17.dp, enabled = !loading)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Text("当前 Host 的 Loader 插件：仅可寻址行支持启停；失败项保留启动诊断。", color = p.textTertiary, fontSize = 11.5.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(8.dp))
                MobTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索插件标题、模块或说明",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textSize = 14,
                )
                Spacer(Modifier.height(6.dp))
            }
            error?.let { message ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    MobButton("重试", onClick = { reloadKey++ }, primary = false, enabled = !loading)
                }
            }
            when {
                loading && rows.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在读取插件…", color = p.textTertiary, fontSize = 13.sp)
                }
                filtered.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(top = 48.dp, start = 24.dp, end = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (rows.isEmpty()) "未读取到插件行" else "没有匹配的插件",
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (rows.isEmpty()) "Host 未返回任何非分组 Loader 插件。" else "尝试更换搜索词，或清空搜索查看全部插件。",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
                else -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                ) {
                    filtered.forEach { row ->
                        PluginRowCard(
                            row = row,
                            busy = busyEntryId == row.entryId,
                            onToggle = { toggle(row) },
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        toast?.let { message ->
            val bg = if (toastIsError) p.error else if (p.dark) p.elevated else Color(0xE60F1115)
            val fg = if (toastIsError) p.onAccent else if (p.dark) p.textPrimary else Color.White
            Text(
                message,
                color = fg,
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun PluginRowCard(
    row: NativePluginRow,
    busy: Boolean,
    onToggle: () -> Unit,
) {
    val p = LocalDshPalette.current
    val phaseFailed = row.phase.trim().equals("failed", ignoreCase = true)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(14.dp))
            .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(14.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.lucide_ic_plugin),
                contentDescription = null,
                tint = if (row.enabled) p.accent else p.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.moduleName.isNotBlank() && row.moduleName != row.title) {
                    Text(
                        row.moduleName,
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            MobChip(
                text = if (row.enabled) "已启用" else "已停用",
                onClick = onToggle,
                selected = row.enabled,
                enabled = !busy && !row.readOnly,
            )
        }
        if (row.description.isNotBlank()) {
            Text(
                row.description,
                color = p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluginPhaseLabel(row.phase),
                color = if (phaseFailed) p.error else p.textTertiary,
                fontSize = 11.sp,
            )
            if (row.readOnly) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "只读：" + pluginReadOnlyLabel(row.readOnlyReason),
                    color = p.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(color = p.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            }
        }
        if (row.diagnostic.isNotBlank()) {
            Text(
                row.diagnostic,
                color = p.error,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}