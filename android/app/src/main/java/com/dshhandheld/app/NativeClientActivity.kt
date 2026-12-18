package com.dshhandheld.app

import android.content.Context
import android.content.Intent
import com.dshhandheld.diag.DiagLog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

private const val NATIVE_TAG = "NativeClient"

private fun queryDisplayName(context: Context, uri: android.net.Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

/** Experimental native (Compose) mode: Rust dsh client + native session list/chat. */
class NativeClientActivity : ComponentActivity() {
    private var client: DshClient? = null

    /** 递增即代表 DshClient 被重建（401 自动换票或手动重试），UI 的 follow/events/list 流据此重启。 */
    var clientGeneration by mutableIntStateOf(0)
        private set

    override fun onStart() {
        super.onStart()
        // 原生页也是前台可见页面：计入 DshApp.visibleActivities，避免前台回合结束仍弹通知。
        (application as? DshApp)?.onActivityStarted()
    }

    override fun onStop() {
        (application as? DshApp)?.onActivityStopped()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MobileDshRoot(this)
        }
    }

    override fun onResume() {
        super.onResume()
        // 原生页在前台时也承担回前台检查：Rust nudge + 事件流对齐（与 MainActivity 同语义）。
        val app = application as? DshApp
        app?.sshTunnel?.nudgeNow()
        app?.syncEventsClient()
    }

    override fun onDestroy() {
        runCatching { client?.close() }
        client = null
        super.onDestroy()
    }

    @Synchronized
    private fun ensureClient(forceReconnect: Boolean = false): DshClient {
        if (forceReconnect) {
            runCatching { client?.close() }
            client = null
        }
        val existing = client
        if (existing != null) return existing
        val app = application as DshApp
        val tunnel = app.liveTunnel()
        val base = tunnel?.localBaseUrl ?: throw IllegalStateException("连接已断开，请回到连接屏重新连接")
        val prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        if (forceReconnect) {
            runCatching { app.refreshLaunchToken(tunnel) }
                .onFailure { DiagLog.w(NATIVE_TAG, "native: 刷新 launch token 失败：${it.message}") }
        }
        val token = SecurePrefs.getString(prefs, TokenFetcher.PREF_SERVER_TOKEN)?.trim().orEmpty()
        if (token.isEmpty()) throw IllegalStateException("还没有访问令牌，请先在连接屏连接一次")
        val created = DshClient.connect(base, token, "answer")
        client = created
        if (forceReconnect) {
            runOnUiThread { clientGeneration++ }
        }
        return created
    }

    /** dsh 的 /connect cookie 会过期（实测约 20 分钟），RPC 返回 401/403 时刷新 token 并重建客户端后重试一次。 */
    private fun isUnauthorized(t: Throwable): Boolean {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            val msg = cur.message.orEmpty()
            if (msg.contains("HTTP 401") || msg.contains("HTTP 403") ||
                msg.contains("unauthorized", ignoreCase = true) ||
                msg.contains("token exchange rejected") ||
                msg.contains("session cookie")
            ) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun <T> authed(block: (DshClient) -> T): T {
        try {
            return block(ensureClient())
        } catch (t: Throwable) {
            if (!isUnauthorized(t)) throw t
            DiagLog.w(NATIVE_TAG, "native: dsh API 会话失效（${t.message}），刷新 token 重建客户端后重试")
            return block(ensureClient(forceReconnect = true))
        }
    }

    /** 供原生 UI 的「重试」调用：强制刷新 token、重建 DshClient（并关闭旧 mux）。 */
    fun reconnectClient() {
        ensureClient(forceReconnect = true)
    }

    // ── 通用 Remote 入口（新移动 web 对齐 UI 的页面直接调用）────────────────

    /** 一元 Remote 调用；argsJson 必须是 JSON object；返回 `result.value` JSON。401/403 自动换票重试一次。 */
    fun rpcRaw(method: String, argsJson: String): String = authed { it.rpc(method, argsJson) }

    /** 同 [rpcRaw]，但返回完整 `result` object（可读取 `ok:false,error.details`，如归档活动检查）。 */
    fun rpcEnvelopeRaw(method: String, argsJson: String): String = authed { it.rpcEnvelope(method, argsJson) }

    /** 打开任意 Remote 流（terminal/attach、job/list、workspace/follow 等）。 */
    fun openRawStream(endpoint: String, argsJson: String = "{}"): DshStream = authed { it.openStream(endpoint, argsJson) }

    /** 读取 workspace/follow 的首个 baseline（items + archivedSessionIds + pinnedSessionIds）。 */
    fun loadWorkspaceSnapshot(timeoutMs: Int = 4_000): JSONObject {
        val stream = openRawStream("workspace/follow", "{}")
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val event = stream.next(500) ?: continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                        val type = frame.optString("type")
                        if (type == "baseline") return frame.optJSONObject("value") ?: JSONObject()
                        if (type == "replace") return frame.optJSONObject("value") ?: JSONObject()
                    }
                    is DshStreamEvent.Error -> throw IllegalStateException("workspace/follow 错误：${event.code}: ${event.message}")
                    DshStreamEvent.End -> throw IllegalStateException("workspace/follow 提前结束")
                }
            }
            throw IllegalStateException("workspace/follow 等待 baseline 超时")
        } finally {
            runCatching { stream.shutdown() }
        }
    }

    /**
     * 下载工作区/交付文件到本机 `destPath`：先 `workspaceFiles/stat` 取绝对路径与 version，
     * 再走 Rust `GET /api/file?path&v`（Cookie 在 Rust 内部；401/403 触发自动换票重试）。
     */
    fun downloadWorkspaceFile(sessionId: String, path: String, destPath: String, maxBytes: Long = 50L * 1024 * 1024): String =
        authed { c ->
            val args = JSONObject().put("workspaceFileScopeId", sessionId).put("path", path).toString()
            val stat = JSONObject(c.rpc("workspaceFiles/stat", args))
            val abs = stat.optString("absolutePath")
            val version = stat.optString("version")
            if (abs.isEmpty()) throw IllegalStateException("文件不存在或不可访问")
            val size = stat.optLong("bytes", -1L)
            if (size > maxBytes) throw IllegalStateException("文件过大（${size / 1024 / 1024}MB），暂不支持下载")
            c.downloadFile(abs, version, destPath, maxBytes)
        }

    /** 读取工作区文件文本的一页。 */
    fun readWorkspaceText(sessionId: String, path: String, offset: Int = 1, limit: Int = 4000): String =
        authed { c ->
            val args = JSONObject()
                .put("workspaceFileScopeId", sessionId)
                .put("path", path)
                .put("range", JSONObject().put("offset", offset).put("limit", limit))
                .toString()
            c.rpc("workspaceFiles/read", args)
        }

    /** 列出工作区目录。 */
    fun listWorkspaceFiles(sessionId: String, path: String): String =
        authed { c ->
            c.rpc("workspaceFiles/list", JSONObject().put("workspaceFileScopeId", sessionId).put("path", path).toString())
        }

    fun loadSessions(): List<NativeSessionItem> = authed { c ->
        val root = JSONObject(c.sessionList())
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSessionItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            parseSessionSummary(item)?.takeIf { it.origin != "subagent" }?.let { result += it }
        }
        result.sortedByDescending { it.updatedAt }
    }

    fun searchSessions(query: String): List<NativeSearchItem> = authed { c ->
        val root = JSONObject(c.sessionSearch(query))
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSearchItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val sessionId = jsonText(item, "sessionId")
            if (sessionId.isEmpty()) continue
            result += NativeSearchItem(sessionId, jsonText(item, "snippet"))
        }
        result
    }

    fun loadImage(sessionId: String, attachmentJson: String): Bitmap? = authed { c ->
        val response = JSONObject(c.sessionAttachment(sessionId, attachmentJson))
        val data = response.optString("data")
        if (data.isEmpty()) null
        else {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }

    fun openFollow(sessionId: String): DshStream = authed { it.sessionFollow(sessionId, false) }

    fun sendPrompt(sessionId: String, text: String): String =
        authed { it.sessionPrompt(sessionId, text, "queue") }

    fun sendPromptContent(sessionId: String, contentJson: String, mode: String = "queue"): String =
        authed { it.sessionPromptContent(sessionId, contentJson, mode) }

    fun uploadFile(sessionId: String, dataBase64: String, name: String): String = authed { c ->
        val response = JSONObject(c.fileUpload(sessionId, dataBase64, name))
        val receiptId = response.optString("receiptId")
        if (receiptId.isEmpty()) throw IllegalStateException("fileUploads/upload did not return receiptId")
        receiptId
    }

    fun createSession(workspaceId: String?): String = authed { c ->
        val root = JSONObject(c.sessionCreate(null, workspaceId, null))
        val sessionId = root.optString("sessionId")
        if (sessionId.isEmpty()) throw IllegalStateException("session/create did not return sessionId")
        sessionId
    }

    fun loadWorkspaces(): List<NativeWorkspace> = authed { c ->
        val stream = c.openStream("workspace/follow", "{}")
        try {
            var waited = 0
            while (waited < 20) {
                val event = stream.next(500)
                if (event == null) {
                    waited++
                    continue
                }
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        if (frame.optString("type") == "baseline") {
                            val items = frame.optJSONObject("value")?.optJSONArray("items") ?: JSONArray()
                            val result = ArrayList<NativeWorkspace>(items.length())
                            for (i in 0 until items.length()) {
                                val item = items.optJSONObject(i) ?: continue
                                val workspaceId = jsonText(item, "workspaceId")
                                if (workspaceId.isEmpty()) continue
                                val path = jsonText(item, "path")
                                result += NativeWorkspace(
                                    workspaceId = workspaceId,
                                    title = jsonText(item, "title").ifBlank { path },
                                    path = path,
                                )
                            }
                            return@authed result
                        }
                    }
                    DshStreamEvent.End -> throw IllegalStateException("workspace/follow ended before baseline")
                    is DshStreamEvent.Error -> throw IllegalStateException("${event.code}: ${event.message}")
                }
            }
            throw IllegalStateException("workspace/follow baseline timed out")
        } finally {
            runCatching { stream.shutdown() }
        }
    }

    fun cancelSession(sessionId: String): String = authed { it.sessionCancel(sessionId) }

    fun sessionRunning(sessionId: String): Boolean =
        authed { JSONObject(it.sessionState(sessionId)).optBoolean("running") }

    fun renameSession(sessionId: String, title: String): String = authed { c ->
        val root = JSONObject(c.sessionRename(sessionId, title))
        jsonText(root, "title").ifBlank { title }
    }

    fun forkSession(sessionId: String): String = authed { c ->
        val root = JSONObject(c.sessionFork(sessionId, null, null, null))
        val childId = root.optString("sessionId")
        if (childId.isEmpty()) throw IllegalStateException("session/fork did not return sessionId")
        childId
    }

    fun loadOlder(sessionId: String, beforeSeq: Long): String =
        authed { it.sessionEvents(sessionId, beforeSeq, null, 30) }

    fun openEvents(): DshStream = authed { it.eventsStream() }

    fun answerEvent(clientId: String, eventId: String, outcome: String, valueJson: String?): String =
        authed { it.answerEvent(clientId, eventId, outcome, valueJson) }
}

