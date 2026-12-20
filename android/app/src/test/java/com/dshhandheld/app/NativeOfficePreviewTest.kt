package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeOfficePreviewTest {
    @Test
    fun mapsHostOfficeFailuresToMobileCopy() {
        assertEquals("文件过大，无法转换为 PDF。", friendlyOfficeError("document-render/failed: too big [input-too-large]"))
        assertEquals("文件过大，无法转换为 PDF。", friendlyOfficeError("document-render/failed: too big [output-too-large]"))
        assertEquals("无法解析这个 Office 文件。", friendlyOfficeError("document-render/failed: bad [invalid-document]"))
        assertEquals("无法解析这个 Office 文件。", friendlyOfficeError("document-render/failed: bad [unsupported-format]"))
        assertEquals("Office 转换超时，请稍后重试。", friendlyOfficeError("document-render/failed: slow [timeout]"))
        assertEquals("Office 转换繁忙，请稍后重试。", friendlyOfficeError("document-render/failed: wait [busy]"))
        assertEquals("源文件已变化，请重新读取。", friendlyOfficeError("document-render/failed: changed [source-changed]"))
        assertEquals("此 Host 未提供 Office 转换，无法预览。", friendlyOfficeError("gateway/service-unavailable: missing"))
        assertEquals("此 Host 未提供 Office 转换，无法预览。", friendlyOfficeError("gateway/invocation-unavailable: missing"))
        assertTrue(friendlyOfficeError("document-render/failed: weird").startsWith("Office 预览失败"))
        assertTrue(friendlyOfficeError(null).isNotEmpty())
    }

    @Test
    fun parsesMissingFontMetadataSafely() {
        assertEquals(listOf("SimSun", "Calibri"), parseOfficeMissingFonts("{\"missingFonts\":[\"SimSun\",\" \",\"Calibri\",3]}"))
        assertTrue(parseOfficeMissingFonts("{\"missingFonts\":[]}").isEmpty())
        assertTrue(parseOfficeMissingFonts("not-json").isEmpty())
        assertTrue(parseOfficeMissingFonts(null).isEmpty())
        assertEquals(listOf("A"), parseOfficeMissingFonts("{\"generation\":\"g\",\"missingFonts\":[\" A \"]}"))
    }
}
