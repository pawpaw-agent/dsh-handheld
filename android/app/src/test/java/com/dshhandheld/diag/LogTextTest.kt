package com.dshhandheld.diag

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LogTextTest {
    @Test fun redactHeadersQuotedValuesShortTokensAndUrlUserInfo() {
        val inputs = listOf(
            "Cookie: a=one; b=HIDDEN",
            "Set-Cookie: a=HIDDEN; Path=/",
            "Authorization: Basic HIDDEN",
            "password=with spaces HIDDEN",
            "{\"keyPass\":\"a b HIDDEN\"}",
            "https://user:HIDDEN@example.com/?token=a&password=HIDDEN",
            "token=HIDDEN",
            "?TOKEN=HIDDEN&access_token=HIDDEN",
            "-----BEGIN OPENSSH PRIVATE KEY-----\nHIDDEN\n-----END OPENSSH PRIVATE KEY-----",
            "-----BEGIN RSA PRIVATE KEY-----\nHIDDEN",
        )
        for (input in inputs) {
            val safe = LogText.redact(input)
            assertFalse(safe, safe.contains("HIDDEN"))
            assertEquals(safe, LogText.redact(safe))
        }
    }

    @Test fun preserveCauseAndBackoffAfterSanitizing() {
        val error = IllegalArgumentException("bad ?token=short&ok=1 (retry=3000ms)",
            IllegalStateException("password=HIDDEN"))
        val text = LogText.message(error.stackTraceToString())
        assertTrue(text.contains("?token=***&ok=1 (retry=3000ms)"))
        assertTrue(text.contains("Caused by:"))
        assertFalse(text.contains("HIDDEN"))
        assertTrue(LogText.message("x".repeat(5000)).endsWith("…[截断]"))
    }

    @Test fun diagnosticSnapshotDoesNotDumpConfigurationOrUnfilteredErrors() {
        val state = JSONObject().put("phase", "retrying").put("activeId", "ab12")
            .put("hosts", JSONArray().put(JSONObject().put("user", "HIDDEN").put("keyPath", "HIDDEN")))
            .put("webError", "fail ?token=HIDDEN").put("futureField", "HIDDEN")
        val text = diagnosticSummary(state.toString(), "device", "password=HIDDEN")
        assertTrue(text.contains("retrying"))
        assertTrue(text.contains("ab12"))
        assertFalse(text.contains("HIDDEN"))
    }
}
