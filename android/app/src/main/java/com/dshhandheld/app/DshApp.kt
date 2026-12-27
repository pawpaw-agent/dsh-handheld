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
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import uniffi.dsh_core.RetryPhase
import uniffi.dsh_core.RetrySnapshot

/** Host 会话列表事件（api-session/added|removed|status|activity|error，或 events/ready 重连提示）。 */
internal data class HostSessionEvent(val name: String, val args: JSONArray)

/** 回合结束后等待空闲确认的窗口：避免 Goal 自动续跑/快速连续轮次每轮都弹通知。 */
private const val TURN_NOTIFY_IDLE_GRACE_MS = 3_000L

/**
 * Application 级单例：持有 **唯一的 SSH 隧道** 与 App 级事件流/通知协调。
 *
 * - SshTunnel：**所有权在这里**。[ensureTunnel] 是唯一入口，按配置指纹复用；
 *   调用方拿到的都是同一条隧道（此前 MainActivity 与后台通知服务各建一条 =
 *   两个本地转发会话）。底层是 Rust russh 的 [uniffi.dsh_core.SshSession]。关闭只有
 *   [closeTunnel]（用户手动断开）或进程结束。
 * - SshTunnel.homeDir：Rust SSH 核心读写 `$HOME/.ssh/known_hosts` 用（由这里注入 filesDir），
 *   SshTunnel 自身无 Context。
 *
 * WebView 降级壳已移除（2026-12-18）：本类不再保活 WebView / ContextWrapper，也不再维护
 * 页面忙碌状态；唯一界面是原生 Compose 页。事件流（[HarnessEventsClient]）仍负责权威回合
 * 状态与任务完成通知。
 *
 * 后台行为：**不做保活**（2026-10-31 用户决定）。
 *
 * 曾经有一层前台服务（TunnelService，0.1.8 起）专门让进程不进 cached 队列，
 * 另外还试过 WiFiLock 关 Wi-Fi 省电。两者都已移除 —— 结论是：这个 App 不需要
 * 「后台一直活着」，需要的是**重连可靠**。所以现在的策略是：
 *
 * - 进程被冻结/回收**不视为故障**，回到前台时按需重建隧道；
 * - 重建的时机与判据交给 [SshTunnel] 的看门狗 + 回到前台时的健康检查；
 * - 阈值按真机链路质量放宽（见 rust/dsh-core/src/tunnel.rs 的 PROBE_* 常量），避免把好隧道拆掉。
 *
 * 任务完成通知仍由 [Notifier] + Host 事件流提供，与隧道保活无关。
 */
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

    /**
     * 当前 SSH 隧道（唯一实例）。只由 [ensureTunnel] / [closeTunnel] 改动；
     * 其他模块只读，**不要自己 close**（会打断原生页的会话流与事件流）。
     */
    @Volatile
    var sshTunnel: SshTunnel? = null
        private set

    /**
     * 最近一次拨号失败的原因（**只在 [ensureTunnel] 返回 null 时有意义**；成功路径会清空它）。
     *
     * 数据来自 [SshTunnel.lastError]（Rust SSH 的真实错误）或本类的认证解析（密钥不可用等）。
     * 为什么要有它：失败原因此前只进 DiagLog，UI 上所有失败都塌缩成
     * 「连不上你的电脑（检查地址/账号/密码）」。而「主机身份变了」「私钥带口令/格式不对」
     * 是两件**用户下一步动作完全不同**的事，其中最糟的一种（主机密钥不匹配）
     * 在手机上还无路可走 —— 见 MainActivity.resetKnownHosts。
     */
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

    /**
     * 只保护 [sshTunnel] / [tunnelFingerprint] / [dialGeneration] 这几个字段，临界区永远是
     * 常数级。**主线程会拿它**（「断开连接」按钮 → [closeTunnel]），所以这里绝不能出现
     * 拨号、`reap()` 这类阻塞动作 —— 2026-09-14 的审计就是在这一条上发现 ANR 的。
     */
    private val tunnelLock = Any()

    /** 串行化拨号（同一时刻只允许一条）。拨号是长阻塞（最坏 3×15s），只在后台线程上拿。 */
    private val dialLock = Any()

    private var tunnelFingerprint: String? = null

    /**
     * 拨号代数：每次 [closeTunnel] 自增。拨号开始时记下当时的代数，发布结果前对不上就丢弃
     * —— 用户在拨号期间点了「断开连接」时，这次拨号已经作废，不能把隧道又发布出去
     * （否则「断开」被一个迟到的后台结果逆转）。
     */
    private var dialGeneration = 0L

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
    fun liveTunnel(): SshTunnel? = sshTunnel?.takeIf { it.isUp }

    /** 「任务完成」通知开关是否开着（决定回合结束时要不要发通知，见 [onHostTurnStatus]）。 */
    fun turnNotifyEnabled(): Boolean = prefs.getBoolean(PREF_NOTIF_TURN, false)

    /**
     * 订阅 Host 权威回合状态的客户端（见 [HarnessEventsClient] 的类注释）。
     *
     * 2026-09-25 注入层移除后，这条事件流是「一轮在不在跑」的**唯一**来源 ——
     * 它同时负责权威回合状态（[runningSession]）与任务完成通知。
     */
    private var eventsClient: HarnessEventsClient? = null
    private var eventsBase: String? = null

    /**
     * 会话列表/回合状态的 App 级实时事件总线。
     * 由 [HarnessEventsClient] 在事件线程 tryEmit；原生首页/抽屉/当前会话在组合线程收集，
     * 与 Web 端一样由 api-session 系列事件驱动会话列表，而不是只在手动刷新/重进时拉一次。
     */
    private val hostSessionEventFlow = MutableSharedFlow<HostSessionEvent>(
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    internal val hostSessionEvents: SharedFlow<HostSessionEvent> = hostSessionEventFlow.asSharedFlow()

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

    /** 通知点击的会话直达请求（MainActivity 写入，原生页消费后清空）。 */
    private val _openSessionRequest = MutableStateFlow<String?>(null)
    internal val openSessionRequest: StateFlow<String?> = _openSessionRequest.asStateFlow()

    fun requestOpenSession(sessionId: String) {
        val id = sessionId.trim()
        if (id.isNotEmpty()) _openSessionRequest.value = id
    }

    fun clearOpenSessionRequest(sessionId: String) {
        _openSessionRequest.compareAndSet(sessionId, null)
    }

    /** Launcher 快捷方式「新建会话」请求（MainActivity 写入，原生页消费后清空）。 */
    private val _newConversationRequest = MutableStateFlow<Long?>(null)
    internal val newConversationRequest: StateFlow<Long?> = _newConversationRequest.asStateFlow()

    fun requestNewConversation() {
        _newConversationRequest.value = System.nanoTime()
    }

    fun clearNewConversationRequest(id: Long) {
        if (_newConversationRequest.value == id) _newConversationRequest.value = null
    }

    /** Launcher 快捷方式「插件管理」请求（MainActivity 写入，原生页消费后清空）。 */
    private val _openPluginsRequest = MutableStateFlow<Long?>(null)
    internal val openPluginsRequest: StateFlow<Long?> = _openPluginsRequest.asStateFlow()

    fun requestOpenPlugins() {
        _openPluginsRequest.value = System.nanoTime()
    }

    fun clearOpenPluginsRequest(id: Long) {
        if (_openPluginsRequest.value == id) _openPluginsRequest.value = null
    }

    /** 系统分享进入的草稿内容（MainActivity 写入，原生首页消费后清空）。 */
    private val _sharedDraftRequest = MutableStateFlow<SharedDraftRequest?>(null)
    internal val sharedDraftRequest: StateFlow<SharedDraftRequest?> = _sharedDraftRequest.asStateFlow()

    fun requestSharedDraft(text: String, image: NativePickedImage?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && image == null) return
        _sharedDraftRequest.value = SharedDraftRequest(
            id = System.nanoTime(),
            text = trimmed,
            image = image,
        )
    }

    fun clearSharedDraftRequest(id: Long) {
        if (_sharedDraftRequest.value?.id == id) _sharedDraftRequest.value = null
    }

    /** 取消所有尚未发出的回合完成通知（关闭通知开关时调用）。 */
    fun cancelPendingTurnNotifications() {
        turnNotifyHandler.post {
            pendingTurnNotifications.values.forEach { turnNotifyHandler.removeCallbacks(it) }
            pendingTurnNotifications.clear()
        }
    }

    /**
     * 按当前隧道同步事件订阅。
     *
     * 多个入口都要调它：隧道起来/关掉、Base 更新/恢复、用户改开关、进程重建。独立成一处
     * 是为了不出现「隧道换了端口而订阅还指着旧端口」这种静默失效（3080 ⇄ 13080）。
     * 同步阻塞：Base 事件线程与连接成功线程可能同时到达，不加锁会并发起两个事件流。
     *
     * **不再按通知开关决定订不订**：开关只该管「要不要打扰用户」，而回合状态还用于
     * 通知准确性与事件流生命周期（注入层已移除，现在只剩这一条路）。
     */
    @Synchronized
    fun syncEventsClient(baseOverride: String? = null) {
        val base = baseOverride ?: liveTunnel()?.localBaseUrl
        if (base == null) { stopEventsClient(); return }
        if (eventsClient != null && eventsBase == base) {
            // 同一基址的隧道恢复/重连：事件流可能还在长退避里等，立即叫醒重连。
            eventsClient?.nudgeNow()
            return
        }
        stopEventsClient()
        eventsBase = base
        // 具名参数（不能用尾随 lambda）：新增的 onSessionNamed 是最后一个参数，
        // 尾随写法会把它当成 onStatus，编译能过但语义完全错位。
        eventsClient = HarnessEventsClient(
            baseUrl = base,
            tokenProvider = { SecurePrefs.getString(prefs, TokenFetcher.PREF_SERVER_TOKEN)?.trim().orEmpty() },
            onStatus = { sessionId, running -> onHostTurnStatus(sessionId, running) },
            onSessionNamed = { id, name -> sessionNames[id] = name },
            onSessionEvent = { name, args ->
                hostSessionEventFlow.tryEmit(HostSessionEvent(name, args))
            },
            onReady = {
                // 事件流重连后 Host 不会重放断线期间的通知；通知 UI 补拉一次会话快照。
                hostSessionEventFlow.tryEmit(HostSessionEvent("events/ready", JSONArray()))
            },
        ).also { it.start() }
        DiagLog.i(TAG, "事件流：订阅 $base（权威回合状态）")
    }

    private val tokenGeneration = java.util.concurrent.atomic.AtomicLong(0)

    /**
     * 刷新 dsh launch token 的唯一入口（**后台线程**调用）：
     * 串行抓取（[TokenFetcher.fetch] 自身同步）→ 写 SecurePrefs → 递增 tokenGeneration →
     * 同步/唤醒 App 级事件流。Activity 与原生页不再直接调 TokenFetcher，避免多条刷新路径
     * 各自为政、刷新后事件流仍连旧 token/旧长退避。
     */
    fun refreshLaunchToken(
        tunnel: SshTunnel? = liveTunnel() ?: sshTunnel,
        remotePortOverride: Int? = null,
    ): String? {
        val t = tunnel ?: return null
        val token = TokenFetcher.fetch(t, prefs, remotePortOverride)
        if (token != null) {
            val generation = tokenGeneration.incrementAndGet()
            DiagLog.i(TAG, "token: 刷新成功（generation=$generation），同步事件流")
            syncEventsClient()
        }
        return token
    }

    private fun stopEventsClient() {
        eventsClient?.stop()
        eventsClient = null
        eventsBase = null
    }


    /**
     * C1：会话 id → 名字。由事件流的 `api-session/added` 填（见 [HarnessEventsClient]）。
     * 拿不到就不放进来 —— 通知侧退回「id 后 6 位」，不编造名字。
     */
    private val sessionNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun onHostTurnStatus(sessionId: String, running: Boolean) {
        turnNotifyHandler.post { handleHostTurnStatusOnMain(sessionId, running) }
    }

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
            DiagLog.i(TAG, "回合完成通知：会话=$sessionId 标签=$label（有名字=${sessionNames.containsKey(sessionId)}）")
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
        // 冷启动时隧道可能还没恢复：syncEventsClient 自己会在没有隧道时什么都不做，
        // 等 ensureTunnel 成功那条路径再把它挂上。
        syncEventsClient()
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

    /**
     * 取得 SSH 配置 [cfg] 对应的隧道，必要时新建。**阻塞**（拨号 ~1-3s，失败最坏 3×15s），
     * 必须在后台线程调用。失败返回 null。
     *
     * 复用规则：已有隧道且配置指纹一致且 [SshTunnel.isHealthy] → 直接返回。
     * [force] = true 时强制重建（用户在连接屏明确点了「连接」，可能是在修一条
     * 自己觉得有问题的隧道）。
     *
     * ## 两把锁（2026-09-14 审计后拆开）
     *
     * 原先是「一把锁 + 整段拨号都在锁内」，于是主线程的「断开连接」要排队等拨号结束，
     * 最长几十秒 —— 那是必然 ANR。现在：
     *  - [tunnelLock]：只做字段级短临界区，主线程可以安全地拿；
     *  - [dialLock]：串行化拨号，长阻塞只发生在后台线程上；
     *  - [dialGeneration]：拨号期间发生过「断开/换配置」就丢弃这次结果。
     *
     * 初始失败后由 Rust TunnelManager 持久自动重试（RetrySnapshot 事件）；本方法只负责
     * 主动拨号/复用/替换旧隧道，返回 null 时隧道对象可能仍挂在本类上等待 Rust 重试。
     */
    fun ensureTunnel(cfg: SshConfig, force: Boolean = false): SshTunnel? {
        // 主动拨号开始：旧隧道的 Rust 初始重试在下方的替换分支里 close()；先把 UI 状态清零。
        clearRetryState("主动拨号")

        val fp = cfg.fingerprint()
        // 先短看一眼能不能复用（健康探针本身要发真流量，放到锁外做）
        val reusable = synchronized(tunnelLock) {
            val cur = sshTunnel
            if (!force && cur != null && tunnelFingerprint == fp) cur else null
        }
        if (reusable != null && reusable.isHealthy()) {
            // 探针期间用户可能点了「断开连接」（closeTunnel 把 sshTunnel 置空）——
            // 返回一条已经不在册的隧道等于把「断开」逆转（审计 M10）。这里再确认一次身份。
            val stillOurs = synchronized(tunnelLock) { sshTunnel === reusable }
            if (stillOurs && reusable.isUp) {
                DiagLog.i(TAG, "ensureTunnel: 复用已有隧道 ${reusable.localBaseUrl}")
                clearRetryState("隧道可用")
                return reusable
            }
            DiagLog.i(TAG, "ensureTunnel: 复用判定期间现场已变（仍是当前隧道=$stillOurs），重新拨号")
        }
        synchronized(dialLock) {
            // 等上一次「断开」的回收线程收完旧 owner：否则新拨号会看到端口还被占着，
            // 白白漂到 13080（origin 一变 cookie/localStorage 全换一份）。
            pendingClose?.let { th ->
                runCatching { th.join(CLOSE_JOIN_MS) }
                    .onFailure { Thread.currentThread().interrupt() }  // 别把中断标志吞掉
            }
            // 排队等锁期间别人可能已经拨好了
            val again = synchronized(tunnelLock) {
                val cur = sshTunnel
                if (!force && cur != null && tunnelFingerprint == fp) cur else null
            }
            if (again != null && again.isHealthy()) {
                DiagLog.i(TAG, "ensureTunnel: 复用已有隧道 ${again.localBaseUrl}（等锁期间建立）")
                clearRetryState("隧道可用")
                return again
            }
            val (obsolete, generation) = synchronized(tunnelLock) {
                val cur = sshTunnel
                sshTunnel = null
                tunnelFingerprint = null
                cur to dialGeneration
            }
            // 收旧 owner 必须在选端口之前完成；它是阻塞的（每个进程最多 1.5s），
            // 所以刻意放在短锁之外 —— 代价由后台线程承担。
            obsolete?.close()

            val t = build(cfg)
            if (t == null) {
                // 配置本身不完整（缺地址 / 缺认证材料）：拨号压根没发生，重试没有意义 ——
                // 不排自动重试，该做的是回连接屏把配置补齐。
                DiagLog.w(TAG, "ensureTunnel: 配置不完整，不拨号")
                return null
            }
            t.onStateChange = { s ->
                // 只记日志：状态条由 ①②③ 引导流程表达，connecting/connected 属内部
                // 状态（曾显示为「隧道: connected」，是术语）。
                DiagLog.i(TAG, "tunnel state: $s")
                // 但「可用性」必须告诉界面（审计 H5）：看门狗重建失败时原先只有这行日志。
                when {
                    s == "connected" -> notifyTunnelAlive(true)
                    s.startsWith("failed") -> {
                        lastTunnelError = t.lastError ?: lastTunnelError
                        notifyTunnelAlive(false)
                    }
                    else -> Unit   // connecting / reconnecting 还不改变「可用」判定
                }
            }
            t.onLocalBaseChanged = { b ->
                DiagLog.i(TAG, "tunnel base changed: $b")
                tunnelObservers.forEach { it.onTunnelBaseChanged(b) }
            }
            t.onBaseUpdated = { b ->
                // 每次 Base 事件（包括同端口重连）都同步事件流；首次连接时 sshTunnel 尚未
                // 发布（由下方成功分支负责），只在已发布后处理，避免把作废的拨号挂上去。
                if (synchronized(tunnelLock) { sshTunnel === t }) {
                    DiagLog.i(TAG, "tunnel base updated: $b")
                    syncEventsClient(b)
                }
            }
            t.onRetryEvent = { snapshot ->
                handleRustRetrySnapshot(t, generation, cfg, snapshot)
            }
            t.start()
            if (t.localBaseUrl == null) {
                lastTunnelError = t.lastError
                val snapshot = t.retrySnapshot()
                if (snapshot == null) {
                    DiagLog.w(TAG, "ensureTunnel: 拨号失败且 Rust 未进入初始重试（${lastTunnelError ?: "原因未记录"}）")
                    t.close()
                    return null
                }
                val published = synchronized(tunnelLock) {
                    if (dialGeneration != generation) {
                        false
                    } else {
                        sshTunnel = t
                        tunnelFingerprint = fp
                        true
                    }
                }
                if (!published) {
                    DiagLog.i(TAG, "ensureTunnel: 拨号期间用户已断开/已换配置，丢弃这次拨号结果")
                    t.close()
                    return null
                }
                // Rust 已同步发布首个等待快照；先更新字段，ConnectController 返回即可读到 Retrying。
                retryAttempt = snapshot.attempt
                retryNextAt = if (snapshot.nextInMs > 0) SystemClock.elapsedRealtime() + snapshot.nextInMs else 0L
                retryLastError = snapshot.lastError
                snapshot.lastError?.let { lastTunnelError = it }
                retryHandler.post { notifyRetryState() }
                DiagLog.w(
                    TAG,
                    "ensureTunnel: 首轮拨号失败（${lastTunnelError ?: "原因未记录"}），Rust 初始重试 attempt=${snapshot.attempt} nextInMs=${snapshot.nextInMs}",
                )
                return null
            }
            val published = synchronized(tunnelLock) {
                if (dialGeneration != generation) {
                    false
                } else {
                    sshTunnel = t
                    tunnelFingerprint = fp
                    true
                }
            }
            if (!published) {
                // 用户已断开/已换配置：这次结果作废。
                DiagLog.i(TAG, "ensureTunnel: 拨号期间用户已断开/已换配置，丢弃这次拨号结果")
                t.close()
                return null
            }
            lastTunnelError = null
            clearRetryState("隧道可用")

            DiagLog.i(TAG, "ensureTunnel: 已建立 ${t.localBaseUrl}")
            // 隧道刚起来：把权威回合状态的订阅挂上（页面被冻时通知只能靠它）。
            syncEventsClient()
            return t
        }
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

    /** 序列内已排出的重试次数；0 = 不在重试（由 Rust RetrySnapshot 驱动）。 */
    @Volatile
    private var retryAttempt = 0

    /** 下一次自动拨号的时刻（elapsedRealtime 基准；0 = 既没挂起也没在拨）。 */
    @Volatile
    private var retryNextAt = 0L

    /** 最近一次拨号失败的原因（给界面一行说明；拨通/取消时清空）。 */
    @Volatile
    private var retryLastError: String? = null

    /** 当前自动重试状态（任何线程可读；主线程读到的一定是最新快照）。 */
    fun currentRetryState(): TunnelRetryState =
        TunnelRetryState(retryAttempt, retryNextAt, retryLastError)

    /**
     * 取消挂起的 UI 重试状态（不碰隧道/Rust 重试器本身）。
     *
     * 真正停止 Rust 初始重试是 [closeTunnel]（会 shutdown TunnelManager）。
     * 保留此入口用于旧调用方/诊断语义；当前连接屏的停止/编辑/取消都走 [closeTunnel]。
     */
    fun cancelTunnelRetry(reason: String) = clearRetryState(reason)

    private fun notifyRetryState() {
        val s = currentRetryState()
        DiagLog.i(
            TAG,
            "自动重试状态（Rust）：attempt=${s.attempt} " +
                "nextInMs=${if (s.nextAtMs > 0L) s.nextAtMs - SystemClock.elapsedRealtime() else 0} " +
                "err=${s.lastError ?: "-"}"
        )
        tunnelObservers.forEach { o ->
            runCatching { o.onRetryStateChanged(s.attempt, s.nextAtMs, s.lastError) }
                .onFailure { DiagLog.w(TAG, "观察者 onRetryStateChanged 抛异常：${it.message}") }
        }
    }

    /** 本地清空重试状态并通知界面（Rust 侧的停止由 closeTunnel/替换隧道负责）。 */
    private fun clearRetryState(reason: String) {
        val had = retryAttempt != 0 || retryNextAt != 0L || retryLastError != null
        retryAttempt = 0
        retryNextAt = 0L
        retryLastError = null
        if (had) {
            DiagLog.i(TAG, "自动重试：序列结束（$reason）")
            retryHandler.post { notifyRetryState() }
        }
    }

    /**
     * Rust 初始重试快照 -> 界面状态。
     *
     * Waiting: 倒计时（next_in_ms 转成 elapsedRealtime 基准）；Dialing: nextAtMs=0；
     * Succeeded: 清空后通知 [TunnelObserver.onAutoRetryConnected]，由连接屏补 token/落盘/开屏；
     * Exhausted: 清空并保留最后错误，连接屏回到「连接失败」等用户手动操作。
     */
    private fun handleRustRetrySnapshot(
        t: SshTunnel,
        generation: Long,
        cfg: SshConfig,
        snapshot: RetrySnapshot,
    ) {
        retryHandler.post {
            if (dialGeneration != generation) {
                DiagLog.i(TAG, "自动重试：Rust 快照来自已取消/替换的拨号（phase=${snapshot.phase}），忽略")
                return@post
            }
            val current = synchronized(tunnelLock) {
                sshTunnel === t || (sshTunnel == null && dialGeneration == generation)
            }
            if (!current) {
                DiagLog.i(TAG, "自动重试：Rust 快照不属于当前隧道（phase=${snapshot.phase}），忽略")
                return@post
            }
            when (snapshot.phase) {
                RetryPhase.WAITING -> {
                    // ensureTunnel 已把 start() 同步发布的同一 Waiting 快照写进字段；随后事件泵
                    // 再送达时不要重算 nextAt（否则倒计时会多走一截）或重复通知观察者。
                    if (retryAttempt == snapshot.attempt && retryNextAt > 0L && snapshot.nextInMs > 0) {
                        snapshot.lastError?.let { lastTunnelError = it }
                        return@post
                    }
                    retryAttempt = snapshot.attempt
                    retryNextAt = SystemClock.elapsedRealtime() +
                        snapshot.nextInMs.coerceAtLeast(0)
                    retryLastError = snapshot.lastError
                    snapshot.lastError?.let { lastTunnelError = it }
                    notifyRetryState()
                }
                RetryPhase.DIALING -> {
                    retryAttempt = snapshot.attempt
                    retryNextAt = 0L
                    retryLastError = snapshot.lastError
                    snapshot.lastError?.let { lastTunnelError = it }
                    notifyRetryState()
                }
                RetryPhase.SUCCEEDED -> {
                    retryAttempt = 0
                    retryNextAt = 0L
                    retryLastError = null
                    lastTunnelError = null
                    val base = snapshot.base ?: t.localBaseUrl
                    if (base != null && synchronized(tunnelLock) { sshTunnel === t }) {
                        DiagLog.i(TAG, "自动重试：Rust 第 ${snapshot.attempt} 次拨号成功 base=$base")
                        tunnelObservers.forEach { o ->
                            runCatching { o.onAutoRetryConnected(cfg, base) }
                                .onFailure { DiagLog.w(TAG, "观察者 onAutoRetryConnected 抛异常：${it.message}") }
                        }
                    }
                    notifyRetryState()
                }
                RetryPhase.EXHAUSTED -> {
                    retryAttempt = 0
                    retryNextAt = 0L
                    retryLastError = snapshot.lastError
                    snapshot.lastError?.let { lastTunnelError = it }
                    DiagLog.w(TAG, "自动重试：Rust 已连试 ${snapshot.attempt} 次仍未成功，停止（等用户手动重试）")
                    notifyRetryState()
                }
            }
        }
    }


    /**
     * 关闭隧道（用户手动断开）。谁都不该在别处 close，否则会打断原生页会话流。
     *
     * **绝不阻塞调用方**：主线程（「断开连接」按钮）会调它，所以这里只做常数级的字段
     * 清理 + 自增 [dialGeneration]（作废所有在飞的拨号结果），真正的进程回收交给后台线程。
     * 回收线程记在 [pendingClose]，下一次拨号前会被 join —— 「端口稳定」仍然成立，
     * 只是这份代价不再由 UI 线程付（原先它要排队等拨号锁，是 ANR 来源）。
     */
    fun closeTunnel() {
        // 用户主动断开：**必须**撤掉挂起的自动重试，否则「断开」会在几秒后被一次自动
        // 重拨推翻（用户看到的就是「点了断开又自己连上」）。代数同时自增，在飞的自动
        // 拨号的迟到结果也会被丢弃。
        clearRetryState("用户断开连接")
        val closing = synchronized(tunnelLock) {
            dialGeneration++
            val cur = sshTunnel
            sshTunnel = null
            tunnelFingerprint = null
            cur
        }

        // 订阅也停掉：它的目标是那条隧道里的 127.0.0.1:3080，隧道没了重连只会白转。
        stopEventsClient()
        // 明确告诉界面「已经不可用」：主动断开时界面自己会刷新，但看门狗/后台路径不一定。
        notifyTunnelAlive(false)
        if (closing != null) {
            val th = Thread { closing.close() }
            th.name = "tunnel-close"
            th.isDaemon = true
            pendingClose = th
            th.start()
        }
    }

    /** 建隧道。配置不完整或认证材料不可用时置 [lastTunnelError] 并返回 null。 */
    private fun build(cfg: SshConfig): SshTunnel? {
        if (!cfg.isComplete) {
            lastTunnelError = "SSH 配置不完整（地址或账号为空）"
            return null
        }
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
        val auth = cfg.toAuth()
        if (auth == null) {
            // 私钥方式但没给路径 → 配置不可用
            lastTunnelError = "私钥路径为空"
            return null
        }
        lastTunnelError = null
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
         * 判断在 [onHostTurnStatus]。键名写两遍就会漂移成「开了没反应」。
         */
        const val PREF_NOTIF_TURN = "notif_turn_done"

        /**
         * 启动时自动连接偏好（连接页右上角「连接设置」里的开关，缺省 true）。
         *
         * 2026-12-19 连接页重新设计后改为显式用户偏好：取消连接 / 断开连接不再偷偷把它改成 false，
         * 只由用户拨动开关；旧版 prefs["url"] 在启动时迁移成 true 并清理（ConnectController.start）。
         * 冷启动分支见 [StartupDecision]。
         */
        const val PREF_AUTO_CONNECT = "auto_connect"


        /** 普通偏好文件名（开关不是凭据，不必走 SecurePrefs）。 */
        const val PREFS = "dsh-handheld"

        /** WebView 方案：连接后默认打开 WebView；原生 Compose 页保留为实验入口。 */
        const val PREF_OPEN_NATIVE = "open_native_shell"

        /** 旧原生页请求回到 WebView 的 Intent extra（兼容旧入口）。 */
        const val EXTRA_OPEN_WEB = "open_web"

        /** 上次打开的会话 id：冷启动/重进首页时自动恢复，用户显式回首页/新会话时清空。 */
        const val PREF_LAST_SESSION_ID = "native_last_session_id"
    }

    /** 普通偏好；与 MainActivity 共用同一个文件，键名见 [PREF_NOTIF_TURN]。 */
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }

    /** 上次打开的会话 id；未记录时返回空串。 */
    internal fun lastSessionId(): String = prefs.getString(PREF_LAST_SESSION_ID, "").orEmpty().trim()

    internal fun rememberLastSessionId(sessionId: String) {
        val id = sessionId.trim()
        if (id.isEmpty()) return
        if (lastSessionId() != id) prefs.edit().putString(PREF_LAST_SESSION_ID, id).apply()
    }

    internal fun clearLastSessionId() {
        if (prefs.contains(PREF_LAST_SESSION_ID)) prefs.edit().remove(PREF_LAST_SESSION_ID).apply()
    }
}
