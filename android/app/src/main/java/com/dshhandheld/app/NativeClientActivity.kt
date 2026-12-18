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
            DshTheme {
                NativeClientScreen(this)
            }
        }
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
            runCatching { TokenFetcher.fetch(tunnel, prefs) }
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

    fun loadSessions(): List<NativeSessionItem> = authed { c ->
        val root = JSONObject(c.sessionList())
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSessionItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            parseSessionSummary(item)?.let { result += it }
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
)

private fun jsonText(obj: JSONObject?, key: String): String {
    if (obj == null || obj.isNull(key)) return ""
    val value = obj.optString(key, "").trim()
    return if (value == "null") "" else value
}

private fun parseSessionSummary(item: JSONObject): NativeSessionItem? {
    val projections = item.optJSONObject("projections")?.optJSONObject("values")
    val title = jsonText(projections, "title")
    val sessionId = jsonText(item, "sessionId")
    if (sessionId.isEmpty()) return null
    return NativeSessionItem(
        sessionId = sessionId,
        title = title.ifEmpty { sessionId },
        cwd = jsonText(item, "cwd"),
        running = item.optBoolean("running"),
        blank = item.optBoolean("blank"),
        updatedAt = item.optLong("updatedAt"),
    )
}

data class NativeWorkspace(val workspaceId: String, val title: String, val path: String)

data class NativePickedImage(val mime: String, val base64: String, val name: String)

data class NativePickedFile(val name: String, val base64: String)

data class NativeSearchItem(val sessionId: String, val snippet: String)

private val IMAGE_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
private const val MAX_FILE_BYTES = 4 * 1024 * 1024

data class NativeImageRef(val attachmentJson: String, val name: String)

data class NativeMessage(
    val seq: Long,
    val role: String,
    val text: String,
    val images: List<NativeImageRef> = emptyList(),
)

data class NativeInteraction(val eventId: String, val kind: String, val request: JSONObject)

private sealed interface NativeListState {
    data object Loading : NativeListState
    data class Ready(val sessions: List<NativeSessionItem>) : NativeListState
    data class Failed(val message: String) : NativeListState
}

private fun minRecordSeq(records: JSONArray?): Long? {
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

private data class ParsedContent(val text: String, val images: List<NativeImageRef>)

private fun parseContent(message: JSONObject?): ParsedContent {
    if (message == null) return ParsedContent("", emptyList())
    val content = message.optJSONArray("content") ?: return ParsedContent("", emptyList())
    val out = StringBuilder()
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
                if (reasoning.isNotEmpty()) out.append(reasoning).append("\n")
            }
            "tool-call" -> out.append("[调用 ").append(jsonText(block, "name")).append("]")
        }
    }
    return ParsedContent(out.toString().trim(), images)
}

/** Parse one `{type:'event', event:...}` durable record into a displayable message. */
private fun parseEventRecord(record: JSONObject): NativeMessage? {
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
            if (parsed.text.isEmpty() && parsed.images.isEmpty()) null
            else NativeMessage(seq, "助手", parsed.text, parsed.images)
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
        else -> null
    }
}
private fun titleFromRecord(record: JSONObject): String? {
    val event = record.optJSONObject("event") ?: return null
    if (event.optString("type") != "session/title") return null
    val title = jsonText(event.optJSONObject("data"), "title")
    return title.ifEmpty { null }
}

private fun latestTitle(records: JSONArray?): String? {
    if (records == null) return null
    var title: String? = null
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        titleFromRecord(record)?.let { title = it }
    }
    return title
}
private fun runningAfter(records: JSONArray?, initial: Boolean): Boolean {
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

private fun parseRecords(records: JSONArray?): List<NativeMessage> {
    if (records == null) return emptyList()
    val result = ArrayList<NativeMessage>(records.length())
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        parseEventRecord(record)?.let { result += it }
    }
    return result
}


