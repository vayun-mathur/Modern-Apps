package com.vayunmathur.astronomy.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.domain.projection.GesturePanGate
import com.vayunmathur.astronomy.domain.projection.StereographicProjection
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.domain.projection.projectAll
import com.vayunmathur.astronomy.platform.TrajectoryPoint
import com.vayunmathur.astronomy.platform.VisibleSky
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.vayunmathur.library.log.Log as MaLog

@Composable
fun SkyCanvas(
    visibleSky: VisibleSky,
    viewState: ViewState,
    showConstellationLines: Boolean,
    modifier: Modifier = Modifier,
    showConstellationArt: Boolean = false,
    showGrid: Boolean,
    showDeepSky: Boolean,
    showPlanets: Boolean,
    showSatellites: Boolean = true,
    transparentBackground: Boolean = false,
    trajectory: List<TrajectoryPoint> = emptyList(),
    selectedId: String? = null,
    selectedLabel: String? = null,
    /** True while the center follows device orientation: zoom stays zoom-only, pan takes manual control. */
    followsDeviceOrientation: Boolean = false,
    /** Reports a zoom-only field-of-view change; never takes manual control. */
    onFovChange: ((Float) -> Unit)? = null,
    /** Reports the absolute view a pan gesture computed through the projection. */
    onViewChange: (ViewState) -> Unit,
    onTap: (Offset) -> Unit,
    onObjectTap: (String) -> Unit,
    onObjectOpen: (String) -> Unit = onObjectTap,
) {
    val textMeasurer = rememberTextMeasurer()
    val projection = remember(viewState) { StereographicProjection(viewState) }
    val sunLabel = stringResource(R.string.planet_sun)
    val moonLabel = stringResource(R.string.planet_moon)
    val fovRounded = viewState.fovDeg.roundToInt()
    val selectedDisplay = selectedLabel ?: selectedId
    val canvasDescription =
        if (selectedDisplay != null) {
            stringResource(R.string.sky_map_selected_description, selectedDisplay, fovRounded)
        } else {
            stringResource(R.string.sky_map_description, fovRounded)
        }

    val context = LocalContext.current
    // Constellation-art bitmaps are decoded off the main thread on demand so draw() never blocks on I/O.
    val artCache = remember { mutableStateMapOf<String, Bitmap?>() }
    val artImages =
        remember(showConstellationArt, visibleSky.art) {
            if (showConstellationArt) visibleSky.art.map { it.image }.distinct() else emptyList()
        }
    LaunchedEffect(artImages, context) {
        if (artImages.isEmpty()) return@LaunchedEffect
        for (imageName in artImages) {
            if (artCache.containsKey(imageName)) continue
            val decoded =
                withContext(Dispatchers.IO) {
                    try {
                        context.assets
                            .open("constellation_art/$imageName")
                            .use { BitmapFactory.decodeStream(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Exception) {
                        MaLog.error(SKY_CANVAS_TAG, "Failed to decode constellation art '$imageName'", expected)
                        null
                    }
                }
            artCache[imageName] = decoded
        }
    }
    DisposableEffect(Unit) {
        onDispose { artCache.clear() }
    }

    val artPaint =
        remember {
            // Stellarium art is on black; additive blend makes black vanish.
            android.graphics.Paint().apply {
                isFilterBitmap = true
                isAntiAlias = true
                alpha = 130
                blendMode = android.graphics.BlendMode.PLUS
            }
        }

    val currentSelectedId by rememberUpdatedState(selectedId)
    val currentShowPlanets by rememberUpdatedState(showPlanets)
    val currentShowSatellites by rememberUpdatedState(showSatellites)
    val currentOnObjectTap by rememberUpdatedState(onObjectTap)
    val currentOnObjectOpen by rememberUpdatedState(onObjectOpen)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentViewState by rememberUpdatedState(viewState)
    val currentOnViewChange by rememberUpdatedState(onViewChange)
    val currentOnFovChange by rememberUpdatedState(onFovChange)
    val currentFollowsDeviceOrientation by rememberUpdatedState(followsDeviceOrientation)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val panGate = remember(touchSlop) { GesturePanGate(touchSlop) }
    val currentPanGate by rememberUpdatedState(panGate)

    val projectedStars =
        remember(visibleSky.stars, projection) {
            // Stars are the largest list; batch-project them and zip back positionally.
            val projected = projectAll(viewState, visibleSky.stars.map { it.altAz })
            visibleSky.stars.mapIndexedNotNull { i, vs ->
                projected[i]?.let { Triple(vs, it, vs.star.mag) }
            }
        }
    val projectedPlanets =
        remember(visibleSky.planets, projection) {
            visibleSky.planets.mapNotNull { vp -> projection.project(vp.altAz)?.let { vp to it } }
        }
    val projectedDeep =
        remember(visibleSky.deepSky, projection) {
            visibleSky.deepSky.mapNotNull { vd -> projection.project(vd.altAz)?.let { vd to it } }
        }
    val projectedSatellites =
        remember(visibleSky.satellites, projection) {
            visibleSky.satellites
                .filter { it.state.altAz.altRad >= 0.0 }
                .mapNotNull { vs -> projection.project(vs.state.altAz)?.let { vs to it } }
        }
    val sunProj = remember(visibleSky.sun, projection) { visibleSky.sun?.let { it to projection.project(it.altAz) } }
    val moonProj = remember(visibleSky.moon, projection) { visibleSky.moon?.let { it to projection.project(it.altAz) } }
    val trajectoryProjected =
        remember(trajectory, projection) {
            trajectory.mapNotNull { tp -> projection.project(tp.altAz)?.let { off -> off to tp } }
        }

    Canvas(
        modifier =
            modifier
                .fillMaxSize()
                .semantics { contentDescription = canvasDescription }
                .skyViewGestures(
                    panGate = currentPanGate,
                    viewState = { currentViewState },
                    followsDeviceOrientation = { currentFollowsDeviceOrientation },
                    onFovChange = currentOnFovChange,
                    onViewChange = currentOnViewChange,
                ).skyTapHitTesting(
                    visibleSky = visibleSky,
                    projection = projection,
                    projectedStars = projectedStars,
                    projectedPlanets = projectedPlanets,
                    projectedDeep = projectedDeep,
                    projectedSatellites = projectedSatellites,
                    sunProj = sunProj,
                    moonProj = moonProj,
                    selectedId = { currentSelectedId },
                    showPlanets = { currentShowPlanets },
                    showSatellites = { currentShowSatellites },
                    onObjectTap = { currentOnObjectTap(it) },
                    onObjectOpen = { currentOnObjectOpen(it) },
                    onTap = { currentOnTap(it) },
                ),
    ) {
        if (!transparentBackground) drawRect(Color(0xFF020617))

        if (showGrid) drawGrid(projection)
        drawHorizon(projection)

        // Constellation figure art, draped over the sphere: each image is warped
        // through a subdivided mesh so its interior follows the same projection as
        // the stars (not a flat triangle), keeping it glued to the stars on pan.
        if (showConstellationArt) {
            visibleSky.art.forEach { art ->
                if (art.anchors.size < 3) return@forEach
                if (art.anchors.none { projection.project(it.altAz) != null }) return@forEach
                val bmp = artCache[art.image] ?: return@forEach
                drawConstellationArt(projection, bmp, art, artPaint)
            }
        }

        if (showConstellationLines) {
            val starMap = projectedStars.associate { (vs, off, _) -> vs.star.id to off }
            visibleSky.constellations.forEach { const ->
                var sx = 0f
                var sy = 0f
                var n = 0
                const.segments.forEach { seg ->
                    if (seg.size < 2) return@forEach
                    val a = seg[0]
                    val b = seg[1]
                    val oa = starMap[a] ?: return@forEach
                    val ob = starMap[b] ?: return@forEach
                    drawLine(Color(0x66FFFFFF), oa, ob, 1f)
                    sx += oa.x + ob.x
                    sy += oa.y + ob.y
                    n += 2
                }
                // Label the constellation near the centroid of its drawn stars.
                if (n > 0) {
                    drawText(
                        textMeasurer,
                        const.name,
                        topLeft = Offset(sx / n, sy / n),
                        style = TextStyle(Color(0x99B0C4FF), fontSize = 11.sp),
                    )
                }
            }
        }

        if (trajectoryProjected.size > 1) {
            if (selectedId?.startsWith("SAT_") == true) {
                drawSatelliteArc(trajectoryProjected.map { it.first })
            } else {
                val path = Path()
                var first = true
                trajectoryProjected.forEach { (off, _) ->
                    if (first) {
                        path.moveTo(off.x, off.y)
                        first = false
                    } else {
                        path.lineTo(off.x, off.y)
                    }
                }
                drawPath(path, Color(0x88FFEB3B), style = Stroke(2f))
            }
        }

        if (showDeepSky) drawDeepSkyObjects(projectedDeep, textMeasurer)

        projectedStars.forEach { (vs, off, mag) ->
            val alpha = ((6.5 - mag) / 6.5).coerceIn(0.15, 1.0).toFloat()
            val col = bvToColor(vs.star.bv).copy(alpha = alpha)
            val r = starRadius(mag)
            drawCircle(col, r, off)
            if (mag < 1.0) drawCircle(col.copy(alpha = 0.2f), r * 2.2f, off)
        }

        // The "Planets, Sun & Moon" toggle hides the Sun and Moon with the planets.
        if (showPlanets) {
            drawSolarSystem(
                sunOffset = sunProj?.second,
                moonOffset = moonProj?.second,
                projectedPlanets = projectedPlanets,
                sunLabel = sunLabel,
                moonLabel = moonLabel,
                textMeasurer = textMeasurer,
            )
        }

        if (showSatellites) {
            drawSatellites(projectedSatellites, selectedId, viewState.fovDeg, textMeasurer)
        }

        if (selectedId != null) {
            val selOff =
                when {
                    selectedId == "SUN" && showPlanets -> sunProj?.second
                    selectedId == "MOON" && showPlanets -> moonProj?.second
                    selectedId.startsWith("PLANET_") && showPlanets ->
                        projectedPlanets
                            .firstOrNull {
                                it.first.id ==
                                    selectedId.removePrefix("PLANET_")
                            }?.second
                    selectedId.startsWith("SAT_") && showSatellites ->
                        projectedSatellites
                            .firstOrNull {
                                "SAT_${it.first.entry.noradId}" == selectedId
                            }?.second
                    selectedId.startsWith(
                        "STAR_",
                    ) -> projectedStars.firstOrNull { "STAR_${it.first.star.id}" == selectedId }?.second
                    else -> projectedDeep.firstOrNull { it.first.obj.id == selectedId }?.second
                }
            selOff?.let { drawCircle(Color.Yellow, 16f, it, style = Stroke(1.8f)) }
        }

        if (viewState.centerAltRad < Math.toRadians(60.0)) drawCardinalLabels(projection, textMeasurer)
    }
}

private const val SKY_CANVAS_TAG = "SkyCanvas"
