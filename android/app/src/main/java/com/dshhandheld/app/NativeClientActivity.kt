package com.dshhandheld.app

import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

/** Experimental native (Compose) mode: Rust dsh client + native session list/chat. */
class NativeClientActivity : ComponentActivity() {
    private var client: DshClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NativeTheme {
                NativeClientScreen(this)
            }
        }
    }

    override fun onDestroy() {
        runCatching { client?.close() }
        client = null
        super.onDestroy()
    }

    private fun ensureClient(): DshClient {
        val existing = client
        if (existing != null) return existing
        val app = application as DshApp
        val base = app.liveTunnel()?.localBaseUrl
            ?: throw IllegalStateException("请先在连接屏连上电脑（当前没有可用隧道）")
        val prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        val token = SecurePrefs.getString(prefs, TokenFetcher.PREF_SERVER_TOKEN)?.trim().orEmpty()
        if (token.isEmpty()) throw IllegalStateException("还没有访问令牌，请先在连接屏连接一次")
        val created = DshClient.connect(base, token, "answer")
        client = created
        return created
    }

    fun loadSessions(): List<NativeSessionItem> {
        val c = ensureClient()
        val root = JSONObject(c.sessionList())
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSessionItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            parseSessionSummary(item)?.let { result += it }
        }
        return result.sortedByDescending { it.updatedAt }
    }

    fun searchSessions(query: String): List<NativeSearchItem> {
        val root = JSONObject(ensureClient().sessionSearch(query))
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSearchItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val sessionId = jsonText(item, "sessionId")
            if (sessionId.isEmpty()) continue
            result += NativeSearchItem(sessionId, jsonText(item, "snippet"))
        }
        return result
    }

    fun loadImage(sessionId: String, attachmentJson: String): Bitmap? {
        val response = JSONObject(ensureClient().sessionAttachment(sessionId, attachmentJson))
        val data = response.optString("data")
        if (data.isEmpty()) return null
        val bytes = Base64.decode(data, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    fun openFollow(sessionId: String): DshStream = ensureClient().sessionFollow(sessionId, false)

    fun sendPrompt(sessionId: String, text: String): String =
        ensureClient().sessionPrompt(sessionId, text, "queue")

    fun sendPromptContent(sessionId: String, contentJson: String, mode: String = "queue"): String =
        ensureClient().sessionPromptContent(sessionId, contentJson, mode)

    fun uploadFile(sessionId: String, dataBase64: String, name: String): String {
        val response = JSONObject(ensureClient().fileUpload(sessionId, dataBase64, name))
        val receiptId = response.optString("receiptId")
        if (receiptId.isEmpty()) {
            throw IllegalStateException("fileUploads/upload did not return receiptId")
        }
        return receiptId
    }

    fun createSession(workspaceId: String?): String {
        val root = JSONObject(ensureClient().sessionCreate(null, workspaceId, null))
        val sessionId = root.optString("sessionId")
        if (sessionId.isEmpty()) throw IllegalStateException("session/create did not return sessionId")
        return sessionId
    }

    fun loadWorkspaces(): List<NativeWorkspace> {
        val stream = ensureClient().openStream("workspace/follow", "{}")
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
                            return result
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

    fun cancelSession(sessionId: String): String = ensureClient().sessionCancel(sessionId)

    fun sessionRunning(sessionId: String): Boolean =
        JSONObject(ensureClient().sessionState(sessionId)).optBoolean("running")

    fun renameSession(sessionId: String, title: String): String {
        val root = JSONObject(ensureClient().sessionRename(sessionId, title))
        return jsonText(root, "title").ifBlank { title }
    }

    fun forkSession(sessionId: String): String {
        val root = JSONObject(ensureClient().sessionFork(sessionId, null, null, null))
        val childId = root.optString("sessionId")
        if (childId.isEmpty()) throw IllegalStateException("session/fork did not return sessionId")
        return childId
    }

    fun loadOlder(sessionId: String, beforeSeq: Long): String =
        ensureClient().sessionEvents(sessionId, beforeSeq, null, 30)

    fun openEvents(): DshStream = ensureClient().eventsStream()

    fun answerEvent(clientId: String, eventId: String, outcome: String, valueJson: String?): String =
        ensureClient().answerEvent(clientId, eventId, outcome, valueJson)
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
private fun NativeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFF5F5F7),
            onPrimary = Color(0xFF0A0A0E),
            background = Color(0xFF0A0A0E),
            onBackground = Color(0xFFF5F5F7),
            surface = Color(0xFF111116),
            onSurface = Color(0xFFF5F5F7),
            onSurfaceVariant = Color(0xFF9A9AA3),
            error = Color(0xFFFF6B6B),
        ),
        content = content,
    )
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
    val scope = rememberCoroutineScope()

    LaunchedEffect(refreshKey, selected == null) {
        if (selected != null) return@LaunchedEffect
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
                    is DshStreamEvent.Error -> break
                    DshStreamEvent.End -> break
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Keep the loaded list visible when the live-refresh carrier ends.
        } finally {
            runCatching { stream?.shutdown() }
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
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = selected?.title ?: "原生模式（实验）",
                        fontSize = 20.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (selected == null) "Rust 核心 · session/list" else "Rust 核心 · session/follow",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selected != null) {
                    TextButton(onClick = { selected = null; actionError = null }) { Text("返回列表") }
                } else {
                    TextButton(
                        enabled = !creating,
                        onClick = {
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
                        },
                    ) { Text(if (creating) "读取中…" else "新建") }
                    TextButton(onClick = { refreshKey++ }) { Text("刷新") }
                }
                TextButton(onClick = {
                    val intent = Intent(activity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(DshApp.EXTRA_OPEN_WEB, true)
                    }
                    activity.startActivity(intent)
                    activity.finish()
                }) { Text("网页") }
                TextButton(onClick = { activity.finish() }) { Text("关闭") }
            }
            Spacer(Modifier.height(12.dp))
            if (actionError != null) {
                Text(actionError ?: "", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
            }
            val session = selected
            val choices = workspaceChoices
            if (session == null && choices == null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("搜索会话内容…") },
                        singleLine = true,
                    )
                    Spacer(Modifier.fillMaxWidth(0.02f))
                    TextButton(
                        enabled = !searching && searchQuery.isNotBlank(),
                        onClick = { runSearch() },
                    ) { Text(if (searching) "搜索中…" else "搜索") }
                    if (searchResults != null) {
                        TextButton(enabled = !searching, onClick = { searchResults = null }) { Text("清除") }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (session != null) {
                val currentSession = session
                SessionChatScreen(
                    activity = activity,
                    session = currentSession,
                    onTitleChanged = { newTitle ->
                        selected = selected?.copy(title = newTitle)
                        val current = listState
                        if (current is NativeListState.Ready) {
                            listState = NativeListState.Ready(
                                current.sessions.map {
                                    if (it.sessionId == currentSession.sessionId) it.copy(title = newTitle) else it
                                },
                            )
                        }
                    },
                    onForked = { childId ->
                        val child = NativeSessionItem(
                            sessionId = childId,
                            title = childId,
                            cwd = currentSession.cwd,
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
            } else if (choices != null) {
                WorkspacePicker(
                    workspaces = choices,
                    busy = creating,
                    onPick = { createNewSession(it) },
                    onDefault = { createNewSession(null) },
                    onCancel = { workspaceChoices = null },
                )
            } else {
                val results = searchResults
                if (results != null) {
                    val ready = listState as? NativeListState.Ready
                    val titles = ready?.sessions?.associate { it.sessionId to it.title }.orEmpty()
                    SearchResultsList(results, titles) { result ->
                        val existing = ready?.sessions?.firstOrNull { it.sessionId == result.sessionId }
                        searchResults = null
                        selected = existing ?: NativeSessionItem(
                            sessionId = result.sessionId,
                            title = result.sessionId,
                            cwd = "",
                            running = false,
                            blank = false,
                            updatedAt = 0L,
                        )
                    }
                } else {
                    when (val current = listState) {
                        NativeListState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        is NativeListState.Failed -> Column(Modifier.fillMaxSize()) {
                            Text("加载失败：${current.message}", color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { refreshKey++ }) { Text("重试") }
                        }
                        is NativeListState.Ready -> SessionsList(current.sessions) { selected = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionsList(sessions: List<NativeSessionItem>, onOpen: (NativeSessionItem) -> Unit) {
    if (sessions.isEmpty()) {
        Text("暂无会话", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(sessions, key = { it.sessionId }) { item ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .clickable { onOpen(item) }
                    .padding(12.dp),
            ) {
                Text(item.title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                val meta = buildString {
                    append(if (item.running) "运行中" else "空闲")
                    if (item.blank) append(" · 空白")
                    if (item.cwd.isNotBlank()) append(" · ").append(item.cwd)
                }
                Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SearchResultsList(
    results: List<NativeSearchItem>,
    titles: Map<String, String>,
    onOpen: (NativeSearchItem) -> Unit,
) {
    if (results.isEmpty()) {
        Text("没有匹配的会话", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(results) { item ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .clickable { onOpen(item) }
                    .padding(12.dp),
            ) {
                Text(
                    titles[item.sessionId] ?: item.sessionId,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.snippet.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.snippet,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionChatScreen(
    activity: NativeClientActivity,
    session: NativeSessionItem,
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
    var renameOpen by remember(session.sessionId) { mutableStateOf(false) }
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
                        val name = uri.lastPathSegment?.substringAfterLast('/')?.take(100) ?: "image"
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
                        val name = uri.lastPathSegment?.substringAfterLast('/')?.take(120) ?: "file"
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
    LaunchedEffect(session.sessionId, streamRetry) {
        error = null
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
                        break
                    }
                    DshStreamEvent.End -> {
                        status = "会话流已结束"
                        break
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
        } finally {
            runCatching { stream?.shutdown() }
        }
    }

    LaunchedEffect(session.sessionId + ":events", streamRetry) {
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
                    is DshStreamEvent.Error -> break
                    DshStreamEvent.End -> break
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // The chat follow stream reports its own failures; event stream loss only disables interactions.
        } finally {
            runCatching { stream?.shutdown() }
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
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        if (renameOpen) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("会话标题") },
                    singleLine = true,
                )
                Spacer(Modifier.fillMaxWidth(0.02f))
                Button(
                    enabled = !renaming && renameInput.isNotBlank(),
                    onClick = {
                        val title = renameInput.trim()
                        if (title.isEmpty() || renaming) return@Button
                        renaming = true
                        scope.launch {
                            try {
                                val accepted = withContext(Dispatchers.IO) {
                                    activity.renameSession(session.sessionId, title)
                                }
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
                    },
                ) { Text(if (renaming) "保存中…" else "保存") }
                TextButton(enabled = !renaming, onClick = { renameOpen = false }) { Text("取消") }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { renameInput = session.title; renameOpen = true }) { Text("重命名") }
                TextButton(
                    enabled = !forking,
                    onClick = {
                        if (forking) return@TextButton
                        forking = true
                        scope.launch {
                            try {
                                val childId = withContext(Dispatchers.IO) {
                                    activity.forkSession(session.sessionId)
                                }
                                onForked(childId)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                error = "复制会话失败：${t.message ?: t.javaClass.simpleName}"
                            } finally {
                                forking = false
                            }
                        }
                    },
                ) { Text(if (forking) "复制中…" else "复制会话") }
            }
        }
        if (error != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "加载失败：$error",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    error = null
                    streamRetry++
                }) { Text("重试") }
            }
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasMore) {
                item(key = "load-older") {
                    TextButton(
                        enabled = !loadingOlder && oldestSeq != null,
                        onClick = {
                            val before = oldestSeq ?: return@TextButton
                            if (loadingOlder) return@TextButton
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
                    ) { Text(if (loadingOlder) "加载中…" else "加载更早") }
                }
            }
            if (messages.isEmpty()) {
                item {
                    Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            items(messages, key = { it.seq }) { message ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        text = "#${message.seq} ${message.role}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    MarkdownContent(message.text)
                    message.images.forEach { imageRef ->
                        NativeAttachmentImage(activity, session.sessionId, imageRef)
                    }
                }
            }
        }
        if (running) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("正在生成…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = {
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
                }) { Text("停止生成") }
            }
        }
        if (pending.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            pending.forEach { interaction ->
                when (interaction.kind) {
                    "approval/request" -> ApprovalCard(interaction) { valueJson ->
                        submitAnswer(interaction, valueJson)
                    }
                    "user-questions/request" -> QuestionCard(interaction) { valueJson ->
                        submitAnswer(interaction, valueJson)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        val attachedImage = pendingImage
        val attachedFile = pendingFile
        if (attachedImage == null && attachedFile == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !sending, onClick = { imagePicker.launch("image/" + "*") }) { Text("添加图片") }
                TextButton(enabled = !sending, onClick = { filePicker.launch("*" + "/" + "*") }) { Text("添加文件") }
            }
        } else {
            if (attachedImage == null) {
                TextButton(enabled = !sending, onClick = { imagePicker.launch("image/" + "*") }) { Text("添加图片") }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "图片：${attachedImage.name} (${attachedImage.mime})",
                        modifier = Modifier.weight(1f),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(enabled = !sending, onClick = { imagePicker.launch("image/" + "*") }) { Text("更换") }
                    TextButton(enabled = !sending, onClick = { pendingImage = null }) { Text("移除") }
                }
            }
            if (attachedFile == null) {
                TextButton(enabled = !sending, onClick = { filePicker.launch("*" + "/" + "*") }) { Text("添加文件") }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "文件：${attachedFile.name}",
                        modifier = Modifier.weight(1f),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(enabled = !sending, onClick = { filePicker.launch("*" + "/" + "*") }) { Text("更换") }
                    TextButton(enabled = !sending, onClick = { pendingFile = null }) { Text("移除") }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !sending, onClick = { steerMode = !steerMode }) {
                Text(if (steerMode) "发送方式：插话（steer）" else "发送方式：排队（queue）")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("给这个会话发消息…") },
                maxLines = 4,
            )
            Spacer(Modifier.fillMaxWidth(0.02f))
            Button(
                enabled = (input.isNotBlank() || pendingImage != null || pendingFile != null) && !sending,
                onClick = {
                    val text = input.trim()
                    val image = pendingImage
                    val file = pendingFile
                    if ((text.isEmpty() && image == null && file == null) || sending) return@Button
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
            ) { Text("发送") }
        }
    }
}
@Composable
private fun ApprovalCard(interaction: NativeInteraction, onAnswer: (String) -> Unit) {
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
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        Text("需要你的批准", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text("工具：$tool", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
        if (reason.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(reason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onAnswer(JSONObject.quote("allowed-once")) }) { Text("允许一次") }
            TextButton(onClick = { onAnswer(JSONObject.quote("rejected")) }) { Text("拒绝") }
        }
    }
}

@Composable
private fun QuestionCard(interaction: NativeInteraction, onSubmit: (String) -> Unit) {
    val questions = interaction.request.optJSONArray("questions") ?: JSONArray()
    var selected by remember(interaction.eventId) { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var custom by remember(interaction.eventId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var answered = questions.length() > 0
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        Text("需要你的回答", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (i in 0 until questions.length()) {
            val question = questions.optJSONObject(i) ?: continue
            val qid = question.optString("id")
            if (qid.isEmpty()) continue
            val header = question.optString("header")
            val title = question.optString("question")
            val detail = question.optString("detail")
            Spacer(Modifier.height(6.dp))
            if (header.isNotBlank()) {
                Text(header, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    TextButton(onClick = {
                        val next = if (multiSelect) {
                            if (isSelected) selectedLabels - label else selectedLabels + label
                        } else {
                            listOf(label)
                        }
                        selected = selected + (qid to next)
                    }) {
                        Text(
                            (if (isSelected) "✓ " else "") + label +
                                if (description.isNotBlank()) "\n$description" else "",
                        )
                    }
                }
                if (selected[qid].orEmpty().isEmpty()) answered = false
            } else {
                OutlinedTextField(
                    value = custom[qid] ?: "",
                    onValueChange = { custom = custom + (qid to it) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("输入回答…") },
                )
                if (custom[qid].isNullOrBlank()) answered = false
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = questions.length() > 0 && answered,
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
        ) { Text("提交回答") }
    }
}
@Composable
private fun MarkdownText(
    spans: List<MarkdownSpan>,
    fontSize: TextUnit,
    color: Color,
    forceBold: Boolean = false,
) {
    val annotated = buildAnnotatedString {
        spans.forEach { span ->
            val start = length
            append(span.text)
            val end = length
            if (span.bold || forceBold) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
            }
            if (span.italic) {
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
            }
            if (span.code) {
                addStyle(SpanStyle(fontFamily = FontFamily.Monospace), start, end)
            }
        }
    }
    Text(annotated, fontSize = fontSize, color = color)
}

@Composable
private fun MarkdownContent(source: String) {
    val blocks = remember(source) { parseMarkdown(source) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> MarkdownText(block.spans, 14.sp, MaterialTheme.colorScheme.onSurface)
                is MarkdownBlock.Heading -> MarkdownText(
                    block.spans,
                    when (block.level) {
                        1 -> 18.sp
                        2 -> 16.sp
                        else -> 14.sp
                    },
                    MaterialTheme.colorScheme.onSurface,
                    forceBold = true,
                )
                is MarkdownBlock.CodeBlock -> Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A1A21), RoundedCornerShape(8.dp))
                        .padding(8.dp),
                ) {
                    if (block.language.isNotBlank()) {
                        Text(
                            block.language,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        block.code,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                is MarkdownBlock.BulletItem -> Row(Modifier.fillMaxWidth()) {
                    Text("• ", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        MarkdownText(block.spans, 14.sp, MaterialTheme.colorScheme.onSurface)
                    }
                }
                is MarkdownBlock.OrderedItem -> Row(Modifier.fillMaxWidth()) {
                    Text("${block.number}. ", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        MarkdownText(block.spans, 14.sp, MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
@Composable
private fun WorkspacePicker(
    workspaces: List<NativeWorkspace>,
    busy: Boolean,
    onPick: (String) -> Unit,
    onDefault: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Text("选择工作区", fontSize = 16.sp, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(4.dp))
        Text("新会话将归属到选中的工作区；也可以跳过，使用服务端默认目录。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(workspaces, key = { it.workspaceId }) { workspace ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                        .clickable(enabled = !busy) { onPick(workspace.workspaceId) }
                        .padding(12.dp),
                ) {
                    Text(workspace.title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (workspace.path.isNotBlank() && workspace.path != workspace.title) {
                        Spacer(Modifier.height(2.dp))
                        Text(workspace.path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy, onClick = onDefault) { Text("不指定（默认）") }
            Spacer(Modifier.fillMaxWidth(0.02f))
            TextButton(enabled = !busy, onClick = onCancel) { Text("取消") }
        }
    }
}
@Composable
private fun NativeAttachmentImage(
    activity: NativeClientActivity,
    sessionId: String,
    ref: NativeImageRef,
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
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).padding(top = 4.dp),
            contentScale = ContentScale.Fit,
        )
    } else {
        Text(
            if (loading) "正在加载图片…" else "图片不可用",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
