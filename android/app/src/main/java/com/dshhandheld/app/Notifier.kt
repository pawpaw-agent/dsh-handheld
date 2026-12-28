package com.dshhandheld.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.dshhandheld.diag.DiagLog

/**
 * 应用内通知。
 *
 * ## 为什么要有它
 *
 * 在此之前，「dsh 干完活了」这件事是**服务端经微信推送**给用户的（见 [DshApp] 类注释里的
 * 历史记录）—— 想在手机上知道结果，得先让电脑把消息发到微信，再让微信叫你。
 * 那条路要服务端配合，而且消息绕出 App 又绕回来。2026-09-14 起改由 App 自己发：
 * 页面里我们自己的适配插件报告「这一轮生成结束了」，App 落一条通知。
 *
 * ## 两条通知、两个渠道
 *
 * 重要性不同，用户可以分别关：
 *
 * | 渠道 | 名称 | 重要性 | 用途 |
 * |---|---|---|---|
 * | `dsh-turn-hi` | 任务完成 | `IMPORTANCE_HIGH` | 「你等的那个结果好了」，**浮到屏幕上** |
 *
 * 曾经还有一条 `dsh-tunnel`（前台服务「保持连接」的凭据）：隧道保活层已在
 * 2026-10-31 移除（这个 App 不需要保活，只要重连可靠），该渠道只在设备上留了个
 * 空壳，由 [ensureChannels] 顺手删掉。
 *
 * ⚠️ `dsh-turn-hi` 的 `-hi` 是**渠道迁移**留下的：0.1.11 用的是 `dsh-turn`
 * （`IMPORTANCE_DEFAULT`）。Android 的渠道一旦创建，**重要性只有用户能改**，
 * App 改不动 —— 所以「任务完成要弹横幅」只能换一个新 id 重建，同时删掉旧渠道
 * （见 [ensureChannels]）。真机实测：0.1.11 那条只在通知栏里，不弹横幅。
 *
 * 注意一条系统规则：Android 13+ 的 `POST_NOTIFICATIONS` 是**一次性**授权，用户为了
 * 任务完成提醒批准之后，隧道那条常驻通知也会跟着出现（不能只批一半）。它是静默的，
 * 且任务管理器里本来就能看到这个前台服务 —— 不算多暴露了什么。
 *
 * ## 什么时候不该发
 *
 * 前台不发（用户正看着屏幕，响一声只会烦人）、开关关着不发、没授权不发 —— 三条判断都在
 * [DshApp.onHostTurnStatus] 里，这里只管「怎么发」。
 *
 * 2026-12-21：通知额外携带触发会话的 id（[EXTRA_SESSION_ID]），点击后由 MainActivity 请求
 * 原生页直达对应会话；回合结束后的 3s 空闲确认与 Goal 自动续跑去抖由 DshApp 负责。
 */
object Notifier {

    private const val TAG = "DshNotifier"

    /**
     * 任务完成渠道（[ensureChannels] 里创建）。
     *
     * 换过 id（见类注释）：旧的是 `dsh-turn`（DEFAULT，不弹横幅）。
     */
    const val CHANNEL_TURN = "dsh-turn-hi"

    /** 旧的完成渠道：只在 [ensureChannels] 里删掉它，不再往里发东西。 */
    private const val CHANNEL_TURN_LEGACY = "dsh-turn"

    /**
     * 「在等你选择」渠道的**遗留 id**：那条通知的触发源只有页面侧（注入层），随注入层
     * 一起没了。这里只用来把设备上可能还留着的渠道删掉。
     */
    private const val CHANNEL_ASK_LEGACY = "dsh-ask"

    /**
     * 用固定 id：连着干完几轮只留最新一条，而不是在通知栏里堆一排。
     * （id 1 归已移除的前台服务通知，沿用历史值以免和旧通知撞车。）
     */
    private const val ID_TURN = 2

    /** 通知点击携带的触发会话 id；由 MainActivity 读取并转交给原生页直达。 */
    const val EXTRA_SESSION_ID = "dsh_handheld_notification_session_id"

    /** 已移除的隧道保活前台服务用过的渠道 id，仅用于清理。 */
    private const val CHANNEL_TUNNEL_LEGACY = "dsh-tunnel"


