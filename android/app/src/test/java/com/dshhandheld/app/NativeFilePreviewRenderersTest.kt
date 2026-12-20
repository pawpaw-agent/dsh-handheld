package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import dev.snipme.highlights.model.SyntaxLanguage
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
    fun markdownPreviewRendersHeadingAndParagraph() {
        show { MarkdownPreviewBody(text = "# Hello\n\nworld paragraph", imageContext = null, eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Hello") }
        assertTrue(hasText("world paragraph"))
    }

    @Test
    fun codePreviewShowsCodeAndLineNumbers() {
        show { CodePreviewBody(text = "val a = 1\nval b = 2", languageName = "kt", syntax = SyntaxLanguage.KOTLIN, eof = true, loadingMore = false, moreError = null, onLoadMore = {}, wrap = true) }
        composeRule.waitUntil(5_000) { hasText("val a = 1") }
        assertTrue(hasText("val b = 2"))
        assertTrue(hasText("1  val a = 1"))
    }

    @Test
    fun csvPreviewRendersTableCells() {
        show { CsvPreviewBody(text = "name,age\nAlice,30\nBob,25", delimiter = ',', eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Alice") }
        assertTrue(hasText("name"))
        assertTrue(hasText("30"))
        assertTrue(hasText("Bob"))
    }

    @Test
    fun htmlPreviewStripsScriptsAndRendersText() {
        show { HtmlPreviewBody(html = "<h2>Title</h2><p><b>Bold</b> body</p><script>alert('xss')</script><img src=x onerror=alert(1)>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Title") }
        assertTrue(hasText("Bold"))
        assertTrue(hasText("body"))
        assertFalse(hasText("alert('xss')"))
        assertFalse(hasText("onerror"))
    }
}
