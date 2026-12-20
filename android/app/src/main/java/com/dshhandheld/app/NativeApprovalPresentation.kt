package com.dshhandheld.app

import org.json.JSONObject

/** 原生审批卡展示文案（标题 + 工具标签）。 */
internal data class ApprovalCardPresentation(
    val title: String,
    val toolLabel: String,
)

private fun JSONObject.cleanText(key: String): String =
    if (!has(key) || isNull(key)) "" else optString(key, "").trim()

/**
 * 对齐 Web ApprovalPanel 的展示规则：
 * - 标题优先取 Host 提供的 displayReason 本地化文案（中文 → 英文）；
 * - 没有 displayReason 时才回退 reason（审计/旧 Host 原因），再空才用中文兜底模板；
 * - displayReason 存在时不再把英文 reason 作为标题或第二行；
 * - 工具名用现有中文工具标签（bash/pwsh → 运行命令），未知工具保留原始名，但不再作为标题。
 */
internal fun approvalCardPresentation(request: JSONObject): ApprovalCardPresentation {
    val rawTool = request.cleanText("toolName")
    val toolLabel = when {
        rawTool.isEmpty() -> "工具"
        else -> toolTitleLabel(rawTool).takeIf { it != "工具调用" } ?: rawTool
    }
    val displayReason = request.optJSONObject("displayReason")
    val localized = displayReason?.cleanText("zh").orEmpty()
        .ifBlank { displayReason?.cleanText("en").orEmpty() }
    val title = localized
        .ifBlank { request.cleanText("reason") }
        .ifBlank { if (toolLabel == "工具") "工具请求越权执行" else "工具 $toolLabel 请求越权执行" }
    return ApprovalCardPresentation(title = title, toolLabel = toolLabel)
}
