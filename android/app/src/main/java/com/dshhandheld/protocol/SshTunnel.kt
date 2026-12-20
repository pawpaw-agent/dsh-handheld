package com.dshhandheld.protocol

import java.io.Closeable
import java.io.File
import com.dshhandheld.diag.DiagLog
import uniffi.dsh_core.RetrySnapshot
import uniffi.dsh_core.SshAuth
import uniffi.dsh_core.TokenFetchOutcome
import uniffi.dsh_core.TunnelEvent
import uniffi.dsh_core.TunnelManager

/**
 * SSH 本地端口转发 —— Rust 核心 [TunnelManager] 的薄封装。
 *
 * 连接/认证/本地转发/健康探针/重连退避/看门狗状态机全部在 Rust（rust/dsh-core/src/tunnel.rs）：
 * - 每次拨号最多 3 轮；初始失败后 Rust 继续自动重试（5s→15s→30s→60s→120s→300s，40 次上限）
 * - 健康探针每 30s 一次（真 HTTP 请求），连续 4 次失败后重建；稳态重连按 5s / 15s / 45s 退避
 * - `nudgeNow()` 清零失败计数并立即打断退避睡眠
 *
 * Kotlin 只做两件事：启动 Rust 监督器，并把 Rust 事件队列转成 [onStateChange] /
 * [onLocalBaseChanged] / [onRetryEvent] 回调（事件泵线程，500ms 轮询）。
 *
 * 本地端口候选（[PORT_CANDIDATES]）默认 3080，被占用时退到 13080；端口稳定关系到 WebView
 * origin / cookie / localStorage 的连续性。
 */
