package com.dshhandheld.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/*
 * 原生「文件」全屏面板与交付物卡片（对齐手机端 dsh web，浅色为主、同时兼容深色）。
 *
 * - NativeFilesPanel：右栏文件页（顶部「文件」strip、路径头、刷新/搜索、目录进入/返回、
 *   文本/代码/Markdown/图片预览、PDF/二进制保存与分享）。全部取色走 LocalDshPalette.current，不使用旧深色 DshColors。
 * - NativeDeliverablesSection：聊天消息里的交付物卡片（2 列；窄容器单列；>4 折叠；预览/保存/分享）。
 * - NativeFilePreviewDialog：交付物卡片点开后的全屏预览（复用同一预览内容）。
 *
 * 文件 API 走 NativeClientActivity 已有方法：listWorkspaceFiles / readWorkspaceText / downloadWorkspaceFile，
 * 搜索与 stat 走 activity.rpcRaw("workspaceFiles/search" / "workspaceFiles/stat", ...)。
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

/** 预览底栏/交付物操作图标（Lucide 线框风格；自绘避免依赖额外 drawable 资源）。 */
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
    val open: ImageVector = lineIcon("FileOpen") {
        moveTo(18f, 13f); lineTo(18f, 20f); lineTo(4f, 20f); lineTo(4f, 6f); lineTo(11f, 6f)
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f)
        moveTo(20f, 4f); lineTo(11f, 13f)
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

private data class FileStatInfo(val absolutePath: String, val version: String, val bytes: Long)

private data class TextPage(val text: String, val offset: Int, val lines: Int, val eof: Boolean, val bytes: Long)

private data class DownloadedFile(val file: File, val bytes: Long)

private sealed interface PreviewState {
    data object Loading : PreviewState
    data class Text(
        val text: String,
        val nextOffset: Int,
        val lineCount: Int,
        val eof: Boolean,
        val bytes: Long,
        val loadingMore: Boolean = false,
        val moreError: String? = null,
    ) : PreviewState
    data class Image(val bitmap: Bitmap, val bytes: Long) : PreviewState
    data class Binary(val bytes: Long, val message: String) : PreviewState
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
    var relPath by remember(sessionId) { mutableStateOf("") }
    var rootPath by remember(sessionId) { mutableStateOf("") }
    var reloadTick by remember(sessionId) { mutableIntStateOf(0) }
    var dirState by remember(sessionId) { mutableStateOf<DirState>(DirState.Loading) }
    var searchActive by remember(sessionId) { mutableStateOf(false) }
    var searchQuery by remember(sessionId) { mutableStateOf("") }
    var searchState by remember(sessionId) { mutableStateOf<SearchState>(SearchState.Idle) }
    var searchRetry by remember(sessionId) { mutableIntStateOf(0) }
    var preview by remember(sessionId) { mutableStateOf<FileRef?>(null) }
    val dirListState = remember(sessionId, relPath) { LazyListState() }
    val searchListState = remember(sessionId) { LazyListState() }

    // 会话工作区根（session/list 的 workingDirectory，回退 cwd）：只用于路径头展示，列目录由 Host 解析。
    LaunchedEffect(sessionId) {
        rootPath = withContext(Dispatchers.IO) {
            runCatching {
                activity.loadSessions()
                    .firstOrNull { it.sessionId == sessionId }
                    ?.let { it.workingDirectory.ifBlank { it.cwd } }
                    .orEmpty()
                    .trim()
            }.getOrDefault("")
        }
    }

