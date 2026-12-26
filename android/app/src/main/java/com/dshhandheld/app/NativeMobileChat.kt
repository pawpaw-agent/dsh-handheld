package com.dshhandheld.app

import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import com.dshhandheld.diag.DiagLog
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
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
    onSessionForked: (String) -> Unit = {},
    onOpenSessionReference: ((String) -> Unit)? = null,
    busyEnter: String = "queue",
    programCallsOpen: Boolean = false,
    settledReasoningPreview: Boolean = true,
    showCodeDiff: Boolean = true,
    subagentParentTitle: String = "",
    onOpenSubagentParent: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var readAloudEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var readAloudReady by remember { mutableStateOf(false) }
    var readAloudLanguageOk by remember { mutableStateOf(true) }
    var readingAloudKey by remember { mutableStateOf<String?>(null) }
    var readingAloudFinalId by remember { mutableStateOf<String?>(null) }
    val readAloudHandler = remember { Handler(Looper.getMainLooper()) }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val readAloudFocusRequest = remember {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    readAloudHandler.post {
                        runCatching { readAloudEngine?.stop() }
                        readingAloudKey = null
                        readingAloudFinalId = null
                    }
                }
            }
            .build()
    }
    DisposableEffect(context) {
        var engineRef: TextToSpeech? = null
        val engine = TextToSpeech(context.applicationContext) { status ->
            readAloudHandler.post {
                if (readAloudEngine === engineRef) readAloudReady = status == TextToSpeech.SUCCESS
            }
        }
        engineRef = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                readAloudHandler.post {
                    if (readingAloudFinalId == utteranceId) {
                        readingAloudKey = null
                        readingAloudFinalId = null
                        audioManager?.abandonAudioFocusRequest(readAloudFocusRequest)
                    }
                }
            }
            override fun onError(utteranceId: String?) {
                readAloudHandler.post {
                    val active = readingAloudKey
                    if (active != null && utteranceId != null && utteranceId.startsWith(active + "#")) {
                        runCatching { readAloudEngine?.stop() }
                        readingAloudKey = null
                        readingAloudFinalId = null
                        audioManager?.abandonAudioFocusRequest(readAloudFocusRequest)
                    }
                }
            }
        })
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        }
        readAloudEngine = engine
        onDispose {
            runCatching { audioManager?.abandonAudioFocusRequest(readAloudFocusRequest) }
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
            engineRef = null
            readAloudEngine = null
            readAloudReady = false
            readingAloudKey = null
            readingAloudFinalId = null
        }
    }
    LaunchedEffect(readAloudReady, readAloudEngine) {
        if (!readAloudReady) return@LaunchedEffect
        val engine = readAloudEngine ?: return@LaunchedEffect
        val candidates = listOf(java.util.Locale.getDefault(), java.util.Locale.SIMPLIFIED_CHINESE, java.util.Locale.US).distinct()
        var languageOk = false
        for (locale in candidates) {
            val result = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                languageOk = true
                break
            }
        }
        readAloudLanguageOk = languageOk
        engine.setSpeechRate(1.05f)
    }
    val listState = rememberLazyListState()
    var title by remember(session.sessionId) { mutableStateOf(session.title) }
    // 手机与 web 同步：全局 api-session/added 刷新会话摘要后，当前会话标题/状态也要跟上。
    LaunchedEffect(session.title) {
        if (session.title.isNotBlank() && title != session.title) title = session.title
    }
    var feedbackItems by remember(session.sessionId) { mutableStateOf<Map<String, NativeMessageFeedbackItem>>(emptyMap()) }
    var feedbackTarget by remember(session.sessionId) { mutableStateOf<NativeFeedbackTarget?>(null) }
    var feedbackReloadKey by remember(session.sessionId) { mutableIntStateOf(0) }
    var acc by remember(session.sessionId) { mutableStateOf<ChatAccumulator?>(null) }
    var olderRows by remember(session.sessionId) { mutableStateOf<List<ChatRow>>(emptyList()) }
    var chatState by remember(session.sessionId) { mutableStateOf(ChatState()) }
    var error by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var status by remember(session.sessionId) { mutableStateOf("正在连接会话流…") }
    var running by remember(session.sessionId) { mutableStateOf(session.running) }
    var goal by remember(session.sessionId) { mutableStateOf<NativeGoalView?>(null) }
    var goalError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var goalActionBusy by remember(session.sessionId) { mutableStateOf(false) }
    var goalEditOpen by remember(session.sessionId) { mutableStateOf(false) }
    var goalDraft by remember(session.sessionId) { mutableStateOf("") }
    var goalEditMaxRounds by remember(session.sessionId) { mutableStateOf("") }
    var goalEditError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var goalCreateOpen by remember(session.sessionId) { mutableStateOf(false) }
    var goalCreateDraft by remember(session.sessionId) { mutableStateOf("") }
    var goalCreateMaxRounds by remember(session.sessionId) { mutableStateOf("") }
    var goalCreateError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var goalCompleteConfirm by remember(session.sessionId) { mutableStateOf(false) }
    var goalReloadKey by remember(session.sessionId) { mutableIntStateOf(0) }
    // 与 Web 端一致：除 follow 流内的 turn/start|end 外，也消费 App 级 api-session/status，
    // 这样即使当前 follow 流重连/漏事件，手机上的运行中指示也能跟 Host/Web 对齐。
    LaunchedEffect(session.sessionId, activity, feedbackReloadKey) {
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.messageFeedbackList(session.sessionId) }.getOrNull()
        }
        val items = raw?.let(::parseMessageFeedbackList)
        if (items != null) feedbackItems = items.associateBy { it.messageId }
    }

    // 其他端修改消息反馈时同步更新本地评级/版本；5s 轮询并在响应期间有本地变更时丢弃陈旧结果。
    LaunchedEffect(session.sessionId, activity.clientGeneration) {
        while (isActive) {
            delay(5_000)
            if (feedbackTarget != null) continue
            val startedReloadKey = feedbackReloadKey
            val startedItems = feedbackItems
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.messageFeedbackList(session.sessionId) }.getOrNull()
            } ?: continue
            val parsed = parseMessageFeedbackList(raw) ?: continue
            if (feedbackReloadKey != startedReloadKey || feedbackItems != startedItems || feedbackTarget != null) continue
            val next = parsed.associateBy { it.messageId }
            if (next != feedbackItems) feedbackItems = next
        }
    }

    val hostSessionEvents = remember(activity) { (activity.application as? DshApp)?.hostSessionEvents }
    LaunchedEffect(hostSessionEvents, session.sessionId) {
        hostSessionEvents?.collect { event ->
            if (event.name == "api-session/status" && event.args.length() >= 2 && event.args.optString(0) == session.sessionId) {
                val nextRunning = event.args.optBoolean(1, running)
                if (nextRunning != running) {
                    running = nextRunning
                    // 运行中状态切换时刷新目标（对齐 Web：running-state reset 时重读 goals/get）。
                    goalReloadKey++
                }
            }
            // 事件流重连（events/ready）后重新读取反馈列表与目标，对齐 Web 的 connection/reset resync。
            if (event.name == "events/ready") {
                feedbackReloadKey++
                goalReloadKey++
            }
        }
    }

    // 读取当前会话目标（goals/get 同时带回进程本地 activation）；命令/工具轮次切换、重连与操作后刷新。
    LaunchedEffect(session.sessionId, running, goalReloadKey, activity.clientGeneration) {
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.goalGet(session.sessionId) }.getOrNull()
        }
        val outcome = raw?.let(::parseGoalGetEnvelope)
        if (outcome?.ok == true) {
            goal = outcome.goal
            if (outcome.goal == null) goalError = null
        }
    }

    LaunchedEffect(session.sessionId, activity.clientGeneration) {
        while (isActive) {
            delay(5_000)
            if (goalActionBusy) continue
            val startedReloadKey = goalReloadKey
            val startedGoal = goal
            val raw = withContext(Dispatchers.IO) {
                runCatching { activity.goalGet(session.sessionId) }.getOrNull()
            } ?: continue
            val outcome = parseGoalGetEnvelope(raw)
            if (!outcome.ok) continue
            if (goalActionBusy || goalReloadKey != startedReloadKey || goal != startedGoal) continue
            val remote = outcome.goal
            if (remote != goal) {
                goal = remote
                if (remote == null) goalError = null
            }
        }
    }

    LaunchedEffect(goal?.id) {
        goalEditOpen = false
        goalEditError = null
        goalError = null
    }
    fun submitGoalEdit() {
        val current = goal ?: return
        val objective = goalDraft.trim()
        if (objective.isEmpty() || goalActionBusy) return
        val roundsText = goalEditMaxRounds.trim()
        val roundsValidation = goalMaxRoundsInputError(roundsText)
        if (roundsValidation != null) {
            goalEditError = roundsValidation
            return
        }
        val rounds = parseGoalMaxRoundsInput(roundsText)?.takeIf { it != current.maxGoalRounds }
        goalActionBusy = true
        goalEditError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    activity.goalEdit(session.sessionId, current.id, current.revision, objective, rounds)
                }
                val outcome = parseGoalMutationEnvelope(raw)
                if (outcome.ok) {
                    outcome.goal?.let { goal = it }
                    goalEditOpen = false
                    goalEditError = null
                    goalReloadKey++
                } else {
                    goalEditError = goalErrorMessage(outcome.errorCode, outcome.errorMessage)
                    if (outcome.errorCode.orEmpty().uppercase().contains("STALE") ||
                        outcome.errorCode.orEmpty().uppercase().contains("NOT_FOUND") ||
                        outcome.errorMessage.orEmpty().contains("no current goal")
                    ) goalReloadKey++
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                goalEditError = goalErrorMessage(null, t.message)
            } finally {
                goalActionBusy = false
            }
        }
    }

    fun submitGoalCreate() {
        val objective = goalCreateDraft.trim()
        if (objective.isEmpty() || goalActionBusy) return
        val roundsText = goalCreateMaxRounds.trim()
        val roundsValidation = goalMaxRoundsInputError(roundsText)
        if (roundsValidation != null) {
            goalCreateError = roundsValidation
            return
        }
        val rounds = parseGoalMaxRoundsInput(roundsText)
        goalActionBusy = true
        goalCreateError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    activity.goalCreate(session.sessionId, objective, rounds)
                }
                val outcome = parseGoalMutationEnvelope(raw)
                if (outcome.ok) {
                    goalCreateOpen = false
                    goalCreateError = null
                    goalReloadKey++
                    onToast("目标已创建")
                } else {
                    goalCreateError = goalErrorMessage(outcome.errorCode, outcome.errorMessage)
                    val upper = outcome.errorCode.orEmpty().uppercase()
                    if (upper.contains("ALREADY_EXISTS") || upper.contains("STALE") ||
                        upper.contains("NOT_FOUND") || outcome.errorMessage.orEmpty().contains("no current goal")
                    ) goalReloadKey++
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                goalCreateError = goalErrorMessage(null, t.message)
            } finally {
                goalActionBusy = false
            }
        }
    }

    fun performGoalAction(action: String) {
        val current = goal ?: return
        if (goalActionBusy) return
        goalActionBusy = true
        goalError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    when (action) {
                        "pause" -> activity.goalPause(session.sessionId, current.id, current.revision)
                        "resume" -> activity.goalResume(session.sessionId, current.id, current.revision)
                        "complete" -> activity.goalComplete(session.sessionId, current.id, current.revision)
                        "clear" -> activity.goalClear(session.sessionId, current.id, current.revision)
                        else -> ""
                    }
                }
                val outcome = parseGoalMutationEnvelope(raw)
                if (outcome.ok) {
                    if (action == "clear") goal = null else outcome.goal?.let { goal = it }
                    goalEditOpen = false
                    if (action == "complete") {
                        goalCompleteConfirm = false
                        onToast("目标已完成")
                    }
                    goalReloadKey++
                } else {
                    goalError = goalErrorMessage(outcome.errorCode, outcome.errorMessage)
                    if (outcome.errorCode.orEmpty().uppercase().contains("STALE") ||
                        outcome.errorCode.orEmpty().uppercase().contains("NOT_FOUND") ||
                        outcome.errorMessage.orEmpty().contains("no current goal")
                    ) goalReloadKey++
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                goalError = goalErrorMessage(null, t.message)
            } finally {
                goalActionBusy = false
            }
        }
    }

    var eventsClientId by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var pending by remember(session.sessionId) { mutableStateOf<List<NativeInteraction>>(emptyList()) }
    // 与 Web 一致：点击已记录的同一评级即撤回；其他情况打开反馈弹窗（切换评级会替换当前项）。
    fun handleMessageFeedback(messageId: String, rating: String) {
        if (messageId.isBlank()) {
            onToast("这条消息不支持反馈")
            return
        }
        val current = feedbackItems[messageId]
        if (current?.rating == rating) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching { activity.messageFeedbackDelete(session.sessionId, messageId, current.version) }.getOrNull()
                }
                if (raw == null) {
                    onToast("反馈保存失败")
                    return@launch
                }
                val result = parseMessageFeedbackDelete(raw)
                if (result.ok) {
                    feedbackItems = feedbackItems - messageId
                    onToast("已取消标记")
                } else {
                    if (result.errorCode == "version-conflict") {
                        val latest = result.current
                        feedbackItems = if (latest != null) feedbackItems + (messageId to latest) else feedbackItems - messageId
                    }
                    onToast(feedbackErrorMessage(result.errorCode))
                }
            }
        } else {
            feedbackTarget = NativeFeedbackTarget(messageId, rating)
        }
    }

    var hasMore by remember(session.sessionId) { mutableStateOf(false) }
    var oldestSeq by remember(session.sessionId) { mutableStateOf<Long?>(null) }
    var loadingOlder by remember(session.sessionId) { mutableStateOf(false) }
    var streamRetry by remember(session.sessionId) { mutableIntStateOf(0) }
    var streamDown by remember(session.sessionId) { mutableStateOf(false) }
    var busyEnterMode by remember(session.sessionId) { mutableStateOf(normalizeBusyEnter(busyEnter)) }
    var queueBusyId by remember(session.sessionId) { mutableStateOf<String?>(null) }
    // 流式 chunk 可能 60+/s：只更新模型，UI 发布合并到 ~30fps，避免逐 token 重组/滚动抖动。
    val streamPublishSignal = remember(session.sessionId) { MutableStateFlow(0L) }
    // 流式贴底意图（sticky）：只在用户主动上翻时脱离，避免新内容增高/等待 scrollBy 补帧的短暂非贴底被误判。
    var streamStickToBottom by remember(session.sessionId) { mutableStateOf(true) }
    // 程序化滚动（流式跟随/回到底部）期间不把瞬时非贴底当成用户上翻。
    val programmaticScroll = remember(session.sessionId) { booleanArrayOf(false) }
    // 用户手指拖动中：即使恰逢程序化跟随窗口，也必须让上翻意图生效。
    val userDragging = remember(session.sessionId) { booleanArrayOf(false) }
    val composerDrafts = remember(activity) { NativeComposerDraftStore(activity.applicationContext) }
    var input by remember(session.sessionId) { mutableStateOf(composerDrafts.load(session.sessionId)) }
    fun updateInput(value: String) {
        input = value
        composerDrafts.save(session.sessionId, value)
    }
    val voiceInput = rememberVoiceInput(
        onTranscript = { spoken -> updateInput(voiceTranscriptText(input, spoken)) },
        onError = { onToast(it) },
    )
    var pickedImage by remember(session.sessionId) { mutableStateOf<NativePickedImage?>(null) }
    var pickedFile by remember(session.sessionId) { mutableStateOf<NativePickedFile?>(null) }
    var sending by remember(session.sessionId) { mutableStateOf(false) }
    var answerBusy by remember(session.sessionId) { mutableStateOf(false) }
    var menuOpen by remember(session.sessionId) { mutableStateOf(false) }
    var sessionExportBusy by remember(session.sessionId) { mutableStateOf(false) }
    var renameOpen by remember(session.sessionId) { mutableStateOf(false) }
    var archiveConfirm by remember(session.sessionId) { mutableStateOf(false) }
    var receivedSnapshot by remember(session.sessionId) { mutableStateOf(false) }
    var hostHome by remember(session.sessionId) { mutableStateOf("") }
    var cotTranslation by remember(session.sessionId) { mutableStateOf<NativeCotTranslationConfig?>(null) }
    var toolPreviewPath by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var markdownLightbox by remember(session.sessionId) { mutableStateOf<MarkdownLightboxImage?>(null) }
    val sessionCwd = session.workingDirectory.ifBlank { session.cwd }
    val markdownImageContext = remember(activity, session.sessionId, sessionCwd, hostHome) {
        MarkdownImageContext(
            activity = activity,
            sessionId = session.sessionId,
            cwd = sessionCwd,
            home = hostHome,
            onOpenImage = { bitmap, alt -> markdownLightbox = MarkdownLightboxImage(bitmap, alt) },
        )
    }
    var commandCatalog by remember(session.sessionId) { mutableStateOf<List<NativeCommandDescriptor>>(emptyList()) }
    var commandsLoaded by remember(session.sessionId) { mutableStateOf(false) }
    var commandsLoading by remember(session.sessionId) { mutableStateOf(false) }
    var commandsError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var mentionResults by remember(session.sessionId) { mutableStateOf<List<FileMentionCandidate>>(emptyList()) }
    var sessionMentionResults by remember(session.sessionId) { mutableStateOf<List<SessionMentionCandidate>>(emptyList()) }
    var mentionLoading by remember(session.sessionId) { mutableStateOf(false) }
    var mentionError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var forceScrollTick by remember(session.sessionId) { mutableIntStateOf(0) }
    var handledForceTick by remember(session.sessionId) { mutableIntStateOf(0) }
    val  turnTails = remember(chatState.rows) { deriveTurnTails(chatState.rows) }
    val (pickImage, pickFile, takePhoto) = rememberMobileAttachmentPickers(activity, scope, onError = { error = it }, onImage = { pickedImage = it }, onFile = { pickedFile = it })

    // 列表尾部 spacer 可见 ≈ 已贴底（大 Markdown 行内部滚动时 tail 不可见，不会误判）。
    fun chatAtBottom(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        return info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1
    }

    // LazyColumn 尾部 spacer 索引：load-older + empty + rows + turn 尾操作行 + streaming + pending + running + tail。
    fun chatTailIndex(): Int {
        val streamCount = streamingChatRows(chatState.streaming).size
        val empty = chatState.rows.isEmpty() && streamCount == 0 && chatState.pendingSteering.isEmpty() && !running
        return (if (hasMore) 1 else 0) + (if (empty) 1 else 0) + chatState.rows.size + turnTails.size +
            streamCount + chatState.pendingSteering.size + (if (running) 1 else 0)
    }

    fun publishChat() {
        val current = acc?.state() ?: ChatState()
        val rows = if (olderRows.isEmpty()) current.rows else (olderRows + current.rows).distinctBy { it.key }
        chatState = current.copy(rows = rows)
    }

    /** 发送/队列操作后拉一次 inbox projection 对账（follow 流事件仍是主通道，失败不影响）。 */
    suspend fun refreshInbox() {
        val inbox = withContext(Dispatchers.IO) {
            runCatching { activity.loadSessionInbox(session.sessionId) }.getOrNull()
        }
        val activeAcc = acc ?: return
        if (inbox != null) {
            activeAcc.replaceInbox(inbox)
            publishChat()
        }
    }

    /** 更新一条排队消息：edit/remove/steer（session/updateQueue），成功后刷新 inbox 对账。 */
    fun queueUpdate(itemId: String, action: JSONObject, failure: String, onDone: (Boolean) -> Unit = {}) {
        if (queueBusyId != null) return
        queueBusyId = itemId
        DiagLog.i("DshHandheld", "queueUpdate: kind=" + action.optString("kind") + " item=" + itemId.take(8))
        scope.launch {
            var ok = false
            try {
                withContext(Dispatchers.IO) { activity.updateQueueItem(session.sessionId, itemId, action.toString()) }
                ok = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = t.message.orEmpty()
                val benign = action.optString("kind") == "steer" &&
                    (msg.contains("session/steer-unavailable") || msg.contains("session/queue-item-not-found"))
                if (!benign) {
                    onToast(failure)
                    DiagLog.w("DshHandheld", "queueUpdate 失败：kind=" + action.optString("kind") + " err=" + msg.take(120))
                }
            } finally {
                queueBusyId = null
            }
            runCatching { refreshInbox() }
            onDone(ok)
        }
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
    val mentionToken = remember(input) { activeFileMention(input) }
    val orderedCommands = remember(commandCatalog) { orderedCommandDescriptors(commandCatalog) }
    val paletteCommands = if (slashQuery != null) {
        orderedCommands.filter { cmd ->
            slashQuery.isEmpty() || run {
                val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
                listOf(cmd.name, face.label, face.token, cmd.description).any { it.contains(slashQuery, ignoreCase = true) }
            }
        }
    } else emptyList()

    LaunchedEffect(busyEnter) { busyEnterMode = normalizeBusyEnter(busyEnter) }
    LaunchedEffect(session.sessionId, activity.clientGeneration) {
        busyEnterMode = withContext(Dispatchers.IO) { runCatching { activity.loadBusyEnterMode() }.getOrNull() } ?: busyEnterMode
    }

    // 思考过程机器翻译：Host 已启用 cot-translation 时读取已接受的服务/语言/分片上限；未启用则隐藏工具栏。
    LaunchedEffect(session.sessionId, activity.clientGeneration, receivedSnapshot) {
        cotTranslation = withContext(Dispatchers.IO) {
            runCatching { activity.cotTranslationLimits() }.getOrNull()
        }
    }

    // 输入以 / 开头时自动加载目录；面板展开/收起时保持对话底部不被遮挡。
    LaunchedEffect(receivedSnapshot) {
        if (receivedSnapshot && !commandsLoaded && !commandsLoading) loadCommands()
    }
    LaunchedEffect(commandPaletteVisible) {
        if (commandPaletteVisible && !commandsLoaded && !commandsLoading) loadCommands()
        forceScrollTick++
    }

    // ── follow 流 ──────────────────────────────────────────────────────
    LaunchedEffect(session.sessionId, session.parentSessionId, streamRetry, activity.clientGeneration) {
        error = null
        status = "正在连接会话流…"
        var stream: DshStream? = null
        try {
            val initialState = withContext(Dispatchers.IO) { runCatching { activity.sessionRunning(session.sessionId) }.getOrNull() }
            if (initialState != null) running = initialState
            stream = withContext(Dispatchers.IO) { activity.openFollow(session.sessionId, session.parentSessionId) }
            status = "已连接会话流"
            error = null
            var lastSeq = 0L
            followLoop@ while (isActive) {
                val event = withContext(Dispatchers.IO) { stream.next(500) }
                if (event is DshStreamEvent.Timeout) continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        when (frame.optString("type")) {
                            "snapshot" -> {
                                val records = frame.optJSONArray("records")
                                // 打开会话（首次 snapshot）无条件滚到底部；重连 snapshot 仅在用户原本贴底时才跟随。
                                val wasNearBottom = chatAtBottom()
                                val firstSnapshot = !receivedSnapshot
                                streamStickToBottom = firstSnapshot || wasNearBottom || streamStickToBottom
                                receivedSnapshot = true
                                if (firstSnapshot || wasNearBottom) forceScrollTick++
                                val nextAcc = parseChatSnapshot(records, frame.optJSONObject("projections"))
                                nextAcc.applyAssistantBaseline(frame.optJSONObject("assistantStream"))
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
                                    activeAcc.applyProjections(frame.optJSONObject("projections"))
                                    if (shouldFollow) streamStickToBottom = true
                                    publishChat()
                                    if (shouldFollow) forceScrollTick++
                                    when (raw.optString("type")) {
                                        "turn/start" -> running = true
                                        "turn/end" -> running = false
                                    }
                                    titleFromRecord(frame)?.let { title = it }
                                }
                            }
                            "assistant-stream" -> {
                                val inner = frame.optJSONObject("frame") ?: continue
                                val activeAcc = acc ?: ChatAccumulator().also { acc = it }
                                val needsRebaseline = activeAcc.applyAssistantFrame(inner)
                                if (needsRebaseline) {
                                    DiagLog.w("DshHandheld", "assistant-stream 帧序不连续，重开 follow 取 snapshot baseline")
                                    status = "流式帧不连续，正在重新同步…"
                                    streamRetry++
                                    break@followLoop
                                }
                                val frameType = inner.optString("type")
                                if (frameType == "start" || frameType == "chunk") running = true
                                if (frameType == "chunk") {
                                    // 合并发布：由下方 collector 在 ~40ms 节奏内刷新，并轻量贴底（不再走 forceScrollTick 的跳尾）。
                                    streamPublishSignal.value += 1
                                } else {
                                    publishChat()
                                }
                            }
                        }
                    }
                    is DshStreamEvent.Error -> {
                        DiagLog.w("DshHandheld", "follow 流错误：${event.code}: ${event.message}")
                        error = "会话流错误：${event.code}: ${event.message}"
                        status = "会话流断开，正在自动重试…"
                        streamDown = true
                        break
                    }
                    DshStreamEvent.End, DshStreamEvent.Closed -> {
                        DiagLog.w("DshHandheld", "follow 流结束/关闭（streamDown=true，将自动重连）")
                        status = "会话流已结束"
                        streamDown = true
                        break
                    }
                    DshStreamEvent.Timeout -> Unit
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
                val event = withContext(Dispatchers.IO) { stream.next(500) }
                if (event is DshStreamEvent.Timeout) continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        when (frame.optString("type")) {
                            "ready" -> {
                                eventsClientId = frame.optString("clientId").takeIf { it.isNotEmpty() }
                                frame.optJSONObject("host")?.optString("home").orEmpty().takeIf { it.isNotEmpty() }?.let { hostHome = it }
                            }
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
                        DiagLog.w("DshHandheld", "events 流错误：${event.code}: ${event.message}")
                        eventsClientId = null
                        streamDown = true
                        break
                    }
                    DshStreamEvent.End, DshStreamEvent.Closed -> {
                        DiagLog.w("DshHandheld", "events 流结束/关闭（streamDown=true，将自动重连）")
                        eventsClientId = null
                        streamDown = true
                        break
                    }
                    DshStreamEvent.Timeout -> Unit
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
            DiagLog.i("DshHandheld", "流断开自动重连 #$retries ok=$ok")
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

    // 流式发布节奏：合并高频 chunk（~40ms 一次），贴底时用 scrollBy 轻量跟随；
    // 不再每 chunk 触发 forceScrollTick 的 scrollToItem(尾 spacer)，避免流式时整页来回跳动/闪烁。
    LaunchedEffect(session.sessionId) {
        streamPublishSignal.collect { signal ->
            if (signal == 0L) return@collect
            delay(32)
            val follow = streamStickToBottom
            publishChat()
            if (follow) {
                programmaticScroll[0] = true
                try {
                    repeat(2) { androidx.compose.runtime.withFrameNanos { } }
                    var settle = 0
                    while (settle < 3 && !userDragging[0] && listState.canScrollForward) {
                        runCatching { listState.scrollBy(200_000f) }
                        androidx.compose.runtime.withFrameNanos { }
                        settle++
                    }
                } finally {
                    programmaticScroll[0] = false
                }
            }
        }
    }

    // 用户拖动/惯性滚动时更新贴底意图：上翻即停止跟随并显示回到底部；滑回底部恢复跟随。
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { chatAtBottom() to listState.isScrollInProgress }.collect { (bottom, scrolling) ->
            if (scrolling && (userDragging[0] || !programmaticScroll[0])) streamStickToBottom = bottom
        }
    }

    // 手指拖动优先于程序化跟随窗口：拖动中实时按是否贴底更新 sticky；松手/取消后再落一次，
    // 之后惯性滑动由上面的 isScrollInProgress 观察接管。
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is androidx.compose.foundation.interaction.DragInteraction.Start -> userDragging[0] = true
                is androidx.compose.foundation.interaction.DragInteraction.Stop,
                is androidx.compose.foundation.interaction.DragInteraction.Cancel -> {
                    userDragging[0] = false
                    streamStickToBottom = chatAtBottom()
                }
                else -> {}
            }
        }
    }

    // ── 自动跟随底部（打开会话必到底部；用户上翻阅读时新事件不强拉）──────
    val lastRowKey = chatState.rows.lastOrNull()?.key
    LaunchedEffect(forceScrollTick, lastRowKey, pending.size, pickedImage, pickedFile, running, hasMore) {
        val force = forceScrollTick > handledForceTick
        val nearBottom = chatAtBottom()
        val tail = chatState.rows.lastOrNull()
        if (force || nearBottom || tail?.kind == ChatRowKind.User) {
            programmaticScroll[0] = true
            try {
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
            } finally {
                programmaticScroll[0] = false
            }
            if (force) handledForceTick = forceScrollTick
        }
    }

    fun jumpToBottomNow() {
        scope.launch {
            programmaticScroll[0] = true
            try {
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
            } finally {
                programmaticScroll[0] = false
                streamStickToBottom = true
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

    // @ 文件/会话引用补全：仅尾部活动 token 且有查询时防抖；优先调用 Host fileReferences/list 与 sessionReferenceResolver/candidates（对齐 Web），失败回退 workspaceFiles/search 与 loadSessions。
    LaunchedEffect(mentionToken, commandPaletteVisible, session.sessionId, activity.clientGeneration) {
        val token = mentionToken
        if (token == null || commandPaletteVisible) {
            mentionLoading = false
            mentionError = null
            mentionResults = emptyList()
            sessionMentionResults = emptyList()
            return@LaunchedEffect
        }
        if (token.query.isBlank()) {
            mentionLoading = false
            mentionError = null
            mentionResults = emptyList()
            sessionMentionResults = emptyList()
            return@LaunchedEffect
        }
        mentionLoading = true
        mentionError = null
        try {
            delay(180)
            val (files, sessions, fileFailed) = withContext(Dispatchers.IO) {
                val queryArgs = JSONObject().put("agentId", session.sessionId).put("query", token.query).toString()
                val directFileRaw = runCatching { activity.rpcRaw("fileReferences/list", queryArgs) }.getOrNull()
                val directFiles = directFileRaw?.let { parseFileReferenceCandidates(it) }
                var failed = false
                val files: List<FileMentionCandidate>? = if (directFiles != null) {
                    directFiles
                } else {
                    val searchRaw = runCatching { activity.searchWorkspaceFiles(session.sessionId, token.query, "[]", false, true) }.getOrNull()
                    val parsed = searchRaw?.let(::parseFileMentionCandidates)
                    if (parsed == null) failed = true
                    parsed
                }
                val directSessionRaw = runCatching { activity.rpcRaw("sessionReferenceResolver/candidates", queryArgs) }.getOrNull()
                val directSessions = directSessionRaw?.let { parseSessionReferenceCandidates(it, session.sessionId) }
                val sessions = if (directSessions != null) {
                    directSessions
                } else {
                    val sessionList = runCatching { activity.loadSessions(includeSubagents = true) }.getOrNull()
                    sessionList?.let { filterSessionMentionCandidates(it, session.sessionId, token.query) }.orEmpty()
                }
                Triple(files, sessions, failed)
            }
            mentionResults = files.orEmpty()
            sessionMentionResults = sessions
            mentionError = if (fileFailed) "搜索工作区文件失败" else null
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            mentionResults = emptyList()
            sessionMentionResults = emptyList()
            mentionError = t.message ?: t.javaClass.simpleName
        } finally {
            mentionLoading = false
        }
    }

    /** 从  菜单或 slash 面板选中指令：带 input 的插入本地化 token 等用户补参数，无 input 的直接执行。 */
    fun pickFileMention(candidate: FileMentionCandidate) {
        val token = activeFileMention(input) ?: return
        val next = applyFileMentionSelection(input, token, candidate.path, candidate.type) ?: return
        updateInput(next)
        mentionResults = emptyList()
        sessionMentionResults = emptyList()
        mentionError = null
    }

    fun pickSessionMention(candidate: SessionMentionCandidate) {
        val token = activeFileMention(input) ?: return
        val next = applySessionMentionSelection(input, token, candidate.sessionId, candidate.label, candidate.mention) ?: return
        updateInput(next)
        mentionResults = emptyList()
        sessionMentionResults = emptyList()
        mentionError = null
    }

    fun pickCommand(cmd: NativeCommandDescriptor) {
        if (sending) return
        if (cmd.name == "feedback") {
            feedbackTarget = NativeFeedbackTarget(sessionWide = true)
            return
        }
        val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
        if (cmd.inputHint != null) {
            val trimmed = input.trimStart()
            val nextInput = when {
                trimmed.isEmpty() -> "/${face.token} "
                trimmed.startsWith("/") && trimmed.none { it.isWhitespace() } -> "/${face.token} "
                trimmed.startsWith("/") -> {
                    val ws = trimmed.indexOfFirst { it.isWhitespace() }
                    val rest = if (ws >= 0) trimmed.substring(ws) else ""
                    "/${face.token}$rest"
                }
                else -> "/${face.token} $trimmed"
            }
            updateInput(nextInput)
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
                        if (clearDraft) updateInput("")
                        if (cmd.name == "goal") goalReloadKey++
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

    fun copySessionMarkdown() {
        if (sessionExportBusy) {
            onToast("正在处理 Session 导出，请稍候")
            return
        }
        sessionExportBusy = true
        scope.launch {
            try {
                val markdown = withContext(Dispatchers.IO) { activity.fetchSessionMarkdown(session.sessionId) }
                if (markdown.isEmpty()) {
                    onToast("会话内容为空，未复制")
                } else {
                    val copied = runCatching {
                        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        manager.setPrimaryClip(ClipData.newPlainText("会话 Markdown", markdown))
                    }
                    if (copied.isSuccess) {
                        onToast("Session 已复制为 Markdown")
                    } else {
                        onToast("无法写入剪贴板，请检查剪贴板权限后重试")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onToast("复制 Session 失败：" + (t.message ?: t.javaClass.simpleName))
            } finally {
                sessionExportBusy = false
            }
        }
    }

    fun downloadSessionLog() {
        if (sessionExportBusy) {
            onToast("正在处理 Session 导出，请稍候")
            return
        }
        sessionExportBusy = true
        scope.launch {
            try {
                val safeName = NativeFileStore.sessionExportZipName(session.sessionId)
                val saved = withContext(Dispatchers.IO) {
                    val dest = NativeFileStore.cacheFile(context, safeName)
                    activity.downloadSessionExport(session.sessionId, dest.absolutePath)
                    NativeFileStore.saveToDownloads(context, dest, safeName)
                }
                onToast("Session 导出已保存到 " + saved)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onToast("导出 Session 失败：" + (t.message ?: t.javaClass.simpleName))
            } finally {
                sessionExportBusy = false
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
        val mode = resolvePromptMode(running, busyEnterMode)
        DiagLog.i(
            "DshHandheld",
            "sendNow: mode=" + mode + " busyEnter=" + busyEnterMode + " running=" + running +
                " textLen=" + text.length + " image=" + (image != null) + " file=" + (file != null),
        )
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
                    if (shouldOpenSessionFeedback(invocation)) {
                        if (image != null || file != null) {
                            onToast("/feedback 不接受附件，请先移除附件")
                            return@launch
                        }
                        updateInput("")
                        feedbackTarget = NativeFeedbackTarget(sessionWide = true)
                        return@launch
                    }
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
                            updateInput("")
                            pickedImage = null
                            pickedFile = null
                            if (commandName == "goal") goalReloadKey++
                            if (commandName == "plan") streamRetry++
                            if (chatCommandTriggersSessionExport(commandName)) downloadSessionLog()
                        }
                    }
                } else {
                    if (file != null && session.origin == "subagent") {
                        onToast("子智能体会话暂不支持文件附件")
                        return@launch
                    }
                    withContext(Dispatchers.IO) {
                        var receipt: String? = null
                        if (file != null) receipt = activity.uploadFile(session.sessionId, file.base64, file.name)
                        if (image == null && receipt == null) {
                            activity.sendPrompt(session.sessionId, text, mode, session.parentSessionId)
                        } else {
                            activity.sendPromptContent(session.sessionId, buildPromptContentJson(text, image, receipt), mode, session.parentSessionId)
                        }
                    }
                    updateInput("")
                    pickedImage = null
                    pickedFile = null
                    running = true
                    streamStickToBottom = true
                    DiagLog.i("DshHandheld", "sendNow: prompt 已接受 mode=" + mode + " textLen=" + text.length)
                    runCatching { refreshInbox() }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (commandName != null) {
                    onToast("指令执行失败：${t.message ?: t.javaClass.simpleName}")
                } else {
                    error = "发送失败：${t.message ?: t.javaClass.simpleName}"
                    DiagLog.w("DshHandheld", "sendNow 失败：" + (t.message ?: t.javaClass.simpleName))
                }
            } finally {
                sending = false
            }
        }
    }

    fun stopNow() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    activity.cancelSession(session.sessionId, session.parentSessionId.takeIf { session.origin == "subagent" && it.isNotBlank() })
                }
                running = false
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = "停止失败：${t.message ?: t.javaClass.simpleName}"
            }
        }
    }

    fun exitPlanModeNow() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { activity.executeCommand(session.sessionId, "/plan off", JSONArray()) }.getOrNull()
            }
            if (result == null || !result.ok) {
                onToast("退出计划模式失败：" + (result?.text.run { if (this.isNullOrBlank()) "未知错误" else this } ?: "未知错误"))
            } else {
                streamRetry++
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
                val page = withContext(Dispatchers.IO) { JSONObject(activity.loadOlder(session.sessionId, before, session.parentSessionId)) }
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

    fun toggleReadAloud(tail: ChatTurnTail) {
        val key = readAloudUtteranceId(session.sessionId, tail.turn, tail.anchorRowKey)
        if (readingAloudKey == key) {
            runCatching { readAloudEngine?.stop() }
            runCatching { audioManager?.abandonAudioFocusRequest(readAloudFocusRequest) }
            readingAloudKey = null
            readingAloudFinalId = null
            return
        }
        val engine = readAloudEngine
        if (engine == null || !readAloudReady) {
            onToast("系统朗读引擎尚未就绪")
            return
        }
        if (!readAloudLanguageOk) {
            onToast("当前系统语音不支持此语言")
            return
        }
        val speech = stripMarkdownForSpeech(tail.text, maxChars = 60_000)
        val chunks = splitSpeechChunks(speech, maxChars = 3500)
        if (chunks.isEmpty()) {
            onToast("这条消息没有可朗读的文本")
            return
        }
        if (audioManager != null) {
            val focusResult = runCatching { audioManager.requestAudioFocus(readAloudFocusRequest) }.getOrNull()
            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                onToast("无法获取音频焦点，暂不能朗读")
                return
            }
        }
        runCatching { engine.stop() }
        var launched = 0
        var lastId: String? = null
        for ((index, chunk) in chunks.withIndex()) {
            val utteranceId = key + "#" + index + "#" + chunks.size
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = runCatching { engine.speak(chunk, mode, null, utteranceId) }.getOrDefault(TextToSpeech.ERROR)
            if (result != TextToSpeech.SUCCESS) break
            launched++
            lastId = utteranceId
        }
        if (launched == chunks.size) {
            readingAloudKey = key
            readingAloudFinalId = lastId
        } else {
            runCatching { engine.stop() }
            runCatching { audioManager?.abandonAudioFocusRequest(readAloudFocusRequest) }
            readingAloudKey = null
            readingAloudFinalId = null
            onToast("朗读启动失败")
        }
    }

    fun copyText(label: String, text: String) {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText(label, text))
            onToast("已复制")
        }
    }

    fun forkSession(atSeq: Long?) {
        scope.launch {
            try {
                val childId = withContext(Dispatchers.IO) { activity.forkSession(session.sessionId, atSeq) }
                onToast("已创建分支会话")
                onSessionForked(childId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onToast("分叉失败：${t.message ?: "未知错误"}")
            }
        }
    }

    val rows = chatState.rows
    val mentionPathsByTurn = remember(rows) { fileMentionPathsByTurn(rows) }
    val streamRows = remember(chatState.streaming) { streamingChatRows(chatState.streaming) }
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

        // 子智能体会话：显示来源面包屑，点击返回父会话（对齐 Web 子会话面包屑的最小移动端形态）。
        if (session.origin == "subagent") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 4.dp)
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.layer2)
                    .border(1.dp, p.borderL2, RoundedCornerShape(10.dp))
                    .clickable(enabled = onOpenSubagentParent != null) { onOpenSubagentParent?.invoke() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_users), contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "子智能体" + (if (subagentParentTitle.isNotBlank()) " · 来自「$subagentParentTitle」" else "会话"),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenSubagentParent != null) {
                    Text("返回父会话", color = p.accent, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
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
                    if (rows.isEmpty() && streamRows.isEmpty() && !running) {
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
                                    ChatRowKind.User -> ChatUserRow(activity, session.sessionId, row, onCopy = { copyText("消息", it) }, onOpenSessionRef = onOpenSessionReference)
                                    ChatRowKind.Context -> ChatContextRow(row)
                                    ChatRowKind.Reasoning -> ChatReasoningRow(activity, session.sessionId, row, cotTranslation, markdownImageContext, settledReasoningPreview = settledReasoningPreview)
                                    ChatRowKind.Tool -> ChatToolRootRow(
                                        activity = activity,
                                        sessionId = session.sessionId,
                                        row = row,
                                        cwd = sessionCwd,
                                        home = hostHome,
                                        userQuestions = chatState.userQuestions,
                                        programCallsOpen = programCallsOpen,
                                        onOpenFile = { rawPath -> toolPreviewPath = resolveToolPath(rawPath, sessionCwd, hostHome) },
                                        onOpenUrl = { url ->
                                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                                .onFailure { onToast("无法打开链接") }
                                        },
                                    )
                                    ChatRowKind.Assistant -> ChatAssistantRow(
                                        activity = activity,
                                        sessionId = session.sessionId,
                                        row = row,
                                        imageContext = markdownImageContext,
                                        mentionPaths = mentionPathsByTurn[row.turn].orEmpty(),
                                        onOpenMention = { path -> toolPreviewPath = resolveToolPath(path, sessionCwd, hostHome) },
                                        onOpenSessionRef = onOpenSessionReference,
                                    )
                                    ChatRowKind.Deliverables -> NativeDeliverablesSection(
                                        activity = activity,
                                        sessionId = session.sessionId,
                                        files = row.deliverables.map { it.path to it.description },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    )
                                    ChatRowKind.Changes -> if (showCodeDiff) {
                                        NativeChangesSection(
                                            activity = activity,
                                            sessionId = session.sessionId,
                                            seq = row.changesSeq,
                                            turn = row.turn,
                                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        )
                                    }
                                    ChatRowKind.Command -> ChatCommandRow(row)
                                }
                            }
                            is ChatListEntry.TailEntry -> ChatTurnActionsRow(
                                tail = entry.tail,
                                onCopy = { copyText("消息", it) },
                                onBranch = { forkSession(entry.tail.branchSeq) },
                                onBranchUnavailable = { onToast("仅可从已完成轮次的最后一条消息分支") },
                                feedbackRating = feedbackItems[entry.tail.messageId]?.rating,
                                onFeedback = { rating -> handleMessageFeedback(entry.tail.messageId, rating) },
                                readAloudActive = readingAloudKey == readAloudUtteranceId(session.sessionId, entry.tail.turn, entry.tail.anchorRowKey),
                                onToggleReadAloud = { toggleReadAloud(entry.tail) },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                            )
                        }
                    }
                    items(streamRows, key = { it.key }) { row ->
                        when (row.kind) {
                            ChatRowKind.Reasoning -> ChatReasoningRow(activity, session.sessionId, row, cotTranslation, markdownImageContext, running = true, settledReasoningPreview = settledReasoningPreview)
                            ChatRowKind.Tool -> ChatToolRootRow(
                                activity = activity,
                                sessionId = session.sessionId,
                                row = row,
                                cwd = sessionCwd,
                                home = hostHome,
                                userQuestions = chatState.userQuestions,
                                programCallsOpen = programCallsOpen,
                                onOpenFile = { rawPath -> toolPreviewPath = resolveToolPath(rawPath, sessionCwd, hostHome) },
                                onOpenUrl = { url ->
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                        .onFailure { onToast("无法打开链接") }
                                },
                            )
                            ChatRowKind.Assistant -> ChatAssistantRow(activity, session.sessionId, row, markdownImageContext, streaming = true, onOpenSessionRef = onOpenSessionReference)
                            else -> {}
                        }
                    }
                    items(chatState.pendingSteering, key = { "pending-steer:" + it.id }) { item ->
                        ChatUserRow(
                            activity,
                            session.sessionId,
                            ChatRow(
                                key = "pending-steer:" + item.id,
                                seq = 0L,
                                kind = ChatRowKind.User,
                                text = item.text,
                                images = item.images,
                                files = item.files,
                                messageId = item.id,
                            ),
                            onCopy = { copyText("消息", it) },
                            onOpenSessionRef = onOpenSessionReference,
                        )
                    }
                    if (running) {
                        val previous = streamRows.lastOrNull() ?: rows.lastOrNull { it.kind != ChatRowKind.TurnHeader }
                        val showDivider = previous != null && previous.kind != ChatRowKind.User
                        item(key = "running") { ChatRunningRow(startTime = chatState.runningTurnStart, showDivider = showDivider) }
                    }
                    item(key = "tail") { Spacer(Modifier.height(1.dp)) }
                }
                ChatToBottomButton(
                    listState = listState,
                    enabled = receivedSnapshot && !(streamStickToBottom && chatState.streaming != null),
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
            if (mentionToken != null && !commandPaletteVisible) {
                FileMentionPanel(
                    query = mentionToken.query,
                    candidates = mentionResults,
                    sessionCandidates = sessionMentionResults,
                    loading = mentionLoading,
                    error = mentionError,
                    onPick = { pickFileMention(it) },
                    onPickSession = { pickSessionMention(it) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 4.dp),
                )
            }
            goal?.takeIf { goalPhaseLabel(it) != null }?.let { currentGoal ->
                GoalDock(
                    goal = currentGoal,
                    busy = goalActionBusy,
                    error = goalError,
                    onEdit = {
                        goalDraft = currentGoal.objective
                        goalEditMaxRounds = currentGoal.maxGoalRounds.toString()
                        goalEditError = null
                        goalError = null
                        goalEditOpen = true
                    },
                    onClear = { performGoalAction("clear") },
                    onPause = { performGoalAction("pause") },
                    onResume = { performGoalAction("resume") },
                    onComplete = { goalCompleteConfirm = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp),
                )
            }
            if (chatState.queuedInputs.isNotEmpty()) {
                ChatQueueDock(
                    items = chatState.queuedInputs,
                    running = running,
                    busyId = queueBusyId,
                    onEdit = { itemId, newText, done ->
                        val action = JSONObject()
                            .put("kind", "edit")
                            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", newText)))
                        queueUpdate(itemId, action, "编辑失败：这条消息可能已经开始发送。", done)
                    },
                    onRemove = { itemId ->
                        queueUpdate(itemId, JSONObject().put("kind", "remove"), "删除失败：这条消息可能已经开始发送。")
                    },
                    onSteer = { itemId ->
                        queueUpdate(itemId, JSONObject().put("kind", "steer"), "插话发送失败，请重试。")
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp),
                )
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 0.dp)) {
                MobileComposer(
                    text = input,
                    onTextChange = { updateInput(it) },
                    pickedImage = pickedImage,
                    pickedFile = pickedFile,
                    onPickImage = pickImage,
                    onPickFile = pickFile,
                    onTakePhoto = takePhoto,
                    onClearImage = { pickedImage = null },
                    onClearFile = { pickedFile = null },
                    onPasteImage = { pickedImage = it },
                    onPasteImageError = { onToast(it) },
                    modelLabel = modelLabel,
                    modelBadge = modelBadge,
                    onModelClick = onModelClick,
                    permissionLabel = permissionLabel,
                    onPermissionClick = onPermissionClick,
                    running = running,
                    sending = sending,
                    sendLabelForBusy = if (normalizeBusyEnter(busyEnterMode) == "steer") "插话发送" else "排队发送",
                    onSend = { sendNow() },
                    onStop = { stopNow() },
                    onVoice = { voiceInput() },
                    planModeActive = chatState.planModeActive,
                    planModePending = chatState.planModePending,
                    onExitPlanMode = { exitPlanModeNow() },
                    showModelBadge = false,
                    placeholder = "发消息或创建任务, / 调用指令, @ 引用文件",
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
                    ChatMenuItem(R.drawable.lucide_ic_file_text, "复制会话为 Markdown") { menuOpen = false; copySessionMarkdown() }
                    ChatMenuItem(R.drawable.lucide_ic_download, "下载 Session 日志") { menuOpen = false; downloadSessionLog() }
                    if (session.origin != "subagent") {
                        ChatMenuItem(R.drawable.lucide_ic_pencil, "重命名") { menuOpen = false; renameOpen = true }
                        ChatMenuItem(R.drawable.lucide_ic_archive, "归档会话") {
                            menuOpen = false
                            scope.launch {
                                try {
                                    val raw = withContext(Dispatchers.IO) { activity.archiveSession(session.sessionId) }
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
                    }
                    if ((goal == null || goal?.phase == "complete") && session.origin != "subagent") {
                        ChatMenuItem(R.drawable.lucide_ic_sparkle, "设定目标") {
                            menuOpen = false
                            goalCreateDraft = ""
                            goalCreateMaxRounds = ""
                            goalCreateError = null
                            goalCreateOpen = true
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
                                activity.archiveSession(session.sessionId, stopActivity = true)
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
    markdownLightbox?.let { image ->
        ShareableImageLightboxDialog(
            bitmap = image.bitmap,
            alt = image.alt,
            loading = false,
            onDismiss = { markdownLightbox = null },
        )
    }
    toolPreviewPath?.let { path ->
        NativeFilePreviewDialog(activity, session.sessionId, path, onClose = { toolPreviewPath = null })
    }
    feedbackTarget?.let { target ->
        NativeFeedbackDialog(
            activity = activity,
            sessionId = session.sessionId,
            target = target,
            existing = if (target.sessionWide) null else feedbackItems[target.messageId],
            onUpdated = { item ->
                feedbackItems = if (item != null) {
                    feedbackItems + (item.messageId to item)
                } else {
                    feedbackItems - target.messageId
                }
            },
            onClose = { feedbackTarget = null },
            onToast = onToast,
        )
    }
    GoalEditDialog(
        visible = goalEditOpen,
        draft = goalDraft,
        onDraftChange = { goalDraft = it; goalEditError = null },
        busy = goalActionBusy,
        error = goalEditError,
        onDismiss = { if (!goalActionBusy) { goalEditOpen = false; goalEditError = null } },
        onSave = { submitGoalEdit() },
        maxRoundsDraft = goalEditMaxRounds,
        onMaxRoundsChange = { goalEditMaxRounds = it; goalEditError = null },
    )
    GoalEditDialog(
        visible = goalCreateOpen,
        draft = goalCreateDraft,
        onDraftChange = { goalCreateDraft = it; goalCreateError = null },
        busy = goalActionBusy,
        error = goalCreateError,
        onDismiss = { if (!goalActionBusy) { goalCreateOpen = false; goalCreateError = null } },
        onSave = { submitGoalCreate() },
        creating = true,
        maxRoundsDraft = goalCreateMaxRounds,
        onMaxRoundsChange = { goalCreateMaxRounds = it; goalCreateError = null },
    )
    if (goalCompleteConfirm) {
        MobConfirmDialog(
            title = "完成这个目标？",
            body = "完成后会停止自动续跑，当前目标以已完成状态保留；如需继续同一目标，需要重新设定。",
            confirmText = "完成目标",
            onConfirm = { if (!goalActionBusy) performGoalAction("complete") },
            onDismiss = { if (!goalActionBusy) goalCompleteConfirm = false },
        )
    }
}

/** /export 成功执行后与 Web 一致自动触发会话日志 ZIP 保存。 */
internal fun chatCommandTriggersSessionExport(commandName: String?): Boolean = commandName == "export"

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
private fun ChatUserRow(
    activity: NativeClientActivity,
    sessionId: String,
    row: ChatRow,
    onCopy: (String) -> Unit,
    onOpenSessionRef: ((String) -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val uriHandler = LocalUriHandler.current
    val hasAttachments = row.images.isNotEmpty() || row.files.isNotEmpty()
    val referenceSegments = remember(row.text) { readableSessionReferenceSegments(row.text) }
    val referenceText = remember(referenceSegments, p.accent, onOpenSessionRef, uriHandler) {
        buildAnnotatedString {
            referenceSegments.forEach { segment ->
                val target = segment.sessionId
                if (target != null && onOpenSessionRef != null) {
                    val link = LinkAnnotation.Url(
                        url = "dsh-open-session:" + Uri.encode(target),
                        styles = TextLinkStyles(style = SpanStyle(color = p.accent, textDecoration = TextDecoration.Underline)),
                        linkInteractionListener = { onOpenSessionRef(target) },
                    )
                    pushLink(link)
                    append(segment.text)
                    pop()
                } else if (segment.sessionId == null) {
                    webLinkSegments(segment.text).forEach { piece ->
                        if (piece.url != null) {
                            val link = LinkAnnotation.Url(
                                url = piece.url,
                                styles = TextLinkStyles(style = SpanStyle(color = p.accent, textDecoration = TextDecoration.Underline)),
                                linkInteractionListener = { runCatching { uriHandler.openUri(piece.url) }; Unit },
                            )
                            pushLink(link)
                            append(piece.text)
                            pop()
                        } else {
                            append(piece.text)
                        }
                    }
                } else {
                    append(segment.text)
                }
            }
        }
    }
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
                SelectionContainer {
                    Text(
                        referenceText,
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 24.sp,
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(p.userBubble).padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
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
    val expandable = row.contextBody.isNotBlank()
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = R.drawable.lucide_ic_context,
            title = "上下文注入",
            summary = row.contextSummary.ifBlank { row.contextSource },
            expanded = expanded,
            expandable = expandable,
            onClick = { if (expandable) expanded = !expanded },
        )
        if (expanded && expandable) {
            SelectionContainer {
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
}

@Composable
private fun ChatReasoningRow(
    activity: NativeClientActivity,
    sessionId: String,
    row: ChatRow,
    cotTranslation: NativeCotTranslationConfig?,
    imageContext: MarkdownImageContext?,
    running: Boolean = false,
    settledReasoningPreview: Boolean = true,
) {
    var expanded by remember(row.key) { mutableStateOf(false) }
    val summary = if (running || settledReasoningPreview) row.text.substringBefore('\n').replace("**", "").trim().take(240) else ""
    val config = cotTranslation
    val configKey = config?.let { it.provider + "|" + it.effectiveTargetLanguage + "|" + it.maxTextChars }
    val translationCache = remember(row.key, configKey) { mutableMapOf<String, String>() }
    var translatedText by remember(row.key, configKey) { mutableStateOf(row.text) }
    var pending by remember(row.key, configKey) { mutableStateOf(false) }
    var failed by remember(row.key, configKey) { mutableStateOf(false) }
    var original by remember(row.key, configKey) { mutableStateOf(false) }
    var retryTick by remember(row.key) { mutableIntStateOf(0) }

    // 展开后才开始翻译；折叠取消请求并清空本地展示状态（Host 仍保留持久结果，重开时由 translate 复用）。
    // 流式中的思考先显示原文，等 durable 行落库后再按既有翻译逻辑处理。
    LaunchedEffect(expanded, row.text, config?.provider, config?.effectiveTargetLanguage, config?.maxTextChars, retryTick, running) {
        if (!expanded || running) {
            if (!expanded) translationCache.clear()
            translatedText = row.text
            pending = false
            failed = false
            original = false
            return@LaunchedEffect
        }
        if (config == null || row.text.isBlank()) {
            translatedText = row.text
            pending = false
            failed = false
            return@LaunchedEffect
        }
        val fragments = reasoningFragments(row.text, running = false, maxTextChars = config.maxTextChars)
        fun renderedText(): String = buildString {
            for (fragment in fragments) {
                val content = if (fragment.complete) translationCache[fragment.text] ?: fragment.text else fragment.text
                append(content)
                append(fragment.suffix)
            }
        }
        failed = false
        translatedText = renderedText()
        val missing = fragments.filter { it.complete && it.text.isNotBlank() && !translationCache.containsKey(it.text) }
        if (missing.isEmpty()) {
            pending = false
            return@LaunchedEffect
        }
        pending = true
        try {
            for (fragment in missing) {
                val translated = withContext(Dispatchers.IO) {
                    activity.cotTranslationTranslate(sessionId, config, fragment.text)
                }
                translationCache[fragment.text] = translated
                translatedText = renderedText()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (isActive) failed = true
        } finally {
            pending = false
        }
    }

    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = R.drawable.lucide_ic_think,
            title = "思考",
            summary = summary,
            expanded = expanded,
            expandable = true,
            onClick = { expanded = !expanded },
            running = running,
        )
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 4.dp)) {
                if (config != null && !running) {
                    val showOriginal = original || failed
                    ReasoningTranslationToolbar(
                        pending = pending,
                        failed = failed,
                        showOriginal = showOriginal,
                        onToggleOriginal = { if (!failed) original = !showOriginal },
                        onRetry = {
                            if (failed) {
                                failed = false
                                retryTick++
                            }
                        },
                    )
                }
                MobileMarkdown(
                    text = if (running || original || failed) row.text else translatedText,
                    compact = true,
                    imageContext = imageContext,
                    streaming = running,
                )
            }
        }
    }
}

/**
 * 进程/工具行头（对齐 web DisclosureRow）：
 * 24dp 高；16dp 图标盒内 14dp 图标 + 6dp 间距；13sp/24sp 常规字重；全行 label-tertiary。
 * 可展开且已展开时用 chevron-up 替换图标（replaceIconWhenExpanded；程序调用根保持活动图标）。
 * 点分隔 2dp/左右 8dp；计数 13sp/24sp caption；失败/已停止状态前再留一个点分隔。
 */
@Composable
private fun ProcessRowHeader(
    iconRes: Int,
    title: String,
    summary: String,
    expanded: Boolean,
    expandable: Boolean = true,
    onClick: () -> Unit,
    countSuffix: String = "",
    stateSuffix: String = "",
    stateColor: Color? = null,
    running: Boolean = false,
    replaceIconWhenExpanded: Boolean = true,
    iconTint: Color? = null,
    titleColor: Color? = null,
    summaryColor: Color? = null,
    summaryLink: Boolean = false,
    onSummaryClick: (() -> Unit)? = null,
    summarySuffix: String? = null,
    summaryError: Boolean = false,
) {
    val p = LocalDshPalette.current
    val textColor = titleColor ?: p.textTertiary
    val shimmerHighlight = lerp(p.textTertiary, p.textPrimary, 0.45f)
    val showingChevron = expanded && expandable && replaceIconWhenExpanded
    Row(
        Modifier.fillMaxWidth().height(24.dp).clickable(enabled = expandable, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(if (showingChevron) R.drawable.lucide_ic_chevron_up else iconRes),
                contentDescription = null,
                tint = iconTint ?: p.textTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        if (running) {
            ShimmerText(
                text = title,
                base = textColor,
                highlight = shimmerHighlight,
                fontSize = 13.sp,
                lineHeight = 24.sp,
                modifier = Modifier,
            )
        } else {
            Text(title, color = textColor, fontSize = 13.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (countSuffix.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            if (running) {
                ShimmerText(
                    text = countSuffix,
                    base = p.textCaption,
                    highlight = lerp(p.textCaption, p.textPrimary, 0.4f),
                    fontSize = 13.sp,
                    lineHeight = 24.sp,
                )
            } else {
                Text(countSuffix, color = p.textCaption, fontSize = 13.sp, lineHeight = 24.sp, maxLines = 1)
            }
        }
        if (summary.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
            Spacer(Modifier.width(8.dp))
            ProcessSummaryText(
                text = summary,
                color = if (summaryError) p.error else summaryColor ?: p.textTertiary,
                modifier = Modifier.weight(1f),
                shimmer = running,
                link = summaryLink && !summaryError,
                linkColor = summaryColor ?: p.textTertiary,
                onClick = onSummaryClick,
            )
            if (!summarySuffix.isNullOrBlank()) {
                Spacer(Modifier.width(4.dp))
                if (running) {
                    ShimmerText(
                        text = summarySuffix,
                        base = p.textTertiary,
                        highlight = shimmerHighlight,
                        fontSize = 13.sp,
                        lineHeight = 24.sp,
                    )
                } else {
                    Text(summarySuffix, color = p.textTertiary, fontSize = 13.sp, lineHeight = 24.sp, maxLines = 1)
                }
            }
        }
        if (stateSuffix.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(2.dp).clip(CircleShape).background(p.textCaption))
            Spacer(Modifier.width(8.dp))
            Text(stateSuffix, color = stateColor ?: p.textTertiary, fontSize = 13.sp, lineHeight = 24.sp, maxLines = 1)
        }
    }
}

/** 折叠行摘要：单行 13/24，链接形态带 web 同款点状下划线（基线下方 3dp）；运行中叠加 shimmer。 */
@Composable
private fun ProcessSummaryText(
    text: String,
    color: Color,
    modifier: Modifier,
    shimmer: Boolean = false,
    link: Boolean = false,
    linkColor: Color = color,
    onClick: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    var textModifier = modifier
    if (link) {
        textModifier = textModifier.drawBehind {
            val result = layout ?: return@drawBehind
            if (result.lineCount <= 0) return@drawBehind
            val endX = result.getLineRight(0).coerceAtMost(size.width)
            if (endX <= 0f) return@drawBehind
            val baseline = result.getLineBaseline(0)
            drawLine(
                color = linkColor,
                start = Offset(0f, baseline + 3.dp.toPx()),
                end = Offset(endX, baseline + 3.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 2.5.dp.toPx()), 0f),
            )
        }
        if (onClick != null) textModifier = textModifier.clickable { onClick() }
    }
    if (shimmer) {
        val brush = rememberShimmerBrush(p.textTertiary, lerp(p.textTertiary, p.textPrimary, 0.45f))
        Text(
            text = text,
            style = TextStyle(brush = brush, fontSize = 13.sp, lineHeight = 24.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = textModifier,
            onTextLayout = { layout = it },
        )
    } else {
        Text(
            text = text,
            color = color,
            fontSize = 13.sp,
            lineHeight = 24.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = textModifier,
            onTextLayout = { layout = it },
        )
    }
}

@Composable
internal fun ChatToolRootRow(
    activity: NativeClientActivity?,
    sessionId: String,
    row: ChatRow,
    cwd: String = "",
    home: String = "",
    userQuestions: UserQuestionsProjection = UserQuestionsProjection(),
    onOpenFile: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    initialExpanded: Boolean? = null,
    programCallsOpen: Boolean = true,
) {
    val p = LocalDshPalette.current
    val isProgram = isToolProgramCall(row.toolName, row.subCalls)
    val isCodeTool = row.toolName == "run_code" || row.toolName == "cua_run_code"
    val activities = row.subCalls.map { toolActivityKey(it.name) }
    val firstActivity = activities.firstOrNull()
    val sharedActivity = if (row.subCalls.isNotEmpty() && firstActivity != null && activities.all { it == firstActivity }) firstActivity else null
    val rawPath = if (isProgram) null else toolSummaryPath(row.toolName, row.toolArgs)
    val url = if (isProgram) null else toolSummaryUrl(row.toolName, row.toolArgs)
    val baseSummary = when {
        rawPath != null -> displayToolPath(rawPath, cwd, home)
        url != null -> url
        isProgram -> chatToolSummary(row.toolName, row.toolArgs, row.subCalls)
        toolTitleLabel(row.toolName) == "工具调用" -> chatToolSummary(row.toolName, row.toolArgs, emptyList())
        else -> toolSummaryBase(row.toolName, row.toolArgs)
    }
    val errorLine = toolErrorSummary(row.toolErrorName, row.toolErrorCode, row.toolErrorReason, row.toolResult)
    val terminalLabel = if (!isProgram && (row.toolName == "bash" || row.toolName == "pwsh")) {
        remember(row.toolResult) { parseTerminalOutputStatus(row.toolResult).label }
    } else {
        null
    }
    val summary = when {
        !isProgram && row.toolError -> errorLine
        !isProgram && terminalLabel != null -> listOf(baseSummary, terminalLabel).filter { it.isNotBlank() }.joinToString(" · ")
        else -> baseSummary
    }
    val summaryError = !isProgram && (row.toolError || terminalLabel != null)
    val summaryLink = !summaryError && (rawPath != null || url != null)
    val hasDetail = if (isProgram) isCodeTool || row.subCalls.isNotEmpty() else directToolHasDetail(row.toolName, row.toolArgs, row.toolResult, row.toolImages.isNotEmpty(), row.toolDone)
    var expanded by remember(row.key) { mutableStateOf(initialExpanded ?: (isProgram && programCallsOpen)) }
    val rootRunning = !row.toolDone && !row.toolError
    val iconRes = if (isProgram) sharedActivity?.let { toolActivityIconRes(it) } ?: R.drawable.lucide_ic_hub else toolIconRes(row.toolName)
    val title = chatToolTitle(row.toolName, row.toolArgs, row.subCalls).ifBlank { "工具调用" }
    val sizeSuffix = if (!row.toolError && !isProgram) toolContentSizeSuffix(row.toolName, row.toolArgs) else null
    val onSummaryClick: (() -> Unit)? = when {
        rawPath != null -> ({ onOpenFile(rawPath) })
        url != null -> ({ onOpenUrl(url) })
        else -> null
    }
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = iconRes,
            title = title,
            summary = summary,
            expanded = expanded,
            expandable = hasDetail,
            onClick = { if (hasDetail) expanded = !expanded },
            countSuffix = if (isProgram && row.subCalls.size > 1) "×" + row.subCalls.size else "",
            stateSuffix = if (isProgram && row.toolError) "失败" else "",
            stateColor = if (isProgram && row.toolError) p.error else null,
            running = rootRunning,
            replaceIconWhenExpanded = !isProgram,
            summaryLink = summaryLink,
            onSummaryClick = onSummaryClick,
            summarySuffix = if (!summary.isNullOrBlank()) sizeSuffix else null,
            summaryError = summaryError,
        )
        if (expanded && hasDetail) {
            if (isProgram) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp)
                        .drawBehind {
                            val x = 22.dp.toPx()
                            drawLine(p.borderL2, Offset(x, 0f), Offset(x, size.height), 0.5.dp.toPx())
                        }
                        .padding(start = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isCodeTool) {
                        ToolSourceCodeRow(row, rootRunning)
                    }
                    row.subCalls.forEach { sub ->
                        ToolSubCallRow(
                            activity = activity,
                            sessionId = sessionId,
                            sub = sub,
                            cwd = cwd,
                            home = home,
                            userQuestions = userQuestions,
                            onOpenFile = onOpenFile,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }
            } else {
                ToolDetailBody(
                    activity = activity,
                    sessionId = sessionId,
                    toolName = row.toolName,
                    argsJson = row.toolArgs,
                    result = row.toolResult,
                    toolMeta = row.toolMeta,
                    images = row.toolImages,
                    isError = row.toolError,
                    cwd = cwd,
                    home = home,
                    userQuestions = userQuestions,
                    onOpenFile = onOpenFile,
                    todoBaseline = row.todoBaseline,
                    errorCode = row.toolErrorCode,
                    errorName = row.toolErrorName,
                    errorReason = row.toolErrorReason,
                )
            }
        }
    }
}

/** web tool-call-model 的图：活动根用活动图标，直接工具/子调用用工具自身图标（未知回退 sparkle）。 */
private fun toolActivityIconRes(activity: String): Int = when (activity) {
    "read" -> R.drawable.lucide_ic_browse
    "search" -> R.drawable.lucide_ic_search
    "edit" -> R.drawable.lucide_ic_pencil
    "commands" -> R.drawable.lucide_ic_terminal
    "web" -> R.drawable.lucide_ic_globe
    "agents" -> R.drawable.lucide_ic_users
    "plan" -> R.drawable.lucide_ic_list
    "questions" -> R.drawable.lucide_ic_message_circle
    "tasks" -> R.drawable.lucide_ic_clock
    "sessions" -> R.drawable.lucide_ic_search
    "computer", "browser" -> R.drawable.lucide_ic_play
    "messages", "skills" -> R.drawable.lucide_ic_sparkle
    "deliverables" -> R.drawable.lucide_ic_file_text
    "plugins" -> R.drawable.lucide_ic_plugin
    "workflows" -> R.drawable.lucide_ic_branch
    else -> R.drawable.lucide_ic_hub
}

private fun toolIconRes(toolName: String): Int = when {
    toolName == "run_code" || toolName == "cua_run_code" -> R.drawable.lucide_ic_code
    toolName == "read" || toolName == "read_image" || toolName == "web_fetch" || toolName.startsWith("cordis_inspect") || toolName == "cordis_package_inspect" || toolName == "cordis_runtime_inspect" -> R.drawable.lucide_ic_browse
    toolName == "web_search" -> R.drawable.lucide_ic_globe
    toolName == "grep" || toolName == "glob" || toolName == "lsp" || toolName == "search" || toolName.startsWith("session_") || toolName == "list_session" || toolName == "list_workspace" -> R.drawable.lucide_ic_search
    toolName == "bash" || toolName == "pwsh" || toolName == "exec_command" || toolName == "write_stdin" || toolName.startsWith("terminal_") || toolName.startsWith("user_terminal_") -> R.drawable.lucide_ic_terminal
    toolName == "write" || toolName == "edit" || toolName == "apply_patch" || toolName == "str_replace_editor" || toolName.startsWith("document_") || toolName.startsWith("office_") -> R.drawable.lucide_ic_pencil
    toolName == "todo_write" || toolName == "create_goal" || toolName == "get_goal" || toolName == "update_goal" || toolName == "exit_plan_mode" || toolName.startsWith("team_task_") || toolName.startsWith("timeline_") -> R.drawable.lucide_ic_list
    toolName == "ask_user_question" || toolName == "request_user_input" -> R.drawable.lucide_ic_message_circle
    toolName.startsWith("schedule_") || toolName.startsWith("job_") -> R.drawable.lucide_ic_clock
    toolName.startsWith("subagent") || toolName == "list_agents" || toolName == "send_message" || toolName == "session_send_message" || toolName == "interrupt_agent" || toolName == "wait_agent" || toolName == "spawn_teammate" || toolName == "list_subagent_models" -> R.drawable.lucide_ic_users
    toolName == "skill" -> R.drawable.lucide_ic_sparkle
    toolName == "present" -> R.drawable.lucide_ic_file_text
    toolName == "workflow" || toolName == "ralph" -> R.drawable.lucide_ic_branch
    toolName == "plugin_manager" || toolName == "plugin_market" || toolName.startsWith("cordis_") -> R.drawable.lucide_ic_plugin
    toolName == "cua" || toolName.startsWith("stagehand_") -> R.drawable.lucide_ic_play
    else -> R.drawable.lucide_ic_sparkle
}

private fun directToolHasDetail(toolName: String, argsJson: String, result: String, hasImages: Boolean, done: Boolean): Boolean {
    val hasResult = result.isNotBlank() || hasImages
    return when (toolRowVariant(toolName)) {
        ToolRowVariant.Read -> if (toolName == "read_image") hasResult else result.isNotBlank()
        ToolRowVariant.Bash -> argsJson.isNotBlank() || hasResult
        ToolRowVariant.Write, ToolRowVariant.Edit -> argsJson.isNotBlank() || hasResult
        ToolRowVariant.Search -> result.isNotBlank()
        ToolRowVariant.Code -> argsJson.isNotBlank() || hasResult
        ToolRowVariant.Others -> hasResult || (done && argsJson.isNotBlank())
    }
}

@Composable
internal fun ToolSourceCodeRow(row: ChatRow, running: Boolean, initialExpanded: Boolean? = null) {
    val p = LocalDshPalette.current
    var expanded by remember(row.key + ":code") { mutableStateOf(initialExpanded ?: false) }
    val isCodeTool = row.toolName == "run_code" || row.toolName == "cua_run_code"
    val source = if (isCodeTool) {
        toolArgsObject(row.toolArgs)?.optString("code").orEmpty().ifBlank { row.toolArgs }
    } else {
        row.toolArgs
    }
    val output = row.toolResult
    val expandable = source.isNotBlank() || output.isNotBlank()
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = R.drawable.lucide_ic_code,
            title = "源代码",
            summary = "",
            expanded = expanded,
            expandable = expandable,
            onClick = { if (expandable) expanded = !expanded },
            running = running,
        )
        if (expanded && expandable) {
            if (source.isNotBlank()) {
                Box(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    ChatCodeBlock(
                        code = source.take(12000),
                        language = if (isCodeTool) "typescript" else null,
                        style = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp),
                    )
                }
            }
            if (output.isNotBlank()) {
                ToolIoCard(output = output.take(12000))
            }
        }
    }
}

@Composable
internal fun ToolSubCallRow(
    activity: NativeClientActivity?,
    sessionId: String,
    sub: ChatSubCall,
    cwd: String,
    home: String,
    userQuestions: UserQuestionsProjection = UserQuestionsProjection(),
    onOpenFile: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    initialExpanded: Boolean? = null,
) {
    val p = LocalDshPalette.current
    var expanded by remember("sub:" + sub.callId) { mutableStateOf(initialExpanded ?: false) }
    val rawPath = toolSummaryPath(sub.name, sub.argsJson)
    val url = toolSummaryUrl(sub.name, sub.argsJson)
    val displaySummary = when {
        rawPath != null -> displayToolPath(rawPath, cwd, home)
        url != null -> url
        toolTitleLabel(sub.name) == "工具调用" -> chatToolSummary(sub.name, sub.argsJson, emptyList())
        else -> toolSummaryBase(sub.name, sub.argsJson)
    }
    val summary = if (sub.isError) toolFirstLine(sub.result).ifBlank { "失败" } else displaySummary
    val summaryError = sub.isError
    val summaryLink = !summaryError && (rawPath != null || url != null)
    val subRunning = !sub.done && !sub.isError
    val expandable = directToolHasDetail(sub.name, sub.argsJson, sub.result, sub.images.isNotEmpty(), sub.done)
    val suffix = if (!sub.isError) toolContentSizeSuffix(sub.name, sub.argsJson) else null
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = ChatFoldSpec)) {
        ProcessRowHeader(
            iconRes = toolIconRes(sub.name),
            title = toolTitleLabel(sub.name),
            summary = summary,
            expanded = expanded,
            expandable = expandable,
            onClick = { if (expandable) expanded = !expanded },
            running = subRunning,
            summaryLink = summaryLink,
            onSummaryClick = when {
                rawPath != null -> ({ onOpenFile(rawPath) })
                url != null -> ({ onOpenUrl(url) })
                else -> null
            },
            summarySuffix = if (!summary.isNullOrBlank()) suffix else null,
            summaryError = summaryError,
            iconTint = p.textTertiary,
        )
        if (expanded && expandable) {
            ToolDetailBody(
                activity = activity,
                sessionId = sessionId,
                toolName = sub.name,
                argsJson = sub.argsJson,
                result = sub.result,
                images = sub.images,
                isError = sub.isError,
                cwd = cwd,
                home = home,
                callId = sub.callId,
                userQuestions = userQuestions,
                onOpenFile = onOpenFile,
            )
        }
    }
}

