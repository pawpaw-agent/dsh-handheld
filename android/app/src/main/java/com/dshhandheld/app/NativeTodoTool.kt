package com.dshhandheld.app

import org.json.JSONObject

/**
 * todo_write 工具卡片纯逻辑（对齐 Web todo-toolview 的明细与摘要语义）：
 * args.todos 为 [{content, status}]，status 仅 pending / in_progress / completed；任一非法项整份参数视为不可解析。
 */
internal data class TodoToolItem(val content: String, val status: String)

internal fun parseTodoToolItems(argsJson: String): List<TodoToolItem>? {
    val args = toolArgsObject(argsJson) ?: return null
    val array = args.optJSONArray("todos") ?: return null
    val out = ArrayList<TodoToolItem>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: return null
        val content = item.optString("content").trim()
        val status = item.optString("status")
        if (status != "pending" && status != "in_progress" && status != "completed") return null
        out += TodoToolItem(content, status)
    }
    return out
}

/** 摘要：已完成 done/total，最多附首个 in_progress 内容；有多个进行中时追加 +N（Web summarySuffix 的合并表达）。 */
internal fun todoToolSummary(items: List<TodoToolItem>): String {
    val done = items.count { it.status == "completed" }
    val active = items.filter { it.status == "in_progress" }
    val head = "已完成 " + done + "/" + items.size
    val first = active.firstOrNull()?.content?.takeIf { it.isNotBlank() } ?: return head
    return if (active.size > 1) head + " · " + first + " +" + (active.size - 1) else head + " · " + first
}

internal enum class TodoDiffChange { Added, Updated, Moved, Removed }

internal data class TodoDiffRow(
    val item: TodoToolItem,
    val change: TodoDiffChange,
    val previousStatus: String = "",
)

internal data class TodoDiffResult(
    val rows: List<TodoDiffRow>,
    val unchanged: List<TodoToolItem>,
    val added: Int,
    val updated: Int,
    val removed: Int,
    val summary: String,
    val caption: String,
    val previousKnown: Boolean,
)

internal fun todoStatusLabel(status: String): String = when (status) {
    "completed" -> "已完成"
    "in_progress" -> "进行中"
    else -> "待处理"
}

internal fun todoDiffChangeLabel(change: TodoDiffChange): String = when (change) {
    TodoDiffChange.Added -> "新增"
    TodoDiffChange.Updated -> "状态变化"
    TodoDiffChange.Moved -> "顺序调整"
    TodoDiffChange.Removed -> "移除"
}

/**
 * 清单差异（对齐 Web todoDiffModel）：按 content 标题匹配上一份清单；
 * 新增/状态变化/顺序调整/移除分别统计，未变化的条目单独返回。
 * previous 为 null 表示窗口内没有上一份 todo_write（caption 首次记录；跨窗口的历史基线未知）。
 */
internal fun buildTodoDiff(current: List<TodoToolItem>, previous: List<TodoToolItem>?): TodoDiffResult {
    val previousKnown = previous != null
    val previousItems = previous.orEmpty()
    val previousByTitle = LinkedHashMap<String, TodoToolItem>()
    previousItems.forEach { previousByTitle[it.content] = it }
    val currentTitles = current.map { it.content }.toSet()
    val retainedPositions = previousItems.filter { it.content in currentTitles }
        .mapIndexed { index, item -> item.content to index }
        .toMap()
    val rows = ArrayList<TodoDiffRow>()
    val unchanged = ArrayList<TodoToolItem>()
    var added = 0
    var updated = 0
    var retainedIndex = 0
    for (item in current) {
        val before = previousByTitle.remove(item.content)
        if (before == null) {
            added++
            rows += TodoDiffRow(item, TodoDiffChange.Added)
            continue
        }
        val moved = retainedPositions[item.content] != retainedIndex++
        val statusChanged = before.status != item.status
        if (statusChanged || moved) {
            updated++
            rows += TodoDiffRow(
                item = item,
                change = if (statusChanged) TodoDiffChange.Updated else TodoDiffChange.Moved,
                previousStatus = if (statusChanged) before.status else "",
            )
        } else {
            unchanged += item
        }
    }
    for (item in previousByTitle.values) {
        rows += TodoDiffRow(item, TodoDiffChange.Removed)
    }
    val removed = previousByTitle.size
    val parts = ArrayList<String>()
    if (added > 0) parts += "新增 " + added
    if (updated > 0) parts += "更新 " + updated
    if (removed > 0) parts += "移除 " + removed
    val summary = if (parts.isEmpty()) "清单没有变化" else parts.joinToString(" · ")
    return TodoDiffResult(
        rows = rows,
        unchanged = unchanged,
        added = added,
        updated = updated,
        removed = removed,
        summary = summary,
        caption = if (previousKnown) "与上次清单相比" else "首次记录",
        previousKnown = previousKnown,
    )
}
