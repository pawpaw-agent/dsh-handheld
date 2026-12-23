package com.dshhandheld.app

import kotlin.math.max

/**
 * HTML 预览表格的网格布局（对齐浏览器 colspan/rowspan 的基本占位语义）：
 * 按行从左到右放置单元格，跳过已被上方 rowspan 占用的列；colspan/rowspan 限制在 1..MAX_SPAN。
 * 这里只计算列数与每个单元格的起点/跨度；渲染层按跨度展示，并用 htmlTableRowHeights 把跨行单元格的实测高度分配到所跨行。
 */
internal const val HTML_TABLE_MAX_SPAN = 20

/** caption 对齐：CSS 默认居中；inline text-align 优先，其次旧式 align 属性，left/start → Start，right/end → End。 */
internal enum class HtmlCaptionAlign { Start, Center, End }

internal fun htmlCaptionAlign(styleRaw: String?, alignAttr: String?): HtmlCaptionAlign =
    when (parseHtmlStyleAttribute(styleRaw).align ?: htmlLegacyAlignAttribute(alignAttr) ?: "center") {
        "left", "start" -> HtmlCaptionAlign.Start
        "right", "end" -> HtmlCaptionAlign.End
        else -> HtmlCaptionAlign.Center
    }

/** CSS caption-side: bottom 时 caption 渲染到表格下方（缺省/非法为顶部）。 */
internal fun htmlCaptionAtBottom(styleRaw: String?): Boolean = parseHtmlStyleAttribute(styleRaw).captionSide == "bottom"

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

/**
 * 将 rowSpan 单元格的实测高度分配到其覆盖的逻辑行，保证跨行单元格能撑满跨行区域：
 * - 先以 rowSpan=1 单元格的实测高度取每行基础高度；
 * - 跨行单元格若高于其覆盖行基础高度之和，把差额平均分配（整数余数从首行起 +1）；
 * - 越界行/空表返回安全结果（行数上限为 rowCount）。
 */
internal fun htmlTableRowHeights(
    rowCount: Int,
    placements: List<HtmlTableCellPlacement>,
    measuredHeights: Map<HtmlTableCellPlacement, Int>,
): List<Int> {
    if (rowCount <= 0) return emptyList()
    val heights = IntArray(rowCount)
    for (place in placements) {
        if (place.rowSpan != 1 || place.row !in 0 until rowCount) continue
        heights[place.row] = maxOf(heights[place.row], (measuredHeights[place] ?: 0).coerceAtLeast(0))
    }
    val spanning = placements.filter { it.rowSpan > 1 }.sortedWith(compareBy({ it.row }, { it.rowSpan }))
    for (place in spanning) {
        val start = place.row.coerceIn(0, rowCount - 1)
        val end = minOf(rowCount, start + place.rowSpan)
        if (end <= start) continue
        val needed = (measuredHeights[place] ?: 0).coerceAtLeast(0)
        val current = (start until end).sumOf { heights[it] }
        val extra = needed - current
        if (extra <= 0) continue
        val per = extra / (end - start)
        val remainder = extra % (end - start)
        for (row in start until end) {
            heights[row] += per
            if (row - start < remainder) heights[row] += 1
        }
    }
    return heights.toList()
}

/** rowSpan 单元格最终高度：覆盖行高度之和（rowSpan=1 则等于所在行高度）。 */
internal fun htmlTableSpanHeight(rowHeights: List<Int>, row: Int, rowSpan: Int): Int {
    if (rowHeights.isEmpty() || row !in rowHeights.indices) return 0
    val end = minOf(rowHeights.size, row + rowSpan.coerceAtLeast(1))
    return (row until end).sumOf { rowHeights[it] }
}

internal enum class HtmlVerticalAlign { Top, Middle, Bottom }

/** 解析 td/th/tr 的 HTML valign（cell 优先，其次 tr 继承；invalid/缺省为 top；baseline 按 top 处理）。 */
internal fun htmlTableVerticalAlign(
    cellRaw: String?,
    rowRaw: String?,
    styleRaw: String? = null,
    rowStyleRaw: String? = null,
): HtmlVerticalAlign {
    val raw = parseHtmlStyleAttribute(styleRaw).verticalAlign.orEmpty()
        .ifEmpty { cellRaw?.trim().orEmpty() }
        .ifEmpty { parseHtmlStyleAttribute(rowStyleRaw).verticalAlign.orEmpty() }
        .ifEmpty { rowRaw?.trim().orEmpty() }
    return when (raw.lowercase()) {
        "middle", "center" -> HtmlVerticalAlign.Middle
        "bottom" -> HtmlVerticalAlign.Bottom
        else -> HtmlVerticalAlign.Top
    }
}