data class NativeSessionItem(
    val sessionId: String,
    val title: String,
    val cwd: String,
    val running: Boolean,
    val blank: Boolean,
    val updatedAt: Long,
    val workingDirectory: String = cwd,
    val modelProvider: String = "",
    val model: String = "",
    val reasoningEffort: String = "",
    val permission: String = "",
    val agentPreset: String = "",
    val origin: String = "",
    val parentSessionId: String = "",
)

internal fun jsonText(obj: JSONObject?, key: String): String {
    if (obj == null || obj.isNull(key)) return ""
    val value = obj.optString(key, "").trim()
    return if (value == "null") "" else value
}

private fun parseSessionSummary(item: JSONObject): NativeSessionItem? {
    val projections = item.optJSONObject("projections")?.optJSONObject("values")
    val title = jsonText(projections, "title")
    val sessionId = jsonText(item, "sessionId")
    if (sessionId.isEmpty()) return null
    val cwd = jsonText(item, "cwd")
    val selection = projections?.optJSONObject("modelSelection")?.optJSONObject("next")
        ?: projections?.optJSONObject("modelSelection")?.optJSONObject("lastUsed")
    val permissions = projections?.optJSONObject("permissions")
    return NativeSessionItem(
        sessionId = sessionId,
        title = title.ifEmpty { sessionId },
        cwd = cwd,
        running = item.optBoolean("running"),
        blank = item.optBoolean("blank"),
        updatedAt = item.optLong("updatedAt"),
        workingDirectory = jsonText(projections, "workingDirectory").ifEmpty { cwd },
        modelProvider = selection?.optString("provider", "").orEmpty(),
        model = selection?.optString("model", "").orEmpty(),
        reasoningEffort = selection?.optString("reasoningEffort", "").orEmpty(),
        permission = permissions?.optString("currentValue", "").orEmpty(),
        agentPreset = jsonText(projections, "agentPreset"),
        origin = jsonText(item, "origin").ifEmpty { jsonText(projections, "origin") },
        parentSessionId = jsonText(item, "parentSessionId").ifEmpty { jsonText(item, "parentId") },
    )
}

