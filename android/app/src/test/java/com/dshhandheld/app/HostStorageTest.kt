package com.dshhandheld.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 主机列表事务：不复活、不覆盖损坏密文、失败不落半截、提交失败回滚内存引用。 */
class HostStorageTest {
    private lateinit var codec: FakeCodec
    private lateinit var prefs: FakeSharedPrefs

    @Before
    fun setUp() {
        SecurePrefs.resetForTest()
        codec = FakeCodec()
        SecurePrefs.codec = codec
        prefs = FakeSharedPrefs()
    }

    @After
    fun tearDown() {
        SecurePrefs.resetForTest()
    }

    private fun host(
        id: String = "",
        host: String = "192.168.0.2",
        user: String = "xsj",
        password: String = "pw",
        name: String = "",
    ) = SshConfig(id = id, name = name, host = host, user = user, password = password)

    private fun seed(key: String, plain: String): String {
        val enc = codec.encrypt(plain)!!
        prefs.data[key] = enc
        return enc
    }

    private fun decryptData(key: String): String? = SecurePrefs.getString(prefs, key)

    @Test
    fun `empty list key does not resurrect legacy ssh_json`() {
        val old = host(id = "old", host = "10.0.0.9")
        seed(HostStorage.LEGACY_KEY, old.toJson().toString())
        seed(HostStorage.LIST_KEY, "[]")
        seed(HostStorage.ACTIVE_KEY, "old")
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertFalse(prefs.data.containsKey(HostStorage.LEGACY_KEY))
        assertEquals("", SshHosts.activeId(prefs))
        assertNull(SshConfig.load(prefs))
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertNull(SecurePrefs.storageError)
    }

    @Test
    fun `legacy single config migrates once and keeps id stable`() {
        seed(HostStorage.LEGACY_KEY, """{"sshHost":"10.0.0.2","sshPort":22,"sshUser":"u","password":"p"}""")
        val first = SshHosts.list(prefs)
        assertEquals(1, first.size)
        val migrated = first.single()
        assertEquals("10.0.0.2", migrated.host)
        assertTrue(migrated.id.isNotEmpty())
        assertTrue(prefs.data.containsKey(HostStorage.LIST_KEY))
        assertEquals(migrated.id, SshHosts.activeId(prefs))
        assertTrue(decryptData(HostStorage.LIST_KEY)!!.contains(migrated.id))
        val edits = prefs.editCalls
        assertEquals(first, SshHosts.list(prefs))
        assertEquals(edits, prefs.editCalls)
    }

    @Test
    fun `corrupt list is preserved and every host write is rejected`() {
        val legacyRaw = seed(HostStorage.LEGACY_KEY, host(id = "old").toJson().toString())
        val corrupt = FakeCodec.CORRUPT
        prefs.data[HostStorage.LIST_KEY] = corrupt
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertEquals(corrupt, prefs.data[HostStorage.LIST_KEY])
        assertEquals(legacyRaw, prefs.data[HostStorage.LEGACY_KEY])
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertEquals("", SshHosts.activeId(prefs))
        assertTrue(runCatching { SshHosts.upsert(prefs, host(id = "", host = "1.2.3.4")) }.exceptionOrNull() is SecurePrefsException)
        assertTrue(runCatching { SshHosts.remove(prefs, "old") }.exceptionOrNull() is SecurePrefsException)
        assertTrue(runCatching { SshHosts.setActive(prefs, "old") }.exceptionOrNull() is SecurePrefsException)
        assertTrue(runCatching { SshHosts.save(prefs, emptyList(), "") }.exceptionOrNull() is SecurePrefsException)
        assertEquals(corrupt, prefs.data[HostStorage.LIST_KEY])
        assertEquals(legacyRaw, prefs.data[HostStorage.LEGACY_KEY])
    }

    @Test
    fun `corrupt legacy is not migrated or overwritten`() {
        val corrupt = FakeCodec.CORRUPT
        prefs.data[HostStorage.LEGACY_KEY] = corrupt
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertEquals(corrupt, prefs.data[HostStorage.LEGACY_KEY])
        assertFalse(prefs.data.containsKey(HostStorage.LIST_KEY))
        assertFalse(prefs.data.containsKey(HostStorage.ACTIVE_KEY))
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertTrue(runCatching { SshHosts.upsert(prefs, host(id = "", host = "1.2.3.4")) }.exceptionOrNull() is SecurePrefsException)
        assertEquals(corrupt, prefs.data[HostStorage.LEGACY_KEY])
        assertFalse(prefs.data.containsKey(HostStorage.LIST_KEY))
    }

    @Test
    fun `list with a malformed element is treated as corrupt and never rewritten`() {
        val badJson = """[{"id":"a","sshHost":"1.1.1.1","sshUser":"u"}, "坏元素"]"""
        val stored = seed(HostStorage.LIST_KEY, badJson)
        seed(HostStorage.ACTIVE_KEY, "a")
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertEquals(stored, prefs.data[HostStorage.LIST_KEY])
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertTrue(runCatching { SshHosts.upsert(prefs, host(id = "", host = "1.2.3.4")) }.exceptionOrNull() is SecurePrefsException)
        assertEquals(stored, prefs.data[HostStorage.LIST_KEY])
    }

    @Test
    fun `list with invalid JSON is preserved and rejected`() {
        val stored = seed(HostStorage.LIST_KEY, "不是 JSON")
        seed(HostStorage.ACTIVE_KEY, "a")
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertEquals(stored, prefs.data[HostStorage.LIST_KEY])
        assertTrue(runCatching { SshHosts.upsert(prefs, host(id = "", host = "1.2.3.4")) }.exceptionOrNull() is SecurePrefsException)
    }

