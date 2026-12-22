package com.dshhandheld.app

/**
 * 设置 → 执行限制的纯数字输入逻辑：对应 Web settings-agent-loop（agent-loop 命名空间）
 * 与 settings-shell（bash-sandbox / pwsh-sandbox 命名空间）。字段留空表示使用默认值，
 * 填写时必须是 >= min 的正整数（Web 对空值执行 unset/恢复默认）。
 */
internal data class OptionalPositiveInt(val value: Int?, val valid: Boolean)

internal fun parseOptionalPositiveInt(raw: String, min: Int = 1): OptionalPositiveInt {
    val text = raw.trim()
    if (text.isEmpty()) return OptionalPositiveInt(null, true)
    if (!Regex("^\\d+$").matches(text)) return OptionalPositiveInt(null, false)
    val value = text.toIntOrNull() ?: return OptionalPositiveInt(null, false)
    if (value < min) return OptionalPositiveInt(null, false)
    return OptionalPositiveInt(value, true)
}
