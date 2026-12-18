package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

@Composable
internal fun NativeMobileChatScreen(
    activity: NativeClientActivity,
    session: NativeSessionItem,
    modelLabel: String,
    modelBadge: String,
    permissionLabel: String,
    onModelClick: () -> Unit,
    onPermissionClick: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenRightPanel: () -> Unit,
    onOpenJobs: () -> Unit,
    onSessionsRefresh: () -> Unit,
    onToast: (String) -> Unit,
    onBackHome: () -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var title by remember(session.sessionId) { mutableStateOf(session.title) }
    var messages by remember(session.sessionId) { mutableStateOf<List<NativeMessage>>(emptyList()) }
    var error by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var status by remember(session.sessionId) { mutableStateOf("正在连接会话流…") }
    var running by remember(session.sessionId) { mutableStateOf(session.running) }
    var eventsClientId by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var pending by remember(session.sessionId) { mutableStateOf<List<NativeInteraction>>(emptyList()) }
    var hasMore by remember(session.sessionId) { mutableStateOf(false) }
    var oldestSeq by remember(session.sessionId) { mutableStateOf<Long?>(null) }
    var loadingOlder by remember(session.sessionId) { mutableStateOf(false) }
    var streamRetry by remember(session.sessionId) { mutableIntStateOf(0) }
    var streamDown by remember(session.sessionId) { mutableStateOf(false) }
    var input by remember(session.sessionId) { mutableStateOf("") }
    var pickedImage by remember(session.sessionId) { mutableStateOf<NativePickedImage?>(null) }
    var pickedFile by remember(session.sessionId) { mutableStateOf<NativePickedFile?>(null) }
    var sending by remember(session.sessionId) { mutableStateOf(false) }
    var answerBusy by remember(session.sessionId) { mutableStateOf(false) }
    var menuOpen by remember(session.sessionId) { mutableStateOf(false) }
    var renameOpen by remember(session.sessionId) { mutableStateOf(false) }
    var archiveConfirm by remember(session.sessionId) { mutableStateOf(false) }
    val (pickImage, pickFile) = rememberMobileAttachmentPickers(activity, scope, onError = { error = it }, onImage = { pickedImage = it }, onFile = { pickedFile = it })

    // ── follow 流 ──────────────────────────────────────────────────────
    LaunchedEffect(session.sessionId, streamRetry, activity.clientGeneration) {
        error = null
        status = "正在连接会话流…"
        var stream: DshStream? = null
        try {
            val initialState = withContext(Dispatchers.IO) { runCatching { activity.sessionRunning(session.sessionId) }.getOrNull() }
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
                                latestTitle(records)?.let { title = it }
                                hasMore = frame.optBoolean("hasMore")
                                oldestSeq = minRecordSeq(records)
                                status = if (parsed.isEmpty()) "开始新对话" else "已连接会话流"
                            }
                            "event" -> {
                                val raw = frame.optJSONObject("event") ?: frame
                                when (raw.optString("type")) {
                                    "turn/start" -> running = true
                                    "turn/end" -> running = false
                                }
                                titleFromRecord(frame)?.let { title = it }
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

    // ── $events 流（审批/提问 waterfall）──────────────────────────────
    LaunchedEffect(session.sessionId + ":events", streamRetry, activity.clientGeneration) {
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
                                if (agentId == session.sessionId && (eventName == "approval/request" || eventName == "user-questions/request")) {
                                    val request = frame.optJSONObject("request") ?: JSONObject()
                                    pending = pending.filterNot { it.eventId == eventId } + NativeInteraction(eventId, eventName, request)
                                } else {
                                    runCatching {
                                        withContext(Dispatchers.IO) { activity.answerEvent(cid, eventId, "next", null) }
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

    // 每次流重启先清 streamDown；两个流任一失败会再次置 true。
    LaunchedEffect(session.sessionId, streamRetry, activity.clientGeneration) { streamDown = false }

    // ── 断线自愈：等待隧道恢复后重建客户端并重开流 ───────────────────
    LaunchedEffect(session.sessionId, streamDown, activity.clientGeneration) {
        if (!streamDown) return@LaunchedEffect
        val app = activity.application as? DshApp
        var retries = 0
        var tunnelWaits = 0
        while (isActive && streamDown && retries < 6 && tunnelWaits < 25) {
            if (app?.liveTunnel() == null) {
                tunnelWaits++
                delay(3_000)
                continue
            }
            delay(minOf(1_500L shl minOf(retries, 3), 8_000L))
            retries++
            val ok = withContext(Dispatchers.IO) { runCatching { activity.reconnectClient() }.isSuccess }
            if (ok) {
                error = null
                streamRetry++
                break
            }
        }
    }

    // ── 自动滚动 ──────────────────────────────────────────────────────
    val itemCount = messages.size + (if (hasMore) 1 else 0) + (if (running) 1 else 0)
    LaunchedEffect(messages.lastOrNull()?.seq, messages.size, pending.size, pickedImage, pickedFile) {
        if (itemCount > 0) {
            runCatching { listState.animateScrollToItem(maxOf(0, listState.layoutInfo.totalItemsCount - 1)) }
        }
    }

    fun submitAnswer(interaction: NativeInteraction, valueJson: String) {
        val cid = eventsClientId
        if (cid == null) {
            error = "事件通道尚未就绪，请稍后重试"
            return
        }
        if (answerBusy) return
        answerBusy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { activity.answerEvent(cid, interaction.eventId, "result", valueJson) }
                pending = pending.filterNot { it.eventId == interaction.eventId }
                error = null
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "回答失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                answerBusy = false
            }
        }
    }

    fun sendNow() {
        if (sending) return
        val text = input.trim()
        val image = pickedImage
        val file = pickedFile
        if (text.isEmpty() && image == null && file == null) return
        sending = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    var receipt: String? = null
                    if (file != null) receipt = activity.uploadFile(session.sessionId, file.base64, file.name)
                    if (image == null && receipt == null) {
                        activity.sendPrompt(session.sessionId, text)
                    } else {
                        activity.sendPromptContent(session.sessionId, buildPromptContentJson(text, image, receipt), "queue")
                    }
                }
                input = ""
                pickedImage = null
                pickedFile = null
                running = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "发送失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                sending = false
            }
        }
    }

    fun stopNow() {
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
    }

    fun retryStreams() {
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { activity.reconnectClient() } }
            streamRetry++
        }
    }

    fun copyText(label: String, text: String) {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText(label, text))
            onToast("已复制")
        }
    }

    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        // 顶栏（手机 web：左抽屉开关 + 标题 + utilities + 右侧栏）
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            MobIconButton(R.drawable.lucide_ic_panel_left, "打开侧边栏", onOpenDrawer)
            Spacer(Modifier.width(4.dp))
            Text(title.ifBlank { "会话" }, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            MobIconButton(R.drawable.lucide_ic_list, "会话面板", onOpenJobs, tint = p.textSecondary)
            MobIconButton(R.drawable.lucide_ic_ellipsis, "更多操作", { menuOpen = true }, tint = p.textSecondary)
            MobIconButton(R.drawable.lucide_ic_panel_right, "打开右侧边栏", onOpenRightPanel, tint = p.textSecondary)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))

        // 消息区
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasMore) {
                    item(key = "load-older") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            MobChip(if (loadingOlder) "加载中…" else "加载更早", onClick = {
                                val before = oldestSeq ?: return@MobChip
                                if (loadingOlder) return@MobChip
                                loadingOlder = true
                                scope.launch {
                                    try {
                                        val page = withContext(Dispatchers.IO) { JSONObject(activity.loadOlder(session.sessionId, before)) }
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
                            }, enabled = !loadingOlder && oldestSeq != null)
                        }
                    }
                }
                if (messages.isEmpty()) {
                    item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(painterResource(R.drawable.ic_dsh_whale), null, tint = p.textDimmed, modifier = Modifier.size(46.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(status.ifBlank { "开始新对话" }, color = p.textCaption, fontSize = 12.sp)
                        }
                    }
                }
                items(messages, key = { it.seq }) { message ->
                    MobileMessageRow(activity, session.sessionId, message, onCopy = { copyText("消息", it) }, onFork = {
                        scope.launch {
                            try {
                                val child = withContext(Dispatchers.IO) { activity.forkSession(session.sessionId) }
                                onToast("已创建分支会话")
                                onSessionsRefresh()
                                if (child.isNotBlank()) Unit
                            } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onToast("分叉失败：${t.message ?: "未知错误"}") }
                        }
                    })
                }
                if (running) {
                    item(key = "running") {
                        Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = p.accent, strokeWidth = 1.6.dp, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("深度求索中…", color = p.accent, fontSize = 13.sp)
                        }
                    }
                }
                item(key = "tail") { Spacer(Modifier.height(1.dp)) }
            }
        }

        // 错误/断线提示
        val banner = when {
            error != null -> error
            streamDown -> status.ifBlank { "会话流断开，正在自动重试…" }
            else -> null
        }
        if (banner != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                    .background(p.errorBg).border(1.dp, p.errorBorder, RoundedCornerShape(14.dp)).padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(banner, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                MobChip("重试", onClick = { retryStreams() }, enabled = !answerBusy)
            }
        }

        // 审批/提问接管 或 输入卡
        val activeInteraction = pending.firstOrNull()
        if (activeInteraction != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 8.dp)) {
                if (pending.size > 1) {
                    Text("还有 ${pending.size - 1} 个待处理", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
                }
                when (activeInteraction.kind) {
                    "approval/request" -> MobileApprovalTakeover(activeInteraction, busy = answerBusy, onAnswer = { valueJson -> submitAnswer(activeInteraction, valueJson) })
                    "user-questions/request" -> MobileQuestionTakeover(activeInteraction, busy = answerBusy, onSubmit = { valueJson -> submitAnswer(activeInteraction, valueJson) })
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 2.dp, bottom = 8.dp)) {
                MobileComposer(
                    text = input,
                    onTextChange = { input = it },
                    pickedImage = pickedImage,
                    pickedFile = pickedFile,
                    onPickImage = pickImage,
                    onPickFile = pickFile,
                    onClearImage = { pickedImage = null },
                    onClearFile = { pickedFile = null },
                    modelLabel = modelLabel,
                    modelBadge = modelBadge,
                    onModelClick = onModelClick,
                    permissionLabel = permissionLabel,
                    onPermissionClick = onPermissionClick,
                    running = running,
                    sending = sending,
                    onSend = { sendNow() },
                    onStop = { stopNow() },
                    placeholder = "发消息或创建任务, / 调用指令, @ 文件或对话",
                )
            }
        }
    }

    // 会话菜单
    if (menuOpen) {
        Dialog(onDismissRequest = { menuOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(p.scrim).padding(16.dp)) {
                Column(Modifier.align(Alignment.TopEnd).widthIn(max = 300.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(16.dp)).padding(6.dp)) {
                    ChatMenuItem(R.drawable.lucide_ic_copy, "复制 Session ID") { menuOpen = false; copyText("Session ID", session.sessionId) }
                    ChatMenuItem(R.drawable.lucide_ic_pencil, "重命名") { menuOpen = false; renameOpen = true }
                    ChatMenuItem(R.drawable.lucide_ic_archive, "归档会话") {
                        menuOpen = false
                        scope.launch {
                            try {
                                val raw = withContext(Dispatchers.IO) { activity.rpcEnvelopeRaw("workspace/archiveSession", JSONObject().put("request", JSONObject().put("sessionId", session.sessionId)).toString()) }
                                val env = JSONObject(raw)
                                if (env.optBoolean("ok")) {
                                    onToast("会话已归档")
                                    onSessionsRefresh()
                                    onBackHome()
                                } else {
                                    val err = env.optJSONObject("error")
                                    if (err?.optString("code") == "workspace/session-active") archiveConfirm = true else onToast("归档失败：${err?.optString("message") ?: "未知错误"}")
                                }
                            } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onToast("归档失败：${t.message ?: "未知错误"}") }
                        }
                    }
                    ChatMenuItem(R.drawable.lucide_ic_chevron_left, "返回首页") { menuOpen = false; onBackHome() }
                }
            }
        }
    }
    if (renameOpen) {
        RenameSessionDialog(initial = title, onDismiss = { renameOpen = false }, onConfirm = { newTitle ->
            scope.launch {
                try {
                    val accepted = withContext(Dispatchers.IO) { activity.renameSession(session.sessionId, newTitle) }
                    title = accepted.ifBlank { newTitle }
                    renameOpen = false
                    onSessionsRefresh()
                } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onToast("重命名失败：${t.message ?: "未知错误"}") }
            }
        })
    }
    if (archiveConfirm) {
        MobConfirmDialog(
            title = "停止并归档此会话？",
            body = "此会话仍有正在进行的工作。归档会停止当前回合、子代理、后台任务或定时任务，且不会自动恢复。",
            confirmText = "停止并归档",
            danger = true,
            onDismiss = { archiveConfirm = false },
            onConfirm = {
                archiveConfirm = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            activity.rpcEnvelopeRaw("workspace/archiveSession", JSONObject().put("request", JSONObject().put("sessionId", session.sessionId).put("stopActivity", true)).toString())
                        }
                        onToast("已停止并归档")
                        onSessionsRefresh()
                        onBackHome()
                    } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onToast("归档失败：${t.message ?: "未知错误"}") }
                }
            },
        )
    }
}

