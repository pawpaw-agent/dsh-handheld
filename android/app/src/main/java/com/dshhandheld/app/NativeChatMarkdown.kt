package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownHeader
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.CodeHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import kotlinx.coroutines.Dispatchers
import org.intellij.markdown.MarkdownTokenTypes
import kotlinx.coroutines.withContext

/**
 * 会话页 Markdown 代码块（对齐 web CodeCard）：
 * 头栏「代码块」/ 语言名 + 自动换行切换 + 复制（短暂变勾）；默认自动换行，关闭后横向滚动；保留语法高亮。
 * 由 MobileMarkdown 的 codeFence / codeBlock 覆盖调用，取代库默认「CODE」头栏。
 */
@Composable
internal fun ChatCodeFenceBlock(model: MarkdownComponentModel, indented: Boolean) {
    // 参考 web：流式消息使用增量高亮臂，最终 durable 消息使用完整高亮臂。
    val streaming = LocalMobileMarkdownStreaming.current
    val block: @Composable (String, String?, TextStyle) -> Unit = { code, language, style ->
        ChatCodeBlock(code = code, language = language, style = style, streaming = streaming)
    }
    if (indented) {
        MarkdownCodeBlock(model.content, model.node, model.typography.code, block)
    } else if (model.node.children.none { it.type == MarkdownTokenTypes.CODE_FENCE_END }) {
        // 对齐 web 的 open-fence frontier：0.46 的 MarkdownCodeFence 假定围栏已闭合，
        // 未闭合时 children[size-2] 会丢掉最后一个 CODE_FENCE_CONTENT 子节点；
        // 未闭合围栏直接取开围栏行之后的全部源文本，保证流式代码逐行增长。
        val language = model.node.children.firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG }
            ?.let { model.content.substring(it.startOffset, it.endOffset) }
        val raw = model.content.substring(model.node.startOffset, model.node.endOffset)
        val firstLineEnd = raw.indexOf('\n')
        val code = if (firstLineEnd >= 0) raw.substring(firstLineEnd + 1).replaceIndent() else ""
        block(code, language, model.typography.code)
    } else {
        MarkdownCodeFence(model.content, model.node, model.typography.code, block)
    }
}

@Composable
internal fun ChatCodeBlock(code: String, language: String?, style: TextStyle, forcedWrapped: Boolean? = null, bannerTitle: String? = null, streaming: Boolean = false) {
    val p = LocalDshPalette.current
    val clipboard = LocalClipboardManager.current
    val display = remember(code) { code.trimEnd('\n') }
    val syntax = remember(language) {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) null else runCatching { SyntaxLanguage.getByName(raw) }.getOrNull()
    }
    val label = bannerTitle?.takeIf { it.isNotBlank() } ?: if (syntax != null) language?.trim().orEmpty() else "代码块"
    var wrapped by remember(code, forcedWrapped) { mutableStateOf(forcedWrapped ?: true) }
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1500)
            copied = false
        }
    }
    val highlighted = if (streaming) {
        rememberStreamingCodeHighlights(display, syntax, p.dark)
    } else {
        rememberCodeHighlights(display, syntax, p.dark)
    }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.codeBg)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 22.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 18.sp,
                fontFamily = if (syntax != null) DshCodeFontFamily else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MobIconButton(
                iconRes = if (wrapped) R.drawable.lucide_ic_nowrap else R.drawable.lucide_ic_wrap,
                contentDescription = "自动换行",
                onClick = { wrapped = !wrapped },
                size = 26.dp,
                iconSize = 14.dp,
                tint = p.textSecondary,
            )
            Spacer(Modifier.width(2.dp))
            MobIconButton(
                iconRes = if (copied) R.drawable.lucide_ic_check else R.drawable.lucide_ic_copy,
                contentDescription = if (copied) "已复制" else "复制",
                onClick = {
                    runCatching { clipboard.setText(AnnotatedString(display)) }
                    copied = true
                },
                size = 26.dp,
                iconSize = 14.dp,
                tint = if (copied) p.accent else p.textSecondary,
            )
        }
        if (wrapped) {
            Text(
                text = highlighted,
                style = style.copy(color = p.textPrimary),
                modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 20.dp),
            )
        } else {
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text(
                    text = highlighted,
                    style = style.copy(color = p.textPrimary),
                    softWrap = false,
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 20.dp),
                )
            }
        }
    }
}

