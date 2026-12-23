package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/*
 * Agent Teams（多智能体共享任务板）与子智能体目录模型：
 * 数据来自 Host session/projections 的 agentTeam / subagentCatalog 投影；
 * 团队开关走 agentTeams/setEnabled（CAS/保存失败由 Host 返回错误）。
 */

internal data class NativeAgentTeamTask(
    val id: String,
    val revision: Long,
    val subject: String,
    val description: String,
    val status: String,
    val ownerId: String,
    val ownerName: String,
    val blockedBy: List<String>,
    val ready: Boolean,
)

internal data class NativeAgentTeamState(
    val enabled: Boolean,
    val tasks: List<NativeAgentTeamTask>,
    val failure: String?,
)

internal data class NativeSubagentCatalogEntry(
    val id: String,
    val createdAt: Long,
    val mode: String,
    val label: String,
    val name: String,
)

internal data class NativeAgentTeamSnapshot(
    val team: NativeAgentTeamState?,
    val subagents: List<NativeSubagentCatalogEntry>,
)

/** 子智能体创建时间相对文案；无 createdAt 返回空串，未来时间按刚刚处理。 */
internal fun subagentAgeLabel(createdAt: Long, nowMillis: Long): String {
    if (createdAt <= 0L) return ""
    val delta = (nowMillis - createdAt).coerceAtLeast(0L)
    val minutes = delta / 60_000L
    return when {
        minutes < 1L -> "刚刚创建"
        minutes < 60L -> "创建于 " + minutes + " 分钟前"
        minutes < 24L * 60L -> "创建于 " + (minutes / 60L) + " 小时前"
        else -> "创建于 " + (minutes / (24L * 60L)) + " 天前"
    }
}

/** 停止子智能体确认框正文：优先显示子会话标题，空标题回退 sessionId；可附带运行中的下级子会话数。 */
internal fun subagentStopConfirmBody(title: String, sessionId: String, descendantCount: Int = 0): String {
    val label = title.trim().ifBlank { sessionId.trim() }
    val descendants = if (descendantCount > 0) "及其 " + descendantCount + " 个运行中的下级子会话" else ""
    return "将停止子会话「" + label + "」" + descendants + "当前正在进行的回合；会话与历史保留，不会归档。"
}

/**
 * 停止目标的深度优先顺序：先更深的下级、后其父级，targetId 始终最后；runningIds 非 null 时仅包含其中运行中的下级
 * （targetId 自身始终包含）。nodes 为展开后的子智能体目录树；重复/环由 visited 防止。
 */
internal fun subagentStopTargets(targetId: String, nodes: List<NativeSubagentNode>, runningIds: Set<String>? = null): List<String> {
    val childrenByParent = nodes.groupBy { it.parentId }
    val result = ArrayList<String>()
    val visited = HashSet<String>()
    fun visit(id: String) {
        if (!visited.add(id)) return
        childrenByParent[id].orEmpty().forEach { child -> visit(child.entry.id) }
        if (id == targetId || runningIds == null || id in runningIds) result += id
    }
    visit(targetId)
    return result
}

/** 解析 session/cancel envelope：成功返回 null；失败返回 Host message 或「停止请求被拒绝」；非 JSON 返回格式异常。 */
internal fun parseSubagentStopError(raw: String?): String? {
    val env = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return "停止响应格式异常"
    if (env.optBoolean("ok", false)) return null
    val message = env.optJSONObject("error")?.optString("message").orEmpty().trim()
    return message.ifBlank { "停止请求被拒绝" }
}

/** 递归展开后的子智能体节点：depth 从 1 起；ancestors 为祖先显示名（不含根会话）。 */
internal data class NativeSubagentNode(
    val entry: NativeSubagentCatalogEntry,
    val parentId: String,
    val depth: Int,
    val ancestors: List<String>,
)

/** 子智能体目录搜索：name/label/id/mode/父 id/祖先显示名任一包含查询（忽略大小写）；空查询返回全部。 */
internal fun filterSubagentNodes(nodes: List<NativeSubagentNode>, query: String): List<NativeSubagentNode> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return nodes
    return nodes.filter { node ->
        listOf(node.entry.name, node.entry.label, node.entry.id, node.entry.mode, node.parentId)
            .plus(node.ancestors)
            .any { it.lowercase().contains(needle) }
    }
}

internal data class AgentTeamSetOutcome(
    val ok: Boolean,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

private fun parseStringArray(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.optString(i).trim()
        if (value.isNotEmpty()) out.add(value)
    }
    return out
}

private fun parseTeamTask(obj: JSONObject?): NativeAgentTeamTask? {
    if (obj == null) return null
    val id = obj.optString("id").trim()
    val status = obj.optString("status").trim()
    if (id.isEmpty() || status !in setOf("pending", "in_progress", "completed", "deleted")) return null
    return NativeAgentTeamTask(
        id = id,
        revision = obj.optLong("revision", 0L),
        subject = obj.optString("subject"),
        description = obj.optString("description"),
        status = status,
        ownerId = obj.optString("ownerId").trim(),
        ownerName = obj.optString("ownerName").trim(),
        blockedBy = parseStringArray(obj.optJSONArray("blockedBy")),
        ready = obj.optBoolean("ready", false),
    )
}

internal fun parseAgentTeamState(obj: JSONObject?): NativeAgentTeamState? {
    if (obj == null) return null
    val failure = jsonText(obj, "failure").takeIf { it.isNotBlank() }
    val tasks = ArrayList<NativeAgentTeamTask>()
    val array = obj.optJSONArray("tasks")
    if (array != null) {
        for (i in 0 until array.length()) {
            val task = parseTeamTask(array.optJSONObject(i)) ?: continue
            if (task.status != "deleted") tasks.add(task)
        }
    }
    return NativeAgentTeamState(
        enabled = obj.optBoolean("enabled", false),
        tasks = tasks,
        failure = failure,
    )
}

