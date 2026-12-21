package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/*
 * 设置 → 模型：添加自定义模型 API 提供商（对齐 Web CustomProviderCard 的最小表单）。
 * 写入方式与 Web 一致：settings/mutate 在 llm-pi-ai 的 providers.<route> 设置完整 profile；
 * 若填写 API Key，则凭据写入派生 ref（route 大写非字母数字转下划线 + _API_KEY）。
 */

internal const val CUSTOM_PROVIDER_NAMESPACE = "llm-pi-ai"

internal val CUSTOM_PROVIDER_PROTOCOLS = listOf(
    "openai-completions",
    "openai-responses",
    "anthropic-messages",
    "google-generative-ai",
)

internal fun customProviderProtocolLabel(protocol: String): String = when (protocol) {
    "openai-completions" -> "OpenAI Chat Completions（兼容）"
    "openai-responses" -> "OpenAI Responses"
    "anthropic-messages" -> "Anthropic Messages（兼容）"
    "google-generative-ai" -> "Google Gemini"
    else -> protocol
}

internal data class CustomProviderInput(
    val route: String = "",
    val displayName: String = "",
    val protocol: String = "openai-completions",
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelsText: String = "",
)

internal data class CustomProviderErrors(
    val route: String? = null,
    val protocol: String? = null,
    val baseUrl: String? = null,
    val apiKey: String? = null,
    val models: String? = null,
) {
    val ok: Boolean get() = route == null && protocol == null && baseUrl == null && apiKey == null && models == null
}

internal fun deriveCustomProviderKeyRef(route: String): String =
    route.trim().uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]+"), "_") + "_API_KEY"

internal fun parseCustomProviderModelIds(raw: String): List<String> =
    raw.split(Regex("[,\n，]+")).map { it.trim() }.filter { it.isNotEmpty() }

private fun isHttpUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
}.getOrDefault(false)

internal fun validateCustomProvider(input: CustomProviderInput, takenRoutes: Set<String>): CustomProviderErrors {
    val route = input.route.trim()
    val routeError = when {
        route.isEmpty() -> "请输入 Provider ID"
        !Regex("^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$").matches(route) ->
            "Provider ID 需以小写字母开头，只含小写字母、数字和连字符（如 acme-gateway）"
        route in takenRoutes -> "Provider ID 已存在，请换一个"
        else -> null
    }
    val protocolError = if (input.protocol !in CUSTOM_PROVIDER_PROTOCOLS) "请选择有效的 API 协议" else null
    val baseUrl = input.baseUrl.trim()
    val baseUrlError = when {
        baseUrl.isEmpty() -> "请输入 Base URL"
        !isHttpUrl(baseUrl) -> "Base URL 需为 http:// 或 https:// 地址"
        else -> null
    }
    val modelIds = parseCustomProviderModelIds(input.modelsText)
    val duplicateModel = modelIds.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
    val modelsError = when {
        modelIds.isEmpty() -> "请至少填写一个模型 ID"
        duplicateModel != null -> "模型 ID 重复：$duplicateModel"
        else -> null
    }
    val key = input.apiKey.trim()
    val keyError = when {
        input.protocol == "google-generative-ai" && key.isEmpty() -> "Google Gemini 协议需要填写 API 密钥"
        key.isEmpty() -> null
        key.startsWith("Bearer ", ignoreCase = true) -> "请去掉开头的 Bearer 前缀，只填写纯 API 密钥"
        (key.startsWith("\"") && key.endsWith("\"")) || (key.startsWith("'") && key.endsWith("'")) ->
            "请去掉 API 密钥首尾的引号"
        key.any { it.isWhitespace() } -> "API 密钥不能包含空格或换行"
        else -> null
    }
    return CustomProviderErrors(
        route = routeError,
        protocol = protocolError,
        baseUrl = baseUrlError,
        apiKey = keyError,
        models = modelsError,
    )
}

internal fun customProviderProfile(input: CustomProviderInput): JSONObject {
    val route = input.route.trim()
    val displayName = input.displayName.trim()
    val key = input.apiKey.trim()
    val profile = JSONObject()
    if (displayName.isNotEmpty()) profile.put("displayName", displayName)
    if (key.isNotEmpty()) profile.put("apiKeyEnv", deriveCustomProviderKeyRef(route))
    profile.put("api", input.protocol)
    profile.put("baseURL", input.baseUrl.trim())
    val models = JSONArray()
    parseCustomProviderModelIds(input.modelsText).forEach { id -> models.put(JSONObject().put("id", id)) }
    profile.put("models", models)
    return profile
}
