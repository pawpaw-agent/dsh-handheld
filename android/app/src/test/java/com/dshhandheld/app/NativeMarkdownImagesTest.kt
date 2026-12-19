package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markdown 图片：把连续纯图片行/同一行的多张图拆成独立段落，避免行内占位裁切；代码围栏内原样保留。 */
class NativeMarkdownImagesTest {
    @Test
    fun consecutiveImageLinesBecomeIndependentParagraphs() {
        val input = "## 截图\n\n![图一](/tmp/a.png)\n![图二](/tmp/b.png)\n![图三](/tmp/c.png)\n\n说明文字"
        val output = normalizeMarkdownImages(input)
        val lines = output.lines()
        assertEquals("## 截图", lines.first())
        assertEquals(1, lines.count { it == "![图一](/tmp/a.png)" })
        assertEquals(1, lines.count { it == "![图二](/tmp/b.png)" })
        assertEquals(1, lines.count { it == "![图三](/tmp/c.png)" })
        val i1 = lines.indexOf("![图一](/tmp/a.png)")
        val i2 = lines.indexOf("![图二](/tmp/b.png)")
        val i3 = lines.indexOf("![图三](/tmp/c.png)")
        assertTrue(i2 > i1 && lines[i1 + 1].isEmpty() && lines[i2 - 1].isEmpty())
        assertTrue(i3 > i2 && lines[i2 + 1].isEmpty() && lines[i3 - 1].isEmpty())
        assertTrue(lines[i3 + 1].isEmpty())
        assertTrue(output.endsWith("说明文字"))
    }

    @Test
    fun multipleImagesOnOneLineSplitIntoParagraphs() {
        val output = normalizeMarkdownImages("![一](/tmp/a.png) ![二](/tmp/b.png)")
        val tokens = output.lines().filter { it.startsWith("![") }
        assertEquals(listOf("![一](/tmp/a.png)", "![二](/tmp/b.png)"), tokens)
        assertTrue(output.contains("![一](/tmp/a.png)\n\n![二](/tmp/b.png)"))
    }

    @Test
    fun inlineImageAndImageTextInsideCodeFenceAreUntouched() {
        val inline = "前文 ![图](/tmp/a.png) 后文"
        assertEquals(inline, normalizeMarkdownImages(inline))
        val ticks = "\u0060".repeat(3)
        val fenced = ticks + "markdown\n![图一](/tmp/a.png)\n![图二](/tmp/b.png)\n" + ticks
        assertEquals(fenced, normalizeMarkdownImages(fenced))
        val tilde = "~~~\n![图一](/tmp/a.png)\n![图二](/tmp/b.png)\n~~~"
        assertEquals(tilde, normalizeMarkdownImages(tilde))
    }

    @Test
    fun imageSourceResolvesLocalPathsAndKeepsUrls() {
        val cwd = "/home/xsj/Documents/ws"
        val home = "/home/xsj"
        assertEquals("/tmp/a.png", markdownImageSource("/tmp/a.png", cwd, home))
        assertEquals("/home/xsj/a.png", markdownImageSource("~/a.png", cwd, home))
        assertEquals(cwd + "/img/a.png", markdownImageSource("img/a.png", cwd, home))
        assertEquals("https://example.com/a.png", markdownImageSource("https://example.com/a.png", cwd, home))
        assertEquals("/tmp/a.png", markdownImageSource("file:///tmp/a.png", cwd, home))
    }

    @Test
    fun plainTextPassesThrough() {
        val plain = "普通文本\n第二行"
        assertEquals(plain, normalizeMarkdownImages(plain))
        assertFalse(normalizeMarkdownImages("无图片").contains("!["))
    }
}
