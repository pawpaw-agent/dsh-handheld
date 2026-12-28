package com.dshhandheld.app

import uniffi.dsh_core.DshException

/**
 * Whether a failed RPC/stream/token-exchange should trigger 401 recovery (refresh launch token + rebuild DshClient).
 * Typed Rust errors (Unauthorized/Forbidden) cover RPC 401/403, token exchange rejection, and mux handshake 403;
 * the substring fallbacks keep compatibility with older native libraries and wrapper exceptions.
 */
internal fun isAuthRefreshRequired(t: Throwable): Boolean {
    var cur: Throwable? = t
    var depth = 0
    var legacyMatch = false
    while (cur != null && depth < 8) {
        // Prefer the typed cause over a wrapper repeating e.g. "token exchange rejected: HTTP 429".
        if (cur is DshException) return cur is DshException.Unauthorized || cur is DshException.Forbidden
        val msg = cur.message.orEmpty()
        if (msg.contains("HTTP 401") || msg.contains("HTTP 403") ||
            msg.contains("unauthorized", ignoreCase = true) ||
            msg.endsWith("token exchange rejected") ||
            msg.contains("session cookie")
        ) legacyMatch = true
        cur = cur.cause
        depth++
    }
    return legacyMatch
}
