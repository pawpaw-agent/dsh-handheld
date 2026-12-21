package com.dshhandheld.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.dsh_core.DshStreamEvent

/*
 * 会话未读/已读状态（对齐 Web session-status）：
 *  - sessionStatus/follow 流：baseline(items[]) 与 changed(state)；
 *  - sessionStatus/mark：unread / read(throughTurn)；
 *  - unread = manualUnread || completedTurn > readTurn；failed 仅影响未读点的颜色。
 */

internal data class SessionReadState(
    val sessionId: String,
    val completedTurn: Int,
    val failed: Boolean,
    val readTurn: Int,
    val manualUnread: Boolean,
) {
    val unread: Boolean get() = manualUnread || completedTurn > readTurn
}

internal sealed interface SessionStatusFrame {
    data class Baseline(val items: List<SessionReadState>) : SessionStatusFrame
    data class Changed(val state: SessionReadState) : SessionStatusFrame
}

private fun parseSessionReadState(obj: JSONObject?): SessionReadState? {
    val id = obj?.optString("sessionId").orEmpty().trim()
    if (obj == null || id.isEmpty()) return null
    return SessionReadState(
        sessionId = id,
        completedTurn = obj.optInt("completedTurn", 0).coerceAtLeast(0),
        failed = obj.optBoolean("failed", false),
        readTurn = obj.optInt("readTurn", 0).coerceAtLeast(0),
        manualUnread = obj.optBoolean("manualUnread", false),
    )
}

internal fun parseSessionStatusFrame(raw: String?): SessionStatusFrame? {
    val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return null
    return when (root.optString("type")) {
        "baseline" -> {
            val arr = root.optJSONArray("items") ?: root.optJSONObject("value")?.optJSONArray("items")
            val items = ArrayList<SessionReadState>()
            if (arr != null) {
                for (i in 0 until arr.length()) parseSessionReadState(arr.optJSONObject(i))?.let { items += it }
            }
            SessionStatusFrame.Baseline(items)
        }
        "changed" -> {
            val state = root.optJSONObject("state") ?: root.optJSONObject("value")?.optJSONObject("state")
            parseSessionReadState(state)?.let { SessionStatusFrame.Changed(it) }
        }
        else -> null
    }
}

internal fun applySessionStatusFrame(
    current: Map<String, SessionReadState>,
    frame: SessionStatusFrame,
): Map<String, SessionReadState> = when (frame) {
    is SessionStatusFrame.Baseline -> frame.items.associateBy { it.sessionId }
    is SessionStatusFrame.Changed -> current + (frame.state.sessionId to frame.state)
}

internal fun sessionUnreadIds(states: Map<String, SessionReadState>): Set<String> =
    states.values.filter { it.unread }.map { it.sessionId }.toSet()

internal fun sessionUnreadFailedIds(states: Map<String, SessionReadState>): Set<String> =
    states.values.filter { it.unread && it.failed }.map { it.sessionId }.toSet()

/** 会话菜单里的阅读状态动作文案：已读可标未读，未读可标已读。 */
internal fun sessionReadToggleLabel(unread: Boolean): String = if (unread) "标为已读" else "标为未读"

internal fun sessionReadActionArgs(sessionId: String, actionType: String, throughTurn: Int? = null): JSONObject {
    val action = JSONObject().put("type", actionType)
    if (actionType != "unread") action.put("throughTurn", throughTurn ?: 0)
    return JSONObject().put("sessionId", sessionId).put("action", action)
}

/** 解析 sessionStatus/mark 的完整 envelope；返回 null 表示成功，否则为可展示的中文错误。 */
internal fun parseSessionMarkEnvelope(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return "Host 未返回结果。"
    val root = runCatching { JSONObject(text) }.getOrNull() ?: return "未读状态响应格式异常。"
    if (root.optBoolean("ok", false)) return null
    val error = root.optJSONObject("error")
    val code = error?.optString("code").orEmpty()
    val message = error?.optString("message").orEmpty().trim()
    return when (code) {
        "session-status/not-found" -> "会话已不存在。"
        "session-status/unavailable" -> "未读状态暂不可用，请稍后重试。"
        else -> message.ifBlank { "更新未读状态失败，请稍后重试。" }
    }
}

/** 长期跟随会话未读状态流；断线后延迟重连，取消协程时关闭流并退出。 */
internal suspend fun followSessionReadStatus(
    activity: NativeClientActivity,
    onFrame: (SessionStatusFrame) -> Unit,
) {
    while (currentCoroutineContext().isActive) {
        val stream = try {
            withContext(Dispatchers.IO) { activity.openRawStream("sessionStatus/follow", "{}") }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            delay(3000)
            continue
        }
        var reconnect = false
        try {
            while (currentCoroutineContext().isActive) {
                val event = withContext(Dispatchers.IO) { stream.next(1000) }
                when (event) {
                    is DshStreamEvent.Timeout -> Unit
                    is DshStreamEvent.Item -> parseSessionStatusFrame(event.valueJson)?.let(onFrame)
                    is DshStreamEvent.Error, DshStreamEvent.End, DshStreamEvent.Closed -> {
                        reconnect = true
                        break
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            reconnect = true
        } finally {
            withContext(Dispatchers.IO) { runCatching { stream.shutdown() } }
        }
        if (reconnect) delay(3000)
    }
}
