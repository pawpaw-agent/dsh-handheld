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

/** @ 会话引用候选（对齐 Web sessionReferenceResolver/candidates 的展示字段）。 */
internal data class SessionMentionCandidate(
    val sessionId: String,
    val label: String,
    val title: String,
)

/**
 * 对齐 Web session-reference grammar：@[label](dsh-session:<base64url(JSON(sessionId))>)。
 * label 去除换行/压缩空白并转义反斜杠与 ]；空 label 回退 sessionId。
 */
internal fun formatSessionReferenceMention(sessionId: String, label: String? = null): String? {
    val id = sessionId.trim()
    if (id.isEmpty()) return null
    val cleaned = (label?.trim().takeUnless { it.isNullOrEmpty() } ?: id).replace(Regex("\\s+"), " ")
    val escaped = cleaned.replace("\\", "\\\\").replace("]", "\\]")
    if (escaped.isEmpty()) return null
    val payload = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(JSONObject.quote(id).toByteArray(Charsets.UTF_8))
    return "@[" + escaped + "](dsh-session:" + payload + ")"
}

/** 用选中的会话引用替换当前尾部 @ token（后补空格结束引用）。 */
internal fun applySessionMentionSelection(text: String, active: ActiveFileMention, sessionId: String, label: String): String? {
    val mention = formatSessionReferenceMention(sessionId, label) ?: return null
    if (active.start !in 0..text.length) return null
    return text.substring(0, active.start) + mention + " "
}

/**
 * 从当前会话列表筛选可引用的会话候选：排除当前会话与空 id，按 title / sessionId / cwd 不区分大小写子串匹配，
 * 保持传入顺序（调用方按更新时间排序）并截断 limit。查询为空返回空列表。
 */
internal fun filterSessionMentionCandidates(
    sessions: List<NativeSessionItem>,
    currentSessionId: String,
    query: String,
    limit: Int = 10,
): List<SessionMentionCandidate> {
    val needle = query.trim()
    if (needle.isEmpty() || limit <= 0) return emptyList()
    val out = ArrayList<SessionMentionCandidate>()
    for (session in sessions) {
        if (session.sessionId.isBlank() || session.sessionId == currentSessionId) continue
        val title = session.title.trim()
        if (title.isBlank() && session.sessionId.isBlank()) continue
        val matches = title.contains(needle, ignoreCase = true) ||
            session.sessionId.contains(needle, ignoreCase = true) ||
            session.cwd.contains(needle, ignoreCase = true) ||
            session.workingDirectory.contains(needle, ignoreCase = true)
        if (!matches) continue
        val display = title.replace(Regex("\\s+"), " ").ifBlank { session.sessionId }
        out += SessionMentionCandidate(session.sessionId, display, title.ifBlank { session.sessionId })
        if (out.size >= limit) break
    }
    return out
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
