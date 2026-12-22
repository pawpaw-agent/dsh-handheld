package com.dshhandheld.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun reportsDraftPresenceOnlyForNonBlankText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("dsh-composer-drafts", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = NativeComposerDraftStore(context)
        assertFalse(store.hasDraft("s1"))
        assertFalse(store.hasDraft(""))
        assertFalse(store.hasDraft("   "))
        store.save("s1", "draft text")
        assertTrue(store.hasDraft("s1"))
        assertFalse(store.hasDraft("s2"))
        store.save("s1", "")
        assertFalse(store.hasDraft("s1"))
    }

    @Test
    fun storesNewChatDraftUnderReservedKey() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("dsh-composer-drafts", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = NativeComposerDraftStore(context)
        assertEquals("", store.load(NEW_CHAT_DRAFT_KEY))
        assertFalse(store.hasDraft(NEW_CHAT_DRAFT_KEY))
        store.save(NEW_CHAT_DRAFT_KEY, "new chat draft")
        assertEquals("new chat draft", store.load(NEW_CHAT_DRAFT_KEY))
        assertTrue(store.hasDraft(NEW_CHAT_DRAFT_KEY))
        store.save("s1", "session draft")
        assertEquals("session draft", store.load("s1"))
        store.save(NEW_CHAT_DRAFT_KEY, "")
        assertEquals("", store.load(NEW_CHAT_DRAFT_KEY))
        assertEquals("session draft", store.load("s1"))
    }
}
