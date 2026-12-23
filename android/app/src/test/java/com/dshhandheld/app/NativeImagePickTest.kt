package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeImagePickTest {
    @Test
    fun normalizesAllowedPickedImageMimes() {
        assertEquals("image/jpeg", normalizePickedImageMime("image/jpeg"))
        assertEquals("image/jpeg", normalizePickedImageMime(" IMAGE/JPEG "))
        assertEquals("image/png", normalizePickedImageMime("image/png"))
        assertEquals("image/webp", normalizePickedImageMime("image/webp"))
        assertEquals("image/gif", normalizePickedImageMime("image/gif"))
        assertNull(normalizePickedImageMime("image/bmp"))
        assertNull(normalizePickedImageMime("text/plain"))
        assertNull(normalizePickedImageMime(null))
        assertNull(normalizePickedImageMime(""))
    }

    @Test
    fun derivesPickedImageNamesAndExtensions() {
        assertEquals("jpg", pickedImageExtension("image/jpeg"))
        assertEquals("png", pickedImageExtension("image/png"))
        assertEquals("webp", pickedImageExtension("image/webp"))
        assertEquals("gif", pickedImageExtension("image/gif"))
        assertEquals("image.jpg", pickedImageFileName(null, "image/jpeg"))
        assertEquals("image.png", pickedImageFileName("   ", "image/png"))
        assertEquals("pasted-image.webp", pickedImageFileName("12345.678", "image/webp", "pasted-image"))
        assertEquals("photo.png", pickedImageFileName("photo.png", "image/png"))
        assertEquals("a.b.png", pickedImageFileName("a.b.png", "image/png"))
        assertEquals("photo.jpg", pickedImageFileName("photo.jpg", "image/jpeg", "pasted-image"))
    }

    @Test
    fun namesCameraCapturesByTimestamp() {
        assertEquals("photo_0.jpg", cameraPhotoName(0L))
        assertEquals("photo_1735000000000.jpg", cameraPhotoName(1735000000000L))
        assertEquals("photo_1735000000000.jpg", pickedImageFileName(cameraPhotoName(1735000000000L), "image/jpeg", "photo"))
        assertEquals("photo.jpg", pickedImageFileName(null, "image/jpeg", "photo"))
    }
}
