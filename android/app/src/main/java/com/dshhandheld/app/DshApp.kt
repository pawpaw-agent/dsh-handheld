package com.dshhandheld.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.MutableContextWrapper
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.annotation.RequiresApi
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.HarnessEventsClient
import com.dshhandheld.protocol.SshTunnel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import uniffi.dsh_core.RetryPhase
import uniffi.dsh_core.RetrySnapshot

/** 回合结束后等待空闲确认的窗口：避免 Goal 自动续跑/快速连续轮次每轮都弹通知。 */
private const val TURN_NOTIFY_IDLE_GRACE_MS = 3_000L

/** Process owner of the retained WebView, the selected SSH session and its notifications.
 * Rust supervises SSH retries. Only a verified grant for this dial may start a WebView
 * login or event subscription, even when two hosts use the same localhost port. */
class DshApp : Application() {

    /** WebView 保留实例（WebView 方案默认界面；跨 Activity 重建保活）。 */
    @Volatile
    var retainedWebView: WebView? = null
        private set

    /** 保活 WebView 的 context 包装器，随当前 MainActivity 切换，销毁时换回 application。 */
    @Volatile
    private var retainedWebViewContext: MutableContextWrapper? = null

    /** 取保活 WebView；首次调用创建，每次 Activity 重建把 base context 指向新 Activity。 */
    fun obtainWebView(activity: Activity): WebView {
        val existing = retainedWebView
        val wrapper = retainedWebViewContext
        if (existing != null && wrapper != null) {
            if (wrapper.baseContext !== activity) {
                DiagLog.i(TAG, "obtainWebView: 复用保活实例，context → ${activity.javaClass.simpleName}")
                wrapper.baseContext = activity
            }
            return existing
        }
        DiagLog.i(TAG, "obtainWebView: 首次创建")
        val w = MutableContextWrapper(activity)
        retainedWebViewContext = w
        return WebView(w).also { view ->
            retainedWebView = view
        }
    }

    /** Called on the UI thread before disposing a dead renderer. */
    fun discardWebView(view: WebView) {
        if (retainedWebView !== view) return
        retainedWebView = null
        retainedWebViewContext = null
    }

    /** Activity 销毁时把 WebView context 换回 application，释放 Activity 引用。 */
    fun releaseWebViewContext() {
        retainedWebViewContext?.let {
            if (it.baseContext !== this) {
                DiagLog.i(TAG, "releaseWebViewContext: context → application")
                it.baseContext = this
            }
        }
    }

    /** 事件流报告的「正在跑」状态（供旧 WebView MainActivity 决定后台是否 pauseTimers）。 */
    val pageBusy: Boolean get() = runningSessions.isNotEmpty()

    // ── 前台判定 ────────────────────────────────────────────────────────
    /**
     * 当前有几个 Activity 处于 started 状态（0 = 用户在别的 App 或熄屏）。
     *
     * 用**计数**而不是布尔：Activity 切换时 `B.onStart` 早于 `A.onStop`，
     * 布尔会被后到的 `A.onStop` 抹成「不在前台」。
     */
    private val visibleActivities = java.util.concurrent.atomic.AtomicInteger(0)

    fun onActivityStarted() {
        val n = visibleActivities.incrementAndGet()
        DiagLog.i(TAG, "Activity started（可见数 $n）")
    }

    fun onActivityStopped() {
        val n = visibleActivities.updateAndGet { if (it > 0) it - 1 else 0 }
        DiagLog.i(TAG, "Activity stopped（可见数 $n）")
    }

    private val owner = SessionOwner<SshTunnel>()
    val sshTunnel: SshTunnel? get() = owner.current?.tunnel

    @Volatile
    var lastTunnelError: String? = null
        private set

    /** 隧道基址变化的订阅者（目前只有 MainActivity 订阅）。 */
    interface TunnelObserver {
        fun onTunnelBaseChanged(base: String) {}

        /**
         * 隧道「可用 ↔ 不可用」变了。
         *
         * 为什么要单独一条（2026-09-17 审计 H5）：看门狗的 `onStateChange` 原先只被
         * [ensureTunnel] 写成一行日志，而界面判「连上没有」用的是 `sshTunnel != null` ——
         * 看门狗重建失败时那个对象还在，于是界面稳定地显示「已连上电脑」、
         * 点进去是死页面，只有切前后台才自愈。
         */
        fun onTunnelAliveChanged(alive: Boolean) {}

