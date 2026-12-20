package com.dshhandheld.app

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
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
class NativePdfPreviewUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pageJumpDialogValidatesInputAndReportsClampedPage() {
        var jumped: Int? = null
        composeRule.setContent {
            DshMobileTheme {
                PdfPageJumpDialog(
                    pageCount = 10,
                    currentPage = 3,
                    onJump = { jumped = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("跳转页码").fetchSemanticsNode()
        composeRule.onNodeWithText("共 10 页").fetchSemanticsNode()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("99")
        composeRule.onNodeWithText("跳转").performClick()
        composeRule.runOnIdle { assertEquals(10, jumped) }
    }
}
