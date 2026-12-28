package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAuthStateTest {
    private val base = "http://127.0.0.1:3080"

    private fun authenticate(
        state: WebAuthState,
        generation: Long = 1L,
        token: String = "t1",
        hostBase: String = "http://127.0.0.1:3080",
    ) {
        val plan = state.onOpen(hostBase, WebAuth(generation, token), null, false)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
        val load = state.onCookiesCleared(plan.requestId)
        assertNotNull(load)
        state.onPageStarted(load!!.url)
        assertEquals(WebAuthState.PageOutcome.TOKEN_EXCHANGE, state.onPageFinished(load.url))
        assertEquals(WebAuthState.PageOutcome.LOADED, state.onPageFinished("$hostBase/"))
        assertTrue(state.isAuthenticated)
    }

    @Test
    fun noTicketDoesNotNavigateAndCancelsPending() {
        val state = WebAuthState()
        val first = state.onOpen(base, WebAuth(1, "t1"), null, false)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, first.action)
        assertTrue(state.isAwaitingNavigation)

        val missing = state.onOpen(base, null, null, false)
        assertEquals(WebAuthState.OpenAction.NO_TICKET, missing.action)
        assertFalse(state.isAwaitingNavigation)
        assertNull(state.onCookiesCleared(first.requestId))

        val blankToken = state.onOpen(base, WebAuth(2, "   "), null, false)
        assertEquals(WebAuthState.OpenAction.NO_TICKET, blankToken.action)
        val blankBase = state.onOpen(" ", WebAuth(2, "tok"), null, false)
        assertEquals(WebAuthState.OpenAction.NO_TICKET, blankBase.action)
    }

    @Test
    fun firstOpenClearsCookiesThenExchangesToken() {
        val state = WebAuthState()
        val plan = state.onOpen("$base/", WebAuth(7, "tok"), null, false)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
        assertEquals("$base/?token=tok", plan.url)
        assertTrue(plan.clearHistory)
        assertTrue(plan.requestId > 0L)
        assertTrue(state.isAwaitingNavigation)

        assertNull(state.onCookiesCleared(plan.requestId + 1))
        val load = state.onCookiesCleared(plan.requestId)
        assertNotNull(load)
        assertEquals(base, load!!.base)
        assertEquals("$base/?token=tok", load.url)
        assertTrue(load.clearHistory)
        assertNull(state.onCookiesCleared(plan.requestId))
        assertFalse(state.isAwaitingNavigation)

        state.onPageStarted(load.url)
        assertEquals(WebAuthState.PageOutcome.TOKEN_EXCHANGE, state.onPageFinished(load.url))
        assertFalse(state.isAuthenticated)
        assertEquals(WebAuthState.PageOutcome.LOADED, state.onPageFinished("$base/session/abc"))
        assertTrue(state.isAuthenticated)
        assertEquals(7L, state.generation)
        assertEquals(base, state.base)
        assertTrue(state.hasSession)
    }

    @Test
    fun oldPageFinishWhileWaitingForCookieClearIsIgnored() {
        val state = WebAuthState()
        authenticate(state)
        val plan = state.onOpen(base, WebAuth(1, "t2"), "$base/", true)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
        assertFalse(state.isAuthFailed)
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("$base/"))
        assertFalse(state.isAuthenticated)
    }

    @Test
    fun sameSessionAtTargetStaysWithoutReload() {
        val state = WebAuthState()
        authenticate(state)
        val plan = state.onOpen(base, WebAuth(1, "t1"), "$base/session/1", true)
        assertEquals(WebAuthState.OpenAction.STAY, plan.action)
        assertFalse(state.isAwaitingNavigation)
    }

    @Test
    fun localPageReopensBaseUsingExistingCookie() {
        val state = WebAuthState()
        authenticate(state)
        val plan = state.onOpen(base, WebAuth(1, "t1"), WebNavigation.LOCAL_PAGE_URL, false)
        assertEquals(WebAuthState.OpenAction.LOAD, plan.action)
        assertEquals(base, plan.url)
        assertFalse(plan.clearHistory)
    }

    @Test
    fun tokenChangeWithinSameGenerationReauthenticates() {
        val state = WebAuthState()
        authenticate(state, generation = 1L, token = "t1")
        val plan = state.onOpen(base, WebAuth(1L, "t2"), "$base/", true)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
        assertEquals("$base/?token=t2", plan.url)
        assertTrue(plan.clearHistory)
        assertFalse(state.isAuthenticated)
        assertEquals(1L, state.generation)
        assertNull(state.onCookiesCleared(1L))
    }

    @Test
    fun crossGenerationSwitchDropsStaleCookieCallback() {
        val state = WebAuthState()
        val first = state.onOpen(base, WebAuth(1L, "t1"), null, false)
        val secondBase = "http://127.0.0.1:13080"
        val second = state.onOpen(secondBase, WebAuth(2L, "t2"), null, false)
        assertTrue(first.requestId != second.requestId)
        assertNull(state.onCookiesCleared(first.requestId))
        val load = state.onCookiesCleared(second.requestId)
        assertNotNull(load)
        assertTrue(load!!.url.startsWith("$secondBase/?token=t2"))
        assertTrue(load.clearHistory)
        assertEquals(2L, state.generation)
        assertEquals(secondBase, state.base)
        assertFalse(state.isAuthenticated)
    }

    @Test
    fun sessionSwitchResetsAuthRetryCount() {
        val state = WebAuthState()
        authenticate(state, generation = 1L, token = "t1")
        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        assertEquals(2, state.authRetryCount)

        val newBase = "http://127.0.0.1:13080"
        val plan = state.onOpen(newBase, WebAuth(2L, "t2"), "$base/", true)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
        assertEquals(0, state.authRetryCount)
        assertFalse(state.isAuthFailed)
        assertEquals(2L, state.generation)
        assertFalse(state.isAuthenticated)
        assertTrue(plan.clearHistory)
    }

    @Test
    fun authRetriesAreBoundPerSessionAndGiveUp() {
        val state = WebAuthState()
        authenticate(state)
        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        assertTrue(state.isAuthFailed)
        assertFalse(state.isAuthenticated)
        assertEquals(1, state.authRetryCount)
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("$base/"))

        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        assertEquals(2, state.authRetryCount)
        assertEquals(WebAuthState.AuthOutcome.GIVE_UP, state.onAuthFailure())
        assertEquals(2, state.authRetryCount)
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("$base/"))
    }

    @Test
    fun rejectedDocumentCannotAcknowledgeItselfDuringRefresh() {
        val state = WebAuthState()
        authenticate(state)
        repeat(2) {
            assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
            state.onPageStarted("$base/")
            assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("$base/"))
            val plan = state.onOpen(base, WebAuth(1, "t1"), "$base/", true)
            assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, plan.action)
            state.onCookiesCleared(plan.requestId)
            // The next exchange can itself be rejected before its start event.
        }
        assertEquals(WebAuthState.AuthOutcome.GIVE_UP, state.onAuthFailure())
        state.onPageStarted("$base/?token=t1")
        assertFalse(state.isAuthenticated)
        assertTrue(state.isAuthFailed)
    }

    @Test
    fun authRetryWithNewTokenStaysBlockedUntilNewPageStarts() {
        val state = WebAuthState()
        authenticate(state, generation = 1L, token = "t1")
        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        assertEquals(1, state.authRetryCount)

        val retry = state.onOpen(base, WebAuth(1L, "t2"), "$base/", true)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, retry.action)
        assertTrue(retry.clearHistory)
        assertTrue(state.isAuthFailed)
        assertNull(state.onCookiesCleared(retry.requestId + 99))
        val load = state.onCookiesCleared(retry.requestId)
        assertNotNull(load)
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("$base/"))

        state.onPageStarted(load!!.url)
        assertFalse(state.isAuthFailed)
        assertEquals(WebAuthState.PageOutcome.TOKEN_EXCHANGE, state.onPageFinished(load.url))
        assertEquals(WebAuthState.PageOutcome.LOADED, state.onPageFinished(base))
        assertTrue(state.isAuthenticated)
        assertEquals(0, state.authRetryCount)
    }

    @Test
    fun localPageCancelsPendingAndClearsAuthFailure() {
        val state = WebAuthState()
        authenticate(state)
        assertEquals(WebAuthState.AuthOutcome.RETRY, state.onAuthFailure())
        val retry = state.onOpen(base, WebAuth(1L, "t2"), "$base/", true)
        assertTrue(state.isAuthFailed)
        state.onLocalPageStarted()
        assertFalse(state.isAuthFailed)
        assertFalse(state.isAwaitingNavigation)
        assertNull(state.onCookiesCleared(retry.requestId))
    }

    @Test
    fun restoreSeedsAuthenticatedSessionForRetainedWebView() {
        val state = WebAuthState()
        state.restore("$base/", WebAuth(5L, "t1"))
        assertTrue(state.hasSession)
        assertTrue(state.isAuthenticated)
        val plan = state.onOpen(base, WebAuth(5L, "t1"), "$base/session/1", true)
        assertEquals(WebAuthState.OpenAction.STAY, plan.action)
    }

    @Test
    fun rendererGoneInvalidatesAckAndDropsPendingNavigation() {
        val state = WebAuthState()
        authenticate(state, generation = 3L, token = "t1")
        val pending = state.onOpen(base, WebAuth(3L, "t2"), "$base/", true)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, pending.action)
        state.onRendererGone()
        assertFalse(state.isAuthenticated)
        assertFalse(state.isAuthFailed)
        assertEquals(0, state.authRetryCount)
        assertFalse(state.isAwaitingNavigation)
        assertNull(state.onCookiesCleared(pending.requestId))
        val reopen = state.onOpen(base, WebAuth(3L, "t2"), WebNavigation.LOCAL_PAGE_URL, false)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, reopen.action)
        assertEquals("$base/?token=t2", reopen.url)
        assertFalse(reopen.clearHistory)
    }

    @Test
    fun rendererGoneWithUnchangedTokenStillRequiresFreshTokenExchange() {
        val state = WebAuthState()
        authenticate(state, generation = 4L, token = "t1")
        state.onRendererGone()
        val reopen = state.onOpen(base, WebAuth(4L, "t1"), WebNavigation.LOCAL_PAGE_URL, false)
        assertEquals(WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR, reopen.action)
        assertEquals("$base/?token=t1", reopen.url)
        assertFalse(state.isAuthenticated)
    }

    @Test
    fun pageFromOtherOriginDoesNotCountAsAuthenticated() {
        val state = WebAuthState()
        authenticate(state)
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished("http://127.0.0.1:13080/"))
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished(null))
        assertEquals(WebAuthState.PageOutcome.IGNORED, state.onPageFinished(WebNavigation.LOCAL_PAGE_URL))
    }
    @Test
    fun cookieClearFailureFailsClosedOnlyForCurrentRequest() {
        val state = WebAuthState()
        val plan = state.onOpen(base, WebAuth(1L, "t1"), null, false)
        assertFalse(state.onCookieClearFailed(plan.requestId + 1))
        assertTrue(state.isAwaitingNavigation)
        assertTrue(state.onCookieClearFailed(plan.requestId))
        assertFalse(state.isAwaitingNavigation)
        assertNull(state.onCookiesCleared(plan.requestId))
        assertFalse(state.onCookieClearFailed(plan.requestId))
    }

    @Test
    fun matchesRequiresSameGenerationTokenAndBase() {
        val state = WebAuthState()
        val plan = state.onOpen(base, WebAuth(2L, "t1"), null, false)
        val load = state.onCookiesCleared(plan.requestId)!!
        assertTrue(state.matches(base, WebAuth(2L, "t1")))
        assertTrue(state.matches("$base/", WebAuth(2L, "t1")))
        assertFalse(state.matches(base, WebAuth(3L, "t1")))
        assertFalse(state.matches(base, WebAuth(2L, "t2")))
        assertFalse(state.matches("http://127.0.0.1:13080", WebAuth(2L, "t1")))
        assertFalse(state.matches(base, null))
        assertEquals(base, load.base)
    }
}
