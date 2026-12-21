package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Termux 式终端选区纯逻辑单测（不依赖 Android/Robolectric）。 */
class NativeTerminalSelectionTest {
    private fun run(col: Int, span: Int, text: String) = TerminalRun(
        col = col, span = span, text = text, fg = 0xFF000000.toInt(), bg = 0xFF000000.toInt(), flags = 0,
    )

    private fun snapshot(): TerminalRenderSnapshot = TerminalRenderSnapshot(
        cols = 6,
        rows = 2,
        viewportRows = listOf(
            TerminalRenderRow(listOf(run(0, 3, "foo"), run(4, 2, "中"))),
            TerminalRenderRow(listOf(run(0, 3, "bar"))),
        ),
        defaultBg = 0xFFFFFFFF.toInt(),
        defaultFg = 0xFF000000.toInt(),
        cursorColor = 0xFF000000.toInt(),
        cursorCol = 0,
        cursorRow = 0,
        cursorVisible = true,
        cursorStyle = 0,
        scroll = 0,
        maxScroll = 0,
        altScreen = false,
        title = "test",
    )

    @Test
    fun rowCellsReconstructsSpacesAndWideContinuation() {
        val cells = snapshot().rowCells(0)
        assertEquals(listOf("f", "o", "o", " ", "中", ""), cells)
        assertEquals("foo 中", snapshot().rowText(0))
        assertEquals("foo 中", snapshot().rowText(0).trimEnd())
        assertEquals("f", snapshot().rowText(0, 0, 0))
        assertEquals("", snapshot().rowText(0, 6, 9))
        assertEquals("", snapshot().rowText(5))
    }

    @Test
    fun wordSelectionExpandsAndStopsAtWhitespace() {
        val snap = snapshot()
        val word = snap.wordSelectionAt(0, 1)
        assertEquals(TerminalCellPos(0, 0), word.anchor)
        assertEquals(TerminalCellPos(0, 2), word.focus)
        assertEquals("foo", snap.selectedText(word))

        val wide = snap.wordSelectionAt(0, 4)
        assertEquals(TerminalCellPos(0, 4), wide.anchor)
        assertEquals(TerminalCellPos(0, 5), wide.focus)
        assertEquals("中", snap.selectedText(wide))
        assertEquals("中", snap.selectedText(TerminalSelection(TerminalCellPos(0, 5), TerminalCellPos(0, 5))))
        assertEquals("中", snap.selectedText(TerminalSelection(TerminalCellPos(0, 4), TerminalCellPos(0, 4))))
    }

    @Test
    fun multiRowSelectionJoinsTrimmedLinesAndHandlesWideTail() {
        val snap = snapshot()
        val sel = TerminalSelection(TerminalCellPos(0, 4), TerminalCellPos(1, 2))
        assertEquals("中\nbar", snap.selectedText(sel))
        assertEquals(4..5, snap.selectionColumnRange(0, sel))
        assertEquals(0..2, snap.selectionColumnRange(1, sel))
        assertNull(snap.selectionColumnRange(2, sel))
    }

    @Test
    fun selectAllCoversViewportAndTrimsTrailingBlanks() {
        val snap = snapshot()
        val all = snap.selectAll()
        assertEquals(TerminalCellPos(0, 0), all.anchor)
        assertEquals(TerminalCellPos(1, 5), all.focus)
        assertEquals("foo 中\nbar", snap.selectedText(all))
        assertEquals("foo 中\nbar", snap.viewportText())
    }

    @Test
    fun normalizedSelectionSwapsReversedAnchor() {
        val snap = snapshot()
        val reversed = TerminalSelection(TerminalCellPos(1, 2), TerminalCellPos(0, 4))
        assertEquals(TerminalCellPos(0, 4), reversed.normalized().anchor)
        assertEquals(TerminalCellPos(1, 2), reversed.normalized().focus)
        assertEquals("中\nbar", snap.selectedText(reversed))
        assertEquals(4..5, snap.selectionColumnRange(0, reversed))
    }

    @Test
    fun blankCellSelectsSingleCell() {
        val snap = snapshot()
        val blank = snap.wordSelectionAt(0, 3)
        assertEquals(TerminalCellPos(0, 3), blank.anchor)
        assertEquals(TerminalCellPos(0, 3), blank.focus)
        assertEquals("", snap.selectedText(blank))
    }

    @Test
    fun extractsHttpUrlFromSelectionText() {
        assertEquals("https://example.com/a?b=1#c", terminalUrlFromSelection("https://example.com/a?b=1#c"))
        assertEquals("https://example.com/a", terminalUrlFromSelection("see https://example.com/a."))
        assertEquals("https://example.com/a", terminalUrlFromSelection("https://example.com/a)"))
        assertEquals("https://example.com/a_(b)", terminalUrlFromSelection("https://example.com/a_(b)"))
        assertEquals("HTTP://Example.com", terminalUrlFromSelection("HTTP://Example.com"))
        assertNull(terminalUrlFromSelection("not-a-url"))
        assertNull(terminalUrlFromSelection("ftp://example.com/a"))
        assertNull(terminalUrlFromSelection("http://"))
        assertNull(terminalUrlFromSelection("https://"))
        assertNull(terminalUrlFromSelection(""))
    }
}
