package com.dshhandheld.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeLastSessionPrefsTest {
    @Test
    fun remembersTrimsAndClearsLastSession() {
        val app = ApplicationProvider.getApplicationContext<Context>() as DshApp
        app.clearLastSessionId()
        assertEquals("", app.lastSessionId())
        app.rememberLastSessionId("")
        app.rememberLastSessionId("   ")
        assertEquals("", app.lastSessionId())
        app.rememberLastSessionId("  s1  ")
        assertEquals("s1", app.lastSessionId())
        app.rememberLastSessionId("s2")
        assertEquals("s2", app.lastSessionId())
        app.clearLastSessionId()
        assertEquals("", app.lastSessionId())
    }
}
