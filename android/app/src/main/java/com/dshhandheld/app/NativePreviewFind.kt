package com.dshhandheld.app

/** 文件预览文本查找的匹配区间（大小写不敏感、非重叠；查询为空/空白返回空）。 */
internal fun previewFindRanges(text: String, query: String): List<IntRange> {
    if (query.isEmpty() || query.isBlank() || text.isEmpty()) return emptyList()
    val ranges = ArrayList<IntRange>()
    var start = 0
    while (start <= text.length - query.length) {
        val index = text.indexOf(query, start, ignoreCase = true)
        if (index < 0) break
        ranges += index until (index + query.length)
        start = index + query.length
    }
    return ranges
}

/** 含匹配的行下标（0 起，按行顺序）；用于逐行高亮跳转与 x/N 行位置显示。 */
internal fun previewFindLineIndices(text: String, query: String): List<Int> {
    if (query.isEmpty() || query.isBlank() || text.isEmpty()) return emptyList()
    return text.lines().mapIndexedNotNull { index, line ->
        if (previewFindRanges(line, query).isNotEmpty()) index else null
    }
}

internal fun previewFindMatchCount(text: String, query: String): Int = previewFindRanges(text, query).size