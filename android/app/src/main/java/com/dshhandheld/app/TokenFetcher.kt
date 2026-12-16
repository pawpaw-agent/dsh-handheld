package com.dshhandheld.app

import android.content.SharedPreferences
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.SshTunnel

/**
 * 通过 SSH 自动获取 dsh web 的浏览器认证 token（journald 日志 / 运行日志）。
 * 各来源的 token 全部收集后逐个向服务端验证，用第一个被接受的；失败返回 null。
 */
object TokenFetcher {
    /** dsh 0.1.2+ 一次性启动 token 的偏好键（服务重启后自动更新）。 */
    const val PREF_SERVER_TOKEN = "server_token"
    private const val TAG = "DshHandheld"
    private const val MAX_TOKEN_CANDIDATES = 12

    /** 从命令输出解析候选 token：去首尾空白、长度 ≥ 40、去重、最多 12 个。 */
    fun parseCandidates(raw: String?): List<String> =
        raw?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.length >= 40 }
            ?.distinct()
            ?.take(MAX_TOKEN_CANDIDATES)
            .orEmpty()
    fun fetch(tunnel: SshTunnel, prefs: SharedPreferences): String? {
        // SSH 非交互会话通常没有 XDG_RUNTIME_DIR，而 journalctl --user 依赖它
        // 定位用户会话的 systemd 实例 —— 显式导出（UID 1000 为主流桌面/服务器用户）。
        val xdg = "export XDG_RUNTIME_DIR=/run/user/$(id -u 2>/dev/null || echo 1000); "
        // 收集：**每个来源取最新几条**（不是全部）。关键教训（2026-10-23 第二次踩到）：
        // 早先这里不截断、把 journal 的全部 token 按时间正序都吐出来，再在 Kotlin 侧
        // `take(12)` —— 而**最新的那一条排在最后**，还没来得及验证就被截掉了，
        // 于是 12 个候选全是历史 token、全 401。现在改成「每个来源 tail 取最新」，
        // 并把 systemd 的 journal 放最前（当前部署就是 systemd 起的）。
        val collect = xdg +
            "{ " +
            // 1) system journal 按用户单元过滤 —— systemd 部署下最新 token 的落点。
            //
            //    ⚠️ 窗口必须够大：token 行是**进程启动时**写的那一条，之后 dsh 还会写很多
            //    日志。2026-10-26 真机踩到：该 unit 当时共 568 行，而这里是 -n 400 ——
            //    启动那行正好被挤到窗口外，三条 journal 分支**全空**，候选只剩文件里的
            //    旧 token（3 个全 401）。按 unit 过滤后 journal 本身很小，宁可窗口开大。
            "journalctl _SYSTEMD_USER_UNIT=dsh-web.service -n 20000 --no-pager 2>/dev/null " +
            "| grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; " +
            "journalctl --user -u dsh-web.service -n 20000 --no-pager 2>/dev/null " +
            "| grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; " +
            "journalctl -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; " +
            // 2) 手动脚本部署：运行日志按 mtime 新→旧，各取最后一条
            "ls -t ~/.dsh/run/web-*.log 2>/dev/null | head -3 | while read f; do " +
            "grep -hoE 'token=[A-Za-z0-9_-]+' \"\$f\" 2>/dev/null | tail -1; done; " +
            // 3) 老路径兜底
            "for f in ~/.dsh/web.log ~/.dsh/web_log ~/.dsh/dsh-web.log; do " +
            "grep -hoE 'token=[A-Za-z0-9_-]+' \"\$f\" 2>/dev/null | tail -1; done; " +
            "} | sed 's/^token=//' | awk 'length >= 40'"
        val raw = tunnel.execOnce(collect)
        val candidates = parseCandidates(raw)
        DiagLog.i(TAG, "autoFetchToken: 收集到 ${candidates.size} 个候选")
        if (candidates.isEmpty()) {
            DiagLog.w(TAG, "autoFetchToken: 无候选；fall back to manual token")
            return null
        }
        // 验证：哪个 token 服务端认。只记序号与状态码，不记 token 本身。
        val remotePort = SshConfig.load(prefs)?.remotePort ?: SshConfig.DEFAULT_REMOTE_PORT
        for ((i, tok) in candidates.withIndex()) {
            val code = tunnel.execOnce(
                "curl -s -o /dev/null -w '%{http_code}' --max-time 6 " +
                    "'http://127.0.0.1:$remotePort/?token=$tok' 2>/dev/null"
            )?.trim()
            val accepted = code == "303" || code == "200"
            DiagLog.i(TAG, "autoFetchToken: 候选#$i 验证=${code ?: "null"} ${if (accepted) "接受" else "跳过"}")
            if (accepted) {
                // 只记长度：令牌前缀本身也是凭据
                DiagLog.i(TAG, "autoFetchToken: SUCCESS（已验证）len=${tok.length}")
                SecurePrefs.putString(prefs, PREF_SERVER_TOKEN, tok)
                return tok
            }
        }
        // 全都验证不过 —— 可能是自定义部署（日志里拿不到 token），回退首个候选让流程照旧走；
        // 真拿不到就由 401 的令牌提示页兜底。
        val fallback = candidates.first()
        DiagLog.w(TAG, "autoFetchToken: 无一验证通过，回退首候选 len=${fallback.length}")
        SecurePrefs.putString(prefs, PREF_SERVER_TOKEN, fallback)
        return fallback
    }
}
