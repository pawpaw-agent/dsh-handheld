package com.dshhandheld.app

/**
 * 朗读回答（对齐 Web read-aloud 的纯文本准备）：
 * 去除围栏代码块（不朗读代码）、HTML 标签、Markdown 强调/标题/引用/列表/表格分隔符，
 * 图片保留 alt、链接保留 label，合并多余空白并限制 TTS 输入长度。
 */
internal fun stripMarkdownForSpeech(markdown: String, maxChars: Int = 4000): String {
    if (markdown.isBlank() || maxChars <= 0) return ""
    val withoutFences = Regex("(?s)```.*?```|~~~.*?~~~").replace(markdown, "\n")
    val withoutImages = Regex("!\\[([^\\]]*)\\]\\([^)]*\\)").replace(withoutFences) { it.groupValues[1] }
    val withoutLinks = Regex("\\[([^\\]]+)\\]\\([^)]*\\)").replace(withoutImages) { it.groupValues[1] }
    val withoutRefLinks = Regex("\\[([^\\]]+)\\]\\[[^\\]]*\\]").replace(withoutLinks) { it.groupValues[1] }
    val withoutHtml = Regex("<[^>]+>").replace(withoutRefLinks, " ")
    val lines = withoutHtml.lines().mapNotNull { raw ->
        var line = raw.trim()
        if (line.isEmpty()) return@mapNotNull null
        if (Regex("^\\|?\\s*:?-{3,}.*$").matches(line)) return@mapNotNull null
        line = line.replace(Regex("^#{1,6}\\s*"), "")
        line = line.replace(Regex("^>+\\s*"), "")
        line = line.replace(Regex("^[-*+]\\s+\\[[ xX]\\]\\s+"), "")
        line = line.replace(Regex("^[-*+]\\s+"), "")
        line = line.replace(Regex("^\\d+[.)]\\s+"), "")
        line = line.replace("**", "").replace("__", "").replace("~~", "").replace("`", "").replace("*", "")
        line = line.replace("|", " ").replace(Regex("[ \\t]+"), " ").trim()
        line.ifEmpty { null }
    }
    return lines.joinToString("\n").take(maxChars)
}

/**
 * 把朗读文本切成不超过 maxChars 的块（优先在句子标点/换行/空白处切分），
 * 避免超过系统 TextToSpeech 单次输入上限导致长回复被截断或启动失败。
 */
internal fun splitSpeechChunks(text: String, maxChars: Int = 3500): List<String> {
    if (maxChars <= 0) return emptyList()
    val normalized = text.trim()
    if (normalized.isEmpty()) return emptyList()
    val chunks = ArrayList<String>()
    var start = 0
    while (start < normalized.length) {
        var end = minOf(start + maxChars, normalized.length)
        if (end < normalized.length) {
            val window = normalized.substring(start, end)
            val sentenceBreak = window.lastIndexOfAny(charArrayOf('。', '！', '？', '；', '.', '!', '?', ';'))
            val lineBreak = window.lastIndexOf('\n')
            val spaceBreak = window.lastIndexOf(' ')
            val breakAt = maxOf(sentenceBreak, lineBreak, spaceBreak)
            if (breakAt > 0) end = start + breakAt + 1
        }
        val chunk = normalized.substring(start, end).trim()
        if (chunk.isNotEmpty()) chunks += chunk
        start = end
        while (start < normalized.length && normalized[start].isWhitespace()) start++
    }
    return chunks
}

/** 朗读 utteranceId：同一会话轮次锚点唯一，切换/停止时用于避免旧 onDone 清掉新朗读状态。 */
internal fun readAloudUtteranceId(sessionId: String, turn: Int, anchorRowKey: String): String =
    "read:" + sessionId + ":" + turn + ":" + anchorRowKey
