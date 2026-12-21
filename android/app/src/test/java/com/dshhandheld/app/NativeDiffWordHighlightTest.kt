package com.dshhandheld.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeDiffWordHighlightTest {
    private fun texts(text: String, ranges: List<IntRange>): List<String> =
        ranges.map { text.substring(it.first, it.last + 1) }

    @Test
    fun tokenizesIntoReconstructableWordsWhitespaceAndPunctuation() {
        val tokens = diffWordTokens("const a = 1;")
        assertEquals(listOf("const", " ", "a", " ", "=", " ", "1", ";"), tokens)
        assertEquals("const a = 1;", tokens.joinToString(""))
        assertTrue(diffWordTokens("").isEmpty())
        assertEquals("  foo_bar(x,y)", diffWordTokens("  foo_bar(x,y)").joinToString(""))
    }

    @Test
    fun computesWordRangesForInsertionsAndReplacements() {
        val (oldInsert, newInsert) = wordDiffRanges("hello world", "hello brave world")
        assertTrue(oldInsert.isEmpty())
        assertEquals(listOf("brave"), texts("hello brave world", newInsert))

        val (oldReplace, newReplace) = wordDiffRanges("const a = 1;", "const b = 2;")
        assertEquals(listOf("a", "1"), texts("const a = 1;", oldReplace))
        assertEquals(listOf("b", "2"), texts("const b = 2;", newReplace))

        val unchanged = wordDiffRanges("same line", "same line")
        assertTrue(unchanged.first.isEmpty())
        assertTrue(unchanged.second.isEmpty())

        // 纯空白变化不标记。
        val whitespace = wordDiffRanges("a b", "a  b")
        assertTrue(whitespace.first.isEmpty())
        assertTrue(whitespace.second.isEmpty())

        // 删除整段前缀/后缀。
        val (oldDelete, newDelete) = wordDiffRanges("remove me keep", "keep")
        assertEquals(listOf("remove", "me"), texts("remove me keep", oldDelete))
        assertTrue(newDelete.isEmpty())
    }

    @Test
    fun collectsHighlightsForUnifiedAndSplitEntries() {
        val oldRow = DiffRow(DiffLineKind.Del, 3, null, "const a = 1;")
        val newRow = DiffRow(DiffLineKind.Add, null, 3, "const b = 2;")
        val unified = collectWordHighlights(
            listOf(
                DiffEntry.HunkHeader("@@ -3 +3 @@"),
                DiffEntry.Unified(oldRow),
                DiffEntry.Unified(newRow),
            ),
            split = false,
        )
        assertEquals(listOf("a", "1"), texts("const a = 1;", unified.old.getValue(3)))
        assertEquals(listOf("b", "2"), texts("const b = 2;", unified.new.getValue(3)))

        val split = collectWordHighlights(
            listOf(
                DiffEntry.Split(
                    SplitRow(
                        left = SplitCell(5, "x = 1", DiffLineKind.Del),
                        right = SplitCell(5, "x = 2", DiffLineKind.Add),
                    ),
                ),
                DiffEntry.Split(
                    SplitRow(
                        left = SplitCell(6, "same", DiffLineKind.Context),
                        right = SplitCell(6, "same", DiffLineKind.Context),
                    ),
                ),
            ),
            split = true,
        )
        assertEquals(listOf("1"), texts("x = 1", split.old.getValue(5)))
        assertEquals(listOf("2"), texts("x = 2", split.new.getValue(5)))
        assertFalse(split.old.containsKey(6))
        assertFalse(split.new.containsKey(6))

        // 未配对的 Del 行与 context 分隔的块不会产生区间。
        val unpaired = collectWordHighlights(
            listOf(
                DiffEntry.Unified(DiffRow(DiffLineKind.Del, 1, null, "only old")),
                DiffEntry.Unified(DiffRow(DiffLineKind.Context, 2, 1, "context")),
                DiffEntry.Unified(DiffRow(DiffLineKind.Add, null, 2, "only new")),
            ),
            split = false,
        )
        assertTrue(unpaired.old.isEmpty())
        assertTrue(unpaired.new.isEmpty())
    }

    @Test
    fun overlaysWordBackgroundWhilePreservingExistingSyntaxSpan() {
        val base = AnnotatedString.Builder("hello brave world").apply {
            addStyle(SpanStyle(color = Color.Red), 0, 5)
        }.toAnnotatedString()
        val result = applyDiffWordHighlights(base, "hello brave world", listOf(6..10), Color.Yellow)
        assertEquals("hello brave world", result.text)
        assertTrue(result.spanStyles.any { it.start == 0 && it.end == 5 && it.item.color == Color.Red })
        assertTrue(result.spanStyles.any { it.start == 6 && it.end == 11 && it.item.background == Color.Yellow })
        assertFalse(base.spanStyles.any { it.start == 6 && it.end == 11 })

        val plain = applyDiffWordHighlights(null, "plain", null, Color.Green)
        assertEquals("plain", plain.text)
        assertTrue(plain.spanStyles.isEmpty())
    }
}
