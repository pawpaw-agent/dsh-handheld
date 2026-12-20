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
    CSV("表格"),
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
