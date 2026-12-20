package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 会话列表事件 reducer：对齐 Web api-session-controller，保证手机与 web 的会话状态同步。 */
class NativeSessionSyncTest {
    private fun summary(
        id: String,
        running: Boolean = false,
        blank: Boolean = false,
        updatedAt: Long = 100L,
        origin: String = "user",
    ): JSONObject = JSONObject()
        .put("sessionId", id)
        .put("running", running)
        .put("blank", blank)
        .put("updatedAt", updatedAt)
        .put("origin", origin)
        .put("cwd", "/tmp/ws")
        .put(
            "projections",
            JSONObject().put(
                "values",
                JSONObject()
                    .put("title", "标题-$id")
                    .put("workingDirectory", "/tmp/ws")
                    .put(
                        "modelSelection",
                        JSONObject().put("next", JSONObject().put("provider", "deepseek").put("model", "m").put("reasoningEffort", "high")),
                    )
                    .put("permissions", JSONObject().put("currentValue", "workspace-write"))
                    .put("agentPreset", "ptc"),
            ),
        )

    private fun session(id: String, running: Boolean = false, blank: Boolean = false, updatedAt: Long = 100L, origin: String = "user"): NativeSessionItem =
        parseSessionSummary(summary(id, running, blank, updatedAt, origin))!!

    @Test
    fun parsesSummaryForListAndAddedEvents() {
        val s = session("s1", running = true, blank = false, updatedAt = 555L)
        assertEquals("标题-s1", s.title)
        assertEquals("deepseek", s.modelProvider)
        assertEquals("m", s.model)
        assertEquals("high", s.reasoningEffort)
        assertEquals("workspace-write", s.permission)
        assertEquals("ptc", s.agentPreset)
        assertTrue(s.running)
    }

    @Test
    fun statusEventUpdatesRunningAndClearsBlank() {
        val before = listOf(session("s1", running = false, blank = true), session("s2", running = true))
        val after = applySessionListEvent(before, "api-session/status", JSONArray().put("s1").put(true))
        assertTrue(after.first { it.sessionId == "s1" }.running)
        assertFalse(after.first { it.sessionId == "s1" }.blank)
        assertTrue(after.first { it.sessionId == "s2" }.running)

        val ended = applySessionListEvent(after, "api-session/status", JSONArray().put("s1").put(false))
        assertFalse(ended.first { it.sessionId == "s1" }.running)
    }

    @Test
    fun activityEventUpdatesTimeAndReorder() {
        val list = listOf(session("a", updatedAt = 100L), session("b", updatedAt = 200L))
        val next = applySessionListEvent(list, "api-session/activity", JSONArray().put("a").put(300L))
        assertEquals(listOf("a", "b"), next.map { it.sessionId })
        assertEquals(300L, next.first().updatedAt)
    }

    @Test
    fun addedEventInsertsOrReplacesAndIgnoresSubagent() {
        val list = listOf(session("old", updatedAt = 100L))
        val added = applySessionListEvent(list, "api-session/added", JSONArray().put(summary("new", updatedAt = 300L)))
        assertEquals(listOf("new", "old"), added.map { it.sessionId })
        val updated = applySessionListEvent(added, "api-session/added", JSONArray().put(summary("new", running = true, updatedAt = 400L)))
        assertEquals(2, updated.size)
        assertTrue(updated.first { it.sessionId == "new" }.running)
        assertEquals("new", updated.first().sessionId)
        val sub = applySessionListEvent(list, "api-session/added", JSONArray().put(summary("sub", origin = "subagent")))
        assertEquals(list, sub)
    }

    @Test
    fun removedEventFiltersSessionAndMalformedArgsAreNoop() {
        val list = listOf(session("a"), session("b"))
        val next = applySessionListEvent(list, "api-session/removed", JSONArray().put("a"))
        assertEquals(listOf("b"), next.map { it.sessionId })
        assertEquals(list, applySessionListEvent(list, "api-session/status", null))
        assertEquals(list, applySessionListEvent(list, "api-session/status", JSONArray().put("a")))
        assertEquals(list, applySessionListEvent(list, "api-session/added", JSONArray().put(JSONObject())))
    }
}
