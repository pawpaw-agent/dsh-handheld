package com.dshhandheld.app

import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.SshTunnel

/** Discovery has no side effects. Only the current session may publish a verified result. */
internal object TokenFetcher {
    private const val TAG = "DshHandheld"

    fun fetch(tunnel: SshTunnel, remotePort: Int): String? {
        val outcome = tunnel.probeLaunchToken(remotePort)
        if (outcome == null) {
            DiagLog.w(TAG, "autoFetchToken: SSH 会话不可用")
            return null
        }
        DiagLog.i(TAG, "autoFetchToken: 候选=${outcome.candidateCount} 已检测=${outcome.statuses.size} verified=${outcome.verified}")
        return outcome.token?.takeIf { outcome.verified && it.isNotBlank() }
    }
}
