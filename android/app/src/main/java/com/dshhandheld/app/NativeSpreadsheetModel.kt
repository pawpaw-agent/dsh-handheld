package com.dshhandheld.app

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.TreeMap
import kotlin.math.roundToInt
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** 一个表格单元格；numeric 仅用于右对齐，error 用于错误值着色。 */
internal enum class SpreadsheetAlign { Left, Center, Right }

/** 单元格边框线型（基础 OOXML border style 的近似归类）。 */
internal enum class SpreadsheetBorderStyle { Thin, Medium, Thick, Dashed, Dotted, Double }

internal data class SpreadsheetCell(
    val text: String,
    val numeric: Boolean = false,
    val error: Boolean = false,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val textColor: Int? = null,
    val fillColor: Int? = null,
    val align: SpreadsheetAlign? = null,
    val borderTop: Int? = null,
    val borderRight: Int? = null,
    val borderBottom: Int? = null,
    val borderLeft: Int? = null,
    val borderTopStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderRightStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderBottomStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderLeftStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    /** 条件格式数据条：占单元格宽度的 0..1（已含 minLength/maxLength 映射）；颜色/是否显示原值。 */
    val dataBarFraction: Float? = null,
    val dataBarColor: Int? = null,
    val dataBarShowValue: Boolean = true,
    /** 条件格式图标集：图标集名称、命中的级别（0 起）、图标总数与是否保留原值。 */
    val iconSet: String? = null,
    val iconSetLevel: Int = 0,
    val iconSetCount: Int = 3,
    val iconSetShowValue: Boolean = true,
)

/** 合并单元格区域（0 起，含首尾）；仅水平合并能在网格里真正跨列，垂直合并内容保留在左上角。 */
internal data class SpreadsheetMerge(
    val rowStart: Int,
    val rowEnd: Int,
    val colStart: Int,
    val colEnd: Int,
)

/** 一个工作表（行/列从 0 起；行内短数组按空单元格处理）。 */
internal data class SpreadsheetSheet(
    val name: String,
    val rows: List<List<SpreadsheetCell>>,
    val columnWidths: List<Float> = emptyList(),
    val merges: List<SpreadsheetMerge> = emptyList(),
    /** 每行自定义高度（Excel 点，0=默认），与 rows 同长度。 */
    val rowHeights: List<Float> = emptyList(),
) {
    val rowCount: Int get() = maxOf(rows.size, merges.maxOfOrNull { it.rowEnd + 1 } ?: 0)
    val columnCount: Int get() = maxOf(
        rows.maxOfOrNull { it.size } ?: 0,
        merges.maxOfOrNull { it.colEnd + 1 } ?: 0,
        columnWidths.size,
    )
}

internal data class SpreadsheetWorkbook(
    val sheets: List<SpreadsheetSheet>,
    val truncated: Boolean = false,
)

internal sealed interface XlsxParseResult {
    data class Ok(val workbook: SpreadsheetWorkbook) : XlsxParseResult
    data class Error(val message: String) : XlsxParseResult
}

private const val XLSX_MAX_ENTRY_BYTES = 16 * 1024 * 1024
private const val XLSX_MAX_TOTAL_BYTES = 48 * 1024 * 1024
private const val XLSX_MAX_ZIP_ENTRIES = 4096
private const val XLSX_MAX_ROWS = 1000
private const val XLSX_MAX_COLS = 100
private const val XLSX_MAX_CELLS = 30000

private val XLSX_SHEET_PATH = Regex("^xl/worksheets/sheet[0-9]+\\.xml$")

/**
 * 解析 xlsx（OOXML ZIP + XML）为只读表格。仅读取 workbook/rels/sharedStrings/worksheets；
 * 不解析样式/日期/合并单元格/公式计算（公式仅显示缓存值，缺失缓存时显示 =公式）。
 * 对 ZIP 条目数/单条目字节/总字节与行/列/单元格数量设上限，超限标记 truncated。
 */
internal fun parseXlsx(
    bytes: ByteArray,
    maxRows: Int = XLSX_MAX_ROWS,
    maxCols: Int = XLSX_MAX_COLS,
    maxCells: Int = XLSX_MAX_CELLS,
): XlsxParseResult {
    val zip = readRelevantZip(bytes) ?: return XlsxParseResult.Error("文件不是有效的 xlsx（ZIP 损坏）")
    val workbookBytes = zip.entries["xl/workbook.xml"]
        ?: return XlsxParseResult.Error("不是有效的 xlsx（缺少 workbook.xml）")
    val workbookDoc = parseXmlDocument(workbookBytes)
        ?: return XlsxParseResult.Error("不是有效的 xlsx（workbook.xml 无法解析）")

    val relationships = parseRelationships(zip.entries["xl/_rels/workbook.xml.rels"])
    val theme = parseTheme(zip.entries["xl/theme/theme1.xml"])
    val styles = parseStyles(zip.entries["xl/styles.xml"], theme)
    val sharedStrings = parseSharedStrings(zip.entries["xl/sharedStrings.xml"])
    val sheetElements = descendantsNamed(workbookDoc, "sheet")
    if (sheetElements.isEmpty()) return XlsxParseResult.Error("工作簿没有工作表")

    var truncated = zip.truncated
    var cellBudget = maxCells
    val sheets = ArrayList<SpreadsheetSheet>()
    for ((index, element) in sheetElements.withIndex()) {
        val name = element.getAttribute("name").trim().ifEmpty { "Sheet" + (index + 1) }
        val relId = attr(element, "id")
        val target = relationships[relId] ?: ("xl/worksheets/sheet" + (index + 1) + ".xml")
        val sheetBytes = zip.entries[target]
            ?: return XlsxParseResult.Error("缺少工作表 " + name)
        val parsed = parseSheet(sheetBytes, sharedStrings, styles, theme, maxRows, maxCols, cellBudget)
            ?: return XlsxParseResult.Error("工作表 " + name + " 无法解析")
        if (parsed.truncated || parsed.cellCount > cellBudget) {
            truncated = true
            cellBudget = (cellBudget - parsed.cellCount).coerceAtLeast(0)
        } else {
            cellBudget -= parsed.cellCount
        }
        sheets += SpreadsheetSheet(name, parsed.rows, parsed.columnWidths, parsed.merges, parsed.rowHeights)
    }
    return XlsxParseResult.Ok(SpreadsheetWorkbook(sheets, truncated))
}



/** 为垂直合并分组连续行：返回按起始行排序的块；任何跨行合并都不会被块边界切开。 */
internal fun spreadsheetRowBlocks(merges: List<SpreadsheetMerge>, rowCount: Int): List<IntRange> {
    if (rowCount <= 0) return emptyList()
    val vertical = merges.filter { it.rowEnd > it.rowStart }
    val blocks = ArrayList<IntRange>()
    var start = 0
    while (start < rowCount) {
        var end = start
        var grew = true
        while (grew) {
            grew = false
            for (merge in vertical) {
                if (merge.rowStart <= end && merge.rowEnd > end) {
                    val next = merge.rowEnd.coerceAtMost(rowCount - 1)
                    if (next > end) {
                        end = next
                        grew = true
                    }
                }
            }
        }
        blocks += start..end
        start = end + 1
    }
    return blocks
}

/** 0 起的列号 → Excel 列字母（0=A, 25=Z, 26=AA）。 */
internal fun spreadsheetColumnLabel(index: Int): String {
    var n = index + 1
    if (n <= 0) return ""
    val out = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        out.append(('A' + rem))
        n = (n - 1) / 26
    }
    return out.reverse().toString()
}

private data class ZipContents(val entries: Map<String, ByteArray>, val truncated: Boolean)

private fun readRelevantZip(bytes: ByteArray): ZipContents? = runCatching {
    val entries = LinkedHashMap<String, ByteArray>()
    var totalBytes = 0L
    var entryCount = 0
    var truncated = false
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            entryCount += 1
            if (entryCount > XLSX_MAX_ZIP_ENTRIES) {
                truncated = true
                break
            }
            val name = entry.name.trimStart('/')
            if (entry.isDirectory || !isRelevantXlsxEntry(name)) continue
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var entryBytes = 0
            while (true) {
                val read = zip.read(buffer)
                if (read <= 0) break
                entryBytes += read
                if (entryBytes > XLSX_MAX_ENTRY_BYTES || totalBytes + entryBytes > XLSX_MAX_TOTAL_BYTES) {
                    truncated = true
                    break
                }
                out.write(buffer, 0, read)
            }
            if (truncated) break
            entries[name] = out.toByteArray()
            totalBytes += entryBytes
        }
    }
    ZipContents(entries, truncated)
}.getOrNull()

private fun isRelevantXlsxEntry(name: String): Boolean =
    name == "xl/workbook.xml" ||
        name == "xl/_rels/workbook.xml.rels" ||
        name == "xl/sharedStrings.xml" ||
        name == "xl/styles.xml" ||
        name == "xl/theme/theme1.xml" ||
        XLSX_SHEET_PATH.matches(name)

private fun parseXmlDocument(bytes: ByteArray): Document? = runCatching {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
    runCatching { factory.setXIncludeAware(false) }
    runCatching { factory.isExpandEntityReferences = false }
    val builder = factory.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
    builder.parse(ByteArrayInputStream(bytes))
}.getOrNull()

