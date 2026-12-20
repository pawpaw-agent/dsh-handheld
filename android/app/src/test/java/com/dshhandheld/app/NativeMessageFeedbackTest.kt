package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeMessageFeedbackTest {
    @Test
    fun parsesServiceAndWrappedListResponses() {
        val service = """{"ok":true,"value":{"items":[{"messageId":"m1","rating":"positive","version":"v1","note":"good","category":"task-result"}]}}"""
        val first = parseMessageFeedbackList(service)!!.single()
        assertEquals("m1", first.messageId)
        assertEquals("positive", first.rating)
        assertEquals("v1", first.version)
        assertEquals("good", first.note)
        assertEquals("task-result", first.category)

        val wrapped = """{"ok":true,"value":{"ok":true,"value":{"items":[{"messageId":"m2","rating":"negative","version":"v2"},{"messageId":"bad","rating":"meh","version":"v3"}]}}}"""
        val second = parseMessageFeedbackList(wrapped)!!
        assertEquals(1, second.size)
        assertEquals("m2", second.single().messageId)
        assertNull(second.single().note)

        assertNull(parseMessageFeedbackList("""{"ok":false,"error":{"code":"session/not-found"}}"""))
        assertNull(parseMessageFeedbackList("not-json"))
        assertTrue(parseMessageFeedbackList("""{"ok":true,"value":{"items":[]}}""")!!.isEmpty())
    }

    @Test
    fun parsesPutSuccessConflictAndFailures() {
        val ok = parseMessageFeedbackPut("""{"ok":true,"value":{"messageId":"m1","rating":"negative","version":"v9","note":"n","category":"other"}}""")
        assertTrue(ok.ok)
        assertEquals("negative", ok.item?.rating)
        assertEquals("v9", ok.item?.version)

        val conflict = parseMessageFeedbackPut("""{"ok":false,"error":{"code":"version-conflict","current":{"messageId":"m1","rating":"positive","version":"v10","note":"x"}}}""")
        assertFalse(conflict.ok)
        assertEquals("version-conflict", conflict.errorCode)
        assertEquals("v10", conflict.current?.version)
        assertEquals("x", conflict.current?.note)

        val tooLarge = parseMessageFeedbackPut("""{"ok":false,"error":{"code":"note-too-large","maxBytes":8192,"actualBytes":9000}}""")
        assertFalse(tooLarge.ok)
        assertEquals("note-too-large", tooLarge.errorCode)
        assertNull(tooLarge.current)

        val notFound = parseMessageFeedbackPut("""{"ok":false,"error":{"code":"target-not-found","sessionId":"s1","messageId":"m1"}}""")
        assertEquals("target-not-found", notFound.errorCode)

        val invalid = parseMessageFeedbackPut("""{"ok":true,"value":{"messageId":"m1","rating":"weird","version":"v1"}}""")
        assertFalse(invalid.ok)
        assertEquals("invalid", invalid.errorCode)
        assertEquals("invalid", parseMessageFeedbackPut("not-json").errorCode)
    }

    @Test
    fun parsesDeleteAndMapsErrorCopy() {
        val deleted = parseMessageFeedbackDelete("""{"ok":true,"value":{"absent":true}}""")
        assertTrue(deleted.ok)
        val conflict = parseMessageFeedbackDelete("""{"ok":false,"error":{"code":"version-conflict","current":null}}""")
        assertFalse(conflict.ok)
        assertEquals("version-conflict", conflict.errorCode)
        assertNull(conflict.current)

        assertEquals("这条反馈已在别处改动，已显示最新状态", feedbackErrorMessage("version-conflict"))
        assertEquals("描述太长，请缩短后再提交", feedbackErrorMessage("note-too-large"))
        assertEquals("反馈详情不能只有空白", feedbackErrorMessage("note-blank"))
        assertEquals("这条消息已不可用于反馈", feedbackErrorMessage("target-not-found"))
        assertEquals("反馈保存失败", feedbackErrorMessage("note-too-large "))
        assertEquals("反馈保存失败", feedbackErrorMessage(null))
    }

    @Test
    fun parsesSessionFeedbackRecordAndNotFound() {
        assertTrue(parseSessionFeedbackRecord("""{"ok":true,"value":{"recorded":true}}""").ok)
        assertTrue(parseSessionFeedbackRecord("""{"ok":true,"value":{"ok":true,"value":{"recorded":true}}}""").ok)
        val notFound = parseSessionFeedbackRecord("""{"ok":false,"error":{"code":"session-not-found","sessionId":"s1"}}""")
        assertFalse(notFound.ok)
        assertEquals("session-not-found", notFound.errorCode)
        assertNull(notFound.current)
        assertEquals("会话已不可用，无法记录反馈", feedbackErrorMessage("session-not-found"))
        assertEquals("invalid", parseSessionFeedbackRecord("not-json").errorCode)
    }
}
