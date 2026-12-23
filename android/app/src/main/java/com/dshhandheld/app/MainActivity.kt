package com.dshhandheld.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.dshhandheld.core.RustCore
import com.dshhandheld.diag.DiagLog
import java.io.File
import java.io.FileOutputStream

/**
 * 连接屏（重新设计版）：
 *  - 视觉/交互全部由 Compose 页面 [NativeConnectScreen] 承担，状态只在 [ConnectController]；
 *  - 本 Activity 只做窗口沉浸、生命周期、系统入口（私钥文件选择、通知权限、剪贴板、启动原生页）与诊断文本收集；
 *  - 隧道/自动重试仍由 DshApp / Rust TunnelManager 持有；冷启动仍按 [StartupDecision]
 *    （隧道活着 → 原生页；自动连接开关开着且有可用主机 → 自动连；否则留在连接屏）。
 *  - 自动连接现在是一个显式偏好（连接设置 → 启动时自动连接），取消/断开不再偷偷改它。
 */
class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var controller: ConnectController

    private val keyPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPrivateKey(uri)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.setTurnNotify(true) else controller.onNotifyPermissionDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        applyImmersive()

        val app = application as DshApp
        controller = ConnectController(
            activity = this,
            app = app,
            prefs = prefs,
            openWorkspace = ::openWorkspace,
            pickKey = { runCatching { keyPicker.launch(arrayOf("*/*")) } },
            toggleNotify = ::toggleTurnNotify,
            copyDiagnostics = ::copyDiagnostics,
            buildDiagnostics = ::buildConnectDiagnostics,
        )
        setContent {
            DshMobileTheme(DshThemeMode.System) {
                NativeConnectScreen(state = controller.uiState, actions = controller.actions)
            }
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (controller.onBackPressed()) return
                    moveTaskToBack(true)
                }
            },
        )
        handleNotificationIntent(intent)
        val hadShare = handleShareIntent(intent)
        val hadNewChat = handleNewChatIntent(intent)
        val hadPlugins = handleOpenPluginsIntent(intent)
        val hadLastSession = handleOpenLastSessionIntent(intent)
        controller.start()
        if ((hadShare || hadNewChat || hadPlugins || hadLastSession) && (application as? DshApp)?.liveTunnel() != null) openWorkspace()
    }

    private fun openWorkspace() {
        startActivity(Intent(this@MainActivity, NativeClientActivity::class.java))
    }

    /** 通知携带的会话 id 暂存在 DshApp，等原生页加载会话后消费；清掉 extra 防止重建重放。 */
    private fun handleNotificationIntent(intent: Intent?) {
        val sessionId = intent?.getStringExtra(Notifier.EXTRA_SESSION_ID)?.trim().orEmpty()
        if (sessionId.isEmpty()) return
        (application as? DshApp)?.requestOpenSession(sessionId)
        intent?.removeExtra(Notifier.EXTRA_SESSION_ID)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val hadSession = intent.getStringExtra(Notifier.EXTRA_SESSION_ID).orEmpty().isNotBlank()
        handleNotificationIntent(intent)
        val hadShare = handleShareIntent(intent)
        val hadNewChat = handleNewChatIntent(intent)
        val hadPlugins = handleOpenPluginsIntent(intent)
        val hadLastSession = handleOpenLastSessionIntent(intent)
        if (!hadSession && !hadShare && !hadNewChat && !hadPlugins && !hadLastSession) return
        // 隧道仍活着就直接回到原生页；隧道已断开时停留在连接屏（待重新连接成功后
        // finishConnected 会打开原生页，期间打开的会话 id/分享草稿/新会话/插件/上次会话请求留在 DshApp 等待消费）。
        if ((application as? DshApp)?.liveTunnel() != null) openWorkspace()
    }

    /** Launcher 快捷方式「插件管理」：写入 DshApp 后清 action 防止重建重放。 */
    private fun handleOpenPluginsIntent(intent: Intent?): Boolean {
        if (intent == null || !isOpenPluginsAction(intent.action)) return false
        (application as? DshApp)?.requestOpenPlugins()
        intent.action = Intent.ACTION_MAIN
        return true
    }

    /** Launcher 快捷方式「上次会话」：有偏好记录就请求打开，否则请求新会话回首页。 */
    private fun handleOpenLastSessionIntent(intent: Intent?): Boolean {
        if (intent == null || !isOpenLastSessionAction(intent.action)) return false
        val app = application as? DshApp
        val last = app?.lastSessionId().orEmpty()
        if (last.isNotBlank()) app?.requestOpenSession(last) else app?.requestNewConversation()
        intent.action = Intent.ACTION_MAIN
        return true
    }

    /** Launcher 快捷方式「新建会话」：写入 DshApp 后清 action 防止重建重放。 */
    private fun handleNewChatIntent(intent: Intent?): Boolean {
        if (intent == null || !isNewChatAction(intent.action)) return false
        (application as? DshApp)?.requestNewConversation()
        intent.action = Intent.ACTION_MAIN
        return true
    }

    /** 接收其他应用的 ACTION_SEND 文本/图片或 PROCESS_TEXT 文本，暂存为原生首页草稿；清除 extra 防止重建重放。 */
    private fun handleShareIntent(intent: Intent?): Boolean {
        if (intent == null || !isSharedDraftAction(intent.action)) return false
        val sendText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        val text = sharedDraftText(intent.action, sendText, processText)
        @Suppress("DEPRECATION")
        val stream = if (intent.action == ACTION_SHARE_SEND) intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri else null
        val image = stream?.let { uri ->
            runCatching {
                readImageFromUri(
                    context = this,
                    uri = uri,
                    rawMimeHint = intent.type?.takeIf { it.startsWith("image/") },
                    fallbackName = "shared-image",
                )
            }.getOrNull()
        }
        if (stream != null && image == null) {
            Toast.makeText(this, "无法读取分享的图片", Toast.LENGTH_SHORT).show()
        }
        val delivered = text.isNotBlank() || image != null
        if (delivered) (application as? DshApp)?.requestSharedDraft(text, image)
        intent.removeExtra(Intent.EXTRA_TEXT)
        if (intent.hasExtra(Intent.EXTRA_PROCESS_TEXT)) intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
        @Suppress("DEPRECATION")
        intent.removeExtra(Intent.EXTRA_STREAM)
        return delivered
    }

    override fun onResume() {
        super.onResume()
        DiagLog.i(TAG, "onResume: tunnel=" + (application as DshApp).sshTunnel?.localBaseUrl)
        controller.onForeground()
    }

    override fun onStart() {
        super.onStart()
        (application as? DshApp)?.onActivityStarted()
    }

    override fun onStop() {
        (application as? DshApp)?.onActivityStopped()
        super.onStop()
    }

    override fun onDestroy() {
        DiagLog.i(TAG, "onDestroy: isFinishing=" + isFinishing + "（隧道由 DshApp 持有，不随 Activity 销毁）")
        controller.dispose()
        super.onDestroy()
    }

    private fun toggleTurnNotify(want: Boolean) {
        if (!want) {
            controller.setTurnNotify(false)
            return
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        if (granted) controller.setTurnNotify(true) else notificationPermission.launch(permission)
    }

    /** 私钥文件选择结果：原样拷贝到应用私有目录（OpenSSH / PEM 由 Rust 核心解析，带口令也可用）。 */
    private fun importPrivateKey(uri: Uri) {
        Thread {
            val dest = File(filesDir, "ssh_private_key")
            val ok = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                dest.exists() && dest.length() > 0L
            } catch (e: Exception) {
                DiagLog.w(TAG, "读取私钥失败：" + e.javaClass.simpleName + ": " + e.message)
                false
            }
            runOnUiThread { controller.onKeyImported(dest.absolutePath, ok) }
        }.apply { name = "ssh-key-import"; isDaemon = true }.start()
    }

    private fun copyDiagnostics(text: String) {
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("dsh-handheld 诊断信息", text))
        Toast.makeText(this, "已复制 " + text.length + " 字", Toast.LENGTH_SHORT).show()
    }

    /** 诊断正文（后台线程组装；SshTunnel.isHealthy 会阻塞）。 */
    private fun buildConnectDiagnostics(): String {
        val app = application as DshApp
        val tunnel = app.sshTunnel
        val retry = app.currentRetryState()
        val active = SshConfig.load(prefs)
        return buildString {
            append("── 上次退出 ──\n")
            append(DiagLog.lastExitSummary ?: "（无记录：首次运行，或系统低于 Android 11）")
            append("\n\n── 当前状态 ──\n")
            append("版本       ").append(pkgVer()).append('\n')
            append("Rust 核心  ").append(RustCore.version()).append('\n')
            append("自动连接   ").append(prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, true)).append('\n')
            append("当前电脑   ")
            if (active != null) append(active.label).append("（").append(active.user).append("@").append(active.host).append(":").append(active.port).append("）")
            else append("（无）")
            append('\n')
            append("主机数量   ").append(SshHosts.list(prefs).size).append('\n')
            append("隧道基址   ").append(tunnel?.localBaseUrl ?: "（无）")
            if (tunnel != null) append("   健康=").append(tunnel.isHealthy())
            append('\n')
            append("自动重试   ").append(retry.attempt).append(" 次（0 = 不在重试），nextInMs=")
                .append(if (retry.nextAtMs > 0L) retry.nextAtMs - SystemClock.elapsedRealtime() else 0L)
                .append('\n')
            append("上次错误   ").append(app.lastTunnelError ?: "（无）").append('\n')
            append("\n── 本次运行日志（").append(DiagLog.stats()).append("）──\n")
            append(DiagLog.snapshot().ifEmpty { "（空）" }).append('\n')
            val tail = DiagLog.persistedTail()
            if (tail.isNotEmpty()) {
                append("\n── 磁盘日志尾部（含上一次运行）──\n").append(tail).append('\n')
            }
        }
    }

    private fun pkgVer(): String = try {
        "v" + packageManager.getPackageInfo(packageName, 0).versionName
    } catch (_: Exception) {
        "v?"
    }

    /** 沉浸式全屏（与原生页一致）：隐藏状态栏/导航栏，内容铺到屏幕边缘，仅保留左右/底部与键盘避让。 */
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

    private companion object {
        const val TAG = "DshHandheld"
    }
}