    LaunchedEffect(sessionId, relPath, reloadTick) {
        dirState = DirState.Loading
        try {
            dirState = DirState.Loaded(withContext(Dispatchers.IO) { loadDirectory(activity, sessionId, relPath) })
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            dirState = DirState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }

    LaunchedEffect(sessionId, searchActive, searchQuery, searchRetry) {
        val query = searchQuery.trim()
        if (!searchActive || query.isEmpty()) {
            searchState = SearchState.Idle
            return@LaunchedEffect
        }
        searchState = SearchState.Loading
        delay(SEARCH_DEBOUNCE_MS)
        try {
            val result = withContext(Dispatchers.IO) { searchWorkspace(activity, sessionId, query) }
            searchState = SearchState.Loaded(result)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            searchState = SearchState.Failed(friendlyFileError(t.message, "搜索失败"))
        }
    }

    val closeSearch: () -> Unit = {
        searchActive = false
        searchQuery = ""
        searchState = SearchState.Idle
    }

    BackHandler {
        when {
            preview != null -> preview = null
            searchActive -> closeSearch()
            relPath.isNotEmpty() -> relPath = parentDirPath(relPath)
            else -> onClose()
        }
    }

    // 外层壳（NativeMobileUi 根 Box）已消费 safeDrawing，这里不再重复加；仅补 IME inset 让搜索框不被键盘遮挡。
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
                )
            } else {
                FilesPathHeader(
                    displayPath = joinRootPath(rootPath, relPath),
                    canGoUp = relPath.isNotEmpty(),
                    onUp = { relPath = parentDirPath(relPath) },
                    onRefresh = { reloadTick++ },
                    onSearch = { searchActive = true; searchQuery = "" },
                )
            }
            FilesHairline(palette.borderL2)
            Box(Modifier.fillMaxSize()) {
                if (searchActive && searchQuery.isNotBlank()) {
                    FilesSearchBody(
                        state = searchState,
                        query = searchQuery,
                        listState = searchListState,
                        onRetry = { searchRetry++ },
                        onOpenDir = { target ->
                            closeSearch()
                            dirState = DirState.Loading
                            relPath = target
                            reloadTick++
                        },
                        onOpenFile = { match ->
                            preview = FileRef(match.path, basenameOf(match.path))
                        },
                    )
                } else {
                    FilesDirBody(
                        state = dirState,
                        listState = dirListState,
                        onRetry = { reloadTick++ },
                        onOpenDir = { name ->
                            dirState = DirState.Loading
                            relPath = joinRelPath(relPath, name)
                        },
                        onOpenFile = { name -> preview = FileRef(joinRelPath(relPath, name), name) },
                    )
                }
            }
        }
        preview?.let { ref ->
            Box(Modifier.fillMaxSize().background(palette.bgBase)) {
                NativeFilePreviewContent(
                    activity = activity,
                    sessionId = sessionId,
                    path = ref.path,
                    onClose = { preview = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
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

/** 路径头：返回上级 + 可横向滚动路径（末段加粗）+ 刷新 + 搜索。 */
@Composable
private fun FilesPathHeader(
    displayPath: String,
    canGoUp: Boolean,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scroll = rememberScrollState()
    LaunchedEffect(displayPath, scroll.maxValue) {
        if (scroll.maxValue > 0) scroll.scrollTo(scroll.maxValue)
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp)
            .padding(start = if (canGoUp) 2.dp else 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoUp) {
            FilesIconAction(R.drawable.lucide_ic_chevron_left, "返回上级目录", onUp)
        }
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
        Spacer(Modifier.width(4.dp))
        FilesIconAction(R.drawable.lucide_ic_refresh_cw, "刷新", onRefresh)
        FilesIconAction(R.drawable.lucide_ic_search, "搜索文件", onSearch)
    }
}

/** 搜索头：返回 + 16sp 输入框 + 清空。 */
@Composable
private fun FilesSearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit,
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
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 2.dp, end = 8.dp),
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
    }
}

