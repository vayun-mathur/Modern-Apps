package com.vayunmathur.astronomy.ui

import android.graphics.Paint
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.platform.VisibleSky
import com.vayunmathur.library.xr.platform.XrCapabilities
import com.vayunmathur.library.xr.ui.SpatialSphereHost
import kotlin.math.PI
import com.vayunmathur.library.log.Log as MaLog

/**
 * The 3D sky on headsets: the same [VisibleSky] the flat stereographic
 * canvas draws, textured onto a sphere that surrounds the user.
 *
 * The texture is an equirectangular unwrap of the sky (azimuth around,
 * altitude up), painted from each object's alt/az — the coordinates the
 * stereographic projection in `domain/projection/` consumes — so the
 * sphere and the panel can never disagree about where an object sits.
 * A GltfModel sphere was rejected: it needs a binary glTF asset plus a
 * material/texture binding path, while [SpatialSphereHost] wraps XR's
 * native sphere shape whose [Surface] takes the canvas directly.
 *
 * Rendered only while `isContent3dEnabled` (Full Space on a headset);
 * off XR the capability is false and this composes nothing, so phones,
 * watches, TVs and the screenshot previews are untouched. Every surface
 * operation is best-effort: a lost or invalid surface skips the frame
 * instead of crashing the sky screen.
 */
@Composable
fun SkySphere(
    visibleSky: VisibleSky,
    showSatellites: Boolean = true,
) {
    if (!XrCapabilities.current().isContent3dEnabled) return

    var surface by remember { mutableStateOf<Surface?>(null) }

    LaunchedEffect(visibleSky, showSatellites, surface) {
        surface?.let { drawSkyTexture(it, visibleSky, showSatellites) }
    }

    SpatialSphereHost(
        radius = SPHERE_RADIUS_DP.dp,
        onSurfaceCreated = { surface = it },
        onSurfaceDestroyed = { destroyed ->
            if (surface == destroyed) surface = null
        },
    )
}

/** Sphere radius in metres (the subspace Dp-to-metre scale): far enough to read as sky, inside clip range. */
private const val SPHERE_RADIUS_DP = 60

/**
 * Paints [sky] onto [surface] as an equirectangular texture: azimuth maps
 * to x across the full width, altitude maps to y with the zenith at the
 * top edge, the horizon across the middle and the nadir at the bottom.
 */
private fun drawSkyTexture(
    surface: Surface,
    sky: VisibleSky,
    showSatellites: Boolean,
) {
    runCatching {
        val canvas = surface.lockCanvas(null) ?: return
        try {
            val width = canvas.width.toFloat()
            val height = canvas.height.toFloat()
            canvas.drawColor(SKY_BACKGROUND_ARGB)

            val paint = Paint().apply { isAntiAlias = true }

            fun xFor(azRad: Double): Float = (azRad / (2.0 * PI)).toFloat() * width

            fun yFor(altRad: Double): Float = (0.5 - altRad / PI).toFloat() * height

            // Horizon ring, so up/down orientation survives on the sphere.
            paint.color = HORIZON_ARGB
            paint.strokeWidth = 2f
            val horizonY = yFor(0.0)
            canvas.drawLine(0f, horizonY, width, horizonY, paint)

            sky.stars.forEach { visible ->
                val alpha = ((6.5 - visible.star.mag) / 6.5).coerceIn(0.15, 1.0).toFloat()
                paint.color = bvToColor(visible.star.bv).copy(alpha = alpha).toArgb()
                canvas.drawCircle(
                    xFor(visible.altAz.azRad),
                    yFor(visible.altAz.altRad),
                    starRadius(visible.star.mag) * TEXTURE_STAR_SCALE,
                    paint,
                )
            }

            sky.sun?.let { sun ->
                paint.color = SUN_ARGB
                canvas.drawCircle(xFor(sun.altAz.azRad), yFor(sun.altAz.altRad), BODY_RADIUS_PX, paint)
            }
            sky.moon?.let { moon ->
                paint.color = MOON_ARGB
                canvas.drawCircle(xFor(moon.altAz.azRad), yFor(moon.altAz.altRad), BODY_RADIUS_PX, paint)
            }
            sky.planets.forEach { planet ->
                paint.color = planetColor(planet.id).toArgb()
                canvas.drawCircle(
                    xFor(planet.altAz.azRad),
                    yFor(planet.altAz.altRad),
                    PLANET_RADIUS_PX,
                    paint,
                )
            }
            if (showSatellites) {
                sky.satellites.forEach { sat ->
                    if (sat.state.altAz.altRad < 0.0) return@forEach
                    paint.color = if (sat.state.isSunlit) SAT_SUNLIT_ARGB else SAT_ECLIPSED_ARGB
                    val sx = xFor(sat.state.altAz.azRad)
                    val sy = yFor(sat.state.altAz.altRad)
                    canvas.drawCircle(sx, sy, SAT_RADIUS_PX, paint)
                }
            }
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }.onFailure { MaLog.debug(SKY_SPHERE_TAG, "Skipped 3D sky texture frame", it) }
}

private const val SKY_SPHERE_TAG = "SkySphere"

private val SKY_BACKGROUND_ARGB: Int = android.graphics.Color.rgb(2, 6, 23) // the flat canvas's sky colour

private const val HORIZON_ARGB: Int = 0x66FFFFFF

private val SUN_ARGB: Int = android.graphics.Color.rgb(255, 235, 59)

private val MOON_ARGB: Int = android.graphics.Color.rgb(211, 211, 211)

/** Stars are scaled up on the texture so they survive sphere minification. */
private const val TEXTURE_STAR_SCALE = 2.0f

private const val BODY_RADIUS_PX = 18f

private const val PLANET_RADIUS_PX = 10f

private const val SAT_RADIUS_PX = 8f

private val SAT_SUNLIT_ARGB: Int = android.graphics.Color.rgb(34, 211, 238)

private val SAT_ECLIPSED_ARGB: Int = android.graphics.Color.rgb(148, 163, 184)
