package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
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
import kotlin.math.max

private sealed interface ChatListEntry {
    val key: String
    data class RowEntry(val row: ChatRow) : ChatListEntry {
        override val key: String get() = row.key
    }
    data class TailEntry(val tail: ChatTurnTail) : ChatListEntry {
        override val key: String get() = "turn-tail:${tail.turn}"
    }
}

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
    onSessionModel: (String, String, String) -> Unit,
    onBackHome: () -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var title by remember(session.sessionId) { mutableStateOf(session.title) }
    var acc by remember(session.sessionId) { mutableStateOf<ChatAccumulator?>(null) }
    var olderRows by remember(session.sessionId) { mutableStateOf<List<ChatRow>>(emptyList()) }
    var chatState by remember(session.sessionId) { mutableStateOf(ChatState()) }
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
    var receivedSnapshot by remember(session.sessionId) { mutableStateOf(false) }
    var commandCatalog by remember(session.sessionId) { mutableStateOf<List<NativeCommandDescriptor>>(emptyList()) }
    var commandsLoaded by remember(session.sessionId) { mutableStateOf(false) }
    var commandsLoading by remember(session.sessionId) { mutableStateOf(false) }
    var commandsError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var forceScrollTick by remember(session.sessionId) { mutableIntStateOf(0) }
    var handledForceTick by remember(session.sessionId) { mutableIntStateOf(0) }
    val  turnTails = remember(chatState.rows) { deriveTurnTails(chatState.rows) }
    val (pickImage, pickFile) = rememberMobileAttachmentPickers(activity, scope, onError = { error = it }, onImage = { pickedImage = it }, onFile = { pickedFile = it })

    // 列表尾部 spacer 可见 ≈ 已贴底（大 Markdown 行内部滚动时 tail 不可见，不会误判）。
    fun chatAtBottom(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        return info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1
    }

    // LazyColumn 尾部 spacer 索引：load-older + empty + rows + turn 尾操作行 + running + tail。
    fun chatTailIndex(): Int =
        (if (hasMore) 1 else 0) + (if (chatState.rows.isEmpty() && !running) 1 else 0) + chatState.rows.size + turnTails.size + (if (running) 1 else 0)

    fun publishChat() {
        val current = acc?.state() ?: ChatState()
        val rows = if (olderRows.isEmpty()) current.rows else (olderRows + current.rows).distinctBy { it.key }
        chatState = current.copy(rows = rows)
    }

    // slash 指令目录：优先在首次 snapshot 后预取；失败时菜单/发送前可重试，未知指令回退为普通消息。
    fun loadCommands(refresh: Boolean = false) {
        if (commandsLoading) return
        if (!refresh && commandsLoaded) return
        commandsLoading = true
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { activity.loadCommands(session.sessionId) }
                commandCatalog = list
                commandsLoaded = true
                commandsError = null
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                commandsError = t.message ?: t.javaClass.simpleName
            } finally {
                commandsLoading = false
            }
        }
    }

    val slashDraft = input.trimStart()
    val slashQuery: String? = if (slashDraft.startsWith("/") && slashDraft.none { it.isWhitespace() }) slashDraft.substring(1) else null
    val commandPaletteVisible = slashQuery != null && pending.isEmpty()
    val orderedCommands = remember(commandCatalog) { orderedCommandDescriptors(commandCatalog) }
    val paletteCommands = if (slashQuery != null) {
        orderedCommands.filter { cmd ->
            slashQuery.isEmpty() || run {
                val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
                listOf(cmd.name, face.label, face.token, cmd.description).any { it.contains(slashQuery, ignoreCase = true) }
            }
        }
    } else emptyList()

    // 输入以 / 开头时自动加载目录；面板展开/收起时保持对话底部不被遮挡。
    LaunchedEffect(receivedSnapshot) {
        if (receivedSnapshot && !commandsLoaded && !commandsLoading) loadCommands()
    }
    LaunchedEffect(commandPaletteVisible) {
        if (commandPaletteVisible && !commandsLoaded && !commandsLoading) loadCommands()
        forceScrollTick++
    }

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
                                // 打开会话（首次 snapshot）无条件滚到底部；重连 snapshot 仅在用户原本贴底时才跟随。
                                val wasNearBottom = chatAtBottom()
                                val firstSnapshot = !receivedSnapshot
                                receivedSnapshot = true
                                if (firstSnapshot || wasNearBottom) forceScrollTick++
                                val nextAcc = parseChatSnapshot(records, frame.optJSONObject("projections"))
                                olderRows = emptyList()
                                acc = nextAcc
                                publishChat()
                                val parsed = nextAcc.state()
                                lastSeq = maxOf(frame.optLong("cursor"), parsed.rows.maxOfOrNull { it.seq } ?: 0L)
                                running = runningAfter(records, session.running)
                                latestTitle(records)?.let { title = it }
                                hasMore = frame.optBoolean("hasMore")
                                oldestSeq = minRecordSeq(records)
                                status = if (parsed.rows.isEmpty()) "开始新对话" else "已连接会话流"
                            }
                            "event" -> {
                                val raw = frame.optJSONObject("event") ?: frame
                                val seq = raw.optLong("seq")
                                if (seq > lastSeq) {
                                    lastSeq = seq
                                    // 贴底时才跟随新事件；在事件追加前判断，避免「刚追加导致 tail 不可见」误判为已上翻。
                                    val shouldFollow = chatAtBottom()
                                    val activeAcc = acc ?: ChatAccumulator().also { acc = it }
                                    activeAcc.applyLive(frame)
                                    publishChat()
                                    if (shouldFollow) forceScrollTick++
                                    when (raw.optString("type")) {
                                        "turn/start" -> running = true
                                        "turn/end" -> running = false
                                    }
                                    titleFromRecord(frame)?.let { title = it }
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

    // 模型配置来自 snapshot 的 request/header 或 projections.modelSelection。
    LaunchedEffect(chatState.modelProvider, chatState.modelId, chatState.modelEffort) {
        if (chatState.modelId.isNotBlank()) onSessionModel(chatState.modelProvider, chatState.modelId, chatState.modelEffort)
    }

    // 键盘观察放到独立 composable：IME 动画逐帧变化只重组观察者，不再让整页/LazyColumn 每帧重组；
    // 打开时先快速贴底，高度稳定后再校正一次，避免每帧重启滚动 effect。
    ChatImeScrollBridge(
        onOpen = { forceScrollTick++ },
        onSettle = { forceScrollTick++ },
    )

    // ── 自动跟随底部（打开会话必到底部；用户上翻阅读时新事件不强拉）──────
    val lastRowKey = chatState.rows.lastOrNull()?.key
    LaunchedEffect(forceScrollTick, lastRowKey, pending.size, pickedImage, pickedFile, running, hasMore) {
        val force = forceScrollTick > handledForceTick
        val nearBottom = chatAtBottom()
        val tail = chatState.rows.lastOrNull()
        if (force || nearBottom || tail?.kind == ChatRowKind.User) {
            val target = chatTailIndex()
            // snapshot 行刚提交时 LazyColumn 可能还没量到新 item；等布局到位。
            var guard = 0
            while (guard < 15 && listState.layoutInfo.totalItemsCount <= target) {
                androidx.compose.runtime.withFrameNanos { }
                guard++
            }
            // 先跳到尾部 spacer，再向前滚到真正底部：长 Markdown 行高度远超预估时 scrollToItem 会停在半途。
            runCatching { listState.scrollToItem(target) }
            // scrollToItem 低到高跳转时可能先按预估行高布局（长 Markdown 行甚至一屏放不下），
            // 随后 LazyList 才按真实行高重排；此时 canScrollForward 才会变成 true。
            // 这里等最多约 20 帧（~0.3s）让它暴露出可滚动空间，再滚到真正底部；已在底部时最多多等这一小段。
            var waitFrames = 0
            while (waitFrames < 20 && !listState.canScrollForward) {
                androidx.compose.runtime.withFrameNanos { }
                waitFrames++
            }
            var settle = 0
            while (settle < 12 && listState.canScrollForward) {
                runCatching { listState.scrollBy(200_000f) }
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                settle++
            }
            if (force) handledForceTick = forceScrollTick
        }
    }

    fun jumpToBottomNow() {
        scope.launch {
            val target = chatTailIndex()
            var guard = 0
            while (guard < 10 && listState.layoutInfo.totalItemsCount <= target) {
                androidx.compose.runtime.withFrameNanos { }
                guard++
            }
            // 长会话/高度不均时 animateScrollToItem 可能按估算高度提前停在半途：动画后等布局刷新，
            // 未真正到尾部就再动画一次（最多 3 次），最后用 scrollBy 校正长行。
            var attempt = 0
            while (attempt < 3 && !chatAtBottom()) {
                runCatching { listState.animateScrollToItem(target) }
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                attempt++
            }
            var settle = 0
            while (settle < 12 && !chatAtBottom()) {
                runCatching { listState.scrollBy(200_000f) }
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                settle++
            }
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

    suspend fun executeCommandNow(
        invocation: ChatCommandInvocation,
        image: NativePickedImage?,
        file: NativePickedFile?,
    ): NativeCommandExecution? = withContext(Dispatchers.IO) {
        val attachments = JSONArray()
        if (invocation.descriptor.acceptsAttachments) {
            if (image != null) {
                attachments.put(JSONObject().put("type", "image").put("mediaType", image.mime).put("data", image.base64).put("name", image.name))
            }
            if (file != null) {
                val receipt = activity.uploadFile(session.sessionId, file.base64, file.name)
                attachments.put(JSONObject().put("type", "file").put("receiptId", receipt))
            }
        }
        activity.executeCommand(session.sessionId, invocation.canonicalLine, attachments)
    }

    /** 从 `+` 菜单或 slash 面板选中指令：带 input 的插入本地化 token 等用户补参数，无 input 的直接执行。 */
    fun pickCommand(cmd: NativeCommandDescriptor) {
        if (sending) return
        val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
        if (cmd.inputHint != null) {
            val trimmed = input.trimStart()
            input = when {
                trimmed.isEmpty() -> "/${face.token} "
                trimmed.startsWith("/") && trimmed.none { it.isWhitespace() } -> "/${face.token} "
                trimmed.startsWith("/") -> {
                    val ws = trimmed.indexOfFirst { it.isWhitespace() }
                    val rest = if (ws >= 0) trimmed.substring(ws) else ""
                    "/${face.token}$rest"
                }
                else -> "/${face.token} $trimmed"
            }
            return
        }
        val hasAttachments = pickedImage != null || pickedFile != null
        if (hasAttachments && !cmd.acceptsAttachments) {
            onToast("/${cmd.name} 不接受附件，请先移除附件")
            return
        }
        val clearDraft = input.trimStart().startsWith("/") && input.none { it.isWhitespace() }
        sending = true
        error = null
        scope.launch {
            try {
                val result = executeCommandNow(ChatCommandInvocation("/${cmd.name}", cmd), pickedImage, pickedFile)
                when {
                    result == null -> onToast("未知或格式不正确的指令：/${cmd.name}")
                    !result.ok -> onToast(result.text.ifBlank { "/${cmd.name} 执行失败" })
                    else -> {
                        pickedImage = null
                        pickedFile = null
                        if (clearDraft) input = ""
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onToast("指令执行失败：${t.message ?: t.javaClass.simpleName}")
            } finally {
                sending = false
            }
        }
    }

    fun sendNow() {
        if (sending) return
        val rawInput = input
        val text = rawInput.trim()
        val image = pickedImage
        val file = pickedFile
        if (text.isEmpty() && image == null && file == null) return
        sending = true
        error = null
        scope.launch {
            var commandName: String? = null
            try {
                var catalog = commandCatalog
                if (text.startsWith("/") && !commandsLoaded) {
                    catalog = try {
                        withContext(Dispatchers.IO) { activity.loadCommands(session.sessionId) }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        onToast("指令目录加载失败：${t.message ?: t.javaClass.simpleName}")
                        return@launch
                    }
                    commandCatalog = catalog
                    commandsLoaded = true
                    commandsError = null
                }
                val invocation = if (text.startsWith("/")) chatCommandInvocation(rawInput, catalog) else null
                if (invocation != null) {
                    commandName = invocation.descriptor.name
                    val hasAttachments = image != null || file != null
                    if (hasAttachments && !invocation.descriptor.acceptsAttachments) {
                        onToast("/${invocation.descriptor.name} 不接受附件，请先移除附件")
                        return@launch
                    }
                    val result = executeCommandNow(invocation, image, file)
                    when {
                        result == null -> onToast("未知或格式不正确的指令：${invocation.canonicalLine}")
                        !result.ok -> onToast(result.text.ifBlank { "/${invocation.descriptor.name} 执行失败" })
                        else -> {
                            input = ""
                            pickedImage = null
                            pickedFile = null
                        }
                    }
                } else {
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
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (commandName != null) {
                    onToast("指令执行失败：${t.message ?: t.javaClass.simpleName}")
                } else {
                    error = "发送失败：${t.message ?: t.javaClass.simpleName}"
                }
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

    fun loadOlderNow() {
        val before = oldestSeq ?: return
        if (loadingOlder) return
        loadingOlder = true
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { JSONObject(activity.loadOlder(session.sessionId, before)) }
                val records = page.optJSONArray("records")
                val olderState = parseChatSnapshot(records, null).state()
                olderRows = (olderState.rows + olderRows).distinctBy { it.key }
                val newOldest = minRecordSeq(records)
                if (newOldest == null || newOldest >= before) {
                    hasMore = false
                } else {
                    oldestSeq = newOldest
                    hasMore = page.optBoolean("hasMore")
                }
                publishChat()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "加载更早失败：${t.message ?: t.javaClass.simpleName}"
            } finally {
                loadingOlder = false
            }
        }
    }

    fun copyText(label: String, text: String) {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText(label, text))
            onToast("已复制")
        }
    }

    fun forkSession() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { activity.forkSession(session.sessionId) }
                onToast("已创建分支会话")
                onSessionsRefresh()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onToast("分叉失败：${t.message ?: "未知错误"}")
            }
        }
    }

    val rows = chatState.rows
    val listEntries = remember(rows, turnTails) {
        buildList {
            rows.forEach { r ->
                add(ChatListEntry.RowEntry(r))
                turnTails[r.key]?.let { add(ChatListEntry.TailEntry(it)) }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        // ── 顶栏：抽屉 / 标题 / 后台任务 / 更多 / 右栏 ──────────────────
        Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MobIconButton(R.drawable.lucide_ic_panel_left, "打开侧边栏", onOpenDrawer, size = 36.dp, iconSize = 18.dp)
            Spacer(Modifier.width(2.dp))
            Text(title.ifBlank { "会话" }, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (chatState.backgroundJobs > 0) {
                Row(
                    Modifier.height(32.dp).clip(RoundedCornerShape(9.dp)).border(1.dp, p.borderL2, RoundedCornerShape(9.dp)).clickable(onClick = onOpenJobs).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.lucide_ic_terminal), "后台任务", tint = p.textSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(chatState.backgroundJobs.toString(), color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(2.dp))
            } else {
                MobIconButton(R.drawable.lucide_ic_list, "后台任务", onOpenJobs, tint = p.textSecondary, size = 36.dp, iconSize = 18.dp)
            }
            MobIconButton(R.drawable.lucide_ic_ellipsis, "更多操作", { menuOpen = true }, tint = p.textSecondary, size = 36.dp, iconSize = 18.dp)
            MobIconButton(R.drawable.lucide_ic_panel_right, "打开右侧边栏", onOpenRightPanel, tint = p.textSecondary, size = 36.dp, iconSize = 18.dp)
        }

        // ── 对话内容区（轨迹视图已按用户要求移除，不再保留空 tab 栏）──────
        Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (hasMore) {
                        item(key = "load-older") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    if (loadingOlder) "加载中…" else "加载更早",
                                    color = p.accent,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !loadingOlder, onClick = { loadOlderNow() }).padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    if (rows.isEmpty() && !running) {
                        item(key = "empty") {
                            Column(Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(painterResource(R.drawable.ic_dsh_whale), null, tint = p.textDimmed, modifier = Modifier.size(46.dp))
                                Spacer(Modifier.height(10.dp))
                                Text(status.ifBlank { "开始新对话" }, color = p.textCaption, fontSize = 12.sp)
                            }
                        }
                    }
                    items(listEntries, key = { it.key }) { entry ->
                        when (entry) {
                            is ChatListEntry.RowEntry -> {
                                val row = entry.row
                                when (row.kind) {
                                    ChatRowKind.TurnHeader -> ChatTurnHeaderReveal(row.turnClosed) { ChatTurnHeaderRow(row) }
                                    ChatRowKind.User -> ChatUserRow(activity, session.sessionId, row, onCopy = { copyText("消息", it) })
                                    ChatRowKind.Context -> ChatContextRow(row)
                                    ChatRowKind.Reasoning -> ChatReasoningRow(row)
                                    ChatRowKind.Tool -> ChatToolRootRow(activity, session.sessionId, row)
                                    ChatRowKind.Assistant -> ChatAssistantRow(activity, session.sessionId, row)
                                    ChatRowKind.Deliverables -> NativeDeliverablesSection(
                                        activity = activity,
                                        sessionId = session.sessionId,
                                        files = row.deliverables.map { it.path to it.description },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    )
                                    ChatRowKind.Command -> ChatCommandRow(row)
                                }
                            }
                            is ChatListEntry.TailEntry -> ChatTurnActionsRow(
                                tail = entry.tail,
                                onCopy = { copyText("消息", it) },
                                onBranch = { forkSession() },
                                onBranchUnavailable = { onToast("仅可从已完成轮次的最后一条消息分支") },
                                onFeedback = { onToast("消息反馈暂未接入") },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                            )
                        }
                    }
                    if (running) {
                        val previous = rows.lastOrNull { it.kind != ChatRowKind.TurnHeader }
                        val showDivider = previous != null && previous.kind != ChatRowKind.User
                        item(key = "running") { ChatRunningRow(startTime = chatState.runningTurnStart, showDivider = showDivider) }
                    }
                    item(key = "tail") { Spacer(Modifier.height(1.dp)) }
                }
                ChatToBottomButton(
                    listState = listState,
                    enabled = receivedSnapshot,
                    onClick = { jumpToBottomNow() },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 8.dp),
                )
        }

        // 错误/断线提示
        val banner = when {
            error != null -> error
            streamDown -> status.ifBlank { "会话流断开，正在自动重试…" }
            else -> null
        }
        if (banner != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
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
            if (commandPaletteVisible) {
                CommandPalettePanel(
                    commands = paletteCommands,
                    total = orderedCommands.size,
                    loaded = commandsLoaded,
                    loading = commandsLoading,
                    error = commandsError,
                    onPick = { pickCommand(it) },
                    onRetry = { loadCommands(refresh = true) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 4.dp),
                )
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 0.dp)) {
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
                    onVoice = { onToast("语音输入暂未支持") },
                    showModelBadge = false,
                    placeholder = "发消息或创建任务, / 调用指令",
                    showCommandsSection = true,
                    commands = orderedCommands,
                    commandsLoading = commandsLoading,
                    commandsError = commandsError,
                    onCommandPick = { pickCommand(it) },
                    onCommandsOpen = { loadCommands() },
                    onRetryCommands = { loadCommands(refresh = true) },
                )
            }
        }

        // ── 底部统计条（来自 snapshot projections）────────────────────────
        if (chatState.stats.hasContent) {
            ChatStatsBar(chatState.stats)
        }
    }

    // 会话菜单（ChatFadeDialog：打开淡入、关闭淡出后再卸载）
    ChatFadeDialog(visible = menuOpen, onDismissRequest = { menuOpen = false }) {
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
    ChatFadeDialog(visible = renameOpen, onDismissRequest = { renameOpen = false }) {
        RenameSessionContent(initial = title, onDismiss = { renameOpen = false }, onConfirm = { newTitle ->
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
    ChatFadeDialog(visible = archiveConfirm, onDismissRequest = { archiveConfirm = false }) {
        Box(Modifier.fillMaxSize().background(p.scrim).padding(24.dp), contentAlignment = Alignment.Center) {
            MobConfirmCard(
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
}

private fun ChatRow.turnClosedOr(closedTurns: Set<Int>): Boolean = turn in closedTurns

@Composable
private fun ChatTurnHeaderReveal(visible: Boolean, content: @Composable () -> Unit) {
    // 历史消息首次进入视口时不播放展开动画（避免滚动经过每个 Turn 头都展开一次）；
    // 只有本已组合的运行中 Turn 在关闭时 visible false→true 才淡入+展开。
    var firstComposition by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { firstComposition = false }
    AnimatedVisibility(
        visible = visible,
        enter = if (firstComposition) EnterTransition.None else fadeIn(tween(160)) + expandVertically(tween(160)),
        exit = fadeOut(tween(100)) + shrinkVertically(tween(120)),
    ) { content() }
}

// ── 动画辅助：web 同款 shimmer / 鲸尾图标 / 折叠时长 / IME 观察 ──────────

private val ChatFoldSpec = tween<androidx.compose.ui.unit.IntSize>(160, easing = FastOutSlowInEasing)

/** 独立观察 IME：逐帧 inset 变化只重组本函数；打开时立即贴底，高度稳定后再校正一次。 */
@Composable
private fun ChatImeScrollBridge(onOpen: () -> Unit, onSettle: () -> Unit) {
    val bottom = WindowInsets.ime.getBottom(LocalDensity.current)
    var lastBottom by remember { mutableIntStateOf(bottom) }
    val openState = rememberUpdatedState(onOpen)
    val settleState = rememberUpdatedState(onSettle)
    LaunchedEffect(bottom) {
        val opened = bottom > 0 && lastBottom == 0
        lastBottom = bottom
        if (opened) openState.value()
        if (bottom > 0) {
            delay(140)
            settleState.value()
        }
    }
}

/** web TextShimmer 的 Compose 版：整体文字颜色做一条斜向高光扫过（浅色加深/深色提亮，与 token 一致）。 */
@Composable
private fun rememberShimmerBrush(base: Color, highlight: Color): Brush {
    val transition = rememberInfiniteTransition(label = "text-shimmer")
    val x by transition.animateFloat(
        initialValue = -240f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1500, delayMillis = 300, easing = LinearEasing)),
        label = "shimmer-x",
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x, 0f),
        end = Offset(x + 300f, 0f),
    )
}

@Composable
private fun ShimmerText(
    text: String,
    base: Color,
    highlight: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val brush = rememberShimmerBrush(base, highlight)
    Text(
        text = text,
        style = TextStyle(brush = brush, fontSize = fontSize, lineHeight = lineHeight, fontWeight = fontWeight),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** web 运行中鲸尾图标（APNG 的静态轮廓 + 轻微呼吸动画）。 */
private const val WHALE_TAIL_PATH = "M8.844 13.742C8.967 12.328 8.45 10.4 8.45 9.65C8.45 8.94 8.88 8.43 9.6 8.43C11.285 8.43 12.106 8.281 12.685 8.104C13.71 7.791 14.585 6.768 15.055 5.945C15.137 5.803 14.99 5.641 14.829 5.671C13.829 5.86 12.828 5.376 11.827 4.978C10.659 4.514 9.491 4.707 8.935 4.876C8.805 4.915 8.658 4.819 8.636 4.686C8.468 3.643 7.405 2.615 5.498 2.238C4.54 2.048 3.748 1.574 3.347 1.202C3.252 1.113 3.088 1.125 3.03 1.242C2.628 2.059 2.168 3.82 5.248 6.115C5.82 6.494 6.31 6.785 6.574 7.637C6.72 8.104 6.157 9.168 6.061 9.368C5.157 11.27 5.089 12.19 4.926 13.742"

@Composable
private fun RunningWhaleTail(color: Color, modifier: Modifier = Modifier) {
    val path: Path = remember { PathParser().parsePathString(WHALE_TAIL_PATH).toPath() }
    val transition = rememberInfiniteTransition(label = "whale-tail")
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(460, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "whale-alpha",
    )
    Canvas(modifier) {
        val s = size.minDimension / 16f
        scale(s, s, pivot = Offset(8f, 8f)) {
            drawPath(path, color = color.copy(alpha = alpha))
        }
    }
}

// ── 顶栏/视图 tabs ──────────────────────────────────────────────────────

// ── 对话行 ─────────────────────────────────────────────────────────────

@Composable
private fun ChatTurnHeaderRow(row: ChatRow) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(
            turnHeaderLabel(row),
            color = p.textTertiary,
            fontSize = 14.sp,
            lineHeight = 24.sp,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
    }
}

@Composable
private fun ChatUserRow(activity: NativeClientActivity, sessionId: String, row: ChatRow, onCopy: (String) -> Unit) {
    val p = LocalDshPalette.current
    val hasAttachments = row.images.isNotEmpty() || row.files.isNotEmpty()
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), horizontalAlignment = Alignment.End) {
        Column(Modifier.fillMaxWidth(0.82f).widthIn(max = 525.dp), horizontalAlignment = Alignment.End) {
            if (hasAttachments) {
                ChatUserAttachments(
                    activity = activity,
                    sessionId = sessionId,
                    images = row.images,
                    files = row.files,
                    modifier = Modifier.padding(bottom = if (row.text.isNotBlank()) 8.dp else 0.dp),
                )
            }
            if (row.text.isNotBlank()) {
                Text(
                    row.text,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 24.sp,
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(p.userBubble).padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        if (row.text.isNotBlank() || hasAttachments) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val clock = formatMessageClock(row.time)
                if (clock.isNotBlank()) {
                    Text(clock, color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                }
                ChatCopyIconButton(text = row.text, onCopy = onCopy, size = 28.dp, iconSize = 14.dp)
            }
        }
    }
}

@Composable
private fun ChatContextRow(row: ChatRow) {
    val p = LocalDshPalette.current
    var expanded by remember(row.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = R.drawable.lucide_ic_context,
            title = "上下文注入",
            summary = row.contextSummary.ifBlank { row.contextSource },
            expanded = expanded,
            onClick = { expanded = !expanded },
        )
        if (expanded && row.contextBody.isNotBlank()) {
            Text(
                row.contextBody.take(6000),
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ChatReasoningRow(row: ChatRow) {
    val p = LocalDshPalette.current
    var expanded by remember(row.key) { mutableStateOf(false) }
    val summary = row.text.substringBefore('\n').replace("**", "").trim().take(240)
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = R.drawable.lucide_ic_think,
            title = "思考",
            summary = summary,
            expanded = expanded,
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            Text(
                row.text,
                color = p.textSecondary,
                fontSize = 13.sp,
                lineHeight = 21.sp,
                modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun ProcessRowHeader(
    iconRes: Int,
    title: String,
    summary: String,
    expanded: Boolean,
    onClick: () -> Unit,
    countSuffix: String = "",
    stateSuffix: String = "",
    stateColor: Color? = null,
    showChevron: Boolean = false,
    showSpinner: Boolean = false,
    titleShimmer: Boolean = false,
    summaryShimmer: Boolean = false,
    iconTint: Color? = null,
) {
    val p = LocalDshPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), null, tint = iconTint ?: p.textSecondary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(7.dp))
        if (titleShimmer) {
            ShimmerText(
                text = title,
                base = p.textSecondary,
                highlight = lerp(p.textSecondary, p.textPrimary, 0.45f),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, fill = false),
            )
        } else {
            Text(title, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        if (countSuffix.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(countSuffix, color = p.textTertiary, fontSize = 12.sp, lineHeight = 20.sp)
        }
        if (summary.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
            Spacer(Modifier.width(8.dp))
            if (summaryShimmer) {
                ShimmerText(
                    text = summary,
                    base = p.textTertiary,
                    highlight = lerp(p.textTertiary, p.textPrimary, 0.45f),
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Text(summary, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        if (stateSuffix.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(stateSuffix, color = stateColor ?: p.textTertiary, fontSize = 12.sp, lineHeight = 20.sp, maxLines = 1)
        }
        if (showSpinner) {
            Spacer(Modifier.width(6.dp))
            CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.size(11.dp))
        }
        if (showChevron) {
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(if (expanded) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down), null, tint = p.textTertiary, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun ChatToolRootRow(activity: NativeClientActivity, sessionId: String, row: ChatRow) {
    val p = LocalDshPalette.current
    val hasChildren = row.subCalls.isNotEmpty() || row.toolArgs.isNotBlank() || row.toolResult.isNotBlank() || row.toolImages.isNotEmpty()
    var expanded by remember(row.key) { mutableStateOf(true) }
    val iconRes = toolIconRes(row.toolName)
    val countSuffix = if (row.subCalls.size > 1) "×${row.subCalls.size}" else ""
    val stateSuffix = if (row.toolError) "失败" else ""
    val rootRunning = !row.toolDone && !row.toolError
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = iconRes,
            title = row.toolTitle.ifBlank { toolDisplayLabel(row.toolName) },
            summary = row.toolSummary,
            expanded = expanded,
            onClick = { if (hasChildren) expanded = !expanded },
            countSuffix = countSuffix,
            stateSuffix = stateSuffix,
            stateColor = if (row.toolError) p.error else p.textTertiary,
            showSpinner = rootRunning,
            titleShimmer = rootRunning,
            summaryShimmer = rootRunning,
            iconTint = if (row.toolError) p.error else p.textSecondary,
        )
        if (expanded && hasChildren) {
            Column(
                Modifier.fillMaxWidth().drawBehind {
                    val x = 22.dp.toPx()
                    drawLine(p.borderL3, Offset(x, 2.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 1.dp.toPx())
                }.padding(start = 34.dp, top = 1.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (row.toolArgs.isNotBlank()) {
                    ToolSourceCodeRow(row)
                }
                row.subCalls.forEach { sub ->
                    ToolSubCallRow(sub)
                }
                val showResultRow = row.toolResult.isNotBlank() || row.toolImages.isNotEmpty() || row.toolError
                if (showResultRow && (row.subCalls.isEmpty() || row.toolError)) {
                    ToolResultRow(activity, sessionId, row)
                }
            }
        }
    }
}

private fun toolIconRes(toolName: String): Int = when (toolName) {
    "bash", "shell", "run_command", "terminal_exec", "terminal_write", "run_code" -> R.drawable.lucide_ic_terminal
    "read", "read_file", "read_text", "list_dir" -> R.drawable.lucide_ic_browse
    "read_image" -> R.drawable.lucide_ic_file_image
    "write", "write_file", "edit", "edit_file", "apply_patch", "create_file" -> R.drawable.lucide_ic_pencil
    "search", "grep", "glob", "find", "search_files" -> R.drawable.lucide_ic_search
    "web_search", "web_fetch" -> R.drawable.lucide_ic_globe
    "todo_write" -> R.drawable.lucide_ic_list
    "ask_user_question", "ask_user_questions" -> R.drawable.lucide_ic_message_circle
    "subagent", "agent", "task" -> R.drawable.lucide_ic_users
    "job_run", "job_list", "job_kill" -> R.drawable.lucide_ic_list
    else -> R.drawable.lucide_ic_wrench
}

@Composable
private fun ToolSourceCodeRow(row: ChatRow) {
    val p = LocalDshPalette.current
    var expanded by remember("${row.key}:code") { mutableStateOf(false) }
    val source = if (row.toolName == "run_code") {
        toolArgsObject(row.toolArgs)?.optString("code").orEmpty().ifBlank { row.toolArgs }
    } else {
        prettyJson(row.toolArgs)
    }
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_code), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            Text("源代码", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1)
        }
        if (expanded && source.isNotBlank()) {
            Text(
                source.take(8000),
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ToolSubCallRow(sub: ChatSubCall) {
    val p = LocalDshPalette.current
    var expanded by remember("sub:${sub.callId}") { mutableStateOf(false) }
    val label = toolActivityLabel(sub.name) ?: toolDisplayLabel(sub.name)
    val summary = subCallSummary(sub.name, sub.argsJson).ifBlank { compactPreview(sub.argsJson, 80) }
    val detailText = buildString {
        val args = prettyJson(sub.argsJson)
        if (args.isNotBlank()) append(args)
        if (sub.result.isNotBlank()) {
            if (isNotEmpty()) append("\n\n")
            append(sub.result)
        }
    }.take(8000)
    val subRunning = !sub.done && !sub.isError
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(8.dp)).clickable { if (detailText.isNotBlank()) expanded = !expanded }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(toolIconRes(sub.name)), null, tint = if (sub.isError) p.error else p.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            if (subRunning) {
                ShimmerText(
                    text = label,
                    base = p.textSecondary,
                    highlight = lerp(p.textSecondary, p.textPrimary, 0.45f),
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            } else {
                Text(label, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1)
            }
            if (summary.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
                Spacer(Modifier.width(8.dp))
                if (subRunning) {
                    ShimmerText(
                        text = summary,
                        base = p.textTertiary,
                        highlight = lerp(p.textTertiary, p.textPrimary, 0.45f),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(summary, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            when {
                sub.isError -> Text("失败", color = p.error, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                !sub.done -> CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.padding(start = 6.dp).size(11.dp))
            }
        }
        if (expanded && detailText.isNotBlank()) {
            Text(
                detailText,
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ToolResultRow(activity: NativeClientActivity, sessionId: String, row: ChatRow) {
    val p = LocalDshPalette.current
    var expanded by remember("${row.key}:result") { mutableStateOf(false) }
    val isRead = row.toolName.startsWith("read")
    val summary = if (isRead) {
        describeToolArgs(row.toolName, row.toolArgs).ifBlank { toolFirstLine(row.toolResult, 100) }
    } else {
        toolFirstLine(row.toolResult, 100)
    }
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(8.dp)).clickable { if (row.toolResult.isNotBlank()) expanded = !expanded }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(if (isRead) R.drawable.lucide_ic_browse else R.drawable.lucide_ic_file_text), null, tint = if (row.toolError) p.error else p.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            Text(if (isRead) "读取" else "结果", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1)
            if (summary.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
                Spacer(Modifier.width(8.dp))
                Text(summary, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        if (expanded && row.toolResult.isNotBlank()) {
            Text(
                row.toolResult.take(8000),
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        row.toolImages.forEach { ref ->
            MobileAttachmentImage(activity, sessionId, ref, Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun ChatAssistantRow(activity: NativeClientActivity, sessionId: String, row: ChatRow) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        if (row.text.isNotBlank()) MobileMarkdown(row.text)
        if (row.images.isNotEmpty()) {
            ChatImageGallery(
                activity = activity,
                sessionId = sessionId,
                images = row.images,
                alignEnd = false,
                modifier = Modifier.padding(top = if (row.text.isNotBlank()) 8.dp else 0.dp),
            )
        }
    }
}

@Composable
private fun ChatRunningRow(startTime: Long, showDivider: Boolean) {
    val p = LocalDshPalette.current
    // 计时状态只放在本行内，避免整个会话页每秒重组。
    var now by remember(startTime) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startTime) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val label = if (startTime > 0L) {
        val elapsed = max(1000L, now - startTime)
        "深度求索中，用时 ${formatRunDuration(elapsed)} …"
    } else {
        "深度求索中…"
    }
    // 与 Turn 尾操作行同高（28dp + 上下 8/2dp），Turn 结束时互换不跳高；分隔线画在顶部 padding 内，不占高度。
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp).drawBehind {
            if (showDivider) {
                drawLine(p.runningDivider, Offset(0f, 4.dp.toPx()), Offset(size.width, 4.dp.toPx()), strokeWidth = 0.5.dp.toPx())
            }
        },
    ) {
        AnimatedVisibility(
            visible = true,
            enter = fadeIn(tween(140)) + slideInVertically(tween(140)) { it / 3 },
        ) {
            Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                RunningWhaleTail(color = p.deepDiveText, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                ShimmerText(
                    text = label,
                    base = p.deepDiveText,
                    highlight = p.deepDiveShimmer,
                    fontSize = 12.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun CommandPalettePanel(
    commands: List<NativeCommandDescriptor>,
    total: Int,
    loaded: Boolean,
    loading: Boolean,
    error: String?,
    onPick: (NativeCommandDescriptor) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape).padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("指令", color = p.textTertiary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.size(12.dp))
        }
        when {
            total == 0 && error != null -> Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("指令加载失败：$error", color = p.error, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                MobChip("重试", onClick = onRetry, enabled = !loading)
            }
            total == 0 -> Text(if (loading || !loaded) "正在加载指令…" else "当前会话没有可用指令", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            commands.isEmpty() -> Text("无匹配指令，发送将作为普通消息", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            else -> Column(Modifier.heightIn(max = 232.dp).verticalScroll(rememberScrollState())) {
                commands.forEach { cmd -> CommandPaletteRow(cmd, onClick = { onPick(cmd) }) }
            }
        }
        if (total > 0 && error != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("指令列表可能不是最新：$error", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                MobChip("刷新", onClick = onRetry, enabled = !loading)
            }
        }
    }
}

@Composable
private fun CommandPaletteRow(cmd: NativeCommandDescriptor, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(face.iconRes), null, tint = p.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(face.label, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                if (cmd.inputHint != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(cmd.inputHint, color = p.textCaption, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
            }
            Text(face.description, color = p.textTertiary, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (cmd.inputHint != null) {
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(R.drawable.lucide_ic_chevron_right), null, tint = p.textCaption, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun ChatCommandRow(row: ChatRow) {
    val p = LocalDshPalette.current
    val face = chatCommandFace(row.commandName)
    var expanded by remember(row.key) { mutableStateOf(false) }
    val hasDetail = row.commandArgs.isNotBlank() || row.commandText.isNotBlank()
    Column(
        Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = hasDetail) { expanded = !expanded }
            .padding(vertical = 3.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(face.iconRes),
                null,
                tint = when {
                    !row.commandDone -> p.accent
                    !row.commandOk -> p.error
                    else -> p.textSecondary
                },
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text("/${face.label}", color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (row.commandArgs.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
                Spacer(Modifier.width(8.dp))
                Text(row.commandArgs, color = p.textTertiary, fontSize = 12.5.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(6.dp))
            when {
                !row.commandDone -> CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.size(11.dp))
                !row.commandOk -> Text("失败", color = p.error, fontSize = 11.5.sp, maxLines = 1)
                else -> Text("完成", color = p.textTertiary, fontSize = 11.5.sp, maxLines = 1)
            }
        }
        if (!row.commandDone) {
            Text("执行中…", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 2.dp))
        }
        if (row.commandText.isNotBlank()) {
            Text(
                row.commandText,
                color = if (row.commandOk) p.textSecondary else p.error,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = if (expanded) 12 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 2.dp),
            )
        }
        if (expanded && row.commandArgs.isNotBlank()) {
            Text(
                row.commandArgs,
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp).clip(RoundedCornerShape(8.dp)).background(p.selector).padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ChatStatsBar(stats: ChatStats) {
    val p = LocalDshPalette.current
    val tiny = 10.5.sp
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_gauge), null, tint = p.textTertiary, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(3.dp))
            val tps = stats.tokensPerSecond
            Text(
                buildString {
                    append("${stats.turns} 轮 ${stats.steps} 步")
                    if (tps != null) append(" · $tps tok/s")
                },
                color = p.textTertiary,
                fontSize = tiny,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_database), null, tint = p.textTertiary, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(3.dp))
            val cache = stats.cacheHitPercent
            Text(
                buildString {
                    append("${stats.totalLabel} tok")
                    if (cache != null) append(" · 缓存命中 $cache%")
                },
                color = p.textTertiary,
                fontSize = tiny,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val ctx = stats.contextPercent
        if (ctx != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pct = (ctx / 100f).coerceIn(0f, 1f)
                Canvas(Modifier.size(11.dp)) {
                    val stroke = 1.6.dp.toPx()
                    val r = (size.minDimension - stroke) / 2f
                    drawCircle(color = p.borderL3, radius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke))
                    if (pct > 0f) {
                        drawArc(
                            color = p.accent,
                            startAngle = -90f,
                            sweepAngle = 360f * pct,
                            useCenter = false,
                            topLeft = Offset((size.width - 2f * r) / 2f, (size.height - 2f * r) / 2f),
                            size = androidx.compose.ui.geometry.Size(2f * r, 2f * r),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                        )
                    }
                }
                Spacer(Modifier.width(3.dp))
                Text("$ctx%", color = p.textTertiary, fontSize = tiny, maxLines = 1)
            }
        }
    }
}

private fun prettyJson(raw: String): String {
    if (raw.isBlank()) return ""
    return runCatching {
        val obj = JSONObject(raw)
        val out = StringBuilder()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            if (out.isNotEmpty()) out.append("\n")
            when (value) {
                is String -> out.append(key).append(": ").append(value)
                is JSONObject, is JSONArray -> out.append(key).append(": ").append(value.toString())
                else -> out.append(key).append(": ").append(value?.toString().orEmpty())
            }
        }
        out.toString()
    }.getOrDefault(raw)
}

// ── 菜单 / 重命名对话框 ────────────────────────────────────────────────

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
private fun RenameSessionContent(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val p = LocalDshPalette.current
    var value by remember { mutableStateOf(initial) }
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

