package com.dshhandheld.app

import kotlin.math.roundToInt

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
    /** 表格单元格 vertical-align："top" / "middle" / "bottom" */
    val verticalAlign: String? = null,
    /** 表格 caption-side："top" / "bottom"。 */
    val captionSide: String? = null,
    /** 列表项符号："disc" / "circle" / "square" / "none"（当前用于无序列表）。 */
    val listStyleType: String? = null,
    /** CSS padding（px/pt/sp→dp 值，0..48；仅表格单元格使用；未设字段走默认 8/6dp）。 */
    val paddingTopDp: Float? = null,
    val paddingRightDp: Float? = null,
    val paddingBottomDp: Float? = null,
    val paddingLeftDp: Float? = null,
    /** 表格单元格边框宽度/颜色（px/pt/sp→dp 0..8；border-style none/hidden 置 0）；side 字段覆盖对应边。 */
    val borderWidthDp: Float? = null,
    val borderColor: Int? = null,
    val borderTopWidthDp: Float? = null,
    val borderRightWidthDp: Float? = null,
    val borderBottomWidthDp: Float? = null,
    val borderLeftWidthDp: Float? = null,
    val borderTopColor: Int? = null,
    val borderRightColor: Int? = null,
    val borderBottomColor: Int? = null,
    val borderLeftColor: Int? = null,
    /** 各边 border-style：solid/dashed/dotted/none（其余样式按 solid 近似）。 */
    val borderTopStyle: String? = null,
    val borderRightStyle: String? = null,
    val borderBottomStyle: String? = null,
    val borderLeftStyle: String? = null,
    /** CSS font-family 为等宽族（monospace/Menlo/Consolas 等）时使用代码字体。 */
    val monospace: Boolean = false,
    /** 绝对 letter-spacing（px/pt/sp/em/rem），限制在 -2..20sp。 */
    val letterSpacingSp: Float? = null,
    /** CSS display:none（或元素 hidden 属性）→ 不渲染该元素及其子树。 */
    val hidden: Boolean = false,
)