@Composable
private fun ChatMenuItem(iconRes: Int, text: String, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(iconRes), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = p.textPrimary, fontSize = 14.sp)
    }
}

@Composable
private fun RenameSessionDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val p = LocalDshPalette.current
    var value by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(p.scrim).padding(24.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().widthIn(max = 380.dp).clip(RoundedCornerShape(28.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(28.dp)).padding(24.dp)) {
                Text("重命名会话", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(14.dp))
                MobTextField(value, { value = it }, "会话名称", Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.selector).border(1.dp, p.borderL4, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), textSize = 16)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    MobButton("取消", onClick = onDismiss, primary = false)
                    Spacer(Modifier.width(8.dp))
                    MobButton("重命名", onClick = { if (value.isNotBlank()) onConfirm(value.trim()) }, primary = true, enabled = value.isNotBlank())
                }
            }
        }
    }
}

@Composable
private fun MobileReasoningBlock(reasoning: String) {
    val p = LocalDshPalette.current
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_cpu), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("思考过程", color = p.textTertiary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(if (expanded) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down), null, tint = p.textCaption, modifier = Modifier.size(13.dp))
        }
        if (expanded) {
            Text(
                reasoning,
                color = p.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp, start = 2.dp).clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun MobileMessageRow(activity: NativeClientActivity, sessionId: String, message: NativeMessage, onCopy: (String) -> Unit, onFork: () -> Unit) {
    val p = LocalDshPalette.current
    when (message.role) {
        "你" -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Column(Modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.End) {
                if (message.text.isNotBlank()) {
                    Text(
                        message.text,
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 24.sp,
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(p.userBubble).padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                message.images.forEach { ref ->
                    MobileAttachmentImage(activity, sessionId, ref, Modifier.padding(top = 6.dp))
                }
            }
            if (message.text.isNotBlank()) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    MobIconButton(R.drawable.lucide_ic_copy, "复制", { onCopy(message.text) }, size = 28.dp, iconSize = 13.dp, tint = p.textCaption)
                }
            }
        }
        "助手" -> Column(Modifier.fillMaxWidth()) {
            if (message.reasoning.isNotBlank()) {
                MobileReasoningBlock(message.reasoning)
                if (message.text.isNotBlank()) Spacer(Modifier.height(4.dp))
            }
            if (message.text.isNotBlank()) MobileMarkdown(message.text)
            message.images.forEach { ref -> MobileAttachmentImage(activity, sessionId, ref, Modifier.padding(top = 8.dp)) }
            if (message.text.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    MobIconButton(R.drawable.lucide_ic_copy, "复制", { onCopy(message.text) }, size = 28.dp, iconSize = 13.dp, tint = p.textCaption)
                    MobIconButton(R.drawable.lucide_ic_branch, "在新对话中分支", onFork, size = 28.dp, iconSize = 13.dp, tint = p.textCaption)
                }
            }
        }
        "工具" -> Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 1.dp).size(18.dp).clip(RoundedCornerShape(6.dp)).background(p.selector), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.lucide_ic_wrench), null, tint = p.textTertiary, modifier = Modifier.size(11.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(message.text.ifBlank { "工具调用" }, color = p.textTertiary, fontSize = 12.5.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        "交付物" -> NativeDeliverablesSection(
            activity = activity,
            sessionId = sessionId,
            files = message.deliverables.map { it.path to it.description },
            modifier = Modifier.fillMaxWidth(),
        )
        else -> Text(message.text, color = p.textSecondary, fontSize = 13.sp)
    }
}

