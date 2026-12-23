package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeReadImageMetaTest {
    @Test
    fun parsesReadImageAttachmentMetadata() {
        val raw = """{"attachmentId":"a1","mediaType":"image/png","bytes":245760,"width":800,"height":600,"name":"shot.png"}"""
        val meta = parseReadImageMeta(raw)!!
        assertEquals(800, meta.width)
        assertEquals(600, meta.height)
        assertEquals(245760L, meta.bytes)
        assertEquals("image/png", meta.mediaType)
        assertEquals("shot.png", meta.name)
        assertEquals("PNG · 800×600 · 240.0 KB", readImageMetaLabel(meta))

        val nested = parseReadImageMeta("""{"attachment":{"mediaType":"image/jpeg","bytes":512,"width":1200,"height":900,"originalDimensions":{"width":2400,"height":1800}}}""")!!
        assertEquals("2400", nested.originalWidth.toString())
        assertEquals("原图 2400×1800", readImageMetaLabel(nested).substringAfterLast(" · "))

        val original = parseReadImageMeta("""{"mediaType":"image/webp","width":1200,"height":900,"originalDimensions":{"width":1200,"height":900}}""")!!
        assertEquals("WEBP · 1200×900", readImageMetaLabel(original))
        assertEquals("", formatReadImageBytes(original.bytes))

        val small = parseReadImageMeta("""{"mediaType":"image/gif","bytes":999,"width":16,"height":16}""")!!
        assertEquals("GIF · 16×16 · 999 B", readImageMetaLabel(small))
        val mib = parseReadImageMeta("""{"mediaType":"image/png","bytes":2097152,"width":10,"height":10}""")!!
        assertEquals("PNG · 10×10 · 2.0 MB", readImageMetaLabel(mib))

        assertNull(parseReadImageMeta(""))
        assertNull(parseReadImageMeta("not json"))
        assertNull(parseReadImageMeta("""{"mediaType":"image/png"}"""))
        assertNull(parseReadImageMeta("""{"width":0,"height":10}"""))
        assertEquals("PNG", readImageMediaLabel("image/png"))
        assertEquals("JPEG", readImageMediaLabel("IMAGE/JPEG"))
        assertEquals("SVG", readImageMediaLabel("image/svg+xml").take(3))
        assertEquals("", readImageMediaLabel(""))
        assertEquals("5.0 KB", formatReadImageBytes(5120))
        assertEquals("1.5 MB", formatReadImageBytes(1572864))
    }
}
