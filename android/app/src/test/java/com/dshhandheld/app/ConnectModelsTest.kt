package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 连接页重新设计的纯逻辑：表单校验/转换、主机就绪判断、主次动作、重试文案、主机探针文案。 */
class ConnectModelsTest {
    private val validPasswordForm = ConnectForm(
        name = "书房电脑",
        host = "192.168.1.10",
        sshPort = "22",
        user = "xsj",
        workspacePort = "3080",
        authType = SshConfig.AUTH_PASSWORD,
        password = "secret",
    )

    @Test
    fun validPasswordAndKeyFormsHaveNoErrors() {
        assertFalse(validateConnectForm(validPasswordForm).hasError)
        val keyForm = validPasswordForm.copy(authType = SshConfig.AUTH_KEY, password = "", keyPath = "/tmp/key", keyPass = "pp")
        assertFalse(validateConnectForm(keyForm, keyFileExists = { true }).hasError)
    }

    @Test
    fun requiredFieldsReportInlineErrors() {
        val errors = validateConnectForm(ConnectForm(), keyFileExists = { false })
        assertEquals("请填写电脑地址", errors.host)
        assertEquals("请填写登录账号", errors.user)
        assertEquals("请填写电脑登录密码", errors.password)
        assertNull(errors.keyPath)
        assertNull(errors.sshPort)
        val keyErrors = validateConnectForm(ConnectForm(authType = SshConfig.AUTH_KEY))
        assertEquals("请导入私钥文件", keyErrors.keyPath)
        assertNull(keyErrors.password)
    }

    @Test
    fun hostAddressAndPortsAreValidated() {
        assertEquals("电脑地址不能包含空格", validateConnectForm(validPasswordForm.copy(host = "192.168.1.10 x")).host)
        assertEquals("电脑地址只填 IP 或域名，不要带 http://", validateConnectForm(validPasswordForm.copy(host = "http://pc")).host)
        assertEquals("SSH 端口需为 1–65535", validateConnectForm(validPasswordForm.copy(sshPort = "70000")).sshPort)
        assertEquals("SSH 端口需为 1–65535", validateConnectForm(validPasswordForm.copy(sshPort = "")).sshPort)
        assertEquals("工作台端口需为 1–65535", validateConnectForm(validPasswordForm.copy(workspacePort = "abc")).workspacePort)
        assertEquals("电脑名称最多 40 个字符", validateConnectForm(validPasswordForm.copy(name = "x".repeat(41))).name)
    }

    @Test
    fun missingKeyFileIsReportedSeparately() {
        val form = validPasswordForm.copy(authType = SshConfig.AUTH_KEY, password = "", keyPath = "/tmp/not-there")
        assertEquals("私钥文件不存在，请重新导入", validateConnectForm(form, keyFileExists = { false }).keyPath)
        assertNull(validateConnectForm(form, keyFileExists = { true }).keyPath)
    }

    @Test
    fun formAndConfigRoundTrip() {
        val config = validPasswordForm.toSshConfig("host-1")
        assertEquals("host-1", config.id)
        assertEquals("书房电脑", config.name)
        assertEquals("192.168.1.10", config.host)
        assertEquals(22, config.port)
        assertEquals("xsj", config.user)
        assertEquals(SshConfig.DEFAULT_REMOTE_HOST, config.remoteHost)
        assertEquals(3080, config.remotePort)
        assertEquals(SshConfig.AUTH_PASSWORD, config.authType)
        assertEquals("secret", config.password)
        val keyForm = validPasswordForm.copy(
            authType = SshConfig.AUTH_KEY,
            password = "",
            keyPath = "/tmp/k",
            keyPass = "pass",
            sshPort = "2222",
            workspacePort = "4080",
        )
        val keyConfig = keyForm.toSshConfig("h2")
        assertEquals(SshConfig.AUTH_KEY, keyConfig.authType)
        assertEquals(2222, keyConfig.port)
        assertEquals(4080, keyConfig.remotePort)
        assertEquals("pass", keyConfig.keyPass)
        assertEquals(keyForm, keyConfig.toConnectForm())
        assertEquals(validPasswordForm, config.toConnectForm())
    }

