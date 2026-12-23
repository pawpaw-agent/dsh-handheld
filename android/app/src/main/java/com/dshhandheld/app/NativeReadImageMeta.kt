package com.dshhandheld.app

import org.json.JSONObject
import java.util.Locale

/* read_image 工具结果附带的附件尺寸/字节/类型 meta（对齐 Web ReadImageBlock 的摘要行）。 */

internal data class NativeReadImageMeta(
    val width: Int,
    val height: Int,
    val bytes: Long = -1L,
    val mediaType: String = "",
    val originalWidth: Int? = null,
    val originalHeight: Int? = null,
    val name: String = "",
)

/** 解析 attachment/attachmentJson：要求 width/height 为正整数；其余字段缺失走默认。 */
internal fun parseReadImageMeta(raw: String?): NativeReadImageMeta? {
    val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return null
    val obj = root.optJSONObject("attachment") ?: root
    val width = obj.optInt("width", 0)
    val height = obj.optInt("height", 0)
    if (width <= 0 || height <= 0) return null
    val original = obj.optJSONObject("originalDimensions")
    val ow = original?.optInt("width", 0)?.takeIf { it > 0 }
    val oh = original?.optInt("height", 0)?.takeIf { it > 0 }
    val bytes = obj.optLong("bytes", -1L)
    return NativeReadImageMeta(
        width = width,
        height = height,
        bytes = if (bytes >= 0) bytes else -1L,
        mediaType = obj.optString("mediaType").trim(),
        originalWidth = if (ow != null && oh != null) ow else null,
        originalHeight = if (ow != null && oh != null) oh else null,
        name = obj.optString("name").trim(),
    )
}

internal fun readImageMediaLabel(mediaType: String): String {
    val mime = mediaType.trim().lowercase(Locale.ROOT)
    return when (mime) {
        "image/png" -> "PNG"
        "image/jpeg" -> "JPEG"
        "image/webp" -> "WEBP"
        "image/gif" -> "GIF"
        else -> mime.substringAfter('/', "").uppercase(Locale.ROOT)
    }
}

internal fun formatReadImageBytes(bytes: Long): String {
    if (bytes < 0) return ""
    if (bytes < 1024) return bytes.toString() + " B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
    return String.format(Locale.ROOT, "%.1f MB", kb / 1024.0)
}

/** 组装摘要行：媒体类型 · W×H · 字节（原图尺寸不同时追加）。 */
internal fun readImageMetaLabel(meta: NativeReadImageMeta): String {
    val parts = ArrayList<String>()
    readImageMediaLabel(meta.mediaType).takeIf { it.isNotBlank() }?.let { parts += it }
    parts += meta.width.toString() + "×" + meta.height.toString()
    formatReadImageBytes(meta.bytes).takeIf { it.isNotBlank() }?.let { parts += it }
    val ow = meta.originalWidth
    val oh = meta.originalHeight
    if (ow != null && oh != null && (ow != meta.width || oh != meta.height)) {
        parts += "原图 " + ow.toString() + "×" + oh.toString()
    }
    return parts.joinToString(" · ")
}