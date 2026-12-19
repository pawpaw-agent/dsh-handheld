package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markdown 图片：纯图片行拆成独立图片组（web imageButton 行内换行），代码围栏/内联图片/普通文本保持文本段。 */
class NativeMarkdownImagesTest {
    @Test
    fun consecutiveImageLinesFormOneGroup() {
        val input = "## 截图\n\n![图一](/tmp/a.png)\n![图二](/tmp/b.png)\n![图三](/tmp/c.png)\n\n已提交基线。"
        val segments = splitMarkdownImageGroups(input)
        assertEquals(3, segments.size)
        val text1 = segments[0] as MarkdownSegment.Text
        assertEquals("## 截图", text1.text)
        val images = segments[1] as MarkdownSegment.Images
        assertEquals(
            listOf(
                MarkdownImageToken("图一", "/tmp/a.png"),
                MarkdownImageToken("图二", "/tmp/b.png"),
                MarkdownImageToken("图三", "/tmp/c.png"),
            ),
            images.images,
        )
        val text2 = segments[2] as MarkdownSegment.Text
        assertEquals("已提交基线。", text2.text)
    }

    @Test
    fun multipleImagesOnOneLineFormOneGroup() {
        val segments = splitMarkdownImageGroups("![一](/tmp/a.png) ![二](/tmp/b.png)")
        assertEquals(1, segments.size)
        val images = segments.single() as MarkdownSegment.Images
        assertEquals(
            listOf(MarkdownImageToken("一", "/tmp/a.png"), MarkdownImageToken("二", "/tmp/b.png")),
            images.images,
        )
    }

    @Test
    fun imagesSeparatedByBlankLinesAreSeparateParagraphGroups() {
        val segments = splitMarkdownImageGroups("![一](/tmp/a.png)\n![二](/tmp/b.png)\n\n![三](/tmp/c.png)")
        assertEquals(2, segments.size)
        assertEquals(2, (segments[0] as MarkdownSegment.Images).images.size)
        assertEquals(listOf(MarkdownImageToken("三", "/tmp/c.png")), (segments[1] as MarkdownSegment.Images).images)
        assertTrue(segments.none { it is MarkdownSegment.Text })
    }

    @Test
    fun inlineAndFencedImagesStayInTextSegments() {
        val inline = "前文 ![图](/tmp/a.png) 后文"
        val inlineSegments = splitMarkdownImageGroups(inline)
        assertEquals(listOf(MarkdownSegment.Text(inline)), inlineSegments)

        val ticks = "\u0060".repeat(3)
        val fenced = "说明\n\n" + ticks + "markdown\n![图一](/tmp/a.png)\n![图二](/tmp/b.png)\n" + ticks + "\n\n结尾"
        val fencedSegments = splitMarkdownImageGroups(fenced)
        assertEquals(1, fencedSegments.size)
        assertEquals(fenced, (fencedSegments.single() as MarkdownSegment.Text).text)
    }

    @Test
    fun plainTextWithoutImagesIsSingleTextSegment() {
        val plain = "普通文本\n第二行\n\n![未闭合图片"
        assertEquals(listOf(MarkdownSegment.Text(plain)), splitMarkdownImageGroups(plain))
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
        assertTrue(markdownImageUnsupported("data:image/png;base64,AAAA"))
        assertTrue(markdownImageUnsupported("dsh-resource://file/abc"))
        assertEquals("图一", markdownImageAltText(MarkdownImageToken("图一", "/tmp/a.png")))
        assertEquals("/tmp/a.png", markdownImageAltText(MarkdownImageToken("", "/tmp/a.png")))
    }
}
