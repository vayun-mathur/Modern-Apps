package com.vayunmathur.watch.wear.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.SurfaceHolder
import androidx.wear.watchface.CanvasType
import androidx.wear.watchface.DrawMode
import androidx.wear.watchface.Renderer
import androidx.wear.watchface.WatchState
import androidx.wear.watchface.style.CurrentUserStyleRepository
import com.vayunmathur.watch.wear.domain.WatchFaceGeometry
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Canvas renderer shared by every Watch-app face.
 *
 * All drawing is original code in this file: tick rings, hands,
 * concentric arcs and digital readouts are drawn from
 * [WatchFaceGeometry] angles with system typefaces. No stock face
 * assets, fonts or layouts are reproduced beyond generic ideas
 * (analog dial, pilot numerals, rings, bold digital, modular rows).
 */
class WatchFaceRenderer(
    private val context: Context,
    private val spec: WatchFaceSpec,
    surfaceHolder: SurfaceHolder,
    currentUserStyleRepository: CurrentUserStyleRepository,
    watchState: WatchState,
) : Renderer.CanvasRenderer2<WatchFaceRenderer.NoAssets>(
        surfaceHolder,
        currentUserStyleRepository,
        watchState,
        CanvasType.HARDWARE,
        INTERACTIVE_UPDATE_MS,
        clearWithBackgroundTintBeforeRenderingHighlightLayer = false,
    ) {

    private val currentWatchState: WatchState = watchState

    // Pre-allocated drawing objects mutated in place to avoid per-frame GC churn at 10 Hz.
    internal val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val textDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    internal val reusableRect = Rect()
    internal val reusableRectF = RectF()
    internal val reusablePath = Path()

    internal val isAmbient: Boolean
        get() = renderParameters.drawMode == DrawMode.AMBIENT

    internal val hasBurnInProtection: Boolean
        get() = currentWatchState.hasBurnInProtection

    internal val isLowBitAmbient: Boolean
        get() = currentWatchState.hasLowBitAmbient

    class NoAssets : SharedAssets {
        override fun onDestroy() = Unit
    }

    override suspend fun createSharedAssets(): NoAssets = NoAssets()

    override fun render(
        canvas: Canvas,
        bounds: Rect,
        zonedDateTime: ZonedDateTime,
        sharedAssets: NoAssets,
    ) {
        canvas.drawColor(Color.BLACK)
        when (spec.style) {
            WatchFaceStyle.ANALOG -> drawAnalog(canvas, bounds, zonedDateTime, pilot = false)
            WatchFaceStyle.PILOT -> drawAnalog(canvas, bounds, zonedDateTime, pilot = true)
            WatchFaceStyle.CONCENTRIC -> drawConcentric(canvas, bounds, zonedDateTime)
            WatchFaceStyle.DIGITAL_BOLD -> drawDigitalBold(canvas, bounds, zonedDateTime)
            WatchFaceStyle.MODULAR -> drawModular(canvas, bounds, zonedDateTime)
            else -> WatchFaceExtraRenderer.draw(this, spec, canvas, bounds, zonedDateTime)
        }
    }

    override fun renderHighlightLayer(
        canvas: Canvas,
        bounds: Rect,
        zonedDateTime: ZonedDateTime,
        sharedAssets: NoAssets,
    ) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    }

    internal fun formatDigitalTime(time: ZonedDateTime): String =
        WatchFaceGeometry.digitalTime(time, DateFormat.is24HourFormat(context))

    private fun drawAnalog(canvas: Canvas, bounds: Rect, time: ZonedDateTime, pilot: Boolean) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val majorWidth = radius * 0.012f
        val minorWidth = radius * 0.006f
        val tickPaint = paint(Color.WHITE, Paint.Style.STROKE, strokeWidth = majorWidth)
        for (minute in 0 until 60) {
            val major = minute % 5 == 0
            val angle = Math.toRadians((minute * 6 - 90).toDouble())
            val outer = radius * 0.96f
            val inner = radius * if (major) 0.84f else 0.90f
            tickPaint.strokeWidth = if (major) majorWidth else minorWidth
            canvas.drawLine(
                cx + (cos(angle) * inner).toFloat(), cy + (sin(angle) * inner).toFloat(),
                cx + (cos(angle) * outer).toFloat(), cy + (sin(angle) * outer).toFloat(),
                tickPaint,
            )
        }
        if (pilot) {
            val numeralPaint = textPaint(Color.WHITE, radius * 0.20f, bold = true)
            for (i in PILOT_LABELS.indices) {
                val angle = Math.toRadians((PILOT_HOURS[i] * 30 - 90).toDouble())
                val dist = radius * 0.62f
                drawCenteredText(
                    canvas, PILOT_LABELS[i],
                    cx + (cos(angle) * dist).toFloat(), cy + (sin(angle) * dist).toFloat(), numeralPaint,
                )
            }
            // Original triangle marker under 12, a generic pilot-dial cue.
            reusablePath.reset()
            reusablePath.moveTo(cx, cy - radius * 0.86f)
            reusablePath.lineTo(cx - radius * 0.05f, cy - radius * 0.76f)
            reusablePath.lineTo(cx + radius * 0.05f, cy - radius * 0.76f)
            reusablePath.close()
            canvas.drawPath(reusablePath, paint(ACCENT, Paint.Style.FILL))
        } else {
            val datePaint = textPaint(Color.LTGRAY, radius * 0.11f, bold = false)
            drawCenteredText(canvas, "%02d".format(time.dayOfMonth), cx, cy + radius * 0.42f, datePaint)
        }
        drawHand(canvas, cx, cy, WatchFaceGeometry.hourAngleDegrees(time), radius * 0.50f, radius * 0.045f, Color.WHITE)
        drawHand(canvas, cx, cy, WatchFaceGeometry.minuteAngleDegrees(time), radius * 0.78f, radius * 0.032f, Color.WHITE)
        if (!isAmbient) {
            drawHand(canvas, cx, cy, WatchFaceGeometry.secondAngleDegrees(time), radius * 0.86f, radius * 0.010f, ACCENT)
        }
        canvas.drawCircle(cx, cy, radius * 0.035f, paint(ACCENT, Paint.Style.FILL))
    }

    private fun drawConcentric(canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val stroke = radius * 0.055f
        drawConcentricRing(canvas, cx, cy, radius * 0.92f, WatchFaceGeometry.halfDayFraction(time), Color.WHITE, stroke)
        drawConcentricRing(canvas, cx, cy, radius * 0.76f, WatchFaceGeometry.hourFraction(time), ACCENT, stroke)
        if (!isAmbient) {
            drawConcentricRing(canvas, cx, cy, radius * 0.60f, WatchFaceGeometry.minuteFraction(time), Color.GRAY, stroke)
        }
        drawCenteredText(
            canvas, formatDigitalTime(time), cx, cy,
            textPaint(Color.WHITE, radius * 0.30f, bold = true),
        )
    }

    private fun drawConcentricRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        ringRadius: Float,
        fraction: Float,
        color: Int,
        strokeWidth: Float,
    ) {
        reusableRectF.set(cx - ringRadius, cy - ringRadius, cx + ringRadius, cy + ringRadius)
        canvas.drawArc(
            reusableRectF, -90f, 360f, false,
            paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = strokeWidth),
        )
        canvas.drawArc(
            reusableRectF, -90f, 360f * fraction.coerceIn(0f, 1f), false,
            paint(color, Paint.Style.STROKE, strokeWidth = strokeWidth, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun drawDigitalBold(canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        drawCenteredText(
            canvas, formatDigitalTime(time), cx, cy - radius * 0.05f,
            textPaint(Color.WHITE, radius * 0.52f, bold = true),
        )
        if (!isAmbient) {
            drawCenteredText(
                canvas, "%02d".format(time.second), cx, cy + radius * 0.28f,
                textPaint(ACCENT, radius * 0.20f, bold = true),
            )
        }
        drawCenteredText(
            canvas,
            "%s %02d".format(time.dayOfWeek.name.take(3), time.dayOfMonth),
            cx, cy + radius * 0.52f, textPaint(Color.LTGRAY, radius * 0.13f, bold = false),
        )
    }

    private fun drawModular(canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        drawCenteredText(
            canvas, formatDigitalTime(time), cx, cy - radius * 0.42f,
            textPaint(Color.WHITE, radius * 0.38f, bold = true),
        )
        // Three clock-derived modules (weekday, date, seconds in interactive mode):
        // honest local data only, no fabricated complication values.
        val modulePaint = textPaint(Color.WHITE, radius * 0.15f, bold = true)
        drawCenteredText(canvas, time.dayOfWeek.name.take(3), cx, cy + radius * 0.02f, modulePaint)
        drawCenteredText(canvas, "%02d/%02d".format(time.monthValue, time.dayOfMonth), cx, cy + radius * 0.28f, modulePaint)
        if (!isAmbient) {
            drawCenteredText(canvas, ":%02d".format(time.second), cx, cy + radius * 0.54f, modulePaint)
        }
    }

    internal fun drawHand(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDegrees: Float,
        length: Float,
        width: Float,
        color: Int,
    ) {
        val angle = Math.toRadians((angleDegrees - 90).toDouble())
        val effectiveWidth = if (isAmbient && hasBurnInProtection) width * 0.6f else width
        canvas.drawLine(
            cx, cy,
            cx + (cos(angle) * length).toFloat(), cy + (sin(angle) * length).toFloat(),
            paint(color, Paint.Style.STROKE, strokeWidth = effectiveWidth, strokeCap = Paint.Cap.ROUND),
        )
    }

    internal fun drawCenteredText(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        paint.getTextBounds(text, 0, text.length, reusableRect)
        canvas.drawText(text, x - reusableRect.exactCenterX(), y - reusableRect.exactCenterY(), paint)
    }

    internal fun paint(
        color: Int,
        style: Paint.Style,
        strokeWidth: Float = 0f,
        strokeCap: Paint.Cap = Paint.Cap.BUTT,
        alpha: Int = 255,
    ): Paint {
        val ambient = isAmbient
        val outlineForBurnIn = ambient && hasBurnInProtection && style == Paint.Style.FILL && color != Color.BLACK
        val effectiveStyle = if (outlineForBurnIn) Paint.Style.STROKE else style
        val effectiveColor = if (ambient) ambientColor(color) else color
        return shapePaint.apply {
            isAntiAlias = !(ambient && isLowBitAmbient)
            this.color = effectiveColor
            this.style = effectiveStyle
            this.strokeWidth = when {
                outlineForBurnIn -> BURN_IN_STROKE_PX
                effectiveStyle == Paint.Style.STROKE && strokeWidth <= 0f -> BURN_IN_STROKE_PX
                else -> strokeWidth
            }
            this.strokeCap = strokeCap
            if (alpha < 255) {
                this.alpha = if (ambient) (alpha * AMBIENT_DIM_FACTOR).toInt() else alpha
            }
        }
    }

    internal fun textPaint(color: Int, size: Float, bold: Boolean): Paint {
        val ambient = isAmbient
        val burnIn = ambient && hasBurnInProtection
        return textDrawPaint.apply {
            isAntiAlias = !(ambient && isLowBitAmbient)
            this.color = if (ambient) ambientColor(color) else color
            this.textSize = size
            this.typeface = if (bold && !burnIn) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            this.textAlign = Paint.Align.LEFT
            if (burnIn && size >= BURN_IN_OUTLINE_TEXT_SIZE_PX) {
                this.style = Paint.Style.STROKE
                this.strokeWidth = (size * 0.05f).coerceIn(1.5f, 4f)
            } else {
                this.style = Paint.Style.FILL
                this.strokeWidth = 0f
            }
        }
    }

    private fun ambientColor(color: Int): Int {
        if (color == Color.BLACK) return Color.BLACK
        val a = Color.alpha(color)
        val r = (Color.red(color) * AMBIENT_DIM_FACTOR).toInt()
        val g = (Color.green(color) * AMBIENT_DIM_FACTOR).toInt()
        val b = (Color.blue(color) * AMBIENT_DIM_FACTOR).toInt()
        return Color.argb(a, r, g, b)
    }

    private companion object {
        const val INTERACTIVE_UPDATE_MS = 100L
        const val ACCENT = 0xFF8AB4F8.toInt()
        const val AMBIENT_DIM_FACTOR = 0.65f
        const val BURN_IN_STROKE_PX = 2f
        const val BURN_IN_OUTLINE_TEXT_SIZE_PX = 28f
        val PILOT_LABELS = arrayOf("12", "3", "6", "9")
        val PILOT_HOURS = intArrayOf(0, 3, 6, 9)
    }
}
