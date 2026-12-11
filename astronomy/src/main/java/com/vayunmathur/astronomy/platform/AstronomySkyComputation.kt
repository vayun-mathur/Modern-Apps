package com.vayunmathur.astronomy.platform

import android.content.Context
import android.location.Location
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.data.CatalogRepository
import com.vayunmathur.astronomy.data.model.PlanetId
import com.vayunmathur.astronomy.data.model.Star
import com.vayunmathur.astronomy.domain.engine.CoordinateTransforms
import com.vayunmathur.astronomy.domain.engine.LunarCalculator
import com.vayunmathur.astronomy.domain.engine.PlanetaryCalculator
import com.vayunmathur.astronomy.domain.engine.RaDec
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.astronomy.domain.engine.SolarCalculator
import com.vayunmathur.astronomy.domain.engine.TimeEngine
import com.vayunmathur.astronomy.domain.engine.toRad
import com.vayunmathur.astronomy.platform.sensor.LocationProvider
import com.vayunmathur.library.sensor.DeviceOrientation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.floor
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import com.vayunmathur.library.log.Log as MaLog

private const val TAG = "AstronomySkyComputation"
private const val TRAJECTORY_HALF_STEPS = 48
private const val TRAJECTORY_STEP_DAYS = 0.25 / 24.0
private const val SEARCH_RESULT_LIMIT = 20
private const val LOCATION_TIMEOUT_MS = 8000L

/** Reads the device's current location with timeout and logging; returns null on failure. */
internal suspend fun fetchObserverLocation(context: Context): Location? =
    withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
                LocationProvider.currentLocation(context)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.error(TAG, "Failed to read current observer location", expected)
            null
        }
    }

/** Computes the complete [VisibleSky] snapshot for [time], [obs], and [magLimit]. */
@OptIn(ExperimentalTime::class)
internal fun computeVisibleSky(
    catalog: CatalogRepository,
    starIndex: Map<Int, Star>,
    time: Instant,
    obs: ObserverLocation,
    magLimit: Double,
): VisibleSky {
    val jd = TimeEngine.instantToJulianDate(time)
    val lst = TimeEngine.lstRad(jd, obs.lonRad)
    val visibleStars = catalog.stars.filter { it.mag <= magLimit }
    val starRaDecs = visibleStars.map { RaDec(it.ra, it.dec) }
    val starAltAz = CoordinateTransforms.batchRaDecToAltAz(starRaDecs, lst, obs.latRad)
    val stars =
        visibleStars.mapIndexed { i, s ->
            VisibleStar(s, starAltAz[i], starRaDecs[i])
        }

    val constLines =
        catalog.constellations.map { c ->
            ConstellationLine(c.abbr, c.name, c.lines)
        }

    val art = visibleArt(catalog, starIndex, lst, obs)

    val deep =
        catalog.deepSky.map { obj ->
            val rd = RaDec(obj.ra, obj.dec)
            val aa = CoordinateTransforms.raDecToAltAz(rd, lst, obs.latRad)
            VisibleDeepSky(obj, aa, rd)
        }

    val sun =
        SolarCalculator.calc(jd).let { solar ->
            val aa = CoordinateTransforms.raDecToAltAz(solar.raDec, lst, obs.latRad)
            VisibleSun(aa, solar.raDec, solar.distanceAu)
        }

    val moon =
        LunarCalculator.calc(jd).let { lunar ->
            val aa = CoordinateTransforms.raDecToAltAz(lunar.raDec, lst, obs.latRad)
            VisibleMoon(aa, lunar.raDec, lunar.phase, lunar.illumination, lunar.ageDays)
        }

    val planets = visiblePlanets(catalog, jd, lst, obs)

    return VisibleSky(
        stars = stars,
        planets = planets,
        sun = sun,
        moon = moon,
        deepSky = deep,
        lstRad = lst,
        jd = jd,
        observer = obs,
        time = time,
        constellations = constLines,
        art = art,
    )
}

