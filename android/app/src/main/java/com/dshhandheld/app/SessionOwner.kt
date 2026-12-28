package com.dshhandheld.app

/** One grant per dial, never keyed by a reusable localhost URL. Do not stringify secrets. */
internal class WebAuth(val generation: Long, val token: String) {
    // A retained WebView can prove it loaded this grant without keeping the token itself.
    val documentBinding = Any()
}

/** Reserve a ticket on the UI thread *before* dispatching blocking work. A delayed
 * worker cannot adopt a newer ticket by starting after a cancel or host switch. */
internal class SessionOwner<T : Any> {
    class Lease<T>(val ticket: Long, val tunnel: T, val remotePort: Int) {
        @Volatile var auth: WebAuth? = null
            internal set
    }

    @Volatile var current: Lease<T>? = null
        private set
    @Volatile var generation = 0L
        private set

    @Synchronized fun invalidate(): T? {
        val old = current
        current = null
        generation++
        return old?.tunnel
    }

    @Synchronized fun publish(ticket: Long, tunnel: T, remotePort: Int): Boolean {
        if (generation != ticket || current != null) return false
        current = Lease(ticket, tunnel, remotePort)
        return true
    }

    /** Coalesce concurrent refreshes for this lease only. The network call never holds
     * the owner lock and cannot delay cancellation or a new host’s authentication. */
    fun refresh(lease: Lease<T>, fetch: () -> String?): WebAuth? {
        val seen = lease.auth
        synchronized(lease) {
            if (current !== lease) return null
            if (lease.auth !== seen) return lease.auth
            val token = fetch()?.takeIf { it.isNotBlank() } ?: return null
            synchronized(this) {
                if (current !== lease) return null
                val grant = if (seen != null && seen.token == token) seen else WebAuth(lease.ticket, token)
                lease.auth = grant
                return grant
            }
        }
    }
}
