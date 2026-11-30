package com.vayunmathur.pdf.platform

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.pdf.util.PdfNative
import java.io.File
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
 * used to materialise the whole file in the Kotlin heap (a second capped
 * attempt then failed larger files on an error screen). Opening now hands
 * native a detached descriptor, which Rust mmaps: no whole-file copy exists
 * in Kotlin or across JNI, and file size alone never refuses an open.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafePdfOpenBoundsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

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

    /**
     * A one-page PDF whose file is larger than the old 256 MiB refusal cap,
     * without materialising that many bytes: one unreferenced stream object
     * declares a huge length and the gap is a sparse hole (zeros on read).
     */
    private fun sparseLargePdfFile(): File {
        val content = "BT /F1 12 Tf 72 720 Td (Sparse) Tj ET"
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                "/Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${content.length} >>\nstream\n$content\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val head = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Long>()
        objs.forEachIndexed { i, body ->
            offsets.add(head.length.toLong())
            head.append("${i + 1} 0 obj\n$body\nendobj\n")
        }
        val hugeLen = 270_000_000L
        val obj6Offset = head.length.toLong()
        val streamHead = "6 0 obj\n<< /Length $hugeLen >>\nstream\n"
        val streamDataStart = obj6Offset + streamHead.length
        val tail = "\nendstream\nendobj\n"
        val xrefPos = streamDataStart + hugeLen + tail.length
        val xref = StringBuilder("xref\n0 7\n0000000000 65535 f \n")
        for (off in offsets + obj6Offset) {
            xref.append(off.toString().padStart(10, '0')).append(" 00000 n \n")
        }
        xref.append("trailer\n<< /Size 7 /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF")

        val f = File(ctx.cacheDir, "bounds-sparse-huge.pdf")
        RandomAccessFile(f, "rw").use { raf ->
            raf.setLength(0)
            raf.write(head.toString().toByteArray(Charsets.US_ASCII))
            raf.write(streamHead.toByteArray(Charsets.US_ASCII))
            raf.seek(xrefPos)
            // Seeking past the stream data leaves a sparse hole; the xref
            // section itself is the only other real bytes in the file.
            raf.seek(streamDataStart + hugeLen)
            raf.write(tail.toByteArray(Charsets.US_ASCII))
            raf.write(xref.toString().toByteArray(Charsets.US_ASCII))
        }
        return f
    }

    @Test fun openOutcomeClassifiesFromOneOpen() { runBlocking {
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

    @Test fun encryptedOutcomeClassifiesFromOneOpen() { runBlocking {
        val srcHandle = PdfNative.openDocument(manyPagePdf(1))
        assertTrue(srcHandle != 0L)
        val encrypted = try {
            PdfNative.saveEncrypted(srcHandle, "userpw", "ownerpw")
        } finally {
            PdfNative.closeDocument(srcHandle)
        }
        assertNotNull(encrypted)
        val uri = fileFor(encrypted, "bounds-encrypted.pdf")

        val noPassword = SafePdfDocument.openOutcome(ctx, uri)
        assertTrue(noPassword is SafePdfDocument.OpenOutcome.NeedsPassword)
        assertFalse(noPassword.rejected)

        val wrong = SafePdfDocument.openOutcome(ctx, uri, "wrong")
        assertTrue(wrong is SafePdfDocument.OpenOutcome.NeedsPassword)
        assertTrue(wrong.rejected)

        val opened = SafePdfDocument.openOutcome(ctx, uri, "userpw")
        assertTrue(opened is SafePdfDocument.OpenOutcome.Opened)
        opened.document.close()
    } }

    @Test fun openManyPageBookThroughDescriptorPath() { runBlocking {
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

    @Test fun sparseFileOverOldCapOpensThroughDescriptorPath() { runBlocking {
        val f = sparseLargePdfFile()
        assertTrue(
            f.length() > 256L * 1024 * 1024,
            "fixture must exceed the removed 256 MiB refusal cap: ${f.length()}",
        )
        val outcome = SafePdfDocument.openOutcome(ctx, Uri.fromFile(f))
        assertTrue(outcome is SafePdfDocument.OpenOutcome.Opened, "outcome=$outcome")
        try {
            assertEquals(1, outcome.document.pageCount)
            assertNotNull(outcome.document.renderPage(0))
        } finally {
            outcome.document.close()
        }
    } }

    @Test fun viewerOpenPathHasNoWholeFileReadSeam() {
        // By construction: the capped whole-file reader that used to feed
        // the viewer open (and refuse oversize) no longer exists, so no
        // Kotlin code path can materialise the document or cap its size.
        val companion = SafePdfDocument.Companion::class.java
        assertFalse(
            companion.declaredFields.any { it.name == "MAX_PDF_BYTES" },
            "the 256 MiB refusal constant must be gone",
        )
        // Internal members carry a `$module` suffix in bytecode.
        val methods = companion.declaredMethods.map { it.name }
        assertFalse(methods.any { it.startsWith("readUriBytes") }, "whole-file URI read must be gone")
        assertFalse(methods.any { it.startsWith("readBoundedBytes") }, "capped whole-file read must be gone")
        assertTrue(methods.any { it.startsWith("acquireDocumentFd") }, "descriptor acquisition is the open seam")
    }

    @Test fun hugeEmbeddedImagePayloadIsSkippedNotDecoded() {
        // Format 1 is the JPEG passthrough; a payload past the image budget
        // is skipped before any bitmap allocation is attempted.
        val payload = ByteArray(SafePdfImages.MAX_IMAGE_DATA_BYTES + 1)
        assertNull(SafePdfImages.decodeBitmap(8_000, 8_000, 1, payload))
        assertTrue(SafePdfImages.imageTooLarge(payload.size))
    }
}
