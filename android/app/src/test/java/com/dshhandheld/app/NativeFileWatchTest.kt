package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeFileWatchTest {
    @Test
    fun parsesDirectReadyAndChangeFrames() {
        assertEquals(WorkspaceFileWatchFrame.Ready, parseWorkspaceFileWatchFrame("{\"kind\":\"ready\"}"))
        val changed = parseWorkspaceFileWatchFrame(
            "{\"kind\":\"change\",\"change\":{\"absolutePath\":\"/w/a\",\"version\":\"v1\"}}",
        )
        assertTrue(changed is WorkspaceFileWatchFrame.Changed)
        (changed as WorkspaceFileWatchFrame.Changed).let {
            assertEquals("/w/a", it.absolutePath)
            assertEquals("v1", it.version)
            assertEquals(false, it.absent)
        }
        val absent = parseWorkspaceFileWatchFrame(
            "{\"kind\":\"change\",\"change\":{\"absolutePath\":\"/w/gone\",\"absent\":true}}",
        ) as WorkspaceFileWatchFrame.Changed
        assertTrue(absent.absent)
        assertNull(parseWorkspaceFileWatchFrame("{\"kind\":\"change\"}"))
    }

    @Test
    fun acceptsWrappedStreamFrames() {
        val wrapped = parseWorkspaceFileWatchFrame(
            "{\"type\":\"item\",\"value\":{\"kind\":\"change\",\"change\":{\"absolutePath\":\"/w/b\"}}}",
        ) as WorkspaceFileWatchFrame.Changed
        assertEquals("/w/b", wrapped.absolutePath)
        assertEquals(WorkspaceFileWatchFrame.Ready, parseWorkspaceFileWatchFrame("{\"value\":{\"kind\":\"ready\"}}"))
        assertNull(parseWorkspaceFileWatchFrame("not-json"))
    }
}
