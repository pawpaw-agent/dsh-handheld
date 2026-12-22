package com.dshhandheld.app

import org.json.JSONObject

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

/** 子智能体模型选择命名空间 `subagent-model-selection-settings` 的一个 provider/model 路由。 */
internal data class SubagentModelRoute(val provider: String, val model: String)

internal data class SubagentModelSelection(
    val enabled: Boolean = false,
    val allowedModels: List<SubagentModelRoute> = emptyList(),
    val defaultModel: SubagentModelRoute? = null,
) {
    val invalid: Boolean get() = enabled && allowedModels.isEmpty()
}

/** 解析 subagent-model-selection-settings 的 value：enabled、去重排序的 allowedModels、可选 defaultModel。 */
internal fun parseSubagentModelSelection(value: JSONObject?): SubagentModelSelection {
    val enabled = value?.optBoolean("enabled", false) ?: false
    val routes = ArrayList<SubagentModelRoute>()
    val array = value?.optJSONArray("allowedModels")
    if (array != null) {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val provider = item.optString("provider").trim()
            val model = item.optString("model").trim()
            if (provider.isNotEmpty() && model.isNotEmpty()) routes += SubagentModelRoute(provider, model)
        }
    }
    val default = value?.optJSONObject("defaultModel")?.let { item ->
        val provider = item.optString("provider").trim()
        val model = item.optString("model").trim()
        if (provider.isNotEmpty() && model.isNotEmpty()) SubagentModelRoute(provider, model) else null
    }
    return SubagentModelSelection(enabled = enabled, allowedModels = sortedSubagentRoutes(routes), defaultModel = default)
}

internal fun subagentModelRouteKey(route: SubagentModelRoute): String = route.provider + "|" + route.model

/** 子智能体模型列表的一行展示项（目录模型或已保存但当前不可用的路由）。 */
internal data class SubagentModelOption(
    val route: SubagentModelRoute,
    val title: String,
    val subtitle: String,
)

/** 按模型名/提供方名/路由搜索（忽略大小写与首尾空白）；空查询返回全部选项。 */
internal fun filterSubagentModelOptions(query: String, options: List<SubagentModelOption>): List<SubagentModelOption> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return options
    return options.filter { option ->
        option.title.lowercase().contains(q) ||
            option.subtitle.lowercase().contains(q) ||
            option.route.provider.lowercase().contains(q) ||
            option.route.model.lowercase().contains(q)
    }
}

internal fun sortedSubagentRoutes(routes: Collection<SubagentModelRoute>): List<SubagentModelRoute> =
    routes.distinct().sortedWith(compareBy({ it.provider }, { it.model }))

/** 切换一个允许模型；保持按 provider/model 排序便于稳定保存与展示。 */
internal fun toggleSubagentAllowedModel(current: List<SubagentModelRoute>, route: SubagentModelRoute): List<SubagentModelRoute> =
    sortedSubagentRoutes(if (route in current) current.filterNot { it == route } else current + route)

/** 与 Host 当前模型选择相比是否有变化（允许模型按集合比较，顺序无关）。 */
internal fun subagentModelSelectionDirty(current: SubagentModelSelection, draft: SubagentModelSelection): Boolean =
    current.enabled != draft.enabled ||
        current.defaultModel != draft.defaultModel ||
        current.allowedModels.toSet() != draft.allowedModels.toSet()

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
