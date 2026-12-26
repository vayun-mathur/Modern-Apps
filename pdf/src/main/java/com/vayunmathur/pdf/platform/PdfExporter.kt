package com.vayunmathur.pdf.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.graphics.withMatrix
import com.vayunmathur.library.log.Log
import androidx.core.graphics.createBitmap
import com.vayunmathur.library.ocr.OcrEngine
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.data.Quadrilateral
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Post-processing filter applied to each scanned page before export. */
enum class ScanFilter { NONE, GRAYSCALE, BW, CONTRAST }

suspend fun savePdfToUri(
    context: Context,
    images: List<CapturedImage>,
    targetUri: Uri,
    filter: ScanFilter = ScanFilter.NONE,
    addOcr: Boolean = false,
): Boolean = withContext(Dispatchers.IO) {
    val pdfDocument = PdfDocument()
    val ocr = if (addOcr) OcrEngine(context).takeIf { it.isAvailable() } else null
    try {
        var renderedPages = 0
        for ((index, capturedImage) in images.withIndex()) {
            if (renderImagePage(context, pdfDocument, capturedImage, index, filter, ocr)) {
                renderedPages++
            }
        }
        if (images.isNotEmpty() && renderedPages == 0) {
            return@withContext false
        }

        val pfd = runCatching { context.contentResolver.openFileDescriptor(targetUri, "wt") }.getOrNull()
            ?: context.contentResolver.openFileDescriptor(targetUri, "w")
            ?: return@withContext false
        pfd.use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).use { fos ->
                runCatching { fos.channel.truncate(0L) }
                pdfDocument.writeTo(fos)
            }
        }
        true
    } catch (expected: java.io.IOException) {
        Log.error("PdfExporter", "Failed to save PDF", expected)
        false
    } catch (expected: SecurityException) {
        Log.error("PdfExporter", "Failed to save PDF", expected)
        false
    } catch (expected: IllegalStateException) {
        Log.error("PdfExporter", "Failed to save PDF", expected)
        false
    } finally {
        pdfDocument.close()
        ocr?.close()
    }
}

private const val A4_LONG_SIDE_PT = 842f
private const val MIN_PAGE_DIM = 1

private suspend fun renderImagePage(
    context: Context,
    pdfDocument: PdfDocument,
    capturedImage: CapturedImage,
    index: Int,
    filter: ScanFilter,
    ocr: OcrEngine?,
): Boolean {
    val uri = capturedImage.uri
    return try {
        val bitmap = decodeSource(context, uri) ?: return false
        val pageBitmap: Bitmap
        val targetWidth: Int
        val targetHeight: Int
        try {
            val pageSize = pageSize(bitmap, capturedImage)
            targetWidth = pageSize.width
            targetHeight = pageSize.height
            pageBitmap = createBitmap(targetWidth, targetHeight)
            val pageCanvas = Canvas(pageBitmap)
            pageCanvas.drawColor(Color.WHITE)
            // Warp and scan filter are applied in this single draw onto the
            // page canvas: previously the warp materialised a second
            // page-sized bitmap and the filter then copied the page bitmap
            // onto itself through the ColorMatrix.
            drawCropped(
                bitmap, capturedImage, pageCanvas, targetWidth, targetHeight, pageSize.scale,
                scanFilterPaint(filter),
            )
        } finally {
            bitmap.recycle()
        }

        try {
            val pageInfo = PdfDocument.PageInfo.Builder(targetWidth, targetHeight, index + 1).create()
            val page = pdfDocument.startPage(pageInfo)
            try {
                page.canvas.drawBitmap(pageBitmap, 0f, 0f, null)
                if (ocr != null) {
                    drawOcrTextLayer(page.canvas, ocr.recognizeDetailed(pageBitmap))
                }
            } finally {
                pdfDocument.finishPage(page)
            }
        } finally {
            pageBitmap.recycle()
        }
        true
    } catch (expected: java.io.IOException) {
        Log.error("PdfExporter", "Error processing image $uri", expected)
        false
    } catch (expected: SecurityException) {
        Log.error("PdfExporter", "Error processing image $uri", expected)
        false
    } catch (expected: IllegalStateException) {
        Log.error("PdfExporter", "Error processing image $uri", expected)
        false
    }
}

private fun decodeSource(context: Context, uri: Uri): Bitmap? {
    return try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (expected: java.io.IOException) {
        Log.error("PdfExporter", "Error decoding $uri", expected)
        null
    } catch (expected: SecurityException) {
        Log.error("PdfExporter", "Error decoding $uri", expected)
        null
    }
}

