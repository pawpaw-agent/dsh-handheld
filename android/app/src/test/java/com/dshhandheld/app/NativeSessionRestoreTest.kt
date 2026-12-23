package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeSessionRestoreTest {
    private fun session(id: String, title: String = id, origin: String = "user") = NativeSessionItem(
        sessionId = id, title = title, cwd = "/tmp", running = false, blank = false, updatedAt = 1L, origin = origin,
    )

    @Test
    fun restoresLastSessionUnlessBlockedOrMissing() {
        val sessions = listOf(session("s1", "第一个"), session("s2", "第二个", origin = "subagent"))
        assertEquals(sessions[0], restoredLastSession("s1", sessions, emptySet(), blocked = false))
        assertEquals(sessions[1], restoredLastSession(" s2 ", sessions, emptySet(), blocked = false))
        assertNull(restoredLastSession("", sessions, emptySet(), blocked = false))
        assertNull(restoredLastSession("   ", sessions, emptySet(), blocked = false))
        assertNull(restoredLastSession("s1", sessions, setOf("s1"), blocked = false))
        assertNull(restoredLastSession("missing", sessions, emptySet(), blocked = false))
        assertNull(restoredLastSession("s1", sessions, emptySet(), blocked = true))
        assertEquals(sessions[1], restoredLastSession("s2", sessions, setOf("s1"), blocked = false))
    }
}
