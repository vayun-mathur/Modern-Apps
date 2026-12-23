package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import com.vayunmathur.library.ocr.OcrEngine
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.PdfSubstituteFonts
import com.vayunmathur.pdf.platform.ResolvedPdfTypeface
import com.vayunmathur.pdf.platform.SafePdfPage

/** A single selectable glyph in reading order (stores String for ligatures / astral codepoints). */
internal data class SelGlyph(
    val ch: String,
    val p0: Offset,
    val p1: Offset,
    val p2: Offset,
    val p3: Offset,
) {
    val left: Float get() = minOf(p0.x, p1.x, p2.x, p3.x)
    val top: Float get() = minOf(p0.y, p1.y, p2.y, p3.y)
    val right: Float get() = maxOf(p0.x, p1.x, p2.x, p3.x)
    val bottom: Float get() = maxOf(p0.y, p1.y, p2.y, p3.y)
    val center: Offset get() = Offset((p0.x + p2.x) / 2f, (p0.y + p2.y) / 2f)
}

/** An axis-aligned [SelGlyph], for embedded text and upright scans. */
internal fun selGlyph(ch: String, left: Float, top: Float, right: Float, bottom: Float) = SelGlyph(
    ch,
    Offset(left, top),
    Offset(right, top),
    Offset(right, bottom),
    Offset(left, bottom),
)

/**
 * Resolve bundled metric-compatible substitute [ResolvedPdfTypeface] (Liberation Sans/Serif/Mono)
 * matching family (0 sans, 1 serif, 2 mono) + style, falling back to system typefaces only when
 * assets are unavailable.
 */
internal fun resolvePdfTypeface(family: Int, bold: Boolean, italic: Boolean): ResolvedPdfTypeface =
    PdfSubstituteFonts.resolve(family, bold, italic)

/** Substitute [android.graphics.Typeface] matching family (0 sans, 1 serif, 2 mono) + style. */
internal fun pdfTypeface(family: Int, bold: Boolean, italic: Boolean): android.graphics.Typeface =
    resolvePdfTypeface(family, bold, italic).typeface

/** A glyph plus its page-space ordering keys (baseline-Y desc, X asc) for merge+sort. */
internal data class OrderedGlyph(val orderY: Float, val orderX: Float, val glyph: SelGlyph)

internal const val MIN_EMBEDDED_GLYPHS_FOR_TEXT = 6
internal const val SELECT_HIT_PX = 80f
internal const val MIN_TEXT_H_SCALE = 0.01f
internal const val MAX_TEXT_H_SCALE = 100f

/**
 * Build ordered selectable glyphs from a page's embedded Text primitives,
 * handling UTF-16 surrogate pairs, negative font sizes, rotated baselines,
 * and per-character advances.
 */
internal fun buildEmbeddedGlyphs(page: SafePdfPage, ch: Float, scale: Float): List<OrderedGlyph> {
    val list = ArrayList<OrderedGlyph>()
    val tmpPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        isSubpixelText = true
        isLinearText = true
    }
    for (prim in page.primitives) {
        if (prim !is PdfPrimitive.Text || prim.text.isEmpty()) continue
        val resolvedTf = resolvePdfTypeface(prim.fontFamily, prim.isBold, prim.isItalic)
        val flippedY = prim.size < 0f
        val absSize = kotlin.math.abs(prim.size)
        val absAdvance = kotlin.math.abs(prim.advance)
        tmpPaint.typeface = resolvedTf.typeface
        tmpPaint.isFakeBoldText = resolvedTf.needsFakeBold(prim.isBold)
        tmpPaint.textSkewX = if (resolvedTf.needsFakeItalic(prim.isItalic)) -0.25f else 0f
        tmpPaint.textScaleX = kotlin.math.abs(prim.hScale).coerceIn(MIN_TEXT_H_SCALE, MAX_TEXT_H_SCALE)
        tmpPaint.textSize = (absSize * scale).coerceAtLeast(1f)
        val textStr = prim.text
        val measuredTotal = tmpPaint.measureText(textStr)
        val alignToAdvance = prim.renderMode == 3 || prim.renderMode == 7 || prim.outline
        val advanceFit = if (alignToAdvance && measuredTotal > 0f && absAdvance > 0f) {
            absAdvance * scale / measuredTotal
        } else {
            1f
        }
        val cpCount = textStr.codePointCount(0, textStr.length)
        val charWidths = FloatArray(textStr.length)
        if (cpCount > 1) {
            tmpPaint.getTextWidths(textStr, charWidths)
        }
        val rad = prim.angleDegrees * (Math.PI.toFloat() / 180f)
        val dirX = kotlin.math.cos(rad)
        val dirY = kotlin.math.sin(rad)
        var advancePage = 0f
        var i = 0
        while (i < textStr.length) {
            val cp = Character.codePointAt(textStr, i)
            val charCnt = Character.charCount(cp)
            val glyphStr = textStr.substring(i, i + charCnt)
            val singleCodePoint = cpCount == 1
            val cw = if (singleCodePoint) {
                if (absAdvance > 0f) absAdvance * scale else measuredTotal
            } else {
                var w = 0f
                for (k in i until i + charCnt) w += charWidths[k]
                w * advanceFit
            }
            val stepPage = if (singleCodePoint && absAdvance > 0f) absAdvance else cw / scale
            val gx = prim.origin.x + dirX * advancePage
            val gy = prim.origin.y + dirY * advancePage
            val base = Offset(gx * scale, ch - gy * scale)
            val ux = dirX
            val uy = -dirY
            val upSign = if (flippedY) -1f else 1f
            val upX = -dirY * upSign
            val upY = -dirX * upSign
            val heightPx = (absSize * scale).coerceAtLeast(1f)
            val p3 = base
            val p0 = Offset(base.x + upX * heightPx, base.y + upY * heightPx)
            val p1 = Offset(p0.x + ux * cw, p0.y + uy * cw)
            val p2 = Offset(base.x + ux * cw, base.y + uy * cw)
            list.add(OrderedGlyph(-gy, gx, SelGlyph(glyphStr, p0, p1, p2, p3)))
            advancePage += stepPage
            i += charCnt
        }
    }
    return list
}

