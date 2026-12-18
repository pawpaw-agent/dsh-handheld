package com.dshhandheld.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Spinner
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import com.dshhandheld.protocol.SshTunnel
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import com.dshhandheld.core.RustCore
import com.dshhandheld.diag.DiagLog

/**
 * dsh-handheld 连接屏 —— **仅原生**版：
 *
 *  WebView 降级壳已于 2026-12-18 移除，本 Activity 只负责：
 *    - SSH 连接屏（主机/凭据表单、①②③ 引导、自动重试倒计时、通知开关、诊断页）；
 *    - 连接成功后的唯一去向：打开原生 Compose 界面 [NativeClientActivity]；
 *    - 冷启动判定（[StartupDecision]）：隧道仍活着 → 直接打开原生；有自动连接标记
 *      （[DshApp.PREF_AUTO_CONNECT]，或迁移旧版 `prefs["url"]`）且配置可用 → 自动拨号；
 *      否则停留连接屏；
 *    - 显式「断开连接」/取消连接/删除主机清掉自动连接标记（冷启动不再自动重拨）。
 *
 *  SSH 隧道由 [DshApp] 统一持有：经 sshd 本地端口转发访问，服务端视角为回环，
 *  配置平面（settings/credentials/…）全解锁 —— 官方文档认可的合规远程路径。
 *  回前台只转发一次 Rust 看门狗 nudge（不再自跑探针/强制重建）。
 *
 *  视觉：全 App 黑白色调 —— 与启动图标一致。
 */
class MainActivity : Activity() {
    /** FrameLayout 根容器（连接屏、主机切换进度/失败入口、诊断页都挂在这里）。 */
    private lateinit var root: FrameLayout
    private var connectView: View? = null
    /** 诊断信息页（机内取证）的容器与正文；见 [showDiagPage]。 */
    private var diagView: View? = null
    private var diagBody: TextView? = null

    /**
     * 隧道事件订阅。隧道由 DshApp 统一持有，回调改为广播，本 Activity 只订阅。
     * onDestroy 必须反注册（观察者持有 Activity 引用）。
     */
    private val tunnelObserver = object : DshApp.TunnelObserver {
        override fun onTunnelBaseChanged(base: String) {
            onUi {
                // 原生页/事件流各自跟随 Base 更新（DshApp 已同步事件流并唤醒原生页恢复）；
                // 连接屏这里只刷新状态块，不做任何 WebView/令牌页动作。
                DiagLog.i(TAG, "隧道基址更新：$base（连接屏刷新状态）")
                refreshConnectState()
            }
        }

        /**
         * 隧道可用性变了（看门狗重建失败、拨号失败、被断开…）。
         *
         * 修的是审计 H5：**这条路径原先只写日志** —— 隧道死了而 `sshTunnel` 还在，
         * 连接屏就一直显示「已连上电脑」，点主按钮打开的是死界面，只有切前后台才自愈。
         * 现在：不可用时把状态块刷新成「未连接」并在状态条上说明一句，可用时同样刷新。
         */
        override fun onTunnelAliveChanged(alive: Boolean) {
            onUi {
                if (!alive) status("连接断了，请重新连接")
                refreshConnectState()
            }
        }

        /**
         * 自动重试状态变了：更新连接屏那行倒计时（以及错误页副标题的追加行）。
         *
         * 回调本身来自 DshApp 的主线程 post，这里仍走 [onUi] —— 与另外两个回调同一写法，
         * 实例已销毁时直接丢弃。
         */
        override fun onRetryStateChanged(attempt: Int, nextAtMs: Long, lastError: String?) {
            onUi {
                if (lastError != null) {
                    DiagLog.i(TAG, "自动重试：attempt=$attempt 上次失败原因=$lastError")
                }
                applyRetryState(attempt, nextAtMs)
                // 序列结束（拨通了 / 用户断开了）：把上一轮失败留下的红字与 ①②③ 一起收掉，
                // 否则自动重拨成功之后，连接屏会一边写「已连上电脑」一边挂着红色的失败行。
                if (attempt == 0) {
                    connectFailed = false
                    refreshConnectState()
                }
            }
        }

        /**
         * 初始失败后由 DshApp 自动重试拨通：补上手动连接成功时同样的 token/落盘/开屏流程。
         * 原先这里只有 onRetryStateChanged(0)，界面会停在「连接中…」且不打开原生界面。
         */
        override fun onAutoRetryConnected(cfg: SshConfig, base: String) {
            onUi {
                DiagLog.i(TAG, "自动重试成功：补完连接流程 base=$base")
                completeAutoRetryConnection(cfg, base)
            }
        }
    }
    /** 底部状态条上「一次性提示」的定时器（见 [notice]）。写下一句时会把它作废。 */
    private var statusHide: Runnable? = null

    private var statusView: TextView? = null
    private var sshKeyPathInput: EditText? = null
    /** 把一条主机配置填进连接屏表单；切换主机时表单也要跟上，否则重连用的是上一台。 */
    private var applyHostToFormAction: ((SshConfig) -> Unit)? = null
    /** 连接屏是否处于「新主机」态（下拉选中了 `＋ 新建主机…`）。连接落库时据此决定新建还是更新。 */
    private var sshNewHostMode = false
    /**
     * 主按钮的动作（连接流程）。存一份是为了「切换主机」能自动重连 ——
     * 那段流程定义在主机选择行**之后**，局部函数在前面调不到。
     */
    private var connectAction: (() -> Unit)? = null
    /** 多主机快速切换 UI（HostSwitcher.kt）：底部弹层、切换进度、失败「换一台」。 */
    private var hostSwitcher: HostSwitcherUi? = null

    // ── 连接屏（状态优先版）的引用：见 [createConnectView] ────────────────
    /** 贴底动作区那一个主按钮（文案与动作随相位/隧道状态变）。 */
    private var connectMainBtn: Button? = null
    /** 「断开连接」文字链（隧道活着才显示；旧版是与主按钮同权重的整宽按钮）。 */
    private var disconnectLink: TextView? = null
    /** 状态块：色点 + 一句话 + 目标行。 */
    private var heroDot: View? = null
    private var heroTitle: TextView? = null
    private var heroSub: TextView? = null
    /** ①②③ 进度行容器（连接中，以及刚失败还没重试时显示）。 */
    private var progressBlock: View? = null
    /** 连接设置卡：摘要行（折叠时）+ 展开/收起动作 + 表单本体。 */
    private var settingsSummary: TextView? = null
    private var settingsAction: TextView? = null
    private var formBody: View? = null
    /** 表单滚动容器：校验失败要把对应的输入框滚进视野，需要它算偏移。 */
    private var connectScroll: ScrollView? = null
    private var connectContent: LinearLayout? = null

    // ── 自动重试状态的显示（部署在 DshApp：拨号失败后自己按退避重拨）──────────
    /** 连接屏状态块下面那行：「连接失败 · 第 3 次重试，24 秒后」。不重试时 GONE（不占位）。 */
    private var retryLine: TextView? = null
    /** 当前重试状态（DshApp 的镜像；[retryAttempt] = 0 表示不在重试）。 */
    private var retryAttempt = 0
    /** 下一次自动拨号的时刻（[SystemClock.elapsedRealtime] 基准；0 = 正在拨号）。 */
    private var retryNextAt = 0L

    // 通知开关（连接屏「任务完成时提醒我」）：权限回调要回来改它，故留一份引用。
    private var notifSwitchView: android.widget.Switch? = null
    private var notifSwitchListener: android.widget.CompoundButton.OnCheckedChangeListener? = null
    private var refreshNotifHintView: (() -> Unit)? = null

    // ①②③ 连接进度行（引导流程；null = 界面未构造/非引导状态）
    private var stepGuideLine1: TextView? = null
    private var stepGuideLine2: TextView? = null
    private var stepGuideLine3: TextView? = null

    /** 连接进行中守卫：防连点「连接」并发多个隧道/多次设置回调。 */
    private val connecting = AtomicBoolean(false)

    private lateinit var prefs: android.content.SharedPreferences

    // ── 生命周期契约：本实例排的工作不得活在实例之外 ──────────────────────
    /**
     * 本 Activity 实例是否仍然存活。`onDestroy` 置 false。
     *
     * 存在的理由：本 Activity 起的工作（隧道拨号、token 抓取、自动重试回调）跑在后台线程或
     * 延时队列上，**可能在本实例销毁之后才回来**。而它们回来时要改的东西是**共享的**——
     * 自动连接标记、以及 DshApp 持有的隧道。一个已死实例去改这些状态，
     * 就是「用户已经离开连接屏，界面却突然自己变化」这类问题的来源。
     */
    private val alive = AtomicBoolean(true)

    /**
     * 由本 Activity 拥有的主线程 Handler。
     *
     * 用它而不是把回调挂在别的长生命周期对象上：销毁时一句
     * `removeCallbacksAndMessages(null)` 就干净了。
     */
    private val ui = Handler(Looper.getMainLooper())

    /** 回主线程执行，但**仅在本实例仍存活时**；销毁后迟到的回调直接丢弃。 */
    private fun onUi(block: () -> Unit) {
        ui.post { if (alive.get()) block() }
    }

    // ── 界面状态（单一真相）────────────────────────────────────────────────
    /**
     * 连接屏内部的相位（0.1.10 起由「三步向导」改为「状态优先」）。
     *
     * 旧版是三张互斥显示的卡片（选模式 / 填表 / 连接中），用户要按「下一步」走完流程；
     * 现在只有一条主线：状态块常在，表单收进可折叠的「连接设置」卡，主按钮随相位换文案。
     *
     * 取值不是「用户走到哪一步」而是「这一屏现在该长什么样」：
     *  - [IDLE]   常态：看状态 + 一个主按钮（表单折叠）
     *  - [EDIT]   用户主动在改配置（表单展开）
     *  - [CONNECTING] 正在连（进度行 + 主按钮变「取消连接」）
     */
    private enum class ConnectPhase { IDLE, EDIT, CONNECTING }

    private var connectPhase = ConnectPhase.IDLE

    /**
     * 上一次连接尝试是否以失败告终。
     *
     * 它**不是**一个独立相位：失败后主按钮要回到「连上并打开…」（＝重试），但 ①②③ 里那条
     * 红色的失败原因得留在屏幕上给用户看。用一个布尔把它与相位解耦，比加一个
     * `FAILED` 相位再在两个相位间同步按钮文案简单。
     */
    private var connectFailed = false

    /**
     * 连接尝试计数：每次「连接 / 取消 / 断开」自增。
     *
     * 拨号线程与它的 `onUi` 回调要拿它比对 —— 用户取消之后，那条仍在飞的拨号会走到
     * 「隧道建立失败」分支，把 `已取消连接` 覆盖成 `隧道建立失败（检查 SSH…）`，
     * 甚至在极端时序下把界面改写。作废靠代数，不靠取消标志位。
     */
    private var connectAttempt = 0

    /**
     * 等隧道真的释放（`liveTunnel() == null`）再执行 [then]，上限 [timeoutMs]。
     *
     * 为什么要等：切主机 = 换一台电脑，必须先等旧隧道拆干净才能建新的 —— 否则可能
     * 新旧并存，或新拨号被旧连接挡掉。此前这里是个固定 700ms 的魔法延时。
     *
     * 轮询读的是内存里的一个字段（`liveTunnel()`），10ms 一次，开销可忽略；
     * 超时**也**执行 [then]（不能把用户卡住），但会把「等了多久/是否超时」写进日志。
     */
    private fun waitTunnelReleasedThen(timeoutMs: Long, then: () -> Unit) {
        val start = android.os.SystemClock.elapsedRealtime()
        fun poll() {
            val waited = android.os.SystemClock.elapsedRealtime() - start
            if ((application as DshApp).liveTunnel() == null) {
                DiagLog.i(TAG, "等待隧道释放：用了 ${waited}ms（已释放）")
                then(); return
            }
            if (waited >= timeoutMs) {
                DiagLog.w(TAG, "等待隧道释放：超时 ${waited}ms，仍继续（隧道可能仍在）")
                then(); return
            }
            ui.postDelayed({ poll() }, 10)
        }
        poll()
    }

