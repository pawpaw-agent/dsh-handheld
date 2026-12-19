package com.dshhandheld.app

import java.io.File

/** 连接页状态机：与旧版「相位 + failed 布尔 + tunneled/connecting 事实」分离的模型，单一状态、单一入口。 */
internal enum class ConnectPhase { Idle, Connecting, Retrying, Failed, Reconnecting, Connected }

internal enum class ConnectPrimaryAction { Connect, CancelConnect, OpenWorkspace }

internal enum class ConnectSecondaryAction { None, Disconnect, StopRetry }

/** 连接表单（连接信息卡 / 添加电脑共用）。端口用字符串保留非法输入，校验时给出就地错误。 */
internal data class ConnectForm(
    val name: String = "",
    val host: String = "",
    val sshPort: String = SshConfig.DEFAULT_SSH_PORT.toString(),
    val user: String = "",
    val remoteHost: String = SshConfig.DEFAULT_REMOTE_HOST,
    val workspacePort: String = SshConfig.DEFAULT_REMOTE_PORT.toString(),
    val authType: String = SshConfig.AUTH_PASSWORD,
    val password: String = "",
    val keyPath: String = "",
    val keyPass: String = "",
) {
    val usesKey: Boolean get() = authType == SshConfig.AUTH_KEY

    companion object {
        fun blank(): ConnectForm = ConnectForm()
    }
}

internal data class ConnectFormErrors(
    val name: String? = null,
    val host: String? = null,
    val sshPort: String? = null,
    val user: String? = null,
    val password: String? = null,
    val keyPath: String? = null,
    val workspacePort: String? = null,
) {
    val hasError: Boolean
        get() = name != null || host != null || sshPort != null || user != null ||
            password != null || keyPath != null || workspacePort != null
}

internal fun SshConfig.toConnectForm(): ConnectForm = ConnectForm(
    name = name,
    host = host,
    sshPort = port.toString(),
    user = user,
    remoteHost = remoteHost.ifBlank { SshConfig.DEFAULT_REMOTE_HOST },
    workspacePort = remotePort.toString(),
    authType = authType,
    password = password,
    keyPath = keyPath,
    keyPass = keyPass,
)

/**
 * 校验表单。私钥是否存在由 [keyFileExists] 注入，纯 JVM 单测可控制。
 * 返回空 errors = 可连接。
 */
internal fun validateConnectForm(
    form: ConnectForm,
    keyFileExists: (String) -> Boolean = { File(it).exists() },
): ConnectFormErrors {
    val host = form.host.trim()
    val user = form.user.trim()
    val sshPort = form.sshPort.trim().toIntOrNull()
    val workspacePort = form.workspacePort.trim().toIntOrNull()
    return ConnectFormErrors(
        name = if (form.name.trim().length > 40) "电脑名称最多 40 个字符" else null,
        host = when {
            host.isEmpty() -> "请填写电脑地址"
            host.any { it.isWhitespace() } -> "电脑地址不能包含空格"
            host.contains("://") -> "电脑地址只填 IP 或域名，不要带 http://"
            else -> null
        },
        sshPort = if (sshPort == null || sshPort !in 1..65535) "SSH 端口需为 1–65535" else null,
        user = if (user.isEmpty()) "请填写登录账号" else null,
        password = if (!form.usesKey && form.password.isEmpty()) "请填写电脑登录密码" else null,
        keyPath = when {
            !form.usesKey -> null
            form.keyPath.trim().isEmpty() -> "请导入私钥文件"
            !keyFileExists(form.keyPath.trim()) -> "私钥文件不存在，请重新导入"
            else -> null
        },
        workspacePort = if (workspacePort == null || workspacePort !in 1..65535) "工作台端口需为 1–65535" else null,
    )
}

internal fun ConnectForm.toSshConfig(id: String = ""): SshConfig = SshConfig(
    id = id,
    name = name.trim(),
    host = host.trim(),
    port = sshPort.trim().toIntOrNull() ?: SshConfig.DEFAULT_SSH_PORT,
    user = user.trim(),
    remoteHost = remoteHost.trim().ifBlank { SshConfig.DEFAULT_REMOTE_HOST },
    remotePort = workspacePort.trim().toIntOrNull() ?: SshConfig.DEFAULT_REMOTE_PORT,
    authType = if (usesKey) SshConfig.AUTH_KEY else SshConfig.AUTH_PASSWORD,
    password = password,
    keyPath = keyPath.trim(),
    keyPass = keyPass,
)

