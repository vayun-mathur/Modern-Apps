package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import com.vayunmathur.astronomy.domain.projection.GesturePanGate
import com.vayunmathur.astronomy.domain.projection.StereographicProjection
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.domain.projection.pannedBy
import com.vayunmathur.astronomy.domain.projection.zoomedAbout
import com.vayunmathur.astronomy.platform.VisibleDeepSky
import com.vayunmathur.astronomy.platform.VisibleMoon
import com.vayunmathur.astronomy.platform.VisiblePlanet
import com.vayunmathur.astronomy.platform.VisibleSatellite
import com.vayunmathur.astronomy.platform.VisibleSky
import com.vayunmathur.astronomy.platform.VisibleStar
import com.vayunmathur.astronomy.platform.VisibleSun
import kotlin.math.sqrt

/**
 * The sky canvas's transform gestures: one handler reports pinch and pan
 * together, so the channels are separated here. The zoom factor always
 * applies; the pan delta is gated behind the touch slop (see
 * [GesturePanGate]).
 *
 * While the device orientation drives the center ([followsDeviceOrientation]),
 * zoom alone changes only the field of view through [onFovChange] — the
 * center shift `zoomedAbout` computes to keep the centroid's sky point
 * fixed is discarded, because the sensors own the center — and only a pan
 * that crosses the slop is reported through [onViewChange] as a manual
 * view, taking manual control. Once manual, zoom and pan both apply to the
 * manual view exactly as the projection computes them.
 *
 * A second observer resets [panGate] whenever no pointer is down: this
 * Compose version's `detectTransformGestures` has no gesture start/end
 * hooks, and a moment with no pointer down is the boundary between
 * gestures.
 */
internal fun Modifier.skyViewGestures(
    panGate: GesturePanGate,
    viewState: () -> ViewState,
    followsDeviceOrientation: () -> Boolean,
    onFovChange: ((Float) -> Unit)?,
    onViewChange: (ViewState) -> Unit,
): Modifier =
    this
        .pointerInput(Unit) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                val start = viewState()
                var zoomed = start
                if (zoom != 1f) zoomed = zoomed.zoomedAbout(centroid, zoom)
                if (followsDeviceOrientation()) {
                    val panToApply = panGate.consumePan(pan)
                    if (panToApply != Offset.Zero) {
                        // Deliberate pan: zoom and the released pan together
                        // become the manual view.
                        val transformed = zoomed.pannedBy(panToApply)
                        if (transformed != start) onViewChange(transformed)
                    } else if (zoomed.fovDeg != start.fovDeg) {
                        if (onFovChange != null) {
                            onFovChange(zoomed.fovDeg)
                        } else {
                            onViewChange(start.copy(fovDeg = zoomed.fovDeg))
                        }
                    }
                } else {
                    var transformed = zoomed
                    if (pan != Offset.Zero) transformed = transformed.pannedBy(pan)
                    if (transformed != start) onViewChange(transformed)
                }
            }
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.none { it.pressed }) panGate.beginGesture()
                }
            }
        }

/**
 * Single-finger tap hit-testing over projected sky objects. First tap selects/highlights
 * an object; a second tap on the already-selected object opens its detail page.
 */
