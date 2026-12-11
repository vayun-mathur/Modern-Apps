package com.vayunmathur.measure.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.measure.R
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.domain.ArFlowState
import com.vayunmathur.measure.domain.ArUnavailableReason
import com.vayunmathur.measure.platform.ArMeasureActions
import com.vayunmathur.measure.platform.ArMeasureUiState
import com.vayunmathur.measure.ui.components.ArOverlay
import com.vayunmathur.measure.ui.components.ArReadoutCard
import com.vayunmathur.library.ui.R as UiR

private val MIN_TOUCH_TARGET = 48.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArMeasureContent(
    state: ArMeasureUiState,
    actions: ArMeasureActions,
    screenPoints: List<Offset?> = emptyList(),
    onCanvasSized: (Size) -> Unit = {},
    cameraContent: @Composable () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenRuler: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
) {
    val messenger = rememberMessenger()
    val savedMessage = stringResource(UiR.string.saved)
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = { IconButton(onClick = onOpenSettings) { IconSettings() } },
        bottomBar = bottomBar,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            // Unavailable is a real screen with an exit, never a dead camera view.
            val unavailableReason = (state.flowState as? ArFlowState.Unavailable)?.reason
            when {
                unavailableReason != null -> {
                    DesktopMaxWidthContainer {
                        UnavailableNotice(unavailableMessage(unavailableReason), onOpenRuler)
                    }
                    return@Box
                }
                !state.cameraPermissionGranted && !state.xrSessionActive -> {
                    DesktopMaxWidthContainer {
                        UnavailableNotice(stringResource(R.string.ar_unavailable_camera), onOpenRuler)
                    }
                    return@Box
                }
            }

            cameraContent()

            ArOverlay(
                state = state,
                screenPoints = screenPoints,
                onCanvasSized = onCanvasSized,
                onTap = { actions.placeAtReticle() },
                modifier = Modifier.fillMaxSize(),
            )

            Column(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = DesktopContentMaxWidth)
                        .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TrackingBanner(state)
                val timedOut =
                    (state.flowState as? ArFlowState.Scanning)?.timedOut == true ||
                        (state.flowState as? ArFlowState.TrackingLost)?.timedOut == true
                if (timedOut) {
                    FallbackCard(onOpenRuler = onOpenRuler, onRetry = { actions.resetTracking() })
                }
            }

            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .widthIn(max = DesktopContentMaxWidth)
                        .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ArReadoutCard(state)
                if (state.anchors.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.anchors.forEachIndexed { index, anchor ->
                            val removeDescription = stringResource(R.string.ar_remove_anchor_point, index + 1)
                            OutlinedButton(
                                onClick = { actions.removeAnchor(anchor.id) },
                                modifier =
                                    Modifier
                                        .heightIn(min = MIN_TOUCH_TARGET)
                                        .semantics { contentDescription = removeDescription },
                            ) {
                                ButtonLabel(stringResource(R.string.ar_anchor_point, index + 1) + " ×")
                            }
                        }
                    }
                }
                val canSave = state.distanceM != null || (state.polygonClosed && state.areaM2 != null)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { actions.placeAtReticle() },
                        enabled = state.flowState is ArFlowState.Ready,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) {
                        IconAdd()
                        Spacer(Modifier.width(4.dp))
                        ButtonLabel(stringResource(R.string.ar_place_point))
                    }
                    OutlinedButton(
                        onClick = { actions.undoAnchor() },
                        enabled = state.anchors.isNotEmpty(),
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) { IconUndo() }
                    OutlinedButton(
                        onClick = { actions.closePolygon() },
                        enabled = state.anchors.size >= 3 && !state.polygonClosed,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) { ButtonLabel(stringResource(R.string.ar_close_shape)) }
                    OutlinedButton(
                        onClick = {
                            actions.saveCurrentMeasurement("")
                            messenger.show(savedMessage)
                        },
                        enabled = canSave,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) { ButtonLabel(stringResource(UiR.string.save)) }
                    OutlinedButton(
                        onClick = { actions.clearAnchors() },
                        enabled = state.anchors.isNotEmpty(),
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) { ButtonLabel(stringResource(UiR.string.clear)) }
                }
            }
        }
    }
}

