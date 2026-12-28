package com.dshhandheld.protocol

import com.dshhandheld.diag.DiagLog
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

/**
 * 订阅 dsh Host 的**权威**回合状态，用于在页面被系统冻住时也能发出「任务完成」通知。
 *
 * 该订阅通过 Rust 核心 [DshClient] 打开 `/api/remote.mux` 的 `$events` 流：
 * - `ready` 帧拿到 `clientId`
 * - `api-session/status` 驱动 [onStatus]（驱动通知与原生页会话状态刷新）
 * - `api-session/added` 提取会话名交给 [onSessionNamed]
 * - 其他 `waterfall` 明确回 `next`，避免审批/提问卡在这条连接上
 *
 * 认证用连接屏保存的 dsh 启动 token；token 暂不可用/过期时按 3s→60s 退避重试。
 */
class HarnessEventsClient(
    /** 隧道基址，形如 `http://127.0.0.1:3080`。 */
    private val baseUrl: String,
    /** 读取当前保存的 dsh 启动 token；为空时等待下一轮重试。 */
    private val tokenProvider: () -> String?,
    /** 收到 `api-session/status` 时回调：`(sessionId, running)`。在客户端线程上调用。 */
    private val onStatus: (String, Boolean) -> Unit,
    /** 收到 `api-session/added` 且能取到会话名时回调。 */
    private val onSessionNamed: (String, String) -> Unit = { _, _ -> },
    /** 收到任意 api-session 系列事件时回调（原始 event 名 + args），用于 UI 实时更新会话列表/状态。 */
    private val onSessionEvent: (String, org.json.JSONArray) -> Unit = { _, _ -> },
    /** 事件流就绪/重连成功时回调；UI 可据此补拉遗漏的会话快照。 */
    private val onReady: () -> Unit = {},
) {
    @Volatile private var stopped = false
    @Volatile private var nudgeRequested = false
    private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        stopped = false
        thread = Thread({ runLoop() }, "harness-events").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        stopped = true
        thread?.interrupt()
        thread = null
    }

    /** 隧道恢复/令牌刷新后调用：打断退避等待并立即重连（不终止循环）。 */
    fun nudgeNow() {
        if (stopped) return
        nudgeRequested = true
        thread?.interrupt()
    }

    private fun runLoop() {
        var backoffMs = 3_000L
        while (!stopped) {
            try {
                pump()
                backoffMs = 3_000L
            } catch (e: InterruptedException) {
                if (stopped) return
                nudgeRequested = false
                backoffMs = 3_000L
                continue
            } catch (e: Exception) {
                if (stopped) return
                DiagLog.w(TAG, "事件流断开：${e.javaClass.simpleName}: ${e.message}（${backoffMs}ms 后重连）")
            }
            if (stopped) return
            if (nudgeRequested) {
                nudgeRequested = false
                backoffMs = 3_000L
                continue
            }
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                if (stopped) return
                nudgeRequested = false
                backoffMs = 3_000L
                continue
            }
            backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
        }
    }

    private fun pump() {
        val token = tokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            throw IllegalStateException("尚无 dsh 启动 token（连接屏尚未完成令牌交换）")
        }
        val client = DshClient.connect(baseUrl, token, "answer")
        var stream: DshStream? = null
        try {
            stream = client.eventsStream()
            var clientId: String? = null
            DiagLog.i(TAG, "事件流已连接（Rust 核心）：$baseUrl/api/remote.mux")
            while (!stopped) {
                val event = stream.next(500)
                if (event is DshStreamEvent.Timeout) continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                        when (frame.optString("type")) {
                            "ready" -> {
                                clientId = frame.optString("clientId")
                                DiagLog.i(TAG, "事件流就绪：clientId=$clientId")
                                runCatching { onReady() }
                                    .onFailure { DiagLog.w(TAG, "onReady 回调抛异常：${it.message}") }
                            }
                            "emit" -> handleEmit(frame)
                            "waterfall" -> {
                                val eventId = frame.optString("eventId")
                                val id = clientId
                                if (id.isNullOrEmpty() || eventId.isEmpty()) {
                                    DiagLog.w(TAG, "waterfall 事件缺少 clientId/eventId，无法回话（eventId=$eventId）")
                                } else {
                                    val result = runCatching { client.answerEvent(id, eventId, "next", null) }
                                    if (result.isSuccess) {
                                        DiagLog.i(TAG, "waterfall 已回 next（eventId=$eventId）")
                                    } else {
                                        val error = result.exceptionOrNull()
                                        DiagLog.w(TAG, "waterfall 回 next 失败：${error?.javaClass?.simpleName}: ${error?.message}")
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                    is DshStreamEvent.Error -> throw IllegalStateException("事件流错误：${event.code}: ${event.message}")
                    DshStreamEvent.End, DshStreamEvent.Closed -> throw IllegalStateException("事件流结束")
                    DshStreamEvent.Timeout -> Unit
                }
            }
        } finally {
            runCatching { stream?.shutdown() }
            runCatching { client.shutdown() }
            runCatching { client.close() }
        }
    }

    private fun handleEmit(frame: JSONObject) {
        val eventName = frame.optString("event")
        val rawArgs = frame.optJSONArray("args")
        if (rawArgs != null && eventName.startsWith("api-session/")) {
            runCatching { onSessionEvent(eventName, rawArgs) }
                .onFailure { DiagLog.w(TAG, "onSessionEvent 回调抛异常：${it.message}") }
        }
        when (eventName) {
            STATUS_EVENT -> {
                val args = frame.optJSONArray("args") ?: return
                if (args.length() < 2) return
                val sessionId = args.optString(0)
                val running = args.optBoolean(1, false)
                DiagLog.i(TAG, "Host 报告回合状态：session=$sessionId running=$running")
                runCatching { onStatus(sessionId, running) }
                    .onFailure { DiagLog.w(TAG, "onStatus 回调抛异常：${it.message}") }
            }
            SESSION_ADDED_EVENT -> {
                val summary = frame.optJSONArray("args")?.optJSONObject(0)
                if (summary == null) {
                    DiagLog.w(TAG, "api-session/added 没有 summary 对象")
                    return
                }
                val proj = summary.optJSONObject("projections")
                DiagLog.i(
                    TAG,
                    "会话摘要：id=${summary.optString("sessionId")} name=${summary.optString("name").take(40)}" +
                        " origin=${summary.optString("origin")} parent=${summary.optString("parentSessionId")}" +
                        " cwd=${summary.optString("cwd")} blank=${summary.optBoolean("blank")}" +
                        " agentAvailable=${summary.optBoolean("agentAvailable")}" +
                        " projAsOf=${proj?.optLong("asOfSeq", -1) ?: -1}"
                )
                val id = summary.optString("sessionId")
                val name = pickSessionName(summary)
                if (id.isNotBlank() && name.isNotBlank()) {
                    DiagLog.i(TAG, "会话名：$id → $name")
                    runCatching { onSessionNamed(id, name) }
                        .onFailure { DiagLog.w(TAG, "onSessionNamed 回调抛异常：${it.message}") }
                }
            }
        }
    }

    companion object {
        private const val TAG = "DshEvents"
        private const val STATUS_EVENT = "api-session/status"
        private const val SESSION_ADDED_EVENT = "api-session/added"

        /** 从 SessionSummary 里挑一个能给人看的名字；取不到返回空串，调用方退回 id 尾号。 */
        private fun pickSessionName(o: JSONObject): String {
            fun text(obj: JSONObject, key: String): String {
                if (obj.isNull(key)) return ""
                val value = obj.optString(key, "").trim()
                return if (value == "null") "" else value
            }
            for (k in arrayOf("name", "title", "label", "displayName")) {
                val v = text(o, k)
                if (v.isNotEmpty()) return v
            }
            val proj = o.optJSONObject("projections") ?: return ""
            for (k in arrayOf("name", "title", "label")) {
                val v = text(proj, k)
                if (v.isNotEmpty()) return v
            }
            val values = proj.optJSONObject("values")
            if (values != null) {
                for (k in arrayOf("title", "name", "label")) {
                    val v = text(values, k)
                    if (v.isNotEmpty()) return v
                }
                val innerKeys = values.keys()
                while (innerKeys.hasNext()) {
                    val inner = values.optJSONObject(innerKeys.next()) ?: continue
                    for (kk in arrayOf("text", "value", "title", "name")) {
                        val v = text(inner, kk)
                        if (v.isNotEmpty()) return v
                    }
                }
            }
            val keys = proj.keys()
            while (keys.hasNext()) {
                val inner = proj.optJSONObject(keys.next()) ?: continue
                if (values != null && inner === values) continue
                for (kk in arrayOf("text", "value", "title", "name")) {
                    val v = text(inner, kk)
                    if (v.isNotEmpty()) return v
                }
            }
            return ""
        }
    }
}
