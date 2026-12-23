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

internal fun previewFindMatchCount(text: String, query: String): Int = previewFindRanges(text, query).size