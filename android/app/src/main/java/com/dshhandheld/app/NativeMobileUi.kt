package com.dshhandheld.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mikepenz.markdown.compose.MarkdownElement
import com.mikepenz.markdown.compose.components.MarkdownComponents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.intellij.markdown.ast.ASTNode
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshStreamEvent

// ── 共享数据模型（新移动 web 对齐 UI）────────────────────────────────────

internal data class MobileModelOption(
    val provider: String,
    val id: String,
    val name: String,
    val efforts: List<String> = emptyList(),
    val defaultEffort: String = "",
    val badge: String = "",
    val effortNames: Map<String, String> = emptyMap(),
)

internal data class MobileModelGroup(val id: String, val name: String, val models: List<MobileModelOption>)

/** models/catalog 的 badge 可能是字符串，也可能是 {text, tone} 对象（web 用 tone 上色）；UI chip 只显示文本。 */
private fun parseModelBadge(model: JSONObject): String {
    val obj = model.optJSONObject("badge")
    if (obj != null) {
        val text = obj.optString("text").trim()
        if (text.isNotEmpty() && text != "null") return text
        val label = obj.optString("label").trim()
        if (label.isNotEmpty() && label != "null") return label
        return ""
    }
    val raw = model.optString("badge", "").trim()
    return if (raw.startsWith("{") || raw == "null") "" else raw
}

internal data class MobileModelChoice(
    val provider: String,
    val model: String,
    val name: String,
    val effort: String = "",
    val badge: String = "",
    val effortLabel: String = "",
)

internal fun mobileModelChoice(provider: String, option: MobileModelOption, effort: String = "", badge: String = option.badge): MobileModelChoice =
    MobileModelChoice(provider, option.id, option.name, effort, badge, option.effortNames[effort] ?: effort)

internal data class MobilePermissionOption(val value: String, val name: String, val description: String = "")

internal data class MobilePresetOption(val id: String, val name: String, val isDefault: Boolean = false)

internal data class MobileBootstrap(
    val themeMode: DshThemeMode = DshThemeMode.System,
    val modelGroups: List<MobileModelGroup> = emptyList(),
    val defaultModel: MobileModelChoice? = null,
    val permissionOptions: List<MobilePermissionOption> = emptyList(),
    val defaultPermission: String = "workspace-write",
    val presets: List<MobilePresetOption> = emptyList(),
    val defaultPreset: String = "ptc",
    /** ui-conversation.busyEnter：运行中 Enter/发送按钮的默认投递方式（queue / steer）。 */
    val busyEnter: String = "queue",
    /** ui-settings.enabled：显示本轮代码改动卡片（Web 的 developerTools.enabled；手机默认开启）。 */
    val developerTools: Boolean = true,
    /** ui-chat.transcriptView 对应的 programCallsOpen（仅 verbose 展开程序调用根）。 */
    val programCallsOpen: Boolean = false,
    /** ui-chat.transcriptView 对应的 settledReasoningPreview（compact 隐藏已完成思考预览）。 */
    val settledReasoningPreview: Boolean = true,
)

internal fun mobilePermissionLabel(value: String, options: List<MobilePermissionOption>): String {
    options.firstOrNull { it.value == value }?.let { return it.name }
    return when (value) {
        "read-only" -> "仅可查看"
        "workspace-write" -> "工作区内修改"
        "danger-full-access" -> "完全权限"
        else -> value.ifBlank { "工作区内修改" }
    }
}

internal suspend fun loadMobileBootstrap(activity: NativeClientActivity): MobileBootstrap {
    var themeMode = DshThemeMode.System
    var defaultPermission = "workspace-write"
    var defaultPreset = "ptc"
    var busyEnter = "queue"
    var developerTools = true
    var transcriptView = "detailed"
    runCatching {
        val root = JSONObject(activity.settingsDescribe())
        val namespaces = root.optJSONArray("namespaces") ?: JSONArray()
        for (i in 0 until namespaces.length()) {
            val ns = namespaces.optJSONObject(i) ?: continue
            val name = ns.optString("ns")
            val value = ns.optJSONObject("value") ?: continue
            when (name) {
                "ui-theme" -> themeMode = when (value.optString("preference")) {
                    "light" -> DshThemeMode.Light
                    "dark" -> DshThemeMode.Dark
                    else -> DshThemeMode.System
                }
                "permission" -> value.optString("defaultPreset").takeIf { it.isNotBlank() }?.let { defaultPermission = it }
                "agent-preset-registry" -> value.optString("selectedDefault").takeIf { it.isNotBlank() }?.let { defaultPreset = it }
                "ui-conversation" -> busyEnter = normalizeBusyEnter(value.optString("busyEnter"))
                "ui-chat" -> transcriptView = normalizeTranscriptView(value.optString("transcriptView"))
                "ui-settings" -> developerTools = value.optBoolean("enabled", true)
            }
        }
    }
    var groups: List<MobileModelGroup> = emptyList()
    var defaultModel: MobileModelChoice? = null
    runCatching {
        val catalog = JSONObject(activity.modelsCatalog())
        val arr = catalog.optJSONArray("groups") ?: JSONArray()
        val parsed = ArrayList<MobileModelGroup>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val gid = g.optString("id")
            val modelsArr = g.optJSONArray("models") ?: JSONArray()
            val models = ArrayList<MobileModelOption>()
            for (j in 0 until modelsArr.length()) {
                val m = modelsArr.optJSONObject(j) ?: continue
                val reasoning = m.optJSONObject("reasoning")
                val efforts = ArrayList<String>()
                val effortNames = LinkedHashMap<String, String>()
                reasoning?.optJSONArray("efforts")?.let { list ->
                    for (k in 0 until list.length()) {
                        val item = list.opt(k)
                        if (item is JSONObject) {
                            val id = item.optString("id").trim()
                            if (id.isNotEmpty()) {
                                efforts += id
                                effortNames[id] = item.optString("name").trim().ifEmpty { id }
                            }
                        } else {
                            val id = item?.toString()?.trim().orEmpty()
                            if (id.isNotEmpty() && id != "null") {
                                efforts += id
                                effortNames[id] = id
                            }
                        }
                    }
                }
                models += MobileModelOption(
                    provider = gid,
                    id = m.optString("id"),
                    name = m.optString("name").ifBlank { m.optString("id") },
                    efforts = efforts,
                    defaultEffort = reasoning?.optString("defaultEffort", "").orEmpty(),
                    badge = parseModelBadge(m),
                    effortNames = effortNames,
                )
            }
            if (models.isNotEmpty()) parsed += MobileModelGroup(gid, g.optString("name").ifBlank { gid }, models)
        }
        groups = parsed
        val d = catalog.optJSONObject("default")
        if (d != null) {
            val provider = d.optString("provider")
            val model = d.optString("model")
            val option = parsed.flatMap { it.models }.firstOrNull { it.provider == provider && it.id == model }
            // 目录 default 可能省略 reasoningEffort，回退到该模型声明的 defaultEffort（web 同样显示默认等级）。
            val effort = d.optString("reasoningEffort", "").ifBlank { option?.defaultEffort.orEmpty() }
            defaultModel = MobileModelChoice(
                provider,
                model,
                option?.name ?: model,
                effort,
                option?.badge.orEmpty(),
                option?.effortNames?.get(effort) ?: effort,
            )
        }
    }
    var permissions: List<MobilePermissionOption> = emptyList()
    runCatching {
        val cat = JSONObject(activity.permissionPresetsCatalog())
        val options = cat.optJSONArray("options") ?: JSONArray()
        val parsed = ArrayList<MobilePermissionOption>()
        for (i in 0 until options.length()) {
            val o = options.optJSONObject(i) ?: continue
            val v = o.optString("value")
            if (v.isNotBlank()) parsed += MobilePermissionOption(v, o.optString("name").ifBlank { mobilePermissionLabel(v, emptyList()) }, o.optString("description", ""))
        }
        permissions = parsed
        cat.optString("defaultPreset").takeIf { it.isNotBlank() }?.let { defaultPermission = it }
    }
    var presets: List<MobilePresetOption> = emptyList()
    runCatching {
        val list = JSONObject(activity.agentPresetsList()).optJSONArray("presets") ?: JSONArray()
        val parsed = ArrayList<MobilePresetOption>()
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val id = p.optString("id")
            if (id.isBlank() || p.optBoolean("broken")) continue
            val isDefault = p.optBoolean("isDefault")
            parsed += MobilePresetOption(id, p.optString("name").ifBlank { id }, isDefault)
            if (isDefault) defaultPreset = id
        }
        presets = parsed
    }
    return MobileBootstrap(themeMode, groups, defaultModel, permissions, defaultPermission, presets, defaultPreset, busyEnter, developerTools, transcriptProgramCallsOpen(transcriptView), transcriptSettledReasoningPreview(transcriptView))
}

// ── 根壳 ────────────────────────────────────────────────────────────────

@Composable
internal fun MobileDshRoot(activity: NativeClientActivity) {
    var themeMode by remember { mutableStateOf(DshThemeMode.System) }
    LaunchedEffect(Unit) {
        val bootstrap = withContext(Dispatchers.IO) { runCatching { loadMobileBootstrap(activity) }.getOrNull() }
        if (bootstrap != null) themeMode = bootstrap.themeMode
    }
    DshMobileTheme(themeMode) {
        MobileDshApp(activity, themeMode) { themeMode = it }
    }
}

/** 分支成功后从最新会话列表里找到子会话；空 id/列表尚未包含时返回 null（调用方退回刷新）。 */
internal fun findForkedSession(sessions: List<NativeSessionItem>, childId: String): NativeSessionItem? =
    if (childId.isBlank()) null else sessions.firstOrNull { it.sessionId == childId }

/** 子智能体面包屑里显示的父会话名；无有效标题时退回「父会话」。 */
internal fun mobileSessionParentTitle(parent: NativeSessionItem): String =
    parent.title.takeIf { it.isNotBlank() && it != parent.sessionId } ?: "父会话"

