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
