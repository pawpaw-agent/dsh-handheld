package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeChatPresentationTest {
    @Test
    fun transcriptViewControlsProgramCallsOpen() {
        assertEquals("compact", normalizeTranscriptView("compact"))
        assertEquals("standard", normalizeTranscriptView(" standard "))
        assertEquals("detailed", normalizeTranscriptView("detailed"))
        assertEquals("verbose", normalizeTranscriptView("VERBOSE"))
        assertEquals("detailed", normalizeTranscriptView("normal"))
        assertEquals("detailed", normalizeTranscriptView("expanded"))
        assertEquals("detailed", normalizeTranscriptView(null))
        assertEquals("detailed", normalizeTranscriptView("unknown"))
        assertFalse(transcriptProgramCallsOpen("compact"))
        assertFalse(transcriptProgramCallsOpen("standard"))
        assertFalse(transcriptProgramCallsOpen("detailed"))
        assertFalse(transcriptProgramCallsOpen(null))
        assertTrue(transcriptProgramCallsOpen("verbose"))
        assertTrue(transcriptProgramCallsOpen(" VERBOSE "))
        assertFalse(transcriptSettledReasoningPreview("compact"))
        assertTrue(transcriptSettledReasoningPreview("standard"))
        assertTrue(transcriptSettledReasoningPreview("detailed"))
        assertTrue(transcriptSettledReasoningPreview("verbose"))
        assertTrue(transcriptSettledReasoningPreview(null))
        assertTrue(transcriptSettledReasoningPreview("unknown"))
    }
}
