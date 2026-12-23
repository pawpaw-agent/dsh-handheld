package com.dshhandheld.app

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.termux.terminal.TerminalBuffer
import com.termux.terminal.TerminalColors
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalRow
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.terminal.TextStyle
import com.termux.terminal.WcWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * 终端数据层：协议解析、Termux terminal-emulator 状态机包装、单向/双向流生命周期与输入流控。
 *
 * 设计要点（对齐 dsh web 的 client/model.ts 与 terminal.tsx）：
 *  - `terminal/attach` 是双向流：Host→ snapshot/output/state/ack；Client→ write/resize（按 attach 从 1 递增的 sequence）。
 *  - snapshot.screen 是 xterm 序列化 ANSI；output.data 是增量文本；两者都喂给 Termux 纯 Java VT 状态机。
 *  - 输入受 maxInputBytes / maxBufferedBytes / snapshot.inputWindow 三重预算约束；断线不重放输入。
 *  - attach 断开（进程仍在跑）→ 保留屏幕，进入 Disconnected；重连 = 新 attach + 新 snapshot，sequence 从头开始。
 *  - 仅使用 Apache-2.0 的 TerminalEmulator/TerminalBuffer（不启动 PTY、不加载 libtermux.so）。
 */

internal data class TerminalShell(
    val path: String,
    val args: List<String>,
    val name: String,
)

internal data class TerminalEnvironment(
    val cwd: String,
    val maxInputBytes: Int,
    val maxBufferedBytes: Int,
    val maxCols: Int,
    val maxRows: Int,
    val scrollback: Int,
) {
    companion object {
        val DEFAULT = TerminalEnvironment(
            cwd = "",
            maxInputBytes = 64 * 1024,
            maxBufferedBytes = 2 * 1024 * 1024,
            maxCols = 500,
            maxRows = 200,
            scrollback = 1000,
        )
    }
}

internal data class TerminalInfo(
    val id: String,
    val title: String,
    val shell: TerminalShell,
    val cwd: String,
    val cols: Int,
    val rows: Int,
    val state: String,
    val exitCode: Int?,
    val error: String?,
    val origin: String,
    val control: String,
    val agentReleased: Boolean,
    val sandboxMode: String?,
) {
    val running: Boolean get() = state == "running"
    val shellName: String get() = shell.name.ifBlank { title }.ifBlank { "bash" }
}

internal data class TerminalInputWindow(val maxBytes: Int, val frameOverheadBytes: Int)

internal enum class TerminalPhase { Loading, Creating, Connecting, Connected, Disconnected, Closing, Closed, Failed }

internal enum class TerminalIssue { MissingTerminal, InputFull, AttachmentEnded, InvalidOutput, TerminalLimit }

internal data class TerminalUiState(
    val terminalId: String,
    val title: String = "",
    val shellName: String = "bash",
    val phase: TerminalPhase = TerminalPhase.Loading,
    val info: TerminalInfo? = null,
    val writable: Boolean = false,
    val environment: TerminalEnvironment? = null,
    val issue: TerminalIssue? = null,
    val error: String? = null,
    val hasScreen: Boolean = false,
    val screenEpoch: Int = 0,
    val closing: Boolean = false,
)

internal fun terminalTabTitle(ui: TerminalUiState): String {
    val infoTitle = ui.info?.title?.trim().orEmpty()
    if (infoTitle.isNotEmpty()) return infoTitle
    val local = ui.title.trim()
    if (local.isNotEmpty()) return local
    return ui.shellName.trim().ifEmpty { "bash" }
}

internal fun terminalIssueMessage(issue: TerminalIssue): String = when (issue) {
    TerminalIssue.MissingTerminal -> "此终端已不存在，请新建终端。"
    TerminalIssue.InputFull -> "输入缓冲区已满，请重新连接后重试。"
    TerminalIssue.AttachmentEnded -> "终端连接已结束，请重新连接。"
    TerminalIssue.InvalidOutput -> "终端画面传输异常，请重新连接。"
    TerminalIssue.TerminalLimit -> "终端数量已达上限，请关闭不用的终端后重试。已退出的终端也计入数量。"
}

internal data class TerminalStatusView(
    val text: String,
    val showTakeControl: Boolean = false,
    val showReconnect: Boolean = false,
    val showRetry: Boolean = false,
    val showNewTerminal: Boolean = false,
)

/** 状态条文案与可用动作（对齐 web TerminalBody 的 status/retry/readOnly/ended 分支）。 */
internal fun terminalStatus(ui: TerminalUiState): TerminalStatusView? {
    val info = ui.info
    val issue = ui.issue
    if (issue != null) {
        return when (issue) {
            TerminalIssue.MissingTerminal -> TerminalStatusView(terminalIssueMessage(issue), showNewTerminal = true)
            TerminalIssue.TerminalLimit -> TerminalStatusView(terminalIssueMessage(issue), showRetry = info == null, showNewTerminal = info == null)
            else -> TerminalStatusView(terminalIssueMessage(issue), showReconnect = info != null, showRetry = info == null)
        }
    }
    when (ui.phase) {
        TerminalPhase.Loading -> return TerminalStatusView("正在读取终端环境…")
        TerminalPhase.Creating -> return TerminalStatusView("正在启动…")
        TerminalPhase.Connecting -> return TerminalStatusView("正在连接…")
        TerminalPhase.Disconnected -> return TerminalStatusView("连接已断开。", showReconnect = true)
        TerminalPhase.Closing -> return TerminalStatusView("正在关闭…")
        TerminalPhase.Failed -> {
            val raw = ui.error?.trim().orEmpty()
            val text = if (raw.isEmpty()) "不可用" else if (raw.startsWith("关闭失败：")) raw else "终端错误：$raw"
            return TerminalStatusView(text, showRetry = info == null, showReconnect = info != null, showNewTerminal = info == null)
        }
        else -> Unit
    }
    if (info != null) {
        if (info.state == "exited") {
            return TerminalStatusView("进程已退出（${info.exitCode?.toString() ?: "—"}）", showNewTerminal = true)
        }
        if (info.state == "failed") {
            return TerminalStatusView("不可用", showReconnect = true, showNewTerminal = true)
        }
        if (ui.phase == TerminalPhase.Closed) return TerminalStatusView("终端已关闭。", showNewTerminal = true)
        if (ui.phase == TerminalPhase.Connected && info.state == "running") {
            if (!ui.writable) return TerminalStatusView("此页面当前只读。", showTakeControl = true)
            return null
        }
    }
    if (ui.phase == TerminalPhase.Closed) return TerminalStatusView("终端已关闭。")
    return null
}

// ── 协议解析 ─────────────────────────────────────────────────────────────

internal fun parseTerminalShell(obj: JSONObject): TerminalShell {
    val args = ArrayList<String>()
    obj.optJSONArray("args")?.let { arr ->
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }?.let { args += it }
    }
    return TerminalShell(
        path = obj.optString("path"),
        args = args,
        name = obj.optString("name").ifBlank { obj.optString("path").substringAfterLast('/') },
    )
}

internal fun parseTerminalShells(json: String): List<TerminalShell> {
    val arr = JSONArray(json)
    val out = ArrayList<TerminalShell>(arr.length())
    for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let { out += parseTerminalShell(it) }
    }
    return out
}

