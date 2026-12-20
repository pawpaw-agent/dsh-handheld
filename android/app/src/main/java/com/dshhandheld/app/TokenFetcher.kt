package com.dshhandheld.app

import android.content.SharedPreferences
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.SshTunnel

/**
 * 通过 SSH 自动获取 dsh web 的浏览器认证 token（journald / 运行日志），
 * 候选收集、去重与逐个 curl 验证由 Rust 核心 [uniffi.dsh_core.fetchLaunchToken] 完成；
 * 这里只负责偏好存储与诊断日志。
 */
object TokenFetcher {
    /** dsh 0.1.2+ 一次性启动 token 的偏好键（服务重启后自动更新）。 */
    const val PREF_SERVER_TOKEN = "server_token"
    private const val TAG = "DshHandheld"

    /**
     * 抓取并验证 launch token。
     *
     * `remotePortOverride`：手动连接时表单端口可能尚未落盘，调用方应传入本次实际使用的
     * 远端端口，避免拿旧保存配置的端口去验证。并发调用由 `@Synchronized` 串行化，
     * 避免多个 TokenFetcher 同时占用同一条 SSH exec 会话。
     */
    @Synchronized
    fun fetch(tunnel: SshTunnel, prefs: SharedPreferences, remotePortOverride: Int? = null): String? {
        val remotePort = remotePortOverride ?: SshConfig.load(prefs)?.remotePort ?: SshConfig.DEFAULT_REMOTE_PORT
        val outcome = tunnel.probeLaunchToken(remotePort)
        if (outcome == null) {
            DiagLog.w(TAG, "autoFetchToken: 无活动 SSH 会话，回退手动 token")
            return null
        }
        DiagLog.i(TAG, "autoFetchToken: 收集到 ${outcome.candidateCount} 个候选")
        outcome.statuses.forEachIndexed { index, status ->
            val accepted = status == "303" || status == "200"
            DiagLog.i(TAG, "autoFetchToken: 候选#$index 验证=$status ${if (accepted) "接受" else "跳过"}")
        }
        val token = outcome.token
        if (token == null) {
            DiagLog.w(TAG, "autoFetchToken: 没有已验证的候选；保留现有 token")
            return null
        }
        // 双重保险：Rust 只在验证通过时返回 token；未验证候选绝不覆盖 SecurePrefs 中已有 token。
        if (!outcome.verified) {
            DiagLog.w(TAG, "autoFetchToken: 候选未验证，拒绝写入 len=${token.length}")
            return null
        }
        // 只记长度：令牌前缀本身也是凭据
        DiagLog.i(TAG, "autoFetchToken: SUCCESS（已验证）len=${token.length}")
        SecurePrefs.putString(prefs, PREF_SERVER_TOKEN, token)
        return token
    }
}
