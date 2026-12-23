package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeCameraImageTest {
    @Test
    fun computesCameraDecodeSampleSizes() {
        assertEquals(1, cameraImageSampleSize(0, 100, 2400))
        assertEquals(1, cameraImageSampleSize(100, -1, 2400))
        assertEquals(1, cameraImageSampleSize(100, 100, 0))
        assertEquals(1, cameraImageSampleSize(2400, 1600, 2400))
        assertEquals(2, cameraImageSampleSize(2401, 1600, 2400))
        assertEquals(2, cameraImageSampleSize(4000, 3000, 2400))
        assertEquals(4, cameraImageSampleSize(8000, 6000, 2400))
        assertEquals(8, cameraImageSampleSize(10000, 10000, 2400))
        assertEquals(1, cameraImageSampleSize(100, 100, 100))
    }

    @Test
    fun fitsCameraImagesInsideMaxSide() {
        assertEquals(0 to 0, cameraImageFitSize(0, 100, 2400))
        assertEquals(100 to 50, cameraImageFitSize(100, 50, 0))
        assertEquals(100 to 50, cameraImageFitSize(100, 50, 2400))
        assertEquals(2400 to 1800, cameraImageFitSize(4000, 3000, 2400))
        assertEquals(2400 to 1200, cameraImageFitSize(2400, 1200, 2400))
        assertEquals(1200 to 2400, cameraImageFitSize(1500, 3000, 2400))
        assertEquals(2400 to 1, cameraImageFitSize(6000, 1, 2400))
        assertEquals(1 to 2400, cameraImageFitSize(1, 6000, 2400))
        assertEquals(100 to 100, cameraImageFitSize(100, 100, 100))
    }
}
