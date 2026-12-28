package com.dshhandheld.app

enum class ConnectionPhase { IDLE, CONNECTING, CONNECTED, RETRYING, FAILED }

/** Mirror of Rust TunnelManager retry state; nextAtMs uses elapsedRealtime. */
data class RetryMirror(
    val attempt: Int = 0,
    val nextAtMs: Long = 0L,
    val lastError: String? = null,
)

/** Side effects emitted by pure state transitions; ConnectionManager translates them. */
sealed interface ConnectionEffect {
    object StateChanged : ConnectionEffect
    object ShowLocal : ConnectionEffect
    data class Toast(val message: String) : ConnectionEffect
    data class OpenWeb(val base: String) : ConnectionEffect
}

/**
 * Pure connection state for the local page and the web gate.
 *
 * All transitions are main-thread only and return effects instead of touching Android.
 * Token discovery/refresh and the WebView stay in ConnectionManager; this class owns
 * phase/error/base/retry/web-error/web-visible and the rules around them:
 * - a dial success only opens web after auth is ready (`dialConnected`/`webAuthReady`);
 * - a web/auth error always lands back on the local page (`ShowLocal`);
 * - while CONNECTING, tunnel events are ignored because the dial worker owns the outcome;
 * - events may request an open only when the user still wants web or is viewing web.
 */
class ConnectionState {
    var phase: ConnectionPhase = ConnectionPhase.IDLE
        private set
    var error: String? = null
        private set
    var connectedBase: String? = null
        private set
    var webError: String? = null
        private set
    var webVisible: Boolean = false
        private set
    var retry: RetryMirror = RetryMirror()
        private set
    var intent: ConnectionIntent? = null
        private set
    var wantWeb: Boolean = false
        private set

    fun markWebVisible(visible: Boolean) {
        webVisible = visible
    }

    /** Activity restarted with an already-live tunnel: reflect it without dialing. */
    fun startWithLive(base: String): List<ConnectionEffect> {
        val changed = phase != ConnectionPhase.CONNECTED || connectedBase != base ||
            error != null || retry != RetryMirror()
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        return if (changed) listOf(ConnectionEffect.StateChanged) else emptyList()
    }

    /** No tunnel and no auto-connect: stay on the local page without starting a dial. */
    fun idle(): List<ConnectionEffect> = reset(clearWebVisible = false, showLocal = false)

    fun ineligible(message: String): List<ConnectionEffect> {
        val wasVisible = webVisible
        phase = ConnectionPhase.FAILED
        error = message
        connectedBase = null
        webError = null
        retry = RetryMirror()
        intent = null
        wantWeb = false
        webVisible = false
        val effects = mutableListOf<ConnectionEffect>()
        if (wasVisible) effects += ConnectionEffect.ShowLocal
        effects += ConnectionEffect.StateChanged
        return effects
    }

    fun beginConnect(intent: ConnectionIntent, openWeb: Boolean): List<ConnectionEffect> {
        this.intent = intent
        phase = ConnectionPhase.CONNECTING
        error = null
        connectedBase = null
        webError = null
        retry = RetryMirror()
        wantWeb = openWeb
        return listOf(ConnectionEffect.StateChanged)
    }

    /** ensureTunnel returned null; Rust may still be retrying (attempt > 0). */
    fun dialFailed(rawError: String?, retryState: RetryMirror): List<ConnectionEffect> {
        retry = retryState
        error = message(rawError, "连接失败")
        connectedBase = null
        phase = if (retryState.attempt > 0) ConnectionPhase.RETRYING else ConnectionPhase.FAILED
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Initial dial finished. A missing token never opens the web page. */
    fun dialConnected(base: String, authOk: Boolean, open: Boolean): List<ConnectionEffect> {
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        wantWeb = false
        val effects = mutableListOf<ConnectionEffect>()
        if (authOk) {
            webError = null
            effects += ConnectionEffect.StateChanged
            if (open) effects += ConnectionEffect.OpenWeb(base)
        } else {
            webError = AUTH_FAILED_MESSAGE
            webVisible = false
            effects += ConnectionEffect.ShowLocal
            effects += ConnectionEffect.StateChanged
        }
        return effects
    }

    /** User explicitly asked to open the web UI while a tunnel is live. */
    fun openWebLive(base: String): List<ConnectionEffect> {
        val changed = phase != ConnectionPhase.CONNECTED || connectedBase != base ||
            error != null || retry != RetryMirror() || !wantWeb
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        wantWeb = true
        return if (changed) listOf(ConnectionEffect.StateChanged) else emptyList()
    }

    /** Rust initial retry succeeded. The manager then ensures auth and opens if wanted. */
    fun autoRetryConnected(base: String): List<ConnectionEffect> {
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        webError = null
        retry = RetryMirror()
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Tunnel reported usable again (same-port recovery or retry success). */
    fun tunnelAlive(base: String): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING) return emptyList()
        val changed = phase != ConnectionPhase.CONNECTED || connectedBase != base ||
            error != null || retry != RetryMirror()
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        return if (changed) listOf(ConnectionEffect.StateChanged) else emptyList()
    }

