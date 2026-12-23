package com.dshhandheld.app

/** 图片选择/剪贴板粘贴共用的 MIME 白名单、扩展名与文件名推导（与 Web 上传图片限制一致）。 */
internal val ALLOWED_PICKED_IMAGE_MIMES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")

internal fun normalizePickedImageMime(raw: String?): String? {
    val mime = raw?.trim()?.lowercase().orEmpty()
    return mime.takeIf { it in ALLOWED_PICKED_IMAGE_MIMES }
}

internal fun pickedImageExtension(mime: String): String = when (mime) {
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    else -> mime.substringAfter('/', "bin").take(5)
}

/** 相机拍照临时文件名：毫秒时间戳兜底，避免依赖相机应用返回名称。 */
internal fun cameraPhotoName(timestamp: Long): String = "photo_" + timestamp + ".jpg"

/** 文件选择器常返回纯数字 media id 作为 displayName；这类与空白名回退 fallback.ext，否则保留原名（截断 100 字符）。 */
internal fun pickedImageFileName(rawName: String?, mime: String, fallback: String = "image"): String {
    val ext = pickedImageExtension(mime)
    val name = rawName?.trim().orEmpty().take(100)
    val looksLikeMediaId = name.contains('.') && name.substringBeforeLast('.').isNotEmpty() &&
        name.substringBeforeLast('.').all { it.isDigit() }
    return if (name.isBlank() || looksLikeMediaId) fallback + "." + ext else name
}