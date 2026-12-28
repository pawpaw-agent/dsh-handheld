package com.dshhandheld.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Environment
import android.os.Looper
import android.os.Message
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import com.dshhandheld.core.RustCore
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.diag.diagnosticSummary
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebView-only shell (2026-12-28 redesign).
 *
 * The Activity owns no native content UI: it renders the local H5 connection/host/diagnostic
 * page at file:///android_asset/ui/index.html while disconnected, and the remote DSH Web UI
 * when connected. ConnectionManager owns all session/host/token/retry logic; NativeBridge
 * exposes JSON-only commands to the local page. Remote DSH pages never receive the bridge.
 */
class MainActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var manager: ConnectionManager
    private val alive = AtomicBoolean(false)
    private val authState = WebAuthState()
    private val historyReset = HistoryResetGate()
    private val remoteOpenGate = RemoteOpenGate()

    private var localPageReady = false
    private var localPageLoading = false
    private var webViewUsable = false
    private var pendingKeyPath: String? = null
    private var keyRequest = 0L
    @Volatile private var lastStateJson = "{}"
    @Volatile private var activeBridge: NativeBridge? = null

    private var webFileCallback: ValueCallback<Array<Uri>>? = null
    private var captureOutput: File? = null
    private var pendingMicRequest: PermissionRequest? = null
    private var pendingNotifyRequest = false

    private var progressBar: android.widget.ProgressBar? = null

    private fun app(): DshApp = application as DshApp

    /**
     * 远程页面是否可见的唯一事实来源：ConnectionManager（同时持久化 PREF_WEB_VISIBLE）。
     * 不再在 Activity 另存一份，避免两处状态不同步。
     */
    private val webVisible: Boolean
        get() = this::manager.isInitialized && manager.webVisible

    private fun setWebVisible(visible: Boolean) {
        if (!this::manager.isInitialized) return
        if (manager.webVisible != visible) manager.markWebVisible(visible)
    }

    /** 取当前拨号会话的登录票；没有有效票返回 null（调用方不导航）。 */
    private fun webAuth(base: String) = try {
        app().webAuth(base)
    } catch (e: Exception) {
        DiagLog.w(TAG, "webAuth: 读取会话登录票异常 ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alive.set(true)
        prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        applyWindowFlags()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val app = app()
        webView = app.obtainWebView(this).apply {
            (parent as? ViewGroup)?.removeView(this)
            configureWebView(this)
        }
        webViewUsable = true
        root.addView(webView, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        progressBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#4176E6"))
        }
        root.addView(progressBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(2),
        ).apply { gravity = Gravity.TOP })
        setContentView(root)
        applyImmersive()
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (webVisible && (r - l != or - ol || b - t != ob - ot)) WebZoom.applyScale(webView, prefs)
        }

        val currentUrl = webView.url.orEmpty()
        val live = app.liveTunnel()
        val liveRawBase = live?.localBaseUrl.orEmpty()
        val liveBase = WebNavigation.normalizeBase(liveRawBase)
        val blocked = prefs.getBoolean(KEY_REMOTE_OPEN_BLOCKED, false)
        if (blocked) remoteOpenGate.suppress()
        val savedWebVisible = prefs.getBoolean(ConnectionManager.PREF_WEB_VISIBLE, false)
        // A saved localhost URL or dial number alone does not identify a retained document.
        val retainedAuth = if (blocked || !savedWebVisible || liveBase.isEmpty()) null else {
            webAuth(liveRawBase)?.takeIf { ticket ->
                webView.tag === ticket.documentBinding && WebNavigation.originOf(currentUrl) == liveBase
            }
        }
        manager = ConnectionManager(app, prefs, bridgeListener)
        if (retainedAuth != null) {
            authState.restore(liveBase, retainedAuth)
            setWebVisible(true)
            activeBridge = null
            runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
            WebZoom.applyTextZoom(webView, prefs)
            WebZoom.applyScale(webView, prefs)
            DiagLog.i(TAG, "onCreate: 保留远程 WebView base=$liveBase gen=${retainedAuth.generation}")
            manager.start()
        } else {
            manager.markWebVisible(false)
            loadLocalPage()
            if (blocked) {
                DiagLog.i(TAG, "onCreate: renderer 崩溃后自动重连已禁用，保持本地连接页")
                manager.start(autoConnect = false)
            } else {
                manager.start()
            }
        }
        DiagLog.i(TAG, "onCreate: webVisible=$webVisible blocked=$blocked page=${WebNavigation.pageKind(currentUrl)} live=${live?.localBaseUrl}")
    }

    /** 配置 WebView 能力、客户端与下载监听（首次创建与 renderer 崩溃重建共用）。 */
    private fun configureWebView(view: WebView) {
        if (!view.settings.userAgentString.contains(UA_MARKER)) {
            view.settings.userAgentString = view.settings.userAgentString + " " + UA_MARKER
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            loadWithOverviewMode = false
            useWideViewPort = false
            setSupportMultipleWindows(true)
            textZoom = 100
        }
        view.webViewClient = buildWebViewClient()
        view.webChromeClient = buildChromeClient()
        view.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            enqueueDownload(url, userAgent, contentDisposition, mimeType)
        })
    }

    private fun buildWebViewClient(): WebViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            if (!webViewUsable || (view != null && view !== webView)) return
            url ?: return
            if (WebNavigation.isLocalPage(url)) {
                if (webVisible) {
                    // 迟到的本地页面开始：远程导航已发起/已可见，不能反过来取消它或改回本地态。
                    DiagLog.w(TAG, "onPageStarted: 远程会话期间收到迟到的本地页面开始，忽略")
                    return
                }
                setWebVisible(false)
                localPageLoading = true
                localPageReady = false
                progressBar?.visibility = View.GONE
                return
            }
            if (!WebNavigation.isRemoteHttp(url)) return
            if (authState.isAwaitingNavigation) {
                // 正在清 cookie 准备导航新会话：此时出现的远程页面开始来自旧文档，中止它。
                DiagLog.w(TAG, "onPageStarted: 等待清 cookie 期间收到旧远程页面开始，忽略")
                runCatching { webView.stopLoading() }
                return
            }
            if (!webVisible) {
                // 已开始返回本地时，迟到的 401 文档不能打断或重复启动本地加载。
                if (localPageLoading) return
                DiagLog.w(TAG, "onPageStarted: 本地连接页状态下收到远程导航，中止并保持本地")
                runCatching { webView.stopLoading() }
                loadLocalPage()
                return
            }
            val expectedBase = authState.base
            if (expectedBase.isNotEmpty() && WebNavigation.originOf(url) != expectedBase) {
                // 旧会话/旧文档（例如经保留实例或历史返回）不属于当前会话：绝不能显示。
                DiagLog.w(TAG, "onPageStarted: 拒绝非当前会话文档 origin=${WebNavigation.originOf(url)} expected=$expectedBase")
                runCatching { webView.stopLoading() }
                loadLocalPage()
                return
            }
            authState.onPageStarted(url)
            setWebVisible(true)
            activeBridge = null
            localPageLoading = false
            localPageReady = false
            progressBar?.visibility = View.VISIBLE
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (!webViewUsable || (view != null && view !== webView)) return
            progressBar?.visibility = View.GONE
            url ?: return
            if (WebNavigation.isLocalPage(url)) {
                if (webVisible) {
                    // 远程会话中的本地 finish 是迟到的旧事件，不能把可见性改回本地。
                    DiagLog.w(TAG, "onPageFinished: 远程会话期间收到迟到的本地页面完成，忽略")
                    return
                }
                localPageLoading = false
                localPageReady = true
                setWebVisible(false)
                // 本地页加载完成后清掉历史里的旧远程文档，防止跨拨号经返回键恢复旧页面。
                if (historyReset.markLocalLoaded()) runCatching { webView.clearHistory() }
                pushState()
                DiagLog.i(TAG, "onPageFinished: 本地连接页就绪")
                return
            }
            if (!WebNavigation.isRemoteHttp(url)) return
            if (!webVisible) {
                DiagLog.w(TAG, "onPageFinished: 本地页可见时忽略旧远程页面完成 page=${WebNavigation.pageKind(url)}")
                return
            }
            when (authState.onPageFinished(url)) {
                WebAuthState.PageOutcome.IGNORED -> {
                    DiagLog.w(TAG, "onPageFinished: 忽略（旧会话/认证失败/非当前基址）page=${WebNavigation.pageKind(url)}")
                }
                WebAuthState.PageOutcome.TOKEN_EXCHANGE -> {
                    DiagLog.i(TAG, "onPageFinished: token 交换中间页")
                }
                WebAuthState.PageOutcome.LOADED -> {
                    if (historyReset.markRemoteLoaded()) {
                        runCatching { webView.clearHistory() }
                        DiagLog.i(TAG, "onPageFinished: 已清空旧会话历史")
                    }
                    webView.tag = webAuth(authState.base)?.takeIf {
                        authState.matches(authState.base, it)
                    }?.documentBinding
                    WebZoom.applyTextZoom(webView, prefs)
                    WebZoom.applyScale(webView, prefs)
                    if (managerReady()) manager.clearWebError()
                    DiagLog.i(TAG, "onPageFinished: 远程页面加载完成 ack=true page=${WebNavigation.pageKind(url)}")
                }
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            if (view != null && view !== webView) return true
            val url = request?.url?.toString() ?: return false
            if (WebNavigation.isLocalPage(url) || url.startsWith("about:") || TunnelOrigin.isTunnel(url)) return false
            return openExternally(url)
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (!webViewUsable || (view != null && view !== webView)) return
            // 旧远程页面错误在本地可见或等待清 cookie 时不得影响本地/新会话。
            if (!webVisible || authState.isAwaitingNavigation) return
            if (request?.isForMainFrame != true) return
            if (error?.errorCode == -3 || error?.errorCode == ERROR_ABORTED) return
            val url = request.url?.toString().orEmpty()
            if (!WebNavigation.isRemoteHttp(url)) return
            if (!isCurrentSessionUrl(url)) return
            val msg = error?.description?.toString()?.ifBlank { "网络错误" } ?: "网络错误"
            DiagLog.w(TAG, "onReceivedError: code=${error?.errorCode} desc=$msg page=${WebNavigation.pageKind(url)}")
            if (managerReady()) manager.reportWebError("页面加载失败：$msg")
        }

        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, resp: WebResourceResponse?) {
            if (!webViewUsable || (view != null && view !== webView)) return
            // 旧远程页面错误在本地可见或等待清 cookie 时不得影响本地/新会话。
            if (!webVisible || authState.isAwaitingNavigation) return
            if (request?.isForMainFrame != true) return
            val url = request.url?.toString().orEmpty()
            if (!WebNavigation.isRemoteHttp(url)) return
            if (!isCurrentSessionUrl(url)) return
            val code = resp?.statusCode ?: 0
            DiagLog.w(TAG, "onReceivedHttpError: HTTP $code page=${WebNavigation.pageKind(url)}")
            if (code == 401 || code == 403) {
                handleAuthFailure()
            } else {
                if (managerReady()) manager.reportWebError("页面返回 HTTP $code")
            }
        }

        override fun onReceivedHttpAuthRequest(view: WebView?, handler: HttpAuthHandler?, host: String?, realm: String?) {
            if ((view != null && view !== webView) || !webVisible || authState.isAwaitingNavigation) {
                handler?.cancel()
                return
            }
            handler ?: return
            showAuthDialog(handler, host)
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            val crashed = view ?: return true
            DiagLog.e(TAG, "onRenderProcessGone: didCrash=${detail?.didCrash()} priority=${detail?.rendererPriorityAtExit()}")
            handleRendererGone(crashed)
            return true
        }
    }

    private fun buildChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest?) {
            request ?: return
            val origin = request.origin?.toString().orEmpty()
            val wantsMic = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true
            if (!wantsMic || !TunnelOrigin.isTunnel(origin)) {
                DiagLog.i(TAG, "页面权限请求：拒绝（page=${WebNavigation.pageKind(origin)}）")
                request.deny()
                return
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                DiagLog.i(TAG, "页面权限请求：放行麦克风")
                request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                return
            }
            pendingMicRequest?.deny()
            pendingMicRequest = request
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }

        override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
            msg ?: return false
            // DSH Web UI emits one CSS custom-state deprecation warning per pseudo-class; skip noise.
            if (msg.message().orEmpty().contains("Custom state pseudo classes are changing")) return true
            val level = msg.messageLevel()
            if (level == ConsoleMessage.MessageLevel.WARNING || level == ConsoleMessage.MessageLevel.ERROR) {
                val text = msg.message().orEmpty().replace('\n', ' ').take(300)
                val line = "页面 console $text @${WebNavigation.pageKind(msg.sourceId())}:${msg.lineNumber()}"
                if (level == ConsoleMessage.MessageLevel.ERROR) DiagLog.e(TAG, line) else DiagLog.w(TAG, line)
            }
            return true
        }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            if (view != null && view !== webView) return false
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val probe = WebView(this@MainActivity)
            probe.settings.javaScriptEnabled = false
            probe.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                    request?.url?.toString()?.let { openExternally(it) }
                    runOnUiThread { runCatching { probe.destroy() } }
                    return true
                }
                override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    runCatching { probe.destroy() }
                    return true
                }
            }
            transport.webView = probe
            resultMsg.sendToTarget()
            return true
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (!webViewUsable || (view != null && view !== webView)) return
            val bar = progressBar ?: return
            if (newProgress >= 100) bar.visibility = View.GONE else {
                bar.visibility = View.VISIBLE
                bar.progress = newProgress
            }
        }

        override fun onShowFileChooser(
            view: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?,
        ): Boolean {
            if (!webViewUsable || (view != null && view !== webView)) {
                filePathCallback?.onReceiveValue(null)
                return false
            }
            webFileCallback?.onReceiveValue(null)
            webFileCallback = filePathCallback
            val accepts = fileChooserParams?.acceptTypes?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            val wantsCamera = fileChooserParams?.isCaptureEnabled == true &&
                (accepts.isEmpty() || accepts.any { it.startsWith("image/") || it == "*" + "/" + "*" })
            if (wantsCamera) {
                val shot = captureIntentOrNull()
                if (shot != null && runCatching { startActivityForResult(shot, REQ_WEB_FILE) }.isSuccess) return true
                captureOutput = null
            }
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                if (accepts.size == 1 && !accepts[0].contains(",")) type = accepts[0] else {
                    type = "*" + "/" + "*"
                    if (accepts.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, accepts.toTypedArray())
                }
                if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            return try {
                startActivityForResult(intent, REQ_WEB_FILE)
                true
            } catch (e: Exception) {
                DiagLog.e(TAG, "onShowFileChooser: 打不开系统文件选择器：${e.message}")
                webFileCallback = null
                filePathCallback?.onReceiveValue(null)
                false
            }
        }
    }

    // ── local/remote navigation ────────────────────────────────────────────

    private fun managerReady(): Boolean = this::manager.isInitialized

    private fun isCurrentSessionUrl(url: String): Boolean {
        val expected = authState.base
        return expected.isEmpty() || WebNavigation.originOf(url) == expected
    }

    // ── local/remote navigation ────────────────────────────────────────────

    private fun loadLocalPage() {
        if (!alive.get() || !this::webView.isInitialized || !webViewUsable) return
        authState.onLocalPageStarted()
        webView.tag = null
        setWebVisible(false)
        localPageLoading = true
        localPageReady = false
        progressBar?.visibility = View.GONE
        runCatching { webView.settings.textZoom = 100 }
        runCatching { webView.stopLoading() }
        runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
        val bridge = NativeBridge()
        activeBridge = bridge
        runCatching { webView.addJavascriptInterface(bridge, BRIDGE_NAME) }
        runCatching { webView.loadUrl(WebNavigation.LOCAL_PAGE_URL) }
        DiagLog.i(TAG, "loadLocalPage")
    }

    private fun openRemote(base: String) {
        if (!alive.get() || !webViewUsable) return
        val auth = webAuth(base)
        val plan = authState.onOpen(
            base = base,
            auth = auth,
            currentUrl = webView.url.orEmpty(),
            remoteVisible = webVisible,
        )
        DiagLog.i(
            TAG,
            "openRemote: base=$base action=${plan.action} gen=${auth?.generation} tokenLen=${auth?.token?.length ?: 0}",
        )
        when (plan.action) {
            WebAuthState.OpenAction.NO_TICKET -> {
                DiagLog.w(TAG, "openRemote: 没有有效登录票，不导航")
                if (managerReady()) manager.reportWebError("无法获取登录令牌，请重试")
            }
            WebAuthState.OpenAction.STAY -> {
                DiagLog.i(TAG, "openRemote: 已在目标会话页面，不重载 base=$base")
            }
            WebAuthState.OpenAction.LOAD -> {
                if (plan.clearHistory) historyReset.arm()
                navigateRemote(plan.url)
            }
            WebAuthState.OpenAction.LOAD_AFTER_COOKIE_CLEAR -> {
                if (plan.clearHistory) historyReset.arm()
                clearCookiesThenLoad(plan.requestId)
            }
        }
    }

    private fun navigateRemote(url: String) {
        if (!alive.get() || !webViewUsable) return
        setWebVisible(true)
        webView.tag = null
        activeBridge = null
        localPageLoading = false
        localPageReady = false
        runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
        runCatching { webView.stopLoading() }
        progressBar?.visibility = View.VISIBLE
        runCatching { webView.loadUrl(url) }
    }

    /**
     * 异步清空共享 cookie jar，完成后再带新 token 导航；迟到的旧回调按 requestId 丢弃。
     * 清空失败或加载前发现的票已变化一律 fail closed（回本地报错），绝不带旧票硬导航。
     */
    private fun clearCookiesThenLoad(requestId: Long) {
        runOnUiThread {
            if (!alive.get()) return@runOnUiThread
            val failed = try {
                CookieManager.getInstance().removeAllCookies {
                    runOnUiThread {
                        if (!alive.get()) return@runOnUiThread
                        val pending = authState.onCookiesCleared(requestId) ?: return@runOnUiThread
                        // 清 cookie 期间用户可能已切主机，请求号不变也需要重新核对同一会话的票。
                        val fresh = webAuth(pending.base)
                        if (!authState.matches(pending.base, fresh)) {
                            authState.cancelPending()
                            DiagLog.w(TAG, "openRemote: 清 cookie 完成后登录票已变化，放弃本次导航")
                            if (managerReady()) manager.reportWebError("登录状态已变化，请重试")
                            return@runOnUiThread
                        }
                        DiagLog.i(TAG, "openRemote: cookie 已清空，开始换票导航")
                        navigateRemote(pending.url)
                    }
                }
                false
            } catch (e: Exception) {
                DiagLog.w(TAG, "openRemote: 清空 cookie 失败 ${e.javaClass.simpleName}: ${e.message}")
                true
            }
            if (failed) {
                val current = authState.onCookieClearFailed(requestId)
                if (current && managerReady()) manager.reportWebError("无法清空登录状态，请重试")
            }
        }
    }

    private fun showLocalFromWeb() {
        loadLocalPage()
    }

    private fun handleAuthFailure() {
        webView.tag = null
        when (authState.onAuthFailure()) {
            WebAuthState.AuthOutcome.GIVE_UP -> {
                DiagLog.w(TAG, "handleAuthFailure: 401 换票重试已达上限，回本地连接页")
                if (managerReady()) manager.reportWebError("认证失败：登录令牌无法换票，请检查电脑上的 dsh 是否在运行")
            }
            WebAuthState.AuthOutcome.RETRY -> {
                DiagLog.i(TAG, "handleAuthFailure: 401 换票重试 #${authState.authRetryCount}")
                if (managerReady()) manager.refreshTokenAndReloadWeb()
            }
        }
    }

    /** 用户显式要求打开远程页面/连接：解除 renderer 崩溃后的自动打开抑制。 */
    private fun allowRemoteOpen() {
        remoteOpenGate.allow()
        prefs.edit().putBoolean(KEY_REMOTE_OPEN_BLOCKED, false).apply()
    }

    /** renderer 崩溃后抑制自动打开远程页面，并持久化到下次 Activity 重建。 */
    private fun suppressRemoteOpen() {
        remoteOpenGate.suppress()
        prefs.edit().putBoolean(KEY_REMOTE_OPEN_BLOCKED, true).apply()
    }

    /** 释放编辑器里“已导入但未保存”的私钥；仍被主机引用或主机列表读取失败时保留。 */
    private fun releasePendingKey() {
        keyRequest++
        val path = pendingKeyPath ?: return
        pendingKeyPath = null
        deleteUnusedKey(path)
    }

    private fun deleteUnusedKey(path: String) {
        if (path.isBlank()) return
        // 必须用 HostStorage 快照：manager.hosts() 读取失败会返回空列表，可能误删仍被引用的私钥。
        val snapshot = runCatching { HostStorage.read(prefs) }.getOrNull()
        if (snapshot == null || snapshot.corrupt) {
            DiagLog.w(TAG, "释放私钥跳过：主机配置不可读")
            return
        }
        runCatching { KeyFiles.deleteUnused(filesDir, path, snapshot.hosts) }
            .onFailure { DiagLog.w(TAG, "释放私钥失败：${it.javaClass.simpleName}") }
    }

    private val bridgeListener = object : ConnectionManager.Listener {
        override fun onStateChanged() {
            runOnUiThread {
                if (!alive.get()) return@runOnUiThread
                if (!webVisible) {
                    if (!localPageLoading && !localPageReady) loadLocalPage()
                    else if (localPageReady) pushState()
                }
            }
        }

        override fun onOpenWeb(base: String) {
            runOnUiThread {
                if (!alive.get()) return@runOnUiThread
                if (!remoteOpenGate.isOpenAllowed) {
                    // renderer 崩溃后禁止自动重开远程页面，避免崩溃→重载循环；只留在本地等用户显式打开。
                    DiagLog.i(TAG, "onOpenWeb: renderer 崩溃后自动打开已抑制，保持本地连接页 base=$base")
                    if (!webVisible && localPageReady) pushState()
                    return@runOnUiThread
                }
                openRemote(base)
            }
        }

        override fun onShowLocal() {
            runOnUiThread { if (alive.get()) loadLocalPage() }
        }

        override fun onToast(message: String) {
            runOnUiThread {
                if (!alive.get()) return@runOnUiThread
                if (!webVisible && localPageReady) {
                    callLocalJs("window.DshUi&&DshUi.toast(${JSONObject.quote(message)})")
                } else Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        override fun onProbeResult(hostId: String, ok: Boolean, latencyMs: Long) {
            runOnUiThread {
                if (!alive.get() || webVisible || !localPageReady) return@runOnUiThread
                callLocalJs("window.DshUi&&DshUi.onProbe(${JSONObject.quote(hostId)},$ok,$latencyMs)")
            }
        }
    }

    private fun callLocalJs(js: String) {
        if (alive.get() && webViewUsable && !webVisible && localPageReady) {
            runCatching { webView.evaluateJavascript(js, null) }
        }
    }

    private fun pushState() {
        if (!managerReady()) return
        val state = buildStateJson()
        lastStateJson = state
        if (alive.get() && webViewUsable && !webVisible && localPageReady) {
            runCatching { webView.evaluateJavascript("window.DshUi&&DshUi.onState($state);", null) }
        }
    }

    private fun buildStateJson(): String {
        if (!managerReady()) return "{}"
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName?.toString() ?: "?" }.getOrDefault("?")
        val rust = runCatching { RustCore.version() }.getOrDefault("?")
        return manager.stateJson(version, rust)
    }

    // ── NativeBridge (local H5 only) ───────────────────────────────────────

    private fun onUiString(block: () -> String): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result = ""
        var err: Throwable? = null
        runOnUiThread {
            try {
                result = block()
            } catch (t: Throwable) {
                err = t
            } finally {
                latch.countDown()
            }
        }
        latch.await(4, TimeUnit.SECONDS)
        err?.let { throw it }
        return result
    }

    private fun onUiVoid(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            runOnUiThread(block)
        }
    }

    inner class NativeBridge {
        // A bridge from a previous document must not regain access on the next local load.
        private fun localOnly() = activeBridge === this && alive.get() && !webVisible

        private val checking = AtomicBoolean()
        private val webVersion = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()
        private val device = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} " +
            "(SDK ${Build.VERSION.SDK_INT})\nWebView ${webVersion ?: "?"}"

        @JavascriptInterface
        fun ready() {
            onUiVoid {
                if (!localOnly()) return@onUiVoid
                localPageReady = true
                pushState()
            }
        }

        @JavascriptInterface
        fun getState(): String = if (localOnly()) lastStateJson else "{}"

        @JavascriptInterface
        fun logClient(level: String, message: String): String {
            if (!localOnly()) return "{}"
            val text = message.replace('\n', ' ').take(1000)
            when (level.uppercase()) {
                "E" -> DiagLog.e(TAG, "H5: $text")
                "W" -> DiagLog.w(TAG, "H5: $text")
                else -> DiagLog.i(TAG, "H5: $text")
            }
            return "{}"
        }

        @JavascriptInterface
        fun refresh(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            pushState()
            lastStateJson
        }

        @JavascriptInterface
        fun saveHost(json: String): String = onUiString {
            if (!localOnly()) return@onUiString "{\"ok\":false,\"error\":\"仅连接页可用\"}"
            val result = manager.saveHost(json)
            // 保存成功后 H5 仍会调 discardKey；这里先释放待定导入文件（被主机引用则 KeyFiles 会保留），
            // 兼容保存触发本地页重载导致旧桥随后失效的情况。
            val saved = runCatching { JSONObject(result).optBoolean("ok") }.getOrDefault(false)
            if (saved) releasePendingKey()
            result
        }

        /** 私钥编辑器关闭时释放已导入但未保存的文件；保存过/仍被引用或主机列表不可读时保留。 */
        @JavascriptInterface
        fun discardKey(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            releasePendingKey()
            "{}"
        }

        @JavascriptInterface
        fun deleteHost(id: String): String = onUiString {
            if (!localOnly()) return@onUiString "{\"ok\":false}"
            manager.deleteHost(id)
        }

        @JavascriptInterface
        fun connectHost(id: String): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            allowRemoteOpen()
            manager.connectHost(id)
            "{}"
        }

        @JavascriptInterface
        fun connectActive(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            allowRemoteOpen()
            manager.connectActive()
            "{}"
        }

        @JavascriptInterface
        fun cancel(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            manager.cancel()
            "{}"
        }

        @JavascriptInterface
        fun disconnect(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            manager.disconnect()
            "{}"
        }

        @JavascriptInterface
        fun retry(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            allowRemoteOpen()
            manager.retry()
            "{}"
        }

        @JavascriptInterface
        fun openWeb(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            allowRemoteOpen()
            manager.openWeb()
            "{}"
        }

        @JavascriptInterface
        fun setAutoConnect(enabled: Boolean): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            manager.setAutoConnect(enabled)
            "{}"
        }

        @JavascriptInterface
        fun setNotify(enabled: Boolean): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            if (!enabled) {
                manager.setNotify(false)
                return@onUiString "{}"
            }
            val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                manager.setNotify(true)
            } else {
                pendingNotifyRequest = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            }
            "{}"
        }

        @JavascriptInterface
        fun pickKey(): String {
            onUiVoid {
                if (!localOnly()) return@onUiVoid
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*" + "/" + "*"
                }
                keyRequest++
                runCatching { startActivityForResult(intent, REQ_PICK_KEY) }
                    .onFailure { err ->
                        val msg = err.message.orEmpty()
                        callLocalJs("window.DshUi&&DshUi.onKeyPicked(false,'',''," + JSONObject.quote(msg) + ")")
                    }
            }
            return "{}"
        }

        @JavascriptInterface
        fun probeHost(id: String): String {
            onUiVoid {
                if (!localOnly()) return@onUiVoid
                manager.probeHost(id)
            }
            return "{}"
        }

        @JavascriptInterface
        fun resetKnownHosts(): String = onUiString {
            if (!localOnly()) return@onUiString "{\"ok\":false}"
            manager.resetKnownHosts()
        }

        @JavascriptInterface
        fun diagnostics(): String {
            if (!localOnly()) return ""
            val summary = diagnosticSummary(lastStateJson, device, app().lastTunnelError)
            return summary + "\n" + DiagLog.report()
        }

        @JavascriptInterface
        fun checkTunnel(): String {
            if (!localOnly()) return "{}"
            val tunnel = app().sshTunnel ?: return "{}"
            if (!checking.compareAndSet(false, true)) return "{\"busy\":true}"
            val base = tunnel.localBaseUrl
            Thread({
                val ok = runCatching { tunnel.isHealthy() }.getOrDefault(false)
                runOnUiThread {
                    checking.set(false)
                    if (!localOnly()) return@runOnUiThread
                    val result = when {
                        tunnel !== app().sshTunnel || tunnel.localBaseUrl != base -> "隧道已变化，请重新检测"
                        ok -> "隧道检测通过"
                        else -> "隧道检测失败"
                    }
                    DiagLog.i(TAG, result)
                    callLocalJs("window.DshUi&&DshUi.onTunnelCheck(${JSONObject.quote(result)})")
                }
            }, "diag-probe").apply { isDaemon = true; start() }
            return "{\"started\":true}"
        }

        @JavascriptInterface
        fun copyText(label: String, text: String): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            val ok = runCatching {
                val clipboard = getSystemService(ClipboardManager::class.java) ?: return@runCatching false
                val clip = ClipData.newPlainText(label.ifBlank { "DSH" }, text)
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                clipboard.setPrimaryClip(clip)
                true
            }.getOrDefault(false)
            "{\"ok\":$ok}"
        }
    }

    // ── renderer crash recovery ───────────────────────────────────────────

    /**
     * 渲染进程崩溃：丢弃不可复用的 WebView、重建新实例并回到本地连接页。
     * 同时抑制自动重开远程页面（持久化），只有用户显式 openWeb/connect/retry 才恢复；
     * 下次 Activity 重建时 onCreate 会走 manager.start(autoConnect = false)。
     */
    private fun handleRendererGone(crashed: WebView) {
        if (!this::webView.isInitialized || crashed !== webView) {
            // 旧 WebView 的迟到回调：只解除共享引用，不动当前页面。
            app().discardWebView(crashed)
            return
        }
        DiagLog.e(TAG, "renderer 进程崩溃：丢弃 WebView 并回本地连接页")
        authState.onRendererGone()
        historyReset.disarm()
        suppressRemoteOpen()
        releasePendingKey()
        activeBridge = null
        localPageLoading = false
        localPageReady = false
        progressBar?.visibility = View.GONE
        runCatching { webFileCallback?.onReceiveValue(null) }
        webFileCallback = null
        captureOutput = null
        runCatching { pendingMicRequest?.deny() }
        pendingMicRequest = null
        if (managerReady()) manager.markWebVisible(false)
        webViewUsable = false
        app().discardWebView(crashed)
        destroyCrashedWebView(crashed)
        if (!alive.get()) return
        val recreated = runCatching { recreateWebView() }
        if (recreated.isFailure) {
            DiagLog.e(TAG, "重建 WebView 失败：${recreated.exceptionOrNull()?.javaClass?.simpleName}")
            return
        }
        loadLocalPage()
    }

    private fun destroyCrashedWebView(view: WebView) {
        // 崩溃后的 WebView 不可复用：先摘掉回调/引用，再尽量销毁；任何一步失败都只记日志。
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.removeJavascriptInterface(BRIDGE_NAME) }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.webChromeClient = WebChromeClient() }
        runCatching { view.setDownloadListener(null) }
        runCatching { view.destroy() }
            .onFailure { DiagLog.w(TAG, "销毁崩溃 WebView 失败：${it.javaClass.simpleName}") }
    }

    private fun recreateWebView() {
        val view = app().obtainWebView(this)
        configureWebView(view)
        root.addView(view, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        webView = view
        webViewUsable = true
    }

    // ── Activity results / permissions ─────────────────────────────────────

    private fun captureIntentOrNull(): Intent? {
        val dir = File(cacheDir, "capture").apply { mkdirs() }
        val out = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", out)
        }.getOrNull() ?: return null
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val usable = intent.resolveActivity(packageManager) != null
        captureOutput = if (usable) out else null
        return if (usable) intent else null
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_WEB_FILE) {
            val cb = webFileCallback
            webFileCallback = null
            if (resultCode != RESULT_OK) {
                cb?.onReceiveValue(null)
                return
            }
            val shot = captureOutput
            val uris: Array<Uri>? = if (shot != null && shot.exists()) {
                runCatching {
                    arrayOf(FileProvider.getUriForFile(this, "$packageName.fileprovider", shot))
                }.getOrNull()
            } else {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            }
            captureOutput = null
            cb?.onReceiveValue(uris)
            return
        }
        if (requestCode == REQ_PICK_KEY) {
            val bridge = activeBridge ?: return
            val request = keyRequest
            if (resultCode != RESULT_OK) {
                callLocalJs("window.DshUi&&DshUi.onKeyPicked(false,'','')")
                return
            }
            val uri = data?.data
            if (uri == null) {
                callLocalJs("window.DshUi&&DshUi.onKeyPicked(false,'','','未选择私钥文件')")
                return
            }
            Thread {
                val outcome = runCatching {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException("读取私钥失败")
                    // KeyFiles 不负责关闭输入流；限长/空文件等异常由它抛出并清理半成品。
                    input.use { stream -> KeyFiles.importKey(filesDir, stream) }
                }
                runOnUiThread {
                    val file = outcome.getOrNull()
                    if (!alive.get() || activeBridge !== bridge || request != keyRequest || webVisible) {
                        if (file != null) deleteUnusedKey(file.absolutePath)
                        return@runOnUiThread
                    }
                    if (file != null) {
                        releasePendingKey()
                        pendingKeyPath = file.absolutePath
                        callLocalJs(
                            "window.DshUi&&DshUi.onKeyPicked(true," +
                                JSONObject.quote(file.absolutePath) + "," + JSONObject.quote(file.name) + ")"
                        )
                    } else {
                        val err = outcome.exceptionOrNull()
                        DiagLog.w(TAG, "导入私钥失败：${err?.javaClass?.simpleName}: ${err?.message}")
                        val msg = (err as? java.io.IOException)?.message?.takeIf { it.isNotBlank() } ?: "读取私钥失败"
                        callLocalJs("window.DshUi&&DshUi.onKeyPicked(false,'','',${JSONObject.quote(msg)})")
                    }
                }
            }.apply { name = "dsh-key-import"; isDaemon = true }.start()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_MIC -> {
                val req = pendingMicRequest
                pendingMicRequest = null
                val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                if (granted && req != null) {
                    req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    req?.deny()
                }
            }
            REQ_NOTIF -> {
                if (pendingNotifyRequest) {
                    pendingNotifyRequest = false
                    val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    manager.setNotify(granted)
                    if (!granted) bridgeListener.onToast("没有通知权限，已保持关闭")
                }
            }
        }
    }

    // ── WebView capabilities ───────────────────────────────────────────────

    private fun enqueueDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        val filename = runCatching { URLUtil.guessFileName(url, contentDisposition, mimeType) }.getOrDefault("dsh-download")
        DiagLog.i(TAG, "onDownloadStart: mime=$mimeType page=${WebNavigation.pageKind(url)}")
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType ?: "application/octet-stream")
                setTitle(filename)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let { addRequestHeader("Cookie", it) }
                userAgent?.takeIf { it.isNotBlank() }?.let { addRequestHeader("User-Agent", it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                else setDestinationInExternalFilesDir(this@MainActivity, Environment.DIRECTORY_DOWNLOADS, filename)
            }
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, "已开始下载 $filename", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            DiagLog.e(TAG, "下载转交失败：${e.message}")
            Toast.makeText(this, "下载失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternally(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme != "http" && uri.scheme != "https") return false
        return runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrElse {
            Toast.makeText(this, "打不开这个链接（没有可用的浏览器？）", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun showAuthDialog(handler: HttpAuthHandler, host: String?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val user = EditText(this).apply { hint = "用户名"; inputType = InputType.TYPE_CLASS_TEXT }
        val pass = EditText(this).apply { hint = "密码"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        box.addView(user)
        box.addView(pass)
        AlertDialog.Builder(this)
            .setTitle("需要登录 ${host.orEmpty()}")
            .setView(box)
            .setPositiveButton("登录") { _, _ -> handler.proceed(user.text.toString(), pass.text.toString()) }
            .setNegativeButton("取消") { _, _ -> handler.cancel() }
            .setOnCancelListener { handler.cancel() }
            .show()
    }

    // ── lifecycle / back / immersive ───────────────────────────────────────

    override fun onStart() {
        super.onStart()
        (application as? DshApp)?.onActivityStarted()
    }

    override fun onStop() {
        (application as? DshApp)?.onActivityStopped()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (webViewUsable) {
            webView.onResume()
            webView.resumeTimers()
        }
        val app = app()
        app.sshTunnel?.nudgeNow()
        app.syncEventsClient()
        if (webViewUsable && webVisible && WebNavigation.isRemoteHttp(webView.url)) {
            runCatching {
                webView.evaluateJavascript(
                    "window.dispatchEvent(new Event('offline'));setTimeout(function(){window.dispatchEvent(new Event('online'));},0);",
                    null
                )
            }
        } else {
            pushState()
        }
        DiagLog.i(
            TAG,
            "onResume: page=${WebNavigation.pageKind(if (webViewUsable) webView.url else null)} tunnel=${app.sshTunnel != null}"
        )
    }

    override fun onPause() {
        super.onPause()
        if (!webViewUsable) return
        webView.onPause()
        val busy = (application as? DshApp)?.pageBusy == true
        if (busy) DiagLog.i(TAG, "onPause: 页面正在生成，保留定时器")
        else webView.pauseTimers()
    }

    override fun onDestroy() {
        DiagLog.i(TAG, "onDestroy: isFinishing=$isFinishing")
        alive.set(false)
        activeBridge = null
        authState.cancelPending()
        if (managerReady()) manager.dispose()
        releasePendingKey()
        val app = application as? DshApp
        app?.releaseWebViewContext()
        if (this::webView.isInitialized && webViewUsable) {
            runCatching { webView.webViewClient = WebViewClient() }
            runCatching { webView.webChromeClient = WebChromeClient() }
            runCatching { webView.setDownloadListener(null) }
            runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
        }
        webViewUsable = false
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!webViewUsable) {
            moveTaskToBack(true)
            return
        }
        if (webVisible) {
            if (isImeVisible()) {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.hideSoftInputFromWindow(webView.windowToken, 0)
                return
            }
            if (historyReset.isPending) {
                // 新会话页面尚未加载完成：绝不 goBack 回到旧会话文档。
                DiagLog.i(TAG, "BACK: 新会话导航尚未完成，禁止回退旧历史 → 加载本地连接页")
                showLocalFromWeb()
                return
            }
            val history = webView.copyBackForwardList()
            val prevUrl = if (history.currentIndex > 0) history.getItemAtIndex(history.currentIndex - 1)?.url.orEmpty() else ""
            val prevIsCurrentSession = WebNavigation.originOf(prevUrl) == authState.base
            if (webView.canGoBack() && !WebNavigation.isLocalPage(prevUrl) &&
                !WebNavigation.hasTokenQuery(prevUrl) && prevIsCurrentSession
            ) {
                webView.goBack()
            } else {
                DiagLog.i(TAG, "BACK: 远程页面无当前会话历史（或上一页是本地/换票/旧会话页）→ 加载本地连接页")
                showLocalFromWeb()
            }
            return
        }
        if (!localPageReady) {
            moveTaskToBack(true)
            return
        }
        runCatching {
            webView.evaluateJavascript("(window.DshUi&&DshUi.handleBack)?DshUi.handleBack():false") { handled ->
                if (handled == "true") return@evaluateJavascript
                moveTaskToBack(true)
            }
        }.onFailure { moveTaskToBack(true) }
    }

    private fun isImeVisible(): Boolean {
        val r = android.graphics.Rect()
        webView.getWindowVisibleDisplayFrame(r)
        val screenH = resources.displayMetrics.heightPixels
        return screenH - r.bottom > screenH * 0.15
    }

    private fun applyWindowFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
    }

    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.post {
            val c = WindowInsetsControllerCompat(window, window.decorView)
            c.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val TAG = "DshHandheld"
        private const val BRIDGE_NAME = "DshNative"
        private const val UA_MARKER = " DSHHandheld"
        /** renderer 崩溃后禁止自动重开远程页面（直到用户显式打开/连接）。 */
        private const val KEY_REMOTE_OPEN_BLOCKED = "web_remote_open_blocked"
        private const val ERROR_ABORTED = -3
        private const val REQ_PICK_KEY = 2001
        private const val REQ_WEB_FILE = 2002
        private const val REQ_NOTIF = 2003
        private const val REQ_MIC = 2004
    }
}
