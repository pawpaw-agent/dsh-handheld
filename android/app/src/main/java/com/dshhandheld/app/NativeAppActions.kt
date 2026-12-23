package com.dshhandheld.app

/** Launcher 静态快捷方式「新建会话」的 action（MainActivity 消费）。 */
internal const val ACTION_NEW_CHAT = "com.dshhandheld.app.action.NEW_CHAT"

internal fun isNewChatAction(action: String?): Boolean = action == ACTION_NEW_CHAT