private fun parseRelationships(bytes: ByteArray?): Map<String, String> {
    val doc = bytes?.let(::parseXmlDocument) ?: return emptyMap()
    val map = HashMap<String, String>()
    for (rel in descendantsNamed(doc, "Relationship")) {
        val id = rel.getAttribute("Id")
        val target = rel.getAttribute("Target")
        if (id.isNotEmpty() && target.isNotBlank()) map[id] = normalizeXlsxTarget(target)
    }
    return map
}

private fun normalizeXlsxTarget(target: String): String {
    val raw = target.trim().replace('\\', '/').removePrefix("/")
    val parts = ArrayList<String>()
    raw.split('/').forEach { segment ->
        when (segment) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts += segment
        }
    }
    val joined = parts.joinToString("/")
    return if (joined.startsWith("xl/")) joined else "xl/" + joined
}

private fun parseSharedStrings(bytes: ByteArray?): List<String> {
    val doc = bytes?.let(::parseXmlDocument) ?: return emptyList()
    return descendantsNamed(doc, "si").map { richTextOf(it) }
}

private fun richTextOf(element: Element): String {
    val textNodes = descendantsNamed(element, "t")
    if (textNodes.isEmpty()) return element.textContent.orEmpty()
    return textNodes.joinToString("") { it.textContent.orEmpty() }
}

private data class ParsedSheet(
    val rows: List<List<SpreadsheetCell>>,
    val cellCount: Int,
    val truncated: Boolean,
    val columnWidths: List<Float> = emptyList(),
    val merges: List<SpreadsheetMerge> = emptyList(),
    val rowHeights: List<Float> = emptyList(),
)

private fun parseSheet(
    bytes: ByteArray,
    sharedStrings: List<String>,
    styles: XlsxStyles,
    theme: XlsxTheme,
    maxRows: Int,
    maxCols: Int,
    maxCells: Int,
): ParsedSheet? {
    val doc = parseXmlDocument(bytes) ?: return null
    val sheetData = descendantsNamed(doc, "sheetData").firstOrNull() ?: return ParsedSheet(emptyList(), 0, false)
    val widthMap = HashMap<Int, Float>()
    descendantsNamed(doc, "cols").firstOrNull()?.let { cols ->
        directChildren(cols, "col").forEach { col ->
            val min = attr(col, "min")?.toIntOrNull() ?: return@forEach
            val max = attr(col, "max")?.toIntOrNull() ?: min
            val width = attr(col, "width")?.toFloatOrNull() ?: return@forEach
            for (index in min..minOf(max, maxCols)) widthMap[index] = width
        }
    }
    val rowHeightMap = HashMap<Int, Float>()
    val rawValues = HashMap<Pair<Int, Int>, Double>()
    val rows = TreeMap<Int, TreeMap<Int, SpreadsheetCell>>()
    var truncated = false
    var cellCount = 0
    var previousRow = 0
    var exhausted = false
    val rowNodes = directChildren(sheetData, "row")
    for (rowElement in rowNodes) {
        if (exhausted) break
        val rowAttr = attr(rowElement, "r")?.toIntOrNull()
        val rowNo = rowAttr?.takeIf { it > 0 } ?: (previousRow + 1)
        previousRow = rowNo
        if (rowNo > maxRows) {
            truncated = true
            continue
        }
        attr(rowElement, "ht")?.toFloatOrNull()?.takeIf { it > 0f }?.let { height -> rowHeightMap[rowNo] = height }
        var previousCol = 0
        val cells = TreeMap<Int, SpreadsheetCell>()
        val cellElements = directChildren(rowElement, "c")
        for (cellElement in cellElements) {
            val ref = attr(cellElement, "r").orEmpty()
            val colFromRef = columnIndexOf(ref)
            val colNo = colFromRef ?: (previousCol + 1)
            previousCol = colNo
            if (colNo <= 0) continue
            if (colNo > maxCols) {
                truncated = true
                continue
            }
            if (cellCount >= maxCells) {
                truncated = true
                exhausted = true
                break
            }
            val cellType = attr(cellElement, "t").orEmpty()
            if (cellType.isEmpty() || cellType == "n") {
                directChild(cellElement, "v")?.textContent?.trim()?.toDoubleOrNull()?.let { raw ->
                    rawValues[(rowNo - 1) to (colNo - 1)] = raw
                }
            }
            val cell = parseCell(cellElement, sharedStrings, styles)
            if (cell != null) {
                cells[colNo] = cell
                cellCount += 1
            }
        }
        if (cells.isNotEmpty()) rows[rowNo] = cells
    }
    val maxUsedRow = rows.keys.maxOrNull() ?: 0
    val result = ArrayList<List<SpreadsheetCell>>(maxUsedRow)
    for (rowNo in 1..maxUsedRow) {
        val cols = rows[rowNo]
        if (cols == null) {
            result.add(emptyList())
            continue
        }
        val width = cols.keys.maxOrNull() ?: 0
        val row = ArrayList<SpreadsheetCell>(width)
        for (colNo in 1..width) row += cols[colNo] ?: SpreadsheetCell("")
        result.add(row)
    }
    val usedColumns = result.maxOfOrNull { it.size } ?: 0
    val columnWidths = (1..usedColumns).map { widthMap[it] ?: 0f }
    val rowHeights = (1..maxUsedRow).map { rowHeightMap[it] ?: 0f }
    val merges = parseMerges(doc, maxRows, maxCols)
    val conditionalRules = parseConditionalRules(doc, maxRows, maxCols, styles.dxfs, theme)
    val formatted = applyConditionalFormatting(result, rawValues, conditionalRules)
    return ParsedSheet(formatted, cellCount, truncated, columnWidths, merges, rowHeights)
}

private data class SpreadsheetRange(val rowStart: Int, val rowEnd: Int, val colStart: Int, val colEnd: Int)

private data class CellRef(val row: Int, val col: Int)

private data class XlsxColorScaleStop(
    val type: String,
    val value: Double?,
    val color: Int,
)

private data class XlsxDataBarStop(val type: String, val value: Double?)

private data class XlsxIconSetStop(val type: String, val value: Double?)

private data class XlsxIconSetSpec(
    val name: String,
    val count: Int,
    val stops: List<XlsxIconSetStop>,
    val showValue: Boolean,
    val reverse: Boolean,
)

private data class XlsxDataBarSpec(
    val color: Int,
    val stops: List<XlsxDataBarStop>,
    val minLength: Int,
    val maxLength: Int,
    val showValue: Boolean,
)

private data class XlsxConditionalRule(
    val ranges: List<SpreadsheetRange>,
    val dxf: XlsxDxfStyle?,
    val priority: Int,
    val type: String,
    val operator: String,
    val formula1: String,
    val formula2: String,
    val text: String,
    val colorStops: List<XlsxColorScaleStop> = emptyList(),
    val dataBar: XlsxDataBarSpec? = null,
    val iconSet: XlsxIconSetSpec? = null,
)

private fun parseCellRef(ref: String): CellRef? {
    val match = Regex("^([A-Za-z]+)([0-9]+)$").matchEntire(ref.trim()) ?: return null
    val col = columnIndexOf(match.groupValues[1]) ?: return null
    val row = match.groupValues[2].toIntOrNull() ?: return null
    if (row <= 0 || col <= 0) return null
    return CellRef(row - 1, col - 1)
}

private fun parseSqrefRanges(sqref: String, maxRows: Int, maxCols: Int): List<SpreadsheetRange> {
    val result = ArrayList<SpreadsheetRange>()
    sqref.replace("$", "").split(' ', ',', ';').forEach { token ->
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return@forEach
        val parts = trimmed.split(':')
        val first = parseCellRef(parts.getOrNull(0).orEmpty()) ?: return@forEach
        val last = parseCellRef(parts.getOrNull(1) ?: parts[0]) ?: return@forEach
        val r1 = minOf(first.row, last.row).coerceIn(0, maxRows - 1)
        val r2 = maxOf(first.row, last.row).coerceIn(0, maxRows - 1)
        val c1 = minOf(first.col, last.col).coerceIn(0, maxCols - 1)
        val c2 = maxOf(first.col, last.col).coerceIn(0, maxCols - 1)
        if (first.row < maxRows && first.col < maxCols) result += SpreadsheetRange(r1, r2, c1, c2)
    }
    return result
}

