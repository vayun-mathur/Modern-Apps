package com.vayunmathur.pdf.ui

import com.vayunmathur.pdf.platform.PdfPrimitive

/** Text writer for [SafePdfDrawContext]: substitute typeface + fill/stroke + text-clip accumulation. */
internal fun SafePdfDrawContext.drawTextPrim(prim: PdfPrimitive.Text) {
    // `outline` means "skip this record entirely" — no paint AND no clip
    // contribution — not merely "already painted". Modes 0-2 set it because
    // Rust already inked the glyph as Fill/Stroke prims from its real contours
    // and there is no clip to build, so only the selection/search payload is
    // left. Modes 4-6 now paint from those same real contours (draw.rs) but
    // deliberately send `outline = false`, because this check sits ABOVE the
    // clip accumulator below and would take the aperture with it; they are made
    // non-painting by `argb = 0` instead. Do not widen this to the clip modes.
    if (prim.outline) return
    if (prim.text.isBlank()) return
    val origin = map(prim.origin)
    val flippedY = prim.size < 0f
    val absSize = kotlin.math.abs(prim.size)
    val ts = (absSize * scale).coerceAtLeast(1f)
    val rm = prim.renderMode
    // Tr decides whether the fill is painted (PDF 32000-1 9.3.6). Comparing
    // fill and stroke colour misfires for mode 2 with a single colour — the
    // standard faux-bold — and rendered it hollow. Only suppress the fill when
    // a stroke will actually be painted, since Rust's no-metrics path emits
    // mode 1 with no stroke colour and must still show something.
    //
    // Width ZERO still strokes: §8.4.3.2 makes 0 the thinnest line the device
    // can render, not the absence of one, and draw.rs passes `device_stroke_w`
    // through without a floor (unlike the `.max(0.1)` on Prim::Stroke). Treating
    // it as "no stroke" made `0 w 1 Tr` fall through to the fill branch, which
    // for a stroke-only mode paints prim.color — Rust sets that to the STROKE
    // colour there — so hairline-outlined text came out solid.
    val willStroke = prim.strokeColor != null && prim.strokeWidth >= 0f
    val isStrokeOnly = willStroke && (rm == 1 || rm == 5)

    // v8: substitute unembedded fonts with bundled metric-compatible Liberation
    // typefaces matching the generic family (sans/serif/mono) + bold/italic
    // recovered by Rust (falling back to system typefaces only when assets are
    // unavailable). Rust already emits one glyph per prim at its exact
    // advance-based origin, so letters are correctly spaced without distorting
    // glyph widths — we draw each glyph at its natural width and apply the
    // wire's horizontal scale.
    val resolvedTf = resolvePdfTypeface(prim.fontFamily, prim.isBold, prim.isItalic)
    val tf = resolvedTf.typeface
    // Only synthesize bold/italic when the resolved typeface lacks a real
    // bold/italic face (fallback path), so bundled Bold/Italic TTFs are never
    // double-weighted or double-skewed.
    val fakeBold = resolvedTf.needsFakeBold(prim.isBold)
    val skew = if (resolvedTf.needsFakeItalic(prim.isItalic)) -0.25f else 0f
    var hs = kotlin.math.abs(prim.hScale).coerceIn(MIN_TEXT_H_SCALE, MAX_TEXT_H_SCALE)
    textPaint.typeface = tf
    textPaint.textSize = ts
    textPaint.isFakeBoldText = fakeBold
    textPaint.textSkewX = skew
    textPaint.textScaleX = hs
    // Remeasure horizontal squeeze (pdf.js canvas.js:2992-3037): when the
    // substitute system glyph is noticeably wider than the PDF's declared
    // advance (e.g. condensed fonts like ArialNarrow), squeeze horizontally
    // so adjacent glyphs never overlap.
    val targetAdvPx = kotlin.math.abs(prim.advance) * scale
    if (targetAdvPx > 0f) {
        val measured = textPaint.measureText(prim.text)
        if (measured > targetAdvPx * 1.05f) {
            hs = (hs * (targetAdvPx / measured)).coerceIn(MIN_TEXT_H_SCALE, MAX_TEXT_H_SCALE)
            textPaint.textScaleX = hs
        }
    }
    textStrokePaint.typeface = tf
    textStrokePaint.isFakeBoldText = fakeBold
    textStrokePaint.textSkewX = skew
    textStrokePaint.textScaleX = hs
    glyphPathPaint.typeface = tf
    glyphPathPaint.textSize = ts
    glyphPathPaint.textSkewX = skew
    glyphPathPaint.textScaleX = hs
    glyphPathPaint.isFakeBoldText = fakeBold

    // Wire v12: paint along the glyph's true baseline direction, plus Y-flip
    // when a negative Tf / reflected matrix produces a negative wire `size`.
    val angle = prim.angleDegrees
    val rotated = angle.isFinite() && angle != 0f
    val needsTransform = rotated || flippedY
    if (needsTransform) {
        nativeCanvas.save()
        if (rotated) {
            nativeCanvas.rotate(-angle, origin.x, origin.y)
        }
        if (flippedY) {
            nativeCanvas.scale(1f, -1f, origin.x, origin.y)
        }
    }

    // Mode 3 paints nothing (it is how scanned PDFs carry an invisible OCR
    // text layer) and mode 7 is clip-only.
    if (rm != 3 && rm != 7) {
        // FILL FIRST, THEN STROKE. Table 106 names modes 2 and 6 "Fill, then
        // stroke text", and the order is visible whenever the two colours
        // differ: stroking first let the fill paint over the inner half of the
        // stroke, so a black outline round white display text came out at half
        // its weight. Modes 1 and 5 take the stroke branch only.
        if (!isStrokeOnly) {
            textPaint.color = prim.color
            textPaint.textSize = ts
            textPaint.setBlend(prim.blend)
            nativeCanvas.drawText(prim.text, origin.x, origin.y, textPaint)
        }
        if (willStroke) {
            textStrokePaint.color = prim.strokeColor
            textStrokePaint.textSize = ts
            textStrokePaint.strokeWidth = (prim.strokeWidth * scale).coerceAtLeast(0.5f)
            textStrokePaint.strokeCap = android.graphics.Paint.Cap.BUTT
            textStrokePaint.strokeJoin = android.graphics.Paint.Join.MITER
            textStrokePaint.setBlend(prim.blend)
            nativeCanvas.drawText(prim.text, origin.x, origin.y, textStrokePaint)
        }
    }

    if (rm in 4..7) {
        tmpGlyphPath.reset()
        glyphPathPaint.getTextPath(prim.text, 0, prim.text.length, origin.x, origin.y, tmpGlyphPath)
        if (needsTransform) {
            // getTextPath ignores the canvas transform; apply flip & rotation
            // so the clip follows the painted glyph.
            val m = android.graphics.Matrix()
            if (flippedY) {
                m.postScale(1f, -1f, origin.x, origin.y)
            }
            if (rotated) {
                m.postRotate(-angle, origin.x, origin.y)
            }
            tmpGlyphPath.transform(m)
        }
        textClipPath.addPath(tmpGlyphPath)
    }

    if (needsTransform) {
        nativeCanvas.restore()
    }
}

