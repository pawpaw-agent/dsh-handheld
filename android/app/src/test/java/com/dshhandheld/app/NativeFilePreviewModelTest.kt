package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeFilePreviewModelTest {
    @Test
    fun rendererOptionsFollowWebPreviewKinds() {
        assertEquals(listOf(FileRenderer.MARKDOWN, FileRenderer.TEXT), fileRenderersFor("README.md"))
        assertEquals(listOf(FileRenderer.HTML, FileRenderer.TEXT), fileRenderersFor("index.html"))
        assertEquals(listOf(FileRenderer.SVG, FileRenderer.TEXT), fileRenderersFor("logo.svg"))
        assertEquals(listOf(FileRenderer.CSV, FileRenderer.TEXT), fileRenderersFor("data.tsv"))
        assertEquals(listOf(FileRenderer.CODE, FileRenderer.TEXT), fileRenderersFor("Main.kt"))
        assertEquals(listOf(FileRenderer.IMAGE), fileRenderersFor("shot.png"))
        assertEquals(listOf(FileRenderer.PDF), fileRenderersFor("report.pdf"))
        assertEquals(listOf(FileRenderer.BINARY), fileRenderersFor("archive.zip"))
        assertEquals(listOf(FileRenderer.TEXT), fileRenderersFor("notes.unknown"))
        assertEquals(FileRenderer.MARKDOWN, defaultFileRenderer("README.md"))
        assertEquals('\t', csvDelimiterFor("data.tsv"))
        assertEquals(',', csvDelimiterFor("data.csv"))
    }

    @Test
    fun parsesQuotedMultilineCsv() {
        val csv = "name,note,count\r\nAlice,\"hello, world\",1\r\nBob,\"line1\nline2\",2\r\nCarol,\"say \"\"hi\"\"\",3"
        val rows = parseCsvRows(csv, ',')
        assertEquals(4, rows.size)
        assertEquals(listOf("name", "note", "count"), rows[0])
        assertEquals(listOf("Alice", "hello, world", "1"), rows[1])
        assertEquals(listOf("Bob", "line1\nline2", "2"), rows[2])
        assertEquals(listOf("Carol", "say \"hi\"", "3"), rows[3])
    }

    @Test
    fun handlesTrailingNewlineUnevenRowsAndTabs() {
        val rows = parseCsvRows("a,b\n1\n2,3,4\n", ',')
        assertEquals(3, rows.size)
        assertEquals(listOf("1"), rows[1])
        assertEquals(listOf("2", "3", "4"), rows[2])
        assertTrue(parseCsvRows("", ',').isEmpty())
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), parseCsvRows("a\tb\n1\t2\n", '\t'))
    }

    @Test
    fun mapsKnownCodeLanguages() {
        assertEquals(dev.snipme.highlights.model.SyntaxLanguage.KOTLIN, previewSyntaxLanguage("Main.kt"))
        assertEquals(dev.snipme.highlights.model.SyntaxLanguage.TYPESCRIPT, previewSyntaxLanguage("app.tsx"))
        assertEquals(dev.snipme.highlights.model.SyntaxLanguage.SHELL, previewSyntaxLanguage("run.sh"))
        assertNull(previewSyntaxLanguage("notes.txt"))
        assertEquals("kt", previewLanguageLabel("src/Main.kt"))
    }
}
