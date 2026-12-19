package com.dshhandheld.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.PlaceholderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 会话页 Markdown 图片的上下文：加载完的本地图/远程图在点击时进入预览/浏览器。 */
internal data class MarkdownImageContext(
    val activity: NativeClientActivity?,
    val sessionId: String,
    val cwd: String,
    val home: String,
    val onPreview: (resolvedPath: String) -> Unit,
    val onOpenUrl: (url: String) -> Unit,
)

/**
 * 连续多张图片单独成行时（常见 `![a](x)\n![b](y)`），Mikepenz 会把它们当同一行内 images，
 * 行内占位高度会导致多图行被裁切；在代码围栏外把纯图片行拆成独立段落，每张都按 360dp 上限完整显示。
 */
internal fun normalizeMarkdownImages(text: String): String {
    if (!text.contains("![")) return text
    val imageLine = Regex("^\\s*(?:!\\[[^\\]]*\\]\\([^)]*\\)\\s*)+$")
    val imageToken = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    val out = ArrayList<String>()
    var fenceChar: Char? = null
    var fenceLength = 0
    for (line in text.lines()) {
        val trimmedStart = line.trimStart()
        if (trimmedStart.startsWith("```") || trimmedStart.startsWith("~~~")) {
            val ch = trimmedStart.first()
            val count = trimmedStart.takeWhile { it == ch }.length
            if (fenceChar == null) {
                fenceChar = ch
                fenceLength = count
            } else if (ch == fenceChar && count >= fenceLength) {
                fenceChar = null
                fenceLength = 0
            }
            out += line
            continue
        }
        if (fenceChar == null && line.startsWith("![") && imageLine.matches(line)) {
            val tokens = imageToken.findAll(trimmedStart).map { it.value }.toList()
            for (token in tokens) {
                if (out.isNotEmpty() && out.last().isNotBlank()) out += ""
                out += token
                out += ""
            }
        } else {
            out += line
        }
    }
    return out.joinToString("\n")
}

/** Markdown 图片路径解析：HTTP(S) 保持原样；本地路径展开 ~ / 相对路径（与工具文件链接同规则）。 */
internal fun markdownImageSource(link: String, cwd: String, home: String): String {
    val trimmed = link.trim()
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    if (trimmed.startsWith("data:")) return trimmed
    val fileUri = if (trimmed.startsWith("file://")) trimmed.removePrefix("file://") else trimmed
    return resolveToolPath(fileUri, cwd, home).ifBlank { fileUri }
}

/**
 * Mikepenz Markdown 默认 NoOpImageTransformerImpl 会吞掉图片；这里异步把 Host 文件/远程图解码为
 * BitmapPainter，并把高度限制到 web 图片的 360dp 上限（宽度不超过内容列），点击打开文件预览或浏览器。
 * transform 在 @Composable 中执行：LaunchedEffect 加载完成后状态变化会触发重组并显示图片。
 */
internal class DshMarkdownImageTransformer(private val context: MarkdownImageContext?) : ImageTransformer {
    @Composable
    override fun transform(link: String): ImageData? {
        val ctx = context ?: return null
        val source = remember(link, ctx.cwd, ctx.home) { markdownImageSource(link, ctx.cwd, ctx.home) }
        val image = remember(source, ctx.sessionId) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(source, ctx.sessionId, ctx.activity) {
            if (source.startsWith("data:")) return@LaunchedEffect
            val bitmap = withContext(Dispatchers.IO) {
                ctx.activity?.let { activity -> runCatching { activity.loadMarkdownImage(ctx.sessionId, source) }.getOrNull() }
            }
            image.value = bitmap?.asImageBitmap()
        }
        val bitmap = image.value ?: return null
        val painter = remember(bitmap) { BitmapPainter(bitmap) }
        val shape = RoundedCornerShape(12.dp)
        val modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable {
                if (source.startsWith("http://") || source.startsWith("https://")) ctx.onOpenUrl(source) else ctx.onPreview(source)
            }
        return ImageData(
            painter = painter,
            modifier = modifier,
            contentDescription = "图片",
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
        )
    }

    /** 对齐 web 图片按钮的 max-height:360px（宽度不超过内容列）。 */
    override fun placeholderConfig(density: Density, containerSize: Size, intrinsicImageSize: Size): PlaceholderConfig {
        val maxHeightPx = with(density) { 360.dp.toPx() }
        val hasIntrinsic = !intrinsicImageSize.isUnspecified && intrinsicImageSize.width > 0f && intrinsicImageSize.height > 0f
        if (!hasIntrinsic) return super.placeholderConfig(density, containerSize, intrinsicImageSize)
        var width = intrinsicImageSize.width
        var height = intrinsicImageSize.height
        if (height > maxHeightPx) {
            val scale = maxHeightPx / height
            width *= scale
            height = maxHeightPx
        }
        if (!containerSize.isUnspecified && containerSize.width > 0f && width > containerSize.width) {
            val scale = containerSize.width / width
            width = containerSize.width
            height *= scale
        }
        return with(density) { PlaceholderConfig(Size(width.toSp().value, height.toSp().value)) }
    }
}
