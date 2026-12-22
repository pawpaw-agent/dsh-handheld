package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * web_search / web_fetch 工具结果的 meta 卡片模型（对齐 Web webCardModel）：
 * - search: {sources:[{url,title?,snippet?,publishedAt?}], truncated:boolean, answer?:string}
 * - fetch:  {url:string, statusCode:integer, truncated:boolean}
 * 结构不合法返回 null，由调用方回退通用输出卡片。
 */
internal data class WebSearchSource(
    val url: String,
    val title: String = "",
    val snippet: String = "",
    val publishedAt: String = "",
)

internal data class WebSearchCard(
    val sources: List<WebSearchSource>,
    val truncated: Boolean,
    val answer: String? = null,
)

internal data class WebFetchCard(
    val url: String,
    val statusCode: Int,
    val truncated: Boolean,
)

internal fun toolMetaFromResult(data: JSONObject?): String {
    val meta = data?.opt("meta") ?: return ""
    return if (meta is JSONObject || meta is JSONArray) meta.toString() else ""
}

internal fun parseJsonObject(raw: String?): JSONObject? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching { JSONObject(text) }.getOrNull()
}

private object InvalidString

/** 缺省/null 返回 null；字符串返回字符串；其他类型返回 InvalidString。 */
private fun optionalString(obj: JSONObject, key: String): Any? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return obj.opt(key) as? String ?: InvalidString
}

internal fun parseWebSearchMeta(metaJson: String?): WebSearchCard? {
    val meta = parseJsonObject(metaJson) ?: return null
    if (meta.opt("truncated") !is Boolean) return null
    val truncated = meta.optBoolean("truncated")
    val rawSources = meta.opt("sources") as? JSONArray ?: return null
    val sources = ArrayList<WebSearchSource>()
    for (i in 0 until rawSources.length()) {
        val item = rawSources.opt(i) as? JSONObject ?: return null
        val url = item.opt("url") as? String ?: return null
        val title = optionalString(item, "title")
        val snippet = optionalString(item, "snippet")
        val publishedAt = optionalString(item, "publishedAt")
        if (title === InvalidString || snippet === InvalidString || publishedAt === InvalidString) return null
        sources += WebSearchSource(
            url = url,
            title = title as? String ?: "",
            snippet = snippet as? String ?: "",
            publishedAt = publishedAt as? String ?: "",
        )
    }
    val answerRaw = optionalString(meta, "answer")
    if (answerRaw === InvalidString) return null
    return WebSearchCard(sources = sources, truncated = truncated, answer = answerRaw as? String)
}

internal fun parseWebFetchMeta(metaJson: String?): WebFetchCard? {
    val meta = parseJsonObject(metaJson) ?: return null
    val url = meta.opt("url") as? String ?: return null
    val statusRaw = meta.opt("statusCode") as? Number ?: return null
    val status = statusRaw.toDouble()
    if (status % 1.0 != 0.0 || status < Int.MIN_VALUE || status > Int.MAX_VALUE) return null
    if (meta.opt("truncated") !is Boolean) return null
    return WebFetchCard(url = url, statusCode = status.toInt(), truncated = meta.optBoolean("truncated"))
}

internal fun webSearchSourceTitle(source: WebSearchSource): String = source.title.trim().ifBlank { source.url }
