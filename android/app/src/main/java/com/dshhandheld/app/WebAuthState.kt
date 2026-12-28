package com.dshhandheld.app

/**
 * 远程 DSH 页面认证状态机（纯 JVM，便于单测）。
 *
 * 一个「会话」由拨号代数 + 隧道基址共同确定；同一代数内换票还会改变 token，所以
 * tokenAck 不能只看拨号代数。WebView 的 cookie 是整个进程共享的：切换会话或换票时
 * 必须先异步清空 cookie，再带新 token 导航。旧会话尚未返回的 cookie 清理回调、
 * 旧导航通过单调递增的 [OpenPlan.requestId] 作废；真正 load 前还要用 [matches]
 * 重新核对当前拨号会话的票仍是同一代号、同 token、同基址。
 */
internal class WebAuthState(
    private val maxAuthRetries: Int = 2,
) {
    enum class OpenAction { NO_TICKET, STAY, LOAD, LOAD_AFTER_COOKIE_CLEAR }

    data class OpenPlan(
        val action: OpenAction,
        val url: String = "",
        val requestId: Long = 0L,
        val clearHistory: Boolean = false,
    )

    data class PendingLoad(val base: String, val url: String, val clearHistory: Boolean)

    enum class PageOutcome { LOADED, TOKEN_EXCHANGE, IGNORED }

    enum class AuthOutcome { RETRY, GIVE_UP }

    var generation: Long = NO_GENERATION
        private set

    var base: String = ""
        private set

    var isAuthenticated: Boolean = false
        private set

    var authRetryCount: Int = 0
        private set

    var isAuthFailed: Boolean = false
        private set

    /** 正在等待异步清 cookie 完成；此时任何页面 finish 都来自旧文档。 */
    val isAwaitingNavigation: Boolean get() = pendingLoad != null

    val hasSession: Boolean get() = generation != NO_GENERATION && base.isNotEmpty()

    private var token: String = ""
    private var nextRequestId: Long = 0L
    private var pendingRequestId: Long = 0L
    private var pendingLoad: PendingLoad? = null
    private var awaitingExchangeStart = false

    /** 恢复已认证的会话（retained WebView 复用前由 Activity 校验过绑定）。 */
    fun restore(base: String, auth: WebAuth) {
        val norm = WebNavigation.normalizeBase(base)
        val ticket = auth.token.trim()
        if (norm.isEmpty() || ticket.isEmpty()) return
        generation = auth.generation
        this.base = norm
        token = ticket
        isAuthenticated = true
        isAuthFailed = false
        authRetryCount = 0
        cancelPending()
    }

    /**
     * 决定如何打开 [base]：已在当前会话目标页则 STAY；认证仍有效则直接 LOAD；
     * 否则先清 cookie 再换票。没有有效票返回 NO_TICKET，且不导航。
     */
    fun onOpen(
        base: String,
        auth: WebAuth?,
        currentUrl: String?,
        remoteVisible: Boolean,
    ): OpenPlan {
        val norm = WebNavigation.normalizeBase(base)
        val ticket = auth?.token?.trim().orEmpty()
        if (auth == null || norm.isEmpty() || ticket.isEmpty()) {
            cancelPending()
            return OpenPlan(OpenAction.NO_TICKET)
        }
        val sessionChanged = generation != auth.generation || this.base != norm
        val tokenChanged = token != ticket
        val recoveringAuth = isAuthFailed
        if (sessionChanged) {
            generation = auth.generation
            this.base = norm
            isAuthenticated = false
            isAuthFailed = false
            authRetryCount = 0
        }
        if (tokenChanged) isAuthenticated = false
        token = ticket
        if (!sessionChanged && !tokenChanged && isAuthenticated && !isAuthFailed && remoteVisible &&
            WebNavigation.originOf(currentUrl) == norm
        ) {
            cancelPending()
            return OpenPlan(OpenAction.STAY)
        }
        val clearHistory = sessionChanged || tokenChanged || recoveringAuth
        cancelPending()
        if (isAuthenticated) {
            return OpenPlan(OpenAction.LOAD, url = norm, clearHistory = clearHistory)
        }
        val requestId = ++nextRequestId
        val url = WebNavigation.tokenUrl(norm, ticket)
        pendingRequestId = requestId
        pendingLoad = PendingLoad(base = norm, url = url, clearHistory = clearHistory)
        return OpenPlan(
            action = OpenAction.LOAD_AFTER_COOKIE_CLEAR,
            url = url,
            requestId = requestId,
            clearHistory = clearHistory,
        )
    }

    /** 异步清 cookie 完成；只有仍对应当前请求才返回待加载信息，旧回调返回 null。 */
    fun onCookiesCleared(requestId: Long): PendingLoad? {
        if (requestId <= 0L || requestId != pendingRequestId) return null
        val load = pendingLoad ?: return null
        pendingRequestId = 0L
        pendingLoad = null
        awaitingExchangeStart = true
        return load
    }

    /** 清 cookie 失败：仅当仍对应当前请求才取消并返回 true；调用方必须 fail closed 回本地。 */
    fun onCookieClearFailed(requestId: Long): Boolean {
        if (requestId <= 0L || requestId != pendingRequestId) return false
        cancelPending()
        return true
    }

    /** 真正 load 前复核：当前票仍是同一拨号代号、同 token、同基址。 */
    fun matches(base: String, auth: WebAuth?): Boolean =
        auth != null &&
            generation != NO_GENERATION &&
            auth.generation == generation &&
            token.isNotEmpty() &&
            auth.token.trim() == token &&
            WebNavigation.normalizeBase(base) == this.base

    /** Chromium may deliver the rejected document’s start and finish *after* its HTTP 401.
     * Only a new exchange authorized by onCookiesCleared may release that failure. */
    fun onPageStarted(url: String?) {
        if (!awaitingExchangeStart || WebNavigation.originOf(url) != base) return
        awaitingExchangeStart = false
        isAuthFailed = false
    }

    fun onPageFinished(url: String?): PageOutcome {
        if (pendingLoad != null) return PageOutcome.IGNORED
        if (!WebNavigation.isRemoteHttp(url)) return PageOutcome.IGNORED
        if (isAuthFailed) return PageOutcome.IGNORED
        if (base.isEmpty() || WebNavigation.originOf(url) != base) return PageOutcome.IGNORED
        if (WebNavigation.hasTokenQuery(url)) return PageOutcome.TOKEN_EXCHANGE
        isAuthenticated = true
        isAuthFailed = false
        authRetryCount = 0
        return PageOutcome.LOADED
    }

    fun onAuthFailure(): AuthOutcome {
        isAuthFailed = true
        isAuthenticated = false
        cancelPending()
        if (authRetryCount >= maxAuthRetries) return AuthOutcome.GIVE_UP
        authRetryCount++
        return AuthOutcome.RETRY
    }

    fun onLocalPageStarted() {
        cancelPending()
        isAuthFailed = false
    }

    /** renderer 崩溃后页面不可再用；同一会话下次手动打开会重新换票。 */
    fun onRendererGone() {
        cancelPending()
        isAuthenticated = false
        isAuthFailed = false
        authRetryCount = 0
    }

    fun cancelPending() {
        awaitingExchangeStart = false
        pendingRequestId = 0L
        pendingLoad = null
    }

    companion object {
        const val NO_GENERATION = -1L
    }
}
