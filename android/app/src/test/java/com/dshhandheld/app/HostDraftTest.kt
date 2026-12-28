package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostDraftTest {
    private val existing = SshConfig(
        id = "h1", name = "My PC", host = "192.168.0.133", port = 22, user = "xsj",
        remotePort = 3080, authType = SshConfig.AUTH_PASSWORD, password = "secret",
        keyPath = "/old/key", keyPass = "kp",
    )

    @Test
    fun passwordEditBlankKeepsStoredSecretAndDefaultsPorts() {
        val merged = mergeHostDraft(existing, HostDraft(id = "h1", name = "Renamed", host = " 192.168.0.133 ", user = "xsj"))
        assertEquals("h1", merged.id)
        assertEquals("Renamed", merged.name)
        assertEquals("secret", merged.password)
        assertEquals(22, merged.port)
        assertEquals(3080, merged.remotePort)
        assertEquals("127.0.0.1", merged.remoteHost)
    }

    @Test
    fun keyAuthRequiresPathAndDoesNotReuseOldPasswordAuthPassphrase() {
        val draft = HostDraft(id = "h1", host = "h", user = "u", authType = SshConfig.AUTH_KEY, keyPath = "/k")
        val merged = mergeHostDraft(existing, draft)
        assertEquals(SshConfig.AUTH_KEY, merged.authType)
        assertEquals("/k", merged.keyPath)
        assertEquals("", merged.keyPass)
        assertEquals("", merged.password)
    }

    @Test
    fun keyPassphraseIsKeptOnlyForSameKeyAuthAndSameKeyFile() {
        val keyExisting = existing.copy(authType = SshConfig.AUTH_KEY, keyPath = "/keys/id_ed25519", password = "")
        val sameFile = mergeHostDraft(keyExisting, HostDraft(id = "h1", host = "h", user = "u", authType = SshConfig.AUTH_KEY, keyPath = "/keys/id_ed25519"))
        assertEquals("kp", sameFile.keyPass)
        val blankPath = mergeHostDraft(keyExisting, HostDraft(id = "h1", host = "h", user = "u", authType = SshConfig.AUTH_KEY))
        assertEquals("/keys/id_ed25519", blankPath.keyPath)
        assertEquals("kp", blankPath.keyPass)
        val otherFile = mergeHostDraft(keyExisting, HostDraft(id = "h1", host = "h", user = "u", authType = SshConfig.AUTH_KEY, keyPath = "/keys/id_rsa"))
        assertEquals("", otherFile.keyPass)
        val withNewPass = mergeHostDraft(keyExisting, HostDraft(id = "h1", host = "h", user = "u", authType = SshConfig.AUTH_KEY, keyPath = "/keys/id_rsa", keyPass = "new-kp"))
        assertEquals("new-kp", withNewPass.keyPass)
    }

    @Test
    fun validationRejectsMissingHostUserSecretAndBadPorts() {
        fun error(d: HostDraft): String = runCatching { mergeHostDraft(null, d) }.exceptionOrNull()?.message.orEmpty()
        assertEquals("请填写电脑地址", error(HostDraft(host = "", user = "u", password = "p")))
        assertEquals("请填写登录账号", error(HostDraft(host = "h", user = "", password = "p")))
        assertEquals("请填写电脑登录密码", error(HostDraft(host = "h", user = "u", authType = SshConfig.AUTH_PASSWORD)))
        assertEquals("请选择私钥文件", error(HostDraft(host = "h", user = "u", authType = SshConfig.AUTH_KEY)))
        assertTrue(error(HostDraft(host = "h", user = "u", password = "p", port = "x")).contains("SSH 端口"))
        assertTrue(error(HostDraft(host = "h", user = "u", password = "p", remotePort = "70000")).contains("工作台端口"))
    }

    @Test
    fun jsonDraftParsesAllFieldsAndTrims() {
        val d = HostDraft.fromJson(JSONObject("""{"id":" h1 ","name":" My PC ","host":" 1.2.3.4 ","port":"2222","user":" me ","remoteHost":" 127.0.0.1 ","remotePort":"3080","authType":"key","keyPath":" /tmp/key ","keyPass":" pass "}"""))
        assertEquals("h1", d.id)
        assertEquals("1.2.3.4", d.host)
        assertEquals("2222", d.port)
        assertEquals(SshConfig.AUTH_KEY, d.authType)
        assertEquals("/tmp/key", d.keyPath)
        val merged = mergeHostDraft(null, d)
        assertEquals(2222, merged.port)
        assertEquals(" pass ", merged.keyPass)
        assertTrue(merged.usesKey)
    }

    @Test
    fun changingSshEndpointRequiresPasswordAgain() {
        val hostChanged = HostDraft(id = "h1", host = "10.0.0.9", user = "xsj", port = "22")
        assertEquals("请填写电脑登录密码", runCatching { mergeHostDraft(existing, hostChanged) }.exceptionOrNull()?.message)
        val userChanged = HostDraft(id = "h1", host = "192.168.0.133", user = "other", port = "22")
        assertEquals("请填写电脑登录密码", runCatching { mergeHostDraft(existing, userChanged) }.exceptionOrNull()?.message)
        val portChanged = HostDraft(id = "h1", host = "192.168.0.133", user = "xsj", port = "2222")
        assertEquals("请填写电脑登录密码", runCatching { mergeHostDraft(existing, portChanged) }.exceptionOrNull()?.message)

        val withPassword = mergeHostDraft(existing, hostChanged.copy(password = "new-secret"))
        assertEquals("new-secret", withPassword.password)
        assertEquals("10.0.0.9", withPassword.host)
    }

    @Test
    fun sameEndpointIgnoresHostCaseAndWhitespaceAndKeepsPassword() {
        val same = HostDraft(id = "h1", host = " 192.168.0.133 ", user = " xsj ", port = "22", remotePort = "4080")
        val merged = mergeHostDraft(existing, same)
        assertEquals("secret", merged.password)
        assertEquals(4080, merged.remotePort)
    }
}
