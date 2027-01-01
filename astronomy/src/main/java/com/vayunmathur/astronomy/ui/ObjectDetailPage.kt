package com.vayunmathur.astronomy.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.engine.SatellitePropagator
import com.vayunmathur.astronomy.domain.engine.TimeEngine
import com.vayunmathur.astronomy.domain.engine.toDeg
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Composable
fun ObjectDetailPage(
    backStack: NavBackStack<Route>,
    viewModel: AstronomyViewModel,
    objectId: String,
) {
    val resources = LocalResources.current
    val visibleSky by viewModel.visibleSky.collectAsState()
    val riseSet by viewModel.riseSet.collectAsState()
    val satellitePasses by viewModel.satellitePasses.collectAsState()
    val trajectory by viewModel.trajectory.collectAsState()

    // Ensure rise/set and trajectory are computed for objectId even after process restoration.
    LaunchedEffect(objectId, viewModel) {
        if (viewModel.selectedObjectId.value != objectId) {
            viewModel.selectObject(objectId)
        }
    }

    val detail = remember(objectId, visibleSky, resources) { resolveDetail(resources, objectId, visibleSky, viewModel) }

    ObjectDetailScreen(
        backStack = backStack,
        detail = detail,
        objectId = objectId,
        riseSet = riseSet,
        satellitePasses = satellitePasses,
        hasTrajectory = trajectory.isNotEmpty(),
        timeZone = TimeZone.currentSystemDefault(),
    )
}

/** Resolved display properties for a single artificial satellite shown in detail UI. */
data class SatelliteDetailInfo(
    val noradId: Int,
    val altitudeKm: Double,
    val slantRangeKm: Double,
    val speedKmS: Double,
    val isSunlit: Boolean,
    val isVisible: Boolean,
    val epochDate: String,
    val isGeostationary: Boolean = false,
)

/** Resolved display properties for a single celestial object shown in detail UI. */
data class DetailInfo(
    val title: String,
    val subtitle: String,
    val raDeg: Double,
    val decDeg: Double,
    val altAz: Pair<Double, Double>?,
    val mag: Double?,
    val raDec: Pair<Double, Double>?,
    val extra: String?,
    val satellite: SatelliteDetailInfo? = null,
)

@OptIn(ExperimentalTime::class)
internal fun resolveDetail(
    resources: Resources,
    id: String,
    sky: com.vayunmathur.astronomy.platform.VisibleSky,
    vm: AstronomyViewModel,
): DetailInfo? {
    return when {
        id == "SUN" -> {
            val s = sky.sun ?: return null
            DetailInfo(
                resources.getString(R.string.planet_sun),
                resources.getString(R.string.object_type_star),
                s.raDec.raDeg,
                s.raDec.decDeg,
                s.altAz.altDeg to s.altAz.azDeg,
                -26.7,
                s.raDec.raRad to s.raDec.decRad,
                resources.getString(R.string.detail_distance_au, s.distanceAu.format(3)),
            )
        }
        id == "MOON" -> {
            val m = sky.moon ?: return null
            DetailInfo(
                resources.getString(R.string.planet_moon),
                com.vayunmathur.astronomy.domain.engine.LunarCalculator
                    .phaseName(m.phase),
                m.raDec.raDeg,
                m.raDec.decDeg,
                m.altAz.altDeg to m.altAz.azDeg,
                null,
                m.raDec.raRad to m.raDec.decRad,
                resources.getString(
                    R.string.detail_moon_info,
                    (m.illumination * 100).format(0),
                    m.ageDays.format(1),
                ),
            )
        }
        id.startsWith("PLANET_") -> {
            val pid = id.removePrefix("PLANET_")
            val p = sky.planets.firstOrNull { it.id == pid } ?: return null
            DetailInfo(
                p.name,
                resources.getString(R.string.search_result_planet),
                p.raDec.raDeg,
                p.raDec.decDeg,
                p.altAz.altDeg to p.altAz.azDeg,
                p.mag,
                p.raDec.raRad to p.raDec.decRad,
                resources.getString(R.string.detail_distance_au, p.distanceAu.format(3)),
            )
        }
        id.startsWith("STAR_") -> resolveStarDetail(resources, id, sky, vm)
        id.startsWith("SAT_") -> resolveSatelliteDetail(resources, id, sky, vm)
        else -> {
            val obj = vm.catalog.deepSky.firstOrNull { it.id == id } ?: return null
            val v = sky.deepSky.firstOrNull { it.obj.id == id }
            DetailInfo(
                listOf(obj.id, obj.name).filter { it.isNotBlank() }.joinToString(" "),
                obj.type.replaceFirstChar { it.uppercase() },
                obj.ra.toDeg(),
                obj.dec.toDeg(),
                v?.let { it.altAz.altDeg to it.altAz.azDeg },
                obj.mag,
                obj.ra to obj.dec,
                obj.sizeArcmin?.let { resources.getString(R.string.detail_size_arcmin, it.format(0)) },
            )
        }
    }
}

