package com.dshhandheld.protocol

import com.dshhandheld.app.isAuthRefreshRequired
import com.dshhandheld.diag.DiagLog
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

/**
 * 订阅 dsh Host 的**权威**回合状态，用于在页面被系统冻住时也能发出「任务完成」通知。
 *
 * 该订阅通过 Rust 核心 [DshClient] 打开 `/api/remote.mux` 的 `$events` 流：
 * - `ready` 帧拿到 `clientId`（同时把断线重连退避归零）
 * - `api-session/status` 驱动 [onStatus]（驱动通知与原生页会话状态刷新）
 * - `api-session/added` 提取会话名交给 [onSessionNamed]
 * - 其他 `waterfall` 明确回 `next`，避免审批/提问卡在这条连接上
 *
 * 认证用当前 SSH 隧道已验证的启动 token；token 暂不可用/过期时按 3s→60s 退避重试。
 * 明确认证拒绝（401/403 或 token 交换被拒）时通过 [onAuthRejected] 通知上层重建客户端，
 * 网络异常不会触发该回调。
 */
class HarnessEventsClient(
    /** 隧道基址，形如 `http://127.0.0.1:3080`。 */
    private val baseUrl: String,
    /** 读取当前连接的 dsh 启动 token；为空时等待下一轮重试。 */
    private val tokenProvider: () -> String?,
    /** 收到 `api-session/status` 时回调：`(sessionId, running)`。在客户端线程上调用。 */
    private val onStatus: (String, Boolean) -> Unit,
    /** 收到 `api-session/added` 且能取到会话名时回调。 */
    private val onSessionNamed: (String, String) -> Unit = { _, _ -> },
    /** 收到任意 api-session 系列事件时回调（原始 event 名 + args），用于 UI 实时更新会话列表/状态。 */
    private val onSessionEvent: (String, org.json.JSONArray) -> Unit = { _, _ -> },
    /** 事件流就绪/重连成功时回调；UI 可据此补拉遗漏的会话快照。 */
    private val onReady: () -> Unit = {},
    /**
     * 明确认证被拒（401/403 或 token 交换被拒）时回调，仅用于通知上层刷新令牌/重建客户端；
     * 网络异常不会触发。在客户端线程上调用。
     */
    private val onAuthRejected: () -> Unit = {},
) {
    /** 单次 [start] 的运行上下文：每次 start 独立一份，旧线程即使尚未退出也不会影响新一轮。 */
    private class Run {
        @Volatile var active = true
        val backoff = EventBackoff()
        /** 容量 1：多个 nudge 合并成一次唤醒，不会触发连续两次立即重连。 */
        private val wakeups = ArrayBlockingQueue<Unit>(1)

        fun nudge() {
            wakeups.offer(Unit)
        }

        /** 停止本轮：失活并立即唤醒退避等待；不碰 native 句柄，由工作线程在 finally 释放资源。 */
        fun stop() {
            active = false
            wakeups.offer(Unit)
        }

        fun clearWakeups() {
            wakeups.clear()
        }

        /**
         * 等待 [delayMs] 或 nudge/停止；被 nudge 唤醒时把退避归零并立即重试。
         * 返回 false 表示本轮已停止。
         */
        fun awaitRetry(delayMs: Long): Boolean {
            if (!active) return false
            val woken = try {
                wakeups.poll(delayMs, TimeUnit.MILLISECONDS) != null
            } catch (_: InterruptedException) {
                false
            }
            if (!active) return false
            if (woken) backoff.reset()
            return true
        }
    }

    @Volatile private var run: Run? = null

    @Synchronized
    fun start() {
        if (run != null) return
        val nextRun = Run()
        run = nextRun
        Thread({ runLoop(nextRun) }, "harness-events").apply {
            isDaemon = true
            start()
        }
    }

    /** 立即返回：只失活并唤醒等待，旧线程随后自行关闭 stream/client。 */
    @Synchronized
    fun stop() {
        val current = run ?: return
        run = null
        current.stop()
    }

    /** 隧道恢复/令牌刷新后调用：打断退避等待并立即重连（不终止循环）；重复调用合并为一次。 */
    fun nudgeNow() {
        run?.nudge()
    }

    private fun runLoop(run: Run) {
        while (run.active) {
            var failure: Exception? = null
            try {
                pump(run)
            } catch (e: Exception) {
                failure = e
            }
            if (!run.active) return
            val error = failure ?: return // pump 只会在失活时正常返回
            val authRejected = isAuthRefreshRequired(error)
            val delayMs = run.backoff.nextFailureDelay()
            DiagLog.w(
                TAG,
                (if (authRejected) "事件流认证被拒绝" else "事件流断开") +
                    "：${error.javaClass.simpleName}: ${error.message}（${delayMs}ms 后重连）"
            )
            if (authRejected) {
                runCatching { onAuthRejected() }
                    .onFailure { DiagLog.w(TAG, "onAuthRejected 回调抛异常：${it.message}") }
                if (!run.active) return
            }
            if (!run.awaitRetry(delayMs)) return
        }
    }

    private fun pump(run: Run) {
        val token = tokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            throw IllegalStateException("尚无 dsh 启动 token（连接屏尚未完成令牌交换）")
        }
        if (!run.active) return
        val client = DshClient.connect(baseUrl, token, "answer")
        var stream: DshStream? = null
        try {
            if (!run.active) return
            val opened = client.eventsStream()
            stream = opened
            var clientId: String? = null
            DiagLog.i(TAG, "事件流已连接（Rust 核心）：$baseUrl/api/remote.mux")
            while (run.active) {
                val event = opened.next(500)
                if (!run.active) return
                if (event is DshStreamEvent.Timeout) continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                        if (!run.active) return
                        when (frame.optString("type")) {
                            "ready" -> {
                                clientId = frame.optString("clientId")
                                run.backoff.onReady()
                                run.clearWakeups()
                                DiagLog.i(TAG, "事件流就绪：clientId=$clientId")
                                if (run.active) {
                                    runCatching { onReady() }
                                        .onFailure { DiagLog.w(TAG, "onReady 回调抛异常：${it.message}") }
                                }
                            }
                            "emit" -> handleEmit(run, frame)
                            "waterfall" -> handleWaterfall(run, client, clientId, frame)
                            else -> Unit
                        }
                    }
                    is DshStreamEvent.Error -> {
                        if (!run.active) return
                        throw IllegalStateException("事件流错误：${event.code}: ${event.message}")
                    }
                    DshStreamEvent.End, DshStreamEvent.Closed -> {
                        if (!run.active) return
                        throw IllegalStateException("事件流结束")
                    }
                    DshStreamEvent.Timeout -> Unit
                }
            }
        } finally {
            runCatching { stream?.shutdown() }
            runCatching { stream?.close() }
            runCatching { client.shutdown() }
            runCatching { client.close() }
        }
    }

    private fun handleWaterfall(run: Run, client: DshClient, clientId: String?, frame: JSONObject) {
        if (!run.active) return
        val eventId = frame.optString("eventId")
        val id = clientId
        if (id.isNullOrEmpty() || eventId.isEmpty()) {
            DiagLog.w(TAG, "waterfall 事件缺少 clientId/eventId，无法回话（eventId=$eventId）")
            return
        }
        val result = runCatching { client.answerEvent(id, eventId, "next", null) }
        if (result.isSuccess) {
            DiagLog.i(TAG, "waterfall 已回 next（eventId=$eventId）")
        } else {
            val error = result.exceptionOrNull()
            DiagLog.w(TAG, "waterfall 回 next 失败：${error?.javaClass?.simpleName}: ${error?.message}")
        }
    }

    private fun handleEmit(run: Run, frame: JSONObject) {
        val eventName = frame.optString("event")
        val rawArgs = frame.optJSONArray("args")
        if (!run.active) return
        if (rawArgs != null && eventName.startsWith("api-session/")) {
            runCatching { onSessionEvent(eventName, rawArgs) }
                .onFailure { DiagLog.w(TAG, "onSessionEvent 回调抛异常：${it.message}") }
        }
        if (!run.active) return
        when (eventName) {
            STATUS_EVENT -> {
                val args = frame.optJSONArray("args") ?: return
                if (args.length() < 2) return
                val sessionId = args.optString(0)
                val running = args.optBoolean(1, false)
                DiagLog.i(TAG, "Host 报告回合状态：session=$sessionId running=$running")
                if (!run.active) return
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
                    "会话摘要：id=${summary.optString("sessionId")}" +
                        " origin=${summary.optString("origin")} parent=${summary.optString("parentSessionId")}" +
                        " blank=${summary.optBoolean("blank")}" +
                        " agentAvailable=${summary.optBoolean("agentAvailable")}" +
                        " projAsOf=${proj?.optLong("asOfSeq", -1) ?: -1}"
                )
                val id = summary.optString("sessionId")
                val name = pickSessionName(summary)
                if (id.isNotBlank() && name.isNotBlank() && run.active) {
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
