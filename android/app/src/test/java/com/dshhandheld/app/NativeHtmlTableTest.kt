package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeHtmlTableTest {
    @Test
    fun parsesClampedTableSpans() {
        assertEquals(2, htmlTableSpan("2"))
        assertEquals(1, htmlTableSpan("0"))
        assertEquals(1, htmlTableSpan("-3"))
        assertEquals(HTML_TABLE_MAX_SPAN, htmlTableSpan("999"))
        assertEquals(1, htmlTableSpan("x"))
        assertEquals(1, htmlTableSpan(""))
    }

    @Test
    fun laysOutBasicTable() {
        val layout = layoutHtmlTable(listOf(listOf(HtmlTableCellSpan(1, 1), HtmlTableCellSpan(1, 1)), listOf(HtmlTableCellSpan(1, 1), HtmlTableCellSpan(1, 1))))
        assertEquals(2, layout.colCount)
        assertEquals(listOf(0, 1, 0, 1), layout.placements.map { it.col })
        assertEquals(listOf(0, 0, 1, 1), layout.placements.map { it.row })
        assertEquals(listOf(0, 1, 0, 1), layout.placements.map { it.cellIndex })
    }

    @Test
    fun handlesColspanAndRowspanOccupancy() {
        val colspan = layoutHtmlTable(listOf(listOf(HtmlTableCellSpan(2, 1)), listOf(HtmlTableCellSpan(1, 1), HtmlTableCellSpan(1, 1))))
        assertEquals(2, colspan.colCount)
        assertEquals(HtmlTableCellPlacement(0, 0, 0, 2, 1), colspan.placements[0])
        assertEquals(HtmlTableCellPlacement(0, 1, 0, 1, 1), colspan.placements[1])
        assertEquals(HtmlTableCellPlacement(1, 1, 1, 1, 1), colspan.placements[2])

        val rowspan = layoutHtmlTable(
            listOf(
                listOf(HtmlTableCellSpan(1, 2), HtmlTableCellSpan(1, 1)),
                listOf(HtmlTableCellSpan(1, 1)),
                listOf(HtmlTableCellSpan(1, 1)),
            ),
        )
        assertEquals(2, rowspan.colCount)
        assertEquals(0, rowspan.placements[0].col)
        assertEquals(2, rowspan.placements[0].rowSpan)
        assertEquals(1, rowspan.placements[1].col)
        // 第二行第 0 列被 rowspan 占用，唯一单元格放到第 1 列。
        assertEquals(1, rowspan.placements[2].row)
        assertEquals(1, rowspan.placements[2].col)
        // rowspan 只覆盖两行，第三行第 0 列重新可用。
        assertEquals(2, rowspan.placements[3].row)
        assertEquals(0, rowspan.placements[3].col)
        assertEquals(0, rowspan.placements[3].cellIndex)
    }

    @Test
    fun clampsInvalidSpansAndSupportsEmptyRows() {
        val layout = layoutHtmlTable(
            listOf(
                emptyList(),
                listOf(HtmlTableCellSpan(0, 0), HtmlTableCellSpan(99, 1)),
            ),
        )
        assertEquals(HTML_TABLE_MAX_SPAN + 1, layout.colCount)
        assertEquals(1, layout.placements[0].colSpan)
        assertEquals(1, layout.placements[0].rowSpan)
        assertEquals(HTML_TABLE_MAX_SPAN, layout.placements[1].colSpan)
        assertEquals(1, layout.placements[1].row)

        val empty = layoutHtmlTable(listOf(emptyList(), emptyList()))
        assertEquals(0, empty.colCount)
        assertEquals(0, empty.placements.size)
    }
}
