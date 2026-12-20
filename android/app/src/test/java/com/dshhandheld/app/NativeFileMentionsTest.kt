package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeFileMentionsTest {
    private fun toolRow(turn: Int, name: String, args: String, done: Boolean = true, error: Boolean = false) = ChatRow(
        key = "t" + turn + ":" + name + ":" + args.hashCode(),
        seq = 1L,
        kind = ChatRowKind.Tool,
        turn = turn,
        toolName = name,
        toolArgs = args,
        toolDone = done,
        toolError = error,
    )

    @Test
    fun collectsMentionPathsPerTurnFromMutationsAndDeliverables() {
        val rows = listOf(
            toolRow(1, "write", "{\"file_path\":\"src/a.kt\",\"content\":\"x\"}"),
            toolRow(1, "edit", "{\"file_path\":\"src/a.kt\",\"old_string\":\"a\",\"new_string\":\"b\"}"),
            toolRow(1, "str_replace_editor", "{\"path\":\"docs/b.md\",\"command\":\"create\",\"file_text\":\"# b\"}"),
            toolRow(1, "str_replace_editor", "{\"path\":\"read.md\",\"command\":\"view\"}"),
            toolRow(1, "edit", "{\"file_path\":\"noop.kt\",\"old_string\":\"a\",\"new_string\":\"a\"}"),
            toolRow(1, "write", "{\"file_path\":\"bad.kt\"}", error = true),
            toolRow(1, "write", "{\"file_path\":\"pending.kt\"}", done = false),
            toolRow(1, "read", "{\"file_path\":\"readonly.kt\"}"),
            ChatRow(key = "d2", seq = 2L, kind = ChatRowKind.Deliverables, turn = 2, deliverables = listOf(NativeDeliverable("out/report.pdf", ""))),
        )
        val paths = fileMentionPathsByTurn(rows)
        assertEquals(listOf("src/a.kt", "docs/b.md"), paths[1])
        assertEquals(listOf("out/report.pdf"), paths[2])
    }

    @Test
    fun resolvesExactPathsAndUniqueBasenamesOnly() {
        val paths = listOf("src/a.kt", "lib/util_x.py", "dir/dup.kt", "other/dup.kt")
        assertEquals("src/a.kt", resolveFileMentionTarget("src/a.kt", paths))
        assertEquals("src/a.kt", resolveFileMentionTarget("a.kt", paths))
        assertEquals("lib/util_x.py", resolveFileMentionTarget("util_x.py", paths))
        assertNull(resolveFileMentionTarget("dup.kt", paths))
        assertNull(resolveFileMentionTarget("missing.kt", paths))
        assertNull(resolveFileMentionTarget("   ", paths))
    }

    @Test
    fun rewritesInlineCodeMentionsOutsideCodeFences() {
        val paths = listOf("src/a.kt", "lib/util_x.py", "dir/dup.kt", "other/dup.kt")
        val text = "See `src/a.kt` and `util_x.py`, keep `dup.kt` and `missing.kt`.\n" +
            "```kotlin\nval x = `src/a.kt`\n```\n" +
            "Done.\n"
        val out = rewriteMarkdownFileMentions(text, paths)
        assertTrue(out.contains("[src/a.kt](dsh-file:src%2Fa.kt)"))
        assertTrue(out.contains("[util\\_x.py](dsh-file:lib%2Futil_x.py)"))
        assertTrue(out.contains("keep `dup.kt` and `missing.kt`"))
        assertTrue(out.contains("val x = `src/a.kt`"))
        assertTrue(out.endsWith("Done.\n"))
        assertEquals(text, rewriteMarkdownFileMentions(text, emptyList()))
    }

    @Test
    fun encodesAndDecodesFileMentionUris() {
        val path = "src/my file#1.kt"
        val uri = encodeDshFileUri(path)
        assertTrue(uri.startsWith("dsh-file:"))
        assertEquals(path, decodeDshFileUri(uri))
        assertNull(decodeDshFileUri("https://example.com/x"))
    }
}
