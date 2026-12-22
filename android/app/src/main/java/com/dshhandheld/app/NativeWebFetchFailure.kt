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

/** tool/result 的 error 对象里携带的工具错误码（当前用于 web_fetch 失败提示）。 */
internal fun toolErrorCodeFromResult(data: JSONObject?): String = jsonText(data?.optJSONObject("error"), "code")
