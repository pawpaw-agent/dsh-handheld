package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeSessionExportTest {
    @Test
    fun exportZipNameMatchesWebSanitization() {
        assertEquals("dsh-session-abc_123_.zip", NativeFileStore.sessionExportZipName("abc/123?"))
        assertEquals("dsh-session-session-1.zip", NativeFileStore.sessionExportZipName("session-1"))
        assertEquals("dsh-session-.zip", NativeFileStore.sessionExportZipName(""))
    }
}
