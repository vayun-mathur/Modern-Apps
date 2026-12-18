package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.platform.BlendMode
import com.vayunmathur.pdf.platform.PdfPrimitive
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val AXIS_ALIGNED_EPS = 1e-3f
private const val NON_ZERO_EDGE_EPS = 1e-4f

private fun snapAxisEdge(start: Float, end: Float): Pair<Float, Float> {
    val s = start.roundToInt().toFloat()
    var e = end.roundToInt().toFloat()
    if (e == s && abs(end - start) > NON_ZERO_EDGE_EPS) {
        e = if (end >= start) s + 1f else s - 1f
    }
    return s to e
}

/** Image + tiled-image writers for [SafePdfDrawContext]. */
internal fun SafePdfDrawContext.drawImagePrim(prim: PdfPrimitive.Image) {
    val bmp = prim.bitmap?.takeUnless { it.isRecycled } ?: return
    val matrixAlpha = prim.alpha.coerceIn(0f, 1f)
    imagePaint.alpha = if (matrixAlpha < 1f) (matrixAlpha * 255).toInt() else 255
    val m = prim.ctm
    fun unitToCanvas(u: Float, v: Float): Offset {
        val pageX = m[0] * u + m[2] * v + m[4]
        val pageY = m[1] * u + m[3] * v + m[5]
        return map(Offset(pageX, pageY))
    }
    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()
    val c00 = unitToCanvas(0f, 1f)
    val c10 = unitToCanvas(1f, 1f)
    val c01 = unitToCanvas(0f, 0f)
    val ux = c10.x - c00.x
    val uy = c10.y - c00.y
    val vx = c01.x - c00.x
    val vy = c01.y - c00.y
    val det = ux * vy - uy * vx
    if (!det.isFinite() || det == 0f) return

    val destW = hypot(ux.toDouble(), uy.toDouble()).toFloat()
    val destH = hypot(vx.toDouble(), vy.toDouble()).toFloat()
    // Enable bilinear filtering when downscaling so thin strokes in high-res scans
    // do not drop out; when upscaling or 1:1, honor Rust's per-image /Interpolate flag.
    imagePaint.isFilterBitmap = prim.interpolate || destW < bw || destH < bh

    // Snap axis-aligned (0°/180° and 90°/270°) image quads to integer device pixels
    // and disable edge AA so adjacent tiled raster strips share exact pixel borders
    // without hairline seams (matching pdf.js drawImageAtIntegerCoords).
    val aligned0 = abs(uy) < AXIS_ALIGNED_EPS && abs(vx) < AXIS_ALIGNED_EPS
    val aligned90 = abs(ux) < AXIS_ALIGNED_EPS && abs(vy) < AXIS_ALIGNED_EPS
    val d00x: Float
    val d00y: Float
    val d10x: Float
    val d10y: Float
    val d01x: Float
    val d01y: Float
    if (aligned0) {
        val (x0, x1) = snapAxisEdge(c00.x, c10.x)
        val (y0, y1) = snapAxisEdge(c00.y, c01.y)
        d00x = x0; d00y = y0
        d10x = x1; d10y = y0
        d01x = x0; d01y = y1
        imagePaint.isAntiAlias = false
    } else if (aligned90) {
        val (y0, y1) = snapAxisEdge(c00.y, c10.y)
        val (x0, x1) = snapAxisEdge(c00.x, c01.x)
        d00x = x0; d00y = y0
        d10x = x0; d10y = y1
        d01x = x1; d01y = y0
        imagePaint.isAntiAlias = false
    } else {
        d00x = c00.x; d00y = c00.y
        d10x = c10.x; d10y = c10.y
        d01x = c01.x; d01y = c01.y
        imagePaint.isAntiAlias = true
    }

    // Strictly affine 3-point mapping (0,0)->d00, (bw,0)->d10, (0,bh)->d01 keeps
    // MPERSP_0 = MPERSP_1 = 0 so Skia stays on its affine fast path.
    imgSrc[0] = 0f; imgSrc[1] = 0f; imgSrc[2] = bw; imgSrc[3] = 0f; imgSrc[4] = 0f; imgSrc[5] = bh
    imgDst[0] = d00x; imgDst[1] = d00y; imgDst[2] = d10x; imgDst[3] = d10y; imgDst[4] = d01x; imgDst[5] = d01y
    imgMatrix.reset()
    if (!imgMatrix.setPolyToPoly(imgSrc, 0, imgDst, 0, 3)) return
    imagePaint.setBlend(prim.blend)
    nativeCanvas.drawBitmap(bmp, imgMatrix, imagePaint)
    imagePaint.setBlend(BlendMode.Normal)
    imagePaint.alpha = 255
    imagePaint.isAntiAlias = true
}

