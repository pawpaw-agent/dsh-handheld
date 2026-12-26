package com.dshhandheld.app

import android.content.Context
import android.content.Intent
import com.dshhandheld.diag.DiagLog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshClient
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent

private const val NATIVE_TAG = "NativeClient"

private fun queryDisplayName(context: Context, uri: android.net.Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

/** Experimental native (Compose) mode: Rust dsh client + native session list/chat. */
class NativeClientActivity : ComponentActivity() {
    private var client: DshClient? = null

    /** 递增即代表 DshClient 被重建（401 自动换票或手动重试），UI 的 follow/events/list 流据此重启。 */
    var clientGeneration by mutableIntStateOf(0)
        private set

    /** 客户端重建代数：并发 401 只允许第一个失败请求真正换票/重建，其余请求复用新客户端重试。 */
    @Volatile
    private var clientEpoch = 0

    override fun onStart() {
        super.onStart()
        // 原生页也是前台可见页面：计入 DshApp.visibleActivities，避免前台回合结束仍弹通知。
        (application as? DshApp)?.onActivityStarted()
    }

    override fun onStop() {
        (application as? DshApp)?.onActivityStopped()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyImmersive()
        setContent {
            MobileDshRoot(this)
        }
    }

    /**
     * 沉浸式全屏（与连接屏 MainActivity 一致）：隐藏状态栏/导航栏，内容铺到屏幕边缘。
     * 按用户要求不做状态栏退避；Compose 侧仅保留左右与底部（键盘 IME）避让。
     */
    private fun applyImmersive() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.decorView.post {
            val c = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            c.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                   androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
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

    override fun onResume() {
        super.onResume()
        // 原生页在前台时也承担回前台检查：Rust nudge + 事件流对齐（与 MainActivity 同语义）。
        val app = application as? DshApp
        app?.sshTunnel?.nudgeNow()
        app?.syncEventsClient()
    }

    override fun onDestroy() {
        runCatching { client?.shutdown() }
        runCatching { client?.close() }
        client = null
        super.onDestroy()
    }

    @Synchronized
    private fun ensureClient(forceReconnect: Boolean = false, expectedEpoch: Int? = null): DshClient {
        if (forceReconnect && expectedEpoch != null && expectedEpoch != clientEpoch && client != null) {
            // 同一批 401 里，另一个请求已经换票并重建了客户端：直接复用，不再重复刷新 token。
            return client!!
        }
        if (forceReconnect) {
            runCatching { client?.shutdown() }
            runCatching { client?.close() }
            client = null
        }
        val existing = client
        if (existing != null) return existing
        val app = application as DshApp
        val tunnel = app.liveTunnel()
        val base = tunnel?.localBaseUrl ?: throw IllegalStateException("连接已断开，请回到连接屏重新连接")
        val prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        if (forceReconnect) {
            runCatching { app.refreshLaunchToken(tunnel) }
                .onFailure { DiagLog.w(NATIVE_TAG, "native: 刷新 launch token 失败：${it.message}") }
        }
        val token = SecurePrefs.getString(prefs, TokenFetcher.PREF_SERVER_TOKEN)?.trim().orEmpty()
        if (token.isEmpty()) throw IllegalStateException("还没有访问令牌，请先在连接屏连接一次")
        val created = DshClient.connect(base, token, "answer")
        client = created
        clientEpoch++
        if (forceReconnect) {
            runOnUiThread { clientGeneration++ }
        }
        return created
    }

    /** dsh 的 /connect cookie 会过期（实测约 20 分钟），RPC 返回 401/403 时刷新 token 并重建客户端后重试一次。 */
    private fun isUnauthorized(t: Throwable): Boolean = isAuthRefreshRequired(t)

    private fun <T> authed(block: (DshClient) -> T): T {
        val current = ensureClient()
        val epoch = clientEpoch
        try {
            return block(current)
        } catch (t: Throwable) {
            if (!isUnauthorized(t)) throw t
            DiagLog.w(NATIVE_TAG, "native: dsh API 会话失效（${t.message}），刷新 token 重建客户端后重试")
            return block(ensureClient(forceReconnect = true, expectedEpoch = epoch))
        }
    }

    /** 供原生 UI 的「重试」调用：强制刷新 token、重建 DshClient（并关闭旧 mux）。 */
    fun reconnectClient() {
        ensureClient(forceReconnect = true)
    }

    // ── 通用 Remote 入口（新移动 web 对齐 UI 的页面直接调用）────────────────

    /** 一元 Remote 调用；argsJson 必须是 JSON object；返回 `result.value` JSON。401/403 自动换票重试一次。 */
    fun rpcRaw(method: String, argsJson: String): String = authed { it.rpc(method, argsJson) }

    /** 原生插件页：读取当前 Loader 插件行（只读 + 启停能力）。 */
    fun listPlugins(): String = rpcEnvelopeRaw("pluginManager/listPlugins", "{}")

    /** 原生插件页：启停一个可寻址插件行；返回 ChangeResult envelope。 */
    fun setPluginEnabled(entryId: String, enabled: Boolean): String =
        rpcEnvelopeRaw("pluginManager/setPluginEnabled", JSONObject().put("id", entryId).put("enabled", enabled).toString())

    /** 原生插件页：读取已安装/内置/可发现的插件包（BundleInfo[]）。 */
    fun listPluginBundles(): String = rpcEnvelopeRaw("pluginManager/listBundles", "{}")

    /** 原生插件页：启停一个插件包层；返回 ChangeResult envelope。 */
    fun setPluginBundleEnabled(packageName: String, enabled: Boolean): String =
        rpcEnvelopeRaw("pluginManager/setBundleEnabled", JSONObject().put("name", packageName).put("enabled", enabled).toString())

    /** 原生插件页：读取插件包长说明（markdown/README），返回 BundleDetail envelope。 */
    fun readPluginBundleDetail(packageName: String, language: String = "zh-CN"): String =
        rpcEnvelopeRaw("pluginManager/readBundleDetail", JSONObject().put("name", packageName).put("language", language).toString())

    /** 原生插件页：卸载一个可移除的 profile 插件包，返回 ChangeResult envelope。 */
    fun removePluginBundle(packageName: String): String =
        rpcEnvelopeRaw("pluginManager/removeBundle", JSONObject().put("name", packageName).toString())

    /** 原生插件页：读取已安装 registry 插件包的较新版本列表。 */
    fun listPluginVersions(packageName: String): String =
        rpcEnvelopeRaw("pluginManager/listVersions", JSONObject().put("name", packageName).toString())

    /** 原生插件页：把已安装插件包更新到指定版本；approvedBuilds 非空时附带构建脚本授权。 */
    fun updatePluginBundle(packageName: String, version: String, approvedBuilds: List<String> = emptyList()): String {
        val options = JSONObject()
        if (approvedBuilds.isNotEmpty()) {
            options.put("approvedBuilds", JSONArray(approvedBuilds))
        }
        return rpcEnvelopeRaw("pluginManager/updateBundle", JSONObject().put("name", packageName).put("version", version).put("options", options).toString())
    }

    /** 原生插件页：安装前预检 spec（接受的 kind/name/version/bundle 或拒绝原因）。 */
    fun inspectPluginBundle(spec: String): String =
        rpcEnvelopeRaw("pluginManager/inspect", JSONObject().put("spec", spec).put("options", JSONObject()).toString())

    /** 原生插件页：安装插件包（npm 名/Git/本地路径）；approvedBuilds 非空时附带构建脚本授权。 */
    fun installPluginBundle(spec: String, approvedBuilds: List<String> = emptyList()): String {
        val options = JSONObject().put("enabled", true)
        if (approvedBuilds.isNotEmpty()) {
            options.put("approvedBuilds", JSONArray(approvedBuilds))
        }
        return rpcEnvelopeRaw("pluginManager/installBundle", JSONObject().put("spec", spec).put("options", options).toString())
    }

    /** 同 [rpcRaw]，但返回完整 `result` object（可读取 `ok:false,error.details`，如归档活动检查）。 */
    fun rpcEnvelopeRaw(method: String, argsJson: String): String = authed { it.rpcEnvelope(method, argsJson) }

    /** 打开任意 Remote 流（job/list、workspace/follow 等题外流；高频 terminal 流已 typed）。 */
    fun openRawStream(endpoint: String, argsJson: String = "{}"): DshStream = authed { it.openStream(endpoint, argsJson) }

    // ── typed Remote API（queue/inbox、workspaceFiles、terminal、commands、schedule）──

    fun searchWorkspaceFiles(
        sessionId: String,
        query: String,
        excludedPathsJson: String = "[]",
        includeHidden: Boolean = false,
        respectGitignore: Boolean = true,
    ): String = authed { it.workspaceFilesSearch(sessionId, query, excludedPathsJson, includeHidden, respectGitignore) }

    fun terminalEnvironment(sessionId: String): String = authed { it.terminalEnvironment(sessionId) }
    fun terminalShells(sessionId: String): String = authed { it.terminalShells(sessionId) }
    fun terminalList(sessionId: String): String = authed { it.terminalList(sessionId) }
    fun terminalCreate(sessionId: String, requestJson: String): String = authed { it.terminalCreate(sessionId, requestJson) }
    fun terminalClose(sessionId: String, terminalId: String): String = authed { it.terminalClose(sessionId, terminalId) }
    fun terminalRename(sessionId: String, terminalId: String, title: String): String =
        authed { it.terminalRename(sessionId, terminalId, title) }
    fun openTerminalWatch(sessionId: String): DshStream = authed { it.terminalWatch(sessionId) }
    fun openTerminalRetain(sessionId: String, terminalId: String): DshStream = authed { it.terminalRetain(sessionId, terminalId) }
    fun openTerminalAttach(sessionId: String, terminalId: String): DshStream = authed { it.terminalAttach(sessionId, terminalId) }

    fun openWorkspaceFollow(): DshStream = authed { it.workspaceFollow() }
    fun archiveSession(sessionId: String, stopActivity: Boolean = false): String =
        authed { it.workspaceArchiveSession(sessionId, stopActivity) }
    fun unarchiveSession(sessionId: String): String = authed { it.workspaceUnarchiveSession(sessionId) }
    fun pinSession(sessionId: String, pin: Boolean): String = authed { it.workspacePinSession(sessionId, pin) }

    fun settingsDescribe(): String = authed { it.settingsDescribe() }
    fun settingsMutate(namespace: String, opsJson: String, expectedRevision: Long?): String =
        authed { it.settingsMutate(namespace, opsJson, expectedRevision) }
    fun settingsUpdate(namespace: String, patchJson: String, expectedRevision: Long?): String =
        authed { it.settingsUpdate(namespace, patchJson, expectedRevision) }
    fun settingsOpenDocument(): String = authed { it.settingsOpenDocument() }
    fun modelsCatalog(): String = authed { it.modelsCatalog() }
    fun permissionPresetsCatalog(): String = authed { it.permissionPresetsCatalog() }
    fun permissionPresetsSet(sessionId: String, preset: String): String =
        authed { it.permissionPresetsSet(sessionId, preset) }
    fun agentPresetsList(): String = authed { it.agentPresetsList() }
    fun agentPresetsSelect(sessionId: String, agentPreset: String): String =
        authed { it.agentPresetsSelect(sessionId, agentPreset) }
    fun sessionSelectModel(sessionId: String, provider: String, model: String, reasoningEffort: String?): String =
        authed { it.sessionSelectModel(sessionId, provider, model, reasoningEffort?.takeIf { effort -> effort.isNotBlank() }) }

    /** 子智能体会话的模型选择：必须走 subagents/selectModelByUser（session/selectModel 拒绝 subagent）。 */
    fun subagentSelectModel(sessionId: String, provider: String, model: String, reasoningEffort: String?): String =
        rpcRaw("subagents/selectModelByUser", subagentSelectModelArgsJson(sessionId, provider, model, reasoningEffort))
    fun cotTranslationLimitsJson(): String = authed { it.cotTranslationLimits() }
    /** 通过 Host `workspace/create` 注册（或解析）一个已存在的目录；返回完整 RPC envelope 以读取业务错误。 */
    fun workspaceCreate(path: String): String = authed { c ->
        val request = JSONObject().put("path", path)
        c.rpcEnvelope("workspace/create", JSONObject().put("request", request).toString())
    }

    fun workspaceRename(workspaceId: String, title: String): String = authed { c ->
        val request = JSONObject().put("workspaceId", workspaceId).put("title", title)
        c.rpcEnvelope("workspace/rename", JSONObject().put("request", request).toString())
    }

    fun workspaceDelete(workspaceId: String): String = authed { c ->
        val request = JSONObject().put("workspaceId", workspaceId)
        c.rpcEnvelope("workspace/delete", JSONObject().put("request", request).toString())
    }

    fun directoryPickerList(path: String? = null): String = authed { c ->
        val args = JSONObject()
        if (path != null) args.put("path", path)
        c.rpcEnvelope("directoryPicker/list", args.toString())
    }

    fun directoryPickerCreateDirectory(path: String, name: String): String = authed { c ->
        val args = JSONObject().put("path", path).put("name", name)
        c.rpcEnvelope("directoryPicker/createDirectory", args.toString())
    }

    fun workspaceInsertBefore(workspaceId: String, beforeWorkspaceId: String?): String = authed { c ->
        val request = JSONObject().put("workspaceId", workspaceId)
        if (beforeWorkspaceId != null) request.put("beforeWorkspaceId", beforeWorkspaceId)
        c.rpcEnvelope("workspace/insertBefore", JSONObject().put("request", request).toString())
    }

    fun workspaceInsertSessionBefore(workspaceId: String, sessionId: String, beforeSessionId: String?): String = authed { c ->
        val request = JSONObject().put("workspaceId", workspaceId).put("sessionId", sessionId)
        if (beforeSessionId != null) request.put("beforeSessionId", beforeSessionId)
        c.rpcEnvelope("workspace/insertSessionBefore", JSONObject().put("request", request).toString())
    }

    fun workspaceArchiveAllSessions(workspaceId: String): String = authed { c ->
        val request = JSONObject().put("workspaceId", workspaceId)
        c.rpcEnvelope("workspace/archiveAllSessions", JSONObject().put("request", request).toString())
    }

    fun messageFeedbackList(sessionId: String): String = authed { c ->
        val request = JSONObject().put("sessionId", sessionId)
        c.rpc("messageFeedback/list", JSONObject().put("request", request).toString())
    }

    fun messageFeedbackPut(
        sessionId: String,
        messageId: String,
        rating: String,
        note: String?,
        category: String?,
        ifVersion: String?,
    ): String = authed { c ->
        val request = JSONObject().put("sessionId", sessionId).put("messageId", messageId)
            .put("rating", rating).put("ifVersion", ifVersion ?: JSONObject.NULL)
        if (note != null) request.put("note", note)
        if (category != null) request.put("category", category)
        c.rpc("messageFeedback/put", JSONObject().put("request", request).toString())
    }

    fun messageFeedbackDelete(sessionId: String, messageId: String, ifVersion: String): String = authed { c ->
        val request = JSONObject().put("sessionId", sessionId).put("messageId", messageId).put("ifVersion", ifVersion)
        c.rpc("messageFeedback/delete", JSONObject().put("request", request).toString())
    }

    fun sessionFeedbackRecord(sessionId: String, text: String?, category: String?): String = authed { c ->
        val request = JSONObject().put("sessionId", sessionId)
        if (text != null) request.put("text", text)
        if (category != null) request.put("category", category)
        c.rpc("sessionFeedback/record", JSONObject().put("request", request).toString())
    }



    fun openJobList(sessionId: String): DshStream = authed { it.jobList(sessionId) }
    fun openJobFollow(sessionId: String, jobId: String, from: Int): DshStream =
        authed { it.jobFollow(sessionId, jobId, from) }
    fun jobKill(sessionId: String, jobId: String): String = authed { it.jobKill(sessionId, jobId) }

    fun scheduleCatalog(): String = authed { it.scheduleCatalog() }
    fun scheduleCreate(requestJson: String): String = authed { it.scheduleCreate(requestJson) }
    fun scheduleEdit(requestJson: String): String = authed { it.scheduleEdit(requestJson) }
    fun scheduleRun(requestJson: String): String = authed { it.scheduleRun(requestJson) }
    fun scheduleHistory(id: String, limit: Int): String = authed { it.scheduleHistory(id, limit) }

    /** 读取 workspace/follow 的首个 baseline（items + archivedSessionIds + pinnedSessionIds）。 */
    fun loadWorkspaceSnapshot(timeoutMs: Int = 4_000): JSONObject {
        val stream = openWorkspaceFollow()
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val event = stream.next(500)
                if (event is DshStreamEvent.Timeout) continue
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                        val type = frame.optString("type")
                        if (type == "baseline") return frame.optJSONObject("value") ?: JSONObject()
                        if (type == "replace") return frame.optJSONObject("value") ?: JSONObject()
                    }
                    is DshStreamEvent.Error -> throw IllegalStateException("workspace/follow 错误：${event.code}: ${event.message}")
                    DshStreamEvent.End, DshStreamEvent.Closed -> throw IllegalStateException("workspace/follow 提前结束")
                    DshStreamEvent.Timeout -> Unit
                }
            }
            throw IllegalStateException("workspace/follow 等待 baseline 超时")
        } finally {
            runCatching { stream.shutdown() }
        }
    }

    /**
     * 下载工作区/交付文件到本机 `destPath`：先 `workspaceFiles/stat` 取绝对路径与 version，
     * 再走 Rust `GET /api/file?path&v`（Cookie 在 Rust 内部；401/403 触发自动换票重试）。
     */
    fun downloadWorkspaceFile(sessionId: String, path: String, destPath: String, maxBytes: Long = 50L * 1024 * 1024): String =
        authed { c ->
            val stat = JSONObject(c.workspaceFilesStat(sessionId, path))
            val abs = stat.optString("absolutePath")
            val version = stat.optString("version")
            if (abs.isEmpty()) throw IllegalStateException("文件不存在或不可访问")
            val size = stat.optLong("bytes", -1L)
            if (size > maxBytes) throw IllegalStateException("文件过大（${size / 1024 / 1024}MB），暂不支持下载")
            c.downloadFile(abs, version, destPath, maxBytes)
        }

    /** 通过 Host /api/session.markdown 读取当前会话 Markdown（含 8MB 上限）。 */
    fun fetchSessionMarkdown(sessionId: String): String = authed { c ->
        val route = "/api/session.markdown?sessionId=" + java.net.URLEncoder.encode(sessionId, "UTF-8")
        c.fetchRouteText(route, 8L * 1024 * 1024)
    }

    /** 通过 Host /api/session.export 下载当前会话树 ZIP 到 destPath（最多 128MB）。 */
    fun downloadSessionExport(sessionId: String, destPath: String): String = authed { c ->
        val route = "/api/session.export?sessionId=" + java.net.URLEncoder.encode(sessionId, "UTF-8") + "&includeDescendants=true"
        c.downloadRoute(route, destPath, 128L * 1024 * 1024)
    }

    /** 读取工作区文件文本的一页。 */
    fun readWorkspaceText(sessionId: String, path: String, offset: Int = 1, limit: Int = 4000): String =
        authed { c -> c.workspaceFilesRead(sessionId, path, offset, limit) }

    /** 列出工作区目录。 */
    fun listWorkspaceFiles(sessionId: String, path: String): String =
        authed { c -> c.workspaceFilesList(sessionId, path) }

    /** 读取一个 workspace/changes 事件宣告的改动文件摘要（GET /api/changes.summary；404 时抛错）。 */
    fun changesSummary(sessionId: String, seq: Long): String =
        authed { c -> c.changesSummary(sessionId, seq) }

    /** 读取某个改动文件的轮次首尾对比（GET /api/changes.diff；404 时抛错）。 */
    fun changesDiff(sessionId: String, seq: Long, index: Long): String =
        authed { c -> c.changesDiff(sessionId, seq, index) }

    /** 通过 Host officeKit/render 把 Office 文件转成 PDF 写入 destPath（multipart 二进制响应由 Rust 解析）。 */
    fun officeRenderPdf(sessionId: String, path: String, destPath: String): String =
        authed { c -> c.officeRender(sessionId, path, "foreground", destPath) }

    /** 订阅一个目录的 workspaceFiles/changes 流（ready / change；不递归）。 */
    fun openWorkspaceFilesChanges(sessionId: String, path: String): DshStream =
        authed { c ->
            c.openStream(
                "workspaceFiles/changes",
                JSONObject().put("workspaceFileScopeId", sessionId).put("path", path).toString(),
            )
        }

    fun loadSessions(includeSubagents: Boolean = false): List<NativeSessionItem> = authed { c ->
        val root = JSONObject(c.sessionList())
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSessionItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            parseSessionSummary(item)?.takeIf { includeSubagents || it.origin != "subagent" }?.let { result += it }
        }
        result.sortedByDescending { it.updatedAt }
    }

    fun searchSessions(query: String): List<NativeSearchItem> = authed { c ->
        val root = JSONObject(c.sessionSearch(query))
        val items = root.optJSONArray("items") ?: JSONArray()
        val result = ArrayList<NativeSearchItem>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val sessionId = jsonText(item, "sessionId")
            if (sessionId.isEmpty()) continue
            result += NativeSearchItem(sessionId, jsonText(item, "snippet"))
        }
        result
    }

    /** 读取 Markdown 消息中的图片：本机绝对/相对文件走 session 文件作用域下载，HTTP(S) 直接拉取；失败返回 null。 */
    fun loadMarkdownImage(sessionId: String, link: String): Bitmap? {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return runCatching {
                val connection = java.net.URL(trimmed).openConnection().apply {
                    connectTimeout = 8_000
                    readTimeout = 15_000
                }
                connection.getInputStream().use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 32 * 1024 * 1024) null else decodeBitmapBytesWithExif(bytes)
                }
            }.getOrNull()
        }
        return authed { c ->
            val stat = JSONObject(c.workspaceFilesStat(sessionId, trimmed))
            val absolute = stat.optString("absolutePath")
            val version = stat.optString("version")
            if (absolute.isEmpty()) return@authed null
            val bytes = stat.optLong("bytes", -1L)
            if (bytes > 32L * 1024 * 1024) return@authed null
            val dest = java.io.File(cacheDir, "md-images/" + System.nanoTime() + ".img")
            dest.parentFile?.mkdirs()
            try {
                c.downloadFile(absolute, version, dest.absolutePath, 32L * 1024 * 1024)
                decodeBitmapFileWithExif(dest)
            } finally {
                runCatching { dest.delete() }
            }
        }
    }

    fun loadImage(sessionId: String, attachmentJson: String): Bitmap? = authed { c ->
        val response = JSONObject(c.sessionAttachment(sessionId, attachmentJson))
        val data = response.optString("data")
        if (data.isEmpty()) null
        else {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            decodeBitmapBytesWithExif(bytes)
        }
    }

    fun openFollow(sessionId: String, parentSessionId: String? = null): DshStream {
        if (parentSessionId.isNullOrBlank()) return authed { it.sessionFollow(sessionId, false) }
        return openRawStream("session/follow", sessionFollowArgsJson(sessionId, parentSessionId, activate = false))
    }

    /** 思考过程机器翻译（web experimental cot-translation）：读取 Host 已接受的服务/语言/分片上限；未启用时抛出，调用方隐藏工具栏。 */
    internal fun cotTranslationLimits(): NativeCotTranslationConfig? = authed { c ->
        parseCotTranslationLimits(c.cotTranslationLimits())
    }

    /** 通过 Host translator 翻译一个完整思考片段；结果按 Session 持久缓存，失败抛出 Remote 错误。 */
    internal fun cotTranslationTranslate(sessionId: String, config: NativeCotTranslationConfig, text: String): String = authed { c ->
        val raw = c.cotTranslationTranslate(
            sessionId,
            text,
            config.effectiveTargetLanguage,
            config.provider,
        )
        parseCotTranslationValue(raw)
    }

    /** 列出当前会话 Agent 可用的 slash 指令（commands/list）；失败时抛出，由 UI 提示重试。 */
    internal fun loadCommands(sessionId: String): List<NativeCommandDescriptor> = authed { c ->
        val raw = c.commandsList(sessionId)
        val arr = JSONArray(raw)
        val result = ArrayList<NativeCommandDescriptor>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = jsonText(item, "name")
            if (name.isEmpty()) continue
            val input = item.optJSONObject("input")
            result += NativeCommandDescriptor(
                name = name,
                definitionId = jsonText(item, "definitionId"),
                description = jsonText(item, "description"),
                inputHint = input?.optString("hint")?.takeIf { it.isNotBlank() },
                acceptsAttachments = input?.optBoolean("attachments") == true,
            )
        }
        result
    }

    /** 执行一条 slash 指令（commands/execute）；返回 null 表示未知/格式不匹配（调用方保留草稿）。 */
    internal fun executeCommand(sessionId: String, line: String, attachments: JSONArray = JSONArray()): NativeCommandExecution? = authed { c ->
        val raw = c.commandsExecute(sessionId, line, attachments.toString())
        if (raw.trim() == "null") return@authed null
        val obj = JSONObject(raw)
        val result = obj.optJSONObject("result")
        val kind = result?.optString("kind").orEmpty()
        NativeCommandExecution(
            commandId = jsonText(obj, "commandId"),
            ok = kind != "error",
            text = result?.optString("text").orEmpty().trim(),
        )
    }

    fun sendPrompt(sessionId: String, text: String, mode: String = "queue", parentSessionId: String? = null): String {
        if (!parentSessionId.isNullOrBlank()) {
            val content = JSONArray().put(JSONObject().put("type", "text").put("text", text)).toString()
            val args = subagentPromptArgsJson(sessionId, content, mode, java.util.UUID.randomUUID().toString())
            return authed { it.rpc("subagents/prompt", args) }
        }
        return authed { it.sessionPrompt(sessionId, text, mode) }
    }

    fun sendPromptContent(sessionId: String, contentJson: String, mode: String = "queue", parentSessionId: String? = null): String {
        if (!parentSessionId.isNullOrBlank()) {
            val args = subagentPromptArgsJson(sessionId, contentJson, mode, java.util.UUID.randomUUID().toString())
            return authed { it.rpc("subagents/prompt", args) }
        }
        return authed { it.sessionPromptContent(sessionId, contentJson, mode) }
    }

    /** 修改一条排队消息：edit / remove / steer（session/updateQueue）。 */
    fun updateQueueItem(sessionId: String, itemId: String, actionJson: String): String =
        authed { c -> c.updateQueueItem(sessionId, itemId, actionJson) }

    private fun goalRefJson(goalId: String, revision: Long): JSONObject =
        JSONObject().put("id", goalId).put("revision", revision)

    fun goalGet(sessionId: String): String = authed { c ->
        c.rpcEnvelope("goals/get", JSONObject().put("agentId", sessionId).toString())
    }

    fun goalEdit(sessionId: String, goalId: String, revision: Long, objective: String, maxGoalRounds: Int? = null): String = authed { c ->
        val request = JSONObject().put("objective", objective)
        if (maxGoalRounds != null) request.put("maxGoalRounds", maxGoalRounds)
        val args = JSONObject()
            .put("agentId", sessionId)
            .put("ref", goalRefJson(goalId, revision))
            .put("request", request)
        c.rpcEnvelope("goals/edit", args.toString())
    }

    fun goalPause(sessionId: String, goalId: String, revision: Long): String = authed { c ->
        val args = JSONObject().put("agentId", sessionId).put("ref", goalRefJson(goalId, revision))
        c.rpcEnvelope("goals/pause", args.toString())
    }

    fun goalResume(sessionId: String, goalId: String, revision: Long): String = authed { c ->
        val args = JSONObject().put("agentId", sessionId).put("ref", goalRefJson(goalId, revision))
        c.rpcEnvelope("goals/resume", args.toString())
    }

    fun goalCreate(sessionId: String, objective: String, maxGoalRounds: Int? = null): String = authed { c ->
        val request = JSONObject().put("objective", objective)
        if (maxGoalRounds != null) request.put("maxGoalRounds", maxGoalRounds)
        val args = JSONObject().put("agentId", sessionId).put("request", request)
        c.rpcEnvelope("goals/create", args.toString())
    }

    fun goalComplete(sessionId: String, goalId: String, revision: Long): String = authed { c ->
        val args = JSONObject().put("agentId", sessionId).put("ref", goalRefJson(goalId, revision))
        c.rpcEnvelope("goals/complete", args.toString())
    }

    fun goalClear(sessionId: String, goalId: String, revision: Long): String = authed { c ->
        val args = JSONObject().put("agentId", sessionId).put("ref", goalRefJson(goalId, revision))
        c.rpcEnvelope("goals/clear", args.toString())
    }

    fun loadSessionProjections(sessionId: String): JSONObject? = authed { c ->
        runCatching { JSONObject(c.sessionProjections(sessionId)) }.getOrNull()
    }

    fun agentTeamSetEnabled(sessionId: String, enabled: Boolean): String = authed { c ->
        val args = JSONObject().put("agentId", sessionId).put("enabled", enabled)
        c.rpcEnvelope("agentTeams/setEnabled", args.toString())
    }

    /** 读取会话当前 inbox projection（排队/待插话对账兜底）；不可用返回 null。 */
    fun loadSessionInbox(sessionId: String): JSONObject? = authed { c ->
        c.sessionInbox(sessionId)?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
    }

    /** 读取「繁忙时的发送行为」（ui-conversation.busyEnter：queue / steer）；失败返回 null，由调用方保留已有值。 */
    fun loadBusyEnterMode(): String? = try {
        val root = JSONObject(settingsDescribe())
        var mode = "queue"
        val namespaces = root.optJSONArray("namespaces") ?: JSONArray()
        for (i in 0 until namespaces.length()) {
            val ns = namespaces.optJSONObject(i) ?: continue
            if (ns.optString("ns") == "ui-conversation") {
                val value = ns.optJSONObject("value") ?: continue
                mode = normalizeBusyEnter(value.optString("busyEnter"))
                break
            }
        }
        mode
    } catch (_: Throwable) {
        null
    }

    fun uploadFile(sessionId: String, dataBase64: String, name: String): String = authed { c ->
        val response = JSONObject(c.fileUpload(sessionId, dataBase64, name))
        val receiptId = response.optString("receiptId")
        if (receiptId.isEmpty()) throw IllegalStateException("fileUploads/upload did not return receiptId")
        receiptId
    }

    fun createSession(workspaceId: String?): String = authed { c ->
        val root = JSONObject(c.sessionCreate(null, workspaceId, null))
        val sessionId = root.optString("sessionId")
        if (sessionId.isEmpty()) throw IllegalStateException("session/create did not return sessionId")
        sessionId
    }

    fun loadWorkspaces(): List<NativeWorkspace> = authed { c ->
        val stream = c.openStream("workspace/follow", "{}")
        try {
            var waited = 0
            while (waited < 20) {
                val event = stream.next(500)
                if (event is DshStreamEvent.Timeout) {
                    waited++
                    continue
                }
                when (event) {
                    is DshStreamEvent.Item -> {
                        val frame = JSONObject(event.valueJson)
                        if (frame.optString("type") == "baseline") {
                            val items = frame.optJSONObject("value")?.optJSONArray("items") ?: JSONArray()
                            val result = ArrayList<NativeWorkspace>(items.length())
                            for (i in 0 until items.length()) {
                                val item = items.optJSONObject(i) ?: continue
                                val workspaceId = jsonText(item, "workspaceId")
                                if (workspaceId.isEmpty()) continue
                                val path = jsonText(item, "path")
                                result += NativeWorkspace(
                                    workspaceId = workspaceId,
                                    title = jsonText(item, "title").ifBlank { path },
                                    path = path,
                                )
                            }
                            return@authed result
                        }
                    }
                    DshStreamEvent.End, DshStreamEvent.Closed -> throw IllegalStateException("workspace/follow ended before baseline")
                    is DshStreamEvent.Error -> throw IllegalStateException("${event.code}: ${event.message}")
                    DshStreamEvent.Timeout -> Unit
                }
            }
            throw IllegalStateException("workspace/follow baseline timed out")
        } finally {
            runCatching { stream.shutdown() }
        }
    }

    fun cancelSession(sessionId: String, parentSessionId: String? = null): String {
        if (parentSessionId.isNullOrBlank()) return authed { it.sessionCancel(sessionId) }
        val raw = interruptSubagent(sessionId)
        val envelope = runCatching { JSONObject(raw) }.getOrNull()
        if (envelope?.optBoolean("ok", false) == true) return raw
        val message = envelope?.optJSONObject("error")?.optString("message").orEmpty().trim()
        throw IllegalStateException(message.ifBlank { "停止请求被拒绝" })
    }

    /** 子智能体会话停止必须走 subagents/interruptByUser（session/cancel 会被 Host 以 subagent ownership 拒绝）。 */
    fun interruptSubagent(sessionId: String): String =
        rpcEnvelopeRaw("subagents/interruptByUser", subagentInterruptArgsJson(sessionId))

    fun sessionRunning(sessionId: String): Boolean =
        authed { JSONObject(it.sessionState(sessionId)).optBoolean("running") }

    fun renameSession(sessionId: String, title: String): String = authed { c ->
        val root = JSONObject(c.sessionRename(sessionId, title))
        jsonText(root, "title").ifBlank { title }
    }

    fun forkSession(sessionId: String, atSeq: Long? = null): String = authed { c ->
        val root = JSONObject(c.sessionFork(sessionId, atSeq, null, null))
        val childId = root.optString("sessionId")
        if (childId.isEmpty()) throw IllegalStateException("session/fork did not return sessionId")
        childId
    }

    fun loadOlder(sessionId: String, beforeSeq: Long, parentSessionId: String? = null): String {
        if (parentSessionId.isNullOrBlank()) return authed { it.sessionEvents(sessionId, beforeSeq, null, 30) }
        return rpcRaw("session/events", sessionEventsArgsJson(sessionId, parentSessionId, beforeSeq, 30))
    }

    fun openEvents(): DshStream = authed { it.eventsStream() }

    fun answerEvent(clientId: String, eventId: String, outcome: String, valueJson: String?): String =
        authed { it.answerEvent(clientId, eventId, outcome, valueJson) }
}

