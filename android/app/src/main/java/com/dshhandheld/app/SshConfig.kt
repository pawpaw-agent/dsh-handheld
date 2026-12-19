package com.dshhandheld.app

import android.content.SharedPreferences
import com.dshhandheld.diag.DiagLog
import com.dshhandheld.protocol.SshTunnel
import org.json.JSONObject
import java.io.File

/**
 * `ssh_json` 这一份配置的**唯一定义**。
 *
 * 抽出来的原因：字段名此前在多个文件里各写一遍（读写与预填、建隧道 + 复用指纹等），
 * 加一个字段要改多处，漏一处就是「保存了但没生效」这类静默故障；解析写法也不一致。
 *
 * 私钥处理：建隧道（[toAuth]）要求 `keyPath` 非空，由 Rust SSH 核心直接读取 OpenSSH /
 * PEM 格式（支持带口令私钥）；旧版导入的路径迁移在 DshApp.resolveAuth 中完成。
 *
 * 可见性是 public（默认）：`DshApp.ensureTunnel` 是 public 且以它作参数，
 * 而 Kotlin 不允许 public 函数暴露 internal 类型。
 */
data class SshConfig(
    /**
     * 主机列表里的稳定 id。空 = 还没入库（保存时生成）。
     * 多主机（2026-09-25）加的两个字段，`toJson`/`fromJson` 一起带上 —— 老的单条
     * `ssh_json` 里没有它们，解析时取默认值即可，不影响兼容。
     */
    val id: String = "",
    /** 列表里的显示名。留空则用 `user@host` 兜底。 */
    val name: String = "",
    val host: String = "",
    val port: Int = DEFAULT_SSH_PORT,
    val user: String = "",
    val remoteHost: String = DEFAULT_REMOTE_HOST,
    val remotePort: Int = DEFAULT_REMOTE_PORT,
    /** `password` 或 `key`。 */
    val authType: String = AUTH_PASSWORD,
    val password: String = "",
    val keyPath: String = "",
    /**
     * 私钥口令（可选）。Rust SSH 核心可直接解密带口令的 OpenSSH 私钥；
     * 连接屏的「私钥口令（可选）」输入框读写这个字段。
     */
    val keyPass: String = "",
) {

    /** 够不够用来连：地址与账号都在。与旧代码里两处 `isNotBlank` 校验等价。 */
    val isComplete: Boolean get() = host.isNotBlank() && user.isNotBlank()

    val usesKey: Boolean get() = authType == AUTH_KEY

    /** 主机列表里显示什么。 */
    val label: String
        get() = name.ifBlank { if (user.isBlank()) host.ifBlank { "（未命名）" } else "$user@$host" }

    /**
     * 建隧道用的认证信息。
     *
     * 私钥方式但没给路径时返回 null（调用方据此判定配置不可用），与
     * `DshApp.build` 原来的行为一致。
     */
    fun toAuth(): SshTunnel.Auth? = if (usesKey) {
        if (keyPath.isBlank()) null
        else SshTunnel.Auth.KeyPair(File(keyPath), keyPass.ifEmpty { null })
    } else {
        SshTunnel.Auth.Password(password)
    }

    fun toJson(): JSONObject = JSONObject()
        .put(KEY_ID, id)
        .put(KEY_NAME, name)
        .put(KEY_HOST, host)
        .put(KEY_PORT, port)
        .put(KEY_USER, user)
        .put(KEY_REMOTE_HOST, remoteHost)
        .put(KEY_REMOTE_PORT, remotePort)
        .apply {
            if (usesKey) {
                put(KEY_AUTH_TYPE, AUTH_KEY)
                    .put(KEY_KEY_PATH, keyPath)
                    .put(KEY_KEY_PASS, keyPass)
            } else {
                put(KEY_AUTH_TYPE, AUTH_PASSWORD)
                    .put(KEY_PASSWORD, password)
            }
        }

    /**
     * 复用指纹的输入：**连接相关**的字段，任一处不同就不复用同一条隧道。
     * 刻意不含 `id`/`name` —— 改个显示名不该让隧道重建。
     */
    fun fingerprint(): String = listOf(
        host, port.toString(), user, remoteHost, remotePort.toString(),
        authType, password, keyPath, keyPass
    ).joinToString("\u0000")

    companion object {
        const val PREF_KEY = "ssh_json"
        const val AUTH_PASSWORD = "password"
        const val AUTH_KEY = "key"
        const val DEFAULT_SSH_PORT = 22
        const val DEFAULT_REMOTE_HOST = "127.0.0.1"
        const val DEFAULT_REMOTE_PORT = 3080

        private const val KEY_ID = "id"
        private const val KEY_NAME = "name"
        private const val KEY_HOST = "sshHost"
        private const val KEY_PORT = "sshPort"
        private const val KEY_USER = "sshUser"
        private const val KEY_REMOTE_HOST = "remoteHost"
        private const val KEY_REMOTE_PORT = "remotePort"
        private const val KEY_AUTH_TYPE = "authType"
        private const val KEY_PASSWORD = "password"
        private const val KEY_KEY_PATH = "keyPath"
        private const val KEY_KEY_PASS = "keyPass"

        fun fromJson(json: JSONObject): SshConfig = SshConfig(
            id = json.optString(KEY_ID),
            name = json.optString(KEY_NAME),
            host = json.optString(KEY_HOST),
            port = json.optInt(KEY_PORT, DEFAULT_SSH_PORT),
            user = json.optString(KEY_USER),
            remoteHost = json.optString(KEY_REMOTE_HOST, DEFAULT_REMOTE_HOST),
            remotePort = json.optInt(KEY_REMOTE_PORT, DEFAULT_REMOTE_PORT),
            authType = json.optString(KEY_AUTH_TYPE, AUTH_PASSWORD),
            password = json.optString(KEY_PASSWORD),
            keyPath = json.optString(KEY_KEY_PATH),
            keyPass = json.optString(KEY_KEY_PASS),
        )

        /** 解析失败（键不存在或不是合法 JSON）返回 null。 */
        fun parse(raw: String?): SshConfig? {
            val text = raw ?: return null
            return try {
                fromJson(JSONObject(text))
            } catch (_: Exception) {
                null
            }
        }

        /** 从加密偏好里读；未配置或解析失败返回 null。 */
        fun load(prefs: SharedPreferences): SshConfig? =
            parse(SecurePrefs.getString(prefs, PREF_KEY))

        /** 写入加密偏好。 */
        fun save(prefs: SharedPreferences, config: SshConfig) {
            SecurePrefs.putString(prefs, PREF_KEY, config.toJson().toString())
        }
    }
}

