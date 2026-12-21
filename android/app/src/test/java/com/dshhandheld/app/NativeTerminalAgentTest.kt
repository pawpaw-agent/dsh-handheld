package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeTerminalAgentTest {
    private fun info(
        origin: String = "user",
        control: String = "user",
        released: Boolean = false,
        sandbox: String? = null,
        state: String = "running",
    ): TerminalInfo = TerminalInfo(
        id = "t1",
        title = "term",
        shell = TerminalShell(path = "/bin/bash", args = emptyList(), name = "bash"),
        cwd = "/tmp",
        cols = 80,
        rows = 24,
        state = state,
        exitCode = null,
        error = null,
        origin = origin,
        control = control,
        agentReleased = released,
        sandboxMode = sandbox,
    )

    @Test
    fun derivesAgentBadgesAndReturnability() {
        val agentControlled = terminalAgentNotice(info("agent", "agent", sandbox = "read-only"), TerminalPhase.Connected)!!
        assertTrue(agentControlled.showAgentBadge)
        assertEquals("只读沙箱", agentControlled.sandboxLabel)
        assertFalse(agentControlled.returnable)
        assertTrue(agentControlled.sandboxHint.contains("只读"))
        assertTrue(agentControlled.agentHint.isNotBlank())

        val userControlled = terminalAgentNotice(info("agent", "user", sandbox = "workspace-write"), TerminalPhase.Connected)!!
        assertFalse(userControlled.showAgentBadge)
        assertEquals("工作区沙箱", userControlled.sandboxLabel)
        assertTrue(userControlled.returnable)
        assertTrue(userControlled.handBackHint.contains("再次输入"))

        assertNull(terminalAgentNotice(info("agent", "user"), TerminalPhase.Connecting))
        assertFalse(terminalAgentNotice(info("agent", "user", sandbox = "read-only"), TerminalPhase.Connecting)!!.returnable)

        val released = terminalAgentNotice(info("agent", "user", released = true, sandbox = "read-only"), TerminalPhase.Connected)!!
        assertFalse(released.showAgentBadge)
        assertFalse(released.returnable)
        assertEquals("只读沙箱", released.sandboxLabel)

        val dangerAgent = terminalAgentNotice(info("agent", "agent", sandbox = "danger-full-access"), TerminalPhase.Connected)!!
        assertTrue(dangerAgent.showAgentBadge)
        assertNull(dangerAgent.sandboxLabel)
        assertFalse(dangerAgent.returnable)

        val dangerUser = terminalAgentNotice(info("agent", "user", sandbox = "danger-full-access"), TerminalPhase.Connected)
        assertNotNull(dangerUser)
        assertTrue(dangerUser!!.returnable)
        assertFalse(dangerUser.showAgentBadge)
        assertNull(dangerUser.sandboxLabel)

        assertNull(terminalAgentNotice(info(), TerminalPhase.Connected))
        assertNull(terminalAgentNotice(null, TerminalPhase.Connected))
        val exited = info("agent", "user", state = "exited")
        assertNull(terminalAgentNotice(exited, TerminalPhase.Connected))
        assertFalse(
            terminalAgentNotice(info("agent", "user", state = "exited", sandbox = "read-only"), TerminalPhase.Connected)!!.returnable,
        )
    }

    @Test
    fun parsesHandBackEnvelopes() {
        assertEquals(
            "returned",
            (parseTerminalHandBackEnvelope("""{"ok":true,"value":"returned"}""") as TerminalHandBackResult.Outcome).outcome,
        )
        assertEquals(
            "needs-confirmation",
            (parseTerminalHandBackEnvelope("""{"ok":true,"value":"needs-confirmation"}""") as TerminalHandBackResult.Outcome).outcome,
        )
        assertEquals(
            "unavailable",
            (parseTerminalHandBackEnvelope("""{"ok":true,"value":"unavailable"}""") as TerminalHandBackResult.Outcome).outcome,
        )
        assertEquals(
            "returned",
            (parseTerminalHandBackEnvelope("\"returned\"") as TerminalHandBackResult.Outcome).outcome,
        )
        val missing = parseTerminalHandBackEnvelope(
            """{"ok":false,"error":{"code":"terminal/unavailable","message":"terminal/unavailable"}}""",
        ) as TerminalHandBackResult.Failure
        assertEquals("此终端已不存在，可能已关闭。", missing.message)
        val generic = parseTerminalHandBackEnvelope(
            """{"ok":false,"error":{"code":"terminal/control-unavailable","message":"Agent 已放弃该终端"}}""",
        ) as TerminalHandBackResult.Failure
        assertEquals("Agent 已放弃该终端", generic.message)
        val bareError = parseTerminalHandBackEnvelope("""{"ok":false,"error":{}}""") as TerminalHandBackResult.Failure
        assertEquals("交还终端失败，请稍后重试。", bareError.message)
        val odd = parseTerminalHandBackEnvelope("""{"ok":true,"value":"weird"}""") as TerminalHandBackResult.Failure
        assertEquals("未知的交还结果：weird", odd.message)
        val empty = parseTerminalHandBackEnvelope("""{"ok":true}""") as TerminalHandBackResult.Failure
        assertEquals("未知的交还结果：（空）", empty.message)
        assertTrue(parseTerminalHandBackEnvelope("") is TerminalHandBackResult.Failure)
        assertTrue(parseTerminalHandBackEnvelope(null) is TerminalHandBackResult.Failure)
        assertTrue(parseTerminalHandBackEnvelope("not-json") is TerminalHandBackResult.Failure)
    }

    @Test
    fun autoOpensOnlyNewExternalTerminals() {
        assertEquals(setOf("b"), terminalWatchAutoOpenIds(null, setOf("a", "b"), setOf("a"), emptySet()))
        assertEquals(setOf("b"), terminalWatchAutoOpenIds(setOf("a"), setOf("a", "b"), setOf("a"), emptySet()))
        assertTrue(terminalWatchAutoOpenIds(setOf("a", "b"), setOf("a", "b"), setOf("a"), emptySet()).isEmpty())
        assertEquals(setOf("c"), terminalWatchAutoOpenIds(setOf("a"), setOf("a", "b", "c"), setOf("a"), setOf("b")))
        assertTrue(terminalWatchAutoOpenIds(setOf("a"), setOf("a", "b"), setOf("a", "b"), emptySet()).isEmpty())
        assertTrue(terminalWatchAutoOpenIds(null, emptySet(), emptySet(), emptySet()).isEmpty())
    }
}
