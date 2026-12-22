package com.dshhandheld.app

/** 设置选择弹层的搜索过滤（选择项标签/说明/值任一包含忽略大小写的查询即可；空查询返回全部）。 */
internal fun <T> filterSelectOptions(query: String, options: List<T>, searchableText: (T) -> List<String>): List<T> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return options
    return options.filter { option -> searchableText(option).any { it.lowercase().contains(q) } }
}

/** 选项数达到阈值时自动显示搜索框（当前默认 6；显式 searchable 的弹层另行强制显示）。 */
internal fun shouldShowSelectSearch(optionCount: Int, threshold: Int = 6): Boolean = optionCount >= threshold
