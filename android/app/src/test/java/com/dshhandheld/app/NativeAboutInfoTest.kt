package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAboutInfoTest {
    @Test
    fun exposesAboutVersionAndLicenseAssets() {
        assertEquals("0.0.0", appVersionLabel(null))
        assertEquals("0.0.0", appVersionLabel("  "))
        assertEquals("0.2.0", appVersionLabel(" 0.2.0 "))
        assertEquals("1.2.3", appVersionLabel("1.2.3"))
        assertEquals(4, APP_LICENSE_FILES.size)
        assertTrue(APP_LICENSE_FILES.any { it.asset == "License-Lucide-ISC.txt" && it.title.contains("Lucide") })
        assertTrue(APP_LICENSE_FILES.any { it.asset == "Termux-terminal-emulator-Apache-2.0.txt" })
        assertTrue(APP_LICENSE_FILES.all { it.title.isNotBlank() && it.asset.endsWith(".txt") })
    }
}
