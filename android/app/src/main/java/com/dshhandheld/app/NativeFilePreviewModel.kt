package com.dshhandheld.app

import dev.snipme.highlights.model.SyntaxLanguage
import java.util.Locale

/** 文件预览渲染器（web documentpreview 的图标化渲染器集合）；每个文件可切换多个 renderer。 */
internal enum class FileRenderer(val label: String) {
    TEXT("文本"),
    CODE("代码"),
    MARKDOWN("Markdown"),
    IMAGE("图片"),
    PDF("PDF"),
    OFFICE("Office"),
    CSV("表格"),
    EXCEL("表格"),
    HTML("HTML"),
    SVG("SVG"),
    BINARY("二进制"),
}

private val PREVIEW_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "avif", "heic", "heif", "tif", "tiff")
private val PREVIEW_MARKDOWN_EXTS = setOf("md", "mdx", "markdown")
private val PREVIEW_CODE_EXTS = setOf(
    "py", "js", "mjs", "cjs", "jsx", "ts", "tsx", "java", "kt", "kts", "c", "h", "cc", "cpp", "cxx", "hpp", "hh",
    "cs", "go", "rs", "rb", "php", "swift", "m", "mm", "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd",
    "css", "scss", "sass", "less", "vue", "svelte", "astro", "json", "jsonc", "yaml", "yml",
    "toml", "xml", "sql", "graphql", "gql", "proto", "ini", "cfg", "conf", "properties", "gradle",
    "lua", "r", "dart", "scala", "clj", "ex", "exs", "erl", "hs", "ml", "fs", "vb", "asm", "s", "tex",
    "diff", "patch", "dockerfile", "makefile", "cmake", "gitignore", "editorconfig",
)
private val PREVIEW_TEXT_EXTS = setOf("txt", "text", "log", "rst", "org", "env", "license")
private val PREVIEW_EXCEL_EXTS = setOf("xlsx", "xlsm", "xltx", "xltm")
private val PREVIEW_OFFICE_EXTS = setOf("doc", "docx", "ppt", "pptx")
private val PREVIEW_BINARY_EXTS = setOf(
    "doc", "docx", "xls", "xlsx", "xlsm", "ppt", "pptx", "key", "odt", "ods", "odp", "rtf", "pages", "numbers",
    "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "jar", "war", "apk", "aab", "dex", "class", "so", "dylib",
    "dll", "exe", "bin", "o", "a", "dat", "db", "sqlite", "sqlite3", "mp3", "wav", "flac", "ogg", "m4a", "aac", "wma",
    "mp4", "mov", "m4v", "webm", "mkv", "avi", "wmv", "mpg", "mpeg", "woff", "woff2", "ttf", "otf", "eot",
    "psd", "ai", "sketch", "fig", "blend", "iso", "dmg",
)

internal fun previewExtensionOf(name: String): String {
    val base = name.substringAfterLast('/').substringAfterLast('\\')
    val dot = base.lastIndexOf('.')
    return if (dot <= 0 || dot == base.length - 1) "" else base.substring(dot + 1).lowercase(Locale.ROOT)
}

internal fun fileRenderersFor(name: String): List<FileRenderer> {
    val lower = name.substringAfterLast('/').lowercase(Locale.ROOT)
    val ext = previewExtensionOf(name)
    return when {
        ext in PREVIEW_IMAGE_EXTS -> listOf(FileRenderer.IMAGE)
        ext == "pdf" -> listOf(FileRenderer.PDF)
        ext in PREVIEW_MARKDOWN_EXTS -> listOf(FileRenderer.MARKDOWN, FileRenderer.TEXT)
        ext == "html" || ext == "htm" -> listOf(FileRenderer.HTML, FileRenderer.TEXT)
        ext == "svg" -> listOf(FileRenderer.SVG, FileRenderer.TEXT)
        ext == "csv" || ext == "tsv" -> listOf(FileRenderer.CSV, FileRenderer.TEXT)
        ext in PREVIEW_EXCEL_EXTS -> listOf(FileRenderer.EXCEL)
        ext in PREVIEW_OFFICE_EXTS -> listOf(FileRenderer.OFFICE)
        ext in PREVIEW_BINARY_EXTS -> listOf(FileRenderer.BINARY)
        ext in PREVIEW_CODE_EXTS || lower == "dockerfile" || lower == "makefile" || lower == "justfile" ->
            listOf(FileRenderer.CODE, FileRenderer.TEXT)
        else -> listOf(FileRenderer.TEXT)
    }
}

