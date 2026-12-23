package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/*
 * 手机 web 左抽屉的原生 Compose 实现（浅/深色均取 LocalDshPalette.current）。
 * 交互对齐 dsh-client-ui-sidebar + dsh-client-ui-workspace：品牌/新会话/面板入口/
 * 工作区树/会话行/搜索/视图选项/会话菜单/重命名/归档确认/撤销 toast。
 */

private const val DRAWER_SESSION_WATERMARK = 5
private const val DRAWER_SEARCH_LIMIT = 50
private const val DRAWER_ARCHIVE_UNDO_MS = 6_000L
private const val DRAWER_TOAST_MS = 2_600L
private const val DRAWER_ARCHIVED_TOAST = "已归档对话暂时无法查看，请取消归档后查看"
private val DRAWER_WS_REGEX = Regex("\\s+")

private enum class DrawerGroupMode { Workspace, Tree, Flat }

private enum class DrawerArchivedFilter { Hide, Show, Only }

private enum class DrawerOrderMode { Manual, Updated }

private enum class DrawerRemoteStatus { Idle, Loading, Ready, Error }

private data class DrawerRenameTarget(val sessionId: String, val title: String)

private data class DrawerWorkspaceTarget(val workspaceId: String, val title: String)

private data class DrawerArchiveConfirm(val sessionId: String, val title: String, val activityLines: List<String>)

private sealed interface DrawerToast {
    val id: Long
    data class Message(override val id: Long, val text: String) : DrawerToast
    data class Archived(override val id: Long, val sessionId: String, val stopped: Boolean) : DrawerToast
}

private sealed interface DrawerEntry {
    val key: String
    data class WorkspaceHeader(
        override val key: String,
        val groupKey: String,
        val title: String,
        val expanded: Boolean,
        val containsCurrent: Boolean,
        val workspaceId: String?,
    ) : DrawerEntry
    data class SessionRow(
        override val key: String,
        val item: NativeSessionItem,
        val title: String,
        val archived: Boolean,
        val pinned: Boolean,
        val selected: Boolean,
    ) : DrawerEntry
    data class Overflow(
        override val key: String,
        val groupKey: String,
        val hiddenCount: Int,
        val expandedAll: Boolean,
    ) : DrawerEntry
    data class SearchResult(
        override val key: String,
        val item: NativeSessionItem,
        val title: String,
        val workspace: String,
        val snippet: String?,
        val archived: Boolean,
        val selected: Boolean,
    ) : DrawerEntry
    data class Skeleton(override val key: String, val index: Int) : DrawerEntry
    data class SearchSkeleton(override val key: String, val index: Int) : DrawerEntry
    data class Empty(
        override val key: String,
        val iconRes: Int,
        val text: String,
        val actionLabel: String? = null,
        val action: (() -> Unit)? = null,
        val isError: Boolean = false,
        val detail: String? = null,
    ) : DrawerEntry
    data class ErrorBanner(override val key: String, val message: String) : DrawerEntry
    data class Hint(
        override val key: String,
        val text: String,
        val actionLabel: String? = null,
        val action: (() -> Unit)? = null,
    ) : DrawerEntry
}

private fun drawerTitle(item: NativeSessionItem, override: String? = null): String {
    val raw = override ?: item.title
    return when {
        raw.isNotBlank() && raw != item.sessionId -> raw
        item.blank -> "新会话"
        else -> "未命名"
    }
}

private fun parseStringList(array: JSONArray?): List<String>? {
    if (array == null) return null
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.optString(i, "").trim()
        if (value.isNotEmpty()) out += value
    }
    return out
}

private fun parseActivityLines(details: JSONObject?): List<String> {
    val array = details?.optJSONArray("activity") ?: return emptyList()
    val lines = ArrayList<String>()
    for (i in 0 until array.length()) {
        val entry = array.optJSONObject(i) ?: continue
        val kind = entry.optString("kind").trim()
        val rawItems = entry.optJSONArray("items")
        val names = ArrayList<String>()
        if (rawItems != null) {
            for (j in 0 until rawItems.length()) {
                val item = rawItems.optJSONObject(j) ?: continue
                val name = item.optString("label").trim().ifEmpty { item.optString("id").trim() }
                if (name.isNotEmpty()) names += name
            }
        }
        val n = names.size
        val joined = names.joinToString("、")
        lines += when (kind) {
            "turn" -> "进行中的回合"
            "subagent" -> if (names.isEmpty()) "运行中的子智能体" else "$n 个运行中的子智能体：$joined"
            "job" -> if (names.isEmpty()) "后台任务" else "$n 个后台任务：$joined"
            "schedule" -> if (names.isEmpty()) "定时提醒" else "$n 条定时提醒：$joined"
            else -> if (kind.isEmpty()) "$n 项其他工作" else "$n 项其他工作（$kind）"
        }
    }
    return lines
}

