package com.dshhandheld.diag

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Format once before dispatch. Never pass a raw Throwable to an Android log overload. */
internal object LogText {
    private val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.ROOT)
        .withZone(ZoneId.systemDefault())
    private val privateKey = Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|\z)""")
    private val userInfo = Regex("""(?i)\b([a-z][a-z0-9+.-]*://)[^/\s?#@]+@""")
    // URL tokens have a delimiter. Free-form values may contain spaces, quotes or
    // multiple cookies: mask to the end of that line rather than guessing.
    private val credential = Regex(
        """(?i)([?&](?:access_token|refresh_token|token)=)[^&\s#]*""" +
            """|(\b(?:password|passwd|passphrase|keyPass|privateKey|secret|api[_-]?key|cookie|authorization|(?:access_|refresh_)?token)["']?[ \t]*[:=][ \t]*)[^\r\n]*"""
    )

    fun redact(text: String): String {
        val safe = userInfo.replace(privateKey.replace(text, "[private key removed]"), "$1***@")
        return credential.replace(safe, "$1$2***")
    }

    fun message(text: String, limit: Int = 4000): String {
        val safe = redact(text.take(limit))
        return if (text.length > limit) "$safe…[截断]" else safe
    }

    fun line(level: Char, tag: String, safe: String): String =
        "${clock.format(Instant.now())} $level/$tag: " + safe.trimEnd().replace("\r", "").replace("\n", "\n    ")
}