private data class PageSize(val width: Int, val height: Int, val scale: Float)

private fun pageSize(bitmap: Bitmap, capturedImage: CapturedImage): PageSize {
    val crop = capturedImage.cropRect
    val quadrilateral = capturedImage.quadrilateral
    val (cropWidth, cropHeight) = when {
        quadrilateral != null -> {
            val bounds = quadrilateral.toBoundingRect()
            bitmap.width * bounds.width to bitmap.height * bounds.height
        }
        crop != null -> bitmap.width * crop.width to bitmap.height * crop.height
        else -> bitmap.width.toFloat() to bitmap.height.toFloat()
    }

    val maxDim = maxOf(cropWidth, cropHeight)
    val scale = if (maxDim > 0f && maxDim.isFinite()) A4_LONG_SIDE_PT / maxDim else 1f
    val targetWidth = (cropWidth * scale).toInt().coerceAtLeast(MIN_PAGE_DIM)
    val targetHeight = (cropHeight * scale).toInt().coerceAtLeast(MIN_PAGE_DIM)
    return PageSize(targetWidth, targetHeight, scale)
}

internal fun drawCropped(
    bitmap: Bitmap,
    capturedImage: CapturedImage,
    pageCanvas: Canvas,
    targetWidth: Int,
    targetHeight: Int,
    drawScale: Float,
    paint: Paint? = null,
) {
    val crop = capturedImage.cropRect
    val quadrilateral = capturedImage.quadrilateral
    when {
        quadrilateral != null -> {
            drawWarped(bitmap, quadrilateral, targetWidth, targetHeight, pageCanvas, paint)
        }
        crop != null -> {
            val srcRect = android.graphics.Rect(
                (crop.left * bitmap.width).roundToInt(),
                (crop.top * bitmap.height).roundToInt(),
                (crop.right * bitmap.width).roundToInt(),
                (crop.bottom * bitmap.height).roundToInt(),
            )
            val dst = android.graphics.Rect(0, 0, targetWidth, targetHeight)
            pageCanvas.drawBitmap(bitmap, srcRect, dst, paint)
        }
        else -> {
            val matrix = Matrix()
            matrix.postScale(drawScale, drawScale)
            pageCanvas.drawBitmap(bitmap, matrix, paint)
        }
    }
}

/**
 * Perspective-warp [quad] out of [src] straight onto [pageCanvas] with the
 * poly-to-poly matrix, optionally through [paint]'s scan filter. Falls back
 * to a 1:1 bounding-box blit when the matrix is degenerate, matching the
 * geometry [warpQuadToBitmap]'s fallback produces. No intermediate bitmap.
 */
internal fun drawWarped(
    src: Bitmap,
    quad: Quadrilateral,
    width: Int,
    height: Int,
    pageCanvas: Canvas,
    paint: Paint? = null,
) {
    val targetWidth = width.coerceAtLeast(1)
    val targetHeight = height.coerceAtLeast(1)
    val srcPoints = quad.toSrcPoints(src.width, src.height)
    val dstPoints = floatArrayOf(
        0f, 0f,
        targetWidth.toFloat(), 0f,
        targetWidth.toFloat(), targetHeight.toFloat(),
        0f, targetHeight.toFloat()
    )
    val matrix = Matrix()
    if (matrix.setPolyToPoly(srcPoints, 0, dstPoints, 0, QUAD_POINTS)) {
        pageCanvas.drawBitmap(src, matrix, paint)
    } else {
        val bounds = quad.toBoundingRect()
        val left = (bounds.left * src.width).roundToInt().coerceIn(0, src.width - 1)
        val top = (bounds.top * src.height).roundToInt().coerceIn(0, src.height - 1)
        val w = targetWidth.coerceAtMost(src.width - left)
        val h = targetHeight.coerceAtMost(src.height - top)
        val srcRect = android.graphics.Rect(left, top, left + w, top + h)
        val dstRect = android.graphics.Rect(0, 0, w, h)
        pageCanvas.drawBitmap(src, srcRect, dstRect, paint)
    }
}

/**
 * The scan [filter] as a draw-time paint, or null for [ScanFilter.NONE].
 * Applied by the draw onto the page canvas instead of by copying the
 * finished page bitmap onto itself through the same [ColorMatrix]; the
 * white page background is a fixed point of every matrix here, so not
 * filtering it changes nothing.
 */