    /** 建渠道。可重复调用（已存在就跳过）。2026-09-25 起只剩「任务完成」一条。 */
    fun ensureChannels(context: Context) {
        val channelId = CHANNEL_TURN
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        // 渠道迁移：旧的 `dsh-turn`（DEFAULT，不弹横幅）删掉。留着只会让设置页多一条
        // 永远不会响的「任务完成」。删除对用户是可见的（那条会从设置里消失），
        // 但它本来就只是一条从未被用户调过的渠道 —— 0.1.11 到 0.1.12 之间才存在。
        if (channelId == CHANNEL_TURN && nm.getNotificationChannel(CHANNEL_TURN_LEGACY) != null) {
            nm.deleteNotificationChannel(CHANNEL_TURN_LEGACY)
            DiagLog.i(TAG, "已删除旧渠道 $CHANNEL_TURN_LEGACY（换成 $CHANNEL_TURN，任务完成要弹横幅）")
        }
        // 「在等你选择」渠道的清理（2026-09-25）：它的触发源随注入层一起移除，
        // 设备上若创建过就删掉 —— 否则设置页里永远躺着一条不会再响的渠道。
        if (channelId == CHANNEL_TURN && nm.getNotificationChannel(CHANNEL_ASK_LEGACY) != null) {
            nm.deleteNotificationChannel(CHANNEL_ASK_LEGACY)
            DiagLog.i(TAG, "已删除不再使用的渠道 $CHANNEL_ASK_LEGACY")
        }
        // 隧道保活前台服务已移除（2026-10-31）：它那条「保持连接」渠道会在设置页里
        // 永远躺着一条不会再响的通知分类，顺手删掉。
        if (nm.getNotificationChannel(CHANNEL_TUNNEL_LEGACY) != null) {
            nm.deleteNotificationChannel(CHANNEL_TUNNEL_LEGACY)
            DiagLog.i(TAG, "已删除不再使用的渠道 $CHANNEL_TUNNEL_LEGACY（保活层已移除）")
        }
        if (nm.getNotificationChannel(channelId) != null) return
        // HIGH 而不是 DEFAULT：只有 HIGH 及以上才允许**浮到屏幕上**（heads-up）。
        // 0.1.11 用 DEFAULT，真机上只在通知栏里躺着 —— 用户的原话是
        // 「有通知但不是弹出横幅通知」。渠道重要性创建后 App 改不动，所以换了 id。
        nm.createNotificationChannel(
            NotificationChannel(channelId, "任务完成", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "dsh 生成结束时提醒你（App 在后台时才发），会浮到屏幕上"
                setShowBadge(true)
            }
        )
    }

    /**
     * 现在能不能发通知：系统开关 + Android 13+ 的运行时权限。
     *
     * `areNotificationsEnabled()` 在 API 24+ 都有；权限那一项只在 33+ 存在。
     */
    fun allowed(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        // App 级开着，用户仍可能把**单个渠道**关成 IMPORTANCE_NONE（设置里「任务完成」那一类）。
        // 那时 notify() 是静默 no-op，而我们照样写「已发任务完成通知」——把静默失效伪装成成功
        // （审计 M19）。渠道还没建出来时视为可用（建之前的调用本来就少见）。
        val ch = nm.getNotificationChannel(CHANNEL_TURN)
        if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) {
            DiagLog.w(TAG, "「任务完成」渠道被用户在系统设置里关掉了，通知不会显示")
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    /** 撤回「任务完成」通知（用户关掉开关时调用，别留一条撤不掉的历史）。 */
    fun cancelTurn(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(ID_TURN)
    }

    /**
     * 发一条「这一轮结束了」。
     *
     * @param title 会话标题（页面给的），空则用一句兜底文案 —— 通知里最该出现的是
     *   「哪个会话」，其次是「它做完了」，所以标题优先放会话名。
     */
    fun turnDone(context: Context, title: String?, sessionId: String? = null) {
        if (!allowed(context)) {
            DiagLog.w(TAG, "通知不可用（开关或权限），丢弃这条任务完成通知")
            return
        }
        ensureChannels(context)
        val target = Intent(context, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        if (!sessionId.isNullOrBlank()) target.putExtra(EXTRA_SESSION_ID, sessionId)
        val open = PendingIntent.getActivity(
            context, 0,
            target,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = title?.takeIf { it.isNotBlank() } ?: "回到 App 看结果"
        val detail = if (sessionId.isNullOrBlank()) text else text + "\n点击打开对应会话"
        // 弹不弹横幅由**渠道重要性**决定（CATEGORY 只是一句语义标注）：HIGH + 有提示音
        // 才会浮到屏幕上。所以这里保持 CATEGORY_STATUS 的语义，不去蹭 MESSAGE/CALL。
        val n = Notification.Builder(context, CHANNEL_TURN)
            .setContentTitle("dsh 做完了")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.notify(ID_TURN, n)
        }.onSuccess { DiagLog.i(TAG, "已发任务完成通知：session=${sessionId.orEmpty()}") }
            .onFailure { DiagLog.w(TAG, "notify 失败：${it.javaClass.simpleName}: ${it.message}") }
    }
}
