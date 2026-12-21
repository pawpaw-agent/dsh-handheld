package com.dshhandheld.app

import com.termux.terminal.WcWidth
import java.net.URI
import kotlin.math.max

/**
 * 终端文本选区（Termux 式长按选词/拖动/复制）：纯函数，便于 JVM 单测。
 *
 * 单元格来源为 [TerminalRenderSnapshot] 的 runs：默认样式的空白格不在 runs 中，按空格补全；
 * 宽字符占两列（续列存为空字符串），组合字符附加到前一格。
 */

internal data class TerminalCellPos(val row: Int, val col: Int)

internal data class TerminalSelection(val anchor: TerminalCellPos, val focus: TerminalCellPos) {
    fun normalized(): TerminalSelection {
        val anchorFirst = anchor.row < focus.row || (anchor.row == focus.row && anchor.col <= focus.col)
        return if (anchorFirst) this else TerminalSelection(focus, anchor)
    }
}

private val WORD_EXTRA = charArrayOf('_', '-', '.', '/', '~', ':', '@', '%', '+', '=', '?', '&', '#', '\\')

private fun isWordCell(text: String): Boolean {
    if (text.isBlank()) return false
    val cp = text.codePointAt(0)
    if (Character.isLetterOrDigit(cp)) return true
    val ch = text[0]
    return ch in WORD_EXTRA
}

/** 把一行展开为按列索引的单元格文本（长度恒为 [TerminalRenderSnapshot.cols]）。 */
internal fun TerminalRenderSnapshot.rowCells(row: Int): List<String> {
    val cells = MutableList(cols) { " " }
    val renderRow = viewportRows.getOrNull(row) ?: return cells
    for (run in renderRow.runs) {
        var c = run.col
        if (c < 0 || c >= cols) continue
        val text = run.text
        var i = 0
        while (i < text.length && c < cols) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val glyph = String(Character.toChars(cp))
            val width = WcWidth.width(cp)
            if (width <= 0) {
                // 组合字符：附加到前一个可见单元格
                if (c > 0) cells[c - 1] = cells[c - 1] + glyph
                continue
            }
            if (c in 0 until cols) cells[c] = glyph
            if (width >= 2 && c + 1 < cols) cells[c + 1] = ""
            c += if (width >= 2) 2 else 1
        }
    }
    return cells
}

/** 取一行 [startCol, endCol] 的文本（含首尾）；越界自动裁剪，不 trim。 */
internal fun TerminalRenderSnapshot.rowText(row: Int, startCol: Int = 0, endCol: Int = cols - 1): String {
    if (row !in 0 until rows || cols <= 0) return ""
    val from = startCol.coerceIn(0, cols - 1)
    val to = endCol.coerceIn(from, cols - 1)
    val cells = rowCells(row)
    val sb = StringBuilder()
    for (c in from..to) sb.append(cells[c])
    return sb.toString()
}

/** 当前快照内所有行的纯文本（用于测试/复制全屏）。 */
internal fun TerminalRenderSnapshot.viewportText(): String =
    (0 until rows).joinToString("\n") { row -> rowText(row).trimEnd() }

private fun adjustCell(snapshot: TerminalRenderSnapshot, pos: TerminalCellPos): TerminalCellPos {
    val row = pos.row.coerceIn(0, (snapshot.rows - 1).coerceAtLeast(0))
    var col = pos.col.coerceIn(0, (snapshot.cols - 1).coerceAtLeast(0))
    val cells = snapshot.rowCells(row)
    if (cells.getOrNull(col).isNullOrEmpty() && col > 0) col -= 1
    return TerminalCellPos(row, col)
}

/** 选区落到宽字符续列时回退到该字符的起始列；终点覆盖整个宽字符，起点保持首列。 */
internal fun TerminalRenderSnapshot.adjustSelection(selection: TerminalSelection): TerminalSelection {
    val normalized = selection.normalized()
    var anchor = adjustCell(this, normalized.anchor)
    var focus = adjustCell(this, normalized.focus)
    // 先归整再处理宽字符：只有「终点」才向后吞掉续列；反向选区不能把起点的宽字符误扩展。
    val focusCells = rowCells(focus.row)
    if (focus.col + 1 < cols && focusCells.getOrNull(focus.col + 1).isNullOrEmpty() && !focusCells.getOrNull(focus.col).isNullOrEmpty()) {
        focus = focus.copy(col = focus.col + 1)
    }
    return TerminalSelection(anchor, focus).normalized()
}

internal fun TerminalSelection.contains(row: Int, col: Int): Boolean {
    val sel = normalized()
    if (row < sel.anchor.row || row > sel.focus.row) return false
    if (row == sel.anchor.row && col < sel.anchor.col) return false
    if (row == sel.focus.row && col > sel.focus.col) return false
    return true
}

/** 在 [fromCol]..[toCol] 内的纯文本（每行 trimEnd，行间 \n；末尾空行/空行尾去掉）。 */
internal fun TerminalRenderSnapshot.selectedText(selection: TerminalSelection): String {
    if (rows <= 0 || cols <= 0) return ""
    val sel = adjustSelection(selection)
    val out = ArrayList<String>()
    for (row in sel.anchor.row..sel.focus.row) {
        val from = if (row == sel.anchor.row) sel.anchor.col else 0
        val to = if (row == sel.focus.row) sel.focus.col else cols - 1
        out += rowText(row, from, to).trimEnd()
    }
    return out.joinToString("\n").trimEnd('\n')
}

