package com.dshhandheld.app

/**
 * 把隧道的原始失败原因翻成一句用户能照着做的话。
 * 原始错误是 dbclient 的英文输出，且连接屏不出现术语；只识别能改变下一步动作的签名，
 * 其余返回 null，由调用方沿用通用文案。原始值仍在诊断页与 DiagLog 里。
 */
object TunnelFailureHints {
    fun hint(raw: String?): String? {
        val r = raw?.lowercase() ?: return null
        return when {
            // dbclient: "ssh-ed25519 host key mismatch for <host> !"
            r.contains("host key mismatch") ->
                "这台电脑的 SSH 身份和上次不一样（重装过系统？）。展开「连接设置」，" +
                    "点「重置已信任的电脑身份」之后再连"
            // DshApp.resolveAuth 的判定（dbclient 解不开带口令的密钥）
            r.contains("带口令") ->
                "私钥带口令，手机端解不开：请先在电脑上执行 ssh-keygen -p -N \"\" 去掉口令再导入"
            r.contains("缺少 libdropbearconvert") ->
                "APK 里缺少私钥转换工具（构建不完整？）"
            r.contains("不像是一把 ssh 私钥") ->
                "选中的文件不是 SSH 私钥"
            r.contains("密钥文件不存在") ->
                "私钥文件不在了，请重新导入"
            // dbclient 读不了非 dropbear 格式时的原始输出（正常路径下已被转换挡掉）
            r.contains("string too long") || r.contains("failed loading keyfile") ->
                "私钥读不了（dbclient 只认 dropbear 格式）"
            r.contains("permission denied") || r.contains("no auth methods") ->
                "服务器拒绝了登录：账号或密码/私钥不对"
            r.contains("connection refused") ->
                "电脑上没有 SSH 服务在监听（端口填对了吗？）"
            r.contains("timed out") || r.contains("timeout") || r.contains("no route to host") ->
                "连不上这台电脑：地址或网络不通"
            else -> null
        }
    }
}
