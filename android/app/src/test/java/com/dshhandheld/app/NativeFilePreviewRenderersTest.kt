package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.snipme.highlights.model.SyntaxLanguage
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
class NativeFilePreviewRenderersTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { DshMobileTheme { content() } }
    }

    @Test
    fun markdownPreviewRendersFrontmatterFieldsAndBody() {
        show {
            MarkdownPreviewBody(
                text = "---\ntitle: Hello\ntags:\n  - a\n  - b\n---\n\n# Heading\n\nworld paragraph",
                imageContext = null,
                eof = true,
                loadingMore = false,
                moreError = null,
                onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("Heading") }
        assertTrue(hasText("title"))
        assertTrue(hasText("Hello"))
        assertTrue(hasText("- a\n- b"))
        assertTrue(hasText("world paragraph"))
        assertFalse(hasText("---\ntitle"))
    }

    @Test
    fun markdownPreviewFallsBackToVerbatimFrontmatter() {
        show { MarkdownPreviewBody(text = "---\n- a\n- b\n---\nbody", imageContext = null, eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("body") }
        assertTrue(hasText("- a\n- b"))
    }

    @Test
    fun codePreviewSeparatesLineNumberFromSelectedCode() {
        show { CodePreviewBody(text = "val a = 1\nval b = 2", languageName = "kt", syntax = SyntaxLanguage.KOTLIN, eof = true, loadingMore = false, moreError = null, onLoadMore = {}, wrap = true) }
        composeRule.waitUntil(5_000) { hasText("val a = 1") }
        assertTrue(hasText("val b = 2"))
        assertTrue(hasText("1"))
        assertFalse(hasText("1  val a = 1"))
    }

    @Test
    fun csvPreviewRendersTableCellsAndSortsByHeader() {
        show { CsvPreviewBody(text = "name,age\nAlice,30\nBob,5", delimiter = ',', eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Alice") }
        assertTrue(hasText("name"))
        assertTrue(hasText("30"))
        assertTrue(hasText("Bob"))
        composeRule.onNodeWithText("age").performClick()
        composeRule.waitUntil(5_000) { hasText("age ↑") }
        composeRule.onNodeWithText("age ↑").performClick()
        composeRule.waitUntil(5_000) { hasText("age ↓") }
        assertTrue(hasText("Bob"))
    }

    @Test
    fun htmlLinkOpensThroughUriHandler() {
        var opened = ""
        composeRule.setContent {
            CompositionLocalProvider(
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened = uri }
                },
            ) {
                DshMobileTheme {
                    HtmlPreviewBody(html = "<p><a href=\"https://example.com/x\">docs</a></p>", eof = true, loadingMore = false, moreError = null, onLoadMore = {})
                }
            }
        }
        composeRule.waitUntil(5_000) { hasText("docs") }
        composeRule.onNodeWithText("docs").performTouchInput { click(androidx.compose.ui.geometry.Offset(20f, 10f)) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals("https://example.com/x", opened) }
    }

    @Test
    fun htmlPreviewStripsScriptsKeepsAltAndRendersText() {
        show { HtmlPreviewBody(html = "<h2>Title</h2><p><b>Bold</b> <a href=\"https://example.com\">link</a> body</p><img alt=\"photo\" src=\"https://example.com/a.png\"><script>alert('xss')</script>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Title") }
        assertTrue(hasText("Bold"))
        assertTrue(hasText("link"))
        assertTrue(hasText("[图片: photo]"))
        assertFalse(hasText("alert('xss')"))
        assertFalse(hasText("a.png"))
    }
}
