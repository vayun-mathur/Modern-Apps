package com.vayunmathur.library.ink

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.withSave
import java.util.WeakHashMap
import kotlin.math.roundToInt

private const val ALPHA_SHIFT = 24
private const val CHANNEL_MASK = 0xFF
private const val RGB_MASK = 0x00FFFFFF
private const val OPAQUE_ALPHA = 255
private const val HIGHLIGHTER_ALPHA_MULTIPLIER = 0.45f
private const val HIGHLIGHTER_DOT_RATIO = 0.4f
private const val DASH_ON_MULTIPLIER = 2.5f
private const val DASH_OFF_MULTIPLIER = 1.8f
private const val HALF_DIVISOR = 2f
private const val FLOAT_PAIR = 2

/**
 * Renders [InkStroke] instances onto an Android [Canvas] using pure-Kotlin smoothed
 * geometry and cached [Path] objects.
 *
 * Thread-safe for concurrent rendering from background compositors (e.g. photo export)
 * and UI view draws; each renderer instance owns reusable [Paint] objects, so keep one
 * instance per canvas/thread rather than sharing across threads simultaneously.
 */
class InkCanvasRenderer {
    private val fillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
    private val pathCache = WeakHashMap<StrokeGeometry, Path>()
    private val livePath = Path()
    private var cachedDashSize = -1f
    private var cachedDashEffect: DashPathEffect? = null

    /** Draws a single [stroke] onto [canvas], optionally transformed by [transform]. */
    fun draw(
        canvas: Canvas,
        stroke: InkStroke,
        transform: Matrix? = null,
    ) {
        if (stroke.isEmpty()) return
        val geometry = stroke.geometry
        if (transform != null && !transform.isIdentity) {
            canvas.withSave {
                concat(transform)
                drawGeometry(this, stroke.brush, geometry, useCache = true)
            }
        } else {
            drawGeometry(canvas, stroke.brush, geometry, useCache = true)
        }
    }

    /** Draws all [strokes] in order onto [canvas], optionally transformed by [transform]. */
    fun draw(
        canvas: Canvas,
        strokes: List<InkStroke>,
        transform: Matrix? = null,
    ) {
        if (strokes.isEmpty()) return
        if (transform != null && !transform.isIdentity) {
            canvas.withSave {
                concat(transform)
                for (stroke in strokes) {
                    if (!stroke.isEmpty()) {
                        drawGeometry(this, stroke.brush, stroke.geometry, useCache = true)
                    }
                }
            }
        } else {
            for (stroke in strokes) {
                if (!stroke.isEmpty()) {
                    drawGeometry(canvas, stroke.brush, stroke.geometry, useCache = true)
                }
            }
        }
    }

    internal fun drawLiveStroke(
        canvas: Canvas,
        brush: InkBrush,
        inputs: List<InkStrokeInput>,
    ) {
        if (inputs.isEmpty()) return
        val geometry = StrokeGeometryBuilder.build(brush, inputs)
        drawGeometry(canvas, brush, geometry, useCache = false)
    }

    private fun drawGeometry(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
        useCache: Boolean,
    ) {
        if (geometry.isDot) {
            drawDot(canvas, brush, geometry)
            return
        }
        when (brush.family) {
            InkBrushFamily.PRESSURE_PEN -> drawPressureRibbon(canvas, brush, geometry, useCache)
            InkBrushFamily.MARKER -> drawMarkerStroke(canvas, brush, geometry, useCache)
            InkBrushFamily.HIGHLIGHTER -> drawHighlighterStroke(canvas, brush, geometry, useCache)
            InkBrushFamily.DASHED_LINE -> drawDashedStroke(canvas, brush, geometry, useCache)
        }
    }

