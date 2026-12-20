package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NativeSpreadsheetModelTest {
    private fun put(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray())
        zip.closeEntry()
    }

    private fun fixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/><sheet name="Data" sheetId="2" r:id="rId2"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="/xl/worksheets/sheet2.xml"/></Relationships>""")
            put(zip, "xl/sharedStrings.xml", """<?xml version="1.0"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Hello</t></si><si><r><t>Ri</t></r><r><t>ch</t></r></si></sst>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>Inline</t></is></c><c r="C1" t="n"><v>42</v></c><c r="D1" t="b"><v>1</v></c></row>
                <row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2" t="e"><v>#DIV/0!</v></c><c r="C2"><f>SUM(C1,1)</f></c><c r="D2" t="str"><v>formula text</v></c></row>
                <row r="4"><c r="B4"><v>3.5</v></c></row>
            </sheetData></worksheet>""")
            put(zip, "xl/worksheets/sheet2.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Second</t></is></c></row></sheetData></worksheet>""")
            put(zip, "xl/media/image1.png", "ignored")
        }
        return out.toByteArray()
    }

    @Test
    fun parsesSheetsStringsNumbersAndFormulas() {
        val result = parseXlsx(fixture())
        assertTrue(result is XlsxParseResult.Ok)
        val workbook = (result as XlsxParseResult.Ok).workbook
        assertFalse(workbook.truncated)
        assertEquals(listOf("Sheet1", "Data"), workbook.sheets.map { it.name })
        val sheet = workbook.sheets[0]
        assertEquals(4, sheet.rowCount)
        assertEquals(4, sheet.columnCount)
        assertEquals(SpreadsheetCell("Hello"), sheet.rows[0][0])
        assertEquals(SpreadsheetCell("Inline"), sheet.rows[0][1])
        assertEquals(SpreadsheetCell("42", numeric = true), sheet.rows[0][2])
        assertEquals(SpreadsheetCell("TRUE"), sheet.rows[0][3])
        assertEquals(SpreadsheetCell("Rich"), sheet.rows[1][0])
        assertEquals(SpreadsheetCell("#DIV/0!", error = true), sheet.rows[1][1])
        assertEquals(SpreadsheetCell("=SUM(C1,1)"), sheet.rows[1][2])
        assertEquals(SpreadsheetCell("formula text"), sheet.rows[1][3])
        assertTrue(sheet.rows[2].isEmpty())
        assertEquals(SpreadsheetCell(""), sheet.rows[3][0])
        assertEquals(SpreadsheetCell("3.5", numeric = true), sheet.rows[3][1])
        val second = workbook.sheets[1]
        assertEquals(SpreadsheetCell("Second"), second.rows[0][0])
    }

    @Test
    fun truncatesRowsColumnsAndCells() {
        val result = parseXlsx(fixture(), maxRows = 1, maxCols = 2, maxCells = 2)
        val workbook = (result as XlsxParseResult.Ok).workbook
        assertTrue(workbook.truncated)
        assertEquals(1, workbook.sheets[0].rowCount)
        assertEquals(2, workbook.sheets[0].columnCount)
    }

    @Test
    fun formatsExcelColumnLabels() {
        assertEquals("A", spreadsheetColumnLabel(0))
        assertEquals("Z", spreadsheetColumnLabel(25))
        assertEquals("AA", spreadsheetColumnLabel(26))
        assertEquals("AB", spreadsheetColumnLabel(27))
        assertEquals("ZZ", spreadsheetColumnLabel(701))
        assertEquals("AAA", spreadsheetColumnLabel(702))
    }

    @Test
    fun rejectsBrokenZipAndMissingWorkbook() {
        assertTrue(parseXlsx(byteArrayOf(1, 2, 3, 4)) is XlsxParseResult.Error)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> put(zip, "hello.txt", "not xlsx") }
        val error = parseXlsx(out.toByteArray())
        assertTrue(error is XlsxParseResult.Error)
        assertTrue((error as XlsxParseResult.Error).message.contains("workbook"))
    }

    @Test
    fun ignoresCellsBeyondColumnLimitWithoutLosingEarlierCells() {
        val result = parseXlsx(fixture(), maxRows = 3, maxCols = 1, maxCells = 10)
        val parsed = result as XlsxParseResult.Ok
        val sheet = parsed.workbook.sheets[0]
        assertTrue(parsed.workbook.truncated)
        assertEquals(SpreadsheetCell("Hello"), sheet.rows[0][0])
        assertEquals(1, sheet.columnCount)
        assertEquals(SpreadsheetCell("Rich"), sheet.rows[1][0])
    }
}
