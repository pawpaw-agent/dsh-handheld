package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun distributesRowspanHeightsAcrossCoveredRows() {
        val first = HtmlTableCellPlacement(0, 0, 0, 1, 2)
        val otherA = HtmlTableCellPlacement(1, 0, 1, 1, 1)
        val otherB = HtmlTableCellPlacement(0, 1, 1, 1, 1)
        val third = HtmlTableCellPlacement(0, 2, 0, 1, 1)
        val placements = listOf(first, otherA, otherB, third)
        // rowSpan 单元格 100，两行基础各 20 -> 每行补 30 变成 50/50。
        assertEquals(
            listOf(50, 50, 10),
            htmlTableRowHeights(3, placements, mapOf(first to 100, otherA to 20, otherB to 20, third to 10)),
        )
        // rowSpan 单元格比已覆盖行更矮时，只按单行基础高度保留。
        assertEquals(
            listOf(40, 30, 10),
            htmlTableRowHeights(3, placements, mapOf(first to 10, otherA to 40, otherB to 30, third to 10)),
        )
        // 奇数差额按首行优先分配余数：100-30=70，两行 +35；若差额 71 -> 36/35。
        assertEquals(
            listOf(56, 55),
            htmlTableRowHeights(2, listOf(first), mapOf(first to 111)),
        )
        assertEquals(listOf(0, 0), htmlTableRowHeights(2, listOf(first), emptyMap()))
        // rowSpan 越界时截断到 rowCount。
        assertEquals(listOf(50, 50), htmlTableRowHeights(2, listOf(first), mapOf(first to 100)))
        assertEquals(emptyList<Int>(), htmlTableRowHeights(0, placements, mapOf(first to 100)))
    }

    @Test
    fun computesSpanHeightFromRowHeights() {
        val heights = listOf(20, 30, 40)
        assertEquals(50, htmlTableSpanHeight(heights, row = 0, rowSpan = 2))
        assertEquals(90, htmlTableSpanHeight(heights, row = 0, rowSpan = 3))
        assertEquals(30, htmlTableSpanHeight(heights, row = 1, rowSpan = 1))
        assertEquals(40, htmlTableSpanHeight(heights, row = 2, rowSpan = 5))
        assertEquals(0, htmlTableSpanHeight(heights, row = 5, rowSpan = 1))
        assertEquals(0, htmlTableSpanHeight(emptyList(), row = 0, rowSpan = 1))
    }

    @Test
    fun resolvesCellVerticalAlignments() {
        assertEquals(HtmlVerticalAlign.Top, htmlTableVerticalAlign(null, null))
        assertEquals(HtmlVerticalAlign.Middle, htmlTableVerticalAlign("middle", null))
        assertEquals(HtmlVerticalAlign.Middle, htmlTableVerticalAlign(" CENTER ", null))
        assertEquals(HtmlVerticalAlign.Bottom, htmlTableVerticalAlign("bottom", "top"))
        assertEquals(HtmlVerticalAlign.Middle, htmlTableVerticalAlign(null, "middle"))
        assertEquals(HtmlVerticalAlign.Bottom, htmlTableVerticalAlign("", "bottom"))
        assertEquals(HtmlVerticalAlign.Top, htmlTableVerticalAlign("baseline", null))
        assertEquals(HtmlVerticalAlign.Top, htmlTableVerticalAlign("weird", "weird"))
        assertEquals(HtmlVerticalAlign.Middle, htmlTableVerticalAlign("top", "top", "vertical-align: middle"))
        assertEquals(HtmlVerticalAlign.Bottom, htmlTableVerticalAlign(null, null, "color:red; vertical-align: bottom"))
        assertEquals(HtmlVerticalAlign.Bottom, htmlTableVerticalAlign("bottom", null, "vertical-align: baseline"))
        assertEquals(HtmlVerticalAlign.Middle, htmlTableVerticalAlign(null, "bottom", null, "vertical-align: middle"))
        assertEquals(HtmlVerticalAlign.Bottom, htmlTableVerticalAlign(null, "bottom", null, "vertical-align: baseline"))
    }

    @Test
    fun resolvesTableCellBackgrounds() {
        val fromStyle = htmlTableCellBackground("background-color: #ff0000", "#00ff00", "#0000ff", header = false)
        assertEquals(0xFFFF0000.toInt(), fromStyle.argb)
        assertTrue(!fromStyle.headerTint)
        val fromCellAttr = htmlTableCellBackground(null, "#00ff00", "#0000ff", header = false)
        assertEquals(0xFF00FF00.toInt(), fromCellAttr.argb)
        val fromRowAttr = htmlTableCellBackground(null, null, "#0000ff", header = false)
        assertEquals(0xFF0000FF.toInt(), fromRowAttr.argb)
        val headerDefault = htmlTableCellBackground(null, "bad", null, header = true)
        assertEquals(null, headerDefault.argb)
        assertTrue(headerDefault.headerTint)
        val bodyDefault = htmlTableCellBackground(null, null, null, header = false)
        assertEquals(null, bodyDefault.argb)
        assertTrue(!bodyDefault.headerTint)
        val styleWins = htmlTableCellBackground("background: rgb(1, 2, 3)", "#00ff00", "#0000ff", header = true)
        assertEquals(0xFF010203.toInt(), styleWins.argb)
        assertTrue(!styleWins.headerTint)
        val fromRowStyle = htmlTableCellBackground(null, null, "#0000ff", header = false, rowStyleRaw = "background-color: #112233")
        assertEquals(0xFF112233.toInt(), fromRowStyle.argb)
        val cellAttrBeatsRowStyle = htmlTableCellBackground(null, "#00ff00", null, header = false, rowStyleRaw = "background-color: #112233")
        assertEquals(0xFF00FF00.toInt(), cellAttrBeatsRowStyle.argb)
    }

    @Test
    fun parsesTableCellPaddingStyles() {
        val shorthand = parseHtmlStyleAttribute("padding: 4px 8px 10px 12px")
        assertEquals(4f, shorthand.paddingTopDp!!, 0.01f)
        assertEquals(8f, shorthand.paddingRightDp!!, 0.01f)
        assertEquals(10f, shorthand.paddingBottomDp!!, 0.01f)
        assertEquals(12f, shorthand.paddingLeftDp!!, 0.01f)
        val two = parseHtmlStyleAttribute("padding: 6px 10px")
        assertEquals(6f, two.paddingTopDp!!, 0.01f)
        assertEquals(10f, two.paddingRightDp!!, 0.01f)
        assertEquals(6f, two.paddingBottomDp!!, 0.01f)
        assertEquals(10f, two.paddingLeftDp!!, 0.01f)
        val three = parseHtmlStyleAttribute("padding: 1px 2px 3px")
        assertEquals(1f, three.paddingTopDp!!, 0.01f)
        assertEquals(2f, three.paddingRightDp!!, 0.01f)
        assertEquals(3f, three.paddingBottomDp!!, 0.01f)
        assertEquals(2f, three.paddingLeftDp!!, 0.01f)
        val override = parseHtmlStyleAttribute("padding: 4px; padding-left: 12px; padding-bottom: 0")
        assertEquals(4f, override.paddingTopDp!!, 0.01f)
        assertEquals(4f, override.paddingRightDp!!, 0.01f)
        assertEquals(0f, override.paddingBottomDp!!, 0.01f)
        assertEquals(12f, override.paddingLeftDp!!, 0.01f)
        val invalid = parseHtmlStyleAttribute("padding: 4px bad; padding: 10%")
        assertNull(invalid.paddingTopDp)
        assertEquals(48f, parseHtmlStyleAttribute("padding-top: 100px").paddingTopDp!!, 0.01f)
        assertEquals(8f, parseHtmlStyleAttribute("padding-top: 6pt").paddingTopDp!!, 0.01f)
        val defaults = htmlTableCellPadding(null)
        assertEquals(HtmlTableCellPadding(6f, 8f, 6f, 8f), defaults)
        val cell = htmlTableCellPadding("padding: 4px 10px; padding-right: 2px")
        assertEquals(4f, cell.topDp, 0.01f)
        assertEquals(2f, cell.rightDp, 0.01f)
        assertEquals(4f, cell.bottomDp, 0.01f)
        assertEquals(10f, cell.leftDp, 0.01f)
    }

    @Test
    fun parsesTableCellBorders() {
        val shorthand = parseHtmlStyleAttribute("border: 1px solid #ff0000")
        assertEquals(1f, shorthand.borderWidthDp!!, 0.01f)
        assertEquals(0xFFFF0000.toInt(), shorthand.borderColor)
        val colored = parseHtmlStyleAttribute("border: 2px dashed rgb(1, 2, 3)")
        assertEquals(2f, colored.borderWidthDp!!, 0.01f)
        assertEquals(0xFF010203.toInt(), colored.borderColor)
        val noBorder = parseHtmlStyleAttribute("border: none #00ff00")
        assertEquals(0f, noBorder.borderWidthDp!!, 0.01f)
        assertEquals(0xFF00FF00.toInt(), noBorder.borderColor)
        assertEquals(0f, parseHtmlStyleAttribute("border-style: hidden").borderWidthDp!!, 0.01f)
        assertEquals(2f, parseHtmlStyleAttribute("border-width: 2px").borderWidthDp!!, 0.01f)
        assertEquals(0xFF00FF00.toInt(), parseHtmlStyleAttribute("border-color: #00ff00").borderColor)
        assertEquals(4f, parseHtmlStyleAttribute("border: thick solid").borderWidthDp!!, 0.01f)
        assertEquals(8f, parseHtmlStyleAttribute("border: 100px solid").borderWidthDp!!, 0.01f)
        assertEquals(0f, parseHtmlStyleAttribute("border: 0").borderWidthDp!!, 0.01f)
        val bad = parseHtmlStyleAttribute("border: 10% solid")
        assertNull(bad.borderWidthDp)
        assertNull(bad.borderColor)
        val defaults = htmlTableCellBorder(null)
        assertEquals(0.5f, defaults.widthDp, 0.01f)
        assertNull(defaults.colorArgb)
        val cell = htmlTableCellBorder("border: 1px solid #ff0000")
        assertEquals(1f, cell.widthDp, 0.01f)
        assertEquals(0xFFFF0000.toInt(), cell.colorArgb)
        val merged = mergeHtmlInlineStyle(parseHtmlStyleAttribute("border-color: red; border-width: 1px"), parseHtmlStyleAttribute("border: 2px solid #00ff00"))
        assertEquals(2f, merged.borderWidthDp!!, 0.01f)
        assertEquals(0xFF00FF00.toInt(), merged.borderColor)
        val perSide = parseHtmlStyleAttribute("border-top: 1px solid #ff0000; border-bottom: 3px solid #ff0000; border-left: 0")
        assertEquals(1f, perSide.borderTopWidthDp!!, 0.01f)
        assertEquals(3f, perSide.borderBottomWidthDp!!, 0.01f)
        assertEquals(0f, perSide.borderLeftWidthDp!!, 0.01f)
        assertNull(perSide.borderRightWidthDp)
        val widths = parseHtmlStyleAttribute("border-width: 1px 2px 3px")
        assertEquals(1f, widths.borderTopWidthDp!!, 0.01f)
        assertEquals(2f, widths.borderRightWidthDp!!, 0.01f)
        assertEquals(3f, widths.borderBottomWidthDp!!, 0.01f)
        assertEquals(2f, widths.borderLeftWidthDp!!, 0.01f)
        val borderAfterTop = parseHtmlStyleAttribute("border-top: 4px solid; border: 1px solid")
        assertNull(borderAfterTop.borderTopWidthDp)
        val topAfterBorder = parseHtmlStyleAttribute("border: 1px solid; border-top: 4px solid")
        assertEquals(4f, topAfterBorder.borderTopWidthDp!!, 0.01f)
        assertEquals(1f, topAfterBorder.borderWidthDp!!, 0.01f)
        val noneStyle = parseHtmlStyleAttribute("border-style: none")
        assertEquals(0f, noneStyle.borderTopWidthDp!!, 0.01f)
        assertEquals(0f, noneStyle.borderLeftWidthDp!!, 0.01f)
        val cellSides = htmlTableCellBorder("border: 1px solid; border-top: 2px solid")
        assertFalse(cellSides.isUniform())
        assertEquals(2f, cellSides.top(), 0.01f)
        assertEquals(1f, cellSides.right(), 0.01f)
        val uniform = htmlTableCellBorder("border: 1px solid")
        assertTrue(uniform.isUniform())
        assertEquals(1f, uniform.top(), 0.01f)
        val sideColor = parseHtmlStyleAttribute("border: 1px solid #112233; border-top: 2px solid #ff0000")
        assertEquals(0xFF112233.toInt(), sideColor.borderColor)
        assertEquals(0xFFFF0000.toInt(), sideColor.borderTopColor)
        assertNull(sideColor.borderRightColor)
        val sideOnly = parseHtmlStyleAttribute("border-top: 3px solid #abcdef")
        assertEquals(0xFFABCDEF.toInt(), sideOnly.borderTopColor)
        assertNull(sideOnly.borderColor)
        val colorShorthand = parseHtmlStyleAttribute("border-color: #ff0000 #00ff00 rgb(0, 0, 255)")
        assertEquals(0xFFFF0000.toInt(), colorShorthand.borderColor)
        assertEquals(0xFFFF0000.toInt(), colorShorthand.borderTopColor)
        assertEquals(0xFF00FF00.toInt(), colorShorthand.borderRightColor)
        assertEquals(0xFF0000FF.toInt(), colorShorthand.borderBottomColor)
        assertEquals(0xFF00FF00.toInt(), colorShorthand.borderLeftColor)
        val longhand = parseHtmlStyleAttribute("border-top-color: #010203; border-left-color: #040506")
        assertEquals(0xFF010203.toInt(), longhand.borderTopColor)
        assertEquals(0xFF040506.toInt(), longhand.borderLeftColor)
        assertNull(longhand.borderColor)
        val overrideColor = parseHtmlStyleAttribute("border-color: #ff0000 #00ff00; border-top-color: #0000ff")
        assertEquals(0xFF0000FF.toInt(), overrideColor.borderTopColor)
        assertEquals(0xFF00FF00.toInt(), overrideColor.borderRightColor)
        val resetColor = parseHtmlStyleAttribute("border-top-color: #0000ff; border-color: #123456")
        assertNull(resetColor.borderTopColor)
        assertEquals(0xFF123456.toInt(), resetColor.borderColor)
        val borderReset = parseHtmlStyleAttribute("border-top: 1px solid red; border: 1px solid blue")
        assertNull(borderReset.borderTopColor)
        assertEquals(0xFF0000FF.toInt(), borderReset.borderColor)
        val cellColors = htmlTableCellBorder("border: 1px solid #112233; border-top: 2px solid #ff0000")
        assertFalse(cellColors.isUniform())
        assertEquals(0xFF112233.toInt(), cellColors.rightColor())
        assertEquals(0xFFFF0000.toInt(), cellColors.topColor())
        val sameColors = htmlTableCellBorder("border: 1px solid #ff0000; border-top: 1px solid #ff0000")
        assertTrue(sameColors.isUniform())
        assertEquals(0xFFFF0000.toInt(), sameColors.uniformColor())
        assertEquals("dashed", colored.borderTopStyle)
        assertEquals("dashed", colored.borderRightStyle)
        assertEquals("dashed", colored.borderBottomStyle)
        assertEquals("dashed", colored.borderLeftStyle)
        val styleShorthand = parseHtmlStyleAttribute("border-style: solid dashed dotted")
        assertEquals("solid", styleShorthand.borderTopStyle)
        assertEquals("dashed", styleShorthand.borderRightStyle)
        assertEquals("dotted", styleShorthand.borderBottomStyle)
        assertEquals("dashed", styleShorthand.borderLeftStyle)
        val sideStyle = parseHtmlStyleAttribute("border: 1px solid; border-top-style: dotted")
        assertEquals("dotted", sideStyle.borderTopStyle)
        assertEquals("solid", sideStyle.borderRightStyle)
        val bottomNone = parseHtmlStyleAttribute("border: 1px solid; border-bottom-style: none")
        assertEquals("none", bottomNone.borderBottomStyle)
        assertEquals(0f, bottomNone.borderBottomWidthDp!!, 0.01f)
        assertEquals("solid", bottomNone.borderTopStyle)
        val styleReset = parseHtmlStyleAttribute("border-top: 2px dashed; border: 1px solid")
        assertEquals("solid", styleReset.borderTopStyle)
        val doubleStyle = parseHtmlStyleAttribute("border: 1px double")
        assertEquals("solid", doubleStyle.borderTopStyle)
        val dashedCell = htmlTableCellBorder("border: 1px dashed")
        assertTrue(dashedCell.isUniform())
        assertEquals("dashed", dashedCell.uniformStyle())
        assertEquals("dashed", dashedCell.topStyle())
        val mixedStyleCell = htmlTableCellBorder("border: 1px solid; border-right-style: dotted")
        assertFalse(mixedStyleCell.isUniform())
        assertEquals("solid", mixedStyleCell.topStyle())
        assertEquals("dotted", mixedStyleCell.rightStyle())
    }

    @Test
    fun blockBorderDefaultsToZeroAndMapsStyle() {
        val plain = htmlBlockBorder(parseHtmlStyleAttribute(""))
        assertTrue(plain.isUniform())
        assertEquals(0f, plain.top())
        val styled = htmlBlockBorder(parseHtmlStyleAttribute("border: 2px dashed #ff0000; border-left-style: dotted; border-bottom-width: 3px"))
        assertEquals(2f, styled.top())
        assertEquals(2f, styled.right())
        assertEquals(3f, styled.bottom())
        assertEquals("dotted", styled.leftStyle())
        assertEquals("dashed", styled.topStyle())
        assertEquals(0xFFFF0000.toInt(), styled.uniformColor())
        assertFalse(styled.isUniform())
        val longhand = htmlBlockBorder(parseHtmlStyleAttribute("border-top-width: 1px; border-left-width: 4px; border-bottom-width: 0; border-right-width: 2px"))
        assertEquals(1f, longhand.top())
        assertEquals(2f, longhand.right())
        assertEquals(0f, longhand.bottom())
        assertEquals(4f, longhand.left())
        assertEquals(3f, htmlBlockBorder(parseHtmlStyleAttribute("border-width: 2px 2px 3px 2px")).bottom())
    }

    @Test
    fun htmlHrLineUsesBorderOrBackground() {
        val plain = htmlHrLine(parseHtmlStyleAttribute(""))
        assertTrue(plain.visible)
        assertEquals(0.5f, plain.widthDp)
        assertNull(plain.colorArgb)
        assertEquals("solid", plain.lineStyle)
        val styled = htmlHrLine(parseHtmlStyleAttribute("border-top: 2px dashed #112233"))
        assertTrue(styled.visible)
        assertEquals(2f, styled.widthDp)
        assertEquals(0xFF112233.toInt(), styled.colorArgb)
        assertEquals("dashed", styled.lineStyle)
        val bgOnly = htmlHrLine(parseHtmlStyleAttribute("background: #ff0000"))
        assertTrue(bgOnly.visible)
        assertEquals(1f, bgOnly.widthDp)
        assertEquals(0xFFFF0000.toInt(), bgOnly.colorArgb)
        val hidden = htmlHrLine(parseHtmlStyleAttribute("border: none"))
        assertFalse(hidden.visible)
        assertEquals(0f, hidden.widthDp)
        val bgWithNone = htmlHrLine(parseHtmlStyleAttribute("border: none; background: #00ff00"))
        assertTrue(bgWithNone.visible)
        assertEquals(1f, bgWithNone.widthDp)
        assertEquals(0xFF00FF00.toInt(), bgWithNone.colorArgb)
    }

    @Test
    fun listStyleTypeMapsBulletsAndInherits() {
        assertEquals("•", htmlListBullet(null))
        assertEquals("•", htmlListBullet("disc"))
        assertEquals("◦", htmlListBullet("circle"))
        assertEquals("▪", htmlListBullet("square"))
        assertEquals("", htmlListBullet("none"))
        assertEquals("◦", htmlListBullet(" CIRCLE "))
        assertEquals("•", htmlListBullet("decimal"))
        assertEquals("disc", parseHtmlStyleAttribute("list-style-type: disc").listStyleType)
        assertEquals("circle", parseHtmlStyleAttribute("list-style-type: CIRCLE").listStyleType)
        assertEquals("square", parseHtmlStyleAttribute("list-style-type: square").listStyleType)
        assertEquals("none", parseHtmlStyleAttribute("list-style-type: none").listStyleType)
        assertNull(parseHtmlStyleAttribute("list-style-type: decimal").listStyleType)
        assertEquals(
            "circle",
            mergeHtmlInlineStyle(
                parseHtmlStyleAttribute("list-style-type: disc"),
                parseHtmlStyleAttribute("list-style-type: circle"),
            ).listStyleType,
        )
    }

    @Test
    fun htmlQuoteBarDefaultsAndUsesLeftBorder() {
        val plain = htmlQuoteBar(parseHtmlStyleAttribute(""))
        assertTrue(plain.visible)
        assertEquals(2f, plain.widthDp)
        assertNull(plain.colorArgb)
        assertEquals("solid", plain.lineStyle)
        val styled = htmlQuoteBar(parseHtmlStyleAttribute("border-left: 4px dashed #ff0000"))
        assertTrue(styled.visible)
        assertEquals(4f, styled.widthDp)
        assertEquals(0xFFFF0000.toInt(), styled.colorArgb)
        assertEquals("dashed", styled.lineStyle)
        val uniform = htmlQuoteBar(parseHtmlStyleAttribute("border: 1px solid #00ff00"))
        assertTrue(uniform.visible)
        assertEquals(1f, uniform.widthDp)
        assertEquals(0xFF00FF00.toInt(), uniform.colorArgb)
        val hidden = htmlQuoteBar(parseHtmlStyleAttribute("border: none"))
        assertFalse(hidden.visible)
        assertEquals(0f, hidden.widthDp)
        val zeroLeft = htmlQuoteBar(parseHtmlStyleAttribute("border-left-width: 0"))
        assertFalse(zeroLeft.visible)
        assertEquals(0f, zeroLeft.widthDp)
        val widthOnly = htmlQuoteBar(parseHtmlStyleAttribute("border-left-width: 3px"))
        assertTrue(widthOnly.visible)
        assertEquals(3f, widthOnly.widthDp)
        assertNull(widthOnly.colorArgb)
        assertEquals("solid", widthOnly.lineStyle)
    }

    @Test
    fun htmlTableFillsSmallColumnTables() {
        assertEquals(300f, htmlTableWidthDp(2, 200f), 0.01f)
        assertEquals(320f, htmlTableWidthDp(2, 320f), 0.01f)
        assertEquals(360f, htmlTableWidthDp(2, 360f), 0.01f)
        assertEquals(600f, htmlTableWidthDp(3, 600f), 0.01f)
        assertEquals(600f, htmlTableWidthDp(4, 360f), 0.01f)
        assertEquals(750f, htmlTableWidthDp(5, 1000f), 0.01f)
        assertEquals(150f, htmlTableWidthDp(0, 300f), 0.01f)
        assertEquals(180f, htmlTableCellWidthDp(2, 360f), 0.01f)
        assertEquals(150f, htmlTableCellWidthDp(2, 200f), 0.01f)
        assertEquals(150f, htmlTableCellWidthDp(5, 1000f), 0.01f)
        assertEquals(300f, htmlTableWidthDp(2, Float.NaN), 0.01f)
        assertEquals(600f, htmlTableWidthDp(4, Float.POSITIVE_INFINITY), 0.01f)
    }

    @Test
    fun orderedListStartDefaultsAndClamps() {
        assertEquals(1, htmlOrderedListStart(null))
        assertEquals(1, htmlOrderedListStart(""))
        assertEquals(1, htmlOrderedListStart("   "))
        assertEquals(1, htmlOrderedListStart("abc"))
        assertEquals(1, htmlOrderedListStart("0"))
        assertEquals(1, htmlOrderedListStart("-3"))
        assertEquals(3, htmlOrderedListStart("3"))
        assertEquals(3, htmlOrderedListStart(" 3 "))
        assertEquals(1_000_000, htmlOrderedListStart("999999999"))
        assertEquals(1, htmlOrderedListStart("7.0"))
        assertNull(htmlOrderedListValue(null))
        assertNull(htmlOrderedListValue("abc"))
        assertNull(htmlOrderedListValue("7.0"))
        assertEquals(3, htmlOrderedListValue("3"))
        assertEquals(3, htmlOrderedListValue(" 3 "))
        assertEquals(-2, htmlOrderedListValue("-2"))
        assertEquals(1_000_000, htmlOrderedListValue("999999999"))
        assertEquals(-1_000_000, htmlOrderedListValue("-999999999"))
    }

    @Test
    fun parsesCaptionAlignment() {
        assertEquals(HtmlCaptionAlign.Center, htmlCaptionAlign(null, null))
        assertEquals(HtmlCaptionAlign.Center, htmlCaptionAlign("", ""))
        assertEquals(HtmlCaptionAlign.Start, htmlCaptionAlign("text-align: left", null))
        assertEquals(HtmlCaptionAlign.End, htmlCaptionAlign("text-align: right", null))
        assertEquals(HtmlCaptionAlign.Center, htmlCaptionAlign("text-align: center", null))
        assertEquals(HtmlCaptionAlign.End, htmlCaptionAlign(null, "right"))
        assertEquals(HtmlCaptionAlign.Start, htmlCaptionAlign(null, "left"))
        assertEquals(HtmlCaptionAlign.End, htmlCaptionAlign("text-align: right", "left"))
        assertEquals(HtmlCaptionAlign.Start, htmlCaptionAlign("text-align: left", "right"))
        assertEquals(HtmlCaptionAlign.End, htmlCaptionAlign("", "end"))
        assertEquals(HtmlCaptionAlign.Start, htmlCaptionAlign("", "start"))
        assertEquals("bottom", parseHtmlStyleAttribute("caption-side: bottom").captionSide)
        assertEquals("top", parseHtmlStyleAttribute("caption-side: top").captionSide)
        assertNull(parseHtmlStyleAttribute("caption-side: left").captionSide)
        assertFalse(htmlCaptionAtBottom(null))
        assertFalse(htmlCaptionAtBottom("caption-side: top"))
        assertTrue(htmlCaptionAtBottom("caption-side: bottom"))
    }
}
