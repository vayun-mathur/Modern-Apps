package com.vayunmathur.watch.wear.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.reduceMediaState
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WatchWearAccessibilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val isPoliteLiveRegion =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun `status screen exposes headings, live link status, and spoken traffic description`() {
        var permissionRequested = false
        val snapshot =
            ConduitSnapshot(
                linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
                registeredApps = setOf("clock"),
                counters =
                    mapOf(
                        "clock" to ConduitCounters(messagesOut = 1, messagesIn = 2, dataOut = 1, dataIn = 1),
                    ),
            )
        composeRule.setContent {
            MaterialTheme {
                WatchWearStatusContent(
                    snapshot = snapshot,
                    onRequestBluetoothPermission = { permissionRequested = true },
                )
            }
        }

        composeRule.onNodeWithText("Watch").assert(isHeading())
        composeRule.onNodeWithText("Link: Permission needed").assert(isPoliteLiveRegion)
        composeRule.onNodeWithText("Allow Bluetooth").performClick()
        assertTrue(permissionRequested)
        composeRule.onNodeWithText("Registered apps").assert(isHeading())
        composeRule.onNodeWithContentDescription("clock, 3 messages, 2 data items").assertExists()
    }

    @Test
    fun `faces screen marks current face selected and announces picker failure`() {
        val state =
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
                            component = "com.vayunmathur.watch/.PilotWatchFaceService",
                            packageName = "com.vayunmathur.watch",
                            className = "com.vayunmathur.watch.wear.service.PilotWatchFaceService",
                            label = "Watch Pilot",
                            isOwn = true,
                        ),
                    ),
                selectedComponent = "com.vayunmathur.watch/.AnalogWatchFaceService",
            )
        composeRule.setContent {
            MaterialTheme {
                WatchFacesContent(
                    state = state,
                    onSelectFace = {},
                    onOpenPicker = {},
                    pickerUnavailable = true,
                )
            }
        }

        composeRule.onNodeWithText("Watch faces").assert(isHeading())
        composeRule.onNodeWithText("System watch face picker unavailable").assert(isPoliteLiveRegion)
        composeRule.onNodeWithText("Watch Analog").assertIsSelected()
        composeRule.onNodeWithText("Watch Pilot").assert(isNotSelected())
    }

    @Test
    fun `media controls screen exposes single-screen controls, spoken progress, and live volume`() {
        val sentOps = mutableListOf<MediaControlOp>()
        val state =
            MediaControlsState(
                sessions =
                    listOf(
                        MediaSessionSnapshot(
                            id = "s1",
                            appLabel = "Music",
                            title = "Track One",
                            artist = "Artist",
                            isPlaying = true,
                            positionMs = 65_000L,
                            durationMs = 220_000L,
                            canPlay = true,
                            canPause = true,
                            canSkipNext = true,
                            canSkipPrevious = true,
                            canSeek = true,
                        ),
                        MediaSessionSnapshot(
                            id = "s2",
                            appLabel = "Podcasts",
                            title = "Episode Two",
                            isPlaying = false,
                        ),
                    ),
                activeSessionId = "s1",
                listenerGranted = true,
                volume = 8,
                maxVolume = 15,
            )
        composeRule.setContent {
            MaterialTheme {
                MediaControlsContent(state = state, onOp = { sentOps += it })
            }
        }

        composeRule.onNodeWithText("Track One").assert(isHeading())
        composeRule.onNodeWithContentDescription("Playback position 1:05 of 3:40").assertExists()
        composeRule.onNodeWithContentDescription("Volume 8 of 15").assert(isPoliteLiveRegion)

        composeRule.onNodeWithContentDescription("Pause").performClick()
        composeRule.onNodeWithContentDescription("Previous").performClick()
        composeRule.onNodeWithContentDescription("Next").performClick()
        composeRule.onNodeWithContentDescription("Volume down").performClick()
        composeRule.onNodeWithContentDescription("Volume up").performClick()

        assertEquals(
            listOf(
                MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = "s1"),
                MediaControlOp(MediaOpKind.SKIP_PREVIOUS, sessionId = "s1"),
                MediaControlOp(MediaOpKind.SKIP_NEXT, sessionId = "s1"),
                MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = -1),
                MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1),
            ),
            sentOps,
        )

        composeRule.onNodeWithContentDescription("Other players").performClick()
        composeRule.onNodeWithText("Other players").assert(isHeading())
        composeRule.onNodeWithContentDescription("Back 10s").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Forward 10s").assertDoesNotExist()
        composeRule.onNodeWithText("Music").assertIsSelected()
        composeRule.onNodeWithText("Podcasts").assert(isNotSelected())
        composeRule.onNodeWithText("Episode Two").performClick()
        assertEquals(MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = "s2"), sentOps.last())
    }

    @Test
    fun `media controls rotary crown adjusts volume and updates volume arc`() {
        val sentOps = mutableListOf<MediaControlOp>()
        var state by mutableStateOf(
            MediaControlsState(
                sessions =
                    listOf(
                        MediaSessionSnapshot(
                            id = "s1",
                            appLabel = "Music",
                            title = "Track One",
                            artist = "Artist",
                            isPlaying = true,
                            canPlay = true,
                            canPause = true,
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
        )
        composeRule.setContent {
            MaterialTheme {
                MediaControlsContent(
                    state = state,
                    onOp = { op ->
                        sentOps += op
                        state = reduceMediaState(state, op)
                    },
                )
            }
        }

        // Single active player hides the center Other players switcher button.
        composeRule.onNodeWithContentDescription("Other players").assertDoesNotExist()

        // Positive verticalScrollPixels increases volume (matching stock Wear OS RotaryVolumeControls).
        composeRule.onRoot().performRotaryScrollInput { rotateToScrollVertically(ROTARY_DETENT_DP) }
        composeRule.onNodeWithContentDescription("Volume 9 of 15").assert(isPoliteLiveRegion)
        // Negative verticalScrollPixels decreases volume.
        composeRule.onRoot().performRotaryScrollInput { rotateToScrollVertically(-ROTARY_DETENT_DP) }
        composeRule.onNodeWithContentDescription("Volume 8 of 15").assert(isPoliteLiveRegion)

        assertEquals(
            listOf(
                MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1),
                MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = -1),
            ),
            sentOps,
        )
    }

    @Test
    fun `media controls renders blurred album art backdrop only when active session has artwork`() {
        var state by mutableStateOf(
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "s1", appLabel = "Music", title = "Track One", isPlaying = true)),
                activeSessionId = "s1",
                listenerGranted = true,
                volume = 8,
                maxVolume = 15,
            ),
        )
        var artwork by mutableStateOf<Bitmap?>(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))
        composeRule.setContent {
            MaterialTheme {
                MediaControlsContent(state = state, onOp = {}, artwork = artwork)
            }
        }

        composeRule.onNodeWithTag(MEDIA_ARTWORK_BACKDROP_TAG).assertExists()

        // Clearing artwork removes the backdrop and falls back to the radial tint.
        artwork = null
        composeRule.onNodeWithTag(MEDIA_ARTWORK_BACKDROP_TAG).assertDoesNotExist()

        // Empty state never renders artwork even if a bitmap is passed.
        artwork = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        state = MediaControlsState(listenerGranted = true)
        composeRule.onNodeWithTag(MEDIA_ARTWORK_BACKDROP_TAG).assertDoesNotExist()
    }

    @Test
    fun `media controls empty state exposes heading and polite live message`() {
        composeRule.setContent {
            MaterialTheme {
                MediaControlsContent(
                    state = MediaControlsState(listenerGranted = true),
                    onOp = {},
                )
            }
        }

        composeRule.onNodeWithText("Media controls").assert(isHeading())
        composeRule.onNodeWithText("Nothing playing").assert(isPoliteLiveRegion)
    }

    @Test
    fun `media controls places seek actions on transport band when skip is unavailable`() {
        val sentOps = mutableListOf<MediaControlOp>()
        val state =
            MediaControlsState(
                sessions =
                    listOf(
                        MediaSessionSnapshot(
                            id = "pod1",
                            appLabel = "Podcasts",
                            title = "Episode One",
                            isPlaying = false,
                            canPlay = true,
                            canSeek = true,
                        ),
                    ),
                activeSessionId = "pod1",
                listenerGranted = true,
                volume = 6,
                maxVolume = 15,
            )
        composeRule.setContent {
            MaterialTheme {
                MediaControlsContent(state = state, onOp = { sentOps += it })
            }
        }

        composeRule.onNodeWithContentDescription("Play").performClick()
        composeRule.onNodeWithContentDescription("Back 10s").performClick()
        composeRule.onNodeWithContentDescription("Forward 10s").performClick()

        assertEquals(
            listOf(
                MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = "pod1"),
                MediaControlOp(MediaOpKind.SEEK_BY, sessionId = "pod1", deltaMs = -10_000L),
                MediaControlOp(MediaOpKind.SEEK_BY, sessionId = "pod1", deltaMs = 10_000L),
            ),
            sentOps,
        )
    }

    @Test
    fun `loading screen exposes heading and accessible loading indicator`() {
        composeRule.setContent {
            MaterialTheme {
                WatchWearLoadingContent()
            }
        }

        composeRule.onNodeWithText("Watch").assert(isHeading())
        composeRule.onNodeWithContentDescription("Loading").assert(isPoliteLiveRegion)
    }

    @Test
    fun `watch wear initial permissions require bluetooth and notifications`() {
        val requirements = watchWearPermissions()
        assertTrue(com.vayunmathur.library.wearlink.WearPermissionRequirement.bluetooth() in requirements)
        assertTrue(com.vayunmathur.library.wearlink.WearPermissionRequirement.notifications() in requirements)
    }
}
