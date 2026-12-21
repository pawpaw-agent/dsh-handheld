package com.dshhandheld.app

import android.app.Activity
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dshhandheld.diag.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 连接页控制器：旧 MainActivity 里分散的界面相位/失败标志/重试倒计时/主机切换/HostSwitcher/
 * 通知/诊断/表单校验，全部收进一个 Compose 状态对象 + 一个协程作用域。
 *
 * 所有权：SSH 隧道、自动重试序列、token 刷新仍由 DshApp / Rust TunnelManager 持有（不改 Rust）；
 * 本类只持有 UI 状态 ConnectUiState 与连接意图（dial 协程），按 attempt 代数作废迟到结果；
 * 自动连接偏好 PREF_AUTO_CONNECT 是显式开关，默认 true；取消/断开不再改写它。
 */
internal class ConnectController(
    private val activity: Activity,
    private val app: DshApp,
    private val prefs: SharedPreferences,
    private val openWorkspace: () -> Unit,
    private val pickKey: () -> Unit,
    private val toggleNotify: (Boolean) -> Unit,
    private val copyDiagnostics: (String) -> Unit,
    private val buildDiagnostics: () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var state by mutableStateOf(
        ConnectUiState(
            autoConnect = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true),
            notifyTurn = app.turnNotifyEnabled(),
            hostHealth = loadHealth(),
            versionName = readVersion(),
        )
    )
    val uiState: ConnectUiState get() = state

    private var connectAttempt = 0
    private var retryNextAtMs = 0L
    private var retryTicker: Job? = null
    private var noticeJob: Job? = null
    private var probeJob: Job? = null
    private var diagJob: Job? = null

    val actions: ConnectActions = ConnectActions(
        onPrimary = ::onPrimary,
        onSecondary = ::onSecondary,
        onToggleForm = ::toggleForm,
        onFormChange = ::changeForm,
        onSaveForm = ::saveForm,
        onCancelNewHost = ::cancelNewHost,
        onDeleteHost = ::requestDeleteHost,
        onImportKey = pickKey,
        onOpenHostPicker = ::openHostPicker,
        onCloseHostPicker = ::closeHostPicker,
        onSelectHost = ::selectHost,
        onStartAddHost = ::startAddHost,
        onOpenPreferences = ::openPreferences,
        onClosePreferences = { state = state.copy(preferencesOpen = false) },
        onToggleAutoConnect = ::setAutoConnect,
        onToggleNotify = toggleNotify,
        onRequestResetTrust = ::requestResetTrust,
        onConfirmResetTrust = ::confirmResetTrust,
        onDismissResetTrust = { state = state.copy(pendingResetTrust = false) },
        onOpenDiagnostics = ::openDiagnostics,
        onCloseDiagnostics = ::closeDiagnostics,
        onCopyDiagnostics = { state.diagnosticsText?.let(copyDiagnostics) },
        onRequestDeleteHost = ::requestDeleteHost,
        onConfirmDeleteHost = ::confirmDeleteHost,
        onDismissDeleteHost = { state = state.copy(pendingDeleteHost = null) },
    )

    private val observer = object : DshApp.TunnelObserver {
        override fun onTunnelBaseChanged(base: String) {
            scope.launch { handleTunnelBaseChanged(base) }
        }

        override fun onTunnelAliveChanged(alive: Boolean) {
            scope.launch { handleTunnelAliveChanged(alive) }
        }

        override fun onRetryStateChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
            scope.launch { applyRetryState(attempt, nextAtMs, lastError) }
        }

        override fun onAutoRetryConnected(cfg: SshConfig, base: String) {
            scope.launch { handleAutoRetryConnected(cfg, base) }
        }
    }

    // ── 生命周期 / 冷启动 ───────────────────────────────────────────

    fun start() {
        migrateLegacyUrl()
        val auto = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true)
        var hosts = SshHosts.list(prefs)
        var activeId = SshHosts.activeId(prefs)
        var active = hosts.firstOrNull { it.id == activeId }
        if (active == null && hosts.isNotEmpty()) {
            active = hosts.first()
            activeId = active.id
            SshHosts.setActive(prefs, activeId)
            hosts = SshHosts.list(prefs)
        }
        val ready = active?.let(::isHostReady) ?: false
        state = state.copy(
            hosts = hosts,
            activeHostId = active?.id.orEmpty(),
            form = active?.toConnectForm() ?: ConnectForm.blank(),
            editingNewHost = hosts.isEmpty(),
            formExpanded = hosts.isEmpty() || !ready,
            autoConnect = auto,
            notifyTurn = app.turnNotifyEnabled(),
            hostHealth = loadHealth(),
            versionName = readVersion(),
        )
        app.addTunnelObserver(observer)

        val retry = app.currentRetryState()
        if (app.liveTunnel() != null) {
            state = state.copy(phase = ConnectPhase.Connected, failureHint = null)
            openWorkspace()
            return
        }
        if (retry.attempt > 0) {
            applyRetryState(retry.attempt, retry.nextAtMs, retry.lastError)
            return
        }
        val decision = StartupDecision.decide(
            StartupFacts(
                tunnelAlive = false,
                autoConnect = auto,
                legacyUrl = false,
                configReady = ready,
            )
        )
        DiagLog.i(TAG, "start: startup=" + decision + " autoConnect=" + auto + " configReady=" + ready + " hosts=" + hosts.size)
        if (decision == StartupAction.AUTO_CONNECT && active != null) {
            startConnect(active, force = false, auto = true)
        }
    }

    /** Activity onResume：回前台 nudge + 同步隧道/事件流事实（探针与重试仍由 Rust/DshApp 持有）。 */
    fun onForeground() {
        app.sshTunnel?.nudgeNow()
        app.syncEventsClient()
        syncTunnel()
    }

    /** 冷启动兼容：旧 WebView 壳的 prefs["url"] 迁移成自动连接偏好后清掉旧键。 */
    private fun migrateLegacyUrl() {
        val legacy = prefs.getString(LEGACY_URL_KEY, null)?.isNotBlank() == true
        if (!legacy) return
        DiagLog.i(TAG, "migrateLegacyUrl: 旧 url 启动标记 → auto-connect 偏好")
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, true).remove(LEGACY_URL_KEY).apply()
    }

    fun dispose() {
        DiagLog.i(TAG, "ConnectController.dispose（隧道由 DshApp 持有，不随 Activity 销毁）")
        app.removeTunnelObserver(observer)
        retryTicker?.cancel()
        noticeJob?.cancel()
        probeJob?.cancel()
        diagJob?.cancel()
        scope.cancel()
    }

    /** 文件选择器导入私钥后的回调（仍由 Activity 读 URI 并拷贝到私有目录）。 */
    fun onKeyImported(path: String, ok: Boolean) {
        if (ok) {
            state = state.copy(
                form = state.form.copy(keyPath = path),
                formErrors = state.formErrors.copy(keyPath = null),
            )
            showNotice("私钥已导入")
        } else {
            showNotice("读取私钥失败", error = true)
        }
    }

    fun setTurnNotify(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, enabled).apply()
        if (enabled) {
            Notifier.ensureChannels(activity)
        } else {
            // 关闭开关时立即撤掉待发与已显示的通知，别留一条撤不掉的旧提醒。
            (activity.application as? DshApp)?.cancelPendingTurnNotifications()
            Notifier.cancelTurn(activity)
        }
        state = state.copy(notifyTurn = enabled)
        showNotice(if (enabled) "已开启任务完成提醒" else "已关闭任务完成提醒")
    }

    fun onNotifyPermissionDenied() {
        prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, false).apply()
        state = state.copy(notifyTurn = false)
        showNotice("没有通知权限，提醒未开启", error = true)
    }

    // ── 主/次动作 ─────────────────────────────────────────────────

    /** 正在自动重试时打开编辑/添加：先停掉旧配置的自动重试，避免用户改到一半被自动拨号抢走界面。 */
    private fun stopRetryForEditing() {
        if (state.phase != ConnectPhase.Retrying && app.currentRetryState().attempt <= 0) return
        DiagLog.i(TAG, "stopRetryForEditing: 进入编辑，停止自动重试")
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        state = state.copy(
            phase = if (state.phase == ConnectPhase.Retrying) ConnectPhase.Failed else state.phase,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
        )
        showNotice("已停止自动重试，修改后可重新连接")
    }

    private fun onPrimary() {
        when (state.primaryAction) {
            ConnectPrimaryAction.CancelConnect -> cancelConnect()
            ConnectPrimaryAction.OpenWorkspace -> openWorkspace()
            ConnectPrimaryAction.Connect -> connectFromPrimary()
        }
    }

    private fun onSecondary() {
        when (state.secondaryAction) {
            ConnectSecondaryAction.Disconnect -> disconnect()
            ConnectSecondaryAction.StopRetry -> stopAutoRetry()
            ConnectSecondaryAction.None -> Unit
        }
    }

    private fun cancelConnect() {
        DiagLog.i(TAG, "cancelConnect: 取消进行中的连接（attempt=" + connectAttempt + "）")
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        state = state.copy(
            phase = ConnectPhase.Idle,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
            formErrors = ConnectFormErrors(),
        )
        showNotice("已取消连接")
    }

    private fun disconnect() {
        DiagLog.i(TAG, "disconnect: 断开连接")
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        state = state.copy(
            phase = ConnectPhase.Idle,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
        )
        showNotice("已断开")
    }

    private fun stopAutoRetry() {
        DiagLog.i(TAG, "stopAutoRetry: 用户停止自动重试（attempt=" + connectAttempt + "）")
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        state = state.copy(
            phase = ConnectPhase.Failed,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
        )
        showNotice("已停止自动重试")
    }

    private fun connectFromPrimary() {
        if (!canManageHosts(state.phase)) return
        val config: SshConfig
        if (state.formEditing) {
            val errors = validateConnectForm(state.form)
            if (errors.hasError) {
                state = state.copy(formErrors = errors, formExpanded = true)
                showNotice("请修正标红的连接信息", error = true)
                return
            }
            config = persistForm(collapse = false, announce = false) ?: return
        } else {
            val current = state.currentHost ?: SshConfig.load(prefs)
            if (current == null || !isHostReady(current)) {
                state = state.copy(
                    form = current?.toConnectForm() ?: state.form,
                    formExpanded = true,
                    editingNewHost = current == null,
                )
                showNotice("请先补全连接信息", error = true)
                return
            }
            config = current
        }
        startConnect(config, force = true, auto = false)
    }

    private fun startConnect(config: SshConfig, force: Boolean, auto: Boolean) {
        val attempt = ++connectAttempt
        stopRetryTicker()
        retryNextAtMs = 0L
        state = state.copy(
            phase = ConnectPhase.Connecting,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
            formErrors = ConnectFormErrors(),
            notice = null,
        )
        DiagLog.i(
            TAG,
            "startConnect: auto=" + auto + " force=" + force + " host=" + config.user + "@" + config.host + ":" + config.port +
                " remote=" + config.remotePort + " auth=" + config.authType + " attempt=" + attempt,
        )
        scope.launch {
            if (force) {
                withContext(Dispatchers.IO) { app.closeTunnel() }
            }
            val tunnel = withContext(Dispatchers.IO) {
                runCatching { app.ensureTunnel(config, force = force) }
                    .onFailure { DiagLog.w(TAG, "startConnect: ensureTunnel 抛异常 " + it.javaClass.simpleName + ": " + it.message) }
                    .getOrNull()
            }
            if (attempt != connectAttempt) {
                DiagLog.i(TAG, "startConnect: 第 " + attempt + " 次尝试已取消/取代，丢弃结果")
                return@launch
            }
            if (tunnel == null || tunnel.localBaseUrl == null) {
                val retry = app.currentRetryState()
                val hint = connectFailureHint(app.lastTunnelError ?: retry.lastError, config.usesKey)
                recordHostHealth(config.id.ifBlank { state.activeHostId }, ok = false)
                retryNextAtMs = retry.nextAtMs
                val phase = if (retry.attempt > 0) ConnectPhase.Retrying else ConnectPhase.Failed
                state = state.copy(
                    phase = phase,
                    retryAttempt = retry.attempt,
                    retrySecondsLeft = secondsLeft(retry.nextAtMs),
                    retryDialing = retry.attempt > 0 && retry.nextAtMs <= 0L,
                    failureHint = hint,
                )
                if (retry.attempt > 0) startRetryTicker()
                DiagLog.w(TAG, "startConnect: 隧道建立失败 attempt=" + attempt + " phase=" + phase + " err=" + (app.lastTunnelError ?: "-"))
                return@launch
            }
            state = state.copy(phase = ConnectPhase.Connecting, failureHint = null)
            val token = withContext(Dispatchers.IO) {
                runCatching { app.refreshLaunchToken(tunnel, config.remotePort) }.getOrNull()
            }
            if (attempt != connectAttempt) {
                DiagLog.i(TAG, "startConnect: 第 " + attempt + " 次尝试在取 token 期间被取消/取代，丢弃开屏")
                return@launch
            }
            if (app.liveTunnel()?.localBaseUrl != tunnel.localBaseUrl) {
                DiagLog.i(TAG, "startConnect: 隧道已变化，丢弃迟到的成功收尾")
                return@launch
            }
            DiagLog.i(TAG, "startConnect: 连接成功 base=" + tunnel.localBaseUrl + " token=" + if (token != null) "已获取" else "未获取（原生页会刷新）")
            finishConnected(config, tunnel.localBaseUrl!!)
        }
    }

    private fun handleAutoRetryConnected(cfg: SshConfig, base: String) {
        val tunnel = app.liveTunnel() ?: app.sshTunnel?.takeIf { it.localBaseUrl == base } ?: return
        val attempt = ++connectAttempt
        stopRetryTicker()
        retryNextAtMs = 0L
        state = state.copy(
            phase = ConnectPhase.Connecting,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
        )
        scope.launch {
            val token = withContext(Dispatchers.IO) {
                runCatching { app.refreshLaunchToken(tunnel, cfg.remotePort) }.getOrNull()
            }
            if (attempt != connectAttempt) return@launch
            if (app.liveTunnel()?.localBaseUrl != base) {
                DiagLog.i(TAG, "autoRetry: 隧道已变化（base=" + base + "），丢弃迟到的成功收尾")
                return@launch
            }
            DiagLog.i(TAG, "autoRetry: 重试成功 base=" + base + " token=" + if (token != null) "已获取" else "未获取（原生页会刷新）")
            finishConnected(cfg, base)
        }
    }

    /** 手动连接、自动恢复、自动重试成功共用收尾：更新主机健康、收起表单、开工作台。 */
    private fun finishConnected(config: SshConfig, base: String) {
        recordHostHealth(config.id.ifBlank { state.activeHostId }, ok = true)
        probeJob?.cancel()
        stopRetryTicker()
        retryNextAtMs = 0L
        val hosts = SshHosts.list(prefs)
        val activeId = SshHosts.activeId(prefs).ifBlank { config.id }
        val active = hosts.firstOrNull { it.id == activeId } ?: config
        state = state.copy(
            phase = ConnectPhase.Connected,
            hosts = hosts,
            activeHostId = active.id,
            form = active.toConnectForm(),
            formErrors = ConnectFormErrors(),
            editingNewHost = false,
            formExpanded = false,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
            hostPickerOpen = false,
            preferencesOpen = false,
            hostProbes = emptyMap(),
        )
        DiagLog.i(TAG, "finishConnected: 打开原生界面 base=" + base + "（token 未取到时由原生页自动刷新）")
        openWorkspace()
    }

    // ── 表单 / 主机管理 ───────────────────────────────────────────

    private fun changeForm(next: ConnectForm) {
        if (!canManageHosts(state.phase)) return
        stopRetryForEditing()
        state = state.copy(form = next, formErrors = ConnectFormErrors())
    }

    private fun toggleForm() {
        if (!canManageHosts(state.phase) || state.editingNewHost) return
        if (state.formExpanded) {
            state = state.copy(
                formExpanded = false,
                form = state.currentHost?.toConnectForm() ?: state.form,
                formErrors = ConnectFormErrors(),
            )
        } else {
            stopRetryForEditing()
            state = state.copy(
                formExpanded = true,
                form = state.currentHost?.toConnectForm() ?: state.form,
                formErrors = ConnectFormErrors(),
            )
        }
    }

    /**
     * 保存表单（表单「保存」按钮 / 连接前的自动落盘）。
     * 新电脑新建并设为当前；当前电脑按 id 就地更新；当前连接或重试的是旧参数时先断开/停止旧序列。
     * collapse=true 时收起表单并提示已保存；连接前自动保存不提示、不收起。
     */
    private fun persistForm(collapse: Boolean, announce: Boolean): SshConfig? {
        val previousActive = state.currentHost
        val id = if (state.editingNewHost) "" else previousActive?.id.orEmpty()
        val candidate = state.form.toSshConfig(id)
        val previousForMerge = if (id.isBlank()) null else SshHosts.list(prefs).firstOrNull { it.id == id } ?: previousActive
        val merged = mergeConnectCredentials(previousForMerge, candidate)
        val saved = try {
            SshHosts.upsert(prefs, merged)
        } catch (e: Exception) {
            DiagLog.w(TAG, "persistForm: 保存失败 " + e.javaClass.simpleName + ": " + e.message)
            showNotice("保存连接信息失败", error = true)
            return null
        }
        if (saved.usesKey && !File(saved.keyPath).exists()) {
            showNotice("私钥文件不存在，请重新导入", error = true)
            return null
        }
        val previousTunnel = app.liveTunnel()
        val activeChangedOrEdited = previousActive == null || previousActive.id != saved.id ||
            previousActive.fingerprint() != saved.fingerprint()
        val hasRetry = app.currentRetryState().attempt > 0
        if (previousTunnel != null && activeChangedOrEdited) {
            DiagLog.i(TAG, "persistForm: 连接信息变化，断开旧隧道（旧=" + previousActive?.label + " 新=" + saved.label + "）")
            invalidateAttempt()
            stopRetryTicker()
            retryNextAtMs = 0L
            app.closeTunnel()
            state = state.copy(phase = ConnectPhase.Idle, retryAttempt = 0, retrySecondsLeft = 0, retryDialing = false, failureHint = null)
        } else if (hasRetry && activeChangedOrEdited) {
            // 正在自动重试旧配置：参数变了先停旧序列，避免重试拨通用旧主机覆盖新配置。
            DiagLog.i(TAG, "persistForm: 参数变化，停止旧配置的自动重试")
            invalidateAttempt()
            stopRetryTicker()
            retryNextAtMs = 0L
            app.closeTunnel()
            state = state.copy(phase = ConnectPhase.Failed, retryAttempt = 0, retrySecondsLeft = 0, retryDialing = false)
        }
        val hosts = SshHosts.list(prefs)
        state = state.copy(
            hosts = hosts,
            activeHostId = saved.id,
            form = saved.toConnectForm(),
            formErrors = ConnectFormErrors(),
            editingNewHost = false,
            formExpanded = if (collapse) false else state.formExpanded,
            hostPickerOpen = false,
            hostProbes = emptyMap(),
        )
        if (announce) showNotice("连接信息已保存")
        return saved
    }

    private fun saveForm() {
        if (!canManageHosts(state.phase)) return
        val errors = validateConnectForm(state.form)
        if (errors.hasError) {
            state = state.copy(formErrors = errors, formExpanded = true)
            showNotice("请修正标红的连接信息", error = true)
            return
        }
        persistForm(collapse = true, announce = true)
    }

    private fun startAddHost() {
        if (!canManageHosts(state.phase)) return
        closeHostPicker()
        stopRetryForEditing()
        state = state.copy(
            editingNewHost = true,
            form = ConnectForm.blank(),
            formErrors = ConnectFormErrors(),
            formExpanded = true,
        )
    }

    private fun cancelNewHost() {
        if (!canManageHosts(state.phase) || !state.editingNewHost) return
        val active = state.currentHost
        if (active == null) return
        state = state.copy(
            editingNewHost = false,
            form = active.toConnectForm(),
            formErrors = ConnectFormErrors(),
            formExpanded = !isHostReady(active),
        )
    }

    private fun openHostPicker() {
        if (!canManageHosts(state.phase)) {
            showNotice("正在连接，稍后再切换电脑", error = true)
            return
        }
        val hosts = SshHosts.list(prefs)
        state = state.copy(
            hostPickerOpen = true,
            hosts = hosts,
            activeHostId = SshHosts.activeId(prefs),
            hostHealth = loadHealth(),
            preferencesOpen = false,
            hostProbes = hosts.associate { it.id to HostProbe.Checking },
        )
        startProbes(hosts)
    }

    private fun closeHostPicker() {
        probeJob?.cancel()
        probeJob = null
        state = state.copy(hostPickerOpen = false, hostProbes = emptyMap())
    }

    private fun selectHost(id: String) {
        if (!canManageHosts(state.phase)) return
        val picked = SshHosts.list(prefs).firstOrNull { it.id == id } ?: return
        probeJob?.cancel()
        probeJob = null
        if (picked.id == state.activeHostId && !state.editingNewHost) {
            state = state.copy(hostPickerOpen = false, hostProbes = emptyMap())
            return
        }
        if (picked.id == state.activeHostId && state.editingNewHost) {
            // 从「添加电脑」返回当前电脑：只取消新表单，不动现有连接。
            val active = state.currentHost
            state = state.copy(
                hostPickerOpen = false,
                hostProbes = emptyMap(),
                editingNewHost = false,
                form = active?.toConnectForm() ?: ConnectForm.blank(),
                formErrors = ConnectFormErrors(),
                formExpanded = active?.let { !isHostReady(it) } ?: true,
            )
            return
        }
        val hadConnection = app.liveTunnel() != null || app.currentRetryState().attempt > 0 || state.phase != ConnectPhase.Idle
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        SshHosts.setActive(prefs, picked.id)
        val ready = isHostReady(picked)
        state = state.copy(
            phase = ConnectPhase.Idle,
            hosts = SshHosts.list(prefs),
            activeHostId = picked.id,
            form = picked.toConnectForm(),
            formErrors = ConnectFormErrors(),
            editingNewHost = false,
            formExpanded = !ready,
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
            hostPickerOpen = false,
            hostProbes = emptyMap(),
        )
        showNotice(
            "已切换到「" + picked.label + "」" + if (hadConnection) "，点击连接电脑继续" else if (!ready) "，请补全连接信息" else "",
        )
    }

    private fun requestDeleteHost() {
        if (!canManageHosts(state.phase) || state.editingNewHost) return
        val current = state.currentHost ?: return
        state = state.copy(pendingDeleteHost = current)
    }

    private fun confirmDeleteHost() {
        val target = state.pendingDeleteHost ?: return
        if (!canManageHosts(state.phase)) {
            state = state.copy(pendingDeleteHost = null)
            return
        }
        invalidateAttempt()
        stopRetryTicker()
        retryNextAtMs = 0L
        app.closeTunnel()
        SshHosts.remove(prefs, target.id)
        val hosts = SshHosts.list(prefs)
        val activeId = SshHosts.activeId(prefs)
        val active = hosts.firstOrNull { it.id == activeId }
        state = state.copy(
            phase = ConnectPhase.Idle,
            hosts = hosts,
            activeHostId = activeId,
            form = active?.toConnectForm() ?: ConnectForm.blank(),
            formErrors = ConnectFormErrors(),
            editingNewHost = active == null,
            formExpanded = active == null || !isHostReady(active),
            retryAttempt = 0,
            retrySecondsLeft = 0,
            retryDialing = false,
            failureHint = null,
            pendingDeleteHost = null,
            hostPickerOpen = false,
            hostProbes = emptyMap(),
        )
        showNotice("已删除「" + target.label + "」")
    }

    // ── 偏好 / 诊断 / 重置信任 ─────────────────────────────────────

    private fun openPreferences() {
        state = state.copy(
            preferencesOpen = true,
            autoConnect = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true),
            notifyTurn = app.turnNotifyEnabled(),
        )
    }

    private fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, enabled).remove(LEGACY_URL_KEY).apply()
        state = state.copy(autoConnect = enabled)
        showNotice(if (enabled) "已开启启动时自动连接" else "已关闭启动时自动连接")
    }

    private fun requestResetTrust() {
        state = state.copy(preferencesOpen = false, pendingResetTrust = true)
    }

    private fun confirmResetTrust() {
        val file = File(activity.filesDir, ".ssh/known_hosts")
        val existed = file.exists()
        val ok = !existed || runCatching { file.delete() }.getOrDefault(false)
        DiagLog.i(TAG, "重置 known_hosts: path=" + file.absolutePath + " existed=" + existed + " ok=" + ok)
        state = state.copy(pendingResetTrust = false)
        showNotice(
            if (ok) "已清除信任记录，下次连接会重新确认这台电脑" else "清除失败：" + file.absolutePath,
            error = !ok,
        )
    }

    private fun openDiagnostics() {
        state = state.copy(diagnosticsOpen = true, diagnosticsLoading = true, diagnosticsText = null)
        diagJob?.cancel()
        diagJob = scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { buildDiagnostics() }.getOrElse {
                    "（收集失败：" + it.javaClass.simpleName + ": " + it.message + "）"
                }
            }
            state = state.copy(diagnosticsText = text, diagnosticsLoading = false)
        }
    }

    private fun closeDiagnostics() {
        diagJob?.cancel()
        state = state.copy(diagnosticsOpen = false, diagnosticsLoading = false)
    }

    // ── 自动重试 / 隧道观察 ───────────────────────────────────────

    private fun applyRetryState(attempt: Int, nextAtMs: Long, lastError: String?) {
        retryNextAtMs = nextAtMs
        if (attempt <= 0) {
            stopRetryTicker()
            val phase = if (state.phase == ConnectPhase.Retrying) ConnectPhase.Failed else state.phase
            // Rust 耗尽/停止时会带最后错误；失败态也要据此刷新提示，而不是停在旧文案。
            val hint = if (lastError != null) {
                connectFailureHint(lastError ?: app.lastTunnelError, state.form.usesKey)
            } else {
                state.failureHint
            }
            state = state.copy(
                phase = phase,
                retryAttempt = 0,
                retrySecondsLeft = 0,
                retryDialing = false,
                failureHint = hint,
            )
            return
        }
        val hint = connectFailureHint(lastError ?: app.lastTunnelError, state.form.usesKey)
        val phase = when (state.phase) {
            ConnectPhase.Connected, ConnectPhase.Reconnecting -> state.phase
            ConnectPhase.Connecting -> ConnectPhase.Retrying
            else -> ConnectPhase.Retrying
        }
        state = state.copy(
            phase = phase,
            retryAttempt = attempt,
            retrySecondsLeft = secondsLeft(nextAtMs),
            retryDialing = nextAtMs <= 0L,
            failureHint = if (phase == ConnectPhase.Connected || phase == ConnectPhase.Reconnecting) state.failureHint else hint,
        )
        startRetryTicker()
    }

    private fun startRetryTicker() {
        retryTicker?.cancel()
        retryTicker = scope.launch {
            while (isActive) {
                if (state.retryAttempt <= 0) break
                val nextAt = retryNextAtMs
                val seconds = if (nextAt > 0L) {
                    ((nextAt - SystemClock.elapsedRealtime() + 999L) / 1000L).coerceAtLeast(0L).toInt()
                } else 0
                val dialing = nextAt <= 0L
                if (seconds != state.retrySecondsLeft || dialing != state.retryDialing) {
                    state = state.copy(retrySecondsLeft = seconds, retryDialing = dialing)
                }
                delay(250L)
            }
        }
    }

    private fun stopRetryTicker() {
        retryTicker?.cancel()
        retryTicker = null
    }

    private fun handleTunnelAliveChanged(alive: Boolean) {
        if (alive) {
            if (state.phase == ConnectPhase.Reconnecting) {
                state = state.copy(phase = ConnectPhase.Connected, failureHint = null)
                showNotice("已恢复连接")
            }
        } else if (state.phase == ConnectPhase.Connected) {
            state = state.copy(phase = ConnectPhase.Reconnecting)
            showNotice("连接已断开，正在尝试自动恢复", error = true)
        }
    }

    private fun handleTunnelBaseChanged(base: String) {
        DiagLog.i(TAG, "隧道基址更新：" + base)
        syncTunnel()
    }

    private fun syncTunnel() {
        val alive = app.liveTunnel() != null
        when {
            alive && state.phase == ConnectPhase.Reconnecting -> {
                state = state.copy(phase = ConnectPhase.Connected, failureHint = null)
                showNotice("已恢复连接")
            }
            !alive && state.phase == ConnectPhase.Connected -> {
                state = state.copy(phase = ConnectPhase.Reconnecting)
                showNotice("连接已断开，正在尝试自动恢复", error = true)
            }
        }
    }

    // ── 主机探针 / 健康记录 ───────────────────────────────────────

    private fun startProbes(hosts: List<SshConfig>) {
        probeJob?.cancel()
        probeJob = scope.launch {
            hosts.forEach { host ->
                launch {
                    val ms = withContext(Dispatchers.IO) { tcpProbe(host.host, host.port) }
                    if (!state.hostPickerOpen) return@launch
                    val probe = if (ms != null) HostProbe.Reachable(ms) else HostProbe.Unreachable
                    state = state.copy(hostProbes = state.hostProbes + (host.id to probe))
                    val current = loadHealth()
                    val next = if (ms != null) HostHealth.noteOk(current, host.id, System.currentTimeMillis())
                    else HostHealth.noteFail(current, host.id, HostHealth.DEFAULT_ERROR)
                    prefs.edit().putString(HostHealth.PREF_KEY, HostHealth.encode(next)).apply()
                    state = state.copy(hostHealth = next)
                }
            }
        }
    }

    private fun tcpProbe(host: String, port: Int): Long? {
        if (host.isBlank()) return null
        val started = SystemClock.elapsedRealtime()
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host.trim(), port.coerceIn(1, 65535)), PROBE_TIMEOUT_MS)
            }
            SystemClock.elapsedRealtime() - started
        }.getOrNull()
    }

    private fun loadHealth(): Map<String, HostHealth.Record> =
        HostHealth.parse(prefs.getString(HostHealth.PREF_KEY, null))

    private fun recordHostHealth(id: String, ok: Boolean) {
        if (id.isBlank()) return
        val current = loadHealth()
        val next = if (ok) HostHealth.noteOk(current, id, System.currentTimeMillis())
        else HostHealth.noteFail(current, id, "连接失败")
        prefs.edit().putString(HostHealth.PREF_KEY, HostHealth.encode(next)).apply()
        state = state.copy(hostHealth = next)
    }

    // ── 小工具 ───────────────────────────────────────────────────

    private fun showNotice(message: String, error: Boolean = false) {
        noticeJob?.cancel()
        state = state.copy(notice = message, noticeIsError = error)
        noticeJob = scope.launch {
            delay(NOTICE_MS)
            if (state.notice == message) state = state.copy(notice = null, noticeIsError = false)
        }
    }

    private fun invalidateAttempt() {
        connectAttempt++
    }

    private fun secondsLeft(nextAtMs: Long): Int =
        if (nextAtMs <= 0L) 0 else ((nextAtMs - SystemClock.elapsedRealtime() + 999L) / 1000L).coerceAtLeast(0L).toInt()

    private fun readVersion(): String = try {
        "v" + activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    } catch (_: Exception) {
        "v?"
    }

    /** Activity 返回键：先关弹层/收起表单；都不处理时返回 false（Activity 退到后台并保留隧道）。 */
    fun onBackPressed(): Boolean {
        when {
            state.diagnosticsOpen -> { closeDiagnostics(); return true }
            state.preferencesOpen -> { state = state.copy(preferencesOpen = false); return true }
            state.hostPickerOpen -> { closeHostPicker(); return true }
            state.pendingResetTrust -> { state = state.copy(pendingResetTrust = false); return true }
            state.pendingDeleteHost != null -> { state = state.copy(pendingDeleteHost = null); return true }
            state.editingNewHost && state.hosts.isNotEmpty() -> {
                if (!canManageHosts(state.phase)) return false
                cancelNewHost()
                return true
            }
            state.formExpanded && !state.editingNewHost && canManageHosts(state.phase) -> {
                toggleForm()
                return true
            }
        }
        return false
    }

    private companion object {
        const val TAG = "DshHandheld"
        const val NOTICE_MS = 5000L
        const val PROBE_TIMEOUT_MS = 900
        const val LEGACY_URL_KEY = "url"
    }
}