data class NativeSessionItem(
    val sessionId: String,
    val title: String,
    val cwd: String,
    val running: Boolean,
    val blank: Boolean,
    val updatedAt: Long,
    val workingDirectory: String = cwd,
    val modelProvider: String = "",
    val model: String = "",
    val reasoningEffort: String = "",
    val permission: String = "",
    val agentPreset: String = "",
    val origin: String = "",
    val parentSessionId: String = "",
)

internal fun jsonText(obj: JSONObject?, key: String): String {
    if (obj == null || obj.isNull(key)) return ""
    val value = obj.optString(key, "").trim()
    return if (value == "null") "" else value
}

internal fun parseSessionSummary(item: JSONObject): NativeSessionItem? {
    val projections = item.optJSONObject("projections")?.optJSONObject("values")
    val title = jsonText(projections, "title")
    val sessionId = jsonText(item, "sessionId")
    if (sessionId.isEmpty()) return null
    val cwd = jsonText(item, "cwd")
    val selection = projections?.optJSONObject("modelSelection")?.optJSONObject("next")
        ?: projections?.optJSONObject("modelSelection")?.optJSONObject("lastUsed")
    val permissions = projections?.optJSONObject("permissions")
    return NativeSessionItem(
        sessionId = sessionId,
        title = title.ifEmpty { sessionId },
        cwd = cwd,
        running = item.optBoolean("running"),
        blank = item.optBoolean("blank"),
        updatedAt = item.optLong("updatedAt"),
        workingDirectory = jsonText(projections, "workingDirectory").ifEmpty { cwd },
        modelProvider = selection?.optString("provider", "").orEmpty(),
        model = selection?.optString("model", "").orEmpty(),
        reasoningEffort = selection?.optString("reasoningEffort", "").orEmpty(),
        permission = permissions?.optString("currentValue", "").orEmpty(),
        agentPreset = jsonText(projections, "agentPreset"),
        origin = jsonText(item, "origin").ifEmpty { jsonText(projections, "origin") },
        parentSessionId = jsonText(item, "parentSessionId").ifEmpty { jsonText(item, "parentId") },
    )
}