    @Test
    fun `deleting the last host clears legacy and never resurrects`() {
        val saved = SshHosts.upsert(prefs, host(id = "", host = "1.1.1.1"))
        assertNotNull(SshConfig.load(prefs))
        SshHosts.remove(prefs, saved.id)
        assertTrue(SshHosts.list(prefs).isEmpty())
        assertFalse(prefs.data.containsKey(HostStorage.LEGACY_KEY))
        assertEquals("", SshHosts.activeId(prefs))
        assertNull(SshConfig.load(prefs))
        assertTrue(SshHosts.list(prefs).isEmpty())
    }

    @Test
    fun `dedupe normalization rewrites list active and legacy atomically`() {
        val duplicates = listOf(host(id = "a", password = "pa"), host(id = "b", password = "pb"))
        seed(HostStorage.LIST_KEY, SshHosts.encodeList(duplicates))
        seed(HostStorage.ACTIVE_KEY, "b")
        val list = SshHosts.list(prefs)
        assertEquals(listOf("b"), list.map { it.id })
        assertEquals("b", SshHosts.activeId(prefs))
        assertEquals(list, SshHosts.parseList(decryptData(HostStorage.LIST_KEY)))
        assertEquals("b", SshConfig.load(prefs)?.id)
    }

    @Test
    fun `missing active falls back to first host and normalizes on list`() {
        val hosts = listOf(host(id = "a", host = "1.1.1.1"), host(id = "b", host = "2.2.2.2"))
        seed(HostStorage.LIST_KEY, SshHosts.encodeList(hosts))
        assertEquals("a", SshHosts.activeId(prefs))
        assertEquals(0, prefs.editCalls)
        assertEquals(listOf("a", "b"), SshHosts.list(prefs).map { it.id })
        assertEquals("a", SshHosts.activeId(prefs))
        assertTrue(prefs.data.containsKey(HostStorage.ACTIVE_KEY))
        assertEquals("a", SshConfig.load(prefs)?.id)
    }

    @Test
    fun `normalization write failure does not crash or overwrite`() {
        val duplicates = listOf(host(id = "a", host = "1.1.1.1"), host(id = "b", host = "1.1.1.1"))
        val stored = seed(HostStorage.LIST_KEY, SshHosts.encodeList(duplicates))
        val active = seed(HostStorage.ACTIVE_KEY, "b")
        codec.failEncrypt = true
        val list = SshHosts.list(prefs)
        assertEquals(listOf("b"), list.map { it.id })
        assertEquals(stored, prefs.data[HostStorage.LIST_KEY])
        assertEquals(active, prefs.data[HostStorage.ACTIVE_KEY])
        assertEquals(0, prefs.editCalls)
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
    }

    @Test
    fun `write failures throw and keep old data both on encrypt and commit failure`() {
        val first = SshHosts.upsert(prefs, host(id = "", host = "1.1.1.1"))
        val snapshot = HashMap(prefs.data)
        val edits = prefs.editCalls
        codec.failEncrypt = true
        val encryptError = runCatching { SshHosts.upsert(prefs, host(id = "", host = "2.2.2.2")) }.exceptionOrNull()
        assertTrue(encryptError is SecurePrefsException)
        assertEquals(snapshot, prefs.data)
        assertEquals(edits, prefs.editCalls)
        codec.failEncrypt = false
        prefs.failCommit = true
        val commitError = runCatching { SshHosts.remove(prefs, first.id) }.exceptionOrNull()
        assertTrue(commitError is SecurePrefsException)
        // commit 返回 false 时内存可能已改，必须已回滚，否则私钥引用/hosts() 会与磁盘不一致。
        assertEquals(snapshot, prefs.data)
        prefs.failCommit = false
        assertEquals(listOf(first.id), SshHosts.list(prefs).map { it.id })
        assertEquals(first.id, SshConfig.load(prefs)?.id)
    }

    @Test
    fun `corrupt active pointer rejects writes and is not overwritten`() {
        val hosts = listOf(host(id = "a", host = "1.1.1.1"))
        seed(HostStorage.LIST_KEY, SshHosts.encodeList(hosts))
        val corrupt = FakeCodec.CORRUPT
        prefs.data[HostStorage.ACTIVE_KEY] = corrupt
        assertEquals(listOf("a"), SshHosts.list(prefs).map { it.id })
        assertEquals(corrupt, prefs.data[HostStorage.ACTIVE_KEY])
        assertTrue(SecurePrefs.storageError?.contains("安全存储") == true)
        assertTrue(runCatching { SshHosts.upsert(prefs, host(id = "", host = "2.2.2.2")) }.exceptionOrNull() is SecurePrefsException)
        assertTrue(runCatching { SshHosts.setActive(prefs, "a") }.exceptionOrNull() is SecurePrefsException)
        assertEquals(corrupt, prefs.data[HostStorage.ACTIVE_KEY])
    }

    @Test
    fun `setActive missing id falls back to first host`() {
        val a = SshHosts.upsert(prefs, host(id = "", host = "1.1.1.1"))
        val b = SshHosts.upsert(prefs, host(id = "", host = "2.2.2.2"))
        assertEquals(b.id, SshHosts.activeId(prefs))
        SshHosts.setActive(prefs, "missing")
        assertEquals(a.id, SshHosts.activeId(prefs))
        assertEquals(a.id, SshConfig.load(prefs)?.id)
    }

    @Test
    fun `upsert same endpoint updates existing host`() {
        val first = SshHosts.upsert(prefs, host(id = "", host = "1.1.1.1", password = "p1"))
        val second = SshHosts.upsert(prefs, host(id = "", host = "1.1.1.1", password = "p2"))
        assertEquals(first.id, second.id)
        val list = SshHosts.list(prefs)
        assertEquals(1, list.size)
        assertEquals("p2", list.single().password)
    }
}
