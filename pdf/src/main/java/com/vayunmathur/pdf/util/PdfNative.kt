// PACKAGE STRUCTURE EXCEPTION (JNI): FQN frozen for native symbol mangling
// (Java_com_vayunmathur_pdf_util_PdfNative_* in Rust jni_bindings)
package com.vayunmathur.pdf.util

import android.os.ParcelFileDescriptor
import com.vayunmathur.library.log.NativeLoader
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JNI bridge to the native Rust PDF renderer (`libpdf_render.so`, built from
 * `pdf/rust/`). Loads the library once; [isAvailable] is false if the native
 * lib is missing for the current ABI so the safe viewer can show a clean error
 * instead of crashing.
 *
 * All entry points are blocking and must be called off the main thread. Handles
 * returned by [openDocument] are opaque; pass 0 to mean "no document".
 */
@Suppress("TooManyFunctions")
// The 47 externs must stay on this one object: the Rust side binds them by
// mangled name (`Java_com_vayunmathur_pdf_util_PdfNative_*` in jni_bindings*),
// so moving any declaration to another class breaks its native binding.
object PdfNative {

    val isAvailable: Boolean = NativeLoader.load("pdf_render", "PdfNative")

    /**
     * Parse [data] (the raw PDF bytes) and return an opaque handle, or 0 on
     * parse failure or if the document is encrypted (v1 does not decrypt).
     */
    external fun openDocument(data: ByteArray): Long

    /** Open [data], decrypting with [password] (may be empty). 0 on wrong pw/failure. */
    external fun openDocumentWithPassword(data: ByteArray, password: String): Long

    /** Encryption state of [data]: 0 none, 1 needs password, 2 unsupported (AES). */
    external fun pdfPasswordState(data: ByteArray): Int

    /**
     * Open the document behind [pfd], decrypting with [password] when
     * non-null. Returns a handle (>0), 0 on plain failure, or a negative
     * classification: -1 needs password, -2 unsupported encryption, -3 not a
     * PDF. Ownership: the caller keeps [pfd] and must close it; native dups
     * the underlying descriptor on entry and closes that dup exactly once.
     */
    external fun openDocumentFd(pfd: ParcelFileDescriptor, password: String?): Long

    /**
     * Encryption state of the document behind [pfd] (same codes and same
     * descriptor-ownership rule as [openDocumentFd]).
     */
    external fun pdfPasswordStateFd(pfd: ParcelFileDescriptor): Int

    /**
     * Append the document behind [pfd] to [handle]; returns pages added.
     * Same descriptor-ownership rule as [openDocumentFd].
     */
    external fun appendPdfFd(handle: Long, pfd: ParcelFileDescriptor): Int

    /** Serialize [handle] encrypted with the given passwords (RC4-128), or null. */
    external fun saveEncrypted(handle: Long, userPw: String, ownerPw: String): ByteArray?

    /** Number of pages in the document behind [handle], or 0 if unknown. */
    external fun getPageCount(handle: Long): Int

    /**
     * Render page [index] (0-based) into the serialized primitive buffer
     * consumed by [SafePdfParser], or `null` on any error.
     */
    external fun renderPage(handle: Long, index: Int): ByteArray?

    /** Release the document behind [handle]. Safe to call with 0. */
    external fun closeDocument(handle: Long)

    // --- Compose / merge ("cut and glue") ---------------------------------

    /** Create a new empty document; returns its handle. */
    external fun createEmptyDocument(): Long

    /** Append all pages of the PDF [data] to [handle]; returns pages added. */
    external fun appendPdf(handle: Long, data: ByteArray): Int

    /** Append a JPEG [jpeg] ([w]x[h]) as a new page; returns 1 on success. */
    external fun appendImagePage(handle: Long, jpeg: ByteArray, w: Int, h: Int): Int

    /** Move the page at [from] to index [to]. */
    external fun movePage(handle: Long, from: Int, to: Int): Boolean

    /** Remove the page at [index] from the page order. */
    external fun removePage(handle: Long, index: Int): Boolean

    /** Rotate the page at [index] by [delta] degrees. */
    external fun rotatePage(handle: Long, index: Int, delta: Int): Boolean

    /** Extract the page at [index] into a standalone one-page PDF (bytes), or null. */
    external fun extractPage(handle: Long, index: Int): ByteArray?

    /** Extract the document's visible text, or null. */
    external fun extractText(handle: Long): String?

    // --- Editing: annotations, forms, save ---------------------------------

