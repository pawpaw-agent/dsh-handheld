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

internal fun isHttpUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
}.getOrDefault(false)

internal fun validateCustomProvider(
    input: CustomProviderInput,
    takenRoutes: Set<String>,
    editing: Boolean = false,
): CustomProviderErrors {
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
        input.protocol == "google-generative-ai" && key.isEmpty() && !editing -> "Google Gemini 协议需要填写 API 密钥"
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



/** 清除目录 Provider 的存储密钥引用：移除 apiKeyEnv，保留其它 profile 字段（含高级字段）。 */
/** 内置目录 Provider 可编辑的基础覆盖字段（profile 中其余高级字段保持不动）。 */
internal data class CatalogProviderInput(
    val displayName: String = "",
    val baseUrl: String = "",
)

internal fun catalogProviderInputFromProfile(profile: JSONObject?): CatalogProviderInput = CatalogProviderInput(
    displayName = profile?.optString("displayName").orEmpty().trim(),
    baseUrl = profile?.optString("baseURL").orEmpty().trim(),
)

private fun applyCatalogProviderBasics(profile: JSONObject, displayName: String?, baseUrl: String?) {
    if (displayName != null) {
        val name = displayName.trim()
        if (name.isEmpty()) profile.remove("displayName") else profile.put("displayName", name)
    }
    if (baseUrl != null) {
        val url = baseUrl.trim()
        if (url.isEmpty()) profile.remove("baseURL") else profile.put("baseURL", url)
    }
}

internal fun catalogProviderProfileClearingKey(
    existing: JSONObject?,
    displayName: String? = null,
    baseUrl: String? = null,
): JSONObject {
    val profile = existing?.let { JSONObject(it.toString()) } ?: JSONObject()
    profile.remove("apiKeyEnv")
    applyCatalogProviderBasics(profile, displayName, baseUrl)
    return profile
}

/** 内置目录 Provider 的最小 profile：保留已有高级字段；可更新 displayName/baseURL；填写密钥时设置 apiKeyEnv，留空则保留原值。 */
internal fun catalogProviderProfile(
    existing: JSONObject?,
    keyValue: String,
    keyRef: String,
    displayName: String? = null,
    baseUrl: String? = null,
): JSONObject {
    val profile = existing?.let { JSONObject(it.toString()) } ?: JSONObject()
    val key = keyValue.trim()
    if (key.isNotEmpty()) profile.put("apiKeyEnv", keyRef.trim())
    applyCatalogProviderBasics(profile, displayName, baseUrl)
    return profile
}

/** 目录 Provider 现有显式 models 列表的 ID（每行一个）；缺省返回空串表示沿用内置目录。 */
internal fun catalogProviderModelsText(profile: JSONObject?): String {
    val out = ArrayList<String>()
    profile?.optJSONArray("models")?.let { arr ->
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id").orEmpty().trim()
            if (id.isNotEmpty()) out += id
        }
    }
    return out.joinToString("\n")
}

internal fun catalogProviderModelsError(modelsText: String): String? {
    val ids = parseCustomProviderModelIds(modelsText)
    if (ids.isEmpty()) return null
    val duplicate = ids.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
    return if (duplicate != null) "模型 ID 重复：" + duplicate else null
}

/**
 * 把目录 Provider 的显式模型列表写入 profile：
 * - 留空：移除 models（沿用内置目录），保留 modelOverrides 等其它字段；
 * - 非空：按输入顺序重建 models（旧条目保留其高级参数，新条目仅含 id），并移除 modelOverrides（Host 不允许两者并存）。
 */
internal fun applyCatalogProviderModels(
    profile: JSONObject,
    modelsText: String,
    advanced: Map<String, ModelAdvancedFields> = emptyMap(),
) {
    val ids = parseCustomProviderModelIds(modelsText)
    if (ids.isEmpty()) {
        profile.remove("models")
        return
    }
    val oldById = HashMap<String, JSONObject>()
    profile.optJSONArray("models")?.let { arr ->
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").orEmpty().trim()
            if (id.isNotEmpty()) oldById[id] = item
        }
    }
    val models = JSONArray()
    ids.forEach { id ->
        val item = oldById[id]?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", id)
        item.put("id", id)
        applyModelAdvancedFields(item, advanced[id])
        models.put(item)
    }
    profile.put("models", models)
    profile.remove("modelOverrides")
}

