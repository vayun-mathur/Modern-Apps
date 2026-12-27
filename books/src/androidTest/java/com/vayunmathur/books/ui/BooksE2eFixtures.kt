package com.vayunmathur.books.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.books.data.BookImportResult
import com.vayunmathur.books.data.BookStorage
import com.vayunmathur.books.data.BooksRepository
import com.vayunmathur.books.domain.ComicReadingMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Synthesized offline EPUB (2 chapters + EPUB3 nav TOC + searchable prose) and CBZ (3 PNG pages +
 * `ComicInfo.xml`) fixture generators and test harness helpers for [BooksOfflineE2eTest].
 */
internal object BooksE2eFixtures {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L

    fun launchApp(
        context: Context,
        device: UiDevice,
    ) {
        val launch =
            requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)) {
                "Missing launcher intent for ${context.packageName}"
            }
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), CONTENT_TIMEOUT_MS)
    }

    fun clearLibrary(context: Context) {
        val repo = BooksRepository.get(context)
        runBlocking {
            repo.books.first().forEach { repo.deleteBook(it.id) }
        }
    }

    /** Seeds a 2-chapter EPUB and a 3-page CBZ into app-private storage & Room, returning `(epubId, cbzId)`. */
    fun importFixtureEpubAndCbz(context: Context): Pair<Long, Long> {
        val storage = BookStorage(context)
        val repo = BooksRepository.get(context)
        val epubFile = createMultiChapterEpub(File(context.cacheDir, "e2e_odyssey.epub"))
        val cbzFile = createMultiPageCbz(File(context.cacheDir, "e2e_pixel_quest.cbz"))

        val epubImport = storage.importFromUri(Uri.fromFile(epubFile), ComicReadingMode.LTR_PAGE)
        assertTrue("EPUB import failed: $epubImport", epubImport is BookImportResult.Success)
        val cbzImport = storage.importFromUri(Uri.fromFile(cbzFile), ComicReadingMode.RTL_MANGA)
        assertTrue("CBZ import failed: $cbzImport", cbzImport is BookImportResult.Success)

        val epubId: Long
        val cbzId: Long
        runBlocking {
            epubId = repo.insertBook((epubImport as BookImportResult.Success).entity)
            cbzId = repo.insertBook((cbzImport as BookImportResult.Success).entity)
        }
        epubFile.delete()
        cbzFile.delete()
        return epubId to cbzId
    }

    fun createMultiChapterEpub(outFile: File): File {
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            writeZipEntry(zos, "mimetype", "application/epub+zip".toByteArray())
            writeZipEntry(
                zos,
                "META-INF/container.xml",
                """
                <container version="1.0">
                  <rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles>
                </container>
                """.trimIndent().toByteArray(),
            )
            writeZipEntry(
                zos,
                "OEBPS/content.opf",
                """
                <package version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Offline Odyssey</dc:title>
                    <dc:creator>Ada Lovelace</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
                """.trimIndent().toByteArray(),
            )
            writeZipEntry(
                zos,
                "OEBPS/nav.xhtml",
                """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                  <body>
                    <nav epub:type="toc">
                      <ol>
                        <li><a href="ch1.xhtml">Chapter One: Harbor</a></li>
                        <li><a href="ch2.xhtml">Chapter Two: Lighthouse</a></li>
                      </ol>
                    </nav>
                  </body>
                </html>
                """.trimIndent().toByteArray(),
            )
            writeZipEntry(
                zos,
                "OEBPS/ch1.xhtml",
                """
                <html><body>
                  <h1>Chapter One: Harbor</h1>
                  <p>An offline reading adventure begins quietly at dawn.</p>
                  <p>The compass needle pointed steadily north.</p>
                </body></html>
                """.trimIndent().toByteArray(),
            )
            writeZipEntry(
                zos,
                "OEBPS/ch2.xhtml",
                """
                <html><body>
                  <h1>Chapter Two: Lighthouse</h1>
                  <p>Across the bay a cobalt lantern flickered above the reef.</p>
                  <p>Every traveler remembered the secret lantern signal.</p>
                </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        return outFile
    }

    fun createMultiPageCbz(outFile: File): File {
        val pages =
            listOf(
                "page_1.png" to createSamplePng(0xFF1F3B4D.toInt()),
                "page_2.png" to createSamplePng(0xFF4A2545.toInt()),
                "page_3.png" to createSamplePng(0xFF1B4332.toInt()),
            )
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            writeZipEntry(
                zos,
                "ComicInfo.xml",
                "<ComicInfo><Series>Pixel Quest</Series><Number>1</Number></ComicInfo>".toByteArray(),
            )
            pages.forEach { (name, bytes) -> writeZipEntry(zos, name, bytes) }
        }
        return outFile
    }

    private fun createSamplePng(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        name: String,
        data: ByteArray,
    ) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
    }
}
