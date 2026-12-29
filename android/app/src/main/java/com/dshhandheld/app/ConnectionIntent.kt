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

/** 主线程独占。后台补票和开页共享请求，手动打开可复用正在执行的补票。 */
internal class WebOpenTracker {
    class Request(val ticket: Long, val base: String)

    private var pending: Request? = null
    private var completed: Request? = null

    fun begin(ticket: Long, base: String, force: Boolean, explicit: Boolean = false): Request? {
        fun Request.matches() = this.ticket == ticket && this.base == base
        if (!force && (pending?.matches() == true || (!explicit && completed?.matches() == true))) return null
        completed = null
        return Request(ticket, base).also { pending = it }
    }

    fun isCurrent(request: Request): Boolean = pending === request

    /** 消费一次回调。过期、已经交付、隧道被替换或换端口的结果不得改变界面。 */
    fun finish(request: Request, liveBase: String?, verified: Boolean): Boolean {
        if (!isCurrent(request)) return false
        pending = null
        if (request.base != liveBase) return false
        if (verified) completed = request
        return true
    }

    fun reset() {
        pending = null
        completed = null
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