internal fun SafePdfDrawContext.drawImageTiledPrim(prim: PdfPrimitive.ImageTiled) {
    val bmp = prim.bitmap?.takeUnless { it.isRecycled } ?: return
    val m = prim.ctm
    fun cellToCanvas(u: Float, v: Float): Offset {
        val pageX = m[0] * u + m[2] * v + m[4]
        val pageY = m[1] * u + m[3] * v + m[5]
        return map(Offset(pageX, pageY))
    }
    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()
    // Strictly affine 3-point mapping for pattern cell: (0,0)->t00, (bw,0)->t10, (0,bh)->t01.
    imgSrc[0] = 0f; imgSrc[1] = 0f; imgSrc[2] = bw; imgSrc[3] = 0f; imgSrc[4] = 0f; imgSrc[5] = bh
    val t00 = cellToCanvas(0f, 1f)
    val t10 = cellToCanvas(1f, 1f)
    val t01 = cellToCanvas(0f, 0f)
    imgDst[0] = t00.x; imgDst[1] = t00.y; imgDst[2] = t10.x; imgDst[3] = t10.y; imgDst[4] = t01.x; imgDst[5] = t01.y
    imgMatrix.reset()
    if (!imgMatrix.setPolyToPoly(imgSrc, 0, imgDst, 0, 3)) return
    if (prim.nx <= 0 || prim.ny <= 0) return

    // The shader repeats without bound, so the lattice extent only decides the
    // region to cover. Under a rotated or sheared ctm that region is a
    // parallelogram, not a rect, so fill the mapped quad rather than its bounds.
    val u0 = prim.i0.toFloat()
    val v0 = prim.j0.toFloat()
    val u1 = u0 + prim.nx.toFloat()
    val v1 = v0 + prim.ny.toFloat()
    val r00 = cellToCanvas(u0, v0)
    val r10 = cellToCanvas(u1, v0)
    val r11 = cellToCanvas(u1, v1)
    val r01 = cellToCanvas(u0, v1)
    reusePath.reset()
    reusePath.moveTo(r00.x, r00.y)
    reusePath.lineTo(r10.x, r10.y)
    reusePath.lineTo(r11.x, r11.y)
    reusePath.lineTo(r01.x, r01.y)
    reusePath.close()

    val shader = runCatching {
        android.graphics.BitmapShader(
            bmp,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        ).also { it.setLocalMatrix(imgMatrix) }
    }.onFailure {
        Log.status("SafePdfViewer", "tiling pattern shader failed", it)
    }.getOrNull() ?: return

    tilePaint.reset()
    tilePaint.isAntiAlias = true
    // Keep tiling-pattern cells crisp on zoom instead of bilinearly smearing
    // sharp hatch/table patterns into neighbouring cells (issue #321 bleed).
    tilePaint.isFilterBitmap = false
    tilePaint.shader = shader
    tilePaint.alpha = (prim.alpha.coerceIn(0f, 1f) * 255).toInt()
    tilePaint.setBlend(prim.blend)
    nativeCanvas.drawPath(reusePath.asAndroidPath(), tilePaint)
    tilePaint.shader = null
}