/** Builds a lazy RA/Dec evaluator over [catalog] for [objectId]. */
internal fun buildRaDecProvider(
    catalog: CatalogRepository,
    objectId: String,
): (Double) -> RaDec =
    when {
        objectId == "SUN" -> { jd -> SolarCalculator.calc(jd).raDec }
        objectId == "MOON" -> { jd -> LunarCalculator.calc(jd).raDec }
        objectId.startsWith("PLANET_") -> {
            val pid = objectId.removePrefix("PLANET_")
            // Resolve inside the lambda, not at provider creation: a provider minted before
            // the catalog finishes loading must resolve once catalog.planets populates.
            val provider: (Double) -> RaDec = { jd ->
                val planetElem = catalog.planets.firstOrNull { it.id == pid }
                val earthElem = catalog.earth
                if (planetElem != null && earthElem != null) {
                    PlanetaryCalculator.geocentricRaDec(planetElem, earthElem, jd).raDec
                } else {
                    RaDec(0.0, 0.0)
                }
            }
            provider
        }
        objectId.startsWith("STAR_") -> {
            val sid = objectId.removePrefix("STAR_").toIntOrNull()
            val provider: (Double) -> RaDec = { _ ->
                val star = sid?.let { id -> catalog.stars.firstOrNull { it.id == id } }
                if (star != null) RaDec(star.ra, star.dec) else RaDec(0.0, 0.0)
            }
            provider
        }
        else -> {
            val provider: (Double) -> RaDec = { _ ->
                val dso = catalog.deepSky.firstOrNull { it.id == objectId }
                if (dso != null) RaDec(dso.ra, dso.dec) else RaDec(0.0, 0.0)
            }
            provider
        }
    }

/** Computes a 24-hour trajectory (15-minute steps centered on [simTime]) for [objectId]. */
@OptIn(ExperimentalTime::class)
internal fun computeObjectTrajectory(
    catalog: CatalogRepository,
    objectId: String,
    simTime: Instant,
    obs: ObserverLocation,
): List<TrajectoryPoint> {
    val jdNow = TimeEngine.instantToJulianDate(simTime)
    val getRaDec = buildRaDecProvider(catalog, objectId)
    val pts = ArrayList<TrajectoryPoint>(TRAJECTORY_HALF_STEPS * 2 + 1)
    for (i in -TRAJECTORY_HALF_STEPS..TRAJECTORY_HALF_STEPS) {
        val jd = jdNow + i * TRAJECTORY_STEP_DAYS
        val rd = getRaDec(jd)
        val lst = TimeEngine.lstRad(jd, obs.lonRad)
        pts.add(TrajectoryPoint(jd, CoordinateTransforms.raDecToAltAz(rd, lst, obs.latRad), rd))
    }
    return pts
}

/** Computes rise, transit, and set times for [objectId] on the day of [simTime]. */
@OptIn(ExperimentalTime::class)
internal fun computeObjectRiseSet(
    catalog: CatalogRepository,
    objectId: String,
    simTime: Instant,
    obs: ObserverLocation,
): RiseSetCalculator.RiseTransitSet {
    val jd = TimeEngine.instantToJulianDate(simTime)
    val jd0 = floor(jd - 0.5) + 0.5
    val getRaDec = buildRaDecProvider(catalog, objectId)
    val h0 = if (objectId == "SUN") RiseSetCalculator.H0_SUN_DEG else RiseSetCalculator.H0_STAR_DEG
    return RiseSetCalculator.calc(jd0, obs.latRad, obs.lonRad, getRaDec, h0)
}

