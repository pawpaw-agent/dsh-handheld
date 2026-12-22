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
    fun htmlSanitizerKeepsSafeImageSourcesAndDropsActiveContent() {
        val body = sanitizeHtmlPreview("<p><img src=\"img/a.png\" alt=\"Local\" onerror=\"x\"><img src=\"https://example.com/x.png\" alt=\"Remote\"><img src=\"javascript:alert(1)\" alt=\"Bad\"></p><script>alert(1)</script><iframe src=\"https://evil\"></iframe>")!!
        val images = body.select("img")
        val sources = images.map { it.attr("src") }
        assertTrue(sources.contains("img/a.png"))
        assertTrue(sources.contains("https://example.com/x.png"))
        assertFalse(sources.any { it.startsWith("javascript:") })
        assertFalse(images.any { it.hasAttr("onerror") })
        assertTrue(body.select("script").isEmpty())
        assertTrue(body.select("iframe").isEmpty())
    }

    @Test
    fun htmlImageOnlyParagraphShowsAltPlaceholderWithoutContext() {
        show { HtmlPreviewBody(html = "<p><img src=\"img/a.png\" alt=\"Diagram\"></p>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("[图片: Diagram]") }
    }

    @Test
    fun htmlHeadingAndTableCellImagesShowPlaceholders() {
        show {
            HtmlPreviewBody(
                html = "<h2>Head <img src=\"img/a.png\" alt=\"HeadPic\"></h2><table><tr><td>Cell <img src=\"img/b.png\" alt=\"CellPic\"></td></tr></table>",
                eof = true,
                loadingMore = false,
                moreError = null,
                onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("Head") }
        assertTrue(hasText("[图片: HeadPic]"))
        assertTrue(hasText("Cell"))
        assertTrue(hasText("[图片: CellPic]"))
    }

    @Test
    fun htmlListKeepsTextAndImagePlaceholders() {
        show { HtmlPreviewBody(html = "<ul><li>Item <img src=\"img/a.png\" alt=\"ListPic\"></li><li><img src=\"b.png\" alt=\"Only\"></li></ul>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Item") }
        assertTrue(hasText("[图片: ListPic]"))
        assertTrue(hasText("[图片: Only]"))
    }

    @Test
    fun htmlMixedParagraphKeepsTextAndImagePlaceholder() {
        show { HtmlPreviewBody(html = "<p>Before <img src=\"img/a.png\" alt=\"Inline\"> after</p>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("Before") }
        assertTrue(hasText("after"))
        assertTrue(hasText("[图片: Inline]"))
        assertFalse(hasText("a.png"))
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

    @Test
    fun htmlDetailsSummaryTogglesBody() {
        show { HtmlPreviewBody(html = "<details><summary>More</summary><p>Hidden body</p></details>", eof = true, loadingMore = false, moreError = null, onLoadMore = {}) }
        composeRule.waitUntil(5_000) { hasText("More") }
        assertFalse(hasText("Hidden body"))
        composeRule.onNodeWithText("More").performClick()
        composeRule.waitUntil(5_000) { hasText("Hidden body") }
    }

    @Test
    fun htmlSanitizerKeepsDetailsOpenAttribute() {
        val open = sanitizeHtmlPreview("<details open><summary>More</summary><p>Body</p></details>")!!
        val openDetails = open.selectFirst("details")!!
        assertTrue(openDetails.hasAttr("open"))
        assertEquals("More", openDetails.selectFirst("summary")!!.text())
        assertEquals("Body", openDetails.selectFirst("p")!!.text())
        val closed = sanitizeHtmlPreview("<details><summary>S</summary><p>B</p></details>")!!
        assertFalse(closed.selectFirst("details")!!.hasAttr("open"))
    }

    @Test
    fun htmlInlineSemanticTagsRenderText() {
        show {
            HtmlPreviewBody(
                html = "<p><u>Underline</u> <s>Strike</s> <del>Deleted</del> <ins>Inserted</ins> <mark>Marked</mark> <kbd>CtrlKey</kbd> <sub>SubOne</sub> <sup>SupTwo</sup> <small>SmallText</small> <cite>Citation</cite> <q>Quoted</q></p>",
                eof = true, loadingMore = false, moreError = null, onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("Underline") }
        listOf("Underline", "Strike", "Deleted", "Inserted", "Marked", "CtrlKey", "SubOne", "SupTwo", "SmallText", "Citation").forEach { word ->
            assertTrue("missing " + word, hasText(word))
        }
        assertTrue(hasText("Quoted"))
    }

    @Test
    fun htmlSanitizerKeepsSemanticInlineTags() {
        val body = sanitizeHtmlPreview("<p><u>U</u><s>S</s><del>D</del><ins>I</ins><mark>M</mark><kbd>K</kbd><samp>P</samp><var>V</var><abbr>A</abbr><cite>C</cite><q>Q</q><small>L</small><sub>1</sub><sup>2</sup></p>")!!
        val paragraph = body.selectFirst("p")!!
        listOf("u", "s", "del", "ins", "mark", "kbd", "samp", "var", "abbr", "cite", "q", "small", "sub", "sup").forEach { tag ->
            assertEquals("missing " + tag, 1, paragraph.select(tag).size)
        }
        assertEquals("US D I MKPVACQL12", paragraph.text())
    }

    @Test
    fun htmlHiddenElementsAreSkipped() {
        show {
            HtmlPreviewBody(
                html = "<p>Visible</p><p style=\"display:none\">HiddenStyle</p><p hidden>HiddenAttr</p><p>Before <span style=\"display:none\">HiddenInline</span>After</p><table><tr><td>Cell</td><td style=\"display:none\">HiddenCell</td></tr></table><ul><li>Item</li><li hidden>HiddenItem</li></ul>",
                eof = true, loadingMore = false, moreError = null, onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("Visible") }
        assertTrue(hasText("Before"))
        assertTrue(hasText("After"))
        assertFalse(hasText("HiddenStyle"))
        assertFalse(hasText("HiddenAttr"))
        assertFalse(hasText("HiddenInline"))
        assertFalse(hasText("HiddenCell"))
        assertFalse(hasText("HiddenItem"))
        assertTrue(hasText("Cell"))
        assertTrue(hasText("Item"))
    }

    @Test
    fun htmlSanitizerKeepsHiddenAttributeAndDisplayNoneStyle() {
        val body = sanitizeHtmlPreview("<div hidden><p>AttrHidden</p></div><p style=\"display: none; color: red\">StyleHidden</p>")!!
        val div = body.selectFirst("div")!!
        assertTrue(div.hasAttr("hidden"))
        val p = body.select("p").first { it.text() == "StyleHidden" }
        val style = parseHtmlStyleAttribute(p.attr("style"))
        assertTrue(style.hidden)
        assertEquals(0xFFFF0000.toInt(), style.color)
    }

    @Test
    fun htmlHiddenTableRowAndDetailsSummaryAreSkipped() {
        show {
            HtmlPreviewBody(
                html = "<table><tr hidden><td>HiddenRow</td></tr><tr><td>VisibleRow</td></tr></table><details><summary hidden>HiddenSummary</summary><p>DetailsBody</p></details><details><summary style=\"visibility:hidden\">HiddenSummaryTyped</summary><p>DetailsBody2</p></details>",
                eof = true, loadingMore = false, moreError = null, onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("VisibleRow") }
        assertFalse(hasText("HiddenRow"))
        assertFalse(hasText("HiddenSummary"))
        assertFalse(hasText("HiddenSummaryTyped"))
        assertTrue(hasText("DetailsBody"))
        assertTrue(hasText("DetailsBody2"))
    }

    @Test
    fun htmlBodyDisplayNoneShowsEmptyPage() {
        show {
            HtmlPreviewBody(
                html = "<style>body { display: none; }</style><p>BodyHidden</p>",
                eof = true, loadingMore = false, moreError = null, onLoadMore = {},
            )
        }
        composeRule.waitUntil(5_000) { hasText("空页面") }
        assertFalse(hasText("BodyHidden"))
    }
}
