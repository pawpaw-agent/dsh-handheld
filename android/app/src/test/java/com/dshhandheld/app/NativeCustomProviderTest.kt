package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCustomProviderTest {
    private fun validInput(): CustomProviderInput = CustomProviderInput(
        route = "acme-gateway",
        displayName = "Acme Gateway",
        protocol = "openai-completions",
        baseUrl = "https://api.acme.example/v1",
        apiKey = "sk-test-123",
        modelsText = "model-a\nmodel-b",
    )

    @Test
    fun validatesRouteUrlProtocolModelsAndKey() {
        val valid = validateCustomProvider(validInput(), emptySet())
        assertTrue(valid.ok)
        assertNull(valid.route)
        assertNull(valid.baseUrl)
        assertNull(valid.models)
        assertNull(valid.apiKey)

        val blank = validateCustomProvider(CustomProviderInput(), emptySet())
        assertEquals("请输入 Provider ID", blank.route)
        assertEquals("请输入 Base URL", blank.baseUrl)
        assertEquals("请至少填写一个模型 ID", blank.models)

        val tooLong = validateCustomProvider(
            CustomProviderInput(
                route = "Acme_Gateway",
                protocol = "openai-completions",
                baseUrl = "ftp://api.example/v1",
                apiKey = "",
                modelsText = "a, a",
            ),
            emptySet(),
        )
        assertTrue(tooLong.route!!.contains("小写字母"))
        assertTrue(tooLong.baseUrl!!.contains("http"))
        assertEquals("模型 ID 重复：a", tooLong.models)
        assertEquals("Provider ID 已存在，请换一个", validateCustomProvider(validInput(), setOf("acme-gateway")).route)
        assertEquals("请选择有效的 API 协议", validateCustomProvider(validInput().copy(protocol = "bogus"), emptySet()).protocol)

        val noKey = validateCustomProvider(validInput().copy(apiKey = ""), emptySet())
        assertTrue(noKey.ok)
        val geminiNoKey = validateCustomProvider(validInput().copy(protocol = "google-generative-ai", apiKey = ""), emptySet())
        assertNotNull(geminiNoKey.apiKey)
        assertTrue(geminiNoKey.apiKey!!.contains("Gemini"))
        assertTrue(validateCustomProvider(validInput().copy(apiKey = "Bearer x"), emptySet()).apiKey!!.contains("Bearer"))
        assertTrue(validateCustomProvider(validInput().copy(apiKey = "\"sk\""), emptySet()).apiKey!!.contains("引号"))
        assertTrue(validateCustomProvider(validInput().copy(apiKey = "a b"), emptySet()).apiKey!!.contains("空格"))
        assertTrue(validateCustomProvider(validInput().copy(baseUrl = "https://"), emptySet()).baseUrl != null)
    }

    @Test
    fun parsesModelsAndBuildsProfile() {
        assertEquals(listOf("a", "b", "c"), parseCustomProviderModelIds(" a, b\n c ，"))
        assertEquals("ACME_GATEWAY_API_KEY", deriveCustomProviderKeyRef("acme-gateway"))
        assertEquals("MY_PROVIDER_API_KEY", deriveCustomProviderKeyRef("my_provider"))

        val withKey = customProviderProfile(validInput())
        assertEquals("Acme Gateway", withKey.getString("displayName"))
        assertEquals("openai-completions", withKey.getString("api"))
        assertEquals("https://api.acme.example/v1", withKey.getString("baseURL"))
        assertEquals("ACME_GATEWAY_API_KEY", withKey.getString("apiKeyEnv"))
        val models = withKey.getJSONArray("models")
        assertEquals(2, models.length())
        assertEquals("model-a", models.getJSONObject(0).getString("id"))
        assertEquals("model-b", models.getJSONObject(1).getString("id"))
        assertEquals(1, models.getJSONObject(0).length())

        val noKey = customProviderProfile(validInput().copy(displayName = " ", apiKey = ""))
        assertFalse(noKey.has("displayName"))
        assertFalse(noKey.has("apiKeyEnv"))
        assertEquals("openai-completions", noKey.getString("api"))
        assertNotNull(noKey.getJSONArray("models"))
    }

    @Test
    fun mergesExistingProfileAndBuildsEditInput() {
        val existing = org.json.JSONObject(
            """{"displayName":"Old","apiKeyEnv":"ACME_API_KEY","api":"openai-completions","baseURL":"https://old.example","headers":{"X-Test":"1"},"retry":{"maxRetries":3},"models":[{"id":"m1","name":"Model One","contextWindow":64000},{"id":"m2","reasoningEfforts":{"off":"none"}}]}""",
        )
        val initial = customProviderInputFromProfile("acme", existing)
        assertEquals("acme", initial.route)
        assertEquals("Old", initial.displayName)
        assertEquals("openai-completions", initial.protocol)
        assertEquals("https://old.example", initial.baseUrl)
        assertEquals("m1\nm2", initial.modelsText)
        assertEquals("", initial.apiKey)

        val merged = mergeCustomProviderProfile(
            existing,
            CustomProviderInput(
                route = "acme",
                displayName = "",
                protocol = "anthropic-messages",
                baseUrl = "https://new.example",
                apiKey = "",
                modelsText = "m2, m3",
            ),
            keyRef = "ACME_API_KEY",
        )
        assertFalse(merged.has("displayName"))
        assertEquals("anthropic-messages", merged.getString("api"))
        assertEquals("https://new.example", merged.getString("baseURL"))
        assertEquals("ACME_API_KEY", merged.getString("apiKeyEnv"))
        assertEquals("1", merged.getJSONObject("headers").getString("X-Test"))
        assertEquals(3, merged.getJSONObject("retry").getInt("maxRetries"))
        val models = merged.getJSONArray("models")
        assertEquals(2, models.length())
        assertEquals("m2", models.getJSONObject(0).getString("id"))
        assertTrue(models.getJSONObject(0).has("reasoningEfforts"))
        assertEquals("m3", models.getJSONObject(1).getString("id"))
        assertEquals(1, models.getJSONObject(1).length())

        val updated = mergeCustomProviderProfile(
            existing,
            CustomProviderInput(
                route = "acme",
                displayName = "New",
                protocol = "openai-responses",
                baseUrl = "https://other.example",
                apiKey = "sk-new",
                modelsText = "m1",
            ),
            keyRef = "ACME_API_KEY",
        )
        assertEquals("New", updated.getString("displayName"))
        assertEquals("openai-responses", updated.getString("api"))
        assertEquals("ACME_API_KEY", updated.getString("apiKeyEnv"))
        assertEquals(1, updated.getJSONArray("models").length())
        assertEquals("Model One", updated.getJSONArray("models").getJSONObject(0).getString("name"))
        assertEquals(64000, updated.getJSONArray("models").getJSONObject(0).getInt("contextWindow"))

        assertNull(
            validateCustomProvider(
                CustomProviderInput(route = "acme", protocol = "google-generative-ai", baseUrl = "https://x.example", apiKey = "", modelsText = "m"),
                emptySet(),
                editing = true,
            ).apiKey,
        )
        assertNotNull(
            validateCustomProvider(
                CustomProviderInput(route = "acme", protocol = "google-generative-ai", baseUrl = "https://x.example", apiKey = "", modelsText = "m"),
                emptySet(),
                editing = false,
            ).apiKey,
        )
    }

    @Test
    fun buildsCatalogProviderProfilePreservingExistingFields() {
        val existing = org.json.JSONObject("""{"displayName":"OpenAI","headers":{"X-Test":"1"},"models":[{"id":"gpt-x"}]}""")
        val empty = catalogProviderProfile(null, "", "OPENAI_API_KEY")
        assertEquals(0, empty.length())
        val kept = catalogProviderProfile(existing, " ", "OPENAI_API_KEY")
        assertEquals("OpenAI", kept.getString("displayName"))
        assertEquals("1", kept.getJSONObject("headers").getString("X-Test"))
        assertFalse(kept.has("apiKeyEnv"))
        val withKey = catalogProviderProfile(existing, " sk-test ", "OPENAI_API_KEY")
        assertEquals("OPENAI_API_KEY", withKey.getString("apiKeyEnv"))
        assertEquals("OpenAI", withKey.getString("displayName"))
        assertEquals("gpt-x", withKey.getJSONArray("models").getJSONObject(0).getString("id"))
        assertNull(catalogProviderKeyError(""))
        assertNull(catalogProviderKeyError("sk-key"))
        assertEquals("API 密钥不能包含空格或换行", catalogProviderKeyError("a b"))
        assertTrue(catalogProviderKeyError("Bearer x")!!.contains("Bearer"))
    }

    @Test
    fun parsesModelTokenCapacitiesAndInitialAdvancedFields() {
        assertNull(parseModelTokenCapacity(""))
        assertEquals(131072L, parseModelTokenCapacity("131072"))
        assertEquals(262144L, parseModelTokenCapacity(" 256k "))
        assertEquals(1048576L, parseModelTokenCapacity("1M"))
        assertEquals(1572864L, parseModelTokenCapacity("1.5M"))
        assertNull(parseModelTokenCapacity("0"))
        assertNull(parseModelTokenCapacity("abc"))
        assertNull(parseModelTokenCapacity("-1"))
        assertNull(parseModelTokenCapacity("1X"))
        val existing = org.json.JSONObject("""{"models":[{"id":"m1","name":"Old","contextWindow":128000,"maxTokens":4096,"input":["text"],"reasoningEfforts":{"high":"high"}},{"id":"m2"}]}""")
        val fields = modelAdvancedFromProfile(existing, "m1")!!
        assertEquals("Old", fields.name)
        assertEquals(128000L, fields.contextWindow)
        assertEquals(4096L, fields.maxTokens)
        assertEquals(listOf("text"), fields.input)
        assertNull(modelAdvancedFromProfile(existing, "m3"))
        val discovered = DiscoveredModel("m1", "Discovered", 256000, 8192, listOf("text", "image"))
        val initial = initialModelAdvancedFields(existing, "m1", discovered, null)
        assertEquals("Discovered", initial.name)
        assertEquals(256000L, initial.contextWindow)
        assertEquals(8192L, initial.maxTokens)
        assertEquals(listOf("text", "image"), initial.input)
        val override = ModelAdvancedFields(name = "Override", contextWindow = 512, maxTokens = null, input = null)
        assertEquals(override, initialModelAdvancedFields(existing, "m1", discovered, override))
        val empty = initialModelAdvancedFields(existing, "m2", null, null)
        assertNull(empty.name)
        assertNull(empty.contextWindow)
        assertNull(empty.maxTokens)
        assertNull(empty.input)
    }

    @Test
    fun appliesModelAdvancedFieldsOverridesAndRemovals() {
        val existing = org.json.JSONObject("""{"displayName":"Acme","models":[{"id":"m1","name":"Old","contextWindow":128000,"maxTokens":4096,"input":["text"],"reasoningEfforts":{"high":"high"}},{"id":"m2","name":"Two","contextWindow":10}]}""")
        val input = CustomProviderInput(route = "acme", displayName = "Acme", protocol = "openai-completions", baseUrl = "https://x.example", modelsText = "m1\nm2\nm3")
        val overrides = mapOf(
            "m1" to ModelAdvancedFields(name = "Edited", contextWindow = 65536, maxTokens = null, input = listOf("text")),
            "m2" to ModelAdvancedFields(name = null, contextWindow = null, maxTokens = null, input = null),
            "m3" to ModelAdvancedFields(name = "Three", contextWindow = 1024, maxTokens = 2048, input = listOf("text", "image")),
        )
        val merged = mergeCustomProviderProfile(existing, input, deriveCustomProviderKeyRef("acme"), emptyMap(), overrides)
        val models = merged.getJSONArray("models")
        val m1 = models.getJSONObject(0)
        assertEquals("Edited", m1.getString("name"))
        assertEquals(65536, m1.getInt("contextWindow"))
        assertFalse(m1.has("maxTokens"))
        assertEquals("text", m1.getJSONArray("input").getString(0))
        assertEquals("high", m1.getJSONObject("reasoningEfforts").getString("high"))
        val m2 = models.getJSONObject(1)
        assertFalse(m2.has("name"))
        assertFalse(m2.has("contextWindow"))
        val m3 = models.getJSONObject(2)
        assertEquals("Three", m3.getString("name"))
        assertEquals(1024, m3.getInt("contextWindow"))
        assertEquals(2048, m3.getInt("maxTokens"))
        assertEquals("image", m3.getJSONArray("input").getString(1))
        val created = customProviderProfile(
            CustomProviderInput(route = "new", protocol = "anthropic-messages", baseUrl = "https://y.example", modelsText = "d1\nd2"),
            emptyMap(),
            mapOf("d1" to ModelAdvancedFields(name = "D1", contextWindow = 64, maxTokens = 8, input = listOf("text"))),
        )
        val createdModels = created.getJSONArray("models")
        assertEquals("D1", createdModels.getJSONObject(0).getString("name"))
        assertEquals(64, createdModels.getJSONObject(0).getInt("contextWindow"))
        assertEquals(1, createdModels.getJSONObject(1).length())
        val item = org.json.JSONObject("""{"id":"x","name":"Old","contextWindow":1,"maxTokens":2,"input":["text"],"compat":{"a":1}}""")
        applyModelAdvancedFields(item, ModelAdvancedFields(name = " ", contextWindow = null, maxTokens = 10, input = emptyList()))
        assertEquals("x", item.getString("id"))
        assertFalse(item.has("name"))
        assertFalse(item.has("contextWindow"))
        assertEquals(10, item.getInt("maxTokens"))
        assertFalse(item.has("input"))
        assertEquals(1, item.getJSONObject("compat").getInt("a"))
    }

    @Test
    fun parsesDiscoveredModelsAndErrors() {
        val ok = parseModelDiscoveryEnvelope("""{"ok":true,"value":[{"id":"gpt-a","name":"GPT A","contextWindow":128000,"maxTokens":8192,"inputModalities":["text","image"]},{"id":"gpt-b","contextWindow":0},{"id":""}]}""")
        assertNull(ok.errorCode)
        assertEquals(2, ok.models.size)
        assertEquals("gpt-a", ok.models[0].id)
        assertEquals("GPT A", ok.models[0].name)
        assertEquals(128000L, ok.models[0].contextWindow)
        assertEquals(8192L, ok.models[0].maxTokens)
        assertEquals(listOf("text", "image"), ok.models[0].inputModalities)
        assertNull(ok.models[1].name)
        assertNull(ok.models[1].inputModalities)
        assertNull(ok.models[1].contextWindow)
        assertTrue(parseModelDiscoveryEnvelope("""{"ok":true,"value":[]}""").models.isEmpty())
        val rejected = parseModelDiscoveryEnvelope("""{"ok":false,"error":{"code":"llm/model-discovery-rejected","message":"401 Unauthorized"}}""")
        assertEquals("llm/model-discovery-rejected", rejected.errorCode)
        assertEquals("401 Unauthorized", rejected.errorMessage)
        assertEquals("401 Unauthorized", modelDiscoveryErrorMessage(rejected.errorCode, rejected.errorMessage))
        assertEquals("提供商拒绝或模型列表获取失败", modelDiscoveryErrorMessage("llm/model-discovery-rejected", null))
        assertEquals("获取模型失败，请稍后重试。", modelDiscoveryErrorMessage(null, null))
        assertEquals("boom（gateway/internal）", modelDiscoveryErrorMessage("gateway/internal", "boom"))
        assertTrue(parseModelDiscoveryEnvelope("not-json").errorMessage != null)
    }

    @Test
    fun appliesDiscoveredMetadataToProfilesPreservingAdvancedFields() {
        val existing = org.json.JSONObject("""{"displayName":"Acme","models":[{"id":"m1","name":"Old","reasoningEfforts":{"high":"high"},"compat":{"x":1}},{"id":"m2","contextWindow":5}]}""")
        val input = CustomProviderInput(route = "acme", displayName = "Acme", protocol = "openai-completions", baseUrl = "https://x.example", apiKey = "", modelsText = "m1\nm2\nm3")
        val meta = mapOf(
            "m1" to DiscoveredModel("m1", "New", 1000, 200, listOf("text", "image")),
            "m2" to DiscoveredModel("m2", null, 0, 200),
            "m3" to DiscoveredModel("m3", "M3", 300, null, listOf("text")),
        )
        val merged = mergeCustomProviderProfile(existing, input, deriveCustomProviderKeyRef("acme"), meta)
        val models = merged.getJSONArray("models")
        assertEquals(3, models.length())
        val m1 = models.getJSONObject(0)
        assertEquals("New", m1.getString("name"))
        assertEquals(1000, m1.getInt("contextWindow"))
        assertEquals(200, m1.getInt("maxTokens"))
        assertEquals("image", m1.getJSONArray("input").getString(1))
        assertEquals("high", m1.getJSONObject("reasoningEfforts").getString("high"))
        assertEquals(1, m1.getJSONObject("compat").getInt("x"))
        val m2 = models.getJSONObject(1)
        assertEquals(5, m2.getInt("contextWindow"))
        assertEquals(200, m2.getInt("maxTokens"))
        assertFalse(m2.has("name"))
        val m3 = models.getJSONObject(2)
        assertEquals("M3", m3.getString("name"))
        assertEquals(300, m3.getInt("contextWindow"))
        assertFalse(m3.has("maxTokens"))
        assertEquals("text", m3.getJSONArray("input").getString(0))
        assertEquals("Acme", merged.getString("displayName"))
        assertFalse(merged.has("apiKeyEnv"))
        val created = customProviderProfile(
            CustomProviderInput(route = "new", protocol = "anthropic-messages", baseUrl = "https://y.example", modelsText = "d1\nd2"),
            mapOf("d1" to DiscoveredModel("d1", "D1", 64, 8, listOf("text"))),
        )
        val createdModels = created.getJSONArray("models")
        assertEquals("D1", createdModels.getJSONObject(0).getString("name"))
        assertEquals(64, createdModels.getJSONObject(0).getInt("contextWindow"))
        assertEquals("text", createdModels.getJSONObject(0).getJSONArray("input").getString(0))
        assertEquals(1, createdModels.getJSONObject(1).length())
    }

    @Test
    fun clearsCatalogProviderKeyWhilePreservingFields() {
        val existing = org.json.JSONObject("""{"displayName":"OpenAI","apiKeyEnv":"OPENAI_API_KEY","headers":{"X-Test":"1"},"models":[{"id":"gpt-x"}]}""")
        val cleared = catalogProviderProfileClearingKey(existing)
        assertFalse(cleared.has("apiKeyEnv"))
        assertEquals("OpenAI", cleared.getString("displayName"))
        assertEquals("1", cleared.getJSONObject("headers").getString("X-Test"))
        assertEquals("gpt-x", cleared.getJSONArray("models").getJSONObject(0).getString("id"))
        assertTrue(existing.has("apiKeyEnv"))
        val empty = catalogProviderProfileClearingKey(null)
        assertFalse(empty.has("apiKeyEnv"))
    }

    @Test
    fun supportsModelReasoningEffortsInEditorFields() {
        val absent = org.json.JSONObject("""{"models":[{"id":"m"}]}""")
        assertEquals(ModelReasoningEfforts("inherit"), modelAdvancedFromProfile(absent, "m")!!.reasoning)
        val disabled = org.json.JSONObject("""{"models":[{"id":"m","reasoningEfforts":false}]}""")
        assertEquals("disabled", modelAdvancedFromProfile(disabled, "m")!!.reasoning!!.mode)
        val custom = org.json.JSONObject("""{"models":[{"id":"m","reasoningEfforts":{"off":null,"high":"high","xhigh":"xhigh"}}]}""")
        val extracted = modelAdvancedFromProfile(custom, "m")!!.reasoning!!
        assertEquals("custom", extracted.mode)
        assertEquals(listOf("off", "high", "xhigh"), extracted.levels)
        val item = org.json.JSONObject()
        applyModelAdvancedFields(item, ModelAdvancedFields(reasoning = ModelReasoningEfforts("custom", listOf("off", "high", "xhigh"))))
        val efforts = item.getJSONObject("reasoningEfforts")
        assertTrue(efforts.isNull("off"))
        assertEquals("high", efforts.getString("high"))
        assertEquals("xhigh", efforts.getString("xhigh"))
        applyModelAdvancedFields(item, ModelAdvancedFields(reasoning = ModelReasoningEfforts("disabled")))
        assertEquals(false, item.get("reasoningEfforts"))
        applyModelAdvancedFields(item, ModelAdvancedFields(reasoning = ModelReasoningEfforts("inherit")))
        assertFalse(item.has("reasoningEfforts"))
        item.put("reasoningEfforts", false)
        applyModelAdvancedFields(item, ModelAdvancedFields(name = "Only Name"))
        assertEquals(false, item.get("reasoningEfforts"))
        val existing = org.json.JSONObject("""{"models":[{"id":"m1","reasoningEfforts":false},{"id":"m2","reasoningEfforts":{"high":"high"}}]}""")
        val input = CustomProviderInput(route = "acme", displayName = "Acme", protocol = "openai-completions", baseUrl = "https://x.example", modelsText = "m1\nm2")
        val merged = mergeCustomProviderProfile(
            existing,
            input,
            deriveCustomProviderKeyRef("acme"),
            emptyMap(),
            mapOf(
                "m1" to ModelAdvancedFields(name = "M1"),
                "m2" to ModelAdvancedFields(reasoning = ModelReasoningEfforts("custom", listOf("high"))),
            ),
        )
        val models = merged.getJSONArray("models")
        assertEquals(false, models.getJSONObject(0).get("reasoningEfforts"))
        assertEquals("high", models.getJSONObject(1).getJSONObject("reasoningEfforts").getString("high"))
        assertEquals(1, models.getJSONObject(1).getJSONObject("reasoningEfforts").length())
    }

    @Test
    fun clearingCustomProviderKeyRemovesOnlyApiKeyEnv() {
        val existing = org.json.JSONObject(
            """{"apiKeyEnv":"ACME_KEY","displayName":"Acme","api":"openai-completions","baseURL":"https://x.example/v1","compat":{"supportsStore":false},"retryPolicy":{"maxAttempts":2},"defaultContextWindow":32000,"models":[{"id":"m1","contextWindow":16000}]}""",
        )
        val cleared = customProviderProfileClearingKey(existing)
        assertFalse(cleared.has("apiKeyEnv"))
        assertEquals("Acme", cleared.optString("displayName"))
        assertEquals("openai-completions", cleared.optString("api"))
        assertEquals("https://x.example/v1", cleared.optString("baseURL"))
        assertFalse(cleared.getJSONObject("compat").optBoolean("supportsStore", true))
        assertEquals(2, cleared.getJSONObject("retryPolicy").optInt("maxAttempts"))
        assertEquals(32000, cleared.optInt("defaultContextWindow"))
        assertEquals(16000, cleared.getJSONArray("models").getJSONObject(0).optInt("contextWindow"))
        assertEquals("ACME_KEY", existing.optString("apiKeyEnv"))
        assertTrue(customProviderProfileClearingKey(null).length() == 0)
        val onlyKey = org.json.JSONObject().put("apiKeyEnv", "K")
        assertTrue(customProviderProfileClearingKey(onlyKey).length() == 0)
    }

    @Test
    fun editsCatalogProviderDisplayNameAndBaseUrl() {
        val existing = org.json.JSONObject(
            """{"apiKeyEnv":"OLD_KEY","displayName":"Old","baseURL":"https://old.example/v1","compat":{"supportsStore":false},"headers":{"X-Test":"1"},"modelOverrides":{"m1":{"maxTokens":1000}},"models":[{"id":"m1"}]}""",
        )
        val input = catalogProviderInputFromProfile(existing)
        assertEquals("Old", input.displayName)
        assertEquals("https://old.example/v1", input.baseUrl)
        val updated = catalogProviderProfile(existing, "", "NEW_KEY_REF", " New Name ", " https://new.example/v1 ")
        assertEquals("New Name", updated.optString("displayName"))
        assertEquals("https://new.example/v1", updated.optString("baseURL"))
        assertEquals("OLD_KEY", updated.optString("apiKeyEnv"))
        assertFalse(updated.getJSONObject("compat").optBoolean("supportsStore", true))
        assertEquals("1", updated.getJSONObject("headers").optString("X-Test"))
        assertEquals(1000, updated.getJSONObject("modelOverrides").getJSONObject("m1").optInt("maxTokens"))
        assertEquals("m1", updated.getJSONArray("models").getJSONObject(0).optString("id"))
        val withKey = catalogProviderProfile(existing, "sk-new", "NEW_KEY_REF", "", "")
        assertEquals("NEW_KEY_REF", withKey.optString("apiKeyEnv"))
        assertFalse(withKey.has("displayName"))
        assertFalse(withKey.has("baseURL"))
        val cleared = catalogProviderProfileClearingKey(existing, "Clear Name", "https://clear.example/v1")
        assertFalse(cleared.has("apiKeyEnv"))
        assertEquals("Clear Name", cleared.optString("displayName"))
        assertEquals("https://clear.example/v1", cleared.optString("baseURL"))
        assertFalse(cleared.getJSONObject("compat").optBoolean("supportsStore", true))
        assertNull(catalogProviderBaseUrlError(""))
        assertNull(catalogProviderBaseUrlError("  "))
        assertNull(catalogProviderBaseUrlError("https://proxy.example/v1"))
        assertTrue(catalogProviderBaseUrlError("ftp://proxy.example") != null)
        assertTrue(catalogProviderBaseUrlError("not a url") != null)
    }

    @Test
    fun editsCatalogProviderModelsList() {
        val existing = org.json.JSONObject(
            """{"apiKeyEnv":"K","models":[{"id":"a","name":"A","contextWindow":1000},{"id":"b","reasoningEfforts":false}],"modelOverrides":{"c":{"maxTokens":500}},"compat":{"x":true}}""",
        )
        assertEquals("a\nb", catalogProviderModelsText(existing))
        assertEquals("", catalogProviderModelsText(null))
        assertEquals("", catalogProviderModelsText(org.json.JSONObject()))
        assertNull(catalogProviderModelsError(""))
        assertNull(catalogProviderModelsError("a\nb"))
        assertNull(catalogProviderModelsError("a, b\nc"))
        assertTrue(catalogProviderModelsError("a\na") != null)
        assertTrue(catalogProviderModelsError("a, a") != null)
        val withModels = org.json.JSONObject(existing.toString())
        applyCatalogProviderModels(withModels, "a\nnew-id")
        val models = withModels.getJSONArray("models")
        assertEquals(2, models.length())
        assertEquals("a", models.getJSONObject(0).optString("id"))
        assertEquals("A", models.getJSONObject(0).optString("name"))
        assertEquals(1000, models.getJSONObject(0).optInt("contextWindow"))
        assertEquals("new-id", models.getJSONObject(1).optString("id"))
        assertEquals(1, models.getJSONObject(1).length())
        assertFalse(withModels.has("modelOverrides"))
        assertTrue(withModels.getJSONObject("compat").optBoolean("x"))
        assertEquals("K", withModels.optString("apiKeyEnv"))
        val keptOverrides = org.json.JSONObject(existing.toString())
        applyCatalogProviderModels(keptOverrides, "  ")
        assertFalse(keptOverrides.has("models"))
        assertTrue(keptOverrides.has("modelOverrides"))
        val reordered = org.json.JSONObject(existing.toString())
        applyCatalogProviderModels(reordered, "b\na")
        assertEquals("b", reordered.getJSONArray("models").getJSONObject(0).optString("id"))
        assertEquals(false, reordered.getJSONArray("models").getJSONObject(0).opt("reasoningEfforts"))
    }

    @Test
    fun togglesCatalogModelIdsFromBuiltInList() {
        assertEquals("a", toggleCatalogModelId("", "a"))
        assertEquals("a\nb", toggleCatalogModelId("a", "b"))
        assertEquals("b", toggleCatalogModelId("a\nb", "a"))
        assertEquals("a\nb\nc", toggleCatalogModelId("a\nb", "c"))
        assertEquals("a", toggleCatalogModelId("a, b", "b"))
        assertEquals("a\nb", toggleCatalogModelId("a\nb", " "))
    }

    @Test
    fun appliesCatalogProviderModelAdvancedFields() {
        val profile = org.json.JSONObject(
            """{"models":[{"id":"old","name":"Old Name","contextWindow":1000}]}""",
        )
        val edits = mapOf(
            "new" to ModelAdvancedFields(name = "New Name", contextWindow = 32000, maxTokens = 4096, input = listOf("text", "image"), reasoning = ModelReasoningEfforts("custom", listOf("off", "high"))),
            "old" to ModelAdvancedFields(name = "Renamed", contextWindow = 1000),
        )
        applyCatalogProviderModels(profile, "new\nold", edits)
        val models = profile.getJSONArray("models")
        val first = models.getJSONObject(0)
        assertEquals("new", first.optString("id"))
        assertEquals("New Name", first.optString("name"))
        assertEquals(32000L, first.optLong("contextWindow"))
        assertEquals(4096L, first.optLong("maxTokens"))
        assertEquals("text", first.getJSONArray("input").getString(0))
        assertEquals("image", first.getJSONArray("input").getString(1))
        assertEquals(org.json.JSONObject.NULL, first.getJSONObject("reasoningEfforts").opt("off"))
        assertEquals("high", first.getJSONObject("reasoningEfforts").optString("high"))
        val second = models.getJSONObject(1)
        assertEquals("old", second.optString("id"))
        assertEquals("Renamed", second.optString("name"))
        assertEquals(1000L, second.optLong("contextWindow"))
    }

    @Test
    fun editsCatalogProviderModelOverridesWithoutReplacingCatalog() {
        val profile = org.json.JSONObject(
            """{"displayName":"P","modelOverrides":{"m1":{"name":"Old","compat":{"x":true}},"m2":{"maxTokens":100},"m9":{"name":"Keep"}}}""",
        )
        assertEquals("Old", modelAdvancedFromModelOverrides(profile, "m1")?.name)
        assertFalse(modelAdvancedFromModelOverrides(profile, "m9")?.reasoning == null)
        assertEquals("Old", initialCatalogModelOverrideFields(profile, "m1", null).name)
        assertEquals("Pending", initialCatalogModelOverrideFields(profile, "m1", ModelAdvancedFields(name = "Pending")).name)
        var fields = initialCatalogModelOverrideFields(profile, "m2", null)
        assertEquals(100L, fields.maxTokens)
        assertEquals("inherit", fields.reasoning?.mode)
        applyCatalogProviderModelOverrides(
            profile,
            mapOf(
                "m1" to ModelAdvancedFields(name = "New Name", contextWindow = 32000, input = listOf("text"), reasoning = ModelReasoningEfforts("custom", listOf("off", "high"))),
                "m2" to ModelAdvancedFields(),
                "m3" to ModelAdvancedFields(name = "Three"),
            ),
        )
        assertFalse(profile.has("models"))
        assertEquals("P", profile.optString("displayName"))
        val overrides = profile.getJSONObject("modelOverrides")
        val m1 = overrides.getJSONObject("m1")
        assertEquals("New Name", m1.optString("name"))
        assertEquals(32000L, m1.optLong("contextWindow"))
        assertEquals("text", m1.getJSONArray("input").getString(0))
        assertEquals(org.json.JSONObject.NULL, m1.getJSONObject("reasoningEfforts").opt("off"))
        assertEquals("high", m1.getJSONObject("reasoningEfforts").optString("high"))
        assertTrue(m1.getJSONObject("compat").optBoolean("x"))
        assertFalse(overrides.has("m2"))
        assertEquals("Three", overrides.getJSONObject("m3").optString("name"))
        assertEquals("Keep", overrides.getJSONObject("m9").optString("name"))
        val partial = org.json.JSONObject("""{"modelOverrides":{"m1":{"name":"Old"},"m9":{"name":"Keep"}}}""")
        applyCatalogProviderModelOverrides(partial, mapOf("m1" to ModelAdvancedFields(name = "New")))
        assertEquals("New", partial.getJSONObject("modelOverrides").getJSONObject("m1").optString("name"))
        assertEquals("Keep", partial.getJSONObject("modelOverrides").getJSONObject("m9").optString("name"))
        val only = org.json.JSONObject("""{"modelOverrides":{"m1":{"name":"Old"}}}""")
        applyCatalogProviderModelOverrides(only, mapOf("m1" to ModelAdvancedFields()))
        assertFalse(only.has("modelOverrides"))
        val withModels = org.json.JSONObject("""{"models":[{"id":"m1"}],"modelOverrides":{"m1":{"name":"Old"}}}""")
        applyCatalogProviderModelOverrides(withModels, mapOf("m1" to ModelAdvancedFields(name = "New")))
        assertEquals("Old", withModels.getJSONObject("modelOverrides").getJSONObject("m1").optString("name"))
        val untouched = org.json.JSONObject("""{"modelOverrides":{"m1":{"name":"Old"}}}""")
        applyCatalogProviderModelOverrides(untouched, emptyMap())
        assertEquals("Old", untouched.getJSONObject("modelOverrides").getJSONObject("m1").optString("name"))
    }

    @Test
    fun readsWritesAndPreservesModelCompatJson() {
        val item = org.json.JSONObject("""{"id":"m1","name":"Old","compat":{"supportsStore":true,"maxTokensField":"max_tokens"}}""")
        val fields = modelAdvancedFromItem(item)!!
        assertNotNull(fields.compatJson)
        assertTrue(fields.compatJson!!.contains("supportsStore"))
        applyModelAdvancedFields(item, fields.copy(name = "New"))
        assertEquals("New", item.optString("name"))
        assertTrue(item.getJSONObject("compat").optBoolean("supportsStore"))
        assertEquals("max_tokens", item.getJSONObject("compat").optString("maxTokensField"))

        applyModelAdvancedFields(item, fields.copy(compatJson = """{"thinkingFormat":"deepseek","supportsStrictMode":false}"""))
        assertFalse(item.getJSONObject("compat").has("supportsStore"))
        assertEquals("deepseek", item.getJSONObject("compat").optString("thinkingFormat"))
        assertFalse(item.getJSONObject("compat").optBoolean("supportsStrictMode", true))

        applyModelAdvancedFields(item, ModelAdvancedFields(name = "OnlyName", compatJson = null))
        assertEquals("OnlyName", item.optString("name"))
        assertEquals("deepseek", item.getJSONObject("compat").optString("thinkingFormat"))

        applyModelAdvancedFields(item, ModelAdvancedFields(compatJson = "   "))
        assertFalse(item.has("compat"))

        val invalid = org.json.JSONObject().put("compat", org.json.JSONObject().put("x", true))
        applyModelAdvancedFields(invalid, ModelAdvancedFields(compatJson = "not-json"))
        assertTrue(invalid.getJSONObject("compat").optBoolean("x"))

        val profile = org.json.JSONObject("""{"modelOverrides":{"m1":{"name":"Old","compat":{"x":true}}}}""")
        applyCatalogProviderModelOverrides(profile, mapOf("m1" to ModelAdvancedFields(name = "New")))
        assertTrue(profile.getJSONObject("modelOverrides").getJSONObject("m1").getJSONObject("compat").optBoolean("x"))
    }

    @Test
    fun editsModelCompatBooleanShortcuts() {
        assertNull(parseModelCompatObject("not-json"))
        assertTrue(parseModelCompatObject("   ")!!.length() == 0)
        assertNull(modelCompatBooleanValue("", "supportsStore"))
        assertNull(modelCompatBooleanValue("{\"supportsStore\":\"yes\"}", "supportsStore"))
        assertNull(modelCompatBooleanValue("not-json", "supportsStore"))

        val enabled = updateModelCompatBoolean("", "supportsStore", true)
        assertEquals("""{"supportsStore":true}""", enabled)
        assertEquals(true, modelCompatBooleanValue(enabled, "supportsStore"))
        val withOther = updateModelCompatBoolean("""{"thinkingFormat":"deepseek","supportsStore":true}""", "supportsFinishReason", true)
        assertTrue(withOther!!.contains("\"thinkingFormat\":\"deepseek\""))
        assertTrue(withOther.contains("\"supportsStore\":true"))
        assertTrue(withOther.contains("\"supportsFinishReason\":true"))
        val disabled = updateModelCompatBoolean(withOther, "supportsStore", false)
        assertEquals(false, modelCompatBooleanValue(disabled, "supportsStore"))
        val cleared = updateModelCompatBoolean(disabled, "supportsStore", null)
        assertFalse(cleared!!.contains("supportsStore"))
        assertTrue(cleared.contains("supportsFinishReason"))
        assertNull(updateModelCompatBoolean("not-json", "supportsStore", true))
        assertNull(updateModelCompatBoolean("[]", "supportsStore", true))
        assertEquals(8, MODEL_COMPAT_BOOLEAN_FIELDS.size)
        assertEquals(MODEL_COMPAT_BOOLEAN_FIELDS.size, MODEL_COMPAT_BOOLEAN_FIELDS.map { it.key }.distinct().size)
    }
}