internal fun scanFilterPaint(filter: ScanFilter): Paint? {
    if (filter == ScanFilter.NONE) return null
    val matrix = when (filter) {
        ScanFilter.GRAYSCALE, ScanFilter.BW -> ColorMatrix().apply { setSaturation(0f) }
        ScanFilter.CONTRAST -> ColorMatrix(CONTRAST_MATRIX)
        ScanFilter.NONE -> return null
    }
    if (filter == ScanFilter.BW) {
        // Strong contrast after desaturation approximates a bilevel scan.
        matrix.postConcat(ColorMatrix(BW_MATRIX))
    }
    return Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
}

private val CONTRAST_MATRIX = floatArrayOf(
    1.5f, 0f, 0f, 0f, -50f,
    0f, 1.5f, 0f, 0f, -50f,
    0f, 0f, 1.5f, 0f, -50f,
    0f, 0f, 0f, 1f, 0f,
)

private val BW_MATRIX = floatArrayOf(
    4f, 0f, 0f, 0f, -430f,
    0f, 4f, 0f, 0f, -430f,
    0f, 0f, 4f, 0f, -430f,
    0f, 0f, 0f, 1f, 0f,
)

/** Draw an invisible (transparent) OCR text layer so scans are selectable/searchable. */
private fun drawOcrTextLayer(canvas: Canvas, result: OcrEngine.OcrResult) {
    val paint = Paint().apply { color = Color.argb(0, 0, 0, 0) }
    val matrix = Matrix()
    for (b in result.boxes) {
        drawOcrBox(canvas, paint, matrix, b.text, b.corners)
    }
}

private const val MIN_BOX_DIM = 1f
private const val TEXT_HEIGHT_FRACTION = 0.8f
private const val BASELINE_FRACTION = 0.15f
private const val QUAD_POINTS = 4

private fun drawOcrBox(
    canvas: Canvas,
    paint: Paint,
    matrix: Matrix,
    text: String,
    corners: List<OcrEngine.Corner>,
) {
    if (text.isBlank() || corners.size < QUAD_POINTS) return
    val c = corners
    // The run's own width and height, so a skewed scan's text layer follows
    // the text rather than its bounding box.
    val bw = hypot(c[1].x - c[0].x, c[1].y - c[0].y)
    val bh = hypot(c[3].x - c[0].x, c[3].y - c[0].y)
    if (bw <= MIN_BOX_DIM || bh <= MIN_BOX_DIM) return
    paint.textScaleX = 1f
    paint.textSize = bh * TEXT_HEIGHT_FRACTION
    val measured = paint.measureText(text)
    if (measured > 0f) paint.textScaleX = bw / measured
    val angle = atan2(c[1].y - c[0].y, c[1].x - c[0].x)
    matrix.setRotate(Math.toDegrees(angle.toDouble()).toFloat())
    matrix.postTranslate(c[0].x, c[0].y)
    canvas.withMatrix(matrix) {
        drawText(text, 0f, bh - bh * BASELINE_FRACTION, paint)
    }
}

/**
 * Perspective-warps [quad] (normalized corners) out of [src] into a new [width]x[height] bitmap.
 * Falls back to a bounding-box crop when the perspective matrix is degenerate. Caller owns the result.
 */
fun warpQuadToBitmap(src: Bitmap, quad: Quadrilateral, width: Int, height: Int): Bitmap {
    val targetWidth = width.coerceAtLeast(1)
    val targetHeight = height.coerceAtLeast(1)
    val srcPoints = quad.toSrcPoints(src.width, src.height)
    val dstPoints = floatArrayOf(
        0f, 0f,
        targetWidth.toFloat(), 0f,
        targetWidth.toFloat(), targetHeight.toFloat(),
        0f, targetHeight.toFloat()
    )
    val matrix = Matrix()
    return if (matrix.setPolyToPoly(srcPoints, 0, dstPoints, 0, QUAD_POINTS)) {
        createBitmap(targetWidth, targetHeight).also {
            Canvas(it).drawBitmap(src, matrix, null)
        }
    } else {
        val bounds = quad.toBoundingRect()
        val left = (bounds.left * src.width).roundToInt().coerceIn(0, src.width - 1)
        val top = (bounds.top * src.height).roundToInt().coerceIn(0, src.height - 1)
        val w = targetWidth.coerceAtMost(src.width - left)
        val h = targetHeight.coerceAtMost(src.height - top)
        // The subset shares the source's pixel storage, so hand back an
        // independent copy: every caller recycles the source right after this
        // returns (and the result later), which would otherwise free pixels
        // the returned bitmap still points at.
        val subset = Bitmap.createBitmap(src, left, top, w, h)
        subset.copy(Bitmap.Config.ARGB_8888, true).also { subset.recycle() }
    }
}