@OptIn(ExperimentalTime::class)
private fun resolveStarDetail(
    resources: Resources,
    id: String,
    sky: com.vayunmathur.astronomy.platform.VisibleSky,
    vm: AstronomyViewModel,
): DetailInfo? {
    val sid = id.removePrefix("STAR_").toIntOrNull() ?: return null
    val catalogStar = vm.catalog.stars.firstOrNull { it.id == sid }
    val s =
        sky.stars.firstOrNull { it.star.id == sid }
            ?: catalogStar?.let { projectCatalogStar(it, sky) }
            ?: return null
    return DetailInfo(
        s.star.properName
            ?: s.star.name
            ?: resources.getString(R.string.search_result_star_fallback, s.star.id.toString()),
        s.star.constellation ?: s.star.spectralClass ?: "",
        s.star.ra.toDeg(),
        s.star.dec.toDeg(),
        s.altAz.altDeg to s.altAz.azDeg,
        s.star.mag,
        s.star.ra to s.star.dec,
        resources.getString(R.string.detail_bv, s.star.bv.format(2)),
    )
}

@OptIn(ExperimentalTime::class)
private fun projectCatalogStar(
    star: com.vayunmathur.astronomy.data.model.Star,
    sky: com.vayunmathur.astronomy.platform.VisibleSky,
): com.vayunmathur.astronomy.platform.VisibleStar? {
    val obs = sky.observer ?: return null
    val lst =
        com.vayunmathur.astronomy.domain.engine.TimeEngine
            .lstRad(sky.jd, obs.lonRad)
    val raDec =
        com.vayunmathur.astronomy.domain.engine
            .RaDec(star.ra, star.dec)
    val aa =
        com.vayunmathur.astronomy.domain.engine.CoordinateTransforms.raDecToAltAz(
            raDec,
            lst,
            obs.latRad,
        )
    return com.vayunmathur.astronomy.platform
        .VisibleStar(star, aa, raDec)
}

@OptIn(ExperimentalTime::class)
private fun resolveSatelliteDetail(
    resources: Resources,
    id: String,
    sky: com.vayunmathur.astronomy.platform.VisibleSky,
    vm: AstronomyViewModel,
): DetailInfo? {
    val noradId = id.removePrefix("SAT_").toIntOrNull() ?: return null
    val visible = sky.satellites.firstOrNull { it.entry.noradId == noradId }
    val entry = visible?.entry ?: vm.catalog.satellites.firstOrNull { it.noradId == noradId } ?: return null
    val state =
        visible?.state
            ?: sky.observer?.let { obs ->
                SatellitePropagator
                    .propagateAll(
                        entries = listOf(entry),
                        jd = sky.jd,
                        latRad = obs.latRad,
                        lonRad = obs.lonRad,
                        altKm = obs.altM / 1000.0,
                    ).firstOrNull()
            }
            ?: return null
    val categoryLabel = resources.getString(entry.categoryEnum.displayNameRes)
    return DetailInfo(
        title = entry.name,
        subtitle = categoryLabel,
        raDeg = state.raDec.raDeg,
        decDeg = state.raDec.decDeg,
        altAz = state.altAz.altDeg to state.altAz.azDeg,
        mag = state.estimatedMag,
        raDec = state.raDec.raRad to state.raDec.decRad,
        extra = null,
        satellite =
            SatelliteDetailInfo(
                noradId = entry.noradId,
                altitudeKm = state.altitudeKm,
                slantRangeKm = state.slantRangeKm,
                speedKmS = state.speedKmS,
                isSunlit = state.isSunlit,
                isVisible = state.isVisible,
                epochDate = entry.epochDate,
                isGeostationary = SatellitePropagator.isGeostationary(entry),
            ),
    )
}

/**
 * Formats a Julian date as a wall-clock date/time in [timeZone]
 * ("2025-06-21 05:30"). Rise/set instants are computed in UTC; showing
 * the raw Instant.toString() presented them as UTC (with a trailing Z)
 * to users in every other zone, hours away from the real local event.
 */
@OptIn(ExperimentalTime::class)
internal fun formatJdInZone(
    jd: Double,
    timeZone: kotlinx.datetime.TimeZone,
): String =
    TimeEngine
        .julianDateToInstant(jd)
        .toLocalDateTime(timeZone)
        .toString()
        .take(16)
        .replace('T', ' ')

private fun Double.format(d: Int): String = "%.${d}f".format(this)