internal fun htmlInlineStyleHasSpan(style: HtmlInlineStyle): Boolean =
    style.color != null || style.background != null || style.fontSizeSp != null || style.bold || style.italic || style.underline || style.strikeThrough || style.monospace || style.letterSpacingSp != null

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
        verticalAlign = overlay.verticalAlign ?: base.verticalAlign,
        captionSide = overlay.captionSide ?: base.captionSide,
        listStyleType = overlay.listStyleType ?: base.listStyleType,
        paddingTopDp = overlay.paddingTopDp ?: base.paddingTopDp,
        paddingRightDp = overlay.paddingRightDp ?: base.paddingRightDp,
        paddingBottomDp = overlay.paddingBottomDp ?: base.paddingBottomDp,
        paddingLeftDp = overlay.paddingLeftDp ?: base.paddingLeftDp,
        borderWidthDp = overlay.borderWidthDp ?: base.borderWidthDp,
        borderColor = overlay.borderColor ?: base.borderColor,
        borderTopWidthDp = overlay.borderTopWidthDp ?: base.borderTopWidthDp,
        borderRightWidthDp = overlay.borderRightWidthDp ?: base.borderRightWidthDp,
        borderBottomWidthDp = overlay.borderBottomWidthDp ?: base.borderBottomWidthDp,
        borderLeftWidthDp = overlay.borderLeftWidthDp ?: base.borderLeftWidthDp,
        borderTopColor = overlay.borderTopColor ?: base.borderTopColor,
        borderRightColor = overlay.borderRightColor ?: base.borderRightColor,
        borderBottomColor = overlay.borderBottomColor ?: base.borderBottomColor,
        borderLeftColor = overlay.borderLeftColor ?: base.borderLeftColor,
        borderTopStyle = overlay.borderTopStyle ?: base.borderTopStyle,
        borderRightStyle = overlay.borderRightStyle ?: base.borderRightStyle,
        borderBottomStyle = overlay.borderBottomStyle ?: base.borderBottomStyle,
        borderLeftStyle = overlay.borderLeftStyle ?: base.borderLeftStyle,
        monospace = base.monospace || overlay.monospace,
        letterSpacingSp = overlay.letterSpacingSp ?: base.letterSpacingSp,
        hidden = base.hidden || overlay.hidden,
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
    "cyan" to 0xFF00FFFF.toInt(),
    "magenta" to 0xFFFF00FF.toInt(),
    "darkgreen" to 0xFF006400.toInt(),
    "darkblue" to 0xFF00008B.toInt(),
    "darkred" to 0xFF8B0000.toInt(),
    "lightblue" to 0xFFADD8E6.toInt(),
    "pink" to 0xFFFFC0CB.toInt(),
    "hotpink" to 0xFFFF69B4.toInt(),
    "lightpink" to 0xFFFFB6C1.toInt(),
    "gold" to 0xFFFFD700.toInt(),
    "brown" to 0xFFA52A2A.toInt(),
    "darkorange" to 0xFFFF8C00.toInt(),
    "coral" to 0xFFFF7F50.toInt(),
    "crimson" to 0xFFDC143C.toInt(),
    "tomato" to 0xFFFF6347.toInt(),
    "salmon" to 0xFFFA8072.toInt(),
    "skyblue" to 0xFF87CEEB.toInt(),
    "steelblue" to 0xFF4682B4.toInt(),
    "royalblue" to 0xFF4169E1.toInt(),
    "dodgerblue" to 0xFF1E90FF.toInt(),
    "turquoise" to 0xFF40E0D0.toInt(),
    "mediumseagreen" to 0xFF3CB371.toInt(),
    "seagreen" to 0xFF2E8B57.toInt(),
    "forestgreen" to 0xFF228B22.toInt(),
    "lightgreen" to 0xFF90EE90.toInt(),
    "yellowgreen" to 0xFF9ACD32.toInt(),
    "khaki" to 0xFFF0E68C.toInt(),
    "plum" to 0xFFDDA0DD.toInt(),
    "orchid" to 0xFFDA70D6.toInt(),
    "violet" to 0xFFEE82EE.toInt(),
    "indigo" to 0xFF4B0082.toInt(),
    "beige" to 0xFFF5F5DC.toInt(),
    "ivory" to 0xFFFFFFF0.toInt(),
    "wheat" to 0xFFF5DEB3.toInt(),
    "tan" to 0xFFD2B48C.toInt(),
    "chocolate" to 0xFFD2691E.toInt(),
    "sienna" to 0xFFA0522D.toInt(),
    "peru" to 0xFFCD853F.toInt(),
    "lavender" to 0xFFE6E6FA.toInt(),
    "lightyellow" to 0xFFFFFFE0.toInt(),
    "lightcyan" to 0xFFE0FFFF.toInt(),
    "dimgray" to 0xFF696969.toInt(),
    "dimgrey" to 0xFF696969.toInt(),
    "slategray" to 0xFF708090.toInt(),
    "slategrey" to 0xFF708090.toInt(),
    "darkslategray" to 0xFF2F4F4F.toInt(),
    "darkslategrey" to 0xFF2F4F4F.toInt(),
)