internal fun defaultFileRenderer(name: String): FileRenderer = fileRenderersFor(name).first()

internal fun csvDelimiterFor(name: String): Char = if (previewExtensionOf(name) == "tsv") '\t' else ','

internal fun previewLanguageLabel(name: String): String {
    val ext = previewExtensionOf(name)
    return if (ext.isEmpty()) name.substringAfterLast('/') else ext
}

/** 映射到 Highlights 的语法（与 Web CodeCard 近似；未知返回 null 用纯文本）。 */
internal fun previewSyntaxLanguage(name: String): SyntaxLanguage? {
    val ext = previewExtensionOf(name)
    return when (ext) {
        "kt", "kts" -> SyntaxLanguage.KOTLIN
        "java" -> SyntaxLanguage.JAVA
        "js", "mjs", "cjs", "jsx" -> SyntaxLanguage.JAVASCRIPT
        "ts", "tsx" -> SyntaxLanguage.TYPESCRIPT
        "py" -> SyntaxLanguage.PYTHON
        "c", "h" -> SyntaxLanguage.C
        "cpp", "cc", "cxx", "hpp", "hh" -> SyntaxLanguage.CPP
        "cs" -> SyntaxLanguage.CSHARP
        "go" -> SyntaxLanguage.GO
        "rb" -> SyntaxLanguage.RUBY
        "php" -> SyntaxLanguage.PHP
        "swift" -> SyntaxLanguage.SWIFT
        "sh", "bash", "zsh", "fish" -> SyntaxLanguage.SHELL
        "rs" -> SyntaxLanguage.RUST
        "dart" -> SyntaxLanguage.DART
        else -> null
    }
}

/**
 * RFC 4180 风格的 CSV/TSV 解析（纯 Kotlin，供预览表格；引号内分隔符/换行/双引号转义，CRLF 归一）。
 * 末尾换行不产生空行；允许不等长行（展示时按最长行补齐）。
 */
internal fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
    if (text.isEmpty()) return emptyList()
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (inQuotes) {
            if (ch == '"') {
                if (i + 1 < text.length && text[i + 1] == '"') {
                    field.append('"')
                    i += 2
                } else {
                    inQuotes = false
                    i++
                }
            } else {
                field.append(ch)
                i++
            }
            continue
        }
        when (ch) {
            '"' -> if (field.isEmpty()) {
                inQuotes = true
                i++
            } else {
                field.append(ch)
                i++
            }
            delimiter -> {
                row.add(field.toString())
                field.clear()
                i++
            }
            '\r' -> {
                if (i + 1 < text.length && text[i + 1] == '\n') i++
                row.add(field.toString())
                field.clear()
                rows.add(row)
                row = ArrayList()
                i++
            }
            '\n' -> {
                row.add(field.toString())
                field.clear()
                rows.add(row)
                row = ArrayList()
                i++
            }
            else -> {
                field.append(ch)
                i++
            }
        }
    }
    if (field.isNotEmpty() || row.isNotEmpty()) {
        row.add(field.toString())
        rows.add(row)
    }
    return rows
}

/** 按列排序 CSV（保留首行表头）；数字列按数值比较，其余按小写文本比较；Kotlin sortedWith 稳定。 */
internal fun sortCsvRows(rows: List<List<String>>, column: Int, ascending: Boolean): List<List<String>> {
    if (rows.size <= 2) return rows
    val header = rows.first()
    val body = rows.drop(1).sortedWith { a, b ->
        val av = a.getOrNull(column).orEmpty()
        val bv = b.getOrNull(column).orEmpty()
        val an = av.trim().toDoubleOrNull()
        val bn = bv.trim().toDoubleOrNull()
        val cmp = if (an != null && bn != null) an.compareTo(bn)
        else av.lowercase(Locale.ROOT).compareTo(bv.lowercase(Locale.ROOT))
        if (ascending) cmp else -cmp
    }
    return listOf(header) + body
}

// ── Markdown frontmatter（对应 Web markdown/frontmatter.ts + frontmatter-fields.tsx）──────

internal data class FrontmatterSplit(val source: String, val body: String)

