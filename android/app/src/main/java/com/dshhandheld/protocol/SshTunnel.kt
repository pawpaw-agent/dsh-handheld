package com.dshhandheld.protocol

import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import com.dshhandheld.diag.DiagLog
import uniffi.dsh_core.SshAuth
import uniffi.dsh_core.SshSession
import uniffi.dsh_core.TokenFetchOutcome
import uniffi.dsh_core.fetchLaunchToken as rustFetchLaunchToken

/**
 * SSH 本地端口转发 —— Rust 核心方案。
 *
 * 底层是 [SshSession]（rust/dsh-core/src/ssh.rs，russh）：密码/私钥认证、host key 校验、
 * known_hosts TOFU、本地端口转发、一次性 exec 全部由 Rust 核心完成；Kotlin 只负责生命周期、
 * 健康探针与重连策略。
 *
 * 转发端口由 [SshSession.startForward] 在候选端口（[preferredPorts]）中绑定第一个可用端口；
 * 断线由看门狗检测并重建会话（新端口 → onLocalBaseChanged）。
 *
 * ## 健康判定：真流量，不是"端口能连"
 *
 * [isHealthy] 与看门狗都用 [probeDataPlane]：**往转发口发一个真实 HTTP 请求**，
 * 收到任意 HTTP 状态行才算通。只探测"127.0.0.1:<port> 能 connect"是不够的 ——
 * 监听 socket 可能属于一条已被替换下来、SSH 通道已死的残留会话，那种情况下 connect
 * 立刻成功、真正的请求却永远没有回应，于是隧道"看起来连着"但页面永远转圈（实测过）。
 * 同一个探针同时就是这个隧道的 keepalive（周期性制造双向流量）。
 *
 * 隧道远端固定是 dsh web 的 HTTP 端点（[com.dshhandheld.app.SshConfig.DEFAULT_REMOTE_PORT]），
 * 所以用 HTTP 判定健康是成立的，也是用户真正关心的那个条件。
 *
 * ## 会话所有权
 *
 * [spawned] 记录派生过的每一个 [SshSession]（含已被替换下来的）。重建前先把旧会话回收掉：
 * 残留会话会一直占着本地端口并让健康检查被"冒名者"骗过。
 *
 * 令牌获取（[execOnce]）：复用同一份 SSH 配置，调用 [SshSession.exec] 执行远程命令并
 * 收集 stdout（一次性通道，不创建本地转发）。
 *
 * 对外契约（start/localBaseUrl/onStateChange/onLocalBaseChanged/close/execOnce）保持不变。
 */
