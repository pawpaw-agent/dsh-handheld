package com.dshhandheld.app

import org.junit.Assert.assertEquals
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
}
