package com.dshhandheld.app

import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.SshTunnel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * WebView-only app session coordinator.
 *
 * Single owner of host CRUD, active-host selection, tunnel dial/reuse/cancel, token refresh,
 * retry mirroring and health records. It never touches WebView or Android Views; MainActivity
 * renders it through the local H5 bridge and navigates WebView when [Listener.onOpenWeb] fires.
 */
class ConnectionManager(
    private val app: DshApp,
    private val prefs: SharedPreferences,
    private val listener: Listener,
) {
    interface Listener {
        /** Local page should refresh its state (no-op while the remote DSH page is visible). */
        fun onStateChanged()

        /** Tunnel + token are ready; load the DSH Web UI at [base]. */
        fun onOpenWeb(base: String)

        /** Return to the local H5 connection page. */
        fun onShowLocal()

        /** Short user-facing message (shown by the local page or a fallback toast). */
        fun onToast(message: String)

        /** Result of a TCP probe for one host. */
        fun onProbeResult(hostId: String, ok: Boolean, latencyMs: Long)
    }

    enum class Phase { IDLE, CONNECTING, CONNECTED, RETRYING, FAILED }

    @Volatile
    var phase: Phase = Phase.IDLE
        private set

    @Volatile
    var error: String? = null
        private set

    @Volatile
    var connectedBase: String? = null
        private set

    @Volatile
    var webError: String? = null
        private set

    /** True while the remote DSH page (not the local connection page) is displayed. */
    @Volatile
    var webVisible: Boolean = false
        private set

    @Volatile
    private var retryAttempt: Int = 0

    @Volatile
    private var retryNextAt: Long = 0L

    @Volatile
    private var retryLastError: String? = null

    private val generation = AtomicLong(0)
    private val main = Handler(Looper.getMainLooper())
    private var wantWebAfterConnect = true

    fun autoConnectEnabled(): Boolean = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true)

    fun notifyEnabled(): Boolean = app.turnNotifyEnabled()

    fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, enabled).apply()
        DiagLog.i(TAG, "auto-connect: $enabled")
        listener.onStateChanged()
    }

    fun setNotify(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, enabled).apply()
        if (!enabled) app.cancelPendingTurnNotifications()
        DiagLog.i(TAG, "turn-notify: $enabled")
        listener.onStateChanged()
    }

    fun markWebVisible(visible: Boolean) {
        webVisible = visible
        prefs.edit().putBoolean(PREF_WEB_VISIBLE, visible).apply()
    }

    fun start() {
        app.addTunnelObserver(observer)
        val live = app.liveTunnel()
        if (live != null) {
            phase = Phase.CONNECTED
            connectedBase = live.localBaseUrl
            error = null
            retryAttempt = 0
            retryNextAt = 0L
            retryLastError = null
            DiagLog.i(TAG, "start: 复用已有隧道 base=${live.localBaseUrl}")
            listener.onStateChanged()
            val base = live.localBaseUrl
            if (webVisible && base != null) listener.onOpenWeb(base)
            return
        }
        val cfg = activeConfig()
        if (autoConnectEnabled() && cfg != null && eligible(cfg)) {
            DiagLog.i(TAG, "start: 自动连接 ${cfg.label}")
            connectConfig(cfg, force = false, openWeb = true)
        } else {
            phase = Phase.IDLE
            error = null
            listener.onStateChanged()
        }
    }

    fun dispose() {
        app.removeTunnelObserver(observer)
    }

    /** User-initiated connect for one host (also makes it the active host). */
    fun connectHost(id: String) {
        val hosts = SshHosts.list(prefs)
        val cfg = hosts.firstOrNull { it.id == id }
        if (cfg == null) {
            listener.onToast("找不到这台电脑")
            listener.onStateChanged()
            return
        }
        SshHosts.setActive(prefs, id)
        val active = SshConfig.load(prefs) ?: cfg
        val force = app.liveTunnel() != null || phase == Phase.CONNECTED
        connectConfig(active, force = force, openWeb = true)
    }

    fun connectActive() {
        val cfg = activeConfig()
        if (cfg == null) {
            phase = Phase.FAILED
            error = "请先添加一台电脑"
            listener.onStateChanged()
            return
        }
        connectConfig(cfg, force = app.liveTunnel() != null || phase == Phase.CONNECTED, openWeb = true)
    }

    private fun connectConfig(cfg: SshConfig, force: Boolean, openWeb: Boolean) {
        if (!eligible(cfg)) {
            phase = Phase.FAILED
            error = when {
                !cfg.isComplete -> "连接配置不完整（地址或账号为空）"
                cfg.usesKey && cfg.keyPath.isBlank() -> "请选择私钥文件"
                else -> "连接配置不完整"
            }
            retryAttempt = 0
            retryNextAt = 0L
            listener.onStateChanged()
            return
        }
        val gen = generation.incrementAndGet()
        wantWebAfterConnect = openWeb
        phase = Phase.CONNECTING
        error = null
        connectedBase = null
        webError = null
        retryAttempt = 0
        retryNextAt = 0L
        retryLastError = null
        DiagLog.i(TAG, "connect: ${cfg.label} force=$force openWeb=$openWeb gen=$gen")
        listener.onStateChanged()
        Thread {
            val tunnel = runCatching { app.ensureTunnel(cfg, force = force) }.getOrNull()
            if (generation.get() != gen) {
                DiagLog.i(TAG, "connect: gen=$gen 已过期，丢弃结果")
                return@Thread
            }
            if (tunnel == null) {
                val rs = app.currentRetryState()
                val rawErr = app.lastTunnelError
                val err = TunnelFailureHints.hint(rawErr) ?: rawErr ?: "连接失败"
                main.post {
                    if (generation.get() != gen) return@post
                    retryAttempt = rs.attempt
                    retryNextAt = rs.nextAtMs
                    retryLastError = rs.lastError
                    error = err
                    phase = if (rs.attempt > 0) Phase.RETRYING else Phase.FAILED
                    noteHealth(cfg.id, false, err)
                    DiagLog.w(TAG, "connect: 失败 err=$err retry=${rs.attempt}")
                    listener.onStateChanged()
                }
                return@Thread
            }
            val base = tunnel.localBaseUrl
            if (base == null) {
                val err = app.lastTunnelError ?: "隧道未建立"
                main.post {
                    if (generation.get() != gen) return@post
                    phase = Phase.FAILED
                    error = err
                    noteHealth(cfg.id, false, err)
                    listener.onStateChanged()
                }
                return@Thread
            }
            runCatching { app.refreshLaunchToken(tunnel, cfg.remotePort) }
                .onFailure { DiagLog.w(TAG, "connect: token 刷新异常 ${it.message}") }
            if (generation.get() != gen) return@Thread
            main.post {
                if (generation.get() != gen) return@post
                phase = Phase.CONNECTED
                connectedBase = base
                error = null
                retryAttempt = 0
                retryNextAt = 0L
                retryLastError = null
                noteHealth(cfg.id, true, "")
                DiagLog.i(TAG, "connect: 已连接 base=$base")
                listener.onStateChanged()
                if (wantWebAfterConnect) listener.onOpenWeb(base)
            }
        }.apply { name = "dsh-connect"; isDaemon = true }.start()
    }

    /** Cancel an in-flight connect / retry and close the tunnel. Stays on the local page. */
    fun cancel() {
        generation.incrementAndGet()
        app.closeTunnel()
        resetToIdle()
        DiagLog.i(TAG, "cancel: 已取消连接并关闭隧道")
        listener.onStateChanged()
    }

    /** Disconnect current host and return to the local page. */
    fun disconnect() {
        generation.incrementAndGet()
        app.closeTunnel()
        resetToIdle()
        markWebVisible(false)
        DiagLog.i(TAG, "disconnect: 已断开并回到连接页")
        listener.onStateChanged()
        listener.onShowLocal()
    }

    private fun resetToIdle() {
        phase = Phase.IDLE
        error = null
        connectedBase = null
        webError = null
        retryAttempt = 0
        retryNextAt = 0L
        retryLastError = null
        wantWebAfterConnect = false
    }

    fun retry() {
        connectActive()
    }

    /** Open the DSH web UI if a tunnel is alive, otherwise connect the active host. */
    fun openWeb() {
        val live = app.liveTunnel()
        if (live != null) {
            val base = live.localBaseUrl
            if (base != null) {
                phase = Phase.CONNECTED
                connectedBase = base
                error = null
                webError = null
                listener.onStateChanged()
                listener.onOpenWeb(base)
                return
            }
        }
        if (phase == Phase.CONNECTING || phase == Phase.RETRYING) {
            listener.onToast("正在连接中，请稍候")
        } else {
            connectActive()
        }
    }

    fun reportWebError(message: String) {
        webError = message
        markWebVisible(false)
        DiagLog.w(TAG, "web error: $message")
        listener.onStateChanged()
    }

    fun clearWebError() {
        if (webError != null) {
            webError = null
            listener.onStateChanged()
        }
    }

    /** Refresh the launch token on a background thread then ask MainActivity to reload the web page. */
    fun refreshTokenAndReloadWeb() {
        val tunnel = app.liveTunnel() ?: app.sshTunnel
        if (tunnel == null) {
            listener.onToast("隧道未就绪，无法刷新登录令牌")
            return
        }
        val cfg = activeConfig()
        Thread {
            val token = runCatching { app.refreshLaunchToken(tunnel, cfg?.remotePort) }.getOrNull()
            main.post {
                val base = app.liveTunnel()?.localBaseUrl
                if (token != null && base != null) {
                    webError = null
                    phase = Phase.CONNECTED
                    connectedBase = base
                    listener.onOpenWeb(base)
                } else {
                    reportWebError("认证失败：无法刷新登录令牌")
                }
            }
        }.apply { name = "dsh-token-reload"; isDaemon = true }.start()
    }

    private val observer = object : DshApp.TunnelObserver {
        override fun onTunnelBaseChanged(base: String) {
            main.post { handleBaseChanged(base) }
        }

        override fun onTunnelAliveChanged(alive: Boolean) {
            main.post { handleAliveChanged(alive) }
        }

        override fun onRetryStateChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
            main.post { handleRetryChanged(attempt, nextAtMs, lastError) }
        }

        override fun onAutoRetryConnected(cfg: SshConfig, base: String) {
            main.post { handleAutoRetryConnected(cfg, base) }
        }
    }

    private fun handleBaseChanged(base: String) {
        val live = app.liveTunnel()
        if (live != null) {
            phase = Phase.CONNECTED
            connectedBase = base
            error = null
            retryAttempt = 0
            retryNextAt = 0L
            retryLastError = null
        }
        DiagLog.i(TAG, "base changed: $base live=${live != null}")
        val gen = generation.get()
        val cfg = activeConfig()
        Thread {
            val t = app.liveTunnel() ?: app.sshTunnel
            runCatching { app.refreshLaunchToken(t, cfg?.remotePort) }
            main.post {
                if (generation.get() != gen) return@post
                listener.onStateChanged()
                if (webVisible && app.liveTunnel() != null) {
                    webError = null
                    listener.onOpenWeb(base)
                }
            }
        }.apply { name = "dsh-base-refresh"; isDaemon = true }.start()
    }

    private fun handleAliveChanged(alive: Boolean) {
        if (!alive) {
            val live = app.liveTunnel()
            if (live == null) {
                val rs = app.currentRetryState()
                retryAttempt = rs.attempt
                retryNextAt = rs.nextAtMs
                retryLastError = rs.lastError
                if (phase == Phase.CONNECTED || phase == Phase.CONNECTING || phase == Phase.RETRYING) {
                    phase = if (rs.attempt > 0) Phase.RETRYING else Phase.FAILED
                    val rawErr = app.lastTunnelError
                    error = TunnelFailureHints.hint(rawErr) ?: rawErr ?: "连接已断开"
                }
                DiagLog.w(TAG, "tunnel alive=false phase=$phase err=$error")
                listener.onStateChanged()
            }
            return
        }
        val live = app.liveTunnel()
        val base = live?.localBaseUrl
        if (base != null && (phase == Phase.RETRYING || phase == Phase.FAILED)) {
            phase = Phase.CONNECTED
            connectedBase = base
            error = null
            retryAttempt = 0
            retryNextAt = 0L
            retryLastError = null
            noteHealth(activeConfig()?.id.orEmpty(), true, "")
            DiagLog.i(TAG, "tunnel alive=true 恢复 base=$base")
            listener.onStateChanged()
        }
    }

    private fun handleRetryChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
        retryAttempt = attempt
        retryNextAt = nextAtMs
        retryLastError = lastError
        if (phase == Phase.CONNECTED) {
            listener.onStateChanged()
            return
        }
        if (attempt > 0) {
            phase = Phase.RETRYING
            if (!lastError.isNullOrBlank()) error = lastError
        } else {
            val liveBase = app.liveTunnel()?.localBaseUrl
            when {
                liveBase != null -> {
                    phase = Phase.CONNECTED
                    connectedBase = liveBase
                    error = null
                }
                phase == Phase.RETRYING && !lastError.isNullOrBlank() -> {
                    phase = Phase.FAILED
                    error = lastError
                }
                phase == Phase.RETRYING -> {
                    phase = Phase.FAILED
                    error = app.lastTunnelError ?: "连接失败"
                }
            }
        }
        listener.onStateChanged()
    }

    private fun handleAutoRetryConnected(cfg: SshConfig, base: String) {
        if (app.liveTunnel() == null) return
        phase = Phase.CONNECTED
        connectedBase = base
        error = null
        webError = null
        retryAttempt = 0
        retryNextAt = 0L
        retryLastError = null
        noteHealth(cfg.id, true, "")
        DiagLog.i(TAG, "auto-retry connected base=$base")
        val gen = generation.get()
        Thread {
            runCatching { app.refreshLaunchToken(app.liveTunnel(), cfg.remotePort) }
            main.post {
                if (generation.get() != gen) return@post
                listener.onStateChanged()
                listener.onOpenWeb(base)
            }
        }.apply { name = "dsh-auto-retry-token"; isDaemon = true }.start()
    }

    // ── hosts ──────────────────────────────────────────────────────────────

    fun hosts(): List<SshConfig> = SshHosts.list(prefs)

    fun activeId(): String =
        SshHosts.activeId(prefs).ifBlank { hosts().firstOrNull()?.id.orEmpty() }

    private fun activeConfig(): SshConfig? {
        val list = hosts()
        val id = SshHosts.activeId(prefs)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull() ?: SshConfig.load(prefs)?.takeIf { it.isComplete }
    }

    private fun eligible(cfg: SshConfig): Boolean = cfg.isComplete && cfg.toAuth() != null

    fun saveHost(jsonText: String): String {
        return try {
            val draft = HostDraft.fromJson(JSONObject(jsonText))
            val list = SshHosts.list(prefs)
            val existing = if (draft.id.isNotBlank()) {
                list.firstOrNull { it.id == draft.id }
            } else {
                val port = draft.port.trim().ifBlank { SshConfig.DEFAULT_SSH_PORT.toString() }.toIntOrNull()
                val host = draft.host.trim().lowercase()
                val user = draft.user.trim()
                list.firstOrNull { it.host.trim().lowercase() == host && it.user.trim() == user && it.port == port }
            }
            val merged = mergeHostDraft(existing, draft)
            val before = activeConfig()
            val activeBefore = SshHosts.activeId(prefs)
            val saved = SshHosts.upsert(prefs, merged)
            val activeAfter = SshHosts.activeId(prefs)
            val activeChanged = activeAfter != activeBefore ||
                (before != null && before.fingerprint() != saved.fingerprint())
            if (activeChanged && phase != Phase.IDLE) {
                disconnectInternal(showLocal = true)
            }
            DiagLog.i(TAG, "saveHost: id=${saved.id} label=${saved.label} activeChanged=$activeChanged")
            listener.onStateChanged()
            JSONObject().put("ok", true).put("id", saved.id).toString()
        } catch (e: Exception) {
            DiagLog.w(TAG, "saveHost: 失败 ${e.message ?: "保存失败"}")
            JSONObject().put("ok", false).put("error", e.message ?: "保存失败").toString()
        }
    }

    fun deleteHost(id: String): String {
        val beforeActive = SshHosts.activeId(prefs)
        SshHosts.remove(prefs, id)
        val removedActive = id == beforeActive || SshHosts.activeId(prefs) != beforeActive
        if (removedActive && phase != Phase.IDLE) {
            disconnectInternal(showLocal = true)
        }
        DiagLog.i(TAG, "deleteHost: id=$id removedActive=$removedActive")
        listener.onStateChanged()
        return JSONObject().put("ok", true).toString()
    }

    private fun disconnectInternal(showLocal: Boolean) {
        generation.incrementAndGet()
        app.closeTunnel()
        resetToIdle()
        markWebVisible(false)
        listener.onStateChanged()
        if (showLocal) listener.onShowLocal()
    }

    fun resetKnownHosts(): String {
        val f = File(app.filesDir, ".ssh/known_hosts")
        val ok = !f.exists() || runCatching { f.delete() }.getOrDefault(false)
        DiagLog.i(TAG, "reset known_hosts: ok=$ok path=${f.absolutePath}")
        listener.onToast(if (ok) "已清除信任记录，下次连接会重新确认这台电脑" else "清除失败：${f.absolutePath}")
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
            DiagLog.i(TAG, "probe: host=${cfg.label} ok=$ok latency=${ms}ms")
            main.post {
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
        val list = hosts()
        val active = activeId()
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
        val nextInMs = if (retryNextAt > 0L) (retryNextAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L) else 0L
        val live = app.liveTunnel()
        return JSONObject()
            .put("phase", phase.name.lowercase(Locale.US))
            .put("error", error.orEmpty())
            .put("hosts", hostsJson)
            .put("activeId", active)
            .put("connected", phase == Phase.CONNECTED && connectedBase != null)
            .put("base", connectedBase.orEmpty())
            .put("tunnelAlive", live != null)
            .put("retryAttempt", retryAttempt)
            .put("retryNextInMs", nextInMs)
            .put("autoConnect", autoConnectEnabled())
            .put("notify", notifyEnabled())
            .put("webError", webError.orEmpty())
            .put("webVisible", webVisible)
            .put("version", version)
            .put("rustVersion", rustVersion)
            .toString()
    }

    fun diagnosticsText(version: String, rustVersion: String): String {
        val appCtx = app
        val tunnel = app.liveTunnel()
        val retry = app.currentRetryState()
        val cfg = activeConfig()
        return buildString {
            append("── 当前状态 ──\n")
            append("App 版本   ").append(version).append('\n')
            append("Rust 核心  ").append(rustVersion).append('\n')
            val webPkg = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
            append("设备       ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("WebView    ").append(webPkg?.versionName ?: "?").append('\n')
            append("界面模式   ").append(if (webVisible) "WebView 远程页面" else "本地连接页").append('\n')
            append("连接阶段   ").append(phase.name).append('\n')
            append("自动连接   ").append(autoConnectEnabled()).append('\n')
            append("任务提醒   ").append(notifyEnabled()).append('\n')
            append("主机数量   ").append(hosts().size).append('\n')
            append("当前电脑   ").append(cfg?.let { "${it.label}（${it.user}@${it.host}:${it.port}）" } ?: "（无）").append('\n')
            append("隧道基址   ").append(tunnel?.localBaseUrl ?: "（无）")
            if (tunnel != null) append("   健康=").append(tunnel.isHealthy())
            append('\n')
            append("自动重试   ").append(retry.attempt).append(" 次（0 = 不在重试），nextInMs=")
                .append(if (retry.nextAtMs > 0L) retry.nextAtMs - SystemClock.elapsedRealtime() else 0L)
                .append('\n')
            append("上次错误   ").append(app.lastTunnelError ?: "（无）").append('\n')
            append("页面错误   ").append(webError ?: "（无）").append('\n')
            append("\n── 上次退出 ──\n")
            append(DiagLog.lastExitSummary ?: "（无记录：首次运行，或系统低于 Android 11）").append('\n')
            append("\n── 日志文件 ──\n")
            append(DiagLog.fileInfo()).append('\n')
            append("\n── 本次运行日志（").append(DiagLog.stats()).append("）──\n")
            append(DiagLog.snapshot().ifEmpty { "（空）" }).append('\n')
            val tail = DiagLog.persistedTail()
            if (tail.isNotEmpty()) {
                append("\n── 磁盘日志尾部（含上一次运行）──\n").append(tail).append('\n')
            }
        }
    }

    companion object {
        private const val TAG = "DshConnection"
        const val PREF_WEB_VISIBLE = "webview_visible"
    }
}
