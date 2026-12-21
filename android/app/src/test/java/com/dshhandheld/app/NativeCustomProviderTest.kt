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
}