private fun parseConditionalRules(
    doc: Document,
    maxRows: Int,
    maxCols: Int,
    dxfs: List<XlsxDxfStyle>,
    theme: XlsxTheme,
): List<XlsxConditionalRule> {
    val rules = ArrayList<XlsxConditionalRule>()
    val compareOps = setOf(
        "greaterthan", "lessthan", "greaterthanorequal", "lessthanorequal",
        "equal", "notequal", "between", "notbetween",
    )
    val textTypes = setOf("containstext", "notcontainstext", "beginswith", "endswith")
    val blankTypes = setOf("containsblanks", "notcontainsblanks")
    descendantsNamed(doc, "conditionalFormatting").forEach { element ->
        val ranges = parseSqrefRanges(attr(element, "sqref").orEmpty(), maxRows, maxCols)
        if (ranges.isEmpty()) return@forEach
        directChildren(element, "cfRule").forEach { ruleElement ->
            val type = attr(ruleElement, "type")?.lowercase(Locale.ROOT).orEmpty()
            val operator = attr(ruleElement, "operator")?.lowercase(Locale.ROOT).orEmpty()
            if (type == "colorscale") {
                parseColorScaleRule(ruleElement, ranges, theme)?.let { rules += it }
                return@forEach
            }
            if (type == "databar") {
                parseDataBarRule(ruleElement, ranges, theme)?.let { rules += it }
                return@forEach
            }
            if (type == "iconset") {
                parseIconSetRule(ruleElement, ranges)?.let { rules += it }
                return@forEach
            }
            if (type != "cellis" && type !in textTypes && type !in blankTypes) return@forEach
            val dxfId = attr(ruleElement, "dxfId")?.toIntOrNull() ?: return@forEach
            val dxf = dxfs.getOrNull(dxfId) ?: return@forEach
            if (!dxf.hasVisibleStyle) return@forEach
            val formulas = directChildren(ruleElement, "formula").map { it.textContent.orEmpty().trim() }
            val text = attr(ruleElement, "text").orEmpty()
            if (type == "cellis") {
                if (operator !in compareOps) return@forEach
                if ((operator == "between" || operator == "notbetween") && formulas.size < 2) return@forEach
                if (formulas.isEmpty() || conditionalFormulaText(formulas[0]) == null && formulas[0].toDoubleOrNull() == null) return@forEach
            } else if (type in textTypes) {
                if (text.isBlank() && (formulas.isEmpty() || conditionalFormulaText(formulas[0]) == null)) return@forEach
            }
            val priority = attr(ruleElement, "priority")?.toIntOrNull() ?: Int.MAX_VALUE
            rules += XlsxConditionalRule(
                ranges = ranges,
                dxf = dxf,
                priority = priority,
                type = type,
                operator = operator,
                formula1 = formulas.getOrElse(0) { "" },
                formula2 = formulas.getOrElse(1) { "" },
                text = text,
            )
        }
    }
    // 数字越小优先级越高；后应用高优先级规则，使其覆盖低优先级已写入的颜色。
    return rules.sortedByDescending { it.priority }
}

private fun parseColorScaleRule(
    ruleElement: Element,
    ranges: List<SpreadsheetRange>,
    theme: XlsxTheme,
): XlsxConditionalRule? {
    val scale = directChildren(ruleElement, "colorScale").firstOrNull() ?: return null
    val cfvos = directChildren(scale, "cfvo")
    val colors = directChildren(scale, "color")
    val count = minOf(cfvos.size, colors.size)
    if (count < 2) return null
    val stops = ArrayList<XlsxColorScaleStop>(count)
    for (i in 0 until count) {
        val stopType = attr(cfvos[i], "type")?.lowercase(Locale.ROOT).orEmpty()
        if (stopType !in setOf("min", "max", "num", "percent", "percentile")) return null
        val value = attr(cfvos[i], "val")?.toDoubleOrNull()
        if (stopType != "min" && stopType != "max" && value == null) return null
        val color = parseExcelColor(colors[i], theme) ?: return null
        stops += XlsxColorScaleStop(stopType, if (stopType == "min" || stopType == "max") null else value, color)
    }
    val priority = attr(ruleElement, "priority")?.toIntOrNull() ?: Int.MAX_VALUE
    return XlsxConditionalRule(
        ranges = ranges,
        dxf = null,
        priority = priority,
        type = "colorscale",
        operator = "",
        formula1 = "",
        formula2 = "",
        text = "",
        colorStops = stops,
    )
}

private fun parseDataBarRule(
    ruleElement: Element,
    ranges: List<SpreadsheetRange>,
    theme: XlsxTheme,
): XlsxConditionalRule? {
    val dataBar = directChildren(ruleElement, "dataBar").firstOrNull() ?: return null
    val cfvos = directChildren(dataBar, "cfvo")
    if (cfvos.size < 2) return null
    val stops = ArrayList<XlsxDataBarStop>(2)
    for (index in 0 until 2) {
        val stopType = attr(cfvos[index], "type")?.lowercase(Locale.ROOT).orEmpty()
        if (stopType !in setOf("min", "max", "num", "percent", "percentile")) return null
        val value = attr(cfvos[index], "val")?.toDoubleOrNull()
        if (stopType != "min" && stopType != "max" && value == null) return null
        stops += XlsxDataBarStop(stopType, if (stopType == "min" || stopType == "max") null else value)
    }
    val color = parseExcelColor(directChildren(dataBar, "color").firstOrNull(), theme) ?: return null
    val showValueRaw = attr(dataBar, "showValue")?.lowercase(Locale.ROOT)
    val showValue = showValueRaw != "0" && showValueRaw != "false"
    val minLength = attr(dataBar, "minLength")?.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val maxLength = attr(dataBar, "maxLength")?.toIntOrNull()?.coerceIn(0, 100) ?: 100
    if (minLength > maxLength) return null
    val priority = attr(ruleElement, "priority")?.toIntOrNull() ?: Int.MAX_VALUE
    return XlsxConditionalRule(
        ranges = ranges,
        dxf = null,
        priority = priority,
        type = "databar",
        operator = "",
        formula1 = "",
        formula2 = "",
        text = "",
        dataBar = XlsxDataBarSpec(color, stops, minLength, maxLength, showValue),
    )
}

private val KNOWN_ICON_SETS = listOf(
    "3Arrows", "3ArrowsGray", "3Flags", "3TrafficLights1", "3TrafficLights2",
    "3Signs", "3Symbols", "3Symbols2", "4Arrows", "4ArrowsGray", "4RedToBlack",
    "4Rating", "4TrafficLights", "5Arrows", "5ArrowsGray", "5Rating", "5Quarters",
).associateBy { it.lowercase(Locale.ROOT) }

private fun parseIconSetRule(
    ruleElement: Element,
    ranges: List<SpreadsheetRange>,
): XlsxConditionalRule? {
    val iconElement = directChildren(ruleElement, "iconSet").firstOrNull() ?: return null
    val rawName = attr(iconElement, "iconSet")?.trim().orEmpty().ifEmpty { "3TrafficLights1" }
    val name = KNOWN_ICON_SETS[rawName.lowercase(Locale.ROOT)] ?: return null
    val count = name.firstOrNull()?.digitToIntOrNull() ?: return null
    val cfvos = directChildren(iconElement, "cfvo")
    if (cfvos.size != count) return null
    val stops = ArrayList<XlsxIconSetStop>(count)
    for (cfvo in cfvos) {
        val stopType = attr(cfvo, "type")?.lowercase(Locale.ROOT).orEmpty()
        if (stopType !in setOf("min", "max", "num", "percent", "percentile", "formula")) return null
        val value = attr(cfvo, "val")?.toDoubleOrNull()
        if (stopType != "min" && stopType != "max" && value == null) return null
        stops += XlsxIconSetStop(stopType, if (stopType == "min" || stopType == "max") null else value)
    }
    val showValueRaw = attr(iconElement, "showValue")?.lowercase(Locale.ROOT)
    val showValue = showValueRaw != "0" && showValueRaw != "false"
    val reverseRaw = attr(iconElement, "reverse")?.lowercase(Locale.ROOT)
    val reverse = reverseRaw == "1" || reverseRaw == "true"
    val priority = attr(ruleElement, "priority")?.toIntOrNull() ?: Int.MAX_VALUE
    return XlsxConditionalRule(
        ranges = ranges,
        dxf = null,
        priority = priority,
        type = "iconset",
        operator = "",
        formula1 = "",
        formula2 = "",
        text = "",
        iconSet = XlsxIconSetSpec(name, count, stops, showValue, reverse),
    )
}

/** 条件格式公式里的常量：数字或带引号字符串；单元格引用/函数/布尔表达式返回 null（不支持）。 */
private fun conditionalFormulaText(formula: String): String? {
    val value = formula.trim()
    if (value.isEmpty()) return null
    if (value.startsWith("$") || value.contains("(")) return null
    if (value.length >= 2 && value.startsWith(""") && value.endsWith(""")) return value.substring(1, value.length - 1)
    return value
}

private fun conditionalTextOf(rule: XlsxConditionalRule): String {
    if (rule.text.isNotBlank()) return rule.text
    val formula = rule.formula1.trim()
    if (formula.length >= 2 && formula.startsWith(""") && formula.endsWith(""")) return formula.substring(1, formula.length - 1)
    return ""
}

private fun compareStrings(left: String, right: String, operator: String): Boolean {
    val cmp = left.compareTo(right, ignoreCase = true)
    return when (operator) {
        "greaterthan" -> cmp > 0
        "lessthan" -> cmp < 0
        "greaterthanorequal" -> cmp >= 0
        "lessthanorequal" -> cmp <= 0
        "equal" -> cmp == 0
        "notequal" -> cmp != 0
        else -> false
    }
}

