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

    @Test
    fun parsesHslModernRgbNamedAndTransparentColors() {
        assertEquals(0xFFFF0000.toInt(), parseCssColorValue("hsl(0, 100%, 50%)"))
        assertEquals(0xFF00FF00.toInt(), parseCssColorValue("hsl(120, 100%, 50%)"))
        assertEquals(0xFF0000FF.toInt(), parseCssColorValue("hsl(240 100% 50%)"))
        assertEquals(0xFF00FFFF.toInt(), parseCssColorValue("hsl(0.5turn 100% 50%)"))
        assertEquals(0xFF00FFFF.toInt(), parseCssColorValue("hsl(200grad 100% 50%)"))
        assertEquals(0xFF00FFFF.toInt(), parseCssColorValue("hsl(3.14159265rad 100% 50%)"))
        assertEquals(0x7FFF0000.toInt(), parseCssColorValue("hsla(0, 100%, 50%, 0.5)"))
        assertEquals(0x3F00FF00.toInt(), parseCssColorValue("hsl(120 100% 50% / 25%)"))
        assertEquals(0xFF808080.toInt(), parseCssColorValue("hsl(0 0% 50%)"))
        assertEquals(0xFFFF0000.toInt(), parseCssColorValue("rgb(255 0 0)"))
        assertEquals(0x7FFF0000.toInt(), parseCssColorValue("rgb(255 0 0 / 50%)"))
        assertEquals(0xFFFF0000.toInt(), parseCssColorValue("rgba(100%, 0%, 0%, 1)"))
        assertEquals(0x00000000, parseCssColorValue("transparent"))
        assertEquals(0xFFDC143C.toInt(), parseCssColorValue("crimson"))
        assertEquals(0xFF90EE90.toInt(), parseCssColorValue("lightgreen"))
        assertEquals(0xFFF5DEB3.toInt(), parseCssColorValue("wheat"))
        assertNull(parseCssColorValue("hsl(360 101% 50%)"))
        assertNull(parseCssColorValue("hsl(10 20% 30)"))
        assertNull(parseCssColorValue("rgb(256 0 0)"))
        assertNull(parseCssColorValue("rgb(0 0)"))
        assertNull(parseCssColorValue("hsla(0 10% 10% / 2)"))
        assertNull(parseCssColorValue("notacolor"))
        val style = parseHtmlStyleAttribute("color: hsl(120 100% 50%); background-color: hsl(0 100% 50% / 20%)")
        assertEquals(0xFF00FF00.toInt(), style.color)
        assertEquals(0x33FF0000, style.background)
    }

    @Test
    fun parsesFontFamilyMonospaceAndLetterSpacing() {
        assertTrue(parseHtmlStyleAttribute("font-family: monospace").monospace)
        assertTrue(parseHtmlStyleAttribute("font-family: Menlo, Consolas, monospace").monospace)
        assertTrue(parseHtmlStyleAttribute("font-family: 'Courier New', serif").monospace)
        assertTrue(parseHtmlStyleAttribute("font-family: ui-monospace").monospace)
        assertFalse(parseHtmlStyleAttribute("font-family: Arial, sans-serif").monospace)
        assertFalse(parseHtmlStyleAttribute("font-family: serif").monospace)
        assertEquals(1f, parseHtmlStyleAttribute("letter-spacing: 1px").letterSpacingSp!!, 0.001f)
        assertEquals(1f, parseHtmlStyleAttribute("letter-spacing: 0.75pt").letterSpacingSp!!, 0.001f)
        assertEquals(1.5f, parseHtmlStyleAttribute("font-size: 10px; letter-spacing: 0.15em").letterSpacingSp!!, 0.001f)
        assertEquals(1.6f, parseHtmlStyleAttribute("letter-spacing: 0.1rem").letterSpacingSp!!, 0.001f)
        assertEquals(-1f, parseHtmlStyleAttribute("letter-spacing: -1px").letterSpacingSp!!, 0.001f)
        assertEquals(20f, parseHtmlStyleAttribute("letter-spacing: 30px").letterSpacingSp!!, 0.001f)
        assertEquals(-2f, parseHtmlStyleAttribute("letter-spacing: -10px").letterSpacingSp!!, 0.001f)
        assertEquals(0f, parseHtmlStyleAttribute("letter-spacing: 0").letterSpacingSp!!, 0.001f)
        assertNull(parseHtmlStyleAttribute("letter-spacing: normal").letterSpacingSp)
        assertNull(parseHtmlStyleAttribute("letter-spacing: 1ch").letterSpacingSp)
        assertTrue(htmlInlineStyleHasSpan(HtmlInlineStyle(monospace = true)))
        assertTrue(htmlInlineStyleHasSpan(HtmlInlineStyle(letterSpacingSp = 0.5f)))
        assertFalse(htmlInlineStyleHasSpan(HtmlInlineStyle()))
        val merged = mergeHtmlInlineStyle(HtmlInlineStyle(monospace = true, letterSpacingSp = 0.5f), HtmlInlineStyle())
        assertTrue(merged.monospace)
        assertEquals(0.5f, merged.letterSpacingSp!!, 0.001f)
    }

    @Test
    fun parsesHiddenAndDisplayNone() {
        assertTrue(parseHtmlStyleAttribute("display: none").hidden)
        assertTrue(parseHtmlStyleAttribute("DISPLAY:NONE; color: red").hidden)
        assertFalse(parseHtmlStyleAttribute("display: block").hidden)
        assertFalse(parseHtmlStyleAttribute("display:inline").hidden)
        assertFalse(parseHtmlStyleAttribute("color: red").hidden)
        val merged = mergeHtmlInlineStyle(HtmlInlineStyle(hidden = true), HtmlInlineStyle(color = 0xFFFF0000.toInt()))
        assertTrue(merged.hidden)
        assertEquals(0xFFFF0000.toInt(), merged.color)
        assertFalse(mergeHtmlInlineStyle(HtmlInlineStyle(), HtmlInlineStyle(hidden = true)).hidden == false)
        assertFalse(htmlInlineStyleHasSpan(HtmlInlineStyle(hidden = true)))
    }

    @Test
    fun parsesVisibilityHiddenAsHidden() {
        assertTrue(parseHtmlStyleAttribute("visibility: hidden").hidden)
        assertTrue(parseHtmlStyleAttribute("VISIBILITY: COLLAPSE").hidden)
        assertFalse(parseHtmlStyleAttribute("visibility: visible").hidden)
        assertTrue(parseHtmlStyleAttribute("visibility: hidden; color: red").hidden)
        assertFalse(parseHtmlStyleAttribute("visibility: inherit").hidden)
    }

    @Test
    fun normalizesLegacyAlignAttribute() {
        assertEquals("left", htmlLegacyAlignAttribute("left"))
        assertEquals("left", htmlLegacyAlignAttribute(" START "))
        assertEquals("center", htmlLegacyAlignAttribute("center"))
        assertEquals("right", htmlLegacyAlignAttribute("right"))
        assertEquals("right", htmlLegacyAlignAttribute("end"))
        assertNull(htmlLegacyAlignAttribute("justify"))
        assertNull(htmlLegacyAlignAttribute(""))
        assertNull(htmlLegacyAlignAttribute(null))
    }
}
