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
        assertTrue(isOpenPluginsAction("com.dshhandheld.app.action.OPEN_PLUGINS"))
        assertFalse(isOpenPluginsAction("com.dshhandheld.app.action.NEW_CHAT"))
        assertFalse(isOpenPluginsAction(""))
        assertFalse(isOpenPluginsAction(null))
        assertTrue(isOpenLastSessionAction("com.dshhandheld.app.action.OPEN_LAST_SESSION"))
        assertFalse(isOpenLastSessionAction("com.dshhandheld.app.action.OPEN_PLUGINS"))
        assertFalse(isOpenLastSessionAction(""))
        assertFalse(isOpenLastSessionAction(null))
    }
}
