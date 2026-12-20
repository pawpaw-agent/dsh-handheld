package com.dshhandheld.app

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.safety.Safelist
import java.io.File
import kotlin.math.roundToInt

// ── 预览渲染器共用（参考 Web documentpreview：Markdown/代码/图片/PDF/CSV/HTML/SVG）──

@Composable
private fun PreviewLoadMoreFooter(
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
) {
    if (eof) return
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
        when {
            loadingMore -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在读取…", color = p.textTertiary, fontSize = 12.sp)
            }
            moreError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(moreError, color = p.error, fontSize = 12.sp, lineHeight = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("重试", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onLoadMore).padding(horizontal = 12.dp, vertical = 8.dp))
            }
            else -> Text("加载更多", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onLoadMore).padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

private fun codeWithLineNumbers(highlighted: AnnotatedString, numberColor: Color): AnnotatedString {
    val text = highlighted.text
    if (text.isEmpty()) return highlighted
    val lines = text.split('\n')
    val width = lines.size.toString().length
    val out = AnnotatedString.Builder()
    var offset = 0
    lines.forEachIndexed { index, line ->
        out.pushStyle(SpanStyle(color = numberColor))
        out.append((index + 1).toString().padStart(width) + "  ")
        out.pop()
        out.append(highlighted.subSequence(offset, offset + line.length))
        if (index != lines.lastIndex) out.append("\n")
        offset += line.length + (if (index != lines.lastIndex) 1 else 0)
    }
    return out.toAnnotatedString()
}

