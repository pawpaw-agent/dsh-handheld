package com.dshhandheld.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** 事件流重连退避的纯 JVM 单测。 */
class EventBackoffTest {
    @Test
    fun failureDelaysStartAtThreeSecondsAndDoubleUpToCap() {
        val backoff = EventBackoff()
        val delays = (1..8).map { backoff.nextFailureDelay() }
        assertEquals(
            listOf(3_000L, 6_000L, 12_000L, 24_000L, 48_000L, 60_000L, 60_000L, 60_000L),
            delays
        )
    }

    @Test
    fun readyResetsBackoffAfterASuccessfulConnection() {
        val backoff = EventBackoff()
        assertEquals(3_000L, backoff.nextFailureDelay())
        assertEquals(6_000L, backoff.nextFailureDelay())
        assertEquals(12_000L, backoff.nextFailureDelay())
        backoff.onReady()
        assertEquals(3_000L, backoff.nextDelayMs)
        assertEquals(3_000L, backoff.nextFailureDelay())
        assertEquals(6_000L, backoff.nextFailureDelay())
    }

    @Test
    fun readyResetsBackoffAfterHittingTheCap() {
        val backoff = EventBackoff()
        repeat(8) { backoff.nextFailureDelay() }
        assertEquals(60_000L, backoff.nextDelayMs)
        backoff.onReady()
        assertEquals(3_000L, backoff.nextDelayMs)
        assertEquals(3_000L, backoff.nextFailureDelay())
    }

    @Test
    fun resetRestartsBackoffWhenNudgeForcesRetry() {
        val backoff = EventBackoff()
        repeat(4) { backoff.nextFailureDelay() }
        assertEquals(48_000L, backoff.nextDelayMs)
        backoff.reset()
        assertEquals(3_000L, backoff.nextDelayMs)
        assertEquals(3_000L, backoff.nextFailureDelay())
        assertEquals(6_000L, backoff.nextFailureDelay())
    }

    @Test
    fun customBoundsAreRespected() {
        val backoff = EventBackoff(initialMs = 1_000L, maxMs = 4_000L)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 4_000L), (1..4).map { backoff.nextFailureDelay() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveInitialDelay() {
        EventBackoff(initialMs = 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMaxBelowInitial() {
        EventBackoff(initialMs = 5_000L, maxMs = 4_000L)
    }
}
