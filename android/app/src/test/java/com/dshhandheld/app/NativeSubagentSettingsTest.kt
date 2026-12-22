package com.dshhandheld.app

import org.junit.Assert.assertEquals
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
}
