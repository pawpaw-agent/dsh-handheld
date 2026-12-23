package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeImagePreviewTest {
    @Test
    fun rotatesAndComputesFitMetrics() {
        assertEquals("1200 × 800", formatImageResolution(1200, 800))
        assertEquals("1 × 1", formatImageResolution(0, -3))
        assertEquals("640 × 1", formatImageResolution(640, 0))
        assertEquals(90, nextImageRotation(0))
        assertEquals(180, nextImageRotation(90))
        assertEquals(0, nextImageRotation(270))
        assertEquals(90, nextImageRotation(360))
        assertEquals(0, nextImageRotation(-90))
        assertEquals(270, nextImageRotation(-180))

        val wide = imagePreviewFit(100f, 100f, 100f, 50f, 0)
        assertEquals(1f, wide.fit, 0.001f)
        assertEquals(1f, wide.baseScale, 0.001f)
        val wideRotated = imagePreviewFit(100f, 100f, 100f, 50f, 90)
        assertEquals(1f, wideRotated.fit, 0.001f)
        assertEquals(1f, wideRotated.baseScale, 0.001f)

        // 宽图在宽视口中按宽适配；竖放后高度成为约束，需放大到旋转后 fit。
        val tallViewport = imagePreviewFit(100f, 200f, 100f, 50f, 90)
        assertEquals(2f, tallViewport.fit, 0.001f)
        assertEquals(2f, tallViewport.baseScale, 0.001f)

        // 竖图横放：原始 Fit 被高度限制，旋转 90° 后变成宽图。
        val portrait = imagePreviewFit(200f, 100f, 100f, 200f, 90)
        assertEquals(1f, portrait.fit, 0.001f)
        assertEquals(2f, portrait.baseScale, 0.001f)

        val portrait270 = imagePreviewFit(200f, 100f, 100f, 200f, 270)
        assertEquals(1f, portrait270.fit, 0.001f)
        assertEquals(2f, portrait270.baseScale, 0.001f)

        // rotation 正负归一化、无效尺寸下限保护。
        val negative = imagePreviewFit(100f, 100f, 100f, 50f, -270)
        assertEquals(1f, negative.fit, 0.001f)
        assertEquals(1f, negative.baseScale, 0.001f)
        val zero = imagePreviewFit(0f, -5f, 0f, -1f, 0)
        assertEquals(1f, zero.fit, 0.001f)
        assertEquals(1f, zero.baseScale, 0.001f)
    }
}
