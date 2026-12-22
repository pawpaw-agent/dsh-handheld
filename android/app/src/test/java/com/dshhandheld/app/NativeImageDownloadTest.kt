package com.dshhandheld.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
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
@Config(sdk = [28])
class NativeImageDownloadTest {
    @Test
    fun savesBitmapPngToDownloads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        try {
            val saved = NativeFileStore.saveImagePngToDownloads(context, bitmap, "chat/photo.jpg")
            assertNotNull(saved)
            assertTrue(saved!!.endsWith("photo.png"))
            val file = File(saved)
            assertTrue(file.exists())
            assertTrue(file.length() > 0L)
            file.delete()
        } finally {
            bitmap.recycle()
        }
    }
}
