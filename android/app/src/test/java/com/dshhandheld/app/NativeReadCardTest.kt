package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeReadCardTest {
    @Test
    fun parsesReadMetaStrictly() {
        val card = parseReadMeta("""{"path":"/a.kt","offset":9,"totalLines":12,"lang":"kotlin","lines":[{"number":9,"text":"nine"},{"number":10,"text":"ten"}]}""")!!
        assertEquals("/a.kt", card.path)
        assertEquals(9, card.offset)
        assertEquals(12, card.totalLines)
        assertEquals("kotlin", card.lang)
        assertEquals(2, card.lines.size)
        assertEquals(ReadCardLine(10, "ten"), card.lines[1])

        val noLang = parseReadMeta("""{"path":"/a","offset":1,"totalLines":1,"lines":[]}""")!!
        assertEquals("", noLang.lang)

        assertNull(parseReadMeta(null))
        assertNull(parseReadMeta("nope"))
        assertNull(parseReadMeta("""{"path":"/a","offset":0,"totalLines":1,"lines":[]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":-1,"lines":[]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":2,"lines":[{"number":1,"text":"a"},{"number":1,"text":"b"}]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":2,"lines":[{"number":3,"text":"a"}]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":2,"lines":[{"text":"a"}]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":2,"lines":[{"number":1,"text":2}]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1,"totalLines":2,"lang":5,"lines":[]}"""))
        assertNull(parseReadMeta("""{"path":"/a","offset":1.5,"totalLines":2,"lines":[]}"""))
    }

    @Test
    fun formatsReadCardWindowAndLineNumbers() {
        val card = ReadCardMeta(
            path = "/a.kt",
            offset = 9,
            lines = listOf(ReadCardLine(9, "nine"), ReadCardLine(10, "ten")),
            totalLines = 12,
        )
        assertEquals("显示 2 / 12 行", readWindowLabel(card))
        assertNull(readWindowLabel(card.copy(totalLines = 2)))
        assertNull(readWindowLabel(card.copy(lines = emptyList())))
        assertEquals(" 9  nine\n10  ten", formatReadCardLines(card))
        val full = card.copy(lines = (1..10).map { ReadCardLine(it, "l" + it) }, totalLines = 10)
        assertEquals(" 1  l1\n 2  l2\n 3  l3\n 4  l4\n 5  l5\n 6  l6\n 7  l7\n 8  l8\n 9  l9\n10  l10", formatReadCardLines(full))
        assertEquals("", formatReadCardLines(card.copy(lines = emptyList())))
    }
}
