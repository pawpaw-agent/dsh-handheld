package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHANGES_COLLAPSED_ROWS = 4
private const val CHANGES_DEFAULT_MAX_RENDERED_LINES = 5000

/** 聊天里一轮的改动文件卡片（Web ChangedFiles 的移动端版本）：摘要加载失败/缺失时不显示。 */
@Composable
internal fun NativeChangesSection(
    activity: NativeClientActivity,
    sessionId: String,
    seq: Long,
    turn: Int,
    modifier: Modifier = Modifier,
) {
    if (seq <= 0L) return
    val p = LocalDshPalette.current
    var summary by remember(sessionId, seq) { mutableStateOf<ChangesSummary?>(null) }
    LaunchedEffect(sessionId, seq) {
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.changesSummary(sessionId, seq) }.getOrNull()
        }
        summary = raw?.let(::parseChangesSummary)
    }
    val current = summary ?: return
    if (current.files.isEmpty()) return
    var expanded by remember(sessionId, seq, current.files.size) { mutableStateOf(false) }
    var reviewIndex by remember { mutableStateOf<Int?>(null) }
    val singleFile = if (current.total == 1) current.files.firstOrNull() else null
    val collapsible = current.files.size > CHANGES_COLLAPSED_ROWS
    val shown = if (collapsible && !expanded) current.files.take(CHANGES_COLLAPSED_ROWS) else current.files
    val cardShape = RoundedCornerShape(14.dp)

    Column(modifier.fillMaxWidth().testTag("native-changes-card"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(cardShape)
                .background(p.bgSidebar).border(0.5.dp, p.borderL1, cardShape)
                .clickable { reviewIndex = 0 }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                    .background(p.bgBase.copy(alpha = if (p.dark) 0.06f else 0.6f))
                    .border(0.5.dp, p.borderL1, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (singleFile != null) {
                    FileSheetBadge(singleFile.path, tileSize = 22.dp)
                } else {
                    Icon(painterResource(R.drawable.lucide_ic_code), contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (singleFile != null) "已编辑 " + basenameOf(singleFile.path) else "已编辑 " + current.total + " 个文件",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (singleFile?.binary == true) {
                        Text("二进制", color = p.textTertiary, fontSize = 12.sp)
                    } else if (singleFile?.oversized == true) {
                        Text("过大", color = p.textTertiary, fontSize = 12.sp)
                    } else {
                        Text("+" + current.added, color = p.success, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(8.dp))
                        Text("-" + current.deleted, color = p.error, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Text("查看改动", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(2.dp))
            Icon(painterResource(R.drawable.lucide_ic_chevron_right), contentDescription = null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
        }
        if (singleFile == null) {
            shown.forEachIndexed { index, file ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(10.dp))
                        .clickable { reviewIndex = index }.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = file.display,
                        color = p.textPrimary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    if (file.binary) {
                        Text("二进制", color = p.textTertiary, fontSize = 12.sp)
                    } else if (file.oversized) {
                        Text("过大", color = p.textTertiary, fontSize = 12.sp)
                    } else {
                        Text("+" + file.added, color = p.success, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(6.dp))
                        Text("-" + file.deleted, color = p.error, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (collapsible) {
                Box(Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = !expanded }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text(
                            text = if (expanded) "收起" else "全部 " + current.files.size + " 个文件",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            painter = painterResource(if (expanded) R.drawable.lucide_ic_chevron_up else R.drawable.lucide_ic_chevron_down),
                            contentDescription = if (expanded) "收起改动文件列表" else "展开全部 " + current.files.size + " 个改动文件",
                            tint = p.textTertiary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
    reviewIndex?.let { index ->
        NativeChangesReviewDialog(
            activity = activity,
            sessionId = sessionId,
            seq = seq,
            turn = current.turn,
            initialIndex = index,
            onClose = { reviewIndex = null },
        )
    }
}

@Composable
private fun NativeChangesReviewDialog(
    activity: NativeClientActivity,
    sessionId: String,
    seq: Long,
    turn: Int,
    initialIndex: Int,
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
            NativeChangesReviewContent(activity, sessionId, seq, turn, initialIndex, onClose, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun NativeChangesReviewContent(
    activity: NativeClientActivity,
    sessionId: String,
    seq: Long,
    turn: Int,
    initialIndex: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var summary by remember(sessionId, seq) { mutableStateOf<ChangesSummary?>(null) }
    var summaryLoaded by remember(sessionId, seq) { mutableStateOf(false) }
    var selected by remember(sessionId, seq, initialIndex) { mutableIntStateOf(initialIndex) }
    var filePickerOpen by remember { mutableStateOf(false) }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var split by remember { mutableStateOf(false) }
    var wrap by remember { mutableStateOf(true) }
    val diffStates = remember(sessionId, seq) { mutableStateMapOf<Int, DiffUiState>() }

    fun loadDiff(index: Int, force: Boolean = false) {
        val existing = diffStates[index]
        if (!force && (existing is DiffUiState.Loaded || existing is DiffUiState.Loading || existing is DiffUiState.Error || existing is DiffUiState.Missing)) return
        diffStates[index] = DiffUiState.Loading
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { activity.changesDiff(sessionId, seq, index.toLong()) }
                val parsed = parseChangesDiff(raw)
                diffStates[index] = if (parsed != null) DiffUiState.Loaded(parsed) else DiffUiState.Error
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                diffStates[index] = if (isHttpNotFound(t)) DiffUiState.Missing else DiffUiState.Error
            }
        }
    }

    LaunchedEffect(sessionId, seq) {
        val raw = withContext(Dispatchers.IO) {
            runCatching { activity.changesSummary(sessionId, seq) }.getOrNull()
        }
        val parsed = raw?.let(::parseChangesSummary)
        summary = parsed
        summaryLoaded = true
        if (parsed != null && parsed.files.isNotEmpty()) {
            selected = initialIndex.coerceIn(0, parsed.files.lastIndex)
            loadDiff(selected)
        }
    }
    LaunchedEffect(selected, summary) {
        val current = summary ?: return@LaunchedEffect
        if (selected in current.files.indices) loadDiff(selected)
    }

    val files = summary?.files.orEmpty()
    val currentFile = files.getOrNull(selected)
    val currentState = diffStates[selected] ?: DiffUiState.Loading

    Column(modifier.fillMaxSize().testTag("native-changes-review")) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 2.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobIconButton(R.drawable.lucide_ic_chevron_left, "返回", onClose, size = 44.dp)
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "第 " + turn + " 轮改动",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (currentFile != null) {
                    Text(
                        text = currentFile.display,
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MobIconButton(
                R.drawable.lucide_ic_file_text,
                "选择要查看的文件",
                onClick = { if (summary != null) filePickerOpen = true },
                enabled = files.isNotEmpty(),
                size = 44.dp,
                iconSize = 18.dp,
            )
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                    .clickable { split = !split }.testTag("changes-view-toggle"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (split) "单栏" else "左右",
                    color = p.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            MobIconButton(
                R.drawable.lucide_ic_wrap,
                if (wrap) "关闭自动换行" else "开启自动换行",
                onClick = { wrap = !wrap },
                tint = if (wrap) p.accent else p.textSecondary,
                size = 44.dp,
                iconSize = 17.dp,
            )
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                !summaryLoaded -> ChangesStatusMessage("正在读取改动…", loading = true)
                summary == null || currentFile == null -> ChangesStatusMessage("这轮改动的内容已不可用")
                currentState is DiffUiState.Loading -> ChangesStatusMessage("正在读取改动…", loading = true)
                currentState is DiffUiState.Missing -> ChangesStatusMessage("这轮改动的内容已不可用")
                currentState is DiffUiState.Error -> ChangesStatusMessage("无法读取改动", retry = { loadDiff(selected, force = true) })
                currentState is DiffUiState.Loaded -> {
                    key(selected) {
                        ChangesDiffView(diff = currentState.diff, split = split, wrap = wrap, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    if (filePickerOpen && summary != null) {
        ChangesFilePickerDialog(
            summary = summary!!,
            selected = selected,
            onSelect = { index ->
                selected = index
                filePickerOpen = false
            },
            onPreview = { index ->
                val currentSummary = summary
                val file = currentSummary?.files?.getOrNull(index)
                if (currentSummary != null && file != null) {
                    previewPath = resolveChangesPath(currentSummary.cwd, file.path)
                    filePickerOpen = false
                }
            },
            onDismiss = { filePickerOpen = false },
        )
    }
    previewPath?.let { path ->
        NativeFilePreviewDialog(
            activity = activity,
            sessionId = sessionId,
            path = path,
            onClose = { previewPath = null },
        )
    }
}

private sealed interface DiffUiState {
    data object Loading : DiffUiState
    data object Missing : DiffUiState
    data object Error : DiffUiState
    data class Loaded(val diff: ChangesDiff) : DiffUiState
}

private fun isHttpNotFound(t: Throwable): Boolean {
    val message = t.message.orEmpty().lowercase()
    return message.contains("404") || message.contains("not found")
}

@Composable
private fun ChangesStatusMessage(
    text: String,
    loading: Boolean = false,
    retry: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), color = p.accent, strokeWidth = 2.5.dp)
            Spacer(Modifier.height(10.dp))
        }
        Text(text, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        if (retry != null) {
            Spacer(Modifier.height(8.dp))
            MobButton("重试", onClick = retry, primary = false)
        }
    }
}

@Composable
private fun ChangesFilePickerDialog(
    summary: ChangesSummary,
    selected: Int,
    onSelect: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("选择要查看的文件", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                summary.files.forEachIndexed { index, file ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(index) }.padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (index == selected) {
                            Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = "已选", tint = p.accent, modifier = Modifier.size(18.dp))
                        } else {
                            Spacer(Modifier.width(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = file.display,
                                color = if (index == selected) p.textPrimary else p.textSecondary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                fontWeight = if (index == selected) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(1.dp))
                            if (file.binary) {
                                Text("二进制", color = p.textTertiary, fontSize = 11.sp)
                            } else if (file.oversized) {
                                Text("过大", color = p.textTertiary, fontSize = 11.sp)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("+" + file.added, color = p.success, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.width(6.dp))
                                    Text("-" + file.deleted, color = p.error, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        MobIconButton(
                            R.drawable.lucide_ic_file_text,
                            "预览整个文件 " + file.display,
                            onClick = { onPreview(index) },
                            size = 40.dp,
                            iconSize = 16.dp,
                            tint = p.textTertiary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            MobButton("关闭", onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth())
        }
    }
}

internal sealed interface DiffEntry {
    data class Note(val text: String) : DiffEntry
    data class HunkHeader(val text: String) : DiffEntry
    data class Unified(val row: DiffRow) : DiffEntry
    data class Split(val row: SplitRow) : DiffEntry
}

internal data class DiffSideLines(val lineNumbers: List<Int>, val lines: List<String>)

private data class DiffHighlights(
    val old: Map<Int, AnnotatedString>,
    val new: Map<Int, AnnotatedString>,
)

/** 按当前布局收集 diff 一侧（旧/新）的源码行号与文本，用于整文件一次语法高亮后按行取回。 */
internal fun collectDiffSide(entries: List<DiffEntry>, oldSide: Boolean): DiffSideLines {
    val numbers = ArrayList<Int>()
    val lines = ArrayList<String>()
    entries.forEach { entry ->
        when (entry) {
            is DiffEntry.Unified -> {
                val row = entry.row
                if (oldSide) {
                    row.oldLine?.let { numbers += it; lines += row.text }
                } else {
                    row.newLine?.let { numbers += it; lines += row.text }
                }
            }
            is DiffEntry.Split -> {
                val cell = if (oldSide) entry.row.left else entry.row.right
                if (cell != null) {
                    numbers += cell.no
                    lines += cell.text
                }
            }
            else -> Unit
        }
    }
    return DiffSideLines(numbers, lines)
}

internal fun buildDiffEntries(diff: ChangesDiff.Text, split: Boolean, maxLines: Int = CHANGES_DEFAULT_MAX_RENDERED_LINES): List<DiffEntry> {
    val (hunks, truncated) = renderableDiffHunks(diff.hunks, maxLines)
    val entries = ArrayList<DiffEntry>()
    if (!diff.before) entries += DiffEntry.Note("本轮新建的文件")
    else if (!diff.after) entries += DiffEntry.Note("本轮删除的文件")
    else if (diff.hunks.isEmpty()) entries += DiffEntry.Note("两侧内容相同")
    if (diff.coarse) entries += DiffEntry.Note("逐行对比超时，按整个文件替换显示")
    if (truncated) entries += DiffEntry.Note("只显示前 " + maxLines + " 行")
    hunks.forEach { hunk ->
        entries += DiffEntry.HunkHeader("@@ -" + hunk.oldStart + "," + hunk.oldLines + " +" + hunk.newStart + "," + hunk.newLines + " @@")
        if (split) splitRows(hunk).forEach { entries += DiffEntry.Split(it) }
        else diffRows(hunk).forEach { entries += DiffEntry.Unified(it) }
    }
    return entries
}

private fun mapHighlightedLines(side: DiffSideLines, highlighted: AnnotatedString): Map<Int, AnnotatedString> {
    val parts = splitHighlightedLines(highlighted)
    val result = HashMap<Int, AnnotatedString>()
    side.lineNumbers.forEachIndexed { index, number ->
        parts.getOrNull(index)?.let { result[number] = it }
    }
    return result
}

@Composable
internal fun ChangesDiffView(
    diff: ChangesDiff,
    split: Boolean,
    wrap: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    when (diff) {
        is ChangesDiff.Binary -> ChangesStatusMessage("二进制文件，无法显示改动")
        is ChangesDiff.Oversized -> ChangesStatusMessage("文件过大，无法显示改动")
        is ChangesDiff.Text -> {
            val entries = remember(diff, split) { buildDiffEntries(diff, split) }
            val oldSide = remember(entries) { collectDiffSide(entries, oldSide = true) }
            val newSide = remember(entries) { collectDiffSide(entries, oldSide = false) }
            val syntax = remember(diff.path) { previewSyntaxLanguage(diff.path) }
            val oldHighlighted = rememberCodeHighlights(oldSide.lines.joinToString("\n"), syntax, p.dark)
            val newHighlighted = rememberCodeHighlights(newSide.lines.joinToString("\n"), syntax, p.dark)
            val highlights = remember(oldHighlighted, newHighlighted, oldSide, newSide) {
                DiffHighlights(
                    old = mapHighlightedLines(oldSide, oldHighlighted),
                    new = mapHighlightedLines(newSide, newHighlighted),
                )
            }
            val wordHighlights = remember(entries, split) { collectWordHighlights(entries, split) }
            val maxChars = remember(entries) {
                entries.maxOfOrNull { entry ->
                    when (entry) {
                        is DiffEntry.Unified -> entry.row.text.length
                        is DiffEntry.Split -> maxOf(entry.row.left?.text?.length ?: 0, entry.row.right?.text?.length ?: 0)
                        is DiffEntry.HunkHeader -> entry.text.length
                        is DiffEntry.Note -> entry.text.length
                    }
                }?.coerceAtLeast(1) ?: 1
            }
            val maxNumber = remember(entries) {
                entries.maxOfOrNull { entry ->
                    when (entry) {
                        is DiffEntry.Unified -> maxOf(entry.row.oldLine ?: 0, entry.row.newLine ?: 0)
                        is DiffEntry.Split -> maxOf(entry.row.left?.no ?: 0, entry.row.right?.no ?: 0)
                        else -> 0
                    }
                }?.coerceAtLeast(1) ?: 1
            }
            val digits = maxNumber.toString().length.coerceAtLeast(1)
            val numberWidth = (digits * 8 + 6).dp
            BoxWithConstraints(modifier.fillMaxSize()) {
                val neededWidth = diffNeededWidth(maxChars, digits, split)
                val contentWidth = if (neededWidth > maxWidth) neededWidth else maxWidth
                if (wrap) {
                    DiffLazyList(entries, split, wrap = true, numberWidth, highlights, wordHighlights, Modifier.fillMaxSize())
                } else {
                    val horizontal = rememberScrollState()
                    Box(Modifier.fillMaxSize().horizontalScroll(horizontal)) {
                        DiffLazyList(entries, split, wrap = false, numberWidth, highlights, wordHighlights, Modifier.width(contentWidth).fillMaxHeight())
                    }
                }
            }
        }
    }
}

private fun diffNeededWidth(maxChars: Int, digits: Int, split: Boolean): Dp {
    val numberPart = digits * 8 + 18
    val codePart = maxChars * 7.7f + 18
    return if (split) (2 * (numberPart + codePart) + 1).dp else (numberPart * 2 + codePart + 16).dp
}

@Composable
private fun DiffLazyList(
    entries: List<DiffEntry>,
    split: Boolean,
    wrap: Boolean,
    numberWidth: Dp,
    highlights: DiffHighlights,
    wordHighlights: DiffWordHighlights,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = modifier.testTag("native-changes-diff"),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        itemsIndexed(entries) { _, entry ->
            when (entry) {
                is DiffEntry.Note -> Text(
                    text = entry.text,
                    color = p.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
                is DiffEntry.HunkHeader -> SelectionContainer {
                    Box(Modifier.fillMaxWidth().background(p.bgSidebar).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(
                            text = entry.text,
                            color = p.textTertiary,
                            fontFamily = DshCodeFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            softWrap = wrap,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                is DiffEntry.Unified -> if (!split) {
                    val highlight = if (entry.row.kind == DiffLineKind.Add) {
                        entry.row.newLine?.let { highlights.new[it] }
                    } else {
                        entry.row.oldLine?.let { highlights.old[it] }
                    }
                    val wordRanges = when (entry.row.kind) {
                        DiffLineKind.Add -> entry.row.newLine?.let { wordHighlights.new[it] }
                        DiffLineKind.Del -> entry.row.oldLine?.let { wordHighlights.old[it] }
                        DiffLineKind.Context -> null
                    }
                    UnifiedDiffRow(entry.row, wrap, numberWidth, highlight, wordRanges)
                }
                is DiffEntry.Split -> if (split) SplitDiffRow(entry.row, wrap, numberWidth, highlights, wordHighlights)
            }
        }
    }
}

@Composable
private fun UnifiedDiffRow(row: DiffRow, wrap: Boolean, numberWidth: Dp, highlight: AnnotatedString?, wordRanges: List<IntRange>?) {
    val p = LocalDshPalette.current
    val lineBg = when (row.kind) {
        DiffLineKind.Add -> p.success.copy(alpha = if (p.dark) 0.18f else 0.10f)
        DiffLineKind.Del -> p.error.copy(alpha = if (p.dark) 0.20f else 0.10f)
        DiffLineKind.Context -> Color.Transparent
    }
    val sign = when (row.kind) {
        DiffLineKind.Add -> "+"
        DiffLineKind.Del -> "-"
        DiffLineKind.Context -> " "
    }
    val signColor = when (row.kind) {
        DiffLineKind.Add -> p.success
        DiffLineKind.Del -> p.error
        DiffLineKind.Context -> p.textTertiary
    }
    val codeStyle = TextStyle(
        color = p.textPrimary,
        fontFamily = DshCodeFontFamily,
        fontSize = 12.sp,
        lineHeight = 18.sp,
    )
    Row(
        modifier = Modifier.fillMaxWidth().background(lineBg).padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = row.oldLine?.toString().orEmpty(),
            color = p.textTertiary,
            fontFamily = DshCodeFontFamily,
            fontSize = 11.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(numberWidth),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = row.newLine?.toString().orEmpty(),
            color = p.textTertiary,
            fontFamily = DshCodeFontFamily,
            fontSize = 11.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(numberWidth),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = sign,
            color = signColor,
            fontFamily = DshCodeFontFamily,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(14.dp),
        )
        SelectionContainer(Modifier.weight(1f)) {
            val wordBg = when (row.kind) {
                DiffLineKind.Add -> p.success.copy(alpha = if (p.dark) 0.40f else 0.28f)
                DiffLineKind.Del -> p.error.copy(alpha = if (p.dark) 0.42f else 0.28f)
                DiffLineKind.Context -> Color.Transparent
            }
            Text(applyDiffWordHighlights(highlight, row.text, wordRanges, wordBg), style = codeStyle, softWrap = wrap, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SplitDiffRow(row: SplitRow, wrap: Boolean, numberWidth: Dp, highlights: DiffHighlights, wordHighlights: DiffWordHighlights) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        val left = row.left
        val leftWordRanges = if (left?.kind == DiffLineKind.Del) left?.let { wordHighlights.old[it.no] } else null
        SplitDiffCell(left, wrap, numberWidth, highlight = left?.let { highlights.old[it.no] }, wordRanges = leftWordRanges, modifier = Modifier.weight(1f))
        Box(Modifier.width(1.dp).fillMaxHeight().background(p.borderL2))
        val right = row.right
        val rightWordRanges = if (right?.kind == DiffLineKind.Add) right?.let { wordHighlights.new[it.no] } else null
        SplitDiffCell(right, wrap, numberWidth, highlight = right?.let { highlights.new[it.no] }, wordRanges = rightWordRanges, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SplitDiffCell(
    cell: SplitCell?,
    wrap: Boolean,
    numberWidth: Dp,
    highlight: AnnotatedString?,
    wordRanges: List<IntRange>? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    if (cell == null) {
        Box(modifier.fillMaxWidth().padding(vertical = 1.dp).height(20.dp))
        return
    }
    val lineBg = when (cell.kind) {
        DiffLineKind.Add -> p.success.copy(alpha = if (p.dark) 0.18f else 0.10f)
        DiffLineKind.Del -> p.error.copy(alpha = if (p.dark) 0.20f else 0.10f)
        DiffLineKind.Context -> Color.Transparent
    }
    val sign = when (cell.kind) {
        DiffLineKind.Add -> "+"
        DiffLineKind.Del -> "-"
        DiffLineKind.Context -> " "
    }
    val signColor = when (cell.kind) {
        DiffLineKind.Add -> p.success
        DiffLineKind.Del -> p.error
        DiffLineKind.Context -> p.textTertiary
    }
    val codeStyle = TextStyle(
        color = p.textPrimary,
        fontFamily = DshCodeFontFamily,
        fontSize = 12.sp,
        lineHeight = 18.sp,
    )
    Row(
        modifier = modifier.background(lineBg).padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = cell.no.toString(),
            color = p.textTertiary,
            fontFamily = DshCodeFontFamily,
            fontSize = 11.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(numberWidth),
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = sign,
            color = signColor,
            fontFamily = DshCodeFontFamily,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(12.dp),
        )
        SelectionContainer(Modifier.weight(1f)) {
            val wordBg = when (cell.kind) {
                DiffLineKind.Add -> p.success.copy(alpha = if (p.dark) 0.40f else 0.28f)
                DiffLineKind.Del -> p.error.copy(alpha = if (p.dark) 0.42f else 0.28f)
                DiffLineKind.Context -> Color.Transparent
            }
            Text(applyDiffWordHighlights(highlight, cell.text, wordRanges, wordBg), style = codeStyle, softWrap = wrap, modifier = Modifier.fillMaxWidth())
        }
    }
}
