package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNavigationTest {
    @Test
    fun localPageDetection() {
        assertTrue(WebNavigation.isLocalPage(WebNavigation.LOCAL_PAGE_URL))
        assertTrue(WebNavigation.isLocalPage("${WebNavigation.LOCAL_PAGE_URL}?v=1"))
        assertTrue(WebNavigation.isLocalPage("${WebNavigation.LOCAL_PAGE_URL}#frag"))
        assertFalse(WebNavigation.isLocalPage("file:///android_asset/ui/other.html"))
        assertFalse(WebNavigation.isLocalPage(null))
        assertFalse(WebNavigation.isLocalPage("http://127.0.0.1:3080/"))
    }

    @Test
    fun originNormalization() {
        assertEquals("http://127.0.0.1:3080", WebNavigation.normalizeBase("http://127.0.0.1:3080/"))
        assertEquals("http://127.0.0.1:3080", WebNavigation.normalizeBase("  http://127.0.0.1:3080  "))
        assertEquals("http://127.0.0.1:3080", WebNavigation.originOf("http://127.0.0.1:3080/session/abc?token=x"))
        assertEquals("http://127.0.0.1:3080", WebNavigation.normalizeBase("http://127.0.0.1:3080/some/path"))
        assertEquals("https://example.com", WebNavigation.originOf("https://Example.com/x"))
        assertEquals("", WebNavigation.originOf("file:///android_asset/ui/index.html"))
        assertEquals("", WebNavigation.originOf("not a url"))
        assertEquals("", WebNavigation.originOf(null))
        assertEquals("", WebNavigation.normalizeBase(""))
    }

    @Test
    fun tokenQueryDetection() {
        assertTrue(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/?token=abc"))
        assertTrue(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/?x=1&token=abc"))
        assertTrue(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/path?token=abc#frag"))
        assertFalse(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/"))
        assertFalse(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/session?tokenx=abc"))
        assertFalse(WebNavigation.hasTokenQuery("http://127.0.0.1:3080/#token=abc"))
        assertFalse(WebNavigation.hasTokenQuery(null))
    }

    @Test
    fun tokenUrlBuiltOnNormalizedBase() {
        assertEquals("http://127.0.0.1:3080/?token=abc", WebNavigation.tokenUrl("http://127.0.0.1:3080/", "abc"))
        assertEquals("http://127.0.0.1:3080/?token=abc", WebNavigation.tokenUrl("http://127.0.0.1:3080", "abc"))
        assertEquals("http://127.0.0.1:3080/?token=a%2Bb", WebNavigation.tokenUrl("http://127.0.0.1:3080", "a+b"))
    }

    @Test
    fun remoteHttpClassification() {
        assertTrue(WebNavigation.isRemoteHttp("http://127.0.0.1:3080/"))
        assertTrue(WebNavigation.isRemoteHttp("https://example.com/x"))
        assertFalse(WebNavigation.isRemoteHttp(WebNavigation.LOCAL_PAGE_URL))
        assertFalse(WebNavigation.isRemoteHttp("about:blank"))
        assertFalse(WebNavigation.isRemoteHttp(null))
    }

    @Test
    fun pageKindClassifies() {
        assertEquals("empty", WebNavigation.pageKind(null))
        assertEquals("local", WebNavigation.pageKind(WebNavigation.LOCAL_PAGE_URL))
        assertEquals("tunnel", WebNavigation.pageKind("http://127.0.0.1:3080/session/1"))
        assertEquals("other", WebNavigation.pageKind("https://example.com/"))
    }

    @Test
    fun remoteOpenGateBlocksUntilExplicitAction() {
        val gate = RemoteOpenGate()
        assertTrue(gate.isOpenAllowed)
        gate.suppress()
        assertFalse(gate.isOpenAllowed)
        gate.allow()
        assertTrue(gate.isOpenAllowed)
        val restored = RemoteOpenGate(initiallyAllowed = false)
        assertFalse(restored.isOpenAllowed)
        restored.allow()
        assertTrue(restored.isOpenAllowed)
    }

    @Test
    fun historyResetGateBlocksBackAndClearsOldDocuments() {
        val gate = HistoryResetGate()
        assertFalse(gate.isPending)
        assertFalse(gate.markRemoteLoaded())

        gate.arm()
        assertTrue(gate.isPending)
        assertTrue(gate.markRemoteLoaded())
        assertFalse(gate.isPending)
        assertFalse(gate.markRemoteLoaded())

        gate.arm()
        assertTrue(gate.markLocalLoaded())
        assertFalse(gate.isPending)

        gate.arm()
        gate.disarm()
        assertFalse(gate.isPending)
        assertFalse(gate.markRemoteLoaded())
    }
}
