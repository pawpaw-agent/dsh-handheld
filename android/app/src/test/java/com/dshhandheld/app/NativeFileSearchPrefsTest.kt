package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeFileSearchPrefsTest {
    @Test
    fun defaultsMatchWebAndAreRecognized() {
        val prefs = defaultFileSearchPrefs()
        assertFalse(prefs.showHidden)
        assertTrue(prefs.respectGitignore)
        assertTrue(isDefaultExclusionRules(prefs.rules))
        assertEquals(DEFAULT_EXCLUDED_PATHS.size, prefs.rules.size)
        assertTrue(prefs.rules.all { it.enabled })
        assertEquals("\$RECYCLE.BIN", prefs.rules[DEFAULT_EXCLUDED_PATHS.indexOf("\$RECYCLE.BIN")].path)
        assertEquals("System Volume Information", prefs.rules.last().path)
    }

    @Test
    fun normalizesPathsAndRejectsUnsafeRules() {
        assertEquals(RulePathResult.Ok("node_modules"), normalizeRulePath("  node_modules/  "))
        assertEquals(RulePathResult.Ok("a/b"), normalizeRulePath("./a\\b"))
        assertEquals(RulePathResult.Ok("dist"), normalizeRulePath("./dist/"))
        assertEquals(RulePathResult.Ok("a b"), normalizeRulePath("a b"))
        assertTrue((normalizeRulePath("") as RulePathResult.Invalid).reason == RuleInvalidReason.EMPTY)
        assertTrue((normalizeRulePath("   ") as RulePathResult.Invalid).reason == RuleInvalidReason.EMPTY)
        assertTrue((normalizeRulePath("a\u0000b") as RulePathResult.Invalid).reason == RuleInvalidReason.NUL)
        for (bad in listOf("/etc", "~/x", "C:/x", "C:\\x", "\\\\server\\share")) {
            assertTrue(bad, (normalizeRulePath(bad) as RulePathResult.Invalid).reason == RuleInvalidReason.ABSOLUTE)
        }
        for (bad in listOf("a/../b", "./a/./b", "a/..")) {
            assertTrue(bad, (normalizeRulePath(bad) as RulePathResult.Invalid).reason == RuleInvalidReason.PARENT)
        }
        for (bad in listOf("*.log", "a?b", "a[0]", "{a,b}", "!x")) {
            assertTrue(bad, (normalizeRulePath(bad) as RulePathResult.Invalid).reason == RuleInvalidReason.GLOB)
        }
    }

    @Test
    fun addEnableRemoveAndRestoreRules() {
        var rules = defaultExclusionRules()
        rules = (addExclusionRule(rules, "./mydir/") as RuleAddResult.Ok).rules
        assertEquals("mydir", rules.first().path)
        assertTrue(rules.first().enabled)
        // 重复添加会置顶并启用，不重复列出。
        rules = (addExclusionRule(setExclusionRuleEnabled(rules, "mydir", false), "mydir") as RuleAddResult.Ok).rules
        assertEquals(1, rules.count { it.path == "mydir" })
        assertTrue(rules.first().enabled)
        rules = setExclusionRuleEnabled(rules, "build", false)
        assertFalse(rules.first { it.path == "build" }.enabled)
        assertFalse("build" in enabledExclusionPaths(rules))
        rules = removeExclusionRule(rules, "mydir")
        assertTrue(rules.none { it.path == "mydir" })
        assertTrue(addExclusionRule(rules, "*.tmp") is RuleAddResult.Invalid)
        assertEquals(defaultExclusionRules(), defaultExclusionRules())
    }

    @Test
    fun storesOnlyChangedFieldsAndReadsBackSafely() {
        assertNull(changedSearchPrefsJson(defaultFileSearchPrefs()))
        val custom = FileSearchPrefs(
            rules = listOf(ExclusionRule("build", false), ExclusionRule("foo", true)),
            showHidden = true,
            respectGitignore = false,
        )
        val changed = changedSearchPrefsJson(custom)!!
        assertTrue(changed.has("rules"))
        assertEquals(true, changed.optBoolean("showHidden"))
        assertEquals(false, changed.optBoolean("respectGitignore"))
        val roundTrip = readSearchPrefsJson(changed)
        assertEquals(custom, roundTrip)

        // 缺字段/类型错各自回落默认；非法/重复规则丢弃；空 rules 保持空。
        val sparse = readSearchPrefsJson(JSONObject().put("showHidden", "yes").put("rules", JSONArray().put(JSONObject().put("path", "*.x").put("enabled", true)).put(JSONObject().put("path", "ok").put("enabled", false)).put(JSONObject().put("path", "ok/").put("enabled", true))))
        assertFalse(sparse.showHidden)
        assertTrue(sparse.respectGitignore)
        assertEquals(listOf(ExclusionRule("ok", false)), sparse.rules)
        val empty = readSearchPrefsJson(JSONObject().put("rules", JSONArray()))
        assertTrue(empty.rules.isEmpty())
    }

    @Test
    fun workspaceKeysAndEmptyHint() {
        assertEquals("/w", fileWorkspaceKey("/w/"))
        assertEquals("/", fileWorkspaceKey("/"))
        assertEquals("C:\\", fileWorkspaceKey("C:\\"))
        assertEquals("C:/", fileWorkspaceKey("C:/"))
        assertEquals("C:/w", fileWorkspaceKey("C:/w/"))
        assertTrue(searchEmptyHint(defaultFileSearchPrefs()).contains("隐藏项"))
        assertTrue(searchEmptyHint(defaultFileSearchPrefs()).contains(".gitignore"))
        val allShown = FileSearchPrefs(rules = emptyList(), showHidden = true, respectGitignore = false)
        assertTrue(searchEmptyHint(allShown).contains("换个关键词"))
    }
}
