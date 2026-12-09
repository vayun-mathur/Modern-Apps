package com.vayunmathur.office.data.odf

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.odf.ChartType
import com.vayunmathur.library.ui.odf.OdfChart
import com.vayunmathur.library.ui.odf.OdfChartSeries
import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfParagraph
import com.vayunmathur.library.ui.odf.OdfSpan
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.platform.save
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Regression tests for verified `:office` document I/O and parser bugs:
 * 1. Android 10+ SAF truncation (`"wt"` vs `"w"`) when overwriting a longer `content://` file.
 * 2. ODF re-save keeping `mimetype` STORED first, replacing edited chart objects, and XML-escaping manifest paths.
 * 3. Saving an extensionless `content://` OOXML document via `OpenableColumns.DISPLAY_NAME`.
 * 4. Truncated ODF XML termination and malformed XLSX/DOCX input bounds.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OfficeBugHuntRegressionTest {

    private val app: android.app.Application
        get() = ApplicationProvider.getApplicationContext()

    init {
        Robolectric.setupContentProvider(ModeAwareProvider::class.java, AUTHORITY)
    }

    /**
     * Simulates Android 10+ `DocumentsProvider`: `"w"` does NOT truncate existing bytes,
     * while `"wt"` truncates. Also serves `OpenableColumns.DISPLAY_NAME` for extensionless URIs.
     */
    class ModeAwareProvider : ContentProvider() {
        companion object {
            @Volatile var targetFile: File? = null
            @Volatile var displayName: String? = null
            @Volatile var lastMode: String? = null
        }

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            lastMode = mode
            val f = targetFile ?: return null
            var flags = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            if (mode.contains('t')) flags = flags or ParcelFileDescriptor.MODE_TRUNCATE
            return ParcelFileDescriptor.open(f, flags)
        }

        override fun query(
            uri: Uri,
            projection: Array<String>?,
            selection: String?,
            selectionArgs: Array<String>?,
            sortOrder: String?,
        ): Cursor? {
            val name = displayName ?: return null
            val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
            cursor.addRow(arrayOf(name))
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<String>?,
        ): Int = 0
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        ModeAwareProvider.targetFile = null
        ModeAwareProvider.displayName = null
        ModeAwareProvider.lastMode = null
    }

    private fun awaitSaveIdle(vm: OfficeViewModel) {
        repeat(400) {
            if (!vm.isSaving.value) return
            Thread.sleep(25)
        }
        assertFalse(vm.isSaving.value, "save should finish")
    }

    @Test
    fun `content uri write truncates stale trailing bytes using wt mode`() {
        val target = File(app.cacheDir, "saf-truncate.odt")
        val staleTail = ByteArray(16_384) { 0x5A.toByte() }
        target.writeBytes(staleTail)
        ModeAwareProvider.targetFile = target
        val uri = Uri.parse("content://$AUTHORITY/42")
        val shortDoc = OdfDocument.TextDocument(
            title = "Short",
            content = listOf(OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan("hi"))))),
        )
        try {
            OdfWriter.save(app, null, shortDoc, uri)
            assertEquals("wt", ModeAwareProvider.lastMode)
            assertTrue(target.length() < staleTail.size, "file must shrink when shorter doc is saved")
            ZipFile(target).use { z ->
                assertNotNull(z.getEntry("content.xml"))
            }
        } finally {
            target.delete()
        }
    }

    @Test
    fun `odf resave keeps mimetype stored first updates edited chart and escapes manifest xml`() {
        val first = File(app.cacheDir, "chart-first.odt")
        val second = File(app.cacheDir, "chart-second.odt")
        val chartV1 = OdfChart(
            type = ChartType.BAR,
            categories = listOf("Q1"),
            series = listOf(OdfChartSeries("Rev", listOf(10f))),
            title = "Old Chart Title",
        )
        val docV1 = OdfDocument.TextDocument(
            title = "Charts",
            content = listOf(OdfContentBlock.Chart(chartV1)),
            images = mapOf("Pictures/R&D.png" to byteArrayOf(1, 2, 3, 4)),
        )
        val docV2 = docV1.copy(
            content = listOf(OdfContentBlock.Chart(chartV1.copy(title = "Updated Chart Title"))),
        )
        try {
            OdfWriter.save(app, null, docV1, Uri.fromFile(first))
            OdfWriter.save(app, Uri.fromFile(first), docV2, Uri.fromFile(second))

            ZipFile(second).use { z ->
                val entries = z.entries().toList()
                assertEquals("mimetype", entries.first().name, "mimetype must be the first ZIP entry")
                assertEquals(ZipEntry.STORED, entries.first().method, "mimetype must be STORED uncompressed")

                val chartEntry = entries.firstOrNull { it.name.endsWith("/content.xml") }
                assertNotNull(chartEntry, "chart object content.xml must exist")
                val chartXml = z.getInputStream(chartEntry).bufferedReader().readText()
                assertTrue(chartXml.contains("Updated Chart Title"), chartXml)
                assertFalse(chartXml.contains("Old Chart Title"), chartXml)

                val manifestXml = z.getInputStream(z.getEntry("META-INF/manifest.xml"))
                    .bufferedReader().readText()
                assertTrue(manifestXml.contains("Pictures/R&amp;D.png"), manifestXml)
                // Manifest must parse cleanly with XmlPullParser (no unescaped '&').
                val parser = OdfParser.newParser(manifestXml)
                while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    // consume all events
                }
            }
        } finally {
            first.delete()
            second.delete()
        }
    }

    @Test
    fun `save to extensionless content uri uses display name to keep ooxml format`() {
        val target = File(app.cacheDir, "opaque-docx-target")
        target.delete()
        ModeAwareProvider.targetFile = target
        ModeAwareProvider.displayName = "quarterly.docx"
        val opaqueUri = Uri.parse("content://$AUTHORITY/12345")
        val vm = OfficeViewModel(app)
        vm.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.TextDocument(
                title = "Quarterly",
                content = listOf(OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan("revenue"))))),
            ),
        )
        vm.originalUri = opaqueUri
        vm.hasUnsavedChangesMutable.value = true
        try {
            vm.save()
            awaitSaveIdle(vm)
            ZipFile(target).use { z ->
                val names = z.entries().toList().map { it.name }
                assertTrue(names.any { it.contains("word/document.xml") }, "expected DOCX, got $names")
                assertFalse(names.contains("content.xml"), "must not overwrite DOCX with ODF")
            }
        } finally {
            target.delete()
        }
    }

    @Test
    fun `truncated odf xml terminates and malformed xlsx rows cols do not crash`() {
        // Truncated ODF content.xml with unclosed table/paragraph/footnote must not hang.
        val truncatedOdf = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0">
              <office:body><office:text>
                <text:p>Hello<text:note><text:note-citation>1
        """.trimIndent()
        val parsedText = OdfParser.parseTextXml(truncatedOdf, "trunc.odt")
        assertTrue(parsedText.content.isNotEmpty())

        // Malformed XLSX with r="0" (negative 0-based index) and hostile col max must not crash or OOM.
        val xlsxBytes = zipOf(
            "xl/workbook.xml" to
                """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="S1" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to
                """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <cols><col min="1" max="100000000" width="12"/></cols>
                    <sheetData><row r="0"><c r="A1"><v>42</v></c></row></sheetData>
                </worksheet>""",
        )
        val sheetDoc = OoxmlImporter.import(xlsxBytes, "bad.xlsx") as OdfDocument.Spreadsheet
        assertEquals("42", sheetDoc.sheets[0].rows[0].cells[0].text)
        assertTrue(sheetDoc.sheets[0].columnWidths.size <= 1024)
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

    private companion object {
        const val AUTHORITY = "com.vayunmathur.office.bughunt.modeaware"
    }
}