/** 一个顶层 YAML 条目；block=true 表示集合/别名等非标量值（用等宽字体展示 authored 文本）。 */
internal data class FrontmatterField(val key: String, val value: String, val block: Boolean)

private val FRONTMATTER_REGEX = Regex(
    "^\uFEFF?---[ \\t]*\\r?\\n(?:([\\s\\S]*?)\\r?\\n)??(?:---|\\.\\.\\.)[ \\t]*(?:\\r?\\n|$)",
)

/**
 * 从 Markdown 开头切出 YAML frontmatter：仅第一行（可带 BOM）的 --- 开头有效；
 * 结束于首个 --- 或 ... 行；未闭合不算 frontmatter（对齐 Web splitFrontmatter）。
 */
internal fun splitFrontmatter(text: String): FrontmatterSplit? {
    val match = FRONTMATTER_REGEX.find(text) ?: return null
    val source = if (match.groups.size > 1) match.groups[1]?.value.orEmpty() else ""
    return FrontmatterSplit(source = source, body = text.substring(match.range.last + 1))
}

/**
 * 解析顶层 YAML 映射（轻量实现：单行标量/引号/|、> 块标量/块集合/flow 集合/别名）。
 * 返回 null 表示非法 YAML 或非映射（调用方按 Web 回退显示 verbatim source）；
 * 无内容返回空列表（Web 的 frontmatter box 为空时折叠）。
 */
internal fun parseFrontmatterFields(source: String): List<FrontmatterField>? {
    if (source.isBlank()) return emptyList()
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val fields = ArrayList<FrontmatterField>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val line = raw.trimEnd()
        if (line.isBlank() || line.trimStart().startsWith("#")) {
            i++
            continue
        }
        if (line.first() == ' ' || line.first() == '\t' || line.startsWith("-")) return null
        val colon = mappingColon(line) ?: return null
        val key = parseYamlScalar(line.substring(0, colon).trim()) ?: return null
        if (key.isEmpty()) return null
        val rest = line.substring(colon + 1).trim()
        i++

        if (rest.isEmpty() || rest.startsWith("#")) {
            val blockLines = collectIndentedBlock(lines, i)
            i = blockLines.nextIndex
            val dedented = dedentYamlBlock(blockLines.lines)
            if (dedented.isEmpty()) fields += FrontmatterField(key, "", false)
            else fields += FrontmatterField(key, dedented, true)
            continue
        }

        val blockScalar = when {
            rest.startsWith("|") -> false
            rest.startsWith(">") -> true
            else -> null
        }
        if (blockScalar != null) {
            val blockLines = collectIndentedBlock(lines, i)
            i = blockLines.nextIndex
            val dedented = dedentYamlBlock(blockLines.lines)
            val value = if (blockScalar) {
                dedented.split('\n').filter { it.isNotBlank() }.joinToString(" ")
            } else {
                dedented
            }
            fields += FrontmatterField(key, value, false)
            continue
        }

        if (rest.startsWith("[") || rest.startsWith("{") || rest.startsWith("&") || rest.startsWith("*") || rest.startsWith("!")) {
            val flow = stripYamlComment(rest).trimEnd()
            if ((flow.startsWith("[") && !flow.endsWith("]")) || (flow.startsWith("{") && !flow.endsWith("}"))) return null
            fields += FrontmatterField(key, flow, true)
            continue
        }

        val scalar = parseYamlScalar(rest) ?: return null
        fields += FrontmatterField(key, scalar, false)
    }
    return fields
}

private fun mappingColon(line: String): Int? {
    var quote: Char? = null
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        if (quote != null) {
            if (ch == quote) {
                if (quote == '\'' && i + 1 < line.length && line[i + 1] == '\'') {
                    i += 2
                    continue
                }
                quote = null
            }
        } else if (ch == '\'' || ch == '"') {
            quote = ch
        } else if (ch == ':') {
            return i
        }
        i++
    }
    return null
}

private fun parseYamlScalar(raw: String): String? {
    val s = raw.trim()
    if (s.isEmpty()) return ""
    if (s.startsWith("'") || s.startsWith("\"")) {
        val quote = s[0]
        if (s.length < 2 || s.last() != quote) return null
        val inner = s.substring(1, s.length - 1)
        return if (quote == '\'') inner.replace("''", "'") else unescapeYamlDouble(inner)
    }
    return stripYamlComment(s).trimEnd()
}