private fun parseSubagentEntry(obj: JSONObject?): NativeSubagentCatalogEntry? {
    if (obj == null) return null
    val id = obj.optString("id").trim()
    if (id.isEmpty()) return null
    val mode = obj.optString("mode").trim().ifEmpty { "unknown" }
    return NativeSubagentCatalogEntry(
        id = id,
        createdAt = obj.optLong("createdAt", 0L),
        mode = mode,
        label = jsonText(obj, "label"),
        name = jsonText(obj, "name"),
    )
}

/** 解析 session/projections 的 value（含 values）为团队/子智能体快照；缺 values 时返回 null。 */
internal fun parseAgentTeamSnapshot(root: JSONObject?): NativeAgentTeamSnapshot? {
    if (root == null) return null
    val values = root.optJSONObject("values") ?: root
    // session/projections（正常）一定有 values；没有 agentTeam 且没有 subagentCatalog 时仍返回快照以区分“无投影”。
    if (root.optJSONObject("values") == null && !root.has("agentTeam") && !root.has("subagentCatalog")) return null
    val subagents = ArrayList<NativeSubagentCatalogEntry>()
    val catalog = values.optJSONArray("subagentCatalog")
    if (catalog != null) {
        for (i in 0 until catalog.length()) {
            parseSubagentEntry(catalog.optJSONObject(i))?.let { subagents.add(it) }
        }
    }
    return NativeAgentTeamSnapshot(
        team = parseAgentTeamState(values.optJSONObject("agentTeam")),
        subagents = subagents,
    )
}

internal fun parseAgentTeamSetEnvelope(raw: String?): AgentTeamSetOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return AgentTeamSetOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) return AgentTeamSetOutcome(true)
    val error = envelope.optJSONObject("error")
    return AgentTeamSetOutcome(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun agentTeamErrorMessage(code: String?, message: String?): String {
    val raw = message?.trim().orEmpty()
    return when (code) {
        "session/not-found" -> "会话不存在或已结束，请刷新后重试。"
        "gateway/bad-request" -> "当前会话不支持智能体团队协作设置。"
        else -> raw.takeIf { it.isNotEmpty() }?.let { "智能体团队设置保存失败：$it" } ?: "智能体团队设置保存失败，请稍后重试。"
    }
}

/** 共享任务搜索：主题/说明/负责人 id/负责人名/状态标签任一包含查询（忽略大小写）；空查询返回全部。 */
internal fun filterAgentTeamTasks(tasks: List<NativeAgentTeamTask>, query: String): List<NativeAgentTeamTask> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return tasks
    return tasks.filter { task ->
        listOf(task.subject, task.description, task.ownerId, task.ownerName, agentTeamTaskStatusLabel(task))
            .any { it.lowercase().contains(needle) }
    }
}

/** Web 共享任务顺序：进行中（源顺序）→ 待处理（源顺序）→ 已完成（倒序）。 */
internal fun groupAgentTeamTasks(tasks: List<NativeAgentTeamTask>): List<NativeAgentTeamTask> {
    val inProgress = tasks.filter { it.status == "in_progress" }
    val pending = tasks.filter { it.status == "pending" }
    val completed = tasks.filter { it.status == "completed" }.reversed()
    return inProgress + pending + completed
}

internal fun agentTeamTaskOwnerLabel(task: NativeAgentTeamTask): String =
    task.ownerName.ifBlank { task.ownerId }.ifBlank { "未分配" }

internal fun agentTeamTaskStatusLabel(task: NativeAgentTeamTask): String = when (task.status) {
    "completed" -> "已完成"
    "in_progress" -> "进行中"
    else -> if (!task.ready || task.blockedBy.isNotEmpty()) "被依赖阻塞" else "待处理"
}


/**
 * 将各会话的 subagentCatalog 展开为 DFS 先序的扁平列表（对齐 Web 展平所有可达后代）：
 * 跳过 external 子项的后代、根会话回环与重复 id；限制深度/总数防止病态树。
 */
internal fun flattenSubagentCatalog(
    rootId: String,
    catalogs: Map<String, List<NativeSubagentCatalogEntry>>,
    maxDepth: Int = 6,
    maxNodes: Int = 100,
): List<NativeSubagentNode> {
    val result = ArrayList<NativeSubagentNode>()
    val seen = HashSet<String>()
    seen.add(rootId)
    fun visit(entry: NativeSubagentCatalogEntry, parentId: String, depth: Int, ancestors: List<String>) {
        if (result.size >= maxNodes || !seen.add(entry.id)) return
        result += NativeSubagentNode(entry, parentId, depth, ancestors)
        if (entry.mode == "external" || depth >= maxDepth) return
        val displayName = subagentDisplayName(entry)
        for (child in catalogs[entry.id].orEmpty()) {
            visit(child, entry.id, depth + 1, ancestors + displayName)
        }
    }
    for (entry in catalogs[rootId].orEmpty()) visit(entry, rootId, 1, emptyList())
    return result
}

internal fun subagentAncestorLabel(node: NativeSubagentNode): String =
    node.ancestors.joinToString(" / ")

internal fun subagentDisplayName(entry: NativeSubagentCatalogEntry): String =
    entry.label.ifBlank { entry.name }.ifBlank { entry.id }

internal fun subagentModeLabel(entry: NativeSubagentCatalogEntry): String = when (entry.mode) {
    "continuable" -> "可继续对话"
    "one-shot" -> "一次性"
    "external" -> "外部任务"
    else -> "子智能体"
}
