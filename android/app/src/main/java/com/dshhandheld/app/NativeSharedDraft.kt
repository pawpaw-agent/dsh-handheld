package com.dshhandheld.app

internal const val ACTION_SHARE_SEND = "android.intent.action.SEND"
internal const val ACTION_SHARE_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"

/** 可进入首页草稿的系统入口：分享（ACTION_SEND）与文本选中菜单的「处理文本」（ACTION_PROCESS_TEXT）。 */
internal fun isSharedDraftAction(action: String?): Boolean =
    action == ACTION_SHARE_SEND || action == ACTION_SHARE_PROCESS_TEXT

/** 取对应入口的文本：PROCESS_TEXT 读 EXTRA_PROCESS_TEXT，SEND 读 EXTRA_TEXT（trim）。 */
internal fun sharedDraftText(action: String?, sendText: String?, processText: String?): String =
    if (action == ACTION_SHARE_PROCESS_TEXT) processText?.trim().orEmpty() else sendText?.trim().orEmpty()

/** 其他应用通过 ACTION_SEND 分享进 DSH 的草稿请求（文本与最多一张图片）。 */
internal data class SharedDraftRequest(
    val id: Long,
    val text: String,
    val image: NativePickedImage? = null,
)