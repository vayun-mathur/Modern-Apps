package com.vayunmathur.astronomy.ui

import android.hardware.SensorManager
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.astronomy.platform.CenterOption
import com.vayunmathur.astronomy.platform.SkyMapActions
import com.vayunmathur.astronomy.platform.SkyMapUiState
import com.vayunmathur.astronomy.platform.resolveViewCenter
import com.vayunmathur.astronomy.platform.resolveViewRotation
import com.vayunmathur.library.ui.HistoryScrubberCard
import com.vayunmathur.library.ui.HistoryStep
import com.vayunmathur.library.ui.rememberHistoryScrubberState
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime

// Astronomy scrubs across a wide time range, so the relative jumps are hours/days
// rather than the minutes/seconds FindFamily uses.
private val AstronomyHistorySteps =
    listOf(
        HistoryStep("-1d", -86_400L),
        HistoryStep("-4h", -14_400L),
        HistoryStep("-1h", -3_600L),
        HistoryStep("+1h", 3_600L),
        HistoryStep("+4h", 14_400L),
        HistoryStep("+1d", 86_400L),
    )

/** Binds [AstronomyViewModel] to the stateless [SkyMapScreen]. */
@OptIn(ExperimentalTime::class)
@Composable
fun SkyMapPage(
    backStack: NavBackStack<Route>,
    viewModel: AstronomyViewModel,
) {
    val resources = LocalResources.current
    val visibleSky by viewModel.visibleSky.collectAsState()
    val fov by viewModel.fovDeg.collectAsState()
    val constMode by viewModel.constellationMode.collectAsState()
    val showGrid by viewModel.showGrid.collectAsState()
    val showDeep by viewModel.showDeepSky.collectAsState()
    val showPlanets by viewModel.showPlanets.collectAsState()
    val showSatellites by viewModel.showSatellites.collectAsState()
    val nightMode by viewModel.nightMode.collectAsState()
    // removed still mode – always tracking
    val deviceOrient by viewModel.deviceOrientation.collectAsState()
    val trajectory by viewModel.trajectory.collectAsState()
    val selectedId by viewModel.selectedObjectId.collectAsState()
    val riseSet by viewModel.riseSet.collectAsState()
    val satellitePasses by viewModel.satellitePasses.collectAsState()
    val viewCenter by viewModel.viewCenter.collectAsState()
    val simTime by viewModel.simTime.collectAsState()
    val isLive by viewModel.isLive.collectAsState()
    val isArMode by viewModel.isArMode.collectAsState()

    // Pause sensors and live ticker on ON_PAUSE/dispose; retry sensor registration on
    // ON_RESUME and window-focus regain so a transient failure at first start recovers.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> viewModel.onLifecycleResume()
                    Lifecycle.Event.ON_PAUSE -> viewModel.onLifecyclePause()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onLifecyclePause()
        }
    }
    val view = LocalView.current
    DisposableEffect(view, viewModel) {
        val listener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) viewModel.onLifecycleResume()
            }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }

    val (centerAz, centerAlt) =
        remember(viewCenter, deviceOrient) {
            resolveViewCenter(viewCenter, deviceOrient)
        }
    val rotation = remember(viewCenter, deviceOrient) { resolveViewRotation(viewCenter, deviceOrient) }
    val selectedDetail =
        remember(selectedId, visibleSky, resources) {
            selectedId?.let { resolveDetail(resources, it, visibleSky, viewModel) }
        }

    SkyMapScreen(
        backStack = backStack,
        state =
            SkyMapUiState(
                visibleSky = visibleSky,
                simTime = simTime,
                timeZone = TimeZone.currentSystemDefault(),
                isLive = isLive,
                fovDeg = fov,
                centerAzRad = centerAz,
                centerAltRad = centerAlt,
                rotationRad = rotation,
                constellationMode = constMode,
                showGrid = showGrid,
                showDeepSky = showDeep,
                showPlanets = showPlanets,
                showSatellites = showSatellites,
                nightMode = nightMode,
                trajectory = trajectory,
                selectedObjectId = selectedId,
                followsDeviceOrientation = viewCenter is CenterOption.DevicePointing,
                accuracy = deviceOrient?.accuracy ?: SensorManager.SENSOR_STATUS_ACCURACY_HIGH,
            ),
        actions = viewModel,
        initialCameraOn = isArMode,
        selectedDetail = selectedDetail,
        selectedRiseSet = riseSet,
        selectedSatellitePasses = satellitePasses,
    )
}

/**
 * Bottom-center time picker sharing its look/behaviour with FindFamily's history
 * scrubber (see [com.vayunmathur.library.ui.HistoryScrubberCard]). Seeds from the
 * current sim time; while in "Now" mode the sky tracks live, and any interaction
 * switches to the chosen simulated instant.
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun BoxScope.HistoryScrubber(
    backStack: NavBackStack<Route>,
    state: SkyMapUiState,
    actions: SkyMapActions,
) {
    val scrubber =
        rememberHistoryScrubberState(
            initialInstant = state.simTime,
            initialNowMode = state.isLive,
            timeZone = state.timeZone,
        )

    LaunchedEffect(scrubber.instant, scrubber.nowMode) {
        actions.setTime(scrubber.instant, live = scrubber.nowMode)
    }

    HistoryScrubberCard(
        state = scrubber,
        steps = AstronomyHistorySteps,
        onDateChipClick = { backStack.add(Route.HistoryDatePicker(scrubber.date)) },
    )

    ResultEffect<LocalDate>("AstroHistoryDatePicker") { scrubber.setDate(it) }
}
