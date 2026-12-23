package com.dshhandheld.app

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Base64

/** 从图片 URI 读取 NativePickedImage（剪贴板与系统分享共用）：MIME 白名单/大小/命名规则统一。 */
internal fun readImageFromUri(
    context: Context,
    uri: Uri,
    rawMimeHint: String? = null,
    fallbackName: String = "pasted-image",
): NativePickedImage {
    val resolver = context.contentResolver
    val rawMime = resolver.getType(uri) ?: rawMimeHint
    val mime = normalizePickedImageMime(rawMime)
        ?: throw IllegalArgumentException("不支持的图片类型：${rawMime ?: "未知"}")
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IllegalStateException("无法读取图片")
    if (bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("图片超过 4MB 上限")
    val rawName = mobileDisplayName(context, uri)
    val name = pickedImageFileName(rawName, mime, fallbackName)
    return NativePickedImage(mime, Base64.encodeToString(bytes, Base64.NO_WRAP), name)
}

/** 从系统剪贴板读取第一张图片（ClipData URI），失败抛 IllegalArgumentException。 */
internal fun readClipboardImage(context: Context): NativePickedImage {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: throw IllegalStateException("剪贴板不可用")
    val clip = manager.primaryClip ?: throw IllegalArgumentException("剪贴板里没有图片")
    if (clip.itemCount == 0) throw IllegalArgumentException("剪贴板里没有图片")
    for (i in 0 until clip.itemCount) {
        val item = clip.getItemAt(i)
        val uri = item.uri ?: continue
        val hint = clip.description?.getMimeType(i) ?: item.intent?.type
        val rawMime = context.contentResolver.getType(uri) ?: hint
        if (normalizePickedImageMime(rawMime) == null) {
            if (!rawMime.isNullOrBlank()) throw IllegalArgumentException("不支持的图片类型：$rawMime")
            continue
        }
        return readImageFromUri(context, uri, hint, "pasted-image")
    }
    throw IllegalArgumentException("剪贴板里没有图片")
}