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
}
