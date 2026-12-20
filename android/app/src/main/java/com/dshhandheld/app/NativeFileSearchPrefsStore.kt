package com.dshhandheld.app

import android.content.Context
import com.dshhandheld.diag.DiagLog
import org.json.JSONObject

/** 按工作区根持久化搜索偏好（对齐 Web sidebar-files 的按根存储；只存非默认字段，全默认删除条目）。 */
internal object FileSearchPrefsStore {
    private const val PREFS = "dsh_file_search_prefs_v1"
    private const val TAG = "NativeFiles"

    fun load(context: Context, root: String): FileSearchPrefs {
        if (root.isBlank()) return defaultFileSearchPrefs()
        val raw = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(fileWorkspaceKey(root), null)
        }.getOrNull() ?: return defaultFileSearchPrefs()
        val parsed = runCatching { JSONObject(raw) }.getOrNull()
        return readSearchPrefsJson(parsed)
    }

    fun save(context: Context, root: String, prefs: FileSearchPrefs) {
        if (root.isBlank()) return
        runCatching {
            val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            val key = fileWorkspaceKey(root)
            val changed = changedSearchPrefsJson(prefs)
            if (changed == null) editor.remove(key) else editor.putString(key, changed.toString())
            editor.apply()
        }.onFailure { DiagLog.w(TAG, "保存文件搜索偏好失败：${it.message}") }
    }
}
