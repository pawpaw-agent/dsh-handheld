package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeChangesModelTest {
    private val summaryJson = """
        {"turn":2,"cwd":"/work","total":2,"added":7,"deleted":1,"files":[
          {"path":"a.kt","display":"a.kt","added":5,"deleted":1},
          {"path":"/tmp/b.bin","display":"/tmp/b.bin","added":2,"deleted":0,"binary":true}
        ]}
    """.trimIndent()

    private val diffJson = """
        {"kind":"text","path":"a.kt","display":"a.kt","before":true,"after":true,"coarse":false,
         "hunks":[{"oldStart":10,"oldLines":3,"newStart":10,"newLines":3,
                   "lines":[" keep","-old","+new","+added"]}]}
    """.trimIndent()

    @Test
    fun parsesValidChangesSummary() {
        val summary = parseChangesSummary(summaryJson)!!
        assertEquals(2, summary.turn)
        assertEquals("/work", summary.cwd)
        assertEquals(7, summary.added)
        assertEquals(1, summary.deleted)
        assertEquals(2, summary.files.size)
        assertEquals(ChangedFile("a.kt", "a.kt", 5, 1), summary.files[0])
        assertTrue(summary.files[1].binary)
        assertFalse(summary.files[1].oversized)
        assertNull(parseChangesSummary(summaryJson.replace("\"turn\":2", "\"turn\":0")))
        assertNull(parseChangesSummary(summaryJson.replace("\"binary\":true", "\"binary\":false")))
        assertNull(parseChangesSummary(summaryJson.replace("\"display\":\"a.kt\"", "\"display\":\"\"")))
        assertNull(parseChangesSummary("not-json"))
    }

    @Test
    fun parsesTextBinaryOversizedAndRejectsBadDiffs() {
        val text = parseChangesDiff(diffJson) as ChangesDiff.Text
        assertTrue(text.before)
        assertTrue(text.after)
        assertFalse(text.coarse)
        assertEquals(1, text.hunks.size)
        assertEquals(10, text.hunks[0].oldStart)
        assertEquals(listOf(" keep", "-old", "+new", "+added"), text.hunks[0].lines)
        assertTrue(parseChangesDiff("""{"kind":"binary","path":"b.bin","display":"b.bin"}""") is ChangesDiff.Binary)
        assertTrue(parseChangesDiff("""{"kind":"oversized","path":"c.txt","display":"../c.txt"}""") is ChangesDiff.Oversized)
        assertNull(parseChangesDiff(diffJson.replace("\" keep\"", "\"keep\"")))
        assertNull(parseChangesDiff(diffJson.replace("\"oldStart\":10", "\"oldStart\":-1")))
        assertNull(parseChangesDiff(diffJson.replace("\"before\":true", "\"before\":\"yes\"")))
        assertNull(parseChangesDiff("""{"kind":"other","path":"a","display":"a"}"""))
    }

    @Test
    fun parsesLiveHostSummaryAndDiffFixtures() {
        val liveSummary = """{"turn":1,"cwd":"/tmp/dsh-changes-repo","files":[{"path":"hello.txt","display":"hello.txt","added":1,"deleted":0}],"total":1,"added":1,"deleted":0}"""
        val summary = parseChangesSummary(liveSummary)!!
        assertEquals(1, summary.turn)
        assertEquals("/tmp/dsh-changes-repo", summary.cwd)
        assertEquals(1, summary.total)
        assertEquals(1, summary.added)
        assertEquals(0, summary.deleted)
        assertEquals(ChangedFile("hello.txt", "hello.txt", 1, 0), summary.files.single())

        val liveDiff = """{"kind":"text","path":"hello.txt","display":"hello.txt","before":true,"after":true,"hunks":[{"oldStart":1,"oldLines":1,"newStart":1,"newLines":2,"lines":[" alpha","+beta"]}],"coarse":false}"""
        val diff = parseChangesDiff(liveDiff) as ChangesDiff.Text
        assertEquals("hello.txt", diff.path)
        assertTrue(diff.before)
        assertTrue(diff.after)
        assertFalse(diff.coarse)
        assertEquals(DiffHunk(1, 1, 1, 2, listOf(" alpha", "+beta")), diff.hunks.single())
        assertEquals(
            listOf(DiffRow(DiffLineKind.Context, 1, 1, "alpha"), DiffRow(DiffLineKind.Add, null, 2, "beta")),
            diffRows(diff.hunks.single()),
        )
    }

    @Test
    fun computesUnifiedAndSplitRows() {
        val hunk = DiffHunk(10, 3, 10, 4, listOf(" keep", "-old", "+new", "+added", " tail"))
        val rows = diffRows(hunk)
        assertEquals(5, rows.size)
        assertEquals(DiffRow(DiffLineKind.Context, 10, 10, "keep"), rows[0])
        assertEquals(DiffRow(DiffLineKind.Del, 11, null, "old"), rows[1])
        assertEquals(DiffRow(DiffLineKind.Add, null, 11, "new"), rows[2])
        assertEquals(DiffRow(DiffLineKind.Add, null, 12, "added"), rows[3])
        assertEquals(DiffRow(DiffLineKind.Context, 12, 13, "tail"), rows[4])

        val split = splitRows(hunk)
        assertEquals(4, split.size)
        assertEquals(SplitCell(10, "keep", DiffLineKind.Context), split[0].left)
        assertEquals(SplitCell(10, "keep", DiffLineKind.Context), split[0].right)
        assertEquals(SplitCell(11, "old", DiffLineKind.Del), split[1].left)
        assertEquals(SplitCell(11, "new", DiffLineKind.Add), split[1].right)
        assertNull(split[2].left)
        assertEquals(SplitCell(12, "added", DiffLineKind.Add), split[2].right)
        assertEquals(SplitCell(12, "tail", DiffLineKind.Context), split[3].left)
        assertEquals(SplitCell(13, "tail", DiffLineKind.Context), split[3].right)
    }

    @Test
    fun truncatesRenderedHunksAtLimit() {
        val a = DiffHunk(1, 2, 1, 2, listOf(" a", " b"))
        val b = DiffHunk(10, 3, 10, 3, listOf(" c", " d", " e"))
        val (kept, truncated) = renderableDiffHunks(listOf(a, b), maxLines = 4)
        assertTrue(truncated)
        assertEquals(2, kept.size)
        assertEquals(listOf(" c", " d"), kept[1].lines)
        val (all, notTruncated) = renderableDiffHunks(listOf(a, b), maxLines = 5)
        assertFalse(notTruncated)
        assertEquals(listOf(a, b), all)
        assertEquals(listOf<DiffHunk>() to true, renderableDiffHunks(listOf(a), maxLines = 0))
    }

    @Test
    fun collectsDiffSidesForSyntaxHighlighting() {
        val diff = ChangesDiff.Text(
            path = "a.kt",
            display = "a.kt",
            before = true,
            after = true,
            coarse = false,
            hunks = listOf(DiffHunk(10, 3, 10, 4, listOf(" keep", "-old", "+new", "+added", " tail"))),
        )
        val unified = buildDiffEntries(diff, split = false)
        assertEquals(DiffSideLines(listOf(10, 11, 12), listOf("keep", "old", "tail")), collectDiffSide(unified, oldSide = true))
        assertEquals(DiffSideLines(listOf(10, 11, 12, 13), listOf("keep", "new", "added", "tail")), collectDiffSide(unified, oldSide = false))
        val split = buildDiffEntries(diff, split = true)
        assertEquals(listOf(10, 11, 12), collectDiffSide(split, oldSide = true).lineNumbers)
        assertEquals(listOf(10, 11, 12, 13), collectDiffSide(split, oldSide = false).lineNumbers)
    }

    @Test
    fun resolvesPathsAndAccumulatesWorkspaceChanges() {
        assertEquals("/work/a.kt", resolveChangesPath("/work/", "a.kt"))
        assertEquals("/tmp/b.bin", resolveChangesPath("/work", "/tmp/b.bin"))
        assertEquals("C:\\work\\a.kt", resolveChangesPath("C:\\work", "a.kt"))
        assertEquals("a.kt", resolveChangesPath("", "a.kt"))

        val records = JSONArray()
            .put(JSONObject().put("event", JSONObject().put("seq", 5).put("time", 1000L)
                .put("type", "workspace/changes").put("data", JSONObject().put("turn", 1))))
            .put(JSONObject().put("event", JSONObject().put("seq", 9).put("time", 2000L)
                .put("type", "workspace/changes").put("data", JSONObject().put("turn", 1))))
        val rows = parseChatSnapshot(records, null).state().rows.filter { it.kind == ChatRowKind.Changes }
        assertEquals(1, rows.size)
        assertEquals(9L, rows[0].changesSeq)
        assertEquals(1, rows[0].turn)
        assertEquals(9L, rows[0].seq)
    }
}
