package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeTerminalSearchTest {
    @Test
    fun findsLiteralTerminalMatches() {
        val lines = listOf("hello world", "Hello again", "no match", "HELLO", "hello world")
        assertTrue(terminalFindMatches(lines, "").isEmpty())
        assertTrue(terminalFindMatches(lines, "   ").isEmpty())
        val matches = terminalFindMatches(lines, "hello")
        assertEquals(listOf(0, 1, 3, 4), matches.map { it.lineIndex })
        assertEquals(listOf(0, 4), terminalFindMatches(lines, "hello", ignoreCase = false).map { it.lineIndex })
        assertEquals(listOf(3), terminalFindMatches(lines, "HELLO", ignoreCase = false).map { it.lineIndex })
        assertEquals(listOf(0, 1, 3, 4), terminalFindMatches(lines, "hello", ignoreCase = true).map { it.lineIndex })
        assertEquals(TerminalFindMatch(0, 0, 5, "hello world"), matches[0])
        assertEquals(TerminalFindMatch(1, 0, 5, "Hello again"), matches[1])
        assertEquals(listOf(0, 4), terminalFindMatches(lines, "world").map { it.lineIndex })
        assertEquals(1, terminalFindMatches(listOf("aaa"), "aa").size)
        assertEquals(2, terminalFindMatches(listOf("aaaa"), "aa").size)
        val bounded = terminalFindMatches((0 until 20).map { "hello" }, "hello", maxMatches = 5)
        assertEquals(5, bounded.size)
        assertEquals(listOf(0, 1, 2, 3, 4), bounded.map { it.lineIndex })
        assertTrue(terminalFindMatches(listOf("nothing"), "missing").isEmpty())
        assertTrue(terminalFindMatches(emptyList(), "hello").isEmpty())
    }

    @Test
    fun mapsTranscriptLineToScrollOffset() {
        assertEquals(0, terminalScrollForTranscriptLine(-1, 10, 10))
        assertEquals(10, terminalScrollForTranscriptLine(0, 10, 10))
        assertEquals(7, terminalScrollForTranscriptLine(3, 10, 10))
        assertEquals(0, terminalScrollForTranscriptLine(10, 10, 10))
        assertEquals(0, terminalScrollForTranscriptLine(15, 10, 10))
        assertEquals(0, terminalScrollForTranscriptLine(3, 0, 0))
        assertEquals(7, terminalScrollForTranscriptLine(3, 10, 7))
        assertEquals(0, terminalScrollForTranscriptLine(3, 10, 0))
        assertEquals(0, terminalScrollForTranscriptLine(3, 10, -2))
    }
}
