package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/* 原生「插件」页与 Web 插件面板的只读/启停子集对齐：pluginManager/listPlugins + setPluginEnabled。 */

internal data class NativePluginRow(
    val entryId: String,
    val moduleName: String,
    val title: String,
    val description: String,
    val enabled: Boolean,
    val phase: String,
    val diagnostic: String = "",
    val readOnlyReason: String = "",
) {
    val readOnly: Boolean get() = readOnlyReason.isNotBlank()
}

internal data class PluginListOutcome(
    val ok: Boolean,
    val rows: List<NativePluginRow> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class NativePluginBundle(
    val name: String,
    val title: String,
    val description: String,
    val version: String = "",
    val enabled: Boolean = false,
    val installed: Boolean = false,
    val official: Boolean = false,
    val optional: Boolean = false,
    val removable: Boolean = false,
    val updateKind: String = "",
    val availability: String = "",
    val listedByDefault: Boolean = true,
    val installTargetSpec: String = "",
    val installTargetVersion: String = "",
    val readOnlyReason: String = "",
    val error: String = "",
) {
    val readOnly: Boolean get() = readOnlyReason.isNotBlank()
    val toggleable: Boolean get() = !readOnly && installed && availability != "missing"
    val uninstallable: Boolean get() = removable && !readOnly && installed
    val installable: Boolean get() = !installed && !readOnly && installTargetSpec.isNotBlank()
}

internal data class PluginBundleListOutcome(
    val ok: Boolean,
    val bundles: List<NativePluginBundle> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class PluginBundleDetailOutcome(
    val ok: Boolean,
    val status: String = "",
    val origin: String = "",
    val path: String = "",
    val markdown: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class PluginSetOutcome(
    val ok: Boolean,
    val application: String = "",
    val restartReason: String = "",
    val changed: Boolean = false,
    val pendingBuilds: List<String> = emptyList(),
    val fromVersion: String = "",
    val toVersion: String = "",
    val updateStep: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class NativePluginVersion(
    val version: String,
    val publishedAt: String = "",
    val tags: List<String> = emptyList(),
    val prerelease: Boolean = false,
    val deprecated: String = "",
    val bundle: Boolean = false,
    val incompatible: Boolean = false,
)

internal data class PluginInspectOutcome(
    val ok: Boolean,
    val status: String = "",
    val kind: String = "",
    val name: String = "",
    val version: String = "",
    val description: String = "",
    val bundle: Boolean? = null,
    val registry: String = "",
    val host: String = "",
    val problem: String = "",
    val reason: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class PluginVersionListOutcome(
    val ok: Boolean,
    val status: String = "",
    val installed: String = "",
    val registry: String = "",
    val versions: List<NativePluginVersion> = emptyList(),
    val omitted: Int = 0,
    val problem: String = "",
    val reason: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

private fun localizedPluginText(node: Any?): String {
    if (node is String) return node.trim()
    if (node !is JSONObject) return ""
    for (key in listOf("zh-CN", "zh", "en")) {
        val text = node.optString(key).trim()
        if (text.isNotEmpty()) return text
    }
    val keys = node.keys()
    while (keys.hasNext()) {
        val text = node.optString(keys.next()).trim()
        if (text.isNotEmpty()) return text
    }
    return ""
}

private fun parsePluginRow(obj: JSONObject?): NativePluginRow? {
    if (obj == null) return null
    val entryId = obj.optString("entryId").trim()
    val moduleName = obj.optString("moduleName").trim()
    if (entryId.isEmpty()) return null
    val meta = obj.optJSONObject("meta")
    val title = localizedPluginText(meta?.opt("title")).ifBlank { moduleName.ifBlank { entryId } }
    val description = localizedPluginText(meta?.opt("description"))
    val phase = obj.optString("fiberPhase").trim()
    return NativePluginRow(
        entryId = entryId,
        moduleName = moduleName,
        title = title,
        description = description,
        enabled = obj.optBoolean("enabled", false),
        phase = phase,
        diagnostic = obj.optString("diagnostic").trim(),
        readOnlyReason = obj.optString("readOnlyReason").trim(),
    )
}

internal fun parsePluginListEnvelope(raw: String?): PluginListOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginListOutcome(false, errorCode = "empty", errorMessage = "Host 未返回插件列表。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginListOutcome(false, errorCode = "invalid", errorMessage = "插件列表响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginListOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val array = root.optJSONArray("value")
        ?: return PluginListOutcome(false, errorCode = "invalid", errorMessage = "插件列表响应缺少 value。")
    val rows = ArrayList<NativePluginRow>(array.length())
    for (i in 0 until array.length()) {
        parsePluginRow(array.optJSONObject(i))?.let { rows.add(it) }
    }
    return PluginListOutcome(ok = true, rows = rows)
}

/** 插件列表搜索：大小写不敏感匹配标题/模块名/说明，空白查询返回全部。 */
internal fun parsePluginBundleListEnvelope(raw: String?): PluginBundleListOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginBundleListOutcome(false, errorCode = "empty", errorMessage = "Host 未返回插件包列表。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginBundleListOutcome(false, errorCode = "invalid", errorMessage = "插件包列表响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginBundleListOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val array = root.optJSONArray("value")
        ?: return PluginBundleListOutcome(false, errorCode = "invalid", errorMessage = "插件包列表响应缺少 value。")
    val result = ArrayList<NativePluginBundle>(array.length())
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val name = obj.optString("name").trim()
        if (name.isEmpty()) continue
        val meta = obj.optJSONObject("meta")
        val title = localizedPluginText(meta?.opt("title")).ifBlank { name }
        val description = localizedPluginText(meta?.opt("description")).ifBlank { obj.optString("description").trim() }
        val errorObj = obj.optJSONObject("error")
        val errorMessage = errorObj?.optString("diagnostic")?.trim().orEmpty()
            .ifBlank { errorObj?.optString("message")?.trim().orEmpty() }
            .ifBlank { errorObj?.optString("code")?.trim().orEmpty() }
        result.add(
            NativePluginBundle(
                name = name,
                title = title,
                description = description,
                version = obj.optString("version").trim(),
                enabled = obj.optBoolean("enabled", false),
                installed = obj.optBoolean("installed", false),
                official = obj.optBoolean("official", false),
                optional = obj.optBoolean("optional", false),
                removable = obj.optBoolean("removable", false),
                updateKind = obj.optString("update").trim(),
                availability = obj.optString("availability").trim(),
                listedByDefault = if (obj.has("listedByDefault")) obj.optBoolean("listedByDefault", true) else true,
                installTargetSpec = obj.optJSONObject("installTarget")?.optString("spec").orEmpty().trim(),
                installTargetVersion = obj.optJSONObject("installTarget")?.optString("version").orEmpty().trim(),
                readOnlyReason = obj.optString("readOnlyReason").trim(),
                error = errorMessage,
            ),
        )
    }
    return PluginBundleListOutcome(ok = true, bundles = result)
}

/** 插件包在 GUI 列表中的默认可见性：listedByDefault，或已安装/已启用（对齐 Web 对 selected/profile-installed 的保留）。 */
internal fun isPluginBundleVisible(bundle: NativePluginBundle): Boolean =
    bundle.listedByDefault || bundle.installed || bundle.enabled

/** 插件包搜索：先按可见性过滤，再大小写不敏感匹配标题/包名/说明，空白查询返回全部可见项。 */
internal fun filterPluginBundles(bundles: List<NativePluginBundle>, query: String): List<NativePluginBundle> {
    val visible = bundles.filter(::isPluginBundleVisible)
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return visible
    return visible.filter { bundle ->
        bundle.title.lowercase().contains(needle) ||
            bundle.name.lowercase().contains(needle) ||
            bundle.description.lowercase().contains(needle)
    }
}

internal fun filterPluginRows(rows: List<NativePluginRow>, query: String): List<NativePluginRow> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return rows
    return rows.filter { row ->
        row.title.lowercase().contains(needle) ||
            row.moduleName.lowercase().contains(needle) ||
            row.description.lowercase().contains(needle)
    }
}

/** 解析 pluginManager/readBundleDetail：status=found（origin/path/markdown）或 none。 */
internal fun parsePluginBundleDetailEnvelope(raw: String?): PluginBundleDetailOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginBundleDetailOutcome(false, errorCode = "empty", errorMessage = "Host 未返回插件包详情。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginBundleDetailOutcome(false, errorCode = "invalid", errorMessage = "插件包详情响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginBundleDetailOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = root.optJSONObject("value")
        ?: return PluginBundleDetailOutcome(false, errorCode = "invalid", errorMessage = "插件包详情响应缺少 value。")
    val status = value.optString("status").trim()
    return when (status) {
        "found" -> PluginBundleDetailOutcome(
            ok = true,
            status = "found",
            origin = value.optString("origin").trim(),
            path = value.optString("path").trim(),
            markdown = value.optString("markdown"),
        )
        "none" -> PluginBundleDetailOutcome(ok = true, status = "none")
        else -> PluginBundleDetailOutcome(false, errorCode = "invalid", errorMessage = "插件包详情状态未知：$status")
    }
}

internal fun pluginPhaseLabel(phase: String): String = when (phase.trim().lowercase()) {
    "active" -> "运行中"
    "pending" -> "等待启动"
    "loading" -> "加载中"
    "failed" -> "启动失败"
    "unloading" -> "卸载中"
    else -> "未运行"
}

internal fun pluginReadOnlyLabel(reason: String): String = when (reason.trim().lowercase()) {
    "management-required" -> "当前 Host 需要插件管理功能"
    "unaddressable" -> "该行不由 profile 补丁管理"
    else -> reason.ifBlank { "只读" }
}

internal fun pluginRestartReasonLabel(reason: String): String = when (reason.trim().lowercase()) {
    "no-hmr" -> "该 profile 不支持热更新"
    "package-moved" -> "插件目录已变更"
    "host-module" -> "插件是 Host 内置模块"
    "unmanaged-plugin" -> "插件不由 Loader 管理"
    "module-comparison" -> "模块与磁盘不一致"
    else -> reason.ifBlank { "需要重启" }
}

private fun parsePluginChangeResult(value: JSONObject): PluginSetOutcome {
    val application = value.optString("application").trim()
    val error = value.optJSONObject("error")
    val failed = application == "failed" || application == "cancelled" || error != null
    val pendingArray = value.optJSONArray("pendingBuilds")
    val pendingBuilds = if (pendingArray == null) emptyList() else buildList {
        for (i in 0 until pendingArray.length()) {
            pendingArray.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
        }
    }
    return PluginSetOutcome(
        ok = !failed,
        application = application,
        restartReason = value.optString("restartReason").trim(),
        changed = value.optBoolean("changed", false),
        pendingBuilds = pendingBuilds,
        errorCode = if (failed) error?.optString("code")?.takeIf { it.isNotBlank() } ?: application.ifBlank { "failed" } else null,
        errorMessage = error?.optString("diagnostic")?.takeIf { it.isNotBlank() }
            ?: error?.optString("message")?.takeIf { it.isNotBlank() }
            ?: error?.optString("code")?.takeIf { it.isNotBlank() },
    )
}

internal fun parsePluginSetEnvelope(raw: String?): PluginSetOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginSetOutcome(false, errorCode = "empty", errorMessage = "Host 未返回结果。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginSetOutcome(false, errorCode = "invalid", errorMessage = "插件状态响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginSetOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = root.optJSONObject("value")
        ?: return PluginSetOutcome(false, errorCode = "invalid", errorMessage = "插件状态响应缺少 value。")
    return parsePluginChangeResult(value)
}

internal fun parsePluginInspectEnvelope(raw: String?): PluginInspectOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginInspectOutcome(false, errorCode = "empty", errorMessage = "Host 未返回安装预检。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginInspectOutcome(false, errorCode = "invalid", errorMessage = "安装预检响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginInspectOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = root.optJSONObject("value")
        ?: return PluginInspectOutcome(false, errorCode = "invalid", errorMessage = "安装预检响应缺少 value。")
    return when (val status = value.optString("status").trim()) {
        "accepted" -> PluginInspectOutcome(
            ok = true,
            status = "accepted",
            kind = value.optString("kind").trim(),
            name = value.optString("name").trim(),
            version = value.optString("version").trim(),
            description = value.optString("description").trim(),
            bundle = when {
                !value.has("bundle") -> null
                value.opt("bundle") == JSONObject.NULL -> null
                else -> value.optBoolean("bundle", false)
            },
            registry = value.optString("registry").trim(),
            host = value.optString("host").trim(),
        )
        "refused" -> PluginInspectOutcome(
            ok = true,
            status = "refused",
            problem = value.optString("problem").trim(),
            reason = value.optString("reason").trim(),
        )
        else -> PluginInspectOutcome(false, errorCode = "invalid", errorMessage = "安装预检状态未知：$status")
    }
}

internal fun pluginInspectProblemLabel(problem: String): String = when (problem.trim().lowercase()) {
    "invalid-spec" -> "安装规格无效。"
    "already-installed" -> "该插件包已安装。"
    "not-found" -> "没有找到该包。"
    "not-a-package" -> "该规格不是有效包。"
    "not-a-bundle" -> "该包不是插件包。"
    "network" -> "访问 registry/来源网络失败。"
    else -> "无法安装该规格。"
}

internal fun parsePluginVersionListEnvelope(raw: String?): PluginVersionListOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginVersionListOutcome(false, errorCode = "empty", errorMessage = "Host 未返回版本列表。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginVersionListOutcome(false, errorCode = "invalid", errorMessage = "版本列表响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginVersionListOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = root.optJSONObject("value")
        ?: return PluginVersionListOutcome(false, errorCode = "invalid", errorMessage = "版本列表响应缺少 value。")
    return when (val status = value.optString("status").trim()) {
        "listed" -> {
            val array = value.optJSONArray("versions") ?: JSONArray()
            val versions = ArrayList<NativePluginVersion>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val version = obj.optString("version").trim()
                if (version.isEmpty()) continue
                val tagArray = obj.optJSONArray("tags")
                val tags = ArrayList<String>()
                if (tagArray != null) {
                    for (j in 0 until tagArray.length()) {
                        tagArray.optString(j).trim().takeIf { it.isNotEmpty() }?.let { tags += it }
                    }
                }
                versions += NativePluginVersion(
                    version = version,
                    publishedAt = obj.optString("publishedAt").trim(),
                    tags = tags,
                    prerelease = obj.optBoolean("prerelease", false),
                    deprecated = obj.optString("deprecated").trim(),
                    bundle = obj.optBoolean("bundle", false),
                    incompatible = obj.optJSONObject("incompatible") != null,
                )
            }
            PluginVersionListOutcome(
                ok = true,
                status = "listed",
                installed = value.optString("installed").trim(),
                registry = value.optString("registry").trim(),
                versions = versions,
                omitted = value.optInt("omitted", 0).coerceAtLeast(0),
            )
        }
        "refused" -> PluginVersionListOutcome(
            ok = true,
            status = "refused",
            problem = value.optString("problem").trim(),
            reason = value.optString("reason").trim(),
        )
        else -> PluginVersionListOutcome(false, errorCode = "invalid", errorMessage = "版本列表状态未知：$status")
    }
}

internal fun parsePluginUpdateEnvelope(raw: String?): PluginSetOutcome {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return PluginSetOutcome(false, errorCode = "empty", errorMessage = "Host 未返回更新结果。")
    val root = runCatching { JSONObject(text) }.getOrNull()
        ?: return PluginSetOutcome(false, errorCode = "invalid", errorMessage = "插件更新响应格式异常。")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        return PluginSetOutcome(
            ok = false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = root.optJSONObject("value")
        ?: return PluginSetOutcome(false, errorCode = "invalid", errorMessage = "插件更新响应缺少 value。")
    val result = value.optJSONObject("result")
        ?: return PluginSetOutcome(false, errorCode = "invalid", errorMessage = "插件更新响应缺少 result。")
    return parsePluginChangeResult(result).copy(
        fromVersion = value.optString("from").trim(),
        toVersion = value.optString("to").trim(),
        updateStep = value.optString("step").trim(),
    )
}