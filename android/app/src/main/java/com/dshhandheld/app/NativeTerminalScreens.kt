package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.TerminalEmulator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/*
 * 右栏终端面板（对齐手机 web 的 sidebar terminal）：
 *  - 顶部终端多 tab（>_ shell 名、关闭 X、+ 新终端、右侧关闭面板）。
 *  - 无终端时显示终端开始页（新建终端卡 + Shell 下拉；可选工作区文件入口）。
 *  - 终端屏幕用 Compose Canvas 绘制 Termux 状态机输出的带色单元格（JetBrains Mono 13sp）。
 *  - 隐藏 BasicTextField 承担 IME 输入；附加键栏提供 Esc/Tab/Ctrl/^C/方向/Home/End/PgUp/PgDn/粘贴；
 *    长按终端也可粘贴。
 *  - 浅/深色跟随 LocalDshPalette.current；不使用旧 DshColors。
 */

private const val TERM_SHELL_PREF_KEY = "terminal_shell_path"
private const val TERM_FONT_SIZE_PREF_KEY = "terminal_font_size_sp"
private const val TERM_INPUT_SENTINEL = " "

private data class TerminalPanelBootstrap(
    val loading: Boolean = true,
    val environment: TerminalEnvironment? = null,
    val environmentError: String? = null,
    val shells: List<TerminalShell> = emptyList(),
    val shellsError: String? = null,
    val retained: List<TerminalInfo> = emptyList(),
    val retainedError: String? = null,
)

private suspend fun loadTerminalPanelBootstrap(activity: NativeClientActivity, sessionId: String): TerminalPanelBootstrap {
    val envResult = runCatching {
        val root = JSONObject(activity.terminalEnvironment(sessionId))
        parseTerminalEnvironment(root)
    }
    val shellsResult = runCatching {
        parseTerminalShells(activity.terminalShells(sessionId))
    }
    val retainedResult = runCatching {
        parseTerminalInfos(activity.terminalList(sessionId))
    }
    return TerminalPanelBootstrap(
        loading = false,
        environment = envResult.getOrNull(),
        environmentError = envResult.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
        shells = shellsResult.getOrDefault(emptyList()),
        shellsError = shellsResult.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
        retained = retainedResult.getOrDefault(emptyList()),
        retainedError = retainedResult.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
    )
}

/** 解析 terminal/watch 帧：Host 每次推完整 WebTerminalInfo 数组（兼容 {items:[...]}）。 */
private fun parseWatchFrame(raw: String): List<TerminalInfo>? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return runCatching {
        if (trimmed.startsWith("[")) parseTerminalInfos(trimmed)
        else {
            val obj = JSONObject(trimmed)
            val arr = obj.optJSONArray("items") ?: obj.optJSONArray("terminals")
            if (arr == null) null else {
                val out = ArrayList<TerminalInfo>(arr.length())
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { parseTerminalInfo(it)?.let { info -> out += info } }
                }
                out
            }
        }
    }.getOrNull()
}

