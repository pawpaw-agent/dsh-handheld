package com.dshhandheld.app

import org.json.JSONObject

/*
 * Agent 终端的徽标与 handBack 协议解析（对齐 Web terminal 面板）：
 *  - Agent 徽标：origin=agent 且 control=agent；
 *  - 沙箱徽标：origin=agent 且 sandboxMode 为只读/工作区写（移动端无 tooltip，直接展示「只读沙箱」/「工作区沙箱」）；
 *  - 「交还给 Agent」仅在已连接、运行中、origin=agent、control=user 且 Agent 未释放时可用。
 */

internal data class TerminalAgentNotice(
    val showAgentBadge: Boolean,
    val sandboxLabel: String?,
    val returnable: Boolean,
    val agentHint: String = "由 Agent 打开。你一输入就由你接管，交还之前 Agent 只能读取。",
    val sandboxHint: String = "",
    val handBackHint: String = "交还后 Agent 可以继续向这个终端输入；你再次输入会重新接管。",
)

internal fun terminalAgentNotice(info: TerminalInfo?, phase: TerminalPhase): TerminalAgentNotice? {
    if (info == null) return null
    val sandboxLabel = if (info.origin == "agent") {
        when (info.sandboxMode) {
            "read-only" -> "只读沙箱"
            "workspace-write" -> "工作区沙箱"
            else -> null
        }
    } else {
        null
    }
    val showAgentBadge = info.origin == "agent" && info.control == "agent"
    val returnable = phase == TerminalPhase.Connected &&
        info.state == "running" &&
        info.origin == "agent" &&
        info.control == "user" &&
        !info.agentReleased
    if (!showAgentBadge && sandboxLabel == null && !returnable) return null
    return TerminalAgentNotice(
        showAgentBadge = showAgentBadge,
        sandboxLabel = sandboxLabel,
        returnable = returnable,
        sandboxHint = when (info.sandboxMode) {
            "read-only" -> "命令在 Agent 的只读沙箱里运行，包括你在这里输入的命令。"
            "workspace-write" -> "命令在 Agent 的工作区沙箱里运行，包括你在这里输入的命令。"
            else -> ""
        },
    )
}


/** watch 帧中新出现（不在上一帧/已开 tab/本地已关闭或正在关闭）的外部终端 ID，供面板自动开 tab。 */
internal fun terminalWatchAutoOpenIds(
    previousIds: Set<String>?,
    currentIds: Set<String>,
    openTabIds: Set<String>,
    excludedIds: Set<String>,
): Set<String> = currentIds.filter { id ->
    id !in openTabIds && id !in excludedIds && (previousIds == null || id !in previousIds)
}.toSet()

internal sealed interface TerminalHandBackResult {
    data class Outcome(val outcome: String) : TerminalHandBackResult
    data class Failure(val message: String) : TerminalHandBackResult
}

internal fun parseTerminalHandBackEnvelope(raw: String?): TerminalHandBackResult {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return TerminalHandBackResult.Failure("Host 未返回交还结果。")
    val root = runCatching { JSONObject(text) }.getOrNull()
    if (root == null) {
        val naked = text.trim('"')
        if (naked == "returned" || naked == "needs-confirmation" || naked == "unavailable") {
            return TerminalHandBackResult.Outcome(naked)
        }
        return TerminalHandBackResult.Failure("交还终端响应格式异常。")
    }
    if (root.optBoolean("ok", false)) {
        val result = root.opt("value")?.takeIf { it != JSONObject.NULL }?.toString().orEmpty()
        return if (result == "returned" || result == "needs-confirmation" || result == "unavailable") {
            TerminalHandBackResult.Outcome(result)
        } else {
            TerminalHandBackResult.Failure("未知的交还结果：${result.ifBlank { "（空）" }}")
        }
    }
    val error = root.optJSONObject("error")
    val code = error?.optString("code").orEmpty()
    val message = error?.optString("message").orEmpty().trim()
    return TerminalHandBackResult.Failure(
        when (code) {
            "terminal/unavailable" -> "此终端已不存在，可能已关闭。"
            else -> message.ifBlank { "交还终端失败，请稍后重试。" }
        },
    )
}
