package com.dshhandheld.app

/**
 * 隐藏输入框的差异：`deletions` 为需要发送的 DEL 数（按 Unicode 码点计），`text` 为要发送的新增/替换文本。
 *
 * 终端没有把输入框重置为空，而是保留缓冲并只发送差异，避免输入法/ADB 连续键入时基于旧文本产生重复前缀。
 */
internal data class TerminalInputDelta(val deletions: Int, val text: String)

internal fun terminalInputDelta(previous: String, current: String): TerminalInputDelta {
    if (current == previous) return TerminalInputDelta(0, "")
    if (current.startsWith(previous)) {
        return TerminalInputDelta(0, current.substring(previous.length))
    }
    if (previous.startsWith(current)) {
        return TerminalInputDelta(codePointCount(previous.substring(current.length)), "")
    }
    val common = previous.commonPrefixWith(current).length
    val removed = previous.substring(common)
    val added = current.substring(common)
    return TerminalInputDelta(codePointCount(removed), added)
}

/** 隐藏输入框一次 onValueChange 对应的终端动作与下一缓冲状态。 */
internal data class TerminalInputAction(
    val deletions: Int,
    val text: String,
    val nextBuffer: String,
    val resetField: Boolean,
)

/**
 * 把隐藏输入框的原始文本变化转换为终端动作。
 *
 * 输入框始终保留一个前导哨兵（默认空格）：
 * - 正常追加/删除只发送与上一缓冲的差异；
 * - 用户把哨兵也删掉（输入框变空）时，额外发送一个 DEL 并恢复哨兵，
 *   这样粘贴/快捷键写入终端的内容也能用软键盘退格删除；
 * - 输入法替换掉整个缓冲（不再以哨兵开头）时补回哨兵，仍按差异计算，避免重复前缀。
 */
internal fun terminalInputAction(previous: String, current: String, sentinel: String = " "): TerminalInputAction {
    if (current == previous) return TerminalInputAction(0, "", previous, false)
    val rawEmpty = current.isEmpty()
    val normalized = when {
        rawEmpty -> sentinel
        !current.startsWith(sentinel) -> sentinel + current
        else -> current
    }
    val resetField = normalized != current
    val delta = when {
        rawEmpty && previous == sentinel -> TerminalInputDelta(1, "")
        rawEmpty -> TerminalInputDelta(codePointCount(previous.removePrefix(sentinel)) + 1, "")
        else -> terminalInputDelta(previous, normalized)
    }
    return TerminalInputAction(delta.deletions, delta.text, normalized, resetField)
}

private fun codePointCount(text: String): Int =
    if (text.isEmpty()) 0 else text.codePointCount(0, text.length)

internal const val TERMINAL_BRACKETED_PASTE_START = "\u001b[200~"
internal const val TERMINAL_BRACKETED_PASTE_END = "\u001b[201~"

/**
 * 将（经 emulator.paste 处理的）待发送文本切成符合 Host 输入帧大小的分片。
 * 括号粘贴模式用 ESC[200~ / ESC[201~ 包裹；分片时首片保留开始标记、末片保留结束标记，避免标记被截断。
 */
/** 终端 attach 自动重连上限（首轮失败后最多再试 5 次，之后进入需手动重连状态）。 */
internal const val TERMINAL_MAX_AUTO_RECONNECT = 5

internal fun terminalReconnectDelayMs(attempt: Int): Long = when (attempt) {
    1 -> 1_000L
    2 -> 2_500L
    else -> 5_000L
}

/** 终端 watch（目录同步）失败后的静默重试上限与退避：2s/4s/8s/15s... 最多 12 次。 */
internal const val TERMINAL_WATCH_MAX_RETRIES = 12

internal fun terminalWatchRetryDelayMs(attempt: Int): Long =
    minOf(1_000L shl minOf(attempt, 4), 15_000L)

/** 滚轮方向对应的 Termux 鼠标按钮编号（64 上滚 / 65 下滚）。 */
internal fun terminalMouseWheelButton(up: Boolean): Int = if (up) 64 else 65

internal fun terminalPasteFrames(encoded: String, maxChunkChars: Int = 2048): List<String> {
    if (encoded.isEmpty()) return emptyList()
    val limit = maxChunkChars.coerceAtLeast(1)
    if (encoded.startsWith(TERMINAL_BRACKETED_PASTE_START) && encoded.endsWith(TERMINAL_BRACKETED_PASTE_END) &&
        encoded.length >= TERMINAL_BRACKETED_PASTE_START.length + TERMINAL_BRACKETED_PASTE_END.length
    ) {
        val body = encoded.substring(TERMINAL_BRACKETED_PASTE_START.length, encoded.length - TERMINAL_BRACKETED_PASTE_END.length)
        if (body.isEmpty()) return listOf(TERMINAL_BRACKETED_PASTE_START + TERMINAL_BRACKETED_PASTE_END)
        val chunks = body.chunked(limit)
        return chunks.mapIndexed { index, chunk ->
            (if (index == 0) TERMINAL_BRACKETED_PASTE_START else "") + chunk +
                (if (index == chunks.lastIndex) TERMINAL_BRACKETED_PASTE_END else "")
        }
    }
    return encoded.chunked(limit)
}
