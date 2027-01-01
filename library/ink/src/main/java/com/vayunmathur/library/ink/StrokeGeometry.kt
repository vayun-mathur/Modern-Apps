package com.vayunmathur.library.ink

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin geometry produced for an [InkStroke]: smoothed centerline samples,
 * per-sample half-widths, closed ribbon outline polygon (for variable-width brushes),
 * and an exact axis-aligned [boundingBox].
 */
internal class StrokeGeometry(
    val boundingBox: InkBoundingBox?,
    val isDot: Boolean,
    val dotX: Float,
    val dotY: Float,
    val dotRadius: Float,
    val centerlinePoints: FloatArray,
    val halfWidths: FloatArray,
    val ribbonOutlinePoints: FloatArray,
)

private class SampleBuffer(
    initialCapacity: Int,
) {
    var xs = FloatArray(initialCapacity)
    var ys = FloatArray(initialCapacity)
    var halfWidths = FloatArray(initialCapacity)
    var size = 0

    fun add(
        x: Float,
        y: Float,
        halfWidth: Float,
    ) {
        if (size == xs.size) {
            val next = (xs.size * 2).coerceAtLeast(INITIAL_MIN_CAPACITY)
            xs = xs.copyOf(next)
            ys = ys.copyOf(next)
            halfWidths = halfWidths.copyOf(next)
        }
        xs[size] = x
        ys[size] = y
        halfWidths[size] = halfWidth
        size++
    }
}

private const val INITIAL_MIN_CAPACITY = 16
private const val MIN_DEDUP_DISTANCE = 0.25f
private const val EPSILON_DEDUP_MULTIPLIER = 0.5f
private const val STEP_EPSILON_MULTIPLIER = 4f
private const val STEP_SIZE_RATIO = 0.2f
private const val MIN_STEP_SIZE = 1.5f
private const val MAX_SUBDIVISIONS_PER_SEGMENT = 16
private const val KNOT_EPSILON = 1e-4f
private const val TANGENT_EPSILON = 1e-5f
private const val HALF_DIAMETER = 0.5f
private const val DEFAULT_PRESSURE = 0.5f
private const val MAX_PRESSURE = 1.25f
private const val MIN_PRESSURE_SCALE = 0.30f
private const val MAX_PRESSURE_SCALE = 1.05f
private const val PRESSURE_GAMMA = 0.85f
private const val VELOCITY_THINNING = 0.16f
private const val VELOCITY_REFERENCE = 1.5f
private const val MIN_HALF_WIDTH_RATIO = 0.12f
private const val MAX_HALF_WIDTH_RATIO = 0.65f
private const val WIDTH_EMA_ALPHA = 0.45f
private const val CAP_SEGMENTS = 8
private const val FLOAT_PAIR = 2

private val CAP_COS = FloatArray(CAP_SEGMENTS + 1) { i -> cos(PI * i / CAP_SEGMENTS).toFloat() }
private val CAP_SIN = FloatArray(CAP_SEGMENTS + 1) { i -> sin(PI * i / CAP_SEGMENTS).toFloat() }

/** Builds smoothed curves, pressure-modulated widths, and ribbon polygons in pure Kotlin. */
internal object StrokeGeometryBuilder {
    private val EMPTY_GEOMETRY =
        StrokeGeometry(
            boundingBox = null,
            isDot = false,
            dotX = 0f,
            dotY = 0f,
            dotRadius = 0f,
            centerlinePoints = FloatArray(0),
            halfWidths = FloatArray(0),
            ribbonOutlinePoints = FloatArray(0),
        )

    fun build(
        brush: InkBrush,
        inputs: List<InkStrokeInput>,
    ): StrokeGeometry {
        if (inputs.isEmpty()) return EMPTY_GEOMETRY
        val filtered = filterInputs(inputs, brush.epsilon)
        if (filtered.size == 1) {
            return buildDot(brush, filtered[0])
        }
        val targetHalfWidths = computeSmoothedHalfWidths(brush, filtered)
        val samples = subdivideCatmullRom(brush, filtered, targetHalfWidths)
        val centerline = packInterleaved(samples.xs, samples.ys, samples.size)
        val widths = samples.halfWidths.copyOf(samples.size)
        return if (brush.family == InkBrushFamily.PRESSURE_PEN) {
            val outline = buildRibbonOutline(samples.xs, samples.ys, widths, samples.size)
            val box = computeBoundsFromPoints(outline, 0f)
            StrokeGeometry(
                boundingBox = box,
                isDot = false,
                dotX = 0f,
                dotY = 0f,
                dotRadius = 0f,
                centerlinePoints = centerline,
                halfWidths = widths,
                ribbonOutlinePoints = outline,
            )
        } else {
            val box = computeBoundsFromPoints(centerline, brush.size * HALF_DIAMETER)
            StrokeGeometry(
                boundingBox = box,
                isDot = false,
                dotX = 0f,
                dotY = 0f,
                dotRadius = 0f,
                centerlinePoints = centerline,
                halfWidths = widths,
                ribbonOutlinePoints = FloatArray(0),
            )
        }
    }

