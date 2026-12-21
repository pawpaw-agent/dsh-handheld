package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeImageLightboxTest {
    @Test
    fun clampsLightboxZoomAndPanLimits() {
        assertEquals(2f, lightboxZoomAfter(1f, 2f), 0.001f)
        assertEquals(1f, lightboxZoomAfter(1f, 0.5f), 0.001f)
        assertEquals(1f, lightboxZoomAfter(4f, 0.2f), 0.001f)
        assertEquals(6f, lightboxZoomAfter(4f, 4f), 0.001f)
        assertEquals(3f, lightboxZoomAfter(2f, 1.5f, 3f), 0.001f)
        assertEquals(1f, lightboxZoomAfter(2f, 0.1f, 0.5f), 0.001f)
        assertEquals(0f, lightboxPanLimit(1f, 400f), 0.001f)
        assertEquals(0f, lightboxPanLimit(0.5f, 400f), 0.001f)
        assertEquals(200f, lightboxPanLimit(2f, 400f), 0.001f)
        assertEquals(1000f, lightboxPanLimit(6f, 400f), 0.001f)
        assertEquals(0f, lightboxPanLimit(2f, -10f), 0.001f)
    }
}
