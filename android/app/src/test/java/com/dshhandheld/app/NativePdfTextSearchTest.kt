package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePdfTextSearchTest {
    @Test
    fun normalizesTextAndBuildsCaseInsensitiveSnippets() {
        assertEquals("a b c", normalizePdfText(" a\n\tb   c "))
        assertEquals("", normalizePdfText(" \n\t "))

        val snippet = pdfSnippetFor("The quick brown fox jumps over the lazy dog", "BROWN", radius = 5)!!
        assertTrue(snippet.contains("brown"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))

        assertNull(pdfSnippetFor("The quick brown fox", "purple"))
        assertNull(pdfSnippetFor("anything", "   "))
        assertEquals("quick brown fox", pdfSnippetFor("quick\n brown   fox", "quick brown", radius = 50))
    }

    @Test
    fun findsAllOccurrencesAcrossPagesWithLimits() {
        val pages = listOf("foo bar foo", "nothing", "FOO", "x foo y foo z foo")
        val hits = pdfSearchSnippets(pages, "foo", maxHits = 4)
        assertEquals(listOf(0, 0, 2, 3), hits.map { it.pageIndex })
        assertEquals(4, hits.size)
        assertTrue(hits.all { it.snippet.contains("foo", ignoreCase = true) })
        assertEquals(4, pdfSnippetsInText("foo foo foo foo foo", "foo", maxHits = 4).size)
        assertTrue(pdfSearchSnippets(pages, "foo", maxHits = 0).isEmpty())
        assertTrue(pdfSearchSnippets(pages, " ").isEmpty())
        assertEquals(1, pdfSearchSnippets(listOf("quick brown fox"), "quick\n brown", maxHits = 10).size)
    }

    @Test
    fun collapsesPdfMatchTextForHighlightSearch() {
        assertEquals("hellobrownfox", collapsePdfMatchText(" Hello\n brown\tFOX "))
        assertEquals("", collapsePdfMatchText(" \n\t "))
        assertEquals("中文", collapsePdfMatchText("中 文"))
        assertEquals("abc123", collapsePdfMatchText("A B C 1 2 3"))
    }
}