private fun conditionalMatches(rule: XlsxConditionalRule, cell: SpreadsheetCell, rawValue: Double?): Boolean {
    return when (rule.type) {
        "cellis" -> {
            val first = conditionalFormulaText(rule.formula1) ?: return false
            val firstNumber = first.toDoubleOrNull()
            val second = if (rule.operator == "between" || rule.operator == "notbetween") conditionalFormulaText(rule.formula2) else null
            val secondNumber = second?.toDoubleOrNull()
            if (rawValue != null && firstNumber != null && (second == null || secondNumber != null)) {
                when (rule.operator) {
                    "greaterthan" -> rawValue > firstNumber
                    "lessthan" -> rawValue < firstNumber
                    "greaterthanorequal" -> rawValue >= firstNumber
                    "lessthanorequal" -> rawValue <= firstNumber
                    "equal" -> rawValue == firstNumber
                    "notequal" -> rawValue != firstNumber
                    "between" -> secondNumber != null && rawValue >= minOf(firstNumber, secondNumber) && rawValue <= maxOf(firstNumber, secondNumber)
                    "notbetween" -> secondNumber != null && (rawValue < minOf(firstNumber, secondNumber) || rawValue > maxOf(firstNumber, secondNumber))
                    else -> false
                }
            } else {
                val text = cell.text.trim()
                when (rule.operator) {
                    "between" -> second != null && compareStrings(text, first, "greaterthanorequal") && compareStrings(text, second, "lessthanorequal")
                    "notbetween" -> second != null && (compareStrings(text, first, "lessthan") || compareStrings(text, second, "greaterthan"))
                    else -> compareStrings(text, first, rule.operator)
                }
            }
        }
        "containstext" -> cell.text.contains(conditionalTextOf(rule), ignoreCase = true)
        "notcontainstext" -> !cell.text.contains(conditionalTextOf(rule), ignoreCase = true)
        "beginswith" -> cell.text.startsWith(conditionalTextOf(rule), ignoreCase = true)
        "endswith" -> cell.text.endsWith(conditionalTextOf(rule), ignoreCase = true)
        "containsblanks" -> cell.text.isBlank()
        "notcontainsblanks" -> cell.text.isNotBlank()
        else -> false
    }
}

private fun applyConditionalFormatting(
    rows: List<List<SpreadsheetCell>>,
    rawValues: Map<Pair<Int, Int>, Double>,
    rules: List<XlsxConditionalRule>,
): List<List<SpreadsheetCell>> {
    if (rules.isEmpty()) return rows
    val out = rows.map { it.toMutableList() }.toMutableList()
    for (rule in rules) {
        if (rule.type == "colorscale") {
            for (range in rule.ranges) applyColorScale(rule, range, out, rawValues)
            continue
        }
        if (rule.type == "databar") {
            val dataBar = rule.dataBar ?: continue
            for (range in rule.ranges) applyDataBar(dataBar, range, out, rawValues)
            continue
        }
        if (rule.type == "iconset") {
            val iconSet = rule.iconSet ?: continue
            for (range in rule.ranges) applyIconSet(iconSet, range, out, rawValues)
            continue
        }
        val dxf = rule.dxf ?: continue
        for (range in rule.ranges) {
            for (rowIndex in range.rowStart..range.rowEnd) {
                val row = out.getOrNull(rowIndex) ?: continue
                for (colIndex in range.colStart..range.colEnd) {
                    val cell = row.getOrNull(colIndex) ?: continue
                    if (!conditionalMatches(rule, cell, rawValues[rowIndex to colIndex])) continue
                    row[colIndex] = cell.copy(
                        fillColor = dxf.fillColor ?: cell.fillColor,
                        textColor = dxf.textColor ?: cell.textColor,
                        bold = if (dxf.bold == true) true else cell.bold,
                        borderTop = dxf.top?.color ?: cell.borderTop,
                        borderRight = dxf.right?.color ?: cell.borderRight,
                        borderBottom = dxf.bottom?.color ?: cell.borderBottom,
                        borderLeft = dxf.left?.color ?: cell.borderLeft,
                        borderTopStyle = dxf.top?.style ?: cell.borderTopStyle,
                        borderRightStyle = dxf.right?.style ?: cell.borderRightStyle,
                        borderBottomStyle = dxf.bottom?.style ?: cell.borderBottomStyle,
                        borderLeftStyle = dxf.left?.style ?: cell.borderLeftStyle,
                    )
                }
            }
        }
    }
    return out.map { it.toList() }
}

private fun applyDataBar(
    dataBar: XlsxDataBarSpec,
    range: SpreadsheetRange,
    rows: MutableList<MutableList<SpreadsheetCell>>,
    rawValues: Map<Pair<Int, Int>, Double>,
) {
    if (dataBar.stops.size < 2) return
    val values = ArrayList<Double>()
    for (rowIndex in range.rowStart..range.rowEnd) {
        for (colIndex in range.colStart..range.colEnd) {
            rawValues[rowIndex to colIndex]?.let { values.add(it) }
        }
    }
    if (values.isEmpty()) return
    val minimum = values.minOrNull() ?: return
    val maximum = values.maxOrNull() ?: return
    val sorted = values.sorted()
    val thresholds = ArrayList<Double>(2)
    for (stop in dataBar.stops) {
        thresholds += when (stop.type) {
            "min" -> minimum
            "max" -> maximum
            "num" -> stop.value ?: return
            "percent" -> minimum + (maximum - minimum) * (stop.value ?: return) / 100.0
            "percentile" -> percentileOf(sorted, stop.value ?: return)
            else -> return
        }
    }
    val start = thresholds[0]
    val end = thresholds[1]
    val span = end - start
    for (rowIndex in range.rowStart..range.rowEnd) {
        val row = rows.getOrNull(rowIndex) ?: continue
        for (colIndex in range.colStart..range.colEnd) {
            val value = rawValues[rowIndex to colIndex] ?: continue
            val cell = row.getOrNull(colIndex) ?: continue
            val base = if (span == 0.0) 1.0 else ((value - start) / span).coerceIn(0.0, 1.0)
            val length = (dataBar.minLength + (dataBar.maxLength - dataBar.minLength) * base) / 100.0
            row[colIndex] = cell.copy(
                dataBarFraction = length.toFloat().coerceIn(0f, 1f),
                dataBarColor = dataBar.color,
                dataBarShowValue = dataBar.showValue,
            )
        }
    }
}

private fun applyIconSet(
    iconSet: XlsxIconSetSpec,
    range: SpreadsheetRange,
    rows: MutableList<MutableList<SpreadsheetCell>>,
    rawValues: Map<Pair<Int, Int>, Double>,
) {
    val values = ArrayList<Double>()
    for (rowIndex in range.rowStart..range.rowEnd) {
        for (colIndex in range.colStart..range.colEnd) {
            rawValues[rowIndex to colIndex]?.let { values.add(it) }
        }
    }
    if (values.isEmpty()) return
    val minimum = values.minOrNull() ?: return
    val maximum = values.maxOrNull() ?: return
    val sorted = values.sorted()
    val thresholds = ArrayList<Double>(iconSet.stops.size)
    for (stop in iconSet.stops) {
        thresholds += when (stop.type) {
            "min" -> minimum
            "max" -> maximum
            "num", "formula" -> stop.value ?: return
            "percent" -> minimum + (maximum - minimum) * (stop.value ?: return) / 100.0
            "percentile" -> percentileOf(sorted, stop.value ?: return)
            else -> return
        }
    }
    val sortedThresholds = thresholds.sorted()
    for (rowIndex in range.rowStart..range.rowEnd) {
        val row = rows.getOrNull(rowIndex) ?: continue
        for (colIndex in range.colStart..range.colEnd) {
            val value = rawValues[rowIndex to colIndex] ?: continue
            val cell = row.getOrNull(colIndex) ?: continue
            val rawLevel = iconSetLevelFor(value, sortedThresholds).coerceIn(0, iconSet.count - 1)
            val level = if (iconSet.reverse) iconSet.count - 1 - rawLevel else rawLevel
            row[colIndex] = cell.copy(
                iconSet = iconSet.name,
                iconSetLevel = level.coerceIn(0, iconSet.count - 1),
                iconSetCount = iconSet.count,
                iconSetShowValue = iconSet.showValue,
            )
        }
    }
}

/** 图标集阈值判定：取满足 value >= threshold 的最后一个阈值下标（0 起）。 */
internal fun iconSetLevelFor(value: Double, thresholds: List<Double>): Int {
    var level = 0
    for (index in thresholds.indices) {
        if (value >= thresholds[index]) level = index else break
    }
    return level
}

private fun applyColorScale(
    rule: XlsxConditionalRule,
    range: SpreadsheetRange,
    rows: MutableList<MutableList<SpreadsheetCell>>,
    rawValues: Map<Pair<Int, Int>, Double>,
) {
    if (rule.colorStops.size < 2) return
    val values = ArrayList<Double>()
    for (rowIndex in range.rowStart..range.rowEnd) {
        for (colIndex in range.colStart..range.colEnd) {
            rawValues[rowIndex to colIndex]?.let { values.add(it) }
        }
    }
    if (values.isEmpty()) return
    val minimum = values.minOrNull() ?: return
    val maximum = values.maxOrNull() ?: return
    val sorted = values.sorted()
    val thresholds = ArrayList<Double>(rule.colorStops.size)
    for (stop in rule.colorStops) {
        thresholds += when (stop.type) {
            "min" -> minimum
            "max" -> maximum
            "num" -> stop.value ?: return
            "percent" -> minimum + (maximum - minimum) * (stop.value ?: return) / 100.0
            "percentile" -> percentileOf(sorted, stop.value ?: return)
            else -> return
        }
    }
    val colors = rule.colorStops.map { it.color }
    for (rowIndex in range.rowStart..range.rowEnd) {
        val row = rows.getOrNull(rowIndex) ?: continue
        for (colIndex in range.colStart..range.colEnd) {
            val value = rawValues[rowIndex to colIndex] ?: continue
            val cell = row.getOrNull(colIndex) ?: continue
            row[colIndex] = cell.copy(fillColor = colorScaleColor(value, thresholds, colors))
        }
    }
}

