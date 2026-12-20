package com.dshhandheld.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
class NativeFileMentionsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun markdownLinkOpensThroughProvidedUriHandler() {
        var opened = ""
        composeRule.setContent {
            CompositionLocalProvider(
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened = uri }
                },
            ) {
                DshMobileTheme {
                    MobileMarkdown("[docs](dsh-file:src%2Fa.kt)", imageContext = null)
                }
            }
        }
        composeRule.waitUntil(5_000) { hasText("docs") }
        composeRule.onNodeWithText("docs").performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals("dsh-file:src%2Fa.kt", opened) }
    }

    @Test
    fun rewrittenMentionRendersAsLink() {
        var opened = ""
        val markdown = rewriteMarkdownFileMentions("Open `src/a.kt` now", listOf("src/a.kt"))
        composeRule.setContent {
            CompositionLocalProvider(
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened = uri }
                },
            ) {
                DshMobileTheme { MobileMarkdown(markdown, imageContext = null) }
            }
        }
        composeRule.waitUntil(5_000) { hasText("src/a.kt") }
        composeRule.onNodeWithText("Open src/a.kt now").performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals("dsh-file:src%2Fa.kt", opened) }
    }
}
