package com.dshhandheld.app

/** Launcher 静态快捷方式「新建会话」的 action（MainActivity 消费）。 */
internal const val ACTION_NEW_CHAT = "com.dshhandheld.app.action.NEW_CHAT"

/** Launcher 静态快捷方式「插件管理」的 action（MainActivity 消费）。 */
internal const val ACTION_OPEN_PLUGINS = "com.dshhandheld.app.action.OPEN_PLUGINS"

/** Launcher 静态快捷方式「上次会话」的 action（MainActivity 消费；无记录时回首页）。 */
internal const val ACTION_OPEN_LAST_SESSION = "com.dshhandheld.app.action.OPEN_LAST_SESSION"

internal fun isNewChatAction(action: String?): Boolean = action == ACTION_NEW_CHAT

internal fun isOpenPluginsAction(action: String?): Boolean = action == ACTION_OPEN_PLUGINS

internal fun isOpenLastSessionAction(action: String?): Boolean = action == ACTION_OPEN_LAST_SESSION