private fun percentileOf(sorted: List<Double>, percentile: Double): Double {
    if (sorted.isEmpty()) return 0.0
    val clamped = percentile.coerceIn(0.0, 100.0)
    val position = (sorted.size - 1) * clamped / 100.0
    val lower = kotlin.math.floor(position).toInt()
    val upper = kotlin.math.ceil(position).toInt().coerceAtMost(sorted.size - 1)
    if (lower == upper) return sorted[lower]
    val fraction = position - lower
    return sorted[lower] + (sorted[upper] - sorted[lower]) * fraction
}

private fun colorScaleColor(value: Double, thresholds: List<Double>, colors: List<Int>): Int {
    if (colors.isEmpty()) return 0xFF000000.toInt()
    if (value <= thresholds.first()) return colors.first()
    if (value >= thresholds.last()) return colors.last()
    for (index in 0 until thresholds.size - 1) {
        val start = thresholds[index]
        val end = thresholds[index + 1]
        if (value in start..end) {
            if (end == start) return colors[index]
            return blendColor(colors[index], colors[index + 1], (value - start) / (end - start))
        }
    }
    return colors.last()
}

private fun blendColor(from: Int, to: Int, fraction: Double): Int {
    val t = fraction.coerceIn(0.0, 1.0)
    fun channel(fromValue: Int, toValue: Int): Int = (fromValue + (toValue - fromValue) * t).roundToInt().coerceIn(0, 255)
    val alpha = channel((from ushr 24) and 0xFF, (to ushr 24) and 0xFF)
    val red = channel((from ushr 16) and 0xFF, (to ushr 16) and 0xFF)
    val green = channel((from ushr 8) and 0xFF, (to ushr 8) and 0xFF)
    val blue = channel(from and 0xFF, to and 0xFF)
    return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}

private fun parseMerges(doc: Document, maxRows: Int, maxCols: Int): List<SpreadsheetMerge> {
    val merges = ArrayList<SpreadsheetMerge>()
    val pattern = Regex("^([A-Za-z]+)([0-9]+):([A-Za-z]+)([0-9]+)$")
    descendantsNamed(doc, "mergeCell").forEach { cell ->
        val ref = attr(cell, "ref").orEmpty().trim()
        val match = pattern.matchEntire(ref) ?: return@forEach
        val c1 = columnIndexOf(match.groupValues[1]) ?: return@forEach
        val r1 = match.groupValues[2].toIntOrNull() ?: return@forEach
        val c2 = columnIndexOf(match.groupValues[3]) ?: return@forEach
        val r2 = match.groupValues[4].toIntOrNull() ?: return@forEach
        if (r1 <= 0 || r2 < r1 || c1 <= 0 || c2 < c1) return@forEach
        val rs = (r1 - 1).coerceAtMost(maxRows - 1)
        val re = (r2 - 1).coerceAtMost(maxRows - 1)
        val cs = (c1 - 1).coerceAtMost(maxCols - 1)
        val ce = (c2 - 1).coerceAtMost(maxCols - 1)
        if (rs >= 0 && re >= rs && cs >= 0 && ce >= cs) merges += SpreadsheetMerge(rs, re, cs, ce)
    }
    return merges.distinct()
}

private data class XlsxFontStyle(val bold: Boolean, val italic: Boolean, val color: Int?)

private data class XlsxStyleCell(
    val numFmt: String,
    val bold: Boolean,
    val italic: Boolean,
    val textColor: Int?,
    val fillColor: Int?,
    val align: SpreadsheetAlign?,
    val borderTop: Int?,
    val borderRight: Int?,
    val borderBottom: Int?,
    val borderLeft: Int?,
    val borderTopStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderRightStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderBottomStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
    val borderLeftStyle: SpreadsheetBorderStyle = SpreadsheetBorderStyle.Thin,
)

private data class XlsxBorderSide(val color: Int, val style: SpreadsheetBorderStyle)

private data class XlsxBorders(val top: XlsxBorderSide?, val right: XlsxBorderSide?, val bottom: XlsxBorderSide?, val left: XlsxBorderSide?)

private fun xlsxBorderSide(border: Element, name: String, theme: XlsxTheme): XlsxBorderSide? {
    val element = directChildren(border, name).firstOrNull() ?: return null
    val style = attr(element, "style")?.lowercase(Locale.ROOT)
    if (style.isNullOrEmpty() || style == "none") return null
    val color = parseExcelColor(directChildren(element, "color").firstOrNull(), theme) ?: 0xFF000000.toInt()
    return XlsxBorderSide(color, parseSpreadsheetBorderStyle(style))
}


internal data class SpreadsheetIconVisual(val glyph: String, val color: Int)

/** 图标集的可视化映射：按集合类型选符号，按级别映射红/黄/绿（灰色集与 3TrafficLights2 特判）。 */
internal fun spreadsheetIconVisual(iconSet: String, level: Int, count: Int): SpreadsheetIconVisual {
    val total = count.coerceAtLeast(1)
    val index = level.coerceIn(0, total - 1)
    val name = iconSet.trim()
    val gray = name.contains("Gray") || name == "4RedToBlack"
    val glyphs: List<String> = when {
        name.endsWith("Rating") -> List(total) { "★" }
        name == "5Quarters" -> List(total) { "●" }
        name == "3Flags" -> listOf("⚑", "⚑", "⚑")
        name.contains("Arrows") -> when (total) {
            3 -> listOf("↓", "→", "↑")
            4 -> listOf("↓", "←", "→", "↑")
            else -> listOf("↓", "↘", "→", "↗", "↑")
        }
        name.contains("TrafficLights") -> List(total) { "●" }
        name.contains("Symbols") || name.contains("Signs") -> listOf("×", "!", "✓")
        else -> List(total) { "●" }
    }
    val glyph = glyphs.getOrElse(index) { glyphs.lastOrNull() ?: "●" }
    val color = when {
        gray -> {
            val grayColors = listOf(0xFF9E9E9E, 0xFF8A8A8A, 0xFF757575, 0xFF616161, 0xFF424242)
            grayColors[index.coerceAtMost(grayColors.size - 1)].toInt()
        }
        name == "3TrafficLights2" -> {
            listOf(0xFF00A050, 0xFFBF9000, 0xFFC00000).getOrElse(index) { 0xFF00A050 }.toInt()
        }
        name == "3TrafficLights1" -> {
            listOf(0xFFC00000, 0xFFBF9000, 0xFF00A050).getOrElse(index) { 0xFFC00000 }.toInt()
        }
        else -> severityColor(index, total)
    }
    return SpreadsheetIconVisual(glyph, color)
}

private fun severityColor(level: Int, count: Int): Int {
    if (count <= 1) return 0xFF00A050.toInt()
    val ratio = level.toDouble() / (count - 1)
    return when {
        ratio < 0.34 -> 0xFFC00000.toInt()
        ratio < 0.67 -> 0xFFBF9000.toInt()
        else -> 0xFF00A050.toInt()
    }
}

private data class XlsxDxfStyle(
    val fillColor: Int?,
    val textColor: Int?,
    val bold: Boolean?,
    val top: XlsxBorderSide? = null,
    val right: XlsxBorderSide? = null,
    val bottom: XlsxBorderSide? = null,
    val left: XlsxBorderSide? = null,
) {
    /** 条件格式 dxf 可能只有边框；只有存在可见样式时才注册规则。 */
    val hasVisibleStyle: Boolean
        get() = fillColor != null || textColor != null || bold == true || top != null || right != null || bottom != null || left != null
}

private data class XlsxStyles(
    val cells: List<XlsxStyleCell>,
    val dxfs: List<XlsxDxfStyle> = emptyList(),
) {
    fun cell(index: Int): XlsxStyleCell? = cells.getOrNull(index)
}

private data class XlsxTheme(val colors: List<Int?>) {
    fun color(index: Int): Int? = colors.getOrNull(index)
}

private fun parseTheme(bytes: ByteArray?): XlsxTheme {
    val doc = bytes?.let(::parseXmlDocument) ?: return XlsxTheme(emptyList())
    val scheme = descendantsNamed(doc, "clrScheme").firstOrNull() ?: return XlsxTheme(emptyList())
    val slots = mapOf(
        "lt1" to 0, "dk1" to 1, "lt2" to 2, "dk2" to 3,
        "accent1" to 4, "accent2" to 5, "accent3" to 6, "accent4" to 7,
        "accent5" to 8, "accent6" to 9, "hlink" to 10, "folHlink" to 11,
    )
    val colors = arrayOfNulls<Int>(12)
    val children = scheme.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node !is Element) continue
        val slot = slots[node.localName ?: node.nodeName.substringAfter(':')] ?: continue
        val colorEl = directChildren(node, "srgbClr").firstOrNull() ?: directChildren(node, "sysClr").firstOrNull()
        val hex = colorEl?.let { attr(it, "val") ?: attr(it, "lastClr") }.orEmpty()
        colors[slot] = parseHexArgb(hex)
    }
    return XlsxTheme(colors.toList())
}