/**
 * 多主机：主机列表 + 当前生效的那条。
 *
 * 分工刻意如此：**`ssh_json` 永远是「当前生效」的那一条** —— 建隧道（[DshApp]）、
 * 复用指纹、连接屏预填都只认它，所以切换主机 = 把选中的那条写进 `ssh_json`，
 * 下游一个字都不用改。列表单独放 `ssh_hosts_json`。
 *
 * 迁移：老版本只有一条 `ssh_json`。首次读列表时若列表为空而旧配置在，就把它包成
 * 一条写回去（并持久化，避免每次读都生成新 id）。
 */
/** 一台电脑的登录身份：user@host:port（主机名小写、两端去空白）；空/非法返回 null。 */
internal fun hostEndpointKey(config: SshConfig): String? {
    val host = config.host.trim().lowercase()
    val user = config.user.trim()
    if (host.isEmpty() || user.isEmpty() || config.port !in 1..65535) return null
    return user + "@" + host + ":" + config.port
}

/**
 * 去掉同一台电脑（同一 user@host:port）的重复条目，并映射当前主机 id。
 * 重复组里优先保留当前主机（其 id/凭据不动），否则保留第一条；名字为空时从同组补一个名字；其余字段以保留者为准。
 * 地址/账号不完整的旧条目（key=null）不去重，避免误合并两台未填完的电脑。
 */