internal fun parseTerminalEnvironment(root: JSONObject): TerminalEnvironment = TerminalEnvironment(
    cwd = root.optString("cwd"),
    maxInputBytes = root.optInt("maxInputBytes", TerminalEnvironment.DEFAULT.maxInputBytes).coerceAtLeast(1),
    maxBufferedBytes = root.optInt("maxBufferedBytes", TerminalEnvironment.DEFAULT.maxBufferedBytes).coerceAtLeast(1024),
    maxCols = root.optInt("maxCols", TerminalEnvironment.DEFAULT.maxCols).coerceAtLeast(2),
    maxRows = root.optInt("maxRows", TerminalEnvironment.DEFAULT.maxRows).coerceAtLeast(1),
    scrollback = root.optInt("scrollback", TerminalEnvironment.DEFAULT.scrollback).coerceAtLeast(0),
)

internal fun parseTerminalInfo(obj: JSONObject): TerminalInfo? {
    val id = obj.optString("id")
    if (id.isEmpty()) return null
    val shellObj = obj.optJSONObject("shell")
    val title = obj.optString("title")
    val shell = shellObj?.let { parseTerminalShell(it) }
        ?: TerminalShell(path = "", args = emptyList(), name = title.ifBlank { "bash" })
    val exitCode = if (obj.has("exitCode") && !obj.isNull("exitCode")) obj.optInt("exitCode") else null
    return TerminalInfo(
        id = id,
        title = title,
        shell = shell,
        cwd = obj.optString("cwd"),
        cols = obj.optInt("cols", 80).coerceAtLeast(2),
        rows = obj.optInt("rows", 24).coerceAtLeast(1),
        state = obj.optString("state").ifBlank { "running" },
        exitCode = exitCode,
        error = obj.optString("error").takeIf { it.isNotEmpty() },
        origin = obj.optString("origin").ifBlank { "user" },
        control = obj.optString("control").ifBlank { "user" },
        agentReleased = obj.optBoolean("agentReleased", false),
        sandboxMode = obj.optString("sandboxMode").takeIf { it.isNotEmpty() },
    )
}

internal fun parseTerminalInfos(json: String): List<TerminalInfo> {
    val arr = JSONArray(json)
    val out = ArrayList<TerminalInfo>(arr.length())
    for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let { obj -> parseTerminalInfo(obj)?.let { out += it } }
    }
    return out
}

internal fun terminalIssueFromMessage(message: String?): TerminalIssue? {
    val m = message.orEmpty()
    return when {
        m.contains("terminal/unavailable") || m.contains("session/not-found") -> TerminalIssue.MissingTerminal
        m.contains("terminal/limit-reached") -> TerminalIssue.TerminalLimit
        else -> null
    }
}

// ── 字体/网格度量 ─────────────────────────────────────────────────────────

internal data class TerminalMetrics(
    val typeface: Typeface,
    val textSizePx: Float,
    val cellWidthPx: Float,
    val lineHeightPx: Float,
    val baselineOffsetPx: Float,
    val padPx: Float,
)

internal fun createTerminalMetrics(context: Context, textSizePx: Float, padPx: Float): TerminalMetrics {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val typeface = ResourcesCompat.getFont(context, R.font.jetbrains_mono_regular) ?: Typeface.MONOSPACE
    paint.typeface = typeface
    paint.textSize = textSizePx
    val fm = paint.fontMetrics
    val rawLine = (fm.descent - fm.ascent + fm.leading).coerceAtLeast(textSizePx)
    val lineHeight = ceil(rawLine).coerceAtLeast(textSizePx * 1.25f)
    val baseline = -fm.ascent + (lineHeight - rawLine) / 2f
    val cellWidth = paint.measureText("M").coerceAtLeast(textSizePx * 0.5f)
    return TerminalMetrics(typeface, textSizePx, cellWidth, lineHeight, baseline, padPx)
}

internal fun computeTerminalGrid(widthPx: Int, heightPx: Int, metrics: TerminalMetrics, maxCols: Int, maxRows: Int): Pair<Int, Int> {
    val mc = maxCols.coerceIn(2, 1000)
    val mr = maxRows.coerceIn(1, 500)
    if (widthPx <= 0 || heightPx <= 0) return min(80, mc) to min(24, mr)
    val availW = (widthPx - metrics.padPx * 2f).coerceAtLeast(metrics.cellWidthPx * 2f)
    val availH = (heightPx - metrics.padPx * 2f).coerceAtLeast(metrics.lineHeightPx)
    val cols = floor(availW / metrics.cellWidthPx).toInt().coerceIn(2, mc)
    val rows = floor(availH / metrics.lineHeightPx).toInt().coerceIn(1, mr)
    return cols to rows
}

// ── 渲染快照（由 Canvas 绘制；颜色均为 ARGB Int）─────────────────────────

internal data class TerminalRenderPalette(
    val defaultFg: Int,
    val defaultBg: Int,
    val cursor: Int,
    val ansi: IntArray,
)

/** xterm.js 默认 ANSI 16 色（web 的 TerminalTheme 未覆盖时保持这组颜色，浅/深色相同）。 */
internal val XTERM_ANSI_16: IntArray = intArrayOf(
    0xFF000000.toInt(), 0xFFCD0000.toInt(), 0xFF00CD00.toInt(), 0xFFCDCD00.toInt(),
    0xFF0000EE.toInt(), 0xFFCD00CD.toInt(), 0xFF00CDCD.toInt(), 0xFFE5E5E5.toInt(),
    0xFF7F7F7F.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFFFFFF00.toInt(),
    0xFF5C5CFF.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(), 0xFFFFFFFF.toInt(),
)

/** 一行中连续的同样式单元格；`span` 为列数（宽字符占 2 列）。 */
internal data class TerminalRun(
    val col: Int,
    val span: Int,
    val text: String,
    val fg: Int,
    val bg: Int,
    val flags: Int,
)

internal data class TerminalRenderRow(val runs: List<TerminalRun>)

internal data class TerminalRenderSnapshot(
    val cols: Int,
    val rows: Int,
    val viewportRows: List<TerminalRenderRow>,
    val defaultBg: Int,
    val defaultFg: Int,
    val cursorColor: Int,
    val cursorCol: Int,
    val cursorRow: Int,
    val cursorVisible: Boolean,
    val cursorStyle: Int,
    val scroll: Int,
    val maxScroll: Int,
    val altScreen: Boolean,
    val title: String,
)

internal const val TERM_FLAG_BOLD = 1
internal const val TERM_FLAG_ITALIC = 2
internal const val TERM_FLAG_UNDERLINE = 4
internal const val TERM_FLAG_STRIKE = 8
internal const val TERM_FLAG_DIM = 16
internal const val TERM_FLAG_INVISIBLE = 32

// ── Termux VT 状态机包装 ─────────────────────────────────────────────────

private class TerminalEmulatorOutput(private val onReply: (ByteArray) -> Unit) : TerminalOutput() {
    override fun write(data: ByteArray, offset: Int, count: Int) {
        if (count > 0) onReply(data.copyOfRange(offset, offset + count))
    }

    override fun titleChanged(oldTitle: String?, newTitle: String?) {}
    override fun onCopyTextToClipboard(text: String?) {}
    override fun onPasteTextFromClipboard() {}
    override fun onBell() {}
    override fun onColorsChanged() {}
}

