package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState

private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/** Store-listing images for the Watch wear app, rendered from previews. */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-status-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1StatusRound() {
        PreviewStringCapture {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.background),
            ) {
                MaterialTheme {
                    WatchWearStatusContent(
                        snapshot =
                            ConduitSnapshot(
                                linkState = ConduitProtocol.STATUS_CONNECTED,
                                peerLabel = "Pixel 9",
                                registeredApps = setOf("clock", "notes"),
                                counters =
                                    mapOf(
                                        "clock" to
                                            ConduitCounters(
                                                messagesOut = 1,
                                                messagesIn = 2,
                                                dataOut = 1,
                                                dataIn = 1,
                                            ),
                                    ),
                                cachedDataItems = 1,
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "2-faces-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2FacesRound() {
        PreviewStringCapture {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.background),
            ) {
                MaterialTheme {
                    WatchFacesContent(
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
                        onSelectFace = {},
                        onOpenPicker = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "3-loading-round", device = ROUND, group = "wear")
    @Composable
    fun Preview3LoadingRound() {
        PreviewStringCapture {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.background),
            ) {
                MaterialTheme {
                    WatchWearLoadingContent()
                }
            }
        }
    }
}