/** Searches stars, planets, deep-sky objects, and constellations matching [query]. */
internal fun searchCatalog(
    context: Context,
    catalog: CatalogRepository,
    query: String,
): List<SearchResult> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    val results = mutableListOf<SearchResult>()
    catalog.stars
        .filter { matchesQuery(it.name, q) || matchesQuery(it.properName, q) }
        .take(SEARCH_RESULT_LIMIT)
        .forEach {
            results.add(
                SearchResult(
                    "STAR_${it.id}",
                    it.properName ?: it.name
                        ?: context.getString(
                            R.string.search_result_star_fallback,
                            it.id.toString(),
                        ),
                    context.getString(
                        R.string.search_result_star_mag,
                        it.mag.toString(),
                    ),
                    it.ra to it.dec,
                ),
            )
        }
    PlanetId.entries
        .map { it to context.getString(it.displayNameRes) }
        .filter { (_, name) -> name.lowercase().contains(q) }
        .forEach { (planet, name) ->
            val pid =
                when (planet) {
                    PlanetId.SUN, PlanetId.MOON -> planet.name
                    else -> "PLANET_${planet.name}"
                }
            results.add(SearchResult(pid, name, context.getString(R.string.search_result_planet), null))
        }
    catalog.deepSky
        .filter { it.id.lowercase().contains(q) || it.name.lowercase().contains(q) }
        .take(SEARCH_RESULT_LIMIT)
        .forEach {
            results.add(SearchResult(it.id, "${it.id} ${it.name}", it.type, it.ra to it.dec))
        }
    catalog.constellations
        .filter { it.abbr.lowercase().contains(q) || it.name.lowercase().contains(q) }
        .forEach {
            results.add(
                SearchResult(
                    "CONST_${it.abbr}",
                    it.name,
                    context.getString(R.string.search_result_constellation, it.abbr),
                    null,
                ),
            )
        }
    return results
}

private fun matchesQuery(
    value: String?,
    q: String,
): Boolean = value?.lowercase()?.contains(q) == true

private fun visibleArt(
    catalog: CatalogRepository,
    starIndex: Map<Int, Star>,
    lst: Double,
    obs: ObserverLocation,
): List<VisibleArt> =
    catalog.constellationArt.mapNotNull { a ->
        val resolved = a.anchors.mapNotNull { an -> starIndex[an.hip]?.let { st -> an to st } }
        if (resolved.size != a.anchors.size) return@mapNotNull null
        VisibleArt(
            a.abbr,
            a.image,
            resolved.map { (an, st) ->
                val raDec = RaDec(st.ra, st.dec)
                val altAz = CoordinateTransforms.raDecToAltAz(raDec, lst, obs.latRad)
                VisibleArtAnchor(an.x.toFloat(), an.y.toFloat(), altAz)
            },
        )
    }

private fun visiblePlanets(
    catalog: CatalogRepository,
    jd: Double,
    lst: Double,
    obs: ObserverLocation,
): List<VisiblePlanet> {
    val earthElem = catalog.earth ?: return emptyList()
    return PlanetaryCalculator.calcAll(catalog.planets, earthElem, jd).map { pr ->
        val aa = CoordinateTransforms.raDecToAltAz(pr.raDec, lst, obs.latRad)
        VisiblePlanet(pr.id, pr.name, aa, pr.raDec, pr.magnitude, pr.distanceAu)
    }
}

/** Resolves the sky-map view center from explicit state. */
internal fun resolveViewCenter(
    viewCenter: CenterOption,
    orient: DeviceOrientation?,
): Pair<Double, Double> =
    when (viewCenter) {
        is CenterOption.DevicePointing -> {
            if (orient != null) {
                Pair(orient.pointingAzRad, orient.pointingAltRad)
            } else {
                Pair(0.0, 45.0.toRad())
            }
        }
        is CenterOption.Manual -> Pair(viewCenter.azRad, viewCenter.altRad)
        is CenterOption.TargetObject -> Pair(viewCenter.azRad, viewCenter.altRad)
    }

/** Resolves the sky-map view rotation from explicit state. */
internal fun resolveViewRotation(
    viewCenter: CenterOption,
    orient: DeviceOrientation?,
): Double =
    when (viewCenter) {
        is CenterOption.DevicePointing -> orient?.viewRotationRad ?: 0.0
        else -> 0.0
    }
