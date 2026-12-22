package com.dshhandheld.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NativeImageShareTest {
    @Test
    fun buildsPngShareNames() {
        assertEquals("photo.png", NativeFileStore.imagePngFileName("dir/photo.jpg"))
        assertEquals("photo.png", NativeFileStore.imagePngFileName("photo"))
        assertEquals("image.png", NativeFileStore.imagePngFileName(""))
        assertEquals("image.png", NativeFileStore.imagePngFileName(".jpg"))
        assertEquals("a_b.png", NativeFileStore.imagePngFileName("a:b.webp"))
    }

    @Test
    fun writesBitmapToSharedCacheAsDecodablePng() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            val file = NativeFileStore.writeImageToSharedCache(context, bitmap, "chat/photo.jpg")
            assertNotNull(file)
            assertEquals("photo.png", file!!.name)
            assertEquals("shared", file.parentFile!!.name)
            assertTrue(file.length() > 0L)
            val decoded = BitmapFactory.decodeFile(file.absolutePath)
            assertNotNull(decoded)
            assertEquals(4, decoded.width)
            assertEquals(4, decoded.height)
            assertEquals(Color.RED, decoded.getPixel(0, 0))
            val again = NativeFileStore.writeImageToSharedCache(context, bitmap, "photo.jpg")
            assertEquals(file.absolutePath, again!!.absolutePath)
        } finally {
            bitmap.recycle()
        }
    }
}