private data class GlyphMeta(
    val glyph: SelGlyph,
    val height: Float,
    val alongStart: Float,
    val alongEnd: Float,
    val downPos: Float,
    val angleBucket: Int,
)

private data class LineSeg(
    val minAlong: Float,
    val maxAlong: Float,
    val downPos: Float,
    val height: Float,
    val glyphs: List<SelGlyph>,
)

/**
 * Order [ordered] glyphs into human reading order: tolerant baseline banding,
 * rotation-aware projection, multi-column gutter detection, and BiDi / RTL
 * logical reordering via [java.text.Bidi].
 */
internal fun orderSelectionGlyphs(ordered: List<OrderedGlyph>): List<SelGlyph> {
    if (ordered.size <= 1) return ordered.map { it.glyph }
    val metas = ordered.map { og ->
        val g = og.glyph
        val (ux, uy) = glyphUnitDir(g)
        val h = glyphHeight(g).coerceAtLeast(1f)
        val deg = ((kotlin.math.atan2(uy.toDouble(), ux.toDouble()) * 180.0 / Math.PI) + 360.0) % 360.0
        val bucket = ((deg + 7.5) / 15.0).toInt() % 24
        val sAlong = g.p3.x * ux + g.p3.y * uy
        val eAlong = g.p2.x * ux + g.p2.y * uy
        val downPos = g.p3.x * (-uy) + g.p3.y * ux
        GlyphMeta(g, h, minOf(sAlong, eAlong), maxOf(sAlong, eAlong), downPos, bucket)
    }
    val byBucket = metas.groupBy { it.angleBucket }
    val result = ArrayList<SelGlyph>(ordered.size)
    for (bucket in byBucket.keys.sortedBy { if (it == 0) -1 else it }) {
        byBucket[bucket]?.let { result.addAll(orderOrientationGroup(it)) }
    }
    return result
}