@Composable
private fun NativeClientScreen(activity: NativeClientActivity) {
    var refreshKey by remember { mutableIntStateOf(0) }
    var listState by remember { mutableStateOf<NativeListState>(NativeListState.Loading) }
    var selected by remember { mutableStateOf<NativeSessionItem?>(null) }
    var creating by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var workspaceChoices by remember { mutableStateOf<List<NativeWorkspace>?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<NativeSearchItem>?>(null) }
    var searching by remember { mutableStateOf(false) }
    // 会话列表的实时事件流断开后置 true；自动重连成功会重建客户端并重载列表。
    var listStreamDown by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(refreshKey, selected == null, activity.clientGeneration) {
        if (selected != null) return@LaunchedEffect
        listStreamDown = false
        listState = NativeListState.Loading
        listState = try {
            withContext(Dispatchers.IO) { NativeListState.Ready(activity.loadSessions()) }
        } catch (t: Throwable) {
            NativeListState.Failed(t.message ?: t.javaClass.simpleName)
        }
        if (listState !is NativeListState.Ready) return@LaunchedEffect
        var stream: DshStream? = null
        try {
            stream = withContext(Dispatchers.IO) { activity.openEvents() }
            var clientId: String? = null
            while (isActive) {
                val event = withContext(Dispatchers.IO) { stream.next(500) } ?: continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        when (frame.optString("type")) {
                            "ready" -> clientId = frame.optString("clientId").takeIf { it.isNotEmpty() }
                            "emit" -> listState = applyListEvent(
                                listState,
                                frame.optString("event"),
                                frame.optJSONArray("args"),
                            )
                            "waterfall" -> {
                                val cid = clientId
                                if (cid != null) {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            activity.answerEvent(cid, frame.optString("eventId"), "next", null)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is DshStreamEvent.Error -> {
                        listStreamDown = true
                        break
                    }
                    DshStreamEvent.End -> {
                        listStreamDown = true
                        break
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Keep the loaded list visible when the live-refresh carrier ends.
            listStreamDown = true
        } finally {
            runCatching { stream?.shutdown() }
        }
    }

    // 列表页空闲时的自愈：事件流断了就等 Rust 隧道恢复，再刷新 token/重建 client 并重载列表
    // （重载同时补齐断线期间漏掉的会话事件）。聊天页有自己的 follow/$events 恢复循环。
    LaunchedEffect(selected == null, listStreamDown, activity.clientGeneration) {
        if (selected != null || !listStreamDown) return@LaunchedEffect
        val app = activity.application as? DshApp
        var retries = 0
        var tunnelWaits = 0
        while (isActive && listStreamDown && retries < 5 && tunnelWaits < 25) {
            if (app?.liveTunnel() == null) {
                tunnelWaits++
                delay(3_000)
                continue
            }
            delay(minOf(1_500L shl minOf(retries, 3), 8_000L))
            retries++
            val ok = withContext(Dispatchers.IO) {
                runCatching { activity.reconnectClient() }.isSuccess
            }
            if (ok) {
                refreshKey++
                break
            }
        }
    }

    fun createNewSession(workspaceId: String?) {
        if (creating) return
        creating = true
        actionError = null
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { activity.createSession(workspaceId) }
                val item = NativeSessionItem(
                    sessionId = id, title = id, cwd = "", running = false,
                    blank = true, updatedAt = System.currentTimeMillis(),
                )
                val current = listState
                if (current is NativeListState.Ready) {
                    listState = NativeListState.Ready(listOf(item) + current.sessions)
                }
                workspaceChoices = null
                selected = item
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                actionError = "新建会话失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                creating = false
            }
        }
    }
    fun runSearch() {
        val query = searchQuery.trim()
        if (query.isEmpty() || searching) return
        searching = true
        actionError = null
        val local = (listState as? NativeListState.Ready)?.sessions
            ?.filter { it.title.contains(query, ignoreCase = true) || it.cwd.contains(query, ignoreCase = true) }
            ?.map { NativeSearchItem(it.sessionId, it.cwd.ifBlank { it.title }) }
            .orEmpty()
        scope.launch {
            try {
                val server = withContext(Dispatchers.IO) { activity.searchSessions(query) }
                searchResults = (local + server).distinctBy { it.sessionId }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (local.isNotEmpty()) {
                    searchResults = local
                } else {
                    val message = t.message ?: t.javaClass.simpleName
                    actionError = if (message.contains("session search is disabled") || message.contains("\"never\"")) {
                        "当前 dsh 部署未启用会话内容搜索"
                    } else {
                        "搜索失败：$message"
                    }
                }
            } finally {
                searching = false
            }
        }
    }
    val openWeb: () -> Unit = {
        val intent = Intent(activity, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(DshApp.EXTRA_OPEN_WEB, true)
        }
        activity.startActivity(intent)
        activity.finish()
    }
    val closeApp: () -> Unit = { activity.finish() }

    val isHomePage = selected == null && workspaceChoices == null && searchResults == null
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = if (isHomePage) DshColors.BgSidebar else DshColors.BgBase,
    ) {
        val session = selected
        val choices = workspaceChoices
        val results = searchResults
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        when {
            session != null -> SessionChatScreen(
                activity = activity,
                session = session,
                onBack = { selected = null; actionError = null },
                onWeb = openWeb,
                onClose = closeApp,
                onTitleChanged = { newTitle ->
                    selected = selected?.copy(title = newTitle)
                    val current = listState
                    if (current is NativeListState.Ready) {
                        listState = NativeListState.Ready(
                            current.sessions.map {
                                if (it.sessionId == session.sessionId) it.copy(title = newTitle) else it
                            },
                        )
                    }
                },
                onForked = { childId ->
                    val child = NativeSessionItem(
                        sessionId = childId,
                        title = childId,
                        cwd = session.cwd,
                        running = false,
                        blank = true,
                        updatedAt = System.currentTimeMillis(),
                    )
                    val current = listState
                    if (current is NativeListState.Ready) {
                        listState = NativeListState.Ready(listOf(child) + current.sessions)
                    }
                    selected = child
                },
            )
            choices != null -> WorkspacePickerScreen(
                workspaces = choices,
                busy = creating,
                onPick = { createNewSession(it) },
                onDefault = { createNewSession(null) },
                onCancel = { workspaceChoices = null },
            )
            results != null -> {
                val ready = listState as? NativeListState.Ready
                val titles = ready?.sessions?.associate { it.sessionId to it.title }.orEmpty()
                SearchResultsScreen(
                    results = results,
                    titles = titles,
                    query = searchQuery,
                    onBack = { searchResults = null },
                    onOpen = { result ->
                        val existing = ready?.sessions?.firstOrNull { it.sessionId == result.sessionId }
                        searchResults = null
                        actionError = null
                        selected = existing ?: NativeSessionItem(
                            sessionId = result.sessionId,
                            title = result.sessionId,
                            cwd = "",
                            running = false,
                            blank = false,
                            updatedAt = 0L,
                        )
                    },
                )
            }
            else -> SessionsHomeScreen(
                listState = listState,
                actionError = actionError,
                searchQuery = searchQuery,
                searching = searching,
                creating = creating,
                onSearchQueryChange = { searchQuery = it },
                onSearch = { runSearch() },
                onOpen = { selected = it; actionError = null },
                onNew = {
                    if (!creating) {
                        creating = true
                        actionError = null
                        scope.launch {
                            try {
                                workspaceChoices = withContext(Dispatchers.IO) { activity.loadWorkspaces() }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                actionError = "读取工作区失败：${t.message ?: t.javaClass.simpleName}"
                            } finally {
                                creating = false
                            }
                        }
                    }
                },
                onRefresh = { refreshKey++ },
                onWeb = openWeb,
                onClose = closeApp,
            )
        }
        }
    }
}

@Composable
private fun SessionsHomeScreen(
    listState: NativeListState,
    actionError: String?,
    searchQuery: String,
    searching: Boolean,
    creating: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onOpen: (NativeSessionItem) -> Unit,
    onNew: () -> Unit,
    onRefresh: () -> Unit,
    onWeb: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(DshColors.BgSidebar)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshWhaleMark(width = 26.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                "DeepSeek",
                color = DshColors.TextPrimary,
                fontFamily = DshBrandFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                letterSpacing = 0.3.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Harness",
                color = DshColors.TextCaption,
                fontSize = 11.sp,
                letterSpacing = 0.2.sp,
                modifier = Modifier.padding(top = 1.dp),
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            DshIconButton(R.drawable.lucide_ic_refresh_cw, "刷新会话列表", onRefresh, iconSize = 17.dp)
            DshHeaderPill("网页", onWeb, iconRes = R.drawable.lucide_ic_globe, modifier = Modifier.padding(horizontal = 2.dp))
            DshIconButton(R.drawable.lucide_ic_x, "关闭原生界面", onClose, iconSize = 18.dp)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .height(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(DshColors.Elevated)
                .border(1.dp, DshColors.BorderL3, RoundedCornerShape(12.dp))
                .clickable(enabled = !creating, onClick = onNew)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = DshColors.TextPrimary.copy(alpha = if (creating) 0.45f else 1f)
            Icon(painterResource(R.drawable.lucide_ic_plus), contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (creating) "读取工作区…" else "新建会话", color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(DshColors.Surface)
                .border(1.dp, DshColors.BorderL1, RoundedCornerShape(12.dp))
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_search), contentDescription = null, tint = DshColors.TextCaption, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            DshTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.weight(1f),
                placeholder = "搜索会话内容…",
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = DshColors.TextPrimary),
                placeholderColor = DshColors.TextCaption,
            )
            if (searching) {
                Text("搜索中…", color = DshColors.TextCaption, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
            } else if (searchQuery.isNotBlank()) {
                DshTextAction("搜索", onSearch, color = DshColors.Accent, fontSize = 12)
            }
        }
        if (actionError != null) {
            DshErrorBanner(actionError, Modifier.padding(horizontal = 16.dp).padding(top = 10.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("会话", color = DshColors.TextCaption, fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp)
            val count = (listState as? NativeListState.Ready)?.sessions?.size
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(count.toString(), color = DshColors.TextCaption.copy(alpha = 0.65f), fontSize = 11.sp)
            }
        }
        when (listState) {
            NativeListState.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = DshColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在加载会话…", color = DshColors.TextCaption, fontSize = 12.sp)
                }
            }
            is NativeListState.Failed -> Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                DshErrorBanner("加载失败：${listState.message}", onRetry = onRefresh)
            }
            is NativeListState.Ready -> {
                if (listState.sessions.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            DshWhaleMark(width = 42.dp, tint = DshColors.TextDim)
                            Spacer(Modifier.height(12.dp))
                            Text("还没有会话", color = DshColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text("点上方「新建会话」开始", color = DshColors.TextCaption, fontSize = 12.sp)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(listState.sessions, key = { it.sessionId }) { item ->
                            SessionRow(item) { onOpen(item) }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
            Text(
                "Rust 核心 · session/list",
                color = DshColors.TextCaption.copy(alpha = 0.55f),
                fontSize = 10.sp,
                letterSpacing = 0.2.sp,
            )
        }
    }
}

@Composable
private fun SessionRow(item: NativeSessionItem, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (item.running) DshColors.Green else DshColors.TextDim))
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                color = DshColors.TextPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val meta = buildString {
                append(if (item.running) "运行中" else "空闲")
                if (item.blank) append(" · 空白")
                if (item.cwd.isNotBlank()) append(" · ").append(item.cwd)
            }
            Text(meta, color = DshColors.TextTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.lucide_ic_chevron_right), contentDescription = null, tint = DshColors.TextCaption, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun SearchResultsScreen(
    results: List<NativeSearchItem>,
    titles: Map<String, String>,
    query: String,
    onBack: () -> Unit,
    onOpen: (NativeSearchItem) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(DshColors.BgBase)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshIconButton(R.drawable.lucide_ic_chevron_left, "返回列表", onBack, size = 40.dp, iconSize = 22.dp)
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text("搜索结果", color = DshColors.TextPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                val sub = if (query.isBlank()) "${results.size} 条结果" else "“${query.trim()}” · ${results.size} 条"
                Text(sub, color = DshColors.TextCaption, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (results.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    DshWhaleMark(width = 40.dp, tint = DshColors.TextDim)
                    Spacer(Modifier.height(10.dp))
                    Text("没有匹配的会话", color = DshColors.TextCaption, fontSize = 12.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(results, key = { it.sessionId }) { item ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(item) }.padding(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Text(
                            titles[item.sessionId] ?: item.sessionId,
                            color = DshColors.TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.snippet.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                item.snippet,
                                color = DshColors.TextTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspacePickerScreen(
    workspaces: List<NativeWorkspace>,
    busy: Boolean,
    onPick: (String) -> Unit,
    onDefault: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(DshColors.BgBase)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshIconButton(R.drawable.lucide_ic_chevron_left, "返回", onCancel, size = 40.dp, iconSize = 22.dp)
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text("选择工作区", color = DshColors.TextPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                Text("新会话将归属到选中的工作区；也可以使用服务端默认目录", color = DshColors.TextCaption, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 2)
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(workspaces, key = { it.workspaceId }) { workspace ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DshColors.Surface)
                        .border(1.dp, DshColors.BorderL1, RoundedCornerShape(14.dp))
                        .clickable(enabled = !busy) { onPick(workspace.workspaceId) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(DshColors.Selector), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.lucide_ic_folder), contentDescription = null, tint = DshColors.TextTertiary, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(workspace.title, color = DshColors.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (workspace.path.isNotBlank() && workspace.path != workspace.title) {
                            Spacer(Modifier.height(2.dp))
                            Text(workspace.path, color = DshColors.TextTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(painterResource(R.drawable.lucide_ic_chevron_right), contentDescription = null, tint = DshColors.TextCaption, modifier = Modifier.size(16.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshPrimaryButton(if (busy) "创建中…" else "使用默认目录", onDefault, modifier = Modifier.weight(1f), enabled = !busy)
            Spacer(Modifier.width(8.dp))
            DshSecondaryButton("取消", onCancel, enabled = !busy)
        }
    }
}

@Composable
private fun SessionChatScreen(
    activity: NativeClientActivity,
    session: NativeSessionItem,
    onBack: () -> Unit,
    onWeb: () -> Unit,
    onClose: () -> Unit,
    onTitleChanged: (String) -> Unit,
    onForked: (String) -> Unit,
) {
    var messages by remember(session.sessionId) { mutableStateOf<List<NativeMessage>>(emptyList()) }
    var error by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var status by remember(session.sessionId) { mutableStateOf("正在连接会话流…") }
    var input by remember(session.sessionId) { mutableStateOf("") }
    var sending by remember(session.sessionId) { mutableStateOf(false) }
    var eventsClientId by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var pending by remember(session.sessionId) { mutableStateOf<List<NativeInteraction>>(emptyList()) }
    var running by remember(session.sessionId) { mutableStateOf(session.running) }
    var hasMore by remember(session.sessionId) { mutableStateOf(false) }
    var oldestSeq by remember(session.sessionId) { mutableStateOf<Long?>(null) }
    var loadingOlder by remember(session.sessionId) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var pendingImage by remember(session.sessionId) { mutableStateOf<NativePickedImage?>(null) }
    var pendingFile by remember(session.sessionId) { mutableStateOf<NativePickedFile?>(null) }
    var steerMode by remember(session.sessionId) { mutableStateOf(false) }
    var streamRetry by remember(session.sessionId) { mutableIntStateOf(0) }
    // 任一会话流（follow / $events）断开时置 true；由下方自动重试 effect 统一恢复。
    var streamDown by remember(session.sessionId) { mutableStateOf(false) }
    var menuOpen by remember(session.sessionId) { mutableStateOf(false) }
    var renameOpen by remember(session.sessionId) { mutableStateOf(false) }
    var attachMenuOpen by remember(session.sessionId) { mutableStateOf(false) }
    var renameInput by remember(session.sessionId) { mutableStateOf(session.title) }
    var renaming by remember(session.sessionId) { mutableStateOf(false) }
    var forking by remember(session.sessionId) { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val picked = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val mime = resolver.getType(uri)?.lowercase() ?: "image/jpeg"
                        if (mime !in IMAGE_MIME_TYPES) {
                            throw IllegalArgumentException("不支持的图片类型：$mime")
                        }
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("无法读取所选图片")
                        if (bytes.size > MAX_IMAGE_BYTES) {
                            throw IllegalArgumentException("图片超过 4MB 上限")
                        }
                        val rawName = queryDisplayName(context, uri)?.take(100)
                        val ext = mime.substringAfter('/', "jpeg").let { if (it == "jpeg") "jpg" else it.take(5) }
                        // PhotoPicker 只给数字媒体 id（如 1000000019.png），不是原文件名；改成可读的 image.<ext>。
                        val looksLikeMediaId = rawName != null && rawName.contains('.') &&
                            rawName.substringBeforeLast('.').isNotEmpty() && rawName.substringBeforeLast('.').all { it.isDigit() }
                        val name = if (rawName.isNullOrBlank() || looksLikeMediaId) "image.$ext" else rawName
                        NativePickedImage(
                            mime = mime,
                            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                            name = name,
                        )
                    }
                    pendingImage = picked
                    error = null
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    error = "选择图片失败：${t.message ?: t.javaClass.simpleName}"
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val picked = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("无法读取所选文件")
                        if (bytes.size > MAX_FILE_BYTES) {
                            throw IllegalArgumentException("文件超过 4MB 上限")
                        }
                        val name = queryDisplayName(context, uri)?.take(120) ?: uri.lastPathSegment?.substringAfterLast('/')?.take(120) ?: "file"
                        NativePickedFile(
                            name = name,
                            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                        )
                    }
                    pendingFile = picked
                    error = null
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    error = "选择文件失败：${t.message ?: t.javaClass.simpleName}"
                }
            }
        }
    }
    LaunchedEffect(session.sessionId, streamRetry, activity.clientGeneration) {
        error = null
        streamDown = false
        status = "正在连接会话流…"
        var stream: DshStream? = null
        try {
            val initialState = withContext(Dispatchers.IO) {
                runCatching { activity.sessionRunning(session.sessionId) }.getOrNull()
            }
            if (initialState != null) running = initialState
            stream = withContext(Dispatchers.IO) { activity.openFollow(session.sessionId) }
            status = "已连接会话流"
            error = null
            var lastSeq = 0L
            while (isActive) {
                val event = withContext(Dispatchers.IO) { stream.next(500) } ?: continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        when (frame.optString("type")) {
                            "snapshot" -> {
                                val records = frame.optJSONArray("records")
                                val parsed = parseRecords(records)
                                lastSeq = maxOf(frame.optLong("cursor"), parsed.maxOfOrNull { it.seq } ?: 0L)
                                messages = parsed
                                running = runningAfter(records, session.running)
                                latestTitle(records)?.let { onTitleChanged(it) }
                                hasMore = frame.optBoolean("hasMore")
                                oldestSeq = minRecordSeq(records)
                            }
                            "event" -> {
                                val raw = frame.optJSONObject("event") ?: frame
                                when (raw.optString("type")) {
                                    "turn/start" -> running = true
                                    "turn/end" -> running = false
                                }
                                titleFromRecord(frame)?.let { onTitleChanged(it) }
                                val seq = raw.optLong("seq")
                                if (seq > lastSeq) {
                                    lastSeq = seq
                                    parseEventRecord(frame)?.let { messages = messages + it }
                                }
                            }
                        }
                    }
                    is DshStreamEvent.Error -> {
                        error = "会话流错误：${event.code}: ${event.message}"
                        status = "会话流断开，正在自动重试…"
                        streamDown = true
                        break
                    }
                    DshStreamEvent.End -> {
                        status = "会话流已结束"
                        streamDown = true
                        break
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
            status = "会话流断开，正在自动重试…"
            streamDown = true
        } finally {
            runCatching { stream?.shutdown() }
        }
    }

    LaunchedEffect(session.sessionId + ":events", streamRetry, activity.clientGeneration) {
        streamDown = false
        var stream: DshStream? = null
        try {
            stream = withContext(Dispatchers.IO) { activity.openEvents() }
            while (isActive) {
                val event = withContext(Dispatchers.IO) { stream.next(500) } ?: continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        when (frame.optString("type")) {
                            "ready" -> eventsClientId = frame.optString("clientId").takeIf { it.isNotEmpty() }
                            "waterfall" -> {
                                val cid = eventsClientId
                                val eventId = frame.optString("eventId")
                                val eventName = frame.optString("event")
                                val agentId = frame.optString("agentId")
                                if (cid == null) continue
                                if (agentId == session.sessionId &&
                                    (eventName == "approval/request" || eventName == "user-questions/request")
                                ) {
                                    val request = frame.optJSONObject("request") ?: JSONObject()
                                    pending = pending.filterNot { it.eventId == eventId } +
                                        NativeInteraction(eventId, eventName, request)
                                } else {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            activity.answerEvent(cid, eventId, "next", null)
                                        }
                                    }
                                }
                            }
                            "cancel" -> {
                                val eventId = frame.optString("eventId")
                                pending = pending.filterNot { it.eventId == eventId }
                            }
                        }
                    }
                    is DshStreamEvent.Error -> {
                        eventsClientId = null
                        streamDown = true
                        break
                    }
                    DshStreamEvent.End -> {
                        eventsClientId = null
                        streamDown = true
                        break
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            eventsClientId = null
            streamDown = true
        } finally {
            runCatching { stream?.shutdown() }
        }
    }

    // 断线自愈：follow / $events 任一流断开后，等隧道可用再重建客户端并重开流（退避上限约 70s）；
    // 手动「重试」仍保留为立即兜底。审批/提问的 pending 由 Host 在新 $events 流上重投。
    LaunchedEffect(session.sessionId, streamDown, activity.clientGeneration) {
        if (!streamDown) return@LaunchedEffect
        val app = activity.application as? DshApp
        var retries = 0
        var tunnelWaits = 0
        while (isActive && streamDown && retries < 6 && tunnelWaits < 25) {
            if (app?.liveTunnel() == null) {
                // 隧道本身断了：Rust supervisor 会按 30s 探针 + 5/15/45s 退避自动恢复；
                // 这里只轮询可用性，避免在隧道不可用时反复刷 token。
                tunnelWaits++
                delay(3_000)
                continue
            }
            delay(minOf(1_500L shl minOf(retries, 3), 8_000L))
            retries++
            val ok = withContext(Dispatchers.IO) {
                runCatching { activity.reconnectClient() }.isSuccess
            }
            if (ok) {
                error = null
                streamRetry++
                break
            }
        }
    }

    val submitAnswer: (NativeInteraction, String) -> Unit = { interaction, valueJson ->
        val cid = eventsClientId
        if (cid == null) {
            error = "事件通道尚未就绪，请稍后重试"
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        activity.answerEvent(cid, interaction.eventId, "result", valueJson)
                    }
                    pending = pending.filterNot { it.eventId == interaction.eventId }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    error = "回答失败：${t.message ?: t.javaClass.simpleName}"
                }
            }
        }
    }

    fun saveRename() {
        val title = renameInput.trim()
        if (title.isEmpty() || renaming) return
        renaming = true
        scope.launch {
            try {
                val accepted = withContext(Dispatchers.IO) { activity.renameSession(session.sessionId, title) }
                renameOpen = false
                renameInput = accepted
                onTitleChanged(accepted)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "重命名失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                renaming = false
            }
        }
    }

    fun forkSession() {
        if (forking) return
        forking = true
        scope.launch {
            try {
                val childId = withContext(Dispatchers.IO) { activity.forkSession(session.sessionId) }
                onForked(childId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "复制会话失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                forking = false
            }
        }
    }

    var lastAutoScrollSeq by remember(session.sessionId) { mutableStateOf(0L) }
    LaunchedEffect(messages.lastOrNull()?.seq) {
        val tail = messages.lastOrNull() ?: return@LaunchedEffect
        if (tail.seq <= lastAutoScrollSeq) return@LaunchedEffect
        lastAutoScrollSeq = tail.seq
        val tailIndex = messages.size + (if (hasMore) 1 else 0) + (if (messages.isEmpty()) 1 else 0)
        listState.animateScrollToItem(tailIndex)
    }
    LaunchedEffect(pendingImage != null || pendingFile != null) {
        if (messages.isNotEmpty()) {
            val tailIndex = messages.size + (if (hasMore) 1 else 0)
            listState.animateScrollToItem(tailIndex)
        }
    }

    val canSend = (input.isNotBlank() || pendingImage != null || pendingFile != null) && !sending
    Box(Modifier.fillMaxSize().background(DshColors.BgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DshIconButton(R.drawable.lucide_ic_chevron_left, "返回列表", onBack, size = 40.dp, iconSize = 22.dp)
                Column(Modifier.weight(1f).padding(start = 2.dp)) {
                    Text(
                        session.title,
                        color = DshColors.TextPrimary,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (running || status.startsWith("已连接")) DshColors.Green else DshColors.TextCaption))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (running) "正在生成…" else status,
                            color = DshColors.TextCaption,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                DshHeaderPill("网页", onWeb, iconRes = R.drawable.lucide_ic_globe)
                Spacer(Modifier.width(4.dp))
                DshIconButton(R.drawable.lucide_ic_ellipsis, "更多操作", onClick = { menuOpen = true }, iconSize = 20.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(DshColors.BorderL1))
            if (error != null) {
                DshErrorBanner(
                    error ?: "",
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                    onRetry = {
                        scope.launch {
                            error = null
                            try {
                                withContext(Dispatchers.IO) { activity.reconnectClient() }
                                streamRetry++
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                error = "重连失败：${t.message ?: t.javaClass.simpleName}"
                            }
                        }
                    },
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasMore) {
                    item(key = "load-older") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            DshTextAction(
                                if (loadingOlder) "加载中…" else "加载更早",
                                onClick = {
                                    val before = oldestSeq ?: return@DshTextAction
                                    if (loadingOlder) return@DshTextAction
                                    loadingOlder = true
                                    scope.launch {
                                        try {
                                            val page = withContext(Dispatchers.IO) {
                                                JSONObject(activity.loadOlder(session.sessionId, before))
                                            }
                                            val records = page.optJSONArray("records")
                                            val older = parseRecords(records)
                                            messages = (older + messages).distinctBy { it.seq }.sortedBy { it.seq }
                                            val newOldest = minRecordSeq(records)
                                            if (newOldest == null || newOldest >= before) {
                                                hasMore = false
                                            } else {
                                                oldestSeq = newOldest
                                                hasMore = page.optBoolean("hasMore")
                                            }
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (t: Throwable) {
                                            error = "加载更早失败：${t.message ?: t.javaClass.simpleName}"
                                        } finally {
                                            loadingOlder = false
                                        }
                                    }
                                },
                                color = DshColors.Accent,
                                enabled = !loadingOlder && oldestSeq != null,
                                fontSize = 12,
                            )
                        }
                    }
                }
                if (messages.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            DshWhaleMark(width = 42.dp, tint = DshColors.TextDim)
                            Spacer(Modifier.height(12.dp))
                            Text(status, color = DshColors.TextCaption, fontSize = 12.sp)
                        }
                    }
                }
                items(messages, key = { it.seq }) { message ->
                    ChatMessageRow(activity, session.sessionId, message)
                }
                item(key = "tail") { Spacer(Modifier.height(1.dp)) }
            }
            if (running) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(DshColors.Green))
                    Spacer(Modifier.width(7.dp))
                    Text("正在生成…", color = DshColors.TextTertiary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    DshHeaderPill(
                        "停止",
                        onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { activity.cancelSession(session.sessionId) }
                                    running = false
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    error = "停止失败：${t.message ?: t.javaClass.simpleName}"
                                }
                            }
                        },
                        iconRes = R.drawable.lucide_ic_square,
                        borderColor = DshColors.BorderL2,
                    )
                }
            }
            if (pending.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pending.forEach { interaction ->
                        when (interaction.kind) {
                            "approval/request" -> ApprovalCard(interaction) { valueJson -> submitAnswer(interaction, valueJson) }
                            "user-questions/request" -> QuestionCard(interaction) { valueJson -> submitAnswer(interaction, valueJson) }
                        }
                    }
                }
            }
            val attachedImage = pendingImage
            val attachedFile = pendingFile
            if (attachedImage != null || attachedFile != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (attachedImage != null) {
                        AttachmentChip(
                            iconRes = R.drawable.lucide_ic_image,
                            label = attachedImage.name.ifBlank { "图片" },
                            enabled = !sending,
                            onRemove = { pendingImage = null },
                        )
                    }
                    if (attachedFile != null) {
                        AttachmentChip(
                            iconRes = R.drawable.lucide_ic_file_text,
                            label = attachedFile.name,
                            enabled = !sending,
                            onRemove = { pendingFile = null },
                        )
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(top = 6.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(DshColors.Surface)
                    .border(1.dp, DshColors.BorderL2, RoundedCornerShape(28.dp))
                    .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
            ) {
                DshTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                    placeholder = "给这个会话发消息…",
                    maxLines = 6,
                    textStyle = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, color = DshColors.TextPrimary),
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    DshIconButton(
                        iconRes = R.drawable.lucide_ic_plus,
                        contentDescription = "添加附件",
                        onClick = { attachMenuOpen = true },
                        enabled = !sending,
                        tint = DshColors.TextPrimary,
                        background = DshColors.Selector,
                        size = 32.dp,
                        iconSize = 17.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    DshHeaderPill(
                        text = if (steerMode) "发送方式：插话" else "发送方式：排队",
                        onClick = { steerMode = !steerMode },
                        enabled = !sending,
                        color = DshColors.TextSecondary,
                        borderColor = DshColors.BorderL1,
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(if (canSend) DshColors.Accent else DshColors.Elevated)
                            .clickable(enabled = canSend) {
                                val text = input.trim()
                                val image = pendingImage
                                val file = pendingFile
                                if (!canSend) return@clickable
                                sending = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            val content = JSONArray()
                                            if (text.isNotEmpty()) {
                                                content.put(JSONObject().put("type", "text").put("text", text))
                                            }
                                            if (image != null) {
                                                content.put(
                                                    JSONObject()
                                                        .put("type", "image")
                                                        .put("mediaType", image.mime)
                                                        .put("data", image.base64)
                                                        .put("name", image.name),
                                                )
                                            }
                                            if (file != null) {
                                                val receipt = activity.uploadFile(session.sessionId, file.base64, file.name)
                                                content.put(
                                                    JSONObject()
                                                        .put("type", "file")
                                                        .put("receiptId", receipt),
                                                )
                                            }
                                            activity.sendPromptContent(
                                                session.sessionId,
                                                content.toString(),
                                                if (steerMode) "steer" else "queue",
                                            )
                                        }
                                        input = ""
                                        pendingImage = null
                                        pendingFile = null
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (t: Throwable) {
                                        error = "发送失败：${t.message ?: t.javaClass.simpleName}"
                                    } finally {
                                        sending = false
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.lucide_ic_arrow_up),
                            contentDescription = "发送",
                            tint = if (canSend) Color.White else DshColors.TextCaption,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        if (menuOpen) {
            DshSheet(onDismiss = { menuOpen = false }) {
                DshSheetTitle("会话")
                DshSheetAction(R.drawable.lucide_ic_pencil, "重命名会话", onClick = {
                    menuOpen = false
                    renameInput = session.title
                    renameOpen = true
                })
                DshSheetAction(
                    R.drawable.lucide_ic_copy,
                    if (forking) "复制中…" else "复制会话",
                    onClick = { menuOpen = false; forkSession() },
                    enabled = !forking,
                )
                DshSheetAction(R.drawable.lucide_ic_globe, "在网页中打开", onClick = { menuOpen = false; onWeb() })
                DshSheetAction(R.drawable.lucide_ic_x, "关闭原生界面", onClick = { menuOpen = false; onClose() }, tint = DshColors.TextSecondary)
            }
        }
        if (renameOpen) {
            DshSheet(onDismiss = { if (!renaming) renameOpen = false }) {
                DshSheetTitle("重命名会话")
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DshColors.BgBase)
                        .border(1.dp, DshColors.BorderL2, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    DshTextField(
                        value = renameInput,
                        onValueChange = { renameInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = "输入新的会话标题",
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = DshColors.TextPrimary),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    DshSecondaryButton("取消", onClick = { renameOpen = false }, enabled = !renaming, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    DshPrimaryButton(
                        if (renaming) "保存中…" else "保存",
                        onClick = { saveRename() },
                        enabled = !renaming && renameInput.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (attachMenuOpen) {
            DshSheet(onDismiss = { attachMenuOpen = false }) {
                DshSheetTitle("添加附件")
                DshSheetAction(R.drawable.lucide_ic_image, "添加图片", onClick = {
                    attachMenuOpen = false
                    imagePicker.launch("image/" + "*")
                })
                DshSheetAction(R.drawable.lucide_ic_file_plus, "添加文件", onClick = {
                    attachMenuOpen = false
                    filePicker.launch("*" + "/" + "*")
                })
            }
        }
    }
}

@Composable
private fun AttachmentChip(iconRes: Int, label: String, enabled: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier.height(30.dp).clip(RoundedCornerShape(9.dp)).background(DshColors.Selector).padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = DshColors.TextSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = DshColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))
        DshIconButton(R.drawable.lucide_ic_x, "移除附件", onRemove, enabled = enabled, size = 24.dp, iconSize = 13.dp, tint = DshColors.TextTertiary)
    }
}

@Composable
private fun ChatMessageRow(activity: NativeClientActivity, sessionId: String, message: NativeMessage) {
    when (message.role) {
        "你" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.widthIn(max = 310.dp), horizontalAlignment = Alignment.End) {
                if (message.text.isNotBlank()) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(DshColors.Surface)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(message.text, color = DshColors.TextPrimary, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                }
                message.images.forEach { imageRef ->
                    NativeAttachmentImage(activity, sessionId, imageRef, Modifier.padding(top = 6.dp))
                }
            }
        }
        "助手" -> Column(Modifier.fillMaxWidth()) {
            if (message.text.isNotBlank()) DshMarkdown(message.text)
            message.images.forEach { imageRef ->
                NativeAttachmentImage(activity, sessionId, imageRef, Modifier.padding(top = 8.dp))
            }
        }
        else -> Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.padding(top = 1.dp).size(18.dp).clip(RoundedCornerShape(6.dp)).background(DshColors.Selector),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_wrench), contentDescription = null, tint = DshColors.TextTertiary, modifier = Modifier.size(11.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                message.text.ifBlank { "工具调用" },
                color = DshColors.TextTertiary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f),
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ApprovalCard(interaction: NativeInteraction, onAnswer: (String) -> Unit) {
    val request = interaction.request
    val tool = request.optString("toolName").ifBlank { "工具" }
    val reason = request.optString("reason").ifBlank {
        val display = request.optJSONObject("displayReason")
        display?.optString("zh")?.takeIf { it.isNotBlank() }
            ?: display?.optString("en").orEmpty()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DshColors.Surface)
            .border(1.dp, DshColors.BorderL2, RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_shield_alert), contentDescription = null, tint = DshColors.Accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("需要你的批准", color = DshColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
        }
        Spacer(Modifier.height(8.dp))
        Text(tool, color = DshColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (reason.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(reason, color = DshColors.TextTertiary, fontSize = 12.sp, lineHeight = 19.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DshPrimaryButton("允许一次", onClick = { onAnswer(JSONObject.quote("allowed-once")) }, modifier = Modifier.weight(1f).testTag("approval-allow"), iconRes = R.drawable.lucide_ic_check)
            Spacer(Modifier.width(8.dp))
            DshSecondaryButton("拒绝", onClick = { onAnswer(JSONObject.quote("rejected")) }, modifier = Modifier.weight(1f).testTag("approval-reject"))
        }
    }
}

@Composable
internal fun QuestionCard(interaction: NativeInteraction, onSubmit: (String) -> Unit) {
    val questions = interaction.request.optJSONArray("questions") ?: JSONArray()
    var selected by remember(interaction.eventId) { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var custom by remember(interaction.eventId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var answered = questions.length() > 0
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DshColors.Surface)
            .border(1.dp, DshColors.BorderL2, RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_message_circle), contentDescription = null, tint = DshColors.Accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("需要你的回答", color = DshColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
        }
        for (i in 0 until questions.length()) {
            val question = questions.optJSONObject(i) ?: continue
            val qid = question.optString("id")
            if (qid.isEmpty()) continue
            val header = question.optString("header")
            val title = question.optString("question")
            val detail = question.optString("detail")
            Spacer(Modifier.height(10.dp))
            if (header.isNotBlank()) {
                Text(header, color = DshColors.TextCaption, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
                Spacer(Modifier.height(3.dp))
            }
            Text(title, color = DshColors.TextPrimary, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(detail, color = DshColors.TextTertiary, fontSize = 12.sp, lineHeight = 19.sp)
            }
            val options = question.optJSONArray("options")
            if (options != null && options.length() > 0) {
                val multiSelect = question.optBoolean("multiSelect")
                for (j in 0 until options.length()) {
                    val option = options.optJSONObject(j) ?: continue
                    val label = option.optString("label")
                    if (label.isEmpty()) continue
                    val description = option.optString("description")
                    val selectedLabels = selected[qid].orEmpty()
                    val isSelected = label in selectedLabels
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .testTag("question-option-$qid-$j")
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) Color(0x267AAAFF) else DshColors.BgBase)
                            .border(1.dp, if (isSelected) Color(0x667AAAFF) else DshColors.BorderL1, RoundedCornerShape(12.dp))
                            .clickable {
                                val next = if (multiSelect) {
                                    if (isSelected) selectedLabels - label else selectedLabels + label
                                } else {
                                    listOf(label)
                                }
                                selected = selected + (qid to next)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (isSelected) {
                            Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = null, tint = DshColors.Accent, modifier = Modifier.padding(top = 2.dp).size(14.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(label, color = DshColors.TextPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                            if (description.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(description, color = DshColors.TextTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
                if (selected[qid].orEmpty().isEmpty()) answered = false
            } else {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DshColors.BgBase)
                        .border(1.dp, DshColors.BorderL1, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    DshTextField(
                        value = custom[qid] ?: "",
                        onValueChange = { custom = custom + (qid to it) },
                        modifier = Modifier.fillMaxWidth().testTag("question-custom-$qid"),
                        placeholder = "输入回答…",
                        maxLines = 4,
                        textStyle = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, color = DshColors.TextPrimary),
                    )
                }
                if (custom[qid].isNullOrBlank()) answered = false
            }
        }
        Spacer(Modifier.height(12.dp))
        DshPrimaryButton(
            text = "提交回答",
            onClick = {
                val answers = JSONArray()
                for (i in 0 until questions.length()) {
                    val question = questions.optJSONObject(i) ?: continue
                    val qid = question.optString("id")
                    if (qid.isEmpty()) continue
                    val entry = JSONObject().put("id", qid)
                    val selectedArray = JSONArray()
                    selected[qid].orEmpty().forEach { selectedArray.put(it) }
                    entry.put("selected", selectedArray)
                    custom[qid]?.takeIf { it.isNotBlank() }?.let { entry.put("custom", it) }
                    answers.put(entry)
                }
                onSubmit(JSONObject().put("answers", answers).toString())
            },
            enabled = questions.length() > 0 && answered,
            modifier = Modifier.fillMaxWidth().testTag("question-submit"),
        )
    }
}

@Composable
private fun NativeAttachmentImage(
    activity: NativeClientActivity,
    sessionId: String,
    ref: NativeImageRef,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(ref.attachmentJson) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(ref.attachmentJson) { mutableStateOf(true) }
    LaunchedEffect(sessionId, ref.attachmentJson) {
        try {
            bitmap = withContext(Dispatchers.IO) { activity.loadImage(sessionId, ref.attachmentJson) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            bitmap = null
        } finally {
            loading = false
        }
    }
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = ref.name.ifBlank { "图片" },
            modifier = modifier.widthIn(max = 290.dp).requiredWidth(280.dp).heightIn(max = 240.dp).clip(RoundedCornerShape(14.dp)),
            contentScale = ContentScale.Fit,
        )
    } else {
        Text(
            if (loading) "正在加载图片…" else "图片不可用",
            color = DshColors.TextCaption,
            fontSize = 11.sp,
            modifier = modifier.padding(top = 4.dp),
        )
    }
}
