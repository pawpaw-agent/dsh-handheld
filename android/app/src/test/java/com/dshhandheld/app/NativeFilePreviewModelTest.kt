package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(listOf(FileRenderer.EXCEL), fileRenderersFor("sheet.xlsx"))
        assertEquals(listOf(FileRenderer.OFFICE), fileRenderersFor("report.docx"))
        assertEquals(listOf(FileRenderer.OFFICE), fileRenderersFor("slides.pptx"))
        assertEquals(listOf(FileRenderer.OFFICE), fileRenderersFor("legacy.doc"))
        assertEquals(listOf(FileRenderer.BINARY), fileRenderersFor("old.xls"))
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

    @Test
    fun splitsLeadingFrontmatterLikeWeb() {
        val split = splitFrontmatter("---\ntitle: Hello\n---\n# Body\n")!!
        assertEquals("title: Hello", split.source)
        assertEquals("# Body\n", split.body)
        assertEquals("title: Hello", splitFrontmatter("\uFEFF---\ntitle: Hello\n...\nbody")!!.source)
        val empty = splitFrontmatter("---\n---\nbody")!!
        assertEquals("", empty.source)
        assertEquals("body", empty.body)
        assertNull(splitFrontmatter("body\n---\ntitle: x\n---"))
        assertNull(splitFrontmatter("---\ntitle: x\nbody"))
        assertNull(splitFrontmatter("plain body"))
    }

    @Test
    fun parsesFrontmatterMappingFields() {
        val source = "title: \"Hello\"\ncount: 3 # comment\ntags:\n  - a\n  - b\ndesc: |\n  line1\n  line2\nfold: >\n  a\n  b\nflow: [a, b] # c\nquoted: 'it''s'"
        val fields = parseFrontmatterFields(source)!!
        assertEquals(listOf("title", "count", "tags", "desc", "fold", "flow", "quoted"), fields.map { it.key })
        assertEquals("Hello", fields[0].value)
        assertEquals("3", fields[1].value)
        assertEquals("- a\n- b", fields[2].value)
        assertTrue(fields[2].block)
        assertEquals("line1\nline2", fields[3].value)
        assertFalse(fields[3].block)
        assertEquals("a b", fields[4].value)
        assertEquals("[a, b]", fields[5].value)
        assertTrue(fields[5].block)
        assertEquals("it's", fields[6].value)
        assertEquals(true, parseFrontmatterFields("")?.isEmpty())
        assertNull(parseFrontmatterFields("- a\n- b"))
        assertNull(parseFrontmatterFields("title: \"unterminated"))
        assertNull(parseFrontmatterFields("not a mapping"))
    }

    @Test
    fun sortsCsvRowsByHeaderColumn() {
        val rows = listOf(listOf("name", "age"), listOf("Alice", "30"), listOf("Bob", "5"), listOf("Carol", "20"))
        val asc = sortCsvRows(rows, 1, true)
        assertEquals(listOf("Bob", "Carol", "Alice"), asc.drop(1).map { it[0] })
        val desc = sortCsvRows(rows, 0, false)
        assertEquals(listOf("Carol", "Bob", "Alice"), desc.drop(1).map { it[0] })
        assertEquals(listOf("name", "age"), asc.first())
    }

    @Test
    fun exposesPreviewMenuCapabilitiesAcrossRenderers() {
        val text = previewMenuCapabilities(FileRenderer.CODE, isTextState = true)
        assertTrue(text.copyContent)
        assertTrue(text.copyPath)
        assertTrue(text.download)
        assertTrue(text.wrap)
        assertTrue(text.autoRefresh)
        assertFalse(text.copyImage)
        assertTrue(text.openWith)
        val image = previewMenuCapabilities(FileRenderer.IMAGE, isTextState = false)
        assertFalse(image.copyContent)
        assertTrue(image.copyPath)
        assertTrue(image.download)
        assertFalse(image.wrap)
        assertTrue(image.copyImage)
        val binary = previewMenuCapabilities(FileRenderer.BINARY, isTextState = false)
        assertFalse(binary.copyContent)
        assertTrue(binary.copyPath)
        assertTrue(binary.download)
        assertFalse(binary.copyImage)
        val markdown = previewMenuCapabilities(FileRenderer.MARKDOWN, isTextState = true)
        assertTrue(markdown.copyContent)
        assertTrue(markdown.copyPath)
        assertTrue(markdown.download)
        assertFalse(markdown.wrap)
        assertTrue(text.share)
        assertTrue(binary.share)
        assertTrue(markdown.share)
    }

    @Test
    fun findsNonOverlappingPreviewRanges() {
        assertEquals(emptyList<IntRange>(), previewFindRanges("abc", ""))
        assertEquals(emptyList<IntRange>(), previewFindRanges("abc", "   "))
        assertEquals(emptyList<IntRange>(), previewFindRanges("", "a"))
        assertEquals(listOf(0..1, 6..7), previewFindRanges("ab xx AB", "ab"))
        assertEquals(listOf(0..1, 2..3), previewFindRanges("aaaa", "aa"))
        assertEquals(listOf(2..3), previewFindRanges("xxAb", "ab"))
        assertEquals(emptyList<IntRange>(), previewFindRanges("abc", "z"))
        assertEquals(listOf(1..2), previewFindRanges("x颜色y", "颜色"))
        assertEquals(3, previewFindMatchCount("aA a", "a"))
        assertEquals(0, previewFindMatchCount("abc", ""))
    }

    @Test
    fun findsPreviewLineIndicesForNavigation() {
        assertEquals(emptyList<Int>(), previewFindLineIndices("", "a"))
        assertEquals(emptyList<Int>(), previewFindLineIndices("a\nb", ""))
        assertEquals(listOf(0, 2), previewFindLineIndices("alpha\nbeta\nALPHA beta\na", "alpha"))
        assertEquals(listOf(1), previewFindLineIndices("xx\n颜色\nyy", "颜色"))
        assertEquals(emptyList<Int>(), previewFindLineIndices("abc\ndef", "xyz"))
        assertEquals(listOf(0), previewFindLineIndices("aaaa", "aa"))
    }

    @Test
    fun enablesPreviewFindForTextBackedRenderers() {
        assertTrue(previewFindAvailable(FileRenderer.CODE, true, listOf(FileRenderer.CODE, FileRenderer.TEXT)))
        assertTrue(previewFindAvailable(FileRenderer.TEXT, true, listOf(FileRenderer.TEXT)))
        assertTrue(previewFindAvailable(FileRenderer.MARKDOWN, true, listOf(FileRenderer.MARKDOWN, FileRenderer.TEXT)))
        assertTrue(previewFindAvailable(FileRenderer.HTML, true, listOf(FileRenderer.HTML, FileRenderer.TEXT)))
        assertTrue(previewFindAvailable(FileRenderer.CSV, true, listOf(FileRenderer.CSV, FileRenderer.TEXT)))
        assertTrue(previewFindAvailable(FileRenderer.SVG, true, listOf(FileRenderer.SVG, FileRenderer.TEXT)))
        assertTrue(!previewFindAvailable(FileRenderer.MARKDOWN, false, listOf(FileRenderer.MARKDOWN, FileRenderer.TEXT)))
        assertTrue(!previewFindAvailable(FileRenderer.IMAGE, true, listOf(FileRenderer.IMAGE)))
        assertTrue(!previewFindAvailable(FileRenderer.PDF, true, listOf(FileRenderer.PDF)))
        assertEquals(FileRenderer.CODE, previewFindRenderer(FileRenderer.CODE))
        assertEquals(FileRenderer.TEXT, previewFindRenderer(FileRenderer.TEXT))
        assertEquals(FileRenderer.TEXT, previewFindRenderer(FileRenderer.MARKDOWN))
        assertEquals(FileRenderer.TEXT, previewFindRenderer(FileRenderer.SVG))
    }

    @Test
    fun buildsCodePreviewLineNumbers() {
        assertEquals(0, previewCodeLineCount(""))
        assertEquals(1, previewCodeLineDigits(""))
        assertEquals("", previewCodeLineNumbers(""))
        assertEquals(1, previewCodeLineCount("a"))
        assertEquals(2, previewCodeLineCount("a\n"))
        assertEquals(2, previewCodeLineCount("a\nb"))
        assertEquals("1\n2", previewCodeLineNumbers("a\nb"))
        assertEquals(3, previewCodeLineCount("a\n\n"))
        assertEquals("1\n2\n3", previewCodeLineNumbers("a\n\n"))
        val hundred = (1..99).joinToString("\n") + "\n"
        assertEquals(3, previewCodeLineDigits(hundred))
        assertEquals(1, previewCodeLineDigits("a\nb"))
    }
}