/** OCR output bound to the source image primitive, independent of viewport zoom/scale. */
internal data class PageOcrHit(
    val prim: PdfPrimitive.Image,
    val bitmap: android.graphics.Bitmap,
    val result: OcrEngine.OcrResult,
)

/** Run OCR once on [page]'s largest raster image off the main thread. */
internal suspend fun ocrPageResult(page: SafePdfPage, ocr: OcrEngine): PageOcrHit? {
    val img = page.primitives.filterIsInstance<PdfPrimitive.Image>()
        .mapNotNull { p -> p.bitmap?.let { p to it } }
        .maxByOrNull { (p, _) -> kotlin.math.abs(p.ctm[0] * p.ctm[3] - p.ctm[1] * p.ctm[2]) }
        ?: return null
    if (!ocr.isAvailable()) return null
    val (prim, bmp) = img
    val result = ocr.recognizeDetailed(bmp)
    return if (result.boxes.isEmpty()) null else PageOcrHit(prim, bmp, result)
}

/** Map a cached [PageOcrHit] into canvas-space selectable glyphs for the current [ch]/[scale]. */
internal fun mapOcrHitToGlyphs(hit: PageOcrHit, ch: Float, scale: Float): List<OrderedGlyph> {
    val prim = hit.prim
    val bmp = hit.bitmap
    val result = hit.result
    val m = prim.ctm
    val bw = bmp.width.toFloat().coerceAtLeast(1f)
    val bh = bmp.height.toFloat().coerceAtLeast(1f)
    fun unitToCanvas(u: Float, v: Float): Offset {
        val pageX = m[0] * u + m[2] * v + m[4]
        val pageY = m[1] * u + m[3] * v + m[5]
        return Offset(pageX * scale, ch - pageY * scale)
    }
    val c00 = unitToCanvas(0f, 1f)
    val c10 = unitToCanvas(1f, 1f)
    val c11 = unitToCanvas(1f, 0f)
    val c01 = unitToCanvas(0f, 0f)
    val toCanvas = android.graphics.Matrix()
    if (!toCanvas.setPolyToPoly(
            floatArrayOf(0f, 0f, bw, 0f, bw, bh, 0f, bh), 0,
            floatArrayOf(c00.x, c00.y, c10.x, c10.y, c11.x, c11.y, c01.x, c01.y), 0,
            4,
        )
    ) {
        return emptyList()
    }

    val out = ArrayList<OrderedGlyph>()
    val pts = FloatArray(8)
    for (box in result.boxes) {
        val text = box.text
        if (text.isEmpty()) continue
        for (i in 0 until 4) {
            pts[i * 2] = box.corners[i].x
            pts[i * 2 + 1] = box.corners[i].y
        }
        toCanvas.mapPoints(pts)
        val q0 = Offset(pts[0], pts[1])
        val q1 = Offset(pts[2], pts[3])
        val q2 = Offset(pts[4], pts[5])
        val q3 = Offset(pts[6], pts[7])
        val runLen = kotlin.math.hypot(q1.x - q0.x, q1.y - q0.y)
        if (runLen <= 0f || kotlin.math.hypot(q3.x - q0.x, q3.y - q0.y) <= 0f) continue
        val ux = (q1.x - q0.x) / runLen
        val uy = (q1.y - q0.y) / runLen
        val orderY = ((q0.y + q2.y) / 2f - ch) / scale
        val cpCount = text.codePointCount(0, text.length).coerceAtLeast(1)
        var idx = 0
        var k = 0
        while (idx < text.length) {
            val cp = Character.codePointAt(text, idx)
            val charCnt = Character.charCount(cp)
            val t0 = k.toFloat() / cpCount
            val t1 = (k + 1).toFloat() / cpCount
            val glyph = SelGlyph(
                text.substring(idx, idx + charCnt),
                lerp(q0, q1, t0),
                lerp(q0, q1, t1),
                lerp(q3, q2, t1),
                lerp(q3, q2, t0),
            )
            val c = glyph.center
            out.add(OrderedGlyph(orderY, (c.x * ux + c.y * uy) / scale, glyph))
            idx += charCnt
            k += 1
        }
    }
    return out
}

