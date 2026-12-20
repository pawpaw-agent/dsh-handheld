package com.dshhandheld.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class NativeOfficeFontNoticeUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun bannerShowsCountAndIsClickable() {
        var clicked = false
        composeRule.setContent {
            DshMobileTheme {
                OfficeMissingFontsBanner(
                    fonts = listOf("SimSun", "Calibri"),
                    onClick = { clicked = true },
                )
            }
        }
        composeRule.waitUntil(5_000) { hasText("缺少 2 个字体") }
        composeRule.onNodeWithText("缺少 2 个字体，版式可能与原文档不同").performClick()
        composeRule.runOnIdle { assertTrue(clicked) }
    }

    @Test
    fun dialogListsFontsAndCopyAction() {
        composeRule.setContent {
            DshMobileTheme { OfficeMissingFontsDialog(listOf("SimSun", "Calibri"), onDismiss = {}) }
        }
        composeRule.waitUntil(5_000) { hasText("缺少字体") }
        assertTrue(hasText("SimSun"))
        assertTrue(hasText("Calibri"))
        assertTrue(hasText("共 2 个字体"))
        assertTrue(hasText("复制字体列表"))
    }
}