@Composable
internal fun CodePreviewBody(
    text: String,
    languageName: String,
    syntax: dev.snipme.highlights.model.SyntaxLanguage?,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    wrap: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val highlighted = rememberCodeHighlights(text, syntax, p.dark)
    val numbered = remember(highlighted, p.textTertiary) { codeWithLineNumbers(highlighted, p.textTertiary) }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (text.isEmpty()) {
            Text("空文件", color = p.textTertiary, fontSize = 13.sp)
        } else {
            if (languageName.isNotBlank()) {
                Text(languageName, color = p.textTertiary, fontSize = 11.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            }
            val style = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 20.sp, color = p.textPrimary)
            if (wrap) {
                SelectionContainer { Text(numbered, style = style, modifier = Modifier.fillMaxWidth()) }
            } else {
                Box(Modifier.horizontalScroll(horizontal)) {
                    SelectionContainer { Text(numbered, style = style, softWrap = false) }
                }
            }
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

@Composable
internal fun MarkdownPreviewBody(
    text: String,
    imageContext: MarkdownImageContext?,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val vertical = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (text.isBlank()) Text("空文件", color = p.textTertiary, fontSize = 13.sp)
        else MobileMarkdown(text, imageContext = imageContext)
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

@Composable
internal fun CsvPreviewBody(
    text: String,
    delimiter: Char,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val rows = remember(text, delimiter) { parseCsvRows(text, delimiter) }
    val maxCols = remember(rows) { rows.maxOfOrNull { it.size } ?: 0 }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (rows.isEmpty() || maxCols == 0) {
            Text("空文件", color = p.textTertiary, fontSize = 13.sp)
        } else {
            Box(Modifier.horizontalScroll(horizontal)) {
                Column(Modifier.clip(RoundedCornerShape(10.dp)).border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp))) {
                    rows.forEachIndexed { rIndex, row ->
                        val isHeader = rIndex == 0
                        Row(Modifier.background(if (isHeader) p.bgSidebar else Color.Transparent)) {
                            for (cIndex in 0 until maxCols) {
                                val cell = row.getOrNull(cIndex).orEmpty()
                                Box(
                                    Modifier.width(136.dp).border(0.5.dp, p.borderL1)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = cell,
                                        color = if (isHeader) p.textPrimary else p.textSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

// ── HTML：Jsoup 白名单静态渲染（不执行脚本、不加载外部资源/图片；可切源码）──────────

private fun htmlSafelist(): Safelist = Safelist()
    .addTags("h1", "h2", "h3", "h4", "h5", "h6", "p", "br", "hr", "strong", "b", "em", "i", "u", "s",
        "code", "pre", "blockquote", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td", "a", "div", "span")
    .addAttributes("a", "href")
    .addProtocols("a", "href", "http", "https", "mailto")

@Composable
internal fun HtmlPreviewBody(
    html: String,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val body = remember(html) {
        runCatching {
            val clean = Jsoup.clean(html, htmlSafelist())
            Jsoup.parseBodyFragment(clean).body()
        }.getOrNull()
    }
    val vertical = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (body == null) {
            Text("HTML 解析失败。", color = p.error, fontSize = 13.sp)
        } else if (body.childNodes().isEmpty() || body.text().isBlank()) {
            Text("空页面", color = p.textTertiary, fontSize = 13.sp)
        } else {
            HtmlBlockChildren(body.childNodes())
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

@Composable
private fun HtmlBlockChildren(nodes: List<Node>, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        nodes.forEach { node ->
            when (node) {
                is Element -> HtmlBlock(node)
                is TextNode -> if (node.text().isNotBlank()) Text(node.text().trim(), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp)
            }
        }
    }
}

private fun htmlInline(node: Node, p: DshPalette, out: AnnotatedString.Builder) {
    when (node) {
        is TextNode -> out.append(node.text().replace(Regex("\\s+"), " "))
        is Element -> when (node.tagName().lowercase()) {
            "br" -> out.append("\n")
            "strong", "b" -> {
                out.pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); node.childNodes().forEach { htmlInline(it, p, out) }; out.pop()
            }
            "em", "i" -> {
                out.pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); node.childNodes().forEach { htmlInline(it, p, out) }; out.pop()
            }
            "code" -> {
                out.pushStyle(SpanStyle(fontFamily = DshCodeFontFamily, background = p.inlineCodeBg)); node.childNodes().forEach { htmlInline(it, p, out) }; out.pop()
            }
            "a" -> {
                out.pushStyle(SpanStyle(color = p.link, textDecoration = TextDecoration.Underline)); node.childNodes().forEach { htmlInline(it, p, out) }; out.pop()
            }
            else -> node.childNodes().forEach { htmlInline(it, p, out) }
        }
    }
}

private fun htmlInlineAnnotated(el: Element, p: DshPalette): AnnotatedString =
    buildAnnotatedString { el.childNodes().forEach { node -> htmlInline(node, p, this) } }

@Composable
private fun HtmlBlock(el: Element) {
    val p = LocalDshPalette.current
    when (el.tagName().lowercase()) {
        "h1" -> HtmlHeading(el.text(), 22.sp, 30.sp, p)
        "h2" -> HtmlHeading(el.text(), 20.sp, 28.sp, p)
        "h3" -> HtmlHeading(el.text(), 18.sp, 26.sp, p)
        "h4" -> HtmlHeading(el.text(), 15.sp, 23.sp, p)
        "h5" -> HtmlHeading(el.text(), 14.sp, 22.sp, p)
        "h6" -> HtmlHeading(el.text(), 13.sp, 20.sp, p)
        "p" -> Text(htmlInlineAnnotated(el, p), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth())
        "pre" -> SelectionContainer {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.codeBg).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(el.wholeText(), color = p.textPrimary, fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 19.sp)
            }
        }
        "blockquote" -> Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(p.borderL3))
            Box(Modifier.padding(start = 10.dp).weight(1f)) { HtmlBlockChildren(el.childNodes()) }
        }
        "ul", "ol" -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val ordered = el.tagName().equals("ol", ignoreCase = true)
            el.children().forEachIndexed { index, li ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = if (ordered) (index + 1).toString() + "." else "•",
                        color = p.textTertiary,
                        fontSize = 14.sp,
                        lineHeight = 23.sp,
                        modifier = Modifier.width(22.dp),
                    )
                    Text(htmlInlineAnnotated(li, p), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        "table" -> HtmlTable(el)
        "hr" -> Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
        "div", "section", "article", "main", "header", "footer" -> HtmlBlockChildren(el.childNodes())
        else -> if (el.children().isEmpty()) {
            Text(htmlInlineAnnotated(el, p), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth())
        } else {
            HtmlBlockChildren(el.childNodes())
        }
    }
}

@Composable
private fun HtmlHeading(text: String, fontSize: androidx.compose.ui.unit.TextUnit, lineHeight: androidx.compose.ui.unit.TextUnit, p: DshPalette) {
    Text(text, color = p.textPrimary, fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun HtmlTable(el: Element) {
    val p = LocalDshPalette.current
    val rows = el.select("tr")
    val maxCols = rows.maxOfOrNull { it.children().size } ?: 0
    if (rows.isEmpty() || maxCols == 0) return
    val horizontal = rememberScrollState()
    Box(Modifier.fillMaxWidth().horizontalScroll(horizontal)) {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp))) {
            rows.forEach { tr ->
                val header = tr.children().any { it.tagName().equals("th", ignoreCase = true) }
                Row(Modifier.background(if (header) p.bgSidebar else Color.Transparent)) {
                    val cells = tr.children()
                    for (index in 0 until maxCols) {
                        val cell = cells.getOrNull(index)
                        Box(Modifier.width(150.dp).border(0.5.dp, p.borderL1).padding(horizontal = 8.dp, vertical = 6.dp)) {
                            if (cell != null) {
                                Text(
                                    text = htmlInlineAnnotated(cell, p),
                                    color = if (header) p.textPrimary else p.textSecondary,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── 图片 / SVG：捏合缩放、双击、适应宽度/100%、百分比 HUD ───────────────

@Composable
private fun ZoomableBitmapPreview(
    bitmap: Bitmap,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().background(p.bgSidebar).clip(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        val wPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val hPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val imgW = bitmap.width.coerceAtLeast(1).toFloat()
        val imgH = bitmap.height.coerceAtLeast(1).toFloat()
        val fit = (minOf(wPx / imgW, hPx / imgH)).takeIf { it.isFinite() && it > 0f } ?: 1f
        val widthFitZoom = (wPx / (imgW * fit)).coerceIn(0.1f, 20f)
        val naturalZoom = (1f / fit).coerceIn(0.1f, 20f)
        var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
        var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
        val percent = ((fit * zoom) * 100f).roundToInt()
        Box(
            Modifier.fillMaxSize()
                .pointerInput(bitmap, wPx, hPx) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val next = (zoom * gestureZoom).coerceIn(0.1f, 20f)
                        zoom = next
                        if (next <= 1.01f) {
                            offset = Offset.Zero
                        } else {
                            val maxX = ((next - 1f) * wPx * 0.5f).coerceAtLeast(0f)
                            val maxY = ((next - 1f) * hPx * 0.5f).coerceAtLeast(0f)
                            offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                        }
                    }
                }
                .pointerInput(bitmap) {
                    detectTapGestures(onDoubleTap = {
                        if (zoom <= 1.05f) {
                            zoom = maxOf(1f, widthFitZoom, naturalZoom, 2f).coerceAtMost(4f)
                            offset = Offset.Zero
                        } else {
                            zoom = 1f
                            offset = Offset.Zero
                        }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offset.x
                    translationY = offset.y
                },
            )
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                    .clip(RoundedCornerShape(20.dp)).background(p.bgBase.copy(alpha = 0.93f))
                    .border(0.5.dp, p.borderL3, RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(percent.toString() + "%", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
                Text("适应宽度", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    zoom = widthFitZoom
                    offset = Offset.Zero
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("100%", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    zoom = naturalZoom
                    offset = Offset.Zero
                }.padding(horizontal = 8.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
internal fun ImagePreviewBody(
    bitmap: Bitmap,
    displayName: String,
    modifier: Modifier = Modifier,
) {
    ZoomableBitmapPreview(bitmap, displayName, modifier)
}

@Composable
internal fun SvgPreviewBody(
    text: String,
    displayName: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    var bitmap by remember(text) { mutableStateOf<Bitmap?>(null) }
    var error by remember(text) { mutableStateOf<String?>(null) }
    LaunchedEffect(text) {
        bitmap = null
        error = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val svg = SVG.getFromString(text)
                val aspect = runCatching { svg.documentAspectRatio }.getOrNull()?.takeIf { it > 0f }
                    ?: runCatching { svg.documentWidth / svg.documentHeight }.getOrNull()?.takeIf { it > 0f }
                    ?: 1f
                val w = 1080
                val h = (w / aspect).roundToInt().coerceIn(1, 6000)
                val picture = svg.renderToPicture(w, h)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                canvas.drawPicture(picture)
                bmp
            }
        }
        result.onSuccess { bitmap = it }.onFailure { error = it.message ?: "SVG 渲染失败" }
    }
    val loaded = bitmap
    when {
        loaded != null -> ZoomableBitmapPreview(loaded, displayName, modifier)
        error != null -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("SVG 无法预览：" + error + "\n可切换到文本查看源码。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        else -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(26.dp), color = p.accent, strokeWidth = 2.5.dp)
        }
    }
}

// ── PDF：Android PdfRenderer 逐页懒渲染（HUD 缩放/页码）───────────────────

private class PdfPreviewLoader(file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    val pageCount: Int = renderer.pageCount
    private val mutex = Mutex()

    suspend fun renderPage(index: Int, widthPx: Int): Bitmap? = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val page = renderer.openPage(index)
                try {
                    val w = widthPx.coerceIn(200, 2600)
                    val h = (w.toFloat() * page.height / page.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                } finally {
                    page.close()
                }
            }.getOrNull()
        }
    }

    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@Composable
internal fun PdfPreviewBody(
    file: File,
    reloadKey: Int,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val density = LocalDensity.current
    val loader = remember(file.absolutePath, file.length(), file.lastModified(), reloadKey) {
        runCatching { PdfPreviewLoader(file) }.getOrNull()
    }
    DisposableEffect(loader) { onDispose { loader?.close() } }
    if (loader == null) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("PDF 无法打开（可能已损坏或被加密）。", color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        return
    }
    if (loader.pageCount <= 0) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("PDF 没有可显示的页面。", color = p.textSecondary, fontSize = 13.sp)
        }
        return
    }
    val listState = rememberLazyListState()
    var zoom by remember(loader) { mutableFloatStateOf(1f) }
    val currentPage by remember(loader) {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, loader.pageCount) }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(p.bgSidebar)) {
        val containerPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val renderWidth = (containerPx * zoom).roundToInt().coerceIn(480, 2600)
        val displayWidth = maxWidth * zoom
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 54.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(loader.pageCount) { index ->
                val bitmap by produceState<Bitmap?>(null, loader, index, renderWidth) {
                    value = loader.renderPage(index, renderWidth)
                }
                Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    val page = bitmap
                    if (page == null) {
                        Box(Modifier.width(displayWidth).height(180.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = p.accent, strokeWidth = 2.dp)
                        }
                    } else {
                        Image(
                            bitmap = page.asImageBitmap(),
                            contentDescription = "PDF 第 " + (index + 1) + " 页",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.width(displayWidth).aspectRatio(page.width.toFloat() / page.height.coerceAtLeast(1)),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                .clip(RoundedCornerShape(20.dp)).background(p.bgBase.copy(alpha = 0.93f))
                .border(0.5.dp, p.borderL3, RoundedCornerShape(20.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("−", color = p.accent, fontSize = 16.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = (zoom - 0.25f).coerceAtLeast(0.5f)
            }.padding(horizontal = 10.dp, vertical = 6.dp))
            Text((zoom * 100f).roundToInt().toString() + "%", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 2.dp))
            Text("+", color = p.accent, fontSize = 16.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = (zoom + 0.25f).coerceAtMost(2.5f)
            }.padding(horizontal = 10.dp, vertical = 6.dp))
            Text("适应宽度", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = 1f
            }.padding(horizontal = 8.dp, vertical = 8.dp))
            Text(currentPage.toString() + " / " + loader.pageCount, color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, end = 4.dp))
        }
    }
}