@Composable
private fun ToolDetailBody(
    activity: NativeClientActivity?,
    sessionId: String,
    toolName: String,
    argsJson: String,
    result: String,
    toolMeta: String = "",
    callId: String = "",
    userQuestions: UserQuestionsProjection = UserQuestionsProjection(),
    todoBaseline: List<TodoToolItem>? = null,
    images: List<NativeImageRef>,
    isError: Boolean,
    cwd: String,
    home: String,
    onOpenFile: (String) -> Unit = {},
    errorCode: String = "",
    errorName: String = "",
    errorReason: String = "",
) {
    val p = LocalDshPalette.current
    val autoReview = autoReviewDenial(errorName, errorCode, errorReason)
    if (autoReview != null) {
        ToolAutoReviewDeniedCard(autoReview)
        return
    }
    val pathLabel = toolSummaryPath(toolName, argsJson)?.let { displayToolPath(it, cwd, home) }.orEmpty()
    when {
        toolName == "read_image" -> {
            if (images.isNotEmpty()) {
                ToolImageResult(activity, sessionId, images, pathLabel)
            } else if (result.isNotBlank()) {
                ToolIoCard(output = toolReadContent(result).take(12000), errorOutput = isError)
            }
        }
        toolName == "read" -> {
            val content = toolReadContent(result)
            val readMeta = if (!isError) parseReadMeta(toolMeta) else null
            if (content.isNotBlank()) ToolReadCard(pathLabel, content, readMeta)
            else if (argsJson.isNotBlank()) ToolIoCard(input = prettyJson(argsJson))
        }
        toolName == "exit_plan_mode" -> {
            val plan = toolArgsObject(argsJson)?.optString("plan").orEmpty()
            if (plan.isNotBlank()) ToolPlanCard(plan, result, isError)
            else ToolIoCard(input = argsJson.takeIf { it.isNotBlank() }?.let { prettyJson(it).take(8000) }, output = result.takeIf { it.isNotBlank() }?.take(12000), errorOutput = isError)
        }
        toolName == "skill" -> {
            val name = jsonText(toolArgsObject(argsJson), "name")
            if (name.isNotBlank() || result.isNotBlank()) ToolSkillCard(name, result, isError)
            else ToolIoCard(input = argsJson.takeIf { it.isNotBlank() }?.let { prettyJson(it).take(8000) }, output = result.takeIf { it.isNotBlank() }?.take(12000), errorOutput = isError)
        }
        toolName == "todo_write" -> {
            val items = parseTodoToolItems(argsJson)
            if (items != null) ToolTodoCard(items, result, isError, todoBaseline)
            else ToolIoCard(input = argsJson.takeIf { it.isNotBlank() }?.let { prettyJson(it).take(8000) }, output = result.takeIf { it.isNotBlank() }?.take(12000), errorOutput = isError)
        }
        toolName == "ask_user_question" -> {
            val questions = parseAskQuestionArgs(argsJson)
            if (questions != null) {
                val activeCall = callId.isNotBlank() && callId in userQuestions.activeCallIds
                ToolAskQuestionCard(
                    questions = questions,
                    result = result,
                    isError = isError,
                    errorState = askQuestionErrorState(errorCode),
                    active = activeCall,
                    settledAnswers = userQuestions.settledAnswers[callId],
                    projectionAvailable = userQuestions.available,
                )
            } else ToolIoCard(input = argsJson.takeIf { it.isNotBlank() }?.let { prettyJson(it).take(8000) }, output = result.takeIf { it.isNotBlank() }?.take(12000), errorOutput = isError)
        }
        toolRowVariant(toolName) == ToolRowVariant.Bash -> {
            val command = jsonText(toolArgsObject(argsJson), "command").ifBlank { toolSummaryBase(toolName, argsJson) }
            if (command.isNotBlank() || result.isNotBlank()) ToolTerminalCard(command, result)
        }
        toolRowVariant(toolName) == ToolRowVariant.Write || toolRowVariant(toolName) == ToolRowVariant.Edit -> {
            val diffs = resolveToolDiffs(
                toolName = toolName,
                argsJson = argsJson,
                toolMeta = toolMeta,
                isError = isError,
                running = result.isBlank() && !isError,
            )
            if (diffs != null && diffs.isNotEmpty()) {
                ToolDiffsCard(diffs, cwd, home, onOpenFile)
            } else {
                ToolIoCard(input = toolMutationInput(argsJson), output = result.ifBlank { null }, errorOutput = isError)
            }
        }
        toolName == "web_search" -> {
            val card = if (!isError) parseWebSearchMeta(toolMeta) else null
            if (card != null) ToolWebSearchCard(card)
            else if (result.isNotBlank()) ToolIoCard(output = result.take(12000), errorOutput = isError)
            else if (argsJson.isNotBlank()) ToolIoCard(input = prettyJson(argsJson))
        }
        toolName == "web_fetch" -> {
            val friendly = if (isError) webFetchFailureLabel(errorCode) else null
            val card = if (!isError) parseWebFetchMeta(toolMeta) else null
            when {
                friendly != null -> {
                    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
                        Text(friendly, color = p.error, fontSize = 12.5.sp, lineHeight = 19.sp)
                        if (result.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            ToolIoCard(output = result.take(12000), errorOutput = true)
                        }
                    }
                }
                card != null -> ToolWebFetchCard(card, result)
                result.isNotBlank() -> ToolIoCard(output = result.take(12000), errorOutput = isError)
                argsJson.isNotBlank() -> ToolIoCard(input = prettyJson(argsJson))
            }
        }
        toolName == "grep" -> {
            val card = if (!isError) parseGrepMeta(toolMeta) else null
            if (card != null) ToolGrepCard(card, result, onOpenFile)
            else if (result.isNotBlank()) ToolIoCard(output = result.take(12000), errorOutput = isError)
            else if (argsJson.isNotBlank()) ToolIoCard(input = prettyJson(argsJson))
        }
        toolName == "glob" -> {
            val card = if (!isError) parseGlobMeta(toolMeta) else null
            if (card != null) ToolGlobCard(card, result, onOpenFile)
            else if (result.isNotBlank()) ToolIoCard(output = result.take(12000), errorOutput = isError)
            else if (argsJson.isNotBlank()) ToolIoCard(input = prettyJson(argsJson))
        }
        toolRowVariant(toolName) == ToolRowVariant.Search -> {
            if (result.isNotBlank()) ToolIoCard(output = result.take(12000), errorOutput = isError)
            else if (argsJson.isNotBlank()) ToolIoCard(input = prettyJson(argsJson))
        }
        else -> {
            ToolIoCard(
                input = argsJson.takeIf { it.isNotBlank() }?.let { prettyJson(it).take(8000) },
                output = result.takeIf { it.isNotBlank() }?.take(12000),
                errorOutput = isError,
            )
        }
    }
}