data class NativeWorkspace(val workspaceId: String, val title: String, val path: String, val sessionIds: List<String> = emptyList())

internal data class NativeCommandDescriptor(
    val name: String,
    val definitionId: String = "",
    val description: String = "",
    val inputHint: String? = null,
    val acceptsAttachments: Boolean = false,
)

internal data class NativeCommandExecution(
    val commandId: String,
    val ok: Boolean,
    val text: String,
)

data class NativePickedImage(val mime: String, val base64: String, val name: String)

data class NativePickedFile(val name: String, val base64: String)

data class NativeSearchItem(val sessionId: String, val snippet: String)

private val IMAGE_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
private const val MAX_FILE_BYTES = 4 * 1024 * 1024

data class NativeImageRef(val attachmentJson: String, val name: String)

data class NativeDeliverable(val path: String, val description: String)

data class NativeInteraction(val eventId: String, val kind: String, val request: JSONObject)

internal fun minRecordSeq(records: JSONArray?): Long? {
    if (records == null) return null
    var minimum: Long? = null
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        val event = record.optJSONObject("event") ?: continue
        val seq = event.optLong("seq", -1)
        if (seq <= 0) continue
        minimum = if (minimum == null) seq else minOf(minimum, seq)
    }
    return minimum
}

/**
 * 把 Host 的 api-session 系列通知应用到本地会话列表（与 Web api-session-controller 的列表 reducer 对齐）。
 * 状态/活动事件只改对应行；新增/移除的完整费用与 workspace 归属由 UI 收到事件后再拉一次权威快照补全。
 */