@Composable
private fun unavailableMessage(reason: ArUnavailableReason): String =
    when (reason) {
        ArUnavailableReason.NativeEngineMissing -> stringResource(R.string.ar_unavailable_native)
        ArUnavailableReason.CameraPermissionDenied -> stringResource(R.string.ar_unavailable_camera)
        ArUnavailableReason.CameraTimestampMismatch -> stringResource(R.string.ar_unavailable_timestamps)
        ArUnavailableReason.MotionSensorsMissing -> stringResource(R.string.ar_unavailable_sensors)
    }

/**
 * Coaching banner, driven by the typed flow state. While scanning this
 * is not decoration: monocular VIO cannot recover metric scale from
 * rotation alone, so the user genuinely has to translate the device.
 */
@Composable
private fun TrackingBanner(state: ArMeasureUiState) {
    val (message, color) =
        when (val flow = state.flowState) {
            is ArFlowState.Unavailable -> return
            is ArFlowState.Ready ->
                stringResource(R.string.ar_ready_place) to MaterialTheme.colorScheme.primaryContainer
            ArFlowState.Searching ->
                stringResource(R.string.ar_searching) to MaterialTheme.colorScheme.tertiaryContainer
            is ArFlowState.Scanning ->
                if (flow.timedOut) {
                    stringResource(R.string.ar_scanning_timeout) to MaterialTheme.colorScheme.errorContainer
                } else if (state.quality == TrackingQuality.Limited) {
                    stringResource(R.string.ar_tracking_limited) to MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    stringResource(R.string.ar_scanning) to MaterialTheme.colorScheme.tertiaryContainer
                }
            is ArFlowState.TrackingLost ->
                if (flow.timedOut) {
                    stringResource(R.string.ar_lost_timeout) to MaterialTheme.colorScheme.errorContainer
                } else {
                    stringResource(R.string.ar_tracking_lost) to MaterialTheme.colorScheme.errorContainer
                }
            ArFlowState.NoSession -> legacyBanner(state)
        }
    Surface(
        color = color,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun legacyBanner(state: ArMeasureUiState): Pair<String, Color> =
    when (state.quality) {
        TrackingQuality.Initialising ->
            stringResource(R.string.ar_tracking_initialising) to
                MaterialTheme.colorScheme.tertiaryContainer
        TrackingQuality.Limited ->
            stringResource(R.string.ar_tracking_limited) to
                MaterialTheme.colorScheme.tertiaryContainer
        TrackingQuality.Lost ->
            stringResource(R.string.ar_tracking_lost) to
                MaterialTheme.colorScheme.errorContainer
        TrackingQuality.Good ->
            stringResource(
                if (state.hasPlane) R.string.ar_tracking_ready else R.string.ar_tracking_ready_no_surface,
            ) to MaterialTheme.colorScheme.primaryContainer
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FallbackCard(
    onOpenRuler: () -> Unit,
    onRetry: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.ar_fallback_title),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenRuler,
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                ) { ButtonLabel(stringResource(R.string.ar_open_ruler)) }
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                ) { ButtonLabel(stringResource(R.string.ar_try_again)) }
            }
        }
    }
}

@Composable
private fun UnavailableNotice(
    message: String,
    onOpenRuler: () -> Unit = {},
) {
    EmptyState(
        title = stringResource(R.string.ar_unavailable_title),
        message = message,
        action = {
            OutlinedButton(
                onClick = onOpenRuler,
                modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
            ) { ButtonLabel(stringResource(R.string.ar_open_ruler)) }
        },
    )
}

@Composable
private fun ButtonLabel(text: String) {
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
