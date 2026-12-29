package com.dshhandheld.app

import com.dshhandheld.app.ConnectionEffect.OpenWeb
import com.dshhandheld.app.ConnectionEffect.ShowLocal
import com.dshhandheld.app.ConnectionEffect.StateChanged
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 连接状态机测试：初次/重试/认证 token 结果如何收敛到本地/网页、网页报错必须回本地、
 * 隧道丢失/恢复、取消/断开、以及 CONNECTING 阶段忽略隧道事件。
 */
class ConnectionStateTest {
    private val cfg = SshConfig(id = "h1", host = "192.168.0.2", user = "me", password = "pw")
    private val intent = ConnectionIntent.of(cfg)
    private val base = "http://127.0.0.1:3080"
    private val newBase = "http://127.0.0.1:13080"

    private fun connected(): ConnectionState = connected(base)

    private fun connected(at: String): ConnectionState = ConnectionState().also {
        it.beginConnect(intent, openWeb = true)
        it.authCompleted(at, verified = true)
    }

    @Test
    fun `初始状态为空闲`() {
        val s = ConnectionState()
        assertEquals(ConnectionPhase.IDLE, s.phase)
        assertNull(s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertFalse(s.webVisible)
        assertEquals(RetryMirror(), s.retry)
        assertNull(s.intent)
        assertFalse(s.wantWeb)
    }

    @Test
    fun `开始拨号清空旧错误并进入连接中`() {
        val s = ConnectionState()
        s.markWebVisible(true)
        s.beginConnect(intent, openWeb = true)
        s.dialFailed("permission denied", RetryMirror(attempt = 1, nextAtMs = 123L, lastError = "permission denied"))
        assertTrue(s.error!!.contains("账号或密码"))
        val effects = s.beginConnect(intent, openWeb = true)
        assertEquals(ConnectionPhase.CONNECTING, s.phase)
        assertNull(s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertEquals(RetryMirror(), s.retry)
        assertEquals(intent, s.intent)
        assertTrue(s.wantWeb)
        assertTrue("beginConnect 不改可见性，由 Activity 主导航", s.webVisible)
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
    }

    @Test
    fun `拨号失败按重试次数进入重试或失败并翻译错误`() {
        val retrying = ConnectionState()
        retrying.beginConnect(intent, openWeb = true)
        val e1 = retrying.dialFailed(
            "permission denied",
            RetryMirror(attempt = 1, nextAtMs = 77L, lastError = "permission denied"),
        )
        assertEquals(ConnectionPhase.RETRYING, retrying.phase)
        assertEquals(RetryMirror(1, 77L, "permission denied"), retrying.retry)
        assertTrue(retrying.error!!.contains("账号或密码"))
        assertTrue("自动重试成功后仍应打开网页", retrying.wantWeb)
        assertEquals(listOf<ConnectionEffect>(StateChanged), e1)

        val failed = ConnectionState()
        failed.beginConnect(intent, openWeb = true)
        failed.dialFailed(null, RetryMirror())
        assertEquals(ConnectionPhase.FAILED, failed.phase)
        assertEquals("连接失败", failed.error)
        assertNull(failed.connectedBase)
    }

    @Test
    fun `首次连接成功但取 token 失败时不导航并留在本地`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        val effects = s.authCompleted(base, verified = false)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)
        assertEquals(ConnectionState.AUTH_FAILED_MESSAGE, s.webError)
        assertFalse(s.webVisible)
        assertFalse(s.wantWeb)
        assertFalse("没有有效 token 绝不能发出 OpenWeb", effects.any { it is OpenWeb })
        assertTrue(effects.contains(ShowLocal))
        assertTrue(effects.contains(StateChanged))
    }

