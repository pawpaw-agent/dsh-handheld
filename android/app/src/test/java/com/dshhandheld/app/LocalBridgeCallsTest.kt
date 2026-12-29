package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBridgeCallsTest {
    @Test fun currentDocumentReceivesResultAndFailurePropagates() {
        val calls = LocalBridgeCalls({ true }, { it.run() })
        assertEquals("saved", calls.call { "saved" })
        assertTrue(runCatching { calls.call { error("write failed") } }.isFailure)
    }

    @Test fun staleDocumentCannotMutateEvenIfDispatchStartedWhileLocal() {
        var current = true
        val calls = LocalBridgeCalls({ current }, { current = false; it.run() })
        assertEquals("denied", calls.call("denied") { error("must not save") })
        current = true
        calls.post { error("must not open picker") }
    }

    @Test fun timedOutQueuedMutationCannotRunLater() {
        var changed = false
        lateinit var queued: Runnable
        val calls = LocalBridgeCalls({ true }, { queued = it }, timeoutMs = 0)
        assertEquals("timeout", calls.call("timeout") { changed = true; "saved" })
        queued.run()
        assertFalse(changed)
    }
}
