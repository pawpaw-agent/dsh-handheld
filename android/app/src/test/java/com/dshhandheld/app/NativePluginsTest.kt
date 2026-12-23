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
        val pending = parsePluginSetEnvelope("""{"ok":true,"value":{"changed":false,"application":"failed","stage":"install","target":"@x/new","pendingBuilds":["esbuild","sharp",""],"error":{"code":"operation-error","diagnostic":"需要批准构建脚本"}}}""")
        assertFalse(pending.ok)
        assertEquals(listOf("esbuild", "sharp"), pending.pendingBuilds)
        val failed = parsePluginSetEnvelope("""{"ok":true,"value":{"changed":false,"application":"failed","stage":"enable","target":"e1","error":{"code":"management-required","diagnostic":"read only"}}}""")
        assertFalse(failed.ok)
        assertTrue(failed.pendingBuilds.isEmpty())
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

    @Test
    fun parsesPluginBundlesAndFiltersThem() {
        val raw = """{"ok":true,"value":[
          {"name":"@dsh/alpha","official":true,"removable":true,"availability":"installation","version":"1.2.3","meta":{"title":{"zh-CN":"甲包","en":"Alpha"},"description":"甲包说明"},"enabled":true,"installed":true,"optional":false},
          {"name":"@dsh/beta","availability":"missing","enabled":false,"installed":true,"readOnlyReason":"management-required","error":{"code":"management-required","diagnostic":"只读包"}},
          {"name":"@dsh/gamma","description":"desc","enabled":false,"installed":false,"official":false,"optional":true,"listedByDefault":true},
          {"title":"no-name","enabled":true}
        ]}""".trimIndent()
        val outcome = parsePluginBundleListEnvelope(raw)
        assertTrue(outcome.ok)
        assertEquals(3, outcome.bundles.size)
        val alpha = outcome.bundles[0]
        assertEquals("@dsh/alpha", alpha.name)
        assertEquals("甲包", alpha.title)
        assertEquals("甲包说明", alpha.description)
        assertEquals("1.2.3", alpha.version)
        assertTrue(alpha.enabled)
        assertTrue(alpha.installed)
        assertTrue(alpha.official)
        assertTrue(alpha.toggleable)
        assertTrue(alpha.uninstallable)
        val beta = outcome.bundles[1]
        assertEquals("@dsh/beta", beta.title)
        assertEquals("只读包", beta.error)
        assertFalse(beta.toggleable)
        assertTrue(beta.readOnly)
        val gamma = outcome.bundles[2]
        assertEquals("desc", gamma.description)
        assertFalse(gamma.installed)
        assertFalse(gamma.toggleable)
        assertFalse(gamma.uninstallable)
        assertTrue(gamma.optional)
        assertFalse(gamma.installable)
        assertTrue(gamma.listedByDefault)
        assertEquals("", gamma.installTargetSpec)
        val offered = parsePluginBundleListEnvelope("""{"ok":true,"value":[{"name":"@dsh/offered","official":true,"availability":"installation","installed":false,"enabled":false,"installTarget":{"spec":"@dsh/offered@2.0.0","version":"2.0.0"},"listedByDefault":true}]}""").bundles.single()
        assertTrue(offered.installable)
        assertEquals("@dsh/offered@2.0.0", offered.installTargetSpec)
        assertEquals("2.0.0", offered.installTargetVersion)
        assertFalse(offered.readOnly)
        assertEquals(listOf("@dsh/alpha"), filterPluginBundles(outcome.bundles, "ALPHA").map { it.name })
        assertTrue(filterPluginBundles(outcome.bundles, "只读包").isEmpty())
        assertEquals(listOf("@dsh/beta"), filterPluginBundles(outcome.bundles, "@dsh/beta").map { it.name })
        assertEquals(3, filterPluginBundles(outcome.bundles, "  ").size)
        assertEquals(listOf("@dsh/gamma"), filterPluginBundles(outcome.bundles, "desc").map { it.name })
    }

    @Test
    fun reportsPluginBundleErrors() {
        val err = parsePluginBundleListEnvelope("""{"ok":false,"error":{"code":"plugin-manager/unavailable"}}""")
        assertFalse(err.ok)
        assertEquals("plugin-manager/unavailable", err.errorCode)
        assertEquals("invalid", parsePluginBundleListEnvelope("no").errorCode)
        assertEquals("empty", parsePluginBundleListEnvelope(null).errorCode)
        val missing = parsePluginBundleListEnvelope("""{"ok":true}""")
        assertFalse(missing.ok)
        assertEquals("invalid", missing.errorCode)
        val empty = parsePluginBundleListEnvelope("""{"ok":true,"value":[]}""")
        assertTrue(empty.ok)
        assertTrue(empty.bundles.isEmpty())
    }

    @Test
    fun parsesBundleDetailOutcomes() {
        val found = parsePluginBundleDetailEnvelope("""{"ok":true,"value":{"status":"found","origin":"locale","path":"docs/zh.md","markdown":"# 标题\n说明"}}""")
        assertTrue(found.ok)
        assertEquals("found", found.status)
        assertEquals("locale", found.origin)
        assertEquals("docs/zh.md", found.path)
        assertEquals("# 标题\n说明", found.markdown)
        val none = parsePluginBundleDetailEnvelope("""{"ok":true,"value":{"status":"none"}}""")
        assertTrue(none.ok)
        assertEquals("none", none.status)
        assertEquals("", none.markdown)
        val unknown = parsePluginBundleDetailEnvelope("""{"ok":true,"value":{"status":"weird"}}""")
        assertFalse(unknown.ok)
        assertEquals("invalid", unknown.errorCode)
        val err = parsePluginBundleDetailEnvelope("""{"ok":false,"error":{"code":"plugin-manager/unknown-bundle","message":"没有该插件包"}}""")
        assertFalse(err.ok)
        assertEquals("plugin-manager/unknown-bundle", err.errorCode)
        assertEquals("没有该插件包", err.errorMessage)
        assertEquals("invalid", parsePluginBundleDetailEnvelope("x").errorCode)
        assertEquals("invalid", parsePluginBundleDetailEnvelope("""{"ok":true}""").errorCode)
        assertEquals("empty", parsePluginBundleDetailEnvelope(null).errorCode)
    }

    @Test
    fun parsesVersionListAndUpdateOutcomes() {
        val listed = parsePluginVersionListEnvelope("""{"ok":true,"value":{"status":"listed","installed":"1.0.0","registry":"https://r.example/","omitted":2,"versions":[{"version":"2.0.0","publishedAt":"2026-01-01T00:00:00Z","tags":["latest",""],"prerelease":false,"bundle":true},{"version":"2.1.0-beta.1","tags":["next"],"prerelease":true,"deprecated":"旧版","bundle":true,"incompatible":{"name":"pkg"}},{"version":"","tags":[]}]}}""")
        assertTrue(listed.ok)
        assertEquals("listed", listed.status)
        assertEquals("1.0.0", listed.installed)
        assertEquals("https://r.example/", listed.registry)
        assertEquals(2, listed.omitted)
        assertEquals(2, listed.versions.size)
        assertEquals("2.0.0", listed.versions[0].version)
        assertEquals(listOf("latest"), listed.versions[0].tags)
        assertFalse(listed.versions[0].prerelease)
        assertTrue(listed.versions[0].bundle)
        assertEquals("旧版", listed.versions[1].deprecated)
        assertTrue(listed.versions[1].prerelease)
        assertTrue(listed.versions[1].incompatible)
        val refused = parsePluginVersionListEnvelope("""{"ok":true,"value":{"status":"refused","problem":"not-found","reason":"没有版本"}}""")
        assertTrue(refused.ok)
        assertEquals("refused", refused.status)
        assertEquals("not-found", refused.problem)
        assertEquals("没有版本", refused.reason)
        assertFalse(parsePluginVersionListEnvelope("""{"ok":true,"value":{"status":"weird"}}""").ok)
        assertFalse(parsePluginVersionListEnvelope("bad").ok)
        assertEquals("empty", parsePluginVersionListEnvelope(null).errorCode)
        assertEquals("invalid", parsePluginVersionListEnvelope("""{"ok":true}""").errorCode)
        val updated = parsePluginUpdateEnvelope("""{"ok":true,"value":{"from":"1.0.0","to":"2.0.0","step":"install","result":{"changed":true,"application":"applied","stage":"install","target":"pkg"}}}""")
        assertTrue(updated.ok)
        assertEquals("applied", updated.application)
        assertEquals("1.0.0", updated.fromVersion)
        assertEquals("2.0.0", updated.toVersion)
        assertEquals("install", updated.updateStep)
        assertTrue(updated.changed)
        val pending = parsePluginUpdateEnvelope("""{"ok":true,"value":{"from":"1.0.0","to":"2.0.0","step":"install","result":{"changed":false,"application":"failed","pendingBuilds":["sharp"],"error":{"code":"missing-approval","diagnostic":"需要批准"}}}}""")
        assertFalse(pending.ok)
        assertEquals(listOf("sharp"), pending.pendingBuilds)
        assertEquals("missing-approval", pending.errorCode)
        assertEquals("需要批准", pending.errorMessage)
        val updateErr = parsePluginUpdateEnvelope("""{"ok":false,"error":{"code":"plugin-manager/not-found","message":"包不存在"}}""")
        assertFalse(updateErr.ok)
        assertEquals("plugin-manager/not-found", updateErr.errorCode)
        assertEquals("invalid", parsePluginUpdateEnvelope("""{"ok":true,"value":{}}""").errorCode)
        assertEquals("empty", parsePluginUpdateEnvelope(null).errorCode)
    }

    @Test
    fun parsesInstallInspectionAndProblemLabels() {
        val accepted = parsePluginInspectEnvelope("""{"ok":true,"value":{"status":"accepted","kind":"registry","name":"@dsh/foo","version":"1.2.0","description":"示例","bundle":true,"registry":"https://r.example/","host":""}}""")
        assertTrue(accepted.ok)
        assertEquals("accepted", accepted.status)
        assertEquals("registry", accepted.kind)
        assertEquals("@dsh/foo", accepted.name)
        assertEquals("1.2.0", accepted.version)
        assertEquals("示例", accepted.description)
        assertEquals(true, accepted.bundle)
        assertEquals("https://r.example/", accepted.registry)
        assertEquals("", accepted.host)
        val unknownBundle = parsePluginInspectEnvelope("""{"ok":true,"value":{"status":"accepted","kind":"git","name":"x","bundle":null}}""")
        assertTrue(unknownBundle.ok)
        assertEquals("git", unknownBundle.kind)
        assertEquals(null, unknownBundle.bundle)
        val noBundle = parsePluginInspectEnvelope("""{"ok":true,"value":{"status":"accepted","bundle":false}}""")
        assertEquals(false, noBundle.bundle)
        val refused = parsePluginInspectEnvelope("""{"ok":true,"value":{"status":"refused","problem":"not-a-bundle","reason":"没有 dsh.bundle"}}""")
        assertTrue(refused.ok)
        assertEquals("refused", refused.status)
        assertEquals("not-a-bundle", refused.problem)
        assertEquals("没有 dsh.bundle", refused.reason)
        assertFalse(parsePluginInspectEnvelope("""{"ok":true,"value":{"status":"weird"}}""").ok)
        assertFalse(parsePluginInspectEnvelope("bad").ok)
        assertEquals("empty", parsePluginInspectEnvelope(null).errorCode)
        assertEquals("invalid", parsePluginInspectEnvelope("""{"ok":true}""").errorCode)
        val err = parsePluginInspectEnvelope("""{"ok":false,"error":{"code":"plugin-manager/invalid-spec","message":"bad spec"}}""")
        assertFalse(err.ok)
        assertEquals("plugin-manager/invalid-spec", err.errorCode)
        assertEquals("bad spec", err.errorMessage)
        assertEquals("该插件包已安装。", pluginInspectProblemLabel("already-installed"))
        assertEquals("该包不是插件包。", pluginInspectProblemLabel("not-a-bundle"))
        assertEquals("无法安装该规格。", pluginInspectProblemLabel("other"))
    }

    @Test
    fun filtersPluginBundlesByVisibility() {
        val outcome = parsePluginBundleListEnvelope("""{"ok":true,"value":[
          {"name":"hidden","listedByDefault":false,"installed":false,"enabled":false},
          {"name":"installed","listedByDefault":false,"installed":true,"enabled":false},
          {"name":"enabled","listedByDefault":false,"installed":false,"enabled":true},
          {"name":"listed","listedByDefault":true,"installed":false,"enabled":false}
        ]}""")
        assertTrue(outcome.ok)
        assertEquals(4, outcome.bundles.size)
        assertEquals(listOf("installed", "enabled", "listed"), filterPluginBundles(outcome.bundles, "").map { it.name })
        assertTrue(isPluginBundleVisible(outcome.bundles[0]).not())
        assertTrue(isPluginBundleVisible(outcome.bundles[1]))
        assertTrue(filterPluginBundles(outcome.bundles, "hidden").isEmpty())
        assertEquals(listOf("installed"), filterPluginBundles(outcome.bundles, "INSTALLED").map { it.name })
        assertEquals(listOf("listed"), filterPluginBundles(outcome.bundles, "listed").map { it.name })
    }
}