internal fun applySessionListEvent(
    sessions: List<NativeSessionItem>,
    eventName: String,
    args: JSONArray?,
): List<NativeSessionItem> {
    if (args == null) return sessions
    return when (eventName) {
        "api-session/added" -> {
            val summary = parseSessionSummary(args.optJSONObject(0) ?: return sessions) ?: return sessions
            if (summary.origin == "subagent") return sessions
            (listOf(summary) + sessions.filterNot { it.sessionId == summary.sessionId })
                .sortedByDescending { it.updatedAt }
        }
        "api-session/removed" -> {
            val id = args.optString(0)
            if (id.isEmpty()) sessions else sessions.filterNot { it.sessionId == id }
        }
        "api-session/status" -> {
            if (args.length() < 2) return sessions
            val id = args.optString(0)
            val running = args.optBoolean(1)
            sessions.map {
                if (it.sessionId == id) {
                    it.copy(running = running, blank = it.blank && !running)
                } else it
            }
        }
        "api-session/activity" -> {
            if (args.length() < 2) return sessions
            val id = args.optString(0)
            val updatedAt = args.optLong(1, 0L)
            sessions.map {
                if (it.sessionId == id) it.copy(updatedAt = maxOf(it.updatedAt, updatedAt))
                else it
            }.sortedByDescending { it.updatedAt }
        }
        else -> sessions
    }
}

