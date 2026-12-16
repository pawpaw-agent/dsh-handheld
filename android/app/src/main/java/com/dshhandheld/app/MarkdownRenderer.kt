package com.dshhandheld.app

/** Lightweight Markdown model for native chat bubbles (no external dependency). */
sealed interface MarkdownBlock {
    data class Paragraph(val spans: List<MarkdownSpan>) : MarkdownBlock
    data class Heading(val level: Int, val spans: List<MarkdownSpan>) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class BulletItem(val spans: List<MarkdownSpan>) : MarkdownBlock
    data class OrderedItem(val number: Int, val spans: List<MarkdownSpan>) : MarkdownBlock
}

data class MarkdownSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
)

/** Parse the common Markdown subset produced by assistant messages. */
fun parseMarkdown(source: String): List<MarkdownBlock> {
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = ArrayList<MarkdownBlock>()
    var index = 0
    while (index < lines.size) {
        val trimmed = lines[index].trim()
        if (trimmed.isEmpty()) {
            index++
            continue
        }
        if (trimmed.startsWith("```")) {
            val language = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            index++
            while (index < lines.size) {
                val current = lines[index]
                if (current.trim() == "```") {
                    index++
                    break
                }
                if (code.isNotEmpty()) code.append('\n')
                code.append(current)
                index++
            }
            blocks += MarkdownBlock.CodeBlock(language, code.toString())
            continue
        }
        val heading = parseHeading(trimmed)
        if (heading != null) {
            blocks += heading
            index++
            continue
        }
        if (trimmed.startsWith("> ")) {
            blocks += MarkdownBlock.Paragraph(parseInline(trimmed.removePrefix("> ").trim()))
            index++
            continue
        }
        val bullet = parseBullet(trimmed)
        if (bullet != null) {
            blocks += MarkdownBlock.BulletItem(parseInline(bullet))
            index++
            continue
        }
        val ordered = parseOrdered(trimmed)
        if (ordered != null) {
            blocks += MarkdownBlock.OrderedItem(ordered.first, parseInline(ordered.second))
            index++
            continue
        }
        val paragraph = StringBuilder(trimmed)
        index++
        while (index < lines.size) {
            val next = lines[index].trim()
            if (next.isEmpty() || next.startsWith("```") || next.startsWith("> ") ||
                parseHeading(next) != null || parseBullet(next) != null || parseOrdered(next) != null
            ) {
                break
            }
            paragraph.append('\n').append(next)
            index++
        }
        blocks += MarkdownBlock.Paragraph(parseInline(paragraph.toString()))
    }
    return blocks
}

private fun parseHeading(trimmed: String): MarkdownBlock.Heading? {
    var level = 0
    while (level < trimmed.length && level < 6 && trimmed[level] == '#') level++
    if (level == 0 || trimmed.length <= level || trimmed[level] != ' ') return null
    val text = trimmed.substring(level + 1).trim()
    if (text.isEmpty()) return null
    return MarkdownBlock.Heading(level, parseInline(text))
}

private fun parseBullet(trimmed: String): String? {
    if (trimmed.length < 2) return null
    if ((trimmed[0] == '-' || trimmed[0] == '*' || trimmed[0] == '+') && trimmed[1] == ' ') {
        return trimmed.substring(2).trimStart()
    }
    return null
}

private fun parseOrdered(trimmed: String): Pair<Int, String>? {
    var i = 0
    while (i < trimmed.length && trimmed[i].isDigit()) i++
    if (i == 0 || i + 1 >= trimmed.length || trimmed[i] != '.' || trimmed[i + 1] != ' ') return null
    val number = trimmed.substring(0, i).toIntOrNull() ?: return null
    return number to trimmed.substring(i + 2).trimStart()
}

private fun parseInline(source: String): List<MarkdownSpan> {
    val spans = ArrayList<MarkdownSpan>()
    val plain = StringBuilder()
    fun flushPlain() {
        if (plain.isNotEmpty()) {
            spans += MarkdownSpan(plain.toString())
            plain.setLength(0)
        }
    }
    var i = 0
    while (i < source.length) {
        val ch = source[i]
        if (ch == '`') {
            val end = source.indexOf('`', i + 1)
            if (end > i + 1) {
                flushPlain()
                spans += MarkdownSpan(source.substring(i + 1, end), code = true)
                i = end + 1
                continue
            }
        }
        if (ch == '*' && i + 1 < source.length && source[i + 1] == '*') {
            val end = source.indexOf("**", i + 2)
            if (end > i + 2) {
                flushPlain()
                spans += MarkdownSpan(source.substring(i + 2, end), bold = true)
                i = end + 2
                continue
            }
        }
        if (ch == '*') {
            val end = source.indexOf('*', i + 1)
            if (end > i + 1) {
                val inner = source.substring(i + 1, end)
                if (inner.isNotEmpty() && !inner.startsWith("*") && !inner.endsWith("*")) {
                    flushPlain()
                    spans += MarkdownSpan(inner, italic = true)
                    i = end + 1
                    continue
                }
            }
        }
        plain.append(ch)
        i++
    }
    flushPlain()
    return spans
}