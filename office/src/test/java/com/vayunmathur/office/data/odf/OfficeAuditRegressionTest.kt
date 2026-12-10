package com.vayunmathur.office.data.odf

import com.vayunmathur.library.ui.odf.OdfCell
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfMetadata
import com.vayunmathur.library.ui.odf.OdfRow
import com.vayunmathur.library.ui.odf.OdfSheet
import com.vayunmathur.office.util.OfficeNative
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests for parser, numfmt, zip-safety, and workbook serialization fixes:
 * 1. CSV UTF-8 BOM stripping so leading quoted fields stay intact.
 * 2. ExcelNumFmt `A/P` time marker (no stray literal `" A/P"` token).
 * 3. ODF SVG path `Z <number>` termination and cyclic `parent-style-name` cycle guard.
 * 4. Truncated ODF slides & styles XML termination.
 * 5. XLSX whole-sheet condFormat/validation/mergeCell bounds, hostile col ref, and quoted sheet names.
 * 6. Zip path-traversal filtering in OoxmlPackage.read.
 * 7. Non-finite Double filtering in OfficeNative.buildWorkbookJson.
 */
class OfficeAuditRegressionTest {

    @Test
    fun `csv strips utf8 bom before opening leading quoted field`() {
        val csv = "\uFEFF\"Hello, World\",42\nPlain,99"
        val doc = OdfParser.parseCsv(csv, "bom.csv")
        assertEquals(2, doc.sheets[0].rows.size)
        assertEquals("Hello, World", doc.sheets[0].rows[0].cells[0].text)
        assertEquals("42", doc.sheets[0].rows[0].cells[1].text)
    }

    @Test
    fun `excel numfmt parses A_P marker without emitting literal A_P text`() {
        val fmt = ExcelNumFmt.parse("h:mm A/P")
        assertNotNull(fmt)
        assertEquals(
            listOf("hours", "text", "minutes", "text", "am-pm"),
            fmt.dateTimeTokens.map { it.kind },
        )
        assertEquals(" ", fmt.dateTimeTokens[3].text)
    }

    @Test
    fun `svg path trailing number after Z does not loop forever`() {
        val (pts, closed) = OdfParser.sampleSvgPath("M 0 0 L 10 10 Z 5 6", listOf(0f, 0f, 10f, 10f), 0f, 0f, 10f, 10f)
        assertTrue(closed)
        assertTrue(pts.size in 2..10, "expected bounded vertex list, got ${pts.size}")
    }

    @Test
    fun `cyclic odf parent styles and truncated slides or styles terminate safely`() {
        val cyclicXml = """
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:styles>
                <style:style style:name="A" style:parent-style-name="B">
                  <style:text-properties fo:font-weight="bold"/>
                </style:style>
                <style:style style:name="B" style:parent-style-name="A">
                  <style:text-properties fo:font-style="italic"/>
                </style:style>
              </office:styles>
            </office:document-styles>
        """.trimIndent()
        val styles = OdfParser.parseStyles(cyclicXml)
        val resolved = OdfParser.resolveStyle("A", styles)
        assertTrue(resolved.bold && resolved.italic)

        // Truncated styles & slides XML (unclosed elements) must terminate instead of hanging.
        val truncatedStyle = """
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0">
              <office:styles><style:style style:name="T"><style:text-properties/>
        """.trimIndent()
        assertTrue(OdfParser.parseStyles(truncatedStyle).containsKey("T"))

        val truncatedSlide = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:presentation>
                <draw:page draw:name="S1"><draw:frame><draw:text-box><text:p>Hi
        """.trimIndent()
        val pres = OdfParser.parsePresentation(truncatedSlide, emptyMap(), "trunc.odp", OdfMetadata(), emptyMap())
        assertEquals(1, pres.slides.size)
    }

    @Test
    fun `xlsx whole-sheet condformat validation merge and hostile col do not freeze or oom`() {
        val xlsxBytes = zipOf(
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="My Sheet" sheetId="1" r:id="rId1"/></sheets>
                  <definedNames>
                    <definedName name="Sales">'My Sheet'!${'$'}A${'$'}1:${'$'}B${'$'}2</definedName>
                  </definedNames>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1"><v>10</v></c>
                      <c r="ZZZZZ1"><v>99</v></c>
                    </row>
                  </sheetData>
                  <mergeCells><mergeCell ref="A1:XFD1048576"/></mergeCells>
                  <conditionalFormatting sqref="A1:XFD1048576">
                    <cfRule type="cellIs" operator="greaterThan"><formula>5</formula></cfRule>
                  </conditionalFormatting>
                  <dataValidations>
                    <dataValidation type="whole" sqref="A1:XFD1048576"><formula1>0</formula1></dataValidation>
                  </dataValidations>
                </worksheet>
            """.trimIndent(),
        )
        val doc = OoxmlImporter.import(xlsxBytes, "bounds.xlsx") as OdfDocument.Spreadsheet
        assertEquals(1, doc.sheets[0].rows.size)
        assertEquals(1, doc.sheets[0].rows[0].cells.size)
        assertEquals("10", doc.sheets[0].rows[0].cells[0].text)
        assertTrue(doc.sheets[0].rows[0].cells[0].condFormats.isNotEmpty())
        assertNotNull(doc.sheets[0].rows[0].cells[0].validationName)
        assertEquals("'My Sheet'.A1:'My Sheet'.B2", doc.namedRanges.first().cellRangeAddress)
    }

    @Test
    fun `ooxml package ignores zip path traversal entries`() {
        val bytes = zipOf(
            "../evil.xml" to "<evil/>",
            "/absolute.xml" to "<abs/>",
            "word/document.xml" to "<w:document/>",
        )
        val pkg = OoxmlPackage.read(bytes)
        assertFalse(pkg.entries.containsKey("../evil.xml"))
        assertFalse(pkg.entries.containsKey("/absolute.xml"))
        assertTrue(pkg.entries.containsKey("word/document.xml"))
    }

    @Test
    fun `buildWorkbookJson filters non-finite doubles instead of throwing`() {
        val sheet = OdfSheet(
            name = "S1",
            rows = listOf(
                OdfRow(
                    listOf(
                        OdfCell(text = "NaN", numberValue = Double.NaN),
                        OdfCell(text = "Inf", numberValue = Double.POSITIVE_INFINITY),
                        OdfCell(text = "3.5", numberValue = 3.5),
                    ),
                ),
            ),
        )
        val json = OfficeNative.buildWorkbookJson(listOf(sheet))
        assertTrue(json.contains("3.5"))
        assertFalse(json.contains("Infinity"))
    }

    private fun zipOf(vararg parts: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { z ->
            for ((name, body) in parts) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