class SshTunnel(
    sshHost: String,
    sshPort: Int,
    sshUser: String,
    remoteHost: String,
    remotePort: Int,
    auth: Auth,
    preferredPorts: List<Int> = PORT_CANDIDATES,
) : Closeable {
    sealed class Auth {
        data class Password(val password: String) : Auth()
        data class KeyPair(val privateKeyFile: File, val passphrase: String? = null) : Auth()
    }

    private val manager: TunnelManager = TunnelManager(
        sshHost = sshHost,
        sshPort = sshPort,
        sshUser = sshUser,
        auth = when (val a = auth) {
            is Auth.Password -> SshAuth.Password(a.password)
            is Auth.KeyPair -> SshAuth.PrivateKey(a.privateKeyFile.absolutePath, a.passphrase)
        },
        knownHostsPath = knownHostsPath(),
        acceptUnknownHost = true,
        remoteHost = remoteHost,
        remotePort = remotePort,
        preferredPorts = preferredPorts,
    )

    @Volatile var localBaseUrl: String? = null
        private set

    /** 最近一次失败原因（Rust SSH 的真实错误，或本类的判定）；成功时不清空，由调用方读走。 */
    @Volatile var lastError: String? = null
        private set

    @Volatile var onStateChange: ((String) -> Unit)? = null

    /** 本地端口/基址变化（断线重连后会更换端口）；调用方需据此重新加载。 */
    @Volatile var onLocalBaseChanged: ((String) -> Unit)? = null

    /** 每次收到 Base 事件都调用（含同端口重连，changed=false）；用于同步事件流生命周期。 */
    @Volatile var onBaseUpdated: ((String) -> Unit)? = null

    /** Rust 初始自动重试状态（由 Rust TunnelManager 驱动并持久重试，Kotlin 只做 UI 适配）。 */
    @Volatile var onRetryEvent: ((RetrySnapshot) -> Unit)? = null

    @Volatile private var closed = false
    @Volatile private var started = false
    private var eventThread: Thread? = null

    /** 非阻塞的存活判据：监督器运行中、本地监听端口占着且 SSH 会话还活着。 */
    val isUp: Boolean
        get() = !closed && manager.isUp()

    /** 建立隧道并阻塞等待本地监听就绪。成功返回本地端口，失败返回 0（原因见 [lastError]）。 */
    @Synchronized
    fun start(): Int {
        if (closed) return 0
        if (started) return localBaseUrl?.substringAfterLast(':')?.toIntOrNull() ?: 0
        started = true
        eventThread = Thread({ pumpEvents() }, "ssh-tunnel-events").apply {
            isDaemon = true
            start()
        }
        val port = try {
            manager.start()
        } catch (e: Exception) {
            DiagLog.w(TAG, "tunnel start failed: ${e.javaClass.simpleName}: ${e.message}")
            -1
        }
        // Rust 已同步写入状态；这里立即同步给调用方，避免事件泵尚未消费时的竞态。
        localBaseUrl = manager.localBaseUrl()
        lastError = manager.lastError()
        return if (port > 0) port else 0
    }

    private fun pumpEvents() {
        while (!closed) {
            val event = try {
                manager.nextEvent(500)
            } catch (e: Exception) {
                if (!closed) DiagLog.w(TAG, "event pump stopped: ${e.javaClass.simpleName}: ${e.message}")
                return
            } ?: continue
            if (closed) return
            when (event) {
                is TunnelEvent.State -> {
                    val state = event.state
                    if (state.startsWith("failed: ")) {
                        lastError = state.removePrefix("failed: ").trim()
                    } else if (state.startsWith("failed")) {
                        lastError = manager.lastError() ?: lastError
                    }
                    runCatching { onStateChange?.invoke(state) }
                        .onFailure { DiagLog.w(TAG, "onStateChange failed: ${it.message}") }
                }
                is TunnelEvent.Retry -> {
                    runCatching { onRetryEvent?.invoke(event.snapshot) }
                        .onFailure { DiagLog.w(TAG, "onRetryEvent failed: ${it.message}") }
                }
                is TunnelEvent.Base -> {
                    localBaseUrl = event.base
                    runCatching { onBaseUpdated?.invoke(event.base) }
                        .onFailure { DiagLog.w(TAG, "onBaseUpdated failed: ${it.message}") }
                    if (event.changed) {
                        runCatching { onLocalBaseChanged?.invoke(event.base) }
                            .onFailure { DiagLog.w(TAG, "onLocalBaseChanged failed: ${it.message}") }
                    }
                }
                TunnelEvent.BaseCleared -> localBaseUrl = null
            }
        }
    }

    /** 当前 Rust 初始重试快照（Waiting/Dialing 时有值，成功/耗尽/关闭后 null）；供 DshApp 同步首次失败状态。 */
    fun retrySnapshot(): RetrySnapshot? {
        if (closed) return null
        return runCatching { manager.retrySnapshot() }.getOrNull()
    }

    /** 隧道是否可用：监督器存活且真流量探针（HTTP GET /）拿到状态行。阻塞最长约 8s，须后台调用。 */
    fun isHealthy(): Boolean = if (closed) false else try {
        manager.isHealthy()
    } catch (e: Exception) {
        DiagLog.w(TAG, "isHealthy failed: ${e.javaClass.simpleName}: ${e.message}")
        false
    }

    /** 网络恢复/回到前台时调用：清零失败计数并立即打断退避等待。 */
    fun nudgeNow() {
        if (closed) return
        runCatching { manager.nudgeNow() }
            .onFailure { DiagLog.w(TAG, "nudgeNow failed: ${it.message}") }
    }

    /** 在远端执行一条命令并收集 stdout（复用当前 Rust SSH 会话）。失败/空输出返回 null。 */
    fun execOnce(cmd: String, timeoutMs: Long = 8_000): String? {
        if (closed) return null
        return try {
            manager.execOnce(cmd, timeoutMs.toInt().coerceAtLeast(1))
        } catch (e: Exception) {
            DiagLog.w(TAG, "execOnce failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /** 通过当前 SSH 会话收集并验证启动 token 候选（由 Rust token 模块完成）。 */
    fun probeLaunchToken(remotePort: Int): TokenFetchOutcome? {
        if (closed) return null
        return try {
            manager.fetchLaunchToken(remotePort)
        } catch (e: Exception) {
            DiagLog.w(TAG, "probeLaunchToken failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        started = false
        val thread = eventThread
        eventThread = null
        thread?.interrupt()
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(CLOSE_JOIN_MS) }
        }
        runCatching { manager.shutdown() }
            .onFailure { DiagLog.w(TAG, "manager shutdown failed: ${it.message}") }
        runCatching { manager.close() }
            .onFailure { DiagLog.w(TAG, "manager close failed: ${it.message}") }
        localBaseUrl = null
    }

    companion object {
        private const val TAG = "SshTunnel"
        private const val CLOSE_JOIN_MS = 1_000L

        /** WebView 用的本地转发端口候选（按序取第一个空闲的）：3080 与 dsh web
         *  默认端口一致，被占时退到 13080。端口必须稳定：WebView 的 origin 依赖它。 */
        val PORT_CANDIDATES = listOf(3080, 13080)

        /**
         * Rust SSH 核心使用的 HOME（由 DshApp.onCreate 注入 `filesDir`），
         * 拼接出的 `$HOME/.ssh/known_hosts` 与旧版 dropbear 的信任记录保持同一路径，兼容已有信任。
         */
        @Volatile
        var homeDir: String? = null
    }

    private fun knownHostsPath(): String =
        File(homeDir ?: "/data/data/com.dshhandheld.app", ".ssh/known_hosts").absolutePath
}
