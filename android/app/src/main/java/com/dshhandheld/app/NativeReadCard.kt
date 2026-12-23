package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * read 工具结果 meta（对齐 Web readMeta）：
 * {path:string, offset:int>=1, totalLines:int>=0, lines:[{number:int>=1 递增且<=totalLines, text:string}], lang?:string}
 * 结构不合法返回 null，由调用方回退纯文本内容。
 */
internal data class ReadCardLine(val number: Int, val text: String)

internal data class ReadCardMeta(
    val path: String,
    val offset: Int,
    val lines: List<ReadCardLine>,
    val totalLines: Int,
    val lang: String = "",
)

private fun parseWholeInt(raw: Any?): Int? {
    val number = raw as? Number ?: return null
    val d = number.toDouble()
    if (d % 1.0 != 0.0 || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
    return d.toInt()
}

internal fun parseReadMeta(metaJson: String?): ReadCardMeta? {
    val meta = parseJsonObject(metaJson) ?: return null
    val path = meta.opt("path") as? String ?: return null
    val offset = parseWholeInt(meta.opt("offset")) ?: return null
    if (offset < 1) return null
    val totalLines = parseWholeInt(meta.opt("totalLines")) ?: return null
    if (totalLines < 0) return null
    val langRaw = meta.opt("lang")
    val lang = when {
        langRaw == null || langRaw == JSONObject.NULL -> ""
        langRaw is String -> langRaw
        else -> return null
    }
    val rawLines = meta.opt("lines") as? JSONArray ?: return null
    val lines = ArrayList<ReadCardLine>()
    var previous = offset - 1
    for (i in 0 until rawLines.length()) {
        val item = rawLines.opt(i) as? JSONObject ?: return null
        val number = parseWholeInt(item.opt("number")) ?: return null
        if (number < 1 || number <= previous || number > totalLines) return null
        val text = item.opt("text") as? String ?: return null
        previous = number
        lines += ReadCardLine(number, text)
    }
    return ReadCardMeta(path = path, offset = offset, lines = lines, totalLines = totalLines, lang = lang)
}

/** Web read.window：窗口行数少于 totalLines 时显示「显示 N / total 行」。 */
internal fun readWindowLabel(card: ReadCardMeta): String? =
    if (card.lines.isNotEmpty() && card.lines.size < card.totalLines) "显示 " + card.lines.size + " / " + card.totalLines + " 行" else null

/** 按 meta 行号格式化带行号的只读内容（右侧补空格对齐行号）。 */
internal fun formatReadCardLines(card: ReadCardMeta): String {
    if (card.lines.isEmpty()) return ""
    val width = card.lines.maxOf { it.number.toString().length }
    return card.lines.joinToString("\n") { line -> line.number.toString().padStart(width) + "  " + line.text }
}
