package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativePdfPreviewTest {
    @Test
    fun pinchZoomMultipliesAndClamps() {
        assertEquals(2f, pdfZoomAfterPinch(1f, 2f), 0.001f)
        assertEquals(3f, pdfZoomAfterPinch(2f, 2f), 0.001f)
        assertEquals(0.5f, pdfZoomAfterPinch(1f, 0.1f), 0.001f)
        assertEquals(1f, pdfZoomAfterPinch(1f, 1f), 0.001f)
        assertEquals(0.5f, pdfZoomAfterPinch(0.5f, 0.5f), 0.001f)
    }

    @Test
    fun pageJumpParsesDigitsAndClampsToRange() {
        assertEquals(5, clampPdfPage(" 5 ", 10))
        assertEquals(10, clampPdfPage("99", 10))
        assertEquals(1, clampPdfPage("0", 10))
        assertEquals(1, clampPdfPage("-3", 10))
        assertNull(clampPdfPage("abc", 10))
        assertNull(clampPdfPage("", 10))
        assertNull(clampPdfPage("2", 0))
    }
}