private fun parseHexArgb(hex: String): Int? {
    val cleaned = hex.trim().removePrefix("#")
    return when (cleaned.length) {
        6 -> runCatching { 0xFF000000.toInt() or cleaned.toInt(16) }.getOrNull()
        8 -> runCatching { cleaned.toLong(16).toInt() }.getOrNull()
        else -> null
    }
}

private fun parseExcelColor(element: Element?, theme: XlsxTheme): Int? {
    if (element == null) return null
    val rgb = attr(element, "rgb")?.trim().orEmpty()
    if (rgb.isNotEmpty()) return parseHexArgb(rgb)
    val themeIndex = attr(element, "theme")?.toIntOrNull()
    if (themeIndex != null) {
        val base = theme.color(themeIndex) ?: return null
        val tint = attr(element, "tint")?.toDoubleOrNull() ?: 0.0
        return applyExcelTint(base, tint)
    }
    val indexed = attr(element, "indexed")?.toIntOrNull() ?: return null
    return legacyIndexedColor(indexed)
}

private fun applyExcelTint(color: Int, tint: Double): Int {
    val alpha = (color ushr 24) and 0xFF
    fun channel(value: Int): Int {
        val adjusted = if (tint < 0.0) value * (1.0 + tint) else value + (255 - value) * tint
        return adjusted.coerceIn(0.0, 255.0).roundToInt()
    }
    val r = channel((color ushr 16) and 0xFF)
    val g = channel((color ushr 8) and 0xFF)
    val b = channel(color and 0xFF)
    return (alpha shl 24) or (r shl 16) or (g shl 8) or b
}

private fun legacyIndexedColor(index: Int): Int? = when (index) {
    0 -> 0xFF000000.toInt()
    1 -> 0xFFFFFFFF.toInt()
    2 -> 0xFFFF0000.toInt()
    3 -> 0xFF00FF00.toInt()
    4 -> 0xFF0000FF.toInt()
    5 -> 0xFFFFFF00.toInt()
    6 -> 0xFFFF00FF.toInt()
    7 -> 0xFF00FFFF.toInt()
    else -> null
}

private fun parseStyles(bytes: ByteArray?, theme: XlsxTheme): XlsxStyles {
    val doc = bytes?.let(::parseXmlDocument) ?: return XlsxStyles(emptyList())
    val customFormats = HashMap<Int, String>()
    descendantsNamed(doc, "numFmt").forEach { fmt ->
        val id = attr(fmt, "numFmtId")?.toIntOrNull()
        val code = attr(fmt, "formatCode")
        if (id != null && code != null) customFormats[id] = code
    }
    val fonts = ArrayList<XlsxFontStyle>()
    descendantsNamed(doc, "fonts").firstOrNull()?.let { fontsElement ->
        directChildren(fontsElement, "font").forEach { font ->
            val boldElement = directChildren(font, "b").firstOrNull()
            val italicElement = directChildren(font, "i").firstOrNull()
            val boldVal = boldElement?.let { attr(it, "val") }?.lowercase(Locale.ROOT)
            val italicVal = italicElement?.let { attr(it, "val") }?.lowercase(Locale.ROOT)
            fonts += XlsxFontStyle(
                bold = boldElement != null && boldVal != "0" && boldVal != "false",
                italic = italicElement != null && italicVal != "0" && italicVal != "false",
                color = parseExcelColor(directChildren(font, "color").firstOrNull(), theme),
            )
        }
    }
    val fills = ArrayList<Int?>()
    descendantsNamed(doc, "fills").firstOrNull()?.let { fillsElement ->
        directChildren(fillsElement, "fill").forEach { fill ->
            val pattern = directChildren(fill, "patternFill").firstOrNull()
            val type = pattern?.let { attr(it, "patternType") }?.lowercase(Locale.ROOT)
            fills += if (type == "solid") {
                parseExcelColor(pattern?.let { directChildren(it, "fgColor").firstOrNull() }, theme)
            } else {
                null
            }
        }
    }
    val borders = ArrayList<XlsxBorders>()
    descendantsNamed(doc, "borders").firstOrNull()?.let { bordersElement ->
        directChildren(bordersElement, "border").forEach { border ->
            borders += XlsxBorders(
                xlsxBorderSide(border, "top", theme),
                xlsxBorderSide(border, "right", theme),
                xlsxBorderSide(border, "bottom", theme),
                xlsxBorderSide(border, "left", theme),
            )
        }
    }
    val cells = ArrayList<XlsxStyleCell>()
    descendantsNamed(doc, "cellXfs").firstOrNull()?.let { xfs ->
        directChildren(xfs, "xf").forEach { xf ->
            val numFmtId = attr(xf, "numFmtId")?.toIntOrNull() ?: 0
            val fontId = attr(xf, "fontId")?.toIntOrNull() ?: 0
            val fillId = attr(xf, "fillId")?.toIntOrNull() ?: 0
            val borderId = attr(xf, "borderId")?.toIntOrNull() ?: 0
            val font = fonts.getOrNull(fontId)
            val border = borders.getOrNull(borderId)
            val alignRaw = directChildren(xf, "alignment").firstOrNull()
                ?.let { attr(it, "horizontal") }?.lowercase(Locale.ROOT)
            val align = when (alignRaw) {
                "left", "start" -> SpreadsheetAlign.Left
                "center" -> SpreadsheetAlign.Center
                "right", "end" -> SpreadsheetAlign.Right
                else -> null
            }
            val code = customFormats[numFmtId] ?: builtinExcelNumberFormat(numFmtId) ?: "General"
            cells += XlsxStyleCell(
                code, font?.bold == true, font?.italic == true, font?.color, fills.getOrNull(fillId), align,
                border?.top?.color, border?.right?.color, border?.bottom?.color, border?.left?.color,
                border?.top?.style ?: SpreadsheetBorderStyle.Thin,
                border?.right?.style ?: SpreadsheetBorderStyle.Thin,
                border?.bottom?.style ?: SpreadsheetBorderStyle.Thin,
                border?.left?.style ?: SpreadsheetBorderStyle.Thin,
            )
        }
    }
    val dxfs = ArrayList<XlsxDxfStyle>()
    descendantsNamed(doc, "dxfs").firstOrNull()?.let { dxfsElement ->
        directChildren(dxfsElement, "dxf").forEach { dxf ->
            val font = directChildren(dxf, "font").firstOrNull()
            val boldElement = font?.let { directChildren(it, "b").firstOrNull() }
            val boldVal = boldElement?.let { attr(it, "val") }?.lowercase(Locale.ROOT)
            val bold = if (boldElement != null) boldVal != "0" && boldVal != "false" else null
            val textColor = font?.let { parseExcelColor(directChildren(it, "color").firstOrNull(), theme) }
            val fill = directChildren(dxf, "fill").firstOrNull()
            val pattern = fill?.let { directChildren(it, "patternFill").firstOrNull() }
            val patternType = pattern?.let { attr(it, "patternType") }?.lowercase(Locale.ROOT)
            val fillColor = if (patternType == "solid") {
                parseExcelColor(pattern?.let { directChildren(it, "fgColor").firstOrNull() }, theme)
            } else {
                null
            }
            val border = directChildren(dxf, "border").firstOrNull()
            dxfs += XlsxDxfStyle(
                fillColor = fillColor,
                textColor = textColor,
                bold = bold,
                top = border?.let { xlsxBorderSide(it, "top", theme) },
                right = border?.let { xlsxBorderSide(it, "right", theme) },
                bottom = border?.let { xlsxBorderSide(it, "bottom", theme) },
                left = border?.let { xlsxBorderSide(it, "left", theme) },
            )
        }
    }
    return XlsxStyles(cells, dxfs)
}

private fun builtinExcelNumberFormat(id: Int): String? = when (id) {
    0 -> "General"
    1 -> "0"
    2 -> "0.00"
    3 -> "#,##0"
    4 -> "#,##0.00"
    9 -> "0%"
    10 -> "0.00%"
    11 -> "0.00E+00"
    14 -> "m/d/yy"
    15 -> "d-mmm-yy"
    16 -> "d-mmm"
    17 -> "mmm-yy"
    18 -> "h:mm AM/PM"
    19 -> "h:mm:ss AM/PM"
    20 -> "h:mm"
    21 -> "h:mm:ss"
    22 -> "m/d/yy h:mm"
    45 -> "mm:ss"
    46 -> "[h]:mm:ss"
    47 -> "mmss.0"
    49 -> "@"
    else -> null
}

