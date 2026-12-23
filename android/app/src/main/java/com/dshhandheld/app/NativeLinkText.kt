package com.dshhandheld.app

internal data class WebLinkSegment(val text: String, val url: String? = null)

private val WEB_LINK_REGEX = Regex("""https?://[^\s<>"'，。；、）】]+ """.trim(), RegexOption.IGNORE_CASE)

/** 删除行尾标点（链接结尾的 . , ; : ! ? 与右括号），保留 URL 内路径/查询串。 */
private fun trimWebLinkUrl(raw: String): String = raw.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')

/** 把纯文本（用户气泡）切成普通文本与 http(s) 链接片段；链接末尾常见标点不吞入 URL。 */
internal fun webLinkSegments(text: String): List<WebLinkSegment> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<WebLinkSegment>()
    var cursor = 0
    for (match in WEB_LINK_REGEX.findAll(text)) {
        val end = match.range.last + 1
        val raw = match.value
        val url = trimWebLinkUrl(raw)
        if (url.length < "http://".length || !url.contains("://")) continue
        if (match.range.first > cursor) out += WebLinkSegment(text.substring(cursor, match.range.first))
        out += WebLinkSegment(url, url)
        val trailing = raw.substring(url.length)
        if (trailing.isNotEmpty()) out += WebLinkSegment(trailing)
        cursor = end
    }
    if (cursor < text.length) out += WebLinkSegment(text.substring(cursor))
    if (out.isEmpty()) return listOf(WebLinkSegment(text))
    return out
}