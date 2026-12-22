package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlStylesheetTest {
    @Test
    fun appliesSimpleStyleSheetSelectorsWithCascade() {
        val body = sanitizeHtmlPreview(
            """<html><head><style>
            /* comment */ p { color: blue; }
            .note { background-color: #ffff00; }
            p.note { font-weight: bold; }
            #lead { color: green; text-align: center; }
            .note, #other { font-style: italic; }
            div + p, a:hover, @media print { p { color: red; } }
            </style></head><body>
            <p id="lead" class="note" style="color: red;">Hi</p>
            <p class="note">Other</p>
            <span>No style</span>
            <script>alert(1)</script>
            </body></html>""",
        )!!
        assertTrue(body.select("style").isEmpty())
        assertTrue(body.select("script").isEmpty())

        val paragraphs = body.select("p")
        assertEquals(2, paragraphs.size)
        val lead = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        // 内联 color:red 覆盖样式表 #lead 的 green。
        assertEquals(0xFFFF0000.toInt(), lead.color)
        assertTrue(lead.bold)
        assertTrue(lead.italic)
        assertEquals(0xFFFFFF00.toInt(), lead.background)
        assertEquals("center", lead.align)

        val other = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertEquals(0xFF0000FF.toInt(), other.color)
        assertTrue(other.bold)
        assertTrue(other.italic)
        assertEquals(0xFFFFFF00.toInt(), other.background)
        assertNull(other.align)

        // 不支持的选择器（兄弟/伪类/@media）不生效；无匹配元素保持无 style。
        assertTrue(body.selectFirst("span")!!.attr("style").isEmpty())
        assertEquals("No style", body.selectFirst("span")!!.text())
    }

    @Test
    fun parsesSupportedSelectorsAndIgnoresUnsafeDeclarations() {
        val rules = parseHtmlStyleSheet(
            """ .a.b, #id, p.note { color:red; } p > span { font-weight: bold; } a:hover { color: blue; } .bad[title] { color: green; } @media print { p { color: pink; } } """,
        )
        assertEquals(3, rules.size)
        assertEquals(listOf(20, 100, 11), rules[0].selectors.map { it.specificity })
        assertEquals("color:red", rules[0].declarations)
        assertEquals(listOf(2), rules[1].selectors.map { it.specificity })
        assertEquals("font-weight: bold", rules[1].declarations)
        assertEquals(listOf(20), rules[2].selectors.map { it.specificity })
        assertEquals("color: green", rules[2].declarations)

        val body = sanitizeHtmlPreview(
            "<style>p { background-image:url(javascript:alert(1)); color: expression(alert(1)); font-weight:bold; text-align:center; }</style><p>Safe</p>",
        )!!
        val style = parseHtmlStyleAttribute(body.selectFirst("p")!!.attr("style"))
        assertNull(style.color)
        assertNull(style.background)
        assertTrue(style.bold)
        assertEquals("center", style.align)
        assertEquals("Safe", body.selectFirst("p")!!.text())
    }

    @Test
    fun supportsFontSizeInlineStylesheetAndInheritance() {
        assertEquals(20f, parseCssFontSizeSp("20px")!!, 0.01f)
        assertEquals(16f, parseCssFontSizeSp("12pt")!!, 0.01f)
        assertEquals(8f, parseCssFontSizeSp("2px")!!, 0.01f)
        assertEquals(48f, parseCssFontSizeSp("100px")!!, 0.01f)
        assertNull(parseCssFontSizeSp("1.5em"))
        assertNull(parseCssFontSizeSp("120%"))
        assertNull(parseCssFontSizeSp("large"))
        val inline = parseHtmlStyleAttribute("font-size: 18px; color: red")
        assertEquals(18f, inline.fontSizeSp!!, 0.01f)
        assertEquals(0xFFFF0000.toInt(), inline.color)

        val body = sanitizeHtmlPreview(
            """<style>.big { font-size: 22px; } .box { font-size: 18px; }</style>
            <div class="box"><p class="big">Big</p><p>Inherited</p></div><span style="font-size: 12px">Small</span>""",
        )!!
        assertEquals(18f, parseHtmlStyleAttribute(body.selectFirst("div")!!.attr("style")).fontSizeSp!!, 0.01f)
        val paragraphs = body.select("p")
        assertEquals(22f, parseHtmlStyleAttribute(paragraphs[0].attr("style")).fontSizeSp!!, 0.01f)
        assertEquals(18f, parseHtmlStyleAttribute(paragraphs[1].attr("style")).fontSizeSp!!, 0.01f)
        assertEquals(12f, parseHtmlStyleAttribute(body.selectFirst("span")!!.attr("style")).fontSizeSp!!, 0.01f)
    }

    @Test
    fun matchesDescendantAndChildCombinators() {
        val body = sanitizeHtmlPreview(
            """<style>
            div p { color: red; }
            div > p { font-weight: bold; }
            .outer .inner { background-color: yellow; }
            .outer > section p { font-style: italic; }
            </style>
            <div class="outer">
              <p class="inner">Direct</p>
              <section><p class="inner">Deep</p></section>
            </div>""",
        )!!
        val paragraphs = body.select("p")
        assertEquals(2, paragraphs.size)
        val direct = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        assertEquals(0xFFFF0000.toInt(), direct.color)
        assertTrue(direct.bold)
        assertFalse(direct.italic)
        assertEquals(0xFFFFFF00.toInt(), direct.background)

        val deep = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertEquals(0xFFFF0000.toInt(), deep.color)
        assertFalse(deep.bold)
        assertTrue(deep.italic)
        assertEquals(0xFFFFFF00.toInt(), deep.background)

        // 兄弟选择器与属性选择器现已支持；前导/尾随组合器与未支持伪类仍忽略。
        val siblingRules = parseHtmlStyleSheet(
            "a + b { color:red; } a ~ b { color:red; } > p { color:red; } p > { color:red; } p:hover { color:red; } .bad[title] { color:red; }",
        )
        assertEquals(3, siblingRules.size)
        assertEquals(listOf(2), siblingRules[0].selectors.map { it.specificity })
        assertEquals(listOf(2), siblingRules[1].selectors.map { it.specificity })
        assertEquals(listOf(20), siblingRules[2].selectors.map { it.specificity })
    }

    @Test
    fun inheritsTextStylesButNotBackground() {
        val body = sanitizeHtmlPreview(
            """<style>.box { color: red; font-weight: bold; text-align: center; background-color: yellow; }</style>
            <div class="box"><p>Child</p><p style="color: blue">Blue</p></div>""",
        )!!
        val box = parseHtmlStyleAttribute(body.selectFirst("div")!!.attr("style"))
        assertEquals(0xFFFF0000.toInt(), box.color)
        assertEquals(0xFFFFFF00.toInt(), box.background)
        assertTrue(box.bold)
        assertEquals("center", box.align)

        val paragraphs = body.select("p")
        val inherited = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        assertEquals(0xFFFF0000.toInt(), inherited.color)
        assertTrue(inherited.bold)
        assertEquals("center", inherited.align)
        assertNull(inherited.background)

        val overridden = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertEquals(0xFF0000FF.toInt(), overridden.color)
        assertTrue(overridden.bold)
        assertEquals("center", overridden.align)
        assertNull(overridden.background)
    }

    @Test
    fun supportsLineHeightInlineStylesheetAndInheritance() {
        val absolute = parseHtmlStyleAttribute("line-height: 30px")
        assertEquals(30f, absolute.lineHeightSp!!, 0.01f)
        assertNull(absolute.lineHeightMultiplier)
        val unitless = parseHtmlStyleAttribute("line-height: 1.5")
        assertNull(unitless.lineHeightSp)
        assertEquals(1.5f, unitless.lineHeightMultiplier!!, 0.01f)
        val percent = parseHtmlStyleAttribute("line-height: 150%")
        assertNull(percent.lineHeightSp)
        assertEquals(1.5f, percent.lineHeightMultiplier!!, 0.01f)
        val em = parseHtmlStyleAttribute("line-height: 1.5em")
        assertNull(em.lineHeightSp)
        assertNull(em.lineHeightMultiplier)
        assertNull(parseHtmlStyleAttribute("line-height: 5").lineHeightMultiplier)
        assertEquals(10f, parseCssLineHeightSp("1px")!!, 0.01f)
        assertEquals(72f, parseCssLineHeightSp("200px")!!, 0.01f)

        val body = sanitizeHtmlPreview(
            """<style>.lead { line-height: 30px; color: red; font-size: 18px; font-weight: bold; text-align: center; }</style>
            <div class="lead"><p>Child</p><p style="line-height: 1.8">Loose</p></div>""",
        )!!
        val lead = parseHtmlStyleAttribute(body.selectFirst("div")!!.attr("style"))
        assertEquals(30f, lead.lineHeightSp!!, 0.01f)
        assertNull(lead.lineHeightMultiplier)
        val paragraphs = body.select("p")
        val child = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        assertEquals(30f, child.lineHeightSp!!, 0.01f)
        assertNull(child.lineHeightMultiplier)
        assertEquals(18f, child.fontSizeSp!!, 0.01f)
        assertTrue(child.bold)
        assertEquals("center", child.align)
        val loose = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertNull(loose.lineHeightSp)
        assertEquals(1.8f, loose.lineHeightMultiplier!!, 0.01f)
        assertTrue(loose.bold)
        assertEquals("center", loose.align)
    }

    @Test
    fun resolvesCssCustomPropertiesAndVarFallbacks() {
        val vars = parseHtmlCssCustomProperties(
            """ :root { --brand: #336699; --alias: var(--brand); --line: 1.8; } html { --bg: #abcdef; }
            @media print { :root { --brand: red; } }
            p { --ignored: green; } """,
        )
        assertEquals("#336699", vars["--brand"])
        assertEquals("var(--brand)", vars["--alias"])
        assertEquals("#abcdef", vars["--bg"])
        assertEquals("1.8", vars["--line"])
        assertFalse(vars.containsKey("--ignored"))
        assertEquals("color: #336699; background: #abcdef", resolveCssVariableValue("color: var(--alias); background: var(--bg)", vars))
        assertEquals("color: #123456", resolveCssVariableValue("color: var(--missing, #123456)", vars))
        assertEquals("color: ", resolveCssVariableValue("color: var(--missing)", vars))
        val body = sanitizeHtmlPreview(
            """<style>:root { --brand: #336699; --line: 1.8; } .root { color: var(--brand); } .x { font-weight: bold; } .y { color: var(--nope, #123456); }</style>
            <p class="root">Root</p><p class="x">Bold</p><p class="y">Fallback</p>
            <p class="x" style="color: var(--brand); line-height: var(--line)">Inline</p>""",
        )!!
        val paragraphs = body.select("p")
        assertEquals(4, paragraphs.size)
        assertEquals(0xFF336699.toInt(), parseHtmlStyleAttribute(paragraphs[0].attr("style")).color)
        val bold = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertTrue(bold.bold)
        assertNull(bold.color)
        assertEquals(0xFF123456.toInt(), parseHtmlStyleAttribute(paragraphs[2].attr("style")).color)
        val inline = parseHtmlStyleAttribute(paragraphs[3].attr("style"))
        assertTrue(inline.bold)
        assertEquals(0xFF336699.toInt(), inline.color)
        assertEquals(1.8f, inline.lineHeightMultiplier!!, 0.01f)
    }

    @Test
    fun supportsSiblingCombinatorsAndStructuralPseudos() {
        val body = sanitizeHtmlPreview(
            """<style>
            h1 + p { color: red; }
            h1 ~ p { font-weight: bold; }
            p + p { font-style: italic; }
            li:first-child { color: blue; }
            li:last-child { background-color: yellow; }
            li:only-child { color: green; }
            .box > span:empty { font-weight: bold; }
            a:hover, li::before { color: pink; }
            </style>
            <h1>T</h1><p id="a">Adj</p><p id="b">Sib</p>
            <ul><li id="one">One</li><li id="two">Two</li><li id="three">Three</li></ul>
            <ul><li id="solo">Solo</li></ul>
            <div class="box"><span id="empty"></span><span id="text">Has</span></div>
            <a href="#">Link</a>""",
        )!!
        val paragraphs = body.select("p")
        assertEquals(2, paragraphs.size)
        val first = parseHtmlStyleAttribute(paragraphs[0].attr("style"))
        assertEquals(0xFFFF0000.toInt(), first.color)
        assertTrue(first.bold)
        assertFalse(first.italic)
        val second = parseHtmlStyleAttribute(paragraphs[1].attr("style"))
        assertNull(second.color)
        assertTrue(second.bold)
        assertTrue(second.italic)
        val listItems = body.select("ul").first()!!.select("li")
        val one = parseHtmlStyleAttribute(listItems[0].attr("style"))
        assertEquals(0xFF0000FF.toInt(), one.color)
        assertNull(one.background)
        val two = parseHtmlStyleAttribute(listItems[1].attr("style"))
        assertNull(two.color)
        assertNull(two.background)
        val three = parseHtmlStyleAttribute(listItems[2].attr("style"))
        assertNull(three.color)
        assertEquals(0xFFFFFF00.toInt(), three.background)
        val solo = parseHtmlStyleAttribute(body.selectFirst("#solo")!!.attr("style"))
        assertEquals(0xFF008000.toInt(), solo.color)
        assertEquals(0xFFFFFF00.toInt(), solo.background)
        assertTrue(parseHtmlStyleAttribute(body.selectFirst("#empty")!!.attr("style")).bold)
        assertTrue(body.selectFirst("#text")!!.attr("style").isEmpty())
        assertTrue(body.selectFirst("a")!!.attr("style").isEmpty())
    }

    @Test
    fun supportsAttributeSelectorsWithOperatorsAndCaseFlag() {
        val rules = parseHtmlStyleSheet(
            """a[href] { color: red; } .note[title="a b"][class~="x"] { font-weight: bold; } span[class="text"]:first-child { font-style: italic; } [title=blank i] { color: blue; } a[bogus!=x] { color: green; }""",
        )
        assertEquals(4, rules.size)
        assertEquals(listOf(11), rules[0].selectors.map { it.specificity })
        assertEquals(listOf(30), rules[1].selectors.map { it.specificity })
        assertEquals(listOf(21), rules[2].selectors.map { it.specificity })
        assertEquals(listOf(10), rules[3].selectors.map { it.specificity })
        val body = sanitizeHtmlPreview(
            """<style>
            a[href] { color: red; }
            a[href^="https://"] { font-style: italic; }
            a[href$=".pdf"] { text-decoration: underline; }
            a[href*="docs"] { font-weight: bold; }
            a[href="https://example.com/docs/file.pdf"] { color: blue; }
            [class="blank"] { font-style: italic; }
            [class="text"] { font-weight: bold; }
            [class="CHECKBOX" i] { color: green; }
            div[class~="hot"] { color: green; }
            [class|="zh"] { color: orange; }
            [class="hello world"] { font-weight: bold; }
            a[href="/local"] { color: purple; }
            </style>
            <a id="ext" href="https://example.com/docs/file.pdf">PDF</a>
            <a id="local" href="/local">Local</a>
            <a id="plain" href="/other">Other</a>
            <span id="blank" class="blank">Blank</span>
            <span id="text" class="text">Text</span><span id="check" class="CHECKBOX">Check</span>
            <div id="tags" class="hot new">Tags</div>
            <p id="lang" class="zh-CN">Lang</p>
            <p id="title" class="hello world">Title</p>""",
        )!!
        val ext = parseHtmlStyleAttribute(body.selectFirst("#ext")!!.attr("style"))
        assertEquals(0xFF0000FF.toInt(), ext.color)
        assertTrue(ext.bold)
        assertTrue(ext.italic)
        assertTrue(ext.underline)
        val local = parseHtmlStyleAttribute(body.selectFirst("#local")!!.attr("style"))
        assertEquals(0xFF800080.toInt(), local.color)
        assertFalse(local.bold)
        assertFalse(local.italic)
        assertFalse(local.underline)
        val plain = parseHtmlStyleAttribute(body.selectFirst("#plain")!!.attr("style"))
        assertEquals(0xFFFF0000.toInt(), plain.color)
        assertFalse(plain.bold)
        val textInput = parseHtmlStyleAttribute(body.selectFirst("#text")!!.attr("style"))
        assertTrue(textInput.bold)
        assertNull(textInput.color)
        val checkInput = parseHtmlStyleAttribute(body.selectFirst("#check")!!.attr("style"))
        assertEquals(0xFF008000.toInt(), checkInput.color)
        assertFalse(checkInput.bold)
        assertEquals(0xFF008000.toInt(), parseHtmlStyleAttribute(body.selectFirst("#tags")!!.attr("style")).color)
        assertEquals(0xFFFFA500.toInt(), parseHtmlStyleAttribute(body.selectFirst("#lang")!!.attr("style")).color)
        val title = parseHtmlStyleAttribute(body.selectFirst("#title")!!.attr("style"))
        assertTrue(title.bold)
        assertNull(title.color)
        val blank = parseHtmlStyleAttribute(body.selectFirst("#blank")!!.attr("style"))
        assertTrue(blank.italic)
        assertNull(blank.color)
    }

    @Test
    fun supportsNthNegationAndOfTypePseudos() {
        assertEquals(2 to 1, parseHtmlCssNthFormula("odd"))
        assertEquals(2 to 0, parseHtmlCssNthFormula("even"))
        assertEquals(0 to 3, parseHtmlCssNthFormula(" 3 "))
        assertEquals(2 to 0, parseHtmlCssNthFormula("2n"))
        assertEquals(2 to 1, parseHtmlCssNthFormula("2n+1"))
        assertEquals(2 to -1, parseHtmlCssNthFormula("2n-1"))
        assertEquals(-1 to 3, parseHtmlCssNthFormula("-n+3"))
        assertEquals(1 to 0, parseHtmlCssNthFormula("n"))
        assertNull(parseHtmlCssNthFormula("bad"))
        assertNull(parseHtmlCssNthFormula("2n+x"))
        assertTrue(matchesHtmlCssNth(1, 2 to 1))
        assertTrue(matchesHtmlCssNth(3, 2 to 1))
        assertFalse(matchesHtmlCssNth(2, 2 to 1))
        assertTrue(matchesHtmlCssNth(3, 0 to 3))
        assertFalse(matchesHtmlCssNth(4, 0 to 3))
        assertTrue(matchesHtmlCssNth(1, -1 to 3))
        assertTrue(matchesHtmlCssNth(3, -1 to 3))
        assertFalse(matchesHtmlCssNth(4, -1 to 3))
        assertFalse(matchesHtmlCssNth(0, 2 to 0))
        val body = sanitizeHtmlPreview(
            """<style>
            ul > li:nth-child(2n+1) { color: red; }
            li:nth-child(2n) { font-weight: bold; }
            li:not(.skip) { font-style: italic; }
            p:not(.note):first-of-type { color: blue; }
            p.note:last-of-type { background-color: yellow; }
            .box > span:nth-of-type(2n) { color: green; }
            li:nth-child(2n+1) { color: red; }
            </style>
            <ul><li id="l1">1</li><li id="l2" class="skip">2</li><li id="l3">3</li><li id="l4">4</li></ul>
            <div class="box"><p id="p1">First</p><p id="p2" class="note">Note</p></div>
            <div class="box"><span id="s1">S1</span><span id="s2">S2</span></div>""",
        )!!
        val l1 = parseHtmlStyleAttribute(body.selectFirst("#l1")!!.attr("style"))
        assertEquals(0xFFFF0000.toInt(), l1.color)
        assertFalse(l1.bold)
        assertTrue(l1.italic)
        val l2 = parseHtmlStyleAttribute(body.selectFirst("#l2")!!.attr("style"))
        assertNull(l2.color)
        assertTrue(l2.bold)
        assertFalse(l2.italic)
        val l3 = parseHtmlStyleAttribute(body.selectFirst("#l3")!!.attr("style"))
        assertEquals(0xFFFF0000.toInt(), l3.color)
        assertFalse(l3.bold)
        assertTrue(l3.italic)
        val l4 = parseHtmlStyleAttribute(body.selectFirst("#l4")!!.attr("style"))
        assertNull(l4.color)
        assertTrue(l4.bold)
        assertTrue(l4.italic)
        val p1 = parseHtmlStyleAttribute(body.selectFirst("#p1")!!.attr("style"))
        assertEquals(0xFF0000FF.toInt(), p1.color)
        assertNull(p1.background)
        val p2 = parseHtmlStyleAttribute(body.selectFirst("#p2")!!.attr("style"))
        assertNull(p2.color)
        assertEquals(0xFFFFFF00.toInt(), p2.background)
        assertNull(parseHtmlStyleAttribute(body.selectFirst("#s1")!!.attr("style")).color)
        assertEquals(0xFF008000.toInt(), parseHtmlStyleAttribute(body.selectFirst("#s2")!!.attr("style")).color)
        val rules = parseHtmlStyleSheet("li:nth-child(2n+1) { color: red; } :not(.x) { color: blue; }")
        assertEquals(2, rules.size)
        assertEquals(listOf(11), rules[0].selectors.map { it.specificity })
        assertEquals(listOf(10), rules[1].selectors.map { it.specificity })
    }

    @Test
    fun supportsIsWhereAndFunctionalPseudoSpecificity() {
        val rules = parseHtmlStyleSheet(
            """ :is(.a, #id) { color:red; } :where(.b) { font-weight:bold; } :not(.c) { font-style:italic; } div:is(.x, span) { color:blue; } :is(.a, .b) { color:green; } :where(.c, #id) { color:black; } """,
        )
        assertEquals(6, rules.size)
        assertEquals(listOf(100), rules[0].selectors.map { it.specificity })
        assertEquals(listOf(0), rules[1].selectors.map { it.specificity })
        assertEquals(listOf(10), rules[2].selectors.map { it.specificity })
        assertEquals(listOf(11), rules[3].selectors.map { it.specificity })
        assertEquals(listOf(10), rules[4].selectors.map { it.specificity })
        assertEquals(listOf(0), rules[5].selectors.map { it.specificity })
        assertTrue(rules[0].selectors[0].matches(org.jsoup.Jsoup.parseBodyFragment("<p class=\"a\">A</p>").selectFirst("p")!!))
        val body = sanitizeHtmlPreview(
            """<style>
            :is(.hot, #special) { color: red; }
            :where(.quiet) { font-weight: bold; }
            p:not(.skip) { font-style: italic; }
            h2:is(.lead, .alt) { color: blue; }
            :where(.w1, .w2) { background-color: yellow; }
            :is(p.skip) { color: green; }
            </style>
            <p id="special" class="skip">Special</p>
            <p class="hot">Hot</p>
            <p class="quiet">Quiet</p>
            <h2 class="lead">Lead</h2>
            <div class="w2 quiet">Quiet2</div>
            <p class="skip">Skip</p>""",
        )!!
        val special = parseHtmlStyleAttribute(body.selectFirst("#special")!!.attr("style"))
        assertEquals(0xFFFF0000.toInt(), special.color)
        assertFalse(special.bold)
        assertFalse(special.italic)
        val hot = parseHtmlStyleAttribute(body.select("p").first { it.text() == "Hot" }.attr("style"))
        assertEquals(0xFFFF0000.toInt(), hot.color)
        assertTrue(hot.italic)
        assertFalse(hot.bold)
        val quiet = parseHtmlStyleAttribute(body.select("p").first { it.text() == "Quiet" }.attr("style"))
        assertTrue(quiet.bold)
        assertTrue(quiet.italic)
        assertNull(quiet.color)
        val lead = parseHtmlStyleAttribute(body.selectFirst("h2")!!.attr("style"))
        assertEquals(0xFF0000FF.toInt(), lead.color)
        assertFalse(lead.italic)
        assertFalse(lead.bold)
        val quiet2 = parseHtmlStyleAttribute(body.selectFirst("div")!!.attr("style"))
        assertTrue(quiet2.bold)
        assertFalse(quiet2.italic)
        assertEquals(0xFFFFFF00.toInt(), quiet2.background)
        assertNull(quiet2.color)
        val skip = parseHtmlStyleAttribute(body.select("p").first { it.text() == "Skip" }.attr("style"))
        assertEquals(0xFF008000.toInt(), skip.color)
        assertFalse(skip.italic)
        assertFalse(skip.bold)
    }

    @Test
    fun supportsHasDirectChildAndDescendantPseudos() {
        val rules = parseHtmlStyleSheet(
            """ article:has(> h2) { color: red; } div:has(.badge) { font-weight: bold; } :has(> span) { font-style: italic; } :has(.deep) { color: blue; } """,
        )
        assertEquals(4, rules.size)
        assertEquals(listOf(2), rules[0].selectors.map { it.specificity })
        assertEquals(listOf(11), rules[1].selectors.map { it.specificity })
        assertEquals(listOf(1), rules[2].selectors.map { it.specificity })
        assertEquals(listOf(10), rules[3].selectors.map { it.specificity })
        val body = sanitizeHtmlPreview(
            """<style>
            article:has(> h2) { color: red; }
            div:has(.badge) { font-weight: bold; }
            p:has(> span.lead) { color: blue; }
            section:has(.deep) { font-style: italic; }
            p:has(> em) { background-color: yellow; }
            </style>
            <article id="a1"><h2>Title</h2><p id="p1">Body</p></article>
            <article id="a2"><p id="p2">No heading</p></article>
            <div id="d1"><p><span class="badge">B</span></p></div>
            <div id="d2"><p>No badge</p></div>
            <p id="p3"><span class="lead">Lead</span></p>
            <section id="s1"><div><span class="deep">Deep</span></div></section>
            <section id="s2"><div>none</div></section>
            <p id="p4"><em>Em</em></p>""",
        )!!
        assertEquals(0xFFFF0000.toInt(), parseHtmlStyleAttribute(body.selectFirst("#a1")!!.attr("style")).color)
        assertNull(parseHtmlStyleAttribute(body.selectFirst("#a2")!!.attr("style")).color)
        assertEquals(0xFFFF0000.toInt(), parseHtmlStyleAttribute(body.selectFirst("#p1")!!.attr("style")).color)
        assertNull(parseHtmlStyleAttribute(body.selectFirst("#p2")!!.attr("style")).color)
        assertTrue(parseHtmlStyleAttribute(body.selectFirst("#d1")!!.attr("style")).bold)
        assertFalse(parseHtmlStyleAttribute(body.selectFirst("#d2")!!.attr("style")).bold)
        assertEquals(0xFF0000FF.toInt(), parseHtmlStyleAttribute(body.selectFirst("#p3")!!.attr("style")).color)
        assertTrue(parseHtmlStyleAttribute(body.selectFirst("#s1")!!.attr("style")).italic)
        assertFalse(parseHtmlStyleAttribute(body.selectFirst("#s2")!!.attr("style")).italic)
        val p4 = parseHtmlStyleAttribute(body.selectFirst("#p4")!!.attr("style"))
        assertEquals(0xFFFFFF00.toInt(), p4.background)
        assertFalse(p4.italic)
    }

    @Test
    fun supportsSimpleMediaQueries() {
        val css = """
            @media (max-width: 480px) { p { color: red; } }
            @media (min-width: 768px) { p { color: blue; } }
            @media screen and (max-width: 500px) { h1 { font-weight: bold; } }
            @media print { p { color: green; } }
            @media (prefers-color-scheme: dark) { p { color: black; } }
            @media screen, print { em { font-style: italic; } }
            @media (orientation: portrait) { p { font-style: italic; } }
            @media all and (min-width: 200px) and (max-width: 600px) { strong { font-weight: bold; } }
        """
        assertEquals(4, parseHtmlStyleSheet(css, 400).size)
        assertEquals(2, parseHtmlStyleSheet(css, 800).size)
        assertTrue(htmlCssMediaMatches("screen", 400))
        assertTrue(htmlCssMediaMatches("all", 400))
        assertTrue(htmlCssMediaMatches("only screen and (max-width: 480px)", 400))
        assertFalse(htmlCssMediaMatches("print", 400))
        assertFalse(htmlCssMediaMatches("not screen", 400))
        assertFalse(htmlCssMediaMatches("(orientation: portrait)", 400))
        assertFalse(htmlCssMediaMatches("(max-width: 480px)", 500))
        assertTrue(htmlCssMediaMatches("screen, (max-width: 480px)", 500))
        assertFalse(htmlCssMediaMatches("", -1))
        val html = """<style>@media (max-width: 480px) { p { color: red; } } @media (min-width: 700px) { p { color: blue; } }</style><p>Hi</p>"""
        assertEquals(0xFFFF0000.toInt(), parseHtmlStyleAttribute(sanitizeHtmlPreview(html, 400)!!.selectFirst("p")!!.attr("style")).color)
        assertEquals(0xFF0000FF.toInt(), parseHtmlStyleAttribute(sanitizeHtmlPreview(html, 800)!!.selectFirst("p")!!.attr("style")).color)
    }

    @Test
    fun supportsPrefersColorSchemeMediaQueries() {
        assertTrue(htmlCssMediaMatches("(prefers-color-scheme: dark)", 400, true))
        assertFalse(htmlCssMediaMatches("(prefers-color-scheme: dark)", 400, false))
        assertTrue(htmlCssMediaMatches("screen and (prefers-color-scheme: light)", 400, false))
        assertFalse(htmlCssMediaMatches("screen and (prefers-color-scheme: light)", 400, true))
        assertFalse(htmlCssMediaMatches("(prefers-color-scheme: no-preference)", 400, true))
        val css = """
            @media (prefers-color-scheme: dark) { p { color: #ffffff; } }
            @media (prefers-color-scheme: light) { p { color: #000000; } }
            @media screen and (prefers-color-scheme: dark) and (max-width: 500px) { em { font-weight: bold; } }
            @media screen and (prefers-color-scheme: dark) and (min-width: 600px) { strong { font-weight: bold; } }
        """
        assertEquals(2, parseHtmlStyleSheet(css, 400, true).size)
        assertEquals(1, parseHtmlStyleSheet(css, 400, false).size)
        assertEquals(2, parseHtmlStyleSheet(css, 600, true).size)
        assertEquals(2, parseHtmlStyleSheet(css, 500, true).size)
        val html = """<style>@media (prefers-color-scheme: dark) { p { color: #ffffff; } } @media (prefers-color-scheme: light) { p { color: #000000; } }</style><p>Hi</p>"""
        assertEquals(0xFFFFFFFF.toInt(), parseHtmlStyleAttribute(sanitizeHtmlPreview(html, 400, true)!!.selectFirst("p")!!.attr("style")).color)
        assertEquals(0xFF000000.toInt(), parseHtmlStyleAttribute(sanitizeHtmlPreview(html, 400, false)!!.selectFirst("p")!!.attr("style")).color)
    }
}
