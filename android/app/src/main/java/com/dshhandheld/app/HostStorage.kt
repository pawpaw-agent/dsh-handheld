package com.dshhandheld.app

import android.content.SharedPreferences
import com.dshhandheld.diag.DiagLog

/**
 * 主机配置事务层：把 `ssh_hosts_json` / `ssh_active_host` / `ssh_json` 当成一份状态读写。
 *
 * - 键存在但解不开或 JSON 不合法时保留原值、不自动写回，只通过 [SecurePrefs.storageError]
 *   提示；任何写操作（upsert/remove/setActive）都抛 [SecurePrefsException]，不覆盖损坏记录。
 * - 写入通过 [SecurePrefs.putStrings] 一次提交全部键；失败时抛异常且不落半截数据。
 * - 列表键存在（即使为空数组）就不再回退旧单条配置；空列表保存时移除 `ssh_json`，
 *   避免已删除的主机复活。
 */
internal object HostStorage {
    const val LIST_KEY = "ssh_hosts_json"
    const val ACTIVE_KEY = "ssh_active_host"
    const val LEGACY_KEY = SshConfig.PREF_KEY

    private const val TAG = "SshHosts"
    private const val MSG_HOST_UNREADABLE = "保存的主机配置无法读取，请检查设备安全存储后重试"

    /** 一次读取的解码结果；不含 I/O，纯逻辑单测可直接构造输入验证。 */
    internal data class Read(
        val hosts: List<SshConfig>,
        val activeId: String,
        /** 列表/当前项/旧单条配置存在但无法读取或解析；自动写回和写操作都必须拒绝。 */
        val corrupt: Boolean,
        val needsWrite: Boolean,
        val migrated: Boolean = false,
        /** 解密成功但 JSON 不合法时需要报告的 key。 */
        val invalidKey: String? = null,
    )

    /** 列表键存在时的纯解码。任一元素不是合法主机对象即整体视为损坏，不能吞掉后覆盖。 */
    internal fun decodeList(listRaw: String?, activePresent: Boolean, activeRaw: String?): Read {
        if (listRaw == null) return Read(emptyList(), "", corrupt = true, needsWrite = false)
        val stored = parseListStrict(listRaw)
            ?: return Read(emptyList(), "", corrupt = true, needsWrite = false, invalidKey = LIST_KEY)
        val activeMissing = activePresent && activeRaw == null
        val storedActive = if (activeMissing) "" else activeRaw.orEmpty()
        val (deduped, active) = dedupeHosts(stored, storedActive)
        val changed = deduped != stored || active != storedActive
        return Read(
            hosts = deduped,
            activeId = active,
            corrupt = activeMissing,
            needsWrite = !activeMissing && changed,
        )
    }

    /** 列表键不存在时：旧单条 `ssh_json` 迁移；损坏或非法时保留原值不写回。 */
    internal fun decodeLegacy(legacyPresent: Boolean, legacyRaw: String?, newId: () -> String): Read {
        if (!legacyPresent) return Read(emptyList(), "", corrupt = false, needsWrite = false)
        if (legacyRaw == null) return Read(emptyList(), "", corrupt = true, needsWrite = false)
        val legacy = SshConfig.parse(legacyRaw)
            ?: return Read(emptyList(), "", corrupt = true, needsWrite = false, invalidKey = LEGACY_KEY)
        val migrated = legacy.copy(id = legacy.id.ifBlank { newId() })
        return Read(listOf(migrated), migrated.id, corrupt = false, needsWrite = true, migrated = true)
    }

    /** 严格解析：要求是 JSON 数组且每个元素都能解析为主机，坏条目不再被静默丢弃。 */
    private fun parseListStrict(raw: String): List<SshConfig>? {
        if (raw.isBlank()) return null
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return null
        val out = ArrayList<SshConfig>(arr.length())
        for (i in 0 until arr.length()) {
            val item = runCatching { SshConfig.fromJson(arr.getJSONObject(i)) }.getOrNull() ?: return null
            out.add(item)
        }
        return out
    }

    private fun logI(msg: String) { runCatching { DiagLog.i(TAG, msg) } }
    private fun logW(msg: String) { runCatching { DiagLog.w(TAG, msg) } }

    /** 读取当前主机快照；不抛异常，不覆盖任何无法读取的密文。 */
    @Synchronized
    internal fun read(prefs: SharedPreferences): Read {
        return try {
            val listPresent = SecurePrefs.contains(prefs, LIST_KEY)
            if (listPresent) {
                val listRaw = SecurePrefs.getString(prefs, LIST_KEY)
                val activePresent = SecurePrefs.contains(prefs, ACTIVE_KEY)
                val activeRaw = if (activePresent) SecurePrefs.getString(prefs, ACTIVE_KEY) else null
                val base = decodeList(listRaw, activePresent, activeRaw)
                base.invalidKey?.let { SecurePrefs.reportInvalidFormat(it) }
                if (base.corrupt) return base
                val legacyPresent = SecurePrefs.contains(prefs, LEGACY_KEY)
                if (!legacyPresent) return base
                val legacyRaw = SecurePrefs.getString(prefs, LEGACY_KEY)
                if (legacyRaw == null) return base.copy(corrupt = true, needsWrite = false)
                val legacy = SshConfig.parse(legacyRaw)
                if (legacy == null) {
                    SecurePrefs.reportInvalidFormat(LEGACY_KEY)
                    return base.copy(corrupt = true, needsWrite = false)
                }
                val expected = base.hosts.firstOrNull { it.id == base.activeId }?.toJson()?.toString()
                // 空列表清理遗留 ssh_json；非空时把与当前主机不一致的 ssh_json 同步回去。
                val syncLegacy = base.hosts.isEmpty() || legacyRaw != expected
                return base.copy(needsWrite = base.needsWrite || syncLegacy)
            }
            val legacyPresent = SecurePrefs.contains(prefs, LEGACY_KEY)
            val legacyRaw = if (legacyPresent) SecurePrefs.getString(prefs, LEGACY_KEY) else null
            val result = decodeLegacy(legacyPresent, legacyRaw) { SshHosts.newId() }
            result.invalidKey?.let { SecurePrefs.reportInvalidFormat(it) }
            result
        } catch (e: Exception) {
            logW("读取主机配置异常：${e.javaClass.simpleName}: ${e.message}")
            Read(emptyList(), "", corrupt = true, needsWrite = false)
        }
    }

