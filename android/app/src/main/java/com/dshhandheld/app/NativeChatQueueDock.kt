package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 排队消息条（对齐 web QueueDock）：展示 inbox next-turn 待发送消息。
 * 单条直接显示；多条默认折叠为「N 条排队消息」可展开；支持编辑（仅纯文本）、删除、插话发送（仅运行中可用）。
 * 修改通过 session/updateQueue 提交，随后由 inbox splice 事件 / projection 对账更新本列表。
 */
@Composable
internal fun ChatQueueDock(
    items: List<QueuedInput>,
    running: Boolean,
    busyId: String?,
    onEdit: (itemId: String, newText: String, onDone: (Boolean) -> Unit) -> Unit,
    onRemove: (itemId: String) -> Unit,
    onSteer: (itemId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(16.dp)
    var collapsed by remember { mutableStateOf(true) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    LaunchedEffect(items.map { it.id }) {
        if (editingId != null && items.none { it.id == editingId }) {
            editingId = null
            editDraft = ""
        }
    }
    val showList = items.size <= 1 || !collapsed || editingId != null
    val busy = busyId != null

    Column(modifier.clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape)) {
        if (items.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = editingId == null && !busy) { collapsed = !collapsed }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_list), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = items.size.toString() + " 条排队消息",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    painterResource(if (showList) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down),
                    null,
                    tint = p.textTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (showList) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).clip(RoundedCornerShape(1.dp)).background(p.borderL2))
            }
        }
        if (showList) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 190.dp).verticalScroll(rememberScrollState()),
            ) {
                items.forEach { item ->
                    QueueRow(
                        item = item,
                        running = running,
                        busy = busy,
                        busyHere = busyId == item.id,
                        editing = editingId == item.id,
                        editDraft = editDraft,
                        onEditDraft = { editDraft = it },
                        onStartEdit = { editingId = item.id; editDraft = item.text },
                        onCancelEdit = { editingId = null; editDraft = "" },
                        onSaveEdit = {
                            val next = editDraft.trim()
                            if (next.isNotEmpty()) {
                                onEdit(item.id, next) { ok ->
                                    if (ok) {
                                        editingId = null
                                        editDraft = ""
                                    }
                                }
                            }
                        },
                        onRemove = { onRemove(item.id) },
                        onSteer = { onSteer(item.id) },
                    )
                    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(0.5.dp).clip(RoundedCornerShape(1.dp)).background(p.borderL2))
                }
            }
        }
    }
}

@Composable
private fun QueueRow(
    item: QueuedInput,
    running: Boolean,
    busy: Boolean,
    busyHere: Boolean,
    editing: Boolean,
    editDraft: String,
    onEditDraft: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onRemove: () -> Unit,
    onSteer: () -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (editing) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(p.inputMajor).padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                MobTextField(
                    value = editDraft,
                    onValueChange = onEditDraft,
                    placeholder = "编辑排队消息",
                    modifier = Modifier.fillMaxWidth(),
                    textSize = 14,
                )
            }
            Spacer(Modifier.width(2.dp))
            MobIconButton(
                iconRes = R.drawable.lucide_ic_check,
                contentDescription = "保存排队消息",
                onClick = onSaveEdit,
                enabled = editDraft.trim().isNotEmpty() && !busy,
                tint = p.accent,
                size = 28.dp,
                iconSize = 15.dp,
            )
            MobIconButton(
                iconRes = R.drawable.lucide_ic_x,
                contentDescription = "取消编辑",
                onClick = onCancelEdit,
                enabled = !busy,
                size = 28.dp,
                iconSize = 15.dp,
            )
            return
        }
        Icon(painterResource(R.drawable.lucide_ic_list), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.preview,
                color = p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.attachments.isNotEmpty() && item.text.isNotBlank()) {
                Text(
                    text = item.attachments.joinToString(" · ") { att ->
                        att.name.ifBlank { if (att.kind == "image") "图片" else "文件" }
                    },
                    color = p.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (busyHere) {
            Spacer(Modifier.width(4.dp))
            CircularProgressIndicator(color = p.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(14.dp))
        } else {
            MobIconButton(
                iconRes = R.drawable.lucide_ic_pencil,
                contentDescription = if (item.editable) "编辑排队消息" else "编辑排队消息（含非文本内容，暂不支持）",
                onClick = onStartEdit,
                enabled = item.editable && !busy,
                size = 28.dp,
                iconSize = 14.dp,
            )
            MobIconButton(
                iconRes = R.drawable.lucide_ic_trash,
                contentDescription = "删除排队消息",
                onClick = onRemove,
                enabled = !busy,
                size = 28.dp,
                iconSize = 14.dp,
            )
            MobIconButton(
                iconRes = R.drawable.lucide_ic_send,
                contentDescription = if (running) "插话发送" else "仅运行中可插话发送",
                onClick = onSteer,
                enabled = running && !busy,
                size = 28.dp,
                iconSize = 14.dp,
            )
        }
    }
}
