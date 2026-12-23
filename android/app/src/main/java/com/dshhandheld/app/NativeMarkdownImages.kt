package com.dshhandheld.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.model.PlaceholderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 会话页 Markdown 图片上下文：本地 Host 文件或 HTTP(S) 图片加载后点击打开纯 lightbox（web ImageLightbox）。 */
internal data class MarkdownImageContext(
    val activity: NativeClientActivity?,
    val sessionId: String,
    val cwd: String,
    val home: String,
    val onOpenImage: (ImageBitmap, String) -> Unit,
)

/** 全屏图片 lightbox 的数据（复用附件图片的 ImageLightboxDialog）。 */
internal data class MarkdownLightboxImage(val bitmap: ImageBitmap, val alt: String)

/** 一张 Markdown 图片；alt 用于加载失败回退和按钮/lightbox 的可访问名称。 */
internal data class MarkdownImageToken(val alt: String, val destination: String)

/** Markdown 文本被拆成文本段与独立图片组（web 的 imageButton 行内换行布局需要整组渲染）。 */
internal sealed interface MarkdownSegment {
    data class Text(val text: String) : MarkdownSegment
    data class Images(val images: List<MarkdownImageToken>) : MarkdownSegment
}

/**
 * 拆分纯图片行（同一行多张图 / 连续多行图片归为一组，组内按 web imageButton 行内换行显示）；
 * 代码围栏、缩进、与文字同行的内联图片、普通文本保持在 Markdown 文本段中。
 */
internal fun splitMarkdownImageGroups(text: String): List<MarkdownSegment> {
    if (!text.contains("![")) return listOf(MarkdownSegment.Text(text))
    val imageToken = Regex("!\\[([^\\]]*)\\]\\(([^)]*)\\)")
    val imageLine = Regex("^\\s*(?:!\\[[^\\]]*\\]\\([^)]*\\)\\s*)+$")
    val segments = ArrayList<MarkdownSegment>()
    val textLines = ArrayList<String>()
    val pending = ArrayList<MarkdownImageToken>()
    var fenceChar: Char? = null
    var fenceLength = 0

    fun flushText() {
        if (textLines.isEmpty()) return
        val chunk = textLines.joinToString("\n").trim('\n')
        textLines.clear()
        if (chunk.isNotBlank()) segments += MarkdownSegment.Text(chunk)
    }

    fun flushImages() {
        if (pending.isNotEmpty()) {
            segments += MarkdownSegment.Images(pending.toList())
            pending.clear()
        }
    }

    for (line in text.lines()) {
        val trimmedStart = line.trimStart()
        if (trimmedStart.startsWith("\u0060\u0060\u0060") || trimmedStart.startsWith("~~~")) {
            flushImages()
            val ch = trimmedStart.first()
            val count = trimmedStart.takeWhile { it == ch }.length
            if (fenceChar == null) {
                fenceChar = ch
                fenceLength = count
            } else if (ch == fenceChar && count >= fenceLength) {
                fenceChar = null
                fenceLength = 0
            }
            textLines += line
            continue
        }
        if (fenceChar != null) {
            textLines += line
            continue
        }
        if (line.startsWith("![") && imageLine.matches(line)) {
            flushText()
            imageToken.findAll(line).forEach { match ->
                pending += MarkdownImageToken(match.groupValues[1], match.groupValues[2].trim())
            }
        } else {
            flushImages()
            textLines += line
        }
    }
    flushImages()
    flushText()
    return segments.ifEmpty { listOf(MarkdownSegment.Text(text)) }
}

/** Markdown 图片路径解析：HTTP(S) 保持原样；本地路径展开 ~ / 相对会话工作区路径。 */
internal fun markdownImageSource(link: String, cwd: String, home: String): String {
    val trimmed = link.trim()
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    if (trimmed.startsWith("data:")) return trimmed
    val fileUri = if (trimmed.startsWith("file://")) trimmed.removePrefix("file://") else trimmed
    return resolveToolPath(fileUri, cwd, home).ifBlank { fileUri }
}

internal fun markdownImageUnsupported(source: String): Boolean =
    source.startsWith("data:") || source.startsWith("dsh-resource:")

internal fun markdownImageAltText(token: MarkdownImageToken): String = token.alt.ifBlank { token.destination }

@Composable
private fun MarkdownImageAlt(text: String, compact: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val p = LocalDshPalette.current
    Text(
        text = text,
        color = p.textTertiary,
        fontSize = if (compact) 13.sp else 14.sp,
        lineHeight = if (compact) 20.sp else 24.sp,
        fontStyle = FontStyle.Italic,
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
    )
}

