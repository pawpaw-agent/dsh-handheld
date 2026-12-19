package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 思考过程机器翻译：web reasoningFragments 的移植、Host limits/result 解码、auto 语言解析。 */
class NativeCotTranslationTest {
    @Test
    fun targetLanguageResolvesAutoToChineseUiLocale() {
        assertEquals("zh", cotTargetLanguage("auto"))
        assertEquals("zh", cotTargetLanguage(""))
        assertEquals("en", cotTargetLanguage(" en "))
        assertEquals("ja", cotTargetLanguage("ja"))
    }

    @Test
    fun limitsAndTranslateResultsDecodeHostValues() {
        val limits = parseCotTranslationLimits(
            """{"maxTextChars":1800,"preferences":{"provider":"bing","targetLanguage":"auto"},"availableProviders":["bing","google"]}""",
        )
        assertNotNull(limits)
        assertEquals(1800, limits!!.maxTextChars)
        assertEquals("bing", limits.provider)
        assertEquals("auto", limits.targetLanguage)
        assertEquals("zh", limits.effectiveTargetLanguage)
        assertEquals(listOf("bing", "google"), limits.availableProviders)
        assertNull(parseCotTranslationLimits("""{"maxTextChars":1800}"""))
        val fallback = parseCotTranslationLimits("""{"preferences":{"provider":"google","targetLanguage":"en"}}""")
        assertEquals(4000, fallback!!.maxTextChars)
        assertEquals("en", fallback.effectiveTargetLanguage)

        assertEquals("检查 RPC 端点的 config-form.ts。", parseCotTranslationValue("\"检查 RPC 端点的 config-form.ts。\""))
        assertEquals("plain", parseCotTranslationValue("plain"))
        assertEquals("null", parseCotTranslationValue("null"))
    }

    @Test
    fun fragmentsSplitParagraphsAndPreserveSeparators() {
        val text = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph."
        val fragments = reasoningFragments(text, running = false, maxTextChars = 200)
        assertEquals(3, fragments.size)
        assertEquals("First paragraph.", fragments[0].text)
        assertEquals("\n\n", fragments[0].suffix)
        assertEquals("Second paragraph.", fragments[1].text)
        assertEquals("\n\n", fragments[1].suffix)
        assertEquals("Third paragraph.", fragments[2].text)
        assertEquals("", fragments[2].suffix)
        assertTrue(fragments.all { it.complete })
        assertEquals(text, fragments.joinToString("") { it.text + it.suffix })

        val running = reasoningFragments(text, running = true, maxTextChars = 200)
        assertTrue(running[0].complete)
        assertTrue(running[1].complete)
        assertFalse(running[2].complete)
    }

    @Test
    fun fragmentsSplitLongParagraphsAtWhitespaceAndSurrogates() {
        val text = "word ".repeat(20).trim()
        val fragments = reasoningFragments(text, running = false, maxTextChars = 20)
        assertTrue(fragments.size > 1)
        assertTrue(fragments.all { it.text.length <= 20 })
        assertEquals(text, fragments.joinToString("") { it.text + it.suffix })
        assertTrue(fragments.dropLast(1).all { it.complete })
        assertTrue(fragments.last().complete)

        // 5 个 UTF-16 code unit 的上限不能在代理对中间切开（😀 是 2 个 code unit）
        val emoji = "😀".repeat(10)
        val pieces = reasoningFragments(emoji, running = false, maxTextChars = 5)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.text.length <= 4 })
        assertEquals(emoji, pieces.joinToString("") { it.text + it.suffix })
        assertTrue(pieces.all { fragment -> fragment.text.none { it.isHighSurrogate() && fragment.text.indexOf(it) == fragment.text.length - 1 } })
    }

    @Test
    fun fragmentsPreserveCrLfWhitespaceAndHandleEmptyText() {
        val text = "Alpha\r\n\r\nBeta\t \r\n\r\nGamma"
        val fragments = reasoningFragments(text, running = false, maxTextChars = 100)
        assertEquals(3, fragments.size)
        assertEquals("\r\n\r\n", fragments[0].suffix)
        assertEquals("Beta\t ", fragments[1].text)
        assertEquals("\r\n\r\n", fragments[1].suffix)
        assertEquals("", fragments[2].suffix)
        assertEquals(text, fragments.joinToString("") { it.text + it.suffix })

        val empty = reasoningFragments("", running = false, maxTextChars = 100)
        assertEquals(1, empty.size)
        assertEquals("", empty[0].text)
        assertTrue(empty[0].complete)
    }
}
