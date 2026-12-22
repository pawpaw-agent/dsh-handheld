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
