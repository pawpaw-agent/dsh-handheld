package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePluginsTest {
    @Test
    fun parsesPluginListAndFiltersRows() {
        val raw = """
            {"ok":true,"value":[
              {"entryId":"e1","moduleName":"@x/alpha","meta":{"title":{"zh-CN":"甲插件","en":"Alpha"},"description":"首个插件"},"enabled":true,"fiberPhase":"active"},
              {"entryId":"e2","moduleName":"@x/beta","meta":{"title":"乙插件"},"enabled":false,"fiberPhase":"failed","diagnostic":"boom","readOnlyReason":"management-required"},
              {"entryId":"e3","moduleName":"@x/gamma","enabled":false,"fiberPhase":null},
              {"moduleName":"@x/no-entry","enabled":true}
            ]}
        """.trimIndent()
        val outcome = parsePluginListEnvelope(raw)
        assertTrue(outcome.ok)
        assertEquals(3, outcome.rows.size)
        val alpha = outcome.rows[0]
        assertEquals("e1", alpha.entryId)
        assertEquals("甲插件", alpha.title)
        assertEquals("首个插件", alpha.description)
        assertTrue(alpha.enabled)
        assertEquals("active", alpha.phase)
        assertFalse(alpha.readOnly)
        val beta = outcome.rows[1]
        assertEquals("乙插件", beta.title)
        assertEquals("boom", beta.diagnostic)
        assertTrue(beta.readOnly)
        assertEquals("management-required", beta.readOnlyReason)
        assertEquals("乙插件", outcome.rows[1].title)
        assertEquals("@x/gamma", outcome.rows[2].title)
        assertEquals("", outcome.rows[2].description)
        assertEquals(3, filterPluginRows(outcome.rows, "  ").size)
        assertEquals(listOf("e1"), filterPluginRows(outcome.rows, "ALPHA").map { it.entryId })
        assertEquals(listOf("e2"), filterPluginRows(outcome.rows, "乙插件").map { it.entryId })
        assertTrue(filterPluginRows(outcome.rows, "BOOM").isEmpty())
        assertEquals(listOf("e3"), filterPluginRows(outcome.rows, "gamma").map { it.entryId })
        assertEquals(listOf("e1"), filterPluginRows(outcome.rows, "首个").map { it.entryId })
    }

    @Test
    fun reportsPluginListErrors() {
        val expressive = parsePluginListEnvelope("""{"ok":false,"error":{"code":"plugin-manager/unavailable","message":"插件管理暂不可用"}}""")
        assertFalse(expressive.ok)
        assertEquals("plugin-manager/unavailable", expressive.errorCode)
        assertEquals("插件管理暂不可用", expressive.errorMessage)
        val malformed = parsePluginListEnvelope("not-json")
        assertFalse(malformed.ok)
        assertEquals("invalid", malformed.errorCode)
        val missing = parsePluginListEnvelope("""{"ok":true}""")
        assertFalse(missing.ok)
        assertEquals("invalid", missing.errorCode)
        assertEquals("empty", parsePluginListEnvelope(null).errorCode)
        val empty = parsePluginListEnvelope("""{"ok":true,"value":[]}""")
        assertTrue(empty.ok)
        assertTrue(empty.rows.isEmpty())
    }

    @Test
    fun parsesPluginSetOutcomesAndLabels() {
        val applied = parsePluginSetEnvelope("""{"ok":true,"value":{"changed":true,"application":"applied","stage":"enable","target":"e1","enabled":true}}""")
        assertTrue(applied.ok)
        assertEquals("applied", applied.application)
        assertTrue(applied.changed)
        val restart = parsePluginSetEnvelope("""{"ok":true,"value":{"changed":true,"application":"restart-required","restartReason":"no-hmr","stage":"enable","target":"e1"}}""")
        assertTrue(restart.ok)
        assertEquals("restart-required", restart.application)
        assertEquals("no-hmr", restart.restartReason)
        val failed = parsePluginSetEnvelope("""{"ok":true,"value":{"changed":false,"application":"failed","stage":"enable","target":"e1","error":{"code":"management-required","diagnostic":"read only"}}}""")
        assertFalse(failed.ok)
        assertEquals("management-required", failed.errorCode)
        assertEquals("read only", failed.errorMessage)
        val envelopeError = parsePluginSetEnvelope("""{"ok":false,"error":{"code":"plugin-manager/unknown-plugin","message":"未知插件"}}""")
        assertFalse(envelopeError.ok)
        assertEquals("plugin-manager/unknown-plugin", envelopeError.errorCode)
        assertEquals("未知插件", envelopeError.errorMessage)
        assertEquals("invalid", parsePluginSetEnvelope("x").errorCode)
        assertEquals("运行中", pluginPhaseLabel("active"))
        assertEquals("启动失败", pluginPhaseLabel("failed"))
        assertEquals("未运行", pluginPhaseLabel(null.toString()))
        assertEquals("当前 Host 需要插件管理功能", pluginReadOnlyLabel("management-required"))
        assertEquals("只读", pluginReadOnlyLabel(""))
        assertEquals("该 profile 不支持热更新", pluginRestartReasonLabel("no-hmr"))
        assertEquals("需要重启", pluginRestartReasonLabel(""))
        assertNull(applied.errorMessage)
    }
}
