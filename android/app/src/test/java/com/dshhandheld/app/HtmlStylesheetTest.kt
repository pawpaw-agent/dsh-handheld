package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlStylesheetTest {
    @Test
    fun appliesSimpleStyleSheetSelectorsWithCascade() {
        val body = sanitizeHtmlPreview(
            """<html><head><style>
            /* comment */ p { color: blue; }
            .note { background-color: #ffff00; }
            p.note { font-weight: bold; }
            #lead { color: green; text-align: center; }
            .note, #other { font-style: italic; }
            div > p, a:hover, @media screen { p { color: red; } }
            </style></head><body>
            <p id="lead" class="note" style="color: red;">Hi</p>
            <p class="note">Other</p>
            <span>No style</span>
            <script>alert(1)</script>
            </body></html>""",
        )!!
        assertTrue(body.select("style").isEmpty())
        assertTrue(body.select("script").isEmpty())

        val paragraphs = body.select("p")
        assertEquals(2, paragraphs.size)
        val lead = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        // 内联 color:red 覆盖样式表 #lead 的 green。
        assertEquals(0xFFFF0000.toInt(), lead.color)
        assertTrue(lead.bold)
        assertTrue(lead.italic)
        assertEquals(0xFFFFFF00.toInt(), lead.background)
        assertEquals("center", lead.align)

        val other = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertEquals(0xFF0000FF.toInt(), other.color)
        assertTrue(other.bold)
        assertTrue(other.italic)
        assertEquals(0xFFFFFF00.toInt(), other.background)
        assertNull(other.align)

        // 不支持的选择器（子代/伪类/@media）不生效；无匹配元素保持无 style。
        assertTrue(body.selectFirst("span")!!.attr("style").isEmpty())
        assertEquals("No style", body.selectFirst("span")!!.text())
    }

    @Test
    fun parsesSupportedSelectorsAndIgnoresUnsafeDeclarations() {
        val rules = parseHtmlStyleSheet(
            """ .a.b, #id, p.note { color:red; } p > span, a:hover, @media print { color: blue; } .bad[title] { color: green; } """,
        )
        assertEquals(1, rules.size)
        assertEquals(listOf(20, 100, 11), rules[0].selectors.map { it.specificity })
        assertEquals("color:red", rules[0].declarations)

        val body = sanitizeHtmlPreview(
            "<style>p { background-image:url(javascript:alert(1)); color: expression(alert(1)); font-weight:bold; text-align:center; }</style><p>Safe</p>",
        )!!
        val style = parseHtmlStyleAttribute(body.selectFirst("p")!!.attr("style"))
        assertNull(style.color)
        assertNull(style.background)
        assertTrue(style.bold)
        assertEquals("center", style.align)
        assertEquals("Safe", body.selectFirst("p")!!.text())
    }
}
