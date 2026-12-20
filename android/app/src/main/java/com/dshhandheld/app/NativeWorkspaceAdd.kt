package com.dshhandheld.app

import org.json.JSONObject


internal data class WorkspaceMutationOutcome(
    val ok: Boolean,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

/** 解析 workspace/rename|delete 的 envelope；成功只关心 ok，失败保留错误码/消息。 */
internal fun parseWorkspaceMutationEnvelope(raw: String?): WorkspaceMutationOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return WorkspaceMutationOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) return WorkspaceMutationOutcome(true)
    val error = envelope.optJSONObject("error")
    return WorkspaceMutationOutcome(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun workspaceMutationErrorMessage(code: String?, message: String?): String = when (code) {
    "workspace/not-found" -> "工作区不存在或已删除，请刷新后重试。"
    "workspace/name-conflict" -> "工作区名称已存在，请换一个名称。"
    "gateway/bad-request" -> "工作区名称不能为空。"
    else -> message?.trim()?.takeIf { it.isNotEmpty() }?.let { "操作失败：" + it } ?: "操作失败，请稍后重试。"
}


internal data class WorkspaceArchiveAllOutcome(
    val ok: Boolean,
    val newlyArchived: Int = 0,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

/** 解析 workspace/archiveAllSessions：成功要求 value.newlyArchivedSessionIds 数组，失败保留业务错误。 */
internal fun parseWorkspaceArchiveAllEnvelope(raw: String?): WorkspaceArchiveAllOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return WorkspaceArchiveAllOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) {
        val value = envelope.optJSONObject("value")
        val newly = value?.optJSONArray("newlyArchivedSessionIds")
            ?: return WorkspaceArchiveAllOutcome(false, errorCode = "invalid", errorMessage = "响应缺少归档结果")
        return WorkspaceArchiveAllOutcome(true, newlyArchived = newly.length())
    }
    val error = envelope.optJSONObject("error")
    return WorkspaceArchiveAllOutcome(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun workspaceArchiveAllErrorMessage(code: String?, message: String?): String = when (code) {
    "workspace/sessions-active" ->
        "工作区内仍有运行中的工作，无法归档全部会话；请先停止相关回合、子代理、后台任务或定时任务后重试。"
    "workspace/not-found" -> "工作区不存在或已删除，请刷新后重试。"
    "gateway/bad-request" -> "工作区参数无效，请刷新后重试。"
    else -> message?.trim()?.takeIf { it.isNotEmpty() }?.let { "归档全部会话失败：" + it } ?: "归档全部会话失败，请稍后重试。"
}


internal data class WorkspaceReorderOutcome(
    val ok: Boolean,
    val workspaceIds: List<String> = emptyList(),
    val sessionIds: List<String> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

/** 解析 workspace/insertBefore（workspaceIds）或 workspace/insertSessionBefore（workspace.sessionIds）。 */
internal fun parseWorkspaceReorderEnvelope(raw: String?, sessionMove: Boolean = false): WorkspaceReorderOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return WorkspaceReorderOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) {
        val value = envelope.optJSONObject("value")
        val array = if (sessionMove) value?.optJSONObject("workspace")?.optJSONArray("sessionIds") else value?.optJSONArray("workspaceIds")
        if (array == null) return WorkspaceReorderOutcome(false, errorCode = "invalid", errorMessage = "响应缺少顺序结果")
        val ids = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val id = array.optString(i).trim()
            if (id.isNotEmpty()) ids.add(id)
        }
        return if (sessionMove) WorkspaceReorderOutcome(true, sessionIds = ids) else WorkspaceReorderOutcome(true, workspaceIds = ids)
    }
    val error = envelope.optJSONObject("error")
    return WorkspaceReorderOutcome(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun workspaceReorderErrorMessage(code: String?, message: String?): String = when (code) {
    "workspace/move-invalid" -> "该会话尚未归属此工作区，或目标位置无效，无法调整顺序。"
    "workspace/not-found" -> "工作区不存在或已删除，请刷新后重试。"
    "gateway/bad-request" -> "排序参数无效，请刷新后重试。"
    else -> message?.trim()?.takeIf { it.isNotEmpty() }?.let { "调整顺序失败：" + it } ?: "调整顺序失败，请稍后重试。"
}

/** 添加工作区（workspace/create）响应的纯解析结果，便于单测与错误文案映射。 */
internal data class WorkspaceAddOutcome(
    val ok: Boolean,
    val created: Boolean = false,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal fun parseWorkspaceCreateEnvelope(raw: String?): WorkspaceAddOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return WorkspaceAddOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) {
        val value = envelope.optJSONObject("value")
        val workspace = value?.optJSONObject("workspace")
        val id = workspace?.optString("workspaceId").orEmpty().trim()
        if (id.isEmpty()) {
            return WorkspaceAddOutcome(false, errorCode = "invalid", errorMessage = "响应缺少工作区信息")
        }
        return WorkspaceAddOutcome(true, created = value.optBoolean("created", false))
    }
    val error = envelope.optJSONObject("error")
    return WorkspaceAddOutcome(
        ok = false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun workspaceAddErrorMessage(code: String?, message: String?): String = when (code) {
    "workspace/invalid-path" -> "无法添加工作区：路径不存在或不是目录。请填写 Host 上已存在的目录绝对路径。"
    "gateway/bad-request" -> "请输入有效的 Host 目录路径。"
    "workspace/not-found" -> "工作区不可用，请刷新后重试。"
    else -> message?.trim()?.takeIf { it.isNotEmpty() }?.let { "添加工作区失败：" + it } ?: "添加工作区失败，请稍后重试。"
}
