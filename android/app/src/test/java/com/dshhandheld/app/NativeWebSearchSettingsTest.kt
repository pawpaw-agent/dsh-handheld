package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeWebSearchSettingsTest {
    @Test
    fun parsesWebProvidersAndLabels() {
        val root = JSONObject(
            """{"search":[{"id":"deepseek-search-api","title":"DS"},{"id":"deepseek-official"},{"id":"","title":"skip"}],"fetch":[{"id":"http","title":"Local","description":{"zh":"直接获取","en":"Direct fetch"}},{"id":"deepseek-fetch-api","description":"Fetch with API"}]}""",
        )
        val lists = parseWebSearchProviders(root)
        assertEquals(2, lists.search.size)
        assertEquals(2, lists.fetch.size)
        assertEquals("DS", lists.search[0].title)
        assertEquals("deepseek-official", lists.search[1].title)
        assertEquals("直接获取", lists.fetch[0].description)
        assertEquals("Fetch with API", lists.fetch[1].description)
        assertEquals("自动选择", webSearchProviderLabel("", lists.search))
        assertEquals("DeepSeek Search API", webSearchProviderLabel("deepseek-search-api", lists.search))
        assertEquals("DeepSeek 服务端搜索", webSearchProviderLabel("deepseek-official", lists.search))
        assertEquals("本机直接获取", webSearchProviderLabel("http", lists.fetch))
        assertEquals("DeepSeek Fetch API", webSearchProviderLabel("deepseek-fetch-api", lists.fetch))
        assertEquals("Custom", webSearchProviderLabel("custom", listOf(WebSearchProviderUi("custom", "Custom", ""))))
        assertEquals("missing（未加载）", webSearchProviderLabel("missing", emptyList(), missing = true))
        assertTrue(parseWebSearchProviders(null).search.isEmpty())
    }

    @Test
    fun validatesCountMaxUsesAndBilling() {
        assertEquals(OptionalBoundedInt(null, true), parseOptionalBoundedInt("", 1, 50))
        assertEquals(OptionalBoundedInt(1, true), parseOptionalBoundedInt("1", 1, 50))
        assertEquals(OptionalBoundedInt(50, true), parseOptionalBoundedInt("50", 1, 50))
        assertFalse(parseOptionalBoundedInt("0", 1, 50).valid)
        assertFalse(parseOptionalBoundedInt("51", 1, 50).valid)
        assertNull(parseOptionalBoundedInt("x", 1, 50).value)
        assertEquals(OptionalBoundedInt(5, true), parseOptionalBoundedInt(" 5 ", 1))
        assertFalse(parseOptionalBoundedInt("0", 1).valid)
        assertFalse(parseOptionalBoundedInt("1.5", 1).valid)
        assertEquals("auto", webSearchBillingValue(null))
        assertEquals("account", webSearchBillingValue("account"))
        assertEquals("api-key", webSearchBillingValue(" api-key "))
        assertEquals("auto", webSearchBillingValue("weird"))
    }

    @Test
    fun validatesOptionalBaseUrl() {
        assertEquals(OptionalBaseUrl(null, true), parseOptionalBaseUrl(""))
        assertEquals(OptionalBaseUrl(null, true), parseOptionalBaseUrl("   "))
        assertEquals(OptionalBaseUrl("https://api.deepseek.com/v1", true), parseOptionalBaseUrl(" https://api.deepseek.com/v1 "))
        assertEquals(OptionalBaseUrl("http://localhost:8080", true), parseOptionalBaseUrl("http://localhost:8080"))
        assertFalse(parseOptionalBaseUrl("ftp://example.com").valid)
        assertFalse(parseOptionalBaseUrl("api.deepseek.com").valid)
        assertFalse(parseOptionalBaseUrl("https://a b").valid)
        assertNull(parseOptionalBaseUrl("invalid").value)
    }

    @Test
    fun classifiesWebSearchProviderKinds() {
        val providers = listOf(
            WebSearchProviderUi("anysearch", "anysearch", ""),
            WebSearchProviderUi("deepseek-search-api", "DS", ""),
            WebSearchProviderUi("http", "Local", ""),
        )
        assertEquals(WebSearchProviderKind.None, webSearchProviderKind("search", "", providers, providersKnown = false))
        assertEquals(WebSearchProviderKind.DeepSeek, webSearchProviderKind("search", "deepseek-search-api", emptyList(), providersKnown = false))
        assertEquals(WebSearchProviderKind.Legacy, webSearchProviderKind("search", "deepseek-official", emptyList(), providersKnown = false))
        assertEquals(WebSearchProviderKind.None, webSearchProviderKind("search", "anysearch", emptyList(), providersKnown = false))
        assertEquals(WebSearchProviderKind.Plugin, webSearchProviderKind("search", "anysearch", providers, providersKnown = true))
        assertEquals(WebSearchProviderKind.None, webSearchProviderKind("search", "missing", providers, providersKnown = true))
        assertEquals(WebSearchProviderKind.Local, webSearchProviderKind("fetch", "http", emptyList(), providersKnown = false))
        assertEquals(WebSearchProviderKind.DeepSeek, webSearchProviderKind("fetch", "deepseek-fetch-api", emptyList(), providersKnown = false))
        assertEquals(WebSearchProviderKind.None, webSearchProviderKind("other", "http", providers, providersKnown = true))
    }

    @Test
    fun detectsBillingOverrideFields() {
        assertEquals(emptyList<String>(), webSearchBillingOverrideFields(null, "search"))
        assertEquals(emptyList<String>(), webSearchBillingOverrideFields(JSONObject(), "fetch"))
        val value = JSONObject("""{"searchBaseURL":"https://a","searchApiKeyEnv":"MY_KEY","fetchBaseURL":"  ","fetchApiKeyEnv":"FETCH_KEY"}""")
        assertEquals(listOf("searchBaseURL", "searchApiKeyEnv"), webSearchBillingOverrideFields(value, "search"))
        assertEquals(listOf("fetchApiKeyEnv"), webSearchBillingOverrideFields(value, "fetch"))
        assertEquals(listOf("fetchBaseURL"), webSearchBillingOverrideFields(JSONObject("""{"fetchBaseURL":" https://b "}"""), "fetch"))
        assertEquals(WEB_SEARCH_AUTO_REFRESH_MS, 20_000L)
    }

    @Test
    fun describesAnySearchRoutingHintByWebSearchAvailability() {
        val available = anySearchRoutingHint(true)
        assertTrue(available.contains("「网页搜索」页"))
        assertTrue(available.contains("搜索源路由"))
        val unavailable = anySearchRoutingHint(false)
        assertTrue(unavailable.contains("Web 端"))
        assertTrue(unavailable.contains("运行状态"))
        assertFalse(available == unavailable)
    }
}