// ── 审批接管卡（对齐手机 web：琥珀条/边框；拒绝左、允许一次右）──────────

@Composable
internal fun MobileApprovalTakeover(interaction: NativeInteraction, busy: Boolean, onAnswer: (String) -> Unit) {
    val p = LocalDshPalette.current
    val req = interaction.request
    val toolName = req.optString("toolName").ifBlank { "工具" }
    val reason = req.optString("reason").trim()
    val displayReason = req.optJSONObject("displayReason")
    val headline = reason.ifBlank { "工具 $toolName 请求越权执行" }
    val desc = displayReason?.optString("zh").orEmpty().ifBlank { displayReason?.optString("en").orEmpty() }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.inputMajor).border(1.dp, p.warnSecondary, shape)) {
        Row(Modifier.fillMaxWidth().background(p.warnTertiary).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(p.warn))
            Spacer(Modifier.width(8.dp))
            Text("等待审批", color = p.warn, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(toolName, color = p.textTertiary, fontSize = 12.sp)
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Text(headline, color = p.textPrimary, fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            if (desc.isNotBlank() && desc != headline) {
                Spacer(Modifier.height(4.dp))
                Text(desc, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            MobButton("拒绝", onClick = { onAnswer(JSONObject.quote("rejected")) }, modifier = Modifier.weight(1f).testTag("approval-reject"), primary = false, enabled = !busy)
            Spacer(Modifier.width(10.dp))
            MobButton("允许一次", onClick = { onAnswer(JSONObject.quote("allowed-once")) }, modifier = Modifier.weight(1f).testTag("approval-allow"), primary = true, enabled = !busy, iconRes = R.drawable.lucide_ic_check)
        }
    }
}

// ── 提问接管卡（分页/多选/自定义；保留旧测试 tag）────────────────────────

@Composable
internal fun MobileQuestionTakeover(interaction: NativeInteraction, busy: Boolean, onSubmit: (String) -> Unit) {
    val p = LocalDshPalette.current
    val questions = interaction.request.optJSONArray("questions") ?: JSONArray()
    val count = questions.length()
    if (count == 0) return
    var page by remember(interaction.eventId) { mutableIntStateOf(0) }
    val selected = remember(interaction.eventId) { mutableStateMapOf<String, Set<String>>() }
    val custom = remember(interaction.eventId) { mutableStateMapOf<String, String>() }
    val q = questions.optJSONObject(page.coerceIn(0, count - 1)) ?: return
    val qid = q.optString("id").ifBlank { "q$page" }
    val multi = q.optBoolean("multiSelect")
    val options = q.optJSONArray("options") ?: JSONArray()
    val chosen = selected[qid].orEmpty()
    val customText = custom[qid].orEmpty()
    val canSubmit = chosen.isNotEmpty() || customText.isNotBlank()
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.inputMajor).border(1.dp, p.borderL3, shape).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_message_circle), null, tint = p.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("需要你的回答", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            if (count > 1) Text("${page + 1} / $count", color = p.textTertiary, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        val header = q.optString("header").trim()
        if (header.isNotBlank()) {
            Text(header, color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
        Text(q.optString("question"), color = p.textPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        options?.let { arr ->
            for (j in 0 until arr.length()) {
                val opt = arr.optJSONObject(j) ?: continue
                val label = opt.optString("label")
                val description = opt.optString("description")
                val isSelected = label in chosen
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).testTag("question-option-$qid-$j").clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) p.active else p.selector).border(1.dp, if (isSelected) p.borderL3 else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable(enabled = !busy) {
                            val next = if (multi) { if (isSelected) chosen - label else chosen + label } else setOf(label)
                            selected[qid] = next
                        }.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (multi) {
                        Box(Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(if (isSelected) p.accent else Color.Transparent).border(1.dp, if (isSelected) p.accent else p.borderL4, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                            if (isSelected) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.onAccent, modifier = Modifier.size(12.dp))
                        }
                    } else {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(if (isSelected) p.accent else p.selector).border(1.dp, if (isSelected) p.accent else p.borderL4, CircleShape), contentAlignment = Alignment.Center) {
                            Text((j + 1).toString(), color = if (isSelected) p.onAccent else p.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = p.textPrimary, fontSize = 14.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                            if (label.contains("Recommended", true) || label.contains("推荐")) {
                                Spacer(Modifier.width(6.dp))
                                Text("推荐", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(p.accent.copy(alpha = 0.12f)).padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                        }
                        if (description.isNotBlank()) Text(description, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (options.length() == 0) {
            MobTextField(customText, { custom[qid] = it }, "输入你的答案", Modifier.fillMaxWidth().testTag("question-custom-$qid").clip(RoundedCornerShape(16.dp)).background(p.selector).border(1.dp, p.borderL2, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp), singleLine = false, minLines = 2, maxLines = 6, enabled = !busy, textSize = 16)
        } else {
            MobTextField(customText, { custom[qid] = it }, "输入你的答案（可选）", Modifier.fillMaxWidth().testTag("question-custom-$qid").clip(RoundedCornerShape(12.dp)).background(p.selector).padding(horizontal = 12.dp, vertical = 8.dp), enabled = !busy, textSize = 16)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (page > 0) {
                MobButton("上一题", onClick = { page-- }, primary = false, enabled = !busy)
                Spacer(Modifier.width(8.dp))
            }
            if (count > 1) Text("${page + 1} / $count", color = p.textTertiary, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            val last = page >= count - 1
            MobButton(
                if (last) "提交" else "下一题",
                onClick = {
                    if (last) {
                        val answers = JSONArray()
                        for (i in 0 until count) {
                            val item = questions.optJSONObject(i) ?: continue
                            val id = item.optString("id").ifBlank { "q$i" }
                            val ans = JSONObject().put("id", id)
                            val sel = selected[id].orEmpty()
                            val selArr = JSONArray(); sel.forEach { selArr.put(it) }
                            ans.put("selected", selArr)
                            val c = custom[id].orEmpty().trim()
                            if (c.isNotBlank()) ans.put("custom", c)
                            answers.put(ans)
                        }
                        onSubmit(JSONObject().put("answers", answers).toString())
                    } else page++
                },
                modifier = Modifier.testTag(if (last) "question-submit" else "question-next"),
                primary = true,
                enabled = !busy && (if (last) true else canSubmit),
            )
        }
    }
}
