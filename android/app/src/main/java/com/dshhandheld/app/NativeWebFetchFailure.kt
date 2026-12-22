package com.dshhandheld.app

import org.json.JSONObject

/** web_fetch 失败码 → 与 Web tool.webFetch.failure.* 一致的中文提示（未知码返回 null 保留原始输出）。 */
internal fun webFetchFailureLabel(code: String?): String? = when (code?.trim()) {
    "WEB_FETCH_DNS_FAILED" -> "无法解析域名，请检查网络、代理或 DNS 设置"
    "WEB_FETCH_CONNECTION_REFUSED" -> "连接被拒绝，请检查地址、端口或代理"
    "WEB_FETCH_CONNECTION_TIMEOUT" -> "连接超时，请检查网络或代理后重试"
    "WEB_FETCH_CERTIFICATE_INVALID" -> "安全证书校验失败，请检查系统时间、代理或证书配置"
    "WEB_FETCH_CONNECTION_INTERRUPTED" -> "连接中断，请稍后重试"
    "WEB_FETCH_NETWORK_UNREACHABLE" -> "网络或主机不可达，请检查网络连接或代理"
    "WEB_FETCH_NETWORK_ERROR" -> "网络请求失败，详情见输出"
    else -> null
}

/** tool/result 顶层 error 对象中的工具错误信息（name/code/reason）。 */
internal data class ToolErrorDetails(
    val name: String = "",
    val code: String = "",
    val reason: String = "",
)

internal fun toolErrorDetailsFromResult(data: JSONObject?): ToolErrorDetails {
    val error = data?.optJSONObject("error") ?: return ToolErrorDetails()
    return ToolErrorDetails(
        name = jsonText(error, "name"),
        code = jsonText(error, "code"),
        reason = jsonText(error, "reason"),
    )
}

internal fun toolErrorCodeFromResult(data: JSONObject?): String = toolErrorDetailsFromResult(data).code

/** Auto review 拒绝（Web deriveAutoReviewDenial）：仅 AutoReviewDeniedError + AUTO_REVIEW_DENIED 才映射。 */
internal data class AutoReviewDenial(val summary: String, val message: String)

internal fun autoReviewDenial(errorName: String, errorCode: String, errorReason: String): AutoReviewDenial? {
    if (errorName != "AutoReviewDeniedError" || errorCode != "AUTO_REVIEW_DENIED") return null
    val normalized = errorReason.trim().replace(Regex("[\\r\\n\\u2028\\u2029]+"), " ")
    val reason = normalized.ifBlank { "Auto review 未授权此次操作" }
    return AutoReviewDenial("Auto review 已拒绝", "工具未执行。原因：" + reason)
}

/** 折叠工具行的错误摘要（对齐 Web errorSummary）：Auto review / web_fetch / 提问取消中断优先，否则回退结果首行或「失败」。 */
internal fun toolErrorSummary(errorName: String, errorCode: String, errorReason: String, result: String): String {
    autoReviewDenial(errorName, errorCode, errorReason)?.let { return it.summary }
    webFetchFailureLabel(errorCode)?.let { return it }
    askQuestionErrorState(errorCode)?.let { return it.summary }
    return toolFirstLine(result).ifBlank { "失败" }
}
