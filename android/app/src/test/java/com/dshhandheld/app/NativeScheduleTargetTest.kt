package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeScheduleTargetTest {
    @Test
    fun buildsTargetPayloadWithOptionalCwdAndPreset() {
        val create = scheduleTargetPayload("new_once", "", "  /home/user/project  ", " ptc ")
        assertEquals("new_once", create.getString("kind"))
        val targetCreate = create.getJSONObject("create")
        assertEquals("/home/user/project", targetCreate.getString("cwd"))
        assertEquals("ptc", targetCreate.getString("agentPreset"))
        assertFalse(create.has("sessionId"))

        val blank = scheduleTargetPayload("new", "", " ", "")
        assertEquals("new", blank.getString("kind"))
        assertEquals(0, blank.getJSONObject("create").length())

        val session = scheduleTargetPayload("session", "s-1", "/ignored", "ignored")
        assertEquals("session", session.getString("kind"))
        assertEquals("s-1", session.getString("sessionId"))
        assertFalse(session.has("create"))

        assertEquals("new_once", scheduleTargetPayload("", "", "", "").getString("kind"))
        assertEquals(0, scheduleTargetPayload("", "", "", "").getJSONObject("create").length())
    }

    @Test
    fun targetFingerprintTracksCwdPresetAndSession() {
        val base = scheduleTargetFingerprint("new_once", "", "/tmp/a", "ptc")
        assertEquals("new_once|/tmp/a|ptc", base)
        assertNotEquals(base, scheduleTargetFingerprint("new_once", "", "/tmp/b", "ptc"))
        assertNotEquals(base, scheduleTargetFingerprint("new_once", "", "/tmp/a", "standard"))
        assertNotEquals(base, scheduleTargetFingerprint("new", "", "/tmp/a", "ptc"))
        assertEquals("new_once|/tmp/a|ptc", scheduleTargetFingerprint("", "", " /tmp/a ", " ptc "))
        // 关联会话模式不把 cwd/preset 纳入差异。
        assertEquals(
            scheduleTargetFingerprint("session", "s-1", "/a", "ptc"),
            scheduleTargetFingerprint("session", "s-1", "/b", "standard"),
        )
        assertEquals("session|s-1", scheduleTargetFingerprint("session", "s-1", "", ""))
    }

    @Test
    fun parsesAgentPresetOptionsAndDisplayNames() {
        val presets = parseAgentPresets(
            """{"presets":[{"id":"ptc","name":"PTC","description":"按需工具","isDefault":true},{"id":"standard","broken":"模板损坏"},{"id":""}]}""",
        )!!
        assertEquals(2, presets.size)
        assertEquals("ptc", presets[0].id)
        assertEquals("PTC", agentPresetDisplayName(presets[0]))
        assertTrue(presets[0].isDefault)
        assertEquals("标准", agentPresetDisplayName(AgentPresetOption("standard", "标准", "", "", false)))
        assertEquals("standard", agentPresetDisplayName(presets[1]))
        assertEquals("模板损坏", presets[1].broken)
        assertTrue(parseAgentPresets("""{}""")!!.isEmpty())
        assertTrue(parseAgentPresets("not-json") == null)
        assertTrue(parseAgentPresets(null) == null)
    }
}