/** 点击内置模型快捷项：已存在则移除，否则追加到模型 ID 列表末尾；返回按行重排的文本。 */
internal fun toggleCatalogModelId(modelsText: String, modelId: String): String {
    val id = modelId.trim()
    if (id.isEmpty()) return modelsText
    val ids = parseCustomProviderModelIds(modelsText).toMutableList()
    if (ids.remove(id)) return ids.joinToString("\n")
    ids += id
    return ids.joinToString("\n")
}

/**
 * 目录 Provider 未列显式 models 时，把逐模型高级参数写入 profile.modelOverrides：
 * 仅覆盖指定模型、保留目录其余模型与覆盖条目中的其它高级字段（compat 等）；被清空的覆盖条目移除；
 * 若 profile 仍带 models 则不改（Host 不允许 modelOverrides 与 models 并存）。
 */
internal fun applyCatalogProviderModelOverrides(profile: JSONObject, advanced: Map<String, ModelAdvancedFields>) {
    if (profile.has("models") || advanced.isEmpty()) return
    val existing = profile.optJSONObject("modelOverrides")
    val overrides = existing?.let { JSONObject(it.toString()) } ?: JSONObject()
    for ((id, fields) in advanced) {
        if (id.isBlank()) continue
        val item = overrides.optJSONObject(id)?.let { JSONObject(it.toString()) } ?: JSONObject()
        applyModelAdvancedFields(item, fields)
        if (item.length() == 0) overrides.remove(id) else overrides.put(id, item)
    }
    if (overrides.length() == 0) profile.remove("modelOverrides") else profile.put("modelOverrides", overrides)
}

/** 可选 Base URL 校验：留空合法（使用内置端点），填写需为 http(s) 地址。 */
internal fun catalogProviderBaseUrlError(value: String): String? {
    val url = value.trim()
    if (url.isEmpty()) return null
    return if (isHttpUrl(url)) null else "Base URL 需为 http:// 或 https:// 地址"
}

/** 目录 Provider 密钥校验（可留空使用环境认证）；返回可展示错误或 null。 */
internal fun catalogProviderKeyError(keyValue: String): String? {
    val key = keyValue.trim()
    if (key.isEmpty()) return null
    return when {
        key.startsWith("Bearer ", ignoreCase = true) -> "请去掉开头的 Bearer 前缀，只填写纯 API 密钥"
        (key.startsWith("\"") && key.endsWith("\"")) || (key.startsWith("'") && key.endsWith("'")) ->
            "请去掉 API 密钥首尾的引号"
        key.any { it.isWhitespace() } -> "API 密钥不能包含空格或换行"
        else -> null
    }
}

/** `llm/discoverModels` 返回的一个候选模型。 */
internal data class DiscoveredModel(
    val id: String,
    val name: String? = null,
    val contextWindow: Long? = null,
    val maxTokens: Long? = null,
    val inputModalities: List<String>? = null,
)

internal data class ModelDiscoveryOutcome(
    val models: List<DiscoveredModel> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal fun parseModelDiscoveryEnvelope(raw: String?): ModelDiscoveryOutcome {
    val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return ModelDiscoveryOutcome(errorMessage = "响应格式异常")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return ModelDiscoveryOutcome(
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() },
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val array = root.optJSONArray("value") ?: return ModelDiscoveryOutcome()
    val models = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue
            val modalities = item.optJSONArray("inputModalities")?.let { arr ->
                buildList {
                    for (j in 0 until arr.length()) {
                        val value = arr.optString(j).trim()
                        if (value.isNotEmpty()) add(value)
                    }
                }.takeIf { it.isNotEmpty() }
            }
            add(
                DiscoveredModel(
                    id = id,
                    name = item.optString("name").trim().takeIf { it.isNotEmpty() },
                    contextWindow = item.optLong("contextWindow").takeIf { it > 0 },
                    maxTokens = item.optLong("maxTokens").takeIf { it > 0 },
                    inputModalities = modalities,
                ),
            )
        }
    }.distinctBy { it.id }
    return ModelDiscoveryOutcome(models = models)
}

