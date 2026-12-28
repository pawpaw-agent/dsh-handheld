package com.dshhandheld.app

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Identity of one user connection intent: target host + all connection-relevant config.
 * Renaming a saved host does not change the intent (fingerprint excludes id/name);
 * changing credentials or ports does.
 */
data class ConnectionIntent(
    val hostId: String,
    val fingerprint: String,
) {
    /** [fingerprint] embeds credentials; never expose it through logs/toasts. */
    override fun toString(): String = "ConnectionIntent(hostId=$hostId)"

    companion object {
        fun of(cfg: SshConfig): ConnectionIntent = ConnectionIntent(cfg.id, cfg.fingerprint())
    }
}

/** What a connect request should do when an earlier connect has not finished yet. */
enum class ConnectDisposition {
    /** Same intent is already dialing: keep the first dial and ignore the duplicate. */
    IGNORE_IN_FLIGHT,
    /** Start a fresh dial with a new ticket (revokes the old session first). */
    DIAL,
}

/**
 * Idempotence rule for connection requests.
 *
 * Duplicate taps (or auto-connect racing with a tap) while the same intent is still
 * CONNECTING must not cancel and restart the in-flight dial. Once connected, an explicit
 * connect/retry is a deliberate reconnect (the local page labels it "重新连接").
 */
object ConnectDispositionPolicy {
    fun decide(
        current: ConnectionIntent?,
        phase: ConnectionPhase,
        requested: ConnectionIntent,
    ): ConnectDisposition =
        if (current == requested && phase == ConnectionPhase.CONNECTING) {
            ConnectDisposition.IGNORE_IN_FLIGHT
        } else {
            ConnectDisposition.DIAL
        }
}

/**
 * Guards every asynchronous completion against cancel, host switch and dispose.
 *
 * The main thread owns [begin]/[invalidate]/[dispose]; workers only call [isCurrent].
 * A callback carries the ticket it was started under; after a newer dial ticket or
 * [dispose] it can no longer pass, so late completions cannot touch state or listeners.
 */
class CallbackGate {
    private val ticket = AtomicLong(0L)
    private val disposed = AtomicBoolean(false)

    /** Reserve a new dial ticket on the main thread (after DshApp.beginDial). */
    fun begin(ticket: Long): Long {
        this.ticket.set(ticket)
        return ticket
    }

    fun current(): Long = ticket.get()

    /** Invalidate all in-flight completions without starting a new dial. */
    fun invalidate() {
        ticket.incrementAndGet()
    }

    fun isActive(): Boolean = !disposed.get()

    fun isCurrent(ticket: Long): Boolean = !disposed.get() && this.ticket.get() == ticket

    /** No listener/callback may run after this; even a matching ticket is rejected. */
    fun dispose() {
        disposed.set(true)
        ticket.incrementAndGet()
    }
}

/**
 * Coalesces the several events that ask to open the DSH web page for the same
 * dial ticket and base (initial dial, Rust retry success, same-port recovery, base change).
 *
 * - the same key while an attempt is in flight or already opened is skipped unless forced;
 * - [interrupt] is called when the tunnel drops so a later recovery may open again;
 * - every new request supersedes old ones, so a slow token refresh for an old base/ticket
 *   cannot navigate after a newer request or a reset.
 */
class WebOpenTracker {
    private data class RequestKey(val ticket: Long, val base: String)

    private var epoch = 0L
    private var inFlight: RequestKey? = null
    private var opened: RequestKey? = null

    /** Returns a request id, or null when the same ticket+base is already opening/opened. */
    @Synchronized
    fun begin(ticket: Long, base: String, force: Boolean): Long? {
        val key = RequestKey(ticket, base)
        if (!force && (inFlight == key || opened == key)) return null
        epoch++
        inFlight = key
        return epoch
    }

    @Synchronized
    fun isCurrent(requestId: Long): Boolean = requestId == epoch

    /** Mark the navigation as handed to the Activity. Returns false if superseded. */
    @Synchronized
    fun succeed(requestId: Long): Boolean {
        if (requestId != epoch) return false
        opened = inFlight
        inFlight = null
        return true
    }

    /** Open failed: allow the next request to retry the same ticket+base. */
    @Synchronized
    fun fail(requestId: Long): Boolean {
        if (requestId != epoch) return false
        inFlight = null
        opened = null
        return true
    }

    /** Tunnel went down: old in-flight results are stale and a recovery may reopen. */
    @Synchronized
    fun interrupt() {
        epoch++
        inFlight = null
        opened = null
    }

    /** Cancel / switch / dispose: drop every pending and remembered open. */
    @Synchronized
    fun reset() {
        epoch++
        inFlight = null
        opened = null
    }
}

/**
 * Draft key path policy: the H5 editor may only submit a key path that is already stored
 * for the host being edited (keeps legacy paths usable) or a managed import under
 * filesDir/ssh_keys. Arbitrary device paths are rejected.
 */
object HostKeyPathPolicy {
    fun allows(
        mergedPath: String,
        existingPath: String?,
        isManaged: (String) -> Boolean,
    ): Boolean {
        val path = mergedPath.trim()
        if (path.isEmpty()) return false
        val existing = existingPath?.trim().orEmpty()
        if (existing.isNotEmpty() && existing == path) return true
        return isManaged(path)
    }
}