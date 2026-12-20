package com.dshhandheld.app

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private val FILE_MENTION_MUTATION_TOOLS = setOf("write", "edit", "str_replace_editor")
private const val FILE_MENTION_SCHEME = "dsh-file:"

/**
 * 收集每个 Turn 可被行内代码引用的文件路径（对齐 Web producedFileMentions 的素材来源：
 * 成功的 write/edit/str_replace_editor 调用参数 + deliverables/presented 声明；不检查磁盘存在）。
 */
internal fun fileMentionPathsByTurn(rows: List<ChatRow>): Map<Int, List<String>> {
    val byTurn = LinkedHashMap<Int, LinkedHashSet<String>>()
    rows.forEach { row ->
        if (row.turn <= 0) return@forEach
        when (row.kind) {
            ChatRowKind.Tool -> {
                if (!row.toolDone || row.toolError || row.toolName !in FILE_MENTION_MUTATION_TOOLS) return@forEach
                val path = toolMutationPath(row.toolName, row.toolArgs) ?: return@forEach
                byTurn.getOrPut(row.turn) { LinkedHashSet() }.add(path)
            }
            ChatRowKind.Deliverables -> {
                val set = byTurn.getOrPut(row.turn) { LinkedHashSet() }
                row.deliverables.forEach { if (it.path.isNotBlank()) set.add(it.path.trim()) }
            }
            else -> Unit
        }
    }
    return byTurn.mapValues { it.value.toList() }
}

private fun toolMutationPath(toolName: String, argsRaw: String): String? {
    val args = runCatching { JSONObject(argsRaw) }.getOrNull() ?: return null
    val rawPath = args.optString("file_path").ifBlank { args.optString("path") }.trim()
    if (rawPath.isEmpty()) return null
    return when (toolName) {
        "write" -> if (args.opt("content") is String) rawPath else null
        "edit" -> {
            val old = args.opt("old_string") as? String ?: return null
            val new = args.opt("new_string") as? String ?: return null
            val replaceAll = args.opt("replace_all")
            if (old.isEmpty() || old == new || (args.has("replace_all") && replaceAll !is Boolean)) null else rawPath
        }
        "str_replace_editor" -> when (args.optString("command")) {
            "create" -> if (args.opt("file_text") is String) rawPath else null
            "str_replace" -> {
                val old = args.opt("old_str") as? String ?: return null
                val new = args.opt("new_str")
                if (old.isEmpty() || (args.has("new_str") && new !is String)) null else rawPath
            }
            "insert" -> {
                val line = args.opt("insert_line") as? Number ?: return null
                val lineNumber = line.toDouble()
                if (lineNumber != Math.floor(lineNumber) || lineNumber < 0.0 || args.opt("new_str") !is String) null else rawPath
            }
            else -> null
        }
        else -> null
    }
}

/** 与 Web producedFileMentions.resolve 一致：精确路径或唯一 basename 命中才可解析，歧义/未知保持惰性。 */
internal fun resolveFileMentionTarget(token: String, paths: List<String>): String? {
    val cleaned = token.trim()
    if (cleaned.isEmpty()) return null
    val matches = paths.filter { it == cleaned || mentionBasename(it) == cleaned }.distinct()
    return matches.singleOrNull()
}

private fun mentionBasename(path: String): String =
    path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

internal fun encodeDshFileUri(path: String): String =
    FILE_MENTION_SCHEME + URLEncoder.encode(path, StandardCharsets.UTF_8.name())

internal fun decodeDshFileUri(uri: String): String? {
    if (!uri.startsWith(FILE_MENTION_SCHEME)) return null
    return runCatching {
        URLDecoder.decode(uri.removePrefix(FILE_MENTION_SCHEME), StandardCharsets.UTF_8.name())
    }.getOrNull()
}

/**
 * 把行内代码里命中 known 文件路径的 token 替换为可点击的 Markdown 链接（dsh-file: URI），
 * 围栏代码块与普通行内代码保持原样。链接 label 转义 Markdown 元字符，点击由聊天页的 UriHandler 拦截打开预览。
 */
internal fun rewriteMarkdownFileMentions(text: String, paths: List<String>): String {
    if (paths.isEmpty() || !text.contains('`')) return text
    val lines = text.split('\n')
    val out = ArrayList<String>(lines.size)
    val fencePattern = Regex("^\\s{0,3}(`{3,}|~{3,})")
    var fence: String? = null
    lines.forEach { line ->
        val fenceMatch = fencePattern.find(line)?.groupValues?.get(1)
        if (fenceMatch != null) {
            val active = fence
            if (active == null) {
                fence = fenceMatch
                out += line
            } else if (fenceMatch[0] == active[0] && fenceMatch.length >= active.length && line.trim().removePrefix(fenceMatch).isBlank()) {
                fence = null
                out += line
            } else {
                out += line
            }
            return@forEach
        }
        if (fence != null) {
            out += line
        } else {
            out += rewriteInlineCodeLine(line, paths)
        }
    }
    return out.joinToString("\n")
}

private fun rewriteInlineCodeLine(line: String, paths: List<String>): String {
    if (!line.contains('`')) return line
    val out = StringBuilder(line.length)
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        if (ch == '\\' && i + 1 < line.length) {
            out.append(ch).append(line[i + 1])
            i += 2
            continue
        }
        if (ch != '`') {
            out.append(ch)
            i++
            continue
        }
        var openRun = 1
        while (i + openRun < line.length && line[i + openRun] == '`') openRun++
        var scan = i + openRun
        var closeAt = -1
        var closeRun = 0
        while (scan < line.length) {
            if (line[scan] != '`') {
                scan++
                continue
            }
            var run = 1
            while (scan + run < line.length && line[scan + run] == '`') run++
            if (run == openRun) {
                closeAt = scan
                closeRun = run
                break
            }
            scan += run
        }
        if (closeAt < 0) {
            out.append(line.substring(i))
            break
        }
        val content = line.substring(i + openRun, closeAt)
        val target = resolveFileMentionTarget(content.trim(), paths)
        if (target != null) {
            out.append('[').append(escapeMarkdownLinkLabel(content.trim())).append("](").append(encodeDshFileUri(target)).append(')')
        } else {
            out.append(line.substring(i, closeAt + closeRun))
        }
        i = closeAt + closeRun
    }
    return out.toString()
}

private fun escapeMarkdownLinkLabel(label: String): String = buildString(label.length + 8) {
    for (ch in label) {
        when (ch) {
            '\\', '[', ']', '_', '*', '`', '<', '>' -> {
                append('\\')
                append(ch)
            }
            else -> append(ch)
        }
    }
}