@Composable
private fun ToolAskQuestionCard(
    questions: List<AskQuestionToolQuestion>,
    result: String,
    isError: Boolean,
    errorState: AskQuestionErrorState? = null,
    active: Boolean = false,
    settledAnswers: List<AskQuestionToolAnswer>? = null,
    projectionAvailable: Boolean = false,
) {
    val p = LocalDshPalette.current
    val state = remember(questions, result, isError, errorState, active, settledAnswers, projectionAvailable) {
        resolveAskQuestionCardState(
            questions = questions,
            result = result,
            isError = isError,
            errorState = errorState,
            active = active,
            settledAnswers = settledAnswers,
            projectionAvailable = projectionAvailable,
        )
    }
    val paired = state.answers?.let { pairAskQuestionAnswers(questions, it) }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Text(state.header, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        if (state.detail.isNotBlank()) {
            Text(state.detail, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(6.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.selector)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            questions.forEach { question ->
                val answer = state.answers?.firstOrNull { it.id == question.id }
                val lines = paired?.get(question.id) ?: answer?.let { item ->
                    buildList { addAll(item.selected); if (item.custom.isNotBlank()) add(item.custom) }
                }.orEmpty()
                AskQuestionHistoryItem(question, lines)
            }
        }
        if (isError && result.isNotBlank() && errorState == null && !state.closed) {
            Spacer(Modifier.height(6.dp))
            Text(result.take(2000), color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}


@Composable
private fun AskQuestionHistoryItem(question: AskQuestionToolQuestion, lines: List<String>) {
    val p = LocalDshPalette.current
    var detailExpanded by remember(question.id, question.detail) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (question.header.isNotBlank()) {
            Text(question.header, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Text(question.question, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        if (lines.isEmpty()) {
            Text("未回答", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        } else {
            Text(lines.joinToString("\n"), color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
        }
        if (question.options.isNotEmpty()) {
            Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                question.options.forEach { option ->
                    val selected = option.label in lines
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            if (selected) "●" else "○",
                            color = if (selected) p.accent else p.textTertiary,
                            fontSize = 10.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.width(12.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.label,
                                color = if (selected) p.textPrimary else p.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            )
                            if (option.description.isNotBlank()) {
                                Text(option.description, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                }
            }
        }
        if (question.multiSelect) {
            Text("可多选", color = p.textTertiary, fontSize = 10.5.sp, lineHeight = 15.sp)
        }
        if (question.detail.isNotBlank()) {
            val planReview = question.detail.trimStart().startsWith("#") || question.detail.contains("##")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .clickable { detailExpanded = !detailExpanded }.padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (planReview) "计划内容" else "详细说明",
                    color = p.textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Text(if (detailExpanded) "收起" else "展开全文", color = p.accent, fontSize = 11.5.sp)
            }
            if (detailExpanded) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(10.dp))
                        .background(p.bgBase).border(1.dp, p.borderL2, RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    MobileMarkdown(question.detail, imageContext = null)
                }
            }
        }
    }
}

@Composable
private fun ToolGrepCard(card: GrepCard, result: String, onOpenFile: (String) -> Unit) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(grepSearchSummary(card), color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        if (card.files.isEmpty()) {
            Text("无结果", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(10.dp)).background(p.selector)
                    .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(vertical = 4.dp),
            ) {
                card.files.forEachIndexed { fileIndex, file ->
                    Text(
                        file.path,
                        color = p.link,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = DshCodeFontFamily,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { onOpenFile(file.path) }.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    file.matches.forEach { match ->
                        SelectionContainer {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                Text(match.lineNumber.toString(), color = p.textTertiary, fontSize = 11.sp, lineHeight = 18.sp, modifier = Modifier.width(36.dp))
                                Text(
                                    match.line,
                                    color = p.textPrimary,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = DshCodeFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    if (fileIndex != card.files.lastIndex) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(1.dp).background(p.borderL1))
                    }
                }
            }
        }
        ToolSearchRecovery(searchCardRecovery(card.truncated, result))
    }
}

@Composable
private fun ToolGlobCard(card: GlobCard, result: String, onOpenFile: (String) -> Unit) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(globSearchSummary(card), color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        if (card.paths.isEmpty()) {
            Text("无结果", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(10.dp)).background(p.selector)
                    .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(vertical = 4.dp),
            ) {
                card.paths.forEachIndexed { index, path ->
                    Text(
                        path,
                        color = p.link,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = DshCodeFontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { onOpenFile(path) }.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    if (index != card.paths.lastIndex) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(p.borderL1))
                    }
                }
            }
        }
        ToolSearchRecovery(searchCardRecovery(card.truncated, result))
    }
}

@Composable
private fun ToolSearchRecovery(text: String) {
    val p = LocalDshPalette.current
    if (text.isBlank()) return
    Box(
        Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(10.dp)).background(p.selector)
            .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        SelectionContainer {
            Text(
                text.take(12000),
                color = p.textSecondary,
                fontSize = 11.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
            )
        }
    }
}

@Composable
private fun ToolDiffsCard(diffs: List<ToolDiff>, cwd: String, home: String, onOpenFile: (String) -> Unit) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        diffs.forEach { diff ->
            val rows = remember(diff) { toolDiffStyledRows(diff.oldText, diff.newText) }
            val stats = remember(rows) { toolDiffStats(rows) }
            var expanded by remember(diff) { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.codeBg)
                    .border(0.5.dp, p.borderL1, RoundedCornerShape(10.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        displayToolPath(diff.path, cwd, home),
                        color = p.link,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = DshCodeFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { onOpenFile(diff.path) },
                    )
                    if (stats.added > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text("+" + stats.added, color = p.success, fontSize = 11.sp, lineHeight = 18.sp, fontFamily = DshCodeFontFamily)
                    }
                    if (stats.removed > 0) {
                        Spacer(Modifier.width(4.dp))
                        Text("-" + stats.removed, color = p.error, fontSize = 11.sp, lineHeight = 18.sp, fontFamily = DshCodeFontFamily)
                    }
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
                val visibleRows = visibleToolDiffRows(rows, expanded)
                SelectionContainer {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    visibleRows.forEach { line ->
                        val textColor = when (line.kind) {
                            ToolDiffLineKind.Add -> p.success
                            ToolDiffLineKind.Remove -> p.error
                            ToolDiffLineKind.Context -> p.textSecondary
                        }
                        val prefix = when (line.kind) {
                            ToolDiffLineKind.Add -> "+"
                            ToolDiffLineKind.Remove -> "-"
                            ToolDiffLineKind.Context -> " "
                        }
                        val highlightColor = when (line.kind) {
                            ToolDiffLineKind.Add -> p.success.copy(alpha = 0.22f)
                            ToolDiffLineKind.Remove -> p.error.copy(alpha = 0.22f)
                            ToolDiffLineKind.Context -> Color.Transparent
                        }
                        val marked = remember(line, highlightColor) {
                            buildAnnotatedString {
                                append(line.text.ifEmpty { " " })
                                if (line.wordRanges.isNotEmpty() && line.text.isNotEmpty()) {
                                    line.wordRanges.forEach { range ->
                                        val start = range.first.coerceIn(0, line.text.length)
                                        val end = (range.last + 1).coerceIn(start, line.text.length)
                                        if (end > start) addStyle(SpanStyle(background = highlightColor), start, end)
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.Top) {
                            Text(prefix, color = textColor, fontSize = 11.5.sp, lineHeight = 17.sp, fontFamily = DshCodeFontFamily, modifier = Modifier.width(14.dp))
                            Text(
                                marked,
                                color = textColor,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                fontFamily = DshCodeFontFamily,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                }
                val hidden = hiddenToolDiffRowCount(rows, expanded)
                if (hidden > 0) {
                    Text(
                        "展开其余 " + hidden + " 行",
                        color = p.accent,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { expanded = true }
                            .padding(start = 10.dp, end = 10.dp, top = 3.dp, bottom = 8.dp),
                    )
                } else if (rows.size > TOOL_DIFF_COLLAPSED_LINES && expanded) {
                    Text(
                        "收起",
                        color = p.accent,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { expanded = false }
                            .padding(start = 10.dp, end = 10.dp, top = 3.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolWebSearchCard(card: WebSearchCard) {
    val p = LocalDshPalette.current
    val uriHandler = LocalUriHandler.current
    fun openUrl(url: String) {
        runCatching { uriHandler.openUri(url) }
    }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val answer = card.answer?.takeIf { it.isNotBlank() }
        if (answer != null) {
            SelectionContainer { MobileMarkdown(answer) }
        }
        if (card.truncated && card.sources.isNotEmpty()) {
            Text("来源列表已截断", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
        if (card.sources.isEmpty() && answer == null) {
            Text("未找到结果", color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
        }
        if (card.sources.isNotEmpty()) {
            Text("来源", color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.selector)
                    .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)),
            ) {
                card.sources.forEachIndexed { index, source ->
                    Column(
                        Modifier.fillMaxWidth().clickable { openUrl(source.url) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            webSearchSourceTitle(source),
                            color = p.link,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(source.url, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (source.snippet.isNotBlank()) {
                            Text(source.snippet, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (source.publishedAt.isNotBlank()) {
                            Text(source.publishedAt, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                        }
                    }
                    if (index != card.sources.lastIndex) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(p.borderL1))
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolWebFetchCard(card: WebFetchCard, result: String) {
    val p = LocalDshPalette.current
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "HTTP " + card.statusCode,
                color = if (card.statusCode in 200..299) p.success else p.error,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            if (card.truncated) {
                Spacer(Modifier.width(8.dp))
                Text("内容已截断", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
        Text(
            card.url,
            color = p.link,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable { runCatching { uriHandler.openUri(card.url) } },
        )
        if (result.isNotBlank()) {
            ToolIoCard(output = result.take(12000), errorOutput = false)
        }
    }
}

@Composable
private fun ToolAutoReviewDeniedCard(denial: AutoReviewDenial) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Text(denial.summary, color = p.error, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        Text(denial.message, color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun ToolTodoCard(
    items: List<TodoToolItem>,
    result: String,
    isError: Boolean,
    baseline: List<TodoToolItem>? = null,
) {
    val p = LocalDshPalette.current
    val diff = remember(items, baseline) { buildTodoDiff(items, baseline) }
    var unchangedExpanded by remember(items, baseline) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Text(todoToolSummary(items), color = p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        Text(diff.summary + " · " + diff.caption, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(6.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.selector)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (diff.rows.isEmpty() && diff.unchanged.isEmpty()) {
                Text(
                    if (!diff.previousKnown && items.isEmpty()) "任务清单为空" else "清单没有变化",
                    color = p.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
            diff.rows.forEach { row ->
                TodoDiffItemRow(row.item, row.change, row.previousStatus)
            }
            if (diff.unchanged.isNotEmpty()) {
                Text(
                    if (unchangedExpanded) "收起未变化" else diff.unchanged.size.toString() + " 项未变化",
                    color = p.accent,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .clickable { unchangedExpanded = !unchangedExpanded }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                )
                if (unchangedExpanded) {
                    diff.unchanged.forEach { item -> TodoDiffItemRow(item, null, "") }
                }
            }
        }
        if (isError && result.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(result.take(2000), color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun TodoDiffItemRow(item: TodoToolItem, change: TodoDiffChange?, previousStatus: String) {
    val p = LocalDshPalette.current
    val removed = change == TodoDiffChange.Removed
    val (iconRes, baseTint) = when (item.status) {
        "completed" -> R.drawable.lucide_ic_check to p.success
        "in_progress" -> R.drawable.lucide_ic_loader to p.accent
        else -> R.drawable.lucide_ic_circle to p.textTertiary
    }
    val tint = if (removed) p.error else baseTint
    val doneLook = removed || item.status == "completed"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Icon(painterResource(iconRes), contentDescription = null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(14.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.content,
                color = if (doneLook) p.textTertiary else p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textDecoration = if (doneLook) TextDecoration.LineThrough else null,
            )
            if (change != null) {
                val detail = when (change) {
                    TodoDiffChange.Added -> todoDiffChangeLabel(change)
                    TodoDiffChange.Updated -> todoStatusLabel(previousStatus) + " → " + todoStatusLabel(item.status) + " · " + todoDiffChangeLabel(change)
                    TodoDiffChange.Moved -> todoDiffChangeLabel(change) + " · " + todoStatusLabel(item.status)
                    TodoDiffChange.Removed -> todoDiffChangeLabel(change) + " · " + todoStatusLabel(item.status)
                }
                Text(
                    detail,
                    color = if (removed) p.error else p.accent,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun ToolSkillCard(name: String, output: String, isError: Boolean) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        if (name.isNotBlank()) {
            Text(name, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
        }
        if (output.isNotBlank()) {
            ChatCodeBlock(
                code = output.take(12000),
                language = null,
                style = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp),
                bannerTitle = "说明",
            )
        } else if (isError) {
            Text("技能加载失败", color = p.error, fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun ToolPlanCard(plan: String, result: String, isError: Boolean) {
    val p = LocalDshPalette.current
    val title = remember(plan) { planMarkdownTitle(plan) }
    val clipboard = LocalClipboardManager.current
    var fullScreen by remember(plan) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(
                "全屏查看",
                color = p.accent,
                fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { fullScreen = true }.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            ChatCopyIconButton(
                text = plan,
                onCopy = { clipboard.setText(AnnotatedString(plan)) },
                size = 28.dp,
                iconSize = 14.dp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(12.dp))
                .background(p.selector).border(1.dp, p.borderL2, RoundedCornerShape(12.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            SelectionContainer { MobileMarkdown(plan, imageContext = null) }
        }
        if (result.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    result.take(2000),
                    color = if (isError) p.error else p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
    if (fullScreen) {
        PlanFullScreenDialog(plan = plan, title = title, onDismiss = { fullScreen = false })
    }
}

/** 计划全文全屏查看：聊天工具行展开后仍可点击打开，标题栏支持复制 Markdown 与关闭。 */
@Composable
private fun PlanFullScreenDialog(plan: String, title: String, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(p.bgBase)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    "分享",
                    color = p.accent,
                    fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        if (!sharePlanText(context, title, plan)) {
                            Toast.makeText(context, "没有可用的分享目标", Toast.LENGTH_SHORT).show()
                        }
                    }.padding(horizontal = 8.dp, vertical = 6.dp),
                )
                ChatCopyIconButton(
                    text = plan,
                    onCopy = { clipboard.setText(AnnotatedString(plan)) },
                    size = 32.dp,
                    iconSize = 16.dp,
                )
                MobIconButton(
                    iconRes = R.drawable.lucide_ic_x,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                    size = 32.dp,
                    iconSize = 18.dp,
                    tint = p.textSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                MobileMarkdown(plan, imageContext = null)
            }
        }
    }
}

@Composable
private fun ToolImageResult(
    activity: NativeClientActivity?,
    sessionId: String,
    images: List<NativeImageRef>,
    pathLabel: String,
) {
    val p = LocalDshPalette.current
    val metaLabel = images.firstOrNull()?.let { parseReadImageMeta(it.attachmentJson) }?.let(::readImageMetaLabel).orEmpty()
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        if (activity != null) {
            ChatImageGallery(activity = activity, sessionId = sessionId, images = images, alignEnd = false)
        }
        if (pathLabel.isNotBlank()) {
            Text(
                pathLabel,
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = DshCodeFontFamily,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (metaLabel.isNotBlank()) {
            Text(
                metaLabel,
                color = p.textTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = if (pathLabel.isNotBlank()) 2.dp else 4.dp),
            )
        }
    }
}

@Composable
private fun ToolReadCard(pathLabel: String, content: String, meta: ReadCardMeta? = null) {
    val formatted = meta?.let { formatReadCardLines(it) }.orEmpty().ifBlank { content.take(12000) }
    val window = meta?.let { readWindowLabel(it) }
    val banner = listOf(pathLabel, window.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
    Box(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        ChatCodeBlock(
            code = formatted,
            language = meta?.lang?.takeIf { it.isNotBlank() },
            style = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp),
            bannerTitle = banner,
        )
    }
}

@Composable
private fun ToolTerminalCard(command: String, output: String) {
    val p = LocalDshPalette.current
    val status = remember(output) { parseTerminalOutputStatus(output) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)
            .clip(shape).border(0.5.dp, p.borderL1, shape).background(p.codeBg),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
            Text(
                ">",
                color = p.textTertiary,
                fontFamily = DshCodeFontFamily,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(end = 8.dp),
            )
            SelectionContainer(Modifier.weight(1f)) {
                Text(
                    command.ifBlank { " " },
                    color = p.textSecondary,
                    fontFamily = DshCodeFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            status.label?.let { label ->
                Spacer(Modifier.width(8.dp))
                Text(
                    label,
                    color = p.error,
                    fontSize = 11.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.selector).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        if (status.output.isNotBlank()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
            SelectionContainer {
                Text(
                    status.output.take(12000),
                    color = if (status.failed) p.error else p.textTertiary,
                    fontFamily = DshCodeFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                        .heightIn(max = 224.dp).verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Composable
private fun ToolIoCard(
    input: String? = null,
    output: String? = null,
    errorOutput: Boolean = false,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp)
            .clip(shape).border(0.5.dp, p.borderL1, shape).background(p.codeBg),
    ) {
        if (!input.isNullOrBlank()) ToolIoSection("输入", input, false)
        if (!input.isNullOrBlank() && !output.isNullOrBlank()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
        }
        if (!output.isNullOrBlank()) ToolIoSection("输出", output, errorOutput)
    }
}

@Composable
private fun ToolIoSection(label: String, text: String, error: Boolean) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Text(
            label,
            color = p.textTertiary,
            fontFamily = DshCodeFontFamily,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier.widthIn(min = 30.dp).padding(end = 14.dp),
        )
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                text,
                color = if (error) p.error else p.textSecondary,
                fontFamily = DshCodeFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}

/** write/edit 的输入视图（web DiffBlock 的轻量近似）：old/new 显示为 -/+，否则 content/patch。 */
private fun toolMutationInput(argsJson: String): String {
    val obj = toolArgsObject(argsJson) ?: return prettyJson(argsJson)
    val old = jsonText(obj, "old_string")
    val new = jsonText(obj, "new_string")
    if (old.isNotBlank() || new.isNotBlank()) {
        val removed = old.lineSequence().joinToString("\n") { "- " + it }
        val added = new.lineSequence().joinToString("\n") { "+ " + it }
        return listOf(removed, added).filter { it.isNotBlank() }.joinToString("\n")
    }
    val content = jsonText(obj, "content")
    if (content.isNotBlank()) return content
    val patch = jsonText(obj, "patch")
    if (patch.isNotBlank()) return patch
    return prettyJson(argsJson)
}

@Composable
private fun ChatAssistantRow(
    activity: NativeClientActivity,
    sessionId: String,
    row: ChatRow,
    imageContext: MarkdownImageContext?,
    streaming: Boolean = false,
    mentionPaths: List<String> = emptyList(),
    onOpenMention: ((String) -> Unit)? = null,
    onOpenSessionRef: ((String) -> Unit)? = null,
) {
    val defaultUriHandler = LocalUriHandler.current
    val mentionHandler = remember(defaultUriHandler, mentionPaths, onOpenMention, onOpenSessionRef) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val path = decodeDshFileUri(uri)
                val mentionSessionId = decodeCanonicalSessionReferenceUri(uri)
                when {
                    path != null && onOpenMention != null -> onOpenMention(path)
                    mentionSessionId != null && onOpenSessionRef != null -> onOpenSessionRef(mentionSessionId)
                    else -> runCatching { defaultUriHandler.openUri(uri) }
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        if (row.text.isNotBlank()) {
            val displayText = remember(row.text, mentionPaths) {
                normalizeSessionReferencesForMarkdown(rewriteMarkdownFileMentions(row.text, mentionPaths))
            }
            val hasCustomHandler = (mentionPaths.isNotEmpty() && onOpenMention != null) || onOpenSessionRef != null
            if (hasCustomHandler) {
                CompositionLocalProvider(LocalUriHandler provides mentionHandler) {
                    SelectionContainer {
                        MobileMarkdown(displayText, imageContext = imageContext, streaming = streaming)
                    }
                }
            } else {
                SelectionContainer {
                    MobileMarkdown(displayText, imageContext = imageContext, streaming = streaming)
                }
            }
        }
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
private fun FileMentionPanel(
    query: String,
    candidates: List<FileMentionCandidate>,
    sessionCandidates: List<SessionMentionCandidate>,
    loading: Boolean,
    error: String?,
    onPick: (FileMentionCandidate) -> Unit,
    onPickSession: (SessionMentionCandidate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape).padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("引用文件 / 对话", color = p.textTertiary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.size(12.dp))
        }
        if (error != null) {
            Text("文件搜索失败：$error", color = p.error, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        when {
            query.isBlank() -> Text("继续输入以筛选工作区文件或对话（空格路径可用引号）", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            candidates.isEmpty() && sessionCandidates.isEmpty() && loading -> Text("正在搜索工作区文件与对话…", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            candidates.isEmpty() && sessionCandidates.isEmpty() -> Text("无匹配文件或对话；发送将保留当前 @ 文本", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            else -> Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                if (candidates.isNotEmpty()) {
                    Text("文件", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                    candidates.forEach { candidate -> FileMentionRow(candidate, onClick = { onPick(candidate) }) }
                }
                if (sessionCandidates.isNotEmpty()) {
                    Text("对话", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                    sessionCandidates.forEach { candidate -> SessionMentionRow(candidate, onClick = { onPickSession(candidate) }) }
                }
            }
        }
    }
}

@Composable
private fun FileMentionRow(candidate: FileMentionCandidate, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (candidate.isDirectory) R.drawable.lucide_ic_folder else R.drawable.lucide_ic_file_text),
            null,
            tint = p.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(candidate.path, color = p.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (candidate.isDirectory) {
            Text("目录", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun SessionMentionRow(candidate: SessionMentionCandidate, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.lucide_ic_message_circle), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(candidate.label, color = p.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("对话", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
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
    val presentation = approvalCardPresentation(interaction.request)
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.inputMajor).border(1.dp, p.warnSecondary, shape)) {
        Row(Modifier.fillMaxWidth().background(p.warnTertiary).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(p.warn))
            Spacer(Modifier.width(8.dp))
            Text("等待审批", color = p.warn, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(presentation.toolLabel, color = p.textTertiary, fontSize = 12.sp)
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Text(presentation.title, color = p.textPrimary, fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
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
    val maxCardHeight = (LocalConfiguration.current.screenHeightDp * 0.62f).coerceAtLeast(400f).dp
    Column(Modifier.fillMaxWidth().heightIn(max = maxCardHeight).clip(shape).background(p.inputMajor).border(1.dp, p.borderL3, shape)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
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
        val detailText = q.optString("detail").trim()
        var detailExpanded by remember(interaction.eventId, qid) { mutableStateOf(true) }
        if (detailText.isNotBlank()) {
            val planReview = q.optJSONObject("intent")?.optString("kind").orEmpty() == "plan-review"
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable { detailExpanded = !detailExpanded }.padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (planReview) "计划内容" else "详细说明", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (detailExpanded) "收起" else "展开全文", color = p.accent, fontSize = 12.sp)
            }
            if (detailExpanded) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(RoundedCornerShape(12.dp))
                        .background(p.selector).border(1.dp, p.borderL2, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    MobileMarkdown(detailText, imageContext = null)
                }
            }
        }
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
}

