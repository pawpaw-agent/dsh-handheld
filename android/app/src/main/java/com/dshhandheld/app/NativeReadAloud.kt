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

/** 朗读 utteranceId：同一会话轮次锚点唯一，切换/停止时用于避免旧 onDone 清掉新朗读状态。 */
internal fun readAloudUtteranceId(sessionId: String, turn: Int, anchorRowKey: String): String =
    "read:" + sessionId + ":" + turn + ":" + anchorRowKey
