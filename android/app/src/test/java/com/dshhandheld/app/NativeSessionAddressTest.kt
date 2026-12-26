package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSessionAddressTest {
    @Test
    fun buildsDurableAddressesForSubagent() {
        val root = sessionAddressJson(" root ", null)
        assertEquals("session", root.getString("kind"))
        assertEquals("root", root.getString("sessionId"))

        val child = sessionAddressJson(" child ", " parent ")
        assertEquals("subagent", child.getString("kind"))
        assertEquals("parent", child.getString("parentSessionId"))
        assertEquals("child", child.getString("childSessionId"))
        assertEquals("unknown", child.getString("mode"))

        val follow = JSONObject(sessionFollowArgsJson("child", "parent", activate = false)).getJSONObject("request")
        assertEquals("subagent", follow.getJSONObject("address").getString("kind"))
        assertFalse(follow.getBoolean("activate"))
        assertTrue(follow.getBoolean("assistantStream"))

        val events = JSONObject(sessionEventsArgsJson("child", "parent", beforeSeq = 42L, maxMessages = 30)).getJSONObject("request")
        assertEquals("child", events.getJSONObject("address").getString("childSessionId"))
        assertEquals(42L, events.getLong("beforeSeq"))
        assertEquals(30, events.getInt("maxMessages"))
    }

    @Test
    fun subagentPromptArgsValidateDeliveryAndContent() {
        val text = subagentPromptArgsJson("child", """[{"type":"text","text":"继续"}]""", "queue", "rid-1")
        val request = JSONObject(text).getJSONObject("request")
        assertEquals("rid-1", request.getString("requestId"))
        assertEquals("child", request.getString("childSessionId"))
        assertEquals("queue", request.getString("delivery"))
        assertEquals("继续", request.getJSONArray("content").getJSONObject(0).getString("text"))

        val imageText = subagentPromptArgsJson(
            "child",
            """[{"type":"text","text":"看图"},{"type":"image","mediaType":"image/png","data":"AA==","name":"a.png"}]""",
            "steer",
            "rid-2",
        )
        assertEquals(2, JSONObject(imageText).getJSONObject("request").getJSONArray("content").length())

        val badMode = runCatching { subagentPromptArgsJson("child", """[{"type":"text","text":"x"}]""", "ask", "rid") }.exceptionOrNull()
        assertTrue(badMode is IllegalArgumentException)
        val filePart = runCatching { subagentPromptArgsJson("child", """[{"type":"file","receiptId":"f1"}]""", "queue", "rid") }.exceptionOrNull()
        assertTrue(filePart is IllegalArgumentException)
        val blankText = runCatching { subagentPromptArgsJson("child", """[{"type":"text","text":"   "}]""", "queue", "rid") }.exceptionOrNull()
        assertTrue(blankText is IllegalArgumentException)
        val empty = runCatching { subagentPromptArgsJson("child", "[]", "queue", "rid") }.exceptionOrNull()
        assertTrue(empty is IllegalArgumentException)
        val invalidJson = runCatching { subagentPromptArgsJson("child", "not-json", "queue", "rid") }.exceptionOrNull()
        assertTrue(invalidJson is IllegalArgumentException)
        assertEquals("child", JSONObject(subagentInterruptArgsJson(" child ")).getString("childSessionId"))
        val model = JSONObject(subagentSelectModelArgsJson(" child ", " prov ", " model ", "high")).getJSONObject("request")
        assertEquals("child", model.getString("childSessionId"))
        assertEquals("prov", model.getString("provider"))
        assertEquals("model", model.getString("model"))
        assertEquals("high", model.getString("reasoningEffort"))
        val noEffort = JSONObject(subagentSelectModelArgsJson("child", "prov", "model", "  ")).getJSONObject("request")
        assertFalse(noEffort.has("reasoningEffort"))
    }
}