internal data class HtmlTableCellBackground(
    /** 显式背景色 ARGB（inline style 或 bgcolor 属性）。 */
    val argb: Int? = null,
    /** 无显式颜色时，th/header 行使用表格头底色。 */
    val headerTint: Boolean = false,
)

/** 表格单元格背景：inline style background 优先于 cell bgcolor，再 tr bgcolor，最后 header 行底色/t透明。 */
internal fun htmlTableCellBackground(
    styleRaw: String?,
    cellBgcolorRaw: String?,
    rowBgcolorRaw: String?,
    header: Boolean,
    rowStyleRaw: String? = null,
): HtmlTableCellBackground {
    parseHtmlStyleAttribute(styleRaw).background?.let { return HtmlTableCellBackground(argb = it) }
    parseCssColorValue(cellBgcolorRaw)?.let { return HtmlTableCellBackground(argb = it) }
    parseHtmlStyleAttribute(rowStyleRaw).background?.let { return HtmlTableCellBackground(argb = it) }
    parseCssColorValue(rowBgcolorRaw)?.let { return HtmlTableCellBackground(argb = it) }
    return HtmlTableCellBackground(headerTint = header)
}

internal data class HtmlTableCellPadding(
    val topDp: Float = 6f,
    val rightDp: Float = 8f,
    val bottomDp: Float = 6f,
    val leftDp: Float = 8f,
)

/** 表格单元格 padding：取 inline style 的 padding 各边，未设置的边回退旧默认 6/8dp。 */
internal fun htmlTableCellPadding(styleRaw: String?): HtmlTableCellPadding {
    val style = parseHtmlStyleAttribute(styleRaw)
    return HtmlTableCellPadding(
        topDp = style.paddingTopDp ?: 6f,
        rightDp = style.paddingRightDp ?: 8f,
        bottomDp = style.paddingBottomDp ?: 6f,
        leftDp = style.paddingLeftDp ?: 8f,
    )
}

internal data class HtmlTableCellBorder(
    val widthDp: Float = 0.5f,
    val colorArgb: Int? = null,
    val topWidthDp: Float? = null,
    val rightWidthDp: Float? = null,
    val bottomWidthDp: Float? = null,
    val leftWidthDp: Float? = null,
    val topColorArgb: Int? = null,
    val rightColorArgb: Int? = null,
    val bottomColorArgb: Int? = null,
    val leftColorArgb: Int? = null,
    val topStyle: String? = null,
    val rightStyle: String? = null,
    val bottomStyle: String? = null,
    val leftStyle: String? = null,
) {
    fun top(): Float = topWidthDp ?: widthDp
    fun right(): Float = rightWidthDp ?: widthDp
    fun bottom(): Float = bottomWidthDp ?: widthDp
    fun left(): Float = leftWidthDp ?: widthDp
    fun topColor(): Int? = topColorArgb ?: colorArgb
    fun rightColor(): Int? = rightColorArgb ?: colorArgb
    fun bottomColor(): Int? = bottomColorArgb ?: colorArgb
    fun leftColor(): Int? = leftColorArgb ?: colorArgb
    fun topStyle(): String = topStyle ?: "solid"
    fun rightStyle(): String = rightStyle ?: "solid"
    fun bottomStyle(): String = bottomStyle ?: "solid"
    fun leftStyle(): String = leftStyle ?: "solid"
    fun uniformColor(): Int? = topColor()
    fun uniformStyle(): String = topStyle()
    fun isUniform(): Boolean = top() == right() && right() == bottom() && bottom() == left() &&
        topColor() == rightColor() && rightColor() == bottomColor() && bottomColor() == leftColor() &&
        topStyle() == rightStyle() && rightStyle() == bottomStyle() && bottomStyle() == leftStyle()
}

/** HTML <blockquote> 左侧引用条：优先 border-left/border 简写的宽度/颜色/线型，缺省 2dp 实线；显式 0/none 隐藏。 */
internal data class HtmlQuoteBar(
    val widthDp: Float,
    val colorArgb: Int?,
    val lineStyle: String,
    val visible: Boolean,
)

internal fun htmlQuoteBar(style: HtmlInlineStyle): HtmlQuoteBar {
    val rawWidth = style.borderLeftWidthDp ?: style.borderWidthDp
    val width = when {
        rawWidth != null && rawWidth > 0f -> rawWidth
        rawWidth != null -> 0f
        else -> 2f
    }
    return HtmlQuoteBar(
        widthDp = width,
        colorArgb = style.borderLeftColor ?: style.borderColor,
        lineStyle = style.borderLeftStyle ?: "solid",
        visible = width > 0f,
    )
}

