package com.dshhandheld.app

import org.jsoup.nodes.Element
import java.util.Locale

/*
 * HTML 预览的安全样式表子集（无 JS/CSS 引擎）：
 *  - 选择器：标签 / .class / #id 连写复合，以及后代（空格）、直接子代（>）、相邻兄弟（+）、通用兄弟（~）组合；
 *    支持结构伪类 :first-child / :last-child / :only-child / :empty；
 *    支持属性选择器 [attr]、[attr=value]、[attr~=value]、[attr|=value]、[attr^=value]、[attr$=value]、[attr*=value] 与 i/s 大小写标志；
 *  - 不支持其他伪类（含函数伪类）、通配符（*）、属性选择器中的未支持操作符与 @media 等 at-rule；
 *  - 声明文本仅由 parseHtmlStyleAttribute 消费白名单属性（颜色/背景/粗斜体/下划线/删除线/对齐），
 *    其余声明保留在 style 属性中但不执行（url()/expression()/var() 均被忽略）；
 *  - 级联：按 specificity 升序、同权重按出现顺序拼接（伪类按 class 计 10 分）；原有内联 style 最后覆盖；
 *  - 继承：父级有效样式中的 color / font-weight / font-style / text-decoration / text-align 下传到子元素
 *    （background 不继承；子级自身声明覆盖继承值）。
 */

internal data class HtmlCssAttribute(
    val name: String,
    val operator: String? = null,
    val value: String? = null,
    val caseInsensitive: Boolean = false,
)

internal data class HtmlCssCompound(
    val tag: String?,
    val id: String?,
    val classes: List<String>,
    val pseudos: List<String> = emptyList(),
    val attributes: List<HtmlCssAttribute> = emptyList(),
) {
    fun matches(element: Element): Boolean {
        if (tag != null && element.tagName().lowercase() != tag) return false
        if (id != null && element.id() != id) return false
        if (classes.isNotEmpty()) {
            val present = element.classNames()
            if (!classes.all { it in present }) return false
        }
        if (pseudos.isNotEmpty() && !matchesPseudos(element)) return false
        if (attributes.isNotEmpty() && !matchesAttributes(element)) return false
        return true
    }

    private fun matchesAttributes(element: Element): Boolean = attributes.all { attr ->
        if (!element.hasAttr(attr.name)) return@all false
        val operator = attr.operator ?: return@all true
        val expected = attr.value.orEmpty()
        val rawActual = element.attr(attr.name)
        val actual = if (attr.caseInsensitive) rawActual.lowercase(Locale.ROOT) else rawActual
        val wanted = if (attr.caseInsensitive) expected.lowercase(Locale.ROOT) else expected
        when (operator) {
            "=" -> actual == wanted
            "~=" -> wanted.isNotEmpty() && actual.split(Regex("\\s+")).any { it == wanted }
            "|=" -> wanted.isNotEmpty() && (actual == wanted || actual.startsWith(wanted + "-"))
            "^=" -> wanted.isNotEmpty() && actual.startsWith(wanted)
            "$=" -> wanted.isNotEmpty() && actual.endsWith(wanted)
            "*=" -> wanted.isNotEmpty() && actual.contains(wanted)
            else -> false
        }
    }

    private fun matchesPseudos(element: Element): Boolean {
        val parent = element.parent()
        val index = element.elementSiblingIndex()
        return pseudos.all { pseudo ->
            when (pseudo) {
                "first-child" -> index == 0
                "last-child" -> parent != null && index == parent.children().size - 1
                "only-child" -> parent != null && parent.children().size == 1
                "empty" -> element.children().isEmpty() && element.text().isEmpty()
                else -> false
            }
        }
    }

    val specificity: Int
        get() = (if (id != null) 100 else 0) + (classes.size + pseudos.size + attributes.size) * 10 + (if (tag != null) 1 else 0)
}

/** combinatorFromPrev: null（首个复合选择器）、" "（后代）或 ">"（直接子代）。 */
internal data class HtmlCssPart(
    val compound: HtmlCssCompound,
    val combinatorFromPrev: String?,
)