    fun list(prefs: SharedPreferences): List<SshConfig> = snapshot(prefs).hosts

    /** 主机与活动项使用同一份解密结果，不为生成一次界面状态反复访问 Keystore。 */
    @Synchronized
    fun snapshot(prefs: SharedPreferences): Read {
        val read = read(prefs)
        if (read.needsWrite && !read.corrupt) {
            try {
                writeSnapshot(prefs, read.hosts, read.activeId)
                if (read.migrated) {
                    logI("已把旧的单条配置迁移成主机列表：id=${read.activeId}")
                } else {
                    logI("主机列表去重/规范化：${read.hosts.size} 条，当前=${read.activeId.ifBlank { "无" }}")
                }
            } catch (e: Exception) {
                // 读取不因写回失败而失败：跳过写回并保留旧数据，storageError 已由 SecurePrefs 置位。
                logW("主机列表规范化写入失败，保留旧数据：${e.message ?: e.javaClass.simpleName}")
            }
        }
        return read
    }

    /** 当前主机 id；列表为空/无法读取/active 失效时退到第一条或空串。 */
    @Synchronized
    fun activeId(prefs: SharedPreferences): String = read(prefs).activeId

    /** 原子写列表、当前 id、当前 ssh_json；存在损坏记录时拒绝，空列表时删除 ssh_json。 */
    @Synchronized
    fun save(prefs: SharedPreferences, hosts: List<SshConfig>, active: String) {
        ensureWritable(prefs)
        writeSnapshot(prefs, hosts, active)
    }

    /** 调用方已确认当前存储没有损坏记录后的事务写入。 */
    private fun writeSnapshot(prefs: SharedPreferences, hosts: List<SshConfig>, active: String) {
        val activeHost = hosts.firstOrNull { it.id == active } ?: hosts.firstOrNull()
        val activeId = activeHost?.id.orEmpty()
        val values = LinkedHashMap<String, String>()
        values[LIST_KEY] = SshHosts.encodeList(hosts)
        values[ACTIVE_KEY] = activeId
        if (activeHost != null) values[LEGACY_KEY] = activeHost.toJson().toString()
        val removeKeys = if (activeHost == null) setOf(LEGACY_KEY) else emptySet()
        SecurePrefs.putStrings(prefs, values, removeKeys)
    }

    private fun ensureWritable(prefs: SharedPreferences): Read {
        val read = read(prefs)
        if (read.corrupt) throw SecurePrefsException(SecurePrefs.storageError ?: MSG_HOST_UNREADABLE)
        return read
    }

    /** 只有提交成功才返回差异。重置隧道、回收私钥都以同一次事务为准。 */
    class Change(val before: Read, val hosts: List<SshConfig>, val active: SshConfig?) {
        val activeChanged: Boolean get() {
            val old = before.hosts.firstOrNull { it.id == before.activeId }
            return old?.id != active?.id || old?.fingerprint() != active?.fingerprint()
        }
    }

    fun upsert(prefs: SharedPreferences, config: SshConfig): SshConfig =
        checkNotNull(upsert(prefs) { config }.active)

    @Synchronized
    fun upsert(prefs: SharedPreferences, build: (List<SshConfig>) -> SshConfig): Change {
        val before = ensureWritable(prefs)
        val (hosts, saved) = upsertHosts(before.hosts, build(before.hosts), SshHosts.newId())
        writeSnapshot(prefs, hosts, saved.id)
        return Change(before, hosts, saved)
    }

    @Synchronized
    fun remove(prefs: SharedPreferences, id: String): Change {
        val before = ensureWritable(prefs)
        val hosts = before.hosts.filterNot { it.id == id }
        val active = SshHosts.activeAfterRemove(hosts, id, before.activeId)
        writeSnapshot(prefs, hosts, active)
        return Change(before, hosts, hosts.firstOrNull { it.id == active })
    }

    /** 只切当前，不改内容。id 不在列表里时退到第一条（避免 ssh_json 与 active 脱节）。 */
    @Synchronized
    fun setActive(prefs: SharedPreferences, id: String) {
        val read = ensureWritable(prefs)
        val active = if (read.hosts.any { it.id == id }) id else read.hosts.firstOrNull()?.id.orEmpty()
        writeSnapshot(prefs, read.hosts, active)
    }
}
