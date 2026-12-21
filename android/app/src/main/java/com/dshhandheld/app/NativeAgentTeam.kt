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

internal fun subagentDisplayName(entry: NativeSubagentCatalogEntry): String =
    entry.label.ifBlank { entry.name }.ifBlank { entry.id }

internal fun subagentModeLabel(entry: NativeSubagentCatalogEntry): String = when (entry.mode) {
    "continuable" -> "可继续对话"
    "one-shot" -> "一次性"
    "external" -> "外部任务"
    else -> "子智能体"
}