private enum class MobileRightTab { Start, Files, Terminal, Team }
private enum class MobilePicker { Model, Permission, Workspace, Preset }

@Composable
private fun MobileDshApp(activity: NativeClientActivity, themeMode: DshThemeMode, onThemeModeChange: (DshThemeMode) -> Unit) {
    val palette = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<NativeSessionItem>>(emptyList()) }
    var workspaces by remember { mutableStateOf<List<NativeWorkspace>>(emptyList()) }
    var archivedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pinnedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var bootstrap by remember { mutableStateOf(MobileBootstrap()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var selectedSession by remember { mutableStateOf<NativeSessionItem?>(null) }
    var subagentParent by remember { mutableStateOf<NativeSessionItem?>(null) }
    var sessionReadStates by remember { mutableStateOf<Map<String, SessionReadState>>(emptyMap()) }
    var autoReadAcked by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var modelChoice by remember { mutableStateOf<MobileModelChoice?>(null) }
    var permissionChoice by remember { mutableStateOf("") }
    var presetChoice by remember { mutableStateOf("ptc") }
    var workspaceChoice by remember { mutableStateOf<NativeWorkspace?>(null) }
    var picker by remember { mutableStateOf<MobilePicker?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var automationOpen by remember { mutableStateOf(false) }
    var pluginsOpen by remember { mutableStateOf(false) }
    var jobsOpen by remember { mutableStateOf(false) }
    var rightTab by remember { mutableStateOf<MobileRightTab?>(null) }
    var lastRightTab by remember { mutableStateOf<MobileRightTab?>(null) }
    var lastRightSession by remember { mutableStateOf<NativeSessionItem?>(null) }
    var lastJobsSession by remember { mutableStateOf<NativeSessionItem?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val hostApp = activity.application as? DshApp
    var pendingNotificationSessionId by remember { mutableStateOf<String?>(null) }
    var sharedDraft by remember { mutableStateOf<SharedDraftRequest?>(null) }
    var newConversationRequestId by remember { mutableStateOf<Long?>(null) }
    var openPluginsRequestId by remember { mutableStateOf<Long?>(null) }
    var didRestoreLastSession by remember { mutableStateOf(false) }

    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(2600)
            toast = null
        }
    }

    LaunchedEffect(refreshKey) {
        loading = true
        loadError = null
        try {
            val result = withContext(Dispatchers.IO) {
                val boot = runCatching { loadMobileBootstrap(activity) }.getOrDefault(MobileBootstrap())
                boot to runCatching {
                    val loaded = activity.loadSessions()
                    val snap = runCatching { activity.loadWorkspaceSnapshot() }.getOrNull()
                    val archived = snap?.optJSONArray("archivedSessionIds")?.let { a ->
                        (0 until a.length()).mapNotNull { a.optString(it).takeIf { id -> id.isNotBlank() } }.toSet()
                    } ?: emptySet()
                    val pinned = snap?.optJSONArray("pinnedSessionIds")?.let { a ->
                        (0 until a.length()).mapNotNull { a.optString(it).takeIf { id -> id.isNotBlank() } }.toSet()
                    } ?: emptySet()
                    val ws = ArrayList<NativeWorkspace>()
                    snap?.optJSONArray("items")?.let { items ->
                        for (i in 0 until items.length()) {
                            val w = items.optJSONObject(i) ?: continue
                            val id = w.optString("workspaceId")
                            val ids = w.optJSONArray("sessionIds")?.let { arr ->
                                (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotBlank() } }
                            } ?: emptyList()
                            val path = w.optString("path")
                            val rawTitle = w.optString("title").trim()
                            val title = if (rawTitle.isBlank() || rawTitle == "default-workspace" || rawTitle == path || rawTitle == id) "默认工作区" else rawTitle
                            if (id.isNotBlank()) ws += NativeWorkspace(id, title, path, ids)
                        }
                    }
                    if (ws.isEmpty()) ws += runCatching { activity.loadWorkspaces() }.getOrDefault(emptyList())
                    Triple(loaded, ws, archived to pinned)
                }.getOrThrow()
            }
            bootstrap = result.first
            sessions = result.second.first
            selectedSession = selectedSession?.let { cur ->
                result.second.first.firstOrNull { it.sessionId == cur.sessionId } ?: cur
            }
            workspaces = result.second.second
            archivedIds = result.second.third.first
            pinnedIds = result.second.third.second
            if (modelChoice == null) modelChoice = bootstrap.defaultModel
            if (permissionChoice.isBlank()) permissionChoice = bootstrap.defaultPermission
            if (presetChoice.isBlank()) presetChoice = bootstrap.defaultPreset
            workspaceChoice = workspaceChoice?.let { old -> workspaces.firstOrNull { it.workspaceId == old.workspaceId } } ?: workspaces.firstOrNull()
            loading = false
        } catch (ce: CancellationException) {
            // 刷新/离开组合时 Compose 会取消当前协程；取消不是加载失败，交给新的 LaunchedEffect 继续。
            throw ce
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
            loading = false
        }
    }

    LaunchedEffect(
        selectedSession?.sessionId,
        selectedSession?.modelProvider,
        selectedSession?.model,
        selectedSession?.reasoningEffort,
        selectedSession?.permission,
        selectedSession?.agentPreset,
        bootstrap,
    ) {
        val session = selectedSession ?: return@LaunchedEffect
        val groups = bootstrap.modelGroups
        if (session.model.isNotBlank() && groups.isNotEmpty()) {
            val found = groups.flatMap { g -> g.models.map { g to it } }.firstOrNull { (g, m) -> m.id == session.model && (session.modelProvider.isBlank() || g.id == session.modelProvider) }
            if (found != null) {
                val effort = session.reasoningEffort.ifBlank { found.second.defaultEffort }
                modelChoice = mobileModelChoice(found.first.id, found.second, effort)
            }
        }
        if (session.permission.isNotBlank()) permissionChoice = session.permission
        if (session.agentPreset.isNotBlank()) presetChoice = session.agentPreset
    }

    fun refresh() { refreshKey++ }

    // 与 Web 端 api-session-controller 对齐：由 App 级事件流实时驱动会话列表/当前会话状态，
    // 而非只在手动刷新/重进页面时拉一次快照（手机与 web 同时对同一 run 的状态才同步）。
    val app = activity.application as? DshApp
    LaunchedEffect(app) {
        val events = app?.hostSessionEvents ?: return@LaunchedEffect
        events.collect { event ->
            val updated = applySessionListEvent(sessions, event.name, event.args)
            if (updated != sessions) sessions = updated
            selectedSession?.let { current ->
                val next = updated.firstOrNull { it.sessionId == current.sessionId }
                if (next != null) {
                    if (next != current) selectedSession = next
                } else if (event.name == "api-session/removed" && event.args.optString(0) == current.sessionId) {
                    selectedSession = null
                    hostApp?.clearLastSessionId()
                }
            }
            // 新增/移除会改变 workspace 归属、archived/pinned；events/ready 表示事件流重连，可能漏过通知。
            if (event.name == "api-session/added" || event.name == "api-session/removed" || event.name == "events/ready") {
                refresh()
            }
        }
    }
    // 会话未读状态流（sessionStatus/follow）：baseline 全量替换，changed 单项更新。
    LaunchedEffect(activity.clientGeneration) {
        followSessionReadStatus(activity) { frame ->
            sessionReadStates = applySessionStatusFrame(sessionReadStates, frame)
        }
    }
    // 从后台回到前台时补拉一次快照，补齐后台/事件流断开期间漏掉的会话状态。
    var firstResume by remember { mutableStateOf(true) }
    var appResumed by remember { mutableStateOf(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            appResumed = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_RESUME) {
                if (firstResume) firstResume = false else refresh()
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    fun showToast(message: String) { toast = message }
    fun markSessionUnread(sessionId: String) {
        val previous = sessionReadStates[sessionId]
        if (previous != null) {
            sessionReadStates = sessionReadStates + (sessionId to previous.copy(manualUnread = true))
        }
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    parseSessionMarkEnvelope(
                        activity.rpcEnvelopeRaw("sessionStatus/mark", sessionReadActionArgs(sessionId, "unread").toString()),
                    )
                }.getOrElse { it.message ?: it.javaClass.simpleName }
            }
            if (error != null) {
                if (previous != null) sessionReadStates = sessionReadStates + (sessionId to previous)
                showToast("标记未读失败：$error")
            }
        }
    }
    fun markSessionRead(sessionId: String, completedTurn: Int? = null, showErrors: Boolean = false) {
        val state = sessionReadStates[sessionId] ?: return
        if (!state.unread) return
        val through = completedTurn ?: state.completedTurn
        autoReadAcked = autoReadAcked + (sessionId to state.completedTurn)
        sessionReadStates = sessionReadStates + (
            sessionId to state.copy(
                manualUnread = false,
                readTurn = maxOf(state.readTurn, minOf(through, state.completedTurn)),
            )
        )
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    parseSessionMarkEnvelope(
                        activity.rpcEnvelopeRaw("sessionStatus/mark", sessionReadActionArgs(sessionId, "read", through).toString()),
                    )
                }.getOrElse { it.message ?: it.javaClass.simpleName }
            }
            if (error != null) {
                sessionReadStates = sessionReadStates + (sessionId to state)
                if (showErrors) showToast("标记已读失败：$error")
            }
        }
    }
    fun selectSession(item: NativeSessionItem) {
        selectedSession = item
        drawerOpen = false
        rightTab = null
        jobsOpen = false
        hostApp?.rememberLastSessionId(item.sessionId)
        markSessionRead(item.sessionId)
    }
    fun openSessionReference(sessionId: String) {
        if (sessionId.isBlank()) return
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { activity.loadSessions(includeSubagents = true) }.getOrNull()
            }
            val item = loaded?.firstOrNull { it.sessionId == sessionId }
            if (item != null) {
                sessions = loaded
                selectSession(item)
            } else {
                refresh()
                showToast("未找到该会话，可能已删除或尚未加载")
            }
        }
    }
    // 当前选中会话且应用在前台：新完成轮次自动标记已读；manualUnread 保留给下次显式打开或菜单处理。
    LaunchedEffect(selectedSession?.sessionId, sessionReadStates, appResumed) {
        if (!appResumed) return@LaunchedEffect
        val sessionId = selectedSession?.sessionId ?: return@LaunchedEffect
        val state = sessionReadStates[sessionId] ?: return@LaunchedEffect
        if (state.manualUnread || state.completedTurn <= state.readTurn) return@LaunchedEffect
        if (autoReadAcked[sessionId] == state.completedTurn) return@LaunchedEffect
        markSessionRead(sessionId, state.completedTurn)
    }

    // 任务完成通知点击直达：DshApp 暂存会话 id，原生页加载完会话后选中它（子智能体会话也能打开）。
    LaunchedEffect(hostApp) {
        hostApp?.openSessionRequest?.collect { id ->
            if (!id.isNullOrBlank()) pendingNotificationSessionId = id
        }
    }
    // 其他应用 ACTION_SEND 分享进入：等首页可显示后切到首页并由 Hero 消费为草稿。
    LaunchedEffect(hostApp) {
        hostApp?.sharedDraftRequest?.collect { request ->
            if (request != null) sharedDraft = request
        }
    }
    LaunchedEffect(hostApp) {
        hostApp?.newConversationRequest?.collect { id ->
            if (id != null) newConversationRequestId = id
        }
    }
    LaunchedEffect(newConversationRequestId, loading) {
        val id = newConversationRequestId ?: return@LaunchedEffect
        if (loading) return@LaunchedEffect
        selectedSession = null
        subagentParent = null
        drawerOpen = false
        settingsOpen = false
        automationOpen = false
        pluginsOpen = false
        jobsOpen = false
        rightTab = null
        picker = null
        hostApp?.clearLastSessionId()
        newConversationRequestId = null
        hostApp?.clearNewConversationRequest(id)
    }
    LaunchedEffect(hostApp) {
        hostApp?.openPluginsRequest?.collect { id ->
            if (id != null) openPluginsRequestId = id
        }
    }
    LaunchedEffect(openPluginsRequestId, loading) {
        val id = openPluginsRequestId ?: return@LaunchedEffect
        if (loading) return@LaunchedEffect
        drawerOpen = false
        settingsOpen = false
        automationOpen = false
        jobsOpen = false
        rightTab = null
        picker = null
        pluginsOpen = true
        openPluginsRequestId = null
        hostApp?.clearOpenPluginsRequest(id)
    }
    LaunchedEffect(sharedDraft, loading) {
        if (sharedDraft != null && !loading) {
            selectedSession = null
            subagentParent = null
            drawerOpen = false
            settingsOpen = false
            automationOpen = false
            pluginsOpen = false
            jobsOpen = false
            rightTab = null
            picker = null
            hostApp?.clearLastSessionId()
        }
    }
    LaunchedEffect(pendingNotificationSessionId, loading) {
        val sessionId = pendingNotificationSessionId ?: return@LaunchedEffect
        if (loading) return@LaunchedEffect
        var target = sessions.firstOrNull { it.sessionId == sessionId }
        if (target == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { activity.loadSessions(includeSubagents = true) }.getOrNull()
            }
            target = loaded?.firstOrNull { it.sessionId == sessionId }
        }
        if (target != null) {
            selectSession(target)
        } else {
            toast = "未找到对应的会话"
            if (hostApp?.lastSessionId() == sessionId) hostApp?.clearLastSessionId()
        }
        pendingNotificationSessionId = null
        hostApp?.clearOpenSessionRequest(sessionId)
    }
    // 冷启动/回到原生页：未带通知/分享/新会话/插件直达请求时，恢复上次打开的会话；归档/删除则清空偏好回首页。
    LaunchedEffect(loading, loadError, sessions, archivedIds, pendingNotificationSessionId, sharedDraft, newConversationRequestId, openPluginsRequestId, hostApp) {
        if (didRestoreLastSession || loading || loadError != null) return@LaunchedEffect
        didRestoreLastSession = true
        val blocked = pendingNotificationSessionId != null || sharedDraft != null || newConversationRequestId != null || openPluginsRequestId != null ||
            hostApp?.openSessionRequest?.value != null || hostApp?.sharedDraftRequest?.value != null ||
            hostApp?.newConversationRequest?.value != null || hostApp?.openPluginsRequest?.value != null
        if (blocked || selectedSession != null) return@LaunchedEffect
        val stored = hostApp?.lastSessionId().orEmpty()
        if (stored.isBlank()) return@LaunchedEffect
        if (stored in archivedIds) {
            hostApp?.clearLastSessionId()
            return@LaunchedEffect
        }
        var target = restoredLastSession(stored, sessions, archivedIds, blocked = false)
        if (target == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { activity.loadSessions(includeSubagents = true) }.getOrNull()
            }
            target = restoredLastSession(stored, loaded.orEmpty(), archivedIds, blocked = false)
        }
        if (target != null) selectSession(target) else hostApp?.clearLastSessionId()
    }
    // 子智能体会话：解析父会话（用于聊天页顶部来源面包屑与「返回父会话」；父会话可能也是子智能体）。
    LaunchedEffect(selectedSession?.sessionId, selectedSession?.origin, selectedSession?.parentSessionId, loading) {
        val current = selectedSession
        if (current == null || current.origin != "subagent") {
            subagentParent = null
            return@LaunchedEffect
        }
        if (loading) return@LaunchedEffect
        val parentId = current.parentSessionId
        if (parentId.isBlank()) {
            subagentParent = null
            return@LaunchedEffect
        }
        var found = sessions.firstOrNull { it.sessionId == parentId }
        if (found == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { activity.loadSessions(includeSubagents = true) }.getOrNull()
            }
            found = loaded?.firstOrNull { it.sessionId == parentId }
        }
        subagentParent = found
    }
    fun applyModel(choice: MobileModelChoice) {
        modelChoice = choice
        val current = selectedSession
        val sid = current?.sessionId ?: return
        val subagent = current.origin == "subagent" && current.parentSessionId.isNotBlank()
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (subagent) {
                        activity.subagentSelectModel(sid, choice.provider, choice.model, choice.effort.takeIf { it.isNotBlank() })
                    } else {
                        activity.sessionSelectModel(sid, choice.provider, choice.model, choice.effort.takeIf { it.isNotBlank() })
                    }
                }
                showToast("已切换模型：${choice.name}${if (choice.effortLabel.isNotBlank() || choice.effort.isNotBlank()) " · ${choice.effortLabel.ifBlank { choice.effort }}" else ""}")
                refresh()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                showToast("切换模型失败：${t.message ?: "未知错误"}")
            }
        }
    }
    fun applyPermission(value: String) {
        permissionChoice = value
        val sid = selectedSession?.sessionId ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    activity.permissionPresetsSet(sid, value)
                }
                showToast("权限已切换：${mobilePermissionLabel(value, bootstrap.permissionOptions)}")
                refresh()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                showToast("切换权限失败（会话可能尚未激活）：${t.message ?: "未知错误"}")
            }
        }
    }

    BackHandler(enabled = settingsOpen || automationOpen || pluginsOpen || jobsOpen || rightTab != null || drawerOpen || selectedSession != null) {
        when {
            settingsOpen -> { settingsOpen = false; refresh() }
            automationOpen -> automationOpen = false
            pluginsOpen -> { pluginsOpen = false; refresh() }
            jobsOpen -> jobsOpen = false
            rightTab != null -> rightTab = null
            drawerOpen -> drawerOpen = false
            selectedSession != null -> {
                val current = selectedSession
                val parent = subagentParent
                if (current?.origin == "subagent" && parent != null) {
                    selectSession(parent)
                } else {
                    selectedSession = null
                    hostApp?.clearLastSessionId()
                }
            }
        }
    }

    // 保留关闭动画期间要渲染的目标（右侧面板 / 后台任务面板）：visible 变 false 时仍用最后一次的目标滑动退出。
    SideEffect {
        if (rightTab != null) {
            lastRightTab = rightTab
            lastRightSession = selectedSession
        }
        if (jobsOpen && selectedSession != null) lastJobsSession = selectedSession
    }

    // 按用户要求不做状态栏退避：系统栏由 Activity 沉浸隐藏，顶部不留状态栏空白；仅保留左右/底部（IME）避让。
    Box(Modifier.fillMaxSize().background(palette.bgBase).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
        when {
            settingsOpen -> NativeSettingsScreen(activity, themeMode, onThemeModeChange) {
                settingsOpen = false
                refresh()
            }
            pluginsOpen -> NativePluginsScreen(activity, onClose = { pluginsOpen = false; refresh() })
            automationOpen -> NativeAutomationScreen(activity, onClose = { automationOpen = false; refresh() }, onOpenSession = { sid ->
                scope.launch {
                    val loaded = withContext(Dispatchers.IO) { runCatching { activity.loadSessions() }.getOrDefault(emptyList()) }
                    sessions = loaded
                    val item = loaded.firstOrNull { it.sessionId == sid } ?: NativeSessionItem(sid, sid, "", false, false, System.currentTimeMillis())
                    automationOpen = false
                    selectSession(item)
                }
            })
            else -> {
                if (loading && sessions.isEmpty()) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("正在加载…", color = palette.textTertiary, fontSize = 13.sp)
                    }
                } else if (loadError != null && sessions.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("加载失败", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        Text(loadError ?: "", color = palette.textTertiary, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        MobButton("重试", onClick = { refresh() }, primary = true)
                        Spacer(Modifier.height(8.dp))
                        MobButton("返回连接屏", onClick = { activity.finish() }, primary = false)
                    }
                } else {
                    val session = selectedSession
                    if (session != null) {
                        // 按会话重建整页状态：LazyColumn scroll state/已滚动标记不跨会话复用，打开新会话才能可靠从底部开始。
                        key(session.sessionId) {
                            val chatParent = subagentParent?.takeIf { it.sessionId == session.parentSessionId }
                            NativeMobileChatScreen(
                                activity = activity,
                                session = session,
                                modelLabel = mobileModelLabel(modelChoice),
                                modelBadge = mobileModelBadge(modelChoice),
                                permissionLabel = mobilePermissionLabel(permissionChoice, bootstrap.permissionOptions),
                                onModelClick = { picker = MobilePicker.Model },
                                onPermissionClick = { picker = MobilePicker.Permission },
                                onOpenDrawer = { drawerOpen = true },
                                onOpenRightPanel = { rightTab = MobileRightTab.Start },
                                onOpenJobs = { jobsOpen = true },
                                onSessionsRefresh = { refresh() },
                                onOpenSessionReference = { sid -> openSessionReference(sid) },
                                onSessionForked = { childId ->
                                    scope.launch {
                                        val loaded = withContext(Dispatchers.IO) {
                                            runCatching { activity.loadSessions() }.getOrNull()
                                        }
                                        val item = loaded?.let { findForkedSession(it, childId) }
                                        if (item != null) {
                                            sessions = loaded
                                            selectSession(item)
                                        } else {
                                            // 事件流/列表尚未包含子会话：退回刷新，稍后可在侧栏选择。
                                            refresh()
                                        }
                                    }
                                },
                                onToast = { showToast(it) },
                                busyEnter = bootstrap.busyEnter,
                                programCallsOpen = bootstrap.programCallsOpen,
                                settledReasoningPreview = bootstrap.settledReasoningPreview,
                                showCodeDiff = bootstrap.developerTools,
                                onSessionModel = { provider, model, effort ->
                                    val resolved = resolveMobileModelChoice(bootstrap.modelGroups, provider, model, effort)
                                    if (resolved != null && (modelChoice?.provider != resolved.provider || modelChoice?.model != resolved.model || modelChoice?.effort != resolved.effort)) {
                                        modelChoice = resolved
                                    }
                                },
                                onBackHome = { selectedSession = null; hostApp?.clearLastSessionId() },
                                subagentParentTitle = chatParent?.let { mobileSessionParentTitle(it) }.orEmpty(),
                                onOpenSubagentParent = chatParent?.let { parent -> { selectSession(parent) } },
                            )
                        }
                    } else {
                        MobileHeroScreen(
                            activity = activity,
                            bootstrap = bootstrap,
                            workspaces = workspaces,
                            workspaceChoice = workspaceChoice,
                            presetChoice = presetChoice,
                            modelChoice = modelChoice,
                            modelLabel = mobileModelLabel(modelChoice),
                            permissionLabel = mobilePermissionLabel(permissionChoice, bootstrap.permissionOptions),
                            onOpenDrawer = { drawerOpen = true },
                            onOpenRightPanel = { rightTab = MobileRightTab.Start },
                            onModelClick = { picker = MobilePicker.Model },
                            onPermissionClick = { picker = MobilePicker.Permission },
                            onWorkspaceClick = { picker = MobilePicker.Workspace },
                            onPresetClick = { picker = MobilePicker.Preset },
                            onCreated = { item -> refresh(); selectSession(item) },
                            onToast = { showToast(it) },
                            sharedDraft = sharedDraft,
                            onSharedDraftConsumed = { id ->
                                if (sharedDraft?.id == id) {
                                    sharedDraft = null
                                    hostApp?.clearSharedDraftRequest(id)
                                }
                            },
                        )
                    }
                    AnimatedVisibility(
                        visible = rightTab != null,
                        enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
                        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150)),
                    ) {
                        val shownTab = rightTab ?: lastRightTab
                        val shownSession = if (rightTab != null) selectedSession else lastRightSession
                        Box(Modifier.fillMaxSize()) {
                            when (shownTab) {
                                MobileRightTab.Start -> MobileRightPanelStart(
                                    hasSession = shownSession != null,
                                    onClose = { rightTab = null },
                                    onOpenFiles = { if (shownSession != null) rightTab = MobileRightTab.Files else showToast("请先打开一个会话，再浏览工作区文件") },
                                    onOpenTerminal = { if (shownSession != null) rightTab = MobileRightTab.Terminal else showToast("请先打开一个会话，再新建终端") },
                                    onOpenTeam = { if (shownSession != null) rightTab = MobileRightTab.Team else showToast("请先打开一个会话，再查看智能体团队") },
                                    onMoreTools = { rightTab = null; pluginsOpen = true },
                                )
                                MobileRightTab.Files -> {
                                    if (shownSession != null) NativeFilesPanel(activity, shownSession.sessionId) { rightTab = null }
                                }
                                MobileRightTab.Terminal -> {
                                    if (shownSession != null) NativeTerminalPanel(
                                        activity = activity,
                                        sessionId = shownSession.sessionId,
                                        onClose = { rightTab = null },
                                        onOpenFiles = { rightTab = MobileRightTab.Files },
                                    )
                                }
                                MobileRightTab.Team -> {
                                    if (shownSession != null) NativeAgentTeamPanel(
                                        activity = activity,
                                        sessionId = shownSession.sessionId,
                                        isRootSession = shownSession.origin != "subagent",
                                        onClose = { rightTab = null },
                                        onOpenSubagent = { item -> selectSession(item) },
                                        onToast = { showToast(it) },
                                    )
                                }
                                null -> Unit
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = jobsOpen && session != null,
                        enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
                        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150)),
                    ) {
                        val jobsSession = if (jobsOpen) session else lastJobsSession
                        if (jobsSession != null) NativeJobsPanel(activity, jobsSession.sessionId) { jobsOpen = false }
                    }
                    if (drawerOpen) {
                        NativeSessionDrawer(
                            open = true,
                            sessions = sessions,
                            archivedIds = archivedIds,
                            pinnedIds = pinnedIds,
                            workspaces = workspaces,
                            selectedSessionId = selectedSession?.sessionId,
                            loading = loading,
                            error = loadError,
                            activity = activity,
                            onDismiss = { drawerOpen = false },
                            onNewChat = { drawerOpen = false; selectedSession = null; rightTab = null; hostApp?.clearLastSessionId() },
                            onOpenSession = { item -> selectSession(item) },
                            onOpenAutomation = { drawerOpen = false; automationOpen = true },
                            onOpenPlugins = { drawerOpen = false; pluginsOpen = true },
                            onOpenSettings = { drawerOpen = false; settingsOpen = true },
                            onSessionsChanged = { refresh() },
                            unreadIds = sessionUnreadIds(sessionReadStates),
                            unreadFailedIds = sessionUnreadFailedIds(sessionReadStates),
                            onMarkUnread = { id -> markSessionUnread(id) },
                            onMarkRead = { id -> markSessionRead(id, showErrors = true) },
                        )
                    }
                }
            }
        }
        // 全局 toast
        toast?.let { message ->
            Box(Modifier.fillMaxSize().padding(bottom = 28.dp), contentAlignment = Alignment.BottomCenter) {
                Text(
                    message,
                    color = if (palette.dark) palette.textPrimary else Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (palette.dark) palette.elevated else Color(0xE60F1115)).padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        // 全局选择器
        picker?.let { kind ->
            MobilePickerDialog(
                kind = kind,
                bootstrap = bootstrap,
                workspaces = workspaces,
                selectedModel = modelChoice,
                selectedPermission = permissionChoice,
                onDismiss = { picker = null },
                onPickModel = { picker = null; applyModel(it) },
                onPickPermission = { picker = null; applyPermission(it) },
                onPickWorkspace = { picker = null; workspaceChoice = it },
                onPickPreset = { picker = null; presetChoice = it.id; showToast("已选预设：${it.name}") },
            )
        }
    }
}

