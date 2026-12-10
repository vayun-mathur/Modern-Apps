package com.vayunmathur.maps.domain

import com.vayunmathur.library.wearlink.maps.WearLineKind
import com.vayunmathur.library.wearlink.maps.WearMapLine
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.wearDequantize
import com.vayunmathur.library.wearlink.maps.wearMetersEast
import com.vayunmathur.library.wearlink.maps.wearMetersNorth

/**
 * Pure north-up projection for the watch Canvas renderer.
 *
 * Coordinates are metres east/north of the snapshot centre. The view is
 * centred on [centerEastM]/[centerNorthM] (the snapshot centre, or the
 * user when following), scaled so the snapshot radius fits the smaller
 * viewport dimension, plus a pan offset in metres. North is up:
 * positive north metres map to smaller screen y. Rotation is not done
 * in v1 (a single Canvas rotate would make it cheap; labels/legibility
 * keep v1 north-up — see module AGENTS.md).
 */
data class WearMapProjection(
    val viewportWidthPx: Float,
    val viewportHeightPx: Float,
    val radiusM: Int,
    val centerEastM: Double = 0.0,
    val centerNorthM: Double = 0.0,
    val panEastM: Double = 0.0,
    val panNorthM: Double = 0.0,
    val zoom: Double = 1.0,
) {
    /** Pixels per metre: radius fits half the smaller viewport side, times [zoom]. */
    val pixelsPerMeter: Double
        get() = (minOf(viewportWidthPx, viewportHeightPx) / 2.0 / radiusM.coerceAtLeast(1)) * zoom

    /** Screen (x, y) in pixels for metres east/north of the snapshot centre. */
    fun project(eastM: Double, northM: Double): Pair<Float, Float> {
        val x = viewportWidthPx / 2.0 + (eastM - centerEastM + panEastM) * pixelsPerMeter
        val y = viewportHeightPx / 2.0 - (northM - centerNorthM + panNorthM) * pixelsPerMeter
        return x.toFloat() to y.toFloat()
    }

    /** Inverse of [project]: metres east/north under a screen point. */
    fun unproject(xPx: Float, yPx: Float): Pair<Double, Double> {
        val ppm = pixelsPerMeter
        if (!ppm.isFinite() || ppm <= 0.0) return (centerEastM - panEastM) to (centerNorthM - panNorthM)
        val east = (xPx - viewportWidthPx / 2.0) / ppm + centerEastM - panEastM
        val north = (viewportHeightPx / 2.0 - yPx) / ppm + centerNorthM - panNorthM
        return east to north
    }

    /** True when metres (e/n) fall inside the snapshot square. */
    fun insideRegion(eastM: Double, northM: Double): Boolean =
        kotlin.math.abs(eastM) <= radiusM && kotlin.math.abs(northM) <= radiusM
}

/** Metres east/north of a snapshot's centre for an absolute E7 position. */
fun wearOffsetInSnapshot(snapshot: WearMapSnapshot, latE7: Int, lonE7: Int): Pair<Double, Double> {
    val originLat = snapshot.centerLatE7 / 1e7
    val originLon = snapshot.centerLonE7 / 1e7
    return wearMetersEast(originLat, originLon, lonE7 / 1e7) to
        wearMetersNorth(originLat, latE7 / 1e7)
}

/** Metres east/north of a snapshot's centre for a route-overlay point (route origin + quantized). */
fun wearRoutePointInSnapshot(
    snapshot: WearMapSnapshot,
    route: WearRouteState,
    dxUnits: Int,
    dyUnits: Int,
): Pair<Double, Double> {
    val snapshotLat = snapshot.centerLatE7 / 1e7
    val snapshotLon = snapshot.centerLonE7 / 1e7
    val routeLat = route.routeOriginLatE7 / 1e7
    val routeLon = route.routeOriginLonE7 / 1e7
    val originEast = wearMetersEast(snapshotLat, snapshotLon, routeLon)
    val originNorth = wearMetersNorth(snapshotLat, routeLat)
    val cosRoute = kotlin.math.cos(Math.toRadians(routeLat))
    val eastScale = if (kotlin.math.abs(cosRoute) > 1e-6) {
        kotlin.math.cos(Math.toRadians(snapshotLat)) / cosRoute
    } else {
        1.0
    }
    return (originEast + wearDequantize(dxUnits) * eastScale) to (originNorth + wearDequantize(dyUnits))
}

/** Route overlay lifecycle: an inactive state clears the overlay; an active one replaces it. */
fun wearApplyRouteState(current: WearRouteState?, incoming: WearRouteState): WearRouteState? =
    if (incoming.active) incoming else null

/**
 * Snapshot lines the renderer may draw as basemap. A [WearLineKind.ROUTE]
 * line baked into a snapshot is never drawn: the live [WearRouteState] is
 * the sole route source, so the explicit clear (`active=false`, which
 * leaves the persisted snapshot untouched) and any reroute (a new overlay
 * over an older snapshot) can never leave a stale route on the map.
 */
fun wearBasemapLines(snapshot: WearMapSnapshot): List<WearMapLine> =
    snapshot.lines.filter { it.kind != WearLineKind.ROUTE }