internal fun parseCssColorValue(raw: String?): Int? {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return null
    HTML_NAMED_COLORS[value]?.let { return it }
    if (value == "transparent") return 0x00000000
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
    val open = value.indexOf('(')
    if (open <= 0 || !value.endsWith(")")) return null
    val function = value.substring(0, open).trim()
    val inner = value.substring(open + 1, value.length - 1).trim()
    if (inner.isEmpty() || '(' in inner || ')' in inner) return null
    val slashParts = inner.split('/')
    if (slashParts.size > 2) return null
    val channelText = slashParts[0].trim()
    val slashAlpha = slashParts.getOrNull(1)?.trim()
    val commaStyle = channelText.contains(',')
    val tokens = if (commaStyle) channelText.split(',').map { it.trim() } else channelText.split(Regex("\\s+"))
    if (tokens.any { it.isEmpty() }) return null
    val channels = tokens.take(3)
    if (channels.size != 3) return null
    val alphaText = when {
        tokens.size == 4 -> tokens[3]
        tokens.size > 4 -> return null
        else -> slashAlpha
    }
    val alpha = if (alphaText == null) 255 else parseCssAlphaValue(alphaText) ?: return null
    return when (function) {
        "rgb", "rgba" -> {
            val r = parseCssRgbChannel(channels[0]) ?: return null
            val g = parseCssRgbChannel(channels[1]) ?: return null
            val b = parseCssRgbChannel(channels[2]) ?: return null
            (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        "hsl", "hsla" -> {
            val hue = parseCssHue(channels[0]) ?: return null
            val saturation = parseCssPercent(channels[1]) ?: return null
            val lightness = parseCssPercent(channels[2]) ?: return null
            val rgb = cssHslToRgb(hue, saturation, lightness) ?: return null
            (alpha shl 24) or (rgb.first shl 16) or (rgb.second shl 8) or rgb.third
        }
        else -> null
    }
}

private fun parseCssAlphaValue(raw: String): Int? {
    val text = raw.trim()
    if (text.endsWith("%")) {
        val percent = text.dropLast(1).trim().toDoubleOrNull() ?: return null
        if (percent !in 0.0..100.0) return null
        return (percent / 100.0 * 255.0).toInt().coerceIn(0, 255)
    }
    val number = text.toDoubleOrNull() ?: return null
    if (number !in 0.0..1.0) return null
    return (number * 255.0).toInt().coerceIn(0, 255)
}

private fun parseCssRgbChannel(raw: String): Int? {
    val text = raw.trim()
    if (text.endsWith("%")) {
        val percent = text.dropLast(1).trim().toDoubleOrNull() ?: return null
        if (percent !in 0.0..100.0) return null
        return (percent / 100.0 * 255.0).toInt().coerceIn(0, 255)
    }
    val number = text.toDoubleOrNull() ?: return null
    if (number !in 0.0..255.0) return null
    return number.roundToInt().coerceIn(0, 255)
}

private fun parseCssPercent(raw: String): Double? {
    val text = raw.trim()
    if (!text.endsWith("%")) return null
    val percent = text.dropLast(1).trim().toDoubleOrNull() ?: return null
    if (percent !in 0.0..100.0) return null
    return percent / 100.0
}

private fun parseCssHue(raw: String): Double? {
    val text = raw.trim()
    val match = Regex("^([+-]?\\d+(?:\\.\\d+)?)(deg|grad|rad|turn)?$").matchEntire(text) ?: return null
    val number = match.groupValues[1].toDoubleOrNull() ?: return null
    val degrees = when (match.groupValues[2]) {
        "", "deg" -> number
        "grad" -> number * 0.9
        "rad" -> number * 180.0 / Math.PI
        "turn" -> number * 360.0
        else -> return null
    }
    if (!degrees.isFinite()) return null
    return ((degrees % 360.0) + 360.0) % 360.0
}

private fun cssHslToRgb(hue: Double, saturation: Double, lightness: Double): Triple<Int, Int, Int>? {
    if (saturation !in 0.0..1.0 || lightness !in 0.0..1.0 || hue !in 0.0..360.0) return null
    if (saturation == 0.0) {
        val value = (lightness * 255.0).roundToInt().coerceIn(0, 255)
        return Triple(value, value, value)
    }
    val h = hue / 360.0
    val q = if (lightness < 0.5) lightness * (1.0 + saturation) else lightness + saturation - lightness * saturation
    val p = 2.0 * lightness - q
    fun channel(t0: Double): Double {
        var t = t0
        if (t < 0.0) t += 1.0
        if (t > 1.0) t -= 1.0
        return when {
            t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
            t < 0.5 -> q
            t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
            else -> p
        }
    }
    val r = (channel(h + 1.0 / 3.0) * 255.0).roundToInt().coerceIn(0, 255)
    val g = (channel(h) * 255.0).roundToInt().coerceIn(0, 255)
    val b = (channel(h - 1.0 / 3.0) * 255.0).roundToInt().coerceIn(0, 255)
    return Triple(r, g, b)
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

/** 常见等宽 font-family 检测（monospace/代码字体族）；其它族返回 false。 */
internal fun isMonospaceFontFamily(raw: String?): Boolean {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return false
    return listOf("monospace", "mono", "courier", "consolas", "menlo", "monaco", "source code", "fira code", "ui-monospace", "dejavu sans mono")
        .any { value.contains(it) }
}

/** CSS letter-spacing：支持 px/pt/sp/em/rem（em 相对当前字号，rem 相对 16sp）与 0；限制 -2..20sp。 */
internal fun parseCssLetterSpacingSp(raw: String?, fontSizeSp: Float = 14f): Float? {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty() || value == "normal") return null
    val match = Regex("^([+-]?\\d+(?:\\.\\d+)?)(px|pt|sp|em|rem)?$").matchEntire(value) ?: return null
    val number = match.groupValues[1].toFloatOrNull() ?: return null
    val size = when (match.groupValues[2]) {
        "", "px" -> number
        "pt" -> number * 4f / 3f
        "sp" -> number
        "em" -> number * fontSizeSp
        "rem" -> number * 16f
        else -> return null
    }
    if (!size.isFinite()) return null
    return size.coerceIn(-2f, 20f)
}



/** CSS padding 长度：px/sp 原值、pt 转 4/3，支持 0；限制 0..48，其余单位/百分比/负值忽略。 */
private fun parseCssPaddingToken(raw: String?): Float? {
    val text = raw?.trim()?.lowercase().orEmpty()
    if (text == "0") return 0f
    val matched = Regex("^([0-9]+(?:\\.[0-9]+)?)(px|pt|sp)$").matchEntire(text) ?: return null
    val number = matched.groupValues[1].toFloatOrNull() ?: return null
    val value = when (matched.groupValues[2]) {
        "px", "sp" -> number
        "pt" -> number * 4f / 3f
        else -> return null
    }
    if (!value.isFinite()) return null
    return value.coerceIn(0f, 48f)
}

/** 解析 CSS padding 简写（1..4 个长度）；任何 token 非法则返回 null。 */
private fun parseCssPaddingShorthand(raw: String): List<Float>? {
    val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty() || tokens.size > 4) return null
    val values = tokens.map { parseCssPaddingToken(it) ?: return null }
    return values
}


/** CSS border 宽度：px/sp 原值、pt×4/3、0；限制 0..8；thin=1 medium=2 thick=4（CSS 近似）。 */
private fun parseCssBorderWidthDp(raw: String?): Float? {
    val text = raw?.trim()?.lowercase().orEmpty()
    when (text) {
        "thin" -> return 1f
        "medium" -> return 2f
        "thick" -> return 4f
    }
    if (text == "0") return 0f
    val matched = Regex("^([0-9]+(?:\\.[0-9]+)?)(px|pt|sp)$").matchEntire(text) ?: return null
    val number = matched.groupValues[1].toFloatOrNull() ?: return null
    val value = when (matched.groupValues[2]) {
        "px", "sp" -> number
        "pt" -> number * 4f / 3f
        else -> return null
    }
    if (!value.isFinite()) return null
    return value.coerceIn(0f, 8f)
}


/** 解析 border-width 简写（1..4 个宽度）；任何 token 非法返回 null。 */
private fun parseCssBorderWidthShorthand(raw: String): List<Float>? {
    val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty() || tokens.size > 4) return null
    val values = tokens.map { parseCssBorderWidthDp(it) ?: return null }
    return values
}

