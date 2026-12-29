package com.dshhandheld.app

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HostCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val prefs = FakeSharedPrefs()
    private lateinit var catalog: HostCatalog
    private val draft = HostDraft(host = "pc", user = "dev", password = "synthetic-password")

    @Before fun setUp() {
        SecurePrefs.resetForTest()
        SecurePrefs.codec = FakeCodec()
        catalog = HostCatalog(prefs, tmp.root)
    }

    @After fun tearDown() = SecurePrefs.resetForTest()

    @Test fun renameDoesNotRevokeButChangingCredentialDoes() {
        val saved = catalog.save(draft).active!!
        val renamed = catalog.save(draft.copy(name = "PC", host = "pc", password = ""))
        assertEquals(saved.id, renamed.active?.id)
        assertEquals(draft.password, catalog.active()?.password)
        assertFalse(renamed.activeChanged)
        assertTrue(catalog.save(draft.copy(password = "new")).activeChanged)
        assertEquals(1, catalog.pageState().getJSONArray("hosts").length())
    }

    @Test fun pageReceivesOnlyPresenceFlagsAndActiveHost() {
        catalog.save(draft)
        val file = KeyFiles.importKey(tmp.root, "demo".byteInputStream())
        val key = draft.copy(host = "other", authType = "key", keyPath = file.path, keyPass = "synthetic-passphrase")
        val second = catalog.save(key).active!!
        val page = catalog.pageState()
        assertEquals(second.id, page.getString("activeId"))
        val hosts = page.getJSONArray("hosts")
        assertTrue(hosts.getJSONObject(0).getBoolean("hasPassword"))
        assertFalse(hosts.getJSONObject(0).getBoolean("active"))
        assertTrue(hosts.getJSONObject(1).getBoolean("hasKeyPass"))
        assertTrue(hosts.getJSONObject(1).getBoolean("active"))
        assertFalse(page.toString().contains(draft.password))
        assertFalse(page.toString().contains(key.keyPass))
    }

    @Test fun sharedKeySurvivesRollbackAndIsRemovedAfterLastCommittedDelete() {
        val file = KeyFiles.importKey(tmp.root, "demo".byteInputStream())
        val key = draft.copy(authType = "key", keyPath = file.path)
        val a = catalog.save(key).active!!
        val b = catalog.save(key.copy(host = "second")).active!!
        assertFalse(catalog.delete(a.id).activeChanged)
        assertTrue(file.exists())
        prefs.failCommit = true
        assertThrows(SecurePrefsException::class.java) { catalog.delete(b.id) }
        assertTrue(file.exists())
        assertEquals(b.id, catalog.active()?.id)
        prefs.failCommit = false
        assertTrue(catalog.delete(b.id).activeChanged)
        assertFalse(file.exists())
        assertNull(catalog.active())
    }

    @Test fun mergingDuplicateEndpointsReleasesDisplacedKey() {
        val file = KeyFiles.importKey(tmp.root, "demo".byteInputStream())
        catalog.save(draft.copy(authType = "key", keyPath = file.path))
        val other = catalog.save(draft.copy(host = "second")).active!!
        val merged = catalog.save(draft.copy(id = other.id))
        assertTrue(merged.activeChanged)
        assertEquals(other.id, merged.hosts.single().id)
        assertFalse(file.exists())
    }

    @Test fun unmanagedKeyIsRejectedBeforeWrite() {
        val before = prefs.commitCalls
        assertThrows(IllegalArgumentException::class.java) {
            catalog.save(draft.copy(authType = "key", keyPath = tmp.newFile().path))
        }
        assertEquals(before, prefs.commitCalls)
        assertNull(catalog.active())
    }
}
