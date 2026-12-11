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

/** Shared per-frame canvas geometry passed across extra watch-face renderers. */
internal class WatchFaceDrawContext(
    val r: WatchFaceRenderer,
    val canvas: Canvas,
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val time: ZonedDateTime,
    val accent: Int,
)

/**
 * Original redraws for the analog and digital extra faces.
 *
 * Every face is drawn from the clock with Canvas primitives and system
 * typefaces; artistic and wellness families delegate to [WatchFaceArtRenderer].
 */
object WatchFaceExtraRenderer {
    internal const val MINUTES_PER_HOUR = 60
    internal const val MAJOR_TICK_STEP = 5
    internal const val HOURS_ON_DIAL = 12
    internal const val DEGREES_PER_MINUTE = 6
    internal const val DEGREES_PER_HOUR = 30
    internal const val DIAL_OFFSET_DEG = 90
    internal const val ARC_START_DEG = -90f
    internal const val FULL_CIRCLE_DEG = 360f
    internal const val HALF_CIRCLE_DEG = 180f

    internal const val COLOR_CORAL = 0xFFF6AEA9.toInt()
    internal const val COLOR_WARM_GOLD = 0xFFFDE293.toInt()
    internal const val COLOR_MINT = 0xFFA8DAB5.toInt()
    internal const val COLOR_BEDTIME_SLATE = 0xFF8E9AAF.toInt()

    private val ALL_HOURS = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    private val CARDINAL_HOURS = intArrayOf(12, 3, 6, 9)
    private val CARDINAL_LABELS = arrayOf("N", "E", "S", "W")
    internal val CARDINAL_POSITIONS = intArrayOf(0, 3, 6, 9)
    private val INNER_24_HOURS = intArrayOf(13, 18, 23, 24)
    private val CREATE_COLORS =
        intArrayOf(
            0xFFF28B82.toInt(),
            COLOR_WARM_GOLD,
            COLOR_MINT,
            0xFFAECBFA.toInt(),
        )

    fun draw(
        r: WatchFaceRenderer,
        spec: WatchFaceSpec,
        canvas: Canvas,
        bounds: Rect,
        time: ZonedDateTime,
    ) {
        val ctx =
            WatchFaceDrawContext(
                r = r,
                canvas = canvas,
                cx = bounds.exactCenterX(),
                cy = bounds.exactCenterY(),
                radius = min(bounds.width(), bounds.height()) / 2f,
                time = time,
                accent = spec.accent,
            )
        when {
            drawAnalogStyles(ctx, spec.style) -> Unit
            drawDigitalStyles(ctx, spec.style) -> Unit
            WatchFaceArtRenderer.draw(ctx, spec.style) -> Unit
            else -> hands(ctx)
        }
    }

