package com.dshhandheld.app

/**
 * 设置 → 子智能体 → 运行限制的纯输入逻辑（对齐 Web subagent limits 表单）：
 * maxDepth 为不小于 0 的整数（0 禁用子智能体、1 仅主 Agent 可创建）；maxActiveSubagents 为不小于 1 的整数。
 */
internal fun parseSubagentMaxDepth(raw: String): Int? {
    val text = raw.trim()
    if (!Regex("^\\d+$").matches(text)) return null
    return text.toIntOrNull()?.takeIf { it >= 0 }
}

internal fun parseSubagentMaxActive(raw: String): Int? {
    val text = raw.trim()
    if (!Regex("^\\d+$").matches(text)) return null
    return text.toIntOrNull()?.takeIf { it >= 1 }
}

/** 只生成相对 Host 当前值有变化的设置路径→值，保持 maxDepth 在 maxActiveSubagents 之前。 */
internal fun subagentLimitsUpdates(
    currentDepth: Int,
    currentActive: Int,
    nextDepth: Int,
    nextActive: Int,
): LinkedHashMap<String, Int> {
    val out = LinkedHashMap<String, Int>()
    if (nextDepth != currentDepth) out["maxDepth"] = nextDepth
    if (nextActive != currentActive) out["maxActiveSubagents"] = nextActive
    return out
}
