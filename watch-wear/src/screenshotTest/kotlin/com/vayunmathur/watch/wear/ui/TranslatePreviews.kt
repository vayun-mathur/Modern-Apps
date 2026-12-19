package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.service.WatchFaceSpec

private const val WEAR_ROUND = "spec:width=227dp,height=227dp,dpi=320"
private const val WEAR_TALL = "spec:width=227dp,height=900dp,dpi=320"
private const val WEAR_FACES_TALL = "spec:width=227dp,height=1400dp,dpi=320"

/** Non-store translation-context previews covering every UI string in watch-wear. */
class TranslatePreviews {
    @Composable
    private fun WearTranslateFrame(content: @Composable () -> Unit) {
        PreviewStringCapture {
            MaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colors.background),
                ) {
                    content()
                }
            }
        }
    }

    @Composable
    private fun FacesSlice(specs: List<WatchFaceSpec>) {
        val items =
            specs.map { spec ->
                WatchFaceItem(
                    component = "com.vayunmathur.watch/.${spec.name}",
                    packageName = "com.vayunmathur.watch",
                    className = "com.vayunmathur.watch.wear.service.${spec.name}",
                    label = stringResource(spec.labelRes),
                    isOwn = true,
                )
            }
        WearTranslateFrame {
            WatchFacesContent(
                state =
                    WatchFacesState(
                        faces = items,
                        selectedComponent = items.firstOrNull()?.component.orEmpty(),
                    ),
                onSelectFace = {},
                onOpenPicker = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "90-status-full", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview90StatusFull() {
        WearTranslateFrame {
            WatchWearStatusContent(
                snapshot =
                    ConduitSnapshot(
                        linkState = ConduitProtocol.STATUS_CONNECTED,
                        peerLabel = "Pixel 9",
                        registeredApps = setOf("clock"),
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

    @PreviewTest
    @Preview(name = "91-status-permission-empty", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview91StatusPermissionEmpty() {
        WearTranslateFrame {
            WatchWearStatusContent(
                snapshot =
                    ConduitSnapshot(
                        linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
                        peerLabel = null,
                        registeredApps = emptySet(),
                        counters = emptyMap(),
                        cachedDataItems = 0,
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-link-states", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview92LinkStates() {
        val states =
            listOf(
                ConduitProtocol.STATUS_CONNECTED,
                ConduitProtocol.STATUS_CONNECTING,
                ConduitProtocol.STATUS_STOPPED,
                ConduitProtocol.STATUS_PERMISSION_MISSING,
                ConduitProtocol.STATUS_BLUETOOTH_OFF,
                ConduitProtocol.STATUS_NO_BONDED_PEER,
                ConduitProtocol.STATUS_FAILED,
                ConduitProtocol.STATUS_NOT_INSTALLED,
                ConduitProtocol.STATUS_UNAVAILABLE,
            )
        WearTranslateFrame {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ListHeader {
                    Text(
                        stringResource(R.string.app_name),
                        textAlign = TextAlign.Center,
                    )
                }
                states.forEach { token ->
                    val labelRes = linkStateLabelRes(token)
                    if (labelRes != null) {
                        Text(
                            stringResource(labelRes),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-media-playing", device = WEAR_ROUND, group = "translate")
    @Composable
    fun Preview93MediaPlaying() {
        WearTranslateFrame {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "s1",
                                    appLabel = "Music",
                                    packageName = "com.vayunmathur.music",
                                    title = "Morning Jazz",
                                    artist = "Miles",
                                    isPlaying = true,
                                    positionMs = 65_000L,
                                    durationMs = 210_000L,
                                    canPlay = true,
                                    canPause = true,
                                    canSkipNext = true,
                                    canSkipPrevious = true,
                                    canSeek = true,
                                ),
                                MediaSessionSnapshot(
                                    id = "s2",
                                    appLabel = "Podcasts",
                                    packageName = "com.example.podcasts",
                                    title = "Daily Briefing",
                                    isPlaying = false,
                                ),
                            ),
                        activeSessionId = "s1",
                        listenerGranted = true,
                        volume = 8,
                        maxVolume = 15,
                    ),
                onOp = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-media-paused", device = WEAR_ROUND, group = "translate")
    @Composable
    fun Preview94MediaPaused() {
        WearTranslateFrame {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "s1",
                                    appLabel = "Music",
                                    packageName = "com.vayunmathur.music",
                                    title = "Evening Piano",
                                    artist = "Chopin",
                                    isPlaying = false,
                                    canPlay = true,
                                    canSeek = true,
                                ),
                            ),
                        activeSessionId = "s1",
                        listenerGranted = true,
                        volume = 5,
                        maxVolume = 15,
                    ),
                onOp = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-media-more-players", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview99MediaMorePlayers() {
        WearTranslateFrame {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "s1",
                                    appLabel = "Music",
                                    packageName = "com.vayunmathur.music",
                                    title = "Morning Jazz",
                                    artist = "Miles",
                                    isPlaying = true,
                                    canSkipNext = true,
                                    canSkipPrevious = true,
                                    canSeek = true,
                                ),
                                MediaSessionSnapshot(
                                    id = "s2",
                                    appLabel = "Podcasts",
                                    packageName = "com.example.podcasts",
                                    title = "Daily Briefing",
                                    isPlaying = false,
                                ),
                            ),
                        activeSessionId = "s1",
                        listenerGranted = true,
                        volume = 8,
                        maxVolume = 15,
                    ),
                onOp = {},
                initialShowMore = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-media-more-single", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview100MediaMoreSingle() {
        WearTranslateFrame {
            MediaControlsContent(
                state =
                    MediaControlsState(
                        sessions =
                            listOf(
                                MediaSessionSnapshot(
                                    id = "s1",
                                    appLabel = "Music",
                                    packageName = "com.vayunmathur.music",
                                    title = "Morning Jazz",
                                    artist = "Miles",
                                    isPlaying = true,
                                    canSkipNext = true,
                                    canSkipPrevious = true,
                                    canSeek = true,
                                ),
                            ),
                        activeSessionId = "s1",
                        listenerGranted = true,
                        volume = 8,
                        maxVolume = 15,
                    ),
                onOp = {},
                initialShowMore = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-media-nothing", device = WEAR_ROUND, group = "translate")
    @Composable
    fun Preview95MediaNothing() {
        WearTranslateFrame {
            MediaControlsContent(
                state = MediaControlsState(listenerGranted = true),
                onOp = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-media-grant-phone", device = WEAR_ROUND, group = "translate")
    @Composable
    fun Preview96MediaGrantPhone() {
        WearTranslateFrame {
            MediaControlsContent(
                state = MediaControlsState(listenerGranted = false),
                onOp = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-faces-empty-unavailable", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview97FacesEmptyUnavailable() {
        WearTranslateFrame {
            WatchFacesContent(
                state = WatchFacesState(faces = emptyList(), selectedComponent = ""),
                onSelectFace = {},
                onOpenPicker = {},
                hasLoaded = true,
                pickerUnavailable = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-faces-part1", device = WEAR_FACES_TALL, group = "translate")
    @Composable
    fun Preview98FacesPart1() {
        FacesSlice(WatchFaceSpec.entries.subList(0, 9))
    }

    @PreviewTest
    @Preview(name = "98-faces-part2", device = WEAR_FACES_TALL, group = "translate")
    @Composable
    fun Preview98FacesPart2() {
        FacesSlice(WatchFaceSpec.entries.subList(9, 18))
    }

    @PreviewTest
    @Preview(name = "98-faces-part3", device = WEAR_FACES_TALL, group = "translate")
    @Composable
    fun Preview98FacesPart3() {
        FacesSlice(WatchFaceSpec.entries.subList(18, 26))
    }

    @PreviewTest
    @Preview(name = "98-faces-part4", device = WEAR_FACES_TALL, group = "translate")
    @Composable
    fun Preview98FacesPart4() {
        FacesSlice(WatchFaceSpec.entries.subList(26, WatchFaceSpec.entries.size))
    }
}
