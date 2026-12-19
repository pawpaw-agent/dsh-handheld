package com.dshhandheld.app

import org.json.JSONObject

/**
 * 每台电脑的上次连接/探针结果，存 prefs 的 ssh_host_health_json 键（不塞进 SshConfig：
 * 连接参数与观测值分离；改显示名也不应影响隧道复用指纹）。
 * 只做 JSON 编解码与升级规则，不碰 Android —— JVM 单测见 HostHealthTest。
 */
object HostHealth {
    const val PREF_KEY = "ssh_host_health_json"
    const val DEFAULT_ERROR = "探测失败"

    /** 一条记录：最近一次成功的时间戳（0 = 没成功过），以及最近一次失败的类型。 */
    data class Record(val okAt: Long = 0L, val err: String = "")

    /** JSON → 记录表。空/非法整体丢弃；单条坏掉只跳那一条（与 SshHosts.parseList 同策略）。 */
    fun parse(raw: String?): Map<String, Record> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Record>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val one = runCatching { obj.getJSONObject(id) }.getOrNull() ?: continue
            out[id] = Record(okAt = one.optLong("okAt", 0L), err = one.optString("err", ""))
        }
        return out
    }

    fun encode(records: Map<String, Record>): String {
        val obj = JSONObject()
        records.forEach { (id, r) ->
            obj.put(id, JSONObject().put("okAt", r.okAt).put("err", r.err))
        }
        return obj.toString()
    }

    /** 成功：刷新 okAt 并清掉失败标记。 */
    fun noteOk(records: Map<String, Record>, id: String, now: Long): Map<String, Record> =
        records + (id to Record(now, ""))

    /** 失败：只记失败，保留 okAt —— 「最近一次成功」对用户仍然有用。 */
    fun noteFail(records: Map<String, Record>, id: String, err: String): Map<String, Record> =
        records + (id to Record(records[id]?.okAt ?: 0L, err))

    /** 主机列表里那一行小字：「上次失败」/「刚连过」/「N 分钟前 ✓」；没记录返回空串。 */
    fun summary(record: Record?, now: Long): String = when {
        record == null -> ""
        record.err.isNotBlank() -> "上次失败"
        record.okAt <= 0L -> ""
        else -> {
            val minutes = ((now - record.okAt) / 60_000L).coerceAtLeast(0L)
            when {
                minutes < 1L -> "刚连过 ✓"
                minutes < 60L -> minutes.toString() + " 分钟前 ✓"
                else -> (minutes / 60L).toString() + " 小时前 ✓"
            }
        }
    }
}