/** CSS 分词：空白分隔，括号内空格合并为一个 token（rgb(...) 等）。 */
private fun splitCssValueTokens(raw: String): List<String> {
    val rawTokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (rawTokens.isEmpty()) return emptyList()
    val tokens = ArrayList<String>(rawTokens.size)
    var i = 0
    while (i < rawTokens.size) {
        var token = rawTokens[i]
        if (token.contains('(') && !token.contains(')')) {
            while (i + 1 < rawTokens.size && !token.contains(')')) {
                i++
                token += " " + rawTokens[i]
            }
        }
        tokens += token
        i++
    }
    return tokens
}

/** 解析 border-color 简写（1..4 个颜色）；任何 token 非法返回 null。 */
private fun parseCssBorderColorShorthand(raw: String): List<Int>? {
    val tokens = splitCssValueTokens(raw)
    if (tokens.isEmpty() || tokens.size > 4) return null
    return tokens.map { parseCssColorValue(it) ?: return null }
}

/** 归一化 border-style token：none/hidden → none，dashed/dotted → 保留，其余合法线型按 solid 近似；非法返回 null。 */
private fun parseCssBorderStyleToken(raw: String): String? = when (raw.trim().lowercase()) {
    "none", "hidden" -> "none"
    "dashed" -> "dashed"
    "dotted" -> "dotted"
    "solid", "double", "groove", "ridge", "inset", "outset" -> "solid"
    else -> null
}

