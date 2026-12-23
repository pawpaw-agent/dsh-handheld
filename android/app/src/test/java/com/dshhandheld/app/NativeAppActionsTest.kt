package com.dshhandheld.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAppActionsTest {
    @Test
    fun recognizesNewChatShortcutAction() {
        assertTrue(isNewChatAction("com.dshhandheld.app.action.NEW_CHAT"))
        assertFalse(isNewChatAction("android.intent.action.MAIN"))
        assertFalse(isNewChatAction(""))
        assertFalse(isNewChatAction(null))
    }
}
