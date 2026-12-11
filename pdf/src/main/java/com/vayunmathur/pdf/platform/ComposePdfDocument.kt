package com.vayunmathur.pdf.platform

import android.os.ParcelFileDescriptor
import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.util.PdfNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A mutable PDF being composed in the "cut and glue" screen: starts empty and
 * grows as whole PDFs or images are appended; pages can be reordered/removed.
 * Backed by the native Rust document behind [handle]. Close is idempotent.
 */
class ComposePdfDocument private constructor(
    private var handle: Long,
) {
    @Volatile
    private var closed = false

    /** Current number of pages (cheap native call). */
    fun pageCount(): Int = if (closed || handle == 0L) 0 else PdfNative.getPageCount(handle)

    suspend fun renderPage(index: Int): SafePdfPage? =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext null
            PdfNative.renderPage(handle, index)?.let { SafePdfParser.parse(it) }
        }

    /** Append all pages of PDF [bytes]; returns pages added. */
    suspend fun appendPdf(bytes: ByteArray): Int =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext 0
            PdfNative.appendPdf(handle, bytes)
        }

    /**
     * Append all pages of the PDF behind [pfd]; returns pages added. The
     * caller keeps and closes [pfd]; native dups the descriptor (see
     * [PdfNative.appendPdfFd]).
     */
    suspend fun appendPdfFd(pfd: ParcelFileDescriptor): Int =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext 0
            PdfNative.appendPdfFd(handle, pfd)
        }

    /** Append a JPEG image ([w]x[h]) as a new page; returns 1 on success. */
    suspend fun appendImage(
        jpeg: ByteArray,
        w: Int,
        h: Int,
    ): Int =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext 0
            PdfNative.appendImagePage(handle, jpeg, w, h)
        }

    suspend fun movePage(
        from: Int,
        to: Int,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext false
            PdfNative.movePage(handle, from, to)
        }

    suspend fun removePage(index: Int): Boolean =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) return@withContext false
            PdfNative.removePage(handle, index)
        }

    suspend fun save(): ByteArray? =
        withContext(Dispatchers.IO) {
            if (closed || handle == 0L) null else PdfNative.saveDocument(handle)
        }

    fun close() {
        synchronized(this) {
            if (closed || handle == 0L) return
            runCatching { PdfNative.closeDocument(handle) }
                .onFailure { err ->
                    Log.status(TAG, "Failed to close native compose document", err)
                }
            handle = 0L
            closed = true
        }
    }

    /** Shared constants and helpers for ComposePdfDocument. */
    companion object {
        private const val TAG = "ComposePdfDocument"

        fun create(): ComposePdfDocument =
            ComposePdfDocument(if (PdfNative.isAvailable) PdfNative.createEmptyDocument() else 0L)
    }
}
