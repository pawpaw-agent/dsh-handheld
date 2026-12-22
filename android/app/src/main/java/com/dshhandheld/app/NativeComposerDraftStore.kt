package com.dshhandheld.app

import android.content.Context

/**
 * 按会话保存输入框文字草稿（仅文本），使切换会话或重启 App 后未发送内容不丢失。
 * 附件/模型/权限/推理档位等选择不持久化；发送成功或指令执行为清空时移除草稿。
 */
internal class NativeComposerDraftStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("dsh-composer-drafts", Context.MODE_PRIVATE)

    fun load(sessionId: String): String {
        if (sessionId.isBlank()) return ""
        return prefs.getString(key(sessionId), "").orEmpty()
    }

    fun save(sessionId: String, text: String) {
        if (sessionId.isBlank()) return
        val editor = prefs.edit()
        if (text.isEmpty()) editor.remove(key(sessionId)) else editor.putString(key(sessionId), text)
        editor.apply()
    }

    fun clear(sessionId: String) = save(sessionId, "")

    private fun key(sessionId: String): String = "draft:" + sessionId
}
