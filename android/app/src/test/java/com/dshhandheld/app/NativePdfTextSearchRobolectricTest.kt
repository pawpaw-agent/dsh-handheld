package com.dshhandheld.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NativePdfTextSearchRobolectricTest {
    @Test
    fun extractsAndSearchesRealPdfText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PDFBoxResourceLoader.init(context.applicationContext)
        val file = File(context.cacheDir, "native-pdf-search-test.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(50f, 700f)
                stream.showText("Hello brown fox")
                stream.endText()
            }
            doc.save(file)
        }
        val searcher = PdfTextSearcher(context.applicationContext, file)
        try {
            assertTrue(searcher.available)
            assertEquals(1, searcher.pageCount)
            val pageText = searcher.pageText(0)
            assertNotNull(pageText)
            assertTrue(pageText!!.contains("Hello brown fox"))
            val hits = searcher.search("BROWN")
            assertEquals(1, hits.size)
            assertEquals(0, hits[0].pageIndex)
            assertTrue(hits[0].snippet.contains("brown", ignoreCase = true))
            assertTrue(searcher.search("missing word").isEmpty())
        } finally {
            searcher.close()
            file.delete()
        }
    }

    @Test
    fun readsPageTextForClipboardCopyAndReportsEmptyOrUnavailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PDFBoxResourceLoader.init(context.applicationContext)
        val file = File(context.cacheDir, "native-pdf-copy-test.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(50f, 700f)
                stream.showText("Text to copy")
                stream.endText()
            }
            doc.addPage(PDPage())
            doc.save(file)
        }
        try {
            val text = readPdfPageText(context.applicationContext, file, 0)
            assertTrue(text is PdfPageTextResult.Text)
            assertTrue((text as PdfPageTextResult.Text).text.contains("Text to copy"))
            assertTrue(readPdfPageText(context.applicationContext, file, 1) is PdfPageTextResult.Empty)
            assertTrue(readPdfPageText(context.applicationContext, file, 99) is PdfPageTextResult.Empty)
        } finally {
            file.delete()
        }

        val broken = File(context.cacheDir, "native-pdf-copy-broken.bin")
        broken.writeText("not a pdf")
        try {
            assertTrue(readPdfPageText(context.applicationContext, broken, 0) is PdfPageTextResult.Unavailable)
        } finally {
            broken.delete()
        }
    }
}