internal fun modelDiscoveryErrorMessage(code: String?, message: String?): String {
    val detail = message?.trim().orEmpty()
    return when {
        code.isNullOrBlank() && detail.isEmpty() -> "获取模型失败，请稍后重试。"
        code == "llm/model-discovery-rejected" -> detail.ifBlank { "提供商拒绝或模型列表获取失败" }
        detail.isNotEmpty() && code.isNullOrBlank() -> detail
        code != null && detail.isNotEmpty() -> detail + "（" + code + "）"
        else -> code ?: "获取模型失败，请稍后重试。"
    }
}


/** 模型 compat 的便捷布尔字段（与 Web 模型兼容性面板常用开关对齐；其余字段仍可在 JSON 中编辑）。 */
internal data class ModelCompatBooleanField(val key: String, val label: String)

internal val MODEL_COMPAT_BOOLEAN_FIELDS: List<ModelCompatBooleanField> = listOf(
    ModelCompatBooleanField("supportsStore", "支持 store"),
    ModelCompatBooleanField("supportsDeveloperRole", "支持 developer 角色"),
    ModelCompatBooleanField("supportsReasoningEffort", "支持 reasoning_effort"),
    ModelCompatBooleanField("supportsUsageInStreaming", "流式返回 usage"),
    ModelCompatBooleanField("supportsFinishReason", "流式返回 finish_reason"),
    ModelCompatBooleanField("supportsStrictMode", "严格工具 schema"),
    ModelCompatBooleanField("requiresToolResultName", "工具结果需 name"),
    ModelCompatBooleanField("requiresThinkingAsText", "思考作为文本"),
)

/** 解析 compat JSON 文本：空白视为空对象；非法 JSON 返回 null（快捷开关应禁用）。 */
internal fun parseModelCompatObject(raw: String?): JSONObject? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return JSONObject()
    return runCatching { JSONObject(text) }.getOrNull()
}

/** 读取某个 compat 布尔字段：仅显式 true/false 返回布尔值，缺失/非布尔/JSON 非法返回 null（表示默认）。 */
internal fun modelCompatBooleanValue(raw: String?, key: String): Boolean? =
    parseModelCompatObject(raw)?.opt(key) as? Boolean

/** 设置/清除一个 compat 布尔字段并返回新 JSON 文本；null 表示删除该键（回退默认）；JSON 非法返回 null。 */
internal fun updateModelCompatBoolean(raw: String?, key: String, value: Boolean?): String? {
    val obj = parseModelCompatObject(raw) ?: return null
    if (key.isBlank()) return obj.toString()
    if (value == null) obj.remove(key) else obj.put(key, value)
    return obj.toString()
}

/** 将模型发现返回的元数据合并进 profile 条目；发现未提供的字段保留原高级配置。 */
private fun applyDiscoveredModelMeta(item: JSONObject, meta: DiscoveredModel?) {
    if (meta == null) return
    meta.name?.takeIf { it.isNotBlank() }?.let { item.put("name", it) }
    meta.contextWindow?.takeIf { it > 0 }?.let { item.put("contextWindow", it) }
    meta.maxTokens?.takeIf { it > 0 }?.let { item.put("maxTokens", it) }
    meta.inputModalities?.takeIf { it.isNotEmpty() }?.let { list ->
        item.put("input", JSONArray(list))
    }
}

internal val MODEL_REASONING_LEVELS: List<String> = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

/** 推理档位：mode=inherit 移除字段、disabled 写 false、custom 写对象（off→null，其余档位默认与档位同名）。 */
internal data class ModelReasoningEfforts(
    val mode: String = "inherit",
    val levels: List<String> = emptyList(),
)

/** 可编辑的模型级高级字段；null 表示清除该字段/恢复继承，input 为空列表同样表示清除。 */
internal data class ModelAdvancedFields(
    val name: String? = null,
    val contextWindow: Long? = null,
    val maxTokens: Long? = null,
    val input: List<String>? = null,
    val reasoning: ModelReasoningEfforts? = null,
    /** 模型 compat 的 JSON 对象文本：null=不修改（保留原值）、空串=移除、非空=写回整体对象。 */
    val compatJson: String? = null,
)

/** 解析容量文本：支持 131072、256K、1M 等正整数/小数值（K=1024、M=1048576）；非法返回 null。 */
internal fun parseModelTokenCapacity(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val match = Regex("""^(\d+(?:\.\d+)?)\s*([kKmM])?$""").matchEntire(text) ?: return null
    val number = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2].uppercase()) {
        "K" -> 1024.0
        "M" -> 1024.0 * 1024.0
        else -> 1.0
    }
    val value = (number * multiplier).toLong()
    return value.takeIf { it > 0 }
}