private fun parseCell(cell: Element, sharedStrings: List<String>, styles: XlsxStyles): SpreadsheetCell? {
    val type = attr(cell, "t").orEmpty()
    val value = directChild(cell, "v")?.textContent.orEmpty()
    val formula = directChild(cell, "f")?.textContent.orEmpty().trim()
    val style = styles.cell(attr(cell, "s")?.toIntOrNull() ?: 0)
    val formatCode = style?.numFmt ?: "General"
    return when (type) {
        "s" -> {
            val index = value.trim().toIntOrNull()
            styleSpreadsheetCell(if (index != null) sharedStrings.getOrElse(index) { "" } else "", style = style)
        }
        "inlineStr" -> {
            val inline = directChild(cell, "is")
            styleSpreadsheetCell(if (inline != null) richTextOf(inline) else value, style = style)
        }
        "str" -> styleSpreadsheetCell(value, style = style)
        "b" -> styleSpreadsheetCell(
            when (value.trim()) {
                "1" -> "TRUE"
                "0" -> "FALSE"
                else -> value
            },
            style = style,
        )
        "e" -> styleSpreadsheetCell(value, error = true, style = style)
        else -> {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                val numericValue = trimmed.toDoubleOrNull()
                if (numericValue != null) {
                    val formatted = formatExcelNumber(numericValue, formatCode) ?: trimmed
                    styleSpreadsheetCell(formatted, numeric = true, style = style)
                } else {
                    styleSpreadsheetCell(trimmed, style = style)
                }
            } else if (formula.isNotEmpty()) {
                styleSpreadsheetCell("=" + formula, numeric = false, style = style)
            } else {
                SpreadsheetCell("")
            }
        }
    }
}

private fun parseSpreadsheetBorderStyle(style: String): SpreadsheetBorderStyle = when (style) {
    "medium" -> SpreadsheetBorderStyle.Medium
    "thick" -> SpreadsheetBorderStyle.Thick
    "double" -> SpreadsheetBorderStyle.Double
    "dashed", "mediumdashed", "dashdot", "mediumdashdot", "dashdotdot", "mediumdashdotdot", "slantdashdot" ->
        SpreadsheetBorderStyle.Dashed
    "dotted" -> SpreadsheetBorderStyle.Dotted
    else -> SpreadsheetBorderStyle.Thin
}

internal fun spreadsheetBorderDashPattern(style: SpreadsheetBorderStyle): FloatArray? = when (style) {
    SpreadsheetBorderStyle.Dashed -> floatArrayOf(6f, 4f)
    SpreadsheetBorderStyle.Dotted -> floatArrayOf(2f, 3f)
    else -> null
}

private fun styleSpreadsheetCell(
    text: String,
    numeric: Boolean = false,
    error: Boolean = false,
    style: XlsxStyleCell?,
): SpreadsheetCell = SpreadsheetCell(
    text = text,
    numeric = numeric,
    error = error,
    bold = style?.bold == true,
    italic = style?.italic == true,
    textColor = style?.textColor,
    fillColor = style?.fillColor,
    align = style?.align,
    borderTop = style?.borderTop,
    borderRight = style?.borderRight,
    borderBottom = style?.borderBottom,
    borderLeft = style?.borderLeft,
    borderTopStyle = style?.borderTopStyle ?: SpreadsheetBorderStyle.Thin,
    borderRightStyle = style?.borderRightStyle ?: SpreadsheetBorderStyle.Thin,
    borderBottomStyle = style?.borderBottomStyle ?: SpreadsheetBorderStyle.Thin,
    borderLeftStyle = style?.borderLeftStyle ?: SpreadsheetBorderStyle.Thin,
)

/**
 * 应用 xlsx 数字/日期格式码（Web 预览用 FortuneSheet format 对齐）：支持常用内建格式、
 * 正/负/零分段、千分位、小数位、百分比、科学计数、货币前缀与常见 y/m/d/h/s/AM-PM 日期时间。
 * 返回 null 表示 General 或无法识别（调用方保留原始数值文本）。
 */
internal fun formatExcelNumber(value: Double, formatCode: String): String? {
    if (!value.isFinite()) return null
    val code = formatCode.trim()
    if (code.isEmpty() || code.equals("General", ignoreCase = true) || code == "@") return null
    val sections = splitExcelFormatSections(code)
    if (sections.isEmpty()) return null
    val negative = value < 0.0
    val section = when {
        negative && sections.size >= 2 -> sections[1]
        value == 0.0 && sections.size >= 3 -> sections[2]
        else -> sections[0]
    }
    if (section.isBlank()) return null
    val numericValue = if (negative && sections.size >= 2) -value else value
    val tokens = tokenizeExcelDate(section)
    if (tokens.any { it is ExcelDateFormatToken.Field }) {
        return if (numericValue < 0.0) null else formatExcelDate(numericValue, tokens)
    }
    return formatExcelNumeric(numericValue, section)
}

private fun splitExcelFormatSections(format: String): List<String> {
    val sections = ArrayList<String>()
    val current = StringBuilder()
    var i = 0
    while (i < format.length) {
        val ch = format[i]
        when (ch) {
            '"' -> {
                current.append(ch)
                i++
                while (i < format.length && format[i] != '"') {
                    current.append(format[i])
                    i++
                }
                if (i < format.length) {
                    current.append(format[i])
                    i++
                }
            }
            '\\' -> {
                current.append(ch)
                if (i + 1 < format.length) {
                    current.append(format[i + 1])
                    i += 2
                } else {
                    i++
                }
            }
            ';' -> {
                sections += current.toString()
                current.clear()
                i++
            }
            else -> {
                current.append(ch)
                i++
            }
        }
    }
    sections += current.toString()
    return sections
}

private sealed interface ExcelDateFormatToken {
    data class Literal(val text: String) : ExcelDateFormatToken
    data class Field(val field: ExcelDateField, val length: Int) : ExcelDateFormatToken
}

private enum class ExcelDateField {
    Year, Month, Day, Hour, Minute, Second, Weekday, AmPm, ElapsedHours, ElapsedMinutes, ElapsedSeconds,
}

private fun tokenizeExcelDate(format: String): List<ExcelDateFormatToken> {
    val tokens = ArrayList<ExcelDateFormatToken>()
    val literal = StringBuilder()
    fun flushLiteral() {
        if (literal.isNotEmpty()) {
            tokens += ExcelDateFormatToken.Literal(literal.toString())
            literal.clear()
        }
    }
    var i = 0
    while (i < format.length) {
        val ch = format[i]
        when {
            ch == '"' -> {
                i++
                while (i < format.length && format[i] != '"') {
                    literal.append(format[i])
                    i++
                }
                if (i < format.length) i++
            }
            ch == '\\' -> {
                if (i + 1 < format.length) {
                    literal.append(format[i + 1])
                    i += 2
                } else {
                    i++
                }
            }
            ch == '_' || ch == '*' -> i += 2
            ch == '[' -> {
                val end = format.indexOf(']', i + 1)
                if (end < 0) {
                    i++
                } else {
                    val content = format.substring(i + 1, end).trim().lowercase(Locale.ROOT)
                    if (content.isNotEmpty() && content.all { it == 'h' }) {
                        flushLiteral()
                        tokens += ExcelDateFormatToken.Field(ExcelDateField.ElapsedHours, content.length)
                    } else if (content.isNotEmpty() && content.all { it == 'm' }) {
                        flushLiteral()
                        tokens += ExcelDateFormatToken.Field(ExcelDateField.ElapsedMinutes, content.length)
                    } else if (content.isNotEmpty() && content.all { it == 's' }) {
                        flushLiteral()
                        tokens += ExcelDateFormatToken.Field(ExcelDateField.ElapsedSeconds, content.length)
                    }
                    i = end + 1
                }
            }
            format.regionMatches(i, "am/pm", 0, 5, ignoreCase = true) -> {
                flushLiteral()
                tokens += ExcelDateFormatToken.Field(ExcelDateField.AmPm, 5)
                i += 5
            }
            format.regionMatches(i, "a/p", 0, 3, ignoreCase = true) -> {
                flushLiteral()
                tokens += ExcelDateFormatToken.Field(ExcelDateField.AmPm, 3)
                i += 3
            }
            ch.lowercaseChar() in "ymdhs" -> {
                flushLiteral()
                val lower = ch.lowercaseChar()
                var run = 1
                while (i + run < format.length && format[i + run].lowercaseChar() == lower) run++
                val field = when (lower) {
                    'y' -> ExcelDateField.Year
                    'm' -> ExcelDateField.Month
                    'd' -> ExcelDateField.Day
                    'h' -> ExcelDateField.Hour
                    's' -> ExcelDateField.Second
                    else -> null
                }
                if (field != null) tokens += ExcelDateFormatToken.Field(field, run)
                i += run
            }
            else -> {
                literal.append(ch)
                i++
            }
        }
    }
    flushLiteral()
    return tokens
}

private fun excelSerialDateTime(serial: Double): LocalDateTime? {
    if (!serial.isFinite() || serial < 0.0) return null
    val wholeDays = kotlin.math.floor(serial).toLong()
    val fraction = serial - wholeDays.toDouble()
    // Excel 1900 date system: serial 1=1900-01-01; the fictitious 1900-02-29 shifts later serials.
    val base = if (wholeDays < 60L) LocalDate.of(1899, 12, 31) else LocalDate.of(1899, 12, 30)
    var date = base.plusDays(wholeDays)
    val seconds = Math.round(fraction * 86_400.0)
    val extraDays = seconds / 86_400
    date = date.plusDays(extraDays)
    val daySeconds = seconds - extraDays * 86_400
    return date.atStartOfDay().plusSeconds(daySeconds)
}

