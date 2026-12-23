package com.dshhandheld.app

import android.widget.Toast

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

internal fun splitHighlightedLines(highlighted: AnnotatedString): List<AnnotatedString> {
    val text = highlighted.text
    if (text.isEmpty()) return emptyList()
    val result = ArrayList<AnnotatedString>()
    var start = 0
    while (start <= text.length) {
        val next = text.indexOf('\n', start)
        val end = if (next < 0) text.length else next
        result += highlighted.subSequence(start, end)
        if (next < 0) break
        start = next + 1
    }
    return result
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
    findQuery: String = "",
    findScrollLine: Int = -1,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val highlighted = rememberCodeHighlights(text, syntax, p.dark)
    val lines = remember(highlighted) { splitHighlightedLines(highlighted) }
    val listState = rememberLazyListState()
    LaunchedEffect(findScrollLine, lines.size) {
        if (findScrollLine in lines.indices) listState.animateScrollToItem(findScrollLine)
    }
    val digits = lines.size.toString().length.coerceAtLeast(1)
    val gutterWidth = (digits * 8 + 16).dp
    val codeStyle = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 20.sp, color = p.textPrimary)
    if (text.isEmpty()) {
        Column(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("空文件", color = p.textTertiary, fontSize = 13.sp)
            PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
        }
        return
    }
    Column(modifier.fillMaxSize()) {
        if (languageName.isNotBlank()) {
            Text(
                text = languageName,
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, end = 12.dp, bottom = 2.dp),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            if (wrap) {
                CodeLinesList(
                    lines = lines,
                    digits = digits,
                    gutterWidth = gutterWidth,
                    codeStyle = codeStyle,
                    wrap = true,
                    findQuery = findQuery,
                    state = listState,
                    eof = eof,
                    loadingMore = loadingMore,
                    moreError = moreError,
                    onLoadMore = onLoadMore,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val horizontal = rememberScrollState()
                val maxChars = lines.maxOfOrNull { it.text.length } ?: 1
                val neededWidth = (digits * 8 + 26).dp + (maxChars * 7.7f).dp
                val contentWidth = if (neededWidth > maxWidth) neededWidth else maxWidth
                Box(Modifier.fillMaxSize().horizontalScroll(horizontal)) {
                    CodeLinesList(
                        lines = lines,
                        digits = digits,
                        gutterWidth = gutterWidth,
                        codeStyle = codeStyle,
                        wrap = false,
                        findQuery = findQuery,
                        state = listState,
                        eof = eof,
                        loadingMore = loadingMore,
                        moreError = moreError,
                        onLoadMore = onLoadMore,
                        modifier = Modifier.width(contentWidth).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun CodeLinesList(
    lines: List<AnnotatedString>,
    digits: Int,
    gutterWidth: Dp,
    codeStyle: TextStyle,
    wrap: Boolean,
    findQuery: String = "",
    state: LazyListState,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val findHighlight = p.accent.copy(alpha = 0.28f)
    LazyColumn(state = state, modifier = modifier, contentPadding = PaddingValues(top = 4.dp, bottom = 10.dp)) {
        itemsIndexed(lines) { index, line ->
            val shownLine = remember(line, findQuery, findHighlight) {
                if (findQuery.isBlank()) {
                    line
                } else {
                    buildAnnotatedString {
                        append(line)
                        previewFindRanges(line.text, findQuery).forEach { range ->
                            val start = range.first.coerceIn(0, line.text.length)
                            val end = (range.last + 1).coerceIn(start, line.text.length)
                            if (end > start) addStyle(SpanStyle(background = findHighlight), start, end)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = (index + 1).toString().padStart(digits),
                    color = p.textTertiary,
                    fontFamily = DshCodeFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.width(gutterWidth).padding(end = 8.dp),
                )
                SelectionContainer(Modifier.weight(1f)) {
                    Text(shownLine, style = codeStyle, softWrap = wrap, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        item {
            PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
        }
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
    val split = remember(text) { splitFrontmatter(text) }
    val fields = remember(split?.source) { split?.source?.let(::parseFrontmatterFields) }
    val bodyText = split?.body ?: text
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (split != null && (fields == null || fields.isNotEmpty())) {
            FrontmatterBox(fields = fields, source = split.source)
        }
        when {
            bodyText.isNotBlank() -> MobileMarkdown(bodyText, imageContext = imageContext)
            split == null -> Text("空文件", color = p.textTertiary, fontSize = 13.sp)
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

/** Web 的 frontmatter 元数据盒：有效映射展示键值网格，非法/非映射回退 verbatim 源码。 */
@Composable
private fun FrontmatterBox(fields: List<FrontmatterField>?, source: String) {
    val p = LocalDshPalette.current
    val boxModifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        .clip(RoundedCornerShape(8.dp)).background(p.layer1)
        .border(0.5.dp, p.borderL2, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 10.dp)
    if (fields == null) {
        SelectionContainer {
            Box(boxModifier) {
                Text(
                    text = source,
                    color = p.textPrimary,
                    fontFamily = DshCodeFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        return
    }
    Column(boxModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        fields.forEach { field ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    text = field.key,
                    color = p.textSecondary,
                    fontFamily = DshCodeFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.widthIn(max = 120.dp).padding(end = 16.dp),
                )
                SelectionContainer(Modifier.weight(1f)) {
                    Text(
                        text = field.value,
                        color = p.textPrimary,
                        fontFamily = if (field.block) DshCodeFontFamily else null,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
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
    var sortColumn by remember(text, delimiter) { mutableStateOf<Int?>(null) }
    var sortAscending by remember(text, delimiter) { mutableStateOf(true) }
    val displayRows = remember(rows, sortColumn, sortAscending) {
        val column = sortColumn
        if (column != null) sortCsvRows(rows, column, sortAscending) else rows
    }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (rows.isEmpty() || maxCols == 0) {
            Text("空文件", color = p.textTertiary, fontSize = 13.sp)
        } else {
            Text(
                text = "点表头排序 · 长按选择单元格复制 · 左右滑动查看更多列",
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
            )
            SelectionContainer {
                Box(Modifier.horizontalScroll(horizontal)) {
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp))) {
                        displayRows.forEachIndexed { rIndex, row ->
                            val isHeader = rIndex == 0
                            Row(Modifier.background(if (isHeader) p.bgSidebar else Color.Transparent)) {
                                for (cIndex in 0 until maxCols) {
                                    val rawCell = row.getOrNull(cIndex).orEmpty()
                                    val arrow = if (isHeader && sortColumn == cIndex) {
                                        if (sortAscending) " ↑" else " ↓"
                                    } else ""
                                    val cellModifier = Modifier.width(136.dp).border(0.5.dp, p.borderL1)
                                    if (isHeader) {
                                        Box(
                                            cellModifier.clickable {
                                                if (sortColumn == cIndex) {
                                                    sortAscending = !sortAscending
                                                } else {
                                                    sortColumn = cIndex
                                                    sortAscending = true
                                                }
                                            }.padding(horizontal = 8.dp, vertical = 6.dp),
                                        ) {
                                            Text(
                                                text = rawCell + arrow,
                                                color = p.textPrimary,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 6,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    } else {
                                        Box(cellModifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                            Text(
                                                text = rawCell,
                                                color = p.textSecondary,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp,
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
            }
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

// ── HTML：Jsoup 白名单静态渲染（不执行脚本、不加载外部资源/图片；可切源码）──────────

private fun htmlSafelist(): Safelist = Safelist()
    .addTags("h1", "h2", "h3", "h4", "h5", "h6", "p", "br", "hr", "strong", "b", "em", "i", "u", "s",
        "code", "pre", "blockquote", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td", "a", "div", "span", "img",
        "section", "article", "main", "header", "footer", "nav", "aside", "figure", "figcaption", "details", "summary",
        "mark", "del", "ins", "kbd", "samp", "var", "abbr", "cite", "q", "small", "sub", "sup")
    // 链接仅允许 http/https/mailto；图片允许 http/https 与相对工作区路径（不加载 CSS/JS/iframe）。
    .addAttributes("a", "href")
    .addAttributes("img", "src", "alt")
    .addAttributes("details", "open")
    .addAttributes("ol", "start", "reversed")
    .addAttributes("li", "value")
    // style 属性保留给安全内联样式解析器（仅颜色/背景色/粗斜体/下划线/删除线/文本对齐）；不执行 CSS/JS。
    // class/id 仅用于安全样式表子集匹配（无 JS/CSS 引擎，不参与脚本或 DOM 查询逻辑）。
    .addAttributes(":all", "style", "class", "id", "hidden")
    .addProtocols("a", "href", "http", "https", "mailto")
    .addProtocols("img", "src", "http", "https")
    .preserveRelativeLinks(true)

/** Jsoup 白名单净化后的 HTML body；<style> 块先抽取并计算安全样式表子集，脚本/事件属性/外部资源标签仍被移除。 */
internal fun sanitizeHtmlPreview(html: String, viewportWidthPx: Int = 400, darkTheme: Boolean = false): Element? = runCatching {
    val css = Jsoup.parse(html).select("style").joinToString("\n") { it.data() }
    val clean = Jsoup.clean(html, htmlSafelist())
    val body = Jsoup.parseBodyFragment(clean).body()
    if (css.isNotBlank()) applyHtmlStyleSheet(body, css, viewportWidthPx, darkTheme)
    inheritHtmlStyles(body)
    body
}.getOrNull()

@Composable
internal fun HtmlPreviewBody(
    html: String,
    eof: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onLoadMore: () -> Unit,
    imageContext: MarkdownImageContext? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val uriHandler = LocalUriHandler.current
    val onOpenUrl: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }
    val viewportWidthPx = (LocalConfiguration.current.screenWidthDp - 32).coerceAtLeast(1)
    val darkTheme = p.dark
    val body = remember(html, viewportWidthPx, darkTheme) { sanitizeHtmlPreview(html, viewportWidthPx, darkTheme) }
    val bodyHidden = body?.let { it.hasAttr("hidden") || parseHtmlStyleAttribute(it.attr("style")).hidden } == true
    val vertical = rememberScrollState()
    Column(modifier.fillMaxSize().verticalScroll(vertical).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (body == null) {
            Text("HTML 解析失败。", color = p.error, fontSize = 13.sp)
        } else if (bodyHidden || (body.children().isEmpty() && body.text().isBlank())) {
            Text("空页面", color = p.textTertiary, fontSize = 13.sp)
        } else {
            HtmlBlockChildren(
                body.childNodes(),
                onOpenUrl = onOpenUrl,
                imageContext = imageContext,
                inheritedStyle = parseHtmlStyleAttribute(body.attr("style")),
            )
        }
        PreviewLoadMoreFooter(eof, loadingMore, moreError, onLoadMore)
    }
}

@Composable
private fun HtmlBlockChildren(
    nodes: List<Node>,
    onOpenUrl: (String) -> Unit,
    imageContext: MarkdownImageContext?,
    modifier: Modifier = Modifier,
    inheritedStyle: HtmlInlineStyle = HtmlInlineStyle(),
) {
    val p = LocalDshPalette.current
    val textSize = inheritedStyle.fontSizeSp ?: 14f
    val textLineHeight = htmlLineHeightSp(inheritedStyle, textSize, 1.64f)
    val textAlign = htmlAlignOf(inheritedStyle) ?: TextAlign.Start
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        nodes.forEach { node ->
            when (node) {
                is Element -> HtmlBlock(node, onOpenUrl, imageContext)
                is TextNode -> if (node.text().isNotBlank()) {
                    val normalized = node.text().trim().replace(Regex("\\s+"), " ")
                    val styled = buildAnnotatedString {
                        val pushed = pushHtmlInlineStyle(this, inheritedStyle)
                        append(normalized)
                        if (pushed) pop()
                    }
                    Text(
                        styled,
                        color = p.textPrimary,
                        fontSize = textSize.sp,
                        lineHeight = textLineHeight.sp,
                        textAlign = textAlign,
                    )
                }
            }
        }
    }
}

private fun htmlInline(
    node: Node,
    p: DshPalette,
    out: AnnotatedString.Builder,
    onOpenUrl: (String) -> Unit,
    inherited: HtmlInlineStyle = HtmlInlineStyle(),
) {
    when (node) {
        is TextNode -> out.append(node.text().replace(Regex("\\s+"), " "))
        is Element -> {
            val style = mergeHtmlInlineStyle(inherited, parseHtmlStyleAttribute(node.attr("style")))
            if (style.hidden || node.hasAttr("hidden")) return
            val pushed = pushHtmlInlineStyle(out, style)
            when (node.tagName().lowercase()) {
                "br" -> out.append("\n")
                "strong", "b" -> {
                    out.pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "em", "i" -> {
                    out.pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "code", "kbd", "samp", "var" -> {
                    out.pushStyle(SpanStyle(fontFamily = DshCodeFontFamily, background = p.inlineCodeBg)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "u", "ins" -> {
                    out.pushStyle(SpanStyle(textDecoration = TextDecoration.Underline)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "s", "del" -> {
                    out.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "mark" -> {
                    out.pushStyle(SpanStyle(background = Color(0xFFFFEB3B), color = Color(0xFF111111))); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "small" -> {
                    val baseSize = style.fontSizeSp ?: 14f
                    out.pushStyle(SpanStyle(fontSize = (baseSize * 0.85f).sp)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "sub", "sup" -> {
                    val baseSize = style.fontSizeSp ?: 14f
                    val shift = if (node.tagName().equals("sub", ignoreCase = true)) BaselineShift.Subscript else BaselineShift.Superscript
                    out.pushStyle(SpanStyle(fontSize = (baseSize * 0.75f).sp, baselineShift = shift)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "cite" -> {
                    out.pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.pop()
                }
                "q" -> {
                    out.append("“"); node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }; out.append("”")
                }
                "a" -> {
                    val href = node.attr("href").trim()
                    val linkStyle = SpanStyle(color = p.link, textDecoration = TextDecoration.Underline)
                    if (href.isNotEmpty()) {
                        val link = LinkAnnotation.Url(
                            url = href,
                            styles = TextLinkStyles(style = linkStyle),
                            linkInteractionListener = { onOpenUrl(href) },
                        )
                        out.pushLink(link)
                        node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }
                        out.pop()
                    } else {
                        out.pushStyle(linkStyle)
                        node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }
                        out.pop()
                    }
                }
                "img" -> {
                    val alt = node.attr("alt").trim()
                    if (alt.isNotEmpty()) {
                        out.pushStyle(SpanStyle(color = p.textTertiary, fontStyle = FontStyle.Italic))
                        out.append("[图片: " + alt + "]")
                        out.pop()
                    }
                }
                else -> node.childNodes().forEach { htmlInline(it, p, out, onOpenUrl, style) }
            }
            if (pushed) out.pop()
        }
    }
}

/** 把安全内联样式压入 AnnotatedString（空样式/仅对齐不压入）；调用方负责 pop。 */
private fun pushHtmlInlineStyle(out: AnnotatedString.Builder, style: HtmlInlineStyle): Boolean {
    if (!htmlInlineStyleHasSpan(style)) return false
    val decoration = when {
        style.underline && style.strikeThrough -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
        style.underline -> TextDecoration.Underline
        style.strikeThrough -> TextDecoration.LineThrough
        else -> null
    }
    out.pushStyle(
        SpanStyle(
            color = style.color?.let { Color(it) } ?: Color.Unspecified,
            background = style.background?.let { Color(it) } ?: Color.Unspecified,
            fontSize = style.fontSizeSp?.sp ?: androidx.compose.ui.unit.TextUnit.Unspecified,
            fontWeight = if (style.bold) FontWeight.Bold else null,
            fontStyle = if (style.italic) FontStyle.Italic else null,
            fontFamily = if (style.monospace) DshCodeFontFamily else null,
            letterSpacing = style.letterSpacingSp?.sp ?: androidx.compose.ui.unit.TextUnit.Unspecified,
            textDecoration = decoration,
        ),
    )
    return true
}

private fun htmlAlignOf(style: HtmlInlineStyle): TextAlign? = when (style.align) {
    "center" -> TextAlign.Center
    "right" -> TextAlign.End
    "left" -> TextAlign.Start
    else -> null
}

private fun htmlTextAlign(el: Element): TextAlign? {
    htmlAlignOf(parseHtmlStyleAttribute(el.attr("style")))?.let { return it }
    return when (htmlLegacyAlignAttribute(el.attr("align"))) {
        "center" -> TextAlign.Center
        "right" -> TextAlign.End
        "left" -> TextAlign.Start
        else -> null
    }
}

private fun htmlLineHeightSp(style: HtmlInlineStyle, fontSizeSp: Float, defaultScale: Float): Float =
    style.lineHeightSp ?: style.lineHeightMultiplier?.let { fontSizeSp * it } ?: (fontSizeSp * defaultScale)

private fun htmlInlineAnnotated(el: Element, p: DshPalette, onOpenUrl: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        val style = parseHtmlStyleAttribute(el.attr("style"))
        val pushed = pushHtmlInlineStyle(this, style)
        el.childNodes().forEach { node -> htmlInline(node, p, this, onOpenUrl, style) }
        if (pushed) pop()
    }

@Composable
private fun HtmlBlock(el: Element, onOpenUrl: (String) -> Unit, imageContext: MarkdownImageContext?) {
    val p = LocalDshPalette.current
    if (el.hasAttr("hidden") || parseHtmlStyleAttribute(el.attr("style")).hidden) return
    when (el.tagName().lowercase()) {
        "h1" -> HtmlHeadingBlock(el, 22.sp, 30.sp, p, onOpenUrl, imageContext)
        "h2" -> HtmlHeadingBlock(el, 20.sp, 28.sp, p, onOpenUrl, imageContext)
        "h3" -> HtmlHeadingBlock(el, 18.sp, 26.sp, p, onOpenUrl, imageContext)
        "h4" -> HtmlHeadingBlock(el, 15.sp, 23.sp, p, onOpenUrl, imageContext)
        "h5" -> HtmlHeadingBlock(el, 14.sp, 22.sp, p, onOpenUrl, imageContext)
        "h6" -> HtmlHeadingBlock(el, 13.sp, 20.sp, p, onOpenUrl, imageContext)
        "p" -> {
            val images = el.select("img")
            val paragraphStyle = parseHtmlStyleAttribute(el.attr("style"))
            val paragraphAlign = htmlAlignOf(paragraphStyle) ?: TextAlign.Start
            val paragraphSize = paragraphStyle.fontSizeSp ?: 14f
            val paragraphLineHeight = htmlLineHeightSp(paragraphStyle, paragraphSize, 1.64f)
            if (images.isNotEmpty()) {
                val withoutImages = el.clone().also { clone -> clone.select("img").remove() }
                val hasText = withoutImages.text().isNotBlank()
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hasText) {
                        Text(
                            htmlInlineAnnotated(withoutImages, p, onOpenUrl),
                            color = p.textPrimary,
                            fontSize = paragraphSize.sp,
                            lineHeight = paragraphLineHeight.sp,
                            textAlign = paragraphAlign,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    images.forEach { image ->
                        HtmlBlockImage(image, imageContext, linkUrl = htmlAnchorHref(image), onOpenUrl = onOpenUrl)
                    }
                }
            } else {
                Text(
                    htmlInlineAnnotated(el, p, onOpenUrl),
                    color = p.textPrimary,
                    fontSize = paragraphSize.sp,
                    lineHeight = paragraphLineHeight.sp,
                    textAlign = paragraphAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        "pre" -> {
            val style = parseHtmlStyleAttribute(el.attr("style"))
            val bg = style.background?.let { Color(it) } ?: p.codeBg
            val textColor = style.color?.let { Color(it) } ?: p.textPrimary
            val border = htmlBlockBorder(style)
            val hasBorder = border.top() > 0f || border.right() > 0f || border.bottom() > 0f || border.left() > 0f
            val borderModifier = when {
                !hasBorder -> Modifier
                border.isUniform() && border.uniformStyle() == "solid" -> Modifier.border(border.top().dp, border.uniformColor()?.let { Color(it) } ?: p.borderL1, RoundedCornerShape(10.dp))
                else -> Modifier.drawHtmlBlockBorder(border, p.borderL1)
            }
            SelectionContainer {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).then(borderModifier).padding(
                        start = (style.paddingLeftDp ?: 12f).dp,
                        end = (style.paddingRightDp ?: 12f).dp,
                        top = (style.paddingTopDp ?: 10f).dp,
                        bottom = (style.paddingBottomDp ?: 10f).dp,
                    ),
                ) {
                    Text(el.wholeText(), color = textColor, fontFamily = DshCodeFontFamily, fontSize = 12.5.sp, lineHeight = 19.sp)
                }
            }
        }
        "blockquote" -> {
            val style = parseHtmlStyleAttribute(el.attr("style"))
            val bar = htmlQuoteBar(style)
            HtmlBlockStyledBox(style, skipBorderLeft = true) {
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    if (bar.visible) {
                        val barColor = bar.colorArgb?.let { Color(it) } ?: p.borderL3
                        if (bar.lineStyle == "solid") {
                            Box(Modifier.width(bar.widthDp.dp).fillMaxHeight().background(barColor))
                        } else {
                            Canvas(Modifier.width(bar.widthDp.dp).fillMaxHeight()) {
                                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                                val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
                                drawLine(
                                    color = barColor,
                                    start = Offset(size.width / 2f, 0f),
                                    end = Offset(size.width / 2f, size.height),
                                    strokeWidth = size.width.coerceAtLeast(1f),
                                    cap = if (bar.lineStyle == "dotted") StrokeCap.Round else StrokeCap.Butt,
                                    pathEffect = if (bar.lineStyle == "dashed") dash else if (bar.lineStyle == "dotted") dots else null,
                                )
                            }
                        }
                    }
                    Box(Modifier.padding(start = 10.dp).weight(1f)) { HtmlBlockChildren(el.childNodes(), onOpenUrl, imageContext, inheritedStyle = style) }
                }
            }
        }
        "ul", "ol" -> {
            val listStyle = parseHtmlStyleAttribute(el.attr("style"))
            HtmlBlockStyledBox(listStyle) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val ordered = el.tagName().equals("ol", ignoreCase = true)
                    val listBulletType = listStyle.listStyleType
            val reversed = ordered && el.hasAttr("reversed")
            val visibleCount = el.children().count { !it.hasAttr("hidden") && !parseHtmlStyleAttribute(it.attr("style")).hidden }
            var listNumber = when {
                !ordered -> 1
                el.hasAttr("start") -> htmlOrderedListStart(el.attr("start"))
                reversed -> maxOf(1, visibleCount)
                else -> 1
            }
            el.children().forEach { li ->
                val liStyle = parseHtmlStyleAttribute(li.attr("style"))
                if (li.hasAttr("hidden") || liStyle.hidden) return@forEach
                val images = li.select("img")
                val withoutImages = if (images.isNotEmpty()) li.clone().also { clone -> clone.select("img").remove() } else li
                val marker = if (ordered) {
                    htmlOrderedListValue(li.attr("value"))?.let { listNumber = it }
                    val shown = listNumber
                    listNumber = if (reversed) maxOf(-1_000_000, listNumber - 1) else minOf(1_000_000, listNumber + 1)
                    shown.toString() + "."
                } else {
                    htmlListBullet(liStyle.listStyleType ?: listBulletType)
                }
                HtmlBlockStyledBox(liStyle) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            text = marker,
                            color = p.textTertiary,
                            fontSize = 14.sp,
                            lineHeight = 23.sp,
                            modifier = Modifier.width(22.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (withoutImages.text().isNotBlank()) {
                                Text(htmlInlineAnnotated(withoutImages, p, onOpenUrl), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth())
                            }
                            images.forEach { image ->
                                HtmlBlockImage(image, imageContext, linkUrl = htmlAnchorHref(image), onOpenUrl = onOpenUrl)
                            }
                        }
                    }
                }
            }
                }
            }
        }
        "table" -> HtmlTable(el, onOpenUrl, imageContext)
        "details" -> HtmlDetailsBlock(el, onOpenUrl, imageContext)
        "summary" -> Text(
            htmlInlineAnnotated(el, p, onOpenUrl),
            color = p.textPrimary,
            fontSize = 14.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth(),
        )
        "hr" -> {
            val style = parseHtmlStyleAttribute(el.attr("style"))
            val line = htmlHrLine(style)
            if (line.visible) {
                val color = line.colorArgb?.let { Color(it) } ?: p.borderL2
                if (line.lineStyle == "solid") {
                    Box(Modifier.fillMaxWidth().height(line.widthDp.dp).background(color))
                } else {
                    Canvas(Modifier.fillMaxWidth().height(line.widthDp.dp)) {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                        val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
                        drawLine(
                            color = color,
                            start = Offset(0f, size.height / 2f),
                            end = Offset(size.width, size.height / 2f),
                            strokeWidth = size.height.coerceAtLeast(1f),
                            cap = if (line.lineStyle == "dotted") StrokeCap.Round else StrokeCap.Butt,
                            pathEffect = if (line.lineStyle == "dashed") dash else if (line.lineStyle == "dotted") dots else null,
                        )
                    }
                }
            }
        }
        "div", "section", "article", "main", "header", "footer", "nav", "aside", "figure", "figcaption" -> {
            val style = parseHtmlStyleAttribute(el.attr("style"))
            HtmlBlockStyledBox(style) {
                HtmlBlockChildren(el.childNodes(), onOpenUrl, imageContext, inheritedStyle = style)
            }
        }
        "img" -> HtmlBlockImage(el, imageContext, linkUrl = htmlAnchorHref(el), onOpenUrl = onOpenUrl)
        "a", "span", "strong", "b", "em", "i", "u", "s", "code", "del", "ins", "mark", "kbd", "samp", "var", "abbr", "cite", "q", "small", "sub", "sup" ->
            Text(buildAnnotatedString { htmlInline(el, p, this, onOpenUrl) }, color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth())
        else -> if (el.children().isEmpty()) {
            Text(htmlInlineAnnotated(el, p, onOpenUrl), color = p.textPrimary, fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth())
        } else {
            HtmlBlockChildren(el.childNodes(), onOpenUrl, imageContext, inheritedStyle = parseHtmlStyleAttribute(el.attr("style")))
        }
    }
}

@Composable
private fun HtmlDetailsBlock(el: Element, onOpenUrl: (String) -> Unit, imageContext: MarkdownImageContext?) {
    val p = LocalDshPalette.current
    val summary = el.children().firstOrNull {
        it.tagName().equals("summary", ignoreCase = true) && !it.hasAttr("hidden") && !parseHtmlStyleAttribute(it.attr("style")).hidden
    }
    val bodyNodes = el.childNodes().filter { node ->
        !(node is Element && node.tagName().equals("summary", ignoreCase = true))
    }
    var expanded by remember(el.outerHtml()) { mutableStateOf(el.hasAttr("open")) }
    val blockStyle = parseHtmlStyleAttribute(el.attr("style"))
    val detailsBg = blockStyle.background?.let { Color(it) }
    val detailsShape = RoundedCornerShape(10.dp)
    val detailsBorder = htmlBlockBorder(blockStyle)
    val hasDetailsBorder = detailsBorder.top() > 0f || detailsBorder.right() > 0f || detailsBorder.bottom() > 0f || detailsBorder.left() > 0f
    val detailsBorderModifier = when {
        !hasDetailsBorder -> Modifier.border(0.5.dp, p.borderL2, detailsShape)
        detailsBorder.isUniform() && detailsBorder.uniformStyle() == "solid" ->
            Modifier.border(detailsBorder.top().dp, detailsBorder.uniformColor()?.let { Color(it) } ?: p.borderL1, detailsShape)
        else -> Modifier.drawHtmlBlockBorder(detailsBorder, p.borderL1)
    }
    Column(
        Modifier.fillMaxWidth().clip(detailsShape)
            .then(if (detailsBg != null) Modifier.background(detailsBg, detailsShape) else Modifier)
            .then(detailsBorderModifier)
            .padding(
                start = (blockStyle.paddingLeftDp ?: 10f).dp,
                end = (blockStyle.paddingRightDp ?: 10f).dp,
                top = (blockStyle.paddingTopDp ?: 6f).dp,
                bottom = (blockStyle.paddingBottomDp ?: 6f).dp,
            ),
    ) {
        if (summary != null) {
            val summaryStyle = parseHtmlStyleAttribute(summary.attr("style"))
            HtmlBlockStyledBox(summaryStyle) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable { expanded = !expanded }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (expanded) "▾" else "▸", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.width(16.dp))
                    Text(
                        htmlInlineAnnotated(summary, p, onOpenUrl),
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (expanded) {
                Box(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                    HtmlBlockChildren(bodyNodes, onOpenUrl, imageContext, inheritedStyle = blockStyle)
                }
            }
        } else {
            HtmlBlockChildren(bodyNodes, onOpenUrl, imageContext, inheritedStyle = blockStyle)
        }
    }
}

/** 图片外层若为允许的 <a href>，点击优先打开链接（与 HTML 原语义一致），否则打开 lightbox。 */
private fun htmlAnchorHref(img: Element): String? {
    var parent = img.parent()
    while (parent != null) {
        val tag = parent.tagName().lowercase()
        if (tag == "a") {
            val href = parent.attr("href").trim()
            return href.takeIf { it.isNotEmpty() }
        }
        if (tag == "p" || tag == "div" || tag == "section" || tag == "article" || tag == "body") break
        parent = parent.parent()
    }
    return null
}

@Composable
private fun HtmlBlockImage(
    el: Element,
    imageContext: MarkdownImageContext?,
    linkUrl: String? = null,
    onOpenUrl: (String) -> Unit = {},
) {
    val p = LocalDshPalette.current
    val src = el.attr("src").trim()
    val alt = el.attr("alt").trim()
    if (src.isEmpty() || imageContext == null) {
        Text(
            text = "[图片" + (if (alt.isNotEmpty()) ": " + alt else "") + "]",
            color = p.textTertiary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            fontStyle = FontStyle.Italic,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        )
        return
    }
    val ctx = imageContext
    val source = remember(src, ctx.cwd, ctx.home) { markdownImageSource(src, ctx.cwd, ctx.home) }
    var bitmap by remember(source, ctx.sessionId) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(source, ctx.sessionId) { mutableStateOf(false) }
    var reloadKey by remember(source, ctx.sessionId) { mutableStateOf(0) }
    LaunchedEffect(source, ctx.sessionId, ctx.activity, reloadKey) {
        val activity = ctx.activity
        failed = false
        if (activity == null || markdownImageUnsupported(source)) {
            failed = true
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            runCatching { activity.loadMarkdownImage(ctx.sessionId, source) }.getOrNull()
        }
        if (loaded != null) {
            bitmap = loaded.asImageBitmap()
            failed = false
        } else {
            failed = true
        }
    }
    val loaded = bitmap
    when {
        loaded != null -> {
            val aspect = loaded.width.coerceAtLeast(1).toFloat() / loaded.height.coerceAtLeast(1).toFloat()
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                val maxHeight = 360.dp
                val rawHeight = (maxWidth.value / aspect).dp
                val shownHeight = if (rawHeight > maxHeight) maxHeight else rawHeight
                val shownWidth = if (rawHeight > maxHeight) (maxHeight.value * aspect).dp else maxWidth
                Box(
                    modifier = Modifier.width(shownWidth).height(shownHeight).clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (linkUrl != null) onOpenUrl(linkUrl) else ctx.onOpenImage(loaded, alt.ifBlank { "图片" })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = loaded,
                        contentDescription = alt.ifBlank { "图片" },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        failed -> Text(
            text = "[图片无法预览" + (if (alt.isNotEmpty()) " · " + alt else "") + "] · 点击重试",
            color = p.textTertiary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            fontStyle = FontStyle.Italic,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { reloadKey++ },
        )
        else -> Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = p.accent, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun HtmlHeadingBlock(
    el: Element,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    p: DshPalette,
    onOpenUrl: (String) -> Unit,
    imageContext: MarkdownImageContext?,
) {
    val images = el.select("img")
    val withoutImages = if (images.isNotEmpty()) el.clone().also { clone -> clone.select("img").remove() } else el
    val text = withoutImages.text()
    val styled = htmlInlineAnnotated(withoutImages, p, onOpenUrl)
    val align = htmlTextAlign(el) ?: TextAlign.Start
    val blockStyle = parseHtmlStyleAttribute(el.attr("style"))
    val blockFontSize = blockStyle.fontSizeSp
    val headingSizeValue = blockFontSize ?: fontSize.value
    val defaultHeadingLine = if (blockFontSize != null) blockFontSize * 1.35f else lineHeight.value
    val headingLineValue = blockStyle.lineHeightSp ?: blockStyle.lineHeightMultiplier?.let { headingSizeValue * it } ?: defaultHeadingLine
    val headingSize = headingSizeValue.sp
    val headingLineHeight = headingLineValue.sp
    if (images.isEmpty()) {
        HtmlHeading(styled, headingSize, headingLineHeight, p, align)
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (text.isNotBlank()) HtmlHeading(styled, headingSize, headingLineHeight, p, align)
            images.forEach { image ->
                HtmlBlockImage(image, imageContext, linkUrl = htmlAnchorHref(image), onOpenUrl = onOpenUrl)
            }
        }
    }
}

@Composable
private fun HtmlHeading(
    text: AnnotatedString,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    p: DshPalette,
    align: TextAlign,
) {
    Text(text, color = p.textPrimary, fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Bold, textAlign = align, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun HtmlTableCellBody(
    cell: Element?,
    header: Boolean,
    onOpenUrl: (String) -> Unit,
    imageContext: MarkdownImageContext?,
    fallbackAlign: TextAlign? = null,
) {
    if (cell == null || cell.hasAttr("hidden") || parseHtmlStyleAttribute(cell.attr("style")).hidden) return
    val p = LocalDshPalette.current
    val images = cell.select("img")
    val cellAlign = htmlTextAlign(cell) ?: fallbackAlign ?: TextAlign.Start
    if (images.isEmpty()) {
        Text(
            text = htmlInlineAnnotated(cell, p, onOpenUrl),
            color = if (header) p.textPrimary else p.textSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = cellAlign,
        )
    } else {
        val withoutImages = cell.clone().also { clone -> clone.select("img").remove() }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (withoutImages.text().isNotBlank()) {
                Text(
                    text = htmlInlineAnnotated(withoutImages, p, onOpenUrl),
                    color = if (header) p.textPrimary else p.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = cellAlign,
                )
            }
            images.forEach { image ->
                HtmlBlockImage(image, imageContext, linkUrl = htmlAnchorHref(image), onOpenUrl = onOpenUrl)
            }
        }
    }
}

/** HTML 块容器的安全盒样式：将 inline/CSS 级联后的 background 与 padding 真正铺满块区域（未设置时零开销直通）。 */
@Composable
private fun HtmlBlockStyledBox(style: HtmlInlineStyle, skipBorderLeft: Boolean = false, content: @Composable () -> Unit) {
    val p = LocalDshPalette.current
    val bg = style.background?.let { Color(it) }
    val top = style.paddingTopDp ?: 0f
    val right = style.paddingRightDp ?: 0f
    val bottom = style.paddingBottomDp ?: 0f
    val left = style.paddingLeftDp ?: 0f
    val border = htmlBlockBorder(style)
    val hasBorder = border.top() > 0f || border.right() > 0f || border.bottom() > 0f || (border.left() > 0f && !skipBorderLeft)
    if (bg == null && !hasBorder && top == 0f && right == 0f && bottom == 0f && left == 0f) {
        content()
        return
    }
    val borderModifier = when {
        !hasBorder -> Modifier
        skipBorderLeft -> Modifier.drawHtmlBlockBorder(border, p.borderL1, skipLeft = true)
        border.isUniform() && border.uniformStyle() == "solid" -> {
            Modifier.border(border.top().dp, border.uniformColor()?.let { Color(it) } ?: p.borderL1)
        }
        else -> Modifier.drawHtmlBlockBorder(border, p.borderL1)
    }
    Box(
        Modifier.fillMaxWidth()
            .then(if (bg != null) Modifier.background(bg) else Modifier)
            .then(borderModifier)
            .padding(top.dp, right.dp, bottom.dp, left.dp),
    ) { content() }
}

private fun Modifier.drawHtmlBlockBorder(border: HtmlTableCellBorder, fallback: Color, skipLeft: Boolean = false): Modifier = drawBehind {
    val topColor = border.topColor()?.let { Color(it) } ?: fallback
    val rightColor = border.rightColor()?.let { Color(it) } ?: fallback
    val bottomColor = border.bottomColor()?.let { Color(it) } ?: fallback
    val leftColor = border.leftColor()?.let { Color(it) } ?: fallback
    val topPx = border.top().dp.toPx()
    val rightPx = border.right().dp.toPx()
    val bottomPx = border.bottom().dp.toPx()
    val leftPx = border.left().dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
    val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
    fun stroke(styleName: String, color: Color, start: Offset, end: Offset, width: Float) {
        if (width <= 0f || styleName == "none") return
        drawLine(
            color = color,
            start = start,
            end = end,
            strokeWidth = width,
            cap = if (styleName == "dotted") StrokeCap.Round else StrokeCap.Butt,
            pathEffect = if (styleName == "dashed") dash else if (styleName == "dotted") dots else null,
        )
    }
    if (topPx > 0f) stroke(border.topStyle(), topColor, Offset(0f, topPx / 2f), Offset(size.width, topPx / 2f), topPx)
    if (rightPx > 0f) stroke(border.rightStyle(), rightColor, Offset(size.width - rightPx / 2f, 0f), Offset(size.width - rightPx / 2f, size.height), rightPx)
    if (bottomPx > 0f) stroke(border.bottomStyle(), bottomColor, Offset(0f, size.height - bottomPx / 2f), Offset(size.width, size.height - bottomPx / 2f), bottomPx)
    if (leftPx > 0f && !skipLeft) stroke(border.leftStyle(), leftColor, Offset(leftPx / 2f, 0f), Offset(leftPx / 2f, size.height), leftPx)
}

@Composable
private fun HtmlTable(el: Element, onOpenUrl: (String) -> Unit, imageContext: MarkdownImageContext?) {
    val p = LocalDshPalette.current
    val density = LocalDensity.current
    val caption = el.children().firstOrNull { it.tagName().equals("caption", ignoreCase = true) }
        ?.takeIf { !it.hasAttr("hidden") && !parseHtmlStyleAttribute(it.attr("style")).hidden }
    val rows = el.select("tr").filterNot { it.hasAttr("hidden") || parseHtmlStyleAttribute(it.attr("style")).hidden }
    if (rows.isEmpty()) return
    val specs = rows.map { tr ->
        tr.children().map { cell ->
            HtmlTableCellSpan(colSpan = htmlTableSpan(cell.attr("colspan")), rowSpan = htmlTableSpan(cell.attr("rowspan")))
        }
    }
    val layout = layoutHtmlTable(specs)
    if (layout.colCount == 0) return
    val headerRows = remember(rows) {
        rows.map { tr -> tr.children().any { it.tagName().equals("th", ignoreCase = true) } }
    }
    val verticalAligns = remember(rows, layout) {
        layout.placements.map { place ->
            val tr = rows.getOrNull(place.row)
            val cell = tr?.children()?.getOrNull(place.cellIndex)
            htmlTableVerticalAlign(cell?.attr("valign"), tr?.attr("valign"), cell?.attr("style"), tr?.attr("style"))
        }
    }
    val cellBackgrounds = remember(rows, layout) {
        layout.placements.map { place ->
            val tr = rows.getOrNull(place.row)
            val cell = tr?.children()?.getOrNull(place.cellIndex)
            htmlTableCellBackground(
                styleRaw = cell?.attr("style"),
                cellBgcolorRaw = cell?.attr("bgcolor"),
                rowBgcolorRaw = tr?.attr("bgcolor"),
                header = headerRows.getOrElse(place.row) { false },
                rowStyleRaw = tr?.attr("style"),
            )
        }
    }
    val cellPaddings = remember(rows, layout) {
        layout.placements.map { place ->
            val tr = rows.getOrNull(place.row)
            val cell = tr?.children()?.getOrNull(place.cellIndex)
            htmlTableCellPadding(cell?.attr("style"))
        }
    }
    val cellBorders = remember(rows, layout) {
        layout.placements.map { place ->
            val tr = rows.getOrNull(place.row)
            val cell = tr?.children()?.getOrNull(place.cellIndex)
            htmlTableCellBorder(cell?.attr("style"))
        }
    }
    val horizontal = rememberScrollState()
    val captionAtBottom = caption != null && caption.text().isNotBlank() && htmlCaptionAtBottom(caption.attr("style"))
    Column(Modifier.fillMaxWidth()) {
        if (caption != null && caption.text().isNotBlank() && !captionAtBottom) {
            HtmlTableCaptionBlock(caption = caption, atBottom = false, onOpenUrl = onOpenUrl)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tableWidthDp = htmlTableWidthDp(layout.colCount, maxWidth.value)
            Box(Modifier.fillMaxWidth().horizontalScroll(horizontal)) {
                Box(
                    Modifier.width(tableWidthDp.dp).clip(RoundedCornerShape(10.dp))
                        .border(0.5.dp, p.borderL2, RoundedCornerShape(10.dp)),
                ) {
                // 自定义 Layout：按布局 placement 绝对定位单元格，并将 rowspan 单元格实测高度分摊到所跨逻辑行，
                // 使跨行单元格的边框/背景/内容真正贯穿多行（对齐浏览器 rowspan 拉伸语义）。
                Layout(
                    modifier = Modifier.fillMaxWidth(),
                    content = {
                        // 前一半子项是每格背景/边框（span 尺寸，最终高度算出后测量并铺在底层）；
                        // 后一半是单元格内容（自然高度，先测量用于推导行高，再叠在背景之上）。
                        layout.placements.forEachIndexed { idx, _ ->
                            val background = cellBackgrounds.getOrElse(idx) { HtmlTableCellBackground() }
                            val color = background.argb?.let { Color(it) }
                                ?: if (background.headerTint) p.bgSidebar else Color.Transparent
                            val border = cellBorders.getOrElse(idx) { HtmlTableCellBorder() }
                            val borderModifier = if (border.isUniform() && border.uniformStyle() == "solid") {
                                val borderColor = border.uniformColor()?.let { Color(it) } ?: p.borderL1
                                if (border.widthDp > 0f) Modifier.border(border.widthDp.dp, borderColor) else Modifier
                            } else Modifier.drawBehind {
                                val fallback = p.borderL1
                                val topColor = border.topColor()?.let { Color(it) } ?: fallback
                                val rightColor = border.rightColor()?.let { Color(it) } ?: fallback
                                val bottomColor = border.bottomColor()?.let { Color(it) } ?: fallback
                                val leftColor = border.leftColor()?.let { Color(it) } ?: fallback
                                val top = border.top().dp.toPx()
                                val right = border.right().dp.toPx()
                                val bottom = border.bottom().dp.toPx()
                                val left = border.left().dp.toPx()
                                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                                val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
                                fun stroke(style: String, color: Color, start: Offset, end: Offset, width: Float) {
                                    if (width <= 0f || style == "none") return
                                    val effect = when (style) {
                                        "dashed" -> dash
                                        "dotted" -> dots
                                        else -> null
                                    }
                                    drawLine(
                                        color = color,
                                        start = start,
                                        end = end,
                                        strokeWidth = width,
                                        cap = if (style == "dotted") StrokeCap.Round else StrokeCap.Butt,
                                        pathEffect = effect,
                                    )
                                }
                                stroke(border.topStyle(), topColor, Offset(0f, top / 2f), Offset(size.width, top / 2f), top)
                                stroke(border.bottomStyle(), bottomColor, Offset(0f, size.height - bottom / 2f), Offset(size.width, size.height - bottom / 2f), bottom)
                                stroke(border.leftStyle(), leftColor, Offset(left / 2f, 0f), Offset(left / 2f, size.height), left)
                                stroke(border.rightStyle(), rightColor, Offset(size.width - right / 2f, 0f), Offset(size.width - right / 2f, size.height), right)
                            }
                            Box(Modifier.background(color).then(borderModifier))
                        }
                        layout.placements.forEachIndexed { idx, place ->
                            val header = headerRows.getOrElse(place.row) { false }
                            val padding = cellPaddings.getOrElse(idx) { HtmlTableCellPadding() }
                            Box(
                                Modifier.padding(
                                    start = padding.leftDp.dp,
                                    top = padding.topDp.dp,
                                    end = padding.rightDp.dp,
                                    bottom = padding.bottomDp.dp,
                                ),
                            ) {
                                val row = rows.getOrNull(place.row)
                                HtmlTableCellBody(
                                    cell = row?.children()?.getOrNull(place.cellIndex),
                                    header = header,
                                    onOpenUrl = onOpenUrl,
                                    imageContext = imageContext,
                                    fallbackAlign = row?.let { htmlTextAlign(it) } ?: if (header) TextAlign.Center else null,
                                )
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val cellWidth = with(density) { (tableWidthDp / layout.colCount.coerceAtLeast(1)).dp.toPx() }
                    val totalWidth = (cellWidth * layout.colCount).roundToInt()
                    val width = if (constraints.hasBoundedWidth) {
                        totalWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
                    } else {
                        totalWidth
                    }
                    val cellCount = layout.placements.size
                    val naturalMeasure = layout.placements.mapIndexed { idx, place ->
                        val w = (cellWidth * place.colSpan).roundToInt()
                        measurables[cellCount + idx].measure(
                            Constraints(minWidth = w, maxWidth = w, minHeight = 0, maxHeight = Constraints.Infinity),
                        )
                    }
                    val naturalHeights = layout.placements.mapIndexed { idx, place -> place to naturalMeasure[idx].height }.toMap()
                    val rowHeights = htmlTableRowHeights(rows.size, layout.placements, naturalHeights)
                    val yOffsets = IntArray(rows.size + 1)
                    for (row in 0 until rows.size) yOffsets[row + 1] = yOffsets[row] + rowHeights[row]
                    val backgroundMeasure = layout.placements.mapIndexed { idx, place ->
                        val w = (cellWidth * place.colSpan).roundToInt()
                        val h = htmlTableSpanHeight(rowHeights, place.row, place.rowSpan)
                            .coerceAtLeast(naturalMeasure[idx].height)
                        measurables[idx].measure(
                            Constraints(minWidth = w, maxWidth = w, minHeight = h, maxHeight = h),
                        )
                    }
                    val contentHeight = maxOf(
                        yOffsets[rows.size],
                        layout.placements.indices.maxOfOrNull { idx ->
                            yOffsets[layout.placements[idx].row] + backgroundMeasure[idx].height
                        } ?: yOffsets[rows.size],
                        layout.placements.indices.maxOfOrNull { idx ->
                            yOffsets[layout.placements[idx].row] + naturalMeasure[idx].height
                        } ?: yOffsets[rows.size],
                    )
                    layout(width, contentHeight) {
                        layout.placements.forEachIndexed { idx, place ->
                            val x = (cellWidth * place.col).roundToInt()
                            val y = yOffsets[place.row]
                            backgroundMeasure[idx].place(x, y)
                        }
                        layout.placements.forEachIndexed { idx, place ->
                            val x = (cellWidth * place.col).roundToInt()
                            val spanHeight = backgroundMeasure[idx].height
                            val naturalHeight = naturalMeasure[idx].height
                            val alignOffset = when (verticalAligns.getOrElse(idx) { HtmlVerticalAlign.Top }) {
                                HtmlVerticalAlign.Top -> 0
                                HtmlVerticalAlign.Middle -> (spanHeight - naturalHeight) / 2
                                HtmlVerticalAlign.Bottom -> spanHeight - naturalHeight
                            }.coerceAtLeast(0)
                            naturalMeasure[idx].place(x, yOffsets[place.row] + alignOffset)
                        }
                    }
                }
            }
            }
        }
        if (caption != null && caption.text().isNotBlank() && captionAtBottom) {
            HtmlTableCaptionBlock(caption = caption, atBottom = true, onOpenUrl = onOpenUrl)
        }
    }
}

@Composable
private fun HtmlTableCaptionBlock(caption: Element, atBottom: Boolean, onOpenUrl: (String) -> Unit) {
    val p = LocalDshPalette.current
    val captionStyle = parseHtmlStyleAttribute(caption.attr("style"))
    val captionAlign = when (htmlCaptionAlign(caption.attr("style"), caption.attr("align"))) {
        HtmlCaptionAlign.Start -> androidx.compose.ui.text.style.TextAlign.Start
        HtmlCaptionAlign.Center -> androidx.compose.ui.text.style.TextAlign.Center
        HtmlCaptionAlign.End -> androidx.compose.ui.text.style.TextAlign.End
    }
    val captionBg = captionStyle.background?.let { Color(it) }
    Box(
        Modifier.fillMaxWidth()
            .then(if (captionBg != null) Modifier.background(captionBg) else Modifier)
            .padding(
                start = (captionStyle.paddingLeftDp ?: 2f).dp,
                end = (captionStyle.paddingRightDp ?: 2f).dp,
                top = (captionStyle.paddingTopDp ?: if (atBottom) 6f else 0f).dp,
                bottom = (captionStyle.paddingBottomDp ?: if (atBottom) 0f else 6f).dp,
            ),
    ) {
        Text(
            text = htmlInlineAnnotated(caption, p, onOpenUrl),
            color = p.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = captionAlign,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ── 图片 / SVG：捏合缩放、旋转、双击、适应宽度/100%、百分比 HUD ───────────

/** 图片预览 HUD 的像素尺寸标签（宽 × 高，非正数按 1 处理）。 */
internal fun formatImageResolution(width: Int, height: Int): String =
    width.coerceAtLeast(1).toString() + " × " + height.coerceAtLeast(1)

/** 顺时针旋转 90° 并归一化到 0..359。 */
internal fun nextImageRotation(current: Int): Int = (((current % 360) + 360) % 360 + 90) % 360

/**
 * 图片预览在当前旋转下的缩放基准：
 * fit = 旋转后图片适应视口所需的像素/源像素比例；baseScale = fit / 原始（未旋转）Fit 比例，
 * 用于把按原始比例绘制的 Image 旋转并放大到旋转后的适应尺寸。
 */
internal data class ImagePreviewFit(val fit: Float, val baseScale: Float)

internal fun imagePreviewFit(
    viewportW: Float,
    viewportH: Float,
    imageW: Float,
    imageH: Float,
    rotation: Int,
): ImagePreviewFit {
    val safeViewportW = viewportW.coerceAtLeast(1f)
    val safeViewportH = viewportH.coerceAtLeast(1f)
    val safeW = imageW.coerceAtLeast(1f)
    val safeH = imageH.coerceAtLeast(1f)
    val normalized = ((rotation % 360) + 360) % 360
    val swapped = normalized == 90 || normalized == 270
    val effectiveW = if (swapped) safeH else safeW
    val effectiveH = if (swapped) safeW else safeH
    val fit = minOf(safeViewportW / effectiveW, safeViewportH / effectiveH).takeIf { it.isFinite() && it > 0f } ?: 1f
    val originalFit = minOf(safeViewportW / safeW, safeViewportH / safeH).takeIf { it.isFinite() && it > 0f } ?: 1f
    return ImagePreviewFit(fit = fit, baseScale = fit / originalFit)
}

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
        var rotation by remember(bitmap) { mutableIntStateOf(0) }
        val metricsFit = remember(bitmap, wPx, hPx, rotation) { imagePreviewFit(wPx, hPx, imgW, imgH, rotation) }
        val fit = metricsFit.fit
        val effectiveW = if (rotation % 180 == 0) imgW else imgH
        val widthFitZoom = (wPx / (effectiveW * fit)).coerceIn(0.1f, 20f)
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
                    val layerScale = zoom * metricsFit.baseScale
                    scaleX = layerScale
                    scaleY = layerScale
                    rotationZ = rotation.toFloat()
                    translationX = offset.x
                    translationY = offset.y
                },
            )
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            fun shortToast(message: String) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            fun preparePng(onReady: (java.io.File) -> Unit) {
                scope.launch {
                    val file = withContext(Dispatchers.IO) {
                        NativeFileStore.writeImageToSharedCache(context, bitmap, contentDescription.ifBlank { "image" })
                    }
                    if (file == null) shortToast("无法准备图片文件") else onReady(file)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                    .clip(RoundedCornerShape(20.dp)).background(p.bgBase.copy(alpha = 0.93f))
                    .border(0.5.dp, p.borderL3, RoundedCornerShape(20.dp))
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatImageResolution(bitmap.width, bitmap.height), color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                Text(percent.toString() + "%", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
                Text("适应宽度", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    zoom = widthFitZoom
                    offset = Offset.Zero
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("100%", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    zoom = naturalZoom
                    offset = Offset.Zero
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("旋转", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    rotation = nextImageRotation(rotation)
                    offset = Offset.Zero
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("复制", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    preparePng { file ->
                        val ok = NativeFileStore.copyImageToClipboard(context, file, file.name)
                        shortToast(if (ok) "已复制图片" else "复制图片失败")
                    }
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("分享", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    preparePng { file ->
                        if (!NativeFileStore.share(context, file, file.name, "image/png")) shortToast("没有可用的分享目标")
                    }
                }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text("保存", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            NativeFileStore.saveImagePngToDownloads(context, bitmap, contentDescription.ifBlank { "image" })
                        }
                        shortToast(if (saved != null) "已保存到 " + saved else "保存图片失败")
                    }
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

private const val PDF_MIN_ZOOM = 0.5f
private const val PDF_MAX_ZOOM = 3f

/** 双指缩放后的 PDF 缩放比（0.5–3 倍）；单指滚动仍交给外层列表/横向滚动。 */
internal fun pdfZoomAfterPinch(current: Float, zoomChange: Float): Float =
    (current * zoomChange).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)

/** 页码输入解析：仅纯数字，钳制到 1..pageCount；空/非法/无页返回 null。 */
internal fun clampPdfPage(input: String, pageCount: Int): Int? {
    if (pageCount <= 0) return null
    val parsed = input.trim().toIntOrNull() ?: return null
    return parsed.coerceIn(1, pageCount)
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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var zoom by remember(loader) { mutableFloatStateOf(1f) }
    var pageJumpOpen by remember(loader) { mutableStateOf(false) }
    var searchOpen by remember(loader) { mutableStateOf(false) }
    var highlightPage by remember(loader) { mutableStateOf<Int?>(null) }
    var highlightQuery by remember(loader) { mutableStateOf("") }
    val hudScroll = rememberScrollState()
    var highlightRects by remember(loader) { mutableStateOf<List<PdfHighlightRect>>(emptyList()) }
    var copyBusy by remember(loader) { mutableStateOf(false) }
    var copyHint by remember(loader) { mutableStateOf<String?>(null) }
    val currentPage by remember(loader) {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, loader.pageCount) }
    }
    LaunchedEffect(loader, highlightPage, highlightQuery) {
        val page = highlightPage
        val query = highlightQuery
        highlightRects = emptyList()
        if (page != null && query.isNotBlank()) {
            highlightRects = withContext(Dispatchers.IO) {
                runCatching { readPdfPageHighlights(context, file, page, query) }.getOrNull().orEmpty()
            }
        }
    }
    LaunchedEffect(copyHint) {
        if (copyHint != null) {
            delay(1800)
            copyHint = null
        }
    }
    fun copyCurrentPageText() {
        if (copyBusy) return
        val pageIndex = currentPage - 1
        copyBusy = true
        copyHint = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { readPdfPageText(context, file, pageIndex) }
            }
            copyBusy = false
            val copied = result.getOrNull()
            when {
                result.isFailure -> copyHint = "复制失败：" + (result.exceptionOrNull()?.message ?: "未知错误")
                copied is PdfPageTextResult.Unavailable -> copyHint = "无法读取此 PDF 的文本（可能已加密或损坏）"
                copied is PdfPageTextResult.Empty -> copyHint = "此页没有可复制的文本"
                copied is PdfPageTextResult.Text -> {
                    val outcome = runCatching {
                        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        manager.setPrimaryClip(ClipData.newPlainText("PDF 第 " + (pageIndex + 1) + " 页", copied.text))
                    }
                    copyHint = outcome.fold(
                        onSuccess = { "已复制第 " + (pageIndex + 1) + " 页文本" },
                        onFailure = { "复制失败：" + (it.message ?: "未知错误") },
                    )
                }
                else -> copyHint = "此页没有可复制的文本"
            }
        }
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
                Box(
                    Modifier.fillMaxWidth().pointerInput(loader, index) {
                        detectTapGestures(onDoubleTap = {
                            zoom = if (zoom > 1.01f) 1f else 2f
                        })
                    }.pointerInput(loader) {
                        // 仅双指时消费事件并缩放；单指保持 LazyColumn 垂直滚动/页面横向滚动。
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } > 1) {
                                    val zoomChange = event.calculateZoom()
                                    if (zoomChange != 1f) {
                                        zoom = pdfZoomAfterPinch(zoom, zoomChange)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }.horizontalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    val page = bitmap
                    if (page == null) {
                        Box(Modifier.width(displayWidth).height(180.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = p.accent, strokeWidth = 2.dp)
                        }
                    } else {
                        Box(
                            Modifier.width(displayWidth).aspectRatio(page.width.toFloat() / page.height.coerceAtLeast(1)),
                        ) {
                            Image(
                                bitmap = page.asImageBitmap(),
                                contentDescription = "PDF 第 " + (index + 1) + " 页",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (highlightPage == index && highlightRects.isNotEmpty()) {
                                Canvas(Modifier.fillMaxSize()) {
                                    highlightRects.forEach { rect ->
                                        drawRect(
                                            color = Color(0x66FFD54F),
                                            topLeft = Offset(rect.x * size.width, rect.y * size.height),
                                            size = Size(
                                                maxOf(1f, rect.width * size.width),
                                                maxOf(1f, rect.height * size.height),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                .clip(RoundedCornerShape(20.dp)).background(p.bgBase.copy(alpha = 0.93f))
                .border(0.5.dp, p.borderL3, RoundedCornerShape(20.dp))
                .horizontalScroll(hudScroll).padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("−", color = p.accent, fontSize = 16.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = (zoom - 0.25f).coerceAtLeast(PDF_MIN_ZOOM)
            }.padding(horizontal = 10.dp, vertical = 6.dp))
            Text((zoom * 100f).roundToInt().toString() + "%", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 2.dp))
            Text("+", color = p.accent, fontSize = 16.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = (zoom + 0.25f).coerceAtMost(PDF_MAX_ZOOM)
            }.padding(horizontal = 10.dp, vertical = 6.dp))
            Text("适应宽度", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                zoom = 1f
            }.padding(horizontal = 8.dp, vertical = 8.dp))
            if (highlightPage != null || highlightQuery.isNotBlank()) {
                Text("清除高亮", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    highlightPage = null
                    highlightQuery = ""
                    highlightRects = emptyList()
                }.padding(horizontal = 8.dp, vertical = 8.dp))
            }
            Text("搜索", color = p.accent, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                searchOpen = true
                highlightPage = null
                highlightQuery = ""
                highlightRects = emptyList()
            }.padding(horizontal = 8.dp, vertical = 8.dp))
            Text(
                if (copyBusy) "复制中…" else "复制本页",
                color = if (copyBusy) p.textTertiary else p.accent,
                fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !copyBusy) { copyCurrentPageText() }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Text(currentPage.toString() + " / " + loader.pageCount, color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                pageJumpOpen = true
            }.padding(horizontal = 6.dp, vertical = 8.dp))
        }
        copyHint?.let { message ->
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp)
                    .clip(RoundedCornerShape(10.dp)).background(p.primaryButton)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(message, color = p.primaryButtonText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
    if (pageJumpOpen) {
        PdfPageJumpDialog(
            pageCount = loader.pageCount,
            currentPage = currentPage,
            onJump = { page ->
                scope.launch { listState.scrollToItem(page - 1) }
                pageJumpOpen = false
            },
            onDismiss = { pageJumpOpen = false },
        )
    }
    if (searchOpen) {
        PdfTextSearchDialog(
            file = file,
            onJump = { pageIndex, query ->
                scope.launch { listState.scrollToItem(pageIndex) }
                highlightPage = pageIndex
                highlightQuery = query
                searchOpen = false
            },
            onDismiss = { searchOpen = false },
        )
    }
}

@Composable
internal fun PdfPageJumpDialog(
    pageCount: Int,
    currentPage: Int,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    var text by remember(currentPage) { mutableStateOf(currentPage.toString()) }
    val page = clampPdfPage(text, pageCount)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("跳转页码", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text("共 " + pageCount + " 页", color = p.textTertiary, fontSize = 11.sp)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = text,
                onValueChange = { value -> text = value.filter { it.isDigit() }.take(6) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { page?.let(onJump) }),
                textStyle = TextStyle(color = p.textPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(p.accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.bgBase)
                            .border(1.dp, p.borderL3, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    ) { inner() }
                },
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MobButton(text = "取消", onClick = onDismiss, primary = false, modifier = Modifier.weight(1f))
                MobButton(text = "跳转", onClick = { page?.let(onJump) }, enabled = page != null, modifier = Modifier.weight(1f))
            }
        }
    }
}

private data class PdfTextSearchState(
    val ready: Boolean = false,
    val searcher: PdfTextSearcher? = null,
    val error: String? = null,
)

@Composable
internal fun PdfTextSearchDialog(
    file: File,
    onJump: (Int, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    val searchState by produceState(PdfTextSearchState(), file.absolutePath, file.length()) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { PdfTextSearcher(context.applicationContext, file) }.getOrNull()
        }
        value = PdfTextSearchState(
            ready = true,
            searcher = loaded,
            error = if (loaded == null || !loaded.available) "无法读取 PDF 文本（可能已加密或损坏）" else null,
        )
    }
    DisposableEffect(searchState.searcher) {
        onDispose { searchState.searcher?.close() }
    }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PdfTextHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query, searchState.ready, searchState.searcher) {
        hits = emptyList()
        searched = false
        error = null
        if (!searchState.ready) return@LaunchedEffect
        val searcher = searchState.searcher
        if (searcher == null) {
            error = searchState.error ?: "无法读取 PDF 文本"
            return@LaunchedEffect
        }
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(250)
        val result = withContext(Dispatchers.IO) {
            runCatching { searcher.search(trimmed, 100) }
        }
        searching = false
        searched = true
        result.onSuccess { hits = it }.onFailure { error = "搜索失败，请重试" }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Text("搜索 PDF 文本", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                textStyle = TextStyle(color = p.textPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(p.accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.bgBase)
                            .border(1.dp, p.borderL3, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (query.isEmpty()) {
                            Text("输入关键词（至少 2 个字符）", color = p.textTertiary, fontSize = 14.sp)
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            val trimmed = query.trim()
            when {
                !searchState.ready -> Text("正在读取 PDF 文本…", color = p.textTertiary, fontSize = 12.sp)
                error != null -> Text(error ?: "", color = p.error, fontSize = 12.sp, lineHeight = 18.sp)
                searching -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在搜索…", color = p.textSecondary, fontSize = 12.sp)
                }
                trimmed.length < 2 -> Text("输入至少 2 个字符开始搜索", color = p.textTertiary, fontSize = 12.sp)
                searched && hits.isEmpty() -> Text("未找到匹配文本", color = p.textTertiary, fontSize = 12.sp)
                hits.isNotEmpty() -> {
                    Text("找到 " + hits.size + " 处匹配（最多显示 100 处）", color = p.textSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        items(hits) { hit ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable { onJump(hit.pageIndex, query.trim()) }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    "第 " + (hit.pageIndex + 1) + " 页",
                                    color = p.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.width(58.dp),
                                )
                                Text(
                                    hit.snippet,
                                    color = p.textSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                else -> Text("输入关键词搜索 PDF 全文", color = p.textTertiary, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MobButton(text = "关闭", onClick = onDismiss, primary = false, modifier = Modifier.weight(1f))
            }
        }
    }
}