/** 解析 border-style 简写（1..4 个线型）；任何 token 非法返回 null。 */
private fun parseCssBorderStyleShorthand(raw: String): List<String>? {
    val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty() || tokens.size > 4) return null
    return tokens.map { parseCssBorderStyleToken(it) ?: return null }
}

/** 解析 border 简写：识别宽度、颜色与样式；none/hidden 使整条边框不可见（宽度 0）。 */
private fun parseCssBorderShorthand(raw: String): Triple<Float?, Int?, String?>? {
    val tokens = splitCssValueTokens(raw)
    if (tokens.isEmpty()) return null
    var width: Float? = null
    var color: Int? = null
    var borderStyle: String? = null
    var styleRecognized = false
    var none = false
    for (token in tokens) {
        val lower = token.lowercase()
        val styleToken = parseCssBorderStyleToken(lower)
        when {
            styleToken != null -> {
                styleRecognized = true
                if (borderStyle == null || borderStyle == "solid") borderStyle = styleToken
                if (styleToken == "none") none = true
            }
            else -> {
                val w = parseCssBorderWidthDp(token)
                if (w != null && width == null) { width = w; continue }
                val c = parseCssColorValue(token)
                if (c != null && color == null) { color = c; continue }
            }
        }
    }
    if (!styleRecognized && width == null && color == null) return null
    if (none) { width = 0f; borderStyle = "none" }
    return Triple(width, color, borderStyle)
}

