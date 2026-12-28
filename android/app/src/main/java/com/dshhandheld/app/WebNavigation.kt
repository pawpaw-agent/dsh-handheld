package com.dshhandheld.app

import java.net.URI
import java.net.URLEncoder

/**
 * WebView 导航的纯逻辑：URL 分类 / origin 归一化 / 旧会话历史清理 / renderer 崩溃后的自动打开闸门。
 * 不依赖 android.*，可在 JVM 单测直接验证。
 */
object WebNavigation {
    const val LOCAL_PAGE_URL = "file:///android_asset/ui/index.html"

    fun isLocalPage(url: String?): Boolean =
        url != null && (url == LOCAL_PAGE_URL || url.startsWith("$LOCAL_PAGE_URL?") || url.startsWith("$LOCAL_PAGE_URL#"))

    fun isRemoteHttp(url: String?): Boolean {
        val uri = parse(url) ?: return false
        return isHttp(uri.scheme)
    }

    fun originOf(url: String?): String {
        val uri = parse(url) ?: return ""
        val scheme = uri.scheme?.lowercase() ?: return ""
        if (!isHttp(scheme)) return ""
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty()) return ""
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        return "$scheme://$host$port"
    }

    /** 隧道基址 / origin 归一化：去尾斜杠、小写，非法输入返回空串。 */
    fun normalizeBase(base: String?): String = originOf(base?.trim())

    fun tokenUrl(base: String, token: String): String {
        val encoded = URLEncoder.encode(token, "UTF-8")
        return "${normalizeBase(base)}/?token=$encoded"
    }

    /** URL 查询串里是否带 token 参数（换票中间页判定）。 */
    fun hasTokenQuery(url: String?): Boolean {
        val uri = parse(url) ?: return false
        val query = uri.rawQuery ?: return false
        return query.split('&').any { it.substringBefore('=') == "token" }
    }

    fun pageKind(url: String?): String = when {
        url.isNullOrBlank() -> "empty"
        isLocalPage(url) -> "local"
        TunnelOrigin.isTunnel(url) -> "tunnel"
        else -> "other"
    }

    private fun parse(url: String?): URI? {
        if (url.isNullOrBlank()) return null
        return runCatching { URI(url) }.getOrNull()
    }

    private fun isHttp(scheme: String?): Boolean =
        scheme != null && (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true))
}

/**
 * renderer 崩溃后的自动打开闸门：崩溃后关闭，只有用户显式操作（打开网页/连接/重试）才放行。
 * 持久化由调用方负责，保证 Activity 重建后也不会自动重载远程页面。
 */
class RemoteOpenGate(initiallyAllowed: Boolean = true) {
    private var allowed: Boolean = initiallyAllowed
    val isOpenAllowed: Boolean get() = allowed
    fun allow() {
        allowed = true
    }
    fun suppress() {
        allowed = false
    }
}

/**
 * 会话切换/换票时的历史清理闸门：
 * - [arm] 后到新远程页面真正加载完成前，返回键不得 goBack（避免旧会话文档被历史恢复）；
 * - 远程加载完成后 [markRemoteLoaded] 返回 true，调用方执行 clearHistory；
 * - 本地连接页加载完成后一律返回 true，清掉历史里的旧远程文档。
 */
class HistoryResetGate {
    private var pending: Boolean = false
    val isPending: Boolean get() = pending
    fun arm() {
        pending = true
    }
    fun disarm() {
        pending = false
    }
    fun markRemoteLoaded(): Boolean {
        val shouldClear = pending
        pending = false
        return shouldClear
    }
    fun markLocalLoaded(): Boolean {
        pending = false
        return true
    }
}
