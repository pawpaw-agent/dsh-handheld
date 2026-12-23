package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLinkTextTest {
    @Test
    fun splitsWebLinksFromPlainText() {
        assertEquals(emptyList<WebLinkSegment>(), webLinkSegments(""))
        val plain = webLinkSegments("没有链接")
        assertEquals(1, plain.size)
        assertEquals("没有链接", plain[0].text)
        assertNull(plain[0].url)
        val one = webLinkSegments("看 https://example.com/a?x=1&y=2 这里")
        assertEquals(listOf("看 ", "https://example.com/a?x=1&y=2", " 这里"), one.map { it.text })
        assertEquals("https://example.com/a?x=1&y=2", one[1].url)
        assertNull(one[0].url)
        val multiple = webLinkSegments("A http://a.test/x. B https://b.test/y,")
        assertEquals(listOf("http://a.test/x", "https://b.test/y"), multiple.filter { it.url != null }.map { it.url })
        assertEquals(listOf("A ", ".", " B ", ","), multiple.map { it.text }.filter { !it.contains("://") })
        val chinese = webLinkSegments("见https://example.com/路径，结束")
        assertEquals("https://example.com/路径", chinese.first { it.url != null }.url)
        assertTrue(webLinkSegments("https://example.com/路径，结束").first().url == "https://example.com/路径")
        val trailing = webLinkSegments("(https://example.com/a)")
        assertEquals("https://example.com/a", trailing.first { it.url != null }.url)
        assertEquals(listOf("(", "https://example.com/a", ")"), trailing.map { it.text })
        val uppercase = webLinkSegments("HTTPS://Example.COM/X")
        assertEquals("HTTPS://Example.COM/X", uppercase.first { it.url != null }.url)
        val notLink = webLinkSegments("ftp://example.com not web")
        assertEquals(1, notLink.size)
        assertNull(notLink[0].url)
    }
}
