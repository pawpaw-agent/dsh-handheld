package com.dshhandheld.app

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class SessionOwnerTest {
    private val owner = SessionOwner<Any>()

    @Test fun queuedDialCannotPublishAfterCancelOrSupersedeCurrentHost() {
        owner.invalidate()
        val stale = owner.generation
        owner.invalidate()
        assertFalse(owner.publish(stale, Any(), 3080))
        val selected = Any()
        assertTrue(owner.publish(owner.generation, selected, 3080))
        assertFalse(owner.publish(owner.generation, Any(), 3080))
        assertSame(selected, owner.current?.tunnel)
    }

    @Test(timeout = 5000) fun delayedGrantCannotCrossHostsEvenOnTheSamePort() {
        val a = Any()
        owner.publish(owner.generation, a, 3080)
        val lease = owner.current!!
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val result = FutureTask {
            owner.refresh(lease) {
                started.countDown()
                finish.await(3, TimeUnit.SECONDS)
                "late-token"
            }
        }
        Thread(result).start()
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertSame(a, owner.invalidate())
            owner.publish(owner.generation, Any(), 3080)
            assertNull(owner.current!!.auth)
            owner.refresh(owner.current!!) { "second-token" }
        } finally {
            finish.countDown()
        }
        assertNull(result.get())
        assertEquals("second-token", owner.current?.auth?.token)
        assertNull(owner.refresh(lease) { error("must not fetch for a revoked host") })
    }

    @Test fun onlyVerifiedChangesReplaceTheEventGrant() {
        owner.publish(owner.generation, Any(), 9080)
        val current = owner.current!!
        assertNull(owner.refresh(current) { "" })
        assertNull(current.auth)
        val first = owner.refresh(current) { "first-token" }!!
        assertSame(first, owner.refresh(current) { "first-token" })
        assertNotSame(first, owner.refresh(current) { "next-token" })
        assertFalse(first.toString().contains(first.token))
        owner.invalidate()
        assertNull(owner.current)
    }
}
