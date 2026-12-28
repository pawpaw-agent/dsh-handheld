package com.dshhandheld.app

import com.dshhandheld.diag.DiagLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagLogRedactTest {
    @Test
    fun redactsTokensPasswordsCookiesAndAuthorization() {
        val token = "A".repeat(43)
        val out = DiagLog.redact("GET /?token=$token password=secret Cookie: dsh-auth=abc Authorization: Bearer xyz")
        assertFalse(out.contains(token))
        assertFalse(out.contains("secret"))
        assertFalse(out.contains("dsh-auth=abc"))
        assertFalse(out.contains("Bearer xyz"))
        assertEquals(out, DiagLog.redact(out))
    }

    @Test
    fun leavesOrdinaryDiagnosticTextUntouched() {
        val text = "tunnel base updated: http://127.0.0.1:3080 state=connected tokenLen=43"
        assertEquals(text, DiagLog.redact(text))
        assertFalse(DiagLog.redact("保存密码后重试").contains("=***"))
    }
}