private fun orderOrientationGroup(group: List<GlyphMeta>): List<SelGlyph> {
    val byDown = group.sortedWith(compareBy<GlyphMeta> { it.downPos }.thenBy { it.alongStart })
    val rawLines = ArrayList<MutableList<GlyphMeta>>()
    var anchorDown = 0f
    var anchorH = 0f
    for (m in byDown) {
        if (rawLines.isEmpty() || kotlin.math.abs(m.downPos - anchorDown) > 0.45f * maxOf(anchorH, m.height)) {
            rawLines.add(mutableListOf(m))
            anchorDown = m.downPos
            anchorH = m.height
        } else {
            rawLines.last().add(m)
            if (m.height > anchorH) anchorH = m.height
        }
    }
    val linesAsSegs = rawLines.map { line ->
        line.sortBy { it.alongStart }
        val gutter = maxOf(2.2f * line.maxOf { it.height }, 28f)
        val segs = ArrayList<LineSeg>()
        var s0 = 0
        for (i in 1 until line.size) {
            if (line[i].alongStart - line[i - 1].alongEnd > gutter) {
                segs.add(makeLineSeg(line.subList(s0, i)))
                s0 = i
            }
        }
        segs.add(makeLineSeg(line.subList(s0, line.size)))
        segs
    }
    val out = ArrayList<SelGlyph>(group.size)
    var row = 0
    while (row < linesAsSegs.size) {
        val segs = linesAsSegs[row]
        if (segs.size <= 1) {
            segs.forEach { out.addAll(reorderBidiVisualToLogical(it.glyphs)) }
            row++
            continue
        }
        class Col(var minX: Float, var maxX: Float, val items: MutableList<LineSeg>)
        val cols = segs.map { Col(it.minAlong, it.maxAlong, mutableListOf(it)) }.toMutableList()
        row++
        while (row < linesAsSegs.size) {
            val next = linesAsSegs[row]
            if (next.size == 1) {
                val s = next[0]
                if (cols.count { minOf(it.maxX, s.maxAlong) > maxOf(it.minX, s.minAlong) - s.height } >= 2) break
            }
            val used = HashSet<Int>()
            for (s in next) {
                var best = -1
                var bestScore = Float.MAX_VALUE
                for ((ci, col) in cols.withIndex()) {
                    if (ci in used) continue
                    val overlap = minOf(col.maxX, s.maxAlong) - maxOf(col.minX, s.minAlong)
                    val leftDiff = kotlin.math.abs(col.minX - s.minAlong)
                    if ((overlap >= -s.height || leftDiff <= 2f * s.height) && -overlap < bestScore) {
                        bestScore = -overlap
                        best = ci
                    }
                }
                if (best >= 0) {
                    used.add(best)
                    cols[best].items.add(s)
                    cols[best].minX = minOf(cols[best].minX, s.minAlong)
                    cols[best].maxX = maxOf(cols[best].maxX, s.maxAlong)
                } else {
                    used.add(cols.size)
                    cols.add(Col(s.minAlong, s.maxAlong, mutableListOf(s)))
                }
            }
            row++
        }
        cols.sortBy { it.minX }
        for (col in cols) {
            col.items.sortBy { it.downPos }
            col.items.forEach { out.addAll(reorderBidiVisualToLogical(it.glyphs)) }
        }
    }
    return out
}

private fun makeLineSeg(items: List<GlyphMeta>) = LineSeg(
    items.minOf { it.alongStart },
    items.maxOf { it.alongEnd },
    items.map { it.downPos }.average().toFloat(),
    items.maxOf { it.height },
    items.map { it.glyph },
)

private fun reorderBidiVisualToLogical(visual: List<SelGlyph>): List<SelGlyph> {
    if (visual.size <= 1 || !visual.any { isRtlString(it.ch) }) return visual
    var rtl = 0
    var ltr = 0
    for (g in visual) {
        when (Character.getDirectionality(Character.codePointAt(g.ch, 0))) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
        }
    }
    val rtlDom = rtl >= ltr
    val base = if (rtlDom) visual.reversed() else visual
    val starts = IntArray(base.size)
    val sb = StringBuilder(base.size * 2)
    for (i in base.indices) { starts[i] = sb.length; sb.append(base[i].ch) }
    val bidi = java.text.Bidi(
        sb.toString(),
        if (rtlDom) java.text.Bidi.DIRECTION_RIGHT_TO_LEFT else java.text.Bidi.DIRECTION_LEFT_TO_RIGHT,
    )
    if (!bidi.isMixed) return if (rtlDom) base.map { mirrorBracket(it) } else base
    val out = base.toMutableList()
    for (run in 0 until bidi.runCount) {
        val level = bidi.getRunLevel(run)
        val rStart = bidi.getRunStart(run)
        val rLimit = bidi.getRunLimit(run)
        var lo = -1
        var hi = -1
        for (i in base.indices) {
            if (starts[i] in rStart until rLimit) { if (lo < 0) lo = i; hi = i }
        }
        if (lo < 0 || hi < lo) continue
        if ((if (rtlDom) level % 2 == 0 else level % 2 == 1) && hi > lo) {
            var l = lo
            var r = hi
            while (l < r) { val t = out[l]; out[l] = out[r]; out[r] = t; l++; r-- }
        }
        if (level % 2 == 1) for (i in lo..hi) out[i] = mirrorBracket(out[i])
    }
    return out
}

private fun mirrorBracket(g: SelGlyph): SelGlyph {
    if (g.ch.length != 1) return g
    val m = when (g.ch[0]) {
        '(' -> ")"; ')' -> "("; '[' -> "]"; ']' -> "["; '{' -> "}"; '}' -> "{"
        '<' -> ">"; '>' -> "<"; '\u00AB' -> "\u00BB"; '\u00BB' -> "\u00AB"
        else -> return g
    }
    return g.copy(ch = m)
}
