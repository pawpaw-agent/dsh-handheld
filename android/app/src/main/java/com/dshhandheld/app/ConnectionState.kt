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
 * ConnectionManager handles token requests; MainActivity owns the WebView. This class owns
 * phase/error/base/retry/web-error/web-visible and the rules around them:
 * - a dial success only opens web after auth is ready (`authCompleted`);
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
        if (!visible) wantWeb = false
    }

    /** 首次拨号由认证完成回调收尾。复用、恢复和显式打开共用其余状态迁移。 */
    private fun setConnected(base: String): Boolean {
        val changed = phase != ConnectionPhase.CONNECTED || connectedBase != base ||
            error != null || retry != RetryMirror()
        phase = ConnectionPhase.CONNECTED
        connectedBase = base
        error = null
        retry = RetryMirror()
        return changed
    }

    fun tunnelAlive(base: String): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING || !setConnected(base)) return emptyList()
        return listOf(ConnectionEffect.StateChanged)
    }

    fun openWebLive(base: String): List<ConnectionEffect> {
        val changed = setConnected(base) || !wantWeb
        wantWeb = true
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

    /** 仅 Base 表示隧道已就绪；Rust 的重试成功快照不是第二次连接。 */
    fun retryChanged(next: RetryMirror, fallbackRawError: String?): List<ConnectionEffect> {
        if (phase == ConnectionPhase.CONNECTING || phase == ConnectionPhase.CONNECTED || next == retry) {
            return emptyList()
        }
        retry = next
        val last = next.lastError
        if (next.attempt > 0) {
            phase = ConnectionPhase.RETRYING
            if (!last.isNullOrBlank()) error = message(last, last)
        } else if (phase == ConnectionPhase.RETRYING) {
            phase = ConnectionPhase.FAILED
            error = message(last?.takeIf { it.isNotBlank() } ?: fallbackRawError, "连接失败")
        }
        return listOf(ConnectionEffect.StateChanged)
    }

    /** 首拨、手动打开、后台补票和恢复共用此出口。按完成时的意愿决定是否导航。 */
    fun authCompleted(base: String, verified: Boolean): List<ConnectionEffect> {
        val initial = phase == ConnectionPhase.CONNECTING
        if (initial) setConnected(base)
        if (phase != ConnectionPhase.CONNECTED || connectedBase != base) return emptyList()
        if (!verified) {
            if (!webVisible && webError == AUTH_FAILED_MESSAGE) {
                wantWeb = false
                return emptyList()
            }
            return reportWebError(AUTH_FAILED_MESSAGE)
        }
        val open = wantWeb || webVisible
        wantWeb = false
        val clearError = webError != null && (open || webError == AUTH_FAILED_MESSAGE)
        if (clearError) webError = null
        return buildList {
            if (initial || clearError) add(ConnectionEffect.StateChanged)
            if (open) add(ConnectionEffect.OpenWeb(base))
        }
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
