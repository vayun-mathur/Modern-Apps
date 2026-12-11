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
    private var cached24Hour: Boolean? = null
    private var last24HourCheckMinute: Int = -1
    private var last24HourCheckMode: DrawMode? = null

    // Pre-allocated drawing objects mutated in place to avoid per-frame GC churn at 10 Hz.
    internal val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val textDrawPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    /** Empty [SharedAssets] marker for pure procedural Canvas watch faces. */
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

    internal fun formatDigitalTime(time: ZonedDateTime): String {
        val mode = renderParameters.drawMode
        val minute = time.minute
        val is24Hour =
            if (cached24Hour == null || last24HourCheckMinute != minute || last24HourCheckMode != mode) {
                DateFormat.is24HourFormat(context).also {
                    cached24Hour = it
                    last24HourCheckMinute = minute
                    last24HourCheckMode = mode
                }
            } else {
                cached24Hour == true
            }
        return WatchFaceGeometry.digitalTime(time, is24Hour)
    }

    private fun drawAnalog(
        canvas: Canvas,
        bounds: Rect,
        time: ZonedDateTime,
        pilot: Boolean,
    ) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val majorWidth = radius * TICK_MAJOR_WIDTH
        val minorWidth = radius * TICK_MINOR_WIDTH
        val tickPaint = paint(Color.WHITE, Paint.Style.STROKE, strokeWidth = majorWidth)
        for (minute in 0 until MINUTES_PER_HOUR) {
            val major = minute % MAJOR_TICK_STEP == 0
            val angle = Math.toRadians((minute * DEGREES_PER_MINUTE - DIAL_OFFSET_DEG).toDouble())
            val outer = radius * TICK_OUTER_RADIUS
            val inner = radius * if (major) TICK_MAJOR_INNER_RADIUS else TICK_MINOR_INNER_RADIUS
            tickPaint.strokeWidth = if (major) majorWidth else minorWidth
            canvas.drawLine(
                cx + (cos(angle) * inner).toFloat(),
                cy + (sin(angle) * inner).toFloat(),
                cx + (cos(angle) * outer).toFloat(),
                cy + (sin(angle) * outer).toFloat(),
                tickPaint,
            )
        }
        if (pilot) {
            drawPilotAccents(canvas, cx, cy, radius)
        } else {
            val datePaint = textPaint(Color.LTGRAY, radius * ANALOG_DATE_SIZE, bold = false)
            drawCenteredText(canvas, "%02d".format(time.dayOfMonth), cx, cy + radius * ANALOG_DATE_OFFSET, datePaint)
        }
        drawHand(
            canvas,
            cx,
            cy,
            WatchFaceGeometry.hourAngleDegrees(time),
            radius * HOUR_HAND_LENGTH,
            radius * HOUR_HAND_WIDTH,
            Color.WHITE,
        )
        drawHand(
            canvas,
            cx,
            cy,
            WatchFaceGeometry.minuteAngleDegrees(time),
            radius * MINUTE_HAND_LENGTH,
            radius * MINUTE_HAND_WIDTH,
            Color.WHITE,
        )
        if (!isAmbient) {
            drawHand(
                canvas,
                cx,
                cy,
                WatchFaceGeometry.secondAngleDegrees(time),
                radius * SECOND_HAND_LENGTH,
                radius * SECOND_HAND_WIDTH,
                ACCENT,
            )
        }
        canvas.drawCircle(cx, cy, radius * CENTER_CAP_RADIUS, paint(ACCENT, Paint.Style.FILL))
    }

    private fun drawPilotAccents(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        val numeralPaint = textPaint(Color.WHITE, radius * PILOT_NUMERAL_SIZE, bold = true)
        for (i in PILOT_LABELS.indices) {
            val angle = Math.toRadians((PILOT_HOURS[i] * DEGREES_PER_HOUR - DIAL_OFFSET_DEG).toDouble())
            val dist = radius * PILOT_NUMERAL_RADIUS
            drawCenteredText(
                canvas,
                PILOT_LABELS[i],
                cx + (cos(angle) * dist).toFloat(),
                cy + (sin(angle) * dist).toFloat(),
                numeralPaint,
            )
        }
        // Original triangle marker under 12, a generic pilot-dial cue.
        reusablePath.reset()
        reusablePath.moveTo(cx, cy - radius * PILOT_TRIANGLE_TIP)
        reusablePath.lineTo(cx - radius * PILOT_TRIANGLE_HALF_WIDTH, cy - radius * PILOT_TRIANGLE_BASE)
        reusablePath.lineTo(cx + radius * PILOT_TRIANGLE_HALF_WIDTH, cy - radius * PILOT_TRIANGLE_BASE)
        reusablePath.close()
        canvas.drawPath(reusablePath, paint(ACCENT, Paint.Style.FILL))
    }

    private fun drawConcentric(
        canvas: Canvas,
        bounds: Rect,
        time: ZonedDateTime,
    ) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val stroke = radius * CONCENTRIC_STROKE
        drawConcentricRing(
            canvas,
            cx,
            cy,
            radius * CONCENTRIC_OUTER_RING,
            WatchFaceGeometry.halfDayFraction(time),
            Color.WHITE,
            stroke,
        )
        drawConcentricRing(
            canvas,
            cx,
            cy,
            radius * CONCENTRIC_MIDDLE_RING,
            WatchFaceGeometry.hourFraction(time),
            ACCENT,
            stroke,
        )
        if (!isAmbient) {
            drawConcentricRing(
                canvas,
                cx,
                cy,
                radius * CONCENTRIC_INNER_RING,
                WatchFaceGeometry.minuteFraction(time),
                Color.GRAY,
                stroke,
            )
        }
        drawCenteredText(
            canvas,
            formatDigitalTime(time),
            cx,
            cy,
            textPaint(Color.WHITE, radius * CONCENTRIC_TIME_SIZE, bold = true),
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
            reusableRectF,
            ARC_START_DEG,
            FULL_CIRCLE_DEG,
            false,
            paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = strokeWidth),
        )
        canvas.drawArc(
            reusableRectF,
            ARC_START_DEG,
            FULL_CIRCLE_DEG * fraction.coerceIn(0f, 1f),
            false,
            paint(color, Paint.Style.STROKE, strokeWidth = strokeWidth, strokeCap = Paint.Cap.ROUND),
        )
    }

    private fun drawDigitalBold(
        canvas: Canvas,
        bounds: Rect,
        time: ZonedDateTime,
    ) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        drawCenteredText(
            canvas,
            formatDigitalTime(time),
            cx,
            cy - radius * DIGITAL_BOLD_TIME_OFFSET,
            textPaint(Color.WHITE, radius * DIGITAL_BOLD_TIME_SIZE, bold = true),
        )
        if (!isAmbient) {
            drawCenteredText(
                canvas,
                "%02d".format(time.second),
                cx,
                cy + radius * DIGITAL_BOLD_SEC_OFFSET,
                textPaint(ACCENT, radius * DIGITAL_BOLD_SEC_SIZE, bold = true),
            )
        }
        drawCenteredText(
            canvas,
            "%s %02d".format(time.dayOfWeek.name.take(WEEKDAY_ABBR_LEN), time.dayOfMonth),
            cx,
            cy + radius * DIGITAL_BOLD_DATE_OFFSET,
            textPaint(Color.LTGRAY, radius * DIGITAL_BOLD_DATE_SIZE, bold = false),
        )
    }

    private fun drawModular(
        canvas: Canvas,
        bounds: Rect,
        time: ZonedDateTime,
    ) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        drawCenteredText(
            canvas,
            formatDigitalTime(time),
            cx,
            cy - radius * MODULAR_TIME_OFFSET,
            textPaint(Color.WHITE, radius * MODULAR_TIME_SIZE, bold = true),
        )
        // Three clock-derived modules (weekday, date, seconds in interactive mode):
        // honest local data only, no fabricated complication values.
        val modulePaint = textPaint(Color.WHITE, radius * MODULAR_ROW_SIZE, bold = true)
        drawCenteredText(
            canvas,
            time.dayOfWeek.name.take(WEEKDAY_ABBR_LEN),
            cx,
            cy + radius * MODULAR_WEEKDAY_OFFSET,
            modulePaint,
        )
        drawCenteredText(
            canvas,
            "%02d/%02d".format(time.monthValue, time.dayOfMonth),
            cx,
            cy + radius * MODULAR_DATE_OFFSET,
            modulePaint,
        )
        if (!isAmbient) {
            drawCenteredText(canvas, ":%02d".format(time.second), cx, cy + radius * MODULAR_SEC_OFFSET, modulePaint)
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
        val angle = Math.toRadians((angleDegrees - DIAL_OFFSET_DEG).toDouble())
        val effectiveWidth = if (isAmbient && hasBurnInProtection) width * BURN_IN_HAND_SCALE else width
        canvas.drawLine(
            cx,
            cy,
            cx + (cos(angle) * length).toFloat(),
            cy + (sin(angle) * length).toFloat(),
            paint(color, Paint.Style.STROKE, strokeWidth = effectiveWidth, strokeCap = Paint.Cap.ROUND),
        )
    }

    internal fun drawCenteredText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        paint: Paint,
    ) {
        paint.getTextBounds(text, 0, text.length, reusableRect)
        canvas.drawText(text, x - reusableRect.exactCenterX(), y - reusableRect.exactCenterY(), paint)
    }

    internal fun paint(
        color: Int,
        style: Paint.Style,
        strokeWidth: Float = 0f,
        strokeCap: Paint.Cap = Paint.Cap.BUTT,
        alpha: Int = FULL_ALPHA,
    ): Paint {
        val ambient = isAmbient
        val outlineForBurnIn = ambient && hasBurnInProtection && style == Paint.Style.FILL && color != Color.BLACK
        val effectiveStyle = if (outlineForBurnIn) Paint.Style.STROKE else style
        val effectiveColor = if (ambient) ambientColor(color) else color
        return shapePaint.apply {
            isAntiAlias = !(ambient && isLowBitAmbient)
            this.color = effectiveColor
            this.style = effectiveStyle
            this.strokeWidth =
                when {
                    outlineForBurnIn -> BURN_IN_STROKE_PX
                    effectiveStyle == Paint.Style.STROKE && strokeWidth <= 0f -> BURN_IN_STROKE_PX
                    else -> strokeWidth
                }
            this.strokeCap = strokeCap
            if (alpha < FULL_ALPHA) {
                this.alpha = if (ambient) (alpha * AMBIENT_DIM_FACTOR).toInt() else alpha
            }
        }
    }

    internal fun textPaint(
        color: Int,
        size: Float,
        bold: Boolean,
    ): Paint {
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
                this.strokeWidth =
                    (size * BURN_IN_TEXT_STROKE_RATIO).coerceIn(MIN_OUTLINE_STROKE_PX, MAX_OUTLINE_STROKE_PX)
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
        const val FULL_ALPHA = 255
        const val AMBIENT_DIM_FACTOR = 0.65f
        const val BURN_IN_STROKE_PX = 2f
        const val BURN_IN_HAND_SCALE = 0.6f
        const val BURN_IN_OUTLINE_TEXT_SIZE_PX = 28f
        const val BURN_IN_TEXT_STROKE_RATIO = 0.05f
        const val MIN_OUTLINE_STROKE_PX = 1.5f
        const val MAX_OUTLINE_STROKE_PX = 4f
        const val MINUTES_PER_HOUR = 60
        const val MAJOR_TICK_STEP = 5
        const val DEGREES_PER_MINUTE = 6
        const val DEGREES_PER_HOUR = 30
        const val DIAL_OFFSET_DEG = 90
        const val ARC_START_DEG = -90f
        const val FULL_CIRCLE_DEG = 360f
        const val WEEKDAY_ABBR_LEN = 3
        const val TICK_MAJOR_WIDTH = 0.012f
        const val TICK_MINOR_WIDTH = 0.006f
        const val TICK_OUTER_RADIUS = 0.96f
        const val TICK_MAJOR_INNER_RADIUS = 0.84f
        const val TICK_MINOR_INNER_RADIUS = 0.90f
        const val PILOT_NUMERAL_SIZE = 0.20f
        const val PILOT_NUMERAL_RADIUS = 0.62f
        const val PILOT_TRIANGLE_TIP = 0.86f
        const val PILOT_TRIANGLE_BASE = 0.76f
        const val PILOT_TRIANGLE_HALF_WIDTH = 0.05f
        const val ANALOG_DATE_SIZE = 0.11f
        const val ANALOG_DATE_OFFSET = 0.42f
        const val HOUR_HAND_LENGTH = 0.50f
        const val HOUR_HAND_WIDTH = 0.045f
        const val MINUTE_HAND_LENGTH = 0.78f
        const val MINUTE_HAND_WIDTH = 0.032f
        const val SECOND_HAND_LENGTH = 0.86f
        const val SECOND_HAND_WIDTH = 0.010f
        const val CENTER_CAP_RADIUS = 0.035f
        const val CONCENTRIC_STROKE = 0.055f
        const val CONCENTRIC_OUTER_RING = 0.92f
        const val CONCENTRIC_MIDDLE_RING = 0.76f
        const val CONCENTRIC_INNER_RING = 0.60f
        const val CONCENTRIC_TIME_SIZE = 0.30f
        const val DIGITAL_BOLD_TIME_OFFSET = 0.05f
        const val DIGITAL_BOLD_TIME_SIZE = 0.52f
        const val DIGITAL_BOLD_SEC_OFFSET = 0.28f
        const val DIGITAL_BOLD_SEC_SIZE = 0.20f
        const val DIGITAL_BOLD_DATE_OFFSET = 0.52f
        const val DIGITAL_BOLD_DATE_SIZE = 0.13f
        const val MODULAR_TIME_OFFSET = 0.42f
        const val MODULAR_TIME_SIZE = 0.38f
        const val MODULAR_ROW_SIZE = 0.15f
        const val MODULAR_WEEKDAY_OFFSET = 0.02f
        const val MODULAR_DATE_OFFSET = 0.28f
        const val MODULAR_SEC_OFFSET = 0.54f
        val PILOT_LABELS = arrayOf("12", "3", "6", "9")
        val PILOT_HOURS = intArrayOf(0, 3, 6, 9)
    }
}
