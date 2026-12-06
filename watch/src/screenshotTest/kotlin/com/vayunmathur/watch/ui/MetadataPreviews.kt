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
}
