package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.ImageOverlay
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.MapStyle
import com.vayunmathur.library.map.OrnamentOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.weather.R
import com.vayunmathur.weather.Route
import com.vayunmathur.weather.domain.WeatherMetric
import com.vayunmathur.weather.domain.colorRamp
import com.vayunmathur.weather.domain.formatInstantInZone
import com.vayunmathur.weather.domain.metricValueFormatter
import com.vayunmathur.weather.network.RegionTimezone
import com.vayunmathur.weather.platform.rememberPressureUnit
import com.vayunmathur.weather.platform.rememberTempUnit
import com.vayunmathur.weather.platform.rememberUse24Hour
import com.vayunmathur.weather.platform.rememberWindUnit
import kotlinx.datetime.TimeZone
import kotlin.math.roundToInt

/**
 * Full-screen map that shades an area by a chosen weather [metric], sampled
 * on device from the static R2 run tiles (same 0.125° ICON grid the bundle
 * uses; nearest cell, no `.om` files and no origin read). The sampled field is
 * colorized to a bitmap and drawn as a translucent overlay over a muted
 * basemap. Panning/zooming re-samples only the visible region; the
 * measure and time step can be changed on the fly. Pre-set from the graph sheet
 * to a location + time + measure.
 */
@Composable
fun WeatherMapPage(
    backStack: NavBackStack<Route>,
    latitude: Double,
    longitude: Double,
    isoTime: String?,
    metric: String,
) {
    val tempUnit = rememberTempUnit()
    val windUnit = rememberWindUnit()
    val pressureUnit = rememberPressureUnit()
    val use24Hour = rememberUse24Hour()

    val state = rememberWeatherMapState(metric)

    // north-up, no tilt so the axis-aligned image quad stays correct.
    val camera =
        rememberCameraState(
            CameraPosition(target = GeoPoint(longitude, latitude), zoom = 7.0),
        )

    WeatherMapMetadataEffect(state, isoTime, latitude, longitude)
    WeatherMapCameraEffects(state, camera)
    WeatherMapDecodeEffect(state)

    val selectedMetric = state.selectedMetric
    val times = state.times

    // The viewer's own zone: the primary time label is always shown in it.
    val userZone = remember { TimeZone.currentSystemDefault() }

    val ramp = selectedMetric.colorRamp
    val valueFormatter = metricValueFormatter(selectedMetric, tempUnit, windUnit, pressureUnit)

    Box(modifier = Modifier.fillMaxSize()) {
        VectorMap(
            modifier = Modifier.fillMaxSize(),
            cameraState = camera,
            // Muted, so the colour-ramp overlay below reads over the basemap rather than
            // competing with it. This is what TileSource.CartoPositron was for.
            style = MapStyle.Muted,
            options =
                MapOptions(
                    // Lock rotation/tilt so the north-up image quad stays aligned.
                    gestureOptions = GestureOptions.TiltLocked,
                    // Ornaments off. Attribution is not an ornament any more — the overlay that
                    // drew it was removed, and nothing renders it in its place, so this app
                    // ships without the ODbL credit the OpenStreetMap data requires. Weather's
                    // own copy in the bottom panel was removed rather than duplicated; adding
                    // the credit back somewhere visible is a separate, still-open call.
                    ornamentOptions = OrnamentOptions.AllDisabled,
                ),
            imageOverlay =
                state.overlay?.let { bmp ->
                    state.overlayBounds?.let { bounds -> ImageOverlay(bmp, bounds, 0.7f) }
                },
            online = ConnectivityMonitor.isOnline,
        )

        WeatherMapControlsOverlay(
            selectedMetric = selectedMetric,
            supportedMetrics = state.supportedMetrics,
            loading = state.loading,
            times = times,
            timeIndex = state.timeIndex,
            regionTz = state.regionTz,
            userZone = userZone,
            use24Hour = use24Hour,
            minLabel = valueFormatter(ramp.first().value),
            maxLabel = valueFormatter(ramp.last().value),
            onBack = { backStack.pop() },
            onSelectMetric = { state.selectedMetric = it },
            onTimeIndexChange = { idx ->
                state.userScrubbed = true
                state.timeIndex = idx
            },
        )
    }
}

@Composable
internal fun WeatherMapControlsOverlay(
    selectedMetric: WeatherMetric,
    supportedMetrics: List<WeatherMetric>,
    loading: Boolean,
    times: List<String>,
    timeIndex: Int,
    regionTz: RegionTimezone?,
    userZone: TimeZone,
    use24Hour: Boolean,
    minLabel: String,
    maxLabel: String,
    onBack: () -> Unit,
    onSelectMetric: (WeatherMetric) -> Unit,
    onTimeIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Top bar: back + title + measure selector.
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(onClick = onBack) {
                    IconBack()
                }
                MeasureSelector(
                    selected = selectedMetric,
                    options = supportedMetrics,
                    onSelect = onSelectMetric,
                )
            }
            if (loading) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    tonalElevation = 2.dp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(
                        text = stringResource(R.string.loading),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Bottom panel: time scrubber + legend.
        Surface(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = DesktopContentMaxWidth)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shape = MaterialTheme.shapes.largeIncreased,
            tonalElevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                val currentIso = times.getOrNull(timeIndex)
                val currentTimeLabel = currentIso?.let { formatInstantInZone(it, userZone, use24Hour) }
                val timeSliderDesc = stringResource(R.string.map_time_slider)
                if (currentIso != null && currentTimeLabel != null) {
                    Text(
                        text = currentTimeLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val regionZone =
                        regionTz?.timezone?.let {
                            runCatching { TimeZone.of(it) }.getOrNull()
                        }
                    if (regionZone != null && regionZone.id != userZone.id) {
                        val abbrev = regionTz.abbreviation?.let { " · $it" }.orEmpty()
                        Text(
                            text = formatInstantInZone(currentIso, regionZone, use24Hour) + abbrev,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.time),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (times.size > 1) {
                    Slider(
                        value = timeIndex.coerceIn(0, times.size - 1).toFloat(),
                        onValueChange = {
                            onTimeIndexChange(it.roundToInt().coerceIn(0, times.size - 1))
                        },
                        valueRange = 0f..(times.size - 1).toFloat(),
                        steps = (times.size - 2).coerceAtLeast(0),
                        modifier =
                            Modifier.semantics {
                                contentDescription = timeSliderDesc
                                if (currentTimeLabel != null) stateDescription = currentTimeLabel
                            },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Legend(
                    metric = selectedMetric,
                    minLabel = minLabel,
                    maxLabel = maxLabel,
                )
            }
        }
    }
}
