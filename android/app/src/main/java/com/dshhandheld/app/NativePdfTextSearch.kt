package com.dshhandheld.app

/*
 * PDF 文本搜索（PDFBox-Android）。
 * 渲染仍由系统 PdfRenderer 负责；这里只在 IO 线程按页提取文本，供预览页搜索定位使用。
 */

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.Closeable
import java.io.File
import kotlin.math.min

internal data class PdfTextHit(val pageIndex: Int, val snippet: String)

/** 折叠 PDF 提取文本中的换行/连续空白，便于跨行短语搜索与片段展示。 */
internal fun normalizePdfText(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()

/** 在以 query 为中心的上下文窗口生成搜索片段（大小写不敏感、前后省略号）；无匹配返回 null。 */
internal fun pdfSnippetFor(text: String, query: String, radius: Int = 28): String? {
    val normalizedQuery = normalizePdfText(query)
    if (normalizedQuery.isEmpty()) return null
    val normalizedText = normalizePdfText(text)
    val index = normalizedText.indexOf(normalizedQuery, ignoreCase = true)
    if (index < 0) return null
    return pdfSnippetAt(normalizedText, index, normalizedQuery.length, radius)
}

private fun pdfSnippetAt(text: String, index: Int, queryLength: Int, radius: Int): String {
    val start = (index - radius).coerceAtLeast(0)
    val end = (index + queryLength + radius).coerceAtMost(text.length)
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end) + suffix
}

/** 一页文本内所有出现位置（不重叠、大小写不敏感），最多 maxHits 个片段。 */
internal fun pdfSnippetsInText(text: String, query: String, radius: Int = 28, maxHits: Int = 50): List<String> {
    val normalizedQuery = normalizePdfText(query)
    if (normalizedQuery.isEmpty() || maxHits <= 0) return emptyList()
    val normalizedText = normalizePdfText(text)
    if (normalizedText.isEmpty()) return emptyList()
    val hits = ArrayList<String>()
    var from = 0
    while (hits.size < maxHits) {
        val index = normalizedText.indexOf(normalizedQuery, from, ignoreCase = true)
        if (index < 0) break
        hits += pdfSnippetAt(normalizedText, index, normalizedQuery.length, radius)
        from = index + normalizedQuery.length
    }
    return hits
}

internal fun pdfSearchSnippets(pageTexts: List<String>, query: String, maxHits: Int = 100, radius: Int = 28): List<PdfTextHit> {
    if (maxHits <= 0) return emptyList()
    val hits = ArrayList<PdfTextHit>()
    for ((pageIndex, text) in pageTexts.withIndex()) {
        if (hits.size >= maxHits) break
        val snippets = pdfSnippetsInText(text, query, radius, maxHits - hits.size)
        snippets.forEach { hits += PdfTextHit(pageIndex, it) }
    }
    return hits
}

/** 按页缓存的 PDF 文本提取器；必须在 IO 线程调用 search/pageText，关闭时释放 PDDocument。 */
internal class PdfTextSearcher(context: Context, file: File) : Closeable {
    private val document: PDDocument? = runCatching {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(file)
    }.getOrNull()
    private val pageTextCache = HashMap<Int, String>()

    val pageCount: Int get() = document?.numberOfPages ?: 0
    val available: Boolean get() = document != null

    fun pageText(pageIndex: Int): String? {
        val doc = document ?: return null
        if (pageIndex < 0 || pageIndex >= doc.numberOfPages) return null
        pageTextCache[pageIndex]?.let { return it }
        val text = runCatching {
            val stripper = PDFTextStripper()
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            normalizePdfText(stripper.getText(doc))
        }.getOrNull() ?: return null
        pageTextCache[pageIndex] = text
        return text
    }

    fun search(query: String, maxHits: Int = 100): List<PdfTextHit> {
        val doc = document ?: return emptyList()
        val normalizedQuery = normalizePdfText(query)
        if (normalizedQuery.isEmpty() || maxHits <= 0) return emptyList()
        val hits = ArrayList<PdfTextHit>()
        val pages = min(doc.numberOfPages, 2000)
        for (pageIndex in 0 until pages) {
            if (hits.size >= maxHits) break
            val text = pageText(pageIndex) ?: continue
            val snippets = pdfSnippetsInText(text, normalizedQuery, maxHits = maxHits - hits.size)
            snippets.forEach { hits += PdfTextHit(pageIndex, it) }
        }
        return hits
    }

    override fun close() {
        pageTextCache.clear()
        runCatching { document?.close() }
    }
}


/** PDF 页面内命中的高亮矩形（归一化坐标，0..1，以页面左上角为原点）。 */
internal data class PdfHighlightRect(val x: Float, val y: Float, val width: Float, val height: Float)

/** 高亮匹配用的折叠文本：去掉所有空白并转小写，使跨行/跨空隙短语可匹配。 */
internal fun collapsePdfMatchText(raw: String): String =
    buildString(raw.length) {
        for (ch in raw) if (!ch.isWhitespace()) append(ch.lowercaseChar())
    }

private data class PdfGlyphBox(val x: Float, val y: Float, val width: Float, val height: Float)

