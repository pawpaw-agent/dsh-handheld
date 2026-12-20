package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor

/** 改动文件摘要里的一行（对齐 Web changes.ts isChangedFile / WorkspaceChangedFile）。 */
internal data class ChangedFile(
    val path: String,
    val display: String,
    val added: Int,
    val deleted: Int,
    val binary: Boolean = false,
    val oversized: Boolean = false,
)

/** 一个 workspace/changes 事件的改动摘要（Host 内存存活期可读；cwd 是轮次开始目录）。 */
internal data class ChangesSummary(
    val turn: Int,
    val cwd: String,
    val files: List<ChangedFile>,
    val total: Int,
    val added: Int,
    val deleted: Int,
)

/** 一个 diff hunk；lines 每行带 +/-/空格 前缀（对齐 WorkspaceDiffHunk / isHunk）。 */
internal data class DiffHunk(
    val oldStart: Int,
    val oldLines: Int,
    val newStart: Int,
    val newLines: Int,
    val lines: List<String>,
)

/** 文件对比：binary/oversized 只带路径与显示名；text 带 before/after/coarse/hunks。 */
internal sealed interface ChangesDiff {
    val path: String
    val display: String

    data class Text(
        override val path: String,
        override val display: String,
        val before: Boolean,
        val after: Boolean,
        val coarse: Boolean,
        val hunks: List<DiffHunk>,
    ) : ChangesDiff

    data class Binary(override val path: String, override val display: String) : ChangesDiff
    data class Oversized(override val path: String, override val display: String) : ChangesDiff
}

internal enum class DiffLineKind { Add, Del, Context }

internal data class DiffRow(
    val kind: DiffLineKind,
    val oldLine: Int?,
    val newLine: Int?,
    val text: String,
)

internal data class SplitCell(val no: Int, val text: String, val kind: DiffLineKind)

internal data class SplitRow(val left: SplitCell?, val right: SplitCell?)

private fun safeInt(obj: JSONObject, key: String): Int? {
    if (!obj.has(key) || obj.isNull(key)) return null
    val number = obj.opt(key) as? Number ?: return null
    val d = number.toDouble()
    if (!d.isFinite() || d != floor(d) || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
    return d.toInt()
}

private fun nonEmptyString(obj: JSONObject, key: String): String? =
    (obj.opt(key) as? String)?.takeIf { it.isNotEmpty() }

internal fun parseChangesSummary(raw: String): ChangesSummary? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val turn = safeInt(root, "turn")?.takeIf { it >= 1 } ?: return null
    val cwd = root.opt("cwd") as? String ?: return null
    val total = safeInt(root, "total") ?: return null
    val added = safeInt(root, "added") ?: return null
    val deleted = safeInt(root, "deleted") ?: return null
    val filesJson = root.opt("files") as? JSONArray ?: return null
    val files = ArrayList<ChangedFile>(filesJson.length())
    for (i in 0 until filesJson.length()) {
        val item = filesJson.optJSONObject(i) ?: return null
        val path = nonEmptyString(item, "path") ?: return null
        val display = nonEmptyString(item, "display") ?: return null
        val fileAdded = safeInt(item, "added") ?: return null
        val fileDeleted = safeInt(item, "deleted") ?: return null
        if (item.has("binary") && item.opt("binary") != true) return null
        if (item.has("oversized") && item.opt("oversized") != true) return null
        files += ChangedFile(
            path = path,
            display = display,
            added = fileAdded,
            deleted = fileDeleted,
            binary = item.optBoolean("binary", false),
            oversized = item.optBoolean("oversized", false),
        )
    }
    return ChangesSummary(turn = turn, cwd = cwd, files = files, total = total, added = added, deleted = deleted)
}

