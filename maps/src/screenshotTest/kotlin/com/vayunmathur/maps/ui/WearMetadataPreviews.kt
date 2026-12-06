package com.vayunmathur.maps.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.wearlink.maps.WearLineKind
import com.vayunmathur.library.wearlink.maps.WearMapLine
import com.vayunmathur.library.wearlink.maps.WearMapPoint
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.WearSavedPlace

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/** Fixed preview instant: 2026-11-25 14:41 UTC. */
private const val FIXED_NOW_MILLIS = 1795617660000L

// Berlin centre; geometry is quantized metres relative to it (see
// WearMapsProtocol: 2 m per unit, region radius 600 m = 300 units, so
// region-crossing roads span most of the +/-300 unit square).
private val fixtureSnapshot = WearMapSnapshot(
    generatedAtMillis = FIXED_NOW_MILLIS,
    centerLatE7 = 525200000,
    centerLonE7 = 134050000,
    lines = listOf(
        WearMapLine(kind = WearLineKind.ROAD, pts = listOf(-280, 0, -90, 0, 80, 10, 280, 10)),
        WearMapLine(kind = WearLineKind.ROAD, pts = listOf(0, -280, 0, -80, 10, 90, 10, 280)),
        WearMapLine(kind = WearLineKind.ROAD, pts = listOf(-280, -140, -40, -130, 160, -120, 280, -120)),
        WearMapLine(kind = WearLineKind.ROAD, pts = listOf(-140, -280, -130, -40, -120, 160, -120, 280)),
        WearMapLine(kind = WearLineKind.PATH, pts = listOf(-280, 180, -60, 120, 120, 60, 280, 40)),
        WearMapLine(
            kind = WearLineKind.WATER, closed = true,
            pts = listOf(150, 150, 260, 150, 260, 240, 150, 240, 150, 150),
        ),
        WearMapLine(
            kind = WearLineKind.BUILDING, closed = true,
            pts = listOf(-240, 60, -190, 60, -190, 110, -240, 110, -240, 60),
        ),
        WearMapLine(
            kind = WearLineKind.BUILDING, closed = true,
            pts = listOf(60, -240, 120, -240, 120, -190, 60, -190, 60, -240),
        ),
    ),
    points = listOf(WearMapPoint(name = "Cafe", dx = 40, dy = 30)),
    saved = listOf(
        WearSavedPlace(name = "Home", latE7 = 525210000, lonE7 = 134060000),
        WearSavedPlace(name = "Office", latE7 = 525180000, lonE7 = 134020000),
    ),
)

private val fixtureRoute = WearRouteState(
    active = true,
    destinationName = "Central Station",
    routeOriginLatE7 = 525200000,
    routeOriginLonE7 = 134050000,
    routePts = listOf(0, -200, 0, -60, 5, 40, 10, 160),
    nextText = "Turn left",
    distanceToNextM = 120,
    distanceRemainingM = 1800,
)

/**
 * Store listing images for the watch experience of `:maps` — the map
 * only. The capture renders the real Canvas vector renderer over a
 * literal snapshot fixture spanning the region, as a phone snapshot
 * does. `./gradlew :maps:metadata` copies renders into
 * `metadata_data/photos/maps/wear/`.
 */
class WearMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-map-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1MapRound() {
        RoundPreview {
            WearMapContent(
                snapshot = fixtureSnapshot, route = fixtureRoute,
                position = WearPosition(latE7 = 525200000, lonE7 = 134050000, bearingDeg = 90),
            )
        }
    }
}

/** Round-watch framing: clip Layoutlib's rectangular canvas to the watch shape. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    MaterialTheme {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
    }
}
