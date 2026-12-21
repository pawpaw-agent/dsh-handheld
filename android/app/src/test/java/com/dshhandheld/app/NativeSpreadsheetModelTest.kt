package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun styledFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Formatted" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="2"><numFmt numFmtId="164" formatCode="#,##0.00"/><numFmt numFmtId="165" formatCode="yyyy-mm-dd"/></numFmts><fonts count="2"><font/><font><b/></font></fonts><cellXfs count="6"><xf numFmtId="0" fontId="0"/><xf numFmtId="14" fontId="0"/><xf numFmtId="164" fontId="1"/><xf numFmtId="10" fontId="0"/><xf numFmtId="165" fontId="0"/><xf numFmtId="18" fontId="0"/></cellXfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1">
                <c r="A1" s="1"><v>45292</v></c><c r="B1" s="2"><v>1234.5</v></c><c r="C1" s="3"><v>0.25</v></c><c r="D1" s="4"><v>45292</v></c><c r="E1" s="5"><v>0.5</v></c><c r="F1"><v>42</v></c>
            </row></sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun formatsBuiltinAndCustomNumberAndDateFormats() {
        assertEquals("1,234.50", formatExcelNumber(1234.5, "#,##0.00"))
        assertEquals("25.00%", formatExcelNumber(0.25, "0.00%"))
        assertEquals("1/1/24", formatExcelNumber(45292.0, "m/d/yy"))
        assertEquals("2026-12-21", formatExcelNumber(46377.0, "yyyy-mm-dd"))
        assertEquals("12:00 PM", formatExcelNumber(0.5, "h:mm AM/PM"))
        assertEquals("1:30:05 PM", formatExcelNumber(0.5 + 1.5 / 24.0 + 5.0 / 86400.0, "h:mm:ss AM/PM"))
        assertEquals("$1,234.50", formatExcelNumber(1234.5, "[$$-409]#,##0.00"))
        assertEquals("(1,234.50)", formatExcelNumber(-1234.5, "#,##0.00;(#,##0.00)"))
        assertNull(formatExcelNumber(1.5, "General"))
    }

    @Test
    fun appliesStylesBoldAndFormattingToCells() {
        val result = parseXlsx(styledFixture()) as XlsxParseResult.Ok
        val row = result.workbook.sheets[0].rows[0]
        assertEquals(SpreadsheetCell("1/1/24", numeric = true), row[0])
        assertEquals(SpreadsheetCell("1,234.50", numeric = true, bold = true), row[1])
        assertEquals(SpreadsheetCell("25.00%", numeric = true), row[2])
        assertEquals(SpreadsheetCell("2024-01-01", numeric = true), row[3])
        assertEquals(SpreadsheetCell("12:00 PM", numeric = true), row[4])
        assertEquals(SpreadsheetCell("42", numeric = true), row[5])
    }

    private fun visualFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Visual" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="3"><font/><font><b/></font><font><i/><color rgb="FFFF0000"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFFFFF00"/></patternFill></fill></fills><cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0"/><xf numFmtId="0" fontId="2" fillId="1"><alignment horizontal="center"/></xf><xf numFmtId="0" fontId="0" fillId="0"><alignment horizontal="right"/></xf><xf numFmtId="0" fontId="1" fillId="0"><alignment horizontal="left"/></xf></cellXfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols><col min="1" max="1" width="20" customWidth="1"/><col min="2" max="3" width="10"/></cols><sheetData>
                <row r="1"><c r="A1" s="1" t="inlineStr"><is><t>Note</t></is></c><c r="B1" s="2"><v>7</v></c><c r="C1" s="3" t="inlineStr"><is><t>Left</t></is></c></row>
                <row r="2"><c r="A2" t="inlineStr"><is><t>Plain</t></is></c></row>
                <row r="3"><c r="A3" s="1" t="inlineStr"><is><t>Merged</t></is></c><c r="B3"><v>1</v></c></row>
                <row r="4"><c r="E4" s="1" t="inlineStr"><is><t>Tall</t></is></c></row>
            </sheetData><mergeCells count="2"><mergeCell ref="A3:C3"/><mergeCell ref="E4:E5"/></mergeCells></worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun parsesMergesColumnWidthsColorsItalicAndAlignment() {
        val result = parseXlsx(visualFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        assertEquals("Visual", sheet.name)
        assertEquals(listOf(20f, 10f, 10f, 0f, 0f), sheet.columnWidths)
        assertEquals(listOf(SpreadsheetMerge(2, 2, 0, 2), SpreadsheetMerge(3, 4, 4, 4)), sheet.merges)
        assertEquals(5, sheet.rowCount)
        assertEquals(5, sheet.columnCount)
        val note = sheet.rows[0][0]
        assertEquals("Note", note.text)
        assertEquals(true, note.italic)
        assertEquals(false, note.bold)
        assertEquals(0xFFFF0000.toInt(), note.textColor)
        assertEquals(0xFFFFFF00.toInt(), note.fillColor)
        assertEquals(SpreadsheetAlign.Center, note.align)
        assertEquals(SpreadsheetAlign.Right, sheet.rows[0][1].align)
        assertEquals(true, sheet.rows[0][2].bold)
        assertEquals(SpreadsheetAlign.Left, sheet.rows[0][2].align)
        assertEquals("Merged", sheet.rows[2][0].text)
        assertEquals("Tall", sheet.rows[3][4].text)
    }

    private fun themeFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Themed" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/theme/theme1.xml", """<?xml version="1.0"?><a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:themeElements><a:clrScheme name="Office"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="44546A"/></a:dk2><a:lt2><a:srgbClr val="E7E6E6"/></a:lt2><a:accent1><a:srgbClr val="4472C4"/></a:accent1><a:accent2><a:srgbClr val="ED7D31"/></a:accent2><a:accent3><a:srgbClr val="A5A5A5"/></a:accent3><a:accent4><a:srgbClr val="FFC000"/></a:accent4><a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="70AD47"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme></a:themeElements></a:theme>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font/><font><i/><color theme="4" tint="0.5"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="solid"><fgColor theme="4"/></patternFill></fill></fills><cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0"/><xf numFmtId="0" fontId="1" fillId="0"/><xf numFmtId="0" fontId="0" fillId="1"/></cellXfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1" ht="30" customHeight="1"><c r="A1" s="1" t="inlineStr"><is><t>Themed</t></is></c><c r="B1" s="2"><v>5</v></c></row>
                <row r="2" ht="18"><c r="A2" t="inlineStr"><is><t>Short</t></is></c></row>
            </sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun resolvesThemeColorsTintsAndRowHeights() {
        val result = parseXlsx(themeFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        assertEquals(listOf(30f, 18f), sheet.rowHeights)
        val themed = sheet.rows[0][0]
        assertTrue(themed.italic)
        assertEquals(0xFFA2B9E2.toInt(), themed.textColor)
        assertEquals("5", sheet.rows[0][1].text)
        assertEquals(0xFF4472C4.toInt(), sheet.rows[0][1].fillColor)
    }

    private fun borderFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Borders" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><borders count="2"><border/><border><left style="thin"><color rgb="FF0000FF"/></left><right style="thin"><color rgb="FF0000FF"/></right><top style="thin"><color rgb="FF0000FF"/></top><bottom style="thin"><color rgb="FF0000FF"/></bottom></border></borders><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/><xf numFmtId="0" fontId="0" fillId="0" borderId="1" applyBorder="1"/></cellXfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" s="1" t="inlineStr"><is><t>Boxed</t></is></c><c r="B1" t="inlineStr"><is><t>Plain</t></is></c></row></sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun parsesCellBorders() {
        val result = parseXlsx(borderFixture()) as XlsxParseResult.Ok
        val row = result.workbook.sheets[0].rows[0]
        val boxed = row[0]
        assertEquals(0xFF0000FF.toInt(), boxed.borderTop)
        assertEquals(0xFF0000FF.toInt(), boxed.borderRight)
        assertEquals(0xFF0000FF.toInt(), boxed.borderBottom)
        assertEquals(0xFF0000FF.toInt(), boxed.borderLeft)
        assertTrue(row[1].borderTop == null && row[1].borderLeft == null)
    }

    private fun conditionalFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Rules" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><dxfs count="3"><dxf><font><color rgb="FFFF0000"/></font><fill><patternFill patternType="solid"><fgColor rgb="FFFFFF00"/></patternFill></fill></dxf><dxf><font><b/><color rgb="FF0000FF"/></font></dxf><dxf><fill><patternFill patternType="solid"><fgColor rgb="FF00FF00"/></patternFill></fill></dxf></dxfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1"><v>150</v></c><c r="B1"><v>5</v></c><c r="C1" t="inlineStr"><is><t>Hello World</t></is></c></row>
                <row r="2"><c r="A2"><v>50</v></c><c r="B2"><v>5</v></c><c r="C2" t="inlineStr"><is><t>bye</t></is></c></row>
                <row r="3"><c r="A3"><v>150</v></c><c r="B3"><v>5</v></c></row>
            </sheetData>
            <conditionalFormatting sqref="A1:A3">
                <cfRule type="cellIs" dxfId="0" priority="2" operator="greaterThan"><formula>100</formula></cfRule>
                <cfRule type="cellIs" dxfId="2" priority="1" operator="greaterThan"><formula>100</formula></cfRule>
            </conditionalFormatting>
            <conditionalFormatting sqref="B1:B3"><cfRule type="cellIs" dxfId="1" priority="1" operator="lessThan"><formula>10</formula></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="C1:C2"><cfRule type="containsText" dxfId="2" priority="1" operator="containsText" text="hello"><formula>NOT(ISERROR(SEARCH("hello",C1)))</formula></cfRule></conditionalFormatting>
            </worksheet>""")
        }
        return out.toByteArray()
    }

    private fun borderStylesFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Lines" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><borders count="3">
                <border/>
                <border>
                    <left style="double"><color rgb="FF445566"/></left>
                    <right style="dashed"><color rgb="FF223344"/></right>
                    <top style="medium"><color rgb="FF112233"/></top>
                    <bottom style="dotted"><color rgb="FF334455"/></bottom>
                </border>
                <border>
                    <left style="mediumDashed"><color rgb="FF8899AA"/></left>
                    <right style="dashDot"><color rgb="FF667788"/></right>
                    <top style="thick"><color rgb="FF556677"/></top>
                    <bottom style="hair"><color rgb="FF778899"/></bottom>
                </border>
            </borders>
            <cellXfs count="3">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="0" fontId="0" fillId="0" borderId="1" applyBorder="1"/>
                <xf numFmtId="0" fontId="0" fillId="0" borderId="2" applyBorder="1"/>
            </cellXfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" s="1" t="inlineStr"><is><t>Mixed</t></is></c><c r="B1" s="2" t="inlineStr"><is><t>More</t></is></c></row></sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun parsesBorderLineStylesAndDashPatterns() {
        val result = parseXlsx(borderStylesFixture()) as XlsxParseResult.Ok
        val row = result.workbook.sheets[0].rows[0]
        val mixed = row[0]
        assertEquals(0xFF112233.toInt(), mixed.borderTop)
        assertEquals(0xFF223344.toInt(), mixed.borderRight)
        assertEquals(0xFF334455.toInt(), mixed.borderBottom)
        assertEquals(0xFF445566.toInt(), mixed.borderLeft)
        assertEquals(SpreadsheetBorderStyle.Medium, mixed.borderTopStyle)
        assertEquals(SpreadsheetBorderStyle.Dashed, mixed.borderRightStyle)
        assertEquals(SpreadsheetBorderStyle.Dotted, mixed.borderBottomStyle)
        assertEquals(SpreadsheetBorderStyle.Double, mixed.borderLeftStyle)

        val more = row[1]
        assertEquals(0xFF556677.toInt(), more.borderTop)
        assertEquals(0xFF667788.toInt(), more.borderRight)
        assertEquals(0xFF778899.toInt(), more.borderBottom)
        assertEquals(0xFF8899AA.toInt(), more.borderLeft)
        assertEquals(SpreadsheetBorderStyle.Thick, more.borderTopStyle)
        assertEquals(SpreadsheetBorderStyle.Dashed, more.borderRightStyle)
        assertEquals(SpreadsheetBorderStyle.Thin, more.borderBottomStyle)
        assertEquals(SpreadsheetBorderStyle.Dashed, more.borderLeftStyle)

        assertEquals(floatArrayOf(6f, 4f).toList(), spreadsheetBorderDashPattern(SpreadsheetBorderStyle.Dashed)?.toList())
        assertEquals(floatArrayOf(2f, 3f).toList(), spreadsheetBorderDashPattern(SpreadsheetBorderStyle.Dotted)?.toList())
        assertNull(spreadsheetBorderDashPattern(SpreadsheetBorderStyle.Thin))
        assertNull(spreadsheetBorderDashPattern(SpreadsheetBorderStyle.Double))
    }

    @Test
    fun appliesConditionalFormattingRulesWithPriorityAndText() {
        val result = parseXlsx(conditionalFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        val a1 = sheet.rows[0][0]
        assertEquals("150", a1.text)
        assertTrue(a1.numeric)
        // 两条 >100 规则：priority 2（黄底红字）先应用，priority 1（绿底）后应用覆盖填充，文字色保留。
        assertEquals(0xFF00FF00.toInt(), a1.fillColor)
        assertEquals(0xFFFF0000.toInt(), a1.textColor)
        assertEquals(0xFF00FF00.toInt(), sheet.rows[2][0].fillColor)

        // A2=50 不满足 >100，保持原样。
        assertNull(sheet.rows[1][0].fillColor)
        assertNull(sheet.rows[1][0].textColor)

        // B 列 <10：粗体蓝字。
        val b1 = sheet.rows[0][1]
        assertTrue(b1.bold)
        assertEquals(0xFF0000FF.toInt(), b1.textColor)
        assertTrue(sheet.rows[1][1].bold)
        assertTrue(sheet.rows[2][1].bold)

        // containsText 大小写不敏感；不匹配的单元格不变。
        assertEquals(0xFF00FF00.toInt(), sheet.rows[0][2].fillColor)
        assertNull(sheet.rows[1][2].fillColor)
    }

    private fun dxfBorderFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="DxfLines" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/styles.xml", """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><borders count="2"><border/><border><top style="thin"><color rgb="FFAAAAAA"/></top></border></borders><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0"/></cellXfs><dxfs count="2"><dxf><border><top style="double"><color rgb="FF112233"/></top><right style="dashed"><color rgb="FF445566"/></right><bottom style="dotted"><color rgb="FF778899"/></bottom><left style="medium"><color rgb="FFAABBCC"/></left></border></dxf><dxf><font><color rgb="FFFF0000"/></font><border><bottom style="thick"><color rgb="FF000000"/></bottom></border></dxf></dxfs></styleSheet>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1"><v>150</v></c><c r="B1" s="1"><v>150</v></c></row>
                <row r="2"><c r="A2"><v>50</v></c></row>
            </sheetData>
            <conditionalFormatting sqref="A1:A2"><cfRule type="cellIs" dxfId="0" priority="1" operator="greaterThan"><formula>100</formula></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="B1"><cfRule type="cellIs" dxfId="1" priority="1" operator="greaterThan"><formula>100</formula></cfRule></conditionalFormatting>
            </worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun appliesDxfBordersIncludingBorderOnlyRulesAndPreservesOtherSides() {
        val result = parseXlsx(dxfBorderFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        val a1 = sheet.rows[0][0]
        // 仅边框的 dxf 也要生效；四边各自颜色/线型。
        assertEquals(0xFF112233.toInt(), a1.borderTop)
        assertEquals(0xFF445566.toInt(), a1.borderRight)
        assertEquals(0xFF778899.toInt(), a1.borderBottom)
        assertEquals(0xFFAABBCC.toInt(), a1.borderLeft)
        assertEquals(SpreadsheetBorderStyle.Double, a1.borderTopStyle)
        assertEquals(SpreadsheetBorderStyle.Dashed, a1.borderRightStyle)
        assertEquals(SpreadsheetBorderStyle.Dotted, a1.borderBottomStyle)
        assertEquals(SpreadsheetBorderStyle.Medium, a1.borderLeftStyle)
        // 不匹配的单元格不应用 dxf 边框。
        val a2 = sheet.rows[1][0]
        assertNull(a2.borderTop)
        assertNull(a2.borderLeft)
        assertEquals(SpreadsheetBorderStyle.Thin, a2.borderTopStyle)

        // B1 原有上边框保留；dxf 的文字色与下边框叠加。
        val b1 = sheet.rows[0][1]
        assertEquals(0xFFFF0000.toInt(), b1.textColor)
        assertEquals(0xFFAAAAAA.toInt(), b1.borderTop)
        assertEquals(SpreadsheetBorderStyle.Thin, b1.borderTopStyle)
        assertEquals(0xFF000000.toInt(), b1.borderBottom)
        assertEquals(SpreadsheetBorderStyle.Thick, b1.borderBottomStyle)
        assertNull(b1.borderRight)
        assertNull(b1.borderLeft)
    }

    private fun colorScaleFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Scale" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1"><v>0</v></c><c r="B1"><v>0</v></c></row>
                <row r="2"><c r="A2"><v>50</v></c><c r="B2"><v>50</v></c></row>
                <row r="3"><c r="A3"><v>100</v></c><c r="B3"><v>100</v></c></row>
            </sheetData>
            <conditionalFormatting sqref="A1:A3">
                <cfRule type="colorScale" priority="1"><colorScale>
                    <cfvo type="min"/><cfvo type="num" val="50"/><cfvo type="max"/>
                    <color rgb="FFFF0000"/><color rgb="FFFFFF00"/><color rgb="FF00FF00"/>
                </colorScale></cfRule>
            </conditionalFormatting>
            <conditionalFormatting sqref="B1:B3">
                <cfRule type="colorScale" priority="1"><colorScale>
                    <cfvo type="min"/><cfvo type="max"/>
                    <color rgb="FFFF0000"/><color rgb="FF00FF00"/>
                </colorScale></cfRule>
            </conditionalFormatting>
            </worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun appliesColorScaleConditionalFormatting() {
        val result = parseXlsx(colorScaleFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        // 三色色阶：min=0 红、num=50 黄、max=100 绿。
        assertEquals(0xFFFF0000.toInt(), sheet.rows[0][0].fillColor)
        assertEquals(0xFFFFFF00.toInt(), sheet.rows[1][0].fillColor)
        assertEquals(0xFF00FF00.toInt(), sheet.rows[2][0].fillColor)
        // 两色色阶：中间值 50 在 0..100 间线性插值为红绿中点。
        assertEquals(0xFFFF0000.toInt(), sheet.rows[0][1].fillColor)
        assertEquals(0xFF808000.toInt(), sheet.rows[1][1].fillColor)
        assertEquals(0xFF00FF00.toInt(), sheet.rows[2][1].fillColor)
        // 原始单元格文本不受影响。
        assertEquals("50", sheet.rows[1][0].text)
    }

    private fun dataBarFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Bars" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1"><v>0</v></c><c r="B1"><v>0</v></c></row>
                <row r="2"><c r="A2"><v>50</v></c><c r="B2"><v>50</v></c></row>
                <row r="3"><c r="A3"><v>100</v></c><c r="B3"><v>100</v></c></row>
            </sheetData>
            <conditionalFormatting sqref="A1:A3"><cfRule type="dataBar" priority="1"><dataBar minLength="0" maxLength="100">
                <cfvo type="min"/><cfvo type="max"/><color rgb="FF638EC6"/>
            </dataBar></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="B1:B3"><cfRule type="dataBar" priority="1"><dataBar showValue="0" minLength="20" maxLength="80">
                <cfvo type="num" val="0"/><cfvo type="max"/><color rgb="FF00AA00"/>
            </dataBar></cfRule></conditionalFormatting>
            </worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun appliesDataBarConditionalFormatting() {
        val result = parseXlsx(dataBarFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        val a1 = sheet.rows[0][0]
        val a2 = sheet.rows[1][0]
        val a3 = sheet.rows[2][0]
        assertEquals(0f, a1.dataBarFraction ?: -1f, 0.001f)
        assertEquals(0.5f, a2.dataBarFraction ?: -1f, 0.001f)
        assertEquals(1f, a3.dataBarFraction ?: -1f, 0.001f)
        assertEquals(0xFF638EC6.toInt(), a2.dataBarColor)
        assertTrue(a2.dataBarShowValue)
        assertEquals("50", a2.text)

        val b1 = sheet.rows[0][1]
        val b2 = sheet.rows[1][1]
        val b3 = sheet.rows[2][1]
        // minLength=20 / maxLength=80：0→0.2，50→0.5，100→0.8；showValue=0 时文本仍保留但 UI 不显示。
        assertEquals(0.2f, b1.dataBarFraction ?: -1f, 0.001f)
        assertEquals(0.5f, b2.dataBarFraction ?: -1f, 0.001f)
        assertEquals(0.8f, b3.dataBarFraction ?: -1f, 0.001f)
        assertEquals(0xFF00AA00.toInt(), b2.dataBarColor)
        assertFalse(b2.dataBarShowValue)
        assertEquals("50", b2.text)
    }

    private fun iconSetFixture(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Icons" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put(zip, "xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1"><v>10</v></c><c r="B1"><v>1</v></c><c r="C1"><v>25</v></c><c r="D1" t="inlineStr"><is><t>text</t></is></c></row>
                <row r="2"><c r="A2"><v>50</v></c><c r="B2"><v>2</v></c><c r="C2"><v>75</v></c><c r="D2"><v>1</v></c></row>
                <row r="3"><c r="A3"><v>90</v></c><c r="B3"><v>3</v></c><c r="C3"><v>150</v></c></row>
            </sheetData>
            <conditionalFormatting sqref="A1:A3"><cfRule type="iconSet" priority="1"><iconSet iconSet="3Arrows">
                <cfvo type="percent" val="0"/><cfvo type="percent" val="33"/><cfvo type="percent" val="67"/>
            </iconSet></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="B1:B3"><cfRule type="iconSet" priority="1"><iconSet iconSet="3TrafficLights1" showValue="0" reverse="1">
                <cfvo type="num" val="1"/><cfvo type="num" val="2"/><cfvo type="num" val="3"/>
            </iconSet></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="C1:C3"><cfRule type="iconSet" priority="1"><iconSet iconSet="3Symbols">
                <cfvo type="num" val="0"/><cfvo type="num" val="50"/><cfvo type="num" val="100"/>
            </iconSet></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="D1:D2"><cfRule type="iconSet" priority="1"><iconSet iconSet="3Arrows">
                <cfvo type="num" val="0"/><cfvo type="num" val="0"/><cfvo type="num" val="1"/>
            </iconSet></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="D2"><cfRule type="iconSet" priority="2"><iconSet iconSet="9Bogus">
                <cfvo type="num" val="0"/>
            </iconSet></cfRule></conditionalFormatting>
            </worksheet>""")
        }
        return out.toByteArray()
    }

    @Test
    fun appliesIconSetConditionalFormatting() {
        val result = parseXlsx(iconSetFixture()) as XlsxParseResult.Ok
        val sheet = result.workbook.sheets[0]
        // 3Arrows + percent 0/33/67：10→低(0)、50→中(1)、90→高(2)。
        val a1 = sheet.rows[0][0]
        val a2 = sheet.rows[1][0]
        val a3 = sheet.rows[2][0]
        assertEquals("3Arrows", a1.iconSet)
        assertEquals(0, a1.iconSetLevel)
        assertEquals(1, a2.iconSetLevel)
        assertEquals(2, a3.iconSetLevel)
        assertEquals(3, a1.iconSetCount)
        assertTrue(a1.iconSetShowValue)

        // 3TrafficLights1 + showValue=0 + reverse=1：数值仍保留，级别反转 2/1/0，默认不显示原值。
        val b1 = sheet.rows[0][1]
        val b2 = sheet.rows[1][1]
        val b3 = sheet.rows[2][1]
        assertEquals("3TrafficLights1", b1.iconSet)
        assertEquals(2, b1.iconSetLevel)
        assertEquals(1, b2.iconSetLevel)
        assertEquals(0, b3.iconSetLevel)
        assertFalse(b1.iconSetShowValue)
        assertEquals("1", b1.text)

        // 3Symbols 数值阈值 0/50/100。
        assertEquals("3Symbols", sheet.rows[0][2].iconSet)
        assertEquals(0, sheet.rows[0][2].iconSetLevel)
        assertEquals(1, sheet.rows[1][2].iconSetLevel)
        assertEquals(2, sheet.rows[2][2].iconSetLevel)

        // 文本单元格不套图标；未知 iconSet 名被忽略，但同范围合法规则仍生效。
        assertNull(sheet.rows[0][3].iconSet)
        assertEquals("3Arrows", sheet.rows[1][3].iconSet)
        assertEquals(2, sheet.rows[1][3].iconSetLevel)
    }

    @Test
    fun mapsIconSetVisualGlyphsAndColors() {
        assertEquals("↓", spreadsheetIconVisual("3Arrows", 0, 3).glyph)
        assertEquals("→", spreadsheetIconVisual("3Arrows", 1, 3).glyph)
        assertEquals("↑", spreadsheetIconVisual("3Arrows", 2, 3).glyph)
        assertEquals(0xFFC00000.toInt(), spreadsheetIconVisual("3Arrows", 0, 3).color)
        assertEquals(0xFFBF9000.toInt(), spreadsheetIconVisual("3Arrows", 1, 3).color)
        assertEquals(0xFF00A050.toInt(), spreadsheetIconVisual("3Arrows", 2, 3).color)
        assertEquals("●", spreadsheetIconVisual("3TrafficLights1", 1, 3).glyph)
        assertEquals(0xFFC00000.toInt(), spreadsheetIconVisual("3TrafficLights1", 0, 3).color)
        assertEquals(0xFF00A050.toInt(), spreadsheetIconVisual("3TrafficLights2", 0, 3).color)
        assertEquals(0xFFC00000.toInt(), spreadsheetIconVisual("3TrafficLights2", 2, 3).color)
        assertEquals("✓", spreadsheetIconVisual("3Symbols", 2, 3).glyph)
        assertEquals("×", spreadsheetIconVisual("3Signs", 0, 3).glyph)
        assertEquals("★", spreadsheetIconVisual("4Rating", 2, 4).glyph)
        assertEquals("●", spreadsheetIconVisual("5Quarters", 4, 5).glyph)
        assertEquals("⚑", spreadsheetIconVisual("3Flags", 0, 3).glyph)
        assertEquals(0xFF9E9E9E.toInt(), spreadsheetIconVisual("3ArrowsGray", 0, 3).color)
        // 越界级别钳制到合法范围。
        assertEquals("↑", spreadsheetIconVisual("3Arrows", 99, 3).glyph)
        assertEquals("↓", spreadsheetIconVisual("3Arrows", -5, 3).glyph)
        // 阈值判定直接单测。
        assertEquals(0, iconSetLevelFor(1.0, listOf(0.0, 33.0, 67.0)))
        assertEquals(1, iconSetLevelFor(50.0, listOf(0.0, 33.0, 67.0)))
        assertEquals(2, iconSetLevelFor(100.0, listOf(0.0, 33.0, 67.0)))
    }

    @Test
    fun groupsRowsIntoBlocksAroundVerticalMerges() {
        assertEquals(
            listOf(0..0, 1..1, 2..5, 6..6),
            spreadsheetRowBlocks(
                listOf(SpreadsheetMerge(2, 4, 0, 0), SpreadsheetMerge(3, 5, 1, 1)),
                rowCount = 7,
            ),
        )
        // 纯水平合并不分组。
        assertEquals(
            listOf(0..0, 1..1, 2..2),
            spreadsheetRowBlocks(listOf(SpreadsheetMerge(1, 1, 0, 2)), rowCount = 3),
        )
        // 重叠链继续扩展，水平合并混入不改变分组。
        assertEquals(
            listOf(0..2, 3..3),
            spreadsheetRowBlocks(
                listOf(SpreadsheetMerge(0, 1, 0, 0), SpreadsheetMerge(1, 2, 0, 0), SpreadsheetMerge(3, 3, 0, 1)),
                rowCount = 4,
            ),
        )
        // 越界 rowEnd 钳制到表尾；空合并/空表。
        assertEquals(listOf(0..2), spreadsheetRowBlocks(listOf(SpreadsheetMerge(0, 99, 0, 0)), rowCount = 3))
        assertEquals(listOf(0..0, 1..1, 2..2), spreadsheetRowBlocks(emptyList(), rowCount = 3))
        assertTrue(spreadsheetRowBlocks(emptyList(), rowCount = 0).isEmpty())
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
