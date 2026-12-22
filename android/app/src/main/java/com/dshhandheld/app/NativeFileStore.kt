package com.dshhandheld.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * 原生文件保存 / 分享工具（对齐手机端 dsh web 的下载与分享）；另保留外部打开方法供未来入口使用。
 *
 *  - 缓存：`cacheDir/shared/<安全文件名>`（Rust `GET /api/file` 下载到这里；FileProvider 只暴露该目录，
 *    见 res/xml/file_paths.xml，不暴露 filesDir 里的 SSH 私钥）。
 *  - 保存到下载：API 29+ 走 MediaStore.Downloads（`Download/DSH Handheld`，无需存储权限）；
 *    API 26–28 走 `getExternalFilesDir(DIRECTORY_DOWNLOADS)/DSH Handheld`（应用专属目录，同样无需权限）。
 *  - 分享：FileProvider URI + ACTION_SEND / chooser，ClipData + FLAG_GRANT_READ_URI_PERMISSION（交付物卡片入口）。
 *  - 打开方式：ACTION_VIEW / chooser。2026-12-20 文件预览移除底栏后已无调用入口，保留供未来入口使用，
 *    并与 AndroidManifest/file_paths 中现有 ACTION_VIEW 声明保持一致（不改变 FileProvider 授权范围）。
 */
internal object NativeFileStore {
    const val SHARED_DIR = "shared"

    /** 对齐 Web sessionLogZipFilename：会话导出 ZIP 的显示文件名。 */
    fun sessionExportZipName(sessionId: String): String =
        "dsh-session-" + sessionId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".zip"
    const val DOWNLOAD_DIR_NAME = "DSH Handheld"
    const val DOWNLOAD_RELATIVE_PATH = "Download/DSH Handheld"
    private const val MAX_NAME_LENGTH = 96
    private const val MAX_EXT_LENGTH = 12

    private val MIME_BY_EXTENSION: Map<String, String> = mapOf(
        "md" to "text/markdown", "markdown" to "text/markdown", "mdx" to "text/markdown",
        "txt" to "text/plain", "text" to "text/plain", "log" to "text/plain",
        "csv" to "text/csv", "tsv" to "text/tab-separated-values",
        "json" to "application/json", "jsonc" to "application/json",
        "yaml" to "application/yaml", "yml" to "application/yaml",
        "xml" to "application/xml", "html" to "text/html", "htm" to "text/html",
        "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript",
        "ts" to "text/plain", "tsx" to "text/plain", "jsx" to "text/plain",
        "py" to "text/x-python", "java" to "text/x-java-source", "kt" to "text/x-kotlin",
        "sh" to "text/x-shellscript", "sql" to "application/sql",
        "pdf" to "application/pdf",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
        "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
        "svg" to "image/svg+xml", "ico" to "image/x-icon",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "zip" to "application/zip", "tar" to "application/x-tar", "gz" to "application/gzip",
        "tgz" to "application/gzip", "7z" to "application/x-7z-compressed",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4",
        "ogg" to "audio/ogg", "flac" to "audio/flac",
        "mp4" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm",
        "mkv" to "video/x-matroska", "avi" to "video/x-msvideo",
    )

    /**
     * 把任意显示名（或路径）收敛成可安全落盘/写入 MediaStore 的文件名：
     * 去掉路径分隔符、控制字符与 Windows/Android 非法字符，避免 `.`/`..`，保留扩展名并限长。
     */
    fun safeFileName(raw: String, fallback: String = "file"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString(base.length.coerceAtMost(MAX_NAME_LENGTH + 16)) {
            for (ch in base) {
                val invalid = ch == '\u0000' || ch.code < 0x20 || ch.code == 0x7F ||
                    ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?' ||
                    ch == '"' || ch == '<' || ch == '>' || ch == '|'
                append(if (invalid) '_' else ch)
            }
        }.trim().trimEnd('.')
        var name = cleaned.ifEmpty { fallback }
        if (name == "." || name == "..") name = fallback
        if (name.length > MAX_NAME_LENGTH) {
            val dot = name.lastIndexOf('.')
            val ext = if (dot > 0 && name.length - dot <= MAX_EXT_LENGTH + 1) name.substring(dot) else ""
            val stem = if (ext.isNotEmpty()) name.substring(0, dot) else name
            name = stem.take((MAX_NAME_LENGTH - ext.length).coerceAtLeast(1)).trimEnd('.') + ext
        }
        return name.ifEmpty { fallback }
    }

    /** cacheDir/shared：仅此处子目录对 FileProvider 暴露。 */
    fun cacheSharedDir(context: Context): File = File(context.cacheDir, SHARED_DIR).apply { if (!exists()) mkdirs() }

