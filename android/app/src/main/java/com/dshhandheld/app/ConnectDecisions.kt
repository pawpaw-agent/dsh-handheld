package com.dshhandheld.app

/** 冷启动后该做什么（纯逻辑，见 [StartupDecisionTest]）。 */
enum class StartupAction { OPEN_NATIVE, AUTO_CONNECT, CONNECT_SCREEN }

/**
 * 冷启动判定的事实 —— 全部由 [MainActivity] / [ConnectController] 从持久状态与 [DshApp] 取。
 *
 * @param tunnelAlive 进程内是否已有一条活着的隧道（Activity 重建 / 从原生页返回）
 * @param autoConnect 持久偏好 [DshApp.PREF_AUTO_CONNECT]：连接页「启动时自动连接」开关，
 *   缺省 true；取消/断开不再改写它，只由用户在本页开关控制
 * @param legacyUrl 旧版 WebView 壳写下的 prefs["url"] 是否非空（迁移用；启动时转成 auto-connect 并清理）
 * @param configReady 保存的当前主机配置是否足够直接拨号（地址/账号 + 认证材料 + 私钥文件存在）
 */
data class StartupFacts(
    val tunnelAlive: Boolean = false,
    val autoConnect: Boolean = false,
    val legacyUrl: Boolean = false,
    val configReady: Boolean = false,
)

object StartupDecision {

    /** 旧版只写 prefs["url"]、没有独立标记：把它当成自动连接意图一起迁移。 */
    fun effectiveAutoConnect(f: StartupFacts): Boolean = f.autoConnect || f.legacyUrl

    /**
     * 冷启动三分支（唯一决策点）：
     *  1. 隧道还活着 → 直接打开原生界面（不重连、不重载）；
     *  2. 启动时自动连接开着（或旧 url 迁移）且当前主机配置可用 → 自动拨号连接；
     *  3. 其余（首次安装 / 关闭自动连接 / 配置不全）→ 停留连接屏。
     */
    fun decide(f: StartupFacts): StartupAction = when {
        f.tunnelAlive -> StartupAction.OPEN_NATIVE
        effectiveAutoConnect(f) && f.configReady -> StartupAction.AUTO_CONNECT
        else -> StartupAction.CONNECT_SCREEN
    }
}