internal fun dedupeHosts(hosts: List<SshConfig>, activeId: String): Pair<List<SshConfig>, String> {
    val groups = hosts.groupBy { hostEndpointKey(it) }
    val chosen = HashMap<String, SshConfig>()
    for ((key, group) in groups) {
        if (key == null) continue
        val base = group.firstOrNull { it.id == activeId } ?: group.first()
        val name = group.firstOrNull { it.name.isNotBlank() }?.name.orEmpty()
        chosen[key] = if (base.name.isBlank() && name.isNotBlank()) base.copy(name = name) else base
    }
    val out = ArrayList<SshConfig>()
    val seen = HashSet<String>()
    val seenIds = HashSet<String>()
    for (host in hosts) {
        val key = hostEndpointKey(host)
        if (key == null) {
            if (seenIds.add(host.id)) out += host
            continue
        }
        if (!seen.add(key)) continue
        val picked = chosen.getValue(key)
        seenIds += picked.id
        out += picked
    }
    val active = if (activeId.isNotBlank() && out.any { it.id == activeId }) activeId else out.firstOrNull()?.id.orEmpty()
    return out to active
}

/**
 * 纯逻辑的新增/更新：按 id 就地更新；id 为空但端点已存在 → 复用旧 id 更新（不再多出副本），
 * 且把同端点的其它副本一并清掉；名字为空的新增/重复端点保留旧名字，编辑当前主机时允许清空名字。
 * 返回 (新列表, 落库后的主机)；当前项由调用方设为返回的 host.id。
 */
internal fun upsertHosts(hosts: List<SshConfig>, config: SshConfig, newId: String): Pair<List<SshConfig>, SshConfig> {
    val key = hostEndpointKey(config)
    val duplicate = if (key == null) null else hosts.firstOrNull {
        hostEndpointKey(it) == key && (config.id.isBlank() || it.id != config.id)
    }
    val targetId = when {
        config.id.isNotBlank() -> config.id
        duplicate != null -> duplicate.id
        else -> newId
    }
    val name = if (config.id.isBlank() && config.name.isBlank()) duplicate?.name.orEmpty() else config.name
    val next = config.copy(id = targetId, name = name)
    val out = ArrayList<SshConfig>()
    var inserted = false
    for (host in hosts) {
        when {
            host.id == targetId -> { out += next; inserted = true }
            key != null && hostEndpointKey(host) == key -> Unit
            else -> out += host
        }
    }
    if (!inserted) out += next
    return out to next
}

object SshHosts {
    private const val LIST_KEY = "ssh_hosts_json"
    private const val ACTIVE_KEY = "ssh_active_host"
    private const val TAG = "SshHosts"

    fun newId(): String = java.util.UUID.randomUUID().toString().replace("-", "").take(8)

    // ── 纯逻辑：不碰 SharedPreferences，JVM 单测直接跑（见 app/src/test/.../SshHostsTest.kt）
    // 拆出来的理由：迁移/合并/删除这三条规则是「配置会不会丢」的关键，但它们此前和
    // SharedPreferences I/O 缠在一起，单测里跑不了（android.* 在 JVM 单测里是抛异常的桩）。

