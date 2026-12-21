package com.dshhandheld.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

/*
 * 差异审查的词级高亮：按行/词（标识符、数字、标点、空白）做 LCS，
 * 为 Del/Add 配对行计算变更字符区间，并叠加到已语法着色的 AnnotatedString 上。
 */

internal data class DiffWordHighlights(
    val old: Map<Int, List<IntRange>> = emptyMap(),
    val new: Map<Int, List<IntRange>> = emptyMap(),
)

private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

/** 词法切分：连续空白/词字符各成一个 token，其余标点逐字符；拼回等于原串。 */
internal fun diffWordTokens(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val tokens = ArrayList<String>()
    var index = 0
    while (index < text.length) {
        val start = index
        val ch = text[index]
        when {
            ch.isWhitespace() -> while (index < text.length && text[index].isWhitespace()) index++
            isWordChar(ch) -> while (index < text.length && isWordChar(text[index])) index++
            else -> index++
        }
        tokens.add(text.substring(start, index))
    }
    return tokens
}

private fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
    if (ranges.isEmpty()) return emptyList()
    val sorted = ranges.sortedBy { it.first }
    val merged = ArrayList<IntRange>()
    var start = sorted[0].first
    var end = sorted[0].last
    for (range in sorted.drop(1)) {
        if (range.first <= end + 1) {
            if (range.last > end) end = range.last
        } else {
            merged.add(start..end)
            start = range.first
            end = range.last
        }
    }
    merged.add(start..end)
    return merged
}

/**
 * 计算两行之间的词级差异字符区间（0 起、含首尾）：旧行/新行中未被 LCS 匹配的非空白 token。
 * 纯空白变化不标记；token 过大时退化为整段中间区间，避免 DP 占用过高。
 */
internal fun wordDiffRanges(oldText: String, newText: String): Pair<List<IntRange>, List<IntRange>> {
    if (oldText == newText) return emptyList<IntRange>() to emptyList()
    val oldTokens = diffWordTokens(oldText)
    val newTokens = diffWordTokens(newText)
    val oldCount = oldTokens.size
    val newCount = newTokens.size
    var prefix = 0
    while (prefix < oldCount && prefix < newCount && oldTokens[prefix] == newTokens[prefix]) prefix++
    var suffix = 0
    while (suffix < oldCount - prefix && suffix < newCount - prefix &&
        oldTokens[oldCount - 1 - suffix] == newTokens[newCount - 1 - suffix]
    ) suffix++
    val oldMatched = BooleanArray(oldCount)
    val newMatched = BooleanArray(newCount)
    for (i in 0 until prefix) {
        oldMatched[i] = true
        newMatched[i] = true
    }
    for (i in 0 until suffix) {
        oldMatched[oldCount - 1 - i] = true
        newMatched[newCount - 1 - i] = true
    }
    val oldMid = oldCount - prefix - suffix
    val newMid = newCount - prefix - suffix
    if (oldMid > 0 && newMid > 0) {
        if (oldMid.toLong() * newMid.toLong() <= 250_000L) {
            val dp = Array(oldMid + 1) { IntArray(newMid + 1) }
            for (i in 1..oldMid) {
                for (j in 1..newMid) {
                    dp[i][j] = if (oldTokens[prefix + i - 1] == newTokens[prefix + j - 1]) {
                        dp[i - 1][j - 1] + 1
                    } else {
                        maxOf(dp[i - 1][j], dp[i][j - 1])
                    }
                }
            }
            var i = oldMid
            var j = newMid
            while (i > 0 && j > 0) {
                if (oldTokens[prefix + i - 1] == newTokens[prefix + j - 1]) {
                    oldMatched[prefix + i - 1] = true
                    newMatched[prefix + j - 1] = true
                    i--
                    j--
                } else if (dp[i - 1][j] >= dp[i][j - 1]) {
                    i--
                } else {
                    j--
                }
            }
        }
    }
    val oldRanges = ArrayList<IntRange>()
    var offset = 0
    for (index in oldTokens.indices) {
        val token = oldTokens[index]
        if (!oldMatched[index] && token.isNotBlank()) {
            oldRanges.add(offset..(offset + token.length - 1))
        }
        offset += token.length
    }
    val newRanges = ArrayList<IntRange>()
    offset = 0
    for (index in newTokens.indices) {
        val token = newTokens[index]
        if (!newMatched[index] && token.isNotBlank()) {
            newRanges.add(offset..(offset + token.length - 1))
        }
        offset += token.length
    }
    return mergeRanges(oldRanges) to mergeRanges(newRanges)
}

/** 从已构建的 Unified/Split 行配对（Del 与 Add 按顺序配对）收集词级变更区间。 */
internal fun collectWordHighlights(entries: List<DiffEntry>, split: Boolean): DiffWordHighlights {
    val oldMap = HashMap<Int, List<IntRange>>()
    val newMap = HashMap<Int, List<IntRange>>()
    fun pair(oldLine: Int?, newLine: Int?, oldText: String, newText: String) {
        val (oldRanges, newRanges) = wordDiffRanges(oldText, newText)
        if (oldLine != null && oldRanges.isNotEmpty()) oldMap[oldLine] = oldRanges
        if (newLine != null && newRanges.isNotEmpty()) newMap[newLine] = newRanges
    }
    if (split) {
        for (entry in entries) {
            if (entry !is DiffEntry.Split) continue
            val left = entry.row.left ?: continue
            val right = entry.row.right ?: continue
            if (left.kind != DiffLineKind.Del || right.kind != DiffLineKind.Add) continue
            pair(left.no, right.no, left.text, right.text)
        }
    } else {
        val dels = ArrayList<DiffRow>()
        val adds = ArrayList<DiffRow>()
        fun flush() {
            for (at in 0 until maxOf(dels.size, adds.size)) {
                val oldRow = dels.getOrNull(at)
                val newRow = adds.getOrNull(at)
                if (oldRow != null && newRow != null) {
                    pair(oldRow.oldLine, newRow.newLine, oldRow.text, newRow.text)
                }
            }
            dels.clear()
            adds.clear()
        }
        for (entry in entries) {
            when (entry) {
                is DiffEntry.HunkHeader -> flush()
                is DiffEntry.Unified -> when (entry.row.kind) {
                    DiffLineKind.Del -> dels.add(entry.row)
                    DiffLineKind.Add -> adds.add(entry.row)
                    DiffLineKind.Context -> flush()
                }
                else -> Unit
            }
        }
        flush()
    }
    return DiffWordHighlights(oldMap, newMap)
}

/** 在已有语法高亮（或纯文本）上叠加词级背景色；不修改前景语法色。 */
internal fun applyDiffWordHighlights(
    base: AnnotatedString?,
    text: String,
    ranges: List<IntRange>?,
    background: Color,
): AnnotatedString {
    val annotated = base ?: AnnotatedString(text)
    if (ranges.isNullOrEmpty()) return annotated
    val builder = AnnotatedString.Builder(annotated)
    for (range in ranges) {
        val start = range.first.coerceIn(0, text.length)
        val end = (range.last + 1).coerceIn(start, text.length)
        if (end > start) builder.addStyle(SpanStyle(background = background), start, end)
    }
    return builder.toAnnotatedString()
}
