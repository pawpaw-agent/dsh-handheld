package com.dshhandheld.diag

import org.json.JSONObject

/** Whitelist fields from the already published UI snapshot. Never export the host objects. */
internal fun diagnosticSummary(stateJson: String, device: String, lastError: String?): String {
    val state = JSONObject(stateJson)
    return buildString {
        appendLine("── 连接状态快照──")
        appendLine("App ${state.optString("version", "?")} · ${state.optString("rustVersion", "?")}")
        appendLine(device)
        appendLine("连接阶段   ${state.optString("phase", "?")} · 隧道存活=${state.optBoolean("tunnelAlive")}")
        appendLine("隧道基址   ${state.optString("base").ifBlank { "（无）" }}")
        appendLine("主机数量   ${state.optJSONArray("hosts")?.length() ?: 0} · 当前 ID=${state.optString("activeId").ifBlank { "无" }}")
        appendLine("自动连接   ${state.optBoolean("autoConnect")} · 任务提醒=${state.optBoolean("notify")}")
        appendLine("自动重试   ${state.optInt("retryAttempt")} 次 · 快照时剩余 ${state.optLong("retryNextInMs")} ms")
        appendLine("上次错误   ${lastError ?: state.optString("error").ifBlank { "（无）" }}")
        appendLine("页面错误   ${state.optString("webError").ifBlank { "（无）" }}")
    }.let { LogText.message(it) }
}
