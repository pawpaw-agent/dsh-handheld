package com.dshhandheld.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeComposerDraftStoreTest {
    @Test
    fun savesLoadsAndClearsDraftsPerSession() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("dsh-composer-drafts", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = NativeComposerDraftStore(context)
        assertEquals("", store.load("s1"))
        store.save("s1", "hello")
        store.save("s2", "world")
        assertEquals("hello", store.load("s1"))
        assertEquals("world", store.load("s2"))
        assertEquals("hello", NativeComposerDraftStore(context).load("s1"))
        store.save("s1", "hello2")
        assertEquals("hello2", store.load("s1"))
        store.clear("s1")
        assertEquals("", store.load("s1"))
        assertFalse(prefs.all.containsKey("draft:s1"))
        store.save("", "ignored")
        assertEquals("", store.load(""))
        store.save("s2", "")
        assertFalse(prefs.all.containsKey("draft:s2"))
        assertEquals(0, prefs.all.size)
    }
}
