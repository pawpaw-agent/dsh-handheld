package com.dshhandheld.app

import org.json.JSONObject
import org.json.JSONTokener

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
    /** Host 返回的 canonical `@[label](dsh-session:…)` mention；缺失/异常时由 formatSessionReferenceMention 生成。 */
    val mention: String? = null,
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
    return "@[" + escaped + "](dsh-session:" + encodeSessionIdPayload(id) + ")"
}

private fun encodeSessionIdPayload(sessionId: String): String =
    java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(JSONObject.quote(sessionId).toByteArray(Charsets.UTF_8))

/** 解码 canonical `dsh-session:` URI；非 canonical base64url/JSON 字符串返回 null。 */
internal fun decodeCanonicalSessionReferenceUri(uri: String): String? {
    if (!uri.startsWith("dsh-session:")) return null
    val payload = uri.removePrefix("dsh-session:")
    if (payload.isEmpty() || !payload.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
    val bytes = runCatching { java.util.Base64.getUrlDecoder().decode(payload) }.getOrNull() ?: return null
    val parsed = runCatching { JSONTokener(String(bytes, Charsets.UTF_8)).nextValue() }.getOrNull() ?: return null
    if (parsed !is String || parsed.isEmpty()) return null
    if (encodeSessionIdPayload(parsed) != payload) return null
    return parsed
}

private val SESSION_REFERENCE_REGEX = Regex("""@\[((?:\\.|[^\\\]])*)\]\((dsh-session:[^\s)]*)\)|(dsh-session:[A-Za-z0-9_-]+)""")

private fun unescapeSessionReferenceLabel(label: String): String {
    val out = StringBuilder(label.length)
    var i = 0
    while (i < label.length) {
        val ch = label[i]
        if (ch == '\\' && i + 1 < label.length) {
            out.append(label[i + 1])
            i += 2
        } else {
            out.append(ch)
            i++
        }
    }
    return out.toString()
}

/**
 * 对齐 Web parseSessionReferenceText 的展示文本：把 canonical `@[label](dsh-session:…)` 与裸 `dsh-session:…` URI
 * 归一化为 `@label` / `@sessionId`；标签反转义、URI 非法或非 canonical 时保留原文（不抛出）。
 */
internal data class ReadableSessionReferenceSegment(
    val text: String,
    val sessionId: String? = null,
)

/**
 * 将文本切成可读片段：canonical 引用返回带目标 sessionId 的 @label 片段（供气泡渲染可点击链接），
 * 其余文本（含非法/非 canonical 引用原文）合并为普通片段；无 dsh-session 时直接返回单个普通片段。
 */
internal fun readableSessionReferenceSegments(text: String): List<ReadableSessionReferenceSegment> {
    if (!text.contains("dsh-session:")) return listOf(ReadableSessionReferenceSegment(text))
    val out = ArrayList<ReadableSessionReferenceSegment>()
    fun appendPlain(part: String) {
        if (part.isEmpty()) return
        val last = out.lastOrNull()
        if (last != null && last.sessionId == null) out[out.size - 1] = ReadableSessionReferenceSegment(last.text + part)
        else out += ReadableSessionReferenceSegment(part)
    }
    var cursor = 0
    for (match in SESSION_REFERENCE_REGEX.findAll(text)) {
        if (match.range.first > cursor) appendPlain(text.substring(cursor, match.range.first))
        val markdownLabel = match.groups[1]?.value
        val uri = match.groups[2]?.value ?: match.groups[3]?.value
        val sessionId = uri?.let(::decodeCanonicalSessionReferenceUri)
        if (sessionId == null) {
            appendPlain(match.value)
        } else {
            val label = when {
                markdownLabel != null -> unescapeSessionReferenceLabel(markdownLabel)
                else -> sessionId
            }
            out += ReadableSessionReferenceSegment("@" + label, sessionId)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) appendPlain(text.substring(cursor))
    return out
}

/** 对齐 Web parseSessionReferenceText 的展示文本：canonical 引用与裸 URI 归一化为 @label / @sessionId。 */
internal fun readableSessionReferenceText(text: String): String =
    readableSessionReferenceSegments(text).joinToString("") { it.text }

/**
 * 助手 Markdown 展示预处理：canonical `@[label](dsh-session:…)` 保持原链接不动；
 * 裸的 canonical `dsh-session:…` 转成 `[sessionId](dsh-session:…)` 以便 Markdown 渲染可点击链接；
 * 非法/非 canonical 引用保持原样（不抛出）。
 */
private fun normalizeSessionReferenceChunk(chunk: String): String =
    SESSION_REFERENCE_REGEX.replace(chunk) { match ->
        if (match.groups[2]?.value != null) return@replace match.value
        val uri = match.groups[3]?.value ?: return@replace match.value
        val sessionId = decodeCanonicalSessionReferenceUri(uri) ?: return@replace match.value
        "[" + sessionId.replace("]", "\\]") + "](" + uri + ")"
    }

private fun normalizeSessionReferenceLine(line: String): String {
    if (!line.contains("dsh-session:")) return line
    val out = StringBuilder(line.length)
    var i = 0
    while (i < line.length) {
        if (line[i] == '`') {
            var openRun = 1
            while (i + openRun < line.length && line[i + openRun] == '`') openRun++
            var scan = i + openRun
            var closeAt = -1
            while (scan < line.length) {
                if (line[scan] != '`') {
                    scan++
                    continue
                }
                var run = 1
                while (scan + run < line.length && line[scan + run] == '`') run++
                if (run == openRun) {
                    closeAt = scan
                    break
                }
                scan += run
            }
            if (closeAt < 0) {
                out.append(normalizeSessionReferenceChunk(line.substring(i)))
                break
            }
            out.append(line.substring(i, closeAt + openRun))
            i = closeAt + openRun
        } else {
            var next = i
            while (next < line.length && line[next] != '`') next++
            out.append(normalizeSessionReferenceChunk(line.substring(i, next)))
            i = next
        }
    }
    return out.toString()
}

internal fun normalizeSessionReferencesForMarkdown(text: String): String {
    if (!text.contains("dsh-session:")) return text
    val lines = text.split('\n')
    val out = ArrayList<String>(lines.size)
    val fencePattern = Regex("^\\s{0,3}(`{3,}|~{3,})")
    var activeFence: String? = null
    for (line in lines) {
        val fence = fencePattern.find(line)?.groupValues?.get(1)
        if (fence != null) {
            val active = activeFence
            if (active == null) {
                activeFence = fence
            } else if (fence[0] == active[0] && fence.length >= active.length && line.trim().removePrefix(fence).isBlank()) {
                activeFence = null
            }
            out += line
            continue
        }
        if (activeFence != null) {
            out += line
        } else {
            out += normalizeSessionReferenceLine(line)
        }
    }
    return out.joinToString("\n")
}

/** 是否是形态完整的 canonical 会话 mention（Host 返回值直接用，避免二次编码/拼接不完整）。 */
internal fun isCanonicalSessionMention(mention: String): Boolean =
    mention.startsWith("@[") && mention.contains("](dsh-session:") && mention.endsWith(")") && !mention.contains('\n')

/** 用选中的会话引用替换当前尾部 @ token（后补空格结束引用）；优先使用 Host 返回的 canonical mention。 */
internal fun applySessionMentionSelection(
    text: String,
    active: ActiveFileMention,
    sessionId: String,
    label: String,
    mention: String? = null,
): String? {
    val chosen = mention?.takeIf(::isCanonicalSessionMention) ?: formatSessionReferenceMention(sessionId, label) ?: return null
    if (active.start !in 0..text.length) return null
    return text.substring(0, active.start) + chosen + " "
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

/**
 * 解析 Host fileReferences/list 的返回数组（也兼容 {value:[...]} 包装）：kind=directory/file；去重、截断 limit。
 * 非合法 JSON 或无法识别结构返回 null（调用方据此回退 workspaceFiles/search）；空数组返回空列表（视为有效无结果）。
 */
internal fun parseFileReferenceCandidates(raw: String?, limit: Int = 20): List<FileMentionCandidate>? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val array = runCatching { org.json.JSONArray(text) }.getOrNull()
        ?: runCatching { JSONObject(text).optJSONArray("value") }.getOrNull()
        ?: return null
    val seen = LinkedHashMap<String, FileMentionCandidate>()
    val cap = limit.coerceAtLeast(0)
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val path = item.optString("path").trim()
        val kind = item.optString("kind").trim().lowercase()
        if (path.isEmpty() || (kind != "file" && kind != "directory")) continue
        seen.putIfAbsent(path, FileMentionCandidate(path, kind))
        if (seen.size >= cap) break
    }
    return seen.values.take(cap)
}

/**
 * 解析 Host sessionReferenceResolver/candidates 的返回数组（也兼容 {value:[...]}）：
 * 排除当前会话/空 sessionId，displayTitle 优先于 label，保留 canonical mention 与 sameWorkspace。
 * 非合法 JSON 或无法识别结构返回 null（调用方回退 loadSessions 过滤）；空数组返回空列表。
 */
internal fun parseSessionReferenceCandidates(
    raw: String?,
    currentSessionId: String,
    limit: Int = 10,
): List<SessionMentionCandidate>? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val array = runCatching { org.json.JSONArray(text) }.getOrNull()
        ?: runCatching { JSONObject(text).optJSONArray("value") }.getOrNull()
        ?: return null
    val seen = LinkedHashMap<String, SessionMentionCandidate>()
    val cap = limit.coerceAtLeast(0)
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val sessionId = item.optString("sessionId").trim()
        if (sessionId.isEmpty() || sessionId == currentSessionId) continue
        val rawLabel = item.optString("displayTitle").trim().takeUnless { it.isEmpty() }
            ?: item.optString("label").trim().takeUnless { it.isEmpty() }
            ?: sessionId
        val label = rawLabel.replace(Regex("\\s+"), " ")
        val rawMention = item.optString("mention").trim().takeUnless { it.isEmpty() }
        val mention = rawMention?.takeIf(::isCanonicalSessionMention)
        seen.putIfAbsent(sessionId, SessionMentionCandidate(sessionId, label, label, mention))
        if (seen.size >= cap) break
    }
    return seen.values.take(cap)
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