/** 两种登录方式来回切换时，保留另一方的已存凭据（与旧版 persistSshConfig 的合并规则一致）。 */
internal fun mergeConnectCredentials(previous: SshConfig?, next: SshConfig): SshConfig = if (next.usesKey) {
    next.copy(password = previous?.password.orEmpty())
} else {
    next.copy(keyPath = previous?.keyPath.orEmpty(), keyPass = previous?.keyPass.orEmpty())
}

/** 保存的配置是否可直接拨号：地址/账号齐全，认证材料齐全且私钥文件还在。 */
internal fun isHostReady(config: SshConfig): Boolean {
    if (config.host.isBlank() || config.user.isBlank()) return false
    if (config.port !in 1..65535 || config.remotePort !in 1..65535) return false
    return if (config.usesKey) config.keyPath.isNotBlank() && File(config.keyPath).exists()
    else config.password.isNotEmpty()
}

internal fun hostAddressText(host: SshConfig): String {
    if (host.host.isBlank()) return "（地址未填）"
    val who = if (host.user.isBlank()) "" else host.user + "@"
    return who + host.host + ":" + host.port
}

/** 有自定义名称时「名称 · user@host:port」，否则只报地址（避免 xsj@pc · xsj@pc:22 这种重复）。 */
internal fun hostDisplayWithAddress(host: SshConfig): String =
    if (host.name.isNotBlank()) host.label + " · " + hostAddressText(host) else hostAddressText(host)

internal fun formAddressText(form: ConnectForm): String {
    if (form.host.isBlank()) return "还没有填写电脑地址"
    val who = if (form.user.isBlank()) "" else form.user.trim() + "@"
    val port = form.sshPort.trim().ifBlank { SshConfig.DEFAULT_SSH_PORT.toString() }
    return who + form.host.trim() + ":" + port
}

/** 折叠时的一行摘要：user@host[:port] · 密码/私钥（默认端口不显示）。 */
internal fun formSummary(form: ConnectForm): String {
    val who = listOf(form.user.trim(), form.host.trim()).filter { it.isNotEmpty() }.joinToString("@")
    val port = form.sshPort.trim()
    val address = when {
        who.isEmpty() -> "还没有填写连接信息"
        port.isNotEmpty() && port != SshConfig.DEFAULT_SSH_PORT.toString() -> who + ":" + port
        else -> who
    }
    val auth = if (form.usesKey) "私钥" else "密码"
    return address + " · " + auth
}

internal fun selectedHost(state: ConnectUiState): SshConfig? =
    state.hosts.firstOrNull { it.id == state.activeHostId }

internal fun retryCountdownText(attempt: Int, secondsLeft: Int, dialing: Boolean): String? {
    if (attempt <= 0) return null
    return when {
        dialing -> "第 " + attempt + " 次重试，正在拨号…"
        secondsLeft > 0 -> "第 " + attempt + " 次重试，" + secondsLeft + " 秒后自动重试"
        else -> "第 " + attempt + " 次重试即将开始…"
    }
}

internal fun connectFailureHint(lastError: String?, usesKey: Boolean): String =
    TunnelFailureHints.hint(lastError) ?: if (usesKey) {
        "连不上这台电脑，请检查地址、账号和私钥"
    } else {
        "连不上这台电脑，请检查地址、账号和密码"
    }

internal fun primaryActionOf(phase: ConnectPhase, formEditing: Boolean): ConnectPrimaryAction = when {
    phase == ConnectPhase.Connecting -> ConnectPrimaryAction.CancelConnect
    phase == ConnectPhase.Connected && !formEditing -> ConnectPrimaryAction.OpenWorkspace
    else -> ConnectPrimaryAction.Connect
}

