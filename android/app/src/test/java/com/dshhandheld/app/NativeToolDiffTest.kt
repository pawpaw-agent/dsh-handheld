package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeToolDiffTest {
    @Test
    fun parsesAppliedDiffsStrictly() {
        val valid = parseAppliedToolDiffs("""{"diffs":[{"path":"/a.kt","oldText":"old","newText":"new"},{"path":"/b.kt","oldText":null,"newText":"x"}]}""")!!
        assertEquals(2, valid.size)
        assertEquals(ToolDiff("/a.kt", "old", "new"), valid[0])
        assertEquals(ToolDiff("/b.kt", null, "x"), valid[1])
        assertEquals(emptyList<ToolDiff>(), parseAppliedToolDiffs("""{"diffs":[]}"""))
        assertNull(parseAppliedToolDiffs(null))
        assertNull(parseAppliedToolDiffs("nope"))
        assertNull(parseAppliedToolDiffs("""{"other":[]}"""))
        assertNull(parseAppliedToolDiffs("""{"diffs":[{"path":"/a","oldText":1,"newText":"n"}]}"""))
        assertNull(parseAppliedToolDiffs("""{"diffs":[{"path":"/a","newText":"n"}]}"""))
        assertNull(parseAppliedToolDiffs("""{"diffs":[{"path":"/a","oldText":null}]}"""))
    }

    @Test
    fun buildsIntendedDiffsForWriteAndEdit() {
        assertEquals(
            ToolDiff("/w.kt", null, "hello"),
            intendedToolDiff("write", """{"file_path":"/w.kt","content":"hello"}"""),
        )
        assertEquals(
            ToolDiff("/e.kt", null, "new"),
            intendedToolDiff("edit", """{"file_path":"/e.kt","old_string":"","new_string":"new"}"""),
        )
        assertEquals(
            ToolDiff("/e.kt", "old", "new"),
            intendedToolDiff("edit", """{"file_path":"/e.kt","old_string":"old","new_string":"new"}"""),
        )
        assertNull(intendedToolDiff("write", """{"file_path":"","content":"x"}"""))
        assertNull(intendedToolDiff("write", """{"file_path":"/w.kt"}"""))
        assertNull(intendedToolDiff("edit", """{"file_path":"/e.kt","old_string":"old"}"""))
        assertNull(intendedToolDiff("read", """{"file_path":"/w.kt"}"""))
    }

    @Test
    fun resolvesDiffsAcrossRunningAppliedAndErrors() {
        val args = """{"file_path":"/e.kt","old_string":"old","new_string":"new"}"""
        assertEquals(listOf(ToolDiff("/e.kt", "old", "new")), resolveToolDiffs("edit", args, "", isError = false, running = true))
        assertEquals(
            listOf(ToolDiff("/e.kt", "a", "b")),
            resolveToolDiffs("edit", args, """{"diffs":[{"path":"/e.kt","oldText":"a","newText":"b"}]}""", isError = false, running = false),
        )
        assertNull(resolveToolDiffs("edit", args, """{"diffs":[]}""", isError = false, running = false))
        assertNull(resolveToolDiffs("edit", args, "", isError = false, running = false))
        assertNull(resolveToolDiffs("edit", args, """{"diffs":[{"path":"/e.kt","oldText":"a","newText":"b"}]}""", isError = true, running = false))
        assertEquals(
            listOf(ToolDiff("/w.kt", null, "x")),
            resolveToolDiffs("write", """{"file_path":"/w.kt","content":"x"}""", "", isError = false, running = false),
        )
        assertEquals(
            listOf(ToolDiff("/w.kt", null, "x")),
            resolveToolDiffs("write", """{"file_path":"/w.kt","content":"x"}""", """{"diffs":[]}""", isError = false, running = false),
        )
        assertNull(resolveToolDiffs("write", """{"file_path":"/w.kt","content":"x"}""", "", isError = true, running = false))
    }

    @Test
    fun computesLineDiffRowsAndStats() {
        val rows = toolDiffRows("a\nb\nc", "a\nB\nc\nd")
        assertEquals(
            listOf(
                ToolDiffLine(ToolDiffLineKind.Context, "a"),
                ToolDiffLine(ToolDiffLineKind.Remove, "b"),
                ToolDiffLine(ToolDiffLineKind.Add, "B"),
                ToolDiffLine(ToolDiffLineKind.Context, "c"),
                ToolDiffLine(ToolDiffLineKind.Add, "d"),
            ),
            rows,
        )
        assertEquals(ToolDiffStats(added = 2, removed = 1), toolDiffStats(rows))
        assertEquals(
            listOf(ToolDiffLine(ToolDiffLineKind.Add, "x"), ToolDiffLine(ToolDiffLineKind.Add, "y")),
            toolDiffRows(null, "x\ny\n"),
        )
        assertEquals(
            listOf(ToolDiffLine(ToolDiffLineKind.Remove, "x")),
            toolDiffRows("x\n", ""),
        )
        assertTrue(toolDiffRows("a", "a").none { it.kind != ToolDiffLineKind.Context })
        assertTrue(toolDiffRows("", "").isEmpty())
    }

    @Test
    fun foldsToolDiffRowsAndCountsHidden() {
        val rows = (1..45).map { ToolDiffLine(ToolDiffLineKind.Context, "line " + it) }
        assertEquals(40, visibleToolDiffRows(rows, expanded = false).size)
        assertEquals("line 1", visibleToolDiffRows(rows, expanded = false).first().text)
        assertEquals(5, hiddenToolDiffRowCount(rows, expanded = false))
        assertEquals(rows, visibleToolDiffRows(rows, expanded = true))
        assertEquals(0, hiddenToolDiffRowCount(rows, expanded = true))
        val exact = rows.take(40)
        assertEquals(exact, visibleToolDiffRows(exact, expanded = false))
        assertEquals(0, hiddenToolDiffRowCount(exact, expanded = false))
        assertEquals(emptyList<ToolDiffLine>(), visibleToolDiffRows(emptyList(), expanded = false))
    }

    @Test
    fun pairsWordDiffRangesWithinChangeBlocks() {
        val rows = toolDiffStyledRows("foo bar\nkeep", "foo baz\nkeep")
        val removed = rows.first { it.kind == ToolDiffLineKind.Remove }
        val added = rows.first { it.kind == ToolDiffLineKind.Add }
        assertEquals(listOf(4..6), removed.wordRanges)
        assertEquals(listOf(4..6), added.wordRanges)
        assertTrue(rows.filter { it.kind == ToolDiffLineKind.Context }.all { it.wordRanges.isEmpty() })
        val same = toolDiffStyledRows("same", "same")
        assertEquals(listOf(ToolDiffLine(ToolDiffLineKind.Context, "same")), same)
        assertTrue(same.all { it.wordRanges.isEmpty() })
        val uneven = toolDiffStyledRows("a\nb\nold", "a\nnew")
        val removedLines = uneven.filter { it.kind == ToolDiffLineKind.Remove }
        val addedLines = uneven.filter { it.kind == ToolDiffLineKind.Add }
        assertEquals(2, removedLines.size)
        assertTrue(removedLines[0].wordRanges.isNotEmpty())
        assertTrue(removedLines[1].wordRanges.isEmpty())
        assertTrue(addedLines[0].wordRanges.isNotEmpty())
        assertTrue(toolDiffStyledRows(null, "new").flatMap { it.wordRanges }.isEmpty())
    }
}