internal fun mobileModelLabel(choice: MobileModelChoice?): String {
    val c = choice ?: return "选择模型"
    val effort = c.effortLabel.ifBlank { c.effort }
    return c.name + if (effort.isNotBlank()) " ${effort}" else ""
}

/** 按 provider/model/effort 在 catalog 中解析显示用模型选择（effort 用目录展示名，RPC 仍用 id）。 */
internal fun resolveMobileModelChoice(groups: List<MobileModelGroup>, provider: String, model: String, effort: String): MobileModelChoice? {
    if (model.isBlank()) return null
    val found = groups.flatMap { g -> g.models.map { g to it } }
        .firstOrNull { (g, m) -> m.id == model && (provider.isBlank() || g.id == provider) }
        ?: return null
    val id = effort.ifBlank { found.second.defaultEffort }
    return mobileModelChoice(found.first.id, found.second, id)
}

internal fun mobileModelBadge(choice: MobileModelChoice?): String = choice?.badge.orEmpty()

// ── 基础小控件（root 自用，避免依赖尚未生成的组件）───────────────────────

@Composable
internal fun MobIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalDshPalette.current.textSecondary,
    background: Color = Color.Transparent,
    size: Dp = 32.dp,
    iconSize: Dp = 18.dp,
) {
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(10.dp)).background(background).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(iconRes), contentDescription, tint = tint.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(iconSize))
    }
}

