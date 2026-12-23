package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeTerminalTranscriptTest {
    @Test
    fun normalizesTerminalTranscriptForClipboard() {
        assertEquals("", terminalTranscriptForClipboard(""))
        assertEquals("", terminalTranscriptForClipboard("   \n\n"))
        assertEquals("line", terminalTranscriptForClipboard("line"))
        assertEquals("a\n\nb", terminalTranscriptForClipboard("a  \n\nb\n\n"))
        assertEquals("  indented\nnext", terminalTranscriptForClipboard("  indented\r\nnext\r\n"))
        assertEquals("a\nb", terminalTranscriptForClipboard("a\rb\r"))
        assertEquals("$ hash\noutput", terminalTranscriptForClipboard("$ hash\t \noutput   "))
    }
}
