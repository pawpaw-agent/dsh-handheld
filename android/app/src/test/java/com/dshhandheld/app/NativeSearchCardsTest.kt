package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSearchCardsTest {
    @Test
    fun parsesGrepMetaStrictlyAndSummarizes() {
        val meta = """{"shape":"matches","truncated":true,"total":9,"files":[{"path":"a.kt","matches":[{"lineNumber":1,"line":"fun a()"},{"lineNumber":12,"line":"val x = 1"}]},{"path":"b.kt","matches":[{"lineNumber":3,"line":"match"}]}]}"""
        val card = parseGrepMeta(meta)!!
        assertEquals(2, card.files.size)
        assertEquals(3, card.files.sumOf { it.matches.size })
        assertTrue(card.truncated)
        assertEquals(9, card.total)
        assertEquals("a.kt", card.files[0].path)
        assertEquals(12, card.files[0].matches[1].lineNumber)
        assertEquals("val x = 1", card.files[0].matches[1].line)
        assertEquals("显示 3 / 共 9 处匹配 · 2 个文件", grepSearchSummary(card))

        val full = parseGrepMeta("""{"shape":"matches","truncated":false,"total":1,"files":[{"path":"a","matches":[{"lineNumber":1,"line":"x"}]}]}""")!!
        assertEquals("1 处匹配 · 1 个文件", grepSearchSummary(full))
        val empty = parseGrepMeta("""{"shape":"matches","truncated":false,"total":0,"files":[]}""")!!
        assertEquals("0 处匹配 · 0 个文件", grepSearchSummary(empty))

        assertNull(parseGrepMeta(null))
        assertNull(parseGrepMeta("nope"))
        assertNull(parseGrepMeta("""{"shape":"paths","truncated":false,"total":0,"files":[]}"""))
        assertNull(parseGrepMeta("""{"shape":"matches","truncated":false,"total":0,"files":{}}"""))
        assertNull(parseGrepMeta("""{"shape":"matches","truncated":false,"total":0,"files":[{"path":"a","matches":[{"lineNumber":0,"line":"x"}]}]}"""))
        assertNull(parseGrepMeta("""{"shape":"matches","truncated":false,"total":0,"files":[{"path":"a","matches":[{"lineNumber":1}]}]}"""))
        assertNull(parseGrepMeta("""{"shape":"matches","truncated":false,"total":-1,"files":[]}"""))
        assertNull(parseGrepMeta("""{"shape":"matches","truncated":0,"total":0,"files":[]}"""))
    }

    @Test
    fun parsesGlobMetaStrictlyAndSummarizes() {
        val card = parseGlobMeta("""{"shape":"paths","truncated":true,"total":12,"paths":["a.kt","dir/b.kt"]}""")!!
        assertEquals(listOf("a.kt", "dir/b.kt"), card.paths)
        assertTrue(card.truncated)
        assertEquals(12, card.total)
        assertEquals("显示 2 / 共 12 个路径", globSearchSummary(card))
        val full = parseGlobMeta("""{"shape":"paths","truncated":false,"total":2,"paths":["a","b"]}""")!!
        assertEquals("2 个路径", globSearchSummary(full))
        val empty = parseGlobMeta("""{"shape":"paths","truncated":false,"total":0,"paths":[]}""")!!
        assertEquals("0 个路径", globSearchSummary(empty))

        assertNull(parseGlobMeta(null))
        assertNull(parseGlobMeta("nope"))
        assertNull(parseGlobMeta("""{"shape":"matches","truncated":false,"total":0,"paths":[]}"""))
        assertNull(parseGlobMeta("""{"shape":"paths","truncated":false,"total":0,"paths":"a"}"""))
        assertNull(parseGlobMeta("""{"shape":"paths","truncated":false,"total":0,"paths":["a",1]}"""))
        assertNull(parseGlobMeta("""{"shape":"paths","truncated":false,"total":1.5,"paths":[]}"""))
        assertNull(parseGlobMeta("""{"shape":"paths","truncated":"yes","total":0,"paths":[]}"""))
    }

    @Test
    fun exposesRecoveryTextOnlyWhenTruncated() {
        assertEquals("", searchCardRecovery(false, "some output"))
        assertEquals("", searchCardRecovery(true, "   "))
        assertEquals("more results", searchCardRecovery(true, "  more results \n"))
    }
}