private class TerminalNoopSessionClient : TerminalSessionClient {
    override fun onTextChanged(session: TerminalSession?) {}
    override fun onTitleChanged(session: TerminalSession?) {}
    override fun onSessionFinished(session: TerminalSession?) {}
    override fun onCopyTextToClipboard(session: TerminalSession?, text: String?) {}
    override fun onPasteTextFromClipboard(session: TerminalSession?) {}
    override fun onBell(session: TerminalSession?) {}
    override fun onColorsChanged(session: TerminalSession?) {}
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
    override fun logError(tag: String?, message: String?) {}
    override fun logWarn(tag: String?, message: String?) {}
    override fun logInfo(tag: String?, message: String?) {}
    override fun logDebug(tag: String?, message: String?) {}
    override fun logVerbose(tag: String?, message: String?) {}
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
    override fun logStackTrace(tag: String?, e: Exception?) {}
}

private data class ResolvedCell(var text: String, val fg: Int, val bg: Int, val flags: Int, val width: Int)

private class ResolvedStyle(val fg: Int, val bg: Int, val flags: Int)

private class TerminalEmulatorCore {
    private val lock = Any()
    private var emulator: TerminalEmulator? = null
    private var outputCapture: StringBuilder? = null
    private var cols: Int = 80
    private var rows: Int = 24
    private var scrollback: Int = TerminalEnvironment.DEFAULT.scrollback
    private var replySink: ((ByteArray) -> Unit)? = null

    private fun createEngine(columns: Int, lineRows: Int): TerminalEmulator {
        val transcript = scrollback.coerceIn(TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MIN, TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MAX)
        val output = TerminalEmulatorOutput { bytes ->
            val capture = outputCapture
            if (capture != null) {
                capture.append(String(bytes, StandardCharsets.UTF_8))
            } else {
                replySink?.invoke(bytes)
            }
        }
        return TerminalEmulator(output, columns.coerceAtLeast(2), lineRows.coerceAtLeast(1), transcript, TerminalNoopSessionClient())
    }

    /** 保证有一个与该尺寸匹配的空白 emulator（创建/恢复终端后、首个 snapshot 到达前使用）。 */
    fun ensure(columns: Int, lineRows: Int, scroll: Int, sink: ((ByteArray) -> Unit)?) {
        synchronized(lock) {
            val c = columns.coerceAtLeast(2)
            val r = lineRows.coerceAtLeast(1)
            val s = scroll.coerceAtLeast(0)
            if (emulator != null && cols == c && rows == r && scrollback == s) {
                replySink = sink
                return
            }
            cols = c; rows = r; scrollback = s; replySink = sink
            emulator = createEngine(c, r)
        }
    }

    /** 用 snapshot 重建 emulator（清掉旧屏幕与 scrollback），再喂入 snapshot 的 ANSI 序列化文本。 */
    fun resetWithSnapshot(columns: Int, lineRows: Int, scroll: Int, sink: ((ByteArray) -> Unit)?, screenUtf8: ByteArray) {
        synchronized(lock) {
            val c = columns.coerceAtLeast(2)
            val r = lineRows.coerceAtLeast(1)
            cols = c; rows = r; scrollback = scroll.coerceAtLeast(0); replySink = sink
            val fresh = createEngine(c, r)
            emulator = fresh
            if (screenUtf8.isNotEmpty()) fresh.append(screenUtf8, screenUtf8.size)
        }
    }

    /** 用 Termux emulator 的 paste 规则生成本地应发送文本（去控制序列、换行→CR、按模式加括号粘贴标记）；不改本地屏幕。 */
    fun pasteText(text: String): String? = synchronized(lock) {
        val emulator = emulator ?: return null
        val capture = StringBuilder()
        outputCapture = capture
        try {
            emulator.paste(text)
            return capture.toString()
        } finally {
            outputCapture = null
        }
    }

    /** 鼠标跟踪开启时生成一次滚轮事件（Termux button 64/65）；输出经 capture 捕获为应发 PTY 的序列。 */
    fun mouseWheelSequence(up: Boolean, col: Int, row: Int): String? = synchronized(lock) {
        val emulator = emulator ?: return null
        if (!emulator.isMouseTrackingActive()) return null
        val capture = StringBuilder()
        outputCapture = capture
        try {
            emulator.sendMouseEvent(terminalMouseWheelButton(up), col, row, true)
            return capture.toString()
        } finally {
            outputCapture = null
        }
    }

