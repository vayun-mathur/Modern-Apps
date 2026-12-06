package com.vayunmathur.watch.wear.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.vayunmathur.watch.wear.domain.WatchFaceGeometry
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Original redraws for the remaining stock-inspired faces.
 *
 * Every face is drawn from the clock with Canvas primitives and
 * system typefaces. Arts & Culture is a static framed composition,
 * Create is a deterministic parametric pattern seeded by the date,
 * and Stephen Curry is an unbranded basketball-toned analog: all
 * three are visual-only, with no feed, generative service, branding
 * or likeness. No stock assets, fonts or code are used.
 */
object WatchFaceExtraRenderer {

    fun draw(r: WatchFaceRenderer, spec: WatchFaceSpec, canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX(); val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val accent = spec.accent
        when (spec.style) {
            WatchFaceStyle.ANALOG_ARCS -> { arcs(r, canvas, cx, cy, radius, time, accent); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.ANALOG_BOLD -> { numerals(r, canvas, cx, cy, radius, all = true, size = 0.22f, color = Color.WHITE); hands(r, canvas, cx, cy, radius, time, accent, thick = true) }
            WatchFaceStyle.PILOT_BOLD -> { ticks(r, canvas, cx, cy, radius, Color.WHITE); numerals(r, canvas, cx, cy, radius, all = false, size = 0.26f, color = Color.WHITE); triangle(r, canvas, cx, cy, radius, accent); hands(r, canvas, cx, cy, radius, time, accent, thick = true) }
            WatchFaceStyle.ADVENTURE -> { ticks(r, canvas, cx, cy, radius, accent); cardinals(r, canvas, cx, cy, radius); hands(r, canvas, cx, cy, radius, time, accent, thick = true) }
            WatchFaceStyle.FIELD -> { numerals(r, canvas, cx, cy, radius, all = true, size = 0.13f, color = Color.WHITE); inner24(r, canvas, cx, cy, radius); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.EXPEDITION -> { ticks(r, canvas, cx, cy, radius, Color.WHITE); cardinals(r, canvas, cx, cy, radius); r.drawCenteredText(canvas, WatchFaceGeometry.dateLine(time), cx, cy + radius * 0.45f, r.textPaint(accent, radius * 0.12f, true)); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.PACIFIC -> { waves(r, canvas, cx, cy, radius, accent); ticks(r, canvas, cx, cy, radius, Color.WHITE); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.CHRONOGRAPH -> { ticks(r, canvas, cx, cy, radius, Color.WHITE); subdial(r, canvas, cx, cy - radius * 0.42f, radius * 0.20f, WatchFaceGeometry.secondAngleDegrees(time), accent); subdial(r, canvas, cx - radius * 0.42f, cy + radius * 0.18f, radius * 0.20f, WatchFaceGeometry.minuteAngleDegrees(time), Color.WHITE); subdial(r, canvas, cx + radius * 0.42f, cy + radius * 0.18f, radius * 0.20f, WatchFaceGeometry.hourAngleDegrees(time), Color.WHITE); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.VISTA -> { vista(r, canvas, cx, cy, radius); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.LARGE_SCALE -> { numerals(r, canvas, cx, cy, radius, all = false, size = 0.42f, color = Color.WHITE); hands(r, canvas, cx, cy, radius, time, accent, thick = true) }
            WatchFaceStyle.BOLD_UTILITY -> digitalStack(r, canvas, cx, cy, radius, time, accent, utility = true)
            WatchFaceStyle.REVEAL -> { revealArc(r, canvas, cx, cy, radius, time, accent); r.drawCenteredText(canvas, WatchFaceGeometry.digitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.44f, true)) }
            WatchFaceStyle.PRIME -> { r.drawCenteredText(canvas, "IT IS", cx, cy - radius * 0.30f, r.textPaint(Color.GRAY, radius * 0.16f, true)); wrapText(r, canvas, WatchFaceGeometry.wordTime(time), cx, cy + radius * 0.05f, radius * 0.30f, accent) }
            WatchFaceStyle.CORSA -> { speedArc(r, canvas, cx, cy, radius, time, accent); r.drawCenteredText(canvas, WatchFaceGeometry.digitalTime(time), cx, cy + radius * 0.10f, r.textPaint(Color.WHITE, radius * 0.38f, true)); r.drawCenteredText(canvas, WatchFaceGeometry.dateLine(time), cx, cy + radius * 0.42f, r.textPaint(Color.LTGRAY, radius * 0.12f, false)) }
            WatchFaceStyle.ROTATION -> { rotatingNumerals(r, canvas, cx, cy, radius, time, accent); r.drawCenteredText(canvas, WatchFaceGeometry.digitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.32f, true)) }
            WatchFaceStyle.CREATE_FACE -> { createPattern(r, canvas, cx, cy, radius, time); r.drawCenteredText(canvas, WatchFaceGeometry.digitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.36f, true)) }
            WatchFaceStyle.ACTIVE -> { ticks(r, canvas, cx, cy, radius, accent); arc(r, canvas, cx, cy, radius * 0.88f, WatchFaceGeometry.minuteFraction(time), accent, radius * 0.05f); hands(r, canvas, cx, cy, radius, time, accent); r.drawCenteredText(canvas, "%02d".format(time.second), cx, cy + radius * 0.48f, r.textPaint(accent, radius * 0.14f, true)) }
            WatchFaceStyle.BEDTIME -> { moon(r, canvas, cx, cy - radius * 0.45f, radius * 0.14f); ticks(r, canvas, cx, cy, radius, Color.DKGRAY); hands(r, canvas, cx, cy, radius, time, 0xFF8E9AAF.toInt()) }
            WatchFaceStyle.DOWNTIME -> { for (h in listOf(0, 3, 6, 9)) { val a = Math.toRadians((h * 30 - 90).toDouble()); canvas.drawCircle(cx + (cos(a) * radius * 0.82f).toFloat(), cy + (sin(a) * radius * 0.82f).toFloat(), radius * 0.03f, r.paint(Color.GRAY, Paint.Style.FILL)) }; hands(r, canvas, cx, cy, radius, time, Color.LTGRAY) }
            WatchFaceStyle.SCHOOL -> { schoolRing(r, canvas, cx, cy, radius, time); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.TRACK -> { trackOval(r, canvas, cx, cy, radius, accent); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.TIME_IN_TIME -> { ticks(r, canvas, cx, cy, radius, Color.WHITE); hands(r, canvas, cx, cy, radius * 0.92f, time, accent); subdial(r, canvas, cx, cy + radius * 0.38f, radius * 0.26f, WatchFaceGeometry.minuteAngleDegrees(time), accent) }
            WatchFaceStyle.ABSTRACT -> { blobs(r, canvas, cx, cy, radius, time); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.ARTS_CULTURE -> { gallery(r, canvas, cx, cy, radius, accent); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.COLORFORM -> { rainbow(r, canvas, cx, cy, radius); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.SHAPES -> { shapes(r, canvas, cx, cy, radius, time); hands(r, canvas, cx, cy, radius, time, accent) }
            WatchFaceStyle.INK -> { ink(r, canvas, cx, cy, radius, time, accent); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.WEAVE -> { weave(r, canvas, cx, cy, radius, accent); hands(r, canvas, cx, cy, radius, time, Color.WHITE) }
            WatchFaceStyle.CURRY -> { arc(r, canvas, cx, cy, radius * 0.90f, WatchFaceGeometry.dayFraction(time), accent, radius * 0.07f); ticks(r, canvas, cx, cy, radius, Color.WHITE); hands(r, canvas, cx, cy, radius, time, accent, thick = true) }
            else -> hands(r, canvas, cx, cy, radius, time, accent)
        }
    }

    private fun hands(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int, thick: Boolean = false) {
        val f = if (thick) 1.6f else 1f
        r.drawHand(c, cx, cy, WatchFaceGeometry.hourAngleDegrees(t), rad * 0.50f, rad * 0.045f * f, Color.WHITE)
        r.drawHand(c, cx, cy, WatchFaceGeometry.minuteAngleDegrees(t), rad * 0.78f, rad * 0.032f * f, Color.WHITE)
        r.drawHand(c, cx, cy, WatchFaceGeometry.secondAngleDegrees(t), rad * 0.86f, rad * 0.010f, accent)
        c.drawCircle(cx, cy, rad * 0.035f, r.paint(accent, Paint.Style.FILL))
    }
    private fun ticks(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) {
        for (m in 0 until 60) { val major = m % 5 == 0; val a = Math.toRadians((m * 6 - 90).toDouble()); val o = rad * 0.96f; val i = rad * if (major) 0.84f else 0.90f; c.drawLine(cx + (cos(a) * i).toFloat(), cy + (sin(a) * i).toFloat(), cx + (cos(a) * o).toFloat(), cy + (sin(a) * o).toFloat(), r.paint(color, Paint.Style.STROKE).apply { strokeWidth = rad * if (major) 0.012f else 0.006f }) }
    }
    private fun numerals(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, all: Boolean, size: Float, color: Int) {
        val hours = if (all) (1..12).toList() else listOf(12, 3, 6, 9)
        for (h in hours) { val a = Math.toRadians(((h % 12) * 30 - 90).toDouble()); val d = rad * 0.64f; r.drawCenteredText(c, h.toString(), cx + (cos(a) * d).toFloat(), cy + (sin(a) * d).toFloat(), r.textPaint(color, rad * size, true)) }
    }
    private fun cardinals(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        listOf("N" to 0, "E" to 3, "S" to 6, "W" to 9).forEach { (label, h) -> val a = Math.toRadians((h * 30 - 90).toDouble()); r.drawCenteredText(c, label, cx + (cos(a) * rad * 0.66f).toFloat(), cy + (sin(a) * rad * 0.66f).toFloat(), r.textPaint(Color.WHITE, rad * 0.14f, true)) }
    }
    private fun triangle(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) {
        c.drawPath(Path().apply { moveTo(cx, cy - rad * 0.86f); lineTo(cx - rad * 0.06f, cy - rad * 0.74f); lineTo(cx + rad * 0.06f, cy - rad * 0.74f); close() }, r.paint(color, Paint.Style.FILL))
    }
    private fun arc(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, fraction: Float, color: Int, width: Float) {
        val o = RectF(cx - rad, cy - rad, cx + rad, cy + rad); c.drawArc(o, -90f, 360f, false, r.paint(Color.DKGRAY, Paint.Style.STROKE).apply { strokeWidth = width }); c.drawArc(o, -90f, WatchFaceGeometry.arcSweepDegrees(fraction), false, r.paint(color, Paint.Style.STROKE).apply { strokeWidth = width; strokeCap = Paint.Cap.ROUND })
    }
    private fun arcs(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) { arc(r, c, cx, cy, rad * 0.92f, WatchFaceGeometry.halfDayFraction(t), Color.WHITE, rad * 0.05f); arc(r, c, cx, cy, rad * 0.78f, WatchFaceGeometry.hourFraction(t), accent, rad * 0.05f) }
    private fun subdial(r: WatchFaceRenderer, c: Canvas, x: Float, y: Float, rad: Float, angle: Float, color: Int) { c.drawCircle(x, y, rad, r.paint(Color.DKGRAY, Paint.Style.STROKE).apply { strokeWidth = rad * 0.08f }); val a = Math.toRadians((angle - 90).toDouble()); c.drawLine(x, y, x + (cos(a) * rad * 0.8f).toFloat(), y + (sin(a) * rad * 0.8f).toFloat(), r.paint(color, Paint.Style.STROKE).apply { strokeWidth = rad * 0.10f; strokeCap = Paint.Cap.ROUND }) }
    private fun inner24(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) { for (h in listOf(13, 18, 23, 24)) { val a = Math.toRadians(((h % 12) * 30 - 90).toDouble()); r.drawCenteredText(c, h.toString(), cx + (cos(a) * rad * 0.38f).toFloat(), cy + (sin(a) * rad * 0.38f).toFloat(), r.textPaint(Color.GRAY, rad * 0.09f, false)) } }
    private fun waves(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) { for (i in 0..2) { val y = cy + rad * (0.35f + i * 0.14f); c.drawArc(RectF(cx - rad * 0.7f, y - rad * 0.18f, cx + rad * 0.7f, y + rad * 0.18f), 0f, 180f, false, r.paint(color, Paint.Style.STROKE).apply { strokeWidth = rad * 0.02f }) } }
    private fun vista(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) { c.drawArc(RectF(cx - rad * 0.9f, cy - rad * 0.2f, cx + rad * 0.9f, cy + rad * 0.9f), 180f, 180f, false, r.paint(0xFFF6AEA9.toInt(), Paint.Style.FILL)); c.drawCircle(cx - rad * 0.4f, cy - rad * 0.35f, rad * 0.12f, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL)) }
    private fun digitalStack(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int, utility: Boolean) { r.drawCenteredText(c, WatchFaceGeometry.digitalTime(t), cx, cy - rad * 0.35f, r.textPaint(Color.WHITE, rad * 0.46f, true)); r.drawCenteredText(c, WatchFaceGeometry.dateLine(t), cx, cy + rad * 0.12f, r.textPaint(accent, rad * 0.16f, true)); r.drawCenteredText(c, ":%02d".format(t.second), cx, cy + rad * 0.38f, r.textPaint(Color.LTGRAY, rad * 0.14f, false)) }
    private fun revealArc(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) = arc(r, c, cx, cy, rad * 0.92f, WatchFaceGeometry.minuteFraction(t), accent, rad * 0.09f)
    private fun wrapText(r: WatchFaceRenderer, c: Canvas, text: String, cx: Float, y: Float, size: Float, color: Int) { text.split(" ").forEachIndexed { i, w -> r.drawCenteredText(c, w, cx, y + i * size * 1.1f, r.textPaint(color, size, true)) } }
    private fun speedArc(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) { val o = RectF(cx - rad * 0.88f, cy - rad * 0.88f, cx + rad * 0.88f, cy + rad * 0.88f); c.drawArc(o, 135f, 270f, false, r.paint(Color.DKGRAY, Paint.Style.STROKE).apply { strokeWidth = rad * 0.07f }); c.drawArc(o, 135f, 270f * WatchFaceGeometry.hourFraction(t), false, r.paint(accent, Paint.Style.STROKE).apply { strokeWidth = rad * 0.07f; strokeCap = Paint.Cap.ROUND }) }
    private fun rotatingNumerals(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) { val offset = WatchFaceGeometry.minuteAngleDegrees(t); for (h in 1..12) { val a = Math.toRadians(((h % 12) * 30 - 90 + offset).toDouble()); r.drawCenteredText(c, h.toString(), cx + (cos(a) * rad * 0.78f).toFloat(), cy + (sin(a) * rad * 0.78f).toFloat(), r.textPaint(if (h == t.hour % 12) accent else Color.GRAY, rad * 0.11f, true)) } }
    private fun createPattern(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) { val seed = t.dayOfYear; val colors = listOf(0xFFF28B82.toInt(), 0xFFFDE293.toInt(), 0xFFA8DAB5.toInt(), 0xFFAECBFA.toInt()); for (i in 0 until 8) { val a = Math.toRadians((i * 45 + seed % 30).toDouble()); c.drawCircle(cx + (cos(a) * rad * 0.62f).toFloat(), cy + (sin(a) * rad * 0.62f).toFloat(), rad * (0.06f + (seed + i) % 3 * 0.03f), r.paint(colors[i % 4], Paint.Style.FILL)) } }
    private fun moon(r: WatchFaceRenderer, c: Canvas, x: Float, y: Float, rad: Float) { c.drawCircle(x, y, rad, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL)); c.drawCircle(x + rad * 0.4f, y - rad * 0.2f, rad * 0.85f, r.paint(Color.BLACK, Paint.Style.FILL)) }
    private fun schoolRing(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) { val colors = listOf(0xFFF28B82.toInt(), 0xFFF9AB78.toInt(), 0xFFFDE293.toInt(), 0xFFA8DAB5.toInt(), 0xFFAECBFA.toInt(), 0xFFD7AEFB.toInt()); for (i in 0 until 6) { val o = RectF(cx - rad * 0.88f, cy - rad * 0.88f, cx + rad * 0.88f, cy + rad * 0.88f); c.drawArc(o, -90f + i * 60f, 52f, false, r.paint(colors[i], Paint.Style.STROKE).apply { strokeWidth = rad * 0.06f; strokeCap = Paint.Cap.ROUND }) } }
    private fun trackOval(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) { c.drawOval(RectF(cx - rad * 0.92f, cy - rad * 0.62f, cx + rad * 0.92f, cy + rad * 0.62f), r.paint(Color.DKGRAY, Paint.Style.STROKE).apply { strokeWidth = rad * 0.05f }); c.drawOval(RectF(cx - rad * 0.74f, cy - rad * 0.44f, cx + rad * 0.74f, cy + rad * 0.44f), r.paint(accent, Paint.Style.STROKE).apply { strokeWidth = rad * 0.02f }) }
    private fun blobs(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) { val colors = listOf(0xFFD7AEFB.toInt(), 0xFF78D9EC.toInt(), 0xFFF9AB78.toInt()); for (i in 0 until 3) { val a = Math.toRadians((i * 120 + t.second * 2).toDouble()); c.drawCircle(cx + (cos(a) * rad * 0.45f).toFloat(), cy + (sin(a) * rad * 0.45f).toFloat(), rad * 0.28f, r.paint(colors[i], Paint.Style.FILL).apply { alpha = 120 }) } }
    private fun gallery(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) { c.drawRect(cx - rad * 0.55f, cy - rad * 0.62f, cx + rad * 0.55f, cy - rad * 0.05f, r.paint(accent, Paint.Style.STROKE).apply { strokeWidth = rad * 0.03f }); c.drawCircle(cx, cy - rad * 0.33f, rad * 0.14f, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL)); c.drawRect(cx - rad * 0.4f, cy - rad * 0.45f, cx + rad * 0.4f, cy - rad * 0.18f, r.paint(0xFFA8DAB5.toInt(), Paint.Style.FILL).apply { alpha = 100 }) }
    private fun rainbow(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) { val colors = listOf(0xFFF28B82.toInt(), 0xFFF9AB78.toInt(), 0xFFFDE293.toInt(), 0xFFA8DAB5.toInt(), 0xFFAECBFA.toInt(), 0xFFD7AEFB.toInt()); colors.forEachIndexed { i, col -> arc(r, c, cx, cy, rad * (0.92f - i * 0.07f), 1f, col, rad * 0.045f) } }
    private fun shapes(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) { for (h in 0 until 12) { val a = Math.toRadians((h * 30 - 90).toDouble()); val x = cx + (cos(a) * rad * 0.82f).toFloat(); val y = cy + (sin(a) * rad * 0.82f).toFloat(); when (h % 3) { 0 -> c.drawCircle(x, y, rad * 0.04f, r.paint(Color.WHITE, Paint.Style.FILL)); 1 -> c.drawRect(x - rad * 0.04f, y - rad * 0.04f, x + rad * 0.04f, y + rad * 0.04f, r.paint(0xFFA8DAB5.toInt(), Paint.Style.FILL)); else -> c.drawPath(Path().apply { moveTo(x, y - rad * 0.05f); lineTo(x - rad * 0.05f, y + rad * 0.04f); lineTo(x + rad * 0.05f, y + rad * 0.04f); close() }, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL)) } } }
    private fun ink(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) { for (i in 0 until 5) { val a = Math.toRadians((i * 72 + t.second * 3).toDouble()); val d = rad * (0.25f + i * 0.08f); c.drawCircle(cx + (cos(a) * d).toFloat(), cy + (sin(a) * d).toFloat(), rad * (0.10f + (t.second % 5) * 0.01f), r.paint(accent, Paint.Style.FILL).apply { alpha = 70 + i * 20 }) } }
    private fun weave(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) { for (i in -3..3) { c.drawLine(cx + i * rad * 0.22f, cy - rad * 0.9f, cx + i * rad * 0.22f, cy + rad * 0.9f, r.paint(if (i % 2 == 0) accent else Color.DKGRAY, Paint.Style.STROKE).apply { strokeWidth = rad * 0.03f; alpha = 90 }); c.drawLine(cx - rad * 0.9f, cy + i * rad * 0.22f, cx + rad * 0.9f, cy + i * rad * 0.22f, r.paint(Color.GRAY, Paint.Style.STROKE).apply { strokeWidth = rad * 0.02f; alpha = 70 }) } }
}
