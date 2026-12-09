package com.vayunmathur.watch.wear.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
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

    private val ALL_HOURS = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    private val CARDINAL_HOURS = intArrayOf(12, 3, 6, 9)
    private val CARDINAL_LABELS = arrayOf("N", "E", "S", "W")
    private val CARDINAL_POSITIONS = intArrayOf(0, 3, 6, 9)
    private val INNER_24_HOURS = intArrayOf(13, 18, 23, 24)
    private val CREATE_COLORS = intArrayOf(
        0xFFF28B82.toInt(),
        0xFFFDE293.toInt(),
        0xFFA8DAB5.toInt(),
        0xFFAECBFA.toInt(),
    )
    private val SPECTRUM_COLORS = intArrayOf(
        0xFFF28B82.toInt(),
        0xFFF9AB78.toInt(),
        0xFFFDE293.toInt(),
        0xFFA8DAB5.toInt(),
        0xFFAECBFA.toInt(),
        0xFFD7AEFB.toInt(),
    )
    private val BLOB_COLORS = intArrayOf(
        0xFFD7AEFB.toInt(),
        0xFF78D9EC.toInt(),
        0xFFF9AB78.toInt(),
    )

    fun draw(r: WatchFaceRenderer, spec: WatchFaceSpec, canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val accent = spec.accent
        when (spec.style) {
            WatchFaceStyle.ANALOG_ARCS -> {
                arcs(r, canvas, cx, cy, radius, time, accent)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.ANALOG_BOLD -> {
                numerals(r, canvas, cx, cy, radius, all = true, size = 0.22f, color = Color.WHITE)
                hands(r, canvas, cx, cy, radius, time, accent, thick = true)
            }
            WatchFaceStyle.PILOT_BOLD -> {
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                numerals(r, canvas, cx, cy, radius, all = false, size = 0.26f, color = Color.WHITE)
                triangle(r, canvas, cx, cy, radius, accent)
                hands(r, canvas, cx, cy, radius, time, accent, thick = true)
            }
            WatchFaceStyle.ADVENTURE -> {
                ticks(r, canvas, cx, cy, radius, accent)
                cardinals(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, accent, thick = true)
            }
            WatchFaceStyle.FIELD -> {
                numerals(r, canvas, cx, cy, radius, all = true, size = 0.13f, color = Color.WHITE)
                inner24(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.EXPEDITION -> {
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                cardinals(r, canvas, cx, cy, radius)
                r.drawCenteredText(
                    canvas,
                    WatchFaceGeometry.dateLine(time),
                    cx,
                    cy + radius * 0.45f,
                    r.textPaint(accent, radius * 0.12f, true),
                )
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.PACIFIC -> {
                waves(r, canvas, cx, cy, radius, accent)
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.CHRONOGRAPH -> {
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                if (!r.isAmbient) {
                    subdial(r, canvas, cx, cy - radius * 0.42f, radius * 0.20f, WatchFaceGeometry.secondAngleDegrees(time), accent)
                }
                subdial(r, canvas, cx - radius * 0.42f, cy + radius * 0.18f, radius * 0.20f, WatchFaceGeometry.minuteAngleDegrees(time), Color.WHITE)
                subdial(r, canvas, cx + radius * 0.42f, cy + radius * 0.18f, radius * 0.20f, WatchFaceGeometry.hourAngleDegrees(time), Color.WHITE)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.VISTA -> {
                vista(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.LARGE_SCALE -> {
                numerals(r, canvas, cx, cy, radius, all = false, size = 0.42f, color = Color.WHITE)
                hands(r, canvas, cx, cy, radius, time, accent, thick = true)
            }
            WatchFaceStyle.BOLD_UTILITY -> digitalStack(r, canvas, cx, cy, radius, time, accent)
            WatchFaceStyle.REVEAL -> {
                if (!r.isAmbient) {
                    revealArc(r, canvas, cx, cy, radius, time, accent)
                }
                r.drawCenteredText(canvas, r.formatDigitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.44f, true))
            }
            WatchFaceStyle.PRIME -> {
                r.drawCenteredText(canvas, "IT IS", cx, cy - radius * 0.30f, r.textPaint(Color.GRAY, radius * 0.16f, true))
                wrapText(r, canvas, WatchFaceGeometry.wordTime(time), cx, cy + radius * 0.05f, radius * 0.30f, accent)
            }
            WatchFaceStyle.CORSA -> {
                speedArc(r, canvas, cx, cy, radius, time, accent)
                r.drawCenteredText(canvas, r.formatDigitalTime(time), cx, cy + radius * 0.10f, r.textPaint(Color.WHITE, radius * 0.38f, true))
                r.drawCenteredText(canvas, WatchFaceGeometry.dateLine(time), cx, cy + radius * 0.42f, r.textPaint(Color.LTGRAY, radius * 0.12f, false))
            }
            WatchFaceStyle.ROTATION -> {
                rotatingNumerals(r, canvas, cx, cy, radius, time, accent)
                r.drawCenteredText(canvas, r.formatDigitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.32f, true))
            }
            WatchFaceStyle.CREATE_FACE -> {
                createPattern(r, canvas, cx, cy, radius, time)
                r.drawCenteredText(canvas, r.formatDigitalTime(time), cx, cy, r.textPaint(Color.WHITE, radius * 0.36f, true))
            }
            WatchFaceStyle.ACTIVE -> {
                ticks(r, canvas, cx, cy, radius, accent)
                if (!r.isAmbient) {
                    arc(r, canvas, cx, cy, radius * 0.88f, WatchFaceGeometry.minuteFraction(time), accent, radius * 0.05f)
                }
                hands(r, canvas, cx, cy, radius, time, accent)
                if (!r.isAmbient) {
                    r.drawCenteredText(canvas, "%02d".format(time.second), cx, cy + radius * 0.48f, r.textPaint(accent, radius * 0.14f, true))
                }
            }
            WatchFaceStyle.BEDTIME -> {
                moon(r, canvas, cx, cy - radius * 0.45f, radius * 0.14f)
                ticks(r, canvas, cx, cy, radius, Color.DKGRAY)
                hands(r, canvas, cx, cy, radius, time, 0xFF8E9AAF.toInt())
            }
            WatchFaceStyle.DOWNTIME -> {
                val dotPaint = r.paint(Color.GRAY, Paint.Style.FILL)
                for (h in CARDINAL_POSITIONS) {
                    val a = Math.toRadians((h * 30 - 90).toDouble())
                    canvas.drawCircle(
                        cx + (cos(a) * radius * 0.82f).toFloat(),
                        cy + (sin(a) * radius * 0.82f).toFloat(),
                        radius * 0.03f,
                        dotPaint,
                    )
                }
                hands(r, canvas, cx, cy, radius, time, Color.LTGRAY)
            }
            WatchFaceStyle.SCHOOL -> {
                schoolRing(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.TRACK -> {
                trackOval(r, canvas, cx, cy, radius, accent)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.TIME_IN_TIME -> {
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                hands(r, canvas, cx, cy, radius * 0.92f, time, accent)
                subdial(r, canvas, cx, cy + radius * 0.38f, radius * 0.26f, WatchFaceGeometry.minuteAngleDegrees(time), accent)
            }
            WatchFaceStyle.ABSTRACT -> {
                if (!r.isAmbient) {
                    blobs(r, canvas, cx, cy, radius, time)
                }
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.ARTS_CULTURE -> {
                gallery(r, canvas, cx, cy, radius, accent)
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.COLORFORM -> {
                rainbow(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.SHAPES -> {
                shapes(r, canvas, cx, cy, radius)
                hands(r, canvas, cx, cy, radius, time, accent)
            }
            WatchFaceStyle.INK -> {
                if (!r.isAmbient) {
                    ink(r, canvas, cx, cy, radius, time, accent)
                }
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.WEAVE -> {
                weave(r, canvas, cx, cy, radius, accent)
                hands(r, canvas, cx, cy, radius, time, Color.WHITE)
            }
            WatchFaceStyle.CURRY -> {
                arc(r, canvas, cx, cy, radius * 0.90f, WatchFaceGeometry.dayFraction(time), accent, radius * 0.07f)
                ticks(r, canvas, cx, cy, radius, Color.WHITE)
                hands(r, canvas, cx, cy, radius, time, accent, thick = true)
            }
            else -> hands(r, canvas, cx, cy, radius, time, accent)
        }
    }

    private fun hands(
        r: WatchFaceRenderer,
        c: Canvas,
        cx: Float,
        cy: Float,
        rad: Float,
        t: ZonedDateTime,
        accent: Int,
        thick: Boolean = false,
    ) {
        val f = if (thick) 1.6f else 1f
        r.drawHand(c, cx, cy, WatchFaceGeometry.hourAngleDegrees(t), rad * 0.50f, rad * 0.045f * f, Color.WHITE)
        r.drawHand(c, cx, cy, WatchFaceGeometry.minuteAngleDegrees(t), rad * 0.78f, rad * 0.032f * f, Color.WHITE)
        if (!r.isAmbient) {
            r.drawHand(c, cx, cy, WatchFaceGeometry.secondAngleDegrees(t), rad * 0.86f, rad * 0.010f, accent)
        }
        c.drawCircle(cx, cy, rad * 0.035f, r.paint(accent, Paint.Style.FILL))
    }

    private fun ticks(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) {
        val majorWidth = rad * 0.012f
        val minorWidth = rad * 0.006f
        val paint = r.paint(color, Paint.Style.STROKE, strokeWidth = majorWidth)
        for (m in 0 until 60) {
            val major = m % 5 == 0
            val a = Math.toRadians((m * 6 - 90).toDouble())
            val o = rad * 0.96f
            val i = rad * if (major) 0.84f else 0.90f
            paint.strokeWidth = if (major) majorWidth else minorWidth
            c.drawLine(
                cx + (cos(a) * i).toFloat(), cy + (sin(a) * i).toFloat(),
                cx + (cos(a) * o).toFloat(), cy + (sin(a) * o).toFloat(),
                paint,
            )
        }
    }

    private fun numerals(
        r: WatchFaceRenderer,
        c: Canvas,
        cx: Float,
        cy: Float,
        rad: Float,
        all: Boolean,
        size: Float,
        color: Int,
    ) {
        val hours = if (all) ALL_HOURS else CARDINAL_HOURS
        val paint = r.textPaint(color, rad * size, true)
        for (h in hours) {
            val a = Math.toRadians(((h % 12) * 30 - 90).toDouble())
            val d = rad * 0.64f
            r.drawCenteredText(c, h.toString(), cx + (cos(a) * d).toFloat(), cy + (sin(a) * d).toFloat(), paint)
        }
    }

    private fun cardinals(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        val paint = r.textPaint(Color.WHITE, rad * 0.14f, true)
        for (i in CARDINAL_LABELS.indices) {
            val a = Math.toRadians((CARDINAL_POSITIONS[i] * 30 - 90).toDouble())
            r.drawCenteredText(
                c,
                CARDINAL_LABELS[i],
                cx + (cos(a) * rad * 0.66f).toFloat(),
                cy + (sin(a) * rad * 0.66f).toFloat(),
                paint,
            )
        }
    }

    private fun triangle(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) {
        r.reusablePath.reset()
        r.reusablePath.moveTo(cx, cy - rad * 0.86f)
        r.reusablePath.lineTo(cx - rad * 0.06f, cy - rad * 0.74f)
        r.reusablePath.lineTo(cx + rad * 0.06f, cy - rad * 0.74f)
        r.reusablePath.close()
        c.drawPath(r.reusablePath, r.paint(color, Paint.Style.FILL))
    }

    private fun arc(
        r: WatchFaceRenderer,
        c: Canvas,
        cx: Float,
        cy: Float,
        rad: Float,
        fraction: Float,
        color: Int,
        width: Float,
    ) {
        r.reusableRectF.set(cx - rad, cy - rad, cx + rad, cy + rad)
        c.drawArc(r.reusableRectF, -90f, 360f, false, r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = width))
        c.drawArc(
            r.reusableRectF,
            -90f,
            WatchFaceGeometry.arcSweepDegrees(fraction),
            false,
            r.paint(color, Paint.Style.STROKE, strokeWidth = width, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun arcs(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) {
        arc(r, c, cx, cy, rad * 0.92f, WatchFaceGeometry.halfDayFraction(t), Color.WHITE, rad * 0.05f)
        arc(r, c, cx, cy, rad * 0.78f, WatchFaceGeometry.hourFraction(t), accent, rad * 0.05f)
    }

    private fun subdial(r: WatchFaceRenderer, c: Canvas, x: Float, y: Float, rad: Float, angle: Float, color: Int) {
        c.drawCircle(x, y, rad, r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = rad * 0.08f))
        val a = Math.toRadians((angle - 90).toDouble())
        c.drawLine(
            x, y,
            x + (cos(a) * rad * 0.8f).toFloat(), y + (sin(a) * rad * 0.8f).toFloat(),
            r.paint(color, Paint.Style.STROKE, strokeWidth = rad * 0.10f, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun inner24(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        val paint = r.textPaint(Color.GRAY, rad * 0.09f, false)
        for (h in INNER_24_HOURS) {
            val a = Math.toRadians(((h % 12) * 30 - 90).toDouble())
            r.drawCenteredText(
                c, h.toString(), cx + (cos(a) * rad * 0.38f).toFloat(), cy + (sin(a) * rad * 0.38f).toFloat(), paint,
            )
        }
    }

    private fun waves(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, color: Int) {
        val paint = r.paint(color, Paint.Style.STROKE, strokeWidth = rad * 0.02f)
        for (i in 0..2) {
            val y = cy + rad * (0.35f + i * 0.14f)
            r.reusableRectF.set(cx - rad * 0.7f, y - rad * 0.18f, cx + rad * 0.7f, y + rad * 0.18f)
            c.drawArc(r.reusableRectF, 0f, 180f, false, paint)
        }
    }

    private fun vista(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        r.reusableRectF.set(cx - rad * 0.9f, cy - rad * 0.2f, cx + rad * 0.9f, cy + rad * 0.9f)
        c.drawArc(r.reusableRectF, 180f, 180f, false, r.paint(0xFFF6AEA9.toInt(), Paint.Style.FILL))
        c.drawCircle(cx - rad * 0.4f, cy - rad * 0.35f, rad * 0.12f, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL))
    }

    private fun digitalStack(
        r: WatchFaceRenderer,
        c: Canvas,
        cx: Float,
        cy: Float,
        rad: Float,
        t: ZonedDateTime,
        accent: Int,
    ) {
        r.drawCenteredText(c, r.formatDigitalTime(t), cx, cy - rad * 0.35f, r.textPaint(Color.WHITE, rad * 0.46f, true))
        r.drawCenteredText(c, WatchFaceGeometry.dateLine(t), cx, cy + rad * 0.12f, r.textPaint(accent, rad * 0.16f, true))
        if (!r.isAmbient) {
            r.drawCenteredText(c, ":%02d".format(t.second), cx, cy + rad * 0.38f, r.textPaint(Color.LTGRAY, rad * 0.14f, false))
        }
    }

    private fun revealArc(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) =
        arc(r, c, cx, cy, rad * 0.92f, WatchFaceGeometry.minuteFraction(t), accent, rad * 0.09f)

    private fun wrapText(r: WatchFaceRenderer, c: Canvas, text: String, cx: Float, y: Float, size: Float, color: Int) {
        val paint = r.textPaint(color, size, true)
        text.split(" ").forEachIndexed { i, w ->
            r.drawCenteredText(c, w, cx, y + i * size * 1.1f, paint)
        }
    }

    private fun speedArc(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) {
        r.reusableRectF.set(cx - rad * 0.88f, cy - rad * 0.88f, cx + rad * 0.88f, cy + rad * 0.88f)
        c.drawArc(r.reusableRectF, 135f, 270f, false, r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = rad * 0.07f))
        c.drawArc(
            r.reusableRectF,
            135f,
            270f * WatchFaceGeometry.hourFraction(t),
            false,
            r.paint(accent, Paint.Style.STROKE, strokeWidth = rad * 0.07f, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun rotatingNumerals(
        r: WatchFaceRenderer,
        c: Canvas,
        cx: Float,
        cy: Float,
        rad: Float,
        t: ZonedDateTime,
        accent: Int,
    ) {
        val offset = WatchFaceGeometry.minuteAngleDegrees(t)
        val currentHour12 = t.hour % 12
        for (h in 1..12) {
            val a = Math.toRadians(((h % 12) * 30 - 90 + offset).toDouble())
            r.drawCenteredText(
                c,
                h.toString(),
                cx + (cos(a) * rad * 0.78f).toFloat(),
                cy + (sin(a) * rad * 0.78f).toFloat(),
                r.textPaint(if (h % 12 == currentHour12) accent else Color.GRAY, rad * 0.11f, true),
            )
        }
    }

    private fun createPattern(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) {
        val seed = t.dayOfYear
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45 + seed % 30).toDouble())
            c.drawCircle(
                cx + (cos(a) * rad * 0.62f).toFloat(),
                cy + (sin(a) * rad * 0.62f).toFloat(),
                rad * (0.06f + (seed + i) % 3 * 0.03f),
                r.paint(CREATE_COLORS[i % CREATE_COLORS.size], Paint.Style.FILL),
            )
        }
    }

    private fun moon(r: WatchFaceRenderer, c: Canvas, x: Float, y: Float, rad: Float) {
        if (r.isAmbient && r.hasBurnInProtection) {
            r.reusableRectF.set(x - rad, y - rad, x + rad, y + rad)
            c.drawArc(r.reusableRectF, 60f, 240f, false, r.paint(0xFFFDE293.toInt(), Paint.Style.STROKE, strokeWidth = 2f))
        } else {
            c.drawCircle(x, y, rad, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL))
            c.drawCircle(x + rad * 0.4f, y - rad * 0.2f, rad * 0.85f, r.paint(Color.BLACK, Paint.Style.FILL))
        }
    }

    private fun schoolRing(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        r.reusableRectF.set(cx - rad * 0.88f, cy - rad * 0.88f, cx + rad * 0.88f, cy + rad * 0.88f)
        for (i in SPECTRUM_COLORS.indices) {
            c.drawArc(
                r.reusableRectF,
                -90f + i * 60f,
                52f,
                false,
                r.paint(SPECTRUM_COLORS[i], Paint.Style.STROKE, strokeWidth = rad * 0.06f, strokeCap = Paint.Cap.ROUND),
            )
        }
    }

    private fun trackOval(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) {
        r.reusableRectF.set(cx - rad * 0.92f, cy - rad * 0.62f, cx + rad * 0.92f, cy + rad * 0.62f)
        c.drawOval(r.reusableRectF, r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = rad * 0.05f))
        r.reusableRectF.set(cx - rad * 0.74f, cy - rad * 0.44f, cx + rad * 0.74f, cy + rad * 0.44f)
        c.drawOval(r.reusableRectF, r.paint(accent, Paint.Style.STROKE, strokeWidth = rad * 0.02f))
    }

    private fun blobs(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime) {
        for (i in BLOB_COLORS.indices) {
            val a = Math.toRadians((i * 120 + t.second * 2).toDouble())
            c.drawCircle(
                cx + (cos(a) * rad * 0.45f).toFloat(),
                cy + (sin(a) * rad * 0.45f).toFloat(),
                rad * 0.28f,
                r.paint(BLOB_COLORS[i], Paint.Style.FILL, alpha = 120),
            )
        }
    }

    private fun gallery(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) {
        c.drawRect(
            cx - rad * 0.55f, cy - rad * 0.62f, cx + rad * 0.55f, cy - rad * 0.05f,
            r.paint(accent, Paint.Style.STROKE, strokeWidth = rad * 0.03f),
        )
        c.drawCircle(cx, cy - rad * 0.33f, rad * 0.14f, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL))
        c.drawRect(
            cx - rad * 0.4f, cy - rad * 0.45f, cx + rad * 0.4f, cy - rad * 0.18f,
            r.paint(0xFFA8DAB5.toInt(), Paint.Style.FILL, alpha = 100),
        )
    }

    private fun rainbow(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        for (i in SPECTRUM_COLORS.indices) {
            arc(r, c, cx, cy, rad * (0.92f - i * 0.07f), 1f, SPECTRUM_COLORS[i], rad * 0.045f)
        }
    }

    private fun shapes(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float) {
        for (h in 0 until 12) {
            val a = Math.toRadians((h * 30 - 90).toDouble())
            val x = cx + (cos(a) * rad * 0.82f).toFloat()
            val y = cy + (sin(a) * rad * 0.82f).toFloat()
            when (h % 3) {
                0 -> c.drawCircle(x, y, rad * 0.04f, r.paint(Color.WHITE, Paint.Style.FILL))
                1 -> c.drawRect(
                    x - rad * 0.04f, y - rad * 0.04f, x + rad * 0.04f, y + rad * 0.04f,
                    r.paint(0xFFA8DAB5.toInt(), Paint.Style.FILL),
                )
                else -> {
                    r.reusablePath.reset()
                    r.reusablePath.moveTo(x, y - rad * 0.05f)
                    r.reusablePath.lineTo(x - rad * 0.05f, y + rad * 0.04f)
                    r.reusablePath.lineTo(x + rad * 0.05f, y + rad * 0.04f)
                    r.reusablePath.close()
                    c.drawPath(r.reusablePath, r.paint(0xFFFDE293.toInt(), Paint.Style.FILL))
                }
            }
        }
    }

    private fun ink(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, t: ZonedDateTime, accent: Int) {
        for (i in 0 until 5) {
            val a = Math.toRadians((i * 72 + t.second * 3).toDouble())
            val d = rad * (0.25f + i * 0.08f)
            c.drawCircle(
                cx + (cos(a) * d).toFloat(),
                cy + (sin(a) * d).toFloat(),
                rad * (0.10f + (t.second % 5) * 0.01f),
                r.paint(accent, Paint.Style.FILL, alpha = 70 + i * 20),
            )
        }
    }

    private fun weave(r: WatchFaceRenderer, c: Canvas, cx: Float, cy: Float, rad: Float, accent: Int) {
        for (i in -3..3) {
            c.drawLine(
                cx + i * rad * 0.22f, cy - rad * 0.9f, cx + i * rad * 0.22f, cy + rad * 0.9f,
                r.paint(if (i % 2 == 0) accent else Color.DKGRAY, Paint.Style.STROKE, strokeWidth = rad * 0.03f, alpha = 90),
            )
            c.drawLine(
                cx - rad * 0.9f, cy + i * rad * 0.22f, cx + rad * 0.9f, cy + i * rad * 0.22f,
                r.paint(Color.GRAY, Paint.Style.STROKE, strokeWidth = rad * 0.02f, alpha = 70),
            )
        }
    }
}
