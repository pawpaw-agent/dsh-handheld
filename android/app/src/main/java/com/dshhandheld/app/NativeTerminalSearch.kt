package com.dshhandheld.app

/** 终端文本查找命中：lineIndex 为完整记录文本的行号（0 起），start/end 为该行内字符区间。 */
internal data class TerminalFindMatch(val lineIndex: Int, val start: Int, val end: Int, val line: String)

/** 在完整终端记录行中查找字面量（默认忽略大小写），同一起点不重叠，最多 maxMatches 条。 */
internal fun terminalFindMatches(lines: List<String>, query: String, maxMatches: Int = 200, ignoreCase: Boolean = true): List<TerminalFindMatch> {
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()
    val out = ArrayList<TerminalFindMatch>()
    for ((lineIndex, line) in lines.withIndex()) {
        var from = 0
        while (out.size < maxMatches) {
            val at = line.indexOf(needle, from, ignoreCase = ignoreCase)
            if (at < 0) break
            out += TerminalFindMatch(lineIndex, at, at + needle.length, line)
            from = at + needle.length
        }
        if (out.size >= maxMatches) break
    }
    return out
}

/** 把完整记录行号换算到窗口顶部 scroll 偏移：把该行滚动到视口顶部（越界/当前屏幕返回 0）。 */
internal fun terminalScrollForTranscriptLine(lineIndex: Int, activeTranscriptRows: Int, maxScroll: Int): Int {
    val active = activeTranscriptRows.coerceAtLeast(0)
    if (lineIndex < 0 || lineIndex >= active) return 0
    return (active - lineIndex).coerceIn(0, maxScroll.coerceAtLeast(0))
}