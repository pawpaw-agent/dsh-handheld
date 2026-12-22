package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.json.JSONObject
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
class NativeQuestionTakeoverTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { DshMobileTheme { content() } }
    }

    @Test
    fun rendersPlanReviewDetailAndTogglesPreview() {
        val request = JSONObject(
            """{"questions":[{"id":"plan-review","header":"Plan review","question":"Approve this plan and leave plan mode?","detail":"# Plan Title\n\nPlan body line","intent":{"kind":"plan-review"},"options":[{"label":"Approve"},{"label":"Keep planning"}]}]}""",
        )
        show {
            MobileQuestionTakeover(
                interaction = NativeInteraction("e1", "user-questions/request", request),
                busy = false,
                onSubmit = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("Approve") }
        assertTrue(hasText("计划内容"))
        assertTrue(hasText("Plan Title"))
        assertTrue(hasText("Plan body line"))
        assertTrue(hasText("收起"))
        composeRule.onNodeWithText("收起").performClick()
        composeRule.waitUntil(5_000) { !hasText("Plan body line") }
        assertFalse(hasText("Plan Title"))
        assertTrue(hasText("展开全文"))
        composeRule.onNodeWithText("展开全文").performClick()
        composeRule.waitUntil(5_000) { hasText("Plan body line") }
    }
}
