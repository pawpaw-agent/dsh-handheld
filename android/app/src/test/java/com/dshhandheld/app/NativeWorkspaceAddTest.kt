package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeWorkspaceAddTest {
    @Test
    fun parsesCreateEnvelopeForCreatedExistingAndErrors() {
        val created = parseWorkspaceCreateEnvelope(
            """{"ok":true,"value":{"workspace":{"workspaceId":"ws-1","path":"/work/a","title":"a","sessionIds":[]},"created":true}}""",
        )
        assertTrue(created.ok)
        assertTrue(created.created)

        val existing = parseWorkspaceCreateEnvelope(
            """{"ok":true,"value":{"workspace":{"workspaceId":"ws-2","path":"/work/b","title":"b"},"created":false}}""",
        )
        assertTrue(existing.ok)
        assertFalse(existing.created)

        val invalid = parseWorkspaceCreateEnvelope(
            """{"ok":false,"error":{"code":"workspace/invalid-path","message":"cannot create a Workspace at \"/nope\": ENOENT","details":{"path":"/nope"}}}""",
        )
        assertFalse(invalid.ok)
        assertEquals("workspace/invalid-path", invalid.errorCode)
        assertTrue(invalid.errorMessage!!.contains("ENOENT"))

        val missing = parseWorkspaceCreateEnvelope("""{"ok":true,"value":{"created":true}}""")
        assertFalse(missing.ok)
        assertEquals("invalid", missing.errorCode)
        assertFalse(parseWorkspaceCreateEnvelope("not-json").ok)
        assertFalse(parseWorkspaceCreateEnvelope(null).ok)
    }

    @Test
    fun mapsWorkspaceAddErrorsToChineseCopy() {
        assertEquals(
            "无法添加工作区：路径不存在或不是目录。请填写 Host 上已存在的目录绝对路径。",
            workspaceAddErrorMessage("workspace/invalid-path", "ignored detail"),
        )
        assertEquals("请输入有效的 Host 目录路径。", workspaceAddErrorMessage("gateway/bad-request", null))
        assertEquals("工作区不可用，请刷新后重试。", workspaceAddErrorMessage("workspace/not-found", null))
        assertEquals("添加工作区失败：Host offline", workspaceAddErrorMessage("gateway/internal", "Host offline"))
        assertEquals("添加工作区失败，请稍后重试。", workspaceAddErrorMessage(null, null))
    }
}
