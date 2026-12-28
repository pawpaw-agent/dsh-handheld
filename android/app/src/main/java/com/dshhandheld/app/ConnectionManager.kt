package com.dshhandheld.app

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dshhandheld.diag.DiagLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * Connection coordinator behind the local H5 page.
 *
 * Owns host CRUD, the active host, the single connection intent, dial ownership
 * (through DshApp tickets), token-gated web navigation and health records. It never
 * touches WebView/Views; MainActivity renders it through the local bridge and
 * navigates when [Listener.onOpenWeb] fires after a verified token exists.
 *
 * Threading: public methods and all state transitions run on the main thread. Workers
 * (dial, token refresh, probe) only call DshApp/KeyFiles and post results back with the
 * ticket captured at start; [CallbackGate] and [WebOpenTracker] drop anything that was
 * cancelled, switched or disposed in the meantime.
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

    private val state = ConnectionState()
    private val gate = CallbackGate()
    private val tracker = WebOpenTracker()
    private val main = Handler(Looper.getMainLooper())

    val phase: ConnectionPhase get() = state.phase
    val error: String? get() = state.error
    val connectedBase: String? get() = state.connectedBase
    val webError: String? get() = state.webError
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
        // Returning to the local page invalidates any pending auto-open/401 reload so a
        // delayed token refresh cannot pull the user back into the web UI.
        if (!visible) tracker.interrupt()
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
            emit(state.startWithLive(base))
            DiagLog.i(TAG, "start: 复用已有隧道 base=$base autoConnect=$autoConnect")
            if (autoConnect) {
                val cfg = activeConfig()
                val ticket = gate.current()
                if (state.webVisible) {
                    requestOpenWeb(ticket, base, cfg?.remotePort, forceRefresh = false, forceNavigation = false)
                } else {
                    ensureWebAuthAsync(ticket, base, cfg?.remotePort, forceRefresh = false)
                }
            }
            return
        }
        if (!autoConnect) {
            if (state.phase == ConnectionPhase.IDLE) emit(state.idle())
            DiagLog.i(TAG, "start: autoConnect=false，不发起新连接")
            return
        }
        val cfg = activeConfig()
        if (autoConnectEnabled() && cfg != null && eligible(cfg)) {
            DiagLog.i(TAG, "start: 自动连接 hostId=${cfg.id}")
            connectConfig(cfg, openWeb = true)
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
        val list = try {
            SshHosts.list(prefs)
        } catch (e: Exception) {
            DiagLog.w(TAG, "connectHost: 读取主机失败 ${e.javaClass.simpleName}")
            emit(listOf(ConnectionEffect.Toast(e.message ?: "读取主机列表失败"), ConnectionEffect.StateChanged))
            return
        }
        val cfg = list.firstOrNull { it.id == id }
        if (cfg == null) {
            emit(listOf(ConnectionEffect.Toast("找不到这台电脑"), ConnectionEffect.StateChanged))
            return
        }
        if (ignoreDuplicate(cfg)) {
            DiagLog.i(TAG, "connectHost: 同一意图正在连接，忽略重复请求 id=$id")
            return
        }
        try {
            SshHosts.setActive(prefs, id)
        } catch (e: Exception) {
            DiagLog.w(TAG, "connectHost: 切换当前主机失败 ${e.javaClass.simpleName}")
            emit(listOf(ConnectionEffect.Toast("切换电脑失败：${e.message ?: "写入失败"}"), ConnectionEffect.StateChanged))
            return
        }
        connectConfig(cfg, openWeb = true)
    }

    /** User-initiated connect for the active host. */
    fun connectActive() {
        val cfg = activeConfig()
        if (cfg == null) {
            failIneligible("请先添加一台电脑")
            return
        }
        if (ignoreDuplicate(cfg)) {
            DiagLog.i(TAG, "connectActive: 同一意图正在连接，忽略重复请求 hostId=${cfg.id}")
            return
        }
        connectConfig(cfg, openWeb = true)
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
            val cfg = activeConfig()
            requestOpenWeb(gate.current(), base, cfg?.remotePort, forceRefresh = false, forceNavigation = true)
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
        val ticket = app.beginDial()
        gate.begin(ticket)
        tracker.reset()
        emit(state.cancelled())
        DiagLog.i(TAG, "cancel: 已取消连接并关闭隧道 ticket=$ticket")
    }

    /** Disconnect current host and return to the local page. */
    fun disconnect() {
        if (!gate.isActive()) return
        val ticket = app.beginDial()
        gate.begin(ticket)
        tracker.reset()
        val effects = state.disconnected()
        markWebVisible(false)
        emit(effects)
        DiagLog.i(TAG, "disconnect: 已断开并回到连接页 ticket=$ticket")
    }

    /** WebView main-frame error: remember it and return to the local page. */
    fun reportWebError(message: String) {
        if (!gate.isActive()) return
        val effects = state.reportWebError(message)
        markWebVisible(false)
        emit(effects)
        DiagLog.w(TAG, "web error: $message")
    }

    fun clearWebError() {
        emit(state.clearWebError())
    }

    /** Refresh the launch token on a background thread then reload the web page (HTTP 401 exchange). */
    fun refreshTokenAndReloadWeb() {
        if (!gate.isActive()) return
        val base = app.liveTunnel()?.localBaseUrl
        if (base == null) {
            val effects = state.reportWebError("隧道未就绪，无法刷新登录令牌")
            markWebVisible(false)
            emit(effects)
            DiagLog.w(TAG, "refreshTokenAndReloadWeb: 隧道未就绪")
            return
        }
        val cfg = activeConfig()
        requestOpenWeb(gate.current(), base, cfg?.remotePort, forceRefresh = true, forceNavigation = true)
    }

    // ── dial / token / event flows ─────────────────────────────────────────

    private fun connectConfig(cfg: SshConfig, openWeb: Boolean) {
        if (!eligible(cfg)) {
            failIneligible(ineligibleMessage(cfg))
            return
        }
        val intent = ConnectionIntent.of(cfg)
        if (ignoreDuplicateIntent(intent)) {
            DiagLog.i(TAG, "connect: 同一意图正在连接，忽略重复请求 hostId=${cfg.id}")
            return
        }
        val ticket = app.beginDial()
        gate.begin(ticket)
        tracker.reset()
        emit(state.beginConnect(intent, openWeb))
        DiagLog.i(TAG, "connect: hostId=${cfg.id} ticket=$ticket openWeb=$openWeb")
        Thread { runDial(cfg, ticket, openWeb) }.apply { name = "dsh-connect"; isDaemon = true }.start()
    }

    private fun runDial(cfg: SshConfig, ticket: Long, openWeb: Boolean) {
        val tunnel = runCatching { app.ensureTunnel(cfg, ticket) }.getOrNull()
        if (!gate.isCurrent(ticket)) {
            DiagLog.i(TAG, "connect: ticket=$ticket 已过期，丢弃拨号结果")
            return
        }
        if (tunnel == null) {
            val rs = app.currentRetryState()
            val retry = RetryMirror(rs.attempt, rs.nextAtMs, rs.lastError)
            val rawError = app.lastTunnelError
            main.post {
                if (!gate.isCurrent(ticket)) return@post
                val effects = state.dialFailed(rawError, retry)
                noteHealth(cfg.id, false, state.error.orEmpty())
                emit(effects)
                DiagLog.w(TAG, "connect: 失败 ticket=$ticket retry=${rs.attempt} err=${state.error}")
            }
            return
        }
        val base = tunnel.localBaseUrl
        if (base == null) {
            val rawError = app.lastTunnelError ?: "隧道未建立"
            main.post {
                if (!gate.isCurrent(ticket)) return@post
                val effects = state.dialFailed(rawError, RetryMirror())
                noteHealth(cfg.id, false, state.error.orEmpty())
                emit(effects)
            }
            return
        }
        val authOk = ensureWebAuth(ticket, base, cfg.remotePort, forceRefresh = false)
        if (!gate.isCurrent(ticket)) {
            DiagLog.i(TAG, "connect: ticket=$ticket 已过期，丢弃 token 结果")
            return
        }
        main.post {
            if (!gate.isCurrent(ticket)) return@post
            noteHealth(cfg.id, true, "")
            if (authOk && openWeb) markOpened(ticket, base)
            val effects = state.dialConnected(base, authOk, openWeb)
            if (!authOk) markWebVisible(false)
            emit(effects)
            DiagLog.i(TAG, "connect: 已连接 base=$base ticket=$ticket auth=$authOk openWeb=$openWeb")
        }
    }

    /**
     * Verify that the current session has a verified launch token for [base].
     * Missing -> run the blocking refresh on this worker thread. A forced refresh that
     * returns null never falls back to the old [DshApp.webAuth] value.
     */
    private fun ensureWebAuth(ticket: Long, base: String, remotePort: Int?, forceRefresh: Boolean): Boolean {
        if (!gate.isCurrent(ticket)) return false
        val existing = app.webAuth(base)
        if (!forceRefresh && existing != null && app.liveTunnel() != null) return true
        val tunnel = app.liveTunnel() ?: return false
        val token = runCatching { app.refreshLaunchToken(tunnel, remotePort) }.getOrNull()
        if (!gate.isCurrent(ticket)) return false
        if (token == null) return false
        return app.webAuth(base) != null
    }

    /** Coalesced open request: token first, navigation only for the still-current request. */
    private fun requestOpenWeb(
        ticket: Long,
        base: String,
        remotePort: Int?,
        forceRefresh: Boolean,
        forceNavigation: Boolean,
    ) {
        if (!gate.isCurrent(ticket)) return
        val requestId = tracker.begin(ticket, base, forceNavigation) ?: return
        Thread {
            val authOk = ensureWebAuth(ticket, base, remotePort, forceRefresh)
            main.post {
                if (!gate.isCurrent(ticket) || !tracker.isCurrent(requestId)) return@post
                if (authOk) {
                    if (tracker.succeed(requestId)) emit(state.webAuthReady(base))
                } else {
                    tracker.fail(requestId)
                    if (app.liveTunnel() == null) {
                        DiagLog.w(TAG, "auth: 隧道已不可用，放弃打开 base=$base")
                        return@post
                    }
                    val effects = state.authFailed()
                    markWebVisible(false)
                    emit(effects)
                    DiagLog.w(TAG, "auth: 刷新登录令牌失败，留在本地 base=$base")
                }
            }
        }.apply { name = "dsh-token-open"; isDaemon = true }.start()
    }

    /** Refresh auth without navigating (events subscription / later open). */
    private fun ensureWebAuthAsync(ticket: Long, base: String, remotePort: Int?, forceRefresh: Boolean) {
        if (!gate.isCurrent(ticket)) return
        Thread {
            val authOk = ensureWebAuth(ticket, base, remotePort, forceRefresh)
            main.post {
                if (!gate.isCurrent(ticket)) return@post
                if (authOk) {
                    emit(state.authEnsured(base))
                } else {
                    if (app.liveTunnel() == null) return@post
                    val effects = state.authFailed()
                    markWebVisible(false)
                    emit(effects)
                    DiagLog.w(TAG, "auth: 后台刷新登录令牌失败 base=$base")
                }
            }
        }.apply { name = "dsh-token-ensure"; isDaemon = true }.start()
    }

    private fun markOpened(ticket: Long, base: String) {
        val requestId = tracker.begin(ticket, base, force = true)
        if (requestId != null) tracker.succeed(requestId)
    }

    private val observer = object : DshApp.TunnelObserver {
        override fun onTunnelBaseChanged(base: String) {
            if (!gate.isActive()) return
            val ticket = gate.current()
            main.post { if (gate.isCurrent(ticket)) handleBaseChanged(base, ticket) }
        }

        override fun onTunnelAliveChanged(alive: Boolean) {
            if (!gate.isActive()) return
            val ticket = gate.current()
            main.post { if (gate.isCurrent(ticket)) handleAliveChanged(alive, ticket) }
        }

        override fun onRetryStateChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
            if (!gate.isActive()) return
            val ticket = gate.current()
            main.post { if (gate.isCurrent(ticket)) handleRetryChanged(attempt, nextAtMs, lastError) }
        }

        override fun onAutoRetryConnected(cfg: SshConfig, base: String) {
            if (!gate.isActive()) return
            val ticket = gate.current()
            main.post { if (gate.isCurrent(ticket)) handleAutoRetryConnected(cfg, base, ticket) }
        }
    }

    private fun handleAliveChanged(alive: Boolean, ticket: Long) {
        if (!gate.isCurrent(ticket)) return
        if (!alive) {
            if (app.liveTunnel() == null) {
                tracker.interrupt()
                val rs = app.currentRetryState()
                val effects = state.tunnelLost(
                    RetryMirror(rs.attempt, rs.nextAtMs, rs.lastError),
                    app.lastTunnelError,
                )
                if (effects.isNotEmpty()) emit(effects)
                DiagLog.w(TAG, "tunnel alive=false phase=${state.phase} err=${state.error}")
            }
            return
        }
        val base = app.liveTunnel()?.localBaseUrl ?: return
        if (state.phase == ConnectionPhase.CONNECTING) return
        val previousBase = state.connectedBase
        val wasRecovering = state.phase == ConnectionPhase.RETRYING || state.phase == ConnectionPhase.FAILED
        val effects = state.tunnelAlive(base)
        if (effects.isNotEmpty()) emit(effects)
        if (wasRecovering) {
            noteHealth(activeConfig()?.id.orEmpty(), true, "")
            DiagLog.i(TAG, "tunnel alive=true 恢复 base=$base")
        } else {
            DiagLog.i(TAG, "tunnel alive=true base=$base")
        }
        val cfg = activeConfig()
        val navigate = state.wantWeb || state.webVisible
        val forceRefresh = previousBase != null && previousBase != base
        if (navigate) {
            requestOpenWeb(ticket, base, cfg?.remotePort, forceRefresh, forceNavigation = false)
        } else {
            ensureWebAuthAsync(ticket, base, cfg?.remotePort, forceRefresh)
        }
    }

    private fun handleBaseChanged(base: String, ticket: Long) {
        if (!gate.isCurrent(ticket)) return
        if (state.phase == ConnectionPhase.CONNECTING) {
            DiagLog.i(TAG, "base changed: 忽略（仍在初次拨号） base=$base")
            return
        }
        val live = app.liveTunnel()
        val effects = state.baseChanged(base, live != null)
        if (effects.isNotEmpty()) emit(effects)
        DiagLog.i(TAG, "base changed: $base live=${live != null}")
        val cfg = activeConfig()
        if (live != null && state.webVisible) {
            requestOpenWeb(ticket, base, cfg?.remotePort, forceRefresh = true, forceNavigation = false)
        } else {
            ensureWebAuthAsync(ticket, base, cfg?.remotePort, forceRefresh = true)
        }
    }

    private fun handleRetryChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
        val liveBase = app.liveTunnel()?.localBaseUrl
        val effects = state.retryChanged(attempt, nextAtMs, lastError, liveBase, app.lastTunnelError)
        if (effects.isNotEmpty()) emit(effects)
    }

    private fun handleAutoRetryConnected(cfg: SshConfig, base: String, ticket: Long) {
        if (!gate.isCurrent(ticket)) return
        if (app.liveTunnel() == null) return
        if (state.phase == ConnectionPhase.CONNECTING) return
        emit(state.autoRetryConnected(base))
        noteHealth(cfg.id, true, "")
        DiagLog.i(TAG, "auto-retry connected base=$base")
        val navigate = state.wantWeb || state.webVisible
        if (navigate) {
            requestOpenWeb(ticket, base, cfg.remotePort, forceRefresh = false, forceNavigation = false)
        } else {
            ensureWebAuthAsync(ticket, base, cfg.remotePort, forceRefresh = false)
        }
    }

    // ── helpers / session reset ────────────────────────────────────────────

    private fun emit(effects: List<ConnectionEffect>) {
        if (!gate.isActive()) return
        for (effect in effects) {
            when (effect) {
                ConnectionEffect.StateChanged -> listener.onStateChanged()
                ConnectionEffect.ShowLocal -> listener.onShowLocal()
                is ConnectionEffect.Toast -> listener.onToast(effect.message)
                is ConnectionEffect.OpenWeb -> listener.onOpenWeb(effect.base)
            }
        }
    }

    private fun ignoreDuplicate(cfg: SshConfig): Boolean = ignoreDuplicateIntent(ConnectionIntent.of(cfg))

    private fun ignoreDuplicateIntent(intent: ConnectionIntent): Boolean =
        ConnectDispositionPolicy.decide(state.intent, state.phase, intent) == ConnectDisposition.IGNORE_IN_FLIGHT

    private fun eligible(cfg: SshConfig): Boolean = cfg.isComplete && cfg.toAuth() != null

    private fun ineligibleMessage(cfg: SshConfig): String = when {
        !cfg.isComplete -> "连接配置不完整（地址或账号为空）"
        cfg.usesKey && cfg.keyPath.isBlank() -> "请选择私钥文件"
        else -> "连接配置不完整"
    }

    private fun failIneligible(message: String) {
        if (state.phase != ConnectionPhase.IDLE) {
            val ticket = app.beginDial()
            gate.begin(ticket)
            tracker.reset()
        }
        val effects = state.ineligible(message)
        markWebVisible(false)
        emit(effects)
    }

    private fun resetSession(showLocal: Boolean) {
        val ticket = app.beginDial()
        gate.begin(ticket)
        tracker.reset()
        val effects = state.reset(clearWebVisible = true, showLocal = showLocal)
        markWebVisible(false)
        emit(effects)
        DiagLog.i(TAG, "session reset: ticket=$ticket showLocal=$showLocal")
    }

    // ── hosts ──────────────────────────────────────────────────────────────

    fun hosts(): List<SshConfig> = try {
        SshHosts.list(prefs)
    } catch (e: Exception) {
        DiagLog.w(TAG, "hosts: 读取失败 ${e.javaClass.simpleName}")
        emptyList()
    }

    private fun activeConfig(): SshConfig? {
        val saved = HostStorage.snapshot(prefs)
        if (saved.corrupt) return null
        return saved.hosts.firstOrNull { it.id == saved.activeId }
    }

    fun saveHost(jsonText: String): String {
        return try {
            val draft = HostDraft.fromJson(JSONObject(jsonText))
            val snapshot = HostStorage.snapshot(prefs)
            val list = snapshot.hosts
            val existing = if (draft.id.isNotBlank()) {
                list.firstOrNull { it.id == draft.id }
            } else {
                val port = draft.port.trim().ifBlank { SshConfig.DEFAULT_SSH_PORT.toString() }.toIntOrNull()
                val host = draft.host.trim().lowercase()
                val user = draft.user.trim()
                list.firstOrNull { it.host.trim().lowercase() == host && it.user.trim() == user && it.port == port }
            }
            val merged = mergeHostDraft(existing, draft)
            if (merged.usesKey) {
                val allowed = HostKeyPathPolicy.allows(merged.keyPath, existing?.keyPath) { path ->
                    runCatching { KeyFiles.isManaged(app.filesDir, path) }.getOrDefault(false)
                }
                if (!allowed) {
                    return JSONObject().put("ok", false).put("error", "私钥文件不受管理，请重新选择").toString()
                }
            }
            val activeBeforeId = snapshot.activeId
            val beforeCfg = list.firstOrNull { it.id == activeBeforeId } ?: list.firstOrNull()
            val saved = SshHosts.upsert(prefs, merged)
            // An edit can also merge a duplicate endpoint. Recheck all displaced paths.
            val paths = list.map { it.keyPath }.filter { it.isNotBlank() }.distinct()
            if (paths.isNotEmpty()) {
                val after = HostStorage.read(prefs)
                if (!after.corrupt && after.hosts.any { it.id == saved.id }) {
                    paths.forEach { KeyFiles.deleteUnused(app.filesDir, it, after.hosts) }
                }
            }
            val activeChanged = saved.id != activeBeforeId ||
                (beforeCfg != null && beforeCfg.fingerprint() != saved.fingerprint())
            if (activeChanged && state.phase != ConnectionPhase.IDLE) {
                // 已在本地页时不要重复加载本地页（避免刚弹出的 toast 被冲掉）。
                resetSession(showLocal = state.webVisible)
            } else {
                emit(listOf(ConnectionEffect.StateChanged))
            }
            DiagLog.i(TAG, "saveHost: id=${saved.id} activeChanged=$activeChanged")
            JSONObject().put("ok", true).put("id", saved.id).toString()
        } catch (e: Exception) {
            DiagLog.w(TAG, "saveHost: 失败 ${e.javaClass.simpleName}: ${e.message}")
            emit(listOf(ConnectionEffect.StateChanged))
            JSONObject().put("ok", false).put("error", e.message ?: "保存失败").toString()
        }
    }

    fun deleteHost(id: String): String {
        return try {
            val before = HostStorage.snapshot(prefs)
            val old = before.hosts.firstOrNull { it.id == id }
            val remaining = SshHosts.remove(prefs, id)
            val removedActive = id == before.activeId
            val oldKeyPath = old?.keyPath.orEmpty()
            if (oldKeyPath.isNotBlank()) {
                KeyFiles.deleteUnused(app.filesDir, oldKeyPath, remaining)
            }
            if (removedActive && state.phase != ConnectionPhase.IDLE) {
                resetSession(showLocal = state.webVisible)
            } else {
                emit(listOf(ConnectionEffect.StateChanged))
            }
            DiagLog.i(TAG, "deleteHost: id=$id removedActive=$removedActive")
            JSONObject().put("ok", true).toString()
        } catch (e: Exception) {
            DiagLog.w(TAG, "deleteHost: 失败 ${e.javaClass.simpleName}: ${e.message}")
            emit(listOf(ConnectionEffect.StateChanged))
            JSONObject().put("ok", false).put("error", e.message ?: "删除失败").toString()
        }
    }

    fun resetKnownHosts(): String {
        val f = File(app.filesDir, ".ssh/known_hosts")
        val ok = !f.exists() || runCatching { f.delete() }.getOrDefault(false)
        DiagLog.i(TAG, "reset known_hosts: ok=$ok path=${f.absolutePath}")
        emit(listOf(ConnectionEffect.Toast(if (ok) "已清除信任记录，下次连接会重新确认这台电脑" else "清除失败：${f.absolutePath}")))
        return JSONObject().put("ok", ok).toString()
    }

    fun probeHost(id: String) {
        val cfg = hosts().firstOrNull { it.id == id } ?: return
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
                val stillTracked = hosts().any {
                    it.id == cfg.id && it.host == cfg.host && it.port == cfg.port && it.user == cfg.user
                }
                if (!stillTracked) {
                    DiagLog.i(TAG, "probe: hostId=${cfg.id} 已删除或端点已变更，丢弃结果")
                    return@post
                }
                noteHealth(cfg.id, ok, if (ok) "" else "探测失败")
                listener.onProbeResult(cfg.id, ok, ms)
                listener.onStateChanged()
            }
        }.apply { name = "host-probe"; isDaemon = true }.start()
    }

    private fun noteHealth(id: String, ok: Boolean, err: String) {
        if (id.isBlank()) return
        val old = HostHealth.parse(prefs.getString(HostHealth.PREF_KEY, null))
        val now = System.currentTimeMillis()
        val next = if (ok) HostHealth.noteOk(old, id, now) else HostHealth.noteFail(old, id, err.ifBlank { HostHealth.DEFAULT_ERROR })
        prefs.edit().putString(HostHealth.PREF_KEY, HostHealth.encode(next)).apply()
    }

    // ── state JSON for the local H5 page ────────────────────────────────────

    fun stateJson(version: String, rustVersion: String): String {
        val snapshot = HostStorage.snapshot(prefs)
        val list = snapshot.hosts
        val active = snapshot.activeId
        val health = HostHealth.parse(prefs.getString(HostHealth.PREF_KEY, null))
        val now = System.currentTimeMillis()
        val hostsJson = JSONArray()
        list.forEach { c ->
            hostsJson.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("host", c.host)
                    .put("port", c.port)
                    .put("user", c.user)
                    .put("remoteHost", c.remoteHost)
                    .put("remotePort", c.remotePort)
                    .put("authType", c.authType)
                    .put("keyPath", c.keyPath)
                    .put("keyName", File(c.keyPath).name)
                    .put("hasPassword", c.password.isNotEmpty())
                    .put("hasKeyPass", c.keyPass.isNotEmpty())
                    .put("health", HostHealth.summary(health[c.id], now))
                    .put("active", c.id == active)
            )
        }
        val retry = state.retry
        val nextInMs = if (retry.nextAtMs > 0L) (retry.nextAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L) else 0L
        val live = app.liveTunnel()
        return JSONObject()
            .put("phase", state.phase.name.lowercase(Locale.US))
            .put("error", state.error.orEmpty())
            .put("storageError", SecurePrefs.storageError.orEmpty())
            .put("hosts", hostsJson)
            .put("activeId", active)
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
