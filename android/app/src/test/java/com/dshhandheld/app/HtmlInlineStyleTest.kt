package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlInlineStyleTest {
    @Test
    fun parsesSupportedInlineCssProperties() {
        val style = parseHtmlStyleAttribute(
            "color: #ff0000; background-color: rgba(0, 128, 255, 0.5); font-weight: 700; font-style: italic; text-decoration: underline line-through; text-align: center",
        )
        assertEquals(0xFFFF0000.toInt(), style.color)
        assertEquals(0x7F0080FF.toInt(), style.background)
        assertTrue(style.bold)
        assertTrue(style.italic)
        assertTrue(style.underline)
        assertTrue(style.strikeThrough)
        assertEquals("center", style.align)

        assertEquals(0xFFFF0000.toInt(), parseHtmlStyleAttribute("color: red").color)
        assertEquals(0xFFAABBCC.toInt(), parseCssColorValue("#abc"))
        assertEquals(0xFF80FF00.toInt(), parseCssColorValue("#80FF00"))
        assertEquals(0x44112233, parseCssColorValue("#11223344"))
        assertEquals(0xFF000000.toInt(), parseHtmlStyleAttribute("color: rgb(0,0,0)").color)
        assertTrue(parseHtmlStyleAttribute("font-weight: bold").bold)
        assertTrue(parseHtmlStyleAttribute("font-weight: 600").bold)
        assertEquals("left", parseHtmlStyleAttribute("text-align: start").align)
        assertEquals("right", parseHtmlStyleAttribute("text-align: end").align)
        assertEquals("center", parseHtmlStyleAttribute("text-align:center !important").align)
    }

    @Test
    fun ignoresUnsafeOrUnknownCssAndMergesInheritedStyles() {
        val unsafe = parseHtmlStyleAttribute(
            "background-image: url(javascript:alert(1)); color: expression(alert(1)); behavior: url(x); font-weight: 400; font-style: normal; text-decoration: none; text-align: justify; color: var(--x)",
        )
        assertNull(unsafe.color)
        assertNull(unsafe.background)
        assertFalse(unsafe.bold)
        assertFalse(unsafe.italic)
        assertFalse(unsafe.underline)
        assertFalse(unsafe.strikeThrough)
        assertNull(unsafe.align)
        assertFalse(htmlInlineStyleHasSpan(unsafe))

        val parent = HtmlInlineStyle(color = 0xFFFF0000.toInt(), bold = true, underline = true, align = "left")
        val child = parseHtmlStyleAttribute("color: #00ff00; font-style: italic; text-align: center")
        val merged = mergeHtmlInlineStyle(parent, child)
        assertEquals(0xFF00FF00.toInt(), merged.color)
        assertTrue(merged.bold)
        assertTrue(merged.underline)
        assertTrue(merged.italic)
        assertEquals("center", merged.align)
        assertTrue(htmlInlineStyleHasSpan(parent))
        assertFalse(htmlInlineStyleHasSpan(HtmlInlineStyle(align = "center")))
    }

    @Test
    fun sanitizeKeepsStyleAttributeAndDropsScriptsAndFrames() {
        val body = sanitizeHtmlPreview(
            "<p style=\"color:red; text-align:center\">Hello</p><script>alert(1)</script><iframe src=\"https://evil.example\"></iframe>",
        )!!
        val paragraph = body.selectFirst("p")!!
        assertTrue(paragraph.attr("style").contains("color:red"))
        assertTrue(paragraph.attr("style").contains("text-align:center"))
        assertEquals("Hello", paragraph.text())
        assertTrue(body.select("script").isEmpty())
        assertTrue(body.select("iframe").isEmpty())
    }
}
