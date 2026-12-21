package com.dshhandheld.app

/*
 * HTML 预览的安全内联样式解析：
 * 只支持会话语义里的颜色/背景色/粗体/斜体/下划线/删除线/文本对齐；
 * 不解析 url()/var()/expression 等，不执行 CSS/JS；块级对齐由调用方使用 align。
 */

internal data class HtmlInlineStyle(
    val color: Int? = null,
    val background: Int? = null,
    /** 仅接受绝对 CSS 长度 px/pt/sp，限制在 8..48sp；em/rem/%/关键字等忽略。 */
    val fontSizeSp: Float? = null,
    /** line-height 绝对 px/pt/sp 或 unitless/百分比倍数；两者互斥，后声明者覆盖。 */
    val lineHeightSp: Float? = null,
    val lineHeightMultiplier: Float? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikeThrough: Boolean = false,
    /** "left" / "center" / "right" */
    val align: String? = null,
)

internal fun htmlInlineStyleHasSpan(style: HtmlInlineStyle): Boolean =
    style.color != null || style.background != null || style.fontSizeSp != null || style.bold || style.italic || style.underline || style.strikeThrough

internal fun mergeHtmlInlineStyle(base: HtmlInlineStyle, overlay: HtmlInlineStyle): HtmlInlineStyle =
    HtmlInlineStyle(
        color = overlay.color ?: base.color,
        background = overlay.background ?: base.background,
        fontSizeSp = overlay.fontSizeSp ?: base.fontSizeSp,
        lineHeightSp = when {
            overlay.lineHeightSp != null || overlay.lineHeightMultiplier != null -> overlay.lineHeightSp
            else -> base.lineHeightSp
        },
        lineHeightMultiplier = when {
            overlay.lineHeightSp != null || overlay.lineHeightMultiplier != null -> overlay.lineHeightMultiplier
            else -> base.lineHeightMultiplier
        },
        bold = base.bold || overlay.bold,
        italic = base.italic || overlay.italic,
        underline = base.underline || overlay.underline,
        strikeThrough = base.strikeThrough || overlay.strikeThrough,
        align = overlay.align ?: base.align,
    )

private val HTML_NAMED_COLORS = mapOf(
    "black" to 0xFF000000.toInt(),
    "white" to 0xFFFFFFFF.toInt(),
    "red" to 0xFFFF0000.toInt(),
    "green" to 0xFF008000.toInt(),
    "blue" to 0xFF0000FF.toInt(),
    "yellow" to 0xFFFFFF00.toInt(),
    "orange" to 0xFFFFA500.toInt(),
    "purple" to 0xFF800080.toInt(),
    "gray" to 0xFF808080.toInt(),
    "grey" to 0xFF808080.toInt(),
    "lightgray" to 0xFFD3D3D3.toInt(),
    "lightgrey" to 0xFFD3D3D3.toInt(),
    "darkgray" to 0xFFA9A9A9.toInt(),
    "darkgrey" to 0xFFA9A9A9.toInt(),
    "silver" to 0xFFC0C0C0.toInt(),
    "navy" to 0xFF000080.toInt(),
    "teal" to 0xFF008080.toInt(),
    "maroon" to 0xFF800000.toInt(),
    "olive" to 0xFF808000.toInt(),
    "lime" to 0xFF00FF00.toInt(),
    "aqua" to 0xFF00FFFF.toInt(),
    "fuchsia" to 0xFFFF00FF.toInt(),
)