@Composable
internal fun NativeSessionDrawer(
    open: Boolean,
    sessions: List<NativeSessionItem>,
    archivedIds: Set<String>,
    pinnedIds: Set<String>,
    workspaces: List<NativeWorkspace>,
    selectedSessionId: String?,
    loading: Boolean,
    error: String?,
    activity: NativeClientActivity,
    onDismiss: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (NativeSessionItem) -> Unit,
    onOpenAutomation: () -> Unit,
    onOpenPlugins: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onSessionsChanged: () -> Unit,
    unreadIds: Set<String> = emptySet(),
    unreadFailedIds: Set<String> = emptySet(),
    onMarkUnread: (String) -> Unit = {},
    onMarkRead: (String) -> Unit = {},
    automationActive: Boolean = false,
) {
    val palette = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val configuration = LocalConfiguration.current
    val drawerWidth = minOf(280.dp, (configuration.screenWidthDp - 48).coerceAtLeast(200).dp)
    val draftStore = remember(context) { NativeComposerDraftStore(context) }
    val draftIds = remember(draftStore, sessions) {
        sessions.asSequence().map { it.sessionId }.filter { it.isNotBlank() && draftStore.hasDraft(it) }.toSet()
    }

    // ── 持久视图状态 ────────────────────────────────────────────────────
    var groupMode by remember { mutableStateOf(DrawerGroupMode.Workspace) }
    var archivedFilter by remember { mutableStateOf(DrawerArchivedFilter.Hide) }
    var collapsedGroups by remember { mutableStateOf(setOf<String>()) }
    var showAllGroups by remember { mutableStateOf(setOf<String>()) }
    var autoClicked by remember { mutableStateOf(false) }

    // ── 父层数据的乐观覆盖（root 刷新后自动让位）─────────────────────────
    var localArchived by remember { mutableStateOf<Set<String>?>(null) }
    var localPinnedOrder by remember { mutableStateOf<List<String>?>(null) }
    var localTitles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(archivedIds) { localArchived = null }
    LaunchedEffect(pinnedIds) { localPinnedOrder = null }
    LaunchedEffect(sessions) {
        localTitles = localTitles.filter { (id, title) -> sessions.firstOrNull { it.sessionId == id }?.title != title }
    }

    // ── 搜索状态 ────────────────────────────────────────────────────────
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var remoteStatus by remember { mutableStateOf(DrawerRemoteStatus.Idle) }
    var remoteItems by remember { mutableStateOf<List<NativeSearchItem>>(emptyList()) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var searchRetry by remember { mutableIntStateOf(0) }
    val searchFocus = remember { FocusRequester() }
    val normalizedQuery = searchQuery.trim()

    // ── 弹层 / 模态 / toast 状态 ─────────────────────────────────────────
    var viewOptionsOpen by remember { mutableStateOf(false) }
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var morePanelOpen by remember { mutableStateOf(false) }
    var moreLicensesOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DrawerRenameTarget?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var renameBusy by remember { mutableStateOf(false) }
    var renameError by remember { mutableStateOf<String?>(null) }
    var addWorkspaceOpen by remember { mutableStateOf(false) }
    var addWorkspacePath by remember { mutableStateOf("") }
    var addWorkspaceBusy by remember { mutableStateOf(false) }
    var addWorkspaceError by remember { mutableStateOf<String?>(null) }
    val addWorkspaceFocus = remember { FocusRequester() }
    var addWorkspaceBrowse by remember { mutableStateOf(false) }
    var addWorkspaceBrowsePath by remember { mutableStateOf<String?>(null) }
    var addWorkspaceBrowseListing by remember { mutableStateOf<HostDirectoryListing?>(null) }
    var addWorkspaceBrowseLoading by remember { mutableStateOf(false) }
    var addWorkspaceBrowseError by remember { mutableStateOf<String?>(null) }
    var addWorkspaceBrowseReload by remember { mutableIntStateOf(0) }
    var addWorkspaceShowHidden by remember { mutableStateOf(false) }
    var addWorkspaceNewFolderOpen by remember { mutableStateOf(false) }
    var addWorkspaceNewFolderName by remember { mutableStateOf("") }
    var addWorkspaceNewFolderBusy by remember { mutableStateOf(false) }
    var addWorkspaceNewFolderError by remember { mutableStateOf<String?>(null) }
    val addWorkspaceNewFolderFocus = remember { FocusRequester() }
    var workspaceMenuId by remember { mutableStateOf<String?>(null) }
    var workspaceRenameTarget by remember { mutableStateOf<DrawerWorkspaceTarget?>(null) }
    var workspaceRenameDraft by remember { mutableStateOf("") }
    var workspaceRenameBusy by remember { mutableStateOf(false) }
    var workspaceRenameError by remember { mutableStateOf<String?>(null) }
    val workspaceRenameFocus = remember { FocusRequester() }
    var workspaceDeleteTarget by remember { mutableStateOf<DrawerWorkspaceTarget?>(null) }
    var workspaceDeleteBusy by remember { mutableStateOf(false) }
    var workspaceDeleteError by remember { mutableStateOf<String?>(null) }
    var workspaceArchiveTarget by remember { mutableStateOf<DrawerWorkspaceTarget?>(null) }
    var workspaceArchiveBusy by remember { mutableStateOf(false) }
    var workspaceArchiveError by remember { mutableStateOf<String?>(null) }
    var orderMode by remember { mutableStateOf(DrawerOrderMode.Updated) }
    var localWorkspaces by remember { mutableStateOf<List<NativeWorkspace>?>(null) }
    var orderMutationBusy by remember { mutableStateOf(false) }
    LaunchedEffect(workspaces) { localWorkspaces = null }
    val renameFocus = remember { FocusRequester() }
    var archiveConfirm by remember { mutableStateOf<DrawerArchiveConfirm?>(null) }
    var archiveConfirmBusy by remember { mutableStateOf(false) }
    var archiveConfirmError by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<DrawerToast?>(null) }

    val archived = localArchived ?: archivedIds
    val pinnedOrder = localPinnedOrder ?: pinnedIds.toList()
    val pinnedSet = pinnedOrder.toSet()
    val effectiveSessions = sessions.map { item ->
        val override = localTitles[item.sessionId]
        if (override != null) item.copy(title = override) else item
    }

    val selectedId = selectedSessionId ?: effectiveSessions.firstOrNull { it.blank && !archived.contains(it.sessionId) }?.sessionId
    val currentBlankId = selectedId?.takeIf { id -> effectiveSessions.any { it.sessionId == id && it.blank } }

    fun visibleUnderFilter(item: NativeSessionItem): Boolean {
        if (item.blank && item.sessionId != currentBlankId) return false
        val isArchived = archived.contains(item.sessionId)
        return when (archivedFilter) {
            DrawerArchivedFilter.Hide -> !isArchived
            DrawerArchivedFilter.Show -> true
            DrawerArchivedFilter.Only -> isArchived
        }
    }

    val workspaceList = localWorkspaces ?: workspaces
    // 工作区归属：优先 baseline 的 items[].sessionIds，cwd == workspace.path 兜底，剩余归「未分组」。
    val workspaceGroups: List<Pair<NativeWorkspace?, List<NativeSessionItem>>> = run {
        val assigned = LinkedHashMap<String, MutableList<NativeSessionItem>>()
        val claimed = HashSet<String>()
        for (ws in workspaceList) {
            val members = ArrayList<NativeSessionItem>()
            for (id in ws.sessionIds) {
                val item = effectiveSessions.firstOrNull { it.sessionId == id } ?: continue
                if (claimed.add(item.sessionId)) members += item
            }
            assigned[ws.workspaceId] = members
        }
        for (item in effectiveSessions) {
            if (item.sessionId in claimed) continue
            val dir = item.workingDirectory.ifBlank { item.cwd }
            if (dir.isBlank()) continue
            val owner = workspaceList.firstOrNull { it.path.isNotBlank() && it.path == dir } ?: continue
            assigned[owner.workspaceId]?.add(item)
            claimed += item.sessionId
        }
        val result = ArrayList<Pair<NativeWorkspace?, List<NativeSessionItem>>>()
        for (ws in workspaceList) result += ws to (assigned[ws.workspaceId] ?: emptyList())
        val stray = effectiveSessions.filter { it.sessionId !in claimed }
        if (stray.isNotEmpty()) result += null to stray
        result
    }

    fun workspaceTitleFor(sessionId: String): String {
        val owner = workspaceGroups.firstOrNull { pair -> pair.second.any { it.sessionId == sessionId } }?.first
        return owner?.title?.ifBlank { owner.path }?.ifBlank { owner.workspaceId } ?: "未分组"
    }

    fun orderGroup(items: List<NativeSessionItem>, workspace: NativeWorkspace? = null): List<NativeSessionItem> {
        val blanks = items.filter { it.blank }
        val regular = items.filterNot { it.blank }
        val pinIndex = HashMap<String, Int>()
        pinnedOrder.forEachIndexed { index, id -> if (!pinIndex.containsKey(id)) pinIndex[id] = index }
        val isPinned = { item: NativeSessionItem -> !archived.contains(item.sessionId) && pinIndex.containsKey(item.sessionId) }
        val leading = regular.filter(isPinned).sortedBy { pinIndex[it.sessionId] ?: Int.MAX_VALUE }
        val rest = regular.filterNot(isPinned)
        val sortedRest = if (orderMode == DrawerOrderMode.Manual && workspace != null) {
            val manualIndex = HashMap<String, Int>()
            workspace.sessionIds.forEachIndexed { index, id -> if (!manualIndex.containsKey(id)) manualIndex[id] = index }
            rest.sortedWith(
                compareBy<NativeSessionItem> { manualIndex[it.sessionId] ?: Int.MAX_VALUE }
                    .thenByDescending { it.updatedAt }
                    .thenBy { it.sessionId },
            )
        } else {
            rest.sortedWith(compareByDescending<NativeSessionItem> { it.updatedAt }.thenBy { it.sessionId })
        }
        return blanks + leading + sortedRest
    }

    fun workspaceIndexById(workspaceId: String): Int = workspaceList.indexOfFirst { it.workspaceId == workspaceId }

    fun workspaceMoveUpBefore(workspaceId: String): String? {
        val index = workspaceIndexById(workspaceId)
        return if (index > 0) workspaceList[index - 1].workspaceId else null
    }

    fun workspaceMoveDownBefore(workspaceId: String): String? {
        val index = workspaceIndexById(workspaceId)
        return if (index >= 0) workspaceList.getOrNull(index + 2)?.workspaceId else null
    }

    fun sessionOwnedWorkspace(item: NativeSessionItem): NativeWorkspace? =
        workspaceList.firstOrNull { it.sessionIds.contains(item.sessionId) }

    fun sessionManualVisibleIds(workspace: NativeWorkspace): List<String> = workspace.sessionIds.filter { id ->
        val session = effectiveSessions.firstOrNull { it.sessionId == id } ?: return@filter false
        !session.blank && visibleUnderFilter(session) && !(pinnedSet.contains(id) && !archived.contains(id))
    }

    // ── 消息 / toast / 动作 ──────────────────────────────────────────────
    fun showMessage(text: String) {
        toast = DrawerToast.Message(System.nanoTime(), text)
    }

    fun showArchivedToast(sessionId: String, stopped: Boolean) {
        toast = DrawerToast.Archived(System.nanoTime(), sessionId, stopped)
    }

    fun copySessionId(sessionId: String) {
        val ok = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching false
            manager.setPrimaryClip(ClipData.newPlainText("Session ID", sessionId))
            true
        }.getOrDefault(false)
        showMessage(if (ok) "Session ID 已复制" else "复制失败，请重试")
    }

    fun archiveErrorText(errorObj: JSONObject?, fallback: String): String {
        val code = errorObj?.optString("code").orEmpty()
        return if (code == "session/not-found") "会话不存在，可能已被移除" else fallback
    }

    fun requestArchive(sessionId: String) {
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.archiveSession(sessionId) }
                val envelope = JSONObject(raw)
                if (envelope.optBoolean("ok", false)) {
                    val value = envelope.optJSONObject("value")
                    val updated = parseStringList(value?.optJSONArray("archivedSessionIds"))?.toSet() ?: (archived + sessionId)
                    localArchived = updated
                    onSessionsChanged()
                    showArchivedToast(sessionId, stopped = false)
                } else {
                    val err = envelope.optJSONObject("error")
                    if (err?.optString("code") == "workspace/session-active") {
                        val target = effectiveSessions.firstOrNull { it.sessionId == sessionId }
                        archiveConfirm = DrawerArchiveConfirm(
                            sessionId = sessionId,
                            title = if (target != null) drawerTitle(target, localTitles[sessionId]) else "未命名",
                            activityLines = parseActivityLines(err?.optJSONObject("details")),
                        )
                        archiveConfirmBusy = false
                        archiveConfirmError = null
                    } else {
                        showMessage(archiveErrorText(err, "归档失败，请稍后重试"))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage("归档失败，请稍后重试")
            }
        }
    }

    fun requestStopAndArchive(state: DrawerArchiveConfirm) {
        if (archiveConfirmBusy) return
        archiveConfirmBusy = true
        archiveConfirmError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.archiveSession(state.sessionId, stopActivity = true) }
                val envelope = JSONObject(raw)
                if (envelope.optBoolean("ok", false)) {
                    val value = envelope.optJSONObject("value")
                    localArchived = parseStringList(value?.optJSONArray("archivedSessionIds"))?.toSet() ?: (archived + state.sessionId)
                    archiveConfirm = null
                    archiveConfirmBusy = false
                    onSessionsChanged()
                    showArchivedToast(state.sessionId, stopped = true)
                } else {
                    val err = envelope.optJSONObject("error")
                    archiveConfirmError = archiveErrorText(err, "归档失败，请稍后重试")
                    archiveConfirmBusy = false
                }
            } catch (e: CancellationException) {
                archiveConfirmBusy = false
                throw e
            } catch (t: Throwable) {
                archiveConfirmError = "归档失败，请稍后重试"
                archiveConfirmBusy = false
            }
        }
    }

    fun requestUnarchive(sessionId: String) {
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.unarchiveSession(sessionId) }
                val envelope = JSONObject(raw)
                if (envelope.optBoolean("ok", false)) {
                    val value = envelope.optJSONObject("value")
                    localArchived = parseStringList(value?.optJSONArray("archivedSessionIds"))?.toSet() ?: archived.filter { it != sessionId }.toSet()
                    onSessionsChanged()
                    showMessage("已取消归档")
                } else {
                    val err = envelope.optJSONObject("error")
                    showMessage(archiveErrorText(err, "取消归档失败，请稍后重试"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage("取消归档失败，请稍后重试")
            }
        }
    }

    fun requestPin(sessionId: String, pin: Boolean) {
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.pinSession(sessionId, pin) }
                val envelope = JSONObject(raw)
                if (envelope.optBoolean("ok", false)) {
                    val value = envelope.optJSONObject("value")
                    val updated = parseStringList(value?.optJSONArray("pinnedSessionIds"))
                    localPinnedOrder = updated ?: if (pin) listOf(sessionId) + pinnedOrder.filter { it != sessionId } else pinnedOrder.filter { it != sessionId }
                    onSessionsChanged()
                } else {
                    showMessage(if (pin) "置顶失败，请稍后重试" else "取消置顶失败，请稍后重试")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage(if (pin) "置顶失败，请稍后重试" else "取消置顶失败，请稍后重试")
            }
        }
    }

    fun requestFork(sessionId: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { activity.forkSession(sessionId) }
                onSessionsChanged()
                showMessage("已分叉会话")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val raw = t.message.orEmpty()
                if (raw.contains("migration-required")) showMessage("请先打开原会话完成迁移，再创建分支")
                else showMessage("无法分叉会话，请重试")
            }
        }
    }

    fun submitRename() {
        val target = renameTarget ?: return
        val trimmed = renameDraft.trim()
        if (trimmed.isEmpty() || renameBusy) return
        renameBusy = true
        renameError = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { activity.renameSession(target.sessionId, trimmed) }.trim().ifBlank { trimmed }
                localTitles = localTitles + (target.sessionId to result)
                renameTarget = null
                renameBusy = false
                onSessionsChanged()
                showMessage("已重命名")
            } catch (e: CancellationException) {
                renameBusy = false
                throw e
            } catch (t: Throwable) {
                renameBusy = false
                renameError = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: "重命名失败，请稍后重试"
            }
        }
    }

    fun submitAddWorkspace(pathOverride: String? = null) {
        val path = (pathOverride ?: addWorkspacePath).trim()
        if (path.isEmpty() || addWorkspaceBusy) return
        addWorkspaceBusy = true
        addWorkspaceError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.workspaceCreate(path) }
                val outcome = parseWorkspaceCreateEnvelope(raw)
                if (outcome.ok) {
                    addWorkspaceOpen = false
                    addWorkspaceBusy = false
                    addWorkspacePath = ""
                    addWorkspaceError = null
                    addWorkspaceBrowse = false
                    addWorkspaceBrowsePath = null
                    addWorkspaceBrowseListing = null
                    addWorkspaceBrowseError = null
                    addWorkspaceShowHidden = false
                    addWorkspaceNewFolderOpen = false
                    addWorkspaceNewFolderName = ""
                    addWorkspaceNewFolderError = null
                    onSessionsChanged()
                    showMessage(if (outcome.created) "已添加工作区" else "已找到现有工作区")
                } else {
                    addWorkspaceBusy = false
                    addWorkspaceError = workspaceAddErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (e: CancellationException) {
                addWorkspaceBusy = false
                throw e
            } catch (t: Throwable) {
                addWorkspaceBusy = false
                addWorkspaceError = workspaceAddErrorMessage(null, t.message)
            }
        }
    }

    fun openDirectory(path: String) {
        addWorkspaceBrowsePath = path
        addWorkspaceBrowseError = null
        addWorkspaceNewFolderOpen = false
        addWorkspaceNewFolderName = ""
        addWorkspaceNewFolderError = null
    }

    fun reloadDirectory() {
        addWorkspaceBrowseReload++
    }

    fun startNewFolder() {
        addWorkspaceNewFolderOpen = true
        addWorkspaceNewFolderName = ""
        addWorkspaceNewFolderError = null
        addWorkspaceNewFolderBusy = false
    }

    fun submitNewFolder() {
        val base = addWorkspaceBrowseListing?.path ?: return
        val name = addWorkspaceNewFolderName.trim()
        if (name.isEmpty() || addWorkspaceNewFolderBusy) return
        addWorkspaceNewFolderBusy = true
        addWorkspaceNewFolderError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.directoryPickerCreateDirectory(base, name) }
                val outcome = parseDirectoryCreateEnvelope(raw)
                if (outcome.ok && !outcome.path.isNullOrBlank()) {
                    addWorkspaceNewFolderBusy = false
                    addWorkspaceNewFolderOpen = false
                    addWorkspaceNewFolderName = ""
                    addWorkspaceNewFolderError = null
                    addWorkspaceBrowsePath = outcome.path
                    addWorkspaceBrowseReload++
                } else {
                    addWorkspaceNewFolderBusy = false
                    addWorkspaceNewFolderError = directoryPickerErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (e: CancellationException) {
                addWorkspaceNewFolderBusy = false
                throw e
            } catch (t: Throwable) {
                addWorkspaceNewFolderBusy = false
                addWorkspaceNewFolderError = directoryPickerErrorMessage(null, t.message)
            }
        }
    }

    fun requestWorkspaceRename(target: DrawerWorkspaceTarget) {
        workspaceRenameTarget = target
        workspaceRenameDraft = target.title
        workspaceRenameError = null
        workspaceRenameBusy = false
    }

    fun submitWorkspaceRename() {
        val target = workspaceRenameTarget ?: return
        val title = workspaceRenameDraft.trim()
        if (title.isEmpty() || workspaceRenameBusy) return
        workspaceRenameBusy = true
        workspaceRenameError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.workspaceRename(target.workspaceId, title) }
                val outcome = parseWorkspaceMutationEnvelope(raw)
                if (outcome.ok) {
                    workspaceRenameTarget = null
                    workspaceRenameBusy = false
                    workspaceRenameError = null
                    onSessionsChanged()
                    showMessage("已重命名工作区")
                } else {
                    workspaceRenameBusy = false
                    workspaceRenameError = workspaceMutationErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (e: CancellationException) {
                workspaceRenameBusy = false
                throw e
            } catch (t: Throwable) {
                workspaceRenameBusy = false
                workspaceRenameError = workspaceMutationErrorMessage(null, t.message)
            }
        }
    }

    fun requestWorkspaceDelete(target: DrawerWorkspaceTarget) {
        workspaceDeleteTarget = target
        workspaceDeleteError = null
        workspaceDeleteBusy = false
    }

    fun submitWorkspaceDelete() {
        val target = workspaceDeleteTarget ?: return
        if (workspaceDeleteBusy) return
        workspaceDeleteBusy = true
        workspaceDeleteError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.workspaceDelete(target.workspaceId) }
                val outcome = parseWorkspaceMutationEnvelope(raw)
                if (outcome.ok) {
                    workspaceDeleteTarget = null
                    workspaceDeleteBusy = false
                    workspaceDeleteError = null
                    onSessionsChanged()
                    showMessage("已删除工作区")
                } else {
                    workspaceDeleteBusy = false
                    workspaceDeleteError = workspaceMutationErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (e: CancellationException) {
                workspaceDeleteBusy = false
                throw e
            } catch (t: Throwable) {
                workspaceDeleteBusy = false
                workspaceDeleteError = workspaceMutationErrorMessage(null, t.message)
            }
        }
    }

    fun requestWorkspaceArchiveAll(target: DrawerWorkspaceTarget) {
        workspaceArchiveTarget = target
        workspaceArchiveError = null
        workspaceArchiveBusy = false
    }

    fun submitWorkspaceArchiveAll() {
        val target = workspaceArchiveTarget ?: return
        if (workspaceArchiveBusy) return
        workspaceArchiveBusy = true
        workspaceArchiveError = null
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.workspaceArchiveAllSessions(target.workspaceId) }
                val outcome = parseWorkspaceArchiveAllEnvelope(raw)
                if (outcome.ok) {
                    workspaceArchiveTarget = null
                    workspaceArchiveBusy = false
                    workspaceArchiveError = null
                    onSessionsChanged()
                    showMessage(
                        if (outcome.newlyArchived > 0) "已归档 " + outcome.newlyArchived + " 个会话"
                        else "工作区内没有需要归档的会话",
                    )
                } else {
                    workspaceArchiveBusy = false
                    workspaceArchiveError = workspaceArchiveAllErrorMessage(outcome.errorCode, outcome.errorMessage)
                }
            } catch (e: CancellationException) {
                workspaceArchiveBusy = false
                throw e
            } catch (t: Throwable) {
                workspaceArchiveBusy = false
                workspaceArchiveError = workspaceArchiveAllErrorMessage(null, t.message)
            }
        }
    }

    fun moveWorkspace(workspaceId: String, beforeWorkspaceId: String?) {
        if (orderMutationBusy) return
        orderMutationBusy = true
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.workspaceInsertBefore(workspaceId, beforeWorkspaceId) }
                val outcome = parseWorkspaceReorderEnvelope(raw)
                val current = localWorkspaces ?: workspaces
                if (outcome.ok && outcome.workspaceIds.isNotEmpty()) {
                    val byId = current.associateBy { it.workspaceId }
                    val reordered = outcome.workspaceIds.mapNotNull { byId[it] }
                    if (reordered.size == current.size) localWorkspaces = reordered
                    onSessionsChanged()
                    showMessage("已调整工作区顺序")
                } else {
                    showMessage(workspaceReorderErrorMessage(outcome.errorCode, outcome.errorMessage))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage(workspaceReorderErrorMessage(null, t.message))
            } finally {
                orderMutationBusy = false
            }
        }
    }

    fun moveSession(workspace: NativeWorkspace, sessionId: String, beforeSessionId: String?) {
        if (orderMutationBusy) return
        orderMutationBusy = true
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    activity.workspaceInsertSessionBefore(workspace.workspaceId, sessionId, beforeSessionId)
                }
                val outcome = parseWorkspaceReorderEnvelope(raw, sessionMove = true)
                if (outcome.ok && outcome.sessionIds.isNotEmpty()) {
                    val current = localWorkspaces ?: workspaces
                    localWorkspaces = current.map { ws ->
                        if (ws.workspaceId == workspace.workspaceId) ws.copy(sessionIds = outcome.sessionIds) else ws
                    }
                    onSessionsChanged()
                    showMessage("已调整会话顺序")
                } else {
                    showMessage(workspaceReorderErrorMessage(outcome.errorCode, outcome.errorMessage))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                showMessage(workspaceReorderErrorMessage(null, t.message))
            } finally {
                orderMutationBusy = false
            }
        }
    }

    // ── 搜索防抖 + session/search ────────────────────────────────────────
    LaunchedEffect(searchExpanded, normalizedQuery, searchRetry) {
        if (!searchExpanded || normalizedQuery.isEmpty()) {
            remoteStatus = DrawerRemoteStatus.Idle
            remoteItems = emptyList()
            remoteError = null
            return@LaunchedEffect
        }
        remoteStatus = DrawerRemoteStatus.Loading
        remoteItems = emptyList()
        remoteError = null
        delay(250L)
        try {
            val loaded = withContext(Dispatchers.IO) { activity.searchSessions(normalizedQuery) }
            remoteItems = loaded
            remoteStatus = DrawerRemoteStatus.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            remoteError = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: "搜索失败"
            remoteStatus = DrawerRemoteStatus.Error
        }
    }

    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            delay(80L)
            runCatching { searchFocus.requestFocus() }
        } else {
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(renameTarget?.sessionId) {
        if (renameTarget != null) {
            delay(80L)
            runCatching { renameFocus.requestFocus() }
        }
    }

    LaunchedEffect(toast?.id) {
        val current = toast ?: return@LaunchedEffect
        delay(if (current is DrawerToast.Archived) DRAWER_ARCHIVE_UNDO_MS else DRAWER_TOAST_MS)
        if (toast?.id == current.id) toast = null
    }

    LaunchedEffect(open) {
        if (!open) {
            viewOptionsOpen = false
            menuSessionId = null
            renameTarget = null
            renameError = null
            renameBusy = false
            archiveConfirm = null
            archiveConfirmError = null
            archiveConfirmBusy = false
            searchExpanded = false
            searchQuery = ""
        }
    }

    fun closeSearch() {
        searchQuery = ""
        searchExpanded = false
    }

    fun openSessionOrWarn(item: NativeSessionItem, isArchived: Boolean) {
        if (isArchived) {
            showMessage(DRAWER_ARCHIVED_TOAST)
            return
        }
        onDismiss()
        onOpenSession(item)
    }

    fun addGroupRows(target: MutableList<DrawerEntry>, groupKey: String, ordered: List<NativeSessionItem>, showAll: Boolean) {
        val blanks = ordered.filter { it.blank }
        val regular = ordered.filterNot { it.blank }
        val showAllNow = showAll || regular.size <= DRAWER_SESSION_WATERMARK
        val shown = if (showAllNow) ordered else blanks + regular.take(DRAWER_SESSION_WATERMARK)
        for (item in shown) {
            val isArchived = archived.contains(item.sessionId)
            target += DrawerEntry.SessionRow(
                key = "session:${item.sessionId}",
                item = item,
                title = drawerTitle(item, localTitles[item.sessionId]),
                archived = isArchived,
                pinned = !isArchived && item.sessionId in pinnedSet,
                selected = !isArchived && item.sessionId == selectedId,
            )
        }
        val hidden = regular.size - DRAWER_SESSION_WATERMARK
        if (hidden > 0) {
            target += DrawerEntry.Overflow(
                key = "overflow:$groupKey",
                groupKey = groupKey,
                hiddenCount = hidden,
                expandedAll = showAll,
            )
        }
    }

    // ── 列表模型 ────────────────────────────────────────────────────────
    val entries: List<DrawerEntry> = run {
        val out = ArrayList<DrawerEntry>()
        if (searchExpanded && normalizedQuery.isNotEmpty()) {
            val query = normalizedQuery
            if (error != null) out += DrawerEntry.ErrorBanner("search-load-error", error)
            val snippetById = HashMap<String, String>()
            for (hit in remoteItems) {
                val snippet = hit.snippet.replace(DRAWER_WS_REGEX, " ").trim()
                if (snippet.isNotEmpty()) snippetById[hit.sessionId] = snippet
            }
            val localMatches = ArrayList<NativeSessionItem>()
            for (item in effectiveSessions) {
                if (item.blank) continue
                val title = drawerTitle(item, localTitles[item.sessionId])
                val workspace = workspaceTitleFor(item.sessionId)
                val dir = item.workingDirectory.ifBlank { item.cwd }
                if (title.contains(query, ignoreCase = true) || workspace.contains(query, ignoreCase = true) ||
                    item.sessionId.contains(query, ignoreCase = true) || dir.contains(query, ignoreCase = true)
                ) localMatches += item
            }
            val combined = ArrayList<NativeSessionItem>()
            val seen = HashSet<String>()
            for (item in orderGroup(localMatches)) if (seen.add(item.sessionId)) combined += item
            for (hit in remoteItems) {
                if (!seen.add(hit.sessionId)) continue
                val existing = effectiveSessions.firstOrNull { it.sessionId == hit.sessionId }
                if (existing?.blank == true) continue
                combined += existing ?: NativeSessionItem(
                    sessionId = hit.sessionId,
                    title = "会话 ${hit.sessionId.take(8)}",
                    cwd = "",
                    running = false,
                    blank = false,
                    updatedAt = 0L,
                )
            }
            val visibleResults = combined.filter { item ->
                if (item.blank) false
                else when (archivedFilter) {
                    DrawerArchivedFilter.Hide -> !archived.contains(item.sessionId)
                    DrawerArchivedFilter.Show -> true
                    DrawerArchivedFilter.Only -> archived.contains(item.sessionId)
                }
            }
            val limited = visibleResults.take(DRAWER_SEARCH_LIMIT)
            for (item in limited) {
                val isArchived = archived.contains(item.sessionId)
                out += DrawerEntry.SearchResult(
                    key = "search:${item.sessionId}",
                    item = item,
                    title = drawerTitle(item, localTitles[item.sessionId]),
                    workspace = workspaceTitleFor(item.sessionId),
                    snippet = snippetById[item.sessionId],
                    archived = isArchived,
                    selected = !isArchived && item.sessionId == selectedId,
                )
            }
            when (remoteStatus) {
                DrawerRemoteStatus.Loading -> {
                    repeat(if (limited.isEmpty()) 2 else 1) { out += DrawerEntry.SearchSkeleton("search-skeleton:$it", it) }
                }
                DrawerRemoteStatus.Error -> {
                    val detail = remoteError?.takeIf { it.isNotBlank() } ?: "搜索失败"
                    out += DrawerEntry.Hint(
                        key = "search-error",
                        text = if (limited.isEmpty()) "搜索失败：$detail" else "搜索会话内容失败，仅显示本地匹配",
                        actionLabel = "重试",
                        action = { searchRetry += 1 },
                    )
                }
                else -> Unit
            }
            if (remoteStatus != DrawerRemoteStatus.Loading && remoteStatus != DrawerRemoteStatus.Error && visibleResults.isEmpty()) {
                out += DrawerEntry.Empty("search-empty", R.drawable.lucide_ic_search, "无匹配会话")
            }
            if (visibleResults.size > DRAWER_SEARCH_LIMIT) {
                out += DrawerEntry.Hint("search-more", "仅显示前 $DRAWER_SEARCH_LIMIT 条结果，请缩小搜索范围。")
            }
        } else if (loading && effectiveSessions.isEmpty()) {
            repeat(5) { out += DrawerEntry.Skeleton("skeleton:$it", it) }
        } else if (error != null && effectiveSessions.isEmpty()) {
            out += DrawerEntry.Empty(
                key = "load-error",
                iconRes = R.drawable.lucide_ic_triangle_alert,
                text = "加载会话失败",
                actionLabel = "重试",
                action = { onSessionsChanged() },
                isError = true,
                detail = error,
            )
        } else {
            val visibleCount = effectiveSessions.count { visibleUnderFilter(it) }
            if (visibleCount == 0) {
                when {
                    archivedFilter == DrawerArchivedFilter.Only -> out += DrawerEntry.Empty(
                        key = "empty-only",
                        iconRes = R.drawable.lucide_ic_archive,
                        text = "暂无已归档会话",
                        actionLabel = "查看其他会话",
                        action = { archivedFilter = DrawerArchivedFilter.Hide },
                    )
                    archivedFilter == DrawerArchivedFilter.Hide && archived.isNotEmpty() -> out += DrawerEntry.Empty(
                        key = "empty-hidden",
                        iconRes = R.drawable.lucide_ic_message_circle,
                        text = "暂无会话",
                        actionLabel = "查看已归档会话",
                        action = { archivedFilter = DrawerArchivedFilter.Show },
                    )
                    else -> out += DrawerEntry.Empty("empty", R.drawable.lucide_ic_message_circle, "暂无会话")
                }
            } else {
                if (error != null) out += DrawerEntry.ErrorBanner("load-error-banner", error)
                if (groupMode == DrawerGroupMode.Flat) {
                    val ordered = orderGroup(effectiveSessions.filter { visibleUnderFilter(it) })
                    addGroupRows(out, "__flat__", ordered, showAll = "__flat__" in showAllGroups)
                } else {
                    for ((ws, members) in workspaceGroups) {
                        val key = ws?.workspaceId ?: "__ungrouped__"
                        val ordered = orderGroup(members.filter { visibleUnderFilter(it) }, ws)
                        if (archivedFilter == DrawerArchivedFilter.Only && ordered.isEmpty()) continue
                        if (ws == null && ordered.isEmpty()) continue
                        val expanded = key !in collapsedGroups
                        val title = ws?.title?.ifBlank { ws.path }?.ifBlank { ws.workspaceId } ?: "未分组"
                        val containsCurrent = selectedId != null && members.any { it.sessionId == selectedId }
                        out += DrawerEntry.WorkspaceHeader("ws:$key", key, title, expanded, containsCurrent, ws?.workspaceId)
                        if (expanded) addGroupRows(out, key, ordered, showAll = key in showAllGroups)
                    }
                }
            }
        }
        out
    }

    BackHandler(enabled = open) {
        when {
            addWorkspaceBrowse -> if (addWorkspaceNewFolderOpen && !addWorkspaceNewFolderBusy) {
                addWorkspaceNewFolderOpen = false
                addWorkspaceNewFolderError = null
            } else if (!addWorkspaceBrowseLoading && !addWorkspaceNewFolderBusy) {
                addWorkspaceBrowse = false
            }
            workspaceArchiveTarget != null -> if (!workspaceArchiveBusy) { workspaceArchiveTarget = null; workspaceArchiveError = null }
            workspaceDeleteTarget != null -> if (!workspaceDeleteBusy) { workspaceDeleteTarget = null; workspaceDeleteError = null }
            workspaceRenameTarget != null -> if (!workspaceRenameBusy) { workspaceRenameTarget = null; workspaceRenameError = null }
            addWorkspaceOpen -> if (!addWorkspaceBusy) { addWorkspaceOpen = false; addWorkspaceError = null }
            archiveConfirm != null -> if (!archiveConfirmBusy) { archiveConfirm = null; archiveConfirmError = null }
            renameTarget != null -> if (!renameBusy) { renameTarget = null; renameError = null }
            workspaceMenuId != null -> workspaceMenuId = null
            menuSessionId != null -> menuSessionId = null
            viewOptionsOpen -> viewOptionsOpen = false
            searchExpanded -> if (searchQuery.isNotEmpty()) searchQuery = "" else searchExpanded = false
            else -> onDismiss()
        }
    }

    val skeletonAlpha = drawerSkeletonAlpha()
    val menuSurface = palette.layer2
    val searchShape = RoundedCornerShape(12.dp)

    Box(Modifier.fillMaxSize()) {
        // 遮罩（点击关闭）
        AnimatedVisibility(visible = open, enter = fadeIn(tween(300)), exit = fadeOut(tween(300))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        // 抽屉本体：宽 min(280dp, 屏宽-48dp)，300ms 滑入
        AnimatedVisibility(
            visible = open,
            enter = slideInHorizontally(tween(300), initialOffsetX = { -it }) + fadeIn(tween(300)),
            exit = slideOutHorizontally(tween(300), targetOffsetX = { -it }) + fadeOut(tween(220)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(drawerWidth)
                    .background(palette.bgSidebar)
                    .drawBehind {
                        drawLine(
                            color = palette.borderL2,
                            start = Offset(size.width - 0.5f, 0f),
                            end = Offset(size.width - 0.5f, size.height),
                            strokeWidth = 1f,
                        )
                    }
            ) {
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp)) {
                    // 品牌行
                    Row(
                        modifier = Modifier.fillMaxWidth().height(60.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onDismiss(); onNewChat() }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_dsh_whale),
                                contentDescription = null,
                                tint = palette.textPrimary,
                                modifier = Modifier.width(26.dp).height(20.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                "deepseek",
                                color = palette.textPrimary,
                                fontSize = 18.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = DshBrandFontFamily,
                                letterSpacing = 0.2.sp,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(palette.textPrimary)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "HARNESS",
                                    color = palette.primaryButtonText,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = DshBrandFontFamily,
                                    letterSpacing = 0.8.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                        DrawerIconButton(
                            iconRes = R.drawable.lucide_ic_panel_left,
                            contentDescription = "收起侧边栏",
                            onClick = onDismiss,
                            tint = palette.textSecondary,
                            iconSize = 18.dp,
                            visualSize = 28.dp,
                        )
                    }

                    // 新会话
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                            .height(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onDismiss(); onNewChat() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.elevated)
                                .border(0.5.dp, palette.borderL3, RoundedCornerShape(12.dp)),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(R.drawable.lucide_ic_plus), contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("新会话", color = palette.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    // 面板入口
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                        DrawerPanelRow(
                            iconRes = R.drawable.lucide_ic_plugin,
                            label = "插件",
                            active = false,
                            trailingPin = false,
                            onClick = { onOpenPlugins() },
                        )
                        DrawerPanelRow(
                            iconRes = R.drawable.lucide_ic_clock,
                            label = "自动化任务",
                            active = automationActive || autoClicked,
                            trailingPin = true,
                            onClick = {
                                autoClicked = true
                                onDismiss()
                                onOpenAutomation()
                            },
                        )
                        DrawerPanelRow(
                            iconRes = R.drawable.lucide_ic_grid,
                            label = "更多",
                            active = morePanelOpen,
                            trailingPin = false,
                            onClick = { morePanelOpen = true },
                        )
                    }

                    // 工作区头（搜索展开时切换为输入框）
                    if (searchExpanded) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(44.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(36.dp)
                                    .align(Alignment.Center)
                                    .clip(searchShape)
                                    .background(palette.inputMajor)
                                    .border(1.dp, palette.borderL3, searchShape)
                                    .padding(start = 10.dp, end = 44.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(R.drawable.lucide_ic_search), contentDescription = null, tint = palette.textTertiary, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it.take(200) },
                                    modifier = Modifier.weight(1f).focusRequester(searchFocus),
                                    singleLine = true,
                                    textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = palette.textPrimary),
                                    cursorBrush = SolidColor(palette.accent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                    decorationBox = { inner ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (searchQuery.isEmpty()) {
                                                Text("搜索会话名称", color = palette.textTertiary, fontSize = 16.sp, maxLines = 1)
                                            }
                                            inner()
                                        }
                                    },
                                )
                            }
                            DrawerIconButton(
                                iconRes = R.drawable.lucide_ic_x,
                                contentDescription = "清除搜索",
                                onClick = { closeSearch() },
                                modifier = Modifier.align(Alignment.CenterEnd),
                                tint = palette.textSecondary,
                                iconSize = 16.dp,
                                visualSize = 26.dp,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (groupMode == DrawerGroupMode.Flat) "会话" else "工作区",
                                color = palette.textTertiary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                            Spacer(Modifier.weight(1f))
                            DrawerIconButton(
                                iconRes = R.drawable.lucide_ic_search,
                                contentDescription = "搜索会话",
                                onClick = { searchExpanded = true },
                                tint = palette.textSecondary,
                            )
                            Box {
                                DrawerIconButton(
                                    iconRes = R.drawable.lucide_ic_sliders,
                                    contentDescription = "视图选项",
                                    onClick = { viewOptionsOpen = true },
                                    tint = if (viewOptionsOpen) palette.textPrimary else palette.textSecondary,
                                )
                                DropdownMenu(
                                    expanded = viewOptionsOpen,
                                    onDismissRequest = { viewOptionsOpen = false },
                                    modifier = Modifier.width(220.dp),
                                    offset = DpOffset(0.dp, 4.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    containerColor = menuSurface,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 10.dp,
                                    border = BorderStroke(0.5.dp, palette.borderL2),
                                ) {
                                    DrawerViewOptionsMenuContent(
                                        groupMode = groupMode,
                                        archivedFilter = archivedFilter,
                                        orderMode = orderMode,
                                        onGroupPick = { mode -> groupMode = mode; viewOptionsOpen = false },
                                        onOrderManual = {
                                            orderMode = DrawerOrderMode.Manual
                                            viewOptionsOpen = false
                                        },
                                        onOrderUpdated = {
                                            orderMode = DrawerOrderMode.Updated
                                            viewOptionsOpen = false
                                        },
                                        onFilterPick = { filter -> archivedFilter = filter; viewOptionsOpen = false },
                                    )
                                }
                            }
                            DrawerIconButton(
                                iconRes = R.drawable.lucide_ic_folder_plus,
                                contentDescription = "添加工作区",
                                onClick = {
                                    addWorkspacePath = ""
                                    addWorkspaceError = null
                                    addWorkspaceBusy = false
                                    addWorkspaceOpen = true
                                    addWorkspaceBrowse = false
                                    addWorkspaceBrowsePath = null
                                    addWorkspaceBrowseListing = null
                                    addWorkspaceBrowseError = null
                                    addWorkspaceShowHidden = false
                                    addWorkspaceNewFolderOpen = false
                                    addWorkspaceNewFolderName = ""
                                    addWorkspaceNewFolderError = null
                                },
                                tint = palette.textSecondary,
                            )
                        }
                    }

                    // 工作区/会话树、搜索结果、骨架、空态、错误
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
                    ) {
                        items(entries, key = { it.key }) { entry ->
                            when (entry) {
                                is DrawerEntry.WorkspaceHeader -> DrawerWorkspaceRow(
                                    title = entry.title,
                                    expanded = entry.expanded,
                                    containsCurrent = entry.containsCurrent,
                                    workspaceId = entry.workspaceId,
                                    menuOpen = entry.workspaceId != null && workspaceMenuId == entry.workspaceId,
                                    onMenuOpen = {
                                        viewOptionsOpen = false
                                        val id = entry.workspaceId
                                        workspaceMenuId = if (id != null && workspaceMenuId == id) null else id
                                    },
                                    onMenuDismiss = { if (entry.workspaceId != null && workspaceMenuId == entry.workspaceId) workspaceMenuId = null },
                                    onRename = {
                                        workspaceMenuId = null
                                        entry.workspaceId?.let { id -> requestWorkspaceRename(DrawerWorkspaceTarget(id, entry.title)) }
                                    },
                                    onArchiveAll = {
                                        workspaceMenuId = null
                                        entry.workspaceId?.let { id -> requestWorkspaceArchiveAll(DrawerWorkspaceTarget(id, entry.title)) }
                                    },
                                    canMoveUp = entry.workspaceId?.let { workspaceMoveUpBefore(it) != null } == true,
                                    canMoveDown = entry.workspaceId?.let { workspaceIndexById(it).let { idx -> idx >= 0 && idx < workspaceList.lastIndex } } == true,
                                    onMoveUp = {
                                        workspaceMenuId = null
                                        entry.workspaceId?.let { id -> workspaceMoveUpBefore(id)?.let { before -> moveWorkspace(id, before) } }
                                    },
                                    onMoveDown = {
                                        workspaceMenuId = null
                                        entry.workspaceId?.let { id -> moveWorkspace(id, workspaceMoveDownBefore(id)) }
                                    },
                                    onDelete = {
                                        workspaceMenuId = null
                                        entry.workspaceId?.let { id -> requestWorkspaceDelete(DrawerWorkspaceTarget(id, entry.title)) }
                                    },
                                    onToggle = {
                                        collapsedGroups = if (entry.groupKey in collapsedGroups) collapsedGroups - entry.groupKey else collapsedGroups + entry.groupKey
                                    },
                                )
                                is DrawerEntry.SessionRow -> {
                                    val moveWorkspace = sessionOwnedWorkspace(entry.item)
                                    val manualIds = if (orderMode == DrawerOrderMode.Manual && moveWorkspace != null) {
                                        sessionManualVisibleIds(moveWorkspace)
                                    } else {
                                        emptyList()
                                    }
                                    val movePos = manualIds.indexOf(entry.item.sessionId)
                                    val canMoveUp = movePos > 0
                                    val canMoveDown = movePos >= 0 && movePos < manualIds.lastIndex
                                    val moveUpBefore = if (canMoveUp) manualIds[movePos - 1] else null
                                    val moveDownBefore = if (canMoveDown) manualIds.getOrNull(movePos + 2) else null
                                    DrawerSessionRow(
                                        item = entry.item,
                                        title = entry.title,
                                        archived = entry.archived,
                                        pinned = entry.pinned,
                                        selected = entry.selected,
                                        unread = entry.item.sessionId in unreadIds,
                                        unreadFailed = entry.item.sessionId in unreadFailedIds,
                                        hasDraft = entry.item.sessionId in draftIds,
                                        menuOpen = menuSessionId == entry.item.sessionId,
                                        canMoveUp = canMoveUp,
                                        canMoveDown = canMoveDown,
                                        onMoveUp = {
                                            menuSessionId = null
                                            if (moveWorkspace != null && moveUpBefore != null) moveSession(moveWorkspace, entry.item.sessionId, moveUpBefore)
                                        },
                                        onMoveDown = {
                                            menuSessionId = null
                                            if (moveWorkspace != null) moveSession(moveWorkspace, entry.item.sessionId, moveDownBefore)
                                        },
                                    onOpen = { openSessionOrWarn(entry.item, entry.archived) },
                                    onMenuOpen = {
                                        viewOptionsOpen = false
                                        menuSessionId = if (menuSessionId == entry.item.sessionId) null else entry.item.sessionId
                                    },
                                    onMenuDismiss = { if (menuSessionId == entry.item.sessionId) menuSessionId = null },
                                    onArchive = { menuSessionId = null; requestArchive(entry.item.sessionId) },
                                    onUnarchive = { menuSessionId = null; requestUnarchive(entry.item.sessionId) },
                                    onPin = { pin -> menuSessionId = null; requestPin(entry.item.sessionId, pin) },
                                    onRename = {
                                        menuSessionId = null
                                        renameTarget = DrawerRenameTarget(entry.item.sessionId, entry.title)
                                        renameDraft = if (entry.item.blank) "" else entry.item.title.takeIf { it != entry.item.sessionId }.orEmpty()
                                        renameError = null
                                        renameBusy = false
                                    },
                                        onMarkUnread = { menuSessionId = null; onMarkUnread(entry.item.sessionId) },
                                        onMarkRead = { menuSessionId = null; onMarkRead(entry.item.sessionId) },
                                        onFork = { menuSessionId = null; requestFork(entry.item.sessionId) },
                                        onCopyId = { menuSessionId = null; copySessionId(entry.item.sessionId) },
                                    )
                                }
                                is DrawerEntry.Overflow -> DrawerOverflowRow(
                                    text = if (entry.expandedAll) "收起" else "展开其余 ${entry.hiddenCount} 个会话",
                                    onClick = {
                                        showAllGroups = if (entry.groupKey in showAllGroups) showAllGroups - entry.groupKey else showAllGroups + entry.groupKey
                                    },
                                )
                                is DrawerEntry.SearchResult -> DrawerSearchResultRow(
                                    entry = entry,
                                    pinned = entry.item.sessionId in pinnedSet,
                                    unread = entry.item.sessionId in unreadIds,
                                    unreadFailed = entry.item.sessionId in unreadFailedIds,
                                    menuOpen = menuSessionId == entry.item.sessionId,
                                    onMenuOpen = {
                                        viewOptionsOpen = false
                                        menuSessionId = if (menuSessionId == entry.item.sessionId) null else entry.item.sessionId
                                    },
                                    onMenuDismiss = { if (menuSessionId == entry.item.sessionId) menuSessionId = null },
                                    onOpen = { openSessionOrWarn(entry.item, entry.archived) },
                                    onArchive = { menuSessionId = null; requestArchive(entry.item.sessionId) },
                                    onUnarchive = { menuSessionId = null; requestUnarchive(entry.item.sessionId) },
                                    onPin = { pin -> menuSessionId = null; requestPin(entry.item.sessionId, pin) },
                                    onRename = {
                                        menuSessionId = null
                                        renameTarget = DrawerRenameTarget(entry.item.sessionId, entry.title)
                                        renameDraft = if (entry.item.blank) "" else entry.item.title.takeIf { it != entry.item.sessionId }.orEmpty()
                                        renameError = null
                                        renameBusy = false
                                    },
                                    onMarkUnread = { menuSessionId = null; onMarkUnread(entry.item.sessionId) },
                                    onMarkRead = { menuSessionId = null; onMarkRead(entry.item.sessionId) },
                                    onFork = { menuSessionId = null; requestFork(entry.item.sessionId) },
                                    onCopyId = { menuSessionId = null; copySessionId(entry.item.sessionId) },
                                )
                                is DrawerEntry.Skeleton -> DrawerSkeletonRow(entry.index, skeletonAlpha)
                                is DrawerEntry.SearchSkeleton -> DrawerSearchSkeletonRow(entry.index, skeletonAlpha)
                                is DrawerEntry.Empty -> DrawerEmptyState(entry)
                                is DrawerEntry.ErrorBanner -> DrawerErrorBanner(entry.message, onRetry = { onSessionsChanged() })
                                is DrawerEntry.Hint -> DrawerHint(entry)
                            }
                        }
                    }
                }

                // 底部设置入口
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .padding(top = 2.dp, bottom = 6.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onDismiss(); onOpenSettings() }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(28.dp).clip(CircleShape).background(palette.selector),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_dsh_whale),
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.width(18.dp).height(14.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("设置", color = palette.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
                    Icon(painterResource(R.drawable.lucide_ic_settings), contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }


        if (morePanelOpen) {
            val version = remember(context) {
                appVersionLabel(
                    runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull(),
                )
            }
            DrawerMoreDialog(
                version = version,
                onRefresh = {
                    morePanelOpen = false
                    onSessionsChanged()
                },
                onSearch = {
                    morePanelOpen = false
                    viewOptionsOpen = false
                    searchExpanded = true
                    searchQuery = ""
                },
                onLicenses = {
                    morePanelOpen = false
                    moreLicensesOpen = true
                },
                onDismiss = { morePanelOpen = false },
            )
        }
        if (moreLicensesOpen) {
            AppLicensesDialog(onDismiss = { moreLicensesOpen = false })
        }

        LaunchedEffect(addWorkspaceBrowse, addWorkspaceBrowsePath, addWorkspaceBrowseReload) {
        if (!addWorkspaceBrowse) return@LaunchedEffect
        addWorkspaceBrowseLoading = true
        addWorkspaceBrowseError = null
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.directoryPickerList(addWorkspaceBrowsePath) }.getOrNull()
        }
        val outcome = parseDirectoryListingEnvelope(raw)
        addWorkspaceBrowseLoading = false
        if (outcome.ok && outcome.listing != null) {
            addWorkspaceBrowseListing = outcome.listing
        } else {
            addWorkspaceBrowseError = if (raw == null) {
                "无法读取 Host 目录，请检查连接后重试。"
            } else {
                directoryPickerErrorMessage(outcome.errorCode, outcome.errorMessage)
            }
        }
    }

    LaunchedEffect(addWorkspaceNewFolderOpen) {
        if (addWorkspaceNewFolderOpen) {
            delay(120)
            runCatching { addWorkspaceNewFolderFocus.requestFocus() }
        }
    }

    LaunchedEffect(addWorkspaceOpen) {
        if (addWorkspaceOpen) {
            delay(120)
            runCatching { addWorkspaceFocus.requestFocus() }
        }
    }

        LaunchedEffect(workspaceRenameTarget?.workspaceId) {
            if (workspaceRenameTarget != null) {
                delay(120)
                runCatching { workspaceRenameFocus.requestFocus() }
            }
        }

        // 重命名工作区模态
        workspaceRenameTarget?.let { target ->
            DrawerModalCard(
                onDismiss = { if (!workspaceRenameBusy) { workspaceRenameTarget = null; workspaceRenameError = null } },
                dismissible = !workspaceRenameBusy,
            ) {
                Text("重命名工作区", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text("原名：" + target.title, color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.inputMajor)
                        .border(1.dp, palette.borderL4, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = workspaceRenameDraft,
                        onValueChange = { workspaceRenameDraft = it; workspaceRenameError = null },
                        modifier = Modifier.fillMaxWidth().focusRequester(workspaceRenameFocus),
                        singleLine = true,
                        enabled = !workspaceRenameBusy,
                        textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = palette.textPrimary),
                        cursorBrush = SolidColor(palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitWorkspaceRename() }),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (workspaceRenameDraft.isEmpty()) Text("工作区名称", color = palette.textTertiary, fontSize = 16.sp, maxLines = 1)
                                inner()
                            }
                        },
                    )
                }
                if (workspaceRenameBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在重命名工作区…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                workspaceRenameError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DrawerButton(
                        text = "取消",
                        onClick = { if (!workspaceRenameBusy) { workspaceRenameTarget = null; workspaceRenameError = null } },
                        enabled = !workspaceRenameBusy,
                    )
                    Spacer(Modifier.width(8.dp))
                    DrawerButton(
                        text = "重命名",
                        onClick = { submitWorkspaceRename() },
                        primary = true,
                        enabled = !workspaceRenameBusy && workspaceRenameDraft.trim().isNotEmpty(),
                    )
                }
            }
        }

        // 归档工作区全部会话确认模态
        workspaceArchiveTarget?.let { target ->
            DrawerModalCard(
                onDismiss = { if (!workspaceArchiveBusy) { workspaceArchiveTarget = null; workspaceArchiveError = null } },
                dismissible = !workspaceArchiveBusy,
            ) {
                Text("归档全部会话？", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "将归档「" + target.title + "」下的所有未归档会话；不会删除目录、工作区登记或会话数据，可在“已归档”筛选中恢复。若任一未归档会话仍有进行中的工作，本次不会归档任何会话。",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                if (workspaceArchiveBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在归档全部会话…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                workspaceArchiveError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DrawerButton(
                        text = "取消",
                        onClick = { if (!workspaceArchiveBusy) { workspaceArchiveTarget = null; workspaceArchiveError = null } },
                        enabled = !workspaceArchiveBusy,
                    )
                    Spacer(Modifier.width(8.dp))
                    DrawerButton(
                        text = "归档全部",
                        onClick = { submitWorkspaceArchiveAll() },
                        primary = true,
                        enabled = !workspaceArchiveBusy,
                    )
                }
            }
        }

        // 删除工作区确认模态
        workspaceDeleteTarget?.let { target ->
            DrawerModalCard(
                onDismiss = { if (!workspaceDeleteBusy) { workspaceDeleteTarget = null; workspaceDeleteError = null } },
                dismissible = !workspaceDeleteBusy,
            ) {
                Text("删除工作区？", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "仅从侧栏移除「" + target.title + "」的工作区登记；不会删除磁盘目录或其会话。已归属该工作区的会话将回到未分组。",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                if (workspaceDeleteBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在删除工作区…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                workspaceDeleteError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DrawerButton(
                        text = "取消",
                        onClick = { if (!workspaceDeleteBusy) { workspaceDeleteTarget = null; workspaceDeleteError = null } },
                        enabled = !workspaceDeleteBusy,
                    )
                    Spacer(Modifier.width(8.dp))
                    DrawerButton(
                        text = "删除",
                        onClick = { submitWorkspaceDelete() },
                        primary = true,
                        danger = true,
                        enabled = !workspaceDeleteBusy,
                    )
                }
            }
        }

        // 添加工作区模态（Host workspace/create + directoryPicker 浏览）
        if (addWorkspaceOpen) {
            DrawerModalCard(
                onDismiss = {
                    if (!addWorkspaceBusy && !addWorkspaceNewFolderBusy) {
                        addWorkspaceOpen = false
                        addWorkspaceError = null
                        addWorkspaceBrowse = false
                        addWorkspaceBrowseError = null
                        addWorkspaceNewFolderOpen = false
                        addWorkspaceNewFolderError = null
                    }
                },
                dismissible = !addWorkspaceBusy && !addWorkspaceNewFolderBusy && !addWorkspaceBrowseLoading,
            ) {
                if (addWorkspaceBrowse) {
                    val listing = addWorkspaceBrowseListing
                    Text("选择 Host 目录", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (listing != null && listing.crumbs.size > 1) {
                            Text(
                                "上一级",
                                color = palette.accent,
                                fontSize = 13.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !addWorkspaceBrowseLoading) { openDirectory(listing.crumbs[listing.crumbs.size - 2].path) }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            listing?.path ?: addWorkspaceBrowsePath ?: "Home",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (listing != null) {
                            Text(
                                "刷新",
                                color = palette.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !addWorkspaceBrowseLoading) { reloadDirectory() }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                            )
                        }
                    }
                    addWorkspaceBrowseError?.takeIf { it.isNotBlank() }?.let { message ->
                        Spacer(Modifier.height(6.dp))
                        Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    if (addWorkspaceBrowseLoading) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OngoingSpinner(color = palette.accent, size = 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("正在读取目录…", color = palette.textTertiary, fontSize = 12.sp)
                        }
                    }
                    if (listing != null) {
                        val visibleEntries = listing.entries.filter { addWorkspaceShowHidden || !it.hidden }
                        Spacer(Modifier.height(6.dp))
                        if (visibleEntries.isEmpty()) {
                            Text("此目录没有子文件夹", color = palette.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 6.dp))
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 210.dp)) {
                                items(visibleEntries, key = { it.path }) { entry ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(10.dp))
                                            .clickable(enabled = !addWorkspaceBrowseLoading) { openDirectory(entry.path) }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.lucide_ic_folder),
                                            contentDescription = null,
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            entry.name,
                                            color = palette.textPrimary,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                        if (listing.entries.any { it.hidden }) {
                            Text(
                                if (addWorkspaceShowHidden) "隐藏隐藏文件夹" else "显示隐藏文件夹",
                                color = palette.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { addWorkspaceShowHidden = !addWorkspaceShowHidden }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                            )
                        }
                        if (listing.truncated) {
                            Text("目录内容较多，仅显示前部分。", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        if (addWorkspaceNewFolderOpen) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
                                        .background(palette.inputMajor)
                                        .border(1.dp, palette.borderL4, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    BasicTextField(
                                        value = addWorkspaceNewFolderName,
                                        onValueChange = { addWorkspaceNewFolderName = it; addWorkspaceNewFolderError = null },
                                        modifier = Modifier.fillMaxWidth().focusRequester(addWorkspaceNewFolderFocus),
                                        singleLine = true,
                                        enabled = !addWorkspaceNewFolderBusy,
                                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = palette.textPrimary),
                                        cursorBrush = SolidColor(palette.accent),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { submitNewFolder() }),
                                        decorationBox = { inner ->
                                            Box(contentAlignment = Alignment.CenterStart) {
                                                if (addWorkspaceNewFolderName.isEmpty()) {
                                                    Text("新文件夹名称", color = palette.textTertiary, fontSize = 14.sp, maxLines = 1)
                                                }
                                                inner()
                                            }
                                        },
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                DrawerButton(
                                    text = "创建",
                                    onClick = { submitNewFolder() },
                                    primary = true,
                                    enabled = !addWorkspaceNewFolderBusy && addWorkspaceNewFolderName.trim().isNotEmpty(),
                                )
                                Spacer(Modifier.width(6.dp))
                                DrawerButton(
                                    text = "取消",
                                    onClick = {
                                        if (!addWorkspaceNewFolderBusy) {
                                            addWorkspaceNewFolderOpen = false
                                            addWorkspaceNewFolderError = null
                                        }
                                    },
                                    enabled = !addWorkspaceNewFolderBusy,
                                )
                            }
                            if (addWorkspaceNewFolderBusy) {
                                Spacer(Modifier.height(6.dp))
                                Text("正在创建文件夹…", color = palette.textTertiary, fontSize = 12.sp)
                            }
                            addWorkspaceNewFolderError?.takeIf { it.isNotBlank() }?.let { message ->
                                Spacer(Modifier.height(6.dp))
                                Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        } else {
                            Text(
                                "新建文件夹",
                                color = palette.accent,
                                fontSize = 13.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { startNewFolder() }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (addWorkspaceBusy) {
                        Spacer(Modifier.height(8.dp))
                        Text("正在添加工作区…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    addWorkspaceError?.takeIf { it.isNotBlank() }?.let { message ->
                        Spacer(Modifier.height(8.dp))
                        Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        DrawerButton(
                            text = "取消",
                            onClick = {
                                if (!addWorkspaceBusy && !addWorkspaceNewFolderBusy) {
                                    addWorkspaceOpen = false
                                    addWorkspaceError = null
                                    addWorkspaceBrowse = false
                                    addWorkspaceBrowseError = null
                                    addWorkspaceNewFolderOpen = false
                                    addWorkspaceNewFolderError = null
                                }
                            },
                            enabled = !addWorkspaceBusy && !addWorkspaceNewFolderBusy,
                        )
                        Spacer(Modifier.width(8.dp))
                        DrawerButton(
                            text = "使用此目录",
                            onClick = { listing?.path?.let { submitAddWorkspace(it) } },
                            primary = true,
                            enabled = !addWorkspaceBusy && !addWorkspaceNewFolderBusy && !addWorkspaceBrowseLoading &&
                                !(listing?.path.isNullOrBlank()),
                        )
                    }
                } else {
                    Text("添加工作区", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "输入 Host 上已存在的目录绝对路径，或浏览 Host 目录选择；工作区会显示在侧栏，并可在其中新建会话。",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.inputMajor)
                            .border(1.dp, palette.borderL4, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = addWorkspacePath,
                            onValueChange = { addWorkspacePath = it; addWorkspaceError = null },
                            modifier = Modifier.fillMaxWidth().focusRequester(addWorkspaceFocus),
                            singleLine = true,
                            enabled = !addWorkspaceBusy,
                            textStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submitAddWorkspace() }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (addWorkspacePath.isEmpty()) {
                                        Text("Host 目录绝对路径，例如 /home/user/project", color = palette.textTertiary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    inner()
                                }
                            },
                        )
                    }
                    Text(
                        "浏览 Host 目录",
                        color = palette.accent,
                        fontSize = 13.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !addWorkspaceBusy) {
                                addWorkspaceBrowse = true
                                addWorkspaceBrowsePath = null
                                addWorkspaceBrowseListing = null
                                addWorkspaceBrowseError = null
                                addWorkspaceShowHidden = false
                                addWorkspaceNewFolderOpen = false
                                addWorkspaceNewFolderName = ""
                                addWorkspaceNewFolderError = null
                                addWorkspaceBrowseReload++
                            }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                    if (addWorkspaceBusy) {
                        Spacer(Modifier.height(8.dp))
                        Text("正在添加工作区…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    addWorkspaceError?.takeIf { it.isNotBlank() }?.let { message ->
                        Spacer(Modifier.height(8.dp))
                        Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        DrawerButton(
                            text = "取消",
                            onClick = {
                                if (!addWorkspaceBusy) {
                                    addWorkspaceOpen = false
                                    addWorkspaceError = null
                                    addWorkspaceBrowse = false
                                    addWorkspaceBrowseError = null
                                }
                            },
                            enabled = !addWorkspaceBusy,
                        )
                        Spacer(Modifier.width(8.dp))
                        DrawerButton(
                            text = "添加",
                            onClick = { submitAddWorkspace() },
                            primary = true,
                            enabled = !addWorkspaceBusy && addWorkspacePath.trim().isNotEmpty(),
                        )
                    }
                }
            }
        }

        // 重命名模态
        renameTarget?.let { target ->
            DrawerModalCard(
                onDismiss = { if (!renameBusy) { renameTarget = null; renameError = null } },
                dismissible = !renameBusy,
            ) {
                Text("重命名会话", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.inputMajor)
                        .border(1.dp, palette.borderL4, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = renameDraft,
                        onValueChange = { renameDraft = it; renameError = null },
                        modifier = Modifier.fillMaxWidth().focusRequester(renameFocus),
                        singleLine = true,
                        enabled = !renameBusy,
                        textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = palette.textPrimary),
                        cursorBrush = SolidColor(palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitRename() }),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (renameDraft.isEmpty()) Text("会话名称", color = palette.textTertiary, fontSize = 16.sp, maxLines = 1)
                                inner()
                            }
                        },
                    )
                }
                if (renameBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在重命名…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                renameError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DrawerButton(
                        text = "取消",
                        onClick = { if (!renameBusy) { renameTarget = null; renameError = null } },
                        enabled = !renameBusy,
                    )
                    Spacer(Modifier.width(8.dp))
                    DrawerButton(
                        text = "重命名",
                        onClick = { submitRename() },
                        primary = true,
                        enabled = !renameBusy && renameDraft.trim().isNotEmpty(),
                    )
                }
            }
        }

        // 停止并归档确认模态
        archiveConfirm?.let { state ->
            DrawerModalCard(
                onDismiss = { if (!archiveConfirmBusy) { archiveConfirm = null; archiveConfirmError = null } },
                dismissible = !archiveConfirmBusy,
            ) {
                Text("停止并归档此会话？", color = palette.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "“${state.title}”仍有正在进行的工作。归档会先停止这些工作；之后可在侧栏筛选“全部对话（显示已归档）”中恢复会话，被停止的工作不会自动继续。",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(14.dp))
                Text("将被停止的工作", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                for (line in state.activityLines.ifEmpty { listOf("进行中的工作") }) {
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                        Text("•", color = palette.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.width(12.dp))
                        Text(line, color = palette.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                    }
                }
                if (archiveConfirmBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在停止并归档…", color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                archiveConfirmError?.takeIf { it.isNotBlank() }?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    DrawerButton(
                        text = "取消",
                        onClick = { if (!archiveConfirmBusy) { archiveConfirm = null; archiveConfirmError = null } },
                        enabled = !archiveConfirmBusy,
                    )
                    Spacer(Modifier.width(8.dp))
                    DrawerButton(
                        text = "停止并归档",
                        onClick = { requestStopAndArchive(state) },
                        danger = true,
                        enabled = !archiveConfirmBusy,
                    )
                }
            }
        }

        // 成功/提示 toast（归档带 6s 撤销与筛选入口）
        toast?.let { current ->
            DrawerToastHost(
                toast = current,
                onUndo = { sessionId -> toast = null; requestUnarchive(sessionId) },
                onShowArchived = { toast = null; archivedFilter = DrawerArchivedFilter.Show },
            )
        }
    }
}