    @Test
    fun mergingPreservesTheOtherAuthCredential() {
        val previous = SshConfig(
            id = "h", host = "pc", user = "u", password = "pw",
            keyPath = "/k", keyPass = "kp", authType = SshConfig.AUTH_PASSWORD,
        )
        val nextKey = SshConfig(id = "h", host = "pc", user = "u", authType = SshConfig.AUTH_KEY, keyPath = "/k2", keyPass = "kp2")
        val mergedKey = mergeConnectCredentials(previous, nextKey)
        assertEquals("pw", mergedKey.password)
        assertEquals("/k2", mergedKey.keyPath)
        val nextPassword = SshConfig(id = "h", host = "pc", user = "u", authType = SshConfig.AUTH_PASSWORD, password = "new")
        val mergedPassword = mergeConnectCredentials(previous, nextPassword)
        assertEquals("new", mergedPassword.password)
        assertEquals("/k", mergedPassword.keyPath)
        assertEquals("kp", mergedPassword.keyPass)
    }

    @Test
    fun hostIsReadyOnlyWithCompleteValidCredentials() {
        val config = validPasswordForm.toSshConfig("h")
        assertTrue(isHostReady(config))
        assertFalse(isHostReady(config.copy(password = "")))
        assertFalse(isHostReady(config.copy(host = "")))
        assertFalse(isHostReady(config.copy(port = 0)))
        val keyFile = File.createTempFile("dsh-key", ".pem").apply { writeText("k") }
        try {
            val keyConfig = config.copy(authType = SshConfig.AUTH_KEY, password = "", keyPath = keyFile.absolutePath)
            assertTrue(isHostReady(keyConfig))
            assertFalse(isHostReady(keyConfig.copy(keyPath = keyFile.absolutePath + ".missing")))
            assertFalse(isHostReady(keyConfig.copy(keyPath = "")))
        } finally {
            keyFile.delete()
        }
    }

    @Test
    fun addressAndSummaryFormatting() {
        val host = SshConfig(id = "h", name = "洗漱台", host = "192.168.1.10", user = "xsj")
        assertEquals("xsj@192.168.1.10:22", hostAddressText(host))
        assertEquals("（地址未填）", hostAddressText(SshConfig()))
        assertEquals("洗漱台 · xsj@192.168.1.10:22", hostDisplayWithAddress(host))
        assertEquals("xsj@192.168.1.10:22", hostDisplayWithAddress(host.copy(name = "")))
        assertEquals("xsj@192.168.1.10 · 密码", formSummary(validPasswordForm))
        assertEquals("xsj@192.168.1.10:2222 · 私钥", formSummary(validPasswordForm.copy(sshPort = "2222", authType = SshConfig.AUTH_KEY)))
        assertEquals("xsj · 密码", formSummary(validPasswordForm.copy(host = "")))
        assertEquals("还没有填写电脑地址", formAddressText(ConnectForm()))
        assertEquals("xsj@pc:22", formAddressText(validPasswordForm.copy(host = "pc")))
    }

