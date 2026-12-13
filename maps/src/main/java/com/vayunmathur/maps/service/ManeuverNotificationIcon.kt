package com.vayunmathur.maps.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import com.vayunmathur.maps.domain.RouteService.API.Maneuver
import com.vayunmathur.maps.ui.imageVector
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Renders a maneuver's Material vector to a white-on-transparent bitmap for
 * the navigation Live Update: the notification small icon and the
 * ProgressStyle tracker icon, so the status chip shows the next turn's arrow
 * beside its distance instead of a generic pin.
 *
 * The glyph comes from the same single table as the in-app banner
 * ([Maneuver.imageVector]); this file only rasterises it. Bitmaps are cached
 * per maneuver — a session reposts its notification on every guidance update
 * and must not re-rasterise each time.
 */
object ManeuverNotificationIcon {
    private const val BITMAP_PX = 96

    private val cache = mutableMapOf<Maneuver, Bitmap?>()

    /** White glyph bitmap for [maneuver], or null when it draws no icon. */
    fun bitmap(maneuver: Maneuver): Bitmap? {
        if (maneuver !in cache) cache[maneuver] = maneuver.imageVector()?.let(::render)
        return cache[maneuver]
    }

    private fun render(vector: ImageVector): Bitmap {
        val bitmap = Bitmap.createBitmap(BITMAP_PX, BITMAP_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scaleX = BITMAP_PX / vector.viewportWidth
        val scaleY = BITMAP_PX / vector.viewportHeight
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.FILL
        }
        drawGroup(vector.root, canvas, paint, scaleX, scaleY)
        return bitmap
    }

    private fun drawGroup(group: VectorGroup, canvas: Canvas, paint: Paint, scaleX: Float, scaleY: Float) {
        for (child in group) {
            when (child) {
                is VectorPath -> canvas.drawPath(buildPath(child.pathData, scaleX, scaleY), paint)
                is VectorGroup -> drawGroup(child, canvas, paint, scaleX, scaleY)
                is VectorNode -> Unit
            }
        }
    }

