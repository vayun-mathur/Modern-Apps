package com.vayunmathur.pdf.ui

import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.platform.BlendMode
import com.vayunmathur.pdf.platform.PdfPrimitive

/** Clip / transparency-group / soft-mask writers for [SafePdfDrawContext]. */
internal fun SafePdfDrawContext.applyClipPush(prim: PdfPrimitive.ClipPush) {
    // Save and apply clip; prefer the bezier-retentive path (v4) for
    // accurate curved clips, falling back to the flattened polyline.
    //
    // An empty path here means DO NOT NARROW — the opposite of TextClipApply
    // below, which narrows to nothing. Deliberate: Rust drops an empty ClipPush
    // entirely (interpret.rs), so one arriving here is a degenerate `W n` whose
    // ClipPop would otherwise release an enclosing clip early, whereas an empty
    // text clip is a real §9.4.3 intersection against no outlines. Both contracts
    // are pinned by tests. Do not "harmonize" them, and do not route glyph
    // outlines through ClipPush — it would silently invert the text-clip case.
    nativeCanvas.save()
    saveCount++
    val ops = prim.pathOps
    if (ops != null && ops.isNotEmpty()) {
        val cp = pathOpsToPath(ops)
        cp.fillType = if (prim.evenOdd) android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
        nativeCanvas.clipPath(cp)
    } else if (prim.points.size >= 3) {
        clipPath.reset()
        val p0 = map(prim.points[0])
        clipPath.moveTo(p0.x, p0.y)
        for (i in 1 until prim.points.size) {
            val p = map(prim.points[i])
            clipPath.lineTo(p.x, p.y)
        }
        clipPath.close()
        clipPath.fillType = if (prim.evenOdd) android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
        nativeCanvas.clipPath(clipPath)
    }
}

internal fun SafePdfDrawContext.applyClipPop() {
    if (saveCount > 0) {
        nativeCanvas.restore()
        saveCount--
    }
}

internal fun SafePdfDrawContext.applyTextClip() {
    // §9.4.3: at ET the accumulated glyph outlines are combined with the current
    // clip BY INTERSECTION. An empty accumulation intersects to EMPTY, not to
    // absent, so clip unconditionally — a Path with no contours has an empty
    // region and yields exactly that. Skipping the clip instead would let the
    // content that should show only inside the letterforms paint over the whole
    // page. Paired with a later ClipPop (Rust incremented the clip depth).
    nativeCanvas.save()
    saveCount++
    nativeCanvas.clipPath(textClipPath)
    textClipPath.reset()
}

internal fun SafePdfDrawContext.applyGroupPush(prim: PdfPrimitive.GroupPush) {
    // Transparency group compositing (PDF 32000-1 §11.4.5 / §11.4.6):
    // 1. Non-isolated, non-knockout, opaque, Normal-blend groups draw INLINE
    //    onto the parent canvas (matching pdf.js `canvas.js:3404-3432`) so inner
    //    blend modes (`Multiply`/`Screen`/etc.) inherit the real backdrop.
    // 2. Isolated knockout groups (`isolated = true, knockout = true`) open an
    //    isolated `saveLayer` and punch out each element's shape with `DST_OUT`
    //    before painting so overlapping translucent shapes do not double-darken.
    // 3. SKIA BOUNDARY: Android hardware-accelerated `Canvas` display lists do
    //    not expose readable backdrop pixels inside `saveLayer`, so non-isolated
    //    groups with `alpha < 1`, non-Normal group blend, or non-isolated
    //    knockout still isolate via `saveLayer(boundedLayerRect(), groupPaint)`.
    val alpha = prim.alpha.coerceIn(0f, 1f)
    val blend = prim.blend
    val drawInlineNonIsolated =
        !prim.isolated && !prim.knockout && !inKnockoutGroup && alpha >= 0.999f && blend == BlendMode.Normal
    val layered = if (drawInlineNonIsolated) {
        false
    } else if (groupSaveCount >= MAX_GROUP_LAYER_DEPTH) {
        Log.status("SafePdfViewer", "group layer depth cap reached, drawing inline")
        false
    } else {
        runCatching {
            groupPaint.reset()
            groupPaint.alpha = (alpha * 255).toInt()
            if (blend != BlendMode.Normal) {
                groupPaint.blendMode = blend.toAndroid()
            }
            nativeCanvas.saveLayer(boundedLayerRect(), groupPaint)
        }.onFailure {
            Log.status("SafePdfViewer", "GroupPush saveLayer failed", it)
        }.isSuccess
    }
    if (!layered) nativeCanvas.save()
    groupSaveCount++
    knockoutStack.addLast(layered && prim.isolated && prim.knockout)
}

