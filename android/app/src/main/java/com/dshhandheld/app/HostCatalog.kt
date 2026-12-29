package com.dshhandheld.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 本地连接页的主机操作与展示。持久化用完整配置，页面只收到下方白名单字段。 */
internal class HostCatalog(private val prefs: SharedPreferences, private val filesDir: File) {
    fun active(): SshConfig? {
        val saved = HostStorage.snapshot(prefs)
        if (saved.corrupt) return null
        return saved.hosts.firstOrNull { it.id == saved.activeId }
    }

    fun find(id: String): SshConfig? = HostStorage.list(prefs).firstOrNull { it.id == id }

    fun save(draft: HostDraft): HostStorage.Change {
        val change = HostStorage.upsert(prefs) { list ->
            val existing = if (draft.id.isNotBlank()) {
                list.firstOrNull { it.id == draft.id }
            } else {
                val port = draft.port.trim().ifBlank { SshConfig.DEFAULT_SSH_PORT.toString() }.toIntOrNull()
                val host = draft.host.trim().lowercase()
                val user = draft.user.trim()
                list.firstOrNull { it.host.trim().lowercase() == host && it.user.trim() == user && it.port == port }
            }
            val merged = mergeHostDraft(existing, draft)
            if (merged.usesKey) {
                require(HostKeyPathPolicy.allows(merged.keyPath, existing?.keyPath) { KeyFiles.isManaged(filesDir, it) }) {
                    "私钥文件不受管理，请重新选择"
                }
            }
            merged
        }
        return afterCommit(change)
    }

    fun delete(id: String): HostStorage.Change = afterCommit(HostStorage.remove(prefs, id))

    private fun afterCommit(change: HostStorage.Change): HostStorage.Change {
        // 合并重复端点也会移除旧主机。先筛掉仍在使用的路径，KeyFiles 再校验别名和托管范围。
        val paths = change.before.hosts.mapTo(mutableSetOf()) { it.keyPath }
        change.hosts.forEach { paths.remove(it.keyPath) }
        paths.forEach { KeyFiles.deleteUnused(filesDir, it, change.hosts) }
        return change
    }

    fun noteHealth(id: String, ok: Boolean, err: String) {
        if (id.isBlank()) return
        val old = HostHealth.parse(prefs.getString(HostHealth.PREF_KEY, null))
        val now = System.currentTimeMillis()
        val next = if (ok) HostHealth.noteOk(old, id, now) else HostHealth.noteFail(old, id, err.ifBlank { HostHealth.DEFAULT_ERROR })
        prefs.edit().putString(HostHealth.PREF_KEY, HostHealth.encode(next)).apply()
    }

    fun pageState(): JSONObject {
        val snapshot = HostStorage.snapshot(prefs)
        val list = snapshot.hosts
        val active = snapshot.activeId
        val health = HostHealth.parse(prefs.getString(HostHealth.PREF_KEY, null))
        val now = System.currentTimeMillis()
        val hostsJson = JSONArray()
        list.forEach { c ->
            hostsJson.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("host", c.host)
                    .put("port", c.port)
                    .put("user", c.user)
                    .put("remoteHost", c.remoteHost)
                    .put("remotePort", c.remotePort)
                    .put("authType", c.authType)
                    .put("keyPath", c.keyPath)
                    .put("keyName", File(c.keyPath).name)
                    .put("hasPassword", c.password.isNotEmpty())
                    .put("hasKeyPass", c.keyPass.isNotEmpty())
                    .put("health", HostHealth.summary(health[c.id], now))
                    .put("active", c.id == active)
            )
        }
        return JSONObject().put("hosts", hostsJson).put("activeId", active)
    }
}