@Composable
internal fun rememberCodeHighlights(code: String, language: SyntaxLanguage?, dark: Boolean): AnnotatedString {
    val inspection = LocalInspectionMode.current
    val initial = remember(code, language, dark, inspection) {
        if (inspection) buildHighlightedCode(code, language, dark) else AnnotatedString(code)
    }
    // 代码变化时先展示当前纯文本，后台完整高亮完成后替换；不再保留上一版代码的旧 AnnotatedString。
    var highlighted by remember(code, language, dark, inspection) { mutableStateOf(initial) }
    LaunchedEffect(code, language, dark, inspection) {
        if (!inspection) {
            highlighted = withContext(Dispatchers.Default) { buildHighlightedCode(code, language, dark) }
        }
    }
    return highlighted
}

/**
 * 流式代码块增量高亮（参考 web StreamingHighlightSession）：同一代码块复用同一个 Highlights 实例，
 * 底层 CodeSnapshot 只分析追加的后缀；不再每个 chunk 新建 Highlights 全量 tokenize。
 * 仅在组合线程上（对齐 web StreamingRenderer 的同步渲染模型）运行；最终 durable 行换到完整高亮臂。
 */
private class StreamingCodeHighlighter(language: SyntaxLanguage?, dark: Boolean) {
    private val engine: Highlights = Highlights.Builder()
        .theme(SyntaxThemes.default(darkMode = dark))
        .let { if (language != null) it.language(language) else it }
        .build()
    private var lastCode: String? = null
    private var lastResult: AnnotatedString? = null

    fun highlight(code: String): AnnotatedString {
        if (code == lastCode) return lastResult ?: AnnotatedString(code)
        engine.setCode(code)
        val result = buildHighlightedAnnotated(code, engine.getHighlights())
        lastCode = code
        lastResult = result
        return result
    }
}

@Composable
private fun rememberStreamingCodeHighlights(code: String, language: SyntaxLanguage?, dark: Boolean): AnnotatedString {
    val inspection = LocalInspectionMode.current
    if (inspection) return remember(code, language, dark) { buildHighlightedCode(code, language, dark) }
    val highlighter = remember(language, dark) { StreamingCodeHighlighter(language, dark) }
    return remember(code, highlighter) {
        runCatching { highlighter.highlight(code) }.getOrDefault(AnnotatedString(code))
    }
}

private fun buildHighlightedCode(code: String, language: SyntaxLanguage?, dark: Boolean): AnnotatedString {
    val spans = runCatching {
        Highlights.Builder().theme(SyntaxThemes.default(darkMode = dark))
            .code(code).let { if (language != null) it.language(language) else it }.build().getHighlights()
    }.getOrDefault(emptyList())
    return buildHighlightedAnnotated(code, spans)
}

private fun buildHighlightedAnnotated(code: String, spans: List<CodeHighlight>): AnnotatedString =
    buildAnnotatedString {
        append(code)
        spans.forEach { highlight ->
            val spanStyle = when (highlight) {
                is ColorHighlight -> SpanStyle(color = Color(highlight.rgb).copy(alpha = 1f))
                is BoldHighlight -> SpanStyle(fontWeight = FontWeight.Bold)
            }
            addStyle(spanStyle, start = highlight.location.start, end = highlight.location.end)
        }
    }

/** 标题：h1–h3 对齐 web 的上 32 下 16（首块不额外加，Markdown 根已统一插入 16 块间距）。 */
@Composable
internal fun ChatMarkdownHeading(model: MarkdownComponentModel, style: TextStyle, heading: Boolean = true) {
    val firstNonWhitespace = remember(model.content) { model.content.indexOfFirst { !it.isWhitespace() } }
    val extraTop: Dp = if (heading && model.node.startOffset > firstNonWhitespace) 16.dp else 0.dp
    Column(Modifier.fillMaxWidth().padding(top = extraTop)) {
        MarkdownHeader(model.content, model.node, style = style)
    }
}

@Composable
internal fun ChatMarkdownRule() {
    val p = LocalDshPalette.current
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp).height(0.5.dp).background(p.borderL2))
}
