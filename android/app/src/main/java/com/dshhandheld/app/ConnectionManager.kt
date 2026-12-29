package com.dshhandheld.app

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dshhandheld.diag.DiagLog
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * Connection coordinator behind the local H5 page.
 *
 * 主线程协调连接、认证、重试和界面事件。DshApp 持有隧道，HostCatalog 管理主机。
 * 后台拨号和取票必须先预约，再按连接代号和请求身份验证回调。
 */
class ConnectionManager(
    private val app: DshApp,
    private val prefs: SharedPreferences,
    private val listener: Listener,
) {
    interface Listener {
        /** Local page should refresh its state (no-op while the remote DSH page is visible). */
        fun onStateChanged()

        /** Tunnel + verified token are ready; load the DSH Web UI at [base]. */
        fun onOpenWeb(base: String)

        /** Return to the local H5 connection page. */
        fun onShowLocal()

        /** Short user-facing message (shown by the local page or a fallback toast). */
        fun onToast(message: String)

        /** Result of a TCP probe for one host. */
        fun onProbeResult(hostId: String, ok: Boolean, latencyMs: Long)
    }

    private val catalog = HostCatalog(prefs, app.filesDir)
    private val state = ConnectionState()
    private val gate = CallbackGate()
    private val tracker = WebOpenTracker()
    private val main = Handler(Looper.getMainLooper())

    val webVisible: Boolean get() = state.webVisible

    fun autoConnectEnabled(): Boolean = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true)

    fun notifyEnabled(): Boolean = app.turnNotifyEnabled()

    fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, enabled).apply()
        DiagLog.i(TAG, "auto-connect: $enabled")
        emit(listOf(ConnectionEffect.StateChanged))
    }

    fun setNotify(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, enabled).apply()
        if (!enabled) app.cancelPendingTurnNotifications()
        DiagLog.i(TAG, "turn-notify: $enabled")
        emit(listOf(ConnectionEffect.StateChanged))
    }

    fun markWebVisible(visible: Boolean) {
        state.markWebVisible(visible)
        // 首拨仍须完成状态迁移；markWebVisible(false) 已清除其开页意愿。
        if (!visible && state.phase != ConnectionPhase.CONNECTING) tracker.reset()
        prefs.edit().putBoolean(PREF_WEB_VISIBLE, visible).apply()
    }

    /**
     * Attach to the app session. [autoConnect] = false is used after a WebView renderer
     * crash: keep an existing tunnel and reflect it, but never dial, refresh a token or
     * open the web page automatically.
     */
    fun start(autoConnect: Boolean = true) {
        if (!gate.isActive()) return
        app.addTunnelObserver(observer)
        tracker.reset()
        val live = app.liveTunnel()
        val base = live?.localBaseUrl
        if (base != null) {
            emit(state.tunnelAlive(base))
            DiagLog.i(TAG, "start: 复用已有隧道 base=$base autoConnect=$autoConnect")
            if (autoConnect) requestAuth(base)
            return
        }
        if (!autoConnect) {
            if (state.phase == ConnectionPhase.IDLE) emit(state.idle())
            DiagLog.i(TAG, "start: autoConnect=false，不发起新连接")
            return
        }
        val cfg = catalog.active()
        if (autoConnectEnabled() && cfg != null && eligible(cfg)) {
            DiagLog.i(TAG, "start: 自动连接 hostId=${cfg.id}")
            connectConfig(cfg)
        } else {
            emit(state.idle())
        }
    }

    /** Detach and drop every late callback; an existing tunnel is retained for the next Activity. */
    fun dispose() {
        app.removeTunnelObserver(observer)
        gate.dispose()
        tracker.reset()
        main.removeCallbacksAndMessages(null)
        DiagLog.i(TAG, "dispose: 忽略所有迟到回调")
    }

    /** User-initiated connect for one host (also makes it the active host). */
    fun connectHost(id: String) {
        if (!gate.isActive()) return
        val cfg = catalog.find(id)
        if (cfg == null) {
            emit(listOf(ConnectionEffect.Toast("找不到这台电脑"), ConnectionEffect.StateChanged))
            return
        }
        connectConfig(cfg, selectHost = true)
    }

    fun connectActive() {
        val cfg = catalog.active() ?: return failIneligible("请先添加一台电脑")
        connectConfig(cfg)
    }

    /** Retry after a failure / backoff: revokes the old retry lease and dials immediately. */
    fun retry() {
        connectActive()
    }

    /** Open the DSH web UI if a tunnel is alive, otherwise connect the active host. */
    fun openWeb() {
        if (!gate.isActive()) return
        val base = app.liveTunnel()?.localBaseUrl
        if (base != null) {
            emit(state.openWebLive(base))
            requestAuth(base, explicit = true)
            return
        }
        if (state.phase == ConnectionPhase.CONNECTING || state.phase == ConnectionPhase.RETRYING) {
            emit(listOf(ConnectionEffect.Toast("正在连接中，请稍候")))
        } else {
            connectActive()
        }
    }

    /** Cancel an in-flight connect / retry and close the tunnel. Stays on the local page. */
    fun cancel() {
        if (!gate.isActive()) return
        val ticket = newTicket()
        emit(state.cancelled())
        DiagLog.i(TAG, "cancel: 已取消连接并关闭隧道 ticket=$ticket")
    }

    /** Disconnect current host and return to the local page. */
    fun disconnect() {
        if (!gate.isActive()) return
        val ticket = newTicket()
        emit(state.disconnected())
        DiagLog.i(TAG, "disconnect: 已断开并回到连接页 ticket=$ticket")
    }

    /** WebView main-frame error: remember it and return to the local page. */
    fun reportWebError(message: String) {
        if (!gate.isActive()) return
        emit(state.reportWebError(message))
        DiagLog.w(TAG, "web error: $message")
    }

    fun clearWebError() {
        emit(state.clearWebError())
    }

    /** Refresh the launch token on a background thread then reload the web page (HTTP 401 exchange). */
    fun refreshTokenAndReloadWeb() {
        if (!gate.isActive()) return
        val base = app.liveTunnel()?.localBaseUrl
            ?: return reportWebError("隧道未就绪，无法刷新登录令牌")
        requestAuth(base, forceRefresh = true)
    }

    private fun newTicket(): Long {
        tracker.reset()
        return gate.begin(app.beginDial())
    }

    private fun connectConfig(cfg: SshConfig, selectHost: Boolean = false) {
        if (!gate.isActive()) return
        val intent = ConnectionIntent.of(cfg)
        if (ConnectDispositionPolicy.decide(state.intent, state.phase, intent) == ConnectDisposition.IGNORE_IN_FLIGHT) return
        if (selectHost) {
            try {
                SshHosts.setActive(prefs, cfg.id)
            } catch (e: Exception) {
                val message = "切换电脑失败：${e.message ?: "写入失败"}"
                emit(listOf(ConnectionEffect.Toast(message), ConnectionEffect.StateChanged))
                return
            }
        }
        if (!eligible(cfg)) {
            failIneligible(ineligibleMessage(cfg))
            return
        }
        val ticket = newTicket()
        emit(state.beginConnect(intent, openWeb = true))
        DiagLog.i(TAG, "connect: hostId=${cfg.id} ticket=$ticket")
        Thread({
            runCatching { app.ensureTunnel(cfg, ticket) }
                .onFailure { DiagLog.w(TAG, "拨号异常：${it.javaClass.simpleName}") }
            main.post {
                if (!gate.isCurrent(ticket)) return@post
                // Rust 可能在主线程处理结果前已恢复或掉线，读取当前隧道而非旧快照。
                val base = app.liveTunnel()?.localBaseUrl
                if (base == null) dialFailed() else requestAuth(base)
            }
        }, "dsh-connect").apply { isDaemon = true; start() }
    }

    private fun dialFailed() {
        val effects = state.dialFailed(app.lastTunnelError, app.currentRetryState())
        catalog.noteHealth(state.intent?.hostId.orEmpty(), false, state.error.orEmpty())
        emit(effects)
    }

    /** 首拨、恢复、显式打开和后台补票都在主线程预约。只在缺票或要求强刷时启动工作线程。 */
    private fun requestAuth(base: String, forceRefresh: Boolean = false, explicit: Boolean = false) {
        val tunnel = app.liveTunnel()
        if (tunnel == null || tunnel.localBaseUrl != base) {
            if (state.phase == ConnectionPhase.CONNECTING) dialFailed()
            return
        }
        val request = tracker.begin(gate.current(), base, forceRefresh, explicit) ?: return
        fun deliver(grant: WebAuth?) {
            if (!gate.isCurrent(request.ticket) || !tracker.isCurrent(request)) return
            val liveBase = app.liveTunnel()?.takeIf { it === tunnel }?.localBaseUrl
            // 强制刷新失败时不能拿上次的票兜底。
            val verified = grant != null && app.webAuth(base) === grant
            val initial = state.phase == ConnectionPhase.CONNECTING
            if (!tracker.finish(request, liveBase, verified)) {
                // CONNECTING 期间忽略了 Base 通知，在这里补处理换端口或掉线。
                if (initial) {
                    if (liveBase == null) dialFailed() else requestAuth(liveBase, forceRefresh = true)
                }
                return
            }
            if (initial) catalog.noteHealth(state.intent?.hostId.orEmpty(), true, "")
            emit(state.authCompleted(base, verified))
            DiagLog.i(TAG, "auth: base=$base verified=$verified refresh=$forceRefresh")
        }
        val cached = if (forceRefresh) null else app.webAuth(base)
        if (cached != null) {
            main.post { deliver(cached) }
            return
        }
        Thread({
            if (!gate.isCurrent(request.ticket)) return@Thread
            val grant = runCatching { app.refreshLaunchToken(tunnel) }.getOrNull()
            main.post { deliver(grant) }
        }, "dsh-token").apply { isDaemon = true; start() }
    }

    private val observer = object : DshApp.TunnelObserver {
        override fun onTunnelAvailable(base: String, changed: Boolean) {
            if (!gate.isActive() || state.phase == ConnectionPhase.CONNECTING) return
            if (app.liveTunnel()?.localBaseUrl != base) return
            val recovering = state.phase == ConnectionPhase.RETRYING || state.phase == ConnectionPhase.FAILED
            emit(state.tunnelAlive(base))
            if (recovering) catalog.noteHealth(state.intent?.hostId ?: catalog.active()?.id.orEmpty(), true, "")
            requestAuth(base, forceRefresh = changed)
        }

        override fun onTunnelLost() {
            if (!gate.isActive() || state.phase == ConnectionPhase.CONNECTING || app.liveTunnel() != null) return
            tracker.reset()
            emit(state.tunnelLost(app.currentRetryState(), app.lastTunnelError))
        }

        override fun onRetryStateChanged(retry: RetryMirror) {
            if (gate.isActive()) emit(state.retryChanged(retry, app.lastTunnelError))
        }
    }

    // ── helpers / session reset ────────────────────────────────────────────

    private fun emit(effects: List<ConnectionEffect>) {
        if (!gate.isActive()) return
        for (effect in effects) {
            when (effect) {
                ConnectionEffect.StateChanged -> listener.onStateChanged()
                ConnectionEffect.ShowLocal -> {
                    markWebVisible(false)
                    listener.onShowLocal()
                }
                is ConnectionEffect.Toast -> listener.onToast(effect.message)
                is ConnectionEffect.OpenWeb -> listener.onOpenWeb(effect.base)
            }
        }
    }

    private fun eligible(cfg: SshConfig): Boolean = cfg.isComplete && cfg.toAuth() != null

    private fun ineligibleMessage(cfg: SshConfig): String = when {
        !cfg.isComplete -> "连接配置不完整（地址或账号为空）"
        cfg.usesKey && cfg.keyPath.isBlank() -> "请选择私钥文件"
        else -> "连接配置不完整"
    }

    private fun failIneligible(message: String) {
        if (state.phase != ConnectionPhase.IDLE) newTicket()
        emit(state.ineligible(message))
    }

    // ── hosts ──────────────────────────────────────────────────────────────

    fun saveHost(jsonText: String): JSONObject = changeHost("保存", includeId = true) {
        catalog.save(HostDraft.fromJson(JSONObject(jsonText)))
    }

    fun deleteHost(id: String): JSONObject = changeHost("删除", includeId = false) { catalog.delete(id) }

    private fun changeHost(action: String, includeId: Boolean, commit: () -> HostStorage.Change): JSONObject {
        val change = try {
            commit()
        } catch (e: Exception) {
            DiagLog.w(TAG, "${action}主机失败：${e.javaClass.simpleName}")
            emit(listOf(ConnectionEffect.StateChanged))
            return JSONObject().put("ok", false).put("error", e.message ?: "${action}失败")
        }
        if (change.activeChanged && state.phase != ConnectionPhase.IDLE) {
            newTicket()
            emit(state.reset(clearWebVisible = true, showLocal = state.webVisible))
        } else {
            emit(listOf(ConnectionEffect.StateChanged))
        }
        val result = JSONObject().put("ok", true)
        if (includeId) result.put("id", change.active?.id)
        return result
    }

    fun resetKnownHosts(): String {
        val f = File(app.filesDir, ".ssh/known_hosts")
        val ok = !f.exists() || runCatching { f.delete() }.getOrDefault(false)
        DiagLog.i(TAG, "reset known_hosts: ok=$ok path=${f.absolutePath}")
        emit(listOf(ConnectionEffect.Toast(if (ok) "已清除信任记录，下次连接会重新确认这台电脑" else "清除失败：${f.absolutePath}")))
        return JSONObject().put("ok", ok).toString()
    }

    fun probeHost(id: String) {
        val cfg = catalog.find(id) ?: return
        val start = System.nanoTime()
        Thread {
            val ok = try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(cfg.host, cfg.port), 2500)
                }
                true
            } catch (_: Exception) {
                false
            }
            val ms = (System.nanoTime() - start) / 1_000_000L
            DiagLog.i(TAG, "probe: hostId=${cfg.id} ok=$ok latency=${ms}ms")
            main.post {
                if (!gate.isActive()) return@post
                val stillTracked = catalog.find(id)?.let {
                    it.id == cfg.id && it.host == cfg.host && it.port == cfg.port && it.user == cfg.user
                }
                if (stillTracked != true) {
                    DiagLog.i(TAG, "probe: hostId=${cfg.id} 已删除或端点已变更，丢弃结果")
                    return@post
                }
                catalog.noteHealth(cfg.id, ok, if (ok) "" else "探测失败")
                listener.onProbeResult(cfg.id, ok, ms)
                listener.onStateChanged()
            }
        }.apply { name = "host-probe"; isDaemon = true }.start()
    }

    fun stateJson(version: String, rustVersion: String): String {
        val retry = state.retry
        val nextInMs = if (retry.nextAtMs > 0L) (retry.nextAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L) else 0L
        val live = app.liveTunnel()
        return catalog.pageState()
            .put("phase", state.phase.name.lowercase(Locale.US))
            .put("error", state.error.orEmpty())
            .put("storageError", SecurePrefs.storageError.orEmpty())
            .put("connected", state.phase == ConnectionPhase.CONNECTED && state.connectedBase != null)
            .put("base", state.connectedBase.orEmpty())
            .put("tunnelAlive", live != null)
            .put("retryAttempt", retry.attempt)
            .put("retryNextInMs", nextInMs)
            .put("autoConnect", autoConnectEnabled())
            .put("notify", notifyEnabled())
            .put("webError", state.webError.orEmpty())
            .put("webVisible", state.webVisible)
            .put("version", version)
            .put("rustVersion", rustVersion)
            .toString()
    }

    companion object {
        private const val TAG = "DshConnection"
        const val PREF_WEB_VISIBLE = "webview_visible"
    }
}