    /** 鼠标跟踪开启时生成一次左键点击（按下+抬起）；坐标 1-based；输出经 capture 捕获为应发 PTY 的序列。 */
    fun mouseClickSequence(col: Int, row: Int): String? = synchronized(lock) {
        val emulator = emulator ?: return null
        if (!emulator.isMouseTrackingActive()) return null
        val capture = StringBuilder()
        outputCapture = capture
        try {
            emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, col, row, true)
            emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, col, row, false)
            return capture.toString()
        } finally {
            outputCapture = null
        }
    }

    fun mouseTrackingActive(): Boolean = synchronized(lock) {
        emulator?.isMouseTrackingActive() ?: false
    }

    fun append(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        synchronized(lock) {
            val e = emulator ?: return
            e.append(bytes, bytes.size)
        }
    }

    fun appendText(text: String) {
        if (text.isEmpty()) return
        append(text.toByteArray(StandardCharsets.UTF_8))
    }

    fun resize(columns: Int, lineRows: Int) {
        synchronized(lock) {
            val e = emulator ?: return
            val c = columns.coerceAtLeast(2)
            val r = lineRows.coerceAtLeast(1)
            if (e.mColumns == c && e.mRows == r) { cols = c; rows = r; return }
            e.resize(c, r)
            cols = c; rows = r
        }
    }

    /** 完整终端记录文本（scrollback + 当前屏幕），用于「复制全部」；不改变终端状态。 */
    fun transcriptText(): String = synchronized(lock) {
        emulator?.screen?.getTranscriptTextWithoutJoinedLines() ?: ""
    }

    /** 把完整记录行号换算为窗口顶部所需 scroll 偏移（仅 scrollback 行可定位，当前屏幕/alt screen 返回 0）。 */
    fun scrollOffsetForTranscriptLine(lineIndex: Int): Int = synchronized(lock) {
        val e = emulator ?: return 0
        if (e.isAlternateBufferActive()) return 0
        terminalScrollForTranscriptLine(lineIndex, e.screen.activeTranscriptRows, e.screen.activeTranscriptRows)
    }

    fun cursorKeysApplicationMode(): Boolean = synchronized(lock) {
        emulator?.isCursorKeysApplicationMode() ?: false
    }

    fun maxScroll(): Int = synchronized(lock) {
        val e = emulator ?: return 0
        if (e.isAlternateBufferActive()) 0 else e.screen.activeTranscriptRows.coerceAtLeast(0)
    }

    fun snapshot(palette: TerminalRenderPalette, scrollOffset: Int): TerminalRenderSnapshot {
        synchronized(lock) {
            val e = emulator
            if (e == null) {
                return TerminalRenderSnapshot(
                    cols = cols, rows = rows, viewportRows = emptyList(),
                    defaultBg = palette.defaultBg, defaultFg = palette.defaultFg, cursorColor = palette.cursor,
                    cursorCol = 0, cursorRow = 0, cursorVisible = false, cursorStyle = 0, scroll = 0, maxScroll = 0,
                    altScreen = false, title = "",
                )
            }
            val screen = e.screen
            val alt = e.isAlternateBufferActive()
            val activeTranscript = if (alt) 0 else screen.activeTranscriptRows.coerceAtLeast(0)
            val maxScroll = activeTranscript
            val scroll = scrollOffset.coerceIn(0, maxScroll)
            val columns = e.mColumns.coerceAtLeast(2)
            val lineRows = e.mRows.coerceAtLeast(1)
            val current = e.mColors.mCurrentColors
            val defaults = TerminalColors.COLOR_SCHEME.mDefaultColors
            val ansi = IntArray(16) { i ->
                val cur = if (i < current.size) current[i] else palette.ansi[i]
                val def = if (i < defaults.size) defaults[i] else palette.ansi[i]
                if (cur != def) cur else palette.ansi[i]
            }
            val paletteDefaultFg = if (current.size > 256 && current[256] != defaults[256]) current[256] else palette.defaultFg
            val paletteDefaultBg = if (current.size > 257 && current[257] != defaults[257]) current[257] else palette.defaultBg
            val cursorColor = if (current.size > 258 && current[258] != defaults[258]) current[258] else palette.cursor
            fun colorIndex(index: Int): Int = when {
                index in 0..15 -> ansi[index]
                index in current.indices -> current[index]
                else -> palette.defaultFg
            }
            fun resolve(rawFg: Int, rawBg: Int, effect: Int): ResolvedStyle {
                var fg: Int = when {
                    rawFg < 0 -> rawFg
                    rawFg == 256 -> paletteDefaultFg
                    rawFg == 257 -> paletteDefaultBg
                    else -> colorIndex(rawFg and 0xFF)
                }
                var bg: Int = when {
                    rawBg < 0 -> rawBg
                    rawBg == 257 -> paletteDefaultBg
                    rawBg == 256 -> paletteDefaultFg
                    else -> colorIndex(rawBg and 0xFF)
                }
                val bold = (effect and TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0
                if (bold && rawFg in 0..7) fg = ansi[rawFg + 8]
                var flags = 0
                if (bold) flags = flags or TERM_FLAG_BOLD
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0) flags = flags or TERM_FLAG_ITALIC
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0) flags = flags or TERM_FLAG_UNDERLINE
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0) flags = flags or TERM_FLAG_STRIKE
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0) flags = flags or TERM_FLAG_DIM
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) != 0) flags = flags or TERM_FLAG_INVISIBLE
                if ((effect and TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0) { val tmp = fg; fg = bg; bg = tmp }
                if ((flags and TERM_FLAG_DIM) != 0) fg = (fg and 0x00FFFFFF) or 0x99000000.toInt()
                return ResolvedStyle(fg, bg, flags)
            }
            val viewport = ArrayList<TerminalRenderRow>(lineRows)
            for (r in 0 until lineRows) {
                val ext = r - scroll
                val row: TerminalRow? = try {
                    val internal = screen.externalToInternalRow(ext)
                    screen.allocateFullLineIfNecessary(internal)
                } catch (_: Throwable) { null }
                val runs = extractRowRuns(row, columns, paletteDefaultFg, paletteDefaultBg, ::resolve)
                viewport += TerminalRenderRow(runs)
            }
            val cursorStyle = e.cursorStyle
            val cursorRow = e.cursorRow
            val cursorCol = e.cursorCol.coerceIn(0, columns - 1)
            val cursorViewportRow = cursorRow + scroll
            val cursorVisible = e.shouldCursorBeVisible() && cursorViewportRow in 0 until lineRows
            return TerminalRenderSnapshot(
                cols = columns,
                rows = lineRows,
                viewportRows = viewport,
                defaultBg = paletteDefaultBg,
                defaultFg = paletteDefaultFg,
                cursorColor = cursorColor,
                cursorCol = cursorCol,
                cursorRow = cursorViewportRow,
                cursorVisible = cursorVisible,
                cursorStyle = cursorStyle,
                scroll = scroll,
                maxScroll = maxScroll,
                altScreen = alt,
                title = e.title.orEmpty(),
            )
        }
    }

    private fun extractRowRuns(
        row: TerminalRow?,
        columns: Int,
        defaultFg: Int,
        defaultBg: Int,
        resolve: (Int, Int, Int) -> ResolvedStyle,
    ): List<TerminalRun> {
        if (row == null) return emptyList()
        val used = row.spaceUsed.coerceAtMost(row.mText.size)
        if (used <= 0) return emptyList()
        val cells = ArrayList<ResolvedCell>(columns)
        val text = row.mText
        var ci = 0
        var col = 0
        while (col < columns && ci < used) {
            val ch = text[ci]
            val cp: Int
            val step: Int
            if (Character.isHighSurrogate(ch) && ci + 1 < used && Character.isLowSurrogate(text[ci + 1])) {
                cp = Character.toCodePoint(ch, text[ci + 1])
                step = 2
            } else {
                cp = ch.code
                step = 1
            }
            val width = WcWidth.width(cp)
            if (width <= 0) {
                // combining mark: 附加到前一个可见单元格
                var k = cells.size - 1
                while (k >= 0 && cells[k].width == 0) k--
                if (k >= 0) cells[k].text += String(Character.toChars(cp))
                ci += step
                continue
            }
            val style = row.getStyle(col)
            val resolved = resolve(TextStyle.decodeForeColor(style), TextStyle.decodeBackColor(style), TextStyle.decodeEffect(style))
            val glyph = if (cp == 0) " " else String(Character.toChars(cp))
            val cellWidth = if (width >= 2 && col + 1 < columns) 2 else 1
            cells += ResolvedCell(glyph, resolved.fg, resolved.bg, resolved.flags, cellWidth)
            col += cellWidth
            ci += step
        }
        if (cells.isEmpty()) return emptyList()
        val runs = ArrayList<TerminalRun>()
        var colIndex = 0
        var runText: StringBuilder? = null
        var runCol = 0
        var runSpan = 0
        var runFg = 0
        var runBg = 0
        var runFlags = 0
        fun emit() {
            val sb = runText
            if (sb != null && runSpan > 0) {
                val s = sb.toString()
                if (s.any { it != ' ' } || runBg != defaultBg) {
                    runs += TerminalRun(runCol, runSpan, s, runFg, runBg, runFlags)
                }
            }
            runText = null
            runSpan = 0
        }
        for (cell in cells) {
            val blankDefault = cell.bg == defaultBg && cell.flags == 0 && cell.fg == defaultFg && cell.text.all { it == ' ' }
            if (blankDefault) {
                emit()
                colIndex += cell.width
                continue
            }
            if (cell.width >= 2) {
                emit()
                runs += TerminalRun(colIndex, cell.width, cell.text, cell.fg, cell.bg, cell.flags)
                colIndex += cell.width
                continue
            }
            val active = runText
            if (active == null || runFg != cell.fg || runBg != cell.bg || runFlags != cell.flags) {
                emit()
                runText = StringBuilder()
                runCol = colIndex
                runSpan = 0
                runFg = cell.fg
                runBg = cell.bg
                runFlags = cell.flags
            }
            runText?.append(cell.text)
            runSpan += 1
            colIndex += 1
        }
        emit()
        return runs
    }
}

// ── 终端会话引擎（一个 tab 一个；生命周期独立于 Compose 重组）─────────────

