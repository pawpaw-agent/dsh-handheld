package com.dshhandheld.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class NativeMessageFeedbackUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun tail(rating: String?) = ChatTurnTail(
        turn = 1,
        anchorRowKey = "a1",
        text = "final answer",
        messageId = "m1",
    )

    @Test
    fun selectedRatingShowsRetractDescriptionAndOtherRatingEmits() {
        var clicked: String? = null
        composeRule.setContent {
            DshMobileTheme {
                ChatTurnActionsRow(
                    tail = tail("positive"),
                    onCopy = {},
                    onBranch = {},
                    onBranchUnavailable = {},
                    feedbackRating = "positive",
                    onFeedback = { clicked = it },
                )
            }
        }
        composeRule.onNodeWithContentDescription("取消标记").fetchSemanticsNode()
        composeRule.onNodeWithContentDescription("有问题的回答").performClick()
        composeRule.runOnIdle { assertEquals("negative", clicked) }
    }

    @Test
    fun unmarkedFeedbackUsesPlainDescriptionsAndEmitsPositive() {
        var clicked: String? = null
        composeRule.setContent {
            DshMobileTheme {
                ChatTurnActionsRow(
                    tail = tail(null),
                    onCopy = {},
                    onBranch = {},
                    onBranchUnavailable = {},
                    feedbackRating = null,
                    onFeedback = { clicked = it },
                )
            }
        }
        composeRule.onNodeWithContentDescription("好的回答").performClick()
        composeRule.runOnIdle { assertEquals("positive", clicked) }
        composeRule.runOnIdle { assertNull(clicked?.takeIf { it == "negative" }) }
    }
}