internal fun SafePdfDrawContext.applyGroupPop() {
    if (groupSaveCount > 0) {
        nativeCanvas.restore()
        groupSaveCount--
        knockoutStack.removeLastOrNull()
    }
}

internal fun SafePdfDrawContext.applySoftMaskPush(prim: PdfPrimitive.SoftMaskPush) {
    // A soft-mask layer is an offscreen buffer bounded to the visible clip rect
    // (`interp` #8), taking the same depth cap as transparency groups.
    val frame = SoftMaskFrame(prim.maskType)
    val layered = softMaskStack.size < MAX_GROUP_LAYER_DEPTH &&
        runCatching { nativeCanvas.saveLayer(boundedLayerRect(), null) }.onFailure {
            Log.status("SafePdfViewer", "SoftMaskPush saveLayer failed", it)
        }.isSuccess
    if (!layered) {
        nativeCanvas.save()
        frame.masked = false
    }
    frame.levels = 1
    softMaskStack.addLast(frame)
}

internal fun SafePdfDrawContext.applySoftMaskTransfer(prim: PdfPrimitive.SoftMaskTransfer) {
    // §11.6.5.2: affine /TR folds into the GPU ColorMatrix; non-linear /TR
    // carries the exact 256-entry LUT applied over a bounded mask bitmap (`color` #7).
    softMaskStack.lastOrNull()?.let { frame ->
        if (prim.affine) {
            frame.trGain = prim.gain
            frame.trBias = prim.bias
            frame.trLut = null
        } else if (prim.lut != null && prim.lut.size == 256) {
            frame.trLut = prim.lut
        }
    }
}

internal fun SafePdfDrawContext.applySoftMaskContent() {
    val frame = softMaskStack.lastOrNull()
    if (frame != null && !frame.masked) {
        nativeCanvas.save()
        nativeCanvas.clipRect(0f, 0f, 0f, 0f)
        frame.levels++
    } else if (frame != null) {
        // The mask layer composites onto the content layer with DST_IN,
        // bounded to the current clip/page rect (`interp` #8).
        val layerBounds = boundedLayerRect()
        val maskPaint = android.graphics.Paint()
        maskPaint.blendMode = android.graphics.BlendMode.DST_IN
        nativeCanvas.saveLayer(layerBounds, maskPaint)
        frame.levels++
        // Turn the mask into alpha as its layer composites down: PDF/Rec.601 luma
        // (0.30 / 0.59 / 0.11 per ISO 32000-1 §11.6.5.2 & §10.3.1, `color` #19),
        // or the existing alpha, either way through affine /TR (`gain * m + bias`).
        val g = frame.trGain
        val bias = frame.trBias * 255f
        val lm = when {
            frame.maskType == 1 -> android.graphics.ColorMatrix(
                floatArrayOf(
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    g * 0.30f, g * 0.59f, g * 0.11f, 0f, bias,
                )
            )
            g != 1f || bias != 0f -> android.graphics.ColorMatrix(
                floatArrayOf(
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, g, bias,
                )
            )
            else -> null
        }
        if (lm != null) {
            val lumaPaint = android.graphics.Paint()
            lumaPaint.colorFilter = android.graphics.ColorMatrixColorFilter(lm)
            nativeCanvas.saveLayer(layerBounds, lumaPaint)
            frame.levels++
        }
    }
}

internal fun SafePdfDrawContext.applySoftMaskPop() {
    val frame = softMaskStack.removeLastOrNull()
    if (frame != null) {
        repeat(frame.levels) { nativeCanvas.restore() }
    }
}