@Composable
internal fun NativeTerminalPanel(
    activity: NativeClientActivity,
    sessionId: String,
    onClose: () -> Unit,
    onOpenFiles: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val prefs = remember { activity.getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE) }
    var fontSizeSp by remember { mutableFloatStateOf(prefs.getFloat(TERM_FONT_SIZE_PREF_KEY, 13f).coerceIn(9f, 22f)) }
    val metrics = remember(density.density, density.fontScale, fontSizeSp) {
        val textPx = with(density) { fontSizeSp.sp.toPx() }
        val padPx = with(density) { 8.dp.toPx() }
        createTerminalMetrics(context, textPx, padPx)
    }
    var rememberedShellPath by remember { mutableStateOf(prefs.getString(TERM_SHELL_PREF_KEY, null)) }
    var bootstrap by remember { mutableStateOf(TerminalPanelBootstrap()) }
    var loadNonce by remember { mutableIntStateOf(0) }
    val tabs = remember { mutableStateListOf<TerminalEngine>() }
    var activeId by remember { mutableStateOf<String?>(null) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    var shellMenuOpen by remember { mutableStateOf(false) }
    var shellMenuLoading by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<TerminalEngine?>(null) }
    var closingIds by remember { mutableStateOf(setOf<String>()) }
    var locallyClosedIds by remember { mutableStateOf(setOf<String>()) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var fieldValue by remember { mutableStateOf(TextFieldValue(TERM_INPUT_SENTINEL, TextRange(TERM_INPUT_SENTINEL.length))) }
    // 隐藏输入框保留哨兵 + 已接收文本的缓冲：每次只发送与上一缓冲的差异，避免输入法/ADB 连续键入时重置竞态导致前缀重复。
    var committedInput by remember { mutableStateOf(TERM_INPUT_SENTINEL) }
    var keyboardRequest by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    val tabScroll = rememberScrollState()
    var contentHeightPx by remember { mutableStateOf(0) }

    LaunchedEffect(sessionId, loadNonce) {
        bootstrap = bootstrap.copy(loading = true)
        val loaded = withContext(Dispatchers.IO) { loadTerminalPanelBootstrap(activity, sessionId) }
        bootstrap = loaded
    }

    // 恢复 Host 上仍保留的终端（web 的 terminal/list → 重新打开 tab + attach 拿 snapshot）
    LaunchedEffect(bootstrap.loading, bootstrap.retained) {
        if (bootstrap.loading) return@LaunchedEffect
        val existing = tabs.map { it.terminalId }.toSet()
        var firstAdded: TerminalEngine? = null
        for (info in bootstrap.retained) {
            if (info.id in existing) continue
            val engine = TerminalEngine(
                activity = activity,
                sessionId = sessionId,
                terminalId = info.id,
                shellPath = info.shell.path.takeIf { it.isNotBlank() },
                shellName = info.shellName,
                initialInfo = info,
                initialEnvironment = bootstrap.environment,
            )
            tabs.add(engine)
            if (firstAdded == null) firstAdded = engine
            engine.start()
        }
        if (activeId == null || tabs.none { it.terminalId == activeId }) {
            activeId = firstAdded?.terminalId ?: tabs.firstOrNull()?.terminalId
        }
    }

    // terminal/watch：Host 端终端集合变化（外部关闭/改名/退出/新建）时同步当前 tabs；只做辅助同步，失败退避重试。
    LaunchedEffect(sessionId, activity.clientGeneration, bootstrap.loading) {
        if (bootstrap.loading) return@LaunchedEffect
        var seen: Set<String>? = null
        var attempt = 0
        while (isActive) {
            var stream: DshStream? = null
            try {
                stream = withContext(Dispatchers.IO) {
                    activity.openTerminalWatch(sessionId)
                }
                while (isActive) {
                    val event = withContext(Dispatchers.IO) { stream.next(500) }
                    if (event is DshStreamEvent.Timeout) continue
                    when (event) {
                        is DshStreamEvent.Item -> {
                            val infos = parseWatchFrame(event.valueJson) ?: continue
                            val ids = infos.map { it.id }.toSet()
                            for (info in infos) {
                                tabs.firstOrNull { it.terminalId == info.id }?.applyHostInfo(info)
                            }
                            val previous = seen
                            if (previous != null) {
                                for (engine in tabs.toList()) {
                                    if (engine.terminalId in previous && engine.terminalId !in ids && engine.terminalId !in closingIds) {
                                        runCatching { engine.markMissingFromWatch() }
                                    }
                                }
                            }
                            // 外部（Web/Agent）新建终端：watch 画面出现但本地没有 tab 时自动恢复 tab 并切换过去。
                            locallyClosedIds = locallyClosedIds.intersect(ids)
                            val externalNewIds = terminalWatchAutoOpenIds(
                                previousIds = previous,
                                currentIds = ids,
                                openTabIds = tabs.map { it.terminalId }.toSet(),
                                excludedIds = locallyClosedIds + closingIds,
                            )
                            for (newId in externalNewIds) {
                                val info = infos.firstOrNull { it.id == newId } ?: continue
                                val engine = TerminalEngine(
                                    activity = activity,
                                    sessionId = sessionId,
                                    terminalId = info.id,
                                    shellPath = info.shell.path.takeIf { it.isNotBlank() },
                                    shellName = info.shellName,
                                    initialInfo = info,
                                    initialEnvironment = bootstrap.environment,
                                )
                                tabs.add(engine)
                                activeId = engine.terminalId
                                engine.start()
                            }
                            seen = ids
                            attempt = 0
                        }
                        is DshStreamEvent.Error -> break
                        DshStreamEvent.End, DshStreamEvent.Closed -> break
                        DshStreamEvent.Timeout -> Unit
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // watch 仅用于同步；失败不影响终端使用。
            } finally {
                runCatching { stream?.shutdown() }
            }
            if (!isActive) break
            attempt++
            if (attempt > TERMINAL_WATCH_MAX_RETRIES) break
            delay(terminalWatchRetryDelayMs(attempt))
        }
    }

    LaunchedEffect(tabs.size, activeId) {
        if (activeId != null && tabs.none { it.terminalId == activeId }) activeId = tabs.firstOrNull()?.terminalId
    }
    LaunchedEffect(tabs.size) {
        if (tabs.isNotEmpty()) runCatching { tabScroll.animateScrollTo(tabScroll.maxValue) }
    }

    DisposableEffect(Unit) {
        onDispose {
            // 面板离开组合：断开 attach 流但不关闭 Host 进程；下次打开靠 terminal/list 恢复。
            tabs.forEach { runCatching { it.detach() } }
        }
    }

    BackHandler(enabled = shellMenuOpen || renameTarget != null) {
        if (shellMenuOpen) shellMenuOpen = false
        else renameTarget = null
    }

    // 输入缓冲在空闲后压缩回哨兵，避免长会话中隐藏输入框无界增长；只在无 IME 组合时压缩。
    LaunchedEffect(committedInput) {
        if (committedInput == TERM_INPUT_SENTINEL) return@LaunchedEffect
        delay(1_500)
        if (fieldValue.composition == null && committedInput != TERM_INPUT_SENTINEL) {
            committedInput = TERM_INPUT_SENTINEL
            fieldValue = TextFieldValue(TERM_INPUT_SENTINEL, TextRange(TERM_INPUT_SENTINEL.length))
        }
    }

    LaunchedEffect(keyboardRequest) {
        if (keyboardRequest <= 0) return@LaunchedEffect
        // 先让隐藏输入框拿到焦点，再显式弹软键盘（仅 requestFocus 在部分 ROM 上不会弹键盘）。
        delay(40)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    val activeEngine = tabs.firstOrNull { it.terminalId == activeId }
    val env = bootstrap.environment
    val shellsAvailable = bootstrap.shells.isNotEmpty() || bootstrap.shellsError != null
    val canCreate = env != null && shellsAvailable && !(bootstrap.shells.isEmpty() && bootstrap.shellsError == null)
    val defaultShellPath: String? = bootstrap.shells.firstOrNull { it.path == rememberedShellPath }?.path
        ?: bootstrap.shells.firstOrNull()?.path

    fun resetHiddenField() {
        committedInput = TERM_INPUT_SENTINEL
        fieldValue = TextFieldValue(TERM_INPUT_SENTINEL, TextRange(TERM_INPUT_SENTINEL.length))
    }

    fun requestKeyboard() {
        keyboardRequest++
    }

    fun arrowSequence(letter: String): String =
        if (activeEngine?.cursorKeysApplicationMode() == true) "\u001bO$letter" else "\u001b[$letter"

    fun sendRaw(text: String) {
        val engine = activeEngine ?: return
        ctrlArmed = false
        altArmed = false
        engine.write(text, typed = true)
        // 方向键/功能键等直接写到终端后清空隐藏缓冲，避免下一条软键盘输入的差异基线错位。
        resetHiddenField()
    }

    fun sendTyped(rawText: String) {
        val engine = activeEngine ?: return
        if (rawText.isEmpty()) return
        var text = rawText
        if (ctrlArmed) {
            ctrlArmed = false
            if (text.length == 1) {
                val c = text[0]
                val upper = c.uppercaseChar()
                val mapped: String? = when {
                    upper in 'A'..'Z' -> ((upper.code - 'A'.code + 1).toChar()).toString()
                    c == '@' -> "\u0000"
                    c == '[' -> "\u001b"
                    c == '\\' -> "\u001c"
                    c == ']' -> "\u001d"
                    c == '^' -> "\u001e"
                    c == '_' -> "\u001f"
                    c == '?' -> "\u007f"
                    else -> null
                }
                if (mapped != null) text = mapped
            }
        }
        if (altArmed) {
            altArmed = false
            text = "\u001b$text"
        }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val parts = normalized.split('\n')
        for ((index, part) in parts.withIndex()) {
            if (part.isNotEmpty()) engine.write(part, typed = true)
            if (index < parts.lastIndex) engine.write("\r", typed = true)
        }
    }

    fun pasteFromClipboard() {
        val engine = activeEngine ?: return
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = manager.primaryClip ?: return
        if (clip.itemCount <= 0) return
        val raw = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        if (raw.isEmpty()) return
        engine.paste(raw)
        resetHiddenField()
    }

    fun gridFromContent(): Pair<Int, Int> {
        val maxCols = env?.maxCols ?: TerminalEnvironment.DEFAULT.maxCols
        val maxRows = env?.maxRows ?: TerminalEnvironment.DEFAULT.maxRows
        val keyBarPx = with(density) { 44.dp.toPx() }.toInt()
        val width = contentSize.width
        val height = (contentSize.height - keyBarPx).coerceAtLeast(0)
        return computeTerminalGrid(width, height, metrics, maxCols, maxRows)
    }

    fun createTerminal(shellPath: String?) {
        if (!canCreate) return
        val id = UUID.randomUUID().toString()
        val grid = gridFromContent()
        val effectivePath = shellPath ?: defaultShellPath
        val shellName = bootstrap.shells.firstOrNull { it.path == effectivePath }?.name?.ifBlank { null }
            ?: effectivePath?.substringAfterLast('/')?.ifBlank { null }
            ?: "bash"
        val engine = TerminalEngine(
            activity = activity,
            sessionId = sessionId,
            terminalId = id,
            shellPath = effectivePath,
            shellName = shellName,
            initialInfo = null,
            initialEnvironment = env,
            initialCols = grid.first,
            initialRows = grid.second,
        )
        tabs.add(engine)
        activeId = id
        ctrlArmed = false
        altArmed = false
        resetHiddenField()
        engine.start()
        if (!effectivePath.isNullOrBlank()) {
            rememberedShellPath = effectivePath
            prefs.edit().putString(TERM_SHELL_PREF_KEY, effectivePath).apply()
        }
    }

    fun chooseShellAndCreate(path: String?) {
        if (!canCreate) return
        if (!path.isNullOrBlank()) {
            rememberedShellPath = path
            prefs.edit().putString(TERM_SHELL_PREF_KEY, path).apply()
        }
        shellMenuOpen = false
        createTerminal(path)
    }

    fun closeTab(engine: TerminalEngine) {
        if (engine.terminalId in closingIds) return
        closingIds = closingIds + engine.terminalId
        scope.launch {
            val error = try {
                engine.closeForTab()
            } catch (t: Throwable) {
                t.message ?: t.javaClass.simpleName
            }
            closingIds = closingIds - engine.terminalId
            if (error == null) {
                locallyClosedIds = locallyClosedIds + engine.terminalId
                val index = tabs.indexOfFirst { it.terminalId == engine.terminalId }
                val wasActive = activeId == engine.terminalId
                tabs.remove(engine)
                if (wasActive) {
                    activeId = if (tabs.isEmpty()) null else tabs[index.coerceIn(0, tabs.size - 1)].terminalId
                }
                ctrlArmed = false
                altArmed = false
                resetHiddenField()
            }
        }
    }

    fun reloadShells() {
        if (shellMenuLoading) return
        shellMenuLoading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { parseTerminalShells(activity.terminalShells(sessionId)) }
            }
            shellMenuLoading = false
            bootstrap = if (result.isSuccess) {
                bootstrap.copy(shells = result.getOrDefault(emptyList()), shellsError = null)
            } else {
                bootstrap.copy(shellsError = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName })
            }
        }
    }

    fun onHiddenFieldChange(tv: TextFieldValue) {
        val engine = activeEngine
        if (tv.composition != null) {
            // IME 组合中：只更新隐藏输入框，不发送/不改提交基线；提交后再做差异比较。
            fieldValue = tv
            return
        }
        if (engine == null) {
            fieldValue = tv
            return
        }
        // 追加 / IME 退格 / 输入法纠错替换统一走差异计算；DEL 按码点计数，哨兵处理见 terminalInputAction。
        val action = terminalInputAction(committedInput, tv.text, TERM_INPUT_SENTINEL)
        repeat(action.deletions) { engine.write("\u007f", typed = true) }
        if (action.text.isNotEmpty()) sendTyped(action.text)
        if (action.text.any { it == '\n' || it == '\r' }) {
            // IME 回车提交后压缩回哨兵；下一行输入从干净缓冲开始。
            resetHiddenField()
        } else {
            committedInput = action.nextBuffer
            fieldValue = if (action.resetField) {
                TextFieldValue(action.nextBuffer, TextRange(action.nextBuffer.length))
            } else {
                tv
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            TerminalTopBar(
                tabs = tabs,
                activeId = activeId,
                closingIds = closingIds,
                tabScroll = tabScroll,
                canCreate = canCreate,
                onSelect = { engine -> activeId = engine.terminalId; ctrlArmed = false; altArmed = false; resetHiddenField() },
                onCloseTab = { engine -> closeTab(engine) },
                onRenameTab = { engine -> renameTarget = engine },
                onAdd = { if (canCreate) createTerminal(defaultShellPath) else shellMenuOpen = true },
                onAddLongPress = { if (canCreate) shellMenuOpen = true },
                onClosePanel = onClose,
                onOpenFiles = onOpenFiles,
            )
            Box(
                Modifier.fillMaxWidth().weight(1f).onSizeChanged { size ->
                    contentSize = size
                    contentHeightPx = size.height
                },
            ) {
                val engine = activeEngine
                if (engine != null) {
                    val ui by engine.ui.collectAsState()
                    key(engine.terminalId) {
                        TerminalTabBody(
                            engine = engine,
                            ui = ui,
                            metrics = metrics,
                            ctrlArmed = ctrlArmed,
                            onToggleCtrl = { ctrlArmed = !ctrlArmed },
                            altArmed = altArmed,
                            onToggleAlt = { altArmed = !altArmed },
                            onFontZoom = { zoom ->
                                val next = (fontSizeSp * zoom).coerceIn(9f, 22f)
                                if (abs(next - fontSizeSp) > 0.05f) {
                                    fontSizeSp = next
                                    prefs.edit().putFloat(TERM_FONT_SIZE_PREF_KEY, next).apply()
                                }
                            },
                            onRequestKeyboard = { requestKeyboard() },
                            onSendRaw = { text -> sendRaw(text) },
                            onPaste = { pasteFromClipboard() },
                            onNewTerminal = { createTerminal(defaultShellPath) },
                            newTerminalEnabled = canCreate,
                            onCloseTab = { closeTab(engine) },
                        )
                    }
                } else {
                    TerminalStartPage(
                        bootstrap = bootstrap,
                        canCreate = canCreate,
                        onNewDefault = { createTerminal(defaultShellPath) },
                        onOpenShellMenu = { shellMenuOpen = true },
                        onOpenFiles = onOpenFiles,
                        onRetry = { loadNonce++ },
                        onRetryShells = { reloadShells() },
                        onClosePanel = onClose,
                    )
                }

                // 隐藏输入框：承接 IME 文本/组合输入与硬件按键；点击终端后请求焦点并弹键盘。
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { tv -> onHiddenFieldChange(tv) },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(1.dp)
                        .alpha(0f)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val engine = activeEngine ?: return@onPreviewKeyEvent false
                            val state = engine.ui.value
                            if (state.phase != TerminalPhase.Connected || !state.writable || state.info?.state != "running") return@onPreviewKeyEvent false
                            val app = engine.cursorKeysApplicationMode()
                            when (event.key) {
                                Key.Enter -> { sendRaw("\r"); true }
                                Key.Backspace -> { sendRaw("\u007f"); true }
                                Key.Tab -> { sendRaw("\t"); true }
                                Key.Escape -> { sendRaw("\u001b"); true }
                                Key.DirectionUp -> { sendRaw(if (app) "\u001bOA" else "\u001b[A"); true }
                                Key.DirectionDown -> { sendRaw(if (app) "\u001bOB" else "\u001b[B"); true }
                                Key.DirectionRight -> { sendRaw(if (app) "\u001bOC" else "\u001b[C"); true }
                                Key.DirectionLeft -> { sendRaw(if (app) "\u001bOD" else "\u001b[D"); true }
                                Key.MoveHome -> { sendRaw(if (app) "\u001bOH" else "\u001b[H"); true }
                                Key.MoveEnd -> { sendRaw(if (app) "\u001bOF" else "\u001b[F"); true }
                                Key.PageUp -> { sendRaw("\u001b[5~"); true }
                                Key.PageDown -> { sendRaw("\u001b[6~"); true }
                                else -> {
                                    val cp = event.utf16CodePoint
                                    if (event.isCtrlPressed) {
                                        if (cp in 0..127) {
                                            val c = cp.toChar().uppercaseChar()
                                            if (c in 'A'..'Z') {
                                                sendRaw(((c.code - 'A'.code + 1).toChar()).toString())
                                                return@onPreviewKeyEvent true
                                            }
                                        }
                                    }
                                    if (event.isAltPressed && cp in 1..127) {
                                        sendRaw("\u001b" + cp.toChar())
                                        return@onPreviewKeyEvent true
                                    }
                                    false
                                }
                            }
                        },
                    textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                    cursorBrush = SolidColor(Color.Transparent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Default,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { sendRaw("\r") },
                        onGo = { sendRaw("\r") },
                        onSend = { sendRaw("\r") },
                        onNext = { sendRaw("\r") },
                    ),
                    singleLine = false,
                    maxLines = 4,
                    decorationBox = { inner -> inner() },
                )
            }
        }

        if (shellMenuOpen) {
            TerminalShellPickerOverlay(
                shells = bootstrap.shells,
                selectedPath = rememberedShellPath,
                loading = shellMenuLoading || bootstrap.loading,
                error = bootstrap.shellsError,
                onSelect = { path -> chooseShellAndCreate(path) },
                onRetry = { reloadShells() },
                onDismiss = { shellMenuOpen = false },
            )
        }
        renameTarget?.let { engine ->
            TerminalRenameOverlay(
                activity = activity,
                sessionId = sessionId,
                engine = engine,
                onDismiss = { renameTarget = null },
            )
        }
    }
}

