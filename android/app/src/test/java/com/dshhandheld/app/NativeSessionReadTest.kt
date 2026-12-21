package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSessionReadTest {
    @Test
    fun parsesBaselineChangedAndAppliesUnreadRules() {
        val baseline = parseSessionStatusFrame(
            """{"type":"baseline","items":[{"sessionId":"s1","completedTurn":3,"failed":true,"readTurn":1,"manualUnread":false},{"sessionId":"s2","completedTurn":2,"failed":false,"readTurn":2,"manualUnread":true},{"sessionId":""}]}""",
        ) as SessionStatusFrame.Baseline
        assertEquals(2, baseline.items.size)
        assertTrue(baseline.items[0].unread)
        assertTrue(baseline.items[0].failed)
        assertTrue(baseline.items[1].unread)
        assertTrue(baseline.items[1].manualUnread)
        assertFalse(baseline.items[1].failed)

        var states = applySessionStatusFrame(emptyMap(), baseline)
        assertEquals(setOf("s1", "s2"), sessionUnreadIds(states))
        assertEquals(setOf("s1"), sessionUnreadFailedIds(states))

        val changed = parseSessionStatusFrame(
            """{"type":"changed","state":{"sessionId":"s1","completedTurn":3,"failed":true,"readTurn":3,"manualUnread":false}}""",
        ) as SessionStatusFrame.Changed
        assertFalse(changed.state.unread)
        states = applySessionStatusFrame(states, changed)
        assertEquals(setOf("s2"), sessionUnreadIds(states))
        assertEquals(emptySet<String>(), sessionUnreadFailedIds(states))

        // 兼容 value 包裹的帧结构。
        val wrappedBaseline = parseSessionStatusFrame(
            """{"type":"baseline","value":{"items":[{"sessionId":"s3","completedTurn":1,"failed":false,"readTurn":0,"manualUnread":false}]}}""",
        ) as SessionStatusFrame.Baseline
        assertEquals("s3", wrappedBaseline.items[0].sessionId)
        val wrappedChanged = parseSessionStatusFrame(
            """{"type":"changed","value":{"state":{"sessionId":"s3","completedTurn":1,"failed":false,"readTurn":1,"manualUnread":true}}}""",
        ) as SessionStatusFrame.Changed
        assertTrue(wrappedChanged.state.manualUnread)
        assertTrue(wrappedChanged.state.unread)

        assertNull(parseSessionStatusFrame("not-json"))
        assertNull(parseSessionStatusFrame("""{"type":"other"}"""))
        assertNull(parseSessionStatusFrame("""{"type":"changed"}"""))
        assertNull(parseSessionStatusFrame(null))
    }

    @Test
    fun buildsReadUnreadActionsAndMapsMarkErrors() {
        val read = sessionReadActionArgs("s1", "read", 5)
        assertEquals("s1", read.getString("sessionId"))
        assertEquals("read", read.getJSONObject("action").getString("type"))
        assertEquals(5, read.getJSONObject("action").getInt("throughTurn"))

        val unread = sessionReadActionArgs("s1", "unread")
        assertEquals("unread", unread.getJSONObject("action").getString("type"))
        assertFalse(unread.getJSONObject("action").has("throughTurn"))
        assertEquals("标为已读", sessionReadToggleLabel(unread = true))
        assertEquals("标为未读", sessionReadToggleLabel(unread = false))

        assertNull(parseSessionMarkEnvelope("""{"ok":true}"""))
        assertEquals(
            "会话已不存在。",
            parseSessionMarkEnvelope("""{"ok":false,"error":{"code":"session-status/not-found","message":"gone"}}"""),
        )
        assertEquals(
            "未读状态暂不可用，请稍后重试。",
            parseSessionMarkEnvelope("""{"ok":false,"error":{"code":"session-status/unavailable","message":"down"}}"""),
        )
        assertEquals(
            "custom failure",
            parseSessionMarkEnvelope("""{"ok":false,"error":{"code":"other","message":"custom failure"}}"""),
        )
        assertEquals(
            "更新未读状态失败，请稍后重试。",
            parseSessionMarkEnvelope("""{"ok":false,"error":{}}"""),
        )
        assertTrue(parseSessionMarkEnvelope("") != null)
        assertTrue(parseSessionMarkEnvelope(null) != null)
        assertTrue(parseSessionMarkEnvelope("not-json") != null)
    }
}
