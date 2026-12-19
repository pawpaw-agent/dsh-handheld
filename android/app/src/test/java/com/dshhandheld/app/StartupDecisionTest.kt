package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 冷启动判定（替代旧版 WebView 壳的 `prefs["url"]` + 保活 WebView 分支）。
 *
 * 固化的语义：
 *  - 隧道还活着 → 直接打开原生界面；
 *  - 启动时自动连接开关开着（或迁移旧 `prefs["url"]` 非空）且当前主机配置可用 → 自动连接；
 *  - 首次安装 / 关闭自动连接开关 / 配置不全 → 停留连接屏。
 *
 * 2026-12-19 连接页重新设计后：自动连接是显式偏好（缺省 true），取消/断开不改写它；
 * 旧 `url` 迁移逻辑在 ConnectController.start()（转成 autoConnect=true 并删除旧键）。
 */
class StartupDecisionTest {

    @Test
    fun `首次安装无配置停留连接屏`() {
        assertEquals(
            StartupAction.CONNECT_SCREEN,
            StartupDecision.decide(StartupFacts())
        )
    }

    @Test
    fun `隧道还活着直接打开原生界面`() {
        val f = StartupFacts(tunnelAlive = true)
        assertEquals(StartupAction.OPEN_NATIVE, StartupDecision.decide(f))
        // 隧道活着时优先于自动连接，即使配置不全 / 没有标记
        assertEquals(
            StartupAction.OPEN_NATIVE,
            StartupDecision.decide(StartupFacts(tunnelAlive = true, configReady = false))
        )
        assertEquals(
            StartupAction.OPEN_NATIVE,
            StartupDecision.decide(StartupFacts(tunnelAlive = true, autoConnect = true, configReady = true))
        )
    }

    @Test
    fun `连接成功标记加可用配置自动连接`() {
        val f = StartupFacts(autoConnect = true, configReady = true)
        assertEquals(StartupAction.AUTO_CONNECT, StartupDecision.decide(f))
        assertTrue(StartupDecision.effectiveAutoConnect(f))
    }

    @Test
    fun `迁移旧版 prefs-url：非空也算自动连接意图`() {
        val f = StartupFacts(autoConnect = false, legacyUrl = true, configReady = true)
        assertEquals(StartupAction.AUTO_CONNECT, StartupDecision.decide(f))
        assertTrue(StartupDecision.effectiveAutoConnect(f))
    }

    @Test
    fun `有自动连接意图但配置不全时停留连接屏`() {
        assertEquals(
            StartupAction.CONNECT_SCREEN,
            StartupDecision.decide(StartupFacts(autoConnect = true, configReady = false))
        )
        assertEquals(
            StartupAction.CONNECT_SCREEN,
            StartupDecision.decide(StartupFacts(legacyUrl = true, configReady = false))
        )
    }

    @Test
    fun `显式断开后（标记为 false 且旧 url 已清）停留连接屏`() {
        val f = StartupFacts(autoConnect = false, legacyUrl = false, configReady = true)
        assertEquals(StartupAction.CONNECT_SCREEN, StartupDecision.decide(f))
        assertFalse(StartupDecision.effectiveAutoConnect(f))
    }
}