data class NativeWorkspace(val workspaceId: String, val title: String, val path: String, val sessionIds: List<String> = emptyList())

data class NativePickedImage(val mime: String, val base64: String, val name: String)

data class NativePickedFile(val name: String, val base64: String)

data class NativeSearchItem(val sessionId: String, val snippet: String)

private val IMAGE_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
private const val MAX_FILE_BYTES = 4 * 1024 * 1024

data class NativeImageRef(val attachmentJson: String, val name: String)

data class NativeDeliverable(val path: String, val description: String)

data class NativeMessage(
    val seq: Long,
    val role: String,
    val text: String,
    val images: List<NativeImageRef> = emptyList(),
    val reasoning: String = "",
    val deliverables: List<NativeDeliverable> = emptyList(),
)

data class NativeInteraction(val eventId: String, val kind: String, val request: JSONObject)

private sealed interface NativeListState {
    data object Loading : NativeListState
    data class Ready(val sessions: List<NativeSessionItem>) : NativeListState
    data class Failed(val message: String) : NativeListState
}

internal fun minRecordSeq(records: JSONArray?): Long? {
    if (records == null) return null
    var minimum: Long? = null
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        val event = record.optJSONObject("event") ?: continue
        val seq = event.optLong("seq", -1)
        if (seq <= 0) continue
        minimum = if (minimum == null) seq else minOf(minimum, seq)
    }
    return minimum
}