private fun unescapeYamlDouble(s: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch != '\\' || i + 1 >= s.length) {
            out.append(ch)
            i++
            continue
        }
        when (val next = s[i + 1]) {
            'n' -> out.append('\n')
            't' -> out.append('\t')
            'r' -> out.append('\r')
            '"' -> out.append('"')
            '\\' -> out.append('\\')
            '/' -> out.append('/')
            else -> {
                out.append('\\')
                out.append(next)
            }
        }
        i += 2
    }
    return out.toString()
}

private fun stripYamlComment(s: String): String {
    var quote: Char? = null
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (quote != null) {
            if (ch == quote) {
                if (quote == '\'' && i + 1 < s.length && s[i + 1] == '\'') {
                    i += 2
                    continue
                }
                quote = null
            }
        } else if (ch == '\'' || ch == '"') {
            quote = ch
        } else if (ch == '#' && (i == 0 || s[i - 1] == ' ' || s[i - 1] == '\t')) {
            return s.substring(0, i)
        }
        i++
    }
    return s
}

private data class YamlBlock(val lines: List<String>, val nextIndex: Int)

private fun collectIndentedBlock(lines: List<String>, start: Int): YamlBlock {
    val block = ArrayList<String>()
    var i = start
    while (i < lines.size) {
        val line = lines[i]
        if (line.isBlank()) {
            block += ""
            i++
            continue
        }
        if (line.first() != ' ' && line.first() != '\t') break
        block += line
        i++
    }
    while (block.isNotEmpty() && block.last().isBlank()) block.removeAt(block.lastIndex)
    return YamlBlock(block, i)
}

private fun dedentYamlBlock(lines: List<String>): String {
    if (lines.isEmpty()) return ""
    val indents = lines.filter { it.isNotBlank() }.map { line -> line.takeWhile { it == ' ' }.length }
    val minIndent = indents.minOrNull() ?: 0
    return lines.joinToString("\n") { line ->
        if (line.length >= minIndent) line.substring(minIndent) else ""
    }.replace("\r\n", "\n")
}

/** 文件预览「更多」菜单可用项：下载/复制路径/用其他应用打开对所有渲染器可用，文本内容复制仅文本态，换行仅代码，复制图片仅图片。 */
internal data class PreviewMenuCapabilities(
    val copyContent: Boolean,
    val copyPath: Boolean,
    val download: Boolean,
    val wrap: Boolean,
    val autoRefresh: Boolean,
    val copyImage: Boolean,
    val openWith: Boolean,
    val share: Boolean,
)

internal fun previewMenuCapabilities(renderer: FileRenderer, isTextState: Boolean): PreviewMenuCapabilities = PreviewMenuCapabilities(
    copyContent = isTextState,
    copyPath = true,
    download = true,
    wrap = renderer == FileRenderer.CODE,
    autoRefresh = true,
    copyImage = renderer == FileRenderer.IMAGE,
    openWith = true,
    share = true,
)

/** 文本查找入口是否可用：CODE/TEXT 直接可用；Markdown/HTML/CSV/SVG 文本状态若有 TEXT fallback 则可用（点击查找会切到文本渲染）。 */
internal fun previewFindAvailable(renderer: FileRenderer, hasTextState: Boolean, renderers: List<FileRenderer>): Boolean =
    hasTextState && (renderer == FileRenderer.CODE || renderer == FileRenderer.TEXT || FileRenderer.TEXT in renderers)

/** 点击查找时使用的渲染器：已为 CODE 则保留代码渲染，其余支持查找的文本渲染统一切到 TEXT。 */
internal fun previewFindRenderer(renderer: FileRenderer): FileRenderer =
    if (renderer == FileRenderer.CODE) FileRenderer.CODE else FileRenderer.TEXT

/** 代码预览行号：按换行符计数（空串 0 行），供等宽行号列与代码行对齐。 */
internal fun previewCodeLineCount(text: String): Int = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1

internal fun previewCodeLineDigits(text: String): Int = maxOf(1, previewCodeLineCount(text).toString().length)

internal fun previewCodeLineNumbers(text: String): String {
    val count = previewCodeLineCount(text)
    return if (count <= 0) "" else (1..count).joinToString("\n")
}