internal fun applyModelAdvancedFields(item: JSONObject, fields: ModelAdvancedFields?) {
    if (fields == null) return
    val name = fields.name?.trim().orEmpty()
    if (name.isEmpty()) item.remove("name") else item.put("name", name)
    fields.contextWindow?.takeIf { it > 0 }?.let { item.put("contextWindow", it) } ?: item.remove("contextWindow")
    fields.maxTokens?.takeIf { it > 0 }?.let { item.put("maxTokens", it) } ?: item.remove("maxTokens")
    val modalities = fields.input.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (modalities.isEmpty()) item.remove("input") else item.put("input", JSONArray(modalities))
    fields.reasoning?.let { reasoning ->
        when (reasoning.mode) {
            "inherit" -> item.remove("reasoningEfforts")
            "disabled" -> item.put("reasoningEfforts", false)
            "custom" -> {
                val obj = JSONObject()
                val selected = reasoning.levels.toSet()
                for (level in MODEL_REASONING_LEVELS.filter { it in selected }) {
                    if (level == "off") obj.put(level, JSONObject.NULL) else obj.put(level, level)
                }
                if (obj.length() == 0) item.remove("reasoningEfforts") else item.put("reasoningEfforts", obj)
            }
        }
    }
    when {
        fields.compatJson == null -> Unit
        fields.compatJson.isBlank() -> item.remove("compat")
        else -> runCatching { JSONObject(fields.compatJson) }.getOrNull()?.let { item.put("compat", it) }
    }
}

/** 从单个模型条目/覆盖对象提取可编辑高级字段；找不到返回 null。 */
internal fun modelAdvancedFromItem(item: JSONObject?): ModelAdvancedFields? {
    if (item == null) return null
    val modalities = item.optJSONArray("input")?.let { arr ->
        buildList { for (j in 0 until arr.length()) arr.optString(j).trim().takeIf { it.isNotEmpty() }?.let { add(it) } }
    }?.takeIf { it.isNotEmpty() }
    val reasoning = when {
        !item.has("reasoningEfforts") -> ModelReasoningEfforts("inherit")
        item.opt("reasoningEfforts") == java.lang.Boolean.FALSE -> ModelReasoningEfforts("disabled")
        else -> {
            val obj = item.optJSONObject("reasoningEfforts")
            if (obj != null && obj.length() > 0) {
                val known = MODEL_REASONING_LEVELS.filter { obj.has(it) }
                val levels = if (known.isNotEmpty()) known else obj.keys().asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList().sorted()
                ModelReasoningEfforts("custom", levels)
            } else {
                null
            }
        }
    }
    return ModelAdvancedFields(
        name = item.optString("name").trim().takeIf { it.isNotEmpty() },
        contextWindow = item.optLong("contextWindow").takeIf { it > 0 },
        maxTokens = item.optLong("maxTokens").takeIf { it > 0 },
        input = modalities,
        reasoning = reasoning,
        compatJson = item.optJSONObject("compat")?.toString(),
    )
}

/** 从已有 profile 的 models 条目提取可编辑高级字段；找不到返回 null。 */
internal fun modelAdvancedFromProfile(profile: JSONObject?, modelId: String): ModelAdvancedFields? {
    val array = profile?.optJSONArray("models") ?: return null
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id").trim() != modelId) continue
        return modelAdvancedFromItem(item)
    }
    return null
}

internal fun modelAdvancedFromModelOverrides(profile: JSONObject?, modelId: String): ModelAdvancedFields? =
    modelAdvancedFromItem(profile?.optJSONObject("modelOverrides")?.optJSONObject(modelId))

/** 目录 Provider 未填写显式 models 时，逐模型高级参数编辑使用 modelOverrides 初值。 */
internal fun initialCatalogModelOverrideFields(
    profile: JSONObject?,
    modelId: String,
    pending: ModelAdvancedFields?,
): ModelAdvancedFields = pending ?: modelAdvancedFromModelOverrides(profile, modelId) ?: ModelAdvancedFields()


