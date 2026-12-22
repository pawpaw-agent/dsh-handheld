package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeWebCardsTest {
    @Test
    fun parsesWebSearchMetaStrictly() {
        val meta = """{"sources":[{"url":"https://a.example","title":"A","snippet":"snip","publishedAt":"2026-12-22"},{"url":"https://b.example"}],"truncated":true,"answer":"Answer"}"""
        val card = parseWebSearchMeta(meta)
        assertEquals(2, card!!.sources.size)
        assertEquals(true, card.truncated)
        assertEquals("Answer", card.answer)
        assertEquals("A", card.sources[0].title)
        assertEquals("snip", card.sources[0].snippet)
        assertEquals("2026-12-22", card.sources[0].publishedAt)
        assertEquals("", card.sources[1].title)
        assertEquals("https://b.example", webSearchSourceTitle(card.sources[1]))

        val empty = parseWebSearchMeta("""{"sources":[],"truncated":false}""")
        assertEquals(0, empty!!.sources.size)
        assertNull(empty.answer)
        assertFalse(empty.truncated)

        assertNull(parseWebSearchMeta(null))
        assertNull(parseWebSearchMeta(""))
        assertNull(parseWebSearchMeta("not json"))
        assertNull(parseWebSearchMeta("""{"sources":[]}"""))
        assertNull(parseWebSearchMeta("""{"sources":[],"truncated":"yes"}"""))
        assertNull(parseWebSearchMeta("""{"sources":"x","truncated":false}"""))
        assertNull(parseWebSearchMeta("""{"sources":[{"title":"no url"}],"truncated":false}"""))
        assertNull(parseWebSearchMeta("""{"sources":[{"url":"https://a","title":123}],"truncated":false}"""))
        assertNull(parseWebSearchMeta("""{"sources":[],"truncated":false,"answer":5}"""))
    }

    @Test
    fun parsesWebFetchMetaStrictly() {
        val card = parseWebFetchMeta("""{"url":"https://example.com/x","statusCode":200,"truncated":true}""")
        assertEquals("https://example.com/x", card!!.url)
        assertEquals(200, card.statusCode)
        assertTrue(card.truncated)
        val zero = parseWebFetchMeta("""{"url":"https://x","statusCode":0,"truncated":false}""")
        assertEquals(0, zero!!.statusCode)
        assertFalse(zero.truncated)

        assertNull(parseWebFetchMeta(null))
        assertNull(parseWebFetchMeta("nope"))
        assertNull(parseWebFetchMeta("""{"statusCode":200,"truncated":false}"""))
        assertNull(parseWebFetchMeta("""{"url":"https://x","truncated":false}"""))
        assertNull(parseWebFetchMeta("""{"url":"https://x","statusCode":200}"""))
        assertNull(parseWebFetchMeta("""{"url":"https://x","statusCode":"200","truncated":false}"""))
        assertNull(parseWebFetchMeta("""{"url":"https://x","statusCode":200.5,"truncated":false}"""))
    }

    @Test
    fun extractsToolMetaJson() {
        val data = JSONObject("""{"meta":{"url":"https://x","statusCode":200,"truncated":false}}""")
        val meta = JSONObject(toolMetaFromResult(data))
        assertEquals("https://x", meta.getString("url"))
        assertEquals(200, meta.getInt("statusCode"))
        assertEquals(false, meta.getBoolean("truncated"))
        assertEquals("", toolMetaFromResult(JSONObject("{}")))
        assertEquals("", toolMetaFromResult(JSONObject("""{"meta":"text"}""")))
        assertEquals("", toolMetaFromResult(null))
    }
}
