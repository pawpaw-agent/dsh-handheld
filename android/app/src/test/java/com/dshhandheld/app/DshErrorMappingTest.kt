package com.dshhandheld.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.dsh_core.DshException

/** Rust typed errors → Kotlin 401/403 refresh decision (and legacy fallbacks). */
class DshErrorMappingTest {
    @Test
    fun typedUnauthorizedAndForbiddenRequireAuthRefresh() {
        assertTrue(isAuthRefreshRequired(DshException.Unauthorized("RPC HTTP 401")))
        assertTrue(isAuthRefreshRequired(DshException.Unauthorized("token exchange rejected: HTTP 401")))
        assertTrue(isAuthRefreshRequired(DshException.Forbidden("WebSocket mux connect failed: HTTP 403 Forbidden")))
        assertTrue(isAuthRefreshRequired(DshException.Forbidden("file download HTTP 403")))
    }

    @Test
    fun otherTypedErrorsDoNotRequireAuthRefresh() {
        assertFalse(isAuthRefreshRequired(DshException.Timeout("RPC transport failed: timed out")))
        assertFalse(isAuthRefreshRequired(DshException.Transport("stream mux socket is closed")))
        assertFalse(isAuthRefreshRequired(DshException.Protocol("invalid server-response envelope")))
        assertFalse(isAuthRefreshRequired(DshException.Http(500, "RPC HTTP 500")))
        assertFalse(isAuthRefreshRequired(DshException.Remote("session/conflict", "busy")))
        assertFalse(isAuthRefreshRequired(DshException.Failed("invalid args JSON")))
    }

    @Test
    fun exchangeRateLimitOrServerFaultDoesNotReissueCredentials() {
        for (code in listOf(429, 500, 503)) {
            val detail = "token exchange rejected: HTTP $code"
            assertFalse(isAuthRefreshRequired(RuntimeException(detail)))
            assertFalse(isAuthRefreshRequired(RuntimeException("token exchange rejected", DshException.Http(code, detail))))
        }
        assertFalse(isAuthRefreshRequired(DshException.Protocol("token exchange returned no session cookie")))
    }

    @Test
    fun wrappedTypedErrorsAndLegacyMessagesStillDetectUnauthorized() {
        val wrapped = IllegalArgumentException("wrapped", DshException.Unauthorized("HTTP 401"))
        assertTrue(isAuthRefreshRequired(wrapped))
        assertTrue(isAuthRefreshRequired(RuntimeException("unaffected", DshException.Forbidden("HTTP 403"))))
        assertTrue(isAuthRefreshRequired(RuntimeException("RPC HTTP 401")))
        assertTrue(isAuthRefreshRequired(RuntimeException("token exchange rejected")))
        assertTrue(isAuthRefreshRequired(RuntimeException("token exchange returned no session cookie")))
        assertFalse(isAuthRefreshRequired(RuntimeException("RPC HTTP 500")))
    }
}