    /** Tunnel reported unusable while the manager still owns a session. */
    fun tunnelLost(retryState: RetryMirror, rawError: String?): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING) return emptyList()
        retry = retryState
        if (phase == ConnectionPhase.CONNECTED || phase == ConnectionPhase.RETRYING) {
            phase = if (retryState.attempt > 0) ConnectionPhase.RETRYING else ConnectionPhase.FAILED
            connectedBase = null
            error = message(rawError, "连接已断开")
        }
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Mirror Rust retry snapshots; the dial worker owns CONNECTING. */
    fun retryChanged(
        attempt: Int,
        nextAtMs: Long,
        lastError: String?,
        liveBase: String?,
        fallbackRawError: String?,
    ): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING) return emptyList()
        retry = RetryMirror(attempt, nextAtMs, lastError)
        if (phase == ConnectionPhase.CONNECTED) return listOf(ConnectionEffect.StateChanged)
        if (attempt > 0) {
            phase = ConnectionPhase.RETRYING
            if (!lastError.isNullOrBlank()) error = message(lastError, lastError)
        } else {
            when {
                liveBase != null -> {
                    phase = ConnectionPhase.CONNECTED
                    connectedBase = liveBase
                    error = null
                }
                phase == ConnectionPhase.RETRYING && !lastError.isNullOrBlank() -> {
                    phase = ConnectionPhase.FAILED
                    error = message(lastError, lastError)
                }
                phase == ConnectionPhase.RETRYING -> {
                    phase = ConnectionPhase.FAILED
                    error = message(fallbackRawError, "连接失败")
                }
            }
        }
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Tunnel local base changed (usually a new forwarded port). */
    fun baseChanged(base: String, live: Boolean): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING) return emptyList()
        if (!live) return emptyList()
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Token is verified for [base]; only now may the web page be opened. */
    fun webAuthReady(base: String): List<ConnectionEffect> {
        val changed = phase != ConnectionPhase.CONNECTED || connectedBase != base ||
            error != null || webError != null || retry != RetryMirror()
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        webError = null
        retry = RetryMirror()
        wantWeb = false
        val effects = mutableListOf<ConnectionEffect>()
        if (changed) effects += ConnectionEffect.StateChanged
        effects += ConnectionEffect.OpenWeb(base)
        return effects
    }

    /** Auth was ensured without navigating (events subscription / later open). */
    fun authEnsured(base: String): List<ConnectionEffect> {
        var changed = false
        if (webError == AUTH_FAILED_MESSAGE) {
            webError = null
            changed = true
        }
        if (phase == ConnectionPhase.CONNECTED && connectedBase != base) {
            connectedBase = base
            changed = true
        }
        return if (changed) listOf(ConnectionEffect.StateChanged) else emptyList()
    }

    /** Token could not be verified; never navigate, return to the local page. */
    fun authFailed(): List<ConnectionEffect> {
        val wasVisible = webVisible
        val same = webError == AUTH_FAILED_MESSAGE
        webError = AUTH_FAILED_MESSAGE
        webVisible = false
        wantWeb = false
        if (same && !wasVisible) return emptyList()
        return listOf(ConnectionEffect.ShowLocal, ConnectionEffect.StateChanged)
    }

    /** WebView main-frame error: always return to the local page and show the reason. */
    fun reportWebError(message: String): List<ConnectionEffect> {
        webError = message
        webVisible = false
        wantWeb = false
        return listOf(ConnectionEffect.ShowLocal, ConnectionEffect.StateChanged)
    }

    fun clearWebError(): List<ConnectionEffect> {
        if (webError == null) return emptyList()
        webError = null
        return listOf(ConnectionEffect.StateChanged)
    }

    /** Cancel / disconnect / host switch reset. */
    fun reset(clearWebVisible: Boolean, showLocal: Boolean): List<ConnectionEffect> {
        phase = ConnectionPhase.IDLE
        error = null
        connectedBase = null
        webError = null
        retry = RetryMirror()
        intent = null
        wantWeb = false
        if (clearWebVisible) webVisible = false
        val effects = mutableListOf<ConnectionEffect>()
        if (showLocal) effects += ConnectionEffect.ShowLocal
        effects += ConnectionEffect.StateChanged
        return effects
    }

    fun cancelled(): List<ConnectionEffect> = reset(clearWebVisible = false, showLocal = false)

    fun disconnected(): List<ConnectionEffect> = reset(clearWebVisible = true, showLocal = true)

    private fun message(raw: String?, fallback: String): String =
        TunnelFailureHints.hint(raw) ?: raw?.takeIf { it.isNotBlank() } ?: fallback

    companion object {
        const val AUTH_FAILED_MESSAGE = "认证失败：无法刷新登录令牌"
    }
}