// ── 顶部 tab strip ───────────────────────────────────────────────────────

@Composable
private fun TerminalTopBar(
    tabs: List<TerminalEngine>,
    activeId: String?,
    closingIds: Set<String>,
    tabScroll: androidx.compose.foundation.ScrollState,
    canCreate: Boolean,
    onSelect: (TerminalEngine) -> Unit,
    onCloseTab: (TerminalEngine) -> Unit,
    onRenameTab: (TerminalEngine) -> Unit,
    onAdd: () -> Unit,
    onAddLongPress: () -> Unit,
    onClosePanel: () -> Unit,
    onOpenFiles: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().background(p.bgBase)) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenFiles != null) {
                // 对齐 Termux/web 终端 strip：左侧常驻「文件」入口。
                Row(
                    Modifier.height(44.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenFiles).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.lucide_ic_folder),
                        contentDescription = "工作区文件",
                        tint = p.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("文件", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(2.dp))
            }
            if (tabs.isEmpty()) {
                Row(Modifier.weight(1f).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textSecondary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("终端", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            } else {
                Row(
                    Modifier.weight(1f).horizontalScroll(tabScroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tabs.forEach { engine ->
                        val ui by engine.ui.collectAsState()
                        key(engine.terminalId) {
                            TerminalTabItem(
                                engine = engine,
                                ui = ui,
                                active = engine.terminalId == activeId,
                                closing = engine.terminalId in closingIds,
                                onSelect = { onSelect(engine) },
                                onClose = { onCloseTab(engine) },
                                onRename = { onRenameTab(engine) },
                            )
                        }
                    }
                }
            }
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                    .pointerInput(canCreate) {
                        detectTapGestures(
                            onTap = { onAdd() },
                            onLongPress = { onAddLongPress() },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.lucide_ic_plus),
                    contentDescription = "新建终端",
                    tint = if (canCreate) p.textSecondary else p.textCaption,
                    modifier = Modifier.size(18.dp),
                )
            }
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClosePanel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.lucide_ic_x),
                    contentDescription = "关闭终端面板",
                    tint = p.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
    }
}