internal data class HtmlCssSelector(
    val parts: List<HtmlCssPart>,
    val specificity: Int,
) {
    fun matches(element: Element): Boolean {
        if (parts.isEmpty()) return false
        if (!parts.last().compound.matches(element)) return false
        var current: Element = element
        var index = parts.lastIndex - 1
        while (index >= 0) {
            val combinator = parts[index + 1].combinatorFromPrev
            when (combinator) {
                ">" -> {
                    val parent = current.parent() ?: return false
                    if (!parts[index].compound.matches(parent)) return false
                    current = parent
                }
                "+" -> {
                    val sibling = previousElementSibling(current) ?: return false
                    if (!parts[index].compound.matches(sibling)) return false
                    current = sibling
                }
                "~" -> {
                    var sibling = previousElementSibling(current)
                    var found: Element? = null
                    while (sibling != null) {
                        if (parts[index].compound.matches(sibling)) {
                            found = sibling
                            break
                        }
                        sibling = previousElementSibling(sibling)
                    }
                    if (found == null) return false
                    current = found
                }
                else -> {
                    var ancestor: Element? = current.parent()
                    var found: Element? = null
                    while (ancestor != null) {
                        if (parts[index].compound.matches(ancestor)) {
                            found = ancestor
                            break
                        }
                        ancestor = ancestor.parent()
                    }
                    if (found == null) return false
                    current = found
                }
            }
            index--
        }
        return true
    }

    private fun previousElementSibling(element: Element): Element? {
        val parent = element.parent() ?: return null
        val index = element.elementSiblingIndex()
        return if (index > 0) parent.children()[index - 1] else null
    }
}

internal data class HtmlCssRule(
    val selectors: List<HtmlCssSelector>,
    val declarations: String,
    val order: Int,
)

private val HTML_CSS_SUPPORTED_PSEUDOS = setOf("first-child", "last-child", "only-child", "empty")

private fun unescapeCssAttributeValue(raw: String): String = Regex("""\\(.)""").replace(raw) { it.groupValues[1] }

private fun parseHtmlCssAttribute(raw: String): HtmlCssAttribute? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val match = Regex("""^([A-Za-z_][A-Za-z0-9_:-]*)\s*(?:(=|~=|\|=|\^=|\$=|\*=)\s*(?:"((?:[^"\\]|\\.)*)"|'((?:[^'\\]|\\.)*)'|([^\s\]]+)))?(?:\s+([iIsS]))?$""").matchEntire(text) ?: return null
    val operator = match.groupValues[2].takeIf { it.isNotEmpty() }
    val value = when {
        operator == null -> null
        match.groupValues[3].isNotEmpty() -> unescapeCssAttributeValue(match.groupValues[3])
        match.groupValues[4].isNotEmpty() -> unescapeCssAttributeValue(match.groupValues[4])
        else -> match.groupValues[5]
    }
    return HtmlCssAttribute(
        name = match.groupValues[1],
        operator = operator,
        value = value,
        caseInsensitive = match.groupValues[6].equals("i", ignoreCase = true),
    )
}

private fun parseHtmlCssCompound(token: String): HtmlCssCompound? {
    if (token.isEmpty()) return null
    val attributes = ArrayList<HtmlCssAttribute>()
    val rest = StringBuilder()
    var i = 0
    while (i < token.length) {
        val ch = token[i]
        if (ch == '[') {
            var j = i + 1
            var quote: Char? = null
            while (j < token.length) {
                val c = token[j]
                if (quote != null) {
                    if (c == quote && token[j - 1] != '\\') quote = null
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == ']') {
                    break
                }
                j++
            }
            if (j >= token.length) return null
            attributes += parseHtmlCssAttribute(token.substring(i + 1, j)) ?: return null
            i = j + 1
            continue
        }
        rest.append(ch)
        i++
    }
    val baseToken = rest.toString()
    val pseudos = Regex(""":([A-Za-z][A-Za-z0-9-]*)""").findAll(baseToken).map { it.groupValues[1] }.toList()
    if (pseudos.any { it !in HTML_CSS_SUPPORTED_PSEUDOS }) return null
    val base = Regex(""":[A-Za-z][A-Za-z0-9-]*""").replace(baseToken, "")
    if (base.contains(':')) return null
    val tag: String?
    val classes: List<String>
    val id: String?
    if (base.isEmpty()) {
        tag = null
        classes = emptyList()
        id = null
    } else {
        val match = Regex("""^([A-Za-z][A-Za-z0-9-]*)?((?:\.[A-Za-z0-9_-]+)*)((?:#[A-Za-z0-9_-]+)*)$""").matchEntire(base) ?: return null
        tag = match.groupValues[1].lowercase().takeIf { it.isNotEmpty() }
        classes = Regex("""\.[A-Za-z0-9_-]+""").findAll(match.groupValues[2]).map { it.value.substring(1) }.toList()
        id = Regex("""#[A-Za-z0-9_-]+""").findAll(match.groupValues[3]).map { it.value.substring(1) }.lastOrNull()
    }
    if (tag == null && classes.isEmpty() && id == null && pseudos.isEmpty() && attributes.isEmpty()) return null
    return HtmlCssCompound(tag = tag, id = id, classes = classes, pseudos = pseudos, attributes = attributes)
}

