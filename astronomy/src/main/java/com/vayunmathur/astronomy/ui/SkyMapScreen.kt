package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.astronomy.domain.engine.SatellitePass
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.platform.ConstellationMode
import com.vayunmathur.astronomy.platform.SkyMapActions
import com.vayunmathur.astronomy.platform.SkyMapUiState
import com.vayunmathur.astronomy.ui.components.CameraBackground
import com.vayunmathur.library.ui.CompassCalibrationBanner
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconCameraOff
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverlayAction
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.TopAppBarOverlay
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.xr.platform.XrCapabilities
import kotlin.time.ExperimentalTime

private val EXPANDED_SIDE_PANEL_WIDTH = 340.dp
private const val NIGHT_MODE_OVERLAY_ARGB = 0x44FF0000

/**
 * The sky map, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * On expanded windows (`>= 840dp`), selecting a celestial object docks a side info panel
 * beside the sky map instead of forcing a modal dialog over the sky.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun SkyMapScreen(
    backStack: NavBackStack<Route>,
    state: SkyMapUiState,
    actions: SkyMapActions,
    /**
     * Seed for the screen's own UI-only state (whether the camera AR overlay is up). The
     * app always takes the default; a preview can set it to capture that mode directly.
     */
    initialCameraOn: Boolean = false,
    /** Resolved detail for [SkyMapUiState.selectedObjectId], shown in a side panel on expanded windows. */
    selectedDetail: DetailInfo? = null,
    /** Rise/transit/set times for [SkyMapUiState.selectedObjectId], shown beside [selectedDetail]. */
    selectedRiseSet: RiseSetCalculator.RiseTransitSet? = null,
    /** Predicted upcoming passes for a selected satellite, shown in the side panel on expanded windows. */
    selectedSatellitePasses: List<SatellitePass>? = null,
) {
    var screenW by remember { mutableFloatStateOf(1080f) }
    var screenH by remember { mutableFloatStateOf(1920f) }
    // Camera feed replaces the sky background in place (AR overlay) instead of a
    // separate page. On XR headsets there are no camera frames to show (the
    // system composites passthrough itself and exposes no Camera2 device), so
    // the camera background is capability-gated off whenever a spatial
    // capability is present; off XR both flags are false and nothing changes.
    val capabilities = XrCapabilities.current()
    val cameraAvailable = !capabilities.isSpatialUiEnabled && !capabilities.isContent3dEnabled
    var cameraOn by rememberSaveable { mutableStateOf(initialCameraOn) }
    LaunchedEffect(cameraAvailable) {
        if (!cameraAvailable) {
            cameraOn = false
            actions.enableAr(false)
        }
    }
    val showCamera = cameraOn && cameraAvailable
    val showSidePanel = isExpandedWidth() && state.selectedObjectId != null && selectedDetail != null

    val viewState =
        remember(state.centerAzRad, state.centerAltRad, state.rotationRad, state.fovDeg, screenW, screenH) {
            ViewState(state.centerAzRad, state.centerAltRad, state.fovDeg, screenW, screenH, state.rotationRad)
        }

    Box(Modifier.fillMaxSize()) {
        // 3D sky sphere behind the panel on headsets with 3D content;
        // composes nothing (and creates no Subspace) anywhere else.
        SkySphere(state.visibleSky, showSatellites = state.showSatellites)

        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onSizeChanged { sz ->
                        screenW = sz.width.toFloat()
                        screenH = sz.height.toFloat()
                    },
            ) {
                if (showCamera) {
                    CameraBackground(Modifier.fillMaxSize()) {
                        cameraOn = false
                        actions.enableAr(false)
                    }
                }

                SkyCanvas(
                    visibleSky = state.visibleSky,
                    viewState = viewState,
                    showConstellationLines = state.constellationMode != ConstellationMode.OFF,
                    showConstellationArt = state.constellationMode == ConstellationMode.LINES_AND_ART,
                    showGrid = state.showGrid,
                    showDeepSky = state.showDeepSky,
                    showPlanets = state.showPlanets,
                    showSatellites = state.showSatellites,
                    transparentBackground = showCamera,
                    trajectory = state.trajectory,
                    selectedId = state.selectedObjectId,
                    selectedLabel = selectedDetail?.title,
                    followsDeviceOrientation = state.followsDeviceOrientation,
                    // Zoom-only (pinch while tracking, like the Settings slider):
                    // changes the field of view and never takes manual control.
                    onFovChange = { actions.setFov(it) },
                    // A pan beyond the touch slop explores manually: the gesture's
                    // absolute view takes manual control until the phone turns
                    // well away.
                    onViewChange = { actions.setView(it.centerAzRad, it.centerAltRad, it.fovDeg) },
                    onTap = { _ -> actions.clearSelection() },
                    onObjectTap = { id -> actions.selectObject(id) },
                    onObjectOpen = { id ->
                        actions.selectObject(id)
                        backStack.add(Route.ObjectDetail(id))
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                HistoryScrubber(backStack, state, actions)

                CompassCalibrationBanner(
                    accuracy = state.accuracy,
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .widthIn(max = DesktopContentMaxWidth)
                            .padding(top = 72.dp, start = 16.dp, end = 16.dp),
                )

                TopAppBarOverlay(
                    modifier = Modifier.align(Alignment.TopCenter),
                    actions =
                        buildList {
                            add(
                                OverlayAction(
                                    icon = { IconSearch() },
                                    contentDescription = stringResource(R.string.search),
                                    onClick = { backStack.add(Route.Search) },
                                ),
                            )
                            // No camera toggle on XR: there is no frame source to
                            // toggle to, so the action is omitted rather than dead.
                            if (cameraAvailable) {
                                add(
                                    OverlayAction(
                                        icon = { if (cameraOn) IconCameraOff() else IconCamera() },
                                        contentDescription = stringResource(R.string.camera),
                                        onClick = {
                                            val next = !cameraOn
                                            cameraOn = next
                                            actions.enableAr(next)
                                        },
                                    ),
                                )
                            }
                            add(
                                OverlayAction(
                                    icon = { IconSettings() },
                                    contentDescription = stringResource(R.string.settings),
                                    onClick = { backStack.add(Route.Settings) },
                                ),
                            )
                        },
                )
            }

            if (showSidePanel) {
                Surface(
                    modifier =
                        Modifier
                            .width(EXPANDED_SIDE_PANEL_WIDTH)
                            .fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 2.dp,
                ) {
                    ObjectDetailContent(
                        detail = selectedDetail,
                        objectId = state.selectedObjectId.orEmpty(),
                        riseSet = selectedRiseSet,
                        satellitePasses = selectedSatellitePasses,
                        hasTrajectory = state.trajectory.isNotEmpty(),
                        timeZone = state.timeZone,
                        onClose = { actions.clearSelection() },
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding(),
                    )
                }
            }
        }

        if (state.nightMode) {
            Box(Modifier.fillMaxSize().background(Color(NIGHT_MODE_OVERLAY_ARGB)))
        }
    }
}