    /** Serialized annotations on [page] for the overlay/hit-testing. */
    external fun listAnnotations(handle: Long, page: Int): ByteArray?

    /** Serialized AcroForm widget fields on [page]. */
    external fun listFormFields(handle: Long, page: Int): ByteArray?

    /** Serialized link annotations (rect, dest page, uri) on [page]. */
    external fun listLinks(handle: Long, page: Int): ByteArray?

    /** Add a FreeText annotation; returns its id (0 on failure). */
    external fun addTextAnnotation(
        handle: Long, page: Int,
        x0: Float, y0: Float, x1: Float, y1: Float,
        argb: Int, size: Float, text: String,
    ): Long

    external fun addHighlight(
        handle: Long, page: Int, x0: Float, y0: Float, x1: Float, y1: Float, argb: Int,
    ): Long

    /** [kind]: 0 underline, 1 strikeout, 2 squiggly. */
    external fun addTextMarkup(
        handle: Long, page: Int, x0: Float, y0: Float, x1: Float, y1: Float, argb: Int, kind: Int,
    ): Long

    external fun addNote(
        handle: Long, page: Int, x: Float, y: Float, argb: Int, text: String,
    ): Long

    external fun addCallout(
        handle: Long, page: Int, ax: Float, ay: Float, bx: Float, by: Float,
        argb: Int, size: Float, text: String,
    ): Long

    external fun addRectAnnotation(
        handle: Long, page: Int,
        x0: Float, y0: Float, x1: Float, y1: Float, argb: Int, lineWidth: Float, fill: Boolean,
    ): Long

    external fun addCircleAnnotation(
        handle: Long, page: Int,
        x0: Float, y0: Float, x1: Float, y1: Float, argb: Int, lineWidth: Float, fill: Boolean,
    ): Long

    /** [pts] are flat page-space x,y pairs. [closed] draws a Polygon (fillable),
     * otherwise a PolyLine (stroked). */
    external fun addPolyAnnotation(
        handle: Long, page: Int, argb: Int, lineWidth: Float, fill: Boolean, closed: Boolean,
        pts: FloatArray,
    ): Long

    /** [pts] are flat page-space x,y pairs of one ink stroke. */
    external fun addInkAnnotation(
        handle: Long, page: Int, argb: Int, lineWidth: Float, pts: FloatArray,
    ): Long

    external fun addImageStamp(
        handle: Long, page: Int,
        x0: Float, y0: Float, x1: Float, y1: Float,
        imgW: Int, imgH: Int, jpeg: ByteArray,
    ): Long

    external fun updateAnnotationRect(
        handle: Long, page: Int, annotId: Long, x0: Float, y0: Float, x1: Float, y1: Float,
    ): Boolean

    external fun updateTextAnnotation(handle: Long, annotId: Long, text: String): Boolean

    external fun deleteAnnotation(handle: Long, page: Int, annotId: Long): Boolean

    /** Remove an annotation's page reference but keep the object (undo). */
    external fun detachAnnotation(handle: Long, page: Int, annotId: Long): Boolean

    /** Re-attach a previously detached annotation (redo / undo-delete). */
    external fun reattachAnnotation(handle: Long, page: Int, annotId: Long): Boolean

    /** Duplicate an annotation shifted by (dx,dy) page-space units; returns new id or 0. */
    external fun duplicateAnnotation(
        handle: Long, page: Int, annotId: Long, dx: Float, dy: Float,
    ): Long

    external fun setTextField(handle: Long, widgetId: Long, value: String): Boolean

    external fun setCheckbox(handle: Long, widgetId: Long, on: Boolean): Boolean

    external fun setChoiceField(handle: Long, widgetId: Long, value: String): Boolean

    /** Serialize the modified document to PDF bytes, or null on failure. */
    external fun saveDocument(handle: Long): ByteArray?

    /** Serialize with streams compressed + unused objects pruned, or null. */
    external fun saveCompressed(handle: Long): ByteArray?

    /** Flatten annotations into page content (removes them); true on success. */
    external fun flattenDocument(handle: Long): Boolean

    /** Add a redaction annotation (marked black box) over the rect; returns id. */
    external fun addRedaction(handle: Long, page: Int, x0: Float, y0: Float, x1: Float, y1: Float): Long

    /** Permanently remove content under redaction annotations; true if any applied. */
    external fun applyRedactions(handle: Long): Boolean

    /** Whether the document currently has any redaction annotations. */
    external fun hasRedactions(handle: Long): Boolean

