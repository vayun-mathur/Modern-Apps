package com.vayunmathur.pdf.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.util.PdfNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG_CONTENT_EDITS = "SafePdfContentEdits"
private const val KIND_TEXT = 0
private const val KIND_IMAGE = 1
private const val KIND_PATH = 2
private const val KIND_FORM = 3
private const val MIN_PAGE_OBJECT_BYTES = 55
private const val STRING_LEN_BYTES = 2
private const val U16_MASK = 0xFFFF

/** Kind of a baked-in painted object inside a PDF page's `/Contents` stream. */
enum class PageObjectKind(
    val code: Int,
) {
    Text(KIND_TEXT),
    Image(KIND_IMAGE),
    Path(KIND_PATH),
    Form(KIND_FORM),
    ;

    /** Lookup helpers for [PageObjectKind]. */
    companion object {
        fun fromCode(code: Int): PageObjectKind = entries.firstOrNull { it.code == code } ?: Form
    }
}

/**
 * One baked-in painted object on a PDF page, in display-space coordinates
 * (origin bottom-left, y-up, after `/CropBox`, `/Rotate`, and `/UserUnit`).
 */
data class EditablePageObject(
    val id: Int,
    val kind: PageObjectKind,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val text: String = "",
    val fontName: String = "",
    val fontSize: Float = 0f,
    val fillArgb: Int = 0,
    val strokeArgb: Int = 0,
    val lineWidth: Float = 0f,
    val resourceName: String = "",
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val angleDeg: Float = 0f,
)

/** Binary decoder for `PdfNative.listPageObjects`. */
object SafePdfContentObjectsParser {
    /** Decode a little-endian wire buffer returned by `PdfNative.listPageObjects`. */
    fun parsePageObjects(bytes: ByteArray): List<EditablePageObject> {
        if (bytes.size < Int.SIZE_BYTES) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        if (count <= 0) return emptyList()
        val cap = count.coerceIn(0, buf.remaining() / MIN_PAGE_OBJECT_BYTES)
        val out = ArrayList<EditablePageObject>(cap)
        repeat(count) {
            val id = buf.int
            val kind = PageObjectKind.fromCode(buf.get().toInt() and 0xFF)
            val x0 = buf.float
            val y0 = buf.float
            val x1 = buf.float
            val y1 = buf.float
            val text = readU16String(buf)
            val fontName = readU16String(buf)
            val fontSize = buf.float
            val fillArgb = buf.int
            val strokeArgb = buf.int
            val lineWidth = buf.float
            val resourceName = readU16String(buf)
            val imageWidth = buf.int
            val imageHeight = buf.int
            val angleDeg = buf.float
            out.add(
                EditablePageObject(
                    id = id,
                    kind = kind,
                    x0 = x0,
                    y0 = y0,
                    x1 = x1,
                    y1 = y1,
                    text = text,
                    fontName = fontName,
                    fontSize = fontSize,
                    fillArgb = fillArgb,
                    strokeArgb = strokeArgb,
                    lineWidth = lineWidth,
                    resourceName = resourceName,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                    angleDeg = angleDeg,
                ),
            )
        }
        return out
    }

    private fun readU16String(buf: ByteBuffer): String {
        if (buf.remaining() < STRING_LEN_BYTES) {
            throw IllegalArgumentException("page object string header truncated")
        }
        val len = buf.short.toInt() and U16_MASK
        if (buf.remaining() < len) {
            throw IllegalArgumentException("page object string truncated len=$len")
        }
        val raw = ByteArray(len)
        buf.get(raw)
        return String(raw, Charsets.UTF_8)
    }
}

/** List all baked-in painted objects on page [index] for direct content editing. */
suspend fun SafePdfDocument.listPageObjects(index: Int): List<EditablePageObject> =
    withContext(Dispatchers.IO) {
        val bytes = PdfNative.listPageObjects(documentHandle, index) ?: return@withContext emptyList()
        runCatching { SafePdfContentObjectsParser.parsePageObjects(bytes) }
            .onFailure { Log.status(TAG_CONTENT_EDITS, "listPageObjects decode failed for page $index", it) }
            .getOrDefault(emptyList())
    }

/** Edit a baked text object on page [index] in-place and invalidate its render cache. */
suspend fun SafePdfDocument.editPageText(
    index: Int,
    objIdx: Int,
    newText: String,
    fontSize: Float,
    argb: Int,
    dx: Float = 0f,
    dy: Float = 0f,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .editPageText(documentHandle, index, objIdx, newText, fontSize, argb, dx, dy)
            .also { if (it) invalidatePage(index) }
    }

/** Move, scale, and/or rotate a baked object on page [index] in-place. */
suspend fun SafePdfDocument.transformPageObject(
    index: Int,
    objIdx: Int,
    dx: Float,
    dy: Float,
    scaleX: Float = 1f,
    scaleY: Float = 1f,
    rotateDeg: Float = 0f,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .transformPageObject(documentHandle, index, objIdx, dx, dy, scaleX, scaleY, rotateDeg)
            .also { if (it) invalidatePage(index) }
    }

/** Replace a baked XObject or inline image on page [index] with a new JPEG stream. */
suspend fun SafePdfDocument.replacePageImage(
    index: Int,
    objIdx: Int,
    imgW: Int,
    imgH: Int,
    jpeg: ByteArray,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .replacePageImage(documentHandle, index, objIdx, imgW, imgH, jpeg)
            .also { if (it) invalidatePage(index) }
    }

/** Recolor and/or change stroke width of a baked vector path on page [index]. */
suspend fun SafePdfDocument.recolorPagePath(
    index: Int,
    objIdx: Int,
    fillArgb: Int,
    strokeArgb: Int,
    lineWidth: Float,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .recolorPagePath(documentHandle, index, objIdx, fillArgb, strokeArgb, lineWidth)
            .also { if (it) invalidatePage(index) }
    }

/** Delete a baked object on page [index] while preserving surrounding graphics/text state. */
suspend fun SafePdfDocument.deletePageObject(
    index: Int,
    objIdx: Int,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .deletePageObject(documentHandle, index, objIdx)
            .also { if (it) invalidatePage(index) }
    }

/** Capture page [index]'s `/Contents` bytes and `/Resources` dictionary for undo/redo. */
suspend fun SafePdfDocument.snapshotPageContent(index: Int): ByteArray? =
    withContext(Dispatchers.IO) {
        PdfNative.snapshotPageContent(documentHandle, index)
    }

/** Restore page [index]'s `/Contents` and `/Resources` from a prior snapshot. */
suspend fun SafePdfDocument.restorePageContent(
    index: Int,
    snapshot: ByteArray,
): Boolean =
    withContext(Dispatchers.IO) {
        PdfNative
            .restorePageContent(documentHandle, index, snapshot)
            .also { if (it) invalidatePage(index) }
    }
