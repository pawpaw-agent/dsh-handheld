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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Experimental native (Compose) mode: connects to the dsh Remote API through Rust. */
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

    fun loadEvents(sessionId: String): List<NativeEventItem> {
        val c = ensureClient()
        val records = JSONObject(c.sessionEvents(sessionId, null, null, 50))
            .optJSONArray("records") ?: JSONArray()
        val result = ArrayList<NativeEventItem>(records.length())
        for (i in 0 until records.length()) {
            val record = records.optJSONObject(i) ?: continue
            val event = record.optJSONObject("event") ?: record
            result += NativeEventItem(
                type = event.optString("type"),
                seq = event.optLong("seq"),
                data = event.opt("data")?.toString().orEmpty().take(240),
            )
        }
        return result
    }
}

data class NativeSessionItem(
    val sessionId: String,
    val title: String,
    val cwd: String,
    val running: Boolean,
    val blank: Boolean,
    val updatedAt: Long,
)

data class NativeEventItem(val type: String, val seq: Long, val data: String)

private sealed interface NativeClientState {
    data object Loading : NativeClientState
    data class Sessions(val sessions: List<NativeSessionItem>) : NativeClientState
    data class Events(val session: NativeSessionItem, val events: List<NativeEventItem>) : NativeClientState
    data class Failed(val message: String) : NativeClientState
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
    var state by remember { mutableStateOf<NativeClientState>(NativeClientState.Loading) }
    var selected by remember { mutableStateOf<NativeSessionItem?>(null) }

    LaunchedEffect(refreshKey, selected?.sessionId) {
        state = NativeClientState.Loading
        val session = selected
        state = try {
            withContext(Dispatchers.IO) {
                if (session == null) {
                    NativeClientState.Sessions(activity.loadSessions())
                } else {
                    NativeClientState.Events(session, activity.loadEvents(session.sessionId))
                }
            }
        } catch (t: Throwable) {
            NativeClientState.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (selected == null) "原生模式（实验）" else selected!!.title,
                        fontSize = 20.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = if (selected == null) "Rust 核心 · session/list" else "Rust 核心 · session/events",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = {
                    if (selected != null) selected = null else refreshKey++
                }) {
                    Text(if (selected != null) "返回列表" else "刷新")
                }
                TextButton(onClick = { activity.finish() }) { Text("关闭") }
            }
            Spacer(Modifier.height(12.dp))
            when (val current = state) {
                NativeClientState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                is NativeClientState.Failed -> Column(Modifier.fillMaxSize()) {
                    Text("加载失败：${current.message}", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { refreshKey++ }) { Text("重试") }
                }
                is NativeClientState.Sessions -> SessionsList(current.sessions) { selected = it }
                is NativeClientState.Events -> EventsList(current.events)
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
private fun EventsList(events: List<NativeEventItem>) {
    if (events.isEmpty()) {
        Text("暂无事件", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(events, key = { it.seq }) { event ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                Text("#${event.seq} ${event.type}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                if (event.data.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        event.data,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
