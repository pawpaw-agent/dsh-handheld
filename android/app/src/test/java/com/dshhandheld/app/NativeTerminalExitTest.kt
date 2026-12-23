package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeTerminalExitTest {
    @Test
    fun parsesTerminalExitCodesAndSignals() {
        val plain = parseTerminalOutputStatus("hello\nworld")
        assertEquals("hello\nworld", plain.output)
        assertFalse(plain.hasExitCode)
        assertFalse(plain.failed)
        assertNull(plain.label)

        val ok = parseTerminalOutputStatus("ok\n[exit code: 0]")
        assertEquals("ok", ok.output)
        assertTrue(ok.hasExitCode)
        assertEquals(0, ok.exitCode)
        assertFalse(ok.failed)
        assertNull(ok.label)

        val failed = parseTerminalOutputStatus("err\nline\n[exit code: 2]")
        assertEquals("err\nline", failed.output)
        assertEquals(2, failed.exitCode)
        assertTrue(failed.failed)
        assertEquals("退出码 2", failed.label)

        val negative = parseTerminalOutputStatus("x\n[exit code: -1]")
        assertEquals(-1, negative.exitCode)
        assertEquals("退出码 -1", negative.label)

        val missing = parseTerminalOutputStatus("\n[exit code: null]")
        assertEquals("", missing.output)
        assertTrue(missing.hasExitCode)
        assertNull(missing.exitCode)
        assertTrue(missing.failed)
        assertEquals("无退出码", missing.label)

        val killed = parseTerminalOutputStatus("partial\n[killed by signal: SIGTERM]")
        assertEquals("partial", killed.output)
        assertTrue(killed.failed)
        assertEquals("信号 SIGTERM", killed.label)
    }

    @Test
    fun onlyMatchesSuffixAtEnd() {
        val middle = parseTerminalOutputStatus("a\n[exit code: 2]\nb")
        assertFalse(middle.hasExitCode)
        assertEquals("a\n[exit code: 2]\nb", middle.output)
        val noNewline = parseTerminalOutputStatus("a[exit code: 2]")
        assertFalse(noNewline.hasExitCode)
        assertEquals("a[exit code: 2]", noNewline.output)
        val nullExit = parseTerminalOutputStatus("\n[exit code: null]")
        assertTrue(nullExit.hasExitCode)
        assertNull(nullExit.exitCode)
    }
}
