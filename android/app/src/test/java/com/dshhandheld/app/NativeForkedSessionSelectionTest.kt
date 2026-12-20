package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeForkedSessionSelectionTest {
    private fun item(id: String) = NativeSessionItem(
        sessionId = id,
        title = "t-" + id,
        cwd = "/work",
        running = false,
        blank = false,
        updatedAt = 0L,
    )

    @Test
    fun findsChildInLatestSessionListAndIgnoresBlankOrMissing() {
        val sessions = listOf(item("parent-1"), item("child-2"))
        assertEquals("child-2", findForkedSession(sessions, "child-2")?.sessionId)
        assertNull(findForkedSession(sessions, "not-yet-listed"))
        assertNull(findForkedSession(sessions, ""))
        assertNull(findForkedSession(emptyList(), "child-2"))
    }
}
