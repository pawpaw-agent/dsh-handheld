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
}
