package com.dshhandheld.app

/** 冷启动自动恢复目标：偏好中的 id 非空、未归档、当前未被通知/分享/新会话等请求抢占时，在当前会话列表里找到它。 */
internal fun restoredLastSession(
    storedId: String,
    sessions: List<NativeSessionItem>,
    archivedIds: Set<String>,
    blocked: Boolean,
): NativeSessionItem? {
    if (blocked) return null
    val id = storedId.trim()
    if (id.isEmpty() || id in archivedIds) return null
    return sessions.firstOrNull { it.sessionId == id }
}