package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownRendererTest {

    @Test
    fun `plain paragraph stays one block`() {
        assertEquals(
            listOf(MarkdownBlock.Paragraph(listOf(MarkdownSpan("hello world")))),
            parseMarkdown("hello world"),
        )
    }

    @Test
    fun `headings use their level`() {
        val blocks = parseMarkdown("# One\n\n### Three")
        assertEquals(2, blocks.size)
        assertEquals(MarkdownBlock.Heading(1, listOf(MarkdownSpan("One"))), blocks[0])
        assertEquals(MarkdownBlock.Heading(3, listOf(MarkdownSpan("Three"))), blocks[1])
    }

    @Test
    fun `fenced code preserves lines and language`() {
        val blocks = parseMarkdown("before\n\n```kotlin\nval x = 1\nprintln(x)\n```\n\nafter")
        assertEquals(3, blocks.size)
        assertEquals(MarkdownBlock.Paragraph(listOf(MarkdownSpan("before"))), blocks[0])
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1\nprintln(x)", code.code)
        assertEquals(MarkdownBlock.Paragraph(listOf(MarkdownSpan("after"))), blocks[2])
    }

    @Test
    fun `unordered and ordered lists parse items`() {
        val blocks = parseMarkdown("- first\n- second\n\n1. one\n2. two")
        assertEquals(4, blocks.size)
        assertEquals(MarkdownBlock.BulletItem(listOf(MarkdownSpan("first"))), blocks[0])
        assertEquals(MarkdownBlock.BulletItem(listOf(MarkdownSpan("second"))), blocks[1])
        assertEquals(MarkdownBlock.OrderedItem(1, listOf(MarkdownSpan("one"))), blocks[2])
        assertEquals(MarkdownBlock.OrderedItem(2, listOf(MarkdownSpan("two"))), blocks[3])
    }

    @Test
    fun `inline bold italic and code spans`() {
        val blocks = parseMarkdown("hello **bold** and *italic* and `code`")
        val paragraph = blocks.single() as MarkdownBlock.Paragraph
        assertEquals(
            listOf(
                MarkdownSpan("hello "),
                MarkdownSpan("bold", bold = true),
                MarkdownSpan(" and "),
                MarkdownSpan("italic", italic = true),
                MarkdownSpan(" and "),
                MarkdownSpan("code", code = true),
            ),
            paragraph.spans,
        )
    }

    @Test
    fun `unmatched markers stay literal`() {
        val blocks = parseMarkdown("a **b and `c")
        assertEquals(listOf(MarkdownBlock.Paragraph(listOf(MarkdownSpan("a **b and `c")))), blocks)
    }

    @Test
    fun `blank lines separate paragraphs and blank source is empty`() {
        assertEquals(2, parseMarkdown("one\n\ntwo").size)
        assertTrue(parseMarkdown("   \n\n").isEmpty())
    }
}