internal class TerminalEngine(
    private val activity: NativeClientActivity,
    private val sessionId: String,
    val terminalId: String,
    private val shellPath: String? = null,
    shellName: String = "bash",
    initialInfo: TerminalInfo? = null,
    initialEnvironment: TerminalEnvironment? = null,
    private val initialCols: Int = 80,
    private val initialRows: Int = 24,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val core = TerminalEmulatorCore()
    private val inputLock = Any()
    private val runToken = AtomicInteger(0)

    private val _ui = MutableStateFlow(
        TerminalUiState(
            terminalId = terminalId,
            title = initialInfo?.title?.ifBlank { shellName } ?: shellName,
            shellName = initialInfo?.shell?.name?.ifBlank { shellName } ?: shellName,
            phase = if (initialInfo != null) TerminalPhase.Connecting else TerminalPhase.Loading,
            info = initialInfo,
            environment = initialEnvironment,
        ),
    )
    val ui: StateFlow<TerminalUiState> = _ui.asStateFlow()

    private val _renderVersion = MutableStateFlow(0)
    val renderVersion: StateFlow<Int> = _renderVersion.asStateFlow()

    @Volatile private var detached = false
    @Volatile private var closing = false
    @Volatile private var desiredGrid: Pair<Int, Int>? = null
    @Volatile private var streamRef: DshStream? = null
    @Volatile private var retainStreamRef: DshStream? = null
    private var retainJob: Job? = null
    @Volatile private var fatalIssue: TerminalIssue? = null
    @Volatile private var fatalMessage: String? = null
    private var runJob: Job? = null

    // 输入流控状态（inputLock 保护）
    private data class QueuedCommand(val sequence: Int, val json: String, val inputBytes: Int, val frameBytes: Int)
    private data class InputCost(val inputBytes: Int, val frameBytes: Int)
    private val queued = ArrayDeque<QueuedCommand>()
    private val pending = HashMap<Int, InputCost>()
    private var nextSequence = 0
    private var inputBytes = 0
    private var bufferedBytes = 0
    private var inFlightBytes = 0
    private var inputWindow: TerminalInputWindow? = null

    private val replySink: (ByteArray) -> Unit = { bytes -> onTerminalReply(bytes) }

    init {
        val scroll = (initialEnvironment ?: TerminalEnvironment.DEFAULT).scrollback
        if (initialInfo != null) {
            core.ensure(initialInfo.cols, initialInfo.rows, scroll, replySink)
        } else {
            val cols = initialCols.coerceAtLeast(2)
            val rows = initialRows.coerceAtLeast(1)
            core.ensure(cols, rows, scroll, replySink)
        }
    }

    // ── 生命周期控制 ───────────────────────────────────────────────────────

    fun start() {
        if (detached || closing) return
        ensureRetain()
        if (runJob?.isActive == true) return
        launchRun()
    }

    /** 手动重连/重试：新 attach + 新 snapshot；不重放旧输入；若尚未创建则重新 create。 */
    fun reconnect() {
        if (detached || closing) return
        ensureRetain()
        launchRun()
    }

    fun retry() = reconnect()

    private fun launchRun() {
        ensureRetain()
        val token = runToken.incrementAndGet()
        val previous = runJob
        runJob = scope.launch { run(token) }
        previous?.cancel()
    }

    /** 面板离开组合：断开 attach 流并取消协程，但**不**关闭 Host 终端进程（与 web 一致）。 */
    fun detach() {
        if (detached) return
        detached = true
        releaseRetain()
        runToken.incrementAndGet()
        runJob?.cancel()
        runJob = null
        val s = streamRef
        streamRef = null
        runCatching { s?.shutdown() }
        scope.cancel()
    }

    /** 关闭 tab：先停止 attach，再调 terminal/close；失败时保留 tab 并给出错误，允许重连或再次关闭。 */
    suspend fun closeForTab(): String? {
        if (detached) return null
        closing = true
        releaseRetain()
        runToken.incrementAndGet()
        val job = runJob
        runJob = null
        job?.cancel()
        val s = streamRef
        streamRef = null
        runCatching { s?.shutdown() }
        _ui.update { it.copy(closing = true, phase = TerminalPhase.Closing, writable = false) }
        val err = withContext(Dispatchers.IO) {
            runCatching {
                activity.terminalClose(sessionId, terminalId)
            }.exceptionOrNull()
        }
        if (err == null) {
            closing = false
            _ui.update { it.copy(closing = false, phase = TerminalPhase.Closed, writable = false) }
            scope.cancel()
            return null
        }
        val message = err.message ?: err.javaClass.simpleName
        closing = false
        if (message.contains("terminal/unavailable") || message.contains("session/not-found")) {
            _ui.update { it.copy(closing = false, phase = TerminalPhase.Closed, writable = false) }
            scope.cancel()
            return null
        }
        _ui.update {
            it.copy(
                closing = false,
                phase = TerminalPhase.Failed,
                error = "关闭失败：$message",
                issue = null,
                writable = false,
            )
        }
        return message
    }

    /** 交还终端控制权（terminal/handBack）：returned 时本地同步 control=agent，Host watch 帧随后确认。 */
    suspend fun handBack(confirmed: Boolean): TerminalHandBackResult {
        val args = JSONObject().put("agentId", sessionId).put("id", terminalId).put("confirmed", confirmed)
        val result = withContext(Dispatchers.IO) {
            try {
                parseTerminalHandBackEnvelope(activity.rpcEnvelopeRaw("terminal/handBack", args.toString()))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                TerminalHandBackResult.Failure(t.message ?: t.javaClass.simpleName)
            }
        }
        if (result is TerminalHandBackResult.Outcome && result.outcome == "returned") {
            _ui.update { state -> state.copy(info = state.info?.copy(control = "agent")) }
        }
        return result
    }

    /** 重命名成功后立即更新本地标题（Host 的 state 帧随后也会带回来）。 */
    fun applyLocalTitle(title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        _ui.update { state ->
            state.copy(
                title = trimmed,
                info = state.info?.copy(title = trimmed),
            )
        }
    }

    /** watch 帧合并：外部改名/状态变化同步到本地，不打断 attach 流。 */
    fun applyHostInfo(info: TerminalInfo) {
        if (info.id != terminalId || detached || closing) return
        val current = _ui.value
        if (current.phase == TerminalPhase.Closing || current.phase == TerminalPhase.Closed || current.phase == TerminalPhase.Failed) return
        _ui.update {
            it.copy(
                title = info.title.ifBlank { it.title },
                shellName = info.shell.name.ifBlank { it.shellName },
                info = info,
                writable = it.writable && info.state == "running",
            )
        }
        if (info.state == "running") ensureRetain()
    }

    /** terminal/watch 显示该终端已不在 Host 保留集合里：停止重连并进入缺失态。 */
    fun markMissingFromWatch() {
        if (detached || closing) return
        val current = _ui.value
        if (current.phase == TerminalPhase.Closing || current.phase == TerminalPhase.Closed || current.phase == TerminalPhase.Failed) return
        fatalIssue = TerminalIssue.MissingTerminal
        fatalMessage = "terminal/unavailable"
        releaseRetain()
        _ui.update {
            it.copy(
                phase = TerminalPhase.Failed,
                issue = TerminalIssue.MissingTerminal,
                error = "terminal/unavailable",
                writable = false,
            )
        }
    }

    // ── termux 式保活：持有 terminal/retain 流，避免 Host 的无人值守回收 ──────

    private fun ensureRetain() {
        if (detached || closing) return
        val info = _ui.value.info ?: return
        if (info.state != "running") return
        if (retainJob?.isActive == true) return
        retainJob = scope.launch { runRetainLoop() }
    }

    private suspend fun CoroutineScope.runRetainLoop() {
        var attempt = 0
        while (isActive && !detached && !closing) {
            val info = _ui.value.info
            if (info == null || info.state != "running") return
            var stream: DshStream? = null
            var unavailable = false
            try {
                stream = activity.openTerminalRetain(sessionId, terminalId)
                retainStreamRef = stream
                while (isActive && !detached && !closing) {
                    val event = stream.next(500)
                    if (event is DshStreamEvent.Timeout) continue
                    when (event) {
                        is DshStreamEvent.Item -> Unit
                        is DshStreamEvent.Error -> {
                            val message = event.code + " " + event.message
                            unavailable = message.contains("terminal/unavailable") || message.contains("session/not-found")
                            break
                        }
                        DshStreamEvent.End, DshStreamEvent.Closed -> break
                        DshStreamEvent.Timeout -> Unit
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 保活流失败不应影响终端主流程；若终端仍在运行则稍后重试。
            } finally {
                if (retainStreamRef === stream) retainStreamRef = null
                runCatching { stream?.shutdown() }
            }
            if (!isActive || detached || closing || unavailable) return
            val latest = _ui.value.info
            if (latest == null || latest.state != "running") return
            attempt++
            if (attempt > 12) return
            delay(minOf(500L shl minOf(attempt, 4), 8_000L))
        }
    }

    private fun releaseRetain() {
        retainJob?.cancel()
        retainJob = null
        val stream = retainStreamRef
        retainStreamRef = null
        runCatching { stream?.shutdown() }
    }

    // ── 输入/输出接口（UI 主线程调用）───────────────────────────────────────

    fun write(data: String, typed: Boolean = true) {
        if (data.isEmpty()) return
        synchronized(inputLock) {
            if (!canSendLocked()) return
            sendCommandLocked("write", data, typed, 0, 0)
        }
    }

    /** 是否处于鼠标跟踪模式（镜像终端已接收 DECSET 1000/1002/1003）。 */
    fun mouseTrackingActive(): Boolean = core.mouseTrackingActive()

    /** 发送一次左键点击（按下+抬起；仅鼠标跟踪激活时有效）；不绕过输入预算。 */
    fun sendMouseClick(col: Int, row: Int) {
        synchronized(inputLock) {
            if (!canSendLocked()) return
            val encoded = core.mouseClickSequence(col, row) ?: return
            if (encoded.isEmpty()) return
            val bytes = encoded.toByteArray(StandardCharsets.UTF_8).size
            val env = _ui.value.environment ?: TerminalEnvironment.DEFAULT
            if (inputBytes + bytes > env.maxInputBytes) {
                failInputLocked("输入缓冲区已满")
                return
            }
            sendCommandLocked("write", encoded, true, 0, 0)
        }
    }

    /** 发送一次滚轮事件（仅鼠标跟踪激活时有效）；不绕过输入预算。 */
    fun sendMouseWheel(up: Boolean, col: Int, row: Int) {
        synchronized(inputLock) {
            if (!canSendLocked()) return
            val encoded = core.mouseWheelSequence(up, col, row) ?: return
            if (encoded.isEmpty()) return
            val bytes = encoded.toByteArray(StandardCharsets.UTF_8).size
            val env = _ui.value.environment ?: TerminalEnvironment.DEFAULT
            if (inputBytes + bytes > env.maxInputBytes) {
                failInputLocked("输入缓冲区已满")
                return
            }
            sendCommandLocked("write", encoded, true, 0, 0)
        }
    }

    /** 粘贴文本：使用镜像 emulator 的括号粘贴模式生成帧并发送到 PTY；不绕过输入预算。 */
    fun paste(text: String) {
        if (text.isEmpty()) return
        synchronized(inputLock) {
            if (!canSendLocked()) return
            val encoded = core.pasteText(text) ?: return
            val frames = terminalPasteFrames(encoded)
            val env = _ui.value.environment ?: TerminalEnvironment.DEFAULT
            val totalBytes = frames.sumOf { it.toByteArray(StandardCharsets.UTF_8).size }
            if (inputBytes + totalBytes > env.maxInputBytes) {
                failInputLocked("输入缓冲区已满")
                return
            }
            for (frame in frames) {
                sendCommandLocked("write", frame, true, 0, 0)
            }
        }
    }

    fun writeBytes(bytes: ByteArray, typed: Boolean = true) {
        if (bytes.isEmpty()) return
        write(String(bytes, StandardCharsets.UTF_8), typed)
    }

    fun resize(columns: Int, rows: Int) {
        synchronized(inputLock) {
            if (!canSendLocked()) return
            sendCommandLocked("resize", null, false, columns.coerceAtLeast(2), rows.coerceAtLeast(1))
        }
    }

    /**
     * 根据终端区域尺寸适配网格：仅在已连接且可写时把 resize 发给 Host（本地先 resize 以立即重排）；
     * 只读视图保持 Host 的 info 尺寸（与 web `xterm.resize(info.cols, info.rows)` 一致）。
     */
    fun fit(columns: Int, rows: Int) {
        if (detached || closing) return
        val env = _ui.value.environment ?: TerminalEnvironment.DEFAULT
        val tc = columns.coerceIn(2, env.maxCols.coerceAtLeast(2))
        val tr = rows.coerceIn(1, env.maxRows.coerceAtLeast(1))
        desiredGrid = tc to tr
        val state = _ui.value
        val info = state.info
        if (state.phase == TerminalPhase.Connected && state.writable && info != null && info.state == "running") {
            if (info.cols != tc || info.rows != tr) {
                core.resize(tc, tr)
                _ui.update { it.copy(info = it.info?.copy(cols = tc, rows = tr)) }
                _renderVersion.update { it + 1 }
                resize(tc, tr)
            }
        }
    }

    fun maxScroll(): Int = core.maxScroll()

    fun cursorKeysApplicationMode(): Boolean = core.cursorKeysApplicationMode()

    fun transcriptText(): String = terminalTranscriptForClipboard(core.transcriptText())

    fun transcriptLines(): List<String> = transcriptText().let { if (it.isEmpty()) emptyList() else it.split('\n') }

    fun scrollOffsetForTranscriptLine(lineIndex: Int): Int = core.scrollOffsetForTranscriptLine(lineIndex)

    fun snapshot(palette: TerminalRenderPalette, scrollOffset: Int): TerminalRenderSnapshot =
        core.snapshot(palette, scrollOffset)

    private fun canSendLocked(): Boolean {
        if (detached || closing) return false
        val state = _ui.value
        return state.phase == TerminalPhase.Connected && state.writable && state.info?.state == "running" && streamRef != null
    }

    private fun onTerminalReply(bytes: ByteArray) {
        val text = String(bytes, StandardCharsets.UTF_8)
        if (text.isEmpty()) return
        synchronized(inputLock) {
            if (!canSendLocked()) return
            sendCommandLocked("write", text, false, 0, 0)
        }
    }

    private fun sendCommandLocked(type: String, data: String?, typed: Boolean, cols: Int, rows: Int) {
        val state = _ui.value
        val env = state.environment ?: TerminalEnvironment.DEFAULT
        val bytes = data?.toByteArray(StandardCharsets.UTF_8)?.size ?: 0
        if (type == "write" && inputBytes + bytes > env.maxInputBytes) {
            failInputLocked("输入缓冲区已满")
            return
        }
        val sequence = nextSequence + 1
        val command = JSONObject()
            .put("type", type)
            .put("sequence", sequence)
            .apply {
                if (type == "write") {
                    put("data", data ?: "")
                    if (typed) put("typed", true)
                } else {
                    put("cols", cols)
                    put("rows", rows)
                }
            }
        val json = command.toString()
        val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size + (inputWindow?.frameOverheadBytes ?: 0)
        val window = inputWindow
        if (bufferedBytes + frameBytes > env.maxBufferedBytes || (window != null && frameBytes > window.maxBytes)) {
            failInputLocked("输入缓冲区已满")
            return
        }
        nextSequence = sequence
        queued.addLast(QueuedCommand(sequence, json, if (type == "write") bytes else 0, frameBytes))
        inputBytes += if (type == "write") bytes else 0
        bufferedBytes += frameBytes
        flushInputLocked()
    }

    private fun flushInputLocked() {
        val stream = streamRef ?: return
        while (queued.isNotEmpty()) {
            if (!canSendLocked()) return
            val next = queued.first()
            val window = inputWindow
            if (window != null && inFlightBytes + next.frameBytes > window.maxBytes) return
            queued.removeFirst()
            val err = runCatching { stream.sendItem(next.json) }.exceptionOrNull()
            if (err != null) {
                inputBytes = max(0, inputBytes - next.inputBytes)
                bufferedBytes = max(0, bufferedBytes - next.frameBytes)
                failInputLocked("发送输入失败：${err.message ?: err.javaClass.simpleName}")
                return
            }
            pending[next.sequence] = InputCost(next.inputBytes, next.frameBytes)
            inFlightBytes += next.frameBytes
        }
    }

    private fun failInputLocked(message: String) {
        fatalMessage = message
        if (fatalIssue == null) fatalIssue = TerminalIssue.InputFull
        queued.clear()
        pending.clear()
        inputBytes = 0
        bufferedBytes = 0
        inFlightBytes = 0
        val s = streamRef
        _ui.update {
            it.copy(
                phase = TerminalPhase.Failed,
                issue = TerminalIssue.InputFull,
                error = message,
                writable = false,
            )
        }
        runCatching { s?.shutdown() }
    }

    @Suppress("unused")
    private fun clearInputLocked() {
        queued.clear()
        pending.clear()
        nextSequence = 0
        inputBytes = 0
        bufferedBytes = 0
        inFlightBytes = 0
        inputWindow = null
    }

    private fun resetInputForAttachment() {
        synchronized(inputLock) {
            queued.clear()
            pending.clear()
            nextSequence = 0
            inputBytes = 0
            bufferedBytes = 0
            inFlightBytes = 0
            inputWindow = null
        }
        fatalIssue = null
        fatalMessage = null
    }

    private fun onAck(sequence: Int, refusal: String?) {
        synchronized(inputLock) {
            pending.remove(sequence)?.let { cost ->
                inputBytes = max(0, inputBytes - cost.inputBytes)
                bufferedBytes = max(0, bufferedBytes - cost.frameBytes)
                inFlightBytes = max(0, inFlightBytes - cost.frameBytes)
            }
            if (refusal != null) {
                while (queued.isNotEmpty()) {
                    val dropped = queued.removeFirst()
                    inputBytes = max(0, inputBytes - dropped.inputBytes)
                    bufferedBytes = max(0, bufferedBytes - dropped.frameBytes)
                }
                _ui.update { it.copy(writable = false) }
                return
            }
            if (canSendLocked()) flushInputLocked()
        }
    }

    // ── 流读取与重连循环 ───────────────────────────────────────────────────

    private sealed interface AttachOutcome {
        data object Exited : AttachOutcome
        data object Ended : AttachOutcome
        data class Transport(val message: String) : AttachOutcome
        data class Fatal(val issue: TerminalIssue?, val message: String) : AttachOutcome
    }

    private fun current(token: Int): Boolean = token == runToken.get() && !detached && !closing

    private suspend fun fetchEnvironment(): TerminalEnvironment {
        val root = JSONObject(activity.terminalEnvironment(sessionId))
        return parseTerminalEnvironment(root)
    }

    private suspend fun createTerminal(env: TerminalEnvironment): TerminalInfo {
        val grid = desiredGrid ?: (initialCols to initialRows)
        val cols = grid.first.coerceIn(2, env.maxCols.coerceAtLeast(2))
        val rows = grid.second.coerceIn(1, env.maxRows.coerceAtLeast(1))
        val request = JSONObject()
            .put("id", terminalId)
            .put("cols", cols)
            .put("rows", rows)
        if (!shellPath.isNullOrBlank()) request.put("shellPath", shellPath)
        val root = JSONObject(activity.terminalCreate(sessionId, request.toString()))
        return parseTerminalInfo(root) ?: throw IllegalStateException("terminal/create 返回了无效的终端信息")
    }

    private fun mapOpenError(t: Throwable): AttachOutcome {
        val message = t.message ?: t.javaClass.simpleName
        val issue = terminalIssueFromMessage(message)
        val info = _ui.value.info
        if (issue == TerminalIssue.MissingTerminal || issue == TerminalIssue.TerminalLimit) {
            return AttachOutcome.Fatal(issue, message)
        }
        if (info != null && info.state != "running") return AttachOutcome.Exited
        return AttachOutcome.Transport(message)
    }

    private suspend fun run(token: Int) {
        try {
            var state = _ui.value
            var env = state.environment
            if (env == null) {
                val fetched = runCatching { fetchEnvironment() }.getOrNull()
                if (fetched != null) {
                    env = fetched
                    if (current(token)) _ui.update { it.copy(environment = fetched) }
                }
            }
            if (state.info == null) {
                if (env == null) {
                    if (current(token)) {
                        _ui.update { it.copy(phase = TerminalPhase.Failed, error = "读取终端环境失败", issue = null, writable = false) }
                    }
                    return
                }
                if (current(token)) _ui.update { it.copy(phase = TerminalPhase.Creating, issue = null, error = null, writable = false) }
                val created = try {
                    createTerminal(env)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (current(token)) {
                        val issue = terminalIssueFromMessage(t.message)
                        _ui.update {
                            it.copy(
                                phase = TerminalPhase.Failed,
                                issue = issue,
                                error = t.message ?: t.javaClass.simpleName,
                                writable = false,
                            )
                        }
                    }
                    return
                }
                if (!current(token)) return
                core.ensure(created.cols, created.rows, env.scrollback, replySink)
                _ui.update {
                    it.copy(
                        phase = TerminalPhase.Connecting,
                        info = created,
                        title = created.title.ifBlank { it.title },
                        shellName = created.shell.name.ifBlank { it.shellName },
                        error = null,
                        issue = null,
                        writable = false,
                    )
                }
                state = _ui.value
                ensureRetain()
            }
            var attempt = 0
            while (current(token)) {
                val before = _ui.value
                if (before.info == null) return
                if (before.info.state == "exited" || before.info.state == "failed") {
                    // 恢复的已退出终端：仍 attach 一次以拿回最后屏幕（snapshot），之后只读展示。
                }
                if (before.phase != TerminalPhase.Connecting) {
                    _ui.update { it.copy(phase = TerminalPhase.Connecting, writable = false, issue = null, error = null) }
                }
                val outcome = try {
                    attachOnce(token)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (fatalIssue != null) AttachOutcome.Fatal(fatalIssue, fatalMessage.orEmpty()) else mapOpenError(t)
                }
                if (!current(token)) return
                when (outcome) {
                    AttachOutcome.Exited -> {
                        _ui.update { it.copy(phase = TerminalPhase.Closed, writable = false) }
                        return
                    }
                    AttachOutcome.Ended -> {
                        val info = _ui.value.info
                        if (info == null || info.state != "running") {
                            _ui.update { it.copy(phase = TerminalPhase.Closed, writable = false) }
                            return
                        }
                        attempt++
                        if (!handleTransportFailure(token, attempt, "终端连接已结束")) return
                    }
                    is AttachOutcome.Transport -> {
                        attempt++
                        if (!handleTransportFailure(token, attempt, outcome.message)) return
                    }
                    is AttachOutcome.Fatal -> {
                        _ui.update {
                            it.copy(
                                phase = TerminalPhase.Failed,
                                issue = outcome.issue,
                                error = outcome.message,
                                writable = false,
                            )
                        }
                        return
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (current(token)) {
                _ui.update {
                    it.copy(
                        phase = TerminalPhase.Failed,
                        error = t.message ?: t.javaClass.simpleName,
                        issue = null,
                        writable = false,
                    )
                }
            }
        }
    }

    /** @return true 继续重连循环；false 停止（已进入保持状态等待手动重连，或已退出）。 */
    private suspend fun handleTransportFailure(token: Int, attempt: Int, message: String): Boolean {
        if (!current(token)) return false
        val info = _ui.value.info
        if (info != null && info.state != "running") {
            _ui.update { it.copy(phase = TerminalPhase.Closed, writable = false) }
            return false
        }
        _ui.update { it.copy(phase = TerminalPhase.Disconnected, writable = false, error = null) }
        if (attempt > TERMINAL_MAX_AUTO_RECONNECT) return false
        delay(terminalReconnectDelayMs(attempt))
        return current(token)
    }

    private suspend fun attachOnce(token: Int): AttachOutcome {
        val opened = activity.openTerminalAttach(sessionId, terminalId)
        streamRef = opened
        resetInputForAttachment()
        var expectedSequence = 0L
        try {
            while (current(token)) {
                val issue = fatalIssue
                if (issue != null) return AttachOutcome.Fatal(issue, fatalMessage.orEmpty())
                val event = opened.next(200)
                if (event is DshStreamEvent.Timeout) continue
                if (!current(token)) return AttachOutcome.Ended
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = runCatching { JSONObject(event.valueJson) }.getOrNull()
                            ?: return AttachOutcome.Fatal(TerminalIssue.InvalidOutput, "终端帧不是有效 JSON")
                        when (frame.optString("type")) {
                            "snapshot" -> {
                                val info = frame.optJSONObject("info")?.let { parseTerminalInfo(it) }
                                    ?: return AttachOutcome.Fatal(TerminalIssue.InvalidOutput, "terminal snapshot 缺少 info")
                                val sequence = frame.optLong("sequence", 0L)
                                val screen = frame.optString("screen")
                                val writable = frame.optBoolean("writable", false)
                                val windowObj = frame.optJSONObject("inputWindow")
                                val window = windowObj?.let {
                                    TerminalInputWindow(
                                        maxBytes = it.optInt("maxBytes", 0),
                                        frameOverheadBytes = it.optInt("frameOverheadBytes", 0),
                                    )
                                }
                                expectedSequence = sequence
                                synchronized(inputLock) {
                                    inputWindow = window
                                    nextSequence = 0
                                    pending.clear()
                                    queued.clear()
                                    inputBytes = 0
                                    bufferedBytes = 0
                                    inFlightBytes = 0
                                }
                                _ui.update {
                                    it.copy(
                                        phase = TerminalPhase.Connected,
                                        info = info,
                                        title = info.title.ifBlank { it.title },
                                        shellName = info.shell.name.ifBlank { it.shellName },
                                        writable = writable && info.state == "running",
                                        error = null,
                                        issue = null,
                                        hasScreen = true,
                                        screenEpoch = it.screenEpoch + 1,
                                    )
                                }
                                core.resetWithSnapshot(
                                    info.cols,
                                    info.rows,
                                    (_ui.value.environment ?: TerminalEnvironment.DEFAULT).scrollback,
                                    replySink,
                                    screen.toByteArray(StandardCharsets.UTF_8),
                                )
                                if (info.state == "running") ensureRetain()
                                _renderVersion.update { it + 1 }
                            }
                            "output" -> {
                                val sequence = frame.optLong("sequence", -1L)
                                if (sequence != expectedSequence + 1) {
                                    return AttachOutcome.Fatal(
                                        TerminalIssue.InvalidOutput,
                                        "终端输出序号不连续（期望 ${expectedSequence + 1}，实际 $sequence）",
                                    )
                                }
                                expectedSequence = sequence
                                val data = frame.optString("data")
                                if (data.isNotEmpty()) {
                                    core.appendText(data)
                                    _renderVersion.update { it + 1 }
                                }
                            }
                            "state" -> {
                                val info = frame.optJSONObject("info")?.let { parseTerminalInfo(it) } ?: continue
                                val writable = frame.optBoolean("writable", false)
                                if (info.state != "running") {
                                    synchronized(inputLock) {
                                        while (queued.isNotEmpty()) {
                                            val dropped = queued.removeFirst()
                                            inputBytes = max(0, inputBytes - dropped.inputBytes)
                                            bufferedBytes = max(0, bufferedBytes - dropped.frameBytes)
                                        }
                                    }
                                }
                                _ui.update {
                                    it.copy(
                                        info = info,
                                        title = info.title.ifBlank { it.title },
                                        shellName = info.shell.name.ifBlank { it.shellName },
                                        writable = writable && info.state == "running",
                                    )
                                }
                            }
                            "ack" -> {
                                val sequence = frame.optInt("sequence", -1)
                                val refusal = frame.optString("refusal").takeIf { it.isNotEmpty() }
                                onAck(sequence, refusal)
                            }
                        }
                    }
                    is DshStreamEvent.Error -> {
                        val issue = terminalIssueFromMessage(event.code + " " + event.message)
                        val info = _ui.value.info
                        if (issue == TerminalIssue.MissingTerminal) {
                            return AttachOutcome.Fatal(TerminalIssue.MissingTerminal, event.message.ifBlank { event.code })
                        }
                        if (info != null && info.state != "running") return AttachOutcome.Exited
                        return AttachOutcome.Transport(if (event.message.isNotBlank()) event.message else event.code)
                    }
                    DshStreamEvent.End, DshStreamEvent.Closed -> {
                        val info = _ui.value.info
                        if (info == null || info.state != "running") return AttachOutcome.Exited
                        return AttachOutcome.Ended
                    }
                    DshStreamEvent.Timeout -> Unit
                }
            }
            return AttachOutcome.Ended
        } finally {
            if (streamRef === opened) streamRef = null
            runCatching { opened.shutdown() }
        }
    }

}
