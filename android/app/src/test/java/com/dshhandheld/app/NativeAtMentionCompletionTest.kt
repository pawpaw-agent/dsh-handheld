package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun formatsSessionReferenceMentionsCanonically() {
        assertEquals("@[s1](dsh-session:InMxIg)", formatSessionReferenceMention("s1"))
        assertEquals("@[session_abc-1](dsh-session:InNlc3Npb25fYWJjLTEi)", formatSessionReferenceMention("session_abc-1", "session_abc-1"))
        assertEquals("@[a\\]b\\\\c](dsh-session:InMxIg)", formatSessionReferenceMention("s1", "a]b\\c"))
        assertEquals("@[My Title](dsh-session:InMxIg)", formatSessionReferenceMention("s1", " My\nTitle "))
        assertEquals("@[s1](dsh-session:InMxIg)", formatSessionReferenceMention("s1", "   "))
        assertNull(formatSessionReferenceMention("   ", "label"))
    }

    @Test
    fun replacesActiveTokenWithSessionReference() {
        val active = activeFileMention("see @abc")!!
        assertEquals("see @[Title](dsh-session:InMxIg) ", applySessionMentionSelection("see @abc", active, "s1", "Title"))
        val quoted = activeFileMention("see @\"my ses")!!
        assertEquals("see @[Title](dsh-session:InMxIg) ", applySessionMentionSelection("see @\"my ses", quoted, "s1", "Title"))
        assertNull(applySessionMentionSelection("x", ActiveFileMention(start = 3, query = "", quoted = false), "s1", "T"))
        assertNull(applySessionMentionSelection("x", active, "   ", "T"))
        val hostActive = activeFileMention("see @x")!!
        assertEquals("see @[Host](dsh-session:InMxIg) ", applySessionMentionSelection("see @x", hostActive, "s1", "Other", "@[Host](dsh-session:InMxIg)"))
        assertEquals("see @[Title](dsh-session:InMxIg) ", applySessionMentionSelection("see @x", hostActive, "s1", "Title", "not-a-mention"))
        assertTrue(isCanonicalSessionMention("@[A](dsh-session:InMxIg)"))
        assertFalse(isCanonicalSessionMention("@[A](dsh-session:InMxIg)\nmore"))
        assertFalse(isCanonicalSessionMention("@[A](dsh-file:x)"))
    }

    @Test
    fun filtersSessionCandidatesExcludingSelfAndBlankQuery() {
        val sessions = listOf(
            NativeSessionItem("current", "Current Session", "/w", true, false, 300L),
            NativeSessionItem("s1", "Alpha Title", "/w/project", false, false, 200L),
            NativeSessionItem("s2", "", "/other", false, false, 150L),
            NativeSessionItem("s3", "Alpha Notes", "/w", false, false, 100L),
        )
        val alpha = filterSessionMentionCandidates(sessions, "current", "alpha")
        assertEquals(listOf(SessionMentionCandidate("s1", "Alpha Title", "Alpha Title"), SessionMentionCandidate("s3", "Alpha Notes", "Alpha Notes")), alpha)
        val byId = filterSessionMentionCandidates(sessions, "current", "S2")
        assertEquals(listOf(SessionMentionCandidate("s2", "s2", "s2")), byId)
        val byPath = filterSessionMentionCandidates(sessions, "current", "/other")
        assertEquals(listOf("s2"), byPath.map { it.sessionId })
        assertTrue(filterSessionMentionCandidates(sessions, "current", "  ").isEmpty())
        assertTrue(filterSessionMentionCandidates(sessions, "current", "alpha", limit = 1).size == 1)
        assertTrue(filterSessionMentionCandidates(sessions, "current", "current").none { it.sessionId == "current" })
    }

    @Test
    fun parsesDirectFileReferenceCandidatesOrRejectsInvalid() {
        val raw = """[{"path":"src/main.kt","kind":"file"},{"path":"src","kind":"directory"},{"path":"src/main.kt","kind":"file"},{"path":"weird","kind":"other"},{"path":"","kind":"file"},{"path":"dir with space","kind":"directory"}]"""
        assertEquals(
            listOf(FileMentionCandidate("src/main.kt", "file"), FileMentionCandidate("src", "directory"), FileMentionCandidate("dir with space", "directory")),
            parseFileReferenceCandidates(raw),
        )
        assertEquals(2, parseFileReferenceCandidates(raw, limit = 2)!!.size)
        assertEquals(0, parseFileReferenceCandidates("[]")!!.size)
        assertEquals(listOf(FileMentionCandidate("a", "file")), parseFileReferenceCandidates("""{"value":[{"path":"a","kind":"file"}]}"""))
        assertNull(parseFileReferenceCandidates("not json"))
        assertNull(parseFileReferenceCandidates("{}"))
        assertNull(parseFileReferenceCandidates(null))
    }

    @Test
    fun parsesDirectSessionCandidatesWithCanonicalMentionAndDisplayTitle() {
        val raw = """[{"mention":"@[Host Label](dsh-session:InMxIg)","sessionId":"s1","label":"Alpha","displayTitle":"Alpha Display","sameWorkspace":true,"createdAt":1},{"mention":"bad","sessionId":"s2","label":"  Beta\nGamma ","sameWorkspace":false,"createdAt":2},{"mention":"@[Current](dsh-session:InMxIg)","sessionId":"current","label":"Current","sameWorkspace":true,"createdAt":3},{"mention":"@[Dup](dsh-session:InMxIg)","sessionId":"s1","label":"Dup","sameWorkspace":true,"createdAt":4},{"sessionId":"","label":"Empty"}]"""
        assertEquals(
            listOf(
                SessionMentionCandidate("s1", "Alpha Display", "Alpha Display", "@[Host Label](dsh-session:InMxIg)"),
                SessionMentionCandidate("s2", "Beta Gamma", "Beta Gamma", null),
            ),
            parseSessionReferenceCandidates(raw, "current"),
        )
        assertEquals(1, parseSessionReferenceCandidates(raw, "current", limit = 1)!!.size)
        assertTrue(parseSessionReferenceCandidates("[]", "current")!!.isEmpty())
        assertEquals(listOf("s1"), parseSessionReferenceCandidates("""{"value":[{"sessionId":"s1","label":"A"}]}""", "current")!!.map { it.sessionId })
        assertNull(parseSessionReferenceCandidates("not json", "current"))
        assertNull(parseSessionReferenceCandidates("{}", "current"))
        assertNull(parseSessionReferenceCandidates(null, "current"))
    }

    @Test
    fun normalizesReadableSessionReferencesInUserText() {
        assertEquals("s1", decodeCanonicalSessionReferenceUri("dsh-session:InMxIg"))
        assertEquals("session_abc-1", decodeCanonicalSessionReferenceUri("dsh-session:InNlc3Npb25fYWJjLTEi"))
        assertNull(decodeCanonicalSessionReferenceUri("dsh-session:bad"))
        assertNull(decodeCanonicalSessionReferenceUri("dsh-session:InMxIgA"))
        assertNull(decodeCanonicalSessionReferenceUri("dsh-file:InMxIg"))
        assertEquals("ask @Alpha now", readableSessionReferenceText("ask @[Alpha](dsh-session:InMxIg) now"))
        assertEquals("x @a]b\\c y", readableSessionReferenceText("x @[a\\]b\\\\c](dsh-session:InMxIg) y"))
        assertEquals("ref @s1 and @session_abc-1", readableSessionReferenceText("ref dsh-session:InMxIg and dsh-session:InNlc3Npb25fYWJjLTEi"))
        assertEquals("@A then @B", readableSessionReferenceText("@[A](dsh-session:InMxIg) then @[B](dsh-session:InNlc3Npb25fYWJjLTEi)"))
        assertEquals("@", readableSessionReferenceText("@[](dsh-session:InMxIg)"))
        val malformed = "@[Bad](dsh-session:notcanon) and dsh-session:notcanon"
        assertEquals(malformed, readableSessionReferenceText(malformed))
        assertEquals("plain text", readableSessionReferenceText("plain text"))
    }

    @Test
    fun segmentsReadableSessionReferencesWithTargetSessionIds() {
        assertEquals(
            listOf(
                ReadableSessionReferenceSegment("ask "),
                ReadableSessionReferenceSegment("@Alpha", "s1"),
                ReadableSessionReferenceSegment(" now"),
            ),
            readableSessionReferenceSegments("ask @[Alpha](dsh-session:InMxIg) now"),
        )
        assertEquals(
            listOf(
                ReadableSessionReferenceSegment("ref "),
                ReadableSessionReferenceSegment("@s1", "s1"),
                ReadableSessionReferenceSegment(" and "),
                ReadableSessionReferenceSegment("@session_abc-1", "session_abc-1"),
            ),
            readableSessionReferenceSegments("ref dsh-session:InMxIg and dsh-session:InNlc3Npb25fYWJjLTEi"),
        )
        assertEquals(
            listOf(
                ReadableSessionReferenceSegment("@A", "s1"),
                ReadableSessionReferenceSegment(" then "),
                ReadableSessionReferenceSegment("@session_abc-1", "session_abc-1"),
            ),
            readableSessionReferenceSegments("@[A](dsh-session:InMxIg) then dsh-session:InNlc3Npb25fYWJjLTEi"),
        )
        val malformed = "@[Bad](dsh-session:notcanon) and dsh-session:notcanon"
        assertEquals(listOf(ReadableSessionReferenceSegment(malformed)), readableSessionReferenceSegments(malformed))
        assertEquals(listOf(ReadableSessionReferenceSegment("plain text")), readableSessionReferenceSegments("plain text"))
    }

    @Test
    fun normalizesSessionReferencesForAssistantMarkdown() {
        assertEquals(
            "see [s1](dsh-session:InMxIg)",
            normalizeSessionReferencesForMarkdown("see dsh-session:InMxIg"),
        )
        assertEquals(
            "see @[Alpha](dsh-session:InMxIg)",
            normalizeSessionReferencesForMarkdown("see @[Alpha](dsh-session:InMxIg)"),
        )
        assertEquals(
            "@[Alpha](dsh-session:InMxIg) then [session_abc-1](dsh-session:InNlc3Npb25fYWJjLTEi)",
            normalizeSessionReferencesForMarkdown("@[Alpha](dsh-session:InMxIg) then dsh-session:InNlc3Npb25fYWJjLTEi"),
        )
        assertEquals("bad dsh-session:notcanon", normalizeSessionReferencesForMarkdown("bad dsh-session:notcanon"))
        assertEquals("plain", normalizeSessionReferencesForMarkdown("plain"))
        assertEquals("dsh-file:InMxIg", normalizeSessionReferencesForMarkdown("dsh-file:InMxIg"))
    }

    @Test
    fun normalizesSessionReferencesOutsideFencesAndInlineCode() {
        assertEquals(
            "```\ndsh-session:InMxIg\n@[A](dsh-session:InMxIg)\n```\nref [s1](dsh-session:InMxIg)",
            normalizeSessionReferencesForMarkdown("```\ndsh-session:InMxIg\n@[A](dsh-session:InMxIg)\n```\nref dsh-session:InMxIg"),
        )
        assertEquals(
            "~~~\ndsh-session:InMxIg\n~~~\n[s1](dsh-session:InMxIg)",
            normalizeSessionReferencesForMarkdown("~~~\ndsh-session:InMxIg\n~~~\ndsh-session:InMxIg"),
        )
        assertEquals(
            "`dsh-session:InMxIg` and [s1](dsh-session:InMxIg)",
            normalizeSessionReferencesForMarkdown("`dsh-session:InMxIg` and dsh-session:InMxIg"),
        )
        assertEquals(
            "``dsh-session:InMxIg`` and [session_abc-1](dsh-session:InNlc3Npb25fYWJjLTEi)",
            normalizeSessionReferencesForMarkdown("``dsh-session:InMxIg`` and dsh-session:InNlc3Npb25fYWJjLTEi"),
        )
        assertEquals(
            "before [s1](dsh-session:InMxIg) `code dsh-session:InMxIg` after",
            normalizeSessionReferencesForMarkdown("before dsh-session:InMxIg `code dsh-session:InMxIg` after"),
        )
    }
}