class SshTunnel(
    private val sshHost: String,
    private val sshPort: Int,
    private val sshUser: String,
    private val remoteHost: String,
    private val remotePort: Int,
    private val auth: Auth,
    /**
     * 本地转发端口候选（由 Rust [SshSession.startForward] 按序绑定第一个空闲的）。**必须稳定**，理由见下方端口说明。
     *
     * 默认 [PORT_CANDIDATES]（3080 优先）。目前只有 DshApp 一处调用
     * （[com.dshhandheld.app.DshApp.ensureTunnel]），WebView 与后台通知共用同一条
     * 隧道，因此进程内就是一个端口。
     */
    private val preferredPorts: List<Int> = PORT_CANDIDATES,
) : Closeable {

    sealed class Auth {
        data class Password(val password: String) : Auth()
        data class KeyPair(val privateKeyFile: File, val passphrase: String? = null) : Auth()
    }

    private val started = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)

    /** 当前 owner：唯一被认作"我们的隧道"的 Rust SSH 会话。 */
    @Volatile private var session: SshSession? = null

    /**
     * 派生过的**全部** Rust SSH 会话（含已被替换下来的）。不回收就会泄漏：每个残留会话
     * 都占着一条 SSH 连接，并且可能继续监听着本地端口，让新会话绑定失败，
     * 同时让健康检查被"冒名者"骗过。
     */
    private val spawned: MutableList<SshSession> = Collections.synchronizedList(mutableListOf())

    @Volatile private var localPort: Int = 0

    /** 连续多少次重建都没能拿到可用隧道 —— 用于退避，别对着 SSH 服务端打连环拳。 */
    @Volatile private var consecutiveFailures: Int = 0

    private var reconnectThread: Thread? = null

    /**
     * 「立刻重试」信号。
     *
     * 为什么需要它：看门狗失败后按 5 / 15 / 45 秒退避（见 [backoffMs]）。如果手机
     * Wi-Fi 掉了一会儿才回来，退避中的那 45 秒就是**纯粹的干等** —— 用户看到的是
     * 「网回来了但还是连不上」。DshApp 注册系统网络回调，网络一恢复就调 [nudgeNow]，
     * 把失败计数清零并把等待打断。
     */
    @Volatile private var nudge: Boolean = false

    /** 隧道就绪后手机侧访问的本地基址（http://127.0.0.1:<port>）。 */
    @Volatile var localBaseUrl: String? = null
        private set

    @Volatile var onStateChange: ((String) -> Unit)? = null  // connecting / connected / reconnecting

    /**
     * 最近一次失败的原因（Rust SSH 的真实错误，或本类的判定）；成功时不清空、由调用方读走。
     *
     * 为什么需要它：[onStateChange] 在本项目里只被 DshApp 用来记日志，UI 拿不到 —— 于是
     * 「主机身份变了」「私钥读不了」这类**能改变用户下一步**的失败，全都塌缩成一句
     * 「连不上你的电脑（检查地址/账号/密码）」，把用户引向错误的方向。
     * 这个字段是给调用方把原因带到界面上的通道（见 `DshApp.lastTunnelError` 与
     * `TunnelFailureHints.hint`）。
     */
    @Volatile var lastError: String? = null
        private set

    /** 记下失败原因并广播状态；**所有失败路径都必须走这里**，别再直接 invoke。 */
    private fun fail(msg: String) {
        lastError = msg
        onStateChange?.invoke("failed: $msg")
    }

    /** 本地端口/基址变化（断线重连后会更换端口）；调用方需据此重新加载。 */
    @Volatile var onLocalBaseChanged: ((String) -> Unit)? = null

    /** 建立隧道并阻塞等待本地监听就绪（最多 [LOCAL_READY_TIMEOUT_MS] × [MAX_ATTEMPTS]）。成功返回本地端口。 */
    @Synchronized
    fun start(): Int {
        if (started.get()) return localPort
        started.set(true)
        connectOnce()
        // 守护：周期性探真流量（兼 keepalive），连续失败才判定不健康并重建
        reconnectThread = Thread {
            var misses = 0
            while (started.get()) {
                val up = isHealthy()
                if (up) {
                    misses = 0
                    consecutiveFailures = 0
                } else {
                    misses++
                    if (misses >= PROBE_MISS_LIMIT) {
                        misses = 0
                        onStateChange?.invoke("reconnecting")
                        if (connecting.compareAndSet(false, true)) {
                            try {
                                if (!connectOnce()) {
                                    consecutiveFailures++
                                    // 重建失败：**基址不能留着**。原先刻意不清（为了「重建后端口相同、
                                    // origin 不变」），但那是成功路径的理由；失败时留着它就等于对外
                                    // 宣布一个已经不通的地址（审计 H5：界面因此显示「已连上电脑」、
                                    // 点进去是死页面，且只有切前后台才自愈）。
                                    localBaseUrl = null
                                }
                            } finally {
                                connecting.set(false)
                            }
                        }
                    }
                }
                val sleepMs = when {
                    up -> PROBE_INTERVAL_MS
                    consecutiveFailures > 0 -> backoffMs()
                    else -> PROBE_RETRY_MS
                }
                sleepOrNudge(sleepMs) ?: return@Thread
            }
        }.apply { isDaemon = true; name = "ssh-tunnel-watchdog"; start() }
        return localPort
    }

    /**
     * **非阻塞**的存活判据：owner 进程还在、本地监听端口还占着。
     *
     * 与 [isHealthy] 的分工：那个要发真流量（最长阻塞 4.5s，只能后台线程用），
     * 这个只是读两个字段 —— 给 UI 判「现在到底有没有一条活着的隧道」用。
     *
     * 为什么需要它（2026-09-17 审计 H5）：界面原先的判据是 `sshTunnel != null`，
     * 而看门狗重建失败时 `sshTunnel` 与 `localBaseUrl` 都不会变 —— 于是「隧道已死」
     * 被稳定地显示成「已连上电脑」，点进去就是死页面。
     */
    val isUp: Boolean
        get() = started.get() && localPort > 0 && session?.isAlive() == true

    /**
     * 隧道是否可用：owner 存活 **且真的能过流量**（[probeDataPlane]）。
     *
     * 供复用判定：DshApp 只在「配置未变且健康」时把已有隧道交给下一个调用方，否则
     * 重建；MainActivity 回到前台时也用它决定要不要重连。因此这里必须用真探针 ——
     * 只看"端口能连"会把一条已经死掉的隧道判成健康，然后继续复用它（实测过）。
     *
     * ⚠️ 会阻塞到探针超时（正常几毫秒，异常最多 [PROBE_TIMEOUT_MS]），
     * 调用方必须在后台线程调用。
     */
    fun isHealthy(): Boolean {
        if (session?.isAlive() != true) return false
        val port = localPort
        return port > 0 && probeDataPlane(port)
    }

    /**
     * 真流量探针：往本地转发口发一个最小 HTTP 请求，收到任意 HTTP 状态行即算通
     * （dsh web 对无令牌请求回 401，同样算通）。
     *
     * 为什么不能用"能 connect"代替：本地监听可能属于一个已被替换、SSH 通道已死的
     * 残留进程 —— connect 立刻成功，请求却永远没有回应。这正是网页模式
     * "看起来连着、页面永远转圈"的成因。
     *
     * 同时它就是这个隧道的 keepalive：周期性的真实双向流量，比 SSH 层的空 keepalive
     * 更能防止链路被中间设备（NAT / WiFi 省电）静默丢弃。
     */
    private fun probeDataPlane(port: Int, timeoutMs: Int = PROBE_TIMEOUT_MS): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), PROBE_CONNECT_MS)
            s.soTimeout = timeoutMs
            s.getOutputStream().apply {
                write(("GET / HTTP/1.0\r\nHost: 127.0.0.1:$port\r\n"
                    + "Connection: close\r\n\r\n").toByteArray())
                flush()
            }
            val buf = ByteArray(16)
            var n = 0
            // 单次 read 可能只回来 "HT"，读到够判定的字节数或流结束为止
            while (n < 5) {
                val r = s.getInputStream().read(buf, n, buf.size - n)
                if (r <= 0) break
                n += r
            }
            n >= 5 && String(buf, 0, 5, Charsets.US_ASCII) == "HTTP/"
        }
    } catch (_: Exception) { false }

    /**
     * 外部信号：网络恢复 / 用户回到前台时调用 —— 清掉退避计数并**立即**重试一次。
     *
     * 只置标志、不直接建连：真正的重建仍然只发生在看门狗线程里，避免并发建连。
     */
    fun nudgeNow() {
        consecutiveFailures = 0
        nudge = true
    }

    /**
     * 可被打断的睡眠：被 [nudgeNow] 唤醒时立即返回 Unit；线程被中断时返回 null，
     * 调用方据此退出看门狗。
     *
     * 分片 500ms 轮询而不是 wait/notify：这段代码每轮只跑一次，实现越简单越好，
     * 唤醒延迟 500ms 对「网回来了立刻重连」完全够用。
     */
    private fun sleepOrNudge(ms: Long): Unit? {
        var left = ms
        while (left > 0 && started.get()) {
            if (nudge) {
                nudge = false
                return Unit
            }
            val step = if (left < 500L) left else 500L
            try {
                Thread.sleep(step)
            } catch (_: InterruptedException) {
                return null
            }
            left -= step
        }
        return Unit
    }

    /** 重建连续失败后的退避：OpenSSH 9.8+ 默认开着 PerSourcePenalties，别打连环拳。 */
    private fun backoffMs(): Long = when (consecutiveFailures) {
        0, 1 -> 5_000L
        2 -> 15_000L
        else -> 45_000L
    }

    private fun knownHostsPath(): String =
        File(homeDir ?: "/data/data/com.dshhandheld.app", ".ssh/known_hosts").absolutePath

    private fun toRustAuth(): SshAuth = when (val a = auth) {
        is Auth.Password -> SshAuth.Password(a.password)
        is Auth.KeyPair -> SshAuth.PrivateKey(a.privateKeyFile.absolutePath, a.passphrase)
    }

    private fun shutdownSession(s: SshSession) {
        spawned.remove(s)
        if (session === s) {
            session = null
            localPort = 0
        }
        runCatching { s.shutdown() }
        runCatching { s.close() }
    }

    /** 回收当前 owner（刻意不碰 [localBaseUrl]：重建后端口相同时 origin 不变）。 */
    private fun killCurrent() {
        session?.let { shutdownSession(it) }
        session = null
        localPort = 0
    }

    /** 回收全部派生过的会话。 */
    private fun killAll() {
        val all = synchronized(spawned) { spawned.toList() }
        for (s in all) shutdownSession(s)
        session = null
        localPort = 0
    }

    /** @return 是否拿到了可用的隧道（供看门狗统计连续失败次数）。 */
    private fun connectOnce(): Boolean {
        onStateChange?.invoke("connecting")
        killCurrent()
        for (attempt in 1..MAX_ATTEMPTS) {
            if (!started.get()) return false
            var candidate: SshSession? = null
            try {
                val s = SshSession.connect(
                    sshHost, sshPort, sshUser, toRustAuth(), knownHostsPath(), true
                )
                candidate = s
                spawned.add(s)
                val port = s.startForward(remoteHost, remotePort, preferredPorts)
                DiagLog.i(TAG, "rust ssh tune #$attempt: local port $port")
                if (!probeDataPlane(port)) {
                    throw IllegalStateException(
                        "本地端口已就绪，但对 dsh 的请求无响应"
                            + "（隧道可能已断，或电脑上的 dsh 没在运行）")
                }
                if (!started.get()) {
                    DiagLog.i(TAG, "隧道已关闭，放弃本次连接结果")
                    shutdownSession(s)
                    return false
                }
                session = s
                localPort = port
                val base = "http://127.0.0.1:$port"
                val changed = localBaseUrl != base
                val first = localBaseUrl == null
                localBaseUrl = base
                onStateChange?.invoke("connected")
                if (changed && !first) onLocalBaseChanged?.invoke(base)
                return true
            } catch (e: Throwable) {
                DiagLog.w(TAG, "rust ssh tune #$attempt 失败：${e.javaClass.simpleName}: ${e.message}")
                candidate?.let { shutdownSession(it) }
                if (attempt == MAX_ATTEMPTS) {
                    fail(e.message ?: "SSH 连接失败")
                }
            }
        }
        return false
    }

    /**
     * 在远端执行一条命令并收集 stdout（复用当前 Rust SSH 会话）。
     * 超时返回已收集的输出；失败返回 null。
     */
    /**
     * Collect and verify launch-token candidates over the current SSH session using the
     * Rust token module. Returns null when no SSH session is alive.
     */
    fun probeLaunchToken(remotePort: Int): TokenFetchOutcome? {
        val s = session ?: return null
        return try {
            rustFetchLaunchToken(s, remotePort)
        } catch (e: Exception) {
            DiagLog.w(TAG, "probeLaunchToken failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    fun execOnce(cmd: String, timeoutMs: Long = 8_000): String? {
        val s = session ?: return null
        return try {
            s.exec(cmd, timeoutMs.toInt().coerceAtLeast(1)).takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            DiagLog.w(TAG, "execOnce failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    override fun close() {
        started.set(false)
        // join 一下（审计 M10）：原先只 interrupt，看门狗可能正好在 connectOnce 里，
        // 于是 close 返回之后它还会把结果发布出来 —— 「断开必须赢」就又漏了一个窗口。
        // close() 的调用方都在后台线程（DshApp.closeTunnel 起 worker、ensureTunnel 在拨号线程）。
        reconnectThread?.let { th ->
            th.interrupt()
            runCatching { th.join(WATCHDOG_JOIN_MS) }
                .onFailure { Thread.currentThread().interrupt() }
        }
        reconnectThread = null
        killAll()
        localBaseUrl = null
    }

    companion object {
        private const val TAG = "SshTunnel"

        /**
         * 单次尝试里「连接 + 认证 + 本地监听就绪」的等待上限。
         *
         * 15s → 30s（2026-10-31）：真机日志显示同一条链路上认证要 9–14s，
         * 链路抖动时 15s 会直接把**已经连上**的拨号判死（`tune #N 未就绪（alive）`）。
         */
        private const val MAX_ATTEMPTS = 3

        /** `close()` 等看门狗收尾的上限（审计 M10）。 */
        private const val WATCHDOG_JOIN_MS = 1_000L

        /** 隧道 keepalive / 健康检查周期。 */
        private const val PROBE_INTERVAL_MS = 30_000L

        /**
         * 判定不健康后的短重试间隔。3s → 5s（配合同期把 miss 上限提到 4）。
         */
        private const val PROBE_RETRY_MS = 5_000L

        /**
         * 连续失败达到这个次数才拆掉重建。
         *
         * 2 → 4（2026-10-31）：原值配上 3s 超时 + 3s 间隔 = **12 秒**就拆隧道，
         * 而实测这条 Wi-Fi 链路有 80% 丢包、峰值 406ms 的抖动段 —— 于是出现
         * 「连上 12 秒就被自己拆掉」的死循环（日志里 21:09:06–21:10:47 连续六次）。
         * 现在一次抖动最多让探针连挂 4 次（约 30s 持续不通）才重建。
         */
        private const val PROBE_MISS_LIMIT = 4
        private const val PROBE_CONNECT_MS = 1_500

        /**
         * 单次探针的超时。3s → 8s：探针要穿过 SSH 隧道往返，
         * 链路 400ms 延迟 + TCP 重传时 3s 根本不够，会把好隧道判死。
         */
        private const val PROBE_TIMEOUT_MS = 8_000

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
}
