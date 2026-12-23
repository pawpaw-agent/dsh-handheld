package com.dshhandheld.app

/**
 * bash/pwsh 输出末尾退出状态解析（对齐 Web parseExitStatus/terminalFailed）：
 * - "\n[exit code: N]"（N 为整数或 null）
 * - "\n[killed by signal: SIG]"（信号名）
 * 仅匹配末尾；无后缀视为无退出状态（成功）。0 退出码不算失败，也不显示徽标。
 */
internal data class TerminalOutputStatus(
    val output: String,
    val hasExitCode: Boolean = false,
    val exitCode: Int? = null,
    val signal: String = "",
) {
    val failed: Boolean get() = signal.isNotBlank() || (hasExitCode && exitCode != 0)

    /** 与 Web terminalExitLabel 对齐：失败时显示「退出码 N」/「无退出码」/「信号 SIG」，成功返回 null。 */
    val label: String?
        get() = when {
            !failed -> null
            signal.isNotBlank() -> "信号 " + signal
            exitCode == null -> "无退出码"
            else -> "退出码 " + exitCode
        }
}

internal fun parseTerminalOutputStatus(raw: String): TerminalOutputStatus {
    val signal = Regex("\\n\\[killed by signal: ([^\\]\\n]+)\\]$").find(raw)
    if (signal != null) {
        return TerminalOutputStatus(output = raw.substring(0, signal.range.first), signal = signal.groupValues[1])
    }
    val exit = Regex("\\n\\[exit code: (-?\\d+|null)\\]$").find(raw)
    if (exit != null) {
        val token = exit.groupValues[1]
        val code = if (token == "null") null else token.toIntOrNull()
        return TerminalOutputStatus(
            output = raw.substring(0, exit.range.first),
            hasExitCode = true,
            exitCode = code,
        )
    }
    return TerminalOutputStatus(output = raw)
}
