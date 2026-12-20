package com.dshhandheld.app

/*
 * 助手消息反馈（对齐 Web：最终回复操作行的 Like/Dislike + 反馈弹窗 + 撤回）。
 * Host 的 messageFeedback/list|put|delete 返回带版本的当前项；本文件只做协议解析与弹窗，
 * 列表/按钮状态由 NativeMobileChatScreen 持有并在成功后更新。
 */

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class NativeMessageFeedbackItem(
    val messageId: String,
    val rating: String,
    val version: String,
    val note: String? = null,
    val category: String? = null,
)

internal data class NativeFeedbackTarget(
    val messageId: String = "",
    val rating: String = "",
    /** true 表示会话级反馈（/feedback 弹窗，走 sessionFeedback/record）；否则为消息级。 */
    val sessionWide: Boolean = false,
)

internal data class NativeFeedbackMutation(
    val ok: Boolean,
    val item: NativeMessageFeedbackItem? = null,
    val errorCode: String? = null,
    val current: NativeMessageFeedbackItem? = null,
)

internal val FEEDBACK_CATEGORIES: List<Pair<String, String>> = listOf(
    "task-result" to "任务结果",
    "instruction-following" to "指令理解与遵循",
    "product-interaction" to "产品功能与交互",
    "service-stability" to "稳定性和速度",
    "resource-cost" to "资源使用与费用",
    "security-privacy-permission" to "安全隐私与权限",
    "other" to "其他",
)

private fun unwrapFeedbackEnvelope(raw: String): JSONObject? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val value = root.optJSONObject("value")
    // rpc 一般直接返回服务结果 {ok,value|error}；兼容外层 RemoteResult 再包一层的情况。
    return if (root.optBoolean("ok", false) && value != null && value.has("ok")) value else root
}

private fun parseFeedbackItem(obj: JSONObject?): NativeMessageFeedbackItem? {
    if (obj == null) return null
    val messageId = obj.optString("messageId").trim()
    val rating = obj.optString("rating").trim()
    val version = obj.optString("version").trim()
    if (messageId.isEmpty() || version.isEmpty() || (rating != "positive" && rating != "negative")) return null
    val note = if (obj.has("note") && !obj.isNull("note")) obj.optString("note") else null
    val category = if (obj.has("category") && !obj.isNull("category")) obj.optString("category").takeIf { it.isNotEmpty() } else null
    return NativeMessageFeedbackItem(messageId, rating, version, note, category)
}

internal fun parseMessageFeedbackList(raw: String): List<NativeMessageFeedbackItem>? {
    val result = unwrapFeedbackEnvelope(raw) ?: return null
    if (!result.optBoolean("ok", false)) return null
    val items = result.optJSONObject("value")?.optJSONArray("items") ?: return null
    val out = ArrayList<NativeMessageFeedbackItem>(items.length())
    for (i in 0 until items.length()) {
        parseFeedbackItem(items.optJSONObject(i))?.let { out.add(it) }
    }
    return out
}

internal fun parseMessageFeedbackPut(raw: String): NativeFeedbackMutation {
    val result = unwrapFeedbackEnvelope(raw) ?: return NativeFeedbackMutation(false, errorCode = "invalid")
    if (result.optBoolean("ok", false)) {
        val item = parseFeedbackItem(result.optJSONObject("value"))
        return if (item != null) NativeFeedbackMutation(true, item = item) else NativeFeedbackMutation(false, errorCode = "invalid")
    }
    val error = result.optJSONObject("error")
    return NativeFeedbackMutation(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotEmpty() } ?: "unknown",
        current = parseFeedbackItem(error?.optJSONObject("current")),
    )
}

internal fun parseMessageFeedbackDelete(raw: String): NativeFeedbackMutation {
    val result = unwrapFeedbackEnvelope(raw) ?: return NativeFeedbackMutation(false, errorCode = "invalid")
    if (result.optBoolean("ok", false)) return NativeFeedbackMutation(true)
    val error = result.optJSONObject("error")
    return NativeFeedbackMutation(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotEmpty() } ?: "unknown",
        current = parseFeedbackItem(error?.optJSONObject("current")),
    )
}