@Composable
private fun FilesDirBody(
    state: DirState,
    listState: LazyListState,
    onRetry: () -> Unit,
    onOpenDir: (String) -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    when (state) {
        DirState.Loading -> FilesLoadingState("正在读取…")
        is DirState.Failed -> FilesErrorState(state.message, onRetry)
        is DirState.Loaded -> {
            val entries = remember(state.listing.entries) { visibleEntries(state.listing.entries) }
            val hiddenCount = state.listing.entries.size - entries.size
            if (entries.isEmpty()) {
                if (hiddenCount > 0) {
                    FilesEmptyState(iconRes = R.drawable.lucide_ic_folder, title = "隐藏项未显示", subtitle = "共 $hiddenCount 个隐藏项")
                } else {
                    FilesEmptyState(iconRes = R.drawable.lucide_ic_folder, title = "空目录")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("native-files-tree"),
                    state = listState,
                    contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                ) {
                    items(entries, key = { it.type + "|" + it.name }) { entry ->
                        FileTreeRow(
                            entry = entry,
                            onClick = {
                                when (entry.type) {
                                    "directory" -> onOpenDir(entry.name)
                                    "file" -> onOpenFile(entry.name)
                                    else -> Toast.makeText(context, "这不是文件或目录，没法打开。", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                    if (state.listing.truncated) {
                        item(key = "__truncated__") {
                            Text(
                                text = "条目太多，只显示了一部分。",
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (hiddenCount > 0) {
                        item(key = "__hidden__") {
                            Text(
                                text = "$hiddenCount 个隐藏项未显示",
                                color = p.textCaption,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesSearchBody(
    state: SearchState,
    query: String,
    listState: LazyListState,
    onRetry: () -> Unit,
    onOpenDir: (String) -> Unit,
    onOpenFile: (SearchMatch) -> Unit,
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
                    subtitle = "隐藏项以及被忽略文件（如 .gitignore）忽略的文件和目录不会显示。",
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
private fun FileTreeRow(entry: FileEntry, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val isDir = entry.type == "directory"
    val dimmed = entry.type == "other"
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (isDir) {
                Icon(painterResource(R.drawable.lucide_ic_folder), contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(20.dp))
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
private fun SearchResultRow(match: SearchMatch, terms: List<String>, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val isDir = match.type == "directory"
    val name = basenameOf(match.path)
    val parent = match.path.substringBeforeLast('/', "")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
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
                    val downloaded = downloadToCache(activity, sessionId, path, context)
                    NativeFileStore.saveToDownloads(context, downloaded.file, name)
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
                val downloaded = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                val ok = NativeFileStore.share(context, downloaded.file, name)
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

/** 预览主体：标题栏 + 按类型渲染（文本/代码/Markdown 纯文本、图片 Bitmap、二进制提示）+ 底栏保存/分享/打开方式（图片按用户要求不显示底栏三个按钮）。 */
@Composable
private fun NativeFilePreviewContent(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayName = remember(path) { basenameOf(path) }
    val kind = remember(displayName) { previewKindFor(displayName) }
    var state by remember(path) { mutableStateOf<PreviewState>(PreviewState.Loading) }
    var reloadTick by remember(path) { mutableIntStateOf(0) }
    var busy by remember(path) { mutableStateOf<String?>(null) }
    var feedback by remember(path) { mutableStateOf<ActionFeedback?>(null) }

    LaunchedEffect(sessionId, path, reloadTick) {
        state = PreviewState.Loading
        feedback = null
        try {
            state = withContext(Dispatchers.IO) { loadPreview(activity, sessionId, path, displayName, kind, context) }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            state = PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }

    val onReload: () -> Unit = { if (busy == null) reloadTick++ }
    val onSave: () -> Unit = {
        if (busy == null) {
            val name = displayName
            busy = "save"
            feedback = ActionFeedback("正在保存…")
            scope.launch {
                try {
                    val dest = withContext(Dispatchers.IO) {
                        val downloaded = downloadToCache(activity, sessionId, path, context)
                        NativeFileStore.saveToDownloads(context, downloaded.file, name)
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
    }
    val onShare: () -> Unit = {
        if (busy == null) {
            val name = displayName
            busy = "share"
            feedback = ActionFeedback("正在准备分享…")
            scope.launch {
                try {
                    val downloaded = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                    val ok = NativeFileStore.share(context, downloaded.file, name)
                    feedback = if (ok) null else ActionFeedback("没有可用于分享的应用", error = true)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    feedback = ActionFeedback("分享失败：" + friendlyFileError(t.message, "分享失败"), error = true)
                } finally {
                    busy = null
                }
            }
        }
    }
    val onOpen: () -> Unit = {
        if (busy == null) {
            val name = displayName
            busy = "open"
            feedback = ActionFeedback("正在准备文件…")
            scope.launch {
                try {
                    val downloaded = withContext(Dispatchers.IO) { downloadToCache(activity, sessionId, path, context) }
                    val ok = NativeFileStore.openWith(context, downloaded.file, name)
                    feedback = if (ok) null else ActionFeedback("没有可以打开此文件的应用", error = true)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    feedback = ActionFeedback("打开失败：" + friendlyFileError(t.message, "打开失败"), error = true)
                } finally {
                    busy = null
                }
            }
        }
    }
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
                            bytes = if (page.bytes >= 0) page.bytes else latest.bytes,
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

    Column(modifier = modifier.fillMaxSize().background(p.bgBase).testTag("native-file-preview")) {
        PreviewHeader(
            displayName = displayName,
            subtitle = previewSubtitle(displayName, kind, state),
            onBack = onClose,
            onReload = onReload,
            reloadEnabled = busy == null && state != PreviewState.Loading,
        )
        FilesHairline(p.borderL2)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (val s = state) {
                PreviewState.Loading -> FilesLoadingState("正在读取…")
                is PreviewState.Failed -> FilesErrorState(s.message) { reloadTick++ }
                is PreviewState.Image -> Box(
                    modifier = Modifier.fillMaxSize().padding(12.dp)
                        .clip(RoundedCornerShape(16.dp)).background(p.bgSidebar),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = s.bitmap.asImageBitmap(),
                        contentDescription = displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(6.dp),
                    )
                }
                is PreviewState.Binary -> BinaryPreviewBody(displayName = displayName, bytes = s.bytes, message = s.message)
                is PreviewState.Text -> TextPreviewBody(state = s, code = kind == PreviewKind.CODE, onLoadMore = onLoadMore)
            }
        }
        if (kind != PreviewKind.IMAGE) {
            feedback?.let { StatusLine(it, Modifier.fillMaxWidth()) }
            PreviewActionBar(
                enabled = busy == null,
                onSave = onSave,
                onShare = onShare,
                onOpen = onOpen,
            )
        }
    }
}

@Composable
private fun PreviewHeader(
    displayName: String,
    subtitle: String,
    onBack: () -> Unit,
    onReload: () -> Unit,
    reloadEnabled: Boolean,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 2.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilesIconAction(R.drawable.lucide_ic_chevron_left, "返回", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), verticalArrangement = Arrangement.Center) {
            Text(
                text = displayName,
                color = p.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = p.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FilesIconAction(R.drawable.lucide_ic_refresh_cw, "重新读取", onReload, enabled = reloadEnabled)
    }
}

@Composable
private fun PreviewActionBar(
    enabled: Boolean,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth()) {
        FilesHairline(p.borderL2)
        Row(
            modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewActionItem(FileActionIcons.download, "保存", "保存到下载", enabled, onSave, Modifier.weight(1f), primary = true)
            PreviewActionItem(FileActionIcons.share, "分享", "分享文件", enabled, onShare, Modifier.weight(1f))
            PreviewActionItem(FileActionIcons.open, "打开方式", "使用其它应用打开", enabled, onOpen, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PreviewActionItem(
    icon: ImageVector,
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val p = LocalDshPalette.current
    val tint = when {
        !enabled -> p.textCaption
        primary -> p.accent
        else -> p.textSecondary
    }
    Column(
        modifier = modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = if (primary && enabled) p.accent else if (enabled) p.textSecondary else p.textCaption,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun TextPreviewBody(state: PreviewState.Text, code: Boolean, onLoadMore: () -> Unit) {
    val p = LocalDshPalette.current
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        when {
            state.lineCount == 0 -> Text("空文件", color = p.textTertiary, fontSize = 13.sp)
            state.text.isEmpty() -> Text("（空行）", color = p.textTertiary, fontSize = 13.sp)
            code -> Box(Modifier.horizontalScroll(horizontal)) {
                SelectionContainer {
                    Text(
                        text = state.text,
                        color = p.textPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 20.sp,
                        fontFamily = FilesMonoFont,
                        softWrap = false,
                    )
                }
            }
            else -> SelectionContainer {
                Text(
                    text = state.text,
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
private fun BinaryPreviewBody(displayName: String, bytes: Long, message: String) {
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
                text = displayName,
                color = p.textPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(previewTypeLabel(displayName, PreviewKind.BINARY), formatBytes(bytes))
                .filter { it.isNotEmpty() }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(meta, color = p.textTertiary, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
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

private fun basenameOf(path: String): String = path.substringAfterLast('/').ifBlank { path }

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
private fun visibleEntries(entries: List<FileEntry>): List<FileEntry> =
    entries.filter { !it.name.startsWith(".") && it.name != "." && it.name != ".." }
        .sortedWith(
            compareBy<FileEntry> { it.type != "directory" }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.name },
        )

private fun fileExtensionOf(name: String): String {
    val base = basenameOf(name)
    val dot = base.lastIndexOf('.')
    return if (dot <= 0 || dot == base.length - 1) "" else base.substring(dot + 1).lowercase(Locale.ROOT)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return ""
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.1f GB", mb / 1024.0)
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

private fun previewTypeLabel(displayName: String, kind: PreviewKind): String {
    val ext = fileExtensionOf(displayName).uppercase(Locale.ROOT)
    return when (kind) {
        PreviewKind.IMAGE -> "图片"
        PreviewKind.MARKDOWN -> "Markdown"
        PreviewKind.CODE -> if (ext.isEmpty()) "代码" else "$ext 代码"
        PreviewKind.TEXT -> "文本"
        PreviewKind.BINARY -> if (ext.isEmpty()) "文件" else ext
    }
}

private fun previewSubtitle(displayName: String, kind: PreviewKind, state: PreviewState): String = when (state) {
    PreviewState.Loading -> "正在读取…"
    is PreviewState.Failed -> "读取失败"
    is PreviewState.Image -> listOf("图片", formatBytes(state.bytes)).filter { it.isNotEmpty() }.joinToString(" · ")
    is PreviewState.Binary -> listOf(previewTypeLabel(displayName, kind), formatBytes(state.bytes))
        .filter { it.isNotEmpty() }.joinToString(" · ")
    is PreviewState.Text -> {
        val lineText = if (state.eof) "${state.lineCount} 行" else "已读 ${state.lineCount} 行"
        listOf(previewTypeLabel(displayName, kind), formatBytes(state.bytes), lineText)
            .filter { it.isNotEmpty() }.joinToString(" · ")
    }
}

private fun binaryHint(displayName: String, rawError: String?): String {
    val ext = fileExtensionOf(displayName)
    return when {
        rawError?.contains("workspace-file/too-large") == true -> "文件过大，暂不支持应用内预览，仍可保存或分享。"
        ext == "pdf" -> "PDF 暂不支持应用内预览，可保存或分享后在其它应用中查看。"
        ext in BINARY_EXTENSIONS -> "此文件暂不支持应用内预览，可保存、分享或使用其它应用打开。"
        else -> "此文件不是文本文件，暂不支持应用内预览，可保存、分享或使用其它应用打开。"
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

private fun searchWorkspace(activity: NativeClientActivity, sessionId: String, query: String): SearchResult {
    val request = JSONObject()
        .put("query", query)
        .put("excludedPaths", JSONArray())
        .put("includeHidden", false)
        .put("respectGitignore", true)
    val args = JSONObject().put("workspaceFileScopeId", sessionId).put("request", request).toString()
    val root = JSONObject(activity.rpcRaw("workspaceFiles/search", args))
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
        bytes = if (root.has("bytes")) root.optLong("bytes", -1L) else -1L,
    )
}

private fun statWorkspaceFile(activity: NativeClientActivity, sessionId: String, path: String): FileStatInfo? = try {
    val args = JSONObject().put("workspaceFileScopeId", sessionId).put("path", path).toString()
    val root = JSONObject(activity.rpcRaw("workspaceFiles/stat", args))
    FileStatInfo(
        absolutePath = root.optString("absolutePath"),
        version = root.optString("version"),
        bytes = if (root.has("bytes")) root.optLong("bytes", -1L) else -1L,
    )
} catch (t: Throwable) {
    if (t is CancellationException) throw t
    null
}

/** 下载工作区/交付文件到 cache/shared（Rust `/api/file`，50MiB 上限；401/403 自动换票由 activity 处理）。 */
private fun downloadToCache(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    context: Context,
): DownloadedFile {
    val displayName = basenameOf(path)
    val dest = NativeFileStore.cacheFile(context, displayName)
    val raw = activity.downloadWorkspaceFile(sessionId, path, dest.absolutePath)
    val result = runCatching { JSONObject(raw) }.getOrNull()
    val destPath = result?.optString("dest", dest.absolutePath).orEmpty()
    val file = if (destPath.isNotBlank()) File(destPath) else dest
    if (!file.exists() || !file.isFile) throw IllegalStateException("下载后文件不存在")
    val bytes = if (result != null && result.has("bytes")) result.optLong("bytes", file.length()) else file.length()
    return DownloadedFile(file = file, bytes = bytes)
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

private fun loadPreview(
    activity: NativeClientActivity,
    sessionId: String,
    path: String,
    displayName: String,
    kind: PreviewKind,
    context: Context,
): PreviewState = when (kind) {
    PreviewKind.IMAGE -> {
        try {
            val downloaded = downloadToCache(activity, sessionId, path, context)
            val bitmap = decodeImageFile(downloaded.file)
            if (bitmap != null) PreviewState.Image(bitmap, downloaded.bytes)
            else PreviewState.Binary(downloaded.bytes, "图片无法解码，可保存或分享后在其它应用中查看。")
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            PreviewState.Failed(friendlyFileError(t.message, "读取失败"))
        }
    }
    PreviewKind.BINARY -> {
        val stat = statWorkspaceFile(activity, sessionId, path)
        PreviewState.Binary(stat?.bytes ?: -1L, binaryHint(displayName, null))
    }
    else -> {
        try {
            val page = parseTextPage(activity.readWorkspaceText(sessionId, path, 1, TEXT_PAGE_LINES))
            if (page.text.indexOf('\u0000') >= 0) {
                val stat = statWorkspaceFile(activity, sessionId, path)
                PreviewState.Binary(stat?.bytes ?: page.bytes, binaryHint(displayName, null))
            } else {
                PreviewState.Text(
                    text = page.text,
                    nextOffset = page.offset + page.lines,
                    lineCount = page.lines,
                    eof = page.eof || page.lines == 0,
                    bytes = page.bytes,
                )
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val message = t.message.orEmpty()
            if (message.contains("workspace-file/not-text") || message.contains("workspace-file/too-large")) {
                val stat = statWorkspaceFile(activity, sessionId, path)
                PreviewState.Binary(stat?.bytes ?: -1L, binaryHint(displayName, message))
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