    /** Computes pressure- and velocity-modulated half-width for one sample. */
    fun computeHalfWidth(
        brush: InkBrush,
        pressure: Float,
        speedPxPerMs: Float,
    ): Float {
        val baseHalf = brush.size * HALF_DIAMETER
        if (brush.family != InkBrushFamily.PRESSURE_PEN) return baseHalf
        val p =
            if (!pressure.isFinite() || pressure < 0f) {
                DEFAULT_PRESSURE
            } else {
                pressure.coerceIn(0f, MAX_PRESSURE)
            }
        val pressureScale =
            MIN_PRESSURE_SCALE + (MAX_PRESSURE_SCALE - MIN_PRESSURE_SCALE) * p.pow(PRESSURE_GAMMA)
        val speed = if (speedPxPerMs.isFinite() && speedPxPerMs > 0f) speedPxPerMs else 0f
        val velocityScale = 1f - VELOCITY_THINNING * (speed / (speed + VELOCITY_REFERENCE))
        val raw = baseHalf * pressureScale * velocityScale
        return raw.coerceIn(brush.size * MIN_HALF_WIDTH_RATIO, brush.size * MAX_HALF_WIDTH_RATIO)
    }

    private fun buildDot(
        brush: InkBrush,
        point: InkStrokeInput,
    ): StrokeGeometry {
        val radius = computeHalfWidth(brush, point.pressure, 0f)
        return StrokeGeometry(
            boundingBox =
                InkBoundingBox(
                    xMin = point.x - radius,
                    yMin = point.y - radius,
                    xMax = point.x + radius,
                    yMax = point.y + radius,
                ),
            isDot = true,
            dotX = point.x,
            dotY = point.y,
            dotRadius = radius,
            centerlinePoints = floatArrayOf(point.x, point.y),
            halfWidths = floatArrayOf(radius),
            ribbonOutlinePoints = FloatArray(0),
        )
    }

    private fun filterInputs(
        inputs: List<InkStrokeInput>,
        epsilon: Float,
    ): List<InkStrokeInput> {
        if (inputs.size <= 1) return inputs
        val minDist = maxOf(epsilon * EPSILON_DEDUP_MULTIPLIER, MIN_DEDUP_DISTANCE)
        val minDistSq = minDist * minDist
        val result = ArrayList<InkStrokeInput>(inputs.size)
        result.add(inputs[0])
        for (i in 1 until inputs.size - 1) {
            val prev = result[result.size - 1]
            val cur = inputs[i]
            val dx = cur.x - prev.x
            val dy = cur.y - prev.y
            if (dx * dx + dy * dy >= minDistSq) {
                result.add(cur)
            }
        }
        val last = inputs[inputs.size - 1]
        val prev = result[result.size - 1]
        val dx = last.x - prev.x
        val dy = last.y - prev.y
        if (dx * dx + dy * dy >= KNOT_EPSILON * KNOT_EPSILON) {
            result.add(last)
        }
        return result
    }