internal data class NativeFileAttachment(
    val name: String,
    val bytes: Long = -1L,
)

internal data class ParsedContent(
    val text: String,
    val images: List<NativeImageRef>,
    val reasoning: String = "",
    val files: List<NativeFileAttachment> = emptyList(),
)

internal fun parseContent(message: JSONObject?): ParsedContent {
    if (message == null) return ParsedContent("", emptyList())
    val content = message.optJSONArray("content") ?: return ParsedContent("", emptyList())
    val out = StringBuilder()
    val reasoningOut = StringBuilder()
    val images = ArrayList<NativeImageRef>()
    val files = ArrayList<NativeFileAttachment>()
    for (i in 0 until content.length()) {
        val block = content.optJSONObject(i) ?: continue
        when (jsonText(block, "type")) {
            "text" -> out.append(jsonText(block, "text"))
            "image" -> {
                val attachment = block.optJSONObject("attachment")
                if (attachment != null) {
                    images += NativeImageRef(attachment.toString(), jsonText(attachment, "name"))
                } else {
                    out.append("[图片]")
                }
            }
            "file" -> {
                val attachment = block.optJSONObject("attachment")
                if (attachment != null) {
                    files += NativeFileAttachment(
                        name = jsonText(attachment, "name").ifBlank { "文件" },
                        bytes = attachment.optLong("bytes", -1L),
                    )
                } else {
                    out.append("[文件]")
                }
            }
            "reasoning" -> {
                val reasoning = jsonText(block, "text")
                if (reasoning.isNotEmpty()) reasoningOut.append(reasoning).append("\n")
            }
        }
    }
    return ParsedContent(out.toString().trim(), images, reasoningOut.toString().trim(), files)
}

