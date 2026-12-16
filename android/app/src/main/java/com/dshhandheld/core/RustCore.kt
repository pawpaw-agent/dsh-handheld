package com.dshhandheld.core

import uniffi.dsh_core.coreVersion

/** Access to the native Rust core (UniFFI). */
object RustCore {
    /** Returns the Rust core version, or a diagnostic string if the library failed to load. */
    fun version(): String = try {
        coreVersion()
    } catch (t: Throwable) {
        "unavailable (${t.javaClass.simpleName}: ${t.message})"
    }
}
