package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReadAloudTest {
    @Test
    fun stripsMarkdownForSpeechWhileKeepingReadableContent() {
        assertEquals("Title", stripMarkdownForSpeech("# Title"))
        assertEquals("Hello world", stripMarkdownForSpeech("Hello **world**"))
        assertEquals("Item one\nItem two", stripMarkdownForSpeech("- Item one\n- Item two"))
        assertEquals("Done\nTodo", stripMarkdownForSpeech("- [x] Done\n* [ ] Todo"))
        assertEquals("First\nSecond", stripMarkdownForSpeech("1. First\n2. Second"))
        assertEquals("See link label alt text", stripMarkdownForSpeech("See [link label](https://example.com) ![alt text](img.png)"))
        assertEquals("Read me", stripMarkdownForSpeech("[Read me][ref]"))
        assertEquals("before\nafter", stripMarkdownForSpeech("before\n```kotlin\nval x = 1\n```\nafter"))
        assertEquals("before\nafter", stripMarkdownForSpeech("before\n~~~\ncode\n~~~\nafter"))
        assertEquals("inline x here", stripMarkdownForSpeech("inline `x` here"))
        assertEquals("quoted text", stripMarkdownForSpeech("> quoted text"))
        assertEquals("Cell A Cell B\n1 2", stripMarkdownForSpeech("| Cell A | Cell B |\n|---|---|\n| 1 | 2 |"))
        assertEquals("Tom & Jerry", stripMarkdownForSpeech("<b>Tom</b> & Jerry"))
        assertEquals("", stripMarkdownForSpeech("   "))
        assertEquals("", stripMarkdownForSpeech("```\nonly code\n```"))
    }

    @Test
    fun truncatesSpeechAtMaxCharsAndBuildsUtteranceIds() {
        assertEquals("abc", stripMarkdownForSpeech("abcdef", maxChars = 3))
        assertEquals("", stripMarkdownForSpeech("abc", maxChars = 0))
        assertEquals("", stripMarkdownForSpeech("abc", maxChars = -1))
        assertEquals("read:s1:2:anchor", readAloudUtteranceId("s1", 2, "anchor"))
        assertEquals("read:s1:2:other", readAloudUtteranceId("s1", 2, "other"))
    }

    @Test
    fun splitsLongSpeechAtNaturalBoundaries() {
        assertEquals(
            listOf("First sentence.", "Second sentence.", "Third."),
            splitSpeechChunks("First sentence. Second sentence. Third.", maxChars = 20),
        )
        assertEquals(emptyList<String>(), splitSpeechChunks("   ", maxChars = 10))
        assertEquals(emptyList<String>(), splitSpeechChunks("hello", maxChars = 0))
        assertEquals(listOf("hello"), splitSpeechChunks("hello", maxChars = 10))
        val longText = "a".repeat(9000)
        val chunks = splitSpeechChunks(longText, maxChars = 3900)
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.length <= 3900 })
        assertEquals(9000, chunks.sumOf { it.length })
        val lineText = "line one\nline two\nline three"
        assertEquals(listOf("line one", "line two", "line three"), splitSpeechChunks(lineText, maxChars = 12))
    }
}