internal fun titleFromRecord(record: JSONObject): String? {
    val event = record.optJSONObject("event") ?: return null
    if (event.optString("type") != "session/title") return null
    val title = jsonText(event.optJSONObject("data"), "title")
    return title.ifEmpty { null }
}

internal fun latestTitle(records: JSONArray?): String? {
    if (records == null) return null
    var title: String? = null
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        titleFromRecord(record)?.let { title = it }
    }
    return title
}
internal fun runningAfter(records: JSONArray?, initial: Boolean): Boolean {
    var running = initial
    if (records == null) return running
    for (i in 0 until records.length()) {
        val record = records.optJSONObject(i) ?: continue
        val event = record.optJSONObject("event") ?: continue
        when (event.optString("type")) {
            "turn/start" -> running = true
            "turn/end" -> running = false
        }
    }
    return running
}

/**
 * Whether a failed RPC/stream/token-exchange should trigger 401 recovery (refresh launch token + rebuild DshClient).
 * Typed Rust errors (Unauthorized/Forbidden) cover RPC 401/403, token exchange rejection, and mux handshake 403;
 * the substring fallbacks keep compatibility with older native libraries and wrapper exceptions.
 */
internal fun isAuthRefreshRequired(t: Throwable): Boolean {
    var cur: Throwable? = t
    var depth = 0
    while (cur != null && depth < 8) {
        if (cur is uniffi.dsh_core.DshException.Unauthorized || cur is uniffi.dsh_core.DshException.Forbidden) return true
        val msg = cur.message.orEmpty()
        if (msg.contains("HTTP 401") || msg.contains("HTTP 403") ||
            msg.contains("unauthorized", ignoreCase = true) ||
            msg.contains("token exchange rejected") ||
            msg.contains("session cookie")
        ) return true
        cur = cur.cause
        depth++
    }
    return false
}
