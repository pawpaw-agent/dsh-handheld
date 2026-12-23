package com.dshhandheld.app

/** 其他应用通过 ACTION_SEND 分享进 DSH 的草稿请求（文本与最多一张图片）。 */
internal data class SharedDraftRequest(
    val id: Long,
    val text: String,
    val image: NativePickedImage? = null,
)