package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/*
 * Host 目录浏览（directoryPicker/list + createDirectory）：
 * 用于侧栏「添加工作区」在手机端浏览 Host 目录、创建子目录并选用当前目录。
 */

internal data class HostDirectoryEntry(val name: String, val path: String, val hidden: Boolean)

internal data class HostDirectoryListing(
    val path: String,
    val home: String,
    val crumbs: List<HostDirectoryEntry>,
    val entries: List<HostDirectoryEntry>,
    val truncated: Boolean,
)

internal data class DirectoryListOutcome(
    val ok: Boolean,
    val listing: HostDirectoryListing? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class DirectoryCreateOutcome(
    val ok: Boolean,
    val path: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

private fun parseDirectoryEntry(obj: JSONObject?): HostDirectoryEntry? {
    if (obj == null) return null
    val path = obj.optString("path").trim()
    val name = obj.optString("name").trim()
    if (path.isEmpty() || name.isEmpty()) return null
    return HostDirectoryEntry(name, path, obj.optBoolean("hidden", false))
}

private fun parseDirectoryEntries(array: JSONArray?): List<HostDirectoryEntry> {
    if (array == null) return emptyList()
    val result = ArrayList<HostDirectoryEntry>(array.length())
    for (i in 0 until array.length()) {
        parseDirectoryEntry(array.optJSONObject(i))?.let { result.add(it) }
    }
    return result
}

internal fun parseDirectoryListingEnvelope(raw: String?): DirectoryListOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return DirectoryListOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (!envelope.optBoolean("ok", false)) {
        val error = envelope.optJSONObject("error")
        return DirectoryListOutcome(
            false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = envelope.optJSONObject("value")
    val path = value?.optString("path").orEmpty().trim()
    if (value == null || path.isEmpty()) {
        return DirectoryListOutcome(false, errorCode = "invalid", errorMessage = "响应缺少目录信息")
    }
    val listing = HostDirectoryListing(
        path = path,
        home = value.optString("home").trim(),
        crumbs = parseDirectoryEntries(value.optJSONArray("crumbs")),
        entries = parseDirectoryEntries(value.optJSONArray("entries")),
        truncated = value.optBoolean("truncated", false),
    )
    return DirectoryListOutcome(true, listing = listing)
}

internal fun parseDirectoryCreateEnvelope(raw: String?): DirectoryCreateOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return DirectoryCreateOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) {
        val path = envelope.optString("value").trim()
        if (path.isEmpty()) return DirectoryCreateOutcome(false, errorCode = "invalid", errorMessage = "响应缺少新目录路径")
        return DirectoryCreateOutcome(true, path = path)
    }
    val error = envelope.optJSONObject("error")
    return DirectoryCreateOutcome(
        false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun directoryPickerErrorMessage(code: String?, message: String?): String = when (code) {
    "directory-picker/unreadable", "directory-unreadable" -> "无法读取该目录（可能不存在或没有访问权限）。"
    "directory-picker/exists", "directory-exists" -> "同名文件夹已存在，请换一个名称。"
    "directory-picker/create-failed", "directory-create-failed" -> "无法创建文件夹，请检查 Host 权限。"
    "gateway/bad-request" -> "文件夹名称不能为空，也不能包含路径分隔符。"
    else -> message?.trim()?.takeIf { it.isNotEmpty() }?.let { "目录操作失败：" + it } ?: "目录操作失败，请稍后重试。"
}
