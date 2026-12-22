package com.dshhandheld.app

import kotlin.math.max

/**
 * HTML 预览表格的网格布局（对齐浏览器 colspan/rowspan 的基本占位语义）：
 * 按行从左到右放置单元格，跳过已被上方 rowspan 占用的列；colspan/rowspan 限制在 1..MAX_SPAN。
 * 这里只计算列数与每个单元格的起点/跨度；渲染层负责按跨度展示（rowspan 通过占位跳过实现，不拉伸行高）。
 */
internal const val HTML_TABLE_MAX_SPAN = 20

internal data class HtmlTableCellSpan(val colSpan: Int, val rowSpan: Int)

internal data class HtmlTableCellPlacement(
    val cellIndex: Int,
    val row: Int,
    val col: Int,
    val colSpan: Int,
    val rowSpan: Int,
)

internal data class HtmlTableLayout(
    val colCount: Int,
    val placements: List<HtmlTableCellPlacement>,
)

internal fun htmlTableSpan(raw: String): Int =
    raw.trim().toIntOrNull()?.coerceIn(1, HTML_TABLE_MAX_SPAN) ?: 1

internal fun layoutHtmlTable(rows: List<List<HtmlTableCellSpan>>, maxSpan: Int = HTML_TABLE_MAX_SPAN): HtmlTableLayout {
    val cap = maxSpan.coerceAtLeast(1)
    val occupied = HashSet<Long>()
    val placements = ArrayList<HtmlTableCellPlacement>()
    var colCount = 0
    rows.forEachIndexed { rowIndex, row ->
        var col = 0
        row.forEachIndexed { cellIndex, raw ->
            while (occupied.contains(rowIndex.toLong() * 4096L + col)) col += 1
            val colSpan = raw.colSpan.coerceIn(1, cap)
            val rowSpan = raw.rowSpan.coerceIn(1, cap)
            placements += HtmlTableCellPlacement(cellIndex, rowIndex, col, colSpan, rowSpan)
            for (r in rowIndex until rowIndex + rowSpan) {
                for (c in col until col + colSpan) {
                    occupied += r.toLong() * 4096L + c
                }
            }
            colCount = max(colCount, col + colSpan)
            col += colSpan
        }
    }
    return HtmlTableLayout(colCount = colCount, placements = placements)
}