@Composable
private fun TerminalTabItem(
    engine: TerminalEngine,
    ui: TerminalUiState,
    active: Boolean,
    closing: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onRename: () -> Unit,
) {
    val p = LocalDshPalette.current
    val title = terminalTabTitle(ui)
    Row(
        Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (active) p.selector else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.height(44.dp)
                .pointerInput(engine.terminalId) {
                    detectTapGestures(
                        onTap = { onSelect() },
                        onLongPress = { onRename() },
                    )
                }
                .padding(start = 10.dp, end = if (active) 2.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.lucide_ic_terminal),
                contentDescription = null,
                tint = if (active) p.textSecondary else p.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                title,
                color = if (active) p.textPrimary else p.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 132.dp),
            )
            if (ui.info?.origin == "agent") {
                Spacer(Modifier.width(5.dp))
                Box(
                    Modifier.size(6.dp).clip(RoundedCornerShape(50))
                        .background(if (ui.info?.control == "agent") p.accent else p.textTertiary),
                )
            }
            if (closing) {
                Spacer(Modifier.width(6.dp))
                CircularProgressIndicator(color = p.textTertiary, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            }
        }
        if (active && !closing) {
            Box(
                Modifier.width(36.dp).height(44.dp).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.lucide_ic_x),
                    contentDescription = "关闭终端",
                    tint = p.textTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

// ── 开始页（无终端 / 加载 / 环境失败）────────────────────────────────────

@Composable
private fun TerminalStartPage(
    bootstrap: TerminalPanelBootstrap,
    canCreate: Boolean,
    onNewDefault: () -> Unit,
    onOpenShellMenu: () -> Unit,
    onOpenFiles: (() -> Unit)?,
    onRetry: () -> Unit,
    onRetryShells: () -> Unit,
    onClosePanel: () -> Unit,
) {
    val p = LocalDshPalette.current
    val envError = bootstrap.environmentError
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bootstrap.loading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    Text("正在读取终端环境…", color = p.textTertiary, fontSize = 13.sp)
                }
            }
            envError != null && bootstrap.retained.isEmpty() -> {
                Column(
                    Modifier.widthIn(max = 400.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textDimmed, modifier = Modifier.size(42.dp))
                    Text("读取终端环境失败", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(envError, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TermPillButton("重试", onClick = onRetry, primary = true)
                        TermPillButton("关闭", onClick = onClosePanel)
                    }
                }
            }
            else -> {
                Column(
                    Modifier.fillMaxWidth().widthIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(p.selector),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textSecondary, modifier = Modifier.size(26.dp))
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    // 「新建终端」卡：主体点击用默认/记忆的 Shell 创建；右侧 chevron 打开 Shell 下拉。
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                            .border(1.dp, p.borderL2, RoundedCornerShape(20.dp)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f)
                                .clickable(enabled = canCreate, onClick = onNewDefault)
                                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.lucide_ic_terminal),
                                null,
                                tint = if (canCreate) p.textSecondary else p.textCaption,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    "新建终端",
                                    color = if (canCreate) p.textPrimary else p.textTertiary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 20.sp,
                                )
                                val subtitle = when {
                                    bootstrap.shells.isEmpty() && bootstrap.shellsError == null -> "没有可用的 Shell"
                                    envError != null -> "在会话工作区运行命令"
                                    bootstrap.shellsError != null -> "在会话工作区运行命令"
                                    else -> "在会话工作区运行命令"
                                }
                                Text(subtitle, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                        Box(
                            Modifier.size(44.dp).clickable(enabled = true, onClick = onOpenShellMenu),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.lucide_ic_chevron_down),
                                contentDescription = "选择 Shell",
                                tint = p.textTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if (bootstrap.shellsError != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "读取 Shell 列表失败，将使用默认 Shell",
                                color = p.textTertiary,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "重试",
                                color = p.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable(onClick = onRetryShells).padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (onOpenFiles != null) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                                .border(1.dp, p.borderL2, RoundedCornerShape(20.dp))
                                .clickable(onClick = onOpenFiles)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(R.drawable.lucide_ic_folder_open), null, tint = p.textSecondary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("工作区文件", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp)
                                Text("浏览会话工作区的文件", color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                    if (!canCreate && bootstrap.shells.isEmpty() && bootstrap.shellsError == null) {
                        Text(
                            "没有可用的 Shell，请确认 Host 的终端执行环境已就绪。",
                            color = p.textTertiary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// ── 终端 tab 主体（状态条 + 画布 + 附加键栏）──────────────────────────────

@Composable
private fun TerminalTabBody(
    engine: TerminalEngine,
    ui: TerminalUiState,
    metrics: TerminalMetrics,
    ctrlArmed: Boolean,
    onToggleCtrl: () -> Unit,
    altArmed: Boolean,
    onToggleAlt: () -> Unit,
    onFontZoom: (Float) -> Unit,
    onRequestKeyboard: () -> Unit,
    onSendRaw: (String) -> Unit,
    onPaste: () -> Unit,
    onNewTerminal: () -> Unit,
    newTerminalEnabled: Boolean,
    onCloseTab: () -> Unit,
) {
    val p = LocalDshPalette.current
    val info = ui.info
    val missing = ui.issue == TerminalIssue.MissingTerminal
    val status = terminalStatus(ui)
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var scroll by remember(engine.terminalId) { mutableIntStateOf(0) }
    var selection by remember(engine.terminalId) { mutableStateOf<TerminalSelection?>(null) }
    var selectionBase by remember(engine.terminalId) { mutableStateOf<TerminalSelection?>(null) }
    var selectionVersion by remember(engine.terminalId) { mutableIntStateOf(-1) }
    var copyHint by remember(engine.terminalId) { mutableStateOf<String?>(null) }
    var findOpen by remember(engine.terminalId) { mutableStateOf(false) }
    var findQuery by remember(engine.terminalId) { mutableStateOf("") }
    var findCaseSensitive by remember(engine.terminalId) { mutableStateOf(false) }
    var findCursor by remember(engine.terminalId) { mutableIntStateOf(0) }
    val findFocusRequester = remember(engine.terminalId) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(findOpen) {
        if (findOpen) {
            runCatching { findFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }
    var flingJob by remember(engine.terminalId) { mutableStateOf<Job?>(null) }
    var handBackBusy by remember(engine.terminalId) { mutableStateOf(false) }
    var handBackConfirm by remember(engine.terminalId) { mutableStateOf(false) }
    var handBackError by remember(engine.terminalId) { mutableStateOf<String?>(null) }
    val renderVersion by engine.renderVersion.collectAsState()
    val findMatches = remember(findQuery, findCaseSensitive, renderVersion, ui.screenEpoch, findOpen, engine.terminalId) {
        if (!findOpen || findQuery.isBlank()) emptyList()
        else terminalFindMatches(engine.transcriptLines(), findQuery, ignoreCase = !findCaseSensitive)
    }
    LaunchedEffect(findQuery, findCaseSensitive, findOpen) { findCursor = 0 }
    var gridSize by remember(engine.terminalId) { mutableStateOf(IntSize.Zero) }
    val renderPalette = remember(p.dark) {
        TerminalRenderPalette(
            defaultFg = p.textPrimary.toArgb(),
            defaultBg = p.bgBase.toArgb(),
            cursor = p.textPrimary.toArgb(),
            ansi = XTERM_ANSI_16,
        )
    }
    val env = ui.environment ?: TerminalEnvironment.DEFAULT
    val grid = remember(gridSize, metrics, env.maxCols, env.maxRows) {
        computeTerminalGrid(gridSize.width, gridSize.height, metrics, env.maxCols, env.maxRows)
    }
    LaunchedEffect(ui.screenEpoch) { scroll = 0; selection = null; selectionBase = null }
    LaunchedEffect(ui.phase) { if (ui.phase != TerminalPhase.Connected) { scroll = 0; selection = null; selectionBase = null } }
    LaunchedEffect(renderVersion) {
        if (selection != null && selectionVersion >= 0 && renderVersion != selectionVersion) {
            selection = null
            selectionBase = null
        }
    }
    LaunchedEffect(copyHint) {
        if (copyHint != null) {
            delay(1500)
            copyHint = null
        }
    }
    LaunchedEffect(grid, ui.phase, ui.writable) {
        if (ui.phase == TerminalPhase.Connected && ui.writable && grid.first >= 2 && grid.second >= 1) {
            delay(120)
            engine.fit(grid.first, grid.second)
        }
    }

    fun requestHandBack(confirmed: Boolean) {
        if (handBackBusy) return
        handBackBusy = true
        handBackError = null
        scope.launch {
            val result = engine.handBack(confirmed)
            handBackBusy = false
            when (result) {
                is TerminalHandBackResult.Outcome -> when (result.outcome) {
                    "needs-confirmation" -> handBackConfirm = true
                    "returned" -> {
                        handBackConfirm = false
                        handBackError = null
                    }
                    "unavailable" -> {
                        handBackConfirm = false
                        handBackError = "此终端当前无法交还给 Agent（可能已退出、不是 Agent 打开的或 Agent 已放弃）。"
                    }
                    else -> {
                        handBackConfirm = false
                        handBackError = "未知的交还结果：" + result.outcome
                    }
                }
                is TerminalHandBackResult.Failure -> {
                    handBackConfirm = false
                    handBackError = result.message
                }
            }
        }
    }

    fun beginSelection(row: Int, col: Int) {
        // Termux 式：长按先选中整个词（空白/符号格只选单格），随后拖动扩展。
        val word = engine.snapshot(renderPalette, scroll).wordSelectionAt(row, col)
        selection = word
        selectionBase = word
        selectionVersion = renderVersion
        copyHint = null
    }

    fun extendSelection(row: Int, col: Int) {
        val base = selectionBase ?: run {
            val word = engine.snapshot(renderPalette, scroll).wordSelectionAt(row, col)
            selectionBase = word
            selectionVersion = renderVersion
            word
        }
        val pointer = TerminalCellPos(row, col)
        fun before(a: TerminalCellPos, b: TerminalCellPos): Boolean =
            a.row < b.row || (a.row == b.row && a.col < b.col)
        selection = when {
            // 向左拖：固定词尾为终点，把起点挪到手指；向右拖：固定词头为起点。
            before(pointer, base.anchor) -> TerminalSelection(base.focus, pointer)
            before(base.focus, pointer) -> TerminalSelection(base.anchor, pointer)
            else -> base
        }
    }

    fun copySelection(sel: TerminalSelection) {
        val snapshot = engine.snapshot(renderPalette, scroll)
        val text = snapshot.selectedText(sel)
        if (text.isEmpty()) {
            selection = null
            copyHint = "未选中文本"
            return
        }
        val copied = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("DSH 终端", text))
            true
        }.getOrDefault(false)
        selection = null
        selectionBase = null
        copyHint = if (copied) "已复制 ${text.length} 个字符" else "复制失败"
    }

    fun jumpToFind(index: Int) {
        if (findMatches.isEmpty()) return
        val size = findMatches.size
        val next = ((index % size) + size) % size
        findCursor = next
        val match = findMatches[next]
        scroll = engine.scrollOffsetForTranscriptLine(match.lineIndex)
        selection = null
        selectionBase = null
        copyHint = "第 " + (next + 1) + "/" + size + " 处 · 行 " + (match.lineIndex + 1)
    }

    fun copyFindLine() {
        if (findMatches.isEmpty()) return
        val match = findMatches[findCursor.coerceIn(0, findMatches.lastIndex)]
        val copied = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("DSH 终端", match.line))
            true
        }.getOrDefault(false)
        copyHint = if (copied) "已复制第 " + (match.lineIndex + 1) + " 行 " + match.line.length + " 个字符" else "复制失败"
    }

    fun copyAllHistory() {
        val text = engine.transcriptText()
        if (text.isEmpty()) {
            copyHint = "没有可复制的终端记录"
            return
        }
        val copied = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("DSH 终端历史", text))
            true
        }.getOrDefault(false)
        selection = null
        selectionBase = null
        copyHint = if (copied) "已复制 ${text.length} 个字符" else "复制失败"
    }

    // Termux 式惯性滚动：手指抬起后按速度衰减，遇边界停止；任何新拖动/选区会取消它。
    fun flingScroll(velocityY: Float) {
        if (abs(velocityY) < 450f || engine.maxScroll() <= 0) return
        selection = null
        selectionBase = null
        flingJob?.cancel()
        flingJob = scope.launch {
            var velocity = velocityY
            var remainder = 0f
            var last = SystemClock.uptimeMillis()
            while (isActive && abs(velocity) > 80f) {
                delay(16)
                val now = SystemClock.uptimeMillis()
                val dt = ((now - last).coerceAtLeast(1L) / 1000f).coerceIn(0.001f, 0.05f)
                last = now
                remainder += velocity * dt
                velocity *= exp(-4.2f * dt)
                val lines = (remainder / metrics.lineHeightPx).toInt()
                if (lines != 0) {
                    remainder -= lines * metrics.lineHeightPx
                    val next = (scroll + lines).coerceIn(0, engine.maxScroll())
                    if (next == scroll) break
                    scroll = next
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!missing && info != null && status != null) {
            TerminalStatusStrip(
                status = status,
                onTakeControl = { engine.reconnect() },
                onReconnect = { engine.reconnect() },
                onRetry = { engine.retry() },
                onNewTerminal = onNewTerminal,
                newTerminalEnabled = newTerminalEnabled,
            )
        }
        if (!missing && info != null) {
            terminalAgentNotice(info, ui.phase)?.let { notice ->
                TerminalAgentBar(
                    notice = notice,
                    busy = handBackBusy,
                    error = handBackError,
                    onHandBack = { requestHandBack(false) },
                )
            }
        }
        when {
            missing -> {
                TerminalEmptyState(
                    message = terminalIssueMessage(TerminalIssue.MissingTerminal),
                    primaryLabel = "新建终端",
                    primaryEnabled = newTerminalEnabled,
                    onPrimary = onNewTerminal,
                    secondaryLabel = "关闭标签",
                    onSecondary = onCloseTab,
                )
            }
            info == null && (ui.phase == TerminalPhase.Failed || ui.issue != null) -> {
                val raw = ui.issue?.let { terminalIssueMessage(it) } ?: ui.error?.trim().orEmpty()
                val message = when {
                    raw.isEmpty() -> "不可用"
                    raw.startsWith("关闭失败：") || ui.issue != null -> raw
                    else -> "终端错误：$raw"
                }
                TerminalEmptyState(
                    message = message,
                    primaryLabel = "重试",
                    primaryEnabled = true,
                    onPrimary = { engine.retry() },
                    secondaryLabel = "新建终端",
                    secondaryEnabled = newTerminalEnabled,
                    onSecondary = onNewTerminal,
                    tertiaryLabel = "关闭标签",
                    onTertiary = onCloseTab,
                )
            }
            info == null -> {
                val text = when (ui.phase) {
                    TerminalPhase.Creating -> "正在启动…"
                    TerminalPhase.Connecting -> "正在连接…"
                    else -> "正在读取终端环境…"
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        Text(text, color = p.textTertiary, fontSize = 13.sp)
                    }
                }
            }
            else -> {
                Box(
                    Modifier.fillMaxWidth().weight(1f).background(p.bgBase)
                        .onSizeChanged { size -> gridSize = size },
                ) {
                    TerminalSurface(
                        engine = engine,
                        ui = ui,
                        metrics = metrics,
                        palette = renderPalette,
                        scroll = scroll,
                        selection = selection,
                        onTapTerminal = {
                            if (selection != null) {
                                selection = null
                                selectionBase = null
                            } else onRequestKeyboard()
                        },
                        onSelectionStart = { row, col -> beginSelection(row, col) },
                        onSelectionExtend = { row, col -> extendSelection(row, col) },
                        onSelectionHandleDrag = { handle, row, col ->
                            val current = selection
                            if (current != null) {
                                val pointer = TerminalCellPos(row, col)
                                selection = if (handle == TerminalSelectionHandle.Anchor) {
                                    TerminalSelection(pointer, current.focus)
                                } else {
                                    TerminalSelection(current.anchor, pointer)
                                }
                                selectionBase = null
                                selectionVersion = renderVersion
                                copyHint = null
                            }
                        },
                        onScrollByLines = { delta ->
                            if (delta != 0) {
                                flingJob?.cancel()
                                flingJob = null
                                selection = null
                                selectionBase = null
                            }
                            scroll = (scroll + delta).coerceIn(0, engine.maxScroll())
                        },
                        onFling = { velocity -> flingScroll(velocity) },
                        onFontZoom = onFontZoom,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (selection == null && !findOpen) {
                        MobIconButton(
                            iconRes = R.drawable.lucide_ic_search,
                            contentDescription = "查找终端文本",
                            onClick = { findOpen = true },
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                            tint = p.textSecondary,
                            background = p.layer2,
                            size = 30.dp,
                            iconSize = 15.dp,
                        )
                    }
                    if (selection == null && findOpen) {
                        Row(
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 8.dp, end = 8.dp)
                                .widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(p.layer2).border(1.dp, p.borderL3, RoundedCornerShape(12.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MobTextField(
                                value = findQuery,
                                onValueChange = { findQuery = it },
                                placeholder = "查找终端文本",
                                modifier = Modifier.weight(1f).focusRequester(findFocusRequester),
                                singleLine = true,
                                textSize = 13,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (findMatches.isEmpty()) "0" else (findCursor.coerceIn(0, findMatches.lastIndex) + 1).toString() + "/" + findMatches.size,
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.widthIn(min = 30.dp),
                            )
                            Box(
                                Modifier.height(28.dp).clip(RoundedCornerShape(8.dp))
                                    .background(if (findCaseSensitive) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable { findCaseSensitive = !findCaseSensitive }
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Aa", color = if (findCaseSensitive) p.accent else p.textTertiary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            MobIconButton(
                                iconRes = R.drawable.lucide_ic_copy,
                                contentDescription = "复制匹配行",
                                onClick = { copyFindLine() },
                                enabled = findMatches.isNotEmpty(),
                                size = 28.dp,
                                iconSize = 14.dp,
                            )
                            MobIconButton(
                                iconRes = R.drawable.lucide_ic_chevron_left,
                                contentDescription = "上一处",
                                onClick = { jumpToFind(findCursor - 1) },
                                enabled = findMatches.isNotEmpty(),
                                size = 28.dp,
                                iconSize = 14.dp,
                            )
                            MobIconButton(
                                iconRes = R.drawable.lucide_ic_chevron_right,
                                contentDescription = "下一处",
                                onClick = { jumpToFind(findCursor + 1) },
                                enabled = findMatches.isNotEmpty(),
                                size = 28.dp,
                                iconSize = 14.dp,
                            )
                            MobIconButton(
                                iconRes = R.drawable.lucide_ic_x,
                                contentDescription = "关闭查找",
                                onClick = { findOpen = false; findQuery = ""; findCaseSensitive = false; findCursor = 0 },
                                size = 28.dp,
                                iconSize = 14.dp,
                            )
                        }
                    }
                    selection?.let { current ->
                        val selectedUrl = remember(current, renderVersion, scroll) {
                            terminalUrlFromSelection(engine.snapshot(renderPalette, scroll).selectedText(current))
                        }
                        TerminalSelectionBar(
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                            url = selectedUrl,
                            onOpenUrl = { link ->
                                val opened = runCatching { uriHandler.openUri(link) }
                                copyHint = if (opened.isSuccess) "已打开链接" else "无法打开链接"
                            },
                            onCopy = { copySelection(current) },
                            onCopyAll = { copyAllHistory() },
                            onPaste = {
                                selection = null
                                selectionBase = null
                                onPaste()
                            },
                            onSelectAll = {
                                val all = engine.snapshot(renderPalette, scroll).selectAll()
                                selection = all
                                selectionBase = all
                                selectionVersion = renderVersion
                            },
                            onCancel = {
                                selection = null
                                selectionBase = null
                            },
                        )
                    }
                    if (copyHint != null) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                                .clip(RoundedCornerShape(10.dp)).background(p.primaryButton)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(copyHint ?: "", color = p.primaryButtonText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (scroll > 0) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(10.dp)
                                .clip(RoundedCornerShape(12.dp)).background(p.layer2)
                                .border(1.dp, p.borderL3, RoundedCornerShape(12.dp))
                                .clickable { scroll = 0 }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("回到底部", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        if (info != null && info.state == "running" && !missing) {
            TerminalKeyBar(
                enabled = ui.writable && ui.phase == TerminalPhase.Connected && !ui.closing,
                ctrlArmed = ctrlArmed,
                onToggleCtrl = onToggleCtrl,
                altArmed = altArmed,
                onToggleAlt = onToggleAlt,
                onSendRaw = { seq -> onSendRaw(seq) },
                appCursorMode = { engine.cursorKeysApplicationMode() },
                onPaste = onPaste,
                onKeyboard = onRequestKeyboard,
            )
        }
        if (handBackConfirm) {
            MobConfirmDialog(
                title = "把终端交还给 Agent？",
                body = "终端里可能有程序正在运行。交还后，Agent 的输入会直接发给它。",
                confirmText = if (handBackBusy) "正在交还…" else "交还给 Agent",
                onConfirm = { requestHandBack(true) },
                onDismiss = { if (!handBackBusy) handBackConfirm = false },
            )
        }
    }
}

@Composable
private fun TerminalAgentBar(
    notice: TerminalAgentNotice,
    busy: Boolean,
    error: String?,
    onHandBack: () -> Unit,
) {
    val p = LocalDshPalette.current
    val hint = buildList {
        if (notice.returnable) add(notice.handBackHint)
        else if (notice.showAgentBadge) add(notice.agentHint)
        if (notice.sandboxLabel != null && notice.sandboxHint.isNotBlank()) add(notice.sandboxHint)
    }.joinToString(" ")
    Column(Modifier.fillMaxWidth().background(p.layer2)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (notice.showAgentBadge) {
                TerminalPartyBadge("Agent", p.accent)
            }
            if (notice.sandboxLabel != null) {
                if (notice.showAgentBadge) Spacer(Modifier.width(6.dp))
                TerminalPartyBadge(notice.sandboxLabel, p.textSecondary)
            }
            Spacer(Modifier.weight(1f))
            if (notice.returnable) {
                TermPillButton(
                    text = if (busy) "正在交还…" else "交还给 Agent",
                    onClick = onHandBack,
                    enabled = !busy,
                )
            }
        }
        if (hint.isNotBlank()) {
            Text(
                hint,
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 4.dp),
            )
        }
        if (!error.isNullOrBlank()) {
            Text(
                error,
                color = p.error,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun TerminalPartyBadge(text: String, color: Color) {
    val p = LocalDshPalette.current
    Box(
        Modifier.height(22.dp).clip(RoundedCornerShape(6.dp)).background(p.selector)
            .border(1.dp, p.borderL2, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TerminalStatusStrip(
    status: TerminalStatusView,
    onTakeControl: () -> Unit,
    onReconnect: () -> Unit,
    onRetry: () -> Unit,
    onNewTerminal: () -> Unit,
    newTerminalEnabled: Boolean,
) {
    val p = LocalDshPalette.current
    Column(Modifier.fillMaxWidth().background(p.layer2)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                Text(status.text, color = p.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
            }
            if (status.showTakeControl) TermPillButton("接管输入", onClick = onTakeControl)
            if (status.showReconnect) TermPillButton("重新连接", onClick = onReconnect)
            if (status.showRetry) TermPillButton("重试", onClick = onRetry)
            if (status.showNewTerminal) TermPillButton("新建终端", onClick = onNewTerminal, primary = true, enabled = newTerminalEnabled)
        }
    }
}

@Composable
private fun ColumnScope.TerminalEmptyState(
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean = true,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    secondaryEnabled: Boolean = true,
    tertiaryLabel: String? = null,
    onTertiary: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    Box(
        Modifier.fillMaxWidth().weight(1f).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 340.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(p.selector),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textTertiary, modifier = Modifier.size(22.dp))
            }
            Text(message, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TermPillButton(primaryLabel, onClick = onPrimary, primary = true, enabled = primaryEnabled)
                if (secondaryLabel != null && onSecondary != null) {
                    TermPillButton(secondaryLabel, onClick = onSecondary, enabled = secondaryEnabled)
                }
                if (tertiaryLabel != null && onTertiary != null) {
                    TermPillButton(tertiaryLabel, onClick = onTertiary)
                }
            }
        }
    }
}

// ── 终端画布 ─────────────────────────────────────────────────────────────

@Composable
private fun TerminalSurface(
    engine: TerminalEngine,
    ui: TerminalUiState,
    metrics: TerminalMetrics,
    palette: TerminalRenderPalette,
    scroll: Int,
    selection: TerminalSelection?,
    onTapTerminal: () -> Unit,
    onSelectionStart: (Int, Int) -> Unit,
    onSelectionExtend: (Int, Int) -> Unit,
    onSelectionHandleDrag: (TerminalSelectionHandle, Int, Int) -> Unit,
    onScrollByLines: (Int) -> Unit,
    onFling: (Float) -> Unit,
    onFontZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val currentFontZoom by rememberUpdatedState(onFontZoom)
    val currentSelection by rememberUpdatedState(selection)
    val currentSelectionHandleDrag by rememberUpdatedState(onSelectionHandleDrag)
    val version by engine.renderVersion.collectAsState()
    val textPaint = remember(metrics) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = metrics.typeface
            textSize = metrics.textSizePx
        }
    }
    val rectPaint = remember { Paint().apply { style = Paint.Style.FILL } }
    val dragState = remember(engine) { FloatArray(1) }
    // Termux 式光标闪烁：约 530ms 翻转；选中文本或离屏时隐藏。
    var cursorOn by remember(engine.terminalId) { mutableStateOf(true) }
    LaunchedEffect(engine.terminalId, ui.phase, selection != null) {
        cursorOn = true
        while (isActive) {
            delay(530)
            cursorOn = false
            delay(530)
            cursorOn = true
        }
    }
    fun cellAt(offset: Offset): Pair<Int, Int>? {
        val snap = engine.snapshot(palette, scroll)
        if (snap.cols <= 0 || snap.rows <= 0 || snap.viewportRows.isEmpty()) return null
        val row = ((offset.y - metrics.padPx) / metrics.lineHeightPx).toInt().coerceIn(0, snap.rows - 1)
        val col = ((offset.x - metrics.padPx) / metrics.cellWidthPx).toInt().coerceIn(0, snap.cols - 1)
        return row to col
    }
    Canvas(
        modifier = modifier.background(p.bgBase)
            .pointerInput(engine, metrics, scroll, palette) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val activeSelection = currentSelection ?: return@awaitEachGesture
                    val snap = engine.snapshot(palette, scroll)
                    val radius = terminalSelectionHandleRadius(metrics.cellWidthPx)
                    val (anchorPoint, focusPoint) = terminalSelectionHandlePoints(
                        activeSelection,
                        metrics.padPx,
                        metrics.cellWidthPx,
                        metrics.lineHeightPx,
                        size.width.toFloat(),
                        size.height.toFloat(),
                        radius,
                    )
                    val handle = terminalSelectionHandleAt(
                        down.position.x,
                        down.position.y,
                        anchorPoint,
                        focusPoint,
                        radius * 2.4f,
                    ) ?: return@awaitEachGesture
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        cellAt(change.position)?.let { (row, col) ->
                            currentSelectionHandleDrag(handle, row, col)
                        }
                        change.consume()
                    }
                }
            }
            .pointerInput(engine, metrics, scroll) {
                detectTapGestures(
                    onTap = { position ->
                        // 有选区先取消选区；鼠标跟踪激活且无选区时轻点转发左键点击（不自动弹键盘，键盘由按键栏「键盘」唤起）；否则照旧唤起键盘。
                        if (currentSelection != null) {
                            onTapTerminal()
                        } else if (engine.mouseTrackingActive()) {
                            cellAt(position)?.let { (row, col) -> engine.sendMouseClick(col + 1, row + 1) }
                        } else {
                            onTapTerminal()
                        }
                    },
                )
            }
            // 双指捏合调整终端字号（Termux 的 pinch-to-zoom）；单指事件不消费，不妨碍滚动/选区。
            .pointerInput(engine) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        if (event.changes.count { it.pressed } >= 2) {
                            val zoom = event.calculateZoom()
                            if (!zoom.isNaN() && zoom != 1f) {
                                currentFontZoom(zoom)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            }
            .pointerInput(engine, metrics, scroll, palette) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        cellAt(offset)?.let { (row, col) -> onSelectionStart(row, col) }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        cellAt(change.position)?.let { (row, col) -> onSelectionExtend(row, col) }
                    },
                    onDragEnd = {},
                    onDragCancel = {},
                )
            }
            .pointerInput(engine, metrics, scroll) {
                dragState[0] = 0f
                var lastDragTime = 0L
                var smoothVelocity = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragState[0] = 0f; lastDragTime = 0L; smoothVelocity = 0f },
                    onDragEnd = {
                        dragState[0] = 0f
                        if (abs(smoothVelocity) > 450f && !engine.mouseTrackingActive()) onFling(smoothVelocity)
                        smoothVelocity = 0f
                    },
                    onDragCancel = { dragState[0] = 0f; smoothVelocity = 0f },
                ) { change, dragAmount ->
                    change.consume()
                    val now = change.uptimeMillis
                    if (lastDragTime > 0L && now > lastDragTime) {
                        val instant = dragAmount / ((now - lastDragTime).coerceAtLeast(1L) / 1000f)
                        smoothVelocity = if (smoothVelocity == 0f) instant else smoothVelocity * 0.25f + instant * 0.75f
                    }
                    lastDragTime = now
                    if (engine.mouseTrackingActive()) {
                        dragState[0] += dragAmount
                        val steps = (dragState[0] / metrics.lineHeightPx).toInt()
                        if (steps != 0) {
                            dragState[0] -= steps * metrics.lineHeightPx
                            val (row, col) = cellAt(change.position) ?: (0 to 0)
                            val up = steps > 0
                            repeat(abs(steps).coerceAtMost(8)) {
                                engine.sendMouseWheel(up, col + 1, row + 1)
                            }
                        }
                        return@detectVerticalDragGestures
                    }
                    val maxScroll = engine.maxScroll()
                    if (maxScroll <= 0) {
                        onScrollByLines(0)
                        return@detectVerticalDragGestures
                    }
                    dragState[0] += dragAmount
                    val lines = (dragState[0] / metrics.lineHeightPx).toInt()
                    if (lines != 0) {
                        dragState[0] -= lines * metrics.lineHeightPx
                        onScrollByLines(lines)
                    }
                }
            },
    ) {
        if (version < 0) return@Canvas
        val snapshot = engine.snapshot(palette, scroll)
        val canvas = drawContext.canvas.nativeCanvas
        val cellW = metrics.cellWidthPx
        val lineH = metrics.lineHeightPx
        val pad = metrics.padPx
        val cursorStyle = snapshot.cursorStyle
        val adjustedSelection = selection?.let { snapshot.adjustSelection(it) }
        val selColor = p.accent.copy(alpha = 0.28f).toArgb()
        canvas.save()
        canvas.clipRect(0f, 0f, size.width, size.height)
        // 1) 背景（含反显/彩色底）、选区高亮、文本
        for ((rowIndex, row) in snapshot.viewportRows.withIndex()) {
            val top = pad + rowIndex * lineH
            val baseline = top + metrics.baselineOffsetPx
            for (run in row.runs) {
                if (run.bg != snapshot.defaultBg) {
                    rectPaint.color = run.bg
                    val left = pad + run.col * cellW
                    val right = pad + (run.col + run.span) * cellW
                    canvas.drawRect(left, top, right, top + lineH, rectPaint)
                }
            }
            val range = adjustedSelection?.let { snapshot.selectionColumnRange(rowIndex, it) }
            if (range != null && range.first <= range.last) {
                rectPaint.color = selColor
                canvas.drawRect(
                    pad + range.first * cellW,
                    top,
                    pad + (range.last + 1) * cellW,
                    top + lineH,
                    rectPaint,
                )
            }
            for (run in row.runs) {
                if ((run.flags and TERM_FLAG_INVISIBLE) != 0) continue
                textPaint.color = run.fg
                textPaint.isFakeBoldText = (run.flags and TERM_FLAG_BOLD) != 0
                textPaint.textSkewX = if ((run.flags and TERM_FLAG_ITALIC) != 0) -0.2f else 0f
                textPaint.isUnderlineText = (run.flags and TERM_FLAG_UNDERLINE) != 0
                textPaint.isStrikeThruText = (run.flags and TERM_FLAG_STRIKE) != 0
                val x = pad + run.col * cellW
                if (run.text.isNotEmpty()) canvas.drawText(run.text, x, baseline, textPaint)
            }
        }
        // 2) 光标（选区激活或闪烁熄灭时不画）
        if (cursorOn && selection == null && snapshot.cursorVisible && snapshot.cursorRow in 0 until snapshot.rows && snapshot.cursorCol in 0 until snapshot.cols) {
            val left = pad + snapshot.cursorCol * cellW
            val top = pad + snapshot.cursorRow * lineH
            when (cursorStyle) {
                TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR -> {
                    rectPaint.color = snapshot.cursorColor
                    canvas.drawRect(left, top, left + max(2f, cellW * 0.16f), top + lineH, rectPaint)
                }
                TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE -> {
                    rectPaint.color = snapshot.cursorColor
                    val thick = max(2f, lineH * 0.1f)
                    canvas.drawRect(left, top + lineH - thick, left + cellW, top + lineH, rectPaint)
                }
                else -> {
                    rectPaint.color = snapshot.cursorColor
                    canvas.drawRect(left, top, left + cellW, top + lineH, rectPaint)
                    val glyph = cursorGlyph(snapshot, snapshot.cursorRow, snapshot.cursorCol)
                    if (glyph.isNotEmpty() && glyph != " ") {
                        textPaint.color = snapshot.defaultBg
                        textPaint.isFakeBoldText = false
                        textPaint.textSkewX = 0f
                        textPaint.isUnderlineText = false
                        textPaint.isStrikeThruText = false
                        canvas.drawText(glyph, left, top + metrics.baselineOffsetPx, textPaint)
                    }
                }
            }
        }
        if (selection != null) {
            val handleRadius = terminalSelectionHandleRadius(cellW)
            val (anchorPoint, focusPoint) = terminalSelectionHandlePoints(
                selection,
                pad,
                cellW,
                lineH,
                size.width,
                size.height,
                handleRadius,
            )
            val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.White.toArgb() }
            val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, handleRadius * 0.28f)
                color = p.accent.toArgb()
            }
            for (point in listOf(anchorPoint, focusPoint)) {
                canvas.drawCircle(point.x, point.y, handleRadius, handleFill)
                canvas.drawCircle(point.x, point.y, handleRadius, handleStroke)
            }
        }
        canvas.restore()
    }
}