    private fun buildPath(nodes: List<PathNode>, scaleX: Float, scaleY: Float): Path {
        val path = Path()
        var cx = 0f
        var cy = 0f
        var startX = 0f
        var startY = 0f
        var lastCurveX = 0f
        var lastCurveY = 0f
        var lastWasCurve = false
        var lastQuadX = 0f
        var lastQuadY = 0f
        var lastWasQuad = false

        fun moveTo(x: Float, y: Float) {
            path.moveTo(x * scaleX, y * scaleY); cx = x; cy = y; startX = x; startY = y
            lastWasCurve = false; lastWasQuad = false
        }
        fun lineTo(x: Float, y: Float) {
            path.lineTo(x * scaleX, y * scaleY); cx = x; cy = y
            lastWasCurve = false; lastWasQuad = false
        }
        fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) {
            path.quadTo(x1 * scaleX, y1 * scaleY, x2 * scaleX, y2 * scaleY)
            cx = x2; cy = y2; lastQuadX = x1; lastQuadY = y1; lastWasQuad = true; lastWasCurve = false
        }
        fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            path.cubicTo(x1 * scaleX, y1 * scaleY, x2 * scaleX, y2 * scaleY, x3 * scaleX, y3 * scaleY)
            cx = x3; cy = y3; lastCurveX = x2; lastCurveY = y2; lastWasCurve = true; lastWasQuad = false
        }

        for (node in nodes) {
            when (node) {
                is PathNode.MoveTo -> moveTo(node.x, node.y)
                is PathNode.RelativeMoveTo -> moveTo(cx + node.dx, cy + node.dy)
                is PathNode.LineTo -> lineTo(node.x, node.y)
                is PathNode.RelativeLineTo -> lineTo(cx + node.dx, cy + node.dy)
                is PathNode.HorizontalTo -> lineTo(node.x, cy)
                is PathNode.RelativeHorizontalTo -> lineTo(cx + node.dx, cy)
                is PathNode.VerticalTo -> lineTo(cx, node.y)
                is PathNode.RelativeVerticalTo -> lineTo(cx, cy + node.dy)
                is PathNode.QuadTo -> quadTo(node.x1, node.y1, node.x2, node.y2)
                is PathNode.RelativeQuadTo -> quadTo(cx + node.dx1, cy + node.dy1, cx + node.dx2, cy + node.dy2)
                is PathNode.ReflectiveQuadTo -> {
                    val x1 = if (lastWasQuad) 2 * cx - lastQuadX else cx
                    val y1 = if (lastWasQuad) 2 * cy - lastQuadY else cy
                    quadTo(x1, y1, node.x, node.y)
                }
                is PathNode.RelativeReflectiveQuadTo -> {
                    val x1 = if (lastWasQuad) 2 * cx - lastQuadX else cx
                    val y1 = if (lastWasQuad) 2 * cy - lastQuadY else cy
                    quadTo(x1, y1, cx + node.dx, cy + node.dy)
                }
                is PathNode.CurveTo -> curveTo(node.x1, node.y1, node.x2, node.y2, node.x3, node.y3)
                is PathNode.RelativeCurveTo -> curveTo(
                    cx + node.dx1, cy + node.dy1, cx + node.dx2, cy + node.dy2, cx + node.dx3, cy + node.dy3,
                )
                is PathNode.ReflectiveCurveTo -> {
                    val x1 = if (lastWasCurve) 2 * cx - lastCurveX else cx
                    val y1 = if (lastWasCurve) 2 * cy - lastCurveY else cy
                    curveTo(x1, y1, node.x1, node.y1, node.x2, node.y2)
                }
                is PathNode.RelativeReflectiveCurveTo -> {
                    val x1 = if (lastWasCurve) 2 * cx - lastCurveX else cx
                    val y1 = if (lastWasCurve) 2 * cy - lastCurveY else cy
                    curveTo(x1, y1, cx + node.dx1, cy + node.dy1, cx + node.dx2, cy + node.dy2)
                }
                is PathNode.ArcTo -> arcTo(path, node, cx, cy, scaleX, scaleY).also { (nx, ny) ->
                    cx = nx; cy = ny; lastWasCurve = false; lastWasQuad = false
                }
                is PathNode.RelativeArcTo -> arcTo(
                    path,
                    PathNode.ArcTo(
                        node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta,
                        node.isMoreThanHalf, node.isPositiveArc, cx + node.arcStartDx, cy + node.arcStartDy,
                    ),
                    cx, cy, scaleX, scaleY,
                ).also { (nx, ny) -> cx = nx; cy = ny; lastWasCurve = false; lastWasQuad = false }
                is PathNode.Close -> {
                    path.close(); cx = startX; cy = startY; lastWasCurve = false; lastWasQuad = false
                }
            }
        }
        return path
    }

    /** Endpoint-to-centre arc conversion, delegated to [Path.arcTo] (rotation is 0 for Material icons). */
    private fun arcTo(path: Path, node: PathNode.ArcTo, x1: Float, y1: Float, scaleX: Float, scaleY: Float): Pair<Float, Float> {
        val x2 = node.arcStartX
        val y2 = node.arcStartY
        var rx = node.horizontalEllipseRadius
        var ry = node.verticalEllipseRadius
        if (x1 == x2 && y1 == y2) return x2 to y2
        if (rx == 0f || ry == 0f) {
            path.lineTo(x2 * scaleX, y2 * scaleY)
            return x2 to y2
        }
        // Scale radii up if too small for the chord (SVG arc algorithm).
        val dx = (x1 - x2) / 2f
        val dy = (y1 - y2) / 2f
        val lambda = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
        if (lambda > 1f) {
            val s = sqrt(lambda); rx *= s; ry *= s
        }
        val sign = if (node.isMoreThanHalf != node.isPositiveArc) 1f else -1f
        val numerator = rx * rx * ry * ry - rx * rx * dy * dy - ry * ry * dx * dx
        val denominator = rx * rx * dy * dy + ry * ry * dx * dx
        val co = sign * sqrt((numerator / denominator).coerceAtLeast(0f))
        val centerX = co * rx * dy / ry + (x1 + x2) / 2f
        val centerY = -co * ry * dx / rx + (y1 + y2) / 2f
        val startAngle = Math.toDegrees(atan2(((y1 - centerY) / ry).toDouble(), ((x1 - centerX) / rx).toDouble())).toFloat()
        val endAngle = Math.toDegrees(atan2(((y2 - centerY) / ry).toDouble(), ((x2 - centerX) / rx).toDouble())).toFloat()
        var sweep = endAngle - startAngle
        if (node.isPositiveArc && sweep < 0f) sweep += 360f
        if (!node.isPositiveArc && sweep > 0f) sweep -= 360f
        path.arcTo(
            RectF(
                (centerX - rx) * scaleX, (centerY - ry) * scaleY,
                (centerX + rx) * scaleX, (centerY + ry) * scaleY,
            ),
            startAngle, sweep,
        )
        return x2 to y2
    }
}
