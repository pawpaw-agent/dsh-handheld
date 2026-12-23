package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.io.File
import java.util.Locale

/*
 * 原生「文件」全屏面板与交付物卡片（对齐手机端 dsh web，浅色为主、同时兼容深色）。
 *
 * - NativeFilesPanel：右栏文件页（顶部「文件」strip、根路径头、隐藏项开关、刷新/搜索/搜索设置）。
 *   树形懒加载目录（展开目录时读子目录）、自动刷新（workspaceFiles/changes，按根/已展开目录订阅）、
 *   搜索排除规则/隐藏项/遵循 .gitignore 按工作区根持久化；文本/代码/Markdown/图片预览、PDF/二进制提示。
 *   全部取色走 LocalDshPalette.current，不使用旧深色 DshColors。
 * - NativeDeliverablesSection：聊天消息里的交付物卡片（2 列；窄容器单列；>4 折叠；预览/保存/分享）；
 *   保存/分享仅在交付物卡片区提供。
 * - NativeFilePreviewDialog / NativeFilePreviewContent：文件面板、交付物卡片与工具路径共用的全屏预览
 *   （无标题/副标题/底栏保存/分享/打开方式/操作反馈行，仅顶部返回/重新读取图标）。
 * - 文件行/搜索行长按动作菜单：下载到本机；图片额外可复制图片（移动端替代 Web 右键）。
 *
 * 文件 API 走 NativeClientActivity 已有方法：listWorkspaceFiles / readWorkspaceText / downloadWorkspaceFile / searchWorkspaceFiles /
 * openWorkspaceFilesChanges（raw stream workspaceFiles/changes）。
 */

private const val TEXT_PAGE_LINES = 1000
private const val MAX_IMAGE_DIMENSION = 2400
private const val SEARCH_DEBOUNCE_MS = 260L
private const val TWO_COLUMN_BREAKPOINT = 620
private val FilesMonoFont = FontFamily(Font(R.font.jetbrains_mono_regular))

private val FileBadgeBlue = Color(0xFF4176E6)
private val FileBadgeViolet = Color(0xFF8B76F6)
private val FileBadgeRed = Color(0xFFE5484D)
private val FileBadgeGreen = Color(0xFF16A34A)
private val FileBadgeAmber = Color(0xFFE08A1E)
private val FileBadgeTeal = Color(0xFF0D9488)
private val FileBadgeGray = Color(0xFF8A9099)

/** 交付物卡片保存/分享操作图标（Lucide 线框风格；自绘避免依赖额外 drawable 资源）。 */
private object FileActionIcons {
    val download: ImageVector = lineIcon("FileDownload") {
        moveTo(12f, 15f); lineTo(12f, 3f)
        moveTo(7f, 8f); lineTo(12f, 3f); lineTo(17f, 8f)
        moveTo(4f, 14f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 14f)
    }
    val share: ImageVector = lineIcon("FileShare") {
        moveTo(4f, 12f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 12f)
        moveTo(8f, 7f); lineTo(12f, 3f); lineTo(16f, 7f)
        moveTo(12f, 3f); lineTo(12f, 15f)
    }
}

private fun lineIcon(name: String, pathBuilder: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder,
        )
    }.build()

private data class FileEntry(val name: String, val type: String, val size: Long = -1L)

private data class FileActionTarget(val path: String, val name: String)

private enum class FileTreeItemKind { ENTRY, LOADING, ERROR, HINT }

private data class FileTreeItem(
    val key: String,
    val relPath: String,
    val depth: Int,
    val kind: FileTreeItemKind,
    val entry: FileEntry? = null,
    val expanded: Boolean = false,
    val message: String = "",
    val error: Boolean = false,
    val retry: Boolean = false,
)

private data class DirListing(val entries: List<FileEntry>, val truncated: Boolean)

private sealed interface DirState {
    data object Loading : DirState
    data class Loaded(val listing: DirListing) : DirState
    data class Failed(val message: String) : DirState
}

private data class SearchMatch(val path: String, val type: String)

private data class SearchResult(val matches: List<SearchMatch>, val truncated: Boolean, val incomplete: Boolean)

private sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Loaded(val result: SearchResult) : SearchState
    data class Failed(val message: String) : SearchState
}

private data class FileRef(val path: String, val name: String)

private data class TextPage(val text: String, val offset: Int, val lines: Int, val eof: Boolean)

private sealed interface PreviewState {
    data object Loading : PreviewState
    /** Office 经 Host officeKit 转 PDF 期间（比普通读取慢，给手机端明确进度文案）。 */
    data object OfficeLoading : PreviewState
    data class Text(
        val text: String,
        val nextOffset: Int,
        val lineCount: Int,
        val eof: Boolean,
        val loadingMore: Boolean = false,
        val moreError: String? = null,
    ) : PreviewState
    data class Image(val bitmap: Bitmap) : PreviewState
    data class Pdf(val file: File, val missingFonts: List<String> = emptyList()) : PreviewState
    data class Spreadsheet(val workbook: SpreadsheetWorkbook) : PreviewState
    data class Binary(val message: String) : PreviewState
    data class Failed(val message: String) : PreviewState
}

private data class ActionFeedback(val text: String, val error: Boolean = false)

private enum class PreviewKind { TEXT, CODE, MARKDOWN, IMAGE, BINARY }

private enum class BadgeGlyph { LABEL, IMAGE, TEXT }

private data class FileBadgeStyle(val color: Color, val glyph: BadgeGlyph, val label: String)

// ── 对外入口：文件全屏面板 ──────────────────────────────────────────────

/**
 * 全屏「文件」面板：顶部「文件」strip + 路径头 + 文件列表/搜索 + 全屏预览（覆盖在面板内）。
 * 由壳层（已消费 safeDrawing）全屏承载，面板内只补 IME inset；onClose 由调用方关闭右栏/恢复聊天页。
 */
