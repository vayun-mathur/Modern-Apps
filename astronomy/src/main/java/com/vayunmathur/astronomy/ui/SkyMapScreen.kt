package com.vayunmathur.astronomy.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.platform.ConstellationMode
import com.vayunmathur.astronomy.platform.SkyMapActions
import com.vayunmathur.astronomy.platform.SkyMapUiState
import com.vayunmathur.astronomy.ui.components.CameraBackground
import com.vayunmathur.library.ui.CompassCalibrationBanner
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconCameraOff
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.OverlayAction
import com.vayunmathur.library.ui.TopAppBarOverlay
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.xr.platform.XrCapabilities

/**
 * The sky map, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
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
    var cameraOn by remember { mutableStateOf(initialCameraOn) }
    LaunchedEffect(cameraAvailable) {
        if (!cameraAvailable) cameraOn = false
    }
    val showCamera = cameraOn && cameraAvailable

    val viewState =
        remember(state.centerAzRad, state.centerAltRad, state.rotationRad, state.fovDeg, screenW, screenH) {
            ViewState(state.centerAzRad, state.centerAltRad, state.fovDeg, screenW, screenH, state.rotationRad)
        }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { sz ->
                screenW = sz.width.toFloat()
                screenH = sz.height.toFloat()
            },
    ) {
        // 3D sky sphere behind the panel on headsets with 3D content;
        // composes nothing (and creates no Subspace) anywhere else.
        SkySphere(state.visibleSky)

        if (showCamera) {
            CameraBackground(Modifier.fillMaxSize()) { cameraOn = false }
        }

        SkyCanvas(
            visibleSky = state.visibleSky,
            viewState = viewState,
            showConstellationLines = state.constellationMode != ConstellationMode.OFF,
            showConstellationArt = state.constellationMode == ConstellationMode.LINES_AND_ART,
            showGrid = state.showGrid,
            showDeepSky = state.showDeepSky,
            showPlanets = state.showPlanets,
            transparentBackground = showCamera,
            trajectory = state.trajectory,
            selectedId = state.selectedObjectId,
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

        if (state.nightMode) {
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics
                        .Color(0x44FF0000),
                ),
            )
        }

        CompassCalibrationBanner(
            accuracy = state.accuracy,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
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
                                onClick = { cameraOn = !cameraOn },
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
}
