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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Host Agent 预设选择弹窗（agentPresets/list）：
 * 供自动化任务工作目录旁的 Agent 预设选择等场景使用；解析与展示名回退可纯函数单测。
 */

internal data class AgentPresetOption(
    val id: String,
    val name: String,
    val description: String,
    val broken: String,
    val isDefault: Boolean,
)

internal fun parseAgentPresets(raw: String?): List<AgentPresetOption>? {
    val root = runCatching { org.json.JSONObject(raw.orEmpty()) }.getOrNull() ?: return null
    val array = root.optJSONArray("presets") ?: return emptyList()
    val result = ArrayList<AgentPresetOption>(array.length())
    for (i in 0 until array.length()) {
        val row = array.optJSONObject(i) ?: continue
        val id = row.optString("id").trim()
        if (id.isEmpty()) continue
        result += AgentPresetOption(
            id = id,
            name = row.optString("name").trim(),
            description = row.optString("description").trim(),
            broken = row.optString("broken").trim(),
            isDefault = row.optBoolean("isDefault", false),
        )
    }
    return result
}

internal fun agentPresetDisplayName(option: AgentPresetOption): String =
    option.name.ifBlank { option.id }

@Composable
internal fun AgentPresetPickerDialog(
    visible: Boolean,
    activity: NativeClientActivity,
    selectedId: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    var presets by remember(visible) { mutableStateOf<List<AgentPresetOption>?>(null) }
    var loading by remember(visible) { mutableStateOf(false) }
    var error by remember(visible) { mutableStateOf<String?>(null) }
    var reload by remember(visible) { mutableIntStateOf(0) }

    LaunchedEffect(visible, reload) {
        if (!visible) return@LaunchedEffect
        loading = true
        error = null
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.agentPresetsList() }.getOrNull()
        }
        val parsed = parseAgentPresets(raw)
        loading = false
        if (parsed == null) {
            presets = null
            error = if (raw == null) "无法读取 Agent 预设列表，请检查 Host 连接后重试。" else "Agent 预设列表响应格式异常。"
        } else {
            presets = parsed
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
                    Text("选择 Agent 预设", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    MobIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss)
                }
                Spacer(Modifier.height(2.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("留空使用 Host 默认预设", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = !loading) { reload++ }.padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("刷新", color = if (loading) p.textDimmed else p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (loading && presets == null) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = p.accent, strokeWidth = 1.8.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在读取 Agent 预设…", color = p.textTertiary, fontSize = 12.sp)
                    }
                }
                error?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(6.dp))
                    Text(message, color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                val list = presets
                if (list != null) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        item(key = "__default__") {
                            AgentPresetPickerRow(
                                title = "使用默认预设",
                                subtitle = "不覆盖 Host 默认 Agent 预设",
                                selected = selectedId.isBlank(),
                                broken = "",
                                onClick = { onPick("") },
                            )
                        }
                        items(list, key = { it.id }) { option ->
                            AgentPresetPickerRow(
                                title = agentPresetDisplayName(option) + if (option.isDefault) "（默认）" else "",
                                subtitle = option.id + if (option.description.isNotBlank()) " · " + option.description else "",
                                selected = selectedId == option.id,
                                broken = option.broken,
                                onClick = { onPick(option.id) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(p.elevated)
                            .clickable(enabled = !loading) { onDismiss() }.padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentPresetPickerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    broken: String,
    onClick: () -> Unit,
) {
    val p = LocalDshPalette.current
    val enabled = broken.isBlank()
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) p.hover else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) p.textPrimary else p.textTertiary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (broken.isBlank()) subtitle else "不可用：" + broken,
                color = if (broken.isBlank()) p.textTertiary else p.error,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
