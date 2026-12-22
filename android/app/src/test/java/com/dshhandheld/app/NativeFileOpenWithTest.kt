package com.dshhandheld.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeFileOpenWithTest {
    @Test
    fun rejectsMissingFileBeforeProviderUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missing = File(NativeFileStore.cacheSharedDir(context), "missing-open-with.pdf")
        if (missing.exists()) missing.delete()
        assertFalse(missing.exists())
        assertFalse(NativeFileStore.openWith(context, missing, "missing-open-with.pdf"))
        assertFalse(NativeFileStore.share(context, missing, "missing-open-with.pdf"))
    }
}