/** Run OCR on the page's largest raster image and synthesize selectable glyphs. */
internal suspend fun ocrPageGlyphs(page: SafePdfPage, ch: Float, scale: Float, ocr: OcrEngine): List<OrderedGlyph> {
    val hit = ocrPageResult(page, ocr) ?: return emptyList()
    return mapOcrHitToGlyphs(hit, ch, scale)
}

/** Nearest glyph index to [p], or null if none within [maxDist] page px. */
internal fun nearestGlyph(g: List<SelGlyph>, p: Offset, maxDist: Float = Float.MAX_VALUE): Int? {
    var best = -1
    var bestD = Float.MAX_VALUE
    for (i in g.indices) {
        val c = g[i].center
        val dd = (c.x - p.x) * (c.x - p.x) + (c.y - p.y) * (c.y - p.y)
        if (dd < bestD) { bestD = dd; best = i }
    }
    return if (best >= 0 && bestD <= maxDist * maxDist) best else null
}

/** True when [a] and [b] belong to the same word (same line, no gap between them). */
internal fun sameWord(a: SelGlyph, b: SelGlyph): Boolean {
    val advance = a.p1 - a.p0
    val len = kotlin.math.hypot(advance.x, advance.y)
    if (len < 1e-3f) return false
    val ux = advance.x / len
    val uy = advance.y / len
    val h = maxOf(glyphHeight(a), glyphHeight(b), 1f)
    val across = (b.p3.x - a.p3.x) * -uy + (b.p3.y - a.p3.y) * ux
    if (kotlin.math.abs(across) > 0.6f * h) return false
    val gap = (b.p0.x - a.p1.x) * ux + (b.p0.y - a.p1.y) * uy
    return gap <= 0.4f * h
}

/** Expand the glyph index [i] to the whole word it belongs to (reading order). */
internal fun wordRangeAt(g: List<SelGlyph>, i: Int): IntRange {
    if (i !in g.indices) return i..i
    if (g[i].ch.isBlank()) return i..i
    var lo = i
    var hi = i
    while (lo - 1 in g.indices && g[lo - 1].ch.isNotBlank() && sameWord(g[lo - 1], g[lo])) lo--
    while (hi + 1 in g.indices && g[hi + 1].ch.isNotBlank() && sameWord(g[hi], g[hi + 1])) hi++
    return lo..hi
}

/** Which selection handle (0 = start, 1 = end) is within grab range of [p], else null. */
internal fun handleAt(g: List<SelGlyph>, p: Offset, r: IntRange): Int? {
    if (r.first !in g.indices || r.last !in g.indices) return null
    val s = g[r.first].p3
    val e = g[r.last].p2
    val dStart = kotlin.math.hypot(s.x - p.x, s.y - p.y)
    val dEnd = kotlin.math.hypot(e.x - p.x, e.y - p.y)
    val grab = 48f
    return when {
        dStart <= grab && dStart <= dEnd -> 0
        dEnd <= grab -> 1
        else -> null
    }
}

internal fun glyphHeight(g: SelGlyph): Float =
    kotlin.math.hypot(g.p3.x - g.p0.x, g.p3.y - g.p0.y)

internal fun glyphUnitDir(g: SelGlyph): Pair<Float, Float> {
    val dx = g.p1.x - g.p0.x
    val dy = g.p1.y - g.p0.y
    val len = kotlin.math.hypot(dx, dy)
    return if (len > 1e-3f) (dx / len) to (dy / len) else 1f to 0f
}

internal fun isRtlString(s: String): Boolean {
    var i = 0
    while (i < s.length) {
        val cp = Character.codePointAt(s, i)
        val dir = Character.getDirectionality(cp)
        if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE
        ) {
            return true
        }
        i += Character.charCount(cp)
    }
    return false
}