        /**
         * 自动重试状态变了（拨号失败 → 进入退避等待 / 开始拨号 / 拨通 / 被取消）。
         *
         * 参数与 [TunnelRetryState] 一一对应：[attempt] = 序列内第几次（**0 = 不在重试**），
         * [nextAtMs] = 下一次拨号的时刻（[SystemClock.elapsedRealtime] 基准；0 = 正在拨号），
         * [lastError] = 最近一次失败原因（Rust SSH 的原始机器文本，界面自己决定怎么翻译）。
         *
         * **带默认实现**：既有订阅者不必改动（目前只有 MainActivity 一处订阅）。
         */
        fun onRetryStateChanged(attempt: Int, nextAtMs: Long, lastError: String?) {}

        /** 初始失败进入自动重试后拨通：界面据此补完 token/落盘/开屏，避免卡在「连接中…」。 */
        fun onAutoRetryConnected(cfg: SshConfig, base: String) {}
    }

    private val tunnelObservers = CopyOnWriteArrayList<TunnelObserver>()

    /** Only background workers take this lock. */
    private val dialLock = Any()

    /** 正在后台回收旧隧道的线程；下一次拨号前 join 它，端口稳定才不会被自己人白漂一次。 */
    @Volatile
    private var pendingClose: Thread? = null

    fun addTunnelObserver(o: TunnelObserver) {
        if (!tunnelObservers.contains(o)) tunnelObservers.add(o)
    }

    fun removeTunnelObserver(o: TunnelObserver) {
        tunnelObservers.remove(o)
    }

    /**
     * 界面上判「现在有没有一条**活着**的隧道」用这个，不要直接读 [sshTunnel]。
     *
     * 区别在隧道死掉之后：`sshTunnel` 仍指向那个对象（复用判定还要用它），而这里返回 null。
     * 判据是非阻塞的 [SshTunnel.isUp]（进程在 + 端口占着），主线程可以随时调。
     */
    fun liveTunnel(): SshTunnel? = sshTunnel?.takeIf { tunnel ->
        runCatching { tunnel.isUp }.getOrDefault(false) && sshTunnel === tunnel
    }

    /** 「任务完成」通知开关是否开着（决定回合结束时要不要发通知，见 [handleHostTurnStatusOnMain]）。 */
    fun turnNotifyEnabled(): Boolean = prefs.getBoolean(PREF_NOTIF_TURN, false)

    // Only touch the subscription on the main thread, never from the Rust event pump.
    private var eventsClient: HarnessEventsClient? = null
    private var eventsBase: String? = null
    private var eventsGrant: WebAuth? = null

    /**
     * 事件流报告的「正在跑」的会话集合与待发通知（均在主线程访问；事件线程只负责 post）。
     *
     * 这是**权威**回合状态：页面适配层移除后，它自己就是完整的一路来源。
     * 用集合而非单个会话，多会话/子智能体并行时不会互相覆盖；回合结束后延迟 3s 确认仍空闲
     * 才通知，Goal 自动续跑的下一轮会取消待发通知。
     */
    private val turnNotifyHandler = Handler(Looper.getMainLooper())
    private val runningSessions = HashSet<String>()
    private val pendingTurnNotifications = HashMap<String, Runnable>()

    /** 取消所有尚未发出的回合完成通知（关闭通知开关时调用）。 */
    fun cancelPendingTurnNotifications() {
        turnNotifyHandler.post {
            pendingTurnNotifications.values.forEach { turnNotifyHandler.removeCallbacks(it) }
            pendingTurnNotifications.clear()
        }
    }

    /** No URL-keyed credentials: localhost:3080 may already be forwarding to a different PC. */
    internal fun webAuth(base: String): WebAuth? {
        val lease = owner.current ?: return null
        return lease.auth?.takeIf { lease.tunnel.localBaseUrl == base && owner.current === lease }
    }

    /** Background only. Publication is conditional even if the SSH command finished after cancel. */
    fun refreshLaunchToken(tunnel: SshTunnel?, remotePortOverride: Int? = null): String? {
        val lease = owner.current ?: return null
        if (lease.tunnel !== tunnel || (remotePortOverride != null && remotePortOverride != lease.remotePort)) return null
        val before = lease.auth
        val grant = owner.refresh(lease) { TokenFetcher.fetch(lease.tunnel, lease.remotePort) } ?: return null
        if (before !== grant) {
            DiagLog.i(TAG, "登录令牌已验证，更新事件订阅 dial=${lease.ticket}")
            syncEventsClient()
        }
        return grant.token
    }

