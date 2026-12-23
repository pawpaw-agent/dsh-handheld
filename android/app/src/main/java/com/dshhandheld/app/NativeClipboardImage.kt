package com.dshhandheld.app

import android.content.ClipboardManager
import android.content.Context
import android.util.Base64

/** 从系统剪贴板读取第一张图片（ClipData URI），复用图片 MIME/大小/命名规则；失败抛 IllegalArgumentException。 */
internal fun readClipboardImage(context: Context): NativePickedImage {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: throw IllegalStateException("剪贴板不可用")
    val clip = manager.primaryClip ?: throw IllegalArgumentException("剪贴板里没有图片")
    if (clip.itemCount == 0) throw IllegalArgumentException("剪贴板里没有图片")
    val resolver = context.contentResolver
    for (i in 0 until clip.itemCount) {
        val item = clip.getItemAt(i)
        val uri = item.uri ?: continue
        val rawMime = resolver.getType(uri) ?: clip.description?.getMimeType(i) ?: item.intent?.type
        val mime = normalizePickedImageMime(rawMime)
        if (mime == null) {
            if (!rawMime.isNullOrBlank()) throw IllegalArgumentException("不支持的图片类型：$rawMime")
            continue
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
        if (bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("图片超过 4MB 上限")
        val rawName = mobileDisplayName(context, uri)
        val name = pickedImageFileName(rawName, mime, "pasted-image")
        return NativePickedImage(mime, Base64.encodeToString(bytes, Base64.NO_WRAP), name)
    }
    throw IllegalArgumentException("剪贴板里没有图片")
}