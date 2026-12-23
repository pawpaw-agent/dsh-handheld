package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * grep/glob 工具结果 meta 的结构化搜索卡片（对齐 Web searchCardModel）：
 * - grep: {shape:"matches", files:[{path,matches:[{lineNumber>=1,line}]}], truncated:boolean, total>=0}
 * - glob: {shape:"paths", paths:[string], truncated:boolean, total>=0}
 * 结构不合法返回 null，由调用方回退通用输出卡片。
 */
internal data class GrepMatchLine(val lineNumber: Int, val line: String)

internal data class GrepFileMatches(val path: String, val matches: List<GrepMatchLine>)

internal data class GrepCard(
    val files: List<GrepFileMatches>,
    val truncated: Boolean,
    val total: Int,
)

internal data class GlobCard(
    val paths: List<String>,
    val truncated: Boolean,
    val total: Int,
)

internal fun parseGrepMeta(metaJson: String?): GrepCard? {
    val meta = parseJsonObject(metaJson) ?: return null
    if (meta.optString("shape") != "matches") return null
    if (meta.opt("truncated") !is Boolean) return null
    val total = parseNonNegativeInt(meta.opt("total")) ?: return null
    val rawFiles = meta.opt("files") as? JSONArray ?: return null
    val files = ArrayList<GrepFileMatches>()
    for (i in 0 until rawFiles.length()) {
        val file = rawFiles.opt(i) as? JSONObject ?: return null
        val path = file.opt("path") as? String ?: return null
        val rawMatches = file.opt("matches") as? JSONArray ?: return null
        val matches = ArrayList<GrepMatchLine>()
        for (j in 0 until rawMatches.length()) {
            val match = rawMatches.opt(j) as? JSONObject ?: return null
            val lineNumber = parseNonNegativeInt(match.opt("lineNumber")) ?: return null
            if (lineNumber < 1) return null
            val line = match.opt("line") as? String ?: return null
            matches += GrepMatchLine(lineNumber, line)
        }
        files += GrepFileMatches(path, matches)
    }
    return GrepCard(files, meta.optBoolean("truncated"), total)
}

internal fun parseGlobMeta(metaJson: String?): GlobCard? {
    val meta = parseJsonObject(metaJson) ?: return null
    if (meta.optString("shape") != "paths") return null
    if (meta.opt("truncated") !is Boolean) return null
    val total = parseNonNegativeInt(meta.opt("total")) ?: return null
    val rawPaths = meta.opt("paths") as? JSONArray ?: return null
    val paths = ArrayList<String>()
    for (i in 0 until rawPaths.length()) {
        paths += rawPaths.opt(i) as? String ?: return null
    }
    return GlobCard(paths, meta.optBoolean("truncated"), total)
}

private fun parseNonNegativeInt(raw: Any?): Int? {
    val number = raw as? Number ?: return null
    val d = number.toDouble()
    if (d % 1.0 != 0.0 || d < 0.0 || d > Int.MAX_VALUE) return null
    return d.toInt()
}

/** 截断时附在卡片下方的恢复文本（Web search.recovery：meta.truncated 时展示 block 文本；否则空）。 */
internal fun searchCardRecovery(truncated: Boolean, result: String): String = if (truncated) result.trim() else ""

internal fun grepSearchSummary(card: GrepCard): String {
    val shown = card.files.sumOf { it.matches.size }
    return if (card.truncated) {
        "显示 " + shown + " / 共 " + card.total + " 处匹配 · " + card.files.size + " 个文件"
    } else {
        shown.toString() + " 处匹配 · " + card.files.size + " 个文件"
    }
}

internal fun globSearchSummary(card: GlobCard): String =
    if (card.truncated) "显示 " + card.paths.size + " / 共 " + card.total + " 个路径" else card.paths.size.toString() + " 个路径"
