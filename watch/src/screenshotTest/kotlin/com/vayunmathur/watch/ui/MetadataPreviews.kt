package com.vayunmathur.watch.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Store-listing images for the Watch phone app, rendered from previews. */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-status", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Status() {
        DynamicTheme(darkTheme = true) {
            WatchStatusContent(
                snapshot =
                    ConduitSnapshot(
                        linkState = ConduitProtocol.STATUS_CONNECTED,
                        peerLabel = "Pixel Watch",
                        registeredApps = setOf("clock", "notes"),
                        counters =
                            mapOf(
                                "clock" to ConduitCounters(messagesOut = 2, messagesIn = 1, dataOut = 1, dataIn = 1),
                                "notes" to ConduitCounters(messagesOut = 0, messagesIn = 3, dataOut = 1, dataIn = 0),
                            ),
                        cachedDataItems = 2,
                    ),
                onGrantPermission = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-media", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Media() {
        DynamicTheme(darkTheme = true) {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "a",
                                    appLabel = "Music",
                                    title = "Song",
                                    artist = "Artist",
                                    isPlaying = true,
                                ),
                            ),
                        activeSessionId = "a",
                        listenerGranted = true,
                        volume = 7,
                        maxVolume = 15,
                    ),
                onGrantListener = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-faces", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Faces() {
        DynamicTheme(darkTheme = true) {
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
                                WatchFaceItem(
                                    component = "com.vayunmathur.watch/.ModularWatchFaceService",
                                    packageName = "com.vayunmathur.watch",
                                    className = "com.vayunmathur.watch.wear.service.ModularWatchFaceService",
                                    label = "Watch Modular",
                                    isOwn = true,
                                ),
                            ),
                        selectedComponent = "com.vayunmathur.watch/.AnalogWatchFaceService",
                    ),
                previewBitmap = { null },
                onSelectFace = {},
                onOpenPicker = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-bootstrap", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Bootstrap() {
        DynamicTheme(darkTheme = true) {
            BootstrapContent(
                progress = null,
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
    @Preview(name = "4-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Loading() {
        DynamicTheme(darkTheme = true) {
            WatchLoadingScreen()
        }
    }
}
