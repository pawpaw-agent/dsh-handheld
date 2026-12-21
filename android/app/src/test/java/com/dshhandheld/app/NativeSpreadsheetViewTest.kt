package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35])
class NativeSpreadsheetViewTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { DshMobileTheme { content() } }
    }

    private fun workbook(truncated: Boolean = false) = SpreadsheetWorkbook(
        sheets = listOf(
            SpreadsheetSheet(
                "Sheet1",
                listOf(
                    listOf(SpreadsheetCell("Hello"), SpreadsheetCell("42", numeric = true)),
                    listOf(SpreadsheetCell("World"), SpreadsheetCell("#DIV/0!", error = true)),
                ),
            ),
            SpreadsheetSheet("Data", listOf(listOf(SpreadsheetCell("Second")))),
        ),
        truncated = truncated,
    )

    @Test
    fun spreadsheetShowsTabsHeadersAndCells() {
        show { SpreadsheetPreviewBody(workbook()) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        assertTrue(hasText("Sheet1"))
        assertTrue(hasText("Data"))
        assertTrue(hasText("42"))
        assertTrue(hasText("World"))
        assertTrue(hasText("A"))
        assertTrue(hasText("B"))
        assertTrue(hasText("1"))
    }

    @Test
    fun switchingSheetShowsItsCells() {
        show { SpreadsheetPreviewBody(workbook()) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        composeRule.onNodeWithText("Data").performClick()
        composeRule.waitUntil(5_000) { hasText("Second") }
        assertFalse(hasText("Hello"))
    }

    @Test
    fun cellDialogShowsFullContent() {
        show { SpreadsheetPreviewBody(workbook()) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        composeRule.onNodeWithText("Hello").performClick()
        composeRule.waitUntil(5_000) { hasText("复制内容") }
        assertTrue(hasText("A1"))
        assertTrue(hasText("关闭"))
    }

    @Test
    fun mergedCellShowsOnceAndDialogUsesRangeReference() {
        val merged = SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = "Merged",
                    rows = listOf(
                        listOf(
                            SpreadsheetCell("Header", align = SpreadsheetAlign.Center, fillColor = 0xFFFFFF00.toInt()),
                            SpreadsheetCell("x"),
                            SpreadsheetCell("y"),
                        ),
                        listOf(SpreadsheetCell("A"), SpreadsheetCell("B"), SpreadsheetCell("C"), SpreadsheetCell("Tall")),
                        listOf(SpreadsheetCell(""), SpreadsheetCell(""), SpreadsheetCell(""), SpreadsheetCell("")),
                    ),
                    columnWidths = listOf(20f, 10f, 10f, 10f),
                    merges = listOf(SpreadsheetMerge(0, 0, 0, 2), SpreadsheetMerge(1, 2, 3, 3)),
                ),
            ),
        )
        show { SpreadsheetPreviewBody(merged) }
        composeRule.waitUntil(5_000) { hasText("Header") }
        assertEquals(1, composeRule.onAllNodesWithText("Header").fetchSemanticsNodes().size)
        assertFalse(hasText("x"))
        assertTrue(hasText("Tall"))
        composeRule.onNodeWithText("Header").performClick()
        composeRule.waitUntil(5_000) { hasText("A1:C1") }
        assertTrue(hasText("复制内容"))
    }

    @Test
    fun dataBarHidesValueWhenShowValueDisabled() {
        val workbook = SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = "Bars",
                    rows = listOf(
                        listOf(
                            SpreadsheetCell(
                                "50",
                                numeric = true,
                                dataBarFraction = 0.5f,
                                dataBarColor = 0xFF638EC6.toInt(),
                                dataBarShowValue = false,
                            ),
                            SpreadsheetCell(
                                "Shown",
                                numeric = true,
                                dataBarFraction = 0.25f,
                                dataBarColor = 0xFF638EC6.toInt(),
                                dataBarShowValue = true,
                            ),
                        ),
                    ),
                    columnWidths = listOf(12f, 12f),
                ),
            ),
        )
        show { SpreadsheetPreviewBody(workbook) }
        composeRule.waitUntil(5_000) { hasText("Shown") }
        assertFalse(hasText("50"))
    }

    @Test
    fun verticalMergedCellSpansRowsAndDialogUsesRangeReference() {
        val workbook = SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = "Vertical",
                    rows = listOf(
                        listOf(SpreadsheetCell("Span"), SpreadsheetCell("X")),
                        listOf(SpreadsheetCell(""), SpreadsheetCell("Y")),
                        listOf(SpreadsheetCell("Z"), SpreadsheetCell("W")),
                    ),
                    merges = listOf(SpreadsheetMerge(0, 1, 0, 0)),
                ),
            ),
        )
        show { SpreadsheetPreviewBody(workbook) }
        composeRule.waitUntil(5_000) { hasText("Span") }
        assertEquals(1, composeRule.onAllNodesWithText("Span").fetchSemanticsNodes().size)
        assertTrue(hasText("X"))
        assertTrue(hasText("Y"))
        assertTrue(hasText("Z"))
        assertTrue(hasText("W"))
        composeRule.onNodeWithText("Span").performClick()
        composeRule.waitUntil(5_000) { hasText("A1:A2") }
        assertTrue(hasText("复制内容"))
    }

    @Test
    fun styledBordersStillRenderCellContent() {
        val workbook = SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = "Lines",
                    rows = listOf(
                        listOf(
                            SpreadsheetCell(
                                "Styled",
                                borderTop = 0xFF112233.toInt(),
                                borderTopStyle = SpreadsheetBorderStyle.Medium,
                                borderRight = 0xFF223344.toInt(),
                                borderRightStyle = SpreadsheetBorderStyle.Dashed,
                                borderBottom = 0xFF334455.toInt(),
                                borderBottomStyle = SpreadsheetBorderStyle.Dotted,
                                borderLeft = 0xFF445566.toInt(),
                                borderLeftStyle = SpreadsheetBorderStyle.Double,
                            ),
                        ),
                    ),
                ),
            ),
        )
        show { SpreadsheetPreviewBody(workbook) }
        composeRule.waitUntil(5_000) { hasText("Styled") }
    }

    @Test
    fun iconSetHidesValueWhenShowValueDisabledAndShowsGlyph() {
        val workbook = SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = "Icons",
                    rows = listOf(
                        listOf(
                            SpreadsheetCell(
                                "42",
                                numeric = true,
                                iconSet = "3Arrows",
                                iconSetLevel = 2,
                                iconSetCount = 3,
                                iconSetShowValue = false,
                            ),
                            SpreadsheetCell(
                                "77",
                                numeric = true,
                                iconSet = "3Arrows",
                                iconSetLevel = 0,
                                iconSetCount = 3,
                                iconSetShowValue = true,
                            ),
                        ),
                    ),
                    columnWidths = listOf(12f, 12f),
                ),
            ),
        )
        show { SpreadsheetPreviewBody(workbook) }
        composeRule.waitUntil(5_000) { hasText("↑") }
        assertFalse(hasText("42"))
        assertTrue(hasText("77"))
        assertTrue(hasText("↓"))
    }

    @Test
    fun truncatedNoticeAppears() {
        show { SpreadsheetPreviewBody(workbook(truncated = true)) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        assertTrue(hasText("表格内容过多"))
    }
}