/** HTML 表格宽度：1–4 列在视口足够宽时铺满（最大列宽优先），超过 4 列维持每列 150dp 横向滚动。 */
internal fun htmlTableWidthDp(columnCount: Int, viewportWidthDp: Float, preferredCellDp: Float = 150f): Float {
    val columns = columnCount.coerceAtLeast(1)
    val natural = columns * preferredCellDp
    if (columnCount !in 1..4 || !viewportWidthDp.isFinite()) return natural
    return maxOf(natural, viewportWidthDp)
}

internal fun htmlTableCellWidthDp(columnCount: Int, viewportWidthDp: Float, preferredCellDp: Float = 150f): Float =
    htmlTableWidthDp(columnCount, viewportWidthDp, preferredCellDp) / columnCount.coerceAtLeast(1)

/** 无序列表符号：disc/circle/square/none，缺省/非法回退实心圆点。 */
internal fun htmlListBullet(styleType: String?): String = when (styleType?.trim()?.lowercase()) {
    "circle" -> "◦"
    "square" -> "▪"
    "none" -> ""
    else -> "•"
}

/** HTML <ol start="N">：缺省/非法值回退 1，限制在 1..1000000 防止异常超大行号。 */
internal fun htmlOrderedListStart(raw: String?): Int =
    raw?.trim()?.toIntOrNull()?.coerceIn(1, 1_000_000) ?: 1

/** HTML <li value="N">：单项编号覆盖，缺省 null；非法值忽略，限制在 ±1,000,000。 */
internal fun htmlOrderedListValue(raw: String?): Int? =
    raw?.trim()?.toIntOrNull()?.coerceIn(-1_000_000, 1_000_000)

/** HTML <hr> 的水平线外观：优先 border-top/border 简写的宽度/颜色/线型，其次 background，否则默认 0.5dp 实线；显式 none 且无背景则隐藏。 */
internal data class HtmlHrLine(
    val widthDp: Float,
    val colorArgb: Int?,
    val lineStyle: String,
    val visible: Boolean,
)

internal fun htmlHrLine(style: HtmlInlineStyle): HtmlHrLine {
    val bg = style.background
    val rawWidth = style.borderTopWidthDp ?: style.borderWidthDp
    val width = when {
        rawWidth != null && rawWidth > 0f -> rawWidth
        bg != null -> 1f
        rawWidth != null -> 0f
        else -> 0.5f
    }
    val color = style.borderTopColor ?: style.borderColor ?: bg
    val lineStyle = style.borderTopStyle ?: style.borderRightStyle ?: style.borderBottomStyle ?: style.borderLeftStyle ?: "solid"
    return HtmlHrLine(width, color, lineStyle, width > 0f)
}

/** HTML 块容器边框：与单元格同样读取 border 简写/四边覆盖，但缺省宽度为 0（普通块无边框）。 */
internal fun htmlBlockBorder(style: HtmlInlineStyle): HtmlTableCellBorder = HtmlTableCellBorder(
    widthDp = style.borderWidthDp ?: 0f,
    colorArgb = style.borderColor,
    topWidthDp = style.borderTopWidthDp,
    rightWidthDp = style.borderRightWidthDp,
    bottomWidthDp = style.borderBottomWidthDp,
    leftWidthDp = style.borderLeftWidthDp,
    topColorArgb = style.borderTopColor,
    rightColorArgb = style.borderRightColor,
    bottomColorArgb = style.borderBottomColor,
    leftColorArgb = style.borderLeftColor,
    topStyle = style.borderTopStyle,
    rightStyle = style.borderRightStyle,
    bottomStyle = style.borderBottomStyle,
    leftStyle = style.borderLeftStyle,
)

/** 表格单元格边框：取 inline style 的 border 宽度/颜色与四边覆盖，未设置回退默认 0.5dp 网格线颜色。 */
internal fun htmlTableCellBorder(styleRaw: String?): HtmlTableCellBorder {
    val style = parseHtmlStyleAttribute(styleRaw)
    return HtmlTableCellBorder(
        widthDp = style.borderWidthDp ?: 0.5f,
        colorArgb = style.borderColor,
        topWidthDp = style.borderTopWidthDp,
        rightWidthDp = style.borderRightWidthDp,
        bottomWidthDp = style.borderBottomWidthDp,
        leftWidthDp = style.borderLeftWidthDp,
        topColorArgb = style.borderTopColor,
        rightColorArgb = style.borderRightColor,
        bottomColorArgb = style.borderBottomColor,
        leftColorArgb = style.borderLeftColor,
        topStyle = style.borderTopStyle,
        rightStyle = style.borderRightStyle,
        bottomStyle = style.borderBottomStyle,
        leftStyle = style.borderLeftStyle,
    )
}