private fun applyListEvent(
    state: NativeListState,
    eventName: String,
    args: JSONArray?,
): NativeListState {
    if (state !is NativeListState.Ready) return state
    val sessions = state.sessions
    return when (eventName) {
        "api-session/added" -> {
            val summary = parseSessionSummary(args?.optJSONObject(0) ?: return state) ?: return state
            NativeListState.Ready(
                (listOf(summary) + sessions.filterNot { it.sessionId == summary.sessionId })
                    .sortedByDescending { it.updatedAt },
            )
        }
        "api-session/removed" -> {
            val id = args?.optString(0).orEmpty()
            if (id.isEmpty()) return state
            NativeListState.Ready(sessions.filterNot { it.sessionId == id })
        }
        "api-session/status" -> {
            if (args == null || args.length() < 2) return state
            val id = args.optString(0)
            val running = args.optBoolean(1)
            NativeListState.Ready(
                sessions.map {
                    if (it.sessionId == id) {
                        it.copy(running = running, blank = it.blank && !running)
                    } else it
                },
            )
        }
        "api-session/activity" -> {
            if (args == null || args.length() < 2) return state
            val id = args.optString(0)
            val updatedAt = args.optLong(1, 0L)
            NativeListState.Ready(
                sessions.map {
                    if (it.sessionId == id) it.copy(updatedAt = maxOf(it.updatedAt, updatedAt))
                    else it
                }.sortedByDescending { it.updatedAt },
            )
        }
        else -> state
    }
}

internal data class ParsedContent(
    val text: String,
    val images: List<NativeImageRef>,
    val reasoning: String = "",
)