    /**
     * 切相位。**唯一**改动「表单展开/收起、进度行显示与否」的地方。
     *
     * @param resetGuide 是否把 ①②③ 进度行复位。只有「主动回到连接屏」（[showConnectScreen]）
     *   需要复位——进度行是上一轮连接的残留，不复位会出现「连接中…」却早已连上的矛盾画面；
     *   而在连接中与常态之间来回时**不能**复位，否则刚跑出来的「✓ 已连上」会被抹掉。
     */
    private fun showPhase(phase: ConnectPhase, resetGuide: Boolean = false) {
        if (connectPhase != phase) DiagLog.i(TAG, "connectPhase: $connectPhase → $phase（resetGuide=$resetGuide）")
        connectPhase = phase
        // 开始改配置就不该再挂着上一轮的红字：那条 ① 行说的是「这次尝试失败了」，
        // 用户已经在动手改，它只会误导。
        if (phase == ConnectPhase.EDIT) connectFailed = false
        if (resetGuide) resetGuideLines()
        syncConnectUi()
    }

    /**
     * 把连接屏三块（状态块 / 表单 / 主按钮）按当前事实重画一遍。
     *
     * 单一入口：此前「主按钮文案」「按钮可见性」「状态文案」由 4 处各自设置，
     * 于是出现了「连接中却显示回到网页」（那一下会切到上一轮的旧界面，而隧道正在重建）。
     * 现在所有分支都只读事实（相位、失败标志、隧道），不记忆上一次画了什么。
     */
    /**
     * 连接屏交互决策的输入事实 —— **唯一取法**。
     *
     * `syncConnectUi`（画）、`onBackPressed`（BACK 语义）、主机下拉（能否切换）三处共用它，
     * 判据写在 [ConnectDecisions] 里并有单测。此前这三处各自内联，于是「切主机」漏了
     * 连接中守卫（见 ConnectDecisions.hostSwitchAllowed 的注释）。
     */
    private fun connectFacts() = ConnectFacts.of(
        tunneled = (application as DshApp).liveTunnel() != null,
        connecting = connectPhase == ConnectPhase.CONNECTING && !connectFailed,
        failed = connectFailed,
        formOpen = connectPhase == ConnectPhase.EDIT,
    )

    private fun syncConnectUi() {
        val f = connectFacts()

        formBody?.visibility = if (connectPhase == ConnectPhase.EDIT) View.VISIBLE else View.GONE
        settingsSummary?.visibility = if (connectPhase == ConnectPhase.EDIT) View.GONE else View.VISIBLE
        settingsAction?.text = if (connectPhase == ConnectPhase.EDIT) "收起" else "修改 ›"
        progressBlock?.visibility =
            if (ConnectDecisions.showProgress(f)) View.VISIBLE else View.GONE

        // A1：标题按**隧道事实优先**（ConnectDecisions.hero 的注释里记了那次矛盾屏）。
        val (title, dotColor) = when (ConnectDecisions.hero(f)) {
            HeroState.CONNECTING -> "连接中…" to UiKit.WARN
            HeroState.TUNNELED -> "已连上电脑" to UiKit.OK
            HeroState.FAILED -> "连不上你的电脑" to COL_ERROR
            HeroState.IDLE -> "未连接" to COL_DIM
        }
        heroTitle?.text = title
        heroDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        heroSub?.text = heroSubtitle(f.tunneled)

        connectMainBtn?.text = ConnectDecisions.primaryLabel(f)
        disconnectLink?.visibility = if (f.tunneled) View.VISIBLE else View.GONE
        hostSwitcher?.onConnectFacts(f)
    }

    /**
     * 状态块下面那行小字：报**电脑**，不报隧道在手机这一头的地址。
     *
     * 原来连着的时候这里显示 `http://127.0.0.1:3080`。那是从实现出发的（它确实是当前在用的
     * 东西），但从用户出发是错的：**127.0.0.1 是手机自己**，看一眼只会让人以为「连到了本机」；
     * 而且它是术语 —— README 里写着连接屏刻意不出现 SSH / 端口 / 令牌。用户想确认的是
     * 「我连的是哪台电脑」，那就该看到那台电脑。
     *
     * 隧道的本地基址没有丢：诊断页（连接屏右上「诊断」）里一直有它，那才是排障该去的地方。
     */
    private fun heroSubtitle(tunneled: Boolean): String {
        val saved = SshConfig.load(prefs)
        if (saved == null || !saved.isComplete) {
            // 区分「从来没配过」与「配置在、但解不开」（审计 L2）：后者是密钥失效/密文损坏，
            // 用户需要知道「要重新填」而不是以为 App 自己忘了。
            if (SecurePrefs.lastUndecryptableKey == SshConfig.PREF_KEY) {
                return "保存的连接配置无法解密，请重新填写"
            }
            return "还没配置过"
        }
        // SSH 端口是 22 就不写出来：默认值写出来只是噪音（dsh 端口同理，见设置卡摘要）
        val port = if (saved.port == SshConfig.DEFAULT_SSH_PORT) "" else ":${saved.port}"
        return if (tunneled) "${saved.user}@${saved.host}$port"
        else "上次连的是 ${saved.user}@${saved.host}$port"
    }

    // ── 自动重试状态的显示（重拨由 DshApp 的退避引擎做，这里只画）──────────────

    /**
     * 重试倒计时：每秒刷一次那行字。
     *
     * 用本 Activity 的 [ui] Handler，onDestroy 里的 removeCallbacksAndMessages(null)
     * 一并撤销 —— 不为一个倒计时再起一条线程。
     */
    private val retryTicker = object : Runnable {
        override fun run() {
            renderRetryLine()
            if (retryAttempt > 0) ui.postDelayed(this, 1_000L)
        }
    }

    /**
     * 接住 DshApp 的重试状态：记下来、立刻画一次、需要时起重试倒计时。
     *
     * 下一次拨号的**时刻**由 DshApp 给（[DshApp.TunnelRetryState]），界面只负责把它画成
     * 「还剩几秒」—— 这样 Activity 中途重建也不会显示错位的倒计时。
     */
    private fun applyRetryState(attempt: Int, nextAtMs: Long) {
        retryAttempt = attempt
        retryNextAt = nextAtMs
        ui.removeCallbacks(retryTicker)
        renderRetryLine()
        if (retryAttempt > 0) ui.postDelayed(retryTicker, 1_000L)
    }

    /** 画重试那一行（连接屏状态块下面）。文案只由事实算（attempt / nextAt）。 */
    private fun renderRetryLine() {
        val text = retryLineText()
        retryLine?.let { v ->
            v.text = text ?: ""
            v.visibility = if (text == null) View.GONE else View.VISIBLE
        }
    }

    /**
     * 重试那一行的文案；null = 不在重试（调用方据此隐藏）。
     *
     * 剩余秒数**向上取整**：显示「1 秒后」时确实还剩不足 1 秒，而不是已经到点的「0 秒后」。
     * 到点后（nextAt 已清成 0，或已过触发时刻）改说「正在拨号」—— 那一下最长要 90s，
     * 用户至少知道 App 在动，而不是倒计时停在 0。
     */
    private fun retryLineText(): String? {
        if (retryAttempt <= 0) return null
        val left = retryNextAt - SystemClock.elapsedRealtime()
        if (retryNextAt <= 0L || left <= 0L) {
            return "连接失败 · 第 $retryAttempt 次重试，正在拨号…"
        }
        return "连接失败 · 第 $retryAttempt 次重试，${(left + 999L) / 1_000L} 秒后"
    }