    /** Serialize subscription changes and notification delivery on the main thread.
     * A callback already in the main queue must still belong to the active subscription. */
    fun syncEventsClient() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            turnNotifyHandler.post { syncEventsClient() }
            return
        }
        val lease = owner.current
        val base = liveTunnel()?.localBaseUrl
        val grant = lease?.auth
        if (lease == null || base == null || grant == null || owner.current !== lease) {
            stopEventsClient()
            return
        }
        if (eventsGrant === grant && eventsBase == base) {
            eventsClient?.nudgeNow()
            return
        }
        stopEventsClient()
        fun valid() = owner.current === lease && lease.auth === grant && lease.tunnel.localBaseUrl == base
        lateinit var client: HarnessEventsClient
        fun deliver(action: () -> Unit) {
            turnNotifyHandler.post { if (eventsClient === client && valid()) action() }
        }
        client = HarnessEventsClient(
            baseUrl = base,
            tokenProvider = { if (valid()) grant.token else null },
            onStatus = { id, running -> deliver { handleHostTurnStatusOnMain(id, running) } },
            onSessionNamed = { id, name -> deliver { sessionNames[id] = name } },
            onAuthRejected = {
                // Runs on the event worker. An unchanged token must not restart its backoff.
                if (valid()) refreshLaunchToken(lease.tunnel)
            },
        )
        eventsBase = base
        eventsGrant = grant
        eventsClient = client
        client.start()
        DiagLog.i(TAG, "事件流：订阅 $base dial=${lease.ticket}")
    }

    private fun stopEventsClient() {
        eventsClient?.stop()
        eventsClient = null
        eventsBase = null
        eventsGrant = null
    }

    private val sessionNames = HashMap<String, String>()

    private fun handleHostTurnStatusOnMain(sessionId: String, running: Boolean) {
        if (running) {
            pendingTurnNotifications.remove(sessionId)?.let { pending ->
                turnNotifyHandler.removeCallbacks(pending)
                DiagLog.i(TAG, "回合重新开始，取消待发通知（session=$sessionId，可能是 Goal 自动续跑）")
            }
            if (runningSessions.add(sessionId)) {
                DiagLog.i(TAG, "事件流报告回合开始（session=$sessionId）")
            }
            return
        }
        if (!runningSessions.remove(sessionId)) return
        pendingTurnNotifications.remove(sessionId)?.let { turnNotifyHandler.removeCallbacks(it) }
        DiagLog.i(TAG, "事件流报告回合结束（session=$sessionId，${TURN_NOTIFY_IDLE_GRACE_MS}ms 空闲确认后通知）")
        val pending = Runnable {
            pendingTurnNotifications.remove(sessionId)
            if (sessionId in runningSessions) return@Runnable
            val foreground = visibleActivities.get() > 0
            if (!turnNotifyEnabled()) return@Runnable
            if (foreground) { DiagLog.i(TAG, "App 在前台，不发通知"); return@Runnable }
            // C1：会话名现在由事件流的 `api-session/added` 提供（注入层移除后 App 自己订）。
            // 取不到就退回「会话 …后6位」—— 多会话时至少能区分是哪一条跑完了，
            // 比恒定的「回到 App 看结果」有用；也绝不显示空名。
            val label = sessionNames[sessionId]?.takeIf { it.isNotBlank() }
                ?: "会话 …${sessionId.takeLast(6)}"
            DiagLog.i(TAG, "回合完成通知：会话=$sessionId（有名字=${sessionNames.containsKey(sessionId)}）")
            Notifier.turnDone(this, label, sessionId)
        }
        pendingTurnNotifications[sessionId] = pending
        turnNotifyHandler.postDelayed(pending, TURN_NOTIFY_IDLE_GRACE_MS)
    }

    private fun notifyTunnelAlive(alive: Boolean) {
        DiagLog.i(TAG, "隧道可用性：alive=$alive（通知 ${tunnelObservers.size} 个观察者）")
        tunnelObservers.forEach { o ->
            runCatching { o.onTunnelAliveChanged(alive) }
                .onFailure { DiagLog.w(TAG, "观察者 onTunnelAliveChanged 抛异常：${it.message}") }
        }
    }

    /**
     * 网络恢复时立刻唤醒隧道看门狗。
     *
     * 为什么需要它（2026-10-30 实测）：手机 Wi-Fi 掉一会儿再回来时，隧道看门狗
     * 正处于 5s / 15s / 45s 的退避等待里（见 Rust TunnelManager 的 backoff_ms）；这段等待与网络状态无关，纯属白等，
     * 表现就是用户说的「网明明回来了却还是连不上」。这里在系统报告网络可用时
     * 调 [SshTunnel.nudgeNow] 把退避清零并打断睡眠。
     *
     * 只用 default network 回调（不是 requestNetwork）：我们只关心「现在有没有网」，
     * 不关心是哪一条；重复触发无副作用 —— nudge 只是置标志位。
     */
    private fun watchNetworkForTunnel() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val t = sshTunnel
                    if (t != null) {
                        // 包括初始失败后 Rust 正在重试的隧道：nudge 会立刻打断退避并清零下一档退避。
                        DiagLog.i(TAG, "网络已恢复 → 让隧道立即检查/重试")
                        t.nudgeNow()
                    }
                }
            })
        } catch (t: Throwable) {
            // 注册失败（个别 ROM 限制）不该影响启动：退避仍在，只是恢复慢一点
            DiagLog.w(TAG, "网络回调注册失败：${t.javaClass.simpleName} ${t.message}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        // 诊断日志必须最先起来：后面每一行 DiagLog 都依赖它把文件打开
        DiagLog.init(filesDir)
        DiagLog.i(TAG, "rust core: ${com.dshhandheld.core.RustCore.version()}")
        DiagLog.i(TAG, "DshApp.onCreate: ${pkgVersion()}")
        reportLastExit()
        // HOME 用 filesDir：Rust SSH 核心读写 $HOME/.ssh/known_hosts（沿用旧版同一路径）。
        SshTunnel.homeDir = filesDir.absolutePath
        watchNetworkForTunnel()
        // 开关打开着就把通知渠道准备好（顺手做一次渠道迁移：删掉旧的 dsh-turn）。
        // 不能等到第一条通知才建：渠道是用户在系统设置里能单独调的对象，
        // 「第一条通知之前看不到它」会让「为什么没弹横幅」变成一个查不到的空白。
        if (prefs.getBoolean(PREF_NOTIF_TURN, false)) {
            Notifier.ensureChannels(this)
        }
        // Legacy global tokens cannot be attributed to a specific host. Never migrate or use them.
        prefs.edit().remove("server_token").remove("url").apply()
    }

    private fun pkgVersion(): String = try {
        "v${packageManager.getPackageInfo(packageName, 0).versionName}"
    } catch (_: Exception) {
        "v?"
    }

    /**
     * 把「上一次进程为什么没了」记进诊断日志。
     *
     * 数据源是系统落盘的 `ApplicationExitInfo`（API 30+）—— 系统里**唯一**既重启不丢、
     * 应用自己又读得到的记录（logcat 读不到；dropbox 要 DUMP 权限，只有 adb 能看）。
     * 实测正是靠它把「客户端突然没了」定性成 `reason=3 (LOW_MEMORY)` 而不是崩溃：
     * `dumpsys activity exit-info` 里是同一份数据，但那个要电脑。
     */
    private fun reportLastExit() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) reportLastExitR()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun reportLastExitR() {
        try {
            val am = getSystemService(ActivityManager::class.java) ?: return
            val reasons = am.getHistoricalProcessExitReasons(packageName, 0, 3)
            if (reasons.isEmpty()) {
                DiagLog.i(TAG, "退出历史: 无记录")
                return
            }
            val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
            reasons.forEachIndexed { i, r ->
                DiagLog.w(TAG, "退出历史 #$i: ${fmt.format(Date(r.timestamp))} ${exitReasonText(r.reason)}"
                    + " importance=${r.importance} rss=${r.rss / 1024}MB desc=${r.description}")
            }
            // 顶部摘要优先给**最近的异常退出**：包更新 / 用户主动停止 / 正常退出都是
            // "无事发生"，却会把真正的问题（崩溃、被杀）从最近一条的位置挤掉 ——
            // 实测就是这样：安装新版后第一条永远是「应用被更新」。
            val notable = reasons.firstOrNull { isAbnormal(it.reason) } ?: reasons[0]
            DiagLog.lastExitSummary = fmt.format(Date(notable.timestamp)) + "  " + exitReasonText(notable.reason)
        } catch (e: Exception) {
            // 个别 ROM 会对非系统包拒绝这个查询；记录但不影响启动
            DiagLog.w(TAG, "读退出历史失败: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun isAbnormal(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> true
        else -> false
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exitReasonText(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "正常退出"
        ApplicationExitInfo.REASON_SIGNALED -> "被信号杀死"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "系统内存不足被杀"
        ApplicationExitInfo.REASON_CRASH -> "崩溃（Java 异常）"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "崩溃（native）"
        ApplicationExitInfo.REASON_ANR -> "无响应（ANR）"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "初始化失败"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变更"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源占用过高"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "用户主动停止"
        ApplicationExitInfo.REASON_USER_STOPPED -> "被用户停止"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "依赖进程死亡"
        ApplicationExitInfo.REASON_FREEZER -> "被冻结"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "包状态变更"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "应用被更新"
        ApplicationExitInfo.REASON_OTHER -> "其它"
        else -> "未知（$reason）"
    }

    // ── 隧道所有权 ────────────────────────────────────────────────

    /** Reserve before scheduling a worker. Disconnect and host changes revoke the old grant
     * immediately, not after a queued dial finally acquires the slow lock. Main thread only. */
    fun beginDial(): Long {
        val old = owner.invalidate()
        stopEventsClient()
        runningSessions.clear()
        sessionNames.clear()
        pendingTurnNotifications.values.forEach { turnNotifyHandler.removeCallbacks(it) }
        pendingTurnNotifications.clear()
        retryState = TunnelRetryState()
        lastTunnelError = null
        if (old != null) {
            pendingClose = Thread({ old.close() }, "tunnel-close").apply { isDaemon = true; start() }
        }
        return owner.generation
    }

    /** Blocking, worker only. Rust owns all retries after start(); the short owner lock
     * protects publication, never SSH, shutdown, token discovery or observers. */
    fun ensureTunnel(cfg: SshConfig, ticket: Long): SshTunnel? = synchronized(dialLock) {
        if (ticket != owner.generation) return null
        pendingClose?.join(CLOSE_JOIN_MS)
        if (ticket != owner.generation) return null
        val t = build(cfg) ?: return null
        var published = false
        try {
            observe(t, cfg, ticket)
            t.start()
            val base = t.localBaseUrl
            val waiting = if (base == null) t.retrySnapshot() else null
            synchronized(owner) {
                if (ticket != owner.generation) return null
                lastTunnelError = t.lastError
                if (base == null && waiting == null) return null
                if (!owner.publish(ticket, t, cfg.remotePort)) return null
                published = true
                if (waiting != null) retryState = retryFrom(waiting)
            }
            DiagLog.i(TAG, "ensureTunnel: dial=$ticket base=$base retry=${waiting?.attempt}")
            if (base != null) t else null
        } finally {
            if (!published) t.close()
        }
    }

    private fun observe(t: SshTunnel, cfg: SshConfig, ticket: Long) {
        fun dispatch(action: () -> Unit) {
            retryHandler.post {
                if (owner.generation == ticket && sshTunnel === t) action()
            }
        }
        t.onStateChange = { state ->
            DiagLog.i(TAG, "tunnel dial=$ticket state=$state")
            if (state.startsWith("failed") || state == "reconnecting") dispatch {
                if (state.startsWith("failed")) lastTunnelError = t.lastError
                stopEventsClient()
                notifyTunnelAlive(false)
            }
        }
        // Rust emits connected BEFORE Base. Only Base is safe to use for navigation.
        t.onBaseUpdated = { base ->
            dispatch {
                if (base != t.localBaseUrl) return@dispatch
                lastTunnelError = null
                syncEventsClient()
                notifyTunnelAlive(true)
            }
        }
        t.onLocalBaseChanged = { base ->
            dispatch {
                if (base == t.localBaseUrl) tunnelObservers.forEach { it.onTunnelBaseChanged(base) }
            }
        }
        t.onRetryEvent = { snapshot -> dispatch { handleRetry(t, cfg, snapshot) } }
    }

    // ── Rust 初始重试的状态适配（Kotlin 只保留 UI 观察）────────────────────
    //
    // 初始失败后的 5/15/30/60/120/300s 退避、40 次上限、拨号/取消/网络恢复 nudge 全部由
    // Rust TunnelManager 持有；这里只把 Rust RetrySnapshot 映射成界面需要的
    // (attempt, nextAtMs, lastError) 并转发给 TunnelObserver，不再自己排定时器或拨号。

    /**
     * 自动重试的状态快照（给界面读）。
     *
     * [attempt] = 0 表示「不在重试」；[nextAtMs] 是下一次拨号的时刻，基准是
     * [SystemClock.elapsedRealtime]（界面用 `nextAtMs - elapsedRealtime()` 算剩余秒数，
     * 不受用户改系统时间影响），0 表示正在拨号、没有倒计时。
     */
    data class TunnelRetryState(
        val attempt: Int = 0,
        val nextAtMs: Long = 0L,
        val lastError: String? = null,
    )

    /** 把 Rust 快照回调切回主线程；只做状态映射，不发起任何拨号。 */
    private val retryHandler = Handler(Looper.getMainLooper())

    @Volatile private var retryState = TunnelRetryState()
    fun currentRetryState(): TunnelRetryState = retryState

    private fun retryFrom(snapshot: RetrySnapshot): TunnelRetryState = when (snapshot.phase) {
        RetryPhase.WAITING -> TunnelRetryState(snapshot.attempt,
            SystemClock.elapsedRealtime() + snapshot.nextInMs.coerceAtLeast(0), snapshot.lastError)
        RetryPhase.DIALING -> TunnelRetryState(snapshot.attempt, 0L, snapshot.lastError)
        RetryPhase.SUCCEEDED -> TunnelRetryState()
        RetryPhase.EXHAUSTED -> TunnelRetryState(lastError = snapshot.lastError)
    }

    private fun handleRetry(t: SshTunnel, cfg: SshConfig, snapshot: RetrySnapshot) {
        val old = retryState
        if (snapshot.phase == RetryPhase.WAITING && old.attempt == snapshot.attempt && old.nextAtMs > 0) return
        val next = retryFrom(snapshot)
        retryState = next
        lastTunnelError = next.lastError
        DiagLog.i(TAG, "自动重试：${snapshot.phase} attempt=${snapshot.attempt} nextInMs=${snapshot.nextInMs}")
        if (snapshot.phase == RetryPhase.SUCCEEDED) {
            val base = t.localBaseUrl ?: return
            tunnelObservers.forEach { it.onAutoRetryConnected(cfg, base) }
        }
        tunnelObservers.forEach { it.onRetryStateChanged(next.attempt, next.nextAtMs, next.lastError) }
    }

    private fun build(cfg: SshConfig): SshTunnel? {
        if (!cfg.isComplete) return null
        val auth = resolveAuth(cfg) ?: return null
        return SshTunnel(
            sshHost = cfg.host,
            sshPort = cfg.port,
            sshUser = cfg.user,
            remoteHost = cfg.remoteHost,
            remotePort = cfg.remotePort,
            auth = auth,
            // 事件流 / 原生 API 的 origin 是 http://127.0.0.1:<port>，所以端口必须稳定
            // （3080 优先）；由 Rust SshSession.startForward 按候选端口绑定。
            preferredPorts = SshTunnel.PORT_CANDIDATES,
        )
    }

    /** 解析认证信息；旧的 dropbear 格式私钥路径迁移回原始 OpenSSH 导入文件。 */
    private fun resolveAuth(cfg: SshConfig): SshTunnel.Auth? {
        val auth = cfg.toAuth() ?: return null
        if (auth is SshTunnel.Auth.KeyPair) {
            // 旧版本导入时会把 OpenSSH 私钥转成 dropbear 格式（id_dropbear_converted）；
            // Rust 核心直接读 OpenSSH 原文件，原始导入文件还在时改用它。
            val key = auth.privateKeyFile
            if (key.name == "id_dropbear_converted") {
                val original = File(filesDir, "ssh_private_key")
                if (original.exists()) return SshTunnel.Auth.KeyPair(original, auth.passphrase)
            }
        }
        return auth
    }

    companion object {
        private const val TAG = "DshApp"
        /** 新拨号前最多等多久让上一次「断开」把旧 owner 收完（正常 <100ms）。 */
        private const val CLOSE_JOIN_MS = 5_000L

        /**
         * 「任务完成时提醒我」开关的偏好键。
         *
         * 定义在这里（而不是 MainActivity）是因为**读写分居两处**：开关在连接屏，
         * 判断在 [handleHostTurnStatusOnMain]。键名写两遍就会漂移成「开了没反应」。
         */
        const val PREF_NOTIF_TURN = "notif_turn_done"

        /** 只有用户设置开关会改变自动连接偏好；取消或断开不会改写它。 */
        const val PREF_AUTO_CONNECT = "auto_connect"


        /** 普通偏好文件名（开关不是凭据，不必走 SecurePrefs）。 */
        const val PREFS = "dsh-handheld"

    }

    /** 普通偏好；与 MainActivity 共用同一个文件，键名见 [PREF_NOTIF_TURN]。 */
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
}