@Composable
internal fun MobButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    iconRes: Int? = null,
    danger: Boolean = false,
) {
    val p = LocalDshPalette.current
    val bg = when {
        !enabled -> if (primary) p.primaryButton.copy(alpha = 0.35f) else Color.Transparent
        primary -> p.primaryButton
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> p.textTertiary.copy(alpha = 0.6f)
        primary -> p.primaryButtonText
        danger -> p.error
        else -> p.textPrimary
    }
    Row(
        modifier = modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(bg)
            .then(if (primary && enabled) Modifier else Modifier.border(1.dp, p.borderL3, RoundedCornerShape(12.dp)))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun MobChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    trailingChevron: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    showText: Boolean = true,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) p.active else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
            if (showText) Spacer(Modifier.width(4.dp))
        }
        if (showText) {
            Text(text, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailingChevron) {
            Icon(painterResource(R.drawable.lucide_ic_chevron_down), null, tint = p.textTertiary, modifier = Modifier.padding(start = 2.dp).size(13.dp))
        }
    }
}

@Composable
internal fun MobTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 4,
    enabled: Boolean = true,
    textSize: Int = 16,
) {
    val p = LocalDshPalette.current
    // 使用 TextFieldValue 控制选区：外部程序化写入（如选中 slash 指令插入 `/目标 `）后光标落在末尾，
    // 避免 String 重载保留旧选区导致后续输入参数插到 `/` 后面。用户正常输入时选区由输入法维护。
    var fieldValue by remember { mutableStateOf(TextFieldValue(value, selection = TextRange(value.length))) }
    LaunchedEffect(value) {
        if (fieldValue.text != value) fieldValue = TextFieldValue(value, selection = TextRange(value.length))
    }
    BasicTextField(
        value = fieldValue,
        onValueChange = { next ->
            fieldValue = next
            if (next.text != value) onValueChange(next.text)
        },
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = TextStyle(color = p.textPrimary, fontSize = textSize.sp, lineHeight = 24.sp),
        cursorBrush = SolidColor(p.accent),
        modifier = modifier,
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (fieldValue.text.isEmpty()) Text(placeholder, color = p.textTertiary, fontSize = textSize.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        },
    )
}

