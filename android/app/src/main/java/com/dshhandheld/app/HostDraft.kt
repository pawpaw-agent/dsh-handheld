package com.dshhandheld.app

import org.json.JSONObject

/** Host editor payload from the local H5 connection page (never carries stored secrets back). */
data class HostDraft(
    val id: String = "",
    val name: String = "",
    val host: String = "",
    val port: String = "",
    val user: String = "",
    val remoteHost: String = "",
    val remotePort: String = "",
    val authType: String = SshConfig.AUTH_PASSWORD,
    val password: String = "",
    val keyPath: String = "",
    val keyPass: String = "",
) {
    companion object {
        fun fromJson(json: JSONObject): HostDraft = HostDraft(
            id = json.optString("id").trim(),
            name = json.optString("name").trim(),
            host = json.optString("host").trim(),
            port = json.optString("port").trim(),
            user = json.optString("user").trim(),
            remoteHost = json.optString("remoteHost").trim(),
            remotePort = json.optString("remotePort").trim(),
            authType = json.optString("authType", SshConfig.AUTH_PASSWORD).trim(),
            password = json.optString("password"),
            keyPath = json.optString("keyPath").trim(),
            keyPass = json.optString("keyPass"),
        )
    }
}

/**
 * Merge an editor draft with the stored host, preserving secrets the page never sees.
 * Throws IllegalArgumentException with a user-facing Chinese message on invalid input.
 */
fun mergeHostDraft(existing: SshConfig?, draft: HostDraft): SshConfig {
    val host = draft.host.trim()
    val user = draft.user.trim()
    if (host.isEmpty()) throw IllegalArgumentException("请填写电脑地址")
    if (user.isEmpty()) throw IllegalArgumentException("请填写登录账号")
    val sshPort = parsePort(draft.port, SshConfig.DEFAULT_SSH_PORT, "SSH 端口")
    val remotePort = parsePort(draft.remotePort, SshConfig.DEFAULT_REMOTE_PORT, "工作台端口")
    val remoteHost = draft.remoteHost.trim().ifEmpty { existing?.remoteHost ?: SshConfig.DEFAULT_REMOTE_HOST }
    val authType = when (draft.authType.trim().ifEmpty { existing?.authType ?: SshConfig.AUTH_PASSWORD }) {
        SshConfig.AUTH_KEY -> SshConfig.AUTH_KEY
        SshConfig.AUTH_PASSWORD -> SshConfig.AUTH_PASSWORD
        else -> throw IllegalArgumentException("不支持的认证方式")
    }
    val keepExisting = existing != null && (draft.id.isBlank() || draft.id == existing.id)
    // 换了 SSH 端点（用户/地址/端口任一变化）就不能沿用旧密码；必须重新输入。
    val keepPassword = keepExisting &&
        existing.authType == SshConfig.AUTH_PASSWORD &&
        host.equals(existing.host.trim(), ignoreCase = true) &&
        sshPort == existing.port &&
        user == existing.user.trim()
    val password = if (authType == SshConfig.AUTH_PASSWORD) {
        draft.password.ifEmpty { if (keepPassword) existing?.password.orEmpty() else "" }
            .also { if (it.isEmpty()) throw IllegalArgumentException("请填写电脑登录密码") }
    } else ""
    val keyPath = if (authType == SshConfig.AUTH_KEY) {
        draft.keyPath.trim().ifEmpty { if (keepExisting) existing?.keyPath.orEmpty() else "" }
            .also { if (it.isEmpty()) throw IllegalArgumentException("请选择私钥文件") }
    } else ""
    // 只有旧认证就是私钥且仍指向同一个私钥文件时才沿用口令；换文件必须重新输入。
    val keepKeyPass = keepExisting &&
        existing.authType == SshConfig.AUTH_KEY &&
        keyPath == existing.keyPath.trim()
    val keyPass = if (authType == SshConfig.AUTH_KEY) {
        draft.keyPass.ifEmpty { if (keepKeyPass) existing?.keyPass.orEmpty() else "" }
    } else ""
    return SshConfig(
        id = draft.id.ifBlank { existing?.id.orEmpty() },
        name = if (draft.id.isBlank() && draft.name.isBlank()) existing?.name.orEmpty() else draft.name.trim(),
        host = host,
        port = sshPort,
        user = user,
        remoteHost = remoteHost,
        remotePort = remotePort,
        authType = authType,
        password = password,
        keyPath = keyPath,
        keyPass = keyPass,
    )
}

private fun parsePort(raw: String, fallback: Int, label: String): Int {
    if (raw.isBlank()) return fallback
    val n = raw.trim().toIntOrNull() ?: throw IllegalArgumentException("${label}必须是数字")
    if (n !in 1..65535) throw IllegalArgumentException("${label}范围 1–65535")
    return n
}
