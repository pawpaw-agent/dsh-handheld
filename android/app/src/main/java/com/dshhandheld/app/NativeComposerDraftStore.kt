package com.dshhandheld.app

import android.content.Context

/**
 * 按会话保存输入框文字草稿（仅文本），使切换会话或重启 App 后未发送内容不丢失。
 * 附件/模型/权限/推理档位等选择不持久化；发送成功或指令执行为清空时移除草稿。
 */
/** 首页尚未创建会话时的新会话输入草稿使用的保留 sessionId；真实会话 id 不会使用该形态。 */
internal const val NEW_CHAT_DRAFT_KEY = "__new_chat__"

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

    /** 会话是否有非空文字草稿（抽屉/列表展示「草稿」标记用）。 */
    fun hasDraft(sessionId: String): Boolean = sessionId.isNotBlank() && load(sessionId).isNotBlank()

    private fun key(sessionId: String): String = "draft:" + sessionId
}
