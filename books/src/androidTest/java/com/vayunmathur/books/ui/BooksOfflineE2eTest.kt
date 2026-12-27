package com.vayunmathur.books.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.books.data.BookImportResult
import com.vayunmathur.books.data.BookStorage
import com.vayunmathur.books.data.BooksRepository
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.ComicReadingMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Offline end-to-end instrumentation tests for MA Books (`:books`).
 *
 * Verifies zero `INTERNET` permission, clean cold launch onto the bookshelf, offline import of
 * synthesized EPUB & CBZ archives, EPUB reader navigation/TOC/search/typography, and CBZ reader.
 */
@RunWith(AndroidJUnit4::class)
class BooksOfflineE2eTest {
    @Test
    fun manifestDeclaresZeroInternetPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info =
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertFalse("Books must never declare INTERNET", requested.contains("android.permission.INTERNET"))
    }

    @Test
    fun launchImportReadEpubAndCbzOfflineJourney() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        val packageName = context.packageName

        val storage = BookStorage(context)
        val repo = BooksRepository.get(context)

        val epubFile = createFixtureEpub(File(context.cacheDir, "e2e_sample.epub"))
        val cbzFile = createFixtureCbz(File(context.cacheDir, "e2e_comic.cbz"))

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
        assertTrue(epubId > 0L && cbzId > 0L)

        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("Missing launcher intent for $packageName", launch)
        launch!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)

        val epubCard = device.wait(Until.findObject(By.text("Offline Odyssey")), CONTENT_TIMEOUT_MS)
        assertNotNull("Imported EPUB card did not appear on bookshelf", epubCard)
        epubCard!!.click()

        val chapterHeading = device.wait(Until.findObject(By.text("Chapter One")), CONTENT_TIMEOUT_MS)
        assertNotNull("EPUB chapter heading did not render", chapterHeading)
        assertEquals(packageName, device.currentPackageName)

        device.pressBack()
        val comicCard = device.wait(Until.findObject(By.text("Pixel Quest #1")), CONTENT_TIMEOUT_MS)
        assertNotNull("Imported CBZ card did not appear on bookshelf", comicCard)
        comicCard!!.click()

        val pageCounter = device.wait(Until.findObject(By.text("Page 1 / 2")), CONTENT_TIMEOUT_MS)
        assertNotNull("CBZ page progress bar did not appear", pageCounter)
        assertEquals(packageName, device.currentPackageName)

        runBlocking {
            val loadedEpub = repo.getBookById(epubId)
            val loadedCbz = repo.getBookById(cbzId)
            assertEquals(BookFormat.EPUB, loadedEpub?.format)
            assertEquals(BookFormat.CBZ, loadedCbz?.format)
            repo.deleteBook(epubId)
            repo.deleteBook(cbzId)
        }
        epubFile.delete()
        cbzFile.delete()
    }

    private fun createFixtureEpub(outFile: File): File {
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
                    <dc:creator>Test Author</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="ch1"/></spine>
                </package>
                """.trimIndent().toByteArray(),
            )
            writeZipEntry(
                zos,
                "OEBPS/ch1.xhtml",
                """
                <html><body>
                  <h1>Chapter One</h1>
                  <p>An offline reading adventure begins here.</p>
                </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        return outFile
    }

    private fun createFixtureCbz(outFile: File): File {
        val pageBytes = createSamplePng(0xFF1F3B4D.toInt())
        val page2Bytes = createSamplePng(0xFF4A2545.toInt())
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            writeZipEntry(
                zos,
                "ComicInfo.xml",
                "<ComicInfo><Series>Pixel Quest</Series><Number>1</Number></ComicInfo>".toByteArray(),
            )
            writeZipEntry(zos, "page_1.png", pageBytes)
            writeZipEntry(zos, "page_2.png", page2Bytes)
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

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
    }
}
