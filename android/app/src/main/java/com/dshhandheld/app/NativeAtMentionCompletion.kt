package com.dshhandheld.app

import org.json.JSONObject

/**
 * 输入框尾部 @文件引用 token 的纯逻辑（对齐 Web file-reference 的 @path / @"path with spaces" 语法）：
 * 仅在当前文本末尾存在未完成的 @ token 时给出补全查询；已完成的引用（尾随空格/闭合引号）不再触发。
 */
internal data class ActiveFileMention(
    val start: Int,
    val query: String,
    val quoted: Boolean,
)

internal data class FileMentionCandidate(
    val path: String,
    val type: String,
) {
    val isDirectory: Boolean get() = type == "directory"
}

internal fun activeFileMention(text: String): ActiveFileMention? {
    if (text.isEmpty() || text.last().isWhitespace()) return null
    val quoteOpen = text.lastIndexOf("@\"")
    if (quoteOpen >= 0 && (quoteOpen == 0 || text[quoteOpen - 1].isWhitespace())) {
        val tail = text.substring(quoteOpen + 2)
        if (!tail.contains('"')) return ActiveFileMention(quoteOpen, tail, quoted = true)
        return null
    }
    val boundary = text.indexOfLast { it.isWhitespace() }
    val start = boundary + 1
    val token = text.substring(start)
    if (!token.startsWith("@")) return null
    if (token.startsWith("@[")) return null
    if (token.contains('"') || token.contains('\n')) return null
    return ActiveFileMention(start, token.substring(1), quoted = false)
}

/** 格式化引用文本：普通路径 @path；目录尾随 /；含空白时用 @"..."（目录保留开引号便于继续补全子路径）。 */
internal fun formatFileMention(path: String, type: String): String? {
    val trimmed = path.trim().trim('/')
    if (trimmed.isEmpty() || trimmed.contains('"') || trimmed.contains('\n')) return null
    val directory = type == "directory"
    val needsQuote = trimmed.any { it.isWhitespace() }
    return when {
        needsQuote && directory -> "@\"" + trimmed + "/"
        needsQuote -> "@\"" + trimmed + "\""
        directory -> "@" + trimmed + "/"
        else -> "@" + trimmed
    }
}

/** 用选中的文件/目录替换当前尾部 @ token；文件后补空格结束引用，目录保持打开继续补全。 */
internal fun applyFileMentionSelection(text: String, active: ActiveFileMention, path: String, type: String): String? {
    val mention = formatFileMention(path, type) ?: return null
    if (active.start !in 0..text.length) return null
    val suffix = if (type == "directory") "" else " "
    return text.substring(0, active.start) + mention + suffix
}

/** 解析 workspaceFiles/search 的 matches：去重、跳过 other/空路径/含引号；按原顺序截断 limit。 */
internal fun parseFileMentionCandidates(raw: String?, limit: Int = 20): List<FileMentionCandidate> {
    val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return emptyList()
    val array = root.optJSONArray("matches") ?: return emptyList()
    val seen = LinkedHashMap<String, FileMentionCandidate>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val path = item.optString("path").trim()
        if (path.isEmpty() || path.contains('"')) continue
        val rawType = item.optString("type", "file").lowercase()
        if (rawType == "other") continue
        val type = if (rawType == "directory") "directory" else "file"
        seen.putIfAbsent(path, FileMentionCandidate(path, type))
        if (seen.size >= limit.coerceAtLeast(0)) break
    }
    return seen.values.take(limit.coerceAtLeast(0))
}
