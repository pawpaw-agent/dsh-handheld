package com.dshhandheld.app

import org.jsoup.nodes.Element

/*
 * HTML 预览的安全样式表子集（无 JS/CSS 引擎）：
 *  - 只解析 <style> 中的简单选择器：标签 / .class / #id / tag.class#id（多个 class 可连写）；
 *  - 不支持后代/子代/兄弟/伪类/属性选择器与 @media 等 at-rule；
 *  - 声明文本仅由现有 parseHtmlStyleAttribute 消费白名单属性（颜色/背景/粗斜体/下划线/删除线/对齐），
 *    其余声明保留在 style 属性中但不执行（url()/expression()/var() 均被忽略）；
 *  - 级联按规范从低到高应用：tag < class < id；同权重按样式表出现顺序；元素原有内联 style 最后覆盖。
 */

internal data class HtmlCssSelector(
    val tag: String?,
    val id: String?,
    val classes: List<String>,
    val specificity: Int,
) {
    fun matches(element: Element): Boolean {
        if (tag != null && element.tagName().lowercase() != tag) return false
        if (id != null && element.id() != id) return false
        if (classes.isNotEmpty()) {
            val present = element.classNames()
            if (!classes.all { it in present }) return false
        }
        return true
    }
}

internal data class HtmlCssRule(
    val selectors: List<HtmlCssSelector>,
    val declarations: String,
    val order: Int,
)

private fun parseHtmlCssSelector(raw: String): HtmlCssSelector? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    if (text.any { it.isWhitespace() || it in ">+~[:()@*\"'\\" }) return null
    val match = Regex("""^([A-Za-z][A-Za-z0-9-]*)?((?:\.[A-Za-z0-9_-]+)*)((?:#[A-Za-z0-9_-]+)*)$""").matchEntire(text) ?: return null
    val tag = match.groupValues[1].lowercase().takeIf { it.isNotEmpty() }
    val classes = Regex("""\.[A-Za-z0-9_-]+""").findAll(match.groupValues[2]).map { it.value.substring(1) }.toList()
    val id = Regex("""#[A-Za-z0-9_-]+""").findAll(match.groupValues[3]).map { it.value.substring(1) }.lastOrNull()
    if (tag == null && classes.isEmpty() && id == null) return null
    val specificity = (if (id != null) 100 else 0) + classes.size * 10 + (if (tag != null) 1 else 0)
    return HtmlCssSelector(tag = tag, id = id, classes = classes, specificity = specificity)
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

/** 将样式表中匹配各元素的声明按级联顺序前置到其 style 属性，原有内联声明保持在最后。 */
internal fun applyHtmlStyleSheet(body: Element, css: String) {
    val rules = parseHtmlStyleSheet(css)
    if (rules.isEmpty()) return
    for (element in body.select("*")) {
        val matched = ArrayList<Pair<Int, HtmlCssRule>>()
        rules.forEach { rule ->
            val best = rule.selectors.filter { it.matches(element) }.maxOfOrNull { it.specificity }
            if (best != null) matched += best to rule
        }
        if (matched.isEmpty()) continue
        val declarations = matched.sortedWith(compareBy({ it.first }, { it.second.order }))
            .joinToString("; ") { it.second.declarations.trim().trimEnd(';') }
        if (declarations.isEmpty()) continue
        val existing = element.attr("style").trim()
        element.attr("style", if (existing.isEmpty()) declarations else declarations + "; " + existing)
    }
}