private fun parseHtmlCssSelector(raw: String): HtmlCssSelector? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    if (text.any { it == '(' || it == ')' || it == '@' }) return null
    val parts = ArrayList<HtmlCssPart>()
    var pendingCombinator: String? = null
    var i = 0
    while (i < text.length) {
        while (i < text.length && text[i].isWhitespace()) i++
        if (i >= text.length) break
        if (text[i] == '>' || text[i] == '+' || text[i] == '~') {
            if (parts.isEmpty() || pendingCombinator != null) return null
            pendingCombinator = text[i].toString()
            i++
            continue
        }
        val start = i
        var bracketDepth = 0
        var quote: Char? = null
        while (i < text.length) {
            val ch = text[i]
            if (quote != null) {
                if (ch == quote && text[i - 1] != '\\') quote = null
                i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                i++
                continue
            }
            if (ch == '[') {
                bracketDepth++
                i++
                continue
            }
            if (ch == ']') {
                if (bracketDepth > 0) bracketDepth--
                i++
                continue
            }
            if (bracketDepth == 0 && (ch.isWhitespace() || ch == '>' || ch == '+' || ch == '~')) break
            i++
        }
        val compound = parseHtmlCssCompound(text.substring(start, i)) ?: return null
        if (parts.isEmpty()) {
            if (pendingCombinator != null) return null
            parts += HtmlCssPart(compound = compound, combinatorFromPrev = null)
        } else {
            parts += HtmlCssPart(compound = compound, combinatorFromPrev = pendingCombinator ?: " ")
            pendingCombinator = null
        }
    }
    if (pendingCombinator != null || parts.isEmpty()) return null
    return HtmlCssSelector(parts = parts, specificity = parts.sumOf { it.compound.specificity })
}

/** 跳过 @media/@supports/@font-face 等 at-rule 整块与注释，避免其内部规则被误当成普通规则。 */
internal fun stripHtmlCssAtRulesAndComments(css: String): String {
    val out = StringBuilder(css.length)
    var i = 0
    while (i < css.length) {
        if (css.startsWith("/*", i)) {
            val end = css.indexOf("*/", i + 2)
            i = if (end < 0) css.length else end + 2
            continue
        }
        if (css[i] == '@') {
            var j = i + 1
            while (j < css.length && css[j] != ';' && css[j] != '{') j++
            if (j >= css.length) {
                i = j
                continue
            }
            if (css[j] == ';') {
                i = j + 1
                continue
            }
            var depth = 0
            j++
            while (j < css.length) {
                when (css[j]) {
                    '{' -> depth++
                    '}' -> {
                        if (depth == 0) {
                            j++
                            break
                        }
                        depth--
                    }
                }
                j++
            }
            i = j
            continue
        }
        out.append(css[i])
        i++
    }
    return out.toString()
}

internal fun parseHtmlStyleSheet(css: String): List<HtmlCssRule> {
    val withoutComments = stripHtmlCssAtRulesAndComments(css)
    val rules = ArrayList<HtmlCssRule>()
    var order = 0
    Regex("""([^{}]+)\{([^{}]*)\}""").findAll(withoutComments).forEach { match ->
        val selectorText = match.groupValues[1].trim()
        val declarations = match.groupValues[2].trim().trimEnd(';').trim()
        if (selectorText.isEmpty() || declarations.isEmpty()) return@forEach
        val selectors = selectorText.split(',').mapNotNull { parseHtmlCssSelector(it) }
        if (selectors.isEmpty()) return@forEach
        rules += HtmlCssRule(selectors = selectors, declarations = declarations, order = order++)
    }
    return rules
}

/**
 * 收集 :root / html 规则中的 CSS 自定义属性（--name: value）。
 * 仅支持根级变量与 var(--name[, fallback]) 替换；不在选择器层做变量作用域/继承。
 */
internal fun parseHtmlCssCustomProperties(css: String): Map<String, String> {
    val withoutComments = stripHtmlCssAtRulesAndComments(css)
    val vars = LinkedHashMap<String, String>()
    Regex("""([^{}]+)\{([^{}]*)\}""").findAll(withoutComments).forEach { match ->
        val selectors = match.groupValues[1].split(',').map { it.trim().lowercase(Locale.ROOT) }
        if (selectors.none { it == ":root" || it == "html" }) return@forEach
        match.groupValues[2].split(';').forEach { declaration ->
            val text = declaration.trim()
            if (!text.startsWith("--")) return@forEach
            val colon = text.indexOf(':')
            if (colon <= 2) return@forEach
            val name = text.substring(0, colon).trim()
            val value = text.substring(colon + 1).trim()
            if (Regex("""^--[A-Za-z0-9_-]+$""").matches(name) && value.isNotEmpty()) {
                vars[name] = value
            }
        }
    }
    return vars
}

