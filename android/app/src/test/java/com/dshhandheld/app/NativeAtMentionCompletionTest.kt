package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAtMentionCompletionTest {
    @Test
    fun detectsOnlyTrailingActiveMentionTokens() {
        assertNull(activeFileMention(""))
        assertNull(activeFileMention("hello "))
        assertNull(activeFileMention("email@example.com"))
        assertNull(activeFileMention("check @[label](dsh-session:abc)"))
        assertNull(activeFileMention("foo @\"my dir/\" "))
        assertNull(activeFileMention("foo @\"my dir/\""))
        assertNull(activeFileMention("foo@\"my dir/"))
        assertEquals(ActiveFileMention(0, "", false), activeFileMention("@"))
        assertEquals(ActiveFileMention(6, "", false), activeFileMention("hello @"))
        assertEquals(ActiveFileMention(6, "src/ma", false), activeFileMention("check @src/ma"))
        assertEquals(ActiveFileMention(4, "my dir/", true), activeFileMention("foo @\"my dir/"))
    }

    @Test
    fun formatsMentionsAndReplacesActiveToken() {
        assertEquals("@README.md", formatFileMention("README.md", "file"))
        assertEquals("@src/", formatFileMention("/src/", "directory"))
        assertEquals("@\"my notes.md\"", formatFileMention("my notes.md", "file"))
        assertEquals("@\"my folder/", formatFileMention("my folder", "directory"))
        assertNull(formatFileMention("a\"b", "file"))
        assertNull(formatFileMention("   ", "file"))

        val fileActive = activeFileMention("check @src/ma")!!
        assertEquals("check @src/main.kt ", applyFileMentionSelection("check @src/ma", fileActive, "src/main.kt", "file"))
        val dirActive = activeFileMention("check @src/")!!
        assertEquals("check @src/main/", applyFileMentionSelection("check @src/", dirActive, "src/main", "directory"))
        val quotedDirActive = activeFileMention("see @\"my fo")!!
        assertEquals("see @\"my folder/", applyFileMentionSelection("see @\"my fo", quotedDirActive, "my folder", "directory"))
        assertEquals("see @\"my folder/a.md\" ", applyFileMentionSelection("see @\"my folder/", quotedDirActive, "my folder/a.md", "file"))
        assertNull(applyFileMentionSelection("x", ActiveFileMention(start = 3, query = "", quoted = false), "a.md", "file"))
    }

    @Test
    fun parsesCandidatesWithDedupeFilteringAndLimit() {
        val raw = """{"matches":[{"path":"src/main.kt","type":"file"},{"path":"src","type":"directory"},{"path":"src/main.kt","type":"file"},{"path":"","type":"file"},{"path":"weird\"x","type":"file"},{"path":"dev/null","type":"other"},{"path":"README.md"}]}"""
        assertEquals(
            listOf(
                FileMentionCandidate("src/main.kt", "file"),
                FileMentionCandidate("src", "directory"),
                FileMentionCandidate("README.md", "file"),
            ),
            parseFileMentionCandidates(raw),
        )
        assertEquals(2, parseFileMentionCandidates(raw, limit = 2).size)
        assertTrue(parseFileMentionCandidates(raw, limit = 0).isEmpty())
        assertTrue(parseFileMentionCandidates("not json").isEmpty())
        assertTrue(parseFileMentionCandidates("{}").isEmpty())
        assertTrue(parseFileMentionCandidates(null).isEmpty())
    }
}