/**
 * 独立图片组：web Markdown 的 imageButton 布局（行内换行；水平 4dp、换行 16dp/紧凑 4dp；
 * 单张上限 360dp 高、640dp/内容列宽）。加载失败显示「图片无法预览 · alt」；无图片上下文时退回 alt 文本。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarkdownImageGroup(
    images: List<MarkdownImageToken>,
    imageContext: MarkdownImageContext?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    if (imageContext == null) {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 16.dp),
        ) {
            images.forEachIndexed { index, token ->
                key(token.destination, index) { MarkdownImageAlt(markdownImageAltText(token), compact) }
            }
        }
        return
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val available = maxWidth
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 16.dp),
        ) {
            images.forEachIndexed { index, token ->
                key(token.destination, index) {
                    MarkdownImageItem(token, imageContext, compact, available)
                }
            }
        }
    }
}

@Composable
private fun MarkdownImageItem(
    token: MarkdownImageToken,
    context: MarkdownImageContext,
    compact: Boolean,
    availableWidth: Dp,
) {
    val source = remember(token.destination, context.cwd, context.home) {
        markdownImageSource(token.destination, context.cwd, context.home)
    }
    val activity = context.activity
    if (activity == null || markdownImageUnsupported(source)) {
        MarkdownImageAlt("图片无法预览 · " + markdownImageAltText(token), compact)
        return
    }
    val loaded = remember(source, context.sessionId) { mutableStateOf<ImageBitmap?>(null) }
    val failed = remember(source, context.sessionId) { mutableStateOf(false) }
    var reloadKey by remember(source, context.sessionId) { mutableStateOf(0) }
    LaunchedEffect(source, context.sessionId, activity, reloadKey) {
        failed.value = false
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { activity.loadMarkdownImage(context.sessionId, source) }.getOrNull()
        }
        if (bitmap == null) failed.value = true else loaded.value = bitmap.asImageBitmap()
    }
    val image = loaded.value
    if (image == null) {
        if (failed.value) {
            MarkdownImageAlt("图片无法预览 · " + markdownImageAltText(token) + " · 点击重试", compact, onClick = { reloadKey++ })
        }
        return
    }
    val aspect = image.width.toFloat() / image.height.coerceAtLeast(1).toFloat()
    val capWidth = minOf(availableWidth, 640.dp)
    var width = minOf(image.width.toFloat().dp, capWidth)
    var height = width / aspect
    if (height > 360.dp) {
        height = 360.dp
        width = height * aspect
    }
    Box(
        Modifier.width(width).height(height).clip(RoundedCornerShape(12.dp))
            .clickable { context.onOpenImage(image, token.alt) },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image,
            contentDescription = token.alt.ifBlank { "图片" },
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
    }
}

/**
 * Mikepenz Markdown 默认 NoOpImageTransformerImpl 会吞掉内联图片；这里异步把 Host 文件/远程图解码为
 * BitmapPainter，并把高度限制到 web 图片的 360dp 上限（宽度不超过内容列），点击打开图片 lightbox。
 * 注意 transform 在 @Composable 中执行：LaunchedEffect 加载完成后状态变化会触发重组并显示图片。
 */
internal class DshMarkdownImageTransformer(private val context: MarkdownImageContext?) : ImageTransformer {
    @Composable
    override fun transform(link: String): ImageData? {
        val ctx = context ?: return null
        val source = remember(link, ctx.cwd, ctx.home) { markdownImageSource(link, ctx.cwd, ctx.home) }
        val image = remember(source, ctx.sessionId) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(source, ctx.sessionId, ctx.activity) {
            val activity = ctx.activity
            if (activity == null || markdownImageUnsupported(source)) return@LaunchedEffect
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { activity.loadMarkdownImage(ctx.sessionId, source) }.getOrNull()
            }
            image.value = bitmap?.asImageBitmap()
        }
        val bitmap = image.value ?: return null
        val alt = remember(source) {
            source.substringAfterLast('/').substringBefore('?').ifBlank { "图片" }
        }
        val painter = remember(bitmap) { BitmapPainter(bitmap) }
        val modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { ctx.onOpenImage(bitmap, alt) }
        return ImageData(
            painter = painter,
            modifier = modifier,
            contentDescription = alt,
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
        )
    }

    /**
     * 对齐 web 图片按钮的 max-height:360px（宽度不超过内容列）。
     * 0.46 起 ImageTransformer.placeholderConfig 以 dp 为单位返回尺寸，并新增 link/imageWidth/imageSizeChanged 参数；
     * 未知尺寸时回退库默认逻辑。
     */
    override fun placeholderConfig(
        link: String,
        density: Density,
        containerSize: Size,
        imageWidth: ImageWidth,
        imageSize: Size,
        imageSizeChanged: ((link: String, Size) -> Unit)?,
    ): PlaceholderConfig {
        if (imageSize.isUnspecified || imageSize.width <= 0f || imageSize.height <= 0f) {
            return super.placeholderConfig(link, density, containerSize, imageWidth, imageSize, imageSizeChanged)
        }
        val maxHeightDp = 360f
        var widthDp = with(density) { imageSize.width.toDp().value }
        var heightDp = with(density) { imageSize.height.toDp().value }
        if (heightDp > maxHeightDp) {
            val scale = maxHeightDp / heightDp
            widthDp *= scale
            heightDp = maxHeightDp
        }
        if (!containerSize.isUnspecified && containerSize.width > 0f) {
            val containerWidthDp = with(density) { containerSize.width.toDp().value }
            if (widthDp > containerWidthDp) {
                val scale = containerWidthDp / widthDp
                widthDp = containerWidthDp
                heightDp *= scale
            }
        }
        return PlaceholderConfig(Size(widthDp, heightDp))
    }
}
