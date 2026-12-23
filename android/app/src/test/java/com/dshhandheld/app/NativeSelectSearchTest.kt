package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSelectSearchTest {
    data class Option(val value: String, val label: String, val description: String = "")

    private val options = listOf(
        Option("", "与父 Agent 相同"),
        Option("deepseek|v4-flash", "DeepSeek V4.1 Flash", "DeepSeek · DeepSeek"),
        Option("anthropic|claude-4", "Claude 4", "Anthropic · anthropic"),
    )
    private fun text(option: Option): List<String> = listOf(option.label, option.description, option.value)

    @Test
    fun filtersSelectOptionsByLabelDescriptionOrValue() {
        assertEquals(options, filterSelectOptions("", options, ::text))
        assertEquals(options, filterSelectOptions("   ", options, ::text))
        assertEquals(listOf(options[1]), filterSelectOptions("flash", options, ::text))
        assertEquals(listOf(options[1]), filterSelectOptions("deepseek", options, ::text))
        assertEquals(listOf(options[2]), filterSelectOptions("anthropic", options, ::text))
        assertEquals(listOf(options[2]), filterSelectOptions("CLAUDE-4", options, ::text))
        assertEquals(listOf(options[2]), filterSelectOptions("|claude", options, ::text))
        assertEquals(listOf(options[0]), filterSelectOptions("与父", options, ::text))
        assertTrue(filterSelectOptions("missing", options, ::text).isEmpty())
    }

    @Test
    fun showsSelectSearchByThreshold() {
        assertFalse(shouldShowSelectSearch(5))
        assertTrue(shouldShowSelectSearch(6))
        assertTrue(shouldShowSelectSearch(12))
        assertFalse(shouldShowSelectSearch(2, threshold = 3))
        assertTrue(shouldShowSelectSearch(3, threshold = 3))
    }
    @Test
    fun filtersWorkspaceAndPresetPickerItems() {
        val workspaces = listOf(
            NativeWorkspace("w1", "工作区 A", "/tmp/alpha"),
            NativeWorkspace("w2", "Hobby", "/home/user/beta"),
        )
        assertEquals(workspaces, filterSelectOptions("", workspaces) { listOf(it.title, it.path, it.workspaceId) })
        assertEquals(listOf(workspaces[0]), filterSelectOptions("ALPHA", workspaces) { listOf(it.title, it.path, it.workspaceId) })
        assertEquals(listOf(workspaces[1]), filterSelectOptions("hobby", workspaces) { listOf(it.title, it.path, it.workspaceId) })
        assertEquals(listOf(workspaces[1]), filterSelectOptions("w2", workspaces) { listOf(it.title, it.path, it.workspaceId) })
        assertTrue(filterSelectOptions("nope", workspaces) { listOf(it.title, it.path, it.workspaceId) }.isEmpty())
        val presets = listOf(MobilePresetOption("ptc", "PTC 模式"), MobilePresetOption("standard", "标准模式"))
        assertEquals(listOf(presets[0]), filterSelectOptions("ptc", presets) { listOf(it.name, it.id) })
        assertEquals(listOf(presets[1]), filterSelectOptions("标准", presets) { listOf(it.name, it.id) })
        assertTrue(filterSelectOptions("missing", presets) { listOf(it.name, it.id) }.isEmpty())
    }

    @Test
    fun filtersProviderRowsBySearchQuery() {
        val rows = listOf(
            ProviderRowUi("deepseek", "DeepSeek", "llm", emptyList(), true, true, false, "DEEPSEEK_API_KEY", "", true),
            ProviderRowUi("custom|openai", "OpenAI 兼容", "customProviders", listOf("customProviders", "openai"), false, true, false, null, "customProviders.openai.apiKey", true),
            ProviderRowUi("deepseek-account", "DeepSeek 账号", "", emptyList(), false, false, true, null, "", false),
        )
        assertEquals(rows, filterProviderRows(rows, ""))
        assertEquals(rows, filterProviderRows(rows, "   "))
        assertEquals(listOf(rows[0]), filterProviderRows(rows, "deepseek_api"))
        assertEquals(listOf(rows[1]), filterProviderRows(rows, "OPENAI 兼容"))
        assertEquals(listOf(rows[1]), filterProviderRows(rows, "customProviders.openai"))
        assertEquals(listOf(rows[2]), filterProviderRows(rows, "账号"))
        assertEquals(listOf(rows[0]), filterProviderRows(rows, "DEEPSEEK").filter { !it.isAccount })
        assertTrue(filterProviderRows(rows, "missing").isEmpty())
    }

    @Test
    fun filtersAgentPresetsByNameIdOrDescription() {
        val presets = listOf(
            AgentPresetUi("standard", true, null, null, null, true),
            AgentPresetUi("ptc", false, null, null, null, true),
            AgentPresetUi("custom-reviewer", false, "代码审查", "检查变更", null, false),
        )
        assertEquals(presets, filterAgentPresets(presets, ""))
        assertEquals(presets, filterAgentPresets(presets, "   "))
        assertEquals(listOf(presets[0], presets[1]), filterAgentPresets(presets, "标准模式"))
        assertEquals(listOf(presets[1]), filterAgentPresets(presets, "PTC"))
        assertEquals(listOf(presets[2]), filterAgentPresets(presets, "审查"))
        assertEquals(listOf(presets[2]), filterAgentPresets(presets, "检查变更"))
        assertTrue(filterAgentPresets(presets, "missing").isEmpty())
    }
}