    /** JSON 数组 → 列表。空/非法 → 空列表；**逐条容错**（坏的那条跳过，其余照收）。 */
    fun parseList(raw: String?): List<SshConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SshConfig>(arr.length())
        for (i in 0 until arr.length()) {
            runCatching { SshConfig.fromJson(arr.getJSONObject(i)) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    /** 列表 → JSON 数组字符串。 */
    fun encodeList(hosts: List<SshConfig>): String {
        val arr = org.json.JSONArray()
        hosts.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    /**
     * 新增或就地更新（按 id）。
     *
     * `config.id` 为空 = 新增，用 `newId` 生成；否则按 id 覆盖那一条。
     * 早先的交互只有「存为新主机」（**总是**新增）—— 改一下当前主机的密码就会多出
     * 一条副本。现在「保存」在非新建态下走的就是这里的覆盖分支。
     */
    fun merge(hosts: List<SshConfig>, config: SshConfig, newId: String): List<SshConfig> {
        val id = config.id.ifBlank { newId }
        val next = config.copy(id = id)
        val out = hosts.toMutableList()
        val at = out.indexOfFirst { it.id == id }
        if (at >= 0) out[at] = next else out.add(next)
        return out
    }

    /** 删掉一条之后，当前项该是谁：删的不是当前项就不动；是当前项则接上第一条；没有了就置空。 */
    fun activeAfterRemove(hosts: List<SshConfig>, removedId: String, activeId: String): String =
        if (activeId == removedId) (hosts.firstOrNull()?.id ?: "") else activeId

    // ── 带 I/O 的薄封装 ──

    /** 全部主机（读取时自动去重旧数据并落盘）。空列表 = 还没配过任何主机。 */
    fun list(prefs: SharedPreferences): List<SshConfig> {
        val stored = parseList(SecurePrefs.getString(prefs, LIST_KEY))
        if (stored.isNotEmpty()) {
            val storedActive = activeId(prefs)
            val (deduped, active) = dedupeHosts(stored, storedActive)
            if (deduped != stored || active != storedActive) {
                DiagLog.i(TAG, "主机列表去重/规范化：${stored.size} 条 → ${deduped.size} 条，当前=${active.ifBlank { "无" }}")
                save(prefs, deduped, active)
            }
            return deduped
        }
        // 迁移：老版本只有一条 ssh_json
        val legacy = SshConfig.load(prefs) ?: return emptyList()
        val migrated = legacy.copy(id = legacy.id.ifBlank { newId() })
        save(prefs, listOf(migrated), migrated.id)
        DiagLog.i(TAG, "已把旧的单条配置迁移成主机列表：${migrated.label}")
        return listOf(migrated)
    }

    fun activeId(prefs: SharedPreferences): String =
        SecurePrefs.getString(prefs, ACTIVE_KEY).orEmpty()

    /** 写列表，并把当前那条同步进 `ssh_json`（下游只认它）。 */
    fun save(prefs: SharedPreferences, hosts: List<SshConfig>, active: String) {
        SecurePrefs.putString(prefs, LIST_KEY, encodeList(hosts))
        SecurePrefs.putString(prefs, ACTIVE_KEY, active)
        hosts.firstOrNull { it.id == active }?.let { SshConfig.save(prefs, it) }
    }

    /** 新增或更新（按 id；新配置与已有主机同 user@host:port 时更新已有条目），并设为当前。返回落库后的那条（带 id）。 */
    fun upsert(prefs: SharedPreferences, config: SshConfig): SshConfig {
        val (hosts, saved) = upsertHosts(list(prefs), config, newId())
        save(prefs, hosts, saved.id)
        return saved
    }

    /** 删除一条；删的若是当前那条，就把列表里第一条接上（没有则清空当前）。 */
    fun remove(prefs: SharedPreferences, id: String): List<SshConfig> {
        val hosts = list(prefs).filterNot { it.id == id }
        val active = activeAfterRemove(hosts, id, activeId(prefs))
        save(prefs, hosts, active)
        DiagLog.i(TAG, "已删除主机 $id，剩 ${hosts.size} 条，当前=${active.ifBlank { "无" }}")
        return hosts
    }

    /** 只切当前，不改内容。id 不在列表里时退到第一条（避免 ssh_json 与 active 脱节）。 */
    fun setActive(prefs: SharedPreferences, id: String) {
        val hosts = list(prefs)
        val active = if (hosts.any { it.id == id }) id else hosts.firstOrNull()?.id.orEmpty()
        save(prefs, hosts, active)
    }
}
