package com.vayunmathur.watch.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.R
import com.vayunmathur.watch.platform.FacePreviews
import com.vayunmathur.watch.platform.bootstrap.BootstrapProgress
import com.vayunmathur.watch.platform.bootstrap.BootstrapStep

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FACE_PREVIEW_SIZE_PX = 72
private val SNACKBAR_CORNER_RADIUS = 4.dp
private val SNACKBAR_ELEVATION = 6.dp

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining UI state,
 * banner, and snackbar in `:watch` so `git.maproj.org/translate` has exact red-box context
 * for all translatable UI strings.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-status-permission-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90StatusPermissionEmpty() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                WatchStatusContent(
                    snapshot =
                        ConduitSnapshot(
                            linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
                            peerLabel = null,
                            registeredApps = emptySet(),
                            counters = emptyMap(),
                            cachedDataItems = 0,
                        ),
                    onGrantPermission = {},
                )
                PreviewSnackbarStack(
                    messages =
                        listOf(
                            stringResource(R.string.bluetooth_permission_denied),
                            stringResource(R.string.bluetooth_permission_unavailable),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Spacing.lg),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-link-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LinkStates() {
        val stateLabels =
            listOf(
                R.string.link_state_connected,
                R.string.link_state_connecting,
                R.string.link_state_stopped,
                R.string.link_state_permission_missing,
                R.string.link_state_bluetooth_off,
                R.string.link_state_no_bonded_peer,
                R.string.link_state_not_installed,
                R.string.link_state_unavailable,
                R.string.link_state_failed,
            )
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        stateLabels.forEach { labelRes ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = stringResource(labelRes),
                                    modifier =
                                        Modifier.padding(
                                            horizontal = Spacing.lg,
                                            vertical = Spacing.md,
                                        ),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-media-permission-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92MediaPermissionEmpty() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                MediaControlsContent(
                    state =
                        MediaControlsState(
                            sessions = emptyList(),
                            activeSessionId = "",
                            listenerGranted = false,
                            volume = 0,
                            maxVolume = 15,
                        ),
                    onGrantListener = {},
                    onNavigateBack = {},
                )
                PreviewSnackbarStack(
                    messages = listOf(stringResource(R.string.media_listener_settings_unavailable)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Spacing.lg),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-media-status-labels", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93MediaStatusLabels() {
        DynamicTheme(darkTheme = true) {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "playing",
                                    appLabel = "Music",
                                    title = "",
                                    artist = "Artist",
                                    isPlaying = true,
                                ),
                                MediaSessionSnapshot(
                                    id = "paused",
                                    appLabel = "Podcasts",
                                    title = "",
                                    artist = "Host",
                                    isPlaying = false,
                                ),
                            ),
                        activeSessionId = "playing",
                        listenerGranted = true,
                        volume = 7,
                        maxVolume = 15,
                    ),
                onGrantListener = {},
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-faces-empty-disconnected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FacesEmptyDisconnected() {
        DynamicTheme(darkTheme = true) {
            FacesContent(
                state = WatchFacesState(faces = emptyList(), selectedComponent = ""),
                previewBitmap = { null },
                onSelectFace = {},
                onOpenPicker = {},
                isConnected = false,
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-faces-add-and-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95FacesAddAndSnackbars() {
        DynamicTheme(darkTheme = true) {
            val context = LocalContext.current
            val fallbackPreview =
                remember {
                    Bitmap
                        .createBitmap(
                            FACE_PREVIEW_SIZE_PX,
                            FACE_PREVIEW_SIZE_PX,
                            Bitmap.Config.ARGB_8888,
                        ).asImageBitmap()
                }
            Box(modifier = Modifier.fillMaxSize()) {
                FacesContent(
                    state =
                        WatchFacesState(
                            faces =
                                listOf(
                                    WatchFaceItem(
                                        component = "com.vayunmathur.watch/.AnalogWatchFaceService",
                                        packageName = "com.vayunmathur.watch",
                                        className = "com.vayunmathur.watch.wear.service.AnalogWatchFaceService",
                                        label = "Watch Analog",
                                        isOwn = true,
                                    ),
                                ),
                            selectedComponent = "com.vayunmathur.watch/.AnalogWatchFaceService",
                        ),
                    previewBitmap = { className ->
                        FacePreviews.loadPreviewImageBitmap(context, className) ?: fallbackPreview
                    },
                    onSelectFace = {},
                    onOpenPicker = {},
                    pushFaces = PushFaces.faces.drop(1).take(1),
                    onPushFace = {},
                    isConnected = true,
                    onNavigateBack = {},
                )
                PreviewSnackbarStack(
                    messages =
                        listOf(
                            stringResource(R.string.face_push_sent),
                            stringResource(R.string.face_confirm_on_watch),
                            stringResource(R.string.face_send_failed),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Spacing.lg),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-bootstrap-installing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96BootstrapInstalling() {
        val sample =
            com.vayunmathur.watch.platform.bootstrap.DiscoveredAdbService(
                "adb-watch",
                "192.168.1.20",
                37000,
                true,
            )
        DynamicTheme(darkTheme = true) {
            BootstrapContent(
                progress = BootstrapProgress(BootstrapStep.INSTALLING, "com.vayunmathur.watch", 0.5f),
                pairingServices = listOf(sample),
                selectedPairing = sample,
                onScanPairing = {},
                onSelectPairing = {},
                pairingCode = "123456",
                canPairAndInstall = true,
                onPairingCodeChange = {},
                onPairAndInstall = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-bootstrap-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97BootstrapFailed() {
        DynamicTheme(darkTheme = true) {
            BootstrapContent(
                progress = BootstrapProgress(BootstrapStep.FAILED, "Connection refused"),
                pairingServices = emptyList(),
                selectedPairing = null,
                onScanPairing = {},
                onSelectPairing = {},
                pairingCode = "123456",
                canPairAndInstall = false,
                onPairingCodeChange = {},
                onPairAndInstall = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-bootstrap-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98BootstrapDone() {
        DynamicTheme(darkTheme = true) {
            BootstrapContent(
                progress = BootstrapProgress(BootstrapStep.DONE, "Pixel Watch", 1f),
                pairingServices = emptyList(),
                selectedPairing = null,
                onScanPairing = {},
                onSelectPairing = {},
                pairingCode = "123456",
                canPairAndInstall = false,
                onPairingCodeChange = {},
                onPairAndInstall = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-bootstrap-steps", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99BootstrapSteps() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                listOf(
                    R.string.bootstrap_instruction_1,
                    R.string.bootstrap_instruction_2,
                    R.string.bootstrap_instruction_3,
                    R.string.bootstrap_instruction_4,
                    R.string.bootstrap_step_pairing,
                    R.string.bootstrap_step_paired,
                    R.string.bootstrap_step_connecting,
                    R.string.bootstrap_step_index,
                    R.string.bootstrap_step_downloading,
                    R.string.bootstrap_step_verifying,
                    R.string.bootstrap_step_installing,
                    R.string.bootstrap_step_starting,
                    R.string.bootstrap_step_done,
                    R.string.bootstrap_step_failed,
                    R.string.bootstrap_scan_pairing_button,
                    R.string.bootstrap_select_pairing_watch,
                    R.string.bootstrap_pairing_empty,
                    R.string.bootstrap_code_label,
                    R.string.bootstrap_pair,
                ).forEach { res -> Text(text = stringResource(res)) }
            }
        }
    }
}

@Composable
private fun PreviewSnackbarStack(
    messages: List<String>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        messages.forEach { msg ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(SNACKBAR_CORNER_RADIUS),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = SNACKBAR_ELEVATION,
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                )
            }
        }
    }
}
