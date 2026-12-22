package com.dshhandheld.app

import org.json.JSONObject

/**
 * 设置 → 网页搜索与获取的纯解析逻辑（对齐 Web settings-web-search）：
 * - web/listProviders 返回 search/fetch 两组 {id,title?,description?}；
 * - provider 选择留空=AUTO（写设置时 unset），DeepSeek 两个 API provider 有固定本地化名称；
 * - 数值字段 count 为 1–50、maxUses 为 >=1，空串表示使用默认（unset）；
 * - 计费方式仅 auto / account / api-key，非法值归一为 auto。
 */
internal data class WebSearchProviderUi(
    val id: String,
    val title: String,
    val description: String,
)

internal data class WebSearchProviderLists(
    val search: List<WebSearchProviderUi>,
    val fetch: List<WebSearchProviderUi>,
)

private fun localizedText(raw: Any?): String = when (raw) {
    is String -> raw.trim()
    is JSONObject -> {
        val preferred = listOf("zh", "en").firstNotNullOfOrNull { key -> raw.optString(key).trim().takeIf { it.isNotEmpty() } }
        preferred ?: raw.keys().asSequence().mapNotNull { key -> raw.optString(key).trim().takeIf { it.isNotEmpty() } }.firstOrNull().orEmpty()
    }
    else -> ""
}

internal fun parseWebSearchProviders(root: JSONObject?): WebSearchProviderLists {
    fun parseArray(key: String): List<WebSearchProviderUi> {
        val array = root?.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<WebSearchProviderUi>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue
            val title = item.optString("title").trim().ifBlank { id }
            out += WebSearchProviderUi(id = id, title = title, description = localizedText(item.opt("description")))
        }
        return out.distinctBy { it.id }
    }
    return WebSearchProviderLists(search = parseArray("search"), fetch = parseArray("fetch"))
}

/** provider 选择器显示名：Web 固定翻译优先，其次服务端 title，再回退 id；missing 表示已保存但当前列表无此 id。 */
internal fun webSearchProviderLabel(id: String, providers: List<WebSearchProviderUi>, missing: Boolean = false): String {
    if (id.isEmpty()) return "自动选择"
    val title = when (id) {
        "deepseek-search-api" -> "DeepSeek Search API"
        "deepseek-official" -> "DeepSeek 服务端搜索"
        "http" -> "本机直接获取"
        "deepseek-fetch-api" -> "DeepSeek Fetch API"
        else -> providers.firstOrNull { it.id == id }?.title ?: id
    }
    return if (missing) title + "（未加载）" else title
}

internal data class OptionalBoundedInt(val value: Int?, val valid: Boolean)

internal fun parseOptionalBoundedInt(raw: String, min: Int, max: Int? = null): OptionalBoundedInt {
    val text = raw.trim()
    if (text.isEmpty()) return OptionalBoundedInt(null, true)
    if (!Regex("^\\d+$").matches(text)) return OptionalBoundedInt(null, false)
    val value = text.toIntOrNull() ?: return OptionalBoundedInt(null, false)
    if (value < min) return OptionalBoundedInt(null, false)
    if (max != null && value > max) return OptionalBoundedInt(null, false)
    return OptionalBoundedInt(value, true)
}

/** 提供方类型（对齐 Web searchKind/fetchKind）：决定是否显示 DeepSeek 计费方式与插件提示。 */
internal enum class WebSearchProviderKind { None, DeepSeek, Legacy, Local, Plugin }

internal fun webSearchProviderKind(
    capability: String,
    id: String,
    providers: List<WebSearchProviderUi>,
    providersKnown: Boolean,
): WebSearchProviderKind {
    if (id.isBlank()) return WebSearchProviderKind.None
    val registered = !providersKnown || providers.any { it.id == id }
    if (!registered) return WebSearchProviderKind.None
    return when (capability) {
        "search" -> when (id) {
            "deepseek-search-api" -> WebSearchProviderKind.DeepSeek
            "deepseek-official" -> WebSearchProviderKind.Legacy
            else -> if (providersKnown) WebSearchProviderKind.Plugin else WebSearchProviderKind.None
        }
        "fetch" -> when (id) {
            "http" -> WebSearchProviderKind.Local
            "deepseek-fetch-api" -> WebSearchProviderKind.DeepSeek
            else -> if (providersKnown) WebSearchProviderKind.Plugin else WebSearchProviderKind.None
        }
        else -> WebSearchProviderKind.None
    }
}

/** WebSearch 自动刷新间隔（进入网页搜索页签后定时刷新提供方/凭据，近似 Web 事件推送）。 */
internal const val WEB_SEARCH_AUTO_REFRESH_MS = 20_000L

/** Web 中计费方式会被 `web-deepseek-api` 的高级覆盖字段禁用：返回已设置的覆盖字段名（非空值）。 */
internal fun webSearchBillingOverrideFields(value: JSONObject?, capability: String): List<String> {
    val fields = listOf(capability + "BaseURL", capability + "ApiKeyEnv")
    return fields.filter { value?.optString(it)?.trim()?.isNotEmpty() == true }
}

/** AnySearch 页脚提示：已提供「网页搜索」设置页时引导过去，否则保留 Web 端说明。 */
internal fun anySearchRoutingHint(webSearchPageAvailable: Boolean): String = if (webSearchPageAvailable) {
    "API Key、连通性与运行状态在本页管理；web_search / web_fetch 的搜索源路由、DeepSeek API 等可在「网页搜索」页调整。"
} else {
    "原生端仅提供 API Key 与运行状态管理；web_search / web_fetch 的搜索源路由切换请在 Web 端设置。"
}

internal fun webSearchBillingValue(raw: String?): String =
    raw?.trim()?.takeIf { it == "auto" || it == "account" || it == "api-key" } ?: "auto"

/** 可选的 http(s) Base URL：留空=使用官方地址（unset）；填写须无空白并以 http:// 或 https:// 开头。 */
internal data class OptionalBaseUrl(val value: String?, val valid: Boolean)

internal fun parseOptionalBaseUrl(raw: String): OptionalBaseUrl {
    val text = raw.trim()
    if (text.isEmpty()) return OptionalBaseUrl(null, true)
    if (text.any { it.isWhitespace() }) return OptionalBaseUrl(null, false)
    if (!text.startsWith("http://") && !text.startsWith("https://")) return OptionalBaseUrl(null, false)
    return OptionalBaseUrl(text, true)
}
