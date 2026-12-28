package com.dshhandheld.app

/**
 * Whether a failed RPC/stream/token-exchange should trigger 401 recovery (refresh launch token + rebuild DshClient).
 * Typed Rust errors (Unauthorized/Forbidden) cover RPC 401/403, token exchange rejection, and mux handshake 403;
 * the substring fallbacks keep compatibility with older native libraries and wrapper exceptions.
 */
internal fun isAuthRefreshRequired(t: Throwable): Boolean {
    var cur: Throwable? = t
    var depth = 0
    while (cur != null && depth < 8) {
        if (cur is uniffi.dsh_core.DshException.Unauthorized || cur is uniffi.dsh_core.DshException.Forbidden) return true
        val msg = cur.message.orEmpty()
        if (msg.contains("HTTP 401") || msg.contains("HTTP 403") ||
            msg.contains("unauthorized", ignoreCase = true) ||
            msg.contains("token exchange rejected") ||
            msg.contains("session cookie")
        ) return true
        cur = cur.cause
        depth++
    }
    return false
}