/** 把 value 中的 var(--name[, fallback]) 用根变量替换；递归解析别名，最多 6 层，缺失且无 fallback 时替换为空。 */
internal fun resolveCssVariableValue(value: String, variables: Map<String, String>, depth: Int = 0): String {
    if (depth > 6 || !value.contains("var(") || variables.isEmpty()) return value
    val pattern = Regex("""var\(\s*(--[A-Za-z0-9_-]+)\s*(?:,\s*([^()]*))?\)""")
    var out = value
    var passes = 0
    while (passes < 12) {
        val match = pattern.find(out) ?: break
        val name = match.groupValues[1]
        val fallback = match.groupValues[2].trim()
        val raw = variables[name]?.let { resolveCssVariableValue(it, variables, depth + 1) }
        val replacement = when {
            raw != null && raw.isNotBlank() && !raw.contains("var(") && raw != match.value -> raw
            fallback.isNotEmpty() -> resolveCssVariableValue(fallback, variables, depth + 1)
            else -> ""
        }
        out = out.replaceFirst(match.value, replacement)
        passes++
    }
    return out
}

/** 将样式表中匹配各元素的声明按级联顺序前置到其 style 属性，原有内联声明保持在最后；同时解析 :root/html 自定义属性。 */
internal fun applyHtmlStyleSheet(body: Element, css: String) {
    val variables = parseHtmlCssCustomProperties(css)
    val rules = parseHtmlStyleSheet(css)
    if (rules.isEmpty() && variables.isEmpty()) return
    for (element in body.allElements) {
        val matched = ArrayList<Pair<Int, HtmlCssRule>>()
        rules.forEach { rule ->
            val best = rule.selectors.filter { it.matches(element) }.maxOfOrNull { it.specificity }
            if (best != null) matched += best to rule
        }
        val existing = element.attr("style").trim()
        val resolvedExisting = if (existing.isEmpty()) existing else resolveCssVariableValue(existing, variables)
        val declarations = matched.sortedWith(compareBy({ it.first }, { it.second.order }))
            .joinToString("; ") { resolveCssVariableValue(it.second.declarations.trim().trimEnd(';'), variables) }
        val combined = when {
            declarations.isEmpty() -> resolvedExisting
            resolvedExisting.isEmpty() -> declarations
            else -> declarations + "; " + resolvedExisting
        }
        if (combined != element.attr("style")) element.attr("style", combined)
    }
}

private fun cssColorHex(color: Int): String {
    val rgb = color and 0xFFFFFF
    return "#" + String.format(Locale.ROOT, "%06X", rgb)
}

private fun cssNumberText(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')

private fun cssFontSizeHex(size: Float): String = cssNumberText(size) + "px"

private fun inheritedCssDeclarations(parent: HtmlInlineStyle): String {
    val out = ArrayList<String>()
    parent.color?.let { out += "color: " + cssColorHex(it) }
    parent.fontSizeSp?.let { out += "font-size: " + cssFontSizeHex(it) }
    parent.lineHeightSp?.let { out += "line-height: " + cssFontSizeHex(it) }
    parent.lineHeightMultiplier?.let { out += "line-height: " + cssNumberText(it) }
    parent.align?.let { out += "text-align: $it" }
    if (parent.bold) out += "font-weight: bold"
    if (parent.italic) out += "font-style: italic"
    if (parent.underline || parent.strikeThrough) {
        val decorations = ArrayList<String>()
        if (parent.underline) decorations += "underline"
        if (parent.strikeThrough) decorations += "line-through"
        out += "text-decoration: " + decorations.joinToString(" ")
    }
    return out.joinToString("; ")
}

/** 把父级有效文本样式继承到子元素（background 不继承），子元素自身声明仍排在后面覆盖。 */
internal fun inheritHtmlStyles(body: Element) {
    for (child in body.children()) inheritHtmlStyleTree(child)
}

private fun inheritHtmlStyleTree(element: Element) {
    val parent = element.parent()
    if (parent != null) {
        val inherited = inheritedCssDeclarations(parseHtmlStyleAttribute(parent.attr("style")))
        if (inherited.isNotEmpty()) {
            val existing = element.attr("style").trim()
            element.attr("style", if (existing.isEmpty()) inherited else inherited + "; " + existing)
        }
    }
    for (child in element.children()) inheritHtmlStyleTree(child)
}
