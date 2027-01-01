package com.vayunmathur.library.ink

import kotlin.math.sqrt

internal const val ERASER_HIT_RADIUS: Float = 20f
private const val HALF_WIDTH_DIVISOR = 2f

/**
 * Returns the index of the topmost [InkStroke] hit by a touch at ([touchX], [touchY])
 * within [hitRadius] plus half the stroke's brush width, or `null` if none is hit.
 *
 * Uses exact segment-distance hit-testing against the stroke's sampled centerline after
 * a fast bounding-box pre-check, so touching empty corners of a diagonal stroke's bounding
 * box never registers as a hit.
 */
fun findHitStrokeIndex(
    strokes: List<InkStroke>,
    touchX: Float,
    touchY: Float,
    hitRadius: Float = ERASER_HIT_RADIUS,
): Int? {
    for (index in strokes.indices.reversed()) {
        val stroke = strokes[index]
        val inputs = stroke.inputs
        if (inputs.isEmpty()) continue
        val box = stroke.computeBoundingBox()
        val inBox = box == null || box.contains(touchX, touchY, hitRadius)
        val threshold = hitRadius + stroke.brush.size / HALF_WIDTH_DIVISOR
        if (inBox && isStrokeHit(inputs, touchX, touchY, threshold)) {
            return index
        }
    }
    return null
}

/**
 * Index of the stroke the eraser at ([touchX], [touchY]) removes, or null.
 *
 * A stroke is hit only when the touch is within [hitRadius] of the ink itself:
 * the sampled centreline (segments between consecutive points, or the single point
 * of a dot stroke), widened by half the brush size. Among strokes actually hit,
 * the last (topmost-drawn) wins.
 */
internal fun eraserTargetIndex(
    pointSets: List<List<Pair<Float, Float>>>,
    brushSizes: List<Float>,
    touchX: Float,
    touchY: Float,
    hitRadius: Float = ERASER_HIT_RADIUS,
): Int? {
    var target: Int? = null
    pointSets.forEachIndexed { index, points ->
        if (points.isEmpty()) return@forEachIndexed
        val threshold = hitRadius + (brushSizes.getOrNull(index) ?: 0f) / HALF_WIDTH_DIVISOR
        val nearest =
            if (points.size == 1) {
                distanceBetween(touchX, touchY, points[0].first, points[0].second)
            } else {
                points.zipWithNext().minOf { (a, b) ->
                    distanceToSegment(touchX, touchY, a.first, a.second, b.first, b.second)
                }
            }
        if (nearest <= threshold) target = index
    }
    return target
}

private fun isStrokeHit(
    inputs: List<InkStrokeInput>,
    touchX: Float,
    touchY: Float,
    threshold: Float,
): Boolean {
    if (inputs.size == 1) {
        return distanceBetween(touchX, touchY, inputs[0].x, inputs[0].y) <= threshold
    }
    for (i in 0 until inputs.size - 1) {
        val a = inputs[i]
        val b = inputs[i + 1]
        if (distanceToSegment(touchX, touchY, a.x, a.y, b.x, b.y) <= threshold) {
            return true
        }
    }
    return false
}

private fun distanceBetween(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
): Float {
    val dx = x1 - x2
    val dy = y1 - y2
    return sqrt(dx * dx + dy * dy)
}

/** Distance from a point to segment (ax, ay)-(bx, by), clamped to its ends. */
private fun distanceToSegment(
    px: Float,
    py: Float,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float,
): Float {
    val abx = bx - ax
    val aby = by - ay
    val lengthSq = abx * abx + aby * aby
    val t =
        if (lengthSq == 0f) {
            0f
        } else {
            (((px - ax) * abx + (py - ay) * aby) / lengthSq).coerceIn(0f, 1f)
        }
    return distanceBetween(px, py, ax + t * abx, ay + t * aby)
}