    private fun computeSmoothedHalfWidths(
        brush: InkBrush,
        points: List<InkStrokeInput>,
    ): FloatArray {
        val out = FloatArray(points.size)
        val baseHalf = brush.size * HALF_DIAMETER
        if (brush.family != InkBrushFamily.PRESSURE_PEN) {
            out.fill(baseHalf)
            return out
        }
        out[0] = computeHalfWidth(brush, points[0].pressure, 0f)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val cur = points[i]
            val dt = (cur.elapsedTimeMillis - prev.elapsedTimeMillis).coerceAtLeast(0L)
            val dist = hypot(cur.x - prev.x, cur.y - prev.y)
            val speed = if (dt > 0L) dist / dt.toFloat() else 0f
            val target = computeHalfWidth(brush, cur.pressure, speed)
            out[i] = out[i - 1] + WIDTH_EMA_ALPHA * (target - out[i - 1])
        }
        return out
    }

    private fun subdivideCatmullRom(
        brush: InkBrush,
        points: List<InkStrokeInput>,
        halfWidths: FloatArray,
    ): SampleBuffer {
        val stepSize =
            maxOf(
                brush.epsilon * STEP_EPSILON_MULTIPLIER,
                brush.size * STEP_SIZE_RATIO,
                MIN_STEP_SIZE,
            )
        val buffer = SampleBuffer(points.size * FLOAT_PAIR)
        buffer.add(points[0].x, points[0].y, halfWidths[0])
        val n = points.size
        for (i in 0 until n - 1) {
            val p1 = points[i]
            val p2 = points[i + 1]
            val p0x = if (i == 0) FLOAT_PAIR * p1.x - p2.x else points[i - 1].x
            val p0y = if (i == 0) FLOAT_PAIR * p1.y - p2.y else points[i - 1].y
            val p3x = if (i + FLOAT_PAIR >= n) FLOAT_PAIR * p2.x - p1.x else points[i + FLOAT_PAIR].x
            val p3y = if (i + FLOAT_PAIR >= n) FLOAT_PAIR * p2.y - p1.y else points[i + FLOAT_PAIR].y

            val segLen = hypot(p2.x - p1.x, p2.y - p1.y)
            val steps = (segLen / stepSize).toInt().coerceIn(1, MAX_SUBDIVISIONS_PER_SEGMENT)
            val w1 = halfWidths[i]
            val w2 = halfWidths[i + 1]
            if (steps == 1) {
                buffer.add(p2.x, p2.y, w2)
            } else {
                appendCatmullRomSegment(
                    buffer = buffer,
                    p0x = p0x,
                    p0y = p0y,
                    p1x = p1.x,
                    p1y = p1.y,
                    p2x = p2.x,
                    p2y = p2.y,
                    p3x = p3x,
                    p3y = p3y,
                    w1 = w1,
                    w2 = w2,
                    steps = steps,
                )
            }
        }
        return buffer
    }

    @Suppress("LongParameterList")
    private fun appendCatmullRomSegment(
        buffer: SampleBuffer,
        p0x: Float,
        p0y: Float,
        p1x: Float,
        p1y: Float,
        p2x: Float,
        p2y: Float,
        p3x: Float,
        p3y: Float,
        w1: Float,
        w2: Float,
        steps: Int,
    ) {
        val t0 = 0f
        val t1 = sqrt(hypot(p1x - p0x, p1y - p0y)).coerceAtLeast(KNOT_EPSILON)
        val t2 = t1 + sqrt(hypot(p2x - p1x, p2y - p1y)).coerceAtLeast(KNOT_EPSILON)
        val t3 = t2 + sqrt(hypot(p3x - p2x, p3y - p2y)).coerceAtLeast(KNOT_EPSILON)
        val invT10 = 1f / (t1 - t0)
        val invT21 = 1f / (t2 - t1)
        val invT32 = 1f / (t3 - t2)
        val invT20 = 1f / (t2 - t0)
        val invT31 = 1f / (t3 - t1)

        for (step in 1 until steps) {
            val frac = step.toFloat() / steps.toFloat()
            val u = t1 + (t2 - t1) * frac
            val a1x = ((t1 - u) * p0x + (u - t0) * p1x) * invT10
            val a1y = ((t1 - u) * p0y + (u - t0) * p1y) * invT10
            val a2x = ((t2 - u) * p1x + (u - t1) * p2x) * invT21
            val a2y = ((t2 - u) * p1y + (u - t1) * p2y) * invT21
            val a3x = ((t3 - u) * p2x + (u - t2) * p3x) * invT32
            val a3y = ((t3 - u) * p2y + (u - t2) * p3y) * invT32

            val b1x = ((t2 - u) * a1x + (u - t0) * a2x) * invT20
            val b1y = ((t2 - u) * a1y + (u - t0) * a2y) * invT20
            val b2x = ((t3 - u) * a2x + (u - t1) * a3x) * invT31
            val b2y = ((t3 - u) * a2y + (u - t1) * a3y) * invT31

            val cx = ((t2 - u) * b1x + (u - t1) * b2x) * invT21
            val cy = ((t2 - u) * b1y + (u - t1) * b2y) * invT21
            buffer.add(cx, cy, w1 + (w2 - w1) * frac)
        }
        buffer.add(p2x, p2y, w2)
    }

    private fun buildRibbonOutline(
        xs: FloatArray,
        ys: FloatArray,
        widths: FloatArray,
        count: Int,
    ): FloatArray {
        val tx = FloatArray(count)
        val ty = FloatArray(count)
        computeTangents(xs, ys, count, tx, ty)

        val leftX = FloatArray(count)
        val leftY = FloatArray(count)
        val rightX = FloatArray(count)
        val rightY = FloatArray(count)
        for (i in 0 until count) {
            val nx = -ty[i]
            val ny = tx[i]
            val r = widths[i]
            leftX[i] = xs[i] + nx * r
            leftY[i] = ys[i] + ny * r
            rightX[i] = xs[i] - nx * r
            rightY[i] = ys[i] - ny * r
        }

        val interiorCount = (count - FLOAT_PAIR).coerceAtLeast(0)
        val totalVertices = (CAP_SEGMENTS + 1) * FLOAT_PAIR + interiorCount * FLOAT_PAIR
        val out = FloatArray(totalVertices * FLOAT_PAIR)
        var cursor = 0

        // Start round endcap from right[0] around -tangent[0] to left[0].
        cursor =
            appendCap(
                out = out,
                cursor = cursor,
                cx = xs[0],
                cy = ys[0],
                radius = widths[0],
                dirNx = ty[0],
                dirNy = -tx[0],
                dirTx = -tx[0],
                dirTy = -ty[0],
            )
        // Forward along left edge.
        for (i in 1 until count - 1) {
            out[cursor++] = leftX[i]
            out[cursor++] = leftY[i]
        }
        // End round endcap from left[last] around +tangent[last] to right[last].
        val last = count - 1
        cursor =
            appendCap(
                out = out,
                cursor = cursor,
                cx = xs[last],
                cy = ys[last],
                radius = widths[last],
                dirNx = -ty[last],
                dirNy = tx[last],
                dirTx = tx[last],
                dirTy = ty[last],
            )
        // Backward along right edge.
        for (i in count - FLOAT_PAIR downTo 1) {
            out[cursor++] = rightX[i]
            out[cursor++] = rightY[i]
        }
        return out
    }

    @Suppress("LongParameterList")
    private fun appendCap(
        out: FloatArray,
        cursor: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        dirNx: Float,
        dirNy: Float,
        dirTx: Float,
        dirTy: Float,
    ): Int {
        var idx = cursor
        for (k in 0..CAP_SEGMENTS) {
            val c = CAP_COS[k]
            val s = CAP_SIN[k]
            out[idx++] = cx + (dirNx * c + dirTx * s) * radius
            out[idx++] = cy + (dirNy * c + dirTy * s) * radius
        }
        return idx
    }

    private fun computeTangents(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        outTx: FloatArray,
        outTy: FloatArray,
    ) {
        for (i in 0 until count) {
            val dx: Float
            val dy: Float
            when (i) {
                0 -> {
                    dx = xs[1] - xs[0]
                    dy = ys[1] - ys[0]
                }
                count - 1 -> {
                    dx = xs[i] - xs[i - 1]
                    dy = ys[i] - ys[i - 1]
                }
                else -> {
                    val inDx = xs[i] - xs[i - 1]
                    val inDy = ys[i] - ys[i - 1]
                    val inLen = hypot(inDx, inDy)
                    val outDx = xs[i + 1] - xs[i]
                    val outDy = ys[i + 1] - ys[i]
                    val outLen = hypot(outDx, outDy)
                    val sumX =
                        (if (inLen > TANGENT_EPSILON) inDx / inLen else 0f) +
                            (if (outLen > TANGENT_EPSILON) outDx / outLen else 0f)
                    val sumY =
                        (if (inLen > TANGENT_EPSILON) inDy / inLen else 0f) +
                            (if (outLen > TANGENT_EPSILON) outDy / outLen else 0f)
                    if (hypot(sumX, sumY) > TANGENT_EPSILON) {
                        dx = sumX
                        dy = sumY
                    } else {
                        dx = outDx
                        dy = outDy
                    }
                }
            }
            val len = hypot(dx, dy)
            if (len > TANGENT_EPSILON) {
                outTx[i] = dx / len
                outTy[i] = dy / len
            } else if (i > 0) {
                outTx[i] = outTx[i - 1]
                outTy[i] = outTy[i - 1]
            } else {
                outTx[i] = 1f
                outTy[i] = 0f
            }
        }
    }

    private fun packInterleaved(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
    ): FloatArray {
        val out = FloatArray(count * FLOAT_PAIR)
        var cursor = 0
        for (i in 0 until count) {
            out[cursor++] = xs[i]
            out[cursor++] = ys[i]
        }
        return out
    }

    private fun computeBoundsFromPoints(
        points: FloatArray,
        padding: Float,
    ): InkBoundingBox? {
        if (points.isEmpty()) return null
        var xMin = Float.POSITIVE_INFINITY
        var yMin = Float.POSITIVE_INFINITY
        var xMax = Float.NEGATIVE_INFINITY
        var yMax = Float.NEGATIVE_INFINITY
        var i = 0
        while (i < points.size) {
            val x = points[i]
            val y = points[i + 1]
            if (x < xMin) xMin = x
            if (x > xMax) xMax = x
            if (y < yMin) yMin = y
            if (y > yMax) yMax = y
            i += FLOAT_PAIR
        }
        return InkBoundingBox(xMin - padding, yMin - padding, xMax + padding, yMax + padding)
    }
}