    private fun drawDot(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
    ) {
        when (brush.family) {
            InkBrushFamily.HIGHLIGHTER -> {
                fillPaint.color = highlighterColor(brush.colorIntArgb)
                val halfW = brush.size / HALF_DIVISOR
                val halfH = brush.size * HIGHLIGHTER_DOT_RATIO / HALF_DIVISOR
                canvas.drawRect(
                    geometry.dotX - halfW,
                    geometry.dotY - halfH,
                    geometry.dotX + halfW,
                    geometry.dotY + halfH,
                    fillPaint,
                )
            }
            else -> {
                fillPaint.color = brush.colorIntArgb
                canvas.drawCircle(geometry.dotX, geometry.dotY, geometry.dotRadius, fillPaint)
            }
        }
    }

    private fun drawPressureRibbon(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
        useCache: Boolean,
    ) {
        val points = geometry.ribbonOutlinePoints
        if (points.size < FLOAT_PAIR) return
        val path = obtainPath(geometry, points, closePath = true, useCache = useCache)
        fillPaint.color = brush.colorIntArgb
        canvas.drawPath(path, fillPaint)
    }

    private fun drawMarkerStroke(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
        useCache: Boolean,
    ) {
        val points = geometry.centerlinePoints
        if (points.size < FLOAT_PAIR) return
        val path = obtainPath(geometry, points, closePath = false, useCache = useCache)
        strokePaint.color = brush.colorIntArgb
        strokePaint.strokeWidth = brush.size
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.pathEffect = null
        canvas.drawPath(path, strokePaint)
    }

    private fun drawHighlighterStroke(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
        useCache: Boolean,
    ) {
        val points = geometry.centerlinePoints
        if (points.size < FLOAT_PAIR) return
        val path = obtainPath(geometry, points, closePath = false, useCache = useCache)
        strokePaint.color = highlighterColor(brush.colorIntArgb)
        strokePaint.strokeWidth = brush.size
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.pathEffect = null
        canvas.drawPath(path, strokePaint)
    }

    private fun drawDashedStroke(
        canvas: Canvas,
        brush: InkBrush,
        geometry: StrokeGeometry,
        useCache: Boolean,
    ) {
        val points = geometry.centerlinePoints
        if (points.size < FLOAT_PAIR) return
        val path = obtainPath(geometry, points, closePath = false, useCache = useCache)
        strokePaint.color = brush.colorIntArgb
        strokePaint.strokeWidth = brush.size
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.pathEffect = dashEffectFor(brush.size)
        canvas.drawPath(path, strokePaint)
    }

    private fun obtainPath(
        geometry: StrokeGeometry,
        points: FloatArray,
        closePath: Boolean,
        useCache: Boolean,
    ): Path {
        if (!useCache) {
            livePath.rewind()
            populatePath(livePath, points, closePath)
            return livePath
        }
        return pathCache.getOrPut(geometry) {
            Path().also { populatePath(it, points, closePath) }
        }
    }

    private fun populatePath(
        path: Path,
        points: FloatArray,
        closePath: Boolean,
    ) {
        path.moveTo(points[0], points[1])
        var i = FLOAT_PAIR
        while (i < points.size) {
            path.lineTo(points[i], points[i + 1])
            i += FLOAT_PAIR
        }
        if (closePath) path.close()
    }

    private fun dashEffectFor(size: Float): DashPathEffect {
        val existing = cachedDashEffect
        if (existing != null && cachedDashSize == size) return existing
        val created =
            DashPathEffect(
                floatArrayOf(size * DASH_ON_MULTIPLIER, size * DASH_OFF_MULTIPLIER),
                0f,
            )
        cachedDashSize = size
        cachedDashEffect = created
        return created
    }

    /** Factory and color helpers for [InkCanvasRenderer]. */
    companion object {
        fun create(): InkCanvasRenderer = InkCanvasRenderer()

        internal fun highlighterColor(argb: Int): Int {
            val rawAlpha = (argb ushr ALPHA_SHIFT) and CHANNEL_MASK
            val scaledAlpha =
                (rawAlpha * HIGHLIGHTER_ALPHA_MULTIPLIER)
                    .roundToInt()
                    .coerceIn(0, OPAQUE_ALPHA)
            return (scaledAlpha shl ALPHA_SHIFT) or (argb and RGB_MASK)
        }
    }
}