/** 旧式 HTML align 属性（left/start、center、right/end）归一化为 inline style 的 align 值。 */
internal fun htmlLegacyAlignAttribute(raw: String?): String? = when (raw?.trim()?.lowercase()) {
    "left", "start" -> "left"
    "center" -> "center"
    "right", "end" -> "right"
    else -> null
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
            "font-family" -> if (isMonospaceFontFamily(value)) style = style.copy(monospace = true)
            "letter-spacing" -> parseCssLetterSpacingSp(value, style.fontSizeSp ?: 14f)?.let { style = style.copy(letterSpacingSp = it) }
            "display" -> if (value == "none") style = style.copy(hidden = true)
            "visibility" -> if (value == "hidden" || value == "collapse") style = style.copy(hidden = true)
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
            "vertical-align" -> {
                val value = when {
                    value.contains("middle") || value.contains("center") -> "middle"
                    value.contains("bottom") -> "bottom"
                    value.contains("top") -> "top"
                    else -> null
                }
                if (value != null) style = style.copy(verticalAlign = value)
            }
            "caption-side" -> when (value) {
                "top", "bottom" -> style = style.copy(captionSide = value)
            }
            "list-style-type" -> when (value) {
                "disc", "circle", "square", "none" -> style = style.copy(listStyleType = value)
            }
            "padding" -> {
                val parsed = parseCssPaddingShorthand(value)
                if (parsed != null) {
                    val top = parsed[0]
                    val right = parsed.getOrElse(1) { top }
                    val bottom = parsed.getOrElse(2) { top }
                    val left = parsed.getOrElse(3) { right }
                    style = style.copy(paddingTopDp = top, paddingRightDp = right, paddingBottomDp = bottom, paddingLeftDp = left)
                }
            }
            "padding-top" -> parseCssPaddingToken(value)?.let { style = style.copy(paddingTopDp = it) }
            "padding-right" -> parseCssPaddingToken(value)?.let { style = style.copy(paddingRightDp = it) }
            "padding-bottom" -> parseCssPaddingToken(value)?.let { style = style.copy(paddingBottomDp = it) }
            "padding-left" -> parseCssPaddingToken(value)?.let { style = style.copy(paddingLeftDp = it) }
            "border" -> parseCssBorderShorthand(value)?.let { (width, color, borderStyle) ->
                style = style.copy(
                    borderWidthDp = width ?: style.borderWidthDp,
                    borderColor = color ?: style.borderColor,
                    borderTopWidthDp = null,
                    borderRightWidthDp = null,
                    borderBottomWidthDp = null,
                    borderLeftWidthDp = null,
                    borderTopColor = null,
                    borderRightColor = null,
                    borderBottomColor = null,
                    borderLeftColor = null,
                    borderTopStyle = borderStyle,
                    borderRightStyle = borderStyle,
                    borderBottomStyle = borderStyle,
                    borderLeftStyle = borderStyle,
                )
            }
            "border-top", "border-right", "border-bottom", "border-left" -> parseCssBorderShorthand(value)?.let { (width, color, borderStyle) ->
                style = style.copy(
                    borderTopWidthDp = if (key == "border-top") width ?: style.borderTopWidthDp else style.borderTopWidthDp,
                    borderRightWidthDp = if (key == "border-right") width ?: style.borderRightWidthDp else style.borderRightWidthDp,
                    borderBottomWidthDp = if (key == "border-bottom") width ?: style.borderBottomWidthDp else style.borderBottomWidthDp,
                    borderLeftWidthDp = if (key == "border-left") width ?: style.borderLeftWidthDp else style.borderLeftWidthDp,
                    borderTopColor = if (key == "border-top") color ?: style.borderTopColor else style.borderTopColor,
                    borderRightColor = if (key == "border-right") color ?: style.borderRightColor else style.borderRightColor,
                    borderBottomColor = if (key == "border-bottom") color ?: style.borderBottomColor else style.borderBottomColor,
                    borderLeftColor = if (key == "border-left") color ?: style.borderLeftColor else style.borderLeftColor,
                    borderTopStyle = if (key == "border-top") borderStyle ?: style.borderTopStyle else style.borderTopStyle,
                    borderRightStyle = if (key == "border-right") borderStyle ?: style.borderRightStyle else style.borderRightStyle,
                    borderBottomStyle = if (key == "border-bottom") borderStyle ?: style.borderBottomStyle else style.borderBottomStyle,
                    borderLeftStyle = if (key == "border-left") borderStyle ?: style.borderLeftStyle else style.borderLeftStyle,
                )
            }
            "border-width" -> parseCssBorderWidthShorthand(value)?.let { widths ->
                val top = widths[0]
                val right = widths.getOrElse(1) { top }
                val bottom = widths.getOrElse(2) { top }
                val left = widths.getOrElse(3) { right }
                style = style.copy(
                    borderWidthDp = top,
                    borderTopWidthDp = top,
                    borderRightWidthDp = right,
                    borderBottomWidthDp = bottom,
                    borderLeftWidthDp = left,
                )
            }
            "border-top-width" -> parseCssBorderWidthDp(value)?.let { style = style.copy(borderTopWidthDp = it) }
            "border-right-width" -> parseCssBorderWidthDp(value)?.let { style = style.copy(borderRightWidthDp = it) }
            "border-bottom-width" -> parseCssBorderWidthDp(value)?.let { style = style.copy(borderBottomWidthDp = it) }
            "border-left-width" -> parseCssBorderWidthDp(value)?.let { style = style.copy(borderLeftWidthDp = it) }
            "border-color" -> parseCssBorderColorShorthand(value)?.let { colors ->
                val top = colors[0]
                val right = colors.getOrElse(1) { top }
                val bottom = colors.getOrElse(2) { top }
                val left = colors.getOrElse(3) { right }
                style = style.copy(
                    borderColor = top,
                    borderTopColor = if (colors.size == 1) null else top,
                    borderRightColor = if (colors.size == 1) null else right,
                    borderBottomColor = if (colors.size == 1) null else bottom,
                    borderLeftColor = if (colors.size == 1) null else left,
                )
            }
            "border-top-color" -> parseCssColorValue(value)?.let { style = style.copy(borderTopColor = it) }
            "border-right-color" -> parseCssColorValue(value)?.let { style = style.copy(borderRightColor = it) }
            "border-bottom-color" -> parseCssColorValue(value)?.let { style = style.copy(borderBottomColor = it) }
            "border-left-color" -> parseCssColorValue(value)?.let { style = style.copy(borderLeftColor = it) }
            "border-top-style" -> parseCssBorderStyleToken(value)?.let { token ->
                val none = token == "none"
                style = style.copy(borderTopStyle = token, borderTopWidthDp = if (none) 0f else style.borderTopWidthDp)
            }
            "border-right-style" -> parseCssBorderStyleToken(value)?.let { token ->
                val none = token == "none"
                style = style.copy(borderRightStyle = token, borderRightWidthDp = if (none) 0f else style.borderRightWidthDp)
            }
            "border-bottom-style" -> parseCssBorderStyleToken(value)?.let { token ->
                val none = token == "none"
                style = style.copy(borderBottomStyle = token, borderBottomWidthDp = if (none) 0f else style.borderBottomWidthDp)
            }
            "border-left-style" -> parseCssBorderStyleToken(value)?.let { token ->
                val none = token == "none"
                style = style.copy(borderLeftStyle = token, borderLeftWidthDp = if (none) 0f else style.borderLeftWidthDp)
            }
            "border-style" -> parseCssBorderStyleShorthand(value)?.let { styles ->
                val top = styles[0]
                val right = styles.getOrElse(1) { top }
                val bottom = styles.getOrElse(2) { top }
                val left = styles.getOrElse(3) { right }
                val hasNone = styles.any { it == "none" }
                style = style.copy(
                    borderWidthDp = if (hasNone) 0f else style.borderWidthDp,
                    borderTopWidthDp = if (hasNone) 0f else style.borderTopWidthDp,
                    borderRightWidthDp = if (hasNone) 0f else style.borderRightWidthDp,
                    borderBottomWidthDp = if (hasNone) 0f else style.borderBottomWidthDp,
                    borderLeftWidthDp = if (hasNone) 0f else style.borderLeftWidthDp,
                    borderTopStyle = top,
                    borderRightStyle = right,
                    borderBottomStyle = bottom,
                    borderLeftStyle = left,
                )
            }
        }
    }
    return style
}