internal fun parseCssColorValue(raw: String?): Int? {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return null
    HTML_NAMED_COLORS[value]?.let { return it }
    if (value.startsWith("#")) {
        val hex = value.substring(1)
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return when (hex.length) {
            3 -> {
                val r = hex[0].digitToInt(16) * 17
                val g = hex[1].digitToInt(16) * 17
                val b = hex[2].digitToInt(16) * 17
                0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            6 -> (0xFF000000.toInt() or hex.toInt(16))
            8 -> {
                // CSS #RRGGBBAA -> ARGB
                val rgb = hex.substring(0, 6).toInt(16)
                val alpha = hex.substring(6, 8).toInt(16)
                (alpha shl 24) or rgb
            }
            else -> null
        }
    }
    val rgb = Regex("^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})(?:\\s*,\\s*([0-9]*\\.?[0-9]+))?\\s*\\)$").matchEntire(value) ?: return null
    val r = rgb.groupValues[1].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
    val g = rgb.groupValues[2].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
    val b = rgb.groupValues[3].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
    val alpha = rgb.groupValues[4].toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let { (it * 255).toInt().coerceIn(0, 255) } ?: 255
    return (alpha shl 24) or (r shl 16) or (g shl 8) or b
}

internal fun parseCssFontSizeSp(raw: String?): Float? {
    val matched = Regex("^(\\d+(?:\\.\\d+)?)(px|pt|sp)$").matchEntire(raw?.trim()?.lowercase().orEmpty()) ?: return null
    val number = matched.groupValues[1].toFloatOrNull() ?: return null
    val size = when (matched.groupValues[2]) {
        "px" -> number
        "pt" -> number * 4f / 3f
        "sp" -> number
        else -> return null
    }
    if (!size.isFinite()) return null
    return size.coerceIn(8f, 48f)
}

internal fun parseCssLineHeightSp(raw: String?): Float? {
    val matched = Regex("^(\\d+(?:\\.\\d+)?)(px|pt|sp)$").matchEntire(raw?.trim()?.lowercase().orEmpty()) ?: return null
    val number = matched.groupValues[1].toFloatOrNull() ?: return null
    val size = when (matched.groupValues[2]) {
        "px" -> number
        "pt" -> number * 4f / 3f
        "sp" -> number
        else -> return null
    }
    if (!size.isFinite()) return null
    return size.coerceIn(10f, 72f)
}

internal fun parseCssLineHeightMultiplier(raw: String?): Float? {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return null
    val number = if (value.endsWith("%")) {
        value.dropLast(1).toFloatOrNull()?.div(100f)
    } else {
        if (Regex("^\\d+(?:\\.\\d+)?$").matchEntire(value) == null) return null
        value.toFloatOrNull()
    } ?: return null
    if (!number.isFinite()) return null
    return number.takeIf { it in 0.8f..3.0f }
}

internal fun parseHtmlStyleAttribute(raw: String?): HtmlInlineStyle {
    var style = HtmlInlineStyle()
    raw.orEmpty().split(';').forEach { declaration ->
        val colon = declaration.indexOf(':')
        if (colon <= 0) return@forEach
        val key = declaration.substring(0, colon).trim().lowercase()
        val value = declaration.substring(colon + 1).trim().lowercase()
            .substringBefore("!important").trim()
        when (key) {
            "color" -> parseCssColorValue(value)?.let { style = style.copy(color = it) }
            "background-color", "background" -> parseCssColorValue(value)?.let { style = style.copy(background = it) }
            "font-size" -> parseCssFontSizeSp(value)?.let { style = style.copy(fontSizeSp = it) }
            "line-height" -> {
                val absolute = parseCssLineHeightSp(value)
                if (absolute != null) {
                    style = style.copy(lineHeightSp = absolute, lineHeightMultiplier = null)
                } else {
                    val multiplier = parseCssLineHeightMultiplier(value)
                    if (multiplier != null) style = style.copy(lineHeightSp = null, lineHeightMultiplier = multiplier)
                }
            }
            "font-weight" -> {
                val weight = value.toIntOrNull()
                if (value == "bold" || value == "bolder" || (weight != null && weight >= 600)) {
                    style = style.copy(bold = true)
                }
            }
            "font-style" -> if (value == "italic" || value == "oblique") {
                style = style.copy(italic = true)
            }
            "text-decoration", "text-decoration-line" -> {
                if (value.contains("underline")) style = style.copy(underline = true)
                if (value.contains("line-through")) style = style.copy(strikeThrough = true)
            }
            "text-align" -> {
                val align = when (value) {
                    "left", "start" -> "left"
                    "center" -> "center"
                    "right", "end" -> "right"
                    else -> null
                }
                if (align != null) style = style.copy(align = align)
            }
        }
    }
    return style
}