/** 长按坐标处的「词」；空白/符号格则只选该格；宽字符会整格选中。 */
internal fun TerminalRenderSnapshot.wordSelectionAt(row: Int, col: Int): TerminalSelection {
    if (rows <= 0 || cols <= 0) return TerminalSelection(TerminalCellPos(0, 0), TerminalCellPos(0, 0))
    val r = row.coerceIn(0, rows - 1)
    var c = col.coerceIn(0, cols - 1)
    val cells = rowCells(r)
    if (cells.getOrNull(c).isNullOrEmpty() && c > 0) c -= 1
    if (!isWordCell(cells.getOrNull(c).orEmpty())) {
        return TerminalSelection(TerminalCellPos(r, c), TerminalCellPos(r, c))
    }
    var left = c
    while (left > 0 && isWordCell(cells.getOrNull(left - 1).orEmpty())) left--
    var right = c
    while (right + 1 < cols && isWordCell(cells.getOrNull(right + 1).orEmpty())) right++
    // 宽字符：把续列也纳入选区
    if (right + 1 < cols && cells.getOrNull(right + 1).isNullOrEmpty() && !cells.getOrNull(right).isNullOrEmpty()) right++
    return TerminalSelection(TerminalCellPos(r, left), TerminalCellPos(r, right)).normalized()
}


/** 终端选区两端手柄：Anchor 对应 selection.anchor，Focus 对应 selection.focus。 */
internal enum class TerminalSelectionHandle { Anchor, Focus }

internal data class TerminalHandlePoint(val x: Float, val y: Float)

internal fun terminalSelectionHandleRadius(cellWidthPx: Float): Float = max(9f, cellWidthPx * 0.36f)

/** 手柄点位于两端的单元格底边附近，并钳制在画布内；不改变选区 normalized 语义。 */
internal fun terminalSelectionHandlePoints(
    selection: TerminalSelection,
    padPx: Float,
    cellWidthPx: Float,
    lineHeightPx: Float,
    width: Float,
    height: Float,
    radius: Float,
): Pair<TerminalHandlePoint, TerminalHandlePoint> {
    fun pointFor(cell: TerminalCellPos): TerminalHandlePoint {
        val rawX = padPx + (cell.col + 0.5f) * cellWidthPx
        val rawY = padPx + (cell.row + 1) * lineHeightPx + radius * 0.45f
        val maxX = max(radius, width - radius)
        val maxY = max(radius, height - radius)
        return TerminalHandlePoint(rawX.coerceIn(radius, maxX), rawY.coerceIn(radius, maxY))
    }
    return pointFor(selection.anchor) to pointFor(selection.focus)
}

/** 命中选择手柄；距离相同时优先 Anchor，半径外返回 null。 */
internal fun terminalSelectionHandleAt(
    x: Float,
    y: Float,
    anchor: TerminalHandlePoint,
    focus: TerminalHandlePoint,
    hitRadius: Float,
): TerminalSelectionHandle? {
    val anchorDistSq = (x - anchor.x) * (x - anchor.x) + (y - anchor.y) * (y - anchor.y)
    val focusDistSq = (x - focus.x) * (x - focus.x) + (y - focus.y) * (y - focus.y)
    val limit = hitRadius * hitRadius
    return when {
        anchorDistSq <= limit && anchorDistSq <= focusDistSq -> TerminalSelectionHandle.Anchor
        focusDistSq <= limit -> TerminalSelectionHandle.Focus
        else -> null
    }
}

/** 从终端选区文本中提取一个可打开的 http(s) URL；去掉常见尾随标点/不成对括号，拒绝无 host 的地址。 */
internal fun terminalUrlFromSelection(text: String): String? {
    val match = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE).find(text.trim()) ?: return null
    var url = match.value
    while (url.isNotEmpty() && url.last() in ".,;:!?") url = url.dropLast(1)
    while (url.endsWith(")") && url.count { it == '(' } < url.count { it == ')' }) url = url.dropLast(1)
    while (url.endsWith("]") && url.count { it == '[' } < url.count { it == ']' }) url = url.dropLast(1)
    if (url.isEmpty()) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.host.isNullOrBlank()) return null
    return url
}

/** 全选当前视口（含 scrollback 当前可见行）。 */
internal fun TerminalRenderSnapshot.selectAll(): TerminalSelection {
    if (rows <= 0 || cols <= 0) return TerminalSelection(TerminalCellPos(0, 0), TerminalCellPos(0, 0))
    return TerminalSelection(TerminalCellPos(0, 0), TerminalCellPos(rows - 1, cols - 1))
}

/** 某行在选区中的列范围（含首尾，已按宽字符修正）；无交集返回 null。 */
internal fun TerminalRenderSnapshot.selectionColumnRange(row: Int, selection: TerminalSelection): IntRange? {
    if (rows <= 0 || cols <= 0) return null
    val sel = adjustSelection(selection)
    if (row < sel.anchor.row || row > sel.focus.row) return null
    val from = if (row == sel.anchor.row) sel.anchor.col else 0
    val to = if (row == sel.focus.row) sel.focus.col else cols - 1
    return from..to
}