@Composable
internal fun NativeFilesPanel(
    activity: NativeClientActivity,
    sessionId: String,
    onClose: () -> Unit,
) {
    val palette = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rootPath by remember(sessionId) { mutableStateOf("") }
    var dirs by remember(sessionId) { mutableStateOf<Map<String, DirState>>(emptyMap()) }
    var expanded by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    var reloadTick by remember(sessionId) { mutableIntStateOf(0) }
    var searchActive by remember(sessionId) { mutableStateOf(false) }
    var searchQuery by remember(sessionId) { mutableStateOf("") }
    var searchState by remember(sessionId) { mutableStateOf<SearchState>(SearchState.Idle) }
    var searchRetry by remember(sessionId) { mutableIntStateOf(0) }
    var searchPrefs by remember(sessionId) { mutableStateOf(defaultFileSearchPrefs()) }
    var settingsOpen by remember(sessionId) { mutableStateOf(false) }
    var preview by remember(sessionId) { mutableStateOf<FileRef?>(null) }
    var actionTarget by remember(sessionId) { mutableStateOf<FileActionTarget?>(null) }
    var actionBusy by remember(sessionId) { mutableStateOf(false) }
    val treeListState = remember(sessionId) { LazyListState() }
    val searchListState = remember(sessionId) { LazyListState() }
    val showHidden = searchPrefs.showHidden

    fun updatePrefs(next: FileSearchPrefs) {
        searchPrefs = next
        FileSearchPrefsStore.save(context, rootPath, next)
    }
    fun loadDir(path: String, showLoading: Boolean) {
        val current = dirs[path]
        if (showLoading || current == null || current is DirState.Loading) {
            dirs = dirs + (path to DirState.Loading)
        }
        scope.launch {
            try {
                val listing = withContext(Dispatchers.IO) { loadDirectory(activity, sessionId, path) }
                dirs = dirs + (path to DirState.Loaded(listing))
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                dirs = dirs + (path to DirState.Failed(friendlyFileError(t.message, "读取失败")))
            }
        }
    }
    fun toggleDir(rel: String) {
        if (expanded.contains(rel)) {
            expanded = expanded - rel
        } else {
            expanded = expanded + rel
            val current = dirs[rel]
            loadDir(rel, showLoading = current == null || current is DirState.Failed)
        }
    }
    val closeSearch: () -> Unit = {
        searchActive = false
        searchQuery = ""
        searchState = SearchState.Idle
    }
    fun revealDirectory(target: String) {
        val rel = searchTargetRelative(target, rootPath)
        closeSearch()
        if (rel.isEmpty()) return
        val parts = rel.split('/').filter { it.isNotEmpty() }
        var acc = ""
        val next = expanded.toMutableSet()
        for (part in parts) {
            acc = if (acc.isEmpty()) part else acc + "/" + part
            next += acc
            val current = dirs[acc]
            loadDir(acc, showLoading = current == null || current is DirState.Failed)
        }
        expanded = next
    }
    fun startDownload(target: FileActionTarget) {
        scope.launch {
            actionBusy = true
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, target.path, context) }
                val saved = withContext(Dispatchers.IO) { NativeFileStore.saveToDownloads(context, file, target.name) }
                Toast.makeText(context, "已保存到 " + saved, Toast.LENGTH_SHORT).show()
                actionTarget = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "保存失败"), Toast.LENGTH_SHORT).show()
            } finally {
                actionBusy = false
            }
        }
    }
    fun copyFilePath(text: String) {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            manager?.setPrimaryClip(ClipData.newPlainText("路径", fileAbsoluteCopyPath(rootPath, text)))
            Toast.makeText(context, "已复制路径", Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show() }
    }
    fun startShare(target: FileActionTarget) {
        scope.launch {
            actionBusy = true
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, target.path, context) }
                val ok = withContext(Dispatchers.IO) { NativeFileStore.share(context, file, target.name) }
                if (ok) {
                    actionTarget = null
                } else {
                    Toast.makeText(context, "没有可用的分享目标", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "分享失败"), Toast.LENGTH_SHORT).show()
            } finally {
                actionBusy = false
            }
        }
    }
    fun startCopyImage(target: FileActionTarget) {
        scope.launch {
            actionBusy = true
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, target.path, context) }
                val ok = withContext(Dispatchers.IO) { NativeFileStore.copyImageToClipboard(context, file, target.name) }
                Toast.makeText(context, if (ok) "已复制图片" else "复制图片失败", Toast.LENGTH_SHORT).show()
                if (ok) actionTarget = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "复制图片失败"), Toast.LENGTH_SHORT).show()
            } finally {
                actionBusy = false
            }
        }
    }

    // 会话工作区根：只用于路径头、按根持久化的搜索偏好和 watch 绝对路径；列目录由 Host 解析。
    LaunchedEffect(sessionId) {
        val root = withContext(Dispatchers.IO) {
            runCatching {
                activity.loadSessions()
                    .firstOrNull { it.sessionId == sessionId }
                    ?.let { it.workingDirectory.ifBlank { it.cwd } }
                    .orEmpty()
                    .trim()
            }.getOrDefault("")
        }
        rootPath = root
        searchPrefs = withContext(Dispatchers.IO) { FileSearchPrefsStore.load(context, root) }
    }

    // 初始/手动刷新：重读根与已展开目录；已有列表先保留，新结果回来再替换。
    LaunchedEffect(sessionId, reloadTick) {
        loadDir("", showLoading = dirs[""] !is DirState.Loaded)
        expanded.forEach { rel -> loadDir(rel, showLoading = false) }
    }

    LaunchedEffect(sessionId, searchActive, searchQuery, searchRetry, searchPrefs, rootPath) {
        val query = searchQuery.trim()
        if (!searchActive || query.isEmpty()) {
            searchState = SearchState.Idle
            return@LaunchedEffect
        }
        searchState = SearchState.Loading
        delay(SEARCH_DEBOUNCE_MS)
        try {
            val result = withContext(Dispatchers.IO) { searchWorkspace(activity, sessionId, query, searchPrefs) }
            searchState = SearchState.Loaded(result)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            searchState = SearchState.Failed(friendlyFileError(t.message, "搜索失败"))
        }
    }

    // 目录自动刷新：按 Web 的 watchDirectory 思路订阅根与所有已展开目录；
    // 自动刷新是增强能力：不可 watch/断流时退避重试，不弹错，手动刷新与预览始终可用。
    LaunchedEffect(sessionId, rootPath, expanded, activity.clientGeneration) {
        if (rootPath.isBlank()) return@LaunchedEffect
        val targets = LinkedHashMap<String, String>()
        targets[""] = rootPath
        expanded.forEach { rel -> targets[rel] = joinRootPath(rootPath, rel) }
        coroutineScope {
            targets.forEach { (rel, watchPath) ->
                launch(Dispatchers.IO) {
                    var backoff = 1_000L
                    while (isActive) {
                        var stream: DshStream? = null
                        try {
                            stream = activity.openWorkspaceFilesChanges(sessionId, watchPath)
                            while (isActive) {
                                val event = stream.next(500)
                                when (event) {
                                    is DshStreamEvent.Timeout -> Unit
                                    is DshStreamEvent.Item -> {
                                        if (parseWorkspaceFileWatchFrame(event.valueJson) is WorkspaceFileWatchFrame.Changed) {
                                            delay(200)
                                            withContext(Dispatchers.Main) { loadDir(rel, showLoading = false) }
                                        }
                                    }
                                    is DshStreamEvent.Error -> throw IllegalStateException(event.code + ": " + event.message)
                                    DshStreamEvent.End, DshStreamEvent.Closed -> break
                                }
                            }
                            backoff = 1_000L
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            // 自动刷新失败静默退避；别把文件树变成错误页。
                        } finally {
                            runCatching { stream?.shutdown() }
                        }
                        if (!isActive) break
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(10_000L)
                    }
                }
            }
        }
    }

    BackHandler {
        when {
            settingsOpen -> settingsOpen = false
            preview != null -> preview = null
            searchActive -> closeSearch()
            else -> onClose()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(palette.bgBase)
            .imePadding()
            .testTag("native-files-panel"),
    ) {
        Column(Modifier.fillMaxSize()) {
            FilesTopStrip(onClose = onClose)
            FilesHairline(palette.borderL2)
            if (searchActive) {
                FilesSearchHeader(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onBack = closeSearch,
                    onClear = { searchQuery = "" },
                    showHidden = showHidden,
                    onToggleHidden = { updatePrefs(searchPrefs.copy(showHidden = !showHidden)) },
                    onSettings = { settingsOpen = true },
                )
            } else {
                FilesPathHeader(
                    displayPath = rootPath.ifBlank { "/" },
                    showHidden = showHidden,
                    onToggleHidden = { updatePrefs(searchPrefs.copy(showHidden = !showHidden)) },
                    onRefresh = { reloadTick++ },
                    onSearch = { searchActive = true; searchQuery = "" },
                    onSettings = { settingsOpen = true },
                )
            }
            FilesHairline(palette.borderL2)
            Box(Modifier.fillMaxSize()) {
                if (searchActive && searchQuery.isNotBlank()) {
                    FilesSearchBody(
                        state = searchState,
                        query = searchQuery,
                        listState = searchListState,
                        emptyHint = searchEmptyHint(searchPrefs),
                        onRetry = { searchRetry++ },
                        onOpenDir = { target -> revealDirectory(target) },
                        onOpenFile = { match -> preview = FileRef(match.path, basenameOf(match.path)) },
                        onLongClickFile = { match -> actionTarget = FileActionTarget(match.path, basenameOf(match.path)) },
                    )
                } else {
                    FilesTreeBody(
                        dirs = dirs,
                        expanded = expanded,
                        showHidden = showHidden,
                        listState = treeListState,
                        onRetryRoot = { loadDir("", showLoading = true) },
                        onToggleDir = { toggleDir(it) },
                        onRetryDir = { loadDir(it, showLoading = true) },
                        onOpenFile = { rel, name -> preview = FileRef(rel, name) },
                        onLongClickFile = { rel, name -> actionTarget = FileActionTarget(rel, name) },
                    )
                }
            }
        }
        if (settingsOpen) {
            Box(Modifier.fillMaxSize().background(palette.bgBase)) {
                NativeFileSearchSettings(
                    prefs = searchPrefs,
                    onChange = { updatePrefs(it) },
                    onClose = { settingsOpen = false },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        preview?.let { ref ->
            Box(Modifier.fillMaxSize().background(palette.bgBase)) {
                NativeFilePreviewContent(
                    activity = activity,
                    sessionId = sessionId,
                    path = ref.path,
                    rootPath = rootPath,
                    onClose = { preview = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        actionTarget?.let { target ->
            FileActionDialog(
                target = target,
                image = fileExtensionOf(target.name) in IMAGE_EXTENSIONS,
                busy = actionBusy,
                onDismiss = { if (!actionBusy) actionTarget = null },
                onDownload = { startDownload(target) },
                onCopyImage = { startCopyImage(target) },
                onCopyPath = { copyFilePath(target.path); actionTarget = null },
                onShare = { startShare(target) },
            )
        }
    }
}

@Composable
private fun FilesHairline(color: Color) {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(color))
}

/** 顶部 strip：左「文件」tab chip（含关闭），右侧关闭按钮。 */
@Composable
private fun FilesTopStrip(onClose: () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.height(36.dp).clip(RoundedCornerShape(12.dp)).background(p.selector)
                .padding(start = 10.dp, end = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_folder), contentDescription = null, tint = p.warn, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("文件", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_x), contentDescription = "关闭文件", tint = p.textSecondary, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        FilesIconAction(R.drawable.lucide_ic_x, "关闭文件面板", onClose, iconSize = 18.dp)
    }
}

@Composable
private fun FilesIconAction(
    iconRes: Int,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    iconSize: Dp = 18.dp,
) {
    val p = LocalDshPalette.current
    Box(
        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = if (enabled) p.textSecondary else p.textCaption,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 路径头：根路径（树形导航，不再有「返回上级」）+ 隐藏项开关 + 刷新 + 搜索 + 搜索设置。 */
@Composable
private fun FilesPathHeader(
    displayPath: String,
    showHidden: Boolean,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scroll = rememberScrollState()
    LaunchedEffect(displayPath, scroll.maxValue) {
        if (scroll.maxValue > 0) scroll.scrollTo(scroll.maxValue)
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(scroll).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val clean = displayPath.trimEnd('/').ifEmpty { "/" }
            val lastSlash = clean.lastIndexOf('/')
            val prefix = if (lastSlash >= 0 && clean != "/") clean.substring(0, lastSlash + 1) else ""
            val last = if (prefix.isEmpty()) clean else clean.substring(lastSlash + 1)
            if (prefix.isNotEmpty()) {
                Text(prefix, color = p.textSecondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, softWrap = false)
            }
            Text(last, color = p.textPrimary, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
        FilesIconAction(
            if (showHidden) R.drawable.lucide_ic_eye else R.drawable.lucide_ic_eye_off,
            if (showHidden) "隐藏隐藏项" else "显示隐藏项",
            onToggleHidden,
        )
        FilesIconAction(R.drawable.lucide_ic_refresh_cw, "刷新", onRefresh)
        FilesIconAction(R.drawable.lucide_ic_search, "搜索文件", onSearch)
        FilesIconAction(R.drawable.lucide_ic_sliders, "搜索设置", onSettings)
    }
}
/** 搜索头：返回 + 16sp 输入框 + 清空 + 隐藏开关 + 搜索设置。 */
@Composable
private fun FilesSearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit,
    showHidden: Boolean,
    onToggleHidden: () -> Unit,
    onSettings: () -> Unit,
) {
    val p = LocalDshPalette.current
    val focusRequester = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 2.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilesIconAction(R.drawable.lucide_ic_chevron_left, "退出搜索", onBack)
        Row(
            modifier = Modifier.weight(1f).height(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(p.bgBase)
                .border(1.dp, if (focused) p.accent else p.borderL3, RoundedCornerShape(12.dp))
                .padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_search), contentDescription = null, tint = p.textTertiary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = p.textPrimary),
                cursorBrush = SolidColor(p.accent),
                interactionSource = interaction,
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("搜索文件", color = p.textTertiary, fontSize = 16.sp, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClear),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.lucide_ic_x), contentDescription = "清空搜索", tint = p.textTertiary, modifier = Modifier.size(14.dp))
                }
            }
        }
        FilesIconAction(
            if (showHidden) R.drawable.lucide_ic_eye else R.drawable.lucide_ic_eye_off,
            if (showHidden) "隐藏隐藏项" else "显示隐藏项",
            onToggleHidden,
        )
        FilesIconAction(R.drawable.lucide_ic_sliders, "搜索设置", onSettings)
    }
}
@Composable
private fun FilesTreeBody(
    dirs: Map<String, DirState>,
    expanded: Set<String>,
    showHidden: Boolean,
    listState: LazyListState,
    onRetryRoot: () -> Unit,
    onToggleDir: (String) -> Unit,
    onRetryDir: (String) -> Unit,
    onOpenFile: (String, String) -> Unit,
    onLongClickFile: (String, String) -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    when (val root = dirs[""]) {
        null, DirState.Loading -> FilesLoadingState("正在读取…")
        is DirState.Failed -> FilesErrorState(root.message, onRetryRoot)
        is DirState.Loaded -> {
            val items = remember(dirs, expanded, showHidden) { buildFileTreeItems(dirs, expanded, showHidden) }
            if (items.isEmpty()) {
                FilesEmptyState(iconRes = R.drawable.lucide_ic_folder, title = "空目录")
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("native-files-tree"),
                    state = listState,
                    contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                ) {
                    items(items, key = { it.key }) { item ->
                        when (item.kind) {
                            FileTreeItemKind.ENTRY -> {
                                val entry = item.entry ?: return@items
                                FileTreeRow(
                                    entry = entry,
                                    depth = item.depth,
                                    expanded = item.expanded,
                                    onClick = {
                                        when (entry.type) {
                                            "directory" -> onToggleDir(item.relPath)
                                            "file" -> onOpenFile(item.relPath, entry.name)
                                            else -> Toast.makeText(context, "这不是文件或目录，没法打开。", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onLongClick = if (entry.type == "file") {
                                        { onLongClickFile(item.relPath, entry.name) }
                                    } else null,
                                )
                            }
                            FileTreeItemKind.LOADING -> TreeInfoRow(item.depth, item.message, color = p.textTertiary)
                            FileTreeItemKind.ERROR -> TreeInfoRow(
                                item.depth,
                                item.message,
                                color = p.error,
                                actionLabel = "重试",
                                onAction = { onRetryDir(item.relPath) },
                            )
                            FileTreeItemKind.HINT -> TreeInfoRow(item.depth, item.message, color = p.textTertiary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TreeInfoRow(
    depth: Int,
    text: String,
    color: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp)
            .padding(start = 16.dp + (depth * 18).dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f, fill = actionLabel != null),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(actionLabel, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun hiddenEntryCount(entries: List<FileEntry>): Int =
    entries.count { it.name != "." && it.name != ".." && isHiddenFileName(it.name) }

/** 树列表过滤/排序（对齐 Web：目录优先，名称不区分大小写；除非开启显示隐藏项，否则过滤 . 开头）。 */
private fun orderedEntries(entries: List<FileEntry>, showHidden: Boolean): List<FileEntry> =
    entries.filter {
        it.name != "." && it.name != ".." && (showHidden || !isHiddenFileName(it.name))
    }.sortedWith(
        compareBy<FileEntry> { it.type != "directory" }
            .thenBy { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.name },
    )

/** 递归展开当前树：根 + 已展开目录的可见条目，以及加载/错误/隐藏/截断提示行。 */
private fun buildFileTreeItems(
    dirs: Map<String, DirState>,
    expanded: Set<String>,
    showHidden: Boolean,
): List<FileTreeItem> {
    val root = dirs[""] as? DirState.Loaded ?: return emptyList()
    val out = ArrayList<FileTreeItem>()

    fun addHints(parent: String, depth: Int, listing: DirListing) {
        val hiddenCount = hiddenEntryCount(listing.entries)
        if (!showHidden && hiddenCount > 0) {
            out += FileTreeItem(
                key = "hidden:" + parent,
                relPath = parent,
                depth = depth,
                kind = FileTreeItemKind.HINT,
                message = hiddenCount.toString() + " 个隐藏项未显示",
            )
        }
        if (listing.truncated) {
            out += FileTreeItem(
                key = "truncated:" + parent,
                relPath = parent,
                depth = depth,
                kind = FileTreeItemKind.HINT,
                message = "条目太多，只显示了一部分。",
            )
        }
    }

    fun walk(parent: String, depth: Int, listing: DirListing) {
        val visible = orderedEntries(listing.entries, showHidden)
        visible.forEach { entry ->
            val rel = joinRelPath(parent, entry.name)
            if (entry.type == "directory" && expanded.contains(rel)) {
                out += FileTreeItem(
                    key = "entry:" + rel,
                    relPath = rel,
                    depth = depth,
                    kind = FileTreeItemKind.ENTRY,
                    entry = entry,
                    expanded = true,
                )
                when (val child = dirs[rel]) {
                    null, DirState.Loading -> out += FileTreeItem(
                        key = "loading:" + rel,
                        relPath = rel,
                        depth = depth + 1,
                        kind = FileTreeItemKind.LOADING,
                        message = "正在读取…",
                    )
                    is DirState.Failed -> out += FileTreeItem(
                        key = "error:" + rel,
                        relPath = rel,
                        depth = depth + 1,
                        kind = FileTreeItemKind.ERROR,
                        message = child.message,
                        error = true,
                        retry = true,
                    )
                    is DirState.Loaded -> {
                        val childVisible = orderedEntries(child.listing.entries, showHidden)
                        if (childVisible.isEmpty() && child.listing.entries.isNotEmpty()) {
                            addHints(rel, depth + 1, child.listing)
                        } else {
                            walk(rel, depth + 1, child.listing)
                        }
                    }
                }
            } else {
                out += FileTreeItem(
                    key = "entry:" + rel,
                    relPath = rel,
                    depth = depth,
                    kind = FileTreeItemKind.ENTRY,
                    entry = entry,
                    expanded = false,
                )
            }
        }
        addHints(parent, depth, listing)
    }

    walk("", 0, root.listing)
    return out
}

/** 把搜索结果里的目录（绝对或相对根路径）转成树相对路径，供展开祖先目录。 */
private fun searchTargetRelative(target: String, rootPath: String): String {
    val cleanTarget = target.trim().trimEnd('/')
    val cleanRoot = rootPath.trim().trimEnd('/')
    if (cleanRoot.isNotEmpty() && cleanTarget == cleanRoot) return ""
    if (cleanRoot.isNotEmpty() && cleanTarget.startsWith(cleanRoot + "/")) {
        return cleanTarget.removePrefix(cleanRoot + "/")
    }
    return cleanTarget.trimStart('/')
}

@Composable
private fun FilesSearchBody(
    state: SearchState,
    query: String,
    listState: LazyListState,
    emptyHint: String,
    onRetry: () -> Unit,
    onOpenDir: (String) -> Unit,
    onOpenFile: (SearchMatch) -> Unit,
    onLongClickFile: (SearchMatch) -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    when (state) {
        SearchState.Idle -> FilesLoadingState("正在搜索…")
        SearchState.Loading -> FilesLoadingState("正在搜索…")
        is SearchState.Failed -> FilesErrorState(state.message, onRetry)
        is SearchState.Loaded -> {
            val result = state.result
            val terms = remember(query) { searchTerms(query) }
            if (result.matches.isEmpty()) {
                FilesEmptyState(
                    iconRes = R.drawable.lucide_ic_search,
                    title = "没有匹配项",
                    subtitle = emptyHint,
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("${result.matches.size} 个结果", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        if (result.truncated) {
                            Spacer(Modifier.height(2.dp))
                            Text("只显示前 ${result.matches.size} 个结果，请缩小搜索范围。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        if (result.incomplete) {
                            Spacer(Modifier.height(2.dp))
                            Text("文件数超过搜索上限，或部分目录未能读取，因此结果可能不完整。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f).testTag("native-files-search"),
                        state = listState,
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(result.matches, key = { it.type + "|" + it.path }) { match ->
                            SearchResultRow(
                                match = match,
                                terms = terms,
                                onClick = {
                                    when (match.type) {
                                        "directory" -> onOpenDir(match.path)
                                        "file" -> onOpenFile(match)
                                        else -> Toast.makeText(context, "这不是文件或目录，没法打开。", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onLongClick = if (match.type == "file") {
                                    { onLongClickFile(match) }
                                } else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesLoadingState(label: String) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(26.dp), color = p.accent, strokeWidth = 2.5.dp)
            Spacer(Modifier.height(10.dp))
            Text(label, color = p.textTertiary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FilesEmptyState(iconRes: Int, title: String, subtitle: String? = null) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(iconRes), contentDescription = null, tint = p.textCaption, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, color = p.textSecondary, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun FilesErrorState(message: String, onRetry: () -> Unit) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.lucide_ic_triangle_alert), contentDescription = null, tint = p.error, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(10.dp))
            Text(message, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            FilesTextButton("重试", onRetry, color = p.accent)
        }
    }
}

@Composable
private fun FilesTextButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: Color = LocalDshPalette.current.accent,
) {
    Box(
        modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) color else color.copy(alpha = 0.4f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun FileTreeRow(
    entry: FileEntry,
    depth: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val isDir = entry.type == "directory"
    val dimmed = entry.type == "other"
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(clickModifier)
            .padding(start = 6.dp + (depth * 16).dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) {
            if (isDir) {
                Icon(
                    painterResource(R.drawable.lucide_ic_chevron_right),
                    contentDescription = if (expanded) "折叠目录" else "展开目录",
                    tint = p.textCaption,
                    modifier = Modifier.size(14.dp).rotate(if (expanded) 90f else 0f),
                )
            }
        }
        Spacer(Modifier.width(2.dp))
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (isDir) {
                Icon(
                    painterResource(if (expanded) R.drawable.lucide_ic_folder_open else R.drawable.lucide_ic_folder),
                    contentDescription = null,
                    tint = p.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                FileSheetBadge(entry.name, tileSize = 26.dp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = entry.name,
            color = if (dimmed) p.textTertiary else p.textPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = if (isDir) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SearchResultRow(
    match: SearchMatch,
    terms: List<String>,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val isDir = match.type == "directory"
    val name = basenameOf(match.path)
    val parent = match.path.substringBeforeLast('/', "")
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(clickModifier)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (isDir) {
                Icon(painterResource(R.drawable.lucide_ic_folder), contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(20.dp))
            } else {
                FileSheetBadge(name, tileSize = 26.dp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            HighlightedText(
                text = name,
                terms = terms,
                color = if (match.type == "other") p.textTertiary else p.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (parent.isNotEmpty()) {
                Spacer(Modifier.height(1.dp))
                HighlightedText(text = parent, terms = terms, color = p.textTertiary, fontSize = 11.sp)
            }
        }
        if (isDir) {
            Icon(painterResource(R.drawable.lucide_ic_chevron_right), contentDescription = null, tint = p.textCaption, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun HighlightedText(
    text: String,
    terms: List<String>,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val annotated = remember(text, terms, p.accent) { highlightTerms(text, terms, p.accent) }
    Text(
        text = annotated,
        color = color,
        fontSize = fontSize,
        lineHeight = fontSize * 1.45f,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** 彩色文件类型 sheet（替代 web 的 FileTypeIcon；浅/深色下都保持白字对比）。 */
@Composable
internal fun FileSheetBadge(name: String, modifier: Modifier = Modifier, tileSize: Dp = 26.dp) {
    val style = remember(name) { fileBadgeStyle(name) }
    val shape = RoundedCornerShape(tileSize * 0.27f)
    Box(
        modifier = modifier.size(tileSize).clip(shape).background(style.color),
        contentAlignment = Alignment.Center,
    ) {
        when (style.glyph) {
            BadgeGlyph.IMAGE -> Icon(
                painter = painterResource(R.drawable.lucide_ic_image),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(tileSize * 0.58f),
            )
            BadgeGlyph.TEXT -> Icon(
                painter = painterResource(R.drawable.lucide_ic_file_text),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(tileSize * 0.58f),
            )
            BadgeGlyph.LABEL -> Text(
                text = style.label,
                color = Color.White,
                fontSize = when (style.label.length) {
                    1 -> (tileSize.value * 0.42f).sp
                    2 -> (tileSize.value * 0.34f).sp
                    3 -> (tileSize.value * 0.28f).sp
                    else -> (tileSize.value * 0.25f).sp
                },
                lineHeight = (tileSize.value * 0.5f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.1.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// ── 对外入口：交付物卡片区 ──────────────────────────────────────────────

/**
 * 聊天消息里的交付物卡片区（由 root 在解析 `deliverables/presented` 事件后调用）。
 * files: (path, description) 列表；2 列（容器 < 620dp 时单列）；超过 4 个折叠；点击预览/保存/分享。
 */
@Composable
internal fun NativeDeliverablesSection(
    activity: NativeClientActivity,
    sessionId: String,
    files: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    if (files.isEmpty()) return
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<ActionFeedback?>(null) }
    val collapsible = files.size > 4
    val shown = if (collapsible && !expanded) files.take(4) else files

    fun saveFile(path: String) {
        if (busy != null) return
        val name = basenameOf(path)
        busy = "save:$path"
        feedback = ActionFeedback("正在保存 $name…")
        scope.launch {
            try {
                val dest = withContext(Dispatchers.IO) {
                    val file = downloadToCache(activity, sessionId, path, context)
                    NativeFileStore.saveToDownloads(context, file, name)
                }
                feedback = ActionFeedback("已保存到 $dest")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                feedback = ActionFeedback("保存失败：" + friendlyFileError(t.message, "保存失败"), error = true)
            } finally {
                busy = null
            }
        }
    }

    fun shareFile(path: String) {
        if (busy != null) return
        val name = basenameOf(path)
        busy = "share:$path"
        feedback = ActionFeedback("正在准备分享 $name…")
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val ok = NativeFileStore.share(context, file, name)
                feedback = if (ok) null else ActionFeedback("没有可用于分享的应用", error = true)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                feedback = ActionFeedback("分享失败：" + friendlyFileError(t.message, "分享失败"), error = true)
            } finally {
                busy = null
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth().testTag("native-deliverables")) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val twoColumns = maxWidth >= TWO_COLUMN_BREAKPOINT.dp
            if (twoColumns) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    shown.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { (path, description) ->
                                DeliverableCard(
                                    path = path,
                                    description = description,
                                    enabled = busy == null,
                                    busy = busy == "save:$path" || busy == "share:$path",
                                    onClick = { previewPath = path },
                                    onSave = { saveFile(path) },
                                    onShare = { shareFile(path) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    shown.forEach { (path, description) ->
                        DeliverableCard(
                            path = path,
                            description = description,
                            enabled = busy == null,
                            busy = busy == "save:$path" || busy == "share:$path",
                            onClick = { previewPath = path },
                            onSave = { saveFile(path) },
                            onShare = { shareFile(path) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        if (collapsible) {
            Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                        .clickable { expanded = !expanded }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (expanded) "收起" else "全部 ${files.size} 个文件",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        painter = painterResource(if (expanded) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down),
                        contentDescription = if (expanded) "收起交付文件列表" else "展开全部 ${files.size} 个交付文件",
                        tint = p.textTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        feedback?.let { StatusLine(it, Modifier.fillMaxWidth()) }
        previewPath?.let { path ->
            NativeFilePreviewDialog(
                activity = activity,
                sessionId = sessionId,
                path = path,
                onClose = { previewPath = null },
            )
        }
    }
}

@Composable
private fun DeliverableCard(
    path: String,
    description: String,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val name = remember(path) { basenameOf(path) }
    val ext = remember(name) { fileExtensionOf(name) }
    val subtitle = remember(description, ext) {
        val d = description.trim()
        when {
            d.isNotEmpty() -> d
            ext.isNotEmpty() -> ext.uppercase(Locale.ROOT)
            else -> "文件"
        }
    }
    val shape = RoundedCornerShape(16.dp)
    val tileFill = p.bgBase.copy(alpha = if (p.dark) 0.06f else 0.6f)
    Row(
        modifier = modifier.fillMaxWidth().height(64.dp).clip(shape)
            .background(p.bgSidebar)
            .border(0.5.dp, p.borderL1, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                .background(tileFill)
                .border(0.5.dp, p.borderL1, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            FileSheetBadge(name, tileSize = 26.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = name,
                color = p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(2.dp))
        Box(
            modifier = Modifier.width(44.dp).height(48.dp).clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled && !busy, onClick = onSave),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
            } else {
                Icon(FileActionIcons.download, contentDescription = "保存 $name", tint = p.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        Box(
            modifier = Modifier.width(44.dp).height(48.dp).clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled && !busy, onClick = onShare),
            contentAlignment = Alignment.Center,
        ) {
            Icon(FileActionIcons.share, contentDescription = "分享 $name", tint = p.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun StatusLine(feedback: ActionFeedback, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    Text(
        text = feedback.text,
        color = if (feedback.error) p.error else p.textSecondary,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** 文件行/搜索行长按动作菜单（移动端替代 Web 右键菜单）：下载原始字节；图片额外可复制图片。 */
@Composable
private fun FileActionDialog(
    target: FileActionTarget,
    image: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCopyImage: () -> Unit,
    onCopyPath: () -> Unit,
    onShare: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text(
                text = target.name,
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text("工作区文件", color = p.textTertiary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            FileActionItem(
                label = "下载到本机",
                iconRes = R.drawable.lucide_ic_download,
                enabled = !busy,
                onClick = onDownload,
            )
            FileActionItem(
                label = "复制路径",
                iconRes = R.drawable.lucide_ic_link,
                enabled = !busy,
                onClick = onCopyPath,
            )
            FileActionItem(
                label = "分享",
                iconRes = R.drawable.lucide_ic_share,
                enabled = !busy,
                onClick = onShare,
            )
            if (image) {
                FileActionItem(
                    label = "复制图片",
                    iconRes = R.drawable.lucide_ic_copy,
                    enabled = !busy,
                    onClick = onCopyImage,
                )
            }
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = p.accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在处理…", color = p.textTertiary, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            MobButton(
                text = "取消",
                onClick = onDismiss,
                primary = false,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun FileActionItem(
    label: String,
    iconRes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = if (enabled) p.textSecondary else p.textTertiary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = if (enabled) p.textPrimary else p.textTertiary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ── 全屏文件预览 ────────────────────────────────────────────────────────

/** 交付物卡片点开的全屏预览（真实 Dialog 窗口，覆盖整屏并自带 safeDrawing inset）。 */
@Composable
internal fun NativeFilePreviewDialog(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    onClose: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val dialogAlpha = rememberDialogEntranceAlpha()
        Box(
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = dialogAlpha() }.background(p.bgBase)
                .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
        ) {
            NativeFilePreviewContent(
                activity = activity,
                sessionId = sessionId,
                path = path,
                onClose = onClose,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 预览主体：仅顶部返回/重载图标 + 按类型渲染内容（文本/代码/Markdown 纯文本、图片 Bitmap、二进制提示）；不显示标题文字与底部保存/分享/打开方式按钮。 */
@Composable
private fun NativeFilePreviewContent(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    rootPath: String = "",
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayName = remember(path) { basenameOf(path) }
    val renderers = remember(displayName) { fileRenderersFor(displayName) }
    var renderer by remember(path) { mutableStateOf(defaultFileRenderer(displayName)) }
    var loadedRenderer by remember(path) { mutableStateOf<FileRenderer?>(null) }
    var state by remember(path) { mutableStateOf<PreviewState>(PreviewState.Loading) }
    var reloadTick by remember(path) { mutableIntStateOf(0) }
    var rendererMenuOpen by remember(path) { mutableStateOf(false) }
    var moreOpen by remember(path) { mutableStateOf(false) }
    var wrap by remember(path) { mutableStateOf(true) }
    var autoRefresh by remember(path) { mutableStateOf(true) }
    var findOpen by remember(path) { mutableStateOf(false) }
    var findQuery by remember(path) { mutableStateOf("") }
    var findTarget by remember(path) { mutableIntStateOf(-1) }
    var findReturnRenderer by remember(path) { mutableStateOf<FileRenderer?>(null) }
    var markdownLightbox by remember(path) { mutableStateOf<MarkdownLightboxImage?>(null) }
    var officeFontNotice by remember(path) { mutableStateOf<List<String>?>(null) }
    val imageContext = remember(activity, sessionId, path) {
        MarkdownImageContext(
            activity = activity,
            sessionId = sessionId,
            cwd = parentDirPath(path),
            home = "",
            onOpenImage = { bitmap, alt -> markdownLightbox = MarkdownLightboxImage(bitmap, alt) },
        )
    }

    fun copyText(text: String) {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            manager?.setPrimaryClip(ClipData.newPlainText(displayName, text))
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show() }
    }

    fun downloadPreview() {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val saved = withContext(Dispatchers.IO) { NativeFileStore.saveToDownloads(context, file, displayName) }
                Toast.makeText(context, "已保存到 " + saved, Toast.LENGTH_SHORT).show()
                moreOpen = false
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "保存失败"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun sharePreviewFile() {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val ok = withContext(Dispatchers.IO) { NativeFileStore.share(context, file, displayName) }
                if (ok) {
                    moreOpen = false
                } else {
                    Toast.makeText(context, "没有可用的分享目标", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "分享失败"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun copyPreviewPath() {
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            manager?.setPrimaryClip(ClipData.newPlainText("路径", fileAbsoluteCopyPath(rootPath, path)))
            Toast.makeText(context, "已复制路径", Toast.LENGTH_SHORT).show()
            moreOpen = false
        }.onFailure { Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show() }
    }

    fun openPreviewWith() {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val ok = NativeFileStore.openWith(context, file, displayName)
                if (ok) {
                    moreOpen = false
                } else {
                    Toast.makeText(context, "没有可用于打开的应用", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "打开失败"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun copyPreviewImage() {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val ok = withContext(Dispatchers.IO) { NativeFileStore.copyImageToClipboard(context, file, displayName) }
                Toast.makeText(context, if (ok) "已复制图片" else "复制图片失败", Toast.LENGTH_SHORT).show()
                if (ok) moreOpen = false
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Toast.makeText(context, friendlyFileError(t.message, "复制图片失败"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 同一 renderer 的自动/手动刷新保留旧内容直到新结果回来，正文滚动位置因此不丢；
    // 切换 renderer 才回到 Loading（数据形态可能不同：文本页/位图/PDF 文件）。
    LaunchedEffect(sessionId, path, reloadTick, renderer) {
        if (loadedRenderer != renderer) {
            loadedRenderer = renderer
            state = if (renderer == FileRenderer.OFFICE) PreviewState.OfficeLoading else PreviewState.Loading
        }
        try {
            state = withContext(Dispatchers.IO) { loadPreview(activity, sessionId, path, displayName, renderer, context) }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            state = PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }

    // 预览页自动刷新（workspaceFiles/changes）：文件变更 150ms 防抖后重新读取；失败静默退避。
    // 阻塞式 open/stream.next 必须放在 IO 线程，避免主线程被长轮询/网络等待阻塞导致输入分发 ANR。
    LaunchedEffect(sessionId, path, autoRefresh, activity.clientGeneration) {
        if (!autoRefresh) return@LaunchedEffect
        launch(Dispatchers.IO) {
            var backoff = 1_000L
            while (isActive) {
                var stream: DshStream? = null
                try {
                    stream = activity.openWorkspaceFilesChanges(sessionId, path)
                    while (isActive) {
                        val event = stream.next(500)
                        when (event) {
                            is DshStreamEvent.Timeout -> Unit
                            is DshStreamEvent.Item -> {
                                if (parseWorkspaceFileWatchFrame(event.valueJson) is WorkspaceFileWatchFrame.Changed) {
                                    delay(150)
                                    withContext(Dispatchers.Main) { reloadTick++ }
                                }
                            }
                            is DshStreamEvent.Error -> throw IllegalStateException(event.code + ": " + event.message)
                            DshStreamEvent.End, DshStreamEvent.Closed -> break
                        }
                    }
                    backoff = 1_000L
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // 自动刷新失败不影响预览；下次手动重试或稍后自动重连。
                } finally {
                    runCatching { stream?.shutdown() }
                }
                if (!isActive) break
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(10_000L)
            }
        }
    }

    val onReload: () -> Unit = { reloadTick++ }
    val onLoadMore: () -> Unit = {
        val current = state
        if (current is PreviewState.Text && !current.loadingMore && !current.eof) {
            state = current.copy(loadingMore = true, moreError = null)
            scope.launch {
                try {
                    val page = withContext(Dispatchers.IO) {
                        parseTextPage(activity.readWorkspaceText(sessionId, path, current.nextOffset, TEXT_PAGE_LINES))
                    }
                    val latest = state
                    if (latest is PreviewState.Text) {
                        val merged = when {
                            page.lines == 0 -> latest.text
                            latest.lineCount == 0 -> page.text
                            else -> latest.text + "\n" + page.text
                        }
                        state = latest.copy(
                            text = merged,
                            nextOffset = page.offset + page.lines,
                            lineCount = latest.lineCount + page.lines,
                            eof = page.eof || page.lines == 0,
                            loadingMore = false,
                            moreError = null,
                        )
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    val latest = state
                    if (latest is PreviewState.Text) {
                        state = latest.copy(loadingMore = false, moreError = friendlyFileError(t.message, "读取失败"))
                    }
                }
            }
        }
    }

    val findSupported = (renderer == FileRenderer.CODE || renderer == FileRenderer.TEXT) && state is PreviewState.Text
    val findEntryAvailable = previewFindAvailable(renderer, state is PreviewState.Text, renderers)
    val findText = (state as? PreviewState.Text)?.text.orEmpty()
    val findMatches = remember(findText, findQuery) { previewFindLineIndices(findText, findQuery) }
    val findEffectiveTarget = if (findMatches.isEmpty()) -1 else findTarget.coerceIn(0, findMatches.lastIndex)
    val findScrollLine = if (findEffectiveTarget >= 0) findMatches[findEffectiveTarget] else -1
    LaunchedEffect(renderer, path) {
        if (renderer != FileRenderer.CODE && renderer != FileRenderer.TEXT) {
            findOpen = false
            findQuery = ""
            findTarget = -1
            findReturnRenderer = null
        }
    }
    fun closeFind() {
        findOpen = false
        findQuery = ""
        findTarget = -1
        val previous = findReturnRenderer
        findReturnRenderer = null
        if (previous != null && previous != renderer) renderer = previous
    }
    Box(modifier.fillMaxSize().background(p.bgBase).testTag("native-file-preview")) {
        Column(Modifier.fillMaxSize()) {
            PreviewHeader(
                onBack = onClose,
                onReload = onReload,
                reloadEnabled = state != PreviewState.Loading && state != PreviewState.OfficeLoading,
                showRendererMenu = renderers.size > 1,
                onRendererMenu = { rendererMenuOpen = true },
                onMore = { moreOpen = true },
                findEnabled = findEntryAvailable,
                onFind = {
                    if (findOpen) {
                        closeFind()
                    } else {
                        val targetRenderer = previewFindRenderer(renderer)
                        if (targetRenderer != renderer) {
                            findReturnRenderer = renderer
                            renderer = targetRenderer
                        }
                        findOpen = true
                        findTarget = -1
                    }
                },
            )
            FilesHairline(p.borderL2)
            if (findOpen && findSupported) {
                PreviewFindBar(
                    query = findQuery,
                    position = findEffectiveTarget,
                    total = findMatches.size,
                    onQueryChange = {
                        findQuery = it.take(200)
                        findTarget = 0
                    },
                    onPrev = {
                        if (findMatches.isNotEmpty()) {
                            findTarget = (findEffectiveTarget - 1 + findMatches.size) % findMatches.size
                        }
                    },
                    onNext = {
                        if (findMatches.isNotEmpty()) {
                            findTarget = (findEffectiveTarget + 1) % findMatches.size
                        }
                    },
                    onClose = { closeFind() },
                )
                FilesHairline(p.borderL2)
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (val s = state) {
                    PreviewState.Loading -> FilesLoadingState("正在读取…")
                    PreviewState.OfficeLoading -> FilesLoadingState("正在转换 Office…")
                    is PreviewState.Failed -> FilesErrorState(s.message) { reloadTick++ }
                    is PreviewState.Image -> ImagePreviewBody(s.bitmap, displayName)
                    is PreviewState.Pdf -> Column(Modifier.fillMaxSize()) {
                        if (s.missingFonts.isNotEmpty()) {
                            OfficeMissingFontsBanner(
                                fonts = s.missingFonts,
                                onClick = { officeFontNotice = s.missingFonts },
                            )
                        }
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            PdfPreviewBody(s.file, reloadTick)
                        }
                    }
                    is PreviewState.Spreadsheet -> SpreadsheetPreviewBody(s.workbook)
                    is PreviewState.Binary -> BinaryPreviewBody(displayName = displayName, message = s.message)
                    is PreviewState.Text -> when (renderer) {
                        FileRenderer.CODE -> CodePreviewBody(
                            text = s.text,
                            languageName = previewLanguageLabel(displayName),
                            syntax = previewSyntaxLanguage(displayName),
                            eof = s.eof,
                            loadingMore = s.loadingMore,
                            moreError = s.moreError,
                            onLoadMore = onLoadMore,
                            wrap = wrap,
                            findQuery = if (findOpen && findSupported) findQuery else "",
                            findScrollLine = if (findOpen && findSupported) findScrollLine else -1,
                        )
                        FileRenderer.MARKDOWN -> MarkdownPreviewBody(
                            text = s.text,
                            imageContext = imageContext,
                            eof = s.eof,
                            loadingMore = s.loadingMore,
                            moreError = s.moreError,
                            onLoadMore = onLoadMore,
                        )
                        FileRenderer.CSV -> CsvPreviewBody(
                            text = s.text,
                            delimiter = csvDelimiterFor(displayName),
                            eof = s.eof,
                            loadingMore = s.loadingMore,
                            moreError = s.moreError,
                            onLoadMore = onLoadMore,
                        )
                        FileRenderer.HTML -> HtmlPreviewBody(
                            html = s.text,
                            eof = s.eof,
                            loadingMore = s.loadingMore,
                            moreError = s.moreError,
                            onLoadMore = onLoadMore,
                            imageContext = imageContext,
                        )
                        FileRenderer.SVG -> SvgPreviewBody(text = s.text, displayName = displayName)
                        else -> TextPreviewBody(
                            state = s,
                            code = false,
                            onLoadMore = onLoadMore,
                            findQuery = if (findOpen && findSupported) findQuery else "",
                            findScrollLine = if (findOpen && findSupported) findScrollLine else -1,
                        )
                    }
                }
            }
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
    officeFontNotice?.let { fonts ->
        OfficeMissingFontsDialog(fonts = fonts, onDismiss = { officeFontNotice = null })
    }
    if (rendererMenuOpen) {
        PreviewRendererDialog(
            renderers = renderers,
            selected = renderer,
            onSelect = {
                renderer = it
                findReturnRenderer = null
            },
            onDismiss = { rendererMenuOpen = false },
        )
    }
    if (moreOpen) {
        PreviewMoreDialog(
            state = state,
            renderer = renderer,
            wrap = wrap,
            autoRefresh = autoRefresh,
            onWrapChange = { wrap = it },
            onAutoRefreshChange = { autoRefresh = it },
            onCopyText = { (state as? PreviewState.Text)?.text?.let { copyText(it) } },
            onCopyPath = { copyPreviewPath() },
            onCopyImage = { copyPreviewImage() },
            onShare = { sharePreviewFile() },
            onOpenWith = { openPreviewWith() },
            onDownload = { downloadPreview() },
            onDismiss = { moreOpen = false },
        )
    }
}

@Composable
private fun PreviewHeader(
    onBack: () -> Unit,
    onReload: () -> Unit,
    reloadEnabled: Boolean,
    showRendererMenu: Boolean,
    onRendererMenu: () -> Unit,
    onMore: () -> Unit,
    findEnabled: Boolean = false,
    onFind: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 2.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilesIconAction(R.drawable.lucide_ic_chevron_left, "返回", onBack)
        Spacer(Modifier.weight(1f))
        if (findEnabled) {
            FilesIconAction(R.drawable.lucide_ic_search, "查找内容", onFind)
        }
        if (showRendererMenu) {
            FilesIconAction(R.drawable.lucide_ic_file_text, "切换预览方式", onRendererMenu)
        }
        FilesIconAction(R.drawable.lucide_ic_refresh_cw, "重新读取", onReload, enabled = reloadEnabled)
        FilesIconAction(R.drawable.lucide_ic_ellipsis, "更多", onMore)
    }
}

@Composable
private fun PreviewFindBar(
    query: String,
    position: Int,
    total: Int,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            modifier = Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
                .background(p.inputMajor).border(1.dp, p.borderL3, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp),
            textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = p.textPrimary),
            cursorBrush = SolidColor(p.accent),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("查找内容", color = p.textTertiary, fontSize = 14.sp, maxLines = 1)
                    }
                    inner()
                }
            },
        )
        if (query.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    total == 0 -> "无匹配"
                    position >= 0 -> (position + 1).toString() + "/" + total + " 行"
                    else -> total.toString() + " 行"
                },
                color = if (total == 0) p.error else p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 1,
            )
            if (total > 0) {
                FilesIconAction(R.drawable.lucide_ic_chevron_up, "上一处", onPrev, iconSize = 18.dp)
                FilesIconAction(R.drawable.lucide_ic_chevron_down, "下一处", onNext, iconSize = 18.dp)
            }
        }
        FilesIconAction(R.drawable.lucide_ic_x, "关闭查找", onClose, iconSize = 18.dp)
    }
}

@Composable
private fun PreviewRendererDialog(
    renderers: List<FileRenderer>,
    selected: FileRenderer,
    onSelect: (FileRenderer) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("预览方式", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            renderers.forEach { option ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(option); onDismiss() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (option == selected) {
                        Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = "已选", tint = p.accent, modifier = Modifier.size(18.dp))
                    } else {
                        Spacer(Modifier.width(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(option.label, color = if (option == selected) p.textPrimary else p.textSecondary, fontSize = 14.sp, fontWeight = if (option == selected) FontWeight.Medium else FontWeight.Normal)
                }
            }
            Spacer(Modifier.height(6.dp))
            MobButton("取消", onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PreviewMoreDialog(
    state: PreviewState,
    renderer: FileRenderer,
    wrap: Boolean,
    autoRefresh: Boolean,
    onWrapChange: (Boolean) -> Unit,
    onAutoRefreshChange: (Boolean) -> Unit,
    onCopyText: () -> Unit,
    onCopyPath: () -> Unit,
    onCopyImage: () -> Unit,
    onShare: () -> Unit,
    onOpenWith: () -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            val caps = previewMenuCapabilities(renderer, state is PreviewState.Text)
            Text("更多", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            if (caps.copyContent) {
                PreviewOptionRow("复制内容", R.drawable.lucide_ic_copy, onClick = { onCopyText(); onDismiss() })
            }
            if (caps.copyPath) {
                PreviewOptionRow("复制路径", R.drawable.lucide_ic_link, onClick = onCopyPath)
            }
            if (caps.wrap) {
                PreviewSwitchRow("自动换行", "代码超出宽度时自动换行", wrap, onWrapChange)
            }
            if (caps.autoRefresh) {
                PreviewSwitchRow("自动刷新", "文件变化时重新读取预览", autoRefresh, onAutoRefreshChange)
            }
            if (caps.copyImage) {
                PreviewOptionRow("复制图片", R.drawable.lucide_ic_copy, onClick = onCopyImage)
            }
            if (caps.share) {
                PreviewOptionRow("分享", R.drawable.lucide_ic_share, onClick = onShare)
            }
            if (caps.openWith) {
                PreviewOptionRow("用其他应用打开", R.drawable.lucide_ic_external_link, onClick = onOpenWith)
            }
            if (caps.download) {
                PreviewOptionRow("下载到本机", R.drawable.lucide_ic_download, onClick = onDownload)
            }
            Spacer(Modifier.height(8.dp))
            MobButton("关闭", onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PreviewOptionRow(label: String, iconRes: Int, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PreviewSwitchRow(label: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(10.dp))
        MobileSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TextPreviewBody(
    state: PreviewState.Text,
    code: Boolean,
    onLoadMore: () -> Unit,
    findQuery: String = "",
    findScrollLine: Int = -1,
) {
    val p = LocalDshPalette.current
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val density = LocalDensity.current
    val lineHeightPx = with(density) { (if (code) 20.sp else 23.sp).toPx() }
    LaunchedEffect(findQuery, findScrollLine, state.text) {
        if (findQuery.isNotBlank() && findScrollLine >= 0) {
            vertical.animateScrollTo((findScrollLine * lineHeightPx).toInt().coerceIn(0, vertical.maxValue))
        }
    }
    val findHighlight = p.accent.copy(alpha = 0.28f)
    val shownText = remember(state.text, findQuery, findHighlight) {
        if (findQuery.isBlank()) {
            AnnotatedString(state.text)
        } else {
            buildAnnotatedString {
                append(state.text)
                previewFindRanges(state.text, findQuery).forEach { range ->
                    val start = range.first.coerceIn(0, state.text.length)
                    val end = (range.last + 1).coerceIn(start, state.text.length)
                    if (end > start) addStyle(SpanStyle(background = findHighlight), start, end)
                }
            }
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        when {
            state.lineCount == 0 -> Text("空文件", color = p.textTertiary, fontSize = 13.sp)
            state.text.isEmpty() -> Text("（空行）", color = p.textTertiary, fontSize = 13.sp)
            code -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                val lineNumbers = remember(state.text) { previewCodeLineNumbers(state.text) }
                if (lineNumbers.isNotBlank()) {
                    Text(
                        text = lineNumbers,
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        lineHeight = 20.sp,
                        fontFamily = FilesMonoFont,
                        textAlign = TextAlign.End,
                        softWrap = false,
                        modifier = Modifier.width((previewCodeLineDigits(state.text) * 7 + 14).dp).padding(end = 8.dp),
                    )
                }
                Box(Modifier.weight(1f).horizontalScroll(horizontal)) {
                    SelectionContainer {
                        Text(
                            text = shownText,
                            color = p.textPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 20.sp,
                            fontFamily = FilesMonoFont,
                            softWrap = false,
                        )
                    }
                }
            }
            else -> SelectionContainer {
                Text(
                    text = shownText,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 23.sp,
                    softWrap = true,
                )
            }
        }
        if (!state.eof) {
            Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                when {
                    state.loadingMore -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在读取…", color = p.textTertiary, fontSize = 12.sp)
                    }
                    state.moreError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.moreError,
                            color = p.error,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        FilesTextButton("重试", onLoadMore, color = p.accent)
                    }
                    else -> FilesTextButton("加载更多", onLoadMore, color = p.accent)
                }
            }
        }
    }
}

@Composable
private fun BinaryPreviewBody(displayName: String, message: String) {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))
                    .background(p.bgSidebar)
                    .border(0.5.dp, p.borderL2, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                FileSheetBadge(displayName, tileSize = 40.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = message,
                color = p.textSecondary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ── 纯函数：路径 / 排序 / 分类 / 高亮 / 错误映射 / API 解析 ──────────────

internal fun basenameOf(path: String): String = path.substringAfterLast('/').ifBlank { path }

private fun joinRootPath(root: String, rel: String): String {
    val trimmedRoot = root.trim()
    val cleanRoot = trimmedRoot.trimEnd('/')
    val cleanRel = rel.trim('/')
    return when {
        cleanRoot.isEmpty() && cleanRel.isEmpty() -> "/"
        cleanRoot.isEmpty() -> if (trimmedRoot == "/") "/$cleanRel" else cleanRel
        cleanRel.isEmpty() -> cleanRoot.ifEmpty { "/" }
        else -> "$cleanRoot/$cleanRel"
    }
}

private fun joinRelPath(parent: String, name: String): String {
    val p = parent.trim('/')
    val n = name.trim('/')
    return when {
        p.isEmpty() -> n
        n.isEmpty() -> p
        else -> "$p/$n"
    }
}

private fun parentDirPath(rel: String): String {
    val clean = rel.trim('/')
    val idx = clean.lastIndexOf('/')
    return if (idx <= 0) "" else clean.substring(0, idx)
}

/** 隐藏项（. 开头）不显示；目录优先，其次按名称不区分大小写排序（对齐 web 文件树）。 */
private fun fileExtensionOf(name: String): String {
    val base = basenameOf(name)
    val dot = base.lastIndexOf('.')
    return if (dot <= 0 || dot == base.length - 1) "" else base.substring(dot + 1).lowercase(Locale.ROOT)
}

private fun searchTerms(query: String): List<String> =
    query.trim().lowercase(Locale.ROOT).split('/').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

private fun highlightTerms(text: String, terms: List<String>, accent: Color): AnnotatedString {
    if (terms.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase(Locale.ROOT)
    return buildAnnotatedString {
        append(text)
        for (term in terms) {
            var from = 0
            while (from < lower.length) {
                val idx = lower.indexOf(term, from)
                if (idx < 0) break
                addStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold), idx, idx + term.length)
                from = idx + term.length
            }
        }
    }
}

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "avif", "heic", "heif", "tif", "tiff")

private val MARKDOWN_EXTENSIONS = setOf("md", "mdx", "markdown")

private val CODE_EXTENSIONS = setOf(
    "py", "js", "mjs", "cjs", "jsx", "ts", "tsx", "java", "kt", "kts", "c", "h", "cc", "cpp", "cxx", "hpp", "hh",
    "cs", "go", "rs", "rb", "php", "swift", "m", "mm", "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd",
    "html", "htm", "css", "scss", "sass", "less", "vue", "svelte", "astro", "json", "jsonc", "yaml", "yml",
    "toml", "xml", "svg", "sql", "graphql", "gql", "proto", "ini", "cfg", "conf", "properties", "gradle",
    "lua", "r", "dart", "scala", "clj", "ex", "exs", "erl", "hs", "ml", "fs", "vb", "asm", "s", "tex",
    "diff", "patch", "dockerfile", "makefile", "cmake", "gitignore", "editorconfig",
)

private val TEXT_EXTENSIONS = setOf("txt", "text", "log", "csv", "tsv", "rst", "org", "env", "license")

private val BINARY_EXTENSIONS = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "xlsm", "ppt", "pptx", "key", "odt", "ods", "odp", "rtf", "pages", "numbers",
    "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "jar", "war", "apk", "aab", "dex", "class", "so", "dylib",
    "dll", "exe", "bin", "o", "a", "dat", "db", "sqlite", "sqlite3", "mp3", "wav", "flac", "ogg", "m4a", "aac", "wma",
    "mp4", "mov", "m4v", "webm", "mkv", "avi", "wmv", "mpg", "mpeg", "woff", "woff2", "ttf", "otf", "eot",
    "psd", "ai", "sketch", "fig", "blend", "iso", "dmg",
)

/** 选择预览方式：图片解码 / Markdown 纯文本 / 代码等宽 / 文本 / 已知二进制直接提示；未知扩展名先按文本试读。 */
private fun previewKindFor(name: String): PreviewKind {
    val ext = fileExtensionOf(name)
    return when {
        ext in IMAGE_EXTENSIONS -> PreviewKind.IMAGE
        ext in MARKDOWN_EXTENSIONS -> PreviewKind.MARKDOWN
        ext in CODE_EXTENSIONS -> PreviewKind.CODE
        ext in BINARY_EXTENSIONS -> PreviewKind.BINARY
        ext in TEXT_EXTENSIONS -> PreviewKind.TEXT
        else -> PreviewKind.TEXT
    }
}

private fun binaryHint(displayName: String, rawError: String?): String {
    val ext = fileExtensionOf(displayName)
    return when {
        rawError?.contains("workspace-file/too-large") == true -> "文件过大，暂不支持应用内预览。"
        ext == "pdf" -> "PDF 暂不支持应用内预览。"
        ext in BINARY_EXTENSIONS -> "此文件暂不支持应用内预览。"
        else -> "此文件不是文本文件，暂不支持应用内预览。"
    }
}

/** 把 Host/Rust 抛出的错误（`workspace-file/not-found: ...`、`RPC HTTP 401` 等）映射为手机 web 风格的中文提示。 */
private fun friendlyFileError(raw: String?, fallback: String = "读取失败"): String {
    val text = raw.orEmpty().trim()
    if (text.isEmpty()) return fallback
    return when {
        text.contains("workspace-file/not-found") || text.contains("HTTP 404") || text.contains("文件不存在或不可访问") ->
            "这个文件或目录不在了。可能已被移动或删除。"
        text.contains("workspace-file/outside-workspace") -> "这个路径在工作区之外，无法读取。"
        text.contains("workspace-file/not-directory") -> "这不是一个目录。"
        text.contains("workspace-file/not-regular-file") -> "这不是普通文件，无法读取。"
        text.contains("workspace-file/not-text") -> "这不是文本文件，无法预览。"
        text.contains("workspace-file/too-large") || text.contains("HTTP 413") || text.contains("文件过大") ->
            "文件过大，暂不支持读取或下载。"
        text.contains("workspace-file/search-failed") -> "搜索失败，请稍后重试。"
        text.contains("workspace-file/unknown-workspace") -> "找不到这个会话的工作区目录。"
        text.contains("workspace-file/unsupported-address") -> "不支持的文件路径。"
        text.contains("gateway/bad-request") || text.contains("HTTP 400") -> "请求无效，请重试。"
        text.contains("HTTP 401") || text.contains("HTTP 403") || text.contains("unauthorized", ignoreCase = true) ||
            text.contains("session cookie") -> "连接已失效，请返回并重试。"
        text.contains("HTTP 5") -> "服务暂时不可用，请稍后重试。"
        text.contains("RPC transport failed") || text.contains("file download failed") || text.contains("transport") ->
            "网络连接失败，请检查连接后重试。"
        text.contains("连接已断开") || text.contains("访问令牌") -> text.substringBefore("\n").take(120)
        else -> "$fallback：" + text.lineSequence().firstOrNull().orEmpty().take(120)
    }
}

// ── API 调用与解析（均在 IO 线程调用）────────────────────────────────────

private fun loadDirectory(activity: NativeClientActivity, sessionId: String, relPath: String): DirListing {
    // workspaceFiles/list 的 path 不能为空：根目录必须传会话工作区绝对路径，子目录可传相对路径。
    val rootPath = if (relPath.isEmpty()) {
        runCatching {
            activity.loadSessions()
                .firstOrNull { it.sessionId == sessionId }
                ?.let { it.workingDirectory.ifBlank { it.cwd } }
                .orEmpty()
                .trim()
        }.getOrDefault("")
    } else {
        ""
    }
    val path = if (relPath.isEmpty()) rootPath else relPath
    if (path.isEmpty()) throw IllegalStateException("无法确定会话工作区根路径")
    return parseDirectoryListing(activity.listWorkspaceFiles(sessionId, path))
}

private fun parseDirectoryListing(raw: String): DirListing {
    val root = JSONObject(raw)
    val array = root.optJSONArray("entries") ?: JSONArray()
    val entries = ArrayList<FileEntry>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val name = item.optString("name")
        if (name.isEmpty()) continue
        entries += FileEntry(
            name = name,
            type = item.optString("type", "other"),
            size = if (item.has("size")) item.optLong("size", -1L) else -1L,
        )
    }
    return DirListing(entries = entries, truncated = root.optBoolean("truncated", false))
}

private fun searchWorkspace(
    activity: NativeClientActivity,
    sessionId: String,
    query: String,
    prefs: FileSearchPrefs,
): SearchResult {
    val excluded = JSONArray()
    enabledExclusionPaths(prefs.rules).forEach { excluded.put(it) }
    val root = JSONObject(
        activity.searchWorkspaceFiles(
            sessionId,
            query,
            excluded.toString(),
            prefs.showHidden,
            prefs.respectGitignore,
        ),
    )
    val array = root.optJSONArray("matches") ?: JSONArray()
    val matches = ArrayList<SearchMatch>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val path = item.optString("path")
        if (path.isEmpty()) continue
        matches += SearchMatch(path = path, type = item.optString("type", "file"))
    }
    return SearchResult(
        matches = matches,
        truncated = root.optBoolean("truncated", false),
        incomplete = root.optBoolean("incomplete", false),
    )
}

private fun parseTextPage(raw: String): TextPage {
    val root = JSONObject(raw)
    return TextPage(
        text = root.optString("text", ""),
        offset = root.optInt("offset", 1),
        lines = root.optInt("lines", 0),
        eof = root.optBoolean("eof", false),
    )
}

/** 下载工作区/交付文件到 cache/shared（Rust `/api/file`，50MiB 上限；401/403 自动换票由 activity 处理）。 */
private fun downloadToCache(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    context: Context,
): File {
    val displayName = basenameOf(path)
    val dest = NativeFileStore.cacheFile(context, displayName)
    val raw = activity.downloadWorkspaceFile(sessionId, path, dest.absolutePath)
    val result = runCatching { JSONObject(raw) }.getOrNull()
    val destPath = result?.optString("dest", dest.absolutePath).orEmpty()
    val file = if (destPath.isNotBlank()) File(destPath) else dest
    if (!file.exists() || !file.isFile) throw IllegalStateException("下载后文件不存在")
    return file
}

private fun decodeImageFile(file: File, maxDimension: Int = MAX_IMAGE_DIMENSION): Bitmap? {
    if (!file.exists() || file.length() == 0L) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, options)
    } catch (t: Throwable) {
        null
    }
}

/** Office 预览缓存的 PDF 路径：按 sessionId+path 哈希保存，重载复用同一路径并原子替换。 */
private fun officePreviewCacheFile(context: Context, sessionId: String, path: String): File {
    val dir = File(context.cacheDir, "office-preview").apply { mkdirs() }
    val digest = runCatching {
        MessageDigest.getInstance("SHA-256").digest((sessionId + "\n" + path).toByteArray())
    }.getOrNull()
    val name = if (digest != null) {
        digest.joinToString("") { "%02x".format(it) }.take(40)
    } else {
        (sessionId + "-" + path).hashCode().toUInt().toString(16)
    }
    return File(dir, name + ".pdf")
}

/** Host OfficeKit 转换失败原因文案（对齐 Web office 转换错误映射；Rust 详情把 reason 附在消息后）。 */
internal fun friendlyOfficeError(raw: String?): String {
    val text = raw.orEmpty()
    return when {
        text.contains("input-too-large") || text.contains("output-too-large") -> "文件过大，无法转换为 PDF。"
        text.contains("invalid-document") || text.contains("unsupported-format") -> "无法解析这个 Office 文件。"
        text.contains("timeout", ignoreCase = true) -> "Office 转换超时，请稍后重试。"
        text.contains("busy") -> "Office 转换繁忙，请稍后重试。"
        text.contains("source-changed") -> "源文件已变化，请重新读取。"
        text.contains("gateway/service-unavailable") || text.contains("gateway/invocation-unavailable") ||
            text.contains("officeKit") || text.contains("unavailable") ->
            "此 Host 未提供 Office 转换，无法预览。"
        else -> friendlyFileError(text, "Office 预览失败")
    }
}

private fun loadPreview(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    displayName: String,
    renderer: FileRenderer,
    context: Context,
): PreviewState = when (renderer) {
    FileRenderer.IMAGE -> {
        try {
            val file = downloadToCache(activity, sessionId, path, context)
            val bitmap = decodeImageFile(file)
            if (bitmap != null) PreviewState.Image(bitmap)
            else PreviewState.Binary("图片无法解码。")
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }
    FileRenderer.PDF -> {
        try {
            val file = downloadToCache(activity, sessionId, path, context)
            PreviewState.Pdf(file)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }
    FileRenderer.OFFICE -> {
        try {
            val dest = officePreviewCacheFile(context, sessionId, path)
            val metadata = activity.officeRenderPdf(sessionId, path, dest.absolutePath)
            if (dest.isFile && dest.length() > 0L) {
                PreviewState.Pdf(dest, parseOfficeMissingFonts(metadata))
            } else {
                PreviewState.Failed("Office 预览失败：Host 未返回 PDF")
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            PreviewState.Failed(friendlyOfficeError(t.message))
        }
    }
    FileRenderer.EXCEL -> {
        try {
            val file = downloadToCache(activity, sessionId, path, context)
            if (file.length() > 32L * 1024 * 1024) {
                PreviewState.Failed("Excel 文件过大，暂不支持预览")
            } else {
                when (val parsed = parseXlsx(file.readBytes())) {
                    is XlsxParseResult.Ok -> PreviewState.Spreadsheet(parsed.workbook)
                    is XlsxParseResult.Error -> PreviewState.Failed(parsed.message)
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }
    FileRenderer.BINARY -> PreviewState.Binary(binaryHint(displayName, null))
    else -> {
        try {
            val page = parseTextPage(activity.readWorkspaceText(sessionId, path, 1, TEXT_PAGE_LINES))
            if (page.text.indexOf('\u0000') >= 0) {
                PreviewState.Binary(binaryHint(displayName, null))
            } else {
                PreviewState.Text(
                    text = page.text,
                    nextOffset = page.offset + page.lines,
                    lineCount = page.lines,
                    eof = page.eof || page.lines == 0,
                )
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val message = t.message.orEmpty()
            if (message.contains("workspace-file/not-text") || message.contains("workspace-file/too-large")) {
                PreviewState.Binary(binaryHint(displayName, message))
            } else {
                PreviewState.Failed(friendlyFileError(message, "读取失败"))
            }
        }
    }
}

/** 文件树/交付物彩色类型图标（web FileTypeIcon 的近色 sheet；不依赖旧 DshColors）。 */
private fun fileBadgeStyle(name: String): FileBadgeStyle {
    val lowerName = name.lowercase(Locale.ROOT)
    val ext = fileExtensionOf(name)
    if (ext.isEmpty()) {
        when {
            lowerName == "dockerfile" -> return FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "DKR")
            lowerName == "makefile" || lowerName == "justfile" || lowerName == "procfile" ->
                return FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "MK")
            lowerName.startsWith("readme") || lowerName.startsWith("changelog") || lowerName.startsWith("contributing") ->
                return FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "MD")
        }
    }
    return when (ext) {
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "avif", "heic", "heif", "tif", "tiff" ->
            FileBadgeStyle(FileBadgeViolet, BadgeGlyph.IMAGE, "")
        "pdf" -> FileBadgeStyle(FileBadgeRed, BadgeGlyph.LABEL, "PDF")
        "doc", "docx", "rtf", "odt", "pages" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "DOC")
        "xls", "xlsx", "xlsm", "xlsb", "csv", "tsv", "ods", "numbers" -> FileBadgeStyle(FileBadgeGreen, BadgeGlyph.LABEL, "XLS")
        "ppt", "pptx", "key", "odp" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "PPT")
        "mp4", "mov", "m4v", "webm", "mkv", "avi", "wmv", "mpg", "mpeg" -> FileBadgeStyle(FileBadgeViolet, BadgeGlyph.LABEL, "MP4")
        "mp3", "wav", "flac", "ogg", "m4a", "aac", "wma" -> FileBadgeStyle(FileBadgeTeal, BadgeGlyph.LABEL, "AUD")
        "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "jar", "apk", "aab" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.LABEL, "ZIP")
        "js", "mjs", "cjs", "jsx" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "JS")
        "ts", "tsx" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "TS")
        "json", "jsonc" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.LABEL, "JSON")
        "md", "mdx", "markdown" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "MD")
        "py" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "PY")
        "html", "htm" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "HTML")
        "css", "scss", "sass", "less" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "CSS")
        "yaml", "yml" -> FileBadgeStyle(FileBadgeGreen, BadgeGlyph.LABEL, "YML")
        "xml", "svg" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "XML")
        "txt", "text", "log", "rst", "org" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.LABEL, "TXT")
        "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.LABEL, "SH")
        "sql" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "SQL")
        "java" -> FileBadgeStyle(FileBadgeRed, BadgeGlyph.LABEL, "JAVA")
        "kt", "kts" -> FileBadgeStyle(FileBadgeViolet, BadgeGlyph.LABEL, "KT")
        "c", "h" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "C")
        "cpp", "cc", "cxx", "hpp", "hh" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "CPP")
        "go" -> FileBadgeStyle(FileBadgeTeal, BadgeGlyph.LABEL, "GO")
        "rs" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "RS")
        "rb" -> FileBadgeStyle(FileBadgeRed, BadgeGlyph.LABEL, "RB")
        "php" -> FileBadgeStyle(FileBadgeViolet, BadgeGlyph.LABEL, "PHP")
        "cs" -> FileBadgeStyle(FileBadgeViolet, BadgeGlyph.LABEL, "CS")
        "swift" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "SWIFT")
        "toml" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.LABEL, "TOML")
        "gradle" -> FileBadgeStyle(FileBadgeBlue, BadgeGlyph.LABEL, "GRAD")
        "proto" -> FileBadgeStyle(FileBadgeAmber, BadgeGlyph.LABEL, "PROTO")
        "" -> FileBadgeStyle(FileBadgeGray, BadgeGlyph.TEXT, "")
        else -> {
            val label = ext.uppercase(Locale.ROOT).take(4)
            val color = if (ext in CODE_EXTENSIONS) FileBadgeBlue else FileBadgeGray
            FileBadgeStyle(color, BadgeGlyph.LABEL, label)
        }
    }
}
