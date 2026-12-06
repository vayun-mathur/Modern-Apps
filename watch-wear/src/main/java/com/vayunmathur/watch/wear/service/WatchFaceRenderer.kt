package com.vayunmathur.watch.wear.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.SurfaceHolder
import androidx.wear.watchface.CanvasType
import androidx.wear.watchface.ComplicationSlotsManager
import androidx.wear.watchface.Renderer
import androidx.wear.watchface.WatchFace
import androidx.wear.watchface.WatchFaceService
import androidx.wear.watchface.WatchFaceType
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
        when (spec) {
            WatchFaceSpec.ANALOG -> drawAnalog(canvas, bounds, zonedDateTime, pilot = false)
            WatchFaceSpec.PILOT -> drawAnalog(canvas, bounds, zonedDateTime, pilot = true)
            WatchFaceSpec.CONCENTRIC -> drawConcentric(canvas, bounds, zonedDateTime)
            WatchFaceSpec.DIGITAL_BOLD -> drawDigitalBold(canvas, bounds, zonedDateTime)
            WatchFaceSpec.MODULAR -> drawModular(canvas, bounds, zonedDateTime)
        }
    }

    override fun renderHighlightLayer(
        canvas: Canvas,
        bounds: Rect,
        zonedDateTime: ZonedDateTime,
        sharedAssets: NoAssets,
    ) {
        canvas.drawColor(Color.BLACK)
    }

    private fun drawAnalog(canvas: Canvas, bounds: Rect, time: ZonedDateTime, pilot: Boolean) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val tickPaint = paint(Color.WHITE, Paint.Style.STROKE).apply { strokeWidth = radius * 0.012f }
        for (minute in 0 until 60) {
            val major = minute % 5 == 0
            val angle = Math.toRadians((minute * 6 - 90).toDouble())
            val outer = radius * 0.96f
            val inner = radius * if (major) 0.84f else 0.90f
            canvas.drawLine(
                cx + (cos(angle) * inner).toFloat(), cy + (sin(angle) * inner).toFloat(),
                cx + (cos(angle) * outer).toFloat(), cy + (sin(angle) * outer).toFloat(),
                if (major) tickPaint else tickPaint.apply { strokeWidth = radius * 0.006f },
            )
            tickPaint.strokeWidth = radius * 0.012f
        }
        if (pilot) {
            val numeralPaint = textPaint(Color.WHITE, radius * 0.20f, bold = true)
            for ((label, hour) in listOf("12" to 0, "3" to 3, "6" to 6, "9" to 9)) {
                val angle = Math.toRadians((hour * 30 - 90).toDouble())
                val dist = radius * 0.62f
                drawCenteredText(
                    canvas, label,
                    cx + (cos(angle) * dist).toFloat(), cy + (sin(angle) * dist).toFloat(), numeralPaint,
                )
            }
            // Original triangle marker under 12, a generic pilot-dial cue.
            val marker = Path().apply {
                moveTo(cx, cy - radius * 0.86f)
                lineTo(cx - radius * 0.05f, cy - radius * 0.76f)
                lineTo(cx + radius * 0.05f, cy - radius * 0.76f)
                close()
            }
            canvas.drawPath(marker, paint(ACCENT, Paint.Style.FILL))
        } else {
            val datePaint = textPaint(Color.LTGRAY, radius * 0.11f, bold = false)
            drawCenteredText(canvas, "%02d".format(time.dayOfMonth), cx, cy + radius * 0.42f, datePaint)
        }
        drawHand(canvas, cx, cy, WatchFaceGeometry.hourAngleDegrees(time), radius * 0.50f, radius * 0.045f, Color.WHITE)
        drawHand(canvas, cx, cy, WatchFaceGeometry.minuteAngleDegrees(time), radius * 0.78f, radius * 0.032f, Color.WHITE)
        drawHand(canvas, cx, cy, WatchFaceGeometry.secondAngleDegrees(time), radius * 0.86f, radius * 0.010f, ACCENT)
        canvas.drawCircle(cx, cy, radius * 0.035f, paint(ACCENT, Paint.Style.FILL))
    }

    private fun drawConcentric(canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        val rings = listOf(
            Triple(radius * 0.92f, WatchFaceGeometry.halfDayFraction(time), Color.WHITE),
            Triple(radius * 0.76f, WatchFaceGeometry.hourFraction(time), ACCENT),
            Triple(radius * 0.60f, WatchFaceGeometry.minuteFraction(time), Color.GRAY),
        )
        for ((ringRadius, fraction, color) in rings) {
            val oval = RectF(cx - ringRadius, cy - ringRadius, cx + ringRadius, cy + ringRadius)
            canvas.drawArc(oval, -90f, 360f, false, paint(Color.DKGRAY, Paint.Style.STROKE).apply {
                strokeWidth = radius * 0.055f
            })
            canvas.drawArc(oval, -90f, 360f * fraction.coerceIn(0f, 1f), false, paint(color, Paint.Style.STROKE).apply {
                strokeWidth = radius * 0.055f
                strokeCap = Paint.Cap.ROUND
            })
        }
        drawCenteredText(
            canvas, WatchFaceGeometry.digitalTime(time), cx, cy,
            textPaint(Color.WHITE, radius * 0.30f, bold = true),
        )
    }

    private fun drawDigitalBold(canvas: Canvas, bounds: Rect, time: ZonedDateTime) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val radius = min(bounds.width(), bounds.height()) / 2f
        drawCenteredText(
            canvas, WatchFaceGeometry.digitalTime(time), cx, cy - radius * 0.05f,
            textPaint(Color.WHITE, radius * 0.52f, bold = true),
        )
        drawCenteredText(
            canvas, "%02d".format(time.second), cx, cy + radius * 0.28f,
            textPaint(ACCENT, radius * 0.20f, bold = true),
        )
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
            canvas, WatchFaceGeometry.digitalTime(time), cx, cy - radius * 0.42f,
            textPaint(Color.WHITE, radius * 0.38f, bold = true),
        )
        // Three clock-derived modules (weekday, date, seconds): honest
        // local data only, no fabricated complication values.
        val modules = listOf(
            time.dayOfWeek.name.take(3),
            "%02d/%02d".format(time.monthValue, time.dayOfMonth),
            ":%02d".format(time.second),
        )
        val modulePaint = textPaint(Color.WHITE, radius * 0.15f, bold = true)
        modules.forEachIndexed { index, label ->
            val y = cy + radius * (0.02f + index * 0.26f)
            drawCenteredText(canvas, label, cx, y, modulePaint)
        }
    }

    private fun drawHand(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDegrees: Float,
        length: Float,
        width: Float,
        color: Int,
    ) {
        val angle = Math.toRadians((angleDegrees - 90).toDouble())
        canvas.drawLine(
            cx, cy,
            cx + (cos(angle) * length).toFloat(), cy + (sin(angle) * length).toFloat(),
            paint(color, Paint.Style.STROKE).apply {
                strokeWidth = width
                strokeCap = Paint.Cap.ROUND
            },
        )
    }

    private fun drawCenteredText(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        val textBounds = Rect()
        paint.getTextBounds(text, 0, text.length, textBounds)
        canvas.drawText(text, x - textBounds.exactCenterX(), y - textBounds.exactCenterY(), paint)
    }

    private fun paint(color: Int, style: Paint.Style): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        this.style = style
    }

    private fun textPaint(color: Int, size: Float, bold: Boolean): Paint =
        paint(color, Paint.Style.FILL).apply {
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.LEFT
        }

    private companion object {
        const val INTERACTIVE_UPDATE_MS = 100L
        const val ACCENT = 0xFF8AB4F8.toInt()
    }
}

/** Base service wiring one [WatchFaceSpec] to a system watch face. */
abstract class WatchWatchFaceService(
    private val spec: WatchFaceSpec,
) : WatchFaceService() {

    override suspend fun createWatchFace(
        surfaceHolder: SurfaceHolder,
        watchState: WatchState,
        complicationSlotsManager: ComplicationSlotsManager,
        currentUserStyleRepository: CurrentUserStyleRepository,
    ): WatchFace {
        val renderer = WatchFaceRenderer(spec, surfaceHolder, currentUserStyleRepository, watchState)
        return WatchFace(
            if (spec.isDigital) WatchFaceType.DIGITAL else WatchFaceType.ANALOG,
            renderer,
        )
    }
}

class AnalogWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG)

class PilotWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PILOT)

class ConcentricWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CONCENTRIC)

class DigitalBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.DIGITAL_BOLD)

class ModularWatchFaceService : WatchWatchFaceService(WatchFaceSpec.MODULAR)