private fun cursorGlyph(snapshot: TerminalRenderSnapshot, row: Int, col: Int): String {
    val renderRow = snapshot.viewportRows.getOrNull(row) ?: return " "
    for (run in renderRow.runs) {
        if (col >= run.col && col < run.col + run.span) {
            if (run.span >= 2) return run.text
            val index = col - run.col
            return when {
                run.text.isEmpty() -> " "
                index in run.text.indices -> run.text.substring(index, index + 1)
                else -> " "
            }
        }
    }
    return " "
}

// ── Termux 式选区操作条 ─────────────────────────────────────────────────

@Composable
private fun TerminalSelectionBar(
    onCopy: () -> Unit,
    onCopyAll: () -> Unit,
    onPaste: () -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    url: String? = null,
    onOpenUrl: (String) -> Unit = {},
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(14.dp))
            .background(p.layer2).border(1.dp, p.borderL3, RoundedCornerShape(14.dp))
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        url?.let { link ->
            SelectionAction("打开链接", "terminal-open-url") { onOpenUrl(link) }
        }
        SelectionAction("复制", "terminal-copy", onCopy)
        SelectionAction("复制全部", "terminal-copy-all", onCopyAll)
        SelectionAction("粘贴", "terminal-paste", onPaste)
        SelectionAction("全选", "terminal-select-all", onSelectAll)
        SelectionAction("取消", "terminal-cancel-selection", onCancel)
    }
}