internal fun parseSessionFeedbackRecord(raw: String): NativeFeedbackMutation {
    val result = unwrapFeedbackEnvelope(raw) ?: return NativeFeedbackMutation(false, errorCode = "invalid")
    if (result.optBoolean("ok", false)) return NativeFeedbackMutation(true)
    val error = result.optJSONObject("error")
    return NativeFeedbackMutation(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotEmpty() } ?: "unknown",
    )
}

internal fun feedbackErrorMessage(code: String?): String = when (code) {
    "version-conflict" -> "这条反馈已在别处改动，已显示最新状态"
    "note-too-large" -> "描述太长，请缩短后再提交"
    "note-blank" -> "反馈详情不能只有空白"
    "target-not-found" -> "这条消息已不可用于反馈"
    "session-not-found" -> "会话已不可用，无法记录反馈"
    "transport", "invalid", "unknown" -> "反馈保存失败"
    else -> "反馈保存失败"
}

/** 反馈弹窗：分类 chips（单选可取消）+ 详情（可空）+ 提交/取消；成功后回调最新项并关闭。 */
@Composable
internal fun NativeFeedbackDialog(
    activity: NativeClientActivity,
    sessionId: String,
    target: NativeFeedbackTarget,
    existing: NativeMessageFeedbackItem?,
    onUpdated: (NativeMessageFeedbackItem?) -> Unit,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var note by remember(target.messageId, target.rating) { mutableStateOf("") }
    var category by remember(target.messageId, target.rating) { mutableStateOf<String?>(null) }
    var submitting by remember(target.messageId, target.rating) { mutableStateOf(false) }
    var error by remember(target.messageId, target.rating) { mutableStateOf<String?>(null) }

    fun submit() {
        if (submitting) return
        submitting = true
        error = null
        val trimmed = note.trim()
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    if (target.sessionWide) {
                        activity.sessionFeedbackRecord(
                            sessionId = sessionId,
                            text = trimmed.takeIf { it.isNotEmpty() },
                            category = category,
                        )
                    } else {
                        activity.messageFeedbackPut(
                            sessionId = sessionId,
                            messageId = target.messageId,
                            rating = target.rating,
                            note = trimmed.takeIf { it.isNotEmpty() },
                            category = category,
                            ifVersion = existing?.version,
                        )
                    }
                }.getOrNull()
            }
            val result = when {
                raw == null -> NativeFeedbackMutation(false, errorCode = "transport")
                target.sessionWide -> parseSessionFeedbackRecord(raw)
                else -> parseMessageFeedbackPut(raw)
            }
            submitting = false
            if (result.ok) {
                if (!target.sessionWide) onUpdated(result.item)
                onClose()
                onToast("感谢你的反馈")
            } else {
                if (!target.sessionWide && result.errorCode == "version-conflict") onUpdated(result.current)
                error = feedbackErrorMessage(result.errorCode)
            }
        }
    }

    Dialog(onDismissRequest = { if (!submitting) onClose() }) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("提交反馈", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(12.dp))
            Text("反馈分类", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FEEDBACK_CATEGORIES.forEach { (id, label) ->
                    MobChip(
                        text = label,
                        onClick = { if (!submitting) category = if (category == id) null else id },
                        selected = category == id,
                        enabled = !submitting,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("反馈详情", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            BasicTextField(
                value = note,
                onValueChange = { value -> if (!submitting) note = value },
                enabled = !submitting,
                textStyle = TextStyle(color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(p.accent),
                modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 220.dp)
                    .clip(RoundedCornerShape(12.dp)).background(p.bgBase)
                    .border(1.dp, p.borderL3, RoundedCornerShape(12.dp)),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().padding(12.dp)) {
                        if (note.isEmpty()) {
                            Text(
                                text = "填写详情以帮助我们改进体验，提交内容会包括当前对话的日志",
                                color = p.textTertiary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        inner()
                    }
                },
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error ?: "", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MobButton(
                    text = "取消",
                    onClick = { if (!submitting) onClose() },
                    primary = false,
                    enabled = !submitting,
                    modifier = Modifier.weight(1f),
                )
                MobButton(
                    text = if (submitting) "提交中…" else "提交",
                    onClick = { submit() },
                    enabled = !submitting,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
