package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSharedDraftTest {
    @Test
    fun resolvesShareAndProcessTextActions() {
        assertTrue(isSharedDraftAction("android.intent.action.SEND"))
        assertTrue(isSharedDraftAction("android.intent.action.PROCESS_TEXT"))
        assertFalse(isSharedDraftAction("android.intent.action.VIEW"))
        assertFalse(isSharedDraftAction(null))
        assertEquals("共享文本", sharedDraftText("android.intent.action.SEND", " 共享文本 ", "处理文本"))
        assertEquals("处理文本", sharedDraftText("android.intent.action.PROCESS_TEXT", "共享文本", " 处理文本 "))
        assertEquals("", sharedDraftText("android.intent.action.PROCESS_TEXT", "共享文本", null))
        assertEquals("", sharedDraftText("android.intent.action.SEND", null, "处理文本"))
    }
}
