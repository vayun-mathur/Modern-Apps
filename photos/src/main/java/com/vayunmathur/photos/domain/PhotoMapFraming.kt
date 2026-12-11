package com.vayunmathur.photos.domain

import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.sin

/** Zoom for a single located photo (or one tight cluster): a neighbourhood, not a street. */
private const val SINGLE_POINT_ZOOM = 12.0

/** Deepest framing zoom: closer would fetch far more tiles than a photo overview needs. */
private const val MAX_FRAMING_ZOOM = 14.0

/** Shallowest framing zoom for a genuinely worldwide photo spread. */
private const val MIN_FRAMING_ZOOM = 2.0

/** Fraction of the viewport the framed bounds may fill; the rest is margin. */
private const val VIEWPORT_FILL = 0.85

/** Web-Mercator tile edge in logical pixels, matching the basemap's projection. */
private const val TILE_SIZE_DP = 512.0

/** Mercator runs out here; the renderer clamps to the same band. */
private const val MAX_MERCATOR_LATITUDE = 85.05112878

/**
 * The camera the Photos map opens on: framed on the located photos themselves.
 *
 * The map used to open on the library default — the whole world at (0, 0) —
 * so a cold open streamed whole-planet low-zoom tiles (the largest bodies in
 * the archive) before anything the user recognised could appear, and the
 * photo clusters sat as one chip on a world map. Framing on the photos makes
 * the first tile wave the handful of leaves around the photos instead.
 *
 * Returns null when there is nothing valid to frame (no located photos, or a
 * degenerate viewport), leaving the caller's camera wherever it is. A spread
 * crossing the antimeridian frames the short way across it.
 */
fun framedCameraPosition(
    points: List<GeoPoint>,
    viewportWidthDp: Double,
    viewportHeightDp: Double,
): CameraPosition? {
    val valid =
        points.filter {
            it.latitude.isFinite() &&
                it.longitude.isFinite() &&
                it.latitude in -90.0..90.0 &&
                it.longitude in -180.0..180.0
        }
    if (valid.isEmpty() || viewportWidthDp <= 0.0 || viewportHeightDp <= 0.0) return null

    val first = valid.first()
    if (valid.all { it.latitude == first.latitude && it.longitude == first.longitude }) {
        return CameraPosition(target = first, zoom = SINGLE_POINT_ZOOM)
    }

    // Longitude: frame the covering arc left by the largest empty gap, so a
    // spread straddling the antimeridian frames across it, not the long way
    // around the world.
    val sortedLons = valid.map { it.longitude }.sorted()
    var largestGap = -1.0
    var arcStart = sortedLons.first()
    for (i in sortedLons.indices) {
        val current = sortedLons[i]
        val next = if (i + 1 < sortedLons.size) sortedLons[i + 1] else sortedLons.first() + 360.0
        val gap = next - current
        if (gap > largestGap) {
            largestGap = gap
            arcStart = next
        }
    }
    val lonSpan = 360.0 - largestGap
    val centreLon = normalizeLongitude(arcStart + lonSpan / 2.0)

    val minLat = valid.minOf { it.latitude }.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
    val maxLat = valid.maxOf { it.latitude }.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
    // Centre in Mercator space, not latitude space, so both edges stay in frame.
    val centreLat = latitudeFromMercatorY((mercatorY(minLat) + mercatorY(maxLat)) / 2.0)

    // Zoom that fits both spans inside the viewport (with margin), in
    // Mercator world fractions: at zoom z the world is TILE_SIZE_DP * 2^z dp.
    val spanX = lonSpan / 360.0
    val spanY = mercatorY(minLat) - mercatorY(maxLat)
    val zoomX = if (spanX > 0.0) log2(viewportWidthDp * VIEWPORT_FILL / (TILE_SIZE_DP * spanX)) else Double.MAX_VALUE
    val zoomY = if (spanY > 0.0) log2(viewportHeightDp * VIEWPORT_FILL / (TILE_SIZE_DP * spanY)) else Double.MAX_VALUE
    val zoom = min(zoomX, zoomY).coerceIn(MIN_FRAMING_ZOOM, MAX_FRAMING_ZOOM)

    return CameraPosition(target = GeoPoint(centreLon, centreLat), zoom = zoom)
}

/** Mercator Y as a world fraction (0 at the north edge, 1 at the south). */
private fun mercatorY(latitude: Double): Double {
    val sinLat = sin(latitude * PI / 180.0)
    return 0.5 - ln((1 + sinLat) / (1 - sinLat)) / (4 * PI)
}

/** Inverse of [mercatorY]. */
private fun latitudeFromMercatorY(y: Double): Double {
    val n = PI - 2 * PI * y
    return kotlin.math.atan(kotlin.math.sinh(n)) * 180.0 / PI
}

private fun normalizeLongitude(longitude: Double): Double {
    var lon = longitude
    while (lon > 180.0) lon -= 360.0
    while (lon < -180.0) lon += 360.0
    return lon
}
