package com.vayunmathur.watch.wear.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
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
    fun `media controls screen exposes headings, spoken progress, and live volume`() {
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
                MediaControlsContent(state = state, onOp = {})
            }
        }

        composeRule.onNodeWithText("Media controls").assert(isHeading())
        composeRule.onNodeWithContentDescription("Position 1:05 of 3:40").assertExists()
        composeRule.onNodeWithContentDescription("Volume 8 of 15").assert(isPoliteLiveRegion)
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
}
