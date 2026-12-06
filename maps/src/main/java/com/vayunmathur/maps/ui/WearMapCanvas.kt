package com.vayunmathur.maps.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.wearlink.maps.WearLineKind
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.wearDequantize
import com.vayunmathur.maps.domain.WearMapProjection
import com.vayunmathur.maps.domain.wearBasemapLines
import com.vayunmathur.maps.domain.wearOffsetInSnapshot
import com.vayunmathur.maps.domain.wearRoutePointInSnapshot
import kotlin.math.cos
import kotlin.math.sin

private val LandColor = Color(0xFF101613)
private val WaterColor = Color(0xFF1D4E6B)
private val BuildingColor = Color(0xFF394149)
private val RoadColor = Color(0xFF9AA3AD)
private val PathColor = Color(0xFF6E7B6E)
private val RouteColor = Color(0xFF4DA3FF)
private val PoiColor = Color(0xFFFFC46B)
private val SavedColor = Color(0xFF7EE081)
private val UserColor = Color(0xFF4DA3FF)

/**
 * Lightweight Canvas renderer for one phone-supplied vector snapshot:
 * no tile stack, no map library, no native renderer (the arm64-only
 * `libmap_renderer` cannot load on 32-bit watch userspace, and none is
 * needed) — just projected polylines/polygons, POI dots, the route
 * overlay and the user puck. North-up in v1.
 * Draw order: water/buildings (fills), roads/paths, route, points, user.
 * Follows the user when a position is known, else centres the snapshot.
 * A null snapshot still draws the map (land, puck, scale, north) so a
 * cold watch with nothing synced yet shows a map, not text.
 * All stroke/dot sizes are dp-based: the watch display is ~320 dpi, so
 * raw-pixel widths would render at half size and read as missing lines.
 */
@Composable
fun WearMapCanvas(
    snapshot: WearMapSnapshot?,
    route: WearRouteState?,
    position: WearPosition?,
) {
    Canvas(Modifier.fillMaxSize()) {
        val radiusM = snapshot?.radiusM?.takeIf { it > 0 } ?: WearMapsProtocol.REGION_RADIUS_M
        val userOffset = if (snapshot != null) {
            position?.let { wearOffsetInSnapshot(snapshot, it.latE7, it.lonE7) }
        } else {
            null
        }
        val projection = WearMapProjection(
            viewportWidthPx = size.width,
            viewportHeightPx = size.height,
            radiusM = radiusM,
            centerEastM = userOffset?.first ?: 0.0,
            centerNorthM = userOffset?.second ?: 0.0,
        )
        drawRect(LandColor)
        fun pathOf(flat: List<Int>, close: Boolean, toMetres: (Int, Int) -> Pair<Double, Double>): Path {
            val path = Path()
            for (i in flat.indices step 2) {
                if (i + 1 >= flat.size) break
                val (east, north) = toMetres(flat[i], flat[i + 1])
                val (x, y) = projection.project(east, north)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (close) path.close()
            return path
        }
        if (snapshot != null) {
            val snapshotPts = { dx: Int, dy: Int -> wearDequantize(dx) to wearDequantize(dy) }
            // Basemap only: a ROUTE line baked into the snapshot is not drawn —
            // the live route overlay below is the sole route source, so a
            // cleared or superseded route cannot linger on the map.
            val basemapLines = wearBasemapLines(snapshot)
            // Fills first, then strokes in kind-priority order.
            for (line in basemapLines.filter { it.closed }) {
                val color = if (line.kind == WearLineKind.WATER) WaterColor else BuildingColor
                drawPath(pathOf(line.pts, close = true, snapshotPts), color)
            }
            for (kind in listOf(WearLineKind.WATER, WearLineKind.ROAD, WearLineKind.PATH)) {
                for (line in basemapLines.filter { !it.closed && it.kind == kind }) {
                    drawPath(
                        pathOf(line.pts, close = false, snapshotPts),
                        color = when (kind) {
                            WearLineKind.WATER -> WaterColor
                            WearLineKind.ROAD -> RoadColor
                            else -> PathColor
                        },
                        style = Stroke(
                            width = (if (kind == WearLineKind.ROAD) 3.dp else 2.dp).toPx(),
                            pathEffect = if (kind == WearLineKind.PATH) {
                                PathEffect.dashPathEffect(
                                    floatArrayOf(6.dp.toPx(), 6.dp.toPx()),
                                )
                            } else {
                                null
                            },
                        ),
                    )
                }
            }
            // Live route overlay (sole route source; see wearBasemapLines).
            if (route?.active == true && route.routePts.size >= 4) {
                val routePath = pathOf(route.routePts, close = false) { dx, dy ->
                    wearRoutePointInSnapshot(snapshot, route, dx, dy)
                }
                drawPath(routePath, Color.White, style = Stroke(width = 7.dp.toPx()))
                drawPath(routePath, RouteColor, style = Stroke(width = 5.dp.toPx()))
            }
            for (point in snapshot.points) {
                val (x, y) = projection.project(wearDequantize(point.dx), wearDequantize(point.dy))
                drawCircle(PoiColor, radius = 3.5.dp.toPx(), center = Offset(x, y))
            }
            for (place in snapshot.saved) {
                val (east, north) = wearOffsetInSnapshot(snapshot, place.latE7, place.lonE7)
                val (x, y) = projection.project(east, north)
                drawCircle(SavedColor, radius = 4.5.dp.toPx(), center = Offset(x, y))
            }
        }
        // User puck last, with a bearing cone when the phone reported one.
        val (ux, uy) = if (userOffset != null) {
            projection.project(userOffset.first, userOffset.second)
        } else {
            projection.project(0.0, 0.0)
        }
        val bearing = position?.bearingDeg ?: snapshot?.userBearingDeg ?: -1
        if (bearing >= 0) {
            val rad = Math.toRadians(bearing.toDouble())
            val coneLength = 26.dp.toPx()
            val cone = Path().apply {
                moveTo(ux, uy)
                lineTo(
                    ux + coneLength * sin(rad - 0.35).toFloat(),
                    uy - coneLength * cos(rad - 0.35).toFloat(),
                )
                lineTo(
                    ux + coneLength * sin(rad + 0.35).toFloat(),
                    uy - coneLength * cos(rad + 0.35).toFloat(),
                )
                close()
            }
            drawPath(cone, UserColor.copy(alpha = 0.35f))
        }
        drawCircle(Color.White, radius = 8.dp.toPx(), center = Offset(ux, uy))
        drawCircle(UserColor, radius = 6.dp.toPx(), center = Offset(ux, uy))
        // Scale bar and north marker on the centrelines, inset in dp so
        // neither sits in the bezel corners on round watches.
        val scalePx = (100.0 * projection.pixelsPerMeter).toFloat()
        val scaleY = size.height - 24.dp.toPx()
        drawLine(
            Color.White,
            Offset(size.width / 2f - scalePx / 2f, scaleY),
            Offset(size.width / 2f + scalePx / 2f, scaleY),
            strokeWidth = 3.dp.toPx(),
        )
        val northY = 20.dp.toPx()
        val northHalf = 7.dp.toPx()
        val north = Path().apply {
            moveTo(size.width / 2f, northY - northHalf)
            lineTo(size.width / 2f - northHalf, northY + northHalf)
            lineTo(size.width / 2f + northHalf, northY + northHalf)
            close()
        }
        drawPath(north, Color.White)
    }
}
