package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * write/edit 工具行内的 diff 卡片（对齐 Web diffCardModel）：
 * - 运行中：按调用参数生成 intended diff（write 全为新增，edit 为 old_string→new_string）；
 * - 运行后成功：优先使用 tool/result.meta.diffs（applied diffs），否则 write 回退 intended、edit 不显示；
 * - 失败：不显示 diff（回退通用输入/输出卡片）。
 */
internal data class ToolDiff(
    val path: String,
    val oldText: String?,
    val newText: String,
)

internal enum class ToolDiffLineKind { Context, Add, Remove }

internal data class ToolDiffLine(val kind: ToolDiffLineKind, val text: String)

internal data class ToolDiffStats(val added: Int, val removed: Int)

internal fun parseAppliedToolDiffs(metaJson: String?): List<ToolDiff>? {
    val meta = parseJsonObject(metaJson) ?: return null
    val rawDiffs = meta.opt("diffs") as? JSONArray ?: return null
    val diffs = ArrayList<ToolDiff>()
    for (i in 0 until rawDiffs.length()) {
        val item = rawDiffs.opt(i) as? JSONObject ?: return null
        val path = item.opt("path") as? String ?: return null
        if (!item.has("oldText")) return null
        val oldRaw = item.opt("oldText")
        val oldText = when {
            oldRaw == null || oldRaw == JSONObject.NULL -> null
            oldRaw is String -> oldRaw
            else -> return null
        }
        val newText = item.opt("newText") as? String ?: return null
        diffs += ToolDiff(path = path, oldText = oldText, newText = newText)
    }
    return diffs
}

internal fun intendedToolDiff(toolName: String, argsJson: String): ToolDiff? {
    val args = parseJsonObject(argsJson) ?: return null
    val path = (args.opt("file_path") as? String)?.takeIf { it.isNotBlank() }
        ?: (args.opt("path") as? String)?.takeIf { it.isNotBlank() }
        ?: return null
    return when (toolName) {
        "write" -> {
            val content = args.opt("content") as? String ?: return null
            ToolDiff(path = path, oldText = null, newText = content)
        }
        "edit" -> {
            val oldText = args.opt("old_string") as? String ?: return null
            val newText = args.opt("new_string") as? String ?: return null
            ToolDiff(path = path, oldText = oldText.ifEmpty { null }, newText = newText)
        }
        else -> null
    }
}

internal fun resolveToolDiffs(
    toolName: String,
    argsJson: String,
    toolMeta: String,
    isError: Boolean,
    running: Boolean,
): List<ToolDiff>? {
    val intended = intendedToolDiff(toolName, argsJson)
    if (running) return intended?.let { listOf(it) }
    val applied = parseAppliedToolDiffs(toolMeta)
    if (intended == null) return applied?.takeIf { it.isNotEmpty() }
    if (isError) return null
    if (applied == null || applied.isEmpty()) return if (toolName == "write") listOf(intended) else null
    return applied.map { diff -> if (diff.path == intended.path) diff.copy(path = intended.path) else diff }
}

private fun splitDiffLines(text: String?): List<String> {
    if (text == null) return emptyList()
    val trimmed = text.removeSuffix("\n")
    if (trimmed.isEmpty()) return emptyList()
    return trimmed.split("\n")
}

/** 行级 LCS diff；超长文本（旧×新 > 250000 行对）退化为整段删除+新增，避免卡顿。 */
internal fun toolDiffRows(oldText: String?, newText: String): List<ToolDiffLine> {
    val old = splitDiffLines(oldText)
    val new = splitDiffLines(newText)
    if (old.isEmpty()) return new.map { ToolDiffLine(ToolDiffLineKind.Add, it) }
    if (new.isEmpty()) return old.map { ToolDiffLine(ToolDiffLineKind.Remove, it) }
    if (old.size.toLong() * new.size.toLong() > 250_000L) {
        return old.map { ToolDiffLine(ToolDiffLineKind.Remove, it) } + new.map { ToolDiffLine(ToolDiffLineKind.Add, it) }
    }
    val dp = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.size - 1 downTo 0) {
        for (j in new.size - 1 downTo 0) {
            dp[i][j] = if (old[i] == new[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
    }
    val out = ArrayList<ToolDiffLine>(old.size + new.size)
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i] == new[j] -> {
                out += ToolDiffLine(ToolDiffLineKind.Context, old[i])
                i++
                j++
            }
            dp[i + 1][j] >= dp[i][j + 1] -> {
                out += ToolDiffLine(ToolDiffLineKind.Remove, old[i])
                i++
            }
            else -> {
                out += ToolDiffLine(ToolDiffLineKind.Add, new[j])
                j++
            }
        }
    }
    while (i < old.size) {
        out += ToolDiffLine(ToolDiffLineKind.Remove, old[i])
        i++
    }
    while (j < new.size) {
        out += ToolDiffLine(ToolDiffLineKind.Add, new[j])
        j++
    }
    return out
}

/** 折叠阈值：默认展示前 40 行（移动端比 Web 的 9 行更宽松，避免长文件反复展开）。 */
internal const val TOOL_DIFF_COLLAPSED_LINES = 40

internal fun visibleToolDiffRows(rows: List<ToolDiffLine>, expanded: Boolean): List<ToolDiffLine> =
    if (expanded || rows.size <= TOOL_DIFF_COLLAPSED_LINES) rows else rows.take(TOOL_DIFF_COLLAPSED_LINES)

internal fun hiddenToolDiffRowCount(rows: List<ToolDiffLine>, expanded: Boolean): Int =
    rows.size - visibleToolDiffRows(rows, expanded).size

internal fun toolDiffStats(rows: List<ToolDiffLine>): ToolDiffStats = ToolDiffStats(
    added = rows.count { it.kind == ToolDiffLineKind.Add },
    removed = rows.count { it.kind == ToolDiffLineKind.Remove },
)