    @Test
    fun `认证成功后成功路径只发出一次打开网页`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        val effects = s.authCompleted(base, verified = true)
        assertEquals(listOf<ConnectionEffect>(StateChanged, OpenWeb(base)), effects)
        assertNull(s.webError)
        assertFalse(s.wantWeb)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)

        val noOpen = ConnectionState()
        noOpen.beginConnect(intent, openWeb = false)
        assertEquals(
            listOf<ConnectionEffect>(StateChanged),
            noOpen.authCompleted(base, verified = true),
        )
    }

    @Test
    fun `认证就绪后清除错误并发出打开网页`() {
        val s = connected()
        s.markWebVisible(true)
        s.reportWebError("页面加载失败：网络错误")
        assertEquals("页面加载失败：网络错误", s.webError)
        s.openWebLive(base)
        val ready = s.authCompleted(base, verified = true)
        assertEquals(listOf<ConnectionEffect>(StateChanged, OpenWeb(base)), ready)
        assertNull(s.webError)
        assertFalse(s.wantWeb)
    }

    @Test
    fun `网页报错必须通知回到本地`() {
        val s = connected()
        s.markWebVisible(true)
        val effects = s.reportWebError("页面返回 HTTP 500")
        assertEquals("页面返回 HTTP 500", s.webError)
        assertFalse(s.webVisible)
        assertFalse(s.wantWeb)
        assertEquals(listOf<ConnectionEffect>(ShowLocal, StateChanged), effects)
        assertTrue("即使已在本地也要通知 ShowLocal", s.reportWebError("页面返回 HTTP 500").contains(ShowLocal))
    }

    @Test
    fun `认证失败时网页可见则回本地，本地时只更新错误`() {
        val onWeb = connected()
        onWeb.markWebVisible(true)
        val effects = onWeb.authCompleted(base, verified = false)
        assertEquals(listOf<ConnectionEffect>(ShowLocal, StateChanged), effects)
        assertFalse(onWeb.webVisible)
        assertEquals(ConnectionState.AUTH_FAILED_MESSAGE, onWeb.webError)
        assertFalse(onWeb.wantWeb)
        assertTrue("本地已是同一认证错误时不重复刷新本地页", onWeb.authCompleted(base, verified = false).isEmpty())

        val local = connected()
        val localEffects = local.authCompleted(base, verified = false)
        assertEquals(listOf<ConnectionEffect>(ShowLocal, StateChanged), localEffects)
        assertFalse(local.webVisible)
        assertEquals(ConnectionState.AUTH_FAILED_MESSAGE, local.webError)
    }

    @Test
    fun `取消回到空闲且不改变网页可见性`() {
        val s = connected()
        s.markWebVisible(true)
        s.beginConnect(intent, openWeb = true)
        s.dialFailed("timed out", RetryMirror(attempt = 1, nextAtMs = 9L, lastError = "timed out"))
        val effects = s.cancelled()
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.IDLE, s.phase)
        assertNull(s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertEquals(RetryMirror(), s.retry)
        assertNull(s.intent)
        assertFalse(s.wantWeb)
        assertTrue(s.webVisible)
    }

    @Test
    fun `断开清空可见性并通知回到本地`() {
        val s = connected()
        s.markWebVisible(true)
        val effects = s.disconnected()
        assertEquals(listOf<ConnectionEffect>(ShowLocal, StateChanged), effects)
        assertFalse(s.webVisible)
        assertEquals(ConnectionPhase.IDLE, s.phase)
        assertNull(s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertEquals(RetryMirror(), s.retry)
        assertNull(s.intent)
        assertFalse(s.wantWeb)
    }

    @Test
    fun `隧道断开与恢复`() {
        val s = connected()
        s.markWebVisible(true)
        val lost = s.tunnelLost(RetryMirror(attempt = 2, nextAtMs = 500L, lastError = "timed out"), "timed out")
        assertEquals(listOf<ConnectionEffect>(StateChanged), lost)
        assertEquals(ConnectionPhase.RETRYING, s.phase)
        assertNull(s.connectedBase)
        assertTrue(s.error!!.contains("连不上这台电脑"))
        assertEquals(RetryMirror(2, 500L, "timed out"), s.retry)

        val recovered = s.tunnelAlive(base)
        assertEquals(listOf<ConnectionEffect>(StateChanged), recovered)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)
        assertNull(s.error)
        assertEquals(RetryMirror(), s.retry)

        val noRetry = connected()
        noRetry.tunnelLost(RetryMirror(), null)
        assertEquals(ConnectionPhase.FAILED, noRetry.phase)
        assertEquals("连接已断开", noRetry.error)
        assertNull(noRetry.connectedBase)
    }

    @Test
    fun `连接中忽略隧道与重试事件`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        assertTrue(s.tunnelLost(RetryMirror(1, 10L, "boom"), "boom").isEmpty())
        assertEquals(ConnectionPhase.CONNECTING, s.phase)
        assertEquals(RetryMirror(), s.retry)
        assertTrue(s.tunnelAlive(base).isEmpty())
        assertEquals(ConnectionPhase.CONNECTING, s.phase)
        assertNull(s.connectedBase)
        assertTrue(s.tunnelAlive(newBase).isEmpty())
        assertEquals(ConnectionPhase.CONNECTING, s.phase)
        assertTrue(s.retryChanged(RetryMirror(2, 100L, "boom"), "boom").isEmpty())
        assertEquals(ConnectionPhase.CONNECTING, s.phase)
        assertEquals(RetryMirror(), s.retry)
    }

    @Test
    fun `重试状态变化的各分支`() {
        val healthy = connected()
        assertTrue(healthy.retryChanged(RetryMirror(), null).isEmpty())
        assertEquals(ConnectionPhase.CONNECTED, healthy.phase)
        assertNull(healthy.error)

        val retrying = ConnectionState()
        retrying.beginConnect(intent, openWeb = true)
        retrying.dialFailed("permission denied", RetryMirror(1, 10L, "permission denied"))
        retrying.retryChanged(RetryMirror(2, 200L, "connection refused"), null)
        assertEquals(ConnectionPhase.RETRYING, retrying.phase)
        assertEquals(RetryMirror(2, 200L, "connection refused"), retrying.retry)
        assertTrue(retrying.error!!.contains("没有 SSH 服务"))

        retrying.retryChanged(RetryMirror(0, 0L, null), "boom")
        assertEquals(ConnectionPhase.FAILED, retrying.phase)
        assertEquals("boom", retrying.error)

        val timeout = ConnectionState()
        timeout.beginConnect(intent, openWeb = true)
        timeout.dialFailed("permission denied", RetryMirror(1, 10L, "permission denied"))
        timeout.retryChanged(RetryMirror(0, 0L, "timed out"), null)
        assertEquals(ConnectionPhase.FAILED, timeout.phase)
        assertTrue(timeout.error!!.contains("连不上这台电脑"))

        retrying.tunnelAlive(base)
        assertEquals(ConnectionPhase.CONNECTED, retrying.phase)
        assertEquals(base, retrying.connectedBase)
        assertNull(retrying.error)
    }

    @Test
    fun `Rust 自动重试成功清理错误并保留开页意愿`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        s.dialFailed("timed out", RetryMirror(attempt = 1, nextAtMs = 10L, lastError = "timed out"))
        assertTrue(s.wantWeb)
        val effects = s.tunnelAlive(base)
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)
        assertNull(s.error)
        assertNull(s.webError)
        assertEquals(RetryMirror(), s.retry)
        assertTrue("事件处理仍据此决定是否打开网页", s.wantWeb)
    }

    @Test
    fun `基址变化更新连接基址`() {
        val s = connected()
        val effects = s.tunnelAlive(newBase)
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(newBase, s.connectedBase)
        assertTrue("旧地址的迟到取票不能回滚基址", s.authCompleted(base, verified = true).isEmpty())
        assertEquals(newBase, s.connectedBase)
    }

    @Test
    fun `启动时复用已有隧道不拨号`() {
        val s = ConnectionState()
        s.markWebVisible(true)
        val effects = s.tunnelAlive(base)
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)
        assertNull(s.error)
        assertEquals(RetryMirror(), s.retry)
        assertTrue(s.webVisible)
        assertFalse("启动复用不是新的开页意愿", s.wantWeb)
        assertTrue(s.tunnelAlive(base).isEmpty())
    }

    @Test
    fun `不可连接配置进入失败并清空旧状态`() {
        val s = connected()
        s.markWebVisible(true)
        val effects = s.ineligible("连接配置不完整")
        assertEquals(listOf<ConnectionEffect>(ShowLocal, StateChanged), effects)
        assertEquals(ConnectionPhase.FAILED, s.phase)
        assertEquals("连接配置不完整", s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertNull(s.intent)
        assertFalse(s.wantWeb)
        assertFalse(s.webVisible)

        val local = ConnectionState()
        local.beginConnect(intent, openWeb = true)
        assertEquals(listOf<ConnectionEffect>(StateChanged), local.ineligible("请先添加一台电脑"))
    }

    @Test
    fun `显式打开网页标记开页意愿并保持已连接`() {
        val s = connected()
        assertEquals(listOf<ConnectionEffect>(StateChanged), s.openWebLive(base))
        assertTrue(s.wantWeb)
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertEquals(base, s.connectedBase)

        val idle = ConnectionState()
        val effects = idle.openWebLive(base)
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.CONNECTED, idle.phase)
        assertEquals(base, idle.connectedBase)
        assertTrue(idle.wantWeb)
    }

    @Test
    fun `认证在后台补齐后清除认证错误`() {
        val s = connected()
        s.authCompleted(base, verified = false)
        assertEquals(ConnectionState.AUTH_FAILED_MESSAGE, s.webError)
        assertEquals(listOf<ConnectionEffect>(StateChanged), s.authCompleted(base, verified = true))
        assertNull(s.webError)
        assertTrue(s.authCompleted(base, verified = true).isEmpty())
    }

    @Test
    fun `认证完成只消费一次打开意愿且后台取票保留页面错误`() {
        val s = connected()
        s.reportWebError("HTTP 500")
        assertTrue(s.authCompleted(base, verified = true).isEmpty())
        assertEquals("HTTP 500", s.webError)
        s.openWebLive(base)
        assertEquals(listOf(StateChanged, OpenWeb(base)), s.authCompleted(base, verified = true))
        assertTrue(s.authCompleted(base, verified = true).isEmpty())
    }

    @Test
    fun `渲染进程退出后初次取票仍结束连接中但不导航`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        s.markWebVisible(false)
        assertEquals(listOf(StateChanged), s.authCompleted(base, verified = true))
        assertEquals(ConnectionPhase.CONNECTED, s.phase)
        assertFalse(s.wantWeb)
    }

    @Test
    fun `断线和取消后到达的认证结果不能复活连接`() {
        val s = connected()
        s.openWebLive(base)
        s.tunnelLost(RetryMirror(), "offline")
        assertTrue(s.authCompleted(base, verified = true).isEmpty())
        assertEquals(ConnectionPhase.FAILED, s.phase)
        s.cancelled()
        assertTrue(s.authCompleted(base, verified = false).isEmpty())
        assertNull(s.webError)
        assertEquals(ConnectionPhase.IDLE, s.phase)
    }

    @Test
    fun `重试成功的快照不会重复触发恢复`() {
        val s = ConnectionState()
        s.beginConnect(intent, openWeb = true)
        s.dialFailed("offline", RetryMirror(1))
        s.tunnelAlive(base)
        assertTrue(s.retryChanged(RetryMirror(), null).isEmpty())
        assertEquals(listOf(OpenWeb(base)), s.authCompleted(base, verified = true))
        assertTrue(s.tunnelAlive(base).isEmpty())
    }

    @Test
    fun `清除网页错误`() {
        val s = connected()
        assertTrue(s.clearWebError().isEmpty())
        s.reportWebError("页面返回 HTTP 500")
        val effects = s.clearWebError()
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertNull(s.webError)
    }

    @Test
    fun `回到空闲不修改网页可见性但清空会话状态`() {
        val s = connected()
        s.markWebVisible(true)
        val effects = s.idle()
        assertEquals(listOf<ConnectionEffect>(StateChanged), effects)
        assertEquals(ConnectionPhase.IDLE, s.phase)
        assertNull(s.error)
        assertNull(s.connectedBase)
        assertNull(s.webError)
        assertNull(s.intent)
        assertFalse(s.wantWeb)
        assertTrue(s.webVisible)
    }
}