/** 初始编辑值：已有 profile 模型元数据 → 发现元数据 → 用户显式覆盖（后者优先）。 */
internal fun initialModelAdvancedFields(
    profile: JSONObject?,
    modelId: String,
    discovered: DiscoveredModel?,
    override: ModelAdvancedFields?,
): ModelAdvancedFields {
    var fields = modelAdvancedFromProfile(profile, modelId) ?: ModelAdvancedFields()
    if (discovered != null) {
        fields = fields.copy(
            name = discovered.name ?: fields.name,
            contextWindow = discovered.contextWindow ?: fields.contextWindow,
            maxTokens = discovered.maxTokens ?: fields.maxTokens,
            input = discovered.inputModalities ?: fields.input,
        )
    }
    if (override != null) fields = override
    return fields
}

/** 编辑现有 provider 时保留表单未暴露的高级字段（headers/retry/模型元数据等），仅按表单更新基础字段。 */
internal fun mergeCustomProviderProfile(
    existing: JSONObject?,
    input: CustomProviderInput,
    keyRef: String = deriveCustomProviderKeyRef(input.route),
    modelMeta: Map<String, DiscoveredModel> = emptyMap(),
    modelAdvanced: Map<String, ModelAdvancedFields> = emptyMap(),
): JSONObject {
    val profile = existing?.let { JSONObject(it.toString()) } ?: JSONObject()
    val displayName = input.displayName.trim()
    if (displayName.isEmpty()) profile.remove("displayName") else profile.put("displayName", displayName)
    profile.put("api", input.protocol)
    profile.put("baseURL", input.baseUrl.trim())
    val key = input.apiKey.trim()
    if (key.isNotEmpty()) profile.put("apiKeyEnv", keyRef)
    val oldModels = ArrayList<JSONObject>()
    existing?.optJSONArray("models")?.let { arr ->
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { oldModels += it }
    }
    val oldById = oldModels.associateBy { it.optString("id") }
    val models = JSONArray()
    parseCustomProviderModelIds(input.modelsText).forEach { id ->
        val item = oldById[id]?.let { JSONObject(it.toString()) } ?: JSONObject()
        item.put("id", id)
        applyDiscoveredModelMeta(item, modelMeta[id])
        applyModelAdvancedFields(item, modelAdvanced[id])
        models.put(item)
    }
    profile.put("models", models)
    return profile
}

/** 自定义 provider 编辑时清除密钥：仅移除 apiKeyEnv，保留其余高级字段（含未展示键）。 */
internal fun customProviderProfileClearingKey(existing: JSONObject?): JSONObject =
    existing?.let { JSONObject(it.toString()) }?.apply { remove("apiKeyEnv") } ?: JSONObject()

/** 从现有 provider profile 生成编辑表单初值（API 密钥不在 profile 中，保持为空由用户决定是否更换）。 */
internal fun customProviderInputFromProfile(route: String, profile: JSONObject?): CustomProviderInput {
    val models = ArrayList<String>()
    profile?.optJSONArray("models")?.let { arr ->
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id").orEmpty().trim()
            if (id.isNotEmpty()) models += id
        }
    }
    return CustomProviderInput(
        route = route,
        displayName = profile?.optString("displayName").orEmpty().trim(),
        protocol = profile?.optString("api").orEmpty().trim().ifBlank { CUSTOM_PROVIDER_PROTOCOLS.first() },
        baseUrl = profile?.optString("baseURL").orEmpty().trim(),
        apiKey = "",
        modelsText = models.joinToString("\n"),
    )
}

internal fun customProviderProfile(
    input: CustomProviderInput,
    modelMeta: Map<String, DiscoveredModel> = emptyMap(),
    modelAdvanced: Map<String, ModelAdvancedFields> = emptyMap(),
): JSONObject {
    val route = input.route.trim()
    val displayName = input.displayName.trim()
    val key = input.apiKey.trim()
    val profile = JSONObject()
    if (displayName.isNotEmpty()) profile.put("displayName", displayName)
    if (key.isNotEmpty()) profile.put("apiKeyEnv", deriveCustomProviderKeyRef(route))
    profile.put("api", input.protocol)
    profile.put("baseURL", input.baseUrl.trim())
    val models = JSONArray()
    parseCustomProviderModelIds(input.modelsText).forEach { id ->
        val item = JSONObject().put("id", id)
        applyDiscoveredModelMeta(item, modelMeta[id])
        applyModelAdvancedFields(item, modelAdvanced[id])
        models.put(item)
    }
    profile.put("models", models)
    return profile
}