// ── 复用组件 ─────────────────────────────────────────────────────────────

@Composable
private fun DrawerIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    iconSize: Dp = 18.dp,
    visualSize: Dp = 30.dp,
    touchSize: Dp = 44.dp,
    background: Color = Color.Transparent,
) {
    val palette = LocalDshPalette.current
    val iconTint = tint ?: palette.textSecondary
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(visualSize).clip(RoundedCornerShape(8.dp)).background(background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = if (enabled) iconTint else iconTint.copy(alpha = 0.35f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun DrawerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = LocalDshPalette.current
    val shape = RoundedCornerShape(12.dp)
    val background = when {
        primary && !danger -> palette.primaryButton
        danger -> palette.errorBg
        else -> palette.selector
    }
    val foreground = when {
        primary && !danger -> palette.primaryButtonText
        danger -> palette.error
        else -> palette.textPrimary
    }
    val borderColor = when {
        primary && !danger -> Color.Transparent
        danger -> palette.errorBorder
        else -> palette.borderL3
    }
    Box(
        modifier = modifier.height(44.dp).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(shape)
                .background(background)
                .border(0.5.dp, borderColor, shape)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text,
                color = foreground.copy(alpha = if (enabled) 1f else 0.4f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DrawerPanelRow(
    iconRes: Int,
    label: String,
    active: Boolean,
    trailingPin: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(12.dp))
                .background(if (active) palette.hover else Color.Transparent),
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(iconRes), contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                color = palette.textPrimary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingPin) {
                Icon(painterResource(R.drawable.lucide_ic_pin), contentDescription = null, tint = palette.textCaption, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun DrawerWorkspaceRow(
    title: String,
    expanded: Boolean,
    containsCurrent: Boolean,
    workspaceId: String?,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onRename: () -> Unit,
    onArchiveAll: () -> Unit,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    onDelete: () -> Unit,
    onToggle: () -> Unit,
) {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (expanded) R.drawable.lucide_ic_folder_open else R.drawable.lucide_ic_folder),
                contentDescription = null,
                tint = if (containsCurrent) palette.accent else palette.textSecondary,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                title,
                color = palette.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (workspaceId != null) {
                Box {
                    DrawerIconButton(
                        iconRes = R.drawable.lucide_ic_ellipsis,
                        contentDescription = "工作区操作",
                        onClick = onMenuOpen,
                        tint = if (menuOpen) palette.textPrimary else palette.textTertiary,
                        iconSize = 18.dp,
                        visualSize = 28.dp,
                    )
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = onMenuDismiss,
                        modifier = Modifier.width(190.dp),
                        offset = DpOffset(0.dp, 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = palette.layer2,
                        tonalElevation = 0.dp,
                        shadowElevation = 10.dp,
                        border = BorderStroke(0.5.dp, palette.borderL2),
                    ) {
                        if (canMoveUp) {
                            DrawerMenuRow(
                                label = "上移工作区",
                                iconRes = R.drawable.lucide_ic_chevron_up,
                                onClick = onMoveUp,
                            )
                        }
                        if (canMoveDown) {
                            DrawerMenuRow(
                                label = "下移工作区",
                                iconRes = R.drawable.lucide_ic_chevron_down,
                                onClick = onMoveDown,
                            )
                        }
                        if (canMoveUp || canMoveDown) DrawerMenuDivider()
                        DrawerMenuRow(
                            label = "重命名工作区",
                            iconRes = R.drawable.lucide_ic_pencil,
                            onClick = onRename,
                        )
                        DrawerMenuRow(
                            label = "归档全部会话",
                            iconRes = R.drawable.lucide_ic_archive,
                            onClick = onArchiveAll,
                        )
                        DrawerMenuRow(
                            label = "删除工作区",
                            iconRes = R.drawable.lucide_ic_trash,
                            onClick = onDelete,
                            danger = true,
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun DrawerMoreDialog(
    version: String,
    onRefresh: () -> Unit,
    onSearch: () -> Unit,
    onLicenses: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("更多", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text("DSH Handheld · v" + version, color = p.textTertiary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            DrawerMenuRow(label = "刷新会话列表", iconRes = R.drawable.lucide_ic_refresh_cw, onClick = onRefresh)
            DrawerMenuRow(label = "搜索会话", iconRes = R.drawable.lucide_ic_search, onClick = onSearch)
            DrawerMenuRow(label = "开源许可", iconRes = R.drawable.lucide_ic_file_text, onClick = onLicenses)
            Spacer(Modifier.height(8.dp))
            MobButton("关闭", onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DrawerSessionRow(
    item: NativeSessionItem,
    title: String,
    archived: Boolean,
    pinned: Boolean,
    selected: Boolean,
    unread: Boolean = false,
    unreadFailed: Boolean = false,
    hasDraft: Boolean = false,
    menuOpen: Boolean,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    onOpen: () -> Unit,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onPin: (Boolean) -> Unit,
    onRename: () -> Unit,
    onMarkUnread: () -> Unit,
    onMarkRead: () -> Unit = {},
    onFork: () -> Unit,
    onCopyId: () -> Unit,
) {
    val palette = LocalDshPalette.current
    val rowBackground = when {
        selected && !archived -> palette.hover
        menuOpen -> palette.hover
        else -> Color.Transparent
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(12.dp))
                .background(rowBackground),
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerRowStatus(archived = archived, pinned = pinned, running = item.running, blank = item.blank)
            Spacer(Modifier.width(6.dp))
            Text(
                title,
                color = if (archived) palette.textCaption else palette.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasDraft) {
                Spacer(Modifier.width(4.dp))
                Text(
                    "草稿",
                    color = palette.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(palette.accent.copy(alpha = 0.12f)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            if (unread) {
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (unreadFailed) palette.error else palette.accent))
            }
            if (!item.blank) {
                Box {
                    DrawerIconButton(
                        iconRes = R.drawable.lucide_ic_ellipsis,
                        contentDescription = "会话操作",
                        onClick = onMenuOpen,
                        tint = if (menuOpen) palette.textPrimary else palette.textTertiary,
                        iconSize = 18.dp,
                        visualSize = 28.dp,
                    )
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = onMenuDismiss,
                        modifier = Modifier.width(220.dp),
                        offset = DpOffset(0.dp, 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = palette.layer2,
                        tonalElevation = 0.dp,
                        shadowElevation = 10.dp,
                        border = BorderStroke(0.5.dp, palette.borderL2),
                    ) {
                        DrawerSessionMenuContent(
                            archived = archived,
                            pinned = pinned,
                            unread = unread,
                            canMoveUp = canMoveUp,
                            canMoveDown = canMoveDown,
                            onMoveUp = onMoveUp,
                            onMoveDown = onMoveDown,
                            onPin = onPin,
                            onRename = onRename,
                            onMarkUnread = onMarkUnread,
                            onMarkRead = onMarkRead,
                            onFork = onFork,
                            onCopyId = onCopyId,
                            onArchive = onArchive,
                            onUnarchive = onUnarchive,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerRowStatus(archived: Boolean, pinned: Boolean, running: Boolean, blank: Boolean) {
    val palette = LocalDshPalette.current
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when {
            blank -> Unit
            archived -> Icon(painterResource(R.drawable.lucide_ic_archive), contentDescription = null, tint = palette.textCaption, modifier = Modifier.size(13.dp))
            running -> OngoingSpinner(color = palette.accent, size = 14.dp)
            pinned -> Icon(painterResource(R.drawable.lucide_ic_pin), contentDescription = null, tint = palette.accent, modifier = Modifier.size(13.dp))
            else -> Box(Modifier.size(6.dp).clip(CircleShape).background(palette.textCaption))
        }
    }
}

@Composable
private fun OngoingSpinner(color: Color, size: Dp = 14.dp) {
    val transition = rememberInfiniteTransition(label = "drawer-spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "drawer-spinner-angle",
    )
    Canvas(Modifier.size(size)) {
        val strokeWidth = 1.8.dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        val diameter = this.size.minDimension - strokeWidth
        val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)
        drawArc(
            color = color.copy(alpha = 0.22f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = Size(diameter, diameter),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = topLeft,
            size = Size(diameter, diameter),
            style = stroke,
        )
    }
}

@Composable
private fun drawerSkeletonAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "drawer-skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.86f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "drawer-skeleton-alpha",
    )
    return alpha
}

@Composable
private fun DrawerSkeletonRow(index: Int, alpha: Float) {
    val palette = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(palette.textDimmed.copy(alpha = alpha)))
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .height(12.dp)
                .fillMaxWidth(if (index % 2 == 0) 0.58f else 0.44f)
                .clip(RoundedCornerShape(6.dp))
                .background(palette.textDimmed.copy(alpha = alpha)),
        )
    }
}

@Composable
private fun DrawerSearchSkeletonRow(index: Int, alpha: Float) {
    val palette = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(palette.textDimmed.copy(alpha = alpha)))
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .height(13.dp)
                    .fillMaxWidth(if (index % 2 == 0) 0.62f else 0.5f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.textDimmed.copy(alpha = alpha)),
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .height(10.dp)
                    .fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(palette.textDimmed.copy(alpha = alpha * 0.8f)),
            )
        }
    }
}

@Composable
private fun DrawerOverflowRow(text: String, onClick: () -> Unit) {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 30.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DrawerSearchResultRow(
    entry: DrawerEntry.SearchResult,
    pinned: Boolean = false,
    unread: Boolean = false,
    unreadFailed: Boolean = false,
    menuOpen: Boolean = false,
    onMenuOpen: () -> Unit = {},
    onMenuDismiss: () -> Unit = {},
    onOpen: () -> Unit,
    onUnarchive: () -> Unit,
    onArchive: () -> Unit = {},
    onPin: (Boolean) -> Unit = {},
    onRename: () -> Unit = {},
    onMarkUnread: () -> Unit = {},
    onMarkRead: () -> Unit = {},
    onFork: () -> Unit = {},
    onCopyId: () -> Unit = {},
) {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (entry.selected) palette.hover else Color.Transparent)
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.size(16.dp).padding(top = 2.dp), contentAlignment = Alignment.Center) {
                when {
                    entry.archived -> Icon(painterResource(R.drawable.lucide_ic_archive), contentDescription = null, tint = palette.textCaption, modifier = Modifier.size(13.dp))
                    entry.item.running -> OngoingSpinner(color = palette.accent, size = 14.dp)
                    else -> Box(Modifier.size(6.dp).clip(CircleShape).background(palette.textCaption))
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entry.title,
                        color = if (entry.archived) palette.textCaption else palette.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (unread) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (unreadFailed) palette.error else palette.accent))
                    }
                    if (entry.archived) {
                        DrawerIconButton(
                            iconRes = R.drawable.lucide_ic_archive_restore,
                            contentDescription = "取消归档",
                            onClick = onUnarchive,
                            tint = palette.textTertiary,
                            iconSize = 15.dp,
                            visualSize = 26.dp,
                            touchSize = 40.dp,
                        )
                    }
                    DrawerIconButton(
                        iconRes = R.drawable.lucide_ic_ellipsis,
                        contentDescription = "会话操作",
                        onClick = onMenuOpen,
                        tint = if (menuOpen) palette.textPrimary else palette.textTertiary,
                        iconSize = 18.dp,
                        visualSize = 28.dp,
                    )
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = onMenuDismiss,
                        modifier = Modifier.width(220.dp),
                        offset = DpOffset(0.dp, 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = palette.layer2,
                        tonalElevation = 0.dp,
                        shadowElevation = 10.dp,
                        border = BorderStroke(0.5.dp, palette.borderL2),
                    ) {
                        DrawerSessionMenuContent(
                            archived = entry.archived,
                            pinned = pinned,
                            unread = unread,
                            onPin = onPin,
                            onRename = onRename,
                            onMarkUnread = onMarkUnread,
                            onMarkRead = onMarkRead,
                            onFork = onFork,
                            onCopyId = onCopyId,
                            onArchive = onArchive,
                            onUnarchive = onUnarchive,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entry.workspace,
                        color = palette.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 104.dp),
                    )
                    entry.snippet?.let { snippet ->
                        Spacer(Modifier.width(6.dp))
                        Text(
                            snippet,
                            color = if (entry.archived) palette.textCaption else palette.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerEmptyState(entry: DrawerEntry.Empty) {
    val palette = LocalDshPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 72.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(entry.iconRes),
            contentDescription = null,
            tint = if (entry.isError) palette.error else palette.textCaption,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            entry.text,
            color = if (entry.isError) palette.textPrimary else palette.textTertiary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = if (entry.isError) FontWeight.Medium else FontWeight.Normal,
        )
        entry.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Spacer(Modifier.height(6.dp))
            Text(detail, color = palette.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        val action = entry.action
        val actionLabel = entry.actionLabel
        if (action != null && actionLabel != null) {
            Spacer(Modifier.height(12.dp))
            if (entry.isError) {
                DrawerButton(text = actionLabel, onClick = { action() }, primary = true)
            } else {
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { action() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(actionLabel, color = palette.accent, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun DrawerErrorBanner(message: String, onRetry: () -> Unit) {
    val palette = LocalDshPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.errorBg)
            .border(0.5.dp, palette.errorBorder, RoundedCornerShape(12.dp))
            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.lucide_ic_triangle_alert), contentDescription = null, tint = palette.error, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            message,
            color = if (palette.dark) palette.errorSoft else palette.error,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onRetry)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("重试", color = palette.accent, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun DrawerHint(entry: DrawerEntry.Hint) {
    val palette = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            entry.text,
            color = palette.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
        val action = entry.action
        val actionLabel = entry.actionLabel
        if (action != null && actionLabel != null) {
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { action() }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(actionLabel, color = palette.accent, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun DrawerMenuRow(
    label: String,
    iconRes: Int,
    onClick: () -> Unit,
    tint: Color? = null,
    danger: Boolean = false,
    height: Dp = 44.dp,
) {
    val palette = LocalDshPalette.current
    val iconTint = when {
        danger -> palette.error
        tint != null -> tint
        else -> palette.textSecondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = if (danger) palette.error else palette.textPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DrawerMenuChoice(
    label: String,
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    muted: Boolean = false,
    height: Dp = 36.dp,
) {
    val palette = LocalDshPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (muted) palette.textCaption else palette.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = if (muted) palette.textTertiary else palette.textPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = "已选中", tint = palette.accent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun DrawerMenuLabel(text: String) {
    val palette = LocalDshPalette.current
    Text(
        text,
        color = palette.textTertiary,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun DrawerMenuDivider() {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .height(0.5.dp)
            .background(palette.borderL2),
    )
}

@Composable
private fun DrawerViewOptionsMenuContent(
    groupMode: DrawerGroupMode,
    archivedFilter: DrawerArchivedFilter,
    orderMode: DrawerOrderMode,
    onGroupPick: (DrawerGroupMode) -> Unit,
    onOrderManual: () -> Unit,
    onOrderUpdated: () -> Unit,
    onFilterPick: (DrawerArchivedFilter) -> Unit,
) {
    DrawerMenuLabel("分组方式")
    DrawerMenuChoice(
        label = "按工作区",
        iconRes = R.drawable.lucide_ic_folder_open,
        selected = groupMode == DrawerGroupMode.Workspace,
        onClick = { onGroupPick(DrawerGroupMode.Workspace) },
    )
    DrawerMenuChoice(
        label = "按工作区树",
        iconRes = R.drawable.lucide_ic_folder_open,
        selected = groupMode == DrawerGroupMode.Tree,
        onClick = { onGroupPick(DrawerGroupMode.Tree) },
    )
    DrawerMenuChoice(
        label = "单列表",
        iconRes = R.drawable.lucide_ic_list,
        selected = groupMode == DrawerGroupMode.Flat,
        onClick = { onGroupPick(DrawerGroupMode.Flat) },
    )
    DrawerMenuDivider()
    DrawerMenuLabel("排序方式")
    DrawerMenuChoice(
        label = "手动排序",
        iconRes = R.drawable.lucide_ic_chevron_up,
        selected = orderMode == DrawerOrderMode.Manual,
        onClick = onOrderManual,
    )
    DrawerMenuChoice(
        label = "最近更新",
        iconRes = R.drawable.lucide_ic_clock,
        selected = orderMode == DrawerOrderMode.Updated,
        onClick = onOrderUpdated,
    )
    DrawerMenuDivider()
    DrawerMenuLabel("筛选会话")
    DrawerMenuChoice(
        label = "隐藏已归档",
        iconRes = R.drawable.lucide_ic_archive,
        selected = archivedFilter == DrawerArchivedFilter.Hide,
        onClick = { onFilterPick(DrawerArchivedFilter.Hide) },
    )
    DrawerMenuChoice(
        label = "全部对话（显示已归档）",
        iconRes = R.drawable.lucide_ic_message_circle,
        selected = archivedFilter == DrawerArchivedFilter.Show,
        onClick = { onFilterPick(DrawerArchivedFilter.Show) },
    )
    DrawerMenuChoice(
        label = "仅显示已归档",
        iconRes = R.drawable.lucide_ic_archive_restore,
        selected = archivedFilter == DrawerArchivedFilter.Only,
        onClick = { onFilterPick(DrawerArchivedFilter.Only) },
    )
}

@Composable
private fun DrawerSessionMenuContent(
    archived: Boolean,
    pinned: Boolean,
    unread: Boolean = false,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    onPin: (Boolean) -> Unit,
    onRename: () -> Unit,
    onMarkUnread: () -> Unit,
    onMarkRead: () -> Unit = {},
    onFork: () -> Unit,
    onCopyId: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
) {
    val palette = LocalDshPalette.current
    if (!archived) {
        DrawerMenuRow(
            label = if (pinned) "取消置顶" else "置顶会话",
            iconRes = R.drawable.lucide_ic_pin,
            tint = if (pinned) palette.accent else palette.textSecondary,
            onClick = { onPin(!pinned) },
        )
        if (canMoveUp) DrawerMenuRow("上移会话", R.drawable.lucide_ic_chevron_up, onClick = onMoveUp)
        if (canMoveDown) DrawerMenuRow("下移会话", R.drawable.lucide_ic_chevron_down, onClick = onMoveDown)
        if (canMoveUp || canMoveDown) DrawerMenuDivider()
        DrawerMenuRow("重命名", R.drawable.lucide_ic_pencil, onClick = onRename)
        DrawerMenuRow(
            sessionReadToggleLabel(unread),
            R.drawable.lucide_ic_message_circle,
            onClick = if (unread) onMarkRead else onMarkUnread,
        )
        DrawerMenuRow("分叉会话", R.drawable.lucide_ic_branch, onClick = onFork)
    } else {
        DrawerMenuRow("重命名", R.drawable.lucide_ic_pencil, onClick = onRename)
        DrawerMenuRow("分叉会话", R.drawable.lucide_ic_branch, onClick = onFork)
    }
    DrawerMenuDivider()
    DrawerMenuRow("复制 Session ID", R.drawable.lucide_ic_copy, onClick = onCopyId)
    DrawerMenuDivider()
    if (archived) {
        DrawerMenuRow("取消归档", R.drawable.lucide_ic_archive_restore, onClick = onUnarchive)
    } else {
        DrawerMenuRow("归档会话", R.drawable.lucide_ic_archive, onClick = onArchive)
    }
}

@Composable
private fun DrawerModalCard(
    onDismiss: () -> Unit,
    dismissible: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalDshPalette.current
    val cardShape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .background(palette.scrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (dismissible) onDismiss() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(palette.layer2)
                .border(0.5.dp, palette.borderL2, cardShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(24.dp),
            content = content,
        )
    }
}

@Composable
private fun DrawerToastHost(
    toast: DrawerToast,
    onUndo: (String) -> Unit,
    onShowArchived: () -> Unit,
) {
    val palette = LocalDshPalette.current
    Box(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.primaryButton)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (toast) {
                is DrawerToast.Message -> {
                    Text(
                        toast.text,
                        color = palette.primaryButtonText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
                is DrawerToast.Archived -> {
                    Text(
                        if (toast.stopped) "已停止并归档，可" else "会话已归档，可",
                        color = palette.primaryButtonText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                    DrawerToastAction(text = "撤销", color = palette.accentStrong, onClick = { onUndo(toast.sessionId) })
                    Text("或", color = palette.primaryButtonText.copy(alpha = 0.75f), fontSize = 13.sp, lineHeight = 18.sp)
                    DrawerToastAction(text = "筛选已归档会话", color = palette.accentStrong, onClick = onShowArchived)
                }
            }
        }
    }
}

@Composable
private fun DrawerToastAction(text: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