@Composable
internal fun MobCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier.clip(shape).background(p.layer2).border(1.dp, p.borderL2, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

@Composable
internal fun MobConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogAlpha = rememberDialogEntranceAlpha()
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = dialogAlpha() }.background(p.scrim).padding(24.dp), contentAlignment = Alignment.Center) {
            MobConfirmCard(title = title, body = body, confirmText = confirmText, onConfirm = onConfirm, onDismiss = onDismiss, danger = danger, extra = extra)
        }
    }
}

/** 确认弹层卡片本体（不含 Dialog/遮罩）：供 [MobConfirmDialog] 与聊天页 ChatFadeDialog 复用。 */
@Composable
internal fun MobConfirmCard(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().widthIn(max = 390.dp).clip(RoundedCornerShape(28.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(28.dp)).padding(24.dp)) {
        Text(title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
        if (body.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(body, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        }
        if (extra != null) {
            Spacer(Modifier.height(10.dp))
            extra()
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            MobButton("取消", onClick = onDismiss, primary = false)
            Spacer(Modifier.width(8.dp))
            MobButton(confirmText, onClick = onConfirm, primary = !danger, danger = danger)
        }
    }
}

// ── Hero 首页 ───────────────────────────────────────────────────────────

@Composable
private fun MobileHeroScreen(
    activity: NativeClientActivity,
    bootstrap: MobileBootstrap,
    workspaces: List<NativeWorkspace>,
    workspaceChoice: NativeWorkspace?,
    presetChoice: String,
    modelChoice: MobileModelChoice?,
    modelLabel: String,
    permissionLabel: String,
    onOpenDrawer: () -> Unit,
    onOpenRightPanel: () -> Unit,
    onModelClick: () -> Unit,
    onPermissionClick: () -> Unit,
    onWorkspaceClick: () -> Unit,
    onPresetClick: () -> Unit,
    onCreated: (NativeSessionItem) -> Unit,
    onToast: (String) -> Unit,
    sharedDraft: SharedDraftRequest? = null,
    onSharedDraftConsumed: (Long) -> Unit = {},
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val draftStore = remember(activity) { NativeComposerDraftStore(activity.applicationContext) }
    var text by remember { mutableStateOf(draftStore.load(NEW_CHAT_DRAFT_KEY)) }
    fun updateText(value: String) {
        text = value
        draftStore.save(NEW_CHAT_DRAFT_KEY, value)
    }
    var pickedImage by remember { mutableStateOf<NativePickedImage?>(null) }
    var pickedFile by remember { mutableStateOf<NativePickedFile?>(null) }
    var sharedHandledId by remember { mutableStateOf<Long?>(null) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val (pickImage, pickFile, takePhoto) = rememberMobileAttachmentPickers(activity, scope, onError = { error = it }, onImage = { img -> pickedImage = img }, onFile = { file -> pickedFile = file })
    LaunchedEffect(sharedDraft?.id) {
        val request = sharedDraft ?: return@LaunchedEffect
        if (sharedHandledId == request.id) return@LaunchedEffect
        sharedHandledId = request.id
        if (request.text.isNotBlank()) updateText(voiceTranscriptText(text, request.text))
        if (request.image != null) pickedImage = request.image
        onSharedDraftConsumed(request.id)
    }
    val voiceInput = rememberVoiceInput(
        onTranscript = { spoken -> updateText(voiceTranscriptText(text, spoken)) },
        onError = { error = it },
    )
    val presetName = when (presetChoice) {
        "ptc" -> "PTC 模式"
        "standard" -> "标准模式"
        "chat" -> "聊天模式"
        "minimal" -> "极简模式"
        else -> bootstrap.presets.firstOrNull { it.id == presetChoice }?.name?.let { if (it.endsWith("模式")) it else "$it 模式" } ?: "PTC 模式"
    }
    val workspaceName = workspaceChoice?.title?.ifBlank { "默认工作区" } ?: "默认工作区"

    fun send() {
        if (sending) return
        if (text.isBlank() && pickedImage == null && pickedFile == null) return
        sending = true
        error = null
        val pendingText = text
        val pendingImage = pickedImage
        val pendingFile = pickedFile
        scope.launch {
            try {
                val sessionId = withContext(Dispatchers.IO) { activity.createSession(workspaceChoice?.workspaceId) }
                withContext(Dispatchers.IO) {
                    // 新会话：应用已选 preset/模型（失败不阻断发送）
                    runCatching { activity.agentPresetsSelect(sessionId, presetChoice) }
                    val selection = modelChoice
                    if (selection != null) {
                        runCatching {
                            activity.sessionSelectModel(
                                sessionId,
                                selection.provider,
                                selection.model,
                                selection.effort.takeIf { it.isNotBlank() },
                            )
                        }
                    }
                }
                var receipt: String? = null
                if (pendingFile != null) {
                    receipt = withContext(Dispatchers.IO) { activity.uploadFile(sessionId, pendingFile.base64, pendingFile.name) }
                }
                withContext(Dispatchers.IO) {
                    if (pendingImage == null && receipt == null) {
                        activity.sendPrompt(sessionId, pendingText)
                    } else {
                        activity.sendPromptContent(sessionId, buildPromptContentJson(pendingText, pendingImage, receipt), "queue")
                    }
                }
                val title = pendingText.lineSequence().firstOrNull()?.trim()?.take(48)?.ifBlank { null } ?: "新会话"
                val item = NativeSessionItem(
                    sessionId = sessionId,
                    title = title,
                    cwd = workspaceChoice?.path.orEmpty(),
                    running = true,
                    blank = false,
                    updatedAt = System.currentTimeMillis(),
                    workingDirectory = workspaceChoice?.path.orEmpty(),
                    modelProvider = modelChoice?.provider.orEmpty(),
                    model = modelChoice?.model.orEmpty(),
                    reasoningEffort = modelChoice?.effort.orEmpty(),
                    permission = permissionLabel,
                    agentPreset = presetChoice,
                )
                updateText("")
                pickedImage = null
                pickedFile = null
                onCreated(item)
                sending = false
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
                sending = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            MobIconButton(R.drawable.lucide_ic_panel_left, "打开侧边栏", onOpenDrawer)
            MobIconButton(R.drawable.lucide_ic_panel_right, "打开右侧边栏", onOpenRightPanel)
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_dsh_whale), null, tint = p.textPrimary, modifier = Modifier.size(width = 34.dp, height = 26.dp))
                Spacer(Modifier.width(10.dp))
                Text("探索未至之境", color = p.textPrimary, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Text("预览版", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.accent.copy(alpha = 0.10f)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MobChip(workspaceName, onWorkspaceClick, iconRes = R.drawable.lucide_ic_folder, trailingChevron = true)
                MobChip(presetName, onPresetClick, iconRes = R.drawable.lucide_ic_plugin, trailingChevron = true)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            MobileComposer(
                text = text,
                onTextChange = { updateText(it) },
                pickedImage = pickedImage,
                pickedFile = pickedFile,
                onPickImage = pickImage,
                onPickFile = pickFile,
                onTakePhoto = takePhoto,
                onClearImage = { pickedImage = null },
                onClearFile = { pickedFile = null },
                onPasteImage = { pickedImage = it },
                onPasteImageError = { error = it },
                modelLabel = modelLabel,
                modelBadge = mobileModelBadge(modelChoice),
                onModelClick = onModelClick,
                permissionLabel = permissionLabel,
                onPermissionClick = onPermissionClick,
                running = false,
                sending = sending,
                onSend = { send() },
                onStop = {},
                onVoice = { voiceInput() },
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error ?: "", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

// ── 右栏「开始」指南 ────────────────────────────────────────────────────

@Composable
private fun MobileRightPanelStart(
    hasSession: Boolean,
    onClose: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenTeam: () -> Unit,
    onMoreTools: () -> Unit,
) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MobIconButton(R.drawable.lucide_ic_x, "关闭", onClose)
            Spacer(Modifier.weight(1f))
            Text("开始", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(32.dp))
        }
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().widthIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.lucide_ic_compass), null, tint = p.textDimmed, modifier = Modifier.align(Alignment.CenterHorizontally).size(44.dp))
                Spacer(Modifier.height(8.dp))
                RightGuideCard(R.drawable.lucide_ic_folder_open, "工作区文件", "浏览会话工作区的文件", enabled = hasSession, onClick = onOpenFiles)
                RightGuideCard(R.drawable.lucide_ic_terminal, "新建终端", "在会话工作区运行命令", enabled = hasSession, onClick = onOpenTerminal)
                RightGuideCard(R.drawable.lucide_ic_users, "智能体团队", "共享任务板与子智能体", enabled = hasSession, onClick = onOpenTeam)
                RightGuideCard(R.drawable.lucide_ic_plugin, "插件管理", "查看并管理 Host 插件与插件包", enabled = true, onClick = onMoreTools)
            }
        }
    }
}

@Composable
private fun RightGuideCard(iconRes: Int, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), null, tint = if (enabled) p.textSecondary else p.textCaption, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, color = if (enabled) p.textPrimary else p.textTertiary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) Text(subtitle, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun MobileModelChip(label: String, badge: String, onClick: () -> Unit, showBadge: Boolean = true) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.heightIn(min = 30.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBadge && badge.isNotBlank()) {
            Text(
                badge,
                color = p.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.accent.copy(alpha = 0.12f)).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            label,
            color = if (showBadge) p.textPrimary else p.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(painterResource(R.drawable.lucide_ic_chevron_down), null, tint = p.textTertiary, modifier = Modifier.padding(start = 2.dp).size(13.dp))
    }
}

