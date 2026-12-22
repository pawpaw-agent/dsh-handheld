package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSubagentSettingsTest {
    @Test
    fun validatesSubagentLimitsInputs() {
        assertEquals(0, parseSubagentMaxDepth("0"))
        assertEquals(1, parseSubagentMaxDepth(" 1 "))
        assertEquals(42, parseSubagentMaxDepth("42"))
        assertNull(parseSubagentMaxDepth(""))
        assertNull(parseSubagentMaxDepth("-1"))
        assertNull(parseSubagentMaxDepth("1.5"))
        assertNull(parseSubagentMaxDepth("abc"))
        assertNull(parseSubagentMaxDepth("99999999999999999999"))

        assertEquals(1, parseSubagentMaxActive("1"))
        assertEquals(8, parseSubagentMaxActive(" 8 "))
        assertNull(parseSubagentMaxActive("0"))
        assertNull(parseSubagentMaxActive("-2"))
        assertNull(parseSubagentMaxActive("2.0"))
        assertNull(parseSubagentMaxActive(""))
        assertNull(parseSubagentMaxActive("eight"))
    }

    @Test
    fun buildsOnlyChangedSubagentLimitUpdates() {
        assertTrue(subagentLimitsUpdates(1, 8, 1, 8).isEmpty())
        assertEquals(mapOf("maxDepth" to 2), subagentLimitsUpdates(1, 8, 2, 8))
        assertEquals(mapOf("maxActiveSubagents" to 4), subagentLimitsUpdates(1, 8, 1, 4))
        val both = subagentLimitsUpdates(1, 8, 0, 16)
        assertEquals(listOf("maxDepth", "maxActiveSubagents"), both.keys.toList())
        assertEquals(0, both["maxDepth"])
        assertEquals(16, both["maxActiveSubagents"])
    }

    @Test
    fun parsesSubagentModelSelectionAndNormalizesRoutes() {
        assertTrue(parseSubagentModelSelection(null) == SubagentModelSelection())
        val empty = parseSubagentModelSelection(org.json.JSONObject())
        assertFalse(empty.enabled)
        assertTrue(empty.allowedModels.isEmpty())
        assertNull(empty.defaultModel)

        val parsed = parseSubagentModelSelection(
            org.json.JSONObject(
                """{"enabled":true,"allowedModels":[{"provider":"p2","model":"m2"},{"provider":"p1","model":"m1"},{"provider":"p2","model":"m2"},{"provider":"","model":"x"},{"provider":"p3"}],"defaultModel":{"provider":"p1","model":"m1"}}""",
            ),
        )
        assertTrue(parsed.enabled)
        assertEquals(listOf(SubagentModelRoute("p1", "m1"), SubagentModelRoute("p2", "m2")), parsed.allowedModels)
        assertEquals(SubagentModelRoute("p1", "m1"), parsed.defaultModel)
        assertFalse(parsed.invalid)

        val blankDefault = parseSubagentModelSelection(org.json.JSONObject("""{"defaultModel":{"provider":"","model":"m"}}"""))
        assertNull(blankDefault.defaultModel)
        assertEquals("p|m", subagentModelRouteKey(SubagentModelRoute("p", "m")))
    }

    @Test
    fun validatesAndTogglesSubagentModelSelection() {
        val none = SubagentModelSelection(enabled = false)
        assertFalse(none.invalid)
        assertTrue(SubagentModelSelection(enabled = true).invalid)
        val one = SubagentModelSelection(enabled = true, allowedModels = listOf(SubagentModelRoute("p", "m")))
        assertFalse(one.invalid)

        var allowed = toggleSubagentAllowedModel(emptyList(), SubagentModelRoute("p2", "m2"))
        allowed = toggleSubagentAllowedModel(allowed, SubagentModelRoute("p1", "m1"))
        assertEquals(listOf(SubagentModelRoute("p1", "m1"), SubagentModelRoute("p2", "m2")), allowed)
        allowed = toggleSubagentAllowedModel(allowed, SubagentModelRoute("p1", "m1"))
        assertEquals(listOf(SubagentModelRoute("p2", "m2")), allowed)

        assertFalse(subagentModelSelectionDirty(none, none))
        assertTrue(subagentModelSelectionDirty(none, one))
        assertTrue(subagentModelSelectionDirty(one, one.copy(defaultModel = SubagentModelRoute("p", "m"))))
        assertFalse(
            subagentModelSelectionDirty(
                one.copy(allowedModels = listOf(SubagentModelRoute("p1", "m1"), SubagentModelRoute("p2", "m2"))),
                one.copy(allowedModels = listOf(SubagentModelRoute("p2", "m2"), SubagentModelRoute("p1", "m1"))),
            ),
        )
    }

    @Test
    fun filtersSubagentModelOptionsByQuery() {
        val options = listOf(
            SubagentModelOption(SubagentModelRoute("deepseek", "v4-flash"), "DeepSeek V4.1 Flash", "DeepSeek"),
            SubagentModelOption(SubagentModelRoute("anthropic", "claude-4"), "Claude 4", "Anthropic"),
            SubagentModelOption(SubagentModelRoute("saved", "old-model"), "old-model", "saved · 已保存但当前不可用"),
        )
        assertEquals(options, filterSubagentModelOptions("", options))
        assertEquals(options, filterSubagentModelOptions("   ", options))
        assertEquals(listOf(options[0]), filterSubagentModelOptions("FLASH", options))
        assertEquals(listOf(options[1]), filterSubagentModelOptions("anthropic", options))
        assertEquals(listOf(options[1]), filterSubagentModelOptions("claude-4", options))
        assertEquals(listOf(options[2]), filterSubagentModelOptions("不可用", options))
        assertTrue(filterSubagentModelOptions("missing-model", options).isEmpty())
    }
}