internal fun primaryLabelOf(phase: ConnectPhase, formEditing: Boolean): String = when (primaryActionOf(phase, formEditing)) {
    ConnectPrimaryAction.CancelConnect -> "取消连接"
    ConnectPrimaryAction.OpenWorkspace -> "打开工作台"
    ConnectPrimaryAction.Connect -> when {
        phase == ConnectPhase.Connected -> "保存并连接"
        phase == ConnectPhase.Retrying || phase == ConnectPhase.Failed || phase == ConnectPhase.Reconnecting -> "重新连接"
        else -> "连接电脑"
    }
}

internal fun secondaryActionOf(phase: ConnectPhase): ConnectSecondaryAction = when (phase) {
    ConnectPhase.Connected, ConnectPhase.Reconnecting -> ConnectSecondaryAction.Disconnect
    ConnectPhase.Retrying -> ConnectSecondaryAction.StopRetry
    else -> ConnectSecondaryAction.None
}

internal fun canManageHosts(phase: ConnectPhase): Boolean = phase != ConnectPhase.Connecting

internal fun secondaryLabelOf(action: ConnectSecondaryAction): String? = when (action) {
    ConnectSecondaryAction.Disconnect -> "断开连接"
    ConnectSecondaryAction.StopRetry -> "停止自动重试"
    ConnectSecondaryAction.None -> null
}

internal fun retryTitle(phase: ConnectPhase): String = when (phase) {
    ConnectPhase.Idle -> "准备连接"
    ConnectPhase.Connecting -> "正在连接…"
    ConnectPhase.Retrying, ConnectPhase.Failed -> "连不上这台电脑"
    ConnectPhase.Reconnecting -> "连接已断开"
    ConnectPhase.Connected -> "已连上电脑"
}

/**
 * 连接页唯一状态。控制器的所有动作只通过 copy 改这个对象；UI 只读它并调用 ConnectActions。
 * 与旧版散布在 Activity 的 connectPhase/connectFailed/hostSwitcher 状态相比：表单、主机、主机弹层、
 * 偏好、诊断、重试倒计时都在这一个事实来源里，测试/截图可以直接构造任意状态。
 */
internal data class ConnectUiState(
    val phase: ConnectPhase = ConnectPhase.Idle,
    val form: ConnectForm = ConnectForm.blank(),
    val formErrors: ConnectFormErrors = ConnectFormErrors(),
    val editingNewHost: Boolean = true,
    val formExpanded: Boolean = true,
    val hosts: List<SshConfig> = emptyList(),
    val activeHostId: String = "",
    val retryAttempt: Int = 0,
    val retrySecondsLeft: Int = 0,
    val retryDialing: Boolean = false,
    val failureHint: String? = null,
    val notice: String? = null,
    val noticeIsError: Boolean = false,
    val hostPickerOpen: Boolean = false,
    val preferencesOpen: Boolean = false,
    val diagnosticsOpen: Boolean = false,
    val diagnosticsText: String? = null,
    val diagnosticsLoading: Boolean = false,
    val pendingDeleteHost: SshConfig? = null,
    val pendingResetTrust: Boolean = false,
    val hostProbes: Map<String, HostProbe> = emptyMap(),
    val hostHealth: Map<String, HostHealth.Record> = emptyMap(),
    val autoConnect: Boolean = true,
    val notifyTurn: Boolean = false,
    val versionName: String = "",
) {
    val formEditing: Boolean get() = editingNewHost || formExpanded
    val currentHost: SshConfig? get() = selectedHost(this)
    val primaryAction: ConnectPrimaryAction get() = primaryActionOf(phase, formEditing)
    val primaryLabel: String get() = primaryLabelOf(phase, formEditing)
    val secondaryAction: ConnectSecondaryAction get() = secondaryActionOf(phase)
    val secondaryLabel: String? get() = secondaryLabelOf(secondaryAction)
    val canManageHosts: Boolean get() = canManageHosts(phase)
}

internal sealed interface HostProbe {
    data object Checking : HostProbe
    data class Reachable(val ms: Long) : HostProbe
    data object Unreachable : HostProbe
}

internal fun hostProbeText(probe: HostProbe?, active: Boolean, connected: Boolean): String = when {
    active && connected -> "当前"
    probe is HostProbe.Reachable -> probe.ms.toString() + " ms"
    probe is HostProbe.Unreachable -> "不通"
    probe is HostProbe.Checking -> "检测中…"
    active -> "当前"
    else -> "…"
}