/**
 * 在 IO 线程定位一页中匹配 query 的文本范围（使用 PDFBox TextPosition 坐标）。
 * 返回规范化到 0..1 的矩形；旋转页按旋转后尺寸归一化，页面裁剪/旋转复杂时可能略有偏差；
 * 无匹配、坏文件、越界页返回空列表。匹配忽略空白与大小写，同一行的连续命中合并为一个矩形。
 */
internal fun readPdfPageHighlights(
    context: Context,
    file: File,
    pageIndex: Int,
    query: String,
    maxRects: Int = 200,
): List<PdfHighlightRect> {
    val collapsedQuery = collapsePdfMatchText(query)
    if (collapsedQuery.isEmpty() || maxRects <= 0) return emptyList()
    return runCatching {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(file).use { doc ->
            if (pageIndex < 0 || pageIndex >= doc.numberOfPages) return@use emptyList()
            val page = doc.getPage(pageIndex)
            val crop = page.cropBox ?: page.mediaBox ?: return@use emptyList()
            val rotation = ((page.rotation % 360) + 360) % 360
            val swapped = rotation == 90 || rotation == 270
            val pageWidth = (if (swapped) crop.height else crop.width).coerceAtLeast(1f)
            val pageHeight = (if (swapped) crop.width else crop.height).coerceAtLeast(1f)
            val glyphs = ArrayList<Pair<Char, PdfGlyphBox>>()
            val stripper = object : PDFTextStripper() {
                override fun writePage() {
                    super.writePage()
                    for (article in getCharactersByArticle()) {
                        for (position in article) {
                            val raw = position.unicode ?: continue
                            if (raw.isEmpty()) continue
                            val x = position.xDirAdj
                            val top = position.yDirAdj - position.heightDir
                            val width = position.widthDirAdj
                            val height = position.heightDir
                            var first = true
                            for (ch in raw) {
                                if (ch.isWhitespace()) continue
                                val box = if (first) {
                                    first = false
                                    PdfGlyphBox(x, top, width, height)
                                } else {
                                    PdfGlyphBox(x, top, width, height)
                                }
                                glyphs += ch.lowercaseChar() to box
                            }
                        }
                    }
                }
            }
            stripper.sortByPosition = true
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            stripper.getText(doc)
            if (glyphs.isEmpty()) return@use emptyList()
            val text = glyphs.joinToString("") { it.first.toString() }
            val rects = ArrayList<PdfHighlightRect>()
            var from = 0
            fun normalized(box: PdfGlyphBox): PdfHighlightRect? {
                val x = (box.x / pageWidth).coerceIn(0f, 1f)
                val y = (box.y / pageHeight).coerceIn(0f, 1f)
                val w = (box.width / pageWidth).coerceIn(0f, 1f - x)
                val h = (box.height / pageHeight).coerceIn(0f, 1f - y)
                return if (w <= 0f || h <= 0f) null else PdfHighlightRect(x, y, w, h)
            }
            while (from < text.length && rects.size < maxRects) {
                val matchStart = text.indexOf(collapsedQuery, from)
                if (matchStart < 0) break
                val matchEnd = matchStart + collapsedQuery.length
                var current: PdfGlyphBox? = null
                for (glyphIndex in matchStart until matchEnd) {
                    if (rects.size >= maxRects) break
                    val box = glyphs[glyphIndex].second
                    val previous = current
                    if (previous == null) {
                        current = box
                    } else if (kotlin.math.abs(box.y - previous.y) <= kotlin.math.max(2f, kotlin.math.max(box.height, previous.height) * 0.6f)) {
                        val left = minOf(previous.x, box.x)
                        val top = minOf(previous.y, box.y)
                        val right = maxOf(previous.x + previous.width, box.x + box.width)
                        val bottom = maxOf(previous.y + previous.height, box.y + box.height)
                        current = PdfGlyphBox(left, top, right - left, bottom - top)
                    } else {
                        normalized(previous)?.let { rects += it }
                        current = box
                    }
                }
                current?.let { normalized(it)?.let { rect -> if (rects.size < maxRects) rects += rect } }
                from = matchStart + maxOf(1, collapsedQuery.length)
            }
            rects
        }
    }.getOrDefault(emptyList())
}

/** 单页文本复制结果：有文本 / 此页为空（或页码越界）/ 整份 PDF 文本提取不可用。 */
internal sealed interface PdfPageTextResult {
    data class Text(val text: String) : PdfPageTextResult
    data object Empty : PdfPageTextResult
    data object Unavailable : PdfPageTextResult
}

/** 在 IO 线程按页提取文本，供预览 HUD 的「复制本页」使用；每次调用独立打开并关闭文档。 */
internal fun readPdfPageText(context: Context, file: File, pageIndex: Int): PdfPageTextResult {
    val searcher = PdfTextSearcher(context, file)
    return try {
        if (!searcher.available) {
            PdfPageTextResult.Unavailable
        } else {
            val text = searcher.pageText(pageIndex)
            if (text.isNullOrBlank()) PdfPageTextResult.Empty else PdfPageTextResult.Text(text)
        }
    } finally {
        searcher.close()
    }
}
