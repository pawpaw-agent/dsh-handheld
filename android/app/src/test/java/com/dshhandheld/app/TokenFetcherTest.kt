package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenFetcherTest {
    @Test
    fun candidatesAreTrimmedFilteredAndDeduped() {
        val ok40 = "b".repeat(40)
        val ok43 = "c".repeat(43)
        val raw = "a".repeat(39) + "\n" + "  " + ok40 + "  \n" + ok40 + "\n" + ok43 + "\n"
        assertEquals(listOf(ok40, ok43), TokenFetcher.parseCandidates(raw))
    }

    @Test
    fun candidatesCapAtTwelve() {
        val raw = (1..20).joinToString("\n") { i -> "t".repeat(40) + i }
        val parsed = TokenFetcher.parseCandidates(raw)
        assertEquals(12, parsed.size)
        assertTrue(parsed.first().endsWith("1"))
    }

    @Test
    fun nullOrEmptyInputYieldsEmptyList() {
        assertTrue(TokenFetcher.parseCandidates(null).isEmpty())
        assertTrue(TokenFetcher.parseCandidates("").isEmpty())
    }
}
