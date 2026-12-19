package com.dshhandheld.app

/**
 * 把隧道的原始失败原因翻成一句用户能照着做的话。
 * 原始错误来自 Rust SSH 核心（russh）或本项目的认证判定，且连接屏不出现术语；只识别能改变下一步动作的签名，
 * 其余返回 null，由调用方沿用通用文案。原始值仍在诊断页与 DiagLog 里。
 */
object TunnelFailureHints {
    fun hint(raw: String?): String? {
        val r = raw?.lowercase() ?: return null
        return when {
            // russh/known_hosts: host key mismatch
            r.contains("host key mismatch") ->
                "这台电脑的 SSH 身份和上次不一样（重装过系统？）。打开右上角的连接设置，" +
                    "点「重置已信任的电脑身份」之后再连"
            // DshApp.resolveAuth 的判定（带口令的私钥需要口令）
            r.contains("带口令") ->
                "私钥带口令或口令不正确：请在连接信息里填写正确的「私钥口令」"
            r.contains("不像是一把 ssh 私钥") ->
                "选中的文件不是 SSH 私钥"
            r.contains("密钥文件不存在") ->
                "私钥文件不在了，请重新导入"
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
