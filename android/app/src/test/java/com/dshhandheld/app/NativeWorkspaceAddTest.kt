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

    @Test
    fun parsesWorkspaceMutationEnvelopeForRenameAndDelete() {
        assertTrue(parseWorkspaceMutationEnvelope("""{"ok":true,"value":{"workspace":{"workspaceId":"ws-1"}}}""").ok)
        assertTrue(parseWorkspaceMutationEnvelope("""{"ok":true,"value":{"deleted":true}}""").ok)
        val notFound = parseWorkspaceMutationEnvelope("""{"ok":false,"error":{"code":"workspace/not-found","message":"Workspace \"x\" not found"}}""")
        assertFalse(notFound.ok)
        assertEquals("workspace/not-found", notFound.errorCode)
        assertEquals("Workspace \"x\" not found", notFound.errorMessage)
        val conflict = parseWorkspaceMutationEnvelope("""{"ok":false,"error":{"code":"workspace/name-conflict","message":"Workspace name 'x' is already in use"}}""")
        assertEquals("workspace/name-conflict", conflict.errorCode)
        assertFalse(parseWorkspaceMutationEnvelope("oops").ok)
        assertFalse(parseWorkspaceMutationEnvelope(null).ok)
    }

    @Test
    fun mapsWorkspaceMutationErrorsToChineseCopy() {
        assertEquals("工作区不存在或已删除，请刷新后重试。", workspaceMutationErrorMessage("workspace/not-found", null))
        assertEquals("工作区名称已存在，请换一个名称。", workspaceMutationErrorMessage("workspace/name-conflict", null))
        assertEquals("工作区名称不能为空。", workspaceMutationErrorMessage("gateway/bad-request", null))
        assertEquals("操作失败：Host offline", workspaceMutationErrorMessage("gateway/internal", "Host offline"))
        assertEquals("操作失败，请稍后重试。", workspaceMutationErrorMessage(null, null))
    }

    @Test
    fun parsesArchiveAllEnvelopeForSuccessEmptyAndErrors() {
        val archived = parseWorkspaceArchiveAllEnvelope(
            """{"ok":true,"value":{"archivedSessionIds":["s1","s2"],"newlyArchivedSessionIds":["s1","s2"]}}""",
        )
        assertTrue(archived.ok)
        assertEquals(2, archived.newlyArchived)

        val empty = parseWorkspaceArchiveAllEnvelope(
            """{"ok":true,"value":{"archivedSessionIds":["s1","s2"],"newlyArchivedSessionIds":[]}}""",
        )
        assertTrue(empty.ok)
        assertEquals(0, empty.newlyArchived)

        val missing = parseWorkspaceArchiveAllEnvelope("""{"ok":true,"value":{"archivedSessionIds":[]}}""")
        assertFalse(missing.ok)
        assertEquals("invalid", missing.errorCode)

        val active = parseWorkspaceArchiveAllEnvelope(
            """{"ok":false,"error":{"code":"workspace/sessions-active","message":"workspace has active sessions","details":{"workspaceId":"ws-1","sessions":[]}}}""",
        )
        assertFalse(active.ok)
        assertEquals("workspace/sessions-active", active.errorCode)
        assertFalse(parseWorkspaceArchiveAllEnvelope("nope").ok)
    }

    @Test
    fun mapsArchiveAllErrorsToChineseCopy() {
        assertTrue(
            workspaceArchiveAllErrorMessage("workspace/sessions-active", null)
                .contains("仍有运行中的工作"),
        )
        assertEquals("工作区不存在或已删除，请刷新后重试。", workspaceArchiveAllErrorMessage("workspace/not-found", null))
        assertEquals("工作区参数无效，请刷新后重试。", workspaceArchiveAllErrorMessage("gateway/bad-request", null))
        assertEquals("归档全部会话失败：Host offline", workspaceArchiveAllErrorMessage("gateway/internal", "Host offline"))
        assertEquals("归档全部会话失败，请稍后重试。", workspaceArchiveAllErrorMessage(null, null))
    }
}