internal fun parseChangesDiff(raw: String): ChangesDiff? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val path = nonEmptyString(root, "path") ?: return null
    val display = nonEmptyString(root, "display") ?: return null
    return when (root.opt("kind") as? String) {
        "binary" -> ChangesDiff.Binary(path, display)
        "oversized" -> ChangesDiff.Oversized(path, display)
        "text" -> {
            val before = root.opt("before") as? Boolean ?: return null
            val after = root.opt("after") as? Boolean ?: return null
            val coarse = root.opt("coarse") as? Boolean ?: return null
            val hunksJson = root.opt("hunks") as? JSONArray ?: return null
            val hunks = ArrayList<DiffHunk>(hunksJson.length())
            for (i in 0 until hunksJson.length()) {
                val hunk = hunksJson.optJSONObject(i) ?: return null
                val oldStart = safeInt(hunk, "oldStart")?.takeIf { it >= 0 } ?: return null
                val oldLines = safeInt(hunk, "oldLines")?.takeIf { it >= 0 } ?: return null
                val newStart = safeInt(hunk, "newStart")?.takeIf { it >= 0 } ?: return null
                val newLines = safeInt(hunk, "newLines")?.takeIf { it >= 0 } ?: return null
                val linesJson = hunk.opt("lines") as? JSONArray ?: return null
                val lines = ArrayList<String>(linesJson.length())
                for (j in 0 until linesJson.length()) {
                    val line = linesJson.opt(j) as? String ?: return null
                    if (line.isEmpty() || (line[0] != '+' && line[0] != '-' && line[0] != ' ')) return null
                    lines += line
                }
                hunks += DiffHunk(oldStart, oldLines, newStart, newLines, lines)
            }
            ChangesDiff.Text(path, display, before, after, coarse, hunks)
        }
        else -> null
    }
}

internal fun diffRows(hunk: DiffHunk): List<DiffRow> {
    var oldNo = hunk.oldStart
    var newNo = hunk.newStart
    return hunk.lines.map { line ->
        val text = line.substring(1)
        when (line[0]) {
            '+' -> DiffRow(DiffLineKind.Add, null, newNo++, text)
            '-' -> DiffRow(DiffLineKind.Del, oldNo++, null, text)
            else -> DiffRow(DiffLineKind.Context, oldNo++, newNo++, text)
        }
    }
}

internal fun splitRows(hunk: DiffHunk): List<SplitRow> {
    val rows = ArrayList<SplitRow>()
    var dels = ArrayList<SplitCell>()
    var adds = ArrayList<SplitCell>()
    fun flush() {
        for (at in 0 until maxOf(dels.size, adds.size)) {
            rows += SplitRow(dels.getOrNull(at), adds.getOrNull(at))
        }
        dels = ArrayList()
        adds = ArrayList()
    }
    diffRows(hunk).forEach { row ->
        when (row.kind) {
            DiffLineKind.Del -> dels += SplitCell(row.oldLine ?: hunk.oldStart, row.text, DiffLineKind.Del)
            DiffLineKind.Add -> adds += SplitCell(row.newLine ?: hunk.newStart, row.text, DiffLineKind.Add)
            DiffLineKind.Context -> {
                flush()
                rows += SplitRow(
                    left = SplitCell(row.oldLine ?: hunk.oldStart, row.text, DiffLineKind.Context),
                    right = SplitCell(row.newLine ?: hunk.newStart, row.text, DiffLineKind.Context),
                )
            }
        }
    }
    flush()
    return rows
}

/** 与 Web FileDiff.MAX_RENDERED_LINES 一致：最多渲染 maxLines 行，最后一 hunk 超限时截断。 */
internal fun renderableDiffHunks(hunks: List<DiffHunk>, maxLines: Int = 5000): Pair<List<DiffHunk>, Boolean> {
    if (maxLines < 0) return emptyList<DiffHunk>() to (hunks.isNotEmpty())
    var budget = maxLines
    val kept = ArrayList<DiffHunk>()
    for (hunk in hunks) {
        if (budget == 0) return kept to true
        if (hunk.lines.size <= budget) {
            kept += hunk
            budget -= hunk.lines.size
        } else {
            kept += hunk.copy(lines = hunk.lines.take(budget))
            return kept to true
        }
    }
    return kept to false
}

/** 摘要里的 path 相对轮次 cwd（绝对路径含盘符/根则原样返回）；用于打开整个文件预览。 */
internal fun resolveChangesPath(cwd: String, path: String): String {
    if (path.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)) return path
    val base = cwd.trimEnd('/')
    if (base.isEmpty()) return path
    val separator = if (base.contains('\\') && !base.contains('/')) "\\" else "/"
    return base + separator + path
}