    @Test
    fun primaryAndSecondaryActionsFollowPhaseAndFormEditing() {
        assertEquals(ConnectPrimaryAction.Connect, primaryActionOf(ConnectPhase.Idle, formEditing = false))
        assertEquals("连接电脑", primaryLabelOf(ConnectPhase.Idle, formEditing = false))
        assertEquals(ConnectPrimaryAction.CancelConnect, primaryActionOf(ConnectPhase.Connecting, formEditing = true))
        assertEquals("取消连接", primaryLabelOf(ConnectPhase.Connecting, formEditing = true))
        assertEquals(ConnectPrimaryAction.OpenWorkspace, primaryActionOf(ConnectPhase.Connected, formEditing = false))
        assertEquals("打开工作台", primaryLabelOf(ConnectPhase.Connected, formEditing = false))
        // 已连接时展开连接信息：主按钮应变成「保存并连接」，而不是打开工作台。
        assertEquals(ConnectPrimaryAction.Connect, primaryActionOf(ConnectPhase.Connected, formEditing = true))
        assertEquals("保存并连接", primaryLabelOf(ConnectPhase.Connected, formEditing = true))
        assertEquals("重新连接", primaryLabelOf(ConnectPhase.Retrying, formEditing = false))
        assertEquals("重新连接", primaryLabelOf(ConnectPhase.Failed, formEditing = false))
        assertEquals("重新连接", primaryLabelOf(ConnectPhase.Reconnecting, formEditing = false))
        assertEquals(ConnectSecondaryAction.Disconnect, secondaryActionOf(ConnectPhase.Connected))
        assertEquals(ConnectSecondaryAction.Disconnect, secondaryActionOf(ConnectPhase.Reconnecting))
        assertEquals(ConnectSecondaryAction.StopRetry, secondaryActionOf(ConnectPhase.Retrying))
        assertEquals(ConnectSecondaryAction.None, secondaryActionOf(ConnectPhase.Idle))
        assertEquals(ConnectSecondaryAction.None, secondaryActionOf(ConnectPhase.Connecting))
        assertEquals(ConnectSecondaryAction.None, secondaryActionOf(ConnectPhase.Failed))
        assertTrue(canManageHosts(ConnectPhase.Idle))
        assertTrue(canManageHosts(ConnectPhase.Connected))
        assertTrue(canManageHosts(ConnectPhase.Retrying))
        assertFalse(canManageHosts(ConnectPhase.Connecting))
    }

    @Test
    fun stateDerivesEditingAndSelectedHost() {
        val host = validPasswordForm.toSshConfig("h")
        val idle = ConnectUiState(hosts = listOf(host), activeHostId = "h", editingNewHost = false, formExpanded = false)
        assertFalse(idle.formEditing)
        assertEquals(host, idle.currentHost)
        assertEquals("连接电脑", idle.primaryLabel)
        val editing = idle.copy(formExpanded = true)
        assertTrue(editing.formEditing)
        val connected = editing.copy(phase = ConnectPhase.Connected)
        assertEquals("保存并连接", connected.primaryLabel)
        assertEquals("打开工作台", connected.copy(formExpanded = false).primaryLabel)
        val newHost = idle.copy(editingNewHost = true, formExpanded = true)
        assertTrue(newHost.formEditing)
        // 添加新电脑时 active 主机仍是原来那台，取消新表单可回到它；UI 以 editingNewHost 判断显示。
        assertEquals(host, newHost.currentHost)
    }

    @Test
    fun retryAndFailureCopy() {
        assertNull(retryCountdownText(0, 5, dialing = false))
        assertEquals("第 2 次重试，12 秒后自动重试", retryCountdownText(2, 12, dialing = false))
        assertEquals("第 2 次重试，正在拨号…", retryCountdownText(2, 0, dialing = true))
        assertEquals("第 3 次重试即将开始…", retryCountdownText(3, 0, dialing = false))
        assertTrue(connectFailureHint(null, usesKey = false).contains("地址、账号和密码"))
        assertTrue(connectFailureHint(null, usesKey = true).contains("私钥"))
        assertTrue(connectFailureHint("Permission denied (password)", usesKey = false).contains("拒绝"))
        assertEquals("准备连接", retryTitle(ConnectPhase.Idle))
        assertEquals("正在连接…", retryTitle(ConnectPhase.Connecting))
        assertEquals("连不上这台电脑", retryTitle(ConnectPhase.Retrying))
        assertEquals("连不上这台电脑", retryTitle(ConnectPhase.Failed))
        assertEquals("连接已断开", retryTitle(ConnectPhase.Reconnecting))
        assertEquals("已连上电脑", retryTitle(ConnectPhase.Connected))
    }

    @Test
    fun hostProbeTextCoversActiveAndProbeStates() {
        assertEquals("当前", hostProbeText(HostProbe.Checking, active = true, connected = true))
        assertEquals("检测中…", hostProbeText(HostProbe.Checking, active = false, connected = false))
        assertEquals("42 ms", hostProbeText(HostProbe.Reachable(42), active = false, connected = false))
        assertEquals("不通", hostProbeText(HostProbe.Unreachable, active = false, connected = false))
        assertEquals("当前", hostProbeText(null, active = true, connected = false))
        assertEquals("…", hostProbeText(null, active = false, connected = false))
    }
}
