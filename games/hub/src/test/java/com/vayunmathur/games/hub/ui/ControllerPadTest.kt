package com.vayunmathur.games.hub.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.games.hub.ui.screens.ControllerPad
import com.vayunmathur.games.hub.ui.screens.ControllerPadState
import com.vayunmathur.games.hub.ui.screens.tiltToSteer
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.ControllerHostInfo
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Play on TV" pad: screen stays on while seated; copy comes from resources. */
@RunWith(RobolectricTestRunner::class)
class ControllerPadTest {
    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun Pad(state: ControllerPadState) {
        ControllerPad(
            state = state,
            onConnect = {},
            onProveCode = {},
            onJoin = {},
            onInput = { _, _, _, _ -> },
            onLeave = {},
            onRescan = {},
        )
    }

    @Test
    fun screenStaysOnOnlyWhileSeatedAtThePad() {
        var state by mutableStateOf(ControllerPadState(clientState = ClientState.IDLE))
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            Pad(state)
        }
        rule.waitForIdle()
        assertFalse(view.keepScreenOn, "searching for a TV should not pin the screen on")

        state = ControllerPadState(clientState = ClientState.JOINED)
        rule.waitForIdle()
        assertTrue(view.keepScreenOn, "the pad must keep the screen awake while driving")
        rule.onNodeWithContentDescription("D-pad up").assertIsDisplayed()

        state = ControllerPadState(clientState = ClientState.IDLE)
        rule.waitForIdle()
        assertFalse(view.keepScreenOn, "leaving the pad hands the setting back")
    }

    @Test
    fun discoveryCopyIsResourceBackedAndNamesTheGame() {
        val host =
            ControllerHostInfo(
                id = "tv1",
                instanceName = "tv1",
                friendlyName = "Living room TV",
                host = "10.0.0.2",
                port = 1,
                protocolVersion = 1,
                gameId = "kart",
            )
        rule.setContent { Pad(ControllerPadState(clientState = ClientState.FAILED, hosts = listOf(host))) }
        rule.onNodeWithText("Living room TV").assertIsDisplayed()
        rule.onNodeWithText("Hosting Kart").assertIsDisplayed()
        rule.onNodeWithText("Couldn't reach that TV", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Connect").assertIsDisplayed()
        rule.onNodeWithText("Rescan").assertIsDisplayed()
    }

    @Test
    fun kartControllerDeckRendersInputsOnlyWithSlotBadgeAndTiltMath() {
        val state =
            ControllerPadState(
                clientState = ClientState.JOINED,
                localPlayerId = "phone-2",
                latencyMs = 14,
                lobby =
                    LobbyState(
                        gameId = "kart",
                        racing = true,
                        slots =
                            listOf(
                                PlayerSlot("pad-1", "Controller #1", remote = false),
                                PlayerSlot("phone-2", "Alex", remote = true),
                            ),
                    ),
            )
        rule.setContent { Pad(state) }
        rule.onNodeWithText("P2").assertIsDisplayed()
        rule.onNodeWithText("14 ms").assertIsDisplayed()
        rule.onNodeWithText("Gas").assertIsDisplayed()
        rule.onNodeWithText("Drift").assertIsDisplayed()
        rule.onNodeWithText("Brake").assertIsDisplayed()
        rule.onNodeWithText("Item").assertIsDisplayed()
        rule.onNodeWithText("Rear").assertIsDisplayed()
        rule.onNodeWithText("Pause").assertIsDisplayed()
        rule.onNodeWithText("Tilt Steer").assertIsDisplayed()
        rule.onNodeWithText("Auto-Gas").assertIsDisplayed()
        rule.onNodeWithContentDescription("Steering wheel").assertIsDisplayed()

        // Pure tilt-steering helper deadzone & clamping.
        assertEquals(0f, tiltToSteer(0.1f, 0.1f, isLandscape = true))
        assertTrue(tiltToSteer(0f, 3.0f, isLandscape = true) > 0.4f)
        assertEquals(-1f, tiltToSteer(10f, 0f, isLandscape = false))
        assertEquals(0f, tiltToSteer(Float.NaN, Float.POSITIVE_INFINITY, isLandscape = true))
    }
}
