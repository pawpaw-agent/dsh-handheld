package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    fun truncatedNoticeAppears() {
        show { SpreadsheetPreviewBody(workbook(truncated = true)) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        assertTrue(hasText("表格内容过多"))
    }
}