    /** Serialized document outline (bookmarks), or null. */
    external fun listOutline(handle: Long): ByteArray?

    /** Serialized `/PageLabels` display strings (`u32 count`, then `u16 len + UTF-8` each), or null. */
    external fun nativeListPageLabels(handle: Long): ByteArray?

    /**
     * Decode `/PageLabels` for [handle] into per-page display strings, or an empty list when
     * absent, unavailable, or malformed.
     */
    fun listPageLabels(handle: Long): List<String> {
        if (!isAvailable || handle == 0L) return emptyList()
        val bytes = runCatching { nativeListPageLabels(handle) }.getOrNull() ?: return emptyList()
        return runCatching { decodePageLabels(bytes) }.getOrDefault(emptyList())
    }

    /** Decode the binary `/PageLabels` list produced by [nativeListPageLabels]. */
    internal fun decodePageLabels(bytes: ByteArray): List<String> {
        if (bytes.size < INT_BYTES) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        if (count <= 0) return emptyList()
        val out = ArrayList<String>(count.coerceAtMost(buf.remaining() / STRING_LEN_BYTES))
        repeat(count) {
            if (buf.remaining() < STRING_LEN_BYTES) {
                throw IllegalArgumentException("decodePageLabels length header truncated")
            }
            val len = buf.short.toInt() and U16_MASK
            if (buf.remaining() < len) {
                throw IllegalArgumentException("decodePageLabels truncated len=$len remaining=${buf.remaining()}")
            }
            val utf8 = ByteArray(len)
            buf.get(utf8)
            out.add(String(utf8, Charsets.UTF_8))
        }
        return out
    }

    private const val INT_BYTES = 4
    private const val STRING_LEN_BYTES = 2
    private const val U16_MASK = 0xFFFF

    /** Serialized case-insensitive search matches across all pages. */
    external fun searchDocument(handle: Long, query: String): ByteArray?

    /** Serialized case-sensitive search matches (Phase 7 toggle). */
    external fun searchDocumentCaseSensitive(handle: Long, query: String): ByteArray?

    /** Prebuild the search text index (call off the main thread). */
    external fun buildSearchIndex(handle: Long)

    // --- Direct in-place editing of baked-in /Contents objects -------------

    /** Serialized list of baked-in painted objects (text, images, paths, forms) on [page]. */
    external fun listPageObjects(
        handle: Long,
        page: Int,
    ): ByteArray?

    /** Edit baked text object [objIdx] on [page] in-place (empty [newText] deletes it). */
    external fun editPageText(
        handle: Long,
        page: Int,
        objIdx: Int,
        newText: String,
        fontSize: Float,
        argb: Int,
        dx: Float,
        dy: Float,
    ): Boolean

    /** Move, scale, and/or rotate baked object [objIdx] on [page] in display coordinates. */
    external fun transformPageObject(
        handle: Long,
        page: Int,
        objIdx: Int,
        dx: Float,
        dy: Float,
        scaleX: Float,
        scaleY: Float,
        rotateDeg: Float,
    ): Boolean

    /** Replace baked XObject or inline image [objIdx] on [page] with a new JPEG stream. */
    external fun replacePageImage(
        handle: Long,
        page: Int,
        objIdx: Int,
        imgW: Int,
        imgH: Int,
        jpeg: ByteArray,
    ): Boolean

    /** Recolor and/or restyle stroke width of baked vector path [objIdx] on [page]. */
    external fun recolorPagePath(
        handle: Long,
        page: Int,
        objIdx: Int,
        fillArgb: Int,
        strokeArgb: Int,
        lineWidth: Float,
    ): Boolean

    /** Delete baked object [objIdx] on [page] without disturbing surrounding state. */
    external fun deletePageObject(
        handle: Long,
        page: Int,
        objIdx: Int,
    ): Boolean

    /** Capture [page]'s `/Contents` bytes + `/Resources` dictionary for undo/redo. */
    external fun snapshotPageContent(
        handle: Long,
        page: Int,
    ): ByteArray?

    /** Restore [page]'s `/Contents` + `/Resources` from a prior [snapshotPageContent] buffer. */
    external fun restorePageContent(
        handle: Long,
        page: Int,
        snapshot: ByteArray,
    ): Boolean

    /**
     * Validate native lib size <2MB guard per security plan (Phase 0). Checks .so file size
     * indicator via dummy render? Rust-side size guard is via build task; here we just
     * expose isAvailable.
     */
}