internal fun parseContent(message: JSONObject?): ParsedContent {
    if (message == null) return ParsedContent("", emptyList())
    val content = message.optJSONArray("content") ?: return ParsedContent("", emptyList())
    val out = StringBuilder()
    val reasoningOut = StringBuilder()
    val images = ArrayList<NativeImageRef>()
    for (i in 0 until content.length()) {
        val block = content.optJSONObject(i) ?: continue
        when (jsonText(block, "type")) {
            "text" -> out.append(jsonText(block, "text"))
            "image" -> {
                val attachment = block.optJSONObject("attachment")
                if (attachment != null) {
                    images += NativeImageRef(attachment.toString(), jsonText(attachment, "name"))
                } else {
                    out.append("[图片]")
                }
            }
            "file" -> out.append("[文件]")
            "reasoning" -> {
                val reasoning = jsonText(block, "text")
                if (reasoning.isNotEmpty()) reasoningOut.append(reasoning).append("\n")
            }
            "tool-call" -> out.append("[调用 ").append(jsonText(block, "name")).append("]")
        }
    }
    return ParsedContent(out.toString().trim(), images, reasoningOut.toString().trim())
}

/** Parse one `{type:'event', event:...}` durable record into a displayable message. */
internal fun parseEventRecord(record: JSONObject): NativeMessage? {
    val event = record.optJSONObject("event") ?: record
    val seq = event.optLong("seq")
    val type = event.optString("type")
    val data = event.optJSONObject("data")
    return when (type) {
        "user/message" -> {
            val sourceKind = jsonText(data?.optJSONObject("source"), "kind")
            if (sourceKind != "user" && sourceKind != "user-question-reply") {
                null
            } else {
                val parsed = parseContent(data)
                if (parsed.text.isEmpty() && parsed.images.isEmpty()) null
                else NativeMessage(seq, "你", parsed.text, parsed.images)
            }
        }
        "assistant/message" -> {
            val parsed = parseContent(data?.optJSONObject("message"))
            if (parsed.text.isEmpty() && parsed.images.isEmpty() && parsed.reasoning.isEmpty()) null
            else NativeMessage(seq, "助手", parsed.text, parsed.images, reasoning = parsed.reasoning)
        }
        "tool/call" -> {
            val name = jsonText(data, "name")
            val args = jsonText(data, "arguments")
            if (name.isEmpty()) null else NativeMessage(seq, "工具", "调用 $name  $args".trim().take(400))
        }
        "tool/result" -> {
            val parsed = parseContent(data?.optJSONObject("message"))
            if (parsed.text.isEmpty() && parsed.images.isEmpty()) null
            else NativeMessage(seq, "工具", parsed.text, parsed.images)
        }
        "deliverables/presented" -> {
            val files = data?.optJSONArray("files") ?: return null
            val deliverables = ArrayList<NativeDeliverable>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val path = f.optString("path", "")
                if (path.isNotEmpty()) deliverables += NativeDeliverable(path, f.optString("description", ""))
            }
            if (deliverables.isEmpty()) null else NativeMessage(seq, "交付物", "", deliverables = deliverables)
        }
        else -> null
    }
}
internal fun titleFromRecord(record: JSONObject): String? {
    val event = record.optJSONObject("event") ?: return null
    if (event.optString("type") != "session/title") return null
    val title = jsonText(event.optJSONObject("data"), "title")
    return title.ifEmpty { null }
}

internal fun latestTitle(records: JSONArray?): String? {
    if (records == null) return null
    var title: String? = null
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        titleFromRecord(record)?.let { title = it }
    }
    return title
}
internal fun runningAfter(records: JSONArray?, initial: Boolean): Boolean {
    var running = initial
    if (records == null) return running
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        val event = record.optJSONObject("event") ?: continue
        when (event.optString("type")) {
            "turn/start" -> running = true
            "turn/end" -> running = false
        }
    }
    return running
}

internal fun parseRecords(records: JSONArray?): List<NativeMessage> {
    if (records == null) return emptyList()
    val result = ArrayList<NativeMessage>(records.length())
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        parseEventRecord(record)?.let { result += it }
    }
    return result
}