// ── Composer（Hero 与 Chat 共用）────────────────────────────────────────

@Composable
internal fun MobileComposer(
    text: String,
    onTextChange: (String) -> Unit,
    pickedImage: NativePickedImage?,
    pickedFile: NativePickedFile?,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onTakePhoto: (() -> Unit)? = null,
    onClearImage: () -> Unit,
    onClearFile: () -> Unit,
    onPasteImage: ((NativePickedImage) -> Unit)? = null,
    onPasteImageError: (String) -> Unit = {},
    modelLabel: String,
    modelBadge: String,
    onModelClick: () -> Unit,
    permissionLabel: String,
    onPermissionClick: () -> Unit,
    running: Boolean,
    sending: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    sendLabelForBusy: String = "发送",
    onVoice: () -> Unit = {},
    planModeActive: Boolean = false,
    planModePending: Boolean = false,
    onExitPlanMode: () -> Unit = {},
    showModelBadge: Boolean = true,
    modifier: Modifier = Modifier,
    placeholder: String = "描述你想要构建的内容",
    // 会话页 slash 指令（Hero 无会话时不传，保持仅附件菜单）。
    showCommandsSection: Boolean = false,
    commands: List<NativeCommandDescriptor> = emptyList(),
    commandsLoading: Boolean = false,
    commandsError: String? = null,
    onCommandPick: (NativeCommandDescriptor) -> Unit = {},
    onCommandsOpen: () -> Unit = {},
    onRetryCommands: () -> Unit = {},
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attachMenu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    val hasDraft = text.isNotBlank() || pickedImage != null || pickedFile != null
    Column(
        modifier.fillMaxWidth()
            .shadow(8.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.07f), spotColor = Color.Black.copy(alpha = 0.07f))
            .clip(shape).background(p.inputMajor).border(0.5.dp, p.borderL2, shape)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        if (pickedImage != null || pickedFile != null) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pickedImage?.let { img ->
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.lucide_ic_image), null, tint = p.textSecondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(img.name, color = p.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
                        Spacer(Modifier.width(4.dp))
                        MobIconButton(R.drawable.lucide_ic_x, "移除图片", onClearImage, size = 22.dp, iconSize = 12.dp, tint = p.textTertiary)
                    }
                }
                pickedFile?.let { file ->
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(p.selector).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.lucide_ic_file_text), null, tint = p.textSecondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(file.name, color = p.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                        Spacer(Modifier.width(4.dp))
                        MobIconButton(R.drawable.lucide_ic_x, "移除文件", onClearFile, size = 22.dp, iconSize = 12.dp, tint = p.textTertiary)
                    }
                }
            }
        }
        MobTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = placeholder,
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 168.dp),
            singleLine = false,
            maxLines = 8,
            textSize = 16,
        )
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MobIconButton(R.drawable.lucide_ic_plus, "添加文件或调用指令", { attachMenu = true; onCommandsOpen() }, size = 32.dp, iconSize = 16.dp, tint = p.textPrimary, background = p.selector)
            Spacer(Modifier.width(2.dp))
            MobChip(permissionLabel, onPermissionClick, iconRes = R.drawable.lucide_ic_shield_alert, trailingChevron = true, showText = false)
            if (planModeActive) {
                Spacer(Modifier.width(2.dp))
                MobChip("计划", onExitPlanMode, iconRes = R.drawable.lucide_ic_list, selected = true, enabled = !planModePending)
            }
            Spacer(Modifier.width(2.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                MobileModelChip(modelLabel, modelBadge, onModelClick, showBadge = showModelBadge)
            }
            Spacer(Modifier.width(4.dp))
            MobIconButton(R.drawable.lucide_ic_mic, "语音输入", onVoice, size = 30.dp, iconSize = 16.dp, tint = p.textSecondary)
            Spacer(Modifier.width(3.dp))
            val stopMode = running && !hasDraft
            val sendLabel = if (running && hasDraft) sendLabelForBusy else "发送"
            val sendBg by animateColorAsState(
                targetValue = if (stopMode || hasDraft) p.infoFill else p.infoFill.copy(alpha = 0.38f),
                animationSpec = tween(100),
                label = "send-bg",
            )
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(sendBg)
                    .clickable(enabled = !sending && (stopMode || hasDraft), onClick = { if (stopMode) onStop() else onSend() }),
                contentAlignment = Alignment.Center,
            ) {
                if (sending && !stopMode) {
                    CircularProgressIndicator(color = p.onAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Icon(painterResource(if (stopMode) R.drawable.lucide_ic_square else R.drawable.lucide_ic_arrow_up), if (stopMode) "停止" else sendLabel, tint = p.onAccent, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    ChatFadeDialog(visible = attachMenu, onDismissRequest = { attachMenu = false }) {
        Box(Modifier.fillMaxSize().background(p.scrim).padding(24.dp), contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.fillMaxWidth().widthIn(max = 420.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState()).clip(RoundedCornerShape(20.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(8.dp)) {
                    if (showCommandsSection) {
                        Text("添加", color = p.textTertiary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                    AttachMenuItem(R.drawable.lucide_ic_image, "添加图片", "从相册选择图片发送") { attachMenu = false; onPickImage() }
                    if (onTakePhoto != null) {
                        AttachMenuItem(R.drawable.lucide_ic_camera, "拍照", "使用相机拍摄图片发送") { attachMenu = false; onTakePhoto() }
                    }
                    if (onPasteImage != null) {
                        AttachMenuItem(R.drawable.lucide_ic_copy, "粘贴图片", "从剪贴板读取图片发送") {
                            attachMenu = false
                            scope.launch {
                                try {
                                    val picked = withContext(Dispatchers.IO) { readClipboardImage(context) }
                                    onPasteImage.invoke(picked)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    onPasteImageError(t.message ?: "粘贴图片失败")
                                }
                            }
                        }
                    }
                    AttachMenuItem(R.drawable.lucide_ic_file_text, "添加文件", "选择文件上传并发送") { attachMenu = false; onPickFile() }
                    if (showCommandsSection) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).height(1.dp).background(p.borderL2))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("指令", color = p.textTertiary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            if (commandsLoading) CircularProgressIndicator(color = p.accent, strokeWidth = 1.4.dp, modifier = Modifier.size(12.dp))
                        }
                        val ordered = orderedCommandDescriptors(commands)
                        if (ordered.isEmpty()) {
                            when {
                                commandsError != null -> Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("指令加载失败：$commandsError", color = p.error, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    MobChip("重试", onClick = onRetryCommands, enabled = !commandsLoading)
                                }
                                commandsLoading -> Text("正在加载指令…", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                                else -> Text("当前会话没有可用指令", color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        } else {
                            ordered.forEach { cmd ->
                                val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
                                val subtitle = buildString {
                                    append(face.description)
                                    cmd.inputHint?.let { append(" · ").append(it) }
                                }
                                AttachMenuItem(face.iconRes, face.label, subtitle) { attachMenu = false; onCommandPick(cmd) }
                            }
                            if (commandsError != null) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("指令列表可能不是最新：$commandsError", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    MobChip("刷新", onClick = onRetryCommands, enabled = !commandsLoading)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

@Composable
private fun AttachMenuItem(iconRes: Int, title: String, subtitle: String, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(iconRes), null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.textTertiary, fontSize = 11.sp)
        }
    }
}

// ── 图片/文件选择器 ────────────────────────────────────────────────────

@Composable
internal fun rememberMobileAttachmentPickers(
    activity: NativeClientActivity,
    scope: kotlinx.coroutines.CoroutineScope,
    onError: (String) -> Unit,
    onImage: (NativePickedImage) -> Unit,
    onFile: (NativePickedFile) -> Unit,
): Triple<() -> Unit, () -> Unit, () -> Unit> {
    val context = LocalContext.current
    val photoFile = remember { mutableStateOf<File?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = photoFile.value
        photoFile.value = null
        if (!ok || file == null) {
            runCatching { file?.delete() }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val picked = withContext(Dispatchers.IO) {
                    try {
                        val bytes = readCameraPhoto(file)
                        NativePickedImage("image/jpeg", Base64.encodeToString(bytes, Base64.NO_WRAP), cameraPhotoName(System.currentTimeMillis()))
                    } finally {
                        runCatching { file.delete() }
                    }
                }
                onImage(picked)
            } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onError("拍照失败：${t.message ?: t.javaClass.simpleName}") }
        }
    }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val picked = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val rawMime = resolver.getType(uri)?.lowercase() ?: "image/jpeg"
                        val mime = normalizePickedImageMime(rawMime)
                            ?: throw IllegalArgumentException("不支持的图片类型：$rawMime")
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("无法读取所选图片")
                        if (bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("图片超过 4MB 上限")
                        val rawName = mobileDisplayName(context, uri)
                        val name = pickedImageFileName(rawName, mime, "image")
                        NativePickedImage(mime, Base64.encodeToString(bytes, Base64.NO_WRAP), name)
                    }
                    onImage(picked)
                } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onError("选择图片失败：${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val picked = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("无法读取所选文件")
                        if (bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("文件超过 4MB 上限")
                        val name = mobileDisplayName(context, uri)?.take(120) ?: uri.lastPathSegment?.substringAfterLast('/')?.take(120) ?: "file"
                        NativePickedFile(name, Base64.encodeToString(bytes, Base64.NO_WRAP))
                    }
                    onFile(picked)
                } catch (ce: CancellationException) { throw ce } catch (t: Throwable) { onError("选择文件失败：${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }
    return Triple(
        { imageLauncher.launch("image/*") },
        { fileLauncher.launch("*/*") },
        {
            try {
                val file = File(context.cacheDir, "shared/camera_" + System.currentTimeMillis() + ".jpg")
                file.parentFile?.mkdirs()
                file.createNewFile()
                photoFile.value = file
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                cameraLauncher.launch(uri)
            } catch (t: Throwable) {
                runCatching { photoFile.value?.delete() }
                photoFile.value = null
                onError("启动相机失败：${t.message ?: t.javaClass.simpleName}")
            }
        },
    )
}

/** 系统语音识别（RecognizerIntent）：结果追加进当前草稿，取消/空白/无识别服务走 onError。 */
@Composable
internal fun rememberVoiceInput(
    onTranscript: (String) -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val results = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
            val spoken = results.firstOrNull().orEmpty()
            if (spoken.isBlank()) onError("未识别到语音内容") else onTranscript(spoken)
        }
    }
    return {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出要发送的内容")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }
        try {
            launcher.launch(intent)
        } catch (t: Throwable) {
            onError("没有可用的语音识别服务")
        }
    }
}

internal fun mobileDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

internal fun buildPromptContentJson(text: String, image: NativePickedImage?, receiptId: String?): String {
    val parts = JSONArray()
    if (text.isNotBlank()) parts.put(JSONObject().put("type", "text").put("text", text))
    if (image != null) parts.put(JSONObject().put("type", "image").put("mediaType", image.mime).put("data", image.base64).put("name", image.name))
    if (!receiptId.isNullOrBlank()) parts.put(JSONObject().put("type", "file").put("receiptId", receiptId))
    return parts.toString()
}

// ── 选择器弹层 ─────────────────────────────────────────────────────────

@Composable
private fun MobilePickerDialog(
    kind: MobilePicker,
    bootstrap: MobileBootstrap,
    workspaces: List<NativeWorkspace>,
    selectedModel: MobileModelChoice?,
    selectedPermission: String,
    onDismiss: () -> Unit,
    onPickModel: (MobileModelChoice) -> Unit,
    onPickPermission: (String) -> Unit,
    onPickWorkspace: (NativeWorkspace) -> Unit,
    onPickPreset: (MobilePresetOption) -> Unit,
) {
    val p = LocalDshPalette.current
    var search by remember(kind) { mutableStateOf("") }
    var chosenModel by remember(kind) { mutableStateOf<MobileModelOption?>(null) }
    var dangerousConfirm by remember(kind) { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogAlpha = rememberDialogEntranceAlpha()
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = dialogAlpha() }.background(p.scrim).padding(horizontal = 16.dp, vertical = 32.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().widthIn(max = 420.dp).clip(RoundedCornerShape(20.dp)).background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp)) {
                val title = when (kind) {
                    MobilePicker.Model -> if (chosenModel == null) "模型" else "推理等级"
                    MobilePicker.Permission -> "权限预设"
                    MobilePicker.Workspace -> "工作区"
                    MobilePicker.Preset -> "Agent 预设"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    MobIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss)
                }
                Spacer(Modifier.height(8.dp))
                val showSearch = (kind == MobilePicker.Model && chosenModel == null) || kind == MobilePicker.Workspace || kind == MobilePicker.Preset
                if (showSearch) {
                    val searchPlaceholder = when (kind) {
                        MobilePicker.Model -> "搜索模型"
                        MobilePicker.Workspace -> "搜索工作区"
                        MobilePicker.Preset -> "搜索预设"
                        else -> "搜索"
                    }
                    MobTextField(search, { search = it }, searchPlaceholder, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.selector).padding(horizontal = 12.dp, vertical = 8.dp), textSize = 16)
                    Spacer(Modifier.height(8.dp))
                }
                when (kind) {
                    MobilePicker.Model -> {
                        val chosen = chosenModel
                        if (chosen == null) {
                            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                bootstrap.modelGroups.forEach { group ->
                                    val models = filterSelectOptions(search, group.models) { model -> listOf(model.name, model.id, group.name, group.id) }
                                    if (models.isNotEmpty()) {
                                        Text(group.name.uppercase(), color = p.textTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp))
                                        models.forEach { m ->
                                            val selected = selectedModel?.provider == group.id && selectedModel.model == m.id
                                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) p.active else Color.Transparent).clickable {
                                                if (m.efforts.size > 1) chosenModel = m else onPickModel(mobileModelChoice(group.id, m, m.defaultEffort.ifBlank { m.efforts.firstOrNull().orEmpty() }))
                                            }.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(m.name, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    if (m.id != m.name) Text(m.id, color = p.textTertiary, fontSize = 11.sp)
                                                }
                                                if (selected) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val provider = chosen.provider
                            val efforts = chosen.efforts.ifEmpty { listOf("") }
                            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                Text(chosen.name, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 6.dp))
                                efforts.forEach { effort ->
                                    val selected = (selectedModel?.provider == provider && selectedModel.model == chosen.id && selectedModel.effort == effort)
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) p.active else Color.Transparent).clickable { onPickModel(mobileModelChoice(provider, chosen, effort)) }.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (effort.isBlank()) "默认" else chosen.effortNames[effort] ?: effort, color = p.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                        if (selected) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    MobilePicker.Permission -> {
                        val confirming = dangerousConfirm
                        if (confirming != null) {
                            Text("使用完全权限后，命令可读写工作区外文件且不再逐次审批。确认切换吗？", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                MobButton("取消", onClick = { dangerousConfirm = null }, primary = false)
                                Spacer(Modifier.width(8.dp))
                                MobButton("确认切换", onClick = { onPickPermission(confirming) }, primary = true, danger = true)
                            }
                        } else {
                            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                bootstrap.permissionOptions.ifEmpty { listOf(MobilePermissionOption("workspace-write", "工作区内修改")) }.forEach { opt ->
                                    val selected = selectedPermission == opt.value
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) p.active else Color.Transparent).clickable {
                                        if (opt.value == "danger-full-access") dangerousConfirm = opt.value else onPickPermission(opt.value)
                                    }.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(opt.name, color = if (opt.value == "danger-full-access") p.error else p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                            if (opt.description.isNotBlank()) Text(opt.description, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                                        }
                                        if (selected) Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.accent, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    MobilePicker.Workspace -> {
                        val items = filterSelectOptions(search, workspaces.ifEmpty { listOf(NativeWorkspace("", "默认工作区", "")) }) { workspace ->
                            listOf(workspace.title, workspace.path, workspace.workspaceId)
                        }
                        if (items.isEmpty()) {
                            Text("没有匹配的工作区", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                        }
                        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            items.forEach { w ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPickWorkspace(w) }.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painterResource(R.drawable.lucide_ic_folder), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(w.title.ifBlank { "默认工作区" }, color = p.textPrimary, fontSize = 14.sp)
                                        if (w.path.isNotBlank()) Text(w.path, color = p.textTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    MobilePicker.Preset -> {
                        val items = filterSelectOptions(search, bootstrap.presets) { preset -> listOf(preset.name, preset.id) }
                        if (items.isEmpty()) {
                            Text("没有匹配的预设", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                        }
                        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                            items.forEach { preset ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPickPreset(preset) }.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(preset.name, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(preset.id, color = p.textTertiary, fontSize = 11.sp)
                                    }
                                    if (preset.isDefault) Text("默认", color = p.accent, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 流式消息语境：供代码块选择 streaming 增量高亮路径（参考 web 的 streaming/settled 双高亮臂）。 */
internal val LocalMobileMarkdownStreaming = compositionLocalOf { false }

@Composable
internal fun MobileMarkdown(text: String, modifier: Modifier = Modifier, compact: Boolean = false, imageContext: MarkdownImageContext? = null, streaming: Boolean = false) {
    val imageTransformer = remember(imageContext) { DshMarkdownImageTransformer(imageContext) }
    val segments = remember(text) { splitMarkdownImageGroups(text) }
    if (segments.none { it is MarkdownSegment.Images }) {
        MobileMarkdownBlock(text = text, modifier = modifier, compact = compact, imageTransformer = imageTransformer, streaming = streaming)
        return
    }
    // 有独立图片组时按段落/图片组顺序拆分渲染：图片组走 web imageButton 的 FlowRow 换行布局。
    val gap = if (compact) 4.dp else 16.dp
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        segments.forEach { segment ->
            when (segment) {
                is MarkdownSegment.Text -> if (segment.text.isNotBlank()) {
                    MobileMarkdownBlock(text = segment.text, modifier = Modifier.fillMaxWidth(), compact = compact, imageTransformer = imageTransformer)
                }
                is MarkdownSegment.Images -> MarkdownImageGroup(
                    images = segment.images,
                    imageContext = imageContext,
                    compact = compact,
                )
            }
        }
    }
}

@Composable
private fun MobileMarkdownBlock(text: String, modifier: Modifier, compact: Boolean, imageTransformer: DshMarkdownImageTransformer, streaming: Boolean = false) {
    val p = LocalDshPalette.current
    val colors = com.mikepenz.markdown.m3.markdownColor(
        text = if (compact) p.textTertiary else p.textPrimary,
        codeBackground = p.codeBg,
        inlineCodeBackground = p.inlineCodeBg,
        dividerColor = p.borderL2,
        tableBackground = Color.Transparent,
    )
    val base = if (compact) {
        TextStyle(fontSize = 13.sp, lineHeight = 20.sp, color = p.textTertiary)
    } else {
        TextStyle(fontSize = 14.sp, lineHeight = 24.sp, color = p.textPrimary)
    }
    val typography = if (compact) {
        // web MarkdownText compact：13/20、继承 tertiary、标题 600、段落/引用/列表 4px 间距、链接继承色并带下划线。
        val compactBase = base
        com.mikepenz.markdown.m3.markdownTypography(
            h1 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            h2 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            h3 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            h4 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            h5 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            h6 = compactBase.copy(fontWeight = FontWeight.SemiBold),
            text = compactBase,
            paragraph = compactBase,
            ordered = compactBase,
            bullet = compactBase,
            list = compactBase,
            quote = compactBase,
            code = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp, color = p.textTertiary),
            inlineCode = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 13.sp, lineHeight = 20.sp, color = p.textTertiary),
            table = compactBase,
            textLink = androidx.compose.ui.text.TextLinkStyles(
                style = androidx.compose.ui.text.SpanStyle(
                    color = p.textTertiary,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                ),
            ),
        )
    } else {
        com.mikepenz.markdown.m3.markdownTypography(
            h1 = TextStyle(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = p.textPrimary),
            h2 = TextStyle(fontSize = 19.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = p.textPrimary),
            h3 = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = p.textPrimary),
            h4 = TextStyle(fontSize = 14.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary),
            h5 = TextStyle(fontSize = 14.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = p.textSecondary),
            h6 = TextStyle(fontSize = 13.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = p.textTertiary),
            text = base,
            paragraph = base,
            ordered = base,
            bullet = base,
            list = base,
            quote = base.copy(color = p.textPrimary),
            code = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp, color = p.textPrimary),
            inlineCode = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 22.sp, color = p.textPrimary),
            table = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, color = p.textPrimary),
            textLink = androidx.compose.ui.text.TextLinkStyles(
                style = androidx.compose.ui.text.SpanStyle(color = p.link, fontWeight = FontWeight.Medium),
            ),
        )
    }
    // 对齐 web MarkdownText：块间距 16；列表上下由块间距承担、项间 6；标题上 32 下 16（ChatMarkdownHeading 补足）；引用左 14、2px 条。
    val padding = if (compact) {
        com.mikepenz.markdown.model.markdownPadding(
            block = 4.dp,
            list = 0.dp,
            listItemTop = 1.dp,
            listItemBottom = 1.dp,
            listIndent = 16.dp,
            codeBlock = PaddingValues(0.dp),
            blockQuote = PaddingValues(start = 8.dp, top = 0.dp, end = 0.dp, bottom = 0.dp),
            blockQuoteText = PaddingValues(0.dp),
            blockQuoteBar = PaddingValues.Absolute(left = 0.dp, top = 2.dp, right = 2.dp, bottom = 2.dp),
        )
    } else {
        com.mikepenz.markdown.model.markdownPadding(
            block = 16.dp,
            list = 0.dp,
            listItemTop = 3.dp,
            listItemBottom = 3.dp,
            listIndent = 18.dp,
            codeBlock = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
            blockQuote = PaddingValues(start = 14.dp, top = 0.dp, end = 0.dp, bottom = 0.dp),
            blockQuoteText = PaddingValues(0.dp),
            blockQuoteBar = PaddingValues.Absolute(left = 0.dp, top = 2.dp, right = 2.dp, bottom = 2.dp),
        )
    }
    val dimens = if (compact) {
        com.mikepenz.markdown.model.markdownDimens(
            dividerThickness = 0.5.dp,
            codeBackgroundCornerSize = 12.dp,
            blockQuoteThickness = 2.dp,
            tableCellPadding = 6.dp,
            tableCornerSize = 8.dp,
        )
    } else {
        com.mikepenz.markdown.model.markdownDimens(
            dividerThickness = 0.5.dp,
            codeBackgroundCornerSize = 16.dp,
            blockQuoteThickness = 2.dp,
            tableCellPadding = 10.dp,
            tableCornerSize = 12.dp,
        )
    }
    val components = if (compact) {
        com.mikepenz.markdown.compose.components.markdownComponents(
            codeFence = { model -> ChatCodeFenceBlock(model, indented = false) },
            codeBlock = { model -> ChatCodeFenceBlock(model, indented = true) },
        )
    } else {
        com.mikepenz.markdown.compose.components.markdownComponents(
            codeFence = { model -> ChatCodeFenceBlock(model, indented = false) },
            codeBlock = { model -> ChatCodeFenceBlock(model, indented = true) },
            heading1 = { model -> ChatMarkdownHeading(model, model.typography.h1) },
            heading2 = { model -> ChatMarkdownHeading(model, model.typography.h2) },
            heading3 = { model -> ChatMarkdownHeading(model, model.typography.h3) },
            setextHeading1 = { model -> ChatMarkdownHeading(model, model.typography.h1) },
            setextHeading2 = { model -> ChatMarkdownHeading(model, model.typography.h2) },
            horizontalRule = { model -> ChatMarkdownRule() },
        )
    }
    if (streaming) {
        // 对齐 mikepenz 0.46 StreamingMarkdownState：append-only 流式内容只重解析不稳定尾部，
        // 不再每个 chunk 全量重解析；不稳定表格/代码块等由上游解析器保留。
        MobileMarkdownStreamingBlock(
            text = text,
            modifier = modifier,
            imageTransformer = imageTransformer,
            colors = colors,
            typography = typography,
            padding = padding,
            dimens = dimens,
            components = components,
        )
    } else {
        // 静态/最终内容保留上一版 Markdown：rememberMarkdownState + retainState=true，重解析期间不回到 Loading 空 Box。
        val markdownState = com.mikepenz.markdown.model.rememberMarkdownState(
            content = text,
            retainState = true,
        )
        com.mikepenz.markdown.m3.Markdown(
            markdownState = markdownState,
            modifier = modifier.fillMaxWidth(),
            colors = colors,
            typography = typography,
            padding = padding,
            dimens = dimens,
            imageTransformer = imageTransformer,
            components = components,
        )
    }
}

/** 流式 Markdown：文本 append-only 时只把新增后缀交给 StreamingMarkdownState；重连/回退导致文本重置时重建状态。 */
@Composable
private fun MobileMarkdownStreamingBlock(
    text: String,
    modifier: Modifier,
    imageTransformer: DshMarkdownImageTransformer,
    colors: com.mikepenz.markdown.model.MarkdownColors,
    typography: com.mikepenz.markdown.model.MarkdownTypography,
    padding: com.mikepenz.markdown.model.MarkdownPadding,
    dimens: com.mikepenz.markdown.model.MarkdownDimens,
    components: com.mikepenz.markdown.compose.components.MarkdownComponents,
) {
    var generation by remember { mutableStateOf(0) }
    key(generation) {
        val state = com.mikepenz.markdown.model.rememberStreamingMarkdownState()
        LaunchedEffect(text) {
            val current = state.content.toString()
            when {
                text == current -> Unit
                text.startsWith(current) -> state.append(text.substring(current.length))
                else -> generation += 1
            }
        }
        CompositionLocalProvider(LocalMobileMarkdownStreaming provides true) {
            com.mikepenz.markdown.m3.Markdown(
                streamingMarkdownState = state,
                modifier = modifier.fillMaxWidth(),
                colors = colors,
                typography = typography,
                padding = padding,
                dimens = dimens,
                imageTransformer = imageTransformer,
                components = components,
                success = { snapshot, markdownComponents, successModifier ->
                    MobileStreamingMarkdownSuccess(state, snapshot, markdownComponents, successModifier)
                },
            )
        }
    }
}

/**
 * 参考 web 的 StreamingRenderer：冻结块与不稳定尾部分开渲染。
 * 顶层块以源码偏移做稳定 key；已冻结块缓存其源串，只随新快照追加，尾部节点按更新重算。
 */
@Composable
private fun MobileStreamingMarkdownSuccess(
    state: com.mikepenz.markdown.model.StreamingMarkdownState,
    snapshot: com.mikepenz.markdown.model.StreamingMarkdownState.Snapshot,
    components: MarkdownComponents,
    modifier: Modifier,
) {
    val content = state.content
    Column(modifier) {
        snapshot.stableAst.forEach { node ->
            key(node.startOffset, node.endOffset) {
                MobileStreamingMarkdownNode(node, content, components, frozen = true)
            }
        }
        snapshot.unstableAstTail.forEach { node ->
            key(node.startOffset, node.endOffset) {
                MobileStreamingMarkdownNode(node, content, components, frozen = false)
            }
        }
    }
}

@Composable
private fun MobileStreamingMarkdownNode(node: ASTNode, content: CharSequence, components: MarkdownComponents, frozen: Boolean) {
    // 对齐 web StreamingRenderer：不在文档末尾（endOffset < content.length）的冻结块缓存首次渲染源串；
    // 尾部块、以及仍可能继续增长（endOffset == content.length）的块每次快照都重新取当前源串。
    // （content 是持续增长的 StringBuilder，不能用它作为 remember key：同一实例变化不会触发失效。）
    val cacheable = frozen && node.endOffset < content.length
    val source = if (cacheable) remember(node) { content.toString() } else content.toString()
    MarkdownElement(node, components, source)
}

@Composable
internal fun MobileAttachmentImage(activity: NativeClientActivity, sessionId: String, ref: NativeImageRef, modifier: Modifier = Modifier) {
    var bitmap by remember(ref.attachmentJson) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(sessionId, ref.attachmentJson) {
        bitmap = withContext(Dispatchers.IO) { runCatching { activity.loadImage(sessionId, ref.attachmentJson) }.getOrNull() }
    }
    val loaded = bitmap
    if (loaded != null) {
        androidx.compose.foundation.Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = ref.name.ifBlank { "图片" },
            modifier = modifier.widthIn(max = 290.dp).requiredWidth(260.dp).heightIn(max = 240.dp).clip(RoundedCornerShape(16.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
    } else {
        Text("图片加载中…", color = LocalDshPalette.current.textTertiary, fontSize = 11.sp, modifier = modifier.padding(top = 4.dp))
    }
}