private val EXCEL_MONTHS_SHORT = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val EXCEL_MONTHS_FULL = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
private val EXCEL_WEEKDAYS_SHORT = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val EXCEL_WEEKDAYS_FULL = arrayOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

private fun formatExcelDate(serial: Double, tokens: List<ExcelDateFormatToken>): String? {
    val dateTime = excelSerialDateTime(serial) ?: return null
    val fields = tokens.map { (it as? ExcelDateFormatToken.Field)?.field }
    val adjusted = tokens.mapIndexed { index, token ->
        if (token is ExcelDateFormatToken.Field && token.field == ExcelDateField.Month && token.length <= 2) {
            val previous = fields.subList(0, index).lastOrNull { it != null }
            val next = fields.drop(index + 1).firstOrNull { it != null }
            val minute = previous == ExcelDateField.Hour || previous == ExcelDateField.ElapsedHours ||
                next == ExcelDateField.Second || next == ExcelDateField.ElapsedSeconds
            if (minute) ExcelDateFormatToken.Field(ExcelDateField.Minute, token.length) else token
        } else {
            token
        }
    }
    val hasAmPm = adjusted.any { it is ExcelDateFormatToken.Field && it.field == ExcelDateField.AmPm }
    val out = StringBuilder()
    val totalSeconds = Math.round(serial * 86_400.0)
    adjusted.forEach { token ->
        when (token) {
            is ExcelDateFormatToken.Literal -> out.append(token.text)
            is ExcelDateFormatToken.Field -> when (token.field) {
                ExcelDateField.Year -> {
                    if (token.length <= 2) out.append(String.format(Locale.US, "%02d", dateTime.year % 100))
                    else out.append(String.format(Locale.US, "%04d", dateTime.year))
                }
                ExcelDateField.Month -> {
                    val month = dateTime.monthValue
                    when (token.length) {
                        1 -> out.append(month)
                        2 -> out.append(String.format(Locale.US, "%02d", month))
                        3 -> out.append(EXCEL_MONTHS_SHORT[(month - 1).coerceIn(0, 11)])
                        4 -> out.append(EXCEL_MONTHS_FULL[(month - 1).coerceIn(0, 11)])
                        else -> out.append(EXCEL_MONTHS_FULL[(month - 1).coerceIn(0, 11)].take(1))
                    }
                }
                ExcelDateField.Day -> {
                    val day = dateTime.dayOfMonth
                    when (token.length) {
                        1 -> out.append(day)
                        2 -> out.append(String.format(Locale.US, "%02d", day))
                        3 -> out.append(EXCEL_WEEKDAYS_SHORT[(dateTime.dayOfWeek.value - 1).coerceIn(0, 6)])
                        else -> out.append(EXCEL_WEEKDAYS_FULL[(dateTime.dayOfWeek.value - 1).coerceIn(0, 6)])
                    }
                }
                ExcelDateField.Hour -> {
                    val hour = if (hasAmPm) ((dateTime.hour + 11) % 12) + 1 else dateTime.hour
                    if (token.length >= 2) out.append(String.format(Locale.US, "%02d", hour)) else out.append(hour)
                }
                ExcelDateField.Minute -> {
                    if (token.length >= 2) out.append(String.format(Locale.US, "%02d", dateTime.minute)) else out.append(dateTime.minute)
                }
                ExcelDateField.Second -> {
                    if (token.length >= 2) out.append(String.format(Locale.US, "%02d", dateTime.second)) else out.append(dateTime.second)
                }
                ExcelDateField.Weekday -> out.append(EXCEL_WEEKDAYS_SHORT[(dateTime.dayOfWeek.value - 1).coerceIn(0, 6)])
                ExcelDateField.AmPm -> {
                    val pm = dateTime.hour >= 12
                    if (token.length == 3) out.append(if (pm) "P" else "A") else out.append(if (pm) "PM" else "AM")
                }
                ExcelDateField.ElapsedHours -> out.append((totalSeconds / 3600).toString().padStart(token.length, '0'))
                ExcelDateField.ElapsedMinutes -> out.append((totalSeconds / 60).toString().padStart(token.length, '0'))
                ExcelDateField.ElapsedSeconds -> out.append(totalSeconds.toString().padStart(token.length, '0'))
            }
        }
    }
    return out.toString()
}

/** 定位数字格式占位符范围，跳过引号字符串、方括号（颜色/条件/货币/区域码）与转义字符。 */
private fun excelNumericRange(section: String): Pair<Int, Int>? {
    var first = -1
    var last = -1
    var i = 0
    while (i < section.length) {
        val ch = section[i]
        when {
            ch == '"' -> {
                i++
                while (i < section.length && section[i] != '"') i++
                if (i < section.length) i++
            }
            ch == '[' -> {
                val end = section.indexOf(']', i + 1)
                i = if (end < 0) i + 1 else end + 1
            }
            ch == '_' || ch == '*' || ch == '\\' -> i += 2
            ch == '0' || ch == '#' || ch == '?' -> {
                if (first < 0) first = i
                last = i
                i++
            }
            else -> i++
        }
    }
    return if (first >= 0 && last >= first) first to last else null
}

private fun formatExcelNumeric(value: Double, section: String): String? {
    var percent = false
    var inQuote = false
    var i = 0
    while (i < section.length) {
        val ch = section[i]
        if (ch == '"') inQuote = !inQuote
        else if (ch == '%' && !inQuote) percent = true
        else if (ch == '\\') i++
        i++
    }
    val range = excelNumericRange(section) ?: return null
    val numericStart = range.first
    val numericEnd = range.second
    val pattern = section.substring(numericStart, numericEnd + 1)
    val dotAt = pattern.indexOf('.')
    var decimals = 0
    if (dotAt >= 0) {
        for (index in dotAt + 1 until pattern.length) {
            if (pattern[index] == '0' || pattern[index] == '#' || pattern[index] == '?') decimals++ else break
        }
    }
    decimals = decimals.coerceIn(0, 10)
    val thousands = pattern.contains(',')
    val scientific = pattern.contains("E+") || pattern.contains("e+") || pattern.contains("E-") || pattern.contains("e-")
    val core = if (percent) value * 100.0 else value
    val formatted = when {
        scientific -> String.format(Locale.US, "%." + decimals + "E", core)
        thousands -> String.format(Locale.US, "%,." + decimals + "f", core)
        else -> String.format(Locale.US, "%." + decimals + "f", core)
    }
    val prefix = excelLiteralText(section.substring(0, numericStart))
    val suffix = excelLiteralText(section.substring(numericEnd + 1))
    return prefix + formatted + suffix
}

private fun excelLiteralText(raw: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        when (ch) {
            '"' -> {
                i++
                while (i < raw.length && raw[i] != '"') {
                    out.append(raw[i])
                    i++
                }
                if (i < raw.length) i++
            }
            '\\' -> {
                if (i + 1 < raw.length) out.append(raw[i + 1])
                i += 2
            }
            '_', '*' -> i += 2
            '[' -> {
                val end = raw.indexOf(']', i + 1)
                if (end < 0) {
                    i++
                } else {
                    val content = raw.substring(i + 1, end)
                    when {
                        content.contains('$') -> out.append('$')
                        content.startsWith("¥") -> out.append('¥')
                        content.startsWith("€") -> out.append('€')
                    }
                    i = end + 1
                }
            }
            else -> {
                out.append(ch)
                i++
            }
        }
    }
    return out.toString()
}

private fun descendantsNamed(root: Node, localName: String): List<Element> {
    val nodes = when (root) {
        is Element -> root.getElementsByTagNameNS("*", localName)
        is Document -> root.getElementsByTagNameNS("*", localName)
        else -> return emptyList()
    }
    val result = ArrayList<Element>(nodes.length)
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        if (node is Element) result += node
    }
    return result
}

private fun directChildren(parent: Element, localName: String): List<Element> {
    val result = ArrayList<Element>()
    val children = parent.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node is Element) {
            val name = node.localName ?: node.nodeName.substringAfter(':')
            if (name == localName) result += node
        }
    }
    return result
}

private fun directChild(parent: Element, localName: String): Element? = directChildren(parent, localName).firstOrNull()

private fun attr(element: Element, localName: String): String? {
    val attributes = element.attributes
    for (i in 0 until attributes.length) {
        val node = attributes.item(i)
        val name = node.localName ?: node.nodeName.substringAfter(':')
        if (name == localName) return node.nodeValue
    }
    return null
}

/** 单元格引用（如 C12 / AA3）的列号（1 起）；无字母返回 null。 */
private fun columnIndexOf(ref: String): Int? {
    var value = 0
    var sawLetter = false
    for (ch in ref) {
        val upper = ch.uppercaseChar()
        if (upper in 'A'..'Z') {
            sawLetter = true
            value = value * 26 + (upper - 'A' + 1)
            if (value > 100_000) return null
        } else {
            break
        }
    }
    return if (sawLetter) value else null
}
