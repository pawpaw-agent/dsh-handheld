package com.dshhandheld.app

import org.json.JSONObject

/** workspaceFiles/changes 的一帧（Host WorkspaceFileWatchFrame；兼容 direct kind 与 value 包装）。 */
internal sealed interface WorkspaceFileWatchFrame {
    data object Ready : WorkspaceFileWatchFrame
    data class Changed(
        val absolutePath: String,
        val absent: Boolean,
        val version: String?,
    ) : WorkspaceFileWatchFrame
}

internal fun parseWorkspaceFileWatchFrame(raw: String): WorkspaceFileWatchFrame? =
    runCatching { JSONObject(raw) }.getOrNull()?.let(::parseWatchObject)

private fun parseWatchObject(obj: JSONObject): WorkspaceFileWatchFrame? {
    val kind = obj.optString("kind").ifBlank { obj.optString("type") }
    if (kind == "ready") return WorkspaceFileWatchFrame.Ready
    if (kind == "change") {
        val change = obj.optJSONObject("change") ?: obj.optJSONObject("value") ?: return null
        val changeObj = change.optJSONObject("change") ?: change
        val abs = changeObj.optString("absolutePath")
        if (abs.isEmpty()) return null
        return WorkspaceFileWatchFrame.Changed(
            absolutePath = abs,
            absent = changeObj.optBoolean("absent", false),
            version = changeObj.optString("version").takeIf { it.isNotEmpty() },
        )
    }
    // Remote stream 封装：{ type: "item"|"value", value: { kind: ... } } 或 { value: { kind: ... } }
    obj.optJSONObject("value")?.let { value ->
        if (value.has("kind") || value.has("type") || value.has("change")) {
            parseWatchObject(value)?.let { return it }
        }
    }
    return null
}