    private companion object {
        const val TAG = "DshHandheld"

        /** 旧版 WebView 壳写下的启动 URL 键；只用于冷启动迁移与显式清理（新流程不再写它）。 */
        const val PREF_LEGACY_URL = "url"

        // 配色与尺寸基元集中在 UiKit（此前 MainActivity / TuiActivity 各定义一份）。
        // 保留这些别名是为了让 60 余处调用点不必改动；定义只有一处。
        const val COL_BG = UiKit.BG
        const val COL_TEXT = UiKit.TEXT
        const val COL_TITLE = UiKit.TITLE
        const val COL_MUTED = UiKit.MUTED
        const val COL_DIM = UiKit.DIM
        const val COL_HINT = UiKit.HINT
        const val COL_ACCENT = UiKit.ACCENT
        const val COL_ACCENT_TEXT = UiKit.ACCENT_TEXT
        const val COL_ERROR = UiKit.ERROR
        const val DEFAULT_PORT = "3080"
        const val REQ_PICK_KEY = 2001
        /** POST_NOTIFICATIONS 的运行时申请（连接屏「任务完成时提醒我」开关）。 */
        const val REQ_NOTIF = 2003

        /**
         * 底部状态条上一次性提示的存活时间（见 [notice]）。
         *
         * 5 秒是「扫一眼看得完、又不至于一直挂着」的余量：12sp 的短句真机上 ≈1 秒读完。
         * 失败原因**不受**它影响 —— 那些走 [status]，常驻到被下一句替换为止。
         */
        const val STATUS_NOTICE_MS = 5000L

    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(DshApp.PREFS, Context.MODE_PRIVATE)

        root = FrameLayout(this).apply { setBackgroundColor(COL_BG) }

        // ── 连接屏 ───────────────────────────────────────────────
        connectView = createConnectView()
        root.addView(connectView)

        // 多主机（方案 A）：失败「换一台」+ 底部弹层 + 切换进度层。
        // 网页态胶囊入口与胶囊位置记忆已随 WebView 壳一并移除。
        hostSwitcher = HostSwitcher.attach(this, root, progressBlock as? ViewGroup, ::switchHost, ::showConnectScreen)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        setContentView(root)
        applyImmersive()
        val app = application as DshApp
        app.addTunnelObserver(tunnelObserver)
        // 上一轮（Activity 重建 / 从原生页返回）可能已经排着自动重试：把状态接回来，
        // 否则连接屏上一点迹象都没有，用户要等到下一次状态变化才知道它在自动重拨。
        app.currentRetryState().let { applyRetryState(it.attempt, it.nextAtMs) }

        // 冷启动判定（纯逻辑见 [StartupDecision]，单测 StartupDecisionTest）：
        //  1) 隧道还活着（Activity 重建 / 从原生页返回）→ 直接打开原生界面；
        //  2) auto-connect 标记（或迁移旧版 prefs["url"] 非空）且保存的 SSH 配置可用 → 自动连接；
        //  3) 其余（首次安装 / 显式断开后 / 配置不全）→ 停留连接屏。
        val autoConnect = prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, false)
        val legacyUrl = prefs.getString(PREF_LEGACY_URL, null)?.isNotBlank() == true
        val facts = StartupFacts(
            tunnelAlive = app.liveTunnel() != null,
            autoConnect = autoConnect,
            legacyUrl = legacyUrl,
            configReady = savedConfigUsable(),
        )
        val action = StartupDecision.decide(facts)
        DiagLog.i(
            TAG,
            "onCreate: startup=$action tunnelAlive=${facts.tunnelAlive} " +
                "autoConnect=$autoConnect legacyUrl=$legacyUrl sshReady=${facts.configReady}"
        )
        when (action) {
            StartupAction.OPEN_NATIVE -> {
                DiagLog.i(TAG, "onCreate: 分支1 隧道仍活着 → 直接打开原生界面")
                openNativeShell()
            }
            StartupAction.AUTO_CONNECT -> {
                if (legacyUrl || !autoConnect) {
                    // 迁移：旧版只写了 prefs["url"]，没有独立标记。落成新标记并清掉旧键，
                    // 否则之后显式断开/取消时清 false 仍会被旧 url 复活。
                    DiagLog.i(TAG, "onCreate: 迁移旧启动标记（legacyUrl=$legacyUrl autoConnect=$autoConnect）")
                    markAutoConnect()
                }
                DiagLog.i(TAG, "onCreate: 分支2 冷启动自动连接（auto-connect 标记 + 配置可用）")
                autoConnectSsh()
            }
            StartupAction.CONNECT_SCREEN -> {
                DiagLog.i(TAG, "onCreate: 分支3 停留连接屏（无自动连接条件）")
            }
        }
    }

    /** 打开 Compose 原生界面（当前唯一界面）。 */
    private fun openNativeShell() {
        DiagLog.i(TAG, "openNativeShell: 启动 NativeClientActivity")
        startActivity(Intent(this@MainActivity, NativeClientActivity::class.java))
    }

    /** 启动时从保存的 SSH 配置恢复隧道，成功后打开原生界面（token 缺失也打开，由原生页自动刷新）。 */
    private fun autoConnectSsh() {
        val savedSsh = SshConfig.load(prefs)
        if (savedSsh == null || !savedSsh.isComplete) {
            // 配置不全：留在连接屏让用户补齐（冷启动判定已保证正常不会走到这里）。
            DiagLog.w(TAG, "autoConnectSsh: 保存的 SSH 配置不完整，停留连接屏")
            return
        }
        val app = application as DshApp
        // 用户可能已在连接屏手动点了「连接」：自动恢复不抢占
        if (!beginConnect()) { DiagLog.i(TAG, "autoConnectSsh: 连接进行中，让位给手动连接"); return }
        val attempt = ++connectAttempt
        connectFailed = false
        // 自动恢复也走「连接中」相位：这样主按钮显示「取消连接」——
        // 否则用户看着一个「连上并打开」的按钮，点下去只会得到「正在连接中，请稍候」。
        status("")
        guideStep3Show()
        guideLine(1, "① 检查电脑 正在恢复连接…", state = true)
        DiagLog.i(TAG, "autoConnectSsh: 冷启动恢复 " +
            "${savedSsh.user}@${savedSsh.host}:${savedSsh.port} → " +
            "远端 ${savedSsh.remoteHost}:${savedSsh.remotePort} auth=${savedSsh.authType} attempt=$attempt")
        Thread {
            if (savedSsh.usesKey && savedSsh.keyPath.isBlank()) {
                DiagLog.w(TAG, "autoConnectSsh: 私钥路径为空，放弃自动恢复")
                onUi {
                    if (connectAttempt != attempt) return@onUi
                    connectFailed = true
                    status("私钥路径为空，请点「导入」重新选择私钥")
                    endConnect()
                }
                return@Thread
            }
            // 非强制：后台服务可能已经用同一份配置建好了隧道，直接复用（不必重拨）
            val tunnel = app.ensureTunnel(savedSsh, force = false)
            val base = tunnel?.localBaseUrl
            DiagLog.i(TAG, "autoConnectSsh: ensureTunnel(force=false) → base=$base attempt=$attempt")
            // 失败先退：隧道没起来就不再干跑 token 探测（4×8s 白等）
            if (tunnel == null || base == null) {
                DiagLog.w(TAG, "autoConnectSsh: 隧道未建立，回连接屏等用户手动重试")
                onUi {
                    if (connectAttempt != attempt) {
                        DiagLog.i(TAG, "autoConnectSsh: 这次尝试已被取消/取代，丢弃失败回调")
                        return@onUi
                    }
                    connectFailed = true
                    // app.lastTunnelError：隧道自己的判定（Rust SSH 的真实错误）。
                    // 拿不到签名就退回原来的通用文案，绝不把英文机器文本直接上屏。
                    // 失败后会由 DshApp 的退避引擎自动重试（见 DshApp 的「拨号失败后的
                    // 自动退避重试」一节），所以这里说的是「正在重试」而不是「请手动重试」。
                    status(TunnelFailureHints.hint(app.lastTunnelError)
                        ?: "自动连接失败，正在自动重试…")
                    refreshConnectState()
                    endConnect()
                }
                return@Thread
            }
            // 自动获取最新 token（服务重启后旧 token 失效；失败静默回退，原生页会再尝试刷新）
            app.refreshLaunchToken(tunnel, savedSsh.remotePort)
            onUi {
                if (connectAttempt != attempt) {
                    DiagLog.i(TAG, "autoConnectSsh: 这次尝试已被取消/取代，不切屏")
                    return@onUi
                }
                connectFailed = false
                finishConnectedUi(base, "autoConnectSsh") {}
            }
        }.apply { name = "ssh-autoconnect"; isDaemon = true }.start()
    }

    // ── 连接屏 UI ─────────────────────────────────────────────
    /**
     * 连接屏（状态优先版，0.1.10 推倒重来）。
     *
     * 三块，自上而下：
     *  1. **状态块** —— 一个色点 + 一句话 + 一行目标。回答「现在是什么情况」；
     *     连接中 / 刚失败时，下面展开 ①②③ 进度行。
     *  2. **连接设置卡** —— 全部输入框收在里面，默认折叠成一行摘要。
     *  3. **贴底动作区** —— 一个主按钮 + 一条「断开连接」文字链。
     *
     * 为什么推倒：旧版是「选模式 → 填表 → 连接中」三步向导，三张卡片互斥显示；而
     * 「回到网页 / 断开连接 / 状态条」是三张卡片之外的常驻成员，于是**连接中同时看到
     * 三个同权重的整宽按钮**（返回修改 / 回到网页 / 断开连接），主操作要靠读文案才分得清 ——
     * 而且那一下「回到网页」指向的是上一轮的界面（隧道正在重建，界面此时是死的）。
     * 更根本的是优先级反了：这一屏每天的实际用法是「看一眼连上没有 / 点一下进界面」，
     * 9 个输入框却摊在最前面。现在按使用频率排：状态与主按钮常在，配置收进折叠卡。
     *
     * 动作区挂在**根布局底部**（而不是随卡片流走）：拇指够得着；软键盘弹起时
     * （manifest 里 `adjustResize`）它被顶到键盘上方，不会盖住正在编辑的输入框。
     */
    private fun createConnectView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
        }

        val scroll = ScrollView(this).apply { isFillViewport = true }
        connectScroll = scroll
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        connectContent = content
        scroll.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // ── 控件工厂 ───────────────────────────────────────────
        fun label(text: String, field: EditText? = null): TextView =
            UiKit.text(this@MainActivity, text, 11f, COL_DIM, letterSpacing = 0.12f).apply {
                // labelFor 把「电脑地址」这个标签接到下面的输入框上。旧版只有 hint：
                // 一旦填上内容 hint 就消失，读屏与视力不佳的用户只剩一个「编辑框」。
                if (field != null) labelFor = field.id
            }

        fun hint(text: String): TextView = UiKit.text(this@MainActivity, text, 11f, COL_MUTED)

        /** 就地错误行：默认 GONE（不占位），校验失败时贴在对应输入框下面。 */
        fun errorLine(): TextView =
            UiKit.text(this@MainActivity, "", 11f, COL_ERROR).apply { visibility = View.GONE }

        fun input(hint: String, prefill: String = "", pwd: Boolean = false, number: Boolean = false): EditText =
            EditText(this@MainActivity).apply {
                id = View.generateViewId()
                this.hint = hint
                textSize = 15f
                setTextColor(COL_TEXT)
                setHintTextColor(COL_HINT)
                setBackgroundResource(R.drawable.bg_input)
                setPadding(dp(14), 0, dp(14), 0)
                gravity = Gravity.CENTER_VERTICAL
                setSingleLine(true)
                setHorizontallyScrolling(true)
                when {
                    pwd -> inputType = (InputType.TYPE_CLASS_TEXT
                        or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                    number -> inputType = InputType.TYPE_CLASS_NUMBER
                    else -> inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                if (prefill.isNotEmpty()) setText(prefill)
            }

        fun segment(text: String, initial: Boolean = false): RadioButton =
            RadioButton(this).apply {
                id = View.generateViewId()
                this.text = text
                textSize = 13f
                isChecked = initial
                buttonDrawable = null
                gravity = Gravity.CENTER
                setIncludeFontPadding(false)
                setSingleLine(true)
                setMinWidth(0)
                setMinimumWidth(0)
                setMinEms(0)
                setMaxEms(6)
                setPadding(dp(4), dp(10), dp(4), dp(10))
                setBackgroundResource(R.drawable.bg_segment)
                // 字色跟选中态走的是 selector（见 res/color/segment_text.xml）：
                // RadioGroup 添加子控件时会覆盖子控件自己的 OnCheckedChangeListener，
                // 靠回调改字色在组里是失效的 —— 选中那一段会变成白字白底。
                setTextColor(
                    this@MainActivity.resources.getColorStateList(
                        R.color.segment_text, this@MainActivity.theme
                    )
                )
            }

        /** 密码行：输入框 + 显示/隐藏切换（避免密码框永远黑点）。 */
        fun pwdRow(field: EditText): View {
            // 按钮要在自己的点击回调里改自己的文案，所以先建后挂监听。
            val showBtn = UiKit.button(this@MainActivity, "显示", UiKit.Style.SECONDARY, textSize = 12f) {}
            showBtn.setTextColor(COL_DIM)
            showBtn.setOnClickListener {
                val wasMasked = field.transformationMethod != null
                field.transformationMethod = if (wasMasked) null
                    else android.text.method.PasswordTransformationMethod.getInstance()
                field.text?.let { field.setSelection(it.length) }
                // 刚揭开（现在可见）→ 按钮变「隐藏」；刚遮上 → 变「显示」
                showBtn.text = if (wasMasked) "隐藏" else "显示"
                showBtn.setTextColor(if (wasMasked) COL_ACCENT else COL_DIM)
            }
            return LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(field, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
                addView(showBtn, LinearLayout.LayoutParams(dp(64), dp(46)))
            }
        }

        // ── 1 品牌行 + 状态块 ──────────────────────────────────
        val brandRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandRow.addView(ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        })
        brandRow.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(UiKit.text(this@MainActivity, "DSH Handheld", 17f, COL_TITLE).apply {
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            })
            addView(UiKit.text(this@MainActivity, "DeepSeek Harness · 手机端", 10f, COL_MUTED),
                rowParams(top = dp(2)))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
        })
        // 诊断入口留在常显的品牌行：隧道坏掉时这一屏是唯一还能操作的地方。
        // 触摸高度给到 48dp —— 旧版是 12sp 文字 + 6dp 内边距（≈30dp），偏小。
        brandRow.addView(UiKit.text(this@MainActivity, "诊断", 12f, COL_DIM).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(12), 0, 0, 0)
            setOnClickListener { showDiagPage() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        content.addView(brandRow, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))

        val dot = View(this@MainActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COL_DIM)
            }
        }
        heroDot = dot
        val title = UiKit.text(this@MainActivity, "未连接", 22f, COL_TEXT, bold = true)
        heroTitle = title
        content.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(10)
            })
            addView(title)
        }, rowParams(top = dp(26), width = ViewGroup.LayoutParams.MATCH_PARENT))

        val sub = UiKit.text(this@MainActivity, "", 12f, COL_MUTED)
        heroSub = sub
        content.addView(sub, rowParams(top = dp(9), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // 自动重试那行（拨号失败后 DshApp 会按 5s→300s 退避自己重拨，这里给出次数与倒计时）。
        // 放在状态块下面、①②③ 之上：它是「现在发生了什么」的补充说明；不重试时 GONE。
        // 复用现成的 UiKit.text，不新增样式。
        val retry = UiKit.text(this@MainActivity, "", 13f, COL_MUTED).apply {
            visibility = View.GONE
            setIncludeFontPadding(false)
        }
        retryLine = retry
        content.addView(retry, rowParams(top = dp(12), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // ①②③ 进度行：连接中与「刚失败还没重试」时显示（失败原因要留在屏幕上）
        fun guideRow(text: String): TextView =
            UiKit.text(this@MainActivity, text, 13f, COL_MUTED).apply { setIncludeFontPadding(false) }
        val line1 = guideRow("① 检查电脑 等待连接…")
        val line2 = guideRow("② 建立安全通道")
        val line3 = guideRow("③ 打开原生界面")
        stepGuideLine1 = line1
        stepGuideLine2 = line2
        stepGuideLine3 = line3
        val progress = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(line1, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(line2, rowParams(top = dp(9), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(line3, rowParams(top = dp(9), width = ViewGroup.LayoutParams.MATCH_PARENT))
        }
        progressBlock = progress
        content.addView(progress, rowParams(top = dp(18), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // ── 2 连接设置卡（默认折叠）────────────────────────────
        // 预填用：这里**不做完整性校验**（地址填了、账号还没填也要把地址带出来）
        val savedSsh = SshConfig.load(prefs)

        val theForm = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        formBody = theForm

        // 电脑地址 + 端口：各自带可见标签。端口预填 22 之后它的 hint 不再显示，
        // 「靠 hint 说明字段含义」在预填场景下是失效的。
        val sshHostInput = input("192.168.0.1", savedSsh?.host ?: "")
        val sshPortInput = input("22", savedSsh?.port?.toString() ?: "22", number = true)
        theForm.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label("电脑地址", sshHostInput))
                addView(sshHostInput, rowParams(top = dp(7), height = dp(46),
                    width = ViewGroup.LayoutParams.MATCH_PARENT))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f).apply {
                marginEnd = dp(8)
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label("端口", sshPortInput))
                addView(sshPortInput, rowParams(top = dp(7), height = dp(46),
                    width = ViewGroup.LayoutParams.MATCH_PARENT))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, rowParams(top = dp(16), width = ViewGroup.LayoutParams.MATCH_PARENT))
        val errHost = errorLine()
        theForm.addView(errHost, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
        theForm.addView(hint("你电脑的地址；端口一般用 22。"),
            rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))

        val sshUserInput = input("用户名", savedSsh?.user ?: "")
        theForm.addView(label("登录账号", sshUserInput),
            rowParams(top = dp(16), width = ViewGroup.LayoutParams.MATCH_PARENT))
        theForm.addView(sshUserInput, rowParams(top = dp(7), height = dp(46),
            width = ViewGroup.LayoutParams.MATCH_PARENT))
        val errUser = errorLine()
        theForm.addView(errUser, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // 登录方式（主区常显）：密码 / 私钥 —— 选哪个就显示哪一套字段
        theForm.addView(label("登录方式"), rowParams(top = dp(16), width = ViewGroup.LayoutParams.MATCH_PARENT))
        val authPassBtn = segment("密码", true)
        val authKeyBtn = segment("私钥", false)
        val authGroup = RadioGroup(this@MainActivity).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(authPassBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
            addView(authKeyBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6) })
        }
        theForm.addView(authGroup, rowParams(top = dp(7), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // 密码分支：标题 + 输入框打包，随登录方式整体显隐
        //（此前标题无条件显示、输入框单独 GONE，选私钥后主区会剩一个空标题）
        val sshPassInput = input("密码", savedSsh?.password ?: "", pwd = true)
        val passRow = pwdRow(sshPassInput)
        val errPass = errorLine()
        val passBlock = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("电脑登录密码", sshPassInput), rowParams(top = dp(12),
                width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(passRow, rowParams(top = dp(7), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(errPass, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
        }
        theForm.addView(passBlock, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))

        // 私钥分支
        val keyPathInput = input("点「导入」选文件，或直接填路径", savedSsh?.keyPath ?: "")
        keyPathInput.isFocusable = true
        sshKeyPathInput = keyPathInput
        val browseKeyBtn = UiKit.button(this@MainActivity, "导入", UiKit.Style.SECONDARY, textSize = 12f) {
            pickSshKey()
        }
        val errKey = errorLine()
        val keyPassInput = input("没有就留空", savedSsh?.keyPass ?: "", pwd = true)
        val keyPassRow = pwdRow(keyPassInput)
        val keyBlock = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("私钥路径", keyPathInput), rowParams(top = dp(12),
                width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(keyPathInput, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
                addView(browseKeyBtn, LinearLayout.LayoutParams(dp(64), dp(46)))
            }, rowParams(top = dp(7), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(errKey, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(label("私钥口令（可选）", keyPassInput), rowParams(top = dp(12),
                width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(keyPassRow, rowParams(top = dp(7), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(
                hint("OpenSSH 格式的私钥（含带口令的）可直接导入；带口令的请填写上面的口令。"),
                rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT)
            )
        }
        theForm.addView(keyBlock, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))


        // ── 多主机（2026-09-25）──────────────────────────────────────────
        // 列表与当前项的分工见 SshHosts 的注释：ssh_json 恒为「当前生效」那条。
        //
        // 交互（用户要求「连接页面可以直接添加」）：
        //   下拉第一项是 `＋ 新建主机…` —— 选中它表单清空、进入「新主机」态，
        //   填好地址/账号/密码点【保存】才落库；选已存主机时【保存】是**就地更新**。
        //   （早先只有「存为新主机」，改一下当前主机的密码就会多出一条副本 —— 那是个毛病。）
        val hostLabels = ArrayList<String>()
        val hostIds = ArrayList<String>()
        val hostAdapter = android.widget.ArrayAdapter(
            this@MainActivity, android.R.layout.simple_spinner_item, hostLabels
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val hostPicker = Spinner(this@MainActivity).apply { adapter = hostAdapter }
        var hostPickSuppressed = false
        // Spinner 的首次 onItemSelected 是异步派发的，hostPickSuppressed 早已复位；
        // 记住「已处理的选中项」，避免启动/刷新时的初始回调被当成用户切主机而取消自动重试。
        var hostPickHandledId = ""
        // 镜像到字段：persistSshConfig（连接时）也要知道当前是不是「新主机」态。
        sshNewHostMode = false

        /** 表单当前值 → 一条配置（auth 取自表单的密码/私钥选择）。 */
        fun formConfig(): SshConfig = buildSshConfig(
            sshHostInput.text.toString().trim(),
            sshPortInput.text.toString().trim().toIntOrNull()?.coerceIn(1, 65535)
                ?: SshConfig.DEFAULT_SSH_PORT,
            sshUserInput.text.toString().trim(),
            SshConfig.DEFAULT_REMOTE_PORT,
            if (authKeyBtn.isChecked) {
                SshTunnel.Auth.KeyPair(
                    File(keyPathInput.text.toString().trim()),
                    keyPassInput.text.toString().ifEmpty { null }
                )
            } else {
                SshTunnel.Auth.Password(sshPassInput.text.toString())
            }
        )

        /** 把一条配置填进表单（不触发 spinner 回环）。 */
        fun applyHostToForm(h: SshConfig) {
            hostPickSuppressed = true
            sshHostInput.setText(h.host)
            sshPortInput.setText(h.port.toString())
            sshUserInput.setText(h.user)
            if (h.usesKey) {
                authKeyBtn.isChecked = true
                keyPathInput.setText(h.keyPath)
                keyPassInput.setText(h.keyPass)
            } else {
                authPassBtn.isChecked = true
                sshPassInput.setText(h.password)
            }
            sshNewHostMode = false
            hostPickSuppressed = false
        }

        /** 清空表单，进入「新主机」态（并展开表单 —— 不然没地方填地址）。 */
        fun startNewHost() {
            showPhase(ConnectPhase.EDIT)
            hostPickSuppressed = true
            sshHostInput.setText("")
            sshPortInput.setText(SshConfig.DEFAULT_SSH_PORT.toString())
            sshUserInput.setText("")
            sshPassInput.setText("")
            keyPathInput.setText("")
            keyPassInput.setText("")
            authPassBtn.isChecked = true
            sshNewHostMode = true
            hostPickSuppressed = false
        }

        fun reloadHosts(selectId: String? = null) {
            val hosts = SshHosts.list(prefs)
            hostLabels.clear(); hostIds.clear()
            // 第 0 项固定是「新建」：这样「直接添加」不用先改当前主机的内容。
            hostLabels.add("＋ 新建主机…"); hostIds.add("")
            hosts.forEach { hostLabels.add(it.label); hostIds.add(it.id) }
            hostAdapter.notifyDataSetChanged()
            val want = selectId ?: SshHosts.activeId(prefs).ifBlank { hosts.firstOrNull()?.id ?: "" }
            hostPickHandledId = want
            val at = hostIds.indexOf(want).takeIf { it >= 0 } ?: 0
            hostPickSuppressed = true
            hostPicker.setSelection(at, false)
            hostPickSuppressed = false
        }

        hostPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (hostPickSuppressed) return
                val itemId = hostIds.getOrNull(pos).orEmpty()
                if (pos != 0) {
                    if (itemId == hostPickHandledId) return
                    hostPickHandledId = itemId
                }
                if (pos == 0) {
                    hostPickHandledId = ""
                    startNewHost()
                    DiagLog.i(TAG, "多主机：进入新建态（表单已清空）")
                    syncConnectUi()
                    return
                }
                // B1：连接中禁止切换 —— 与「连接设置折叠」「主按钮」**同一判据**。
                // 不拦的话会 disconnectCurrent() 作废在飞的那次拨号再自动重连，
                // 用户看到状态条与引导行来回跳。
                if (!ConnectDecisions.hostSwitchAllowed(connectFacts())) {
                    val now = SshHosts.activeId(prefs)
                    DiagLog.i(TAG, "多主机：连接进行中，忽略切换到 ${hostLabels.getOrNull(pos)}")
                    status("正在连接，请先取消或等待")
                    reloadHosts(now)          // 下拉视觉回退到当前主机
                    return
                }
                val hosts = SshHosts.list(prefs)
                val picked = hosts.firstOrNull { it.id == hostIds.getOrNull(pos) } ?: return
                applyHostToForm(picked)
                SshHosts.setActive(prefs, picked.id)
                // 换主机 = 换一台电脑：上一台挂着的自动重拨必须撤掉，否则它可能在你点
                // 「连上」之前就用旧配置拨通，「已连上电脑」会指向另一台电脑。
                (application as DshApp).cancelTunnelRetry("切换主机")
                DiagLog.i(TAG, "多主机：切到 ${picked.label}")
                // 切主机 = 换一台电脑。旧隧道必须拆掉，否则连接成功的仍是旧主机。
                val wasTunneled = (application as DshApp).liveTunnel() != null
                if (wasTunneled) {
                    DiagLog.i(TAG, "多主机：拆掉旧隧道并自动连到 ${picked.label}")
                    // 这是显式「换一台」，不是「断开连接」：不清自动连接标记（重连成功会置 true）。
                    disconnectCurrent(clearAutoFlag = false)
                    // B2：等**事实**（隧道真的释放）而不是固定 700ms —— 慢机器会撞上
                    // （新旧隧道并存/新拨号被旧连接挡掉），快机器又是白等。
                    waitTunnelReleasedThen(2000) {
                        if (picked.isComplete) connectAction?.invoke()
                        else status("这台主机的地址/账号不全，补齐后再连")
                    }
                }
                syncConnectUi()
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) = Unit
        }

        val newHostBtn = UiKit.button(this@MainActivity, "＋ 新建主机", UiKit.Style.SECONDARY, textSize = 12f) {
            reloadHosts("")
            startNewHost()
            status("填好电脑地址、账号、密码后点「保存」")
        }
        val saveHostBtn = UiKit.button(this@MainActivity, "保存", UiKit.Style.PRIMARY, textSize = 12f) {
            val cfg = formConfig()
            if (!cfg.isComplete) {
                status("先填好电脑地址与登录账号")
                return@button
            }
            // 新建态 → 新 id（落库）；否则沿用当前主机的 id（就地更新，不再产生副本）。
            val keepId = if (sshNewHostMode) "" else SshHosts.activeId(prefs)
            val saved = SshHosts.upsert(prefs, cfg.copy(id = keepId))
            reloadHosts(saved.id)
            status(if (keepId.isBlank()) "已添加主机「${saved.label}」" else "已更新「${saved.label}」")
        }
        val delHostBtn = UiKit.button(this@MainActivity, "删除", UiKit.Style.SECONDARY, textSize = 12f) {
            val id = if (sshNewHostMode) "" else SshHosts.activeId(prefs)
            if (id.isBlank()) {
                status("当前是新建态，没有可删除的主机")
                return@button
            }
            val hosts = SshHosts.remove(prefs, id)
            // 删除主机时清掉自动连接标记：冷启动不应再自动拨向已删除/剩余的主机。
            clearAutoConnect()
            reloadHosts(hosts.firstOrNull()?.id)
            hosts.firstOrNull()?.let { applyHostToForm(it) }
            notice("已删除该主机")
        }

        // 独立卡片、放在「连接设置」**上面**：选择/添加主机不该先点进折叠表单
        // （用户原话：「我想在连接页面选择主机和添加主机，不要点进去」）。
        content.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(UiKit.text(this@MainActivity, "主机", 11f, COL_DIM, letterSpacing = 0.12f))
            addView(hostPicker, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(newHostBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
                addView(saveHostBtn, LinearLayout.LayoutParams(dp(76), dp(40)))
                addView(delHostBtn, LinearLayout.LayoutParams(dp(64), dp(40)).apply { marginStart = dp(6) })
            }, rowParams(top = dp(8), width = ViewGroup.LayoutParams.MATCH_PARENT))
        }, rowParams(top = dp(16), width = ViewGroup.LayoutParams.MATCH_PARENT))
        reloadHosts()


        fun syncAuthFields() {
            val key = authKeyBtn.isChecked
            passBlock.visibility = if (key) View.GONE else View.VISIBLE
            keyBlock.visibility = if (key) View.VISIBLE else View.GONE
        }
        // 预选：保存的是私钥方式就切到私钥（此时监听器还没挂，不会触发回调）
        if ((savedSsh?.authType ?: SshConfig.AUTH_PASSWORD) == SshConfig.AUTH_KEY) {
            authKeyBtn.isChecked = true
        }
        syncAuthFields()

        // dsh 端口：电脑上 dsh 服务在你电脑上的端口
        val sshTargetPortInput = input(
            "3080",
            (savedSsh?.remotePort ?: DEFAULT_PORT.toInt()).toString(),
            number = true
        )
        theForm.addView(label("dsh 端口", sshTargetPortInput),
            rowParams(top = dp(16), width = ViewGroup.LayoutParams.MATCH_PARENT))
        theForm.addView(sshTargetPortInput, rowParams(top = dp(7), height = dp(46),
            width = ViewGroup.LayoutParams.MATCH_PARENT))
        // 主机密钥变更后的**唯一出口**（见 [resetKnownHosts]）。用弱化的文字链：它不是日常
        // 操作，但出事时必须在手机上够得着 —— 此前只能清应用数据（配置一并丢失）。
        theForm.addView(
            UiKit.text(this@MainActivity, "重置已信任的电脑身份", 12f, COL_ACCENT).apply {
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(0, dp(16), 0, dp(2))
                setOnClickListener { resetKnownHosts() }
            },
            rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT)
        )
        theForm.addView(hint("dsh 服务的端口，默认 3080。"),
            rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
        // 供切换主机复用：连同 dsh 端口一起填，否则切换会带着上一台的端口重连。
        applyHostToFormAction = { h -> applyHostToForm(h); sshTargetPortInput.setText(h.remotePort.toString()) }

        val summary = UiKit.text(this@MainActivity, "", 13f, COL_TEXT)
        settingsSummary = summary
        // gravity=CENTER_VERTICAL 是**必须**的：这个 TextView 高 48dp（为触摸目标），
        // 而 TextView 默认把文字画在顶部 —— 不设它，「收起 / 修改 ›」会比左边的
        // 标题高出约 16dp。真机截图上先看到的就是这个错位（第一版只改了左列，不够）。
        val settingsToggle = UiKit.text(this@MainActivity, "修改 ›", 12f, COL_MUTED).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        settingsAction = settingsToggle

        /** 折叠时那一行摘要：直接读输入框的当前值，不做第二份真相。 */
        fun updateSummary() {
            val host = sshHostInput.text.toString().trim()
            val user = sshUserInput.text.toString().trim()
            val port = sshTargetPortInput.text.toString().trim().ifEmpty { DEFAULT_PORT }
            val auth = if (authKeyBtn.isChecked) "私钥" else "密码"
            summary.text = if (host.isBlank() && user.isBlank()) {
                "还没配置"
            } else {
                buildList<String> {
                    add((if (user.isBlank()) "" else "$user@") + host.ifBlank { "（地址未填）" })
                    add(auth)
                    // 端口只在**不是默认值**时露出来：默认 3080 写出来只是噪音，
                    // 而 README 承诺「连接屏不暴露端口这类术语」—— 收起状态下更该守住。
                    if (port != DEFAULT_PORT) add("dsh 端口 $port")
                }.joinToString(" · ")
            }
        }
        updateSummary()

        // 切登录方式：两套字段整体显隐 + 清掉与新模式矛盾的错误提示
        authGroup.setOnCheckedChangeListener { _, _ ->
            syncAuthFields()
            errPass.visibility = View.GONE
            errKey.visibility = View.GONE
            updateSummary()
        }

        // 输入即清错：不然改好了还挂着红字，用户会以为没生效
        fun clearOnEdit(field: EditText, err: TextView) {
            field.doAfterTextChanged {
                if (err.visibility == View.VISIBLE) err.visibility = View.GONE
                field.setBackgroundResource(R.drawable.bg_input)
            }
        }
        clearOnEdit(sshHostInput, errHost)
        clearOnEdit(sshUserInput, errUser)
        clearOnEdit(sshPassInput, errPass)
        clearOnEdit(keyPathInput, errKey)

        val settingsHeader = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            // 左列也给 48dp 并让内容居中：展开时左列只剩一行标签（11sp ≈ 15dp），
            // 不这么做它贴顶、右边的「收起」居中，两者会差出 15dp —— 真机截图里一眼可见。
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label("连接设置"))
                addView(summary, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(settingsToggle, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
            ).apply { gravity = Gravity.CENTER_VERTICAL })
            setOnClickListener {
                // 连接中不给切相位（审计 M4）：切走 CONNECTING 会让 syncConnectUi 立刻重算成
                // 「未连接」、藏掉 ①②③ 与主按钮的「取消连接」，而后台的拨号还在飞 ——
                // 用户既看到假状态，又失去了取消入口（最坏等 45s）。
                if (connectPhase == ConnectPhase.CONNECTING && !connectFailed) {
                    DiagLog.i(TAG, "连接设置：连接进行中，忽略展开/收起")
                    return@setOnClickListener
                }
                val next =
                    if (connectPhase == ConnectPhase.EDIT) ConnectPhase.IDLE else ConnectPhase.EDIT
                showPhase(next)
                if (next == ConnectPhase.IDLE) updateSummary()
            }
        }
        content.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(14), dp(16), dp(16))
            addView(settingsHeader, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))
            addView(theForm, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))
        }, rowParams(top = dp(24), width = ViewGroup.LayoutParams.MATCH_PARENT))

        // ── 2b 通知卡 ──────────────────────────────────────────
        // 任务完成提醒的开关。放在连接屏而不是藏进诊断页：这是用户唯一会主动进设置的屏幕，
        // 而「要不要被打扰」是用户自己的决定 —— 默认关闭，打开了才去要权限。
        val notifSwitch = android.widget.Switch(this@MainActivity).apply {
            isChecked = prefs.getBoolean(DshApp.PREF_NOTIF_TURN, false)
        }
        notifSwitchView = notifSwitch
        val notifHint = UiKit.text(this@MainActivity, "", 11f, COL_MUTED)

        fun refreshNotifHint() {
            val allowed = Notifier.allowed(this@MainActivity)
            notifHint.text = when {
                !notifSwitch.isChecked -> "关闭：生成结束、以及在等你选择时，都不提醒。"
                !allowed -> "没有通知权限，提醒不会生效（点开关重新申请，或到系统设置里开启）。"
                else -> "生成结束、或停下来等你批准／回答时提醒 —— 只在 App 不在前台时才发，" +
                    "会在屏幕上弹出横幅。"
            }
            notifHint.setTextColor(if (notifSwitch.isChecked && !allowed) COL_ERROR else COL_MUTED)
        }
        refreshNotifHintView = { refreshNotifHint() }

        /** 打开：权限齐了就落盘，缺权限则先去申请（结果在 onRequestPermissionsResult 处理）。 */
        fun enableTurnNotif() {
            prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, true).apply()
            Notifier.ensureChannels(this@MainActivity)
            notice("已开启提醒")
            refreshNotifHint()
            // 开了就要有权威信号兜底（原生页不在前台时靠事件流发通知）。见 HarnessEventsClient。
            (application as? DshApp)?.syncEventsClient()
            DiagLog.i(TAG, "通知开关：开（系统允许=${Notifier.allowed(this@MainActivity)}）")
        }

        // 监听器要留一份引用：权限被拒时得先摘掉它再拨回开关，否则拨回这一下又会触发「关闭」分支
        val notifListener = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
            if (checked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    DiagLog.i(TAG, "通知开关：先申请 POST_NOTIFICATIONS")
                    requestPermissions(
                        arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF
                    )
                } else {
                    enableTurnNotif()
                }
            } else {
                prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, false).apply()
                Notifier.cancelTurn(this@MainActivity)
                notice("已关闭提醒")
                refreshNotifHint()
                (application as? DshApp)?.syncEventsClient()
                DiagLog.i(TAG, "通知开关：关")
            }
        }
        notifSwitch.setOnCheckedChangeListener(notifListener)
        notifSwitchListener = notifListener
        refreshNotifHint()

        content.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(14), dp(16), dp(16))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(UiKit.text(this@MainActivity, "dsh 需要你时提醒我", 14f, COL_TEXT))
                    addView(notifHint, rowParams(top = dp(6), width = ViewGroup.LayoutParams.MATCH_PARENT))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(notifSwitch, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
                ).apply { gravity = Gravity.CENTER_VERTICAL })
            }, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))
        }, rowParams(top = dp(14), width = ViewGroup.LayoutParams.MATCH_PARENT))


        // ── 3 贴底动作区 ───────────────────────────────────────
        val actionZone = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_action_bar)
            setPadding(dp(20), dp(12), dp(20), dp(18))
        }

        // 状态条（全局提示；字段级错误走输入框下面那几行）
        //
        // 三条约束都是**别让这一块自己动**（见 docs/known-issues.md §七「底部状态条」）：
        //  1. 宽度跟着字走（原来 MATCH_PARENT）——「已断开」这 3 个字被撑成一条整宽横条，
        //     看着像第二条工具栏，而不像一句话。现在是一枚居中的胶囊（背景本来就是胶囊形）。
        //  2. 空着也占位（INVISIBLE，不是 GONE）—— 有提示时主按钮被顶下去一行，
        //     提示一消失又弹回来：用户正要按的时候按钮挪了位置。留出这一格，位置恒定。
        //  3. 不设 maxLines —— 失败原因可能是一整句（「这台电脑的 SSH 身份和上次不一样…」），
        //     在 AT_MOST 约束下自动折行，不截断。
        val status = TextView(this@MainActivity).apply {
            textSize = 12f
            setTextColor(COL_MUTED)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_status_pill)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.INVISIBLE
        }
        statusView = status
        actionZone.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })

        /** 校验失败：红框 + 红字贴在字段下面 + 把它滚进视野 + 聚焦（软键盘跟着弹）。 */
        fun fail(field: EditText, err: TextView, msg: String) {
            err.text = msg
            err.visibility = View.VISIBLE
            field.setBackgroundResource(R.drawable.bg_input_error)
            scrollFieldIntoView(field)
        }

        /**
         * 主按钮的动作 —— 三种情况全在这一处判定：
         * 取消连接 / 打开原生界面（隧道活着）/ 连上并打开原生界面。
         */
        fun onPrimaryAction() {
            val app = application as DshApp
            val tunneled = app.liveTunnel() != null

            if (connectPhase == ConnectPhase.CONNECTING && !connectFailed) {
                cancelConnect()
                return
            }
            // 隧道活着 → 直接打开原生界面：不重连、不重新校验表单。
            if (tunneled) {
                DiagLog.i(TAG, "连接屏：打开原生界面（隧道活着）")
                openNativeShell()
                return
            }

            // 重试前把上一轮的错误痕迹全抹掉（红字 + 红框），否则改好了还留着红框
            listOf(
                errHost to sshHostInput, errUser to sshUserInput,
                errPass to sshPassInput, errKey to keyPathInput
            ).forEach { (err, field) ->
                err.visibility = View.GONE
                field.setBackgroundResource(R.drawable.bg_input)
            }
            status("")

            val sh = sshHostInput.text.toString().trim()
            val su = sshUserInput.text.toString().trim()
            val sport = sshPortInput.text.toString().trim().toIntOrNull()?.coerceIn(1, 65535) ?: 22
            val target = sshTargetPortInput.text.toString().trim().ifEmpty { DEFAULT_PORT }
                .toIntOrNull()?.coerceIn(1, 65535) ?: 3080
            if (sh.isBlank()) { fail(sshHostInput, errHost, "请填写电脑地址"); return }
            if (su.isBlank()) { fail(sshUserInput, errUser, "请填写登录账号"); return }
            val auth = if (authKeyBtn.isChecked) {
                val path = keyPathInput.text.toString().trim()
                if (path.isBlank()) {
                    fail(keyPathInput, errKey, "请填写私钥路径，或点「导入」选文件"); return
                }
                val keyFile = File(path)
                if (!keyFile.exists()) { fail(keyPathInput, errKey, "私钥文件不存在：$path"); return }
                SshTunnel.Auth.KeyPair(keyFile, keyPassInput.text.toString().ifEmpty { null })
            } else {
                val pw = sshPassInput.text.toString()
                if (pw.isEmpty()) { fail(sshPassInput, errPass, "请填写电脑登录密码"); return }
                SshTunnel.Auth.Password(pw)
            }
            updateSummary()
            if (!beginConnect()) { notice("正在连接中，请稍候…"); return }
            connectAttempt++
            connectFailed = false
            guideLine(1, "① 检查电脑 正在连接…", state = true)
            connectViaSsh(sh, sport, su, target, auth, connectAttempt)
        }

        val main = UiKit.button(this@MainActivity, "", UiKit.Style.PRIMARY, textSize = 15f) {
            onPrimaryAction()
        }
        connectMainBtn = main
        // 供「切换主机」自动重连复用（见 connectAction 字段）。
        connectAction = { onPrimaryAction() }
        actionZone.addView(main, rowParams(top = dp(10), height = dp(54),
            width = ViewGroup.LayoutParams.MATCH_PARENT))

        // 断开连接：只有隧道活着才出现，且退化成一条文字链 ——
        // 它不该跟主按钮抢同一个位置（旧版三个整宽按钮并排，主操作要靠读文案分辨）。
        val link = UiKit.text(this@MainActivity, "断开连接", 13f, COL_ERROR).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(0, dp(16), 0, dp(8))
            setOnClickListener { disconnectCurrent() }
        }
        disconnectLink = link
        actionZone.addView(link, rowParams(width = ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(actionZone, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // 键盘弹起时把动作区顶上去。
        //
        // 不能只靠 manifest 的 `adjustResize`：本 Activity 关了 `decorFitsSystemWindows`
        // （沉浸全屏的前提），「系统自动把窗口缩到键盘之上」就不再是框架的职责，各版本
        // 行为不一致。这里直接消费 IME inset —— 窗口已经缩过时这个值是 0，不会重复位移，
        // 所以两种行为下都对。
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            v.setPadding(
                0, 0, 0,
                insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            )
            insets
        }

        // ── 初始相位 ───────────────────────────────────────────
        // 配置齐全 → 折叠（这一屏每天只是「看一眼 + 点一下」）；缺东西 → 摊开，
        // 别让用户对着一个「修改 ›」猜里面缺什么。
        connectPhase = if (savedConfigUsable()) ConnectPhase.IDLE else ConnectPhase.EDIT
        syncConnectUi()
        return root
    }

    /** 切主机：写 ssh_json → 拆旧隧道 → 等释放 → 走既有重连；false = 正在连接中。 */
    private fun switchHost(id: String): Boolean {
        val picked = SshHosts.list(prefs).firstOrNull { it.id == id } ?: return false
        if (!ConnectDecisions.hostSwitchAllowed(connectFacts())) return false
        DiagLog.i(TAG, "多主机：切到 " + picked.label)
        SshHosts.setActive(prefs, picked.id)
        applyHostToFormAction?.invoke(picked)
        invalidateAttempt(); connectFailed = false
        if ((application as DshApp).liveTunnel() == null) { connectAction?.invoke(); return true }
        closeCurrentTunnel()
        waitTunnelReleasedThen(2000) { connectAction?.invoke() }
        return true
    }

    private fun pickSshKey() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_KEY)
        } catch (_: Exception) {
            status("无法打开文件选择器")
        }
    }

    /**
     * 通知权限的结果。
     *
     * 被拒时要把开关**拨回去**：开关停在「开」而权限没给，用户下次会以为提醒坏了。
     * 拨回去之前先摘掉监听器 —— 否则这一次 `isChecked = false` 又会触发一遍「关闭」分支。
     */
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_NOTIF) return
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        DiagLog.i(TAG, "POST_NOTIFICATIONS 结果：granted=$granted")
        val sw = notifSwitchView ?: return
        if (granted) {
            prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, true).apply()
            Notifier.ensureChannels(this)
            notice("已开启任务完成提醒")
        } else {
            prefs.edit().putBoolean(DshApp.PREF_NOTIF_TURN, false).apply()
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = false
            sw.setOnCheckedChangeListener(notifSwitchListener)
            status("没有通知权限，提醒未开启", err = true)
        }
        refreshNotifHintView?.invoke()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK_KEY || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        // 原样拷贝到应用私有目录（OpenSSH 私钥由 Rust 核心直接解析，含口令的也能用）。
        status("正在导入私钥…")
        Thread {
            val dest = File(filesDir, "ssh_private_key")
            val ok = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                dest.exists() && dest.length() > 0L
            } catch (e: Exception) {
                DiagLog.w(TAG, "读取私钥失败：${e.javaClass.simpleName}: ${e.message}")
                false
            }
            onUi {
                if (ok) {
                    sshKeyPathInput?.setText(dest.absolutePath)
                    status("私钥已导入")
                } else {
                    status("读取私钥失败", err = true)
                }
            }
        }.apply { name = "ssh-key-import"; isDaemon = true }.start()
    }

    private fun status(msg: String, err: Boolean = false) {
        showStatus(msg, err, persist = true)
    }

    /**
     * 底部状态条：一条**用完就该走**的回执（「已断开」「已取消连接」「已开启提醒」…）。
     *
     * 与 [status] 的分工是**寿命**，不是颜色：这些回答的都是「我刚才那一下成了吗」，
     * 看过就没用了；留着不只是噪音 —— 它会跟顶上的状态块说同一件事（底部「已断开」+
     * 顶部「未连接」），甚至变成过时信息。所以 [STATUS_NOTICE_MS] 之后自己消失。
     */
    private fun notice(msg: String) {
        showStatus(msg, err = false, persist = false)
    }

    private fun showStatus(msg: String, err: Boolean, persist: Boolean) {
        // 先作废上一条的定时器：否则「已断开」的 5 秒到点会把随后那条
        // 「没有通知权限…」一起抹掉（后写的常驻提示被前一条的收尾带走）。
        statusHide?.let { ui.removeCallbacks(it) }
        statusHide = null
        val v = statusView ?: return
        v.text = msg
        v.setTextColor(if (err) COL_ERROR else COL_MUTED)
        v.visibility = if (msg.isBlank()) View.INVISIBLE else View.VISIBLE
        if (msg.isBlank()) return
        // 状态条上的字此前不进日志：真机排查「屏幕上那句是什么时候写的」只能靠截图时间戳。
        DiagLog.i(TAG, "状态条：${if (persist) "常驻" else "${STATUS_NOTICE_MS / 1000}s 后自隐"}：$msg")
        if (persist) return
        val hide = Runnable {
            statusHide = null
            statusView?.apply {
                text = ""
                visibility = View.INVISIBLE
            }
        }
        statusHide = hide
        ui.postDelayed(hide, STATUS_NOTICE_MS)
    }

    // ── SSH 隧道 ─────────────────────────────────────────────
    /**
     * 手动连接（强制重建隧道）。
     *
     * @param attempt 调用方（[MainActivity.onPrimaryAction] 里那个局部函数）自增后的尝试计数。
     *   两个 `onUi` 回调都拿它与 [connectAttempt] 比对：用户中途按了「取消连接」时，
     *   这次拨号的结果必须作废 —— 否则回程会把「已取消连接」覆盖成「隧道建立失败」，
     *   极端时序下还会把界面改写。
     */
    private fun connectViaSsh(
        sshHost: String,
        sshPort: Int,
        sshUser: String,
        remotePort: Int,
        auth: SshTunnel.Auth,
        attempt: Int,
    ) {
        // 状态条让位给状态块与 ①②③：这一屏上「正在连接」由状态块那句 + 主按钮的
        // 「取消连接」表达，状态条只负责报错与一次性提示，这里先把上一轮的残留清掉。
        status("")
        guideStep3Show()
        val app = application as DshApp
        val cfg = buildSshConfig(sshHost, sshPort, sshUser, remotePort, auth)
        DiagLog.i(TAG, "connectViaSsh: 手动连接（强制重建）$sshUser@$sshHost:$sshPort → 远端 $remotePort " +
            "auth=${if (auth is SshTunnel.Auth.KeyPair) "key" else "password"} attempt=$attempt")
        Thread {
            // 用户明确点了连接 → 强制重建（可能正是一条他自己觉得有问题的隧道）
            val tunnel = app.ensureTunnel(cfg, force = true)
            val base = tunnel?.localBaseUrl
            DiagLog.i(TAG, "connectViaSsh: ensureTunnel(force=true) → base=$base attempt=$attempt")
            // 失败先退：隧道没起来就不再干跑 token 探测（4×8s 白等）
            if (tunnel == null || base == null) {
                DiagLog.w(TAG, "connectViaSsh: 隧道建立失败（attempt=$attempt）")
                onUi {
                    if (connectAttempt != attempt) {
                        DiagLog.i(TAG, "connectViaSsh: 这次尝试已被取消/取代（attempt=$attempt " +
                            "当前=$connectAttempt），丢弃失败回调")
                        return@onUi
                    }
                    connectFailed = true
                    // 提示词跟登录方式：私钥用户看到「检查密码」会懵
                    val what = if (auth is SshTunnel.Auth.KeyPair) "私钥" else "密码"
                    val hint = TunnelFailureHints.hint(app.lastTunnelError)
                    status(hint ?: "连不上你的电脑")
                    guideLine(1, "① 检查电脑 ✗ "
                        + (hint ?: "连不上你的电脑（检查地址/账号/$what）"), state = null)
                    guideLine(2, "② 建立安全通道 未开始", state = true)
                    // ensureTunnel 已把旧隧道关掉，这里必须刷新，否则
                    // 「断开连接」会留在屏幕上指向一个已死的隧道
                    refreshConnectState()
                    endConnect()
                }
                return@Thread
            }
            onUi {
                if (connectAttempt != attempt) return@onUi
                guideLine(1, "① 检查电脑 ✓ 已连上电脑", state = false)
            }
            // 自动获取最新 token（服务重启后旧 token 失效；失败静默回退）
            val token = app.refreshLaunchToken(tunnel, remotePort)
            onUi {
                if (connectAttempt != attempt) {
                    DiagLog.i(TAG, "connectViaSsh: 这次尝试已被取消/取代（attempt=$attempt " +
                        "当前=$connectAttempt），不切屏、不重载")
                    return@onUi
                }
                DiagLog.i(TAG, "connectViaSsh: token=${if (token != null) "已获取" else "未获取（仍尝试打开）"}")
                if (token != null) guideLine(2, "② 建立安全通道 ✓ 已连通", state = false)
                else guideLine(2, "② 建立安全通道 ⚠ 未获取令牌，仍尝试打开", state = null)
                finishConnectedUi(base, "connectViaSsh") {
                    persistSshConfig(sshHost, sshPort, sshUser, remotePort, auth)
                }
            }
        }.apply { name = "ssh-connect"; isDaemon = true }.start()
    }

    /**
     * 连接成功后的统一收尾：落盘 + 写 auto-connect 标记 + 打开原生界面 + 退出「连接中」相位。
     *
     * 手动连接（[connectViaSsh]）、冷启动自动恢复（[autoConnectSsh]）、初始失败后的自动重试
     * 成功（[completeAutoRetryConnection]）都走这里，避免三条成功回程各自维护一套开屏逻辑。
     *
     * token 为空也照样打开原生界面（当前行为）：原生页会在 401/重连时通过
     * [DshApp.refreshLaunchToken] 自动换票；WebView 令牌页已随降级壳移除，这里不再有网页分支。
     */
    private fun finishConnectedUi(base: String, label: String, persist: () -> Unit) {
        persist()
        markAutoConnect()
        connectFailed = false
        DiagLog.i(TAG, "$label: 打开原生界面 base=$base（token 未取到时由原生页自动刷新）")
        showPhase(ConnectPhase.IDLE)
        refreshConnectState()
        endConnect()
        openNativeShell()
        // 多主机切换进度层：连接成功即进入 ③ 打开原生界面完成态。
        hostSwitcher?.onNativeOpened()
    }

    /** 自动重试成功后的后台补完：后台取 token，主线程落盘/开屏（与手动连接共用收尾）。 */
    private fun completeAutoRetryConnection(cfg: SshConfig, base: String) {
        val app = application as DshApp
        val tunnel = app.liveTunnel() ?: app.sshTunnel?.takeIf { it.localBaseUrl == base } ?: return
        Thread {
            val token = app.refreshLaunchToken(tunnel, cfg.remotePort)
            onUi {
                if (app.liveTunnel()?.localBaseUrl != base) {
                    DiagLog.i(TAG, "autoRetry: 隧道已变化（base=$base），丢弃迟到的成功收尾")
                    return@onUi
                }
                DiagLog.i(TAG, "autoRetry: token=${if (token != null) "已获取" else "未获取（仍尝试打开）"}")
                // 已保存的主机配置在发起连接前就已经落盘；只有手动表单的新配置需要补写。
                val persist: () -> Unit = if (cfg.id.isBlank()) {
                    {
                        val auth = if (cfg.usesKey) {
                            SshTunnel.Auth.KeyPair(File(cfg.keyPath), cfg.keyPass.takeIf { it.isNotBlank() })
                        } else {
                            SshTunnel.Auth.Password(cfg.password)
                        }
                        persistSshConfig(cfg.host, cfg.port, cfg.user, cfg.remotePort, auth)
                    }
                } else {
                    {}
                }
                finishConnectedUi(base, "autoRetry", persist)
            }
        }.apply { name = "auto-retry-complete"; isDaemon = true }.start()
    }

    /**
     * 把连接屏的输入与认证信息组装成 [SshConfig]（持久化与建隧道共用一份）。
     *
     * 字段定义在 SshConfig —— 此前这里、`DshApp` 的指纹函数等各处各写一遍，
     * 加字段漏一处就是「保存了但没生效」。
     */
    private fun buildSshConfig(
        sshHost: String, sshPort: Int, sshUser: String, remotePort: Int, auth: SshTunnel.Auth
    ): SshConfig {
        val base = SshConfig(
            host = sshHost,
            port = sshPort,
            user = sshUser,
            remotePort = remotePort,
        )
        return when (auth) {
            is SshTunnel.Auth.Password -> base.copy(
                authType = SshConfig.AUTH_PASSWORD, password = auth.password
            )
            is SshTunnel.Auth.KeyPair -> base.copy(
                authType = SshConfig.AUTH_KEY,
                keyPath = auth.privateKeyFile.absolutePath,
                keyPass = auth.passphrase ?: "",
            )
        }
    }

    /**
     * 把隧道的原始失败原因翻成一句用户能照着做的话。
     *
     * 两条约束同时成立，所以不能把原始错误直接上屏：① 连接屏刻意不出现术语，而 Rust SSH 的
     * 原因是英文机器文本；② 但有些失败**必须**改变用户的下一步（主机身份变了、私钥格式不对）
     * —— 那种情况下「检查地址/账号/密码」是误导，用户会在错误的地方一直试。
     * 所以只认几个能改变动作的签名，其余返回 null，由调用方沿用原来的通用文案。
     * 原始值不会丢：它同时在诊断页与 DiagLog 里。
     */

    /**
     * 清掉 TOFU 记录：`$HOME/.ssh/known_hosts`（HOME = `filesDir`，见 `SshTunnel.homeDir`）。
     *
     * 这是手机端**唯一的出路**。服务器重装、容器重建、或 DHCP 把同一个 IP 分给了另一台机器
     * 之后，`known_hosts` 里的旧指纹会让 Rust SSH（russh）直接拒绝连接 —— 本项目的 TOFU 只放行
     * **未知**主机，不匹配的仍然拒绝。而这个文件在应用私有目录里，
     * 用户没有别的地方可以删，此前只能清应用数据（配置一并丢失）。
     */
    private fun resetKnownHosts() {
        val f = File(filesDir, ".ssh/known_hosts")
        val existed = f.exists()
        val ok = !existed || runCatching { f.delete() }.getOrDefault(false)
        DiagLog.i(TAG, "重置 known_hosts: path=${f.absolutePath} existed=$existed ok=$ok")
        status(
            if (ok) "已清除信任记录，下次连接会重新确认这台电脑"
            else "清除失败：${f.absolutePath}",
            err = !ok
        )
    }

    private fun persistSshConfig(
        sshHost: String, sshPort: Int, sshUser: String, remotePort: Int, auth: SshTunnel.Auth
    ) {
        try {
            // 合并、而不是整串覆盖（审计 M20）：`toJson` 只写当前登录方式那一半，而这里是
            // 整串覆盖 —— 于是「切到私钥连一次」就把密码删了，「切回密码」要重填。
            // 两份都是密文存储，留着另一种方式的凭据没有额外泄漏面。
            val prev = SshConfig.load(prefs)
            val next = buildSshConfig(sshHost, sshPort, sshUser, remotePort, auth)
            val merged = if (next.usesKey) {
                next.copy(password = prev?.password.orEmpty())
            } else {
                next.copy(keyPath = prev?.keyPath.orEmpty(), keyPass = prev?.keyPass.orEmpty())
            }
            SshConfig.save(prefs, merged)
            // 多主机：当前这条也要更新进列表，否则切走再切回来还是旧值。
            // 新建态 → 新 id（顺手完成迁移/新增）；否则沿用当前 id 就地更新。
            val id = if (sshNewHostMode) ""
                     else SshHosts.activeId(prefs).ifBlank { SshHosts.list(prefs).firstOrNull()?.id ?: "" }
            SshHosts.upsert(prefs, merged.copy(id = id))
            sshNewHostMode = false
        } catch (e: Exception) {
            // 空 catch 是审计 A4 点过的另一件事：落盘失败必须留痕，否则「配置没了」无从查起。
            DiagLog.w(TAG, "persistSshConfig 失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ── 诊断信息页（机内取证）────────────────────────────────────
    /**
     * 把「出问题时唯一的证据」放到手机上。
     *
     * 存在的理由见 [DiagLog] 的类注释：普通应用**读不到 logcat**，而 logcat 本身也只是内存
     * 环形缓冲 —— 在这台三星上被每帧一条的 `View.setRequestedFrameRate` 冲掉，5 MiB 撑不到
     * 5 分钟。于是「手机上出了问题却没有任何记录」成了最后的取证缺口。
     *
     * 本页内容 = 上次退出原因（系统落盘的 `ApplicationExitInfo`，应用自己读得到）
     * + 本次运行的内存日志 + 磁盘日志尾部（含上一次运行）。
     *
     * 收集放在后台线程：里面要调 `isHealthy()`（真流量探针，会阻塞到超时）。
     */
    private fun showDiagPage() {
        val box = diagView as? LinearLayout ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            diagView = this
            // WebView 壳已移除：诊断页直接挂到 MainActivity 的根容器上。
            root.addView(this)
        }
        box.removeAllViews()
        box.addView(UiKit.text(this, "诊断信息", 20f, COL_TITLE, bold = true))

        val body = TextView(this).apply {
            textSize = 10f
            setTextColor(COL_MUTED)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "（正在收集…）"
        }
        diagBody = body
        box.addView(
            ScrollView(this).apply { setBackgroundColor(COL_BG); addView(body) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                .apply { topMargin = dp(10) }
        )

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            UiKit.button(this, "复制全部", UiKit.Style.SECONDARY) {
                val text = body.text.toString()
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("dsh-handheld 诊断信息", text))
                Toast.makeText(this, "已复制 ${text.length} 字", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            UiKit.button(this, "关闭", UiKit.Style.PRIMARY) { diagView?.visibility = View.GONE },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        box.addView(row, rowParams(top = dp(10), width = ViewGroup.LayoutParams.MATCH_PARENT))
        box.visibility = View.VISIBLE

        Thread {
            // 诊断页自己绝不能把 App 弄死：收集失败就显示失败
            val text = try {
                buildDiagText()
            } catch (e: Throwable) {
                "（收集失败：${e.javaClass.simpleName}: ${e.message}）"
            }
            onUi { if (diagView?.visibility == View.VISIBLE) diagBody?.text = text }
        }.apply { name = "diag-collect"; isDaemon = true }.start()
    }

    /**
     * 诊断页正文。**在后台线程组装**（[SshTunnel.isHealthy] 会阻塞）。
     *
     * WebView 与旧 `prefs["url"]` 已随降级壳移除；这里只保留连接/重试/事件流相关事实。
     */
    private fun buildDiagText(): String {
        val t = (application as? DshApp)?.sshTunnel
        return buildString {
            append("── 上次退出 ──\n")
            append(DiagLog.lastExitSummary ?: "（无记录：首次运行，或系统低于 Android 11）")
            append("\n\n── 当前状态 ──\n")
            append("版本       ").append(pkgVer()).append('\n')
            append("Rust 核心  ").append(RustCore.version()).append('\n')
            append("连接相位   ").append(connectPhase)
                .append(" failed=").append(connectFailed).append('\n')
            append("自动连接   ").append(prefs.getBoolean(DshApp.PREF_AUTO_CONNECT, false)).append('\n')
            append("隧道       ").append(t?.localBaseUrl ?: "（无）")
            if (t != null) append("   健康=").append(t.isHealthy())
            append('\n')
            append("自动重试   ").append(retryAttempt).append(" 次（0 = 不在重试），nextInMs=")
                .append(if (retryNextAt > 0L) retryNextAt - SystemClock.elapsedRealtime() else 0L)
                .append('\n')
            append("\n── 本次运行日志（").append(DiagLog.stats()).append("）──\n")
            append(DiagLog.snapshot().ifEmpty { "（空）" }).append('\n')
            val tail = DiagLog.persistedTail()
            if (tail.isNotEmpty()) {
                append("\n── 磁盘日志尾部（含上一次运行）──\n").append(tail).append('\n')
            }
        }
    }

    private fun pkgVer(): String = try {
        "v${packageManager.getPackageInfo(packageName, 0).versionName}"
    } catch (_: Exception) {
        "v?"
    }

    // ── 生命周期 ──────────────────────────────────────────────
    override fun onResume() {
        super.onResume()
        DiagLog.i(TAG, "onResume: tunnel=${(application as DshApp).sshTunnel != null}")
        refreshConnectState()
        nudgeTunnelOnForeground()
    }

    /**
     * 可见性计数（[DshApp.onActivityStarted]）—— 决定「回合结束时要不要弹通知」。
     *
     * 用 onStart/onStop 而不是 onResume/onPause：后者在**权限对话框、系统弹窗**盖上来时也会
     * 触发（那一刻用户其实还在这一屏上，只是被系统对话框挡住），会把「前台」误判成「后台」，
     * 于是自己刚点的开关立刻给自己发一条通知。
     */
    override fun onStart() {
        super.onStart()
        (application as? DshApp)?.onActivityStarted()
    }

    override fun onStop() {
        (application as? DshApp)?.onActivityStopped()
        super.onStop()
    }

    /**
     * 回前台时把「立即检查 / 必要时重连」交给 Rust TunnelManager（nudgeNow）。
     *
     * 真流量探针、4 次 miss、退避与重建统一由 Rust supervisor 负责（审计 F6）：MainActivity
     * 不再自起 `tunnel-probe` / `tunnel-rebuild` 与 supervisor 竞争。nudgeNow 会打断退避等待，
     * 探针不健康时跳过 miss 直接重连；恢复后由 Rust Base/connected 事件驱动原生页与事件流。
     * 原生页自身的回前台 nudge 由原生界面侧接入（同一 Rust 入口）。
     */
    private fun nudgeTunnelOnForeground() {
        val app = application as? DshApp ?: return
        app.sshTunnel?.nudgeNow()
        // 回前台也把事件流对齐一次：同基址会唤醒长退避，异基址会重建订阅。
        app.syncEventsClient()
    }

    override fun onDestroy() {
        DiagLog.i(TAG, "onDestroy: isFinishing=$isFinishing（隧道由 DshApp 持有，不随 Activity 销毁）")
        // 先履行生命周期契约：此后所有 onUi 回调与延时任务都作废，避免一个已销毁的实例
        // 去改共享状态（自动连接标记、DshApp 的隧道）。
        alive.set(false)
        ui.removeCallbacksAndMessages(null)
        hostSwitcher?.onDestroy()
        (application as? DshApp)?.removeTunnelObserver(tunnelObserver)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 切换主机进行中：进度层不可被 BACK 按没（A3），这一下直接吃掉。
        if (hostSwitcher?.onBackPressed() == true) return
        when {
            // 诊断页盖在最上面，先关它（否则连接屏的 BACK 语义会把 App 退到后台、诊断页还留着）。
            diagView?.visibility == View.VISIBLE -> {
                DiagLog.i(TAG, "BACK: 关闭诊断页")
                diagView?.visibility = View.GONE
            }
            else -> when (ConnectDecisions.backOnConnectScreen(connectFacts())) {
                // A2：表单展开时先收表单（Android 惯例：BACK 先退一层 UI），再按才退后台。
                ConnectBack.COLLAPSE_FORM -> {
                    DiagLog.i(TAG, "BACK: 连接屏 → 收起连接设置")
                    // 复用「收起」那一下的完整路径（含它自己的连接中守卫与摘要刷新）——
                    // `updateSummary` 是构建函数里的局部函数，这里够不到；
                    // 也避免把「收起」这件事写成两份。
                    settingsAction?.performClick()
                }
                ConnectBack.TO_BACKGROUND -> {
                    DiagLog.i(TAG, "BACK: 连接屏 → 退到后台（隧道保持）")
                    moveTaskToBack(true)
                }
            }
        }
    }

    /**
     * 沉浸式全屏：内容画到状态栏/导航栏后面（含刘海）。
     * 同时使用 WindowInsetsController（API 30+ 正道）和传统 systemUiVisibility 标志，
     * 以兼容三星 One UI / 不同系统版本对沉浸式的处理差异。
     *
     * targetSdk 35（2026-09-22）起 Android 15 会**强制** edge-to-edge，也就是第一行
     * `setDecorFitsSystemWindows(false)` 的效果成为默认。这条调用保留是对的：对 Android 14
     * 及更早（minSdk 26）它仍是必需的，对 15+ 则退化为幂等。
     *
     * 下面三处 deprecated 调用的现状（都是**已知且无害**，别当 bug 追）：
     * - `statusBarColor` / `navigationBarColor`：35 起 no-op，但设的值本来就是 TRANSPARENT，
     *   与 edge-to-edge 的默认结果相同。
     * - `systemUiVisibility`：35 下仍可用（未移除），但注释里说的「部分 One UI / 老系统
     *   依赖它」这一路径**需要在真机上复验** —— 见 known-issues 的 targetSdk 35 清单。
     */
    private fun applyImmersive() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        // 让状态栏/导航栏区域透明，内容从下面一直铺到屏幕边缘
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        window.decorView.post {
            val c = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            c.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                   androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // 传统沉浸标志兜底（部分 One UI / 老系统依赖它才能真正全屏）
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

    // ── 小工具 ────────────────────────────────────────────────
    /** 连接守卫：CAS 置位；失败时提示用户等待。 */
    private fun beginConnect(): Boolean {
        if (!connecting.compareAndSet(false, true)) {
            // 一次性提示，不是失败：用户只是手快了，顶上那行「连接中…」才是真相。
            notice("正在连接中，请稍候…")
            return false
        }
        return true
    }

    private fun endConnect() { connecting.set(false) }

    /**
     * 作废在飞的连接尝试，**并把连接守卫放掉**。
     *
     * 为什么必须成对：被作废的回程（`connectViaSsh` / `autoConnectSsh` 里那些
     * `if (connectAttempt != attempt) { …; return@onUi }`）**刻意不调 [endConnect]** —— 它只是
     * 「丢弃这次回调」，释放责任落在**作废者**身上。
     *
     * 2026-09-17 审计 H1：`cancelConnect` 履行了这件事，`disconnectCurrent` 漏了 —— 在
     * 「连接中」窗口里点一次「断开连接」（回前台探针失败后的重建期间、冷启动自动恢复期间都
     * 可达），守卫就永远停在 true：此后主按钮只回「正在连接中，请稍候…」，**只能杀进程**。
     * 抽成一个函数，免得下次再漏。
     */
    private fun invalidateAttempt() {
        connectAttempt++
        endConnect()
    }

    // ── 引导流进度行（类级：connectViaSsh/autoConnectSsh 共用）────
    /** 进入「连接中」：相位 + ① 行文案一起复位。 */
    private fun guideStep3Show() {
        showPhase(ConnectPhase.CONNECTING, resetGuide = true)
    }
    /** 引导行统一按 ①②③ 编号（1 起）；此前映射是 0 基、调用方传 1 基，
     *  导致「① 检查电脑」被写进第二行、② 行永远不更新。 */
    private fun guideLineView(index: Int): TextView? = when (index) {
        1 -> stepGuideLine1
        2 -> stepGuideLine2
        else -> stepGuideLine3
    }

    /**
     * 写引导行。
     *
     * @param state `true` = 进行中（灰），`false` = 完成（亮），`null` = 失败（红）。
     *   三态用可空布尔表达，好过原来三个只差一个颜色的函数（`guideLineDone` 与
     *   `guideLine` 的默认行为本来就完全一致）。
     */
    private fun guideLine(index: Int, text: String, state: Boolean? = true) {
        val v = guideLineView(index) ?: return
        v.text = text
        v.setTextColor(
            when (state) {
                true -> COL_MUTED
                false -> COL_ACCENT
                null -> COL_ERROR
            }
        )
    }
    /**
     * 把控件滚进视野。
     *
     * 用在「校验失败 → 指出是哪个输入框」：错误行贴在字段下面，但字段可能在折叠区里、
     * 也可能在屏幕外，不滚过去等于只报了个看不见的错。
     */
    private fun scrollFieldIntoView(target: View) {
        val sc = connectScroll ?: return
        val content = connectContent ?: return
        var y = 0
        var cur: View? = target
        while (cur != null && cur !== content) {
            y += cur.top
            cur = cur.parent as? View
        }
        val to = (y - dp(90)).coerceAtLeast(0)
        sc.post {
            sc.smoothScrollTo(0, to)
            target.requestFocus()
        }
    }

    /** 关闭并释放当前 SSH 隧道（无则 no-op）。所有权在 DshApp，这里只是转发。 */
    private fun closeCurrentTunnel() {
        (application as DshApp).closeTunnel()
    }

    /**
     * 保存的配置够不够「直接连」：地址、账号在，且认证材料齐。
     *
     * 用它决定连接屏初始是折叠还是摊开 —— 判据是**配置本身**，不是「上次展开过吗」：
     * 少一个要持久化的状态，也少一类「展开了却是空的」故障。
     */
    private fun savedConfigUsable(): Boolean {
        val c = SshConfig.load(prefs) ?: return false
        if (!c.isComplete) return false
        return if (c.usesKey) c.keyPath.isNotBlank() else c.password.isNotEmpty()
    }

    /**
     * 取消进行中的连接。
     *
     * 与 [disconnectCurrent] 一样要清 auto-connect 标记（显式取消后冷启动不应自动重连），
     * 并 `connectAttempt++`：那条仍在飞的拨号会以「隧道建立失败」回来，不作废它就会把
     * 「已取消连接」覆盖成一条吓人的报错。
     */
    private fun cancelConnect() {
        DiagLog.i(TAG, "cancelConnect: 用户取消连接（作废在飞的拨号 attempt=$connectAttempt）")
        invalidateAttempt()
        connectFailed = false
        closeCurrentTunnel()
        clearAutoConnect()
        showPhase(ConnectPhase.IDLE)
        notice("已取消连接")
    }

    /**
     * 断开连接：停隧道、清 auto-connect 标记、回连接屏。
     *
     * @param clearAutoFlag 用户显式点「断开连接」时 true（默认）；下拉/弹层「换一台」在内部
     *   拆旧隧道时传 false —— 那是切换而不是放弃自动连接（重连成功会重新置 true）。
     */
    private fun disconnectCurrent(clearAutoFlag: Boolean = true) {
        DiagLog.i(TAG, "disconnectCurrent: 关闭隧道" + if (clearAutoFlag) "，清除自动连接标记" else "")
        // 作废 + **释放守卫**：漏掉释放就是审计 H1 那条「永久连不上」（见 invalidateAttempt）
        invalidateAttempt()
        connectFailed = false
        closeCurrentTunnel()
        if (clearAutoFlag) clearAutoConnect()
        showConnectScreen()
        notice("已断开")
    }

    /**
     * 按隧道状态刷新连接屏。
     *
     * 自身**不碰控件**：全部交给 [syncConnectUi] 一处重画。
     */
    private fun refreshConnectState() {
        syncConnectUi()
        val tunneled = (application as DshApp).liveTunnel() != null
        DiagLog.i(TAG, "refreshConnectState: phase=$connectPhase failed=$connectFailed tunneled=$tunneled " +
            "primary=${connectMainBtn?.text} disconnect=${disconnectLink?.visibility == View.VISIBLE}")
        // 隧道活着时状态块已经写着「已连上电脑」，状态条再写一遍就是同一句话说两次；
        // 这里只清掉残留的进度文案。
        if (tunneled && !connectFailed) status("")
    }

    /**
     * 回到连接屏统一收口：回常态 + 复位进度行。
     *
     * 相位按**配置是否齐全**决定（缺东西就摊开表单），不再无条件停在「填表」那一步。
     */
    private fun showConnectScreen() {
        connectFailed = false
        DiagLog.i(TAG, "showConnectScreen: 回连接屏（tunnel=${(application as DshApp).sshTunnel != null}）")
        connectView?.visibility = View.VISIBLE
        showPhase(
            if (savedConfigUsable()) ConnectPhase.IDLE else ConnectPhase.EDIT,
            resetGuide = true
        )
    }

    private fun resetGuideLines() {
        guideLine(1, "① 检查电脑 等待连接…", state = true)
        guideLine(2, "② 建立安全通道", state = true)
        guideLine(3, "③ 打开原生界面", state = true)
    }

    /**
     * 连接成功：持久化自动连接标记，并清掉旧版 `prefs["url"]`（避免旧键在显式断开/取消后
     * 把自动连接「复活」）。
     */
    private fun markAutoConnect() {
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, true).remove(PREF_LEGACY_URL).apply()
    }

    /** 显式断开连接 / 取消连接 / 删除主机：清 auto-connect 标记（冷启动不再自动拨号）。 */
    private fun clearAutoConnect() {
        prefs.edit().putBoolean(DshApp.PREF_AUTO_CONNECT, false).remove(PREF_LEGACY_URL).apply()
    }

    /** 纵向排列最常用的 LayoutParams；定义在 UiKit（此前本文件里有两份逐字相同的副本）。 */
    private fun rowParams(top: Int = 0, width: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
                          height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        UiKit.rowParams(top, width, height)

    private fun dp(n: Int) = UiKit.dp(this, n)
}