@Composable
private fun SelectionAction(label: String, tag: String, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        Modifier.heightIn(min = 44.dp).testTag(tag).clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

// ── 附加键栏 ─────────────────────────────────────────────────────────────

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TerminalKeyBar(
    enabled: Boolean,
    ctrlArmed: Boolean,
    onToggleCtrl: () -> Unit,
    altArmed: Boolean,
    onToggleAlt: () -> Unit,
    onSendRaw: (String) -> Unit,
    appCursorMode: () -> Boolean,
    onPaste: () -> Unit,
    onKeyboard: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().background(p.bgSidebar)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL1))
        Row(
            Modifier.fillMaxWidth().height(44.dp).horizontalScroll(scroll).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 参考 Termux 附加键栏：Esc / Ctrl / Alt / Tab，再接方向与编辑键；鼠标跟踪模式下轻点不再自动弹键盘，可用「键盘」显式唤起。
            TermKeyPill("键盘", enabled, onClick = onKeyboard)
            TermKeyPill("Esc", enabled, onClick = { onSendRaw("\u001b") })
            TermKeyPill("Ctrl", enabled, selected = ctrlArmed, onClick = onToggleCtrl)
            TermKeyPill("Alt", enabled, selected = altArmed, onClick = onToggleAlt)
            TermKeyPill("Tab", enabled, onClick = { onSendRaw("\t") })
            TermKeyPill("^C", enabled, onClick = { onSendRaw("\u0003") })
            TermKeyPill("←", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOD" else "\u001b[D") })
            TermKeyPill("↑", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOA" else "\u001b[A") })
            TermKeyPill("↓", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOB" else "\u001b[B") })
            TermKeyPill("→", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOC" else "\u001b[C") })
            TermKeyPill("Home", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOH" else "\u001b[H") })
            TermKeyPill("End", enabled, onClick = { onSendRaw(if (appCursorMode()) "\u001bOF" else "\u001b[F") })
            TermKeyPill("PgUp", enabled, onClick = { onSendRaw("\u001b[5~") })
            TermKeyPill("PgDn", enabled, onClick = { onSendRaw("\u001b[6~") })
            TermKeyPill("粘贴", enabled, onClick = onPaste)
        }
    }
}

@Composable
private fun TermKeyPill(label: String, enabled: Boolean, selected: Boolean = false, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        Modifier.height(44.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.height(34.dp).clip(RoundedCornerShape(8.dp))
                .background(if (selected) p.active else p.selector)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = when {
                    !enabled -> p.textCaption.copy(alpha = 0.6f)
                    selected -> p.accent
                    else -> p.textSecondary
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
    }
}

// ── 通用小按钮 ───────────────────────────────────────────────────────────

@Composable
private fun TermPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val p = LocalDshPalette.current
    val bg = when {
        primary && enabled -> p.primaryButton
        primary -> p.primaryButton.copy(alpha = 0.35f)
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> p.textTertiary.copy(alpha = 0.65f)
        primary -> p.primaryButtonText
        else -> p.textPrimary
    }
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.height(32.dp).clip(RoundedCornerShape(10.dp)).background(bg)
                .then(if (primary) Modifier else Modifier.border(1.dp, p.borderL3, RoundedCornerShape(10.dp)))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun TermIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalDshPalette.current.textSecondary,
) {
    Box(
        modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(iconRes), contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}

// ── Shell 选择浮层 ────────────────────────────────────────────────────────

@Composable
private fun TerminalShellPickerOverlay(
    shells: List<TerminalShell>,
    selectedPath: String?,
    loading: Boolean,
    error: String?,
    onSelect: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    val cardShape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxSize().background(p.scrim).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onDismiss,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().widthIn(max = 360.dp)
                .clip(cardShape).background(p.layer2).border(1.dp, p.borderL2, cardShape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("选择 Shell", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TermIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss, tint = p.textTertiary)
            }
            Spacer(Modifier.height(4.dp))
            when {
                loading -> {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Text("正在读取 Shell…", color = p.textTertiary, fontSize = 13.sp)
                    }
                }
                error != null -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("读取 Shell 失败：$error", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TermPillButton("重试", onClick = onRetry, primary = true)
                            TermPillButton("关闭", onClick = onDismiss)
                        }
                    }
                }
                shells.isEmpty() -> {
                    Text("没有可用的 Shell", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
                }
                else -> {
                    Column(Modifier.fillMaxWidth()) {
                        shells.forEach { shell ->
                            val selected = shell.path == selectedPath
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelect(shell.path) }
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textSecondary, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    shell.name.ifBlank { shell.path },
                                    color = p.textPrimary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Icon(painterResource(R.drawable.lucide_ic_check), "当前选择", tint = p.accent, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── 重命名浮层（长按 tab）────────────────────────────────────────────────

@Composable
private fun TerminalRenameOverlay(
    activity: NativeClientActivity,
    sessionId: String,
    engine: TerminalEngine,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    val initial = remember(engine.terminalId) {
        val state = engine.ui.value
        state.info?.title?.trim().orEmpty().ifEmpty { terminalTabTitle(state) }
    }
    var value by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val cardShape = RoundedCornerShape(20.dp)
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun submit() {
        if (busy) return
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            error = "请输入终端名称"
            return
        }
        if (trimmed.length > 120) {
            error = "终端名称不能超过 120 个字符"
            return
        }
        busy = true
        error = null
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    activity.terminalRename(sessionId, engine.terminalId, trimmed)
                }.exceptionOrNull()
            }
            busy = false
            if (err == null) {
                engine.applyLocalTitle(trimmed)
                onDismiss()
            } else {
                error = "重命名失败：${err.message ?: err.javaClass.simpleName}"
            }
        }
    }
    Box(
        Modifier.fillMaxSize().background(p.scrim).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onDismiss,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().widthIn(max = 360.dp)
                .clip(cardShape).background(p.layer2).border(1.dp, p.borderL2, cardShape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("终端名称", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            BasicTextField(
                value = value,
                onValueChange = { value = it; error = null },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(12.dp)).background(p.inputMajor)
                    .border(1.dp, if (error != null) p.errorBorder else p.borderL2, RoundedCornerShape(12.dp))
                    .focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) { submit(); true } else false
                    }
                ,
                singleLine = true,
                textStyle = TextStyle(color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp),
                cursorBrush = SolidColor(p.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text("输入终端名称", color = p.textTertiary, fontSize = 16.sp)
                        inner()
                    }
                },
            )
            if (error != null) {
                Text(error ?: "", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TermPillButton("取消", onClick = onDismiss, enabled = !busy, modifier = Modifier.padding(end = 4.dp))
                TermPillButton(if (busy) "保存中…" else "确定", onClick = { submit() }, primary = true, enabled = !busy)
            }
        }
    }
}
