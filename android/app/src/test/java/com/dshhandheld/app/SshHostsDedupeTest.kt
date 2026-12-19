package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 重复主机修复：同一 user@host:port 只保留一条，新保存/导入自动合并到已有主机。 */
class SshHostsDedupeTest {
    private fun host(
        id: String,
        host: String = "192.168.0.133",
        user: String = "xsj",
        port: Int = 22,
        name: String = "",
        password: String = "pw",
    ) = SshConfig(id = id, name = name, host = host, user = user, port = port, password = password)

    @Test
    fun endpointKeyNormalizesHostAndRejectsIncomplete() {
        assertEquals("xsj@192.168.0.133:22", hostEndpointKey(host("a", host = " 192.168.0.133 ", user = " xsj ")))
        assertEquals("xsj@mac-studio.local:2222", hostEndpointKey(host("a", host = "MAC-STUDIO.LOCAL", port = 2222)))
        assertNull(hostEndpointKey(host("a", host = "")))
        assertNull(hostEndpointKey(host("a", user = "")))
        assertNull(hostEndpointKey(host("a", port = 0)))
    }

    @Test
    fun dedupeKeepsActiveEntryAndDropsEarlierDuplicate() {
        val active = host("b", name = "当前主机")
        val (out, activeId) = dedupeHosts(listOf(host("a"), active, host("c", host = "192.168.0.135")), "b")
        assertEquals(listOf("b", "c"), out.map { it.id })
        assertEquals("当前主机", out.first().name)
        assertEquals("b", activeId)
    }

    @Test
    fun dedupeWithoutActiveDuplicateKeepsFirstAndFallsBack() {
        val first = host("a", name = "第一条")
        val (out, activeId) = dedupeHosts(listOf(first, host("b"), host("c", host = "192.168.0.135")), "missing")
        assertEquals(listOf("a", "c"), out.map { it.id })
        assertEquals("第一条", out.first().name)
        assertEquals("a", activeId)
        // activeId 不在列表里（旧数据/被删）→ 退到第一条
        val (out2, active2) = dedupeHosts(listOf(host("b"), host("a", host = "192.168.0.135")), "")
        assertEquals("b", active2)
        assertEquals(listOf("b", "a"), out2.map { it.id })
    }

    @Test
    fun dedupeMergesBlankNameFromDuplicateGroup() {
        val (out, _) = dedupeHosts(listOf(host("a", name = ""), host("b", name = "书房电脑")), "")
        assertEquals(1, out.size)
        assertEquals("书房电脑", out.single().name)
    }

    @Test
    fun distinctUsersPortsHostsAndIncompleteEntriesAreKept() {
        val list = listOf(
            host("a"),
            host("b", user = "other"),
            host("c", port = 2222),
            host("d", host = "192.168.0.135"),
            host("e", host = "", user = ""),
            host("f", host = "", user = ""),
        )
        val (out, active) = dedupeHosts(list, "a")
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), out.map { it.id })
        assertEquals("a", active)
    }

    @Test
    fun upsertNewConfigWithExistingEndpointUpdatesExistingHost() {
        val existing = host("old", name = "旧名字", password = "old")
        val incoming = host("", name = "", password = "new")
        val (out, saved) = upsertHosts(listOf(existing), incoming, "generated")
        assertEquals("old", saved.id)
        assertEquals("旧名字", saved.name)
        assertEquals("new", saved.password)
        assertEquals(1, out.size)
        assertEquals("old", out.single().id)
    }

    @Test
    fun upsertNewHostWithNameOverridesAndAppends() {
        val (out, saved) = upsertHosts(listOf(host("a")), host("", host = "192.168.0.135", name = "新电脑"), "generated")
        assertEquals("generated", saved.id)
        assertEquals("新电脑", saved.name)
        assertEquals(listOf("a", "generated"), out.map { it.id })
    }

    @Test
    fun upsertEditingCurrentHostAllowsClearingNameAndDropsOtherDuplicate() {
        val active = host("a", name = "旧名字")
        val duplicate = host("dup", name = "副本")
        val (out, saved) = upsertHosts(listOf(active, duplicate), host("a", name = ""), "unused")
        assertEquals("a", saved.id)
        assertEquals("", saved.name)
        assertEquals(listOf("a"), out.map { it.id })
    }

    @Test
    fun upsertNewIdWithExistingIdReplacesAndDropsEndpointDuplicates() {
        val (out, saved) = upsertHosts(
            listOf(host("a"), host("dup")),
            host("a", name = "改名", password = "new"),
            "unused",
        )
        assertEquals("a", saved.id)
        assertEquals("改名", saved.name)
        assertEquals("new", saved.password)
        assertEquals(1, out.size)
        assertTrue(out.single().id == "a")
    }
}
