package com.dshhandheld.app

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.TreeMap
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** 一个表格单元格；numeric 仅用于右对齐，error 用于错误值着色。 */
internal data class SpreadsheetCell(
    val text: String,
    val numeric: Boolean = false,
    val error: Boolean = false,
)

/** 一个工作表（行/列从 0 起；行内短数组按空单元格处理）。 */
internal data class SpreadsheetSheet(val name: String, val rows: List<List<SpreadsheetCell>>) {
    val rowCount: Int get() = rows.size
    val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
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
        val parsed = parseSheet(sheetBytes, sharedStrings, maxRows, maxCols, cellBudget)
            ?: return XlsxParseResult.Error("工作表 " + name + " 无法解析")
        if (parsed.truncated || parsed.cellCount > cellBudget) {
            truncated = true
            cellBudget = (cellBudget - parsed.cellCount).coerceAtLeast(0)
        } else {
            cellBudget -= parsed.cellCount
        }
        sheets += SpreadsheetSheet(name, parsed.rows)
    }
    return XlsxParseResult.Ok(SpreadsheetWorkbook(sheets, truncated))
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

private data class ParsedSheet(val rows: List<List<SpreadsheetCell>>, val cellCount: Int, val truncated: Boolean)

private fun parseSheet(
    bytes: ByteArray,
    sharedStrings: List<String>,
    maxRows: Int,
    maxCols: Int,
    maxCells: Int,
): ParsedSheet? {
    val doc = parseXmlDocument(bytes) ?: return null
    val sheetData = descendantsNamed(doc, "sheetData").firstOrNull() ?: return ParsedSheet(emptyList(), 0, false)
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
            val cell = parseCell(cellElement, sharedStrings)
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
    return ParsedSheet(result, cellCount, truncated)
}

private fun parseCell(cell: Element, sharedStrings: List<String>): SpreadsheetCell? {
    val type = attr(cell, "t").orEmpty()
    val value = directChild(cell, "v")?.textContent.orEmpty()
    val formula = directChild(cell, "f")?.textContent.orEmpty().trim()
    return when (type) {
        "s" -> {
            val index = value.trim().toIntOrNull()
            SpreadsheetCell(if (index != null) sharedStrings.getOrElse(index) { "" } else "")
        }
        "inlineStr" -> {
            val inline = directChild(cell, "is")
            SpreadsheetCell(if (inline != null) richTextOf(inline) else value)
        }
        "str" -> SpreadsheetCell(value)
        "b" -> SpreadsheetCell(
            when (value.trim()) {
                "1" -> "TRUE"
                "0" -> "FALSE"
                else -> value
            },
        )
        "e" -> SpreadsheetCell(value, error = true)
        else -> {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                val numeric = trimmed.toDoubleOrNull() != null
                SpreadsheetCell(if (numeric) trimmed else value, numeric = numeric)
            } else if (formula.isNotEmpty()) {
                SpreadsheetCell("=" + formula, numeric = false)
            } else {
                SpreadsheetCell("")
            }
        }
    }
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
