package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.data.model.PlanetId
import com.vayunmathur.astronomy.data.model.SatelliteCategory
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.astronomy.domain.engine.SatellitePass
import com.vayunmathur.astronomy.platform.ConstellationMode
import com.vayunmathur.astronomy.platform.SearchActions
import com.vayunmathur.astronomy.platform.SearchResult
import com.vayunmathur.astronomy.platform.SettingsActions
import com.vayunmathur.astronomy.platform.SettingsUiState
import com.vayunmathur.astronomy.platform.SkyMapActions
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import kotlinx.datetime.TimeZone

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private val PREVIEW_TIME_ZONE = TimeZone.of("America/Los_Angeles")

/**
 * Non-store screenshot captures (`group = "translate"`) providing red-box visual context in
 * `metadata_data/photos/astronomy/strings.json` for every translatable UI string not already
 * rendered by [MetadataPreviews].
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-sky-map-selected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SkyMapSelected() {
        DynamicTheme(darkTheme = true) {
            val jupiterName = stringResource(R.string.planet_jupiter)
            val planetSubtitle = stringResource(R.string.search_result_planet)
            val cameraUnavailable = stringResource(R.string.camera_unavailable)
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                WithPreviewSnackbar(message = cameraUnavailable) {
                    SkyMapScreen(
                        backStack = rememberNavBackStack<Route>(Route.SkyMap),
                        state = SampleSky.copy(selectedObjectId = "PLANET_JUPITER"),
                        actions = SkyMapActions.Noop,
                        selectedDetail =
                            DetailInfo(
                                title = jupiterName,
                                subtitle = planetSubtitle,
                                raDeg = 73.50,
                                decDeg = 21.50,
                                altAz = 68.8 to 224.4,
                                mag = -2.31,
                                raDec = 1.28282 to 0.37525,
                                extra = null,
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-search-planets", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SearchPlanets() {
        DynamicTheme(darkTheme = true) {
            val planetSubtitle = stringResource(R.string.search_result_planet)
            val results =
                PlanetId.entries.map { planet ->
                    val name = stringResource(planet.displayNameRes)
                    val id =
                        when (planet) {
                            PlanetId.SUN, PlanetId.MOON -> planet.name
                            else -> "PLANET_${planet.name}"
                        }
                    SearchResult(id = id, title = name, subtitle = planetSubtitle, raDec = null)
                }
            SearchScreen(
                backStack = rememberNavBackStack<Route>(Route.Search),
                actions = FixedSearchActions(results),
                initialQuery = "e",
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-search-catalog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92SearchCatalog() {
        DynamicTheme(darkTheme = true) {
            val results =
                listOf(
                    SearchResult(
                        id = "STAR_21421",
                        title = "Aldebaran",
                        subtitle = stringResource(R.string.search_result_star_mag, "0.87"),
                        raDec = 1.20393 to 0.28814,
                    ),
                    SearchResult(
                        id = "STAR_90001",
                        title = stringResource(R.string.search_result_star_fallback, "90001"),
                        subtitle = stringResource(R.string.search_result_star_mag, "4.42"),
                        raDec = 4.09136 to -0.31724,
                    ),
                    SearchResult(
                        id = "CONST_Ori",
                        title = "Orion",
                        subtitle = stringResource(R.string.search_result_constellation, "Ori"),
                        raDec = null,
                    ),
                    SearchResult(
                        id = "CONST_CMa",
                        title = "Canis Major",
                        subtitle = stringResource(R.string.search_result_constellation, "CMa"),
                        raDec = null,
                    ),
                )
            SearchScreen(
                backStack = rememberNavBackStack<Route>(Route.Search),
                actions = FixedSearchActions(results),
                initialQuery = "or",
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SearchEmpty() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                backStack = rememberNavBackStack<Route>(Route.Search),
                actions = SearchActions.Noop,
                initialQuery = "quasar",
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-settings-invalid-location", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SettingsInvalidLocation() {
        DynamicTheme(darkTheme = true) {
            val locationUnavailable = stringResource(R.string.location_unavailable)
            WithPreviewSnackbar(message = locationUnavailable) {
                SettingsScreen(
                    backStack = rememberNavBackStack<Route>(Route.Settings),
                    state =
                        SettingsUiState(
                            constellationMode = ConstellationMode.OFF,
                            showGrid = true,
                            showDeepSky = true,
                            showPlanets = true,
                            showBelowHorizon = true,
                            nightMode = false,
                            magLimit = 6.0f,
                            fovDeg = 70f,
                            latDeg = 95.0,
                            lonDeg = 200.0,
                            starCount = 9096,
                            constellationCount = 88,
                            deepSkyCount = 110,
                        ),
                    actions = SettingsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-settings-lines-art-saved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95SettingsLinesArtSaved() {
        DynamicTheme(darkTheme = true) {
            val locationSaved = stringResource(R.string.location_saved)
            WithPreviewSnackbar(message = locationSaved) {
                SettingsScreen(
                    backStack = rememberNavBackStack<Route>(Route.Settings),
                    state =
                        SettingsUiState(
                            constellationMode = ConstellationMode.LINES_AND_ART,
                            showGrid = true,
                            showDeepSky = true,
                            showPlanets = true,
                            showBelowHorizon = true,
                            nightMode = true,
                            magLimit = 5.5f,
                            fovDeg = 60f,
                            latDeg = 37.7749,
                            lonDeg = -122.4194,
                            starCount = 9096,
                            constellationCount = 88,
                            deepSkyCount = 110,
                        ),
                    actions = SettingsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-object-detail-sun", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ObjectDetailSun() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("SUN")),
                detail =
                    DetailInfo(
                        title = stringResource(R.string.planet_sun),
                        subtitle = stringResource(R.string.object_type_star),
                        raDeg = 329.25,
                        decDeg = -13.20,
                        altAz = -31.7 to 278.0,
                        mag = -26.7,
                        raDec = 5.74650 to -0.23038,
                        extra = stringResource(R.string.detail_distance_au, "0.988"),
                    ),
                objectId = "SUN",
                riseSet =
                    RiseSetCalculator.RiseTransitSet(
                        riseJd = 2461085.12,
                        transitJd = 2461085.35,
                        setJd = 2461085.57,
                    ),
                hasTrajectory = true,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-object-detail-moon-calculating", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ObjectDetailMoonCalculating() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("MOON")),
                detail =
                    DetailInfo(
                        title = stringResource(R.string.planet_moon),
                        subtitle = "Waxing Gibbous",
                        raDeg = 52.80,
                        decDeg = 17.80,
                        altAz = 52.4 to 248.1,
                        mag = null,
                        raDec = 0.92153 to 0.31067,
                        extra = stringResource(R.string.detail_moon_info, "62", "9.4"),
                    ),
                objectId = "MOON",
                riseSet = null,
                hasTrajectory = false,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-object-detail-circumpolar-star", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ObjectDetailCircumpolarStar() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("STAR_11767")),
                detail =
                    DetailInfo(
                        title = "Polaris",
                        subtitle = "UMi",
                        raDeg = 37.95,
                        decDeg = 89.26,
                        altAz = 38.2 to 0.4,
                        mag = 1.97,
                        raDec = 0.66235 to 1.55788,
                        extra = stringResource(R.string.detail_bv, "0.60"),
                    ),
                objectId = "STAR_11767",
                riseSet =
                    RiseSetCalculator.RiseTransitSet(
                        riseJd = null,
                        transitJd = 2461085.41,
                        setJd = null,
                        isCircumpolar = true,
                    ),
                hasTrajectory = true,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-object-detail-never-rises-dso", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ObjectDetailNeverRisesDso() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("NGC104")),
                detail =
                    DetailInfo(
                        title = "NGC 104 47 Tucanae",
                        subtitle = "Cluster",
                        raDeg = 6.02,
                        decDeg = -72.08,
                        altAz = -34.3 to 180.0,
                        mag = 4.09,
                        raDec = 0.10507 to -1.25803,
                        extra = stringResource(R.string.detail_size_arcmin, "31"),
                    ),
                objectId = "NGC104",
                riseSet =
                    RiseSetCalculator.RiseTransitSet(
                        riseJd = null,
                        transitJd = null,
                        setJd = null,
                        isNeverUp = true,
                    ),
                hasTrajectory = false,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-object-detail-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bObjectDetailNotFound() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("M999")),
                detail = null,
                objectId = "M999",
                riseSet = null,
                hasTrajectory = false,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-search-satellites", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cSearchSatellites() {
        DynamicTheme(darkTheme = true) {
            val results =
                listOf(
                    SearchResult(
                        id = "SAT_25544",
                        title = "ISS (ZARYA)",
                        subtitle =
                            stringResource(
                                R.string.search_result_satellite,
                                stringResource(SatelliteCategory.STATION.displayNameRes),
                                25544,
                            ),
                        raDec = null,
                    ),
                    SearchResult(
                        id = "SAT_20580",
                        title = "Hubble (HST)",
                        subtitle =
                            stringResource(
                                R.string.search_result_satellite,
                                stringResource(SatelliteCategory.TELESCOPE.displayNameRes),
                                20580,
                            ),
                        raDec = null,
                    ),
                    SearchResult(
                        id = "SAT_25994",
                        title = "Terra",
                        subtitle = stringResource(SatelliteCategory.EARTH_OBS.displayNameRes),
                        raDec = null,
                    ),
                    SearchResult(
                        id = "SAT_43873",
                        title = "GPS III SV01 (PRN 04)",
                        subtitle = stringResource(SatelliteCategory.NAVIGATION.displayNameRes),
                        raDec = null,
                    ),
                    SearchResult(
                        id = "SAT_51850",
                        title = "GOES-18",
                        subtitle =
                            stringResource(
                                R.string.search_result_satellite,
                                stringResource(SatelliteCategory.GEO.displayNameRes),
                                51850,
                            ),
                        raDec = null,
                    ),
                )
            SearchScreen(
                backStack = rememberNavBackStack<Route>(Route.Search),
                actions = FixedSearchActions(results),
                initialQuery = "sat",
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-object-detail-satellite-passes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dObjectDetailSatellitePasses() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("SAT_25544")),
                detail =
                    DetailInfo(
                        title = "ISS (ZARYA)",
                        subtitle = stringResource(SatelliteCategory.STATION.displayNameRes),
                        raDeg = 90.50,
                        decDeg = 8.10,
                        altAz = 56.2 to 174.8,
                        mag = -2.4,
                        raDec = 1.58 to 0.14,
                        extra = null,
                        satellite =
                            SatelliteDetailInfo(
                                noradId = 25544,
                                altitudeKm = 418.0,
                                slantRangeKm = 510.0,
                                speedKmS = 7.66,
                                isSunlit = true,
                                isVisible = true,
                                epochDate = "2026-12-31",
                                isGeostationary = false,
                            ),
                    ),
                objectId = "SAT_25544",
                riseSet = null,
                satellitePasses =
                    listOf(
                        SatellitePass(
                            riseJd = 2461406.64,
                            maxElJd = 2461406.642,
                            maxElDeg = 64.0,
                            setJd = 2461406.644,
                            isSunlitVisible = true,
                        ),
                        SatellitePass(
                            riseJd = 2461406.71,
                            maxElJd = 2461406.712,
                            maxElDeg = 28.0,
                            setJd = 2461406.714,
                            isSunlitVisible = false,
                        ),
                    ),
                hasTrajectory = true,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-object-detail-satellite-geo", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eObjectDetailSatelliteGeo() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("SAT_51850")),
                detail =
                    DetailInfo(
                        title = "GOES-18",
                        subtitle = stringResource(SatelliteCategory.GEO.displayNameRes),
                        raDeg = 120.0,
                        decDeg = -5.8,
                        altAz = 44.3 to 198.2,
                        mag = 12.1,
                        raDec = 2.09 to -0.10,
                        extra = null,
                        satellite =
                            SatelliteDetailInfo(
                                noradId = 51850,
                                altitudeKm = 35786.0,
                                slantRangeKm = 37420.0,
                                speedKmS = 3.07,
                                isSunlit = true,
                                isVisible = false,
                                epochDate = "2026-12-31",
                                isGeostationary = true,
                            ),
                    ),
                objectId = "SAT_51850",
                riseSet = null,
                satellitePasses = emptyList(),
                hasTrajectory = false,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99f-object-detail-satellite-eclipsed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fObjectDetailSatelliteEclipsed() {
        DynamicTheme(darkTheme = true) {
            ObjectDetailScreen(
                backStack = rememberNavBackStack<Route>(Route.SkyMap, Route.ObjectDetail("SAT_20580")),
                detail =
                    DetailInfo(
                        title = "Hubble (HST)",
                        subtitle = stringResource(SatelliteCategory.TELESCOPE.displayNameRes),
                        raDeg = 210.0,
                        decDeg = -14.2,
                        altAz = -12.0 to 250.0,
                        mag = null,
                        raDec = 3.66 to -0.25,
                        extra = null,
                        satellite =
                            SatelliteDetailInfo(
                                noradId = 20580,
                                altitudeKm = 528.0,
                                slantRangeKm = 1850.0,
                                speedKmS = 7.59,
                                isSunlit = false,
                                isVisible = false,
                                epochDate = "2026-12-31",
                                isGeostationary = false,
                            ),
                    ),
                objectId = "SAT_20580",
                riseSet = null,
                satellitePasses = emptyList(),
                hasTrajectory = false,
                timeZone = PREVIEW_TIME_ZONE,
            )
        }
    }
}

private class FixedSearchActions(
    private val results: List<SearchResult>,
) : SearchActions {
    override fun search(query: String): List<SearchResult> = results
}

@Composable
private fun WithPreviewSnackbar(
    message: String,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        content()
        Surface(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .fillMaxWidth(),
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            Text(
                text = message,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
