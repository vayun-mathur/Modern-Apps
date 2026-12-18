package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.vayunmathur.pdf.platform.PathOp
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.SafePdfPage

/**
 * Cap on nested transparency-group layers. Each one is an offscreen buffer, so unlike a
 * plain clip save it has a real memory cost. Rust bounds group depth at 32; exceeding it
 * must never abandon the page, so the push is still accounted (its matching pop then
 * restores the right level) and only the layer itself is skipped.
 */
internal const val MAX_GROUP_LAYER_DEPTH = 32

/** Maximum edge length in pixels for an offscreen non-linear `/TR` soft-mask LUT buffer. */
internal const val MAX_LUT_MASK_DIM = 1024

/**
 * Shared mutable render state for [drawSafePage], threaded through the per-kind
 * writer extensions in SafePdfDrawFills, SafePdfDrawStrokes, SafePdfDrawText,
 * SafePdfDrawImages and SafePdfDrawState.
 */
internal class SafePdfDrawContext(val scope: DrawScope, val pageWidth: Float) {
    val scale: Float = scope.size.width / pageWidth
    val h: Float = scope.size.height

    fun map(p: Offset) = Offset(p.x * scale, h - p.y * scale)

    val textPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        isDither = true
        isSubpixelText = true
        isLinearText = true
    }
    val textStrokePaint = android.graphics.Paint().apply {
        isAntiAlias = true
        isDither = true
        isSubpixelText = true
        isLinearText = true
        style = android.graphics.Paint.Style.STROKE
    }
    val imagePaint = android.graphics.Paint().apply {
        isAntiAlias = true
        isFilterBitmap = true
    }

    val nativeCanvas: android.graphics.Canvas get() = scope.drawContext.canvas.nativeCanvas
    var saveCount = 0
    val clipPath = android.graphics.Path()
    var groupSaveCount = 0
    val knockoutStack = ArrayDeque<Boolean>()
    val inKnockoutGroup: Boolean get() = knockoutStack.lastOrNull() == true

    private val tmpClipRect = android.graphics.Rect()
    private val tmpLayerRect = android.graphics.RectF()

    /**
     * Bounds for `Canvas.saveLayer` intersected with the current canvas clip
     * and page extent, avoiding full-page unbounded GPU texture allocations at
     * high zoom (`interp` #8). Falls back to page bounds when `getClipBounds`
     * is unavailable (e.g. JVM stub canvas in unit tests).
     */
    fun boundedLayerRect(): android.graphics.RectF {
        val pageW = scope.size.width
        val pageH = scope.size.height
        if (nativeCanvas.getClipBounds(tmpClipRect) && !tmpClipRect.isEmpty) {
            val l = tmpClipRect.left.toFloat().coerceIn(0f, pageW)
            val t = tmpClipRect.top.toFloat().coerceIn(0f, pageH)
            val r = tmpClipRect.right.toFloat().coerceIn(l, pageW)
            val b = tmpClipRect.bottom.toFloat().coerceIn(t, pageH)
            tmpLayerRect.set(l, t, r, b)
        } else {
            tmpLayerRect.set(0f, 0f, pageW, pageH)
        }
        return tmpLayerRect
    }

    // Active ExtGState soft-mask brackets.
    inner class SoftMaskFrame(val maskType: Int) {
        /** Canvas levels this bracket has opened, so SoftMaskPop restores exactly them. */
        var levels = 0
        /** False when the content layer could not be allocated, in which case the mask
         *  primitives must be discarded rather than painted onto the page. */
        var masked = true
        /** /TR as `gain * m + bias`; identity until an affine SoftMaskTransfer arrives. */
        var trGain = 1f
        var trBias = 0f
        /** Exact 256-entry LUT when `/TR` is non-linear (`color` #7). */
        var trLut: ByteArray? = null
    }
    val softMaskStack = ArrayDeque<SoftMaskFrame>()

    // Reused across primitives (see class KDoc for why).
    val reusePath = Path()
    val pathOpsPath = android.graphics.Path()
    val imgMatrix = android.graphics.Matrix()
    val imgSrc = FloatArray(8)
    val imgDst = FloatArray(8)
    val groupPaint = android.graphics.Paint()
    val tilePaint = android.graphics.Paint()

    // Bezier-retentive clip path (v4) and text-clip accumulation (Tr 4-7).
    fun pathOpsToPath(ops: List<PathOp>): android.graphics.Path {
        val p = pathOpsPath
        p.reset()
        for (op in ops) {
            when (op) {
                is PathOp.Move -> { val o = map(Offset(op.x, op.y)); p.moveTo(o.x, o.y) }
                is PathOp.Line -> { val o = map(Offset(op.x, op.y)); p.lineTo(o.x, o.y) }
                is PathOp.Cubic -> {
                    val a = map(Offset(op.x1, op.y1))
                    val b = map(Offset(op.x2, op.y2))
                    val c = map(Offset(op.x3, op.y3))
                    p.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
                }
                PathOp.Close -> p.close()
            }
        }
        return p
    }
    val textClipPath = android.graphics.Path()
    val glyphPathPaint = android.graphics.Paint().apply { isAntiAlias = true }
    val tmpGlyphPath = android.graphics.Path()

    fun drawPrimitives(primitives: List<PdfPrimitive>, startIndex: Int, endIndex: Int) {
        var idx = startIndex
        while (idx < endIndex) {
            when (val prim = primitives[idx]) {
                is PdfPrimitive.FillPath -> drawFillPath(prim)
                is PdfPrimitive.StrokePath -> drawStrokePath(prim)
                is PdfPrimitive.Text -> drawTextPrim(prim)
                is PdfPrimitive.Image -> drawImagePrim(prim)
                is PdfPrimitive.ImageTiled -> drawImageTiledPrim(prim)
                is PdfPrimitive.ClipPush -> applyClipPush(prim)
                is PdfPrimitive.ClipPop -> applyClipPop()
                is PdfPrimitive.TextClipApply -> applyTextClip()
                is PdfPrimitive.GroupPush -> applyGroupPush(prim)
                is PdfPrimitive.GroupPop -> applyGroupPop()
                is PdfPrimitive.SoftMaskPush -> applySoftMaskPush(prim)
                is PdfPrimitive.SoftMaskTransfer -> applySoftMaskTransfer(prim)
                is PdfPrimitive.SoftMaskContent -> {
                    val frame = softMaskStack.lastOrNull()
                    val lut = frame?.trLut
                    if (frame != null && frame.masked && lut != null) {
                        val popIdx = findMatchingSoftMaskPop(primitives, idx + 1, endIndex)
                        applyNonLinearSoftMaskLut(frame, lut, primitives, idx + 1, popIdx)
                        idx = if (popIdx < endIndex) popIdx else endIndex - 1
                    } else {
                        applySoftMaskContent()
                    }
                }
                is PdfPrimitive.SoftMaskPop -> applySoftMaskPop()
            }
            idx++
        }
    }

    private fun findMatchingSoftMaskPop(
        primitives: List<PdfPrimitive>,
        fromIndex: Int,
        endIndex: Int,
    ): Int {
        var depth = 1
        var i = fromIndex
        while (i < endIndex) {
            when (primitives[i]) {
                is PdfPrimitive.SoftMaskPush -> depth++
                is PdfPrimitive.SoftMaskPop -> {
                    depth--
                    if (depth == 0) return i
                }
                else -> {}
            }
            i++
        }
        return endIndex
    }

    /**
     * Render mask primitives into a bounded offscreen bitmap, apply the exact
     * 256-entry `/TR` LUT (using PDF Rec.601 luminosity for luminosity masks or
     * straight alpha for alpha masks), and composite onto the content layer with
     * `DST_IN` (`color` #7).
     */
    private fun applyNonLinearSoftMaskLut(
        frame: SoftMaskFrame,
        lut: ByteArray,
        primitives: List<PdfPrimitive>,
        maskStart: Int,
        maskEnd: Int,
    ) {
        val rect = android.graphics.RectF(boundedLayerRect())
        val rw = rect.width()
        val rh = rect.height()
        if (rw >= 1f && rh >= 1f) {
            val maxSide = maxOf(rw, rh)
            val lutScale = if (maxSide > MAX_LUT_MASK_DIM) MAX_LUT_MASK_DIM / maxSide else 1f
            val bw = (rw * lutScale).toInt().coerceIn(1, MAX_LUT_MASK_DIM)
            val bh = (rh * lutScale).toInt().coerceIn(1, MAX_LUT_MASK_DIM)
            val maskBitmap = runCatching {
                android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
            }.getOrNull()
            if (maskBitmap != null) {
                try {
                    val maskCanvas = android.graphics.Canvas(maskBitmap)
                    maskCanvas.scale(lutScale, lutScale)
                    maskCanvas.translate(-rect.left, -rect.top)
                    CanvasDrawScope().draw(
                        Density(1f),
                        LayoutDirection.Ltr,
                        ComposeCanvas(maskCanvas),
                        Size(scope.size.width, scope.size.height),
                    ) {
                        val sub = SafePdfDrawContext(this, pageWidth)
                        sub.drawPrimitives(primitives, maskStart, maskEnd)
                        sub.drain()
                    }
                    val pixels = IntArray(bw * bh)
                    maskBitmap.getPixels(pixels, 0, bw, 0, 0, bw, bh)
                    val isLum = frame.maskType == 1
                    for (i in pixels.indices) {
                        val px = pixels[i]
                        val a = (px ushr 24) and 0xFF
                        val m = if (isLum) {
                            val r = (px ushr 16) and 0xFF
                            val g = (px ushr 8) and 0xFF
                            val b = px and 0xFF
                            // Rec.601 luminance weighted by pixel alpha (straight-alpha Bitmap).
                            val y = (0.30f * r + 0.59f * g + 0.11f * b) * (a / 255f)
                            (y + 0.5f).toInt().coerceIn(0, 255)
                        } else {
                            a
                        }
                        val outAlpha = lut[m].toInt() and 0xFF
                        pixels[i] = outAlpha shl 24
                    }
                    maskBitmap.setPixels(pixels, 0, bw, 0, 0, bw, bh)
                    val dstInPaint = android.graphics.Paint().apply {
                        blendMode = android.graphics.BlendMode.DST_IN
                        isFilterBitmap = true
                    }
                    nativeCanvas.drawBitmap(maskBitmap, null, rect, dstInPaint)
                } finally {
                    maskBitmap.recycle()
                }
            }
        }
        applySoftMaskPop()
    }

    fun drain() {
        while (softMaskStack.isNotEmpty()) {
            val frame = softMaskStack.removeLast()
            repeat(frame.levels) { nativeCanvas.restore() }
        }
        knockoutStack.clear()
        while (groupSaveCount > 0) {
            nativeCanvas.restore()
            groupSaveCount--
        }
        while (saveCount > 0) {
            nativeCanvas.restore()
            saveCount--
        }
    }
}

/**
 * Draw a page's primitives, mapping PDF page space (origin bottom-left) to the
 * canvas (origin top-left) with a uniform fit-to-width scale + Y-flip.
 */
internal fun DrawScope.drawSafePage(page: SafePdfPage) {
    val ctx = SafePdfDrawContext(this, page.width)
    ctx.drawPrimitives(page.primitives, 0, page.primitives.size)
    ctx.drain()
}
