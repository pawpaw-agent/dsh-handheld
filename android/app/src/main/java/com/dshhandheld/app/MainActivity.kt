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
import java.io.FileOutputStream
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

    private var localPageReady = false
    private var localPageLoading = false
    @Volatile private var webVisible = false
    private var tokenAck = false
    private var authFailed = false
    private var authReloads = 0
    @Volatile private var lastStateJson = "{}"
    @Volatile private var activeBridge: NativeBridge? = null

    private var webFileCallback: ValueCallback<Array<Uri>>? = null
    private var captureOutput: File? = null
    private var pendingMicRequest: PermissionRequest? = null
    private var pendingNotifyRequest = false

    private var progressBar: android.widget.ProgressBar? = null

    private fun app(): DshApp = application as DshApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alive.set(true)
        prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        applyWindowFlags()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val app = app()
        webView = app.obtainWebView(this).apply {
            (parent as? ViewGroup)?.removeView(this)
            if (!settings.userAgentString.contains(UA_MARKER)) {
                settings.userAgentString = settings.userAgentString + " " + UA_MARKER
            }
            settings.apply {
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
            webViewClient = buildWebViewClient()
            webChromeClient = buildChromeClient()
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                enqueueDownload(url, userAgent, contentDisposition, mimeType)
            })
        }
        root.addView(webView, FrameLayout.LayoutParams(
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
        val currentRemoteBase = if (currentUrl.startsWith("http")) originOf(currentUrl) else ""
        val savedWebVisible = prefs.getBoolean(ConnectionManager.PREF_WEB_VISIBLE, false)
        val retainRemote = live != null && savedWebVisible && currentRemoteBase == live.localBaseUrl

        manager = ConnectionManager(app, prefs, bridgeListener)
        if (retainRemote) {
            webVisible = true
            tokenAck = true
            manager.markWebVisible(true)
            webView.removeJavascriptInterface(BRIDGE_NAME)
            DiagLog.i(TAG, "onCreate: 保留远程 WebView base=$currentRemoteBase")
            manager.start()
        } else {
            webVisible = false
            manager.markWebVisible(false)
            loadLocalPage()
            manager.start()
        }
        DiagLog.i(TAG, "onCreate: webVisible=$webVisible page=${pageKind(currentUrl)} live=${live?.localBaseUrl}")
    }

    private fun buildWebViewClient(): WebViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            url ?: return
            if (url.startsWith(LOCAL_URL)) {
                webVisible = false
                manager.markWebVisible(false)
                localPageLoading = true
                localPageReady = false
                authFailed = false
            } else if (url.startsWith("http")) {
                webVisible = true
                activeBridge = null
                manager.markWebVisible(true)
                localPageLoading = false
                localPageReady = false
                progressBar?.visibility = View.VISIBLE
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            progressBar?.visibility = View.GONE
            url ?: return
            if (url.startsWith(LOCAL_URL)) {
                localPageLoading = false
                localPageReady = true
                webVisible = false
                manager.markWebVisible(false)
                pushState()
                DiagLog.i(TAG, "onPageFinished: 本地连接页就绪")
                return
            }
            if (!url.startsWith("http")) return
            if (authFailed) {
                DiagLog.w(TAG, "onPageFinished: 主框架认证失败，保留 authFailed page=${pageKind(url)}")
                return
            }
            authReloads = 0
            if (!url.contains("?token=")) {
                tokenAck = true
                DiagLog.i(TAG, "onPageFinished: 远程页面加载完成 ack=true page=${pageKind(url)}")
                WebZoom.applyTextZoom(webView, prefs)
                WebZoom.applyScale(webView, prefs)
                manager.clearWebError()
            } else {
                DiagLog.i(TAG, "onPageFinished: token 交换中间页")
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url?.toString() ?: return false
            if (url.startsWith(LOCAL_URL) || url.startsWith("about:") || TunnelOrigin.isTunnel(url)) return false
            return openExternally(url)
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request?.isForMainFrame != true) return
            if (error?.errorCode == -3 || error?.errorCode == ERROR_ABORTED) return
            val url = request.url?.toString().orEmpty()
            if (!url.startsWith("http")) return
            val msg = error?.description?.toString()?.ifBlank { "网络错误" } ?: "网络错误"
            DiagLog.w(TAG, "onReceivedError: code=${error?.errorCode} desc=$msg page=${pageKind(url)}")
            manager.reportWebError("页面加载失败：$msg")
        }

        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, resp: WebResourceResponse?) {
            if (request?.isForMainFrame != true) return
            val url = request.url?.toString().orEmpty()
            if (!url.startsWith("http")) return
            val code = resp?.statusCode ?: 0
            DiagLog.w(TAG, "onReceivedHttpError: HTTP $code page=${pageKind(url)}")
            if (code == 401 || code == 403) {
                authFailed = true
                handleAuthFailure()
            } else {
                manager.reportWebError("页面返回 HTTP $code")
            }
        }

        override fun onReceivedHttpAuthRequest(view: WebView?, handler: HttpAuthHandler?, host: String?, realm: String?) {
            handler ?: return
            showAuthDialog(handler, host)
        }
    }

    private fun buildChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest?) {
            request ?: return
            val origin = request.origin?.toString().orEmpty()
            val wantsMic = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true
            if (!wantsMic || !TunnelOrigin.isTunnel(origin)) {
                DiagLog.i(TAG, "页面权限请求：拒绝（page=${pageKind(origin)}）")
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
                val line = "页面 console $text @${pageKind(msg.sourceId())}:${msg.lineNumber()}"
                if (level == ConsoleMessage.MessageLevel.ERROR) DiagLog.e(TAG, line) else DiagLog.w(TAG, line)
            }
            return true
        }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val probe = WebView(this@MainActivity)
            probe.settings.javaScriptEnabled = false
            probe.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                    request?.url?.toString()?.let { openExternally(it) }
                    runOnUiThread { runCatching { probe.destroy() } }
                    return true
                }
            }
            transport.webView = probe
            resultMsg.sendToTarget()
            return true
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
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

    private fun loadLocalPage() {
        if (!alive.get()) return
        webVisible = false
        localPageLoading = true
        localPageReady = false
        manager.markWebVisible(false)
        progressBar?.visibility = View.GONE
        webView.settings.textZoom = 100
        webView.stopLoading()
        webView.removeJavascriptInterface(BRIDGE_NAME)
        val bridge = NativeBridge()
        activeBridge = bridge
        webView.addJavascriptInterface(bridge, BRIDGE_NAME)
        webView.loadUrl(LOCAL_URL)
        DiagLog.i(TAG, "loadLocalPage")
    }

    private fun openRemote(base: String) {
        if (base.isBlank()) return
        val current = webView.url.orEmpty()
        if (webVisible && current.startsWith("http") && originOf(current) == base && !authFailed) {
            DiagLog.i(TAG, "openRemote: 已在目标基址，不重载 $base")
            return
        }
        webVisible = true
        activeBridge = null
        localPageLoading = false
        localPageReady = false
        manager.markWebVisible(true)
        authFailed = false
        webView.removeJavascriptInterface(BRIDGE_NAME)
        val token = SecurePrefs.getString(prefs, TokenFetcher.PREF_SERVER_TOKEN)?.trim().orEmpty()
        val needsToken = token.isNotEmpty() && !tokenAck
        if (needsToken) {
            DiagLog.i(TAG, "openRemote: 清空 cookie jar 后重新换 token")
            CookieManager.getInstance().removeAllCookies(null)
        }
        prefs.edit().putString(KEY_LAST_URL, base).apply()
        val url = if (needsToken) "$base/?token=$token" else base
        DiagLog.i(TAG, "openRemote: url=$base ack=$tokenAck tokenLen=${token.length} needsToken=$needsToken")
        webView.loadUrl(url)
    }

    private fun showLocalFromWeb() {
        webVisible = false
        manager.markWebVisible(false)
        loadLocalPage()
    }

    private fun handleAuthFailure() {
        if (authReloads >= 2) {
            manager.reportWebError("认证失败：登录令牌无法换票，请检查电脑上的 dsh 是否在运行")
            return
        }
        authReloads++
        authFailed = true
        tokenAck = false
        DiagLog.i(TAG, "handleAuthFailure: 401 换票重试 #$authReloads")
        manager.refreshTokenAndReloadWeb()
    }

    private val bridgeListener = object : ConnectionManager.Listener {
        override fun onStateChanged() {
            runOnUiThread {
                if (!alive.get()) return@runOnUiThread
                if (!webVisible) {
                    if (!localPageLoading && !localPageReady) loadLocalPage() else pushState()
                }
            }
        }

        override fun onOpenWeb(base: String) {
            runOnUiThread { if (alive.get()) openRemote(base) }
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
        if (alive.get() && !webVisible && localPageReady) webView.evaluateJavascript(js, null)
    }

    private fun pushState() {
        val state = buildStateJson()
        lastStateJson = state
        if (alive.get() && !webVisible && localPageReady) {
            webView.evaluateJavascript("window.DshUi&&DshUi.onState($state);", null)
        }
    }

    private fun buildStateJson(): String {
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
            manager.saveHost(json)
        }

        @JavascriptInterface
        fun deleteHost(id: String): String = onUiString {
            if (!localOnly()) return@onUiString "{\"ok\":false}"
            manager.deleteHost(id)
        }

        @JavascriptInterface
        fun connectHost(id: String): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
            manager.connectHost(id)
            "{}"
        }

        @JavascriptInterface
        fun connectActive(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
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
            manager.retry()
            "{}"
        }

        @JavascriptInterface
        fun openWeb(): String = onUiString {
            if (!localOnly()) return@onUiString "{}"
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
            if (resultCode != RESULT_OK) {
                callLocalJs("window.DshUi&&DshUi.onKeyPicked(false,'','')")
                return
            }
            val uri = data?.data ?: return
            val dir = File(filesDir, "ssh_keys").apply { mkdirs() }
            val dest = File(dir, "key-${System.currentTimeMillis()}")
            Thread {
                val ok = try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dest).use { output -> input.copyTo(output) }
                    }
                    dest.exists() && dest.length() > 0L
                } catch (e: Exception) {
                    DiagLog.w(TAG, "导入私钥失败：${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                runOnUiThread {
                    val js = if (ok) {
                        "window.DshUi&&DshUi.onKeyPicked(true,${JSONObject.quote(dest.absolutePath)},${JSONObject.quote(dest.name)})"
                    } else {
                        "window.DshUi&&DshUi.onKeyPicked(false,'','读取私钥失败')"
                    }
                    callLocalJs(js)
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
        DiagLog.i(TAG, "onDownloadStart: mime=$mimeType page=${pageKind(url)}")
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
        webView.onResume()
        webView.resumeTimers()
        val app = app()
        app.sshTunnel?.nudgeNow()
        app.syncEventsClient()
        if (webVisible && webView.url?.startsWith("http") == true) {
            webView.evaluateJavascript(
                "window.dispatchEvent(new Event('offline'));setTimeout(function(){window.dispatchEvent(new Event('online'));},0);",
                null
            )
        } else {
            pushState()
        }
        DiagLog.i(TAG, "onResume: page=${pageKind(webView.url)} tunnel=${app.sshTunnel != null}")
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        val busy = (application as? DshApp)?.pageBusy == true
        if (busy) DiagLog.i(TAG, "onPause: 页面正在生成，保留定时器")
        else webView.pauseTimers()
    }

    override fun onDestroy() {
        DiagLog.i(TAG, "onDestroy: isFinishing=$isFinishing")
        alive.set(false)
        activeBridge = null
        if (::manager.isInitialized) manager.dispose()
        val app = application as? DshApp
        app?.releaseWebViewContext()
        if (::webView.isInitialized) {
            webView.webViewClient = WebViewClient()
            webView.webChromeClient = WebChromeClient()
            webView.setDownloadListener(null)
            webView.removeJavascriptInterface(BRIDGE_NAME)
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webVisible) {
            if (isImeVisible()) {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.hideSoftInputFromWindow(webView.windowToken, 0)
                return
            }
            val history = webView.copyBackForwardList()
            val prevUrl = if (history.currentIndex > 0) history.getItemAtIndex(history.currentIndex - 1)?.url.orEmpty() else ""
            if (webView.canGoBack() && !prevUrl.startsWith(LOCAL_URL)) {
                webView.goBack()
            } else {
                DiagLog.i(TAG, "BACK: 远程页面无历史（或上一页是本地连接页）→ 加载本地连接页")
                showLocalFromWeb()
            }
            return
        }
        if (!localPageReady) {
            moveTaskToBack(true)
            return
        }
        webView.evaluateJavascript("(window.DshUi&&DshUi.handleBack)?DshUi.handleBack():false") { handled ->
            if (handled == "true") return@evaluateJavascript
            moveTaskToBack(true)
        }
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

    private fun pageKind(url: String?): String = when {
        url.isNullOrBlank() -> "empty"
        url.startsWith(LOCAL_URL) -> "local"
        TunnelOrigin.isTunnel(url) -> "tunnel"
        else -> "other"
    }

    private fun originOf(url: String): String = runCatching {
        val u = Uri.parse(url)
        "${u.scheme}://${u.authority}"
    }.getOrDefault("")

    companion object {
        private const val TAG = "DshHandheld"
        private const val LOCAL_URL = "file:///android_asset/ui/index.html"
        private const val BRIDGE_NAME = "DshNative"
        private const val UA_MARKER = " DSHHandheld"
        private const val KEY_LAST_URL = "url"
        private const val ERROR_ABORTED = -3
        private const val REQ_PICK_KEY = 2001
        private const val REQ_WEB_FILE = 2002
        private const val REQ_NOTIF = 2003
        private const val REQ_MIC = 2004
    }
}
