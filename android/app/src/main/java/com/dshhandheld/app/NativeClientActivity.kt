package com.dshhandheld.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.text.style.TextOverflow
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
            val projections = item.optJSONObject("projections")?.optJSONObject("values")
            val title = projections?.optString("title").orEmpty().trim()
            val sessionId = item.optString("sessionId")
            if (sessionId.isEmpty()) continue
            result += NativeSessionItem(
                sessionId = sessionId,
                title = title.ifEmpty { sessionId },
                cwd = item.optString("cwd"),
                running = item.optBoolean("running"),
                blank = item.optBoolean("blank"),
                updatedAt = item.optLong("updatedAt"),
            )
        }
        return result.sortedByDescending { it.updatedAt }
    }

    fun openFollow(sessionId: String): DshStream = ensureClient().sessionFollow(sessionId, false)

    fun sendPrompt(sessionId: String, text: String): String =
        ensureClient().sessionPrompt(sessionId, text, "queue")
}

data class NativeSessionItem(
    val sessionId: String,
    val title: String,
    val cwd: String,
    val running: Boolean,
    val blank: Boolean,
    val updatedAt: Long,
)

data class NativeMessage(val seq: Long, val role: String, val text: String)

private sealed interface NativeListState {
    data object Loading : NativeListState
    data class Ready(val sessions: List<NativeSessionItem>) : NativeListState
    data class Failed(val message: String) : NativeListState
}

private fun contentText(message: JSONObject?): String {
    if (message == null) return ""
    val content = message.optJSONArray("content") ?: return ""
    val out = StringBuilder()
    for (i in 0 until content.length()) {
        val block = content.optJSONObject(i) ?: continue
        when (block.optString("type")) {
            "text" -> out.append(block.optString("text"))
            "image" -> out.append("[图片]")
            "file" -> out.append("[文件]")
            "reasoning" -> {
                val reasoning = block.optString("text").trim()
                if (reasoning.isNotEmpty()) out.append(reasoning).append("\n")
            }
            "tool-call" -> out.append("[调用 ").append(block.optString("name")).append("]")
        }
    }
    return out.toString().trim()
}

/** Parse one `{type:'event', event:...}` durable record into a displayable message. */
private fun parseEventRecord(record: JSONObject): NativeMessage? {
    val event = record.optJSONObject("event") ?: record
    val seq = event.optLong("seq")
    val type = event.optString("type")
    val data = event.optJSONObject("data")
    return when (type) {
        "user/message" -> {
            val text = contentText(data)
            if (text.isEmpty()) null else NativeMessage(seq, "你", text)
        }
        "assistant/message" -> {
            val text = contentText(data?.optJSONObject("message"))
            if (text.isEmpty()) null else NativeMessage(seq, "助手", text)
        }
        "tool/call" -> {
            val name = data?.optString("name").orEmpty()
            val args = data?.optString("arguments").orEmpty()
            if (name.isEmpty()) null else NativeMessage(seq, "工具", "调用 $name  $args".trim().take(400))
        }
        "tool/result" -> {
            val text = contentText(data?.optJSONObject("message"))
            if (text.isEmpty()) null else NativeMessage(seq, "工具", text)
        }
        else -> null
    }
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

    LaunchedEffect(refreshKey, selected == null) {
        if (selected != null) return@LaunchedEffect
        listState = NativeListState.Loading
        listState = try {
            withContext(Dispatchers.IO) { NativeListState.Ready(activity.loadSessions()) }
        } catch (t: Throwable) {
            NativeListState.Failed(t.message ?: t.javaClass.simpleName)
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
                    TextButton(onClick = { selected = null }) { Text("返回列表") }
                } else {
                    TextButton(onClick = { refreshKey++ }) { Text("刷新") }
                }
                TextButton(onClick = { activity.finish() }) { Text("关闭") }
            }
            Spacer(Modifier.height(12.dp))
            val session = selected
            if (session != null) {
                SessionChatScreen(activity, session)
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
private fun SessionChatScreen(activity: NativeClientActivity, session: NativeSessionItem) {
    var messages by remember(session.sessionId) { mutableStateOf<List<NativeMessage>>(emptyList()) }
    var error by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var status by remember(session.sessionId) { mutableStateOf("正在连接会话流…") }
    var input by remember(session.sessionId) { mutableStateOf("") }
    var sending by remember(session.sessionId) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(session.sessionId) {
        var stream: DshStream? = null
        try {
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
                            }
                            "event" -> {
                                val msg = parseEventRecord(frame)
                                if (msg != null && msg.seq > lastSeq) {
                                    lastSeq = msg.seq
                                    messages = messages + msg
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

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        if (error != null) {
            Text("加载失败：$error", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                    Text(message.text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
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
                enabled = input.isNotBlank() && !sending,
                onClick = {
                    val text = input.trim()
                    if (text.isEmpty() || sending) return@Button
                    sending = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { activity.sendPrompt(session.sessionId, text) }
                            input = ""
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