internal fun Modifier.skyTapHitTesting(
    visibleSky: VisibleSky,
    projection: StereographicProjection,
    projectedStars: List<Triple<VisibleStar, Offset, Double>>,
    projectedPlanets: List<Pair<VisiblePlanet, Offset>>,
    projectedDeep: List<Pair<VisibleDeepSky, Offset>>,
    projectedSatellites: List<Pair<VisibleSatellite, Offset>> = emptyList(),
    sunProj: Pair<VisibleSun, Offset?>?,
    moonProj: Pair<VisibleMoon, Offset?>?,
    selectedId: () -> String?,
    showPlanets: () -> Boolean,
    showSatellites: () -> Boolean = { true },
    onObjectTap: (String) -> Unit,
    onObjectOpen: (String) -> Unit,
    onTap: (Offset) -> Unit,
): Modifier =
    pointerInput(
        visibleSky,
        projection,
        projectedStars,
        projectedPlanets,
        projectedDeep,
        projectedSatellites,
        sunProj,
        moonProj,
    ) {
        awaitPointerEventScope {
            // A tap is a single finger that stays put: a drag/pinch release selects nothing.
            var downPos: Offset? = null
            var multiTouch = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.pressed }) {
                    if (event.changes.count { it.pressed } > 1) multiTouch = true
                    if (downPos == null) {
                        downPos = event.changes.firstOrNull { it.pressed }?.position
                    }
                }
                val change = event.changes.firstOrNull() ?: continue
                if (!change.pressed && change.previousPressed) {
                    val pos = change.position
                    val startPos = downPos
                    val movedPx =
                        startPos?.let { offsetDistance(pos, it) } ?: Float.POSITIVE_INFINITY
                    val wasTap = !multiTouch && movedPx < TAP_SLOP_PX
                    downPos = null
                    multiTouch = false
                    if (!wasTap) continue

                    val hitId =
                        hitTestSkyObject(
                            pos = pos,
                            showPlanets = showPlanets(),
                            showSatellites = showSatellites(),
                            projectedPlanets = projectedPlanets,
                            projectedSatellites = projectedSatellites,
                            projectedStars = projectedStars,
                            projectedDeep = projectedDeep,
                            sunOffset = sunProj?.second,
                            moonOffset = moonProj?.second,
                        )
                    if (hitId != null) {
                        if (hitId == selectedId()) onObjectOpen(hitId) else onObjectTap(hitId)
                    } else {
                        onTap(pos)
                    }
                }
            }
        }
    }

private fun hitTestSkyObject(
    pos: Offset,
    showPlanets: Boolean,
    showSatellites: Boolean,
    projectedPlanets: List<Pair<VisiblePlanet, Offset>>,
    projectedSatellites: List<Pair<VisibleSatellite, Offset>>,
    projectedStars: List<Triple<VisibleStar, Offset, Double>>,
    projectedDeep: List<Pair<VisibleDeepSky, Offset>>,
    sunOffset: Offset?,
    moonOffset: Offset?,
): String? {
    val hitSatellite =
        if (showSatellites) {
            projectedSatellites
                .minByOrNull { (_, off) -> offsetDistance(off, pos) }
                ?.takeIf { (_, off) -> offsetDistance(off, pos) < SATELLITE_HIT_PX }
                ?.let { "SAT_${it.first.entry.noradId}" }
        } else {
            null
        }
    val hitPlanet =
        if (showPlanets) {
            projectedPlanets
                .firstOrNull { (_, off) -> offsetDistance(off, pos) < PLANET_HIT_PX }
                ?.let { "PLANET_${it.first.id}" }
        } else {
            null
        }
    val hitStar =
        projectedStars
            .minByOrNull { (_, off, _) -> offsetDistance(off, pos) }
            ?.takeIf { (_, off, _) -> offsetDistance(off, pos) < STAR_HIT_PX }
            ?.let { "STAR_${it.first.star.id}" }
    val hitDeep =
        projectedDeep
            .firstOrNull { (_, off) -> offsetDistance(off, pos) < DEEP_SKY_HIT_PX }
            ?.first
            ?.obj
            ?.id
    val hitSolarBody =
        when {
            showPlanets && sunOffset != null && offsetDistance(sunOffset, pos) < SOLAR_BODY_HIT_PX -> "SUN"
            showPlanets && moonOffset != null && offsetDistance(moonOffset, pos) < SOLAR_BODY_HIT_PX -> "MOON"
            else -> null
        }
    return hitSatellite ?: hitPlanet ?: hitStar ?: hitDeep ?: hitSolarBody
}

private fun offsetDistance(
    a: Offset,
    b: Offset,
): Float {
    val dx = a.x - b.x
    val dy = a.y - b.y
    return sqrt(dx * dx + dy * dy)
}

/** A release further than this from its touch-down is a drag/pinch ending, not a tap. */
private const val TAP_SLOP_PX = 24f
private const val SATELLITE_HIT_PX = 48f
private const val PLANET_HIT_PX = 48f
private const val STAR_HIT_PX = 36f
private const val DEEP_SKY_HIT_PX = 40f
private const val SOLAR_BODY_HIT_PX = 40f
