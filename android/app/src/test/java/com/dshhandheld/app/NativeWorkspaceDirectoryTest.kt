package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeWorkspaceDirectoryTest {
    @Test
    fun parsesDirectoryListingWithCrumbsEntriesHiddenAndTruncated() {
        val raw = """{"ok":true,"value":{"path":"/tmp/ws","home":"/home/u","crumbs":[{"name":"/","path":"/","hidden":false},{"name":"tmp","path":"/tmp","hidden":false},{"name":"ws","path":"/tmp/ws","hidden":false}],"entries":[{"name":".git","path":"/tmp/ws/.git","hidden":true},{"name":"src","path":"/tmp/ws/src","hidden":false},{"name":"","path":"/bad"}],"truncated":true}}"""
        val listing = parseDirectoryListingEnvelope(raw).listing!!
        assertEquals("/tmp/ws", listing.path)
        assertEquals("/home/u", listing.home)
        assertEquals(listOf("tmp", "ws"), listing.crumbs.drop(1).map { it.name })
        assertEquals(2, listing.entries.size)
        assertTrue(listing.entries[0].hidden)
        assertEquals("/tmp/ws/src", listing.entries[1].path)
        assertTrue(listing.truncated)
    }

    @Test
    fun reportsListingAndCreateFailures() {
        val unreadable = parseDirectoryListingEnvelope("""{"ok":false,"error":{"code":"directory-picker/unreadable","message":"ENOENT"}}""")
        assertFalse(unreadable.ok)
        assertEquals("directory-picker/unreadable", unreadable.errorCode)
        assertNull(unreadable.listing)
        assertFalse(parseDirectoryListingEnvelope("""{"ok":true,"value":{}}""").ok)
        assertFalse(parseDirectoryListingEnvelope("bad").ok)

        val created = parseDirectoryCreateEnvelope("""{"ok":true,"value":"/tmp/ws/newdir"}""")
        assertTrue(created.ok)
        assertEquals("/tmp/ws/newdir", created.path)
        val exists = parseDirectoryCreateEnvelope("""{"ok":false,"error":{"code":"directory-picker/exists","message":"already exists"}}""")
        assertFalse(exists.ok)
        assertEquals("directory-picker/exists", exists.errorCode)
        assertFalse(parseDirectoryCreateEnvelope("""{"ok":true,"value":"  "}""").ok)
        assertFalse(parseDirectoryCreateEnvelope("bad").ok)
    }

    @Test
    fun mapsDirectoryErrorsToChineseCopy() {
        assertEquals("无法读取该目录（可能不存在或没有访问权限）。", directoryPickerErrorMessage("directory-picker/unreadable", null))
        assertEquals("无法读取该目录（可能不存在或没有访问权限）。", directoryPickerErrorMessage("directory-unreadable", null))
        assertEquals("同名文件夹已存在，请换一个名称。", directoryPickerErrorMessage("directory-picker/exists", null))
        assertEquals("无法创建文件夹，请检查 Host 权限。", directoryPickerErrorMessage("directory-picker/create-failed", null))
        assertEquals("文件夹名称不能为空，也不能包含路径分隔符。", directoryPickerErrorMessage("gateway/bad-request", null))
        assertEquals("目录操作失败：Host offline", directoryPickerErrorMessage("gateway/internal", "Host offline"))
        assertEquals("目录操作失败，请稍后重试。", directoryPickerErrorMessage(null, null))
    }

    @Test
    fun normalizesDirectoryPickerInitialPath() {
        assertEquals("/tmp/project", hostDirectoryPickerInitialPath(" /tmp/project "))
        assertNull(hostDirectoryPickerInitialPath("relative/path"))
        assertNull(hostDirectoryPickerInitialPath("   "))
        assertNull(hostDirectoryPickerInitialPath(null))
    }
}