    private fun drawAnalogStyles(
        ctx: WatchFaceDrawContext,
        style: WatchFaceStyle,
    ): Boolean {
        when (style) {
            WatchFaceStyle.ANALOG_ARCS -> {
                arcs(ctx)
                hands(ctx)
            }
            WatchFaceStyle.ANALOG_BOLD -> {
                val numeralSize = 0.22f
                numerals(ctx, all = true, size = numeralSize, color = Color.WHITE)
                hands(ctx, thick = true)
            }
            WatchFaceStyle.PILOT_BOLD -> {
                val numeralSize = 0.26f
                ticks(ctx, Color.WHITE)
                numerals(ctx, all = false, size = numeralSize, color = Color.WHITE)
                triangle(ctx)
                hands(ctx, thick = true)
            }
            WatchFaceStyle.ADVENTURE -> {
                ticks(ctx, ctx.accent)
                cardinals(ctx)
                hands(ctx, thick = true)
            }
            WatchFaceStyle.FIELD -> {
                val numeralSize = 0.13f
                numerals(ctx, all = true, size = numeralSize, color = Color.WHITE)
                inner24(ctx)
                hands(ctx)
            }
            WatchFaceStyle.EXPEDITION -> drawExpedition(ctx)
            WatchFaceStyle.PACIFIC -> {
                waves(ctx)
                ticks(ctx, Color.WHITE)
                hands(ctx)
            }
            WatchFaceStyle.CHRONOGRAPH -> drawChronograph(ctx)
            WatchFaceStyle.VISTA -> {
                vista(ctx)
                hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.LARGE_SCALE -> {
                val numeralSize = 0.42f
                numerals(ctx, all = false, size = numeralSize, color = Color.WHITE)
                hands(ctx, thick = true)
            }
            else -> return false
        }
        return true
    }

    private fun drawDigitalStyles(
        ctx: WatchFaceDrawContext,
        style: WatchFaceStyle,
    ): Boolean {
        when (style) {
            WatchFaceStyle.BOLD_UTILITY -> digitalStack(ctx)
            WatchFaceStyle.REVEAL -> drawReveal(ctx)
            WatchFaceStyle.PRIME -> drawPrime(ctx)
            WatchFaceStyle.CORSA -> drawCorsa(ctx)
            WatchFaceStyle.ROTATION -> drawRotation(ctx)
            WatchFaceStyle.CREATE_FACE -> drawCreate(ctx)
            WatchFaceStyle.ACTIVE -> drawActive(ctx)
            else -> return false
        }
        return true
    }

    private fun drawExpedition(ctx: WatchFaceDrawContext) {
        val dateYOffset = 0.45f
        val dateSize = 0.12f
        ticks(ctx, Color.WHITE)
        cardinals(ctx)
        ctx.r.drawCenteredText(
            ctx.canvas,
            WatchFaceGeometry.dateLine(ctx.time),
            ctx.cx,
            ctx.cy + ctx.radius * dateYOffset,
            ctx.r.textPaint(ctx.accent, ctx.radius * dateSize, true),
        )
        hands(ctx)
    }

    private fun drawChronograph(ctx: WatchFaceDrawContext) {
        val subdialOffsetX = 0.42f
        val topSubdialOffsetY = 0.42f
        val lowerSubdialOffsetY = 0.18f
        val subdialRadius = ctx.radius * 0.20f
        ticks(ctx, Color.WHITE)
        if (!ctx.r.isAmbient) {
            subdial(
                ctx,
                ctx.cx,
                ctx.cy - ctx.radius * topSubdialOffsetY,
                subdialRadius,
                WatchFaceGeometry.secondAngleDegrees(ctx.time),
                ctx.accent,
            )
        }
        subdial(
            ctx,
            ctx.cx - ctx.radius * subdialOffsetX,
            ctx.cy + ctx.radius * lowerSubdialOffsetY,
            subdialRadius,
            WatchFaceGeometry.minuteAngleDegrees(ctx.time),
            Color.WHITE,
        )
        subdial(
            ctx,
            ctx.cx + ctx.radius * subdialOffsetX,
            ctx.cy + ctx.radius * lowerSubdialOffsetY,
            subdialRadius,
            WatchFaceGeometry.hourAngleDegrees(ctx.time),
            Color.WHITE,
        )
        hands(ctx)
    }

    private fun drawReveal(ctx: WatchFaceDrawContext) {
        val timeSize = 0.44f
        if (!ctx.r.isAmbient) {
            revealArc(ctx)
        }
        ctx.r.drawCenteredText(
            ctx.canvas,
            ctx.r.formatDigitalTime(ctx.time),
            ctx.cx,
            ctx.cy,
            ctx.r.textPaint(Color.WHITE, ctx.radius * timeSize, true),
        )
    }

    private fun drawPrime(ctx: WatchFaceDrawContext) {
        val headerOffset = 0.30f
        val headerSize = 0.16f
        val wordOffset = 0.05f
        val wordSize = 0.30f
        ctx.r.drawCenteredText(
            ctx.canvas,
            "IT IS",
            ctx.cx,
            ctx.cy - ctx.radius * headerOffset,
            ctx.r.textPaint(Color.GRAY, ctx.radius * headerSize, true),
        )
        wrapText(ctx, WatchFaceGeometry.wordTime(ctx.time), ctx.cy + ctx.radius * wordOffset, ctx.radius * wordSize)
    }

    private fun drawCorsa(ctx: WatchFaceDrawContext) {
        val timeOffset = 0.10f
        val timeSize = 0.38f
        val dateOffset = 0.42f
        val dateSize = 0.12f
        speedArc(ctx)
        ctx.r.drawCenteredText(
            ctx.canvas,
            ctx.r.formatDigitalTime(ctx.time),
            ctx.cx,
            ctx.cy + ctx.radius * timeOffset,
            ctx.r.textPaint(Color.WHITE, ctx.radius * timeSize, true),
        )
        ctx.r.drawCenteredText(
            ctx.canvas,
            WatchFaceGeometry.dateLine(ctx.time),
            ctx.cx,
            ctx.cy + ctx.radius * dateOffset,
            ctx.r.textPaint(Color.LTGRAY, ctx.radius * dateSize, false),
        )
    }

    private fun drawRotation(ctx: WatchFaceDrawContext) {
        val timeSize = 0.32f
        rotatingNumerals(ctx)
        ctx.r.drawCenteredText(
            ctx.canvas,
            ctx.r.formatDigitalTime(ctx.time),
            ctx.cx,
            ctx.cy,
            ctx.r.textPaint(Color.WHITE, ctx.radius * timeSize, true),
        )
    }

    private fun drawCreate(ctx: WatchFaceDrawContext) {
        val timeSize = 0.36f
        createPattern(ctx)
        ctx.r.drawCenteredText(
            ctx.canvas,
            ctx.r.formatDigitalTime(ctx.time),
            ctx.cx,
            ctx.cy,
            ctx.r.textPaint(Color.WHITE, ctx.radius * timeSize, true),
        )
    }

    private fun drawActive(ctx: WatchFaceDrawContext) {
        val ringScale = 0.88f
        val ringWidth = 0.05f
        val secOffset = 0.48f
        val secSize = 0.14f
        ticks(ctx, ctx.accent)
        if (!ctx.r.isAmbient) {
            arc(
                ctx,
                ctx.radius * ringScale,
                WatchFaceGeometry.minuteFraction(ctx.time),
                ctx.accent,
                ctx.radius * ringWidth,
            )
        }
        hands(ctx)
        if (!ctx.r.isAmbient) {
            ctx.r.drawCenteredText(
                ctx.canvas,
                "%02d".format(ctx.time.second),
                ctx.cx,
                ctx.cy + ctx.radius * secOffset,
                ctx.r.textPaint(ctx.accent, ctx.radius * secSize, true),
            )
        }
    }

    internal fun hands(
        ctx: WatchFaceDrawContext,
        rad: Float = ctx.radius,
        accent: Int = ctx.accent,
        thick: Boolean = false,
    ) {
        val thickScale = 1.6f
        val hourLen = 0.50f
        val hourWidth = 0.045f
        val minLen = 0.78f
        val minWidth = 0.032f
        val secLen = 0.86f
        val secWidth = 0.010f
        val capRadius = 0.035f
        val f = if (thick) thickScale else 1f
        ctx.r.drawHand(
            ctx.canvas,
            ctx.cx,
            ctx.cy,
            WatchFaceGeometry.hourAngleDegrees(ctx.time),
            rad * hourLen,
            rad * hourWidth * f,
            Color.WHITE,
        )
        ctx.r.drawHand(
            ctx.canvas,
            ctx.cx,
            ctx.cy,
            WatchFaceGeometry.minuteAngleDegrees(ctx.time),
            rad * minLen,
            rad * minWidth * f,
            Color.WHITE,
        )
        if (!ctx.r.isAmbient) {
            ctx.r.drawHand(
                ctx.canvas,
                ctx.cx,
                ctx.cy,
                WatchFaceGeometry.secondAngleDegrees(ctx.time),
                rad * secLen,
                rad * secWidth,
                accent,
            )
        }
        ctx.canvas.drawCircle(ctx.cx, ctx.cy, rad * capRadius, ctx.r.paint(accent, Paint.Style.FILL))
    }

    internal fun ticks(
        ctx: WatchFaceDrawContext,
        color: Int,
    ) {
        val majorWidth = ctx.radius * 0.012f
        val minorWidth = ctx.radius * 0.006f
        val outerRadius = ctx.radius * 0.96f
        val majorInner = ctx.radius * 0.84f
        val minorInner = ctx.radius * 0.90f
        val paint = ctx.r.paint(color, Paint.Style.STROKE, strokeWidth = majorWidth)
        for (m in 0 until MINUTES_PER_HOUR) {
            val major = m % MAJOR_TICK_STEP == 0
            val a = Math.toRadians((m * DEGREES_PER_MINUTE - DIAL_OFFSET_DEG).toDouble())
            val inner = if (major) majorInner else minorInner
            paint.strokeWidth = if (major) majorWidth else minorWidth
            ctx.canvas.drawLine(
                ctx.cx + (cos(a) * inner).toFloat(),
                ctx.cy + (sin(a) * inner).toFloat(),
                ctx.cx + (cos(a) * outerRadius).toFloat(),
                ctx.cy + (sin(a) * outerRadius).toFloat(),
                paint,
            )
        }
    }

    internal fun arc(
        ctx: WatchFaceDrawContext,
        rad: Float,
        fraction: Float,
        color: Int,
        width: Float,
    ) {
        ctx.r.reusableRectF.set(ctx.cx - rad, ctx.cy - rad, ctx.cx + rad, ctx.cy + rad)
        ctx.canvas.drawArc(
            ctx.r.reusableRectF,
            ARC_START_DEG,
            FULL_CIRCLE_DEG,
            false,
            ctx.r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = width),
        )
        ctx.canvas.drawArc(
            ctx.r.reusableRectF,
            ARC_START_DEG,
            WatchFaceGeometry.arcSweepDegrees(fraction),
            false,
            ctx.r.paint(color, Paint.Style.STROKE, strokeWidth = width, strokeCap = Paint.Cap.ROUND),
        )
    }

