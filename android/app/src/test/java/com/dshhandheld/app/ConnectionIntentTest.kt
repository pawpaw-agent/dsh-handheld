package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ConnectionIntent/ConnectionState 的纯逻辑测试：同意图幂等、取消/切换/dispose 后
 * 旧回调失效、token 打开请求合并、草稿私钥路径策略。
 */
class ConnectionIntentTest {
    private fun host(
        id: String = "h1",
        host: String = "192.168.0.2",
        user: String = "me",
        password: String = "pw",
    ) = SshConfig(id = id, name = "PC", host = host, user = user, password = password)

    @Test
    fun `相同意图正在连接时忽略重复请求`() {
        val cfg = host()
        val intent = ConnectionIntent.of(cfg)
        assertEquals(
            ConnectDisposition.IGNORE_IN_FLIGHT,
            ConnectDispositionPolicy.decide(intent, ConnectionPhase.CONNECTING, intent),
        )
    }

    @Test
    fun `不同意图或非连接中阶段发起新拨号`() {
        val cfg = host()
        val intent = ConnectionIntent.of(cfg)
        val other = ConnectionIntent.of(cfg.copy(password = "other"))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(null, ConnectionPhase.CONNECTING, intent))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(intent, ConnectionPhase.CONNECTING, other))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(intent, ConnectionPhase.CONNECTED, intent))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(intent, ConnectionPhase.RETRYING, intent))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(intent, ConnectionPhase.FAILED, intent))
        assertEquals(ConnectDisposition.DIAL, ConnectDispositionPolicy.decide(intent, ConnectionPhase.IDLE, intent))
    }

    @Test
    fun `意图身份只包含连接相关字段，改显示名不换意图`() {
        val cfg = host()
        assertEquals(ConnectionIntent.of(cfg), ConnectionIntent.of(cfg.copy(name = "Renamed")))
        assertFalse(ConnectionIntent.of(cfg) == ConnectionIntent.of(cfg.copy(remotePort = 3081)))
        assertFalse(ConnectionIntent.of(cfg) == ConnectionIntent.of(cfg.copy(host = "192.168.0.3")))
        assertFalse(ConnectionIntent.of(cfg) == ConnectionIntent.of(cfg.copy(id = "h2")))
    }

    @Test
    fun `取消切换后旧票据回调失效`() {
        val gate = CallbackGate()
        val first = gate.begin(1L)
        assertTrue(gate.isCurrent(first))
        val second = gate.begin(2L)
        assertFalse("旧票号的迟到回调必须被丢弃", gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
        gate.invalidate()
        assertFalse(gate.isCurrent(second))
        assertTrue(gate.isActive())
    }

    @Test
    fun `dispose 后不再接受任何回调`() {
        val gate = CallbackGate()
        val ticket = gate.begin(7L)
        assertTrue(gate.isCurrent(ticket))
        gate.dispose()
        assertFalse(gate.isActive())
        assertFalse(gate.isCurrent(ticket))
        gate.begin(7L)
        assertFalse("dispose 后即使票号相同也拒绝", gate.isCurrent(7L))
    }

    @Test
    fun `同一票据同一基址的打开请求合并`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        val first = tracker.begin(1L, base, force = false)
        assertNotNull(first)
        assertNull("正在打开时不重复发", tracker.begin(1L, base, force = false))
        assertTrue(tracker.isCurrent(first!!))
        assertTrue(tracker.finish(first, base, verified = true))
        assertNull("已打开后同一票据基址不重复打开", tracker.begin(1L, base, force = false))
    }

    @Test
    fun `打开失败后允许重试，强制请求取代旧请求`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        val first = tracker.begin(1L, base, force = false)!!
        assertTrue(tracker.finish(first, base, verified = false))
        val retry = tracker.begin(1L, base, force = false)!!
        val forced = tracker.begin(1L, base, force = true)!!
        assertFalse("被新请求取代的旧结果必须失效", tracker.isCurrent(retry))
        assertTrue(tracker.isCurrent(forced))
        assertFalse(tracker.finish(retry, base, verified = true))
        assertTrue(tracker.finish(forced, base, verified = true))
    }

    @Test
    fun `隧道中断后允许恢复时重新打开`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        val opened = tracker.begin(1L, base, force = false)!!
        assertTrue(tracker.finish(opened, base, verified = true))
        assertNull(tracker.begin(1L, base, force = false))
        tracker.reset()
        val reopened = tracker.begin(1L, base, force = false)
        assertNotNull(reopened)
        assertFalse(tracker.isCurrent(opened))
    }

    @Test
    fun `reset 让旧打开结果失效并可重新开始`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        val inFlight = tracker.begin(1L, base, force = false)!!
        tracker.reset()
        assertFalse(tracker.isCurrent(inFlight))
        assertFalse(tracker.finish(inFlight, base, verified = true))
        val next = tracker.begin(2L, base, force = false)
        assertNotNull(next)
        assertTrue(tracker.isCurrent(next!!))
    }

    @Test
    fun `不同基址的新请求取代旧请求`() {
        val tracker = WebOpenTracker()
        val old = tracker.begin(1L, "http://127.0.0.1:3080", force = false)!!
        val moved = tracker.begin(1L, "http://127.0.0.1:13080", force = false)!!
        assertFalse(tracker.isCurrent(old))
        assertTrue(tracker.isCurrent(moved))
    }

    @Test
    fun `手动打开复用后台补票且回调只能交付一次`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        val pending = tracker.begin(5, base, force = false)!!
        assertNull(tracker.begin(5, base, force = false, explicit = true))
        assertTrue(tracker.finish(pending, base, verified = true))
        assertFalse(tracker.finish(pending, base, verified = false))
        assertNull(tracker.begin(5, base, force = false))
        assertNotNull(tracker.begin(5, base, force = false, explicit = true))
    }

    @Test
    fun `取票期间换端口或掉线不能记为打开成功`() {
        val tracker = WebOpenTracker()
        val base = "http://127.0.0.1:3080"
        for (live in listOf(null, "http://127.0.0.1:13080")) {
            val pending = tracker.begin(5, base, force = false)!!
            assertFalse(tracker.finish(pending, live, verified = true))
            assertFalse(tracker.isCurrent(pending))
        }
        assertNotNull(tracker.begin(5, base, force = false))
    }

    @Test
    fun `草稿私钥只允许原路径或托管导入`() {
        assertTrue("编辑已有主机时可保留旧路径", HostKeyPathPolicy.allows("/legacy/key", "/legacy/key") { false })
        assertTrue(HostKeyPathPolicy.allows("/legacy/key", " /legacy/key ") { false })
        val managed = " /data/app/ssh_keys/key-1 "
        val normalized = "/data/app/ssh_keys/key-1"
        assertTrue(HostKeyPathPolicy.allows(managed, null) { it == normalized })
        assertFalse("任意设备路径必须拒绝", HostKeyPathPolicy.allows("/etc/passwd", "/legacy/key") { false })
        assertFalse("空路径必须拒绝", HostKeyPathPolicy.allows("", null) { true })
        assertFalse("空白路径必须拒绝", HostKeyPathPolicy.allows("   ", "/legacy/key") { true })
    }

    @Test
    fun `意图 toString 不泄漏含密码的指纹`() {
        val intent = ConnectionIntent.of(host(password = "topsecret"))
        val text = intent.toString()
        assertFalse("toString 不得包含密码/指纹", text.contains("topsecret"))
        assertTrue(text.contains("h1"))
    }
}
