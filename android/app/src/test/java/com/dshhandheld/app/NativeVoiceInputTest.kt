package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeVoiceInputTest {
    @Test
    fun appendsVoiceTranscriptToDraft() {
        assertEquals("hello", voiceTranscriptText("", "  hello "))
        assertEquals("hello", voiceTranscriptText("   ", "hello"))
        assertEquals("hello world", voiceTranscriptText("hello", " world "))
        assertEquals("hello world", voiceTranscriptText("hello   ", "world"))
        assertEquals("hello", voiceTranscriptText("hello", "   "))
        assertEquals("hello world", voiceTranscriptText("hello", "world"))
        assertEquals("", voiceTranscriptText("", "   "))
        assertEquals("第一句 第二句", voiceTranscriptText("第一句", "第二句"))
    }
}
