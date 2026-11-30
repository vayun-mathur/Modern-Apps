package com.vayunmathur.pdf.platform

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Issue #951: opening a large PDF crashed the app. The viewer open path
 * used to materialise the whole file with `readBytes()` (plus a second
 * whole-file read on the failure path to probe encryption). Opening now
 * goes through one chunked, capped read: oversized inputs fail with the
 * viewer's error state instead of an out-of-memory kill, and nothing at
 * open scales unboundedly with file size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafePdfOpenBoundsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    /** Generates zero bytes on demand; counts how many were consumed. */
    private class GeneratingInputStream(private val total: Long) : InputStream() {
        var bytesRead: Long = 0
            private set

        override fun read(): Int {
            if (bytesRead >= total) return -1
            bytesRead++
            return 0
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (bytesRead >= total) return -1
            val n = minOf(len.toLong(), total - bytesRead).toInt()
            bytesRead += n
            return n
        }
    }

    private fun manyPagePdf(pages: Int): ByteArray {
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        fun obj(num: Int, body: String) {
            while (offsets.size < num - 1) offsets.add(0)
            offsets.add(num - 1, sb.length)
            sb.append("$num 0 obj\n$body\nendobj\n")
        }
        val fontObj = 3
        val kids = (0 until pages).joinToString(" ") { "${4 + it * 2} 0 R" }
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $pages >>")
        obj(fontObj, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        for (i in 0 until pages) {
            val pageObj = 4 + i * 2
            val contentObj = pageObj + 1
            val content = "BT /F1 12 Tf 72 720 Td (Page $i) Tj ET"
            obj(
                pageObj,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                    "/Contents $contentObj 0 R /Resources << /Font << /F1 $fontObj 0 R >> >> >>",
            )
            obj(contentObj, "<< /Length ${content.length} >>\nstream\n$content\nendstream")
        }
        val total = 3 + pages * 2
        val xref = sb.length
        sb.append("xref\n0 ${total + 1}\n0000000000 65535 f \n")
        for (n in 1..total) {
            sb.append(offsets[n - 1].toString().padStart(10, '0')).append(" 00000 n \n")
        }
        sb.append("trailer\n<< /Size ${total + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }

    private fun fileFor(bytes: ByteArray, name: String): Uri {
        val f = File(ctx.cacheDir, name)
        f.writeBytes(bytes)
        return Uri.fromFile(f)
    }

    @Test fun boundedReadRoundTripsContent() {
        for (size in listOf(0, 1, 65_535, 65_536, 65_537, 200_001)) {
            val data = ByteArray(size) { (it % 251).toByte() }
            val read = SafePdfDocument.readBoundedBytes(ByteArrayInputStream(data), maxBytes = 1_000_000)
            assertNotNull(read, "size $size")
            assertTrue(data.contentEquals(read), "size $size must round-trip byte-exact")
        }
    }

    @Test fun boundedReadAtExactCapSucceeds() {
        val cap = 100_000L
        val data = ByteArray(cap.toInt()) { 0x41 }
        val read = SafePdfDocument.readBoundedBytes(ByteArrayInputStream(data), maxBytes = cap)
        assertNotNull(read)
        assertEquals(cap, read.size.toLong())
    }

    @Test fun boundedReadOverCapReturnsNullAndStopsEarly() {
        // A 5 MB logical stream with a 100 KB cap: the reader must refuse
        // after at most one chunk past the cap, never consuming the stream.
        val stream = GeneratingInputStream(total = 5_000_000)
        val read = SafePdfDocument.readBoundedBytes(stream, maxBytes = 100_000)
        assertNull(read)
        assertTrue(
            stream.bytesRead <= 100_000 + 65_536,
            "reader consumed ${stream.bytesRead} bytes for a 100 KB cap",
        )
    }

    @Test fun openOutcomeClassifiesFromOneRead() { runBlocking {
        val garbage = SafePdfDocument.openOutcome(ctx, fileFor("hello".toByteArray(), "bounds-plain.pdf"))
        assertTrue(garbage is SafePdfDocument.OpenOutcome.Failed)
        assertTrue(garbage.notPdf)

        val fakeHeader = SafePdfDocument.openOutcome(
            ctx, fileFor("%PDF-1.4\nnot really a pdf".toByteArray(), "bounds-fake.pdf"),
        )
        assertTrue(fakeHeader is SafePdfDocument.OpenOutcome.Failed)
        assertFalse(fakeHeader.notPdf)

        val opened = SafePdfDocument.openOutcome(ctx, fileFor(manyPagePdf(3), "bounds-small.pdf"))
        assertTrue(opened is SafePdfDocument.OpenOutcome.Opened)
        opened.document.close()
    } }

    @Test fun openManyPageBookThroughBoundedPath() { runBlocking {
        val pages = 600
        val doc = SafePdfDocument.open(ctx, fileFor(manyPagePdf(pages), "bounds-book.pdf"))
        assertNotNull(doc)
        try {
            assertEquals(pages, doc.pageCount)
            // Page-count-scaled eager work stays gated at this size too.
            assertFalse(SafePdfDocument.shouldPrewarmSearch(doc.pageCount))
            assertNotNull(doc.renderPage(0))
            assertNotNull(doc.renderPage(pages - 1))
        } finally {
            doc.close()
        }
    } }

    @Test fun oversizedFileFailsCleanlyInsteadOfLoading() { runBlocking {
        val f = File(ctx.cacheDir, "bounds-huge.pdf")
        RandomAccessFile(f, "rw").use { it.setLength(SafePdfDocument.MAX_PDF_BYTES + 1) }
        assertNull(SafePdfDocument.open(ctx, Uri.fromFile(f)))
        val outcome = SafePdfDocument.openOutcome(ctx, Uri.fromFile(f))
        assertTrue(outcome is SafePdfDocument.OpenOutcome.Failed)
    } }

    @Test fun hugeEmbeddedImagePayloadIsSkippedNotDecoded() {
        // Format 1 is the JPEG passthrough; a payload past the image budget
        // is skipped before any bitmap allocation is attempted.
        val payload = ByteArray(SafePdfImages.MAX_IMAGE_DATA_BYTES + 1)
        assertNull(SafePdfImages.decodeBitmap(8_000, 8_000, 1, payload))
        assertTrue(SafePdfImages.imageTooLarge(payload.size))
    }
}