    /** 缓存下载目标：`cacheDir/shared/<安全名>`（同名覆盖，Rust 侧原子写入）。 */
    fun cacheFile(context: Context, displayName: String): File = File(cacheSharedDir(context), safeFileName(displayName))

    /** 聊天图片分享/复制用的 PNG 文件名：去扩展名后强制 .png（压缩格式固定 PNG，避免扩展名与 MIME 不符）。 */
    fun imagePngFileName(raw: String): String {
        val safe = safeFileName(raw, "image")
        val stem = safe.replace(Regex("\\.[^.]+$"), "").ifBlank { "image" }
        return safeFileName(stem + ".png")
    }

    /** 把 Bitmap 写成 cache/shared 下固定 PNG（供分享与剪贴板 Content URI 授权）；失败返回 null。 */
    fun writeImageToSharedCache(context: Context, bitmap: Bitmap, displayName: String): File? {
        val file = cacheFile(context, imagePngFileName(displayName))
        return runCatching {
            val ok = file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            if (ok && file.length() > 0L) file else {
                file.delete()
                null
            }
        }.getOrNull()
    }

    /** 把 Bitmap 以 PNG 保存到系统可见下载位置，返回可展示位置（失败返回 null）。 */
    fun saveImagePngToDownloads(context: Context, bitmap: Bitmap, displayName: String): String? {
        val file = writeImageToSharedCache(context, bitmap, displayName) ?: return null
        return runCatching { saveToDownloads(context, file, file.name) }.getOrNull()
    }

    /** 按扩展名推断 MIME（未知回退 `application/octet-stream`）。 */
    fun mimeTypeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return "application/octet-stream"
        MIME_BY_EXTENSION[ext]?.let { return it }
        return runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
            ?: "application/octet-stream"
    }

    /**
     * 把 [source]（通常是 cache/shared 下的下载结果）复制到系统可见的下载位置。
     * @return 可展示给用户的保存位置（API 29+ 为 `Download/DSH Handheld/<name>`；API 26–28 为应用下载目录绝对路径）。
     */
    fun saveToDownloads(context: Context, source: File, displayName: String): String {
        if (!source.exists() || !source.isFile) throw IllegalStateException("待保存的文件不存在")
        val name = safeFileName(displayName)
        val mime = mimeTypeFor(name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveToMediaStore(context, source, name, mime)
        }
        @Suppress("DEPRECATION")
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "downloads")
        val dir = File(base, DOWNLOAD_DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建下载目录")
        val dest = uniqueFile(dir, name)
        source.inputStream().use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
        return dest.absolutePath
    }

    /** 分享缓存文件：FileProvider URI + ACTION_SEND / chooser。返回 false 表示没有可用分享目标或 URI 授权失败。 */
    fun share(
        context: Context,
        file: File,
        displayName: String = file.name,
        mime: String = mimeTypeFor(displayName),
    ): Boolean {
        if (!file.exists()) return false
        val uri = providerUri(context, file) ?: return false
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, displayName)
                clipData = ClipData.newUri(context.contentResolver, displayName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "分享文件").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 用其它应用打开缓存文件：ACTION_VIEW / chooser。返回 false 表示没有可用应用。当前预览页已无「打开方式」入口，保留供未来入口使用。 */
    fun openWith(
        context: Context,
        file: File,
        displayName: String = file.name,
        mime: String = mimeTypeFor(displayName),
    ): Boolean {
        if (!file.exists()) return false
        val uri = providerUri(context, file) ?: return false
        return try {
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newUri(context.contentResolver, displayName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(view, "打开方式").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 复制缓存图片到系统剪贴板（FileProvider URI + image MIME）；返回是否已设置剪贴板。 */
    fun copyImageToClipboard(context: Context, file: File, displayName: String): Boolean {
        if (!file.exists() || !file.isFile) return false
        val uri = providerUri(context, file) ?: return false
        return runCatching {
            val name = safeFileName(displayName)
            val mime = mimeTypeFor(name).let { if (it.startsWith("image/")) it else "image/" + "*" }
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            manager.setPrimaryClip(
                ClipData(ClipDescription(name, arrayOf(mime)), ClipData.Item(uri)),
            )
            true
        }.getOrDefault(false)
    }

    private fun providerUri(context: Context, file: File): Uri? = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists() && i < 1000) {
            candidate = File(dir, "$stem ($i)$ext")
            i++
        }
        return candidate
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveToMediaStore(context: Context, source: File, name: String, mime: String): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("无法在下载目录创建文件")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IllegalStateException("无法写入下载文件")
            output.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return "$DOWNLOAD_RELATIVE_PATH/$name"
    }
}