    internal fun subdial(
        ctx: WatchFaceDrawContext,
        x: Float,
        y: Float,
        rad: Float,
        angle: Float,
        color: Int,
    ) {
        val ringStroke = rad * 0.08f
        val handLength = rad * 0.8f
        val handStroke = rad * 0.10f
        ctx.canvas.drawCircle(x, y, rad, ctx.r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = ringStroke))
        val a = Math.toRadians((angle - DIAL_OFFSET_DEG).toDouble())
        ctx.canvas.drawLine(
            x,
            y,
            x + (cos(a) * handLength).toFloat(),
            y + (sin(a) * handLength).toFloat(),
            ctx.r.paint(color, Paint.Style.STROKE, strokeWidth = handStroke, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun numerals(
        ctx: WatchFaceDrawContext,
        all: Boolean,
        size: Float,
        color: Int,
    ) {
        val dist = ctx.radius * 0.64f
        val hours = if (all) ALL_HOURS else CARDINAL_HOURS
        val paint = ctx.r.textPaint(color, ctx.radius * size, true)
        for (h in hours) {
            val a = Math.toRadians(((h % HOURS_ON_DIAL) * DEGREES_PER_HOUR - DIAL_OFFSET_DEG).toDouble())
            ctx.r.drawCenteredText(
                ctx.canvas,
                h.toString(),
                ctx.cx + (cos(a) * dist).toFloat(),
                ctx.cy + (sin(a) * dist).toFloat(),
                paint,
            )
        }
    }

    private fun cardinals(ctx: WatchFaceDrawContext) {
        val labelSize = ctx.radius * 0.14f
        val dist = ctx.radius * 0.66f
        val paint = ctx.r.textPaint(Color.WHITE, labelSize, true)
        for (i in CARDINAL_LABELS.indices) {
            val a = Math.toRadians((CARDINAL_POSITIONS[i] * DEGREES_PER_HOUR - DIAL_OFFSET_DEG).toDouble())
            ctx.r.drawCenteredText(
                ctx.canvas,
                CARDINAL_LABELS[i],
                ctx.cx + (cos(a) * dist).toFloat(),
                ctx.cy + (sin(a) * dist).toFloat(),
                paint,
            )
        }
    }

    private fun triangle(ctx: WatchFaceDrawContext) {
        val tip = ctx.radius * 0.86f
        val base = ctx.radius * 0.74f
        val halfWidth = ctx.radius * 0.06f
        ctx.r.reusablePath.reset()
        ctx.r.reusablePath.moveTo(ctx.cx, ctx.cy - tip)
        ctx.r.reusablePath.lineTo(ctx.cx - halfWidth, ctx.cy - base)
        ctx.r.reusablePath.lineTo(ctx.cx + halfWidth, ctx.cy - base)
        ctx.r.reusablePath.close()
        ctx.canvas.drawPath(ctx.r.reusablePath, ctx.r.paint(ctx.accent, Paint.Style.FILL))
    }

    private fun arcs(ctx: WatchFaceDrawContext) {
        val outerRing = ctx.radius * 0.92f
        val innerRing = ctx.radius * 0.78f
        val ringWidth = ctx.radius * 0.05f
        arc(ctx, outerRing, WatchFaceGeometry.halfDayFraction(ctx.time), Color.WHITE, ringWidth)
        arc(ctx, innerRing, WatchFaceGeometry.hourFraction(ctx.time), ctx.accent, ringWidth)
    }

    private fun inner24(ctx: WatchFaceDrawContext) {
        val labelSize = ctx.radius * 0.09f
        val dist = ctx.radius * 0.38f
        val paint = ctx.r.textPaint(Color.GRAY, labelSize, false)
        for (h in INNER_24_HOURS) {
            val a = Math.toRadians(((h % HOURS_ON_DIAL) * DEGREES_PER_HOUR - DIAL_OFFSET_DEG).toDouble())
            ctx.r.drawCenteredText(
                ctx.canvas,
                h.toString(),
                ctx.cx + (cos(a) * dist).toFloat(),
                ctx.cy + (sin(a) * dist).toFloat(),
                paint,
            )
        }
    }

    private fun waves(ctx: WatchFaceDrawContext) {
        val stroke = ctx.radius * 0.02f
        val baseY = 0.35f
        val stepY = 0.14f
        val halfWidth = ctx.radius * 0.7f
        val halfHeight = ctx.radius * 0.18f
        val paint = ctx.r.paint(ctx.accent, Paint.Style.STROKE, strokeWidth = stroke)
        for (i in 0..2) {
            val y = ctx.cy + ctx.radius * (baseY + i * stepY)
            ctx.r.reusableRectF.set(ctx.cx - halfWidth, y - halfHeight, ctx.cx + halfWidth, y + halfHeight)
            ctx.canvas.drawArc(ctx.r.reusableRectF, 0f, HALF_CIRCLE_DEG, false, paint)
        }
    }

    private fun vista(ctx: WatchFaceDrawContext) {
        val hillHalfW = ctx.radius * 0.9f
        val hillTop = ctx.radius * 0.2f
        val hillBottom = ctx.radius * 0.9f
        val sunOffsetX = ctx.radius * 0.4f
        val sunOffsetY = ctx.radius * 0.35f
        val sunRadius = ctx.radius * 0.12f
        ctx.r.reusableRectF.set(ctx.cx - hillHalfW, ctx.cy - hillTop, ctx.cx + hillHalfW, ctx.cy + hillBottom)
        ctx.canvas.drawArc(
            ctx.r.reusableRectF,
            HALF_CIRCLE_DEG,
            HALF_CIRCLE_DEG,
            false,
            ctx.r.paint(COLOR_CORAL, Paint.Style.FILL),
        )
        ctx.canvas.drawCircle(
            ctx.cx - sunOffsetX,
            ctx.cy - sunOffsetY,
            sunRadius,
            ctx.r.paint(COLOR_WARM_GOLD, Paint.Style.FILL),
        )
    }

    private fun digitalStack(ctx: WatchFaceDrawContext) {
        val timeOffset = ctx.radius * 0.35f
        val timeSize = ctx.radius * 0.46f
        val dateOffset = ctx.radius * 0.12f
        val dateSize = ctx.radius * 0.16f
        val secOffset = ctx.radius * 0.38f
        val secSize = ctx.radius * 0.14f
        ctx.r.drawCenteredText(
            ctx.canvas,
            ctx.r.formatDigitalTime(ctx.time),
            ctx.cx,
            ctx.cy - timeOffset,
            ctx.r.textPaint(Color.WHITE, timeSize, true),
        )
        ctx.r.drawCenteredText(
            ctx.canvas,
            WatchFaceGeometry.dateLine(ctx.time),
            ctx.cx,
            ctx.cy + dateOffset,
            ctx.r.textPaint(ctx.accent, dateSize, true),
        )
        if (!ctx.r.isAmbient) {
            ctx.r.drawCenteredText(
                ctx.canvas,
                ":%02d".format(ctx.time.second),
                ctx.cx,
                ctx.cy + secOffset,
                ctx.r.textPaint(Color.LTGRAY, secSize, false),
            )
        }
    }

    private fun revealArc(ctx: WatchFaceDrawContext) {
        val ringRadius = ctx.radius * 0.92f
        val ringWidth = ctx.radius * 0.09f
        arc(ctx, ringRadius, WatchFaceGeometry.minuteFraction(ctx.time), ctx.accent, ringWidth)
    }

    private fun wrapText(
        ctx: WatchFaceDrawContext,
        text: String,
        y: Float,
        size: Float,
    ) {
        val lineHeightRatio = 1.1f
        val paint = ctx.r.textPaint(ctx.accent, size, true)
        text.split(" ").forEachIndexed { i, w ->
            ctx.r.drawCenteredText(ctx.canvas, w, ctx.cx, y + i * size * lineHeightRatio, paint)
        }
    }

    private fun speedArc(ctx: WatchFaceDrawContext) {
        val arcRadius = ctx.radius * 0.88f
        val strokeWidth = ctx.radius * 0.07f
        val startAngle = 135f
        val sweepAngle = 270f
        ctx.r.reusableRectF.set(ctx.cx - arcRadius, ctx.cy - arcRadius, ctx.cx + arcRadius, ctx.cy + arcRadius)
        ctx.canvas.drawArc(
            ctx.r.reusableRectF,
            startAngle,
            sweepAngle,
            false,
            ctx.r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = strokeWidth),
        )
        ctx.canvas.drawArc(
            ctx.r.reusableRectF,
            startAngle,
            sweepAngle * WatchFaceGeometry.hourFraction(ctx.time),
            false,
            ctx.r.paint(ctx.accent, Paint.Style.STROKE, strokeWidth = strokeWidth, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun rotatingNumerals(ctx: WatchFaceDrawContext) {
        val dist = ctx.radius * 0.78f
        val labelSize = ctx.radius * 0.11f
        val offset = WatchFaceGeometry.minuteAngleDegrees(ctx.time)
        val currentHour12 = ctx.time.hour % HOURS_ON_DIAL
        for (h in 1..HOURS_ON_DIAL) {
            val a = Math.toRadians(((h % HOURS_ON_DIAL) * DEGREES_PER_HOUR - DIAL_OFFSET_DEG + offset).toDouble())
            val color = if (h % HOURS_ON_DIAL == currentHour12) ctx.accent else Color.GRAY
            ctx.r.drawCenteredText(
                ctx.canvas,
                h.toString(),
                ctx.cx + (cos(a) * dist).toFloat(),
                ctx.cy + (sin(a) * dist).toFloat(),
                ctx.r.textPaint(color, labelSize, true),
            )
        }
    }

    private fun createPattern(ctx: WatchFaceDrawContext) {
        val dotCount = 8
        val stepDeg = 45
        val angleMod = 30
        val ringDist = ctx.radius * 0.62f
        val baseDot = 0.06f
        val sizeMod = 3
        val dotStep = 0.03f
        val seed = ctx.time.dayOfYear
        for (i in 0 until dotCount) {
            val a = Math.toRadians((i * stepDeg + seed % angleMod).toDouble())
            ctx.canvas.drawCircle(
                ctx.cx + (cos(a) * ringDist).toFloat(),
                ctx.cy + (sin(a) * ringDist).toFloat(),
                ctx.radius * (baseDot + (seed + i) % sizeMod * dotStep),
                ctx.r.paint(CREATE_COLORS[i % CREATE_COLORS.size], Paint.Style.FILL),
            )
        }
    }
}
