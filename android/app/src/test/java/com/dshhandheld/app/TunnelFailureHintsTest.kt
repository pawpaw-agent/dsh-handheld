package com.dshhandheld.app

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelFailureHintsTest {
    @Test
    fun hostKeyMismatchPointsToReset() {
        val text = TunnelFailureHints.hint("ssh-ed25519 host key mismatch for host")
        assertTrue(text != null && text.contains("重置已信任"))
    }

    @Test
    fun passphraseIsExplained() {
        val text = TunnelFailureHints.hint("私钥带口令，dbclient 无法解密")
        assertTrue(text != null && text.contains("ssh-keygen"))
    }

    @Test
    fun permissionDeniedIsRecognisedCaseInsensitively() {
        val text = TunnelFailureHints.hint("Permission denied (password)")
        assertTrue(text != null && text.contains("拒绝"))
    }

    @Test
    fun unknownReasonReturnsNull() {
        assertNull(TunnelFailureHints.hint("something unexpected"))
        assertNull(TunnelFailureHints.hint(null))
    }
}
