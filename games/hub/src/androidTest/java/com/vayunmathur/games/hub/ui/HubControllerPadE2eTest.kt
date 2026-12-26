package com.vayunmathur.games.hub.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.hub.BuildConfig
import com.vayunmathur.games.hub.data.HubPrefs
import com.vayunmathur.games.hub.ui.screens.ControllerPad
import com.vayunmathur.games.hub.ui.screens.ControllerPadState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.ControllerHostInfo
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import com.vayunmathur.sdk.controller.RumbleFeedback
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Play-on-TV controller pad & room-join state machine E2E tests plus `HubPrefs`
 * on-device persistence checks.
 *
 * Uses UiDevice polling over a real `ComponentActivity` (no Compose Espresso rules,
 * which crash on API 37's removed InputManager reflection). Runs 100% offline with
 * deterministic host/lobby/rumble fixtures.
 */
@RunWith(AndroidJUnit4::class)
class HubControllerPadE2eTest {
    @Before
    fun setUp() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @After
    fun tearDown() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @Test
    fun playOnTvRoute_fromDashboard_rescanAndBackNavigation() {
        assumeTrue("Connect to TV dashboard entry is dev-build only", BuildConfig.DEV_BUILD)
        val device = HubE2eHarness.launchHub()

        HubE2eHarness.scrollUntilVisible(device, "Connect to TV")
        HubE2eHarness.clickText(device, "Connect to TV")

        HubE2eHarness.waitText(device, "Play on TV", HubE2eHarness.NAV_TIMEOUT_MS)
        val status =
            device.wait(
                Until.findObject(By.text("Looking for TVs on this Wi-Fi…")),
                HubE2eHarness.CONTENT_TIMEOUT_MS,
            ) ?: device.findObject(By.textContains("Allow local-network access"))
                ?: device.findObject(By.text("Rescan"))
        assertNotNull("Play on TV pad never rendered discovery chrome", status)

        // Tapping Rescan restarts discovery without crashing.
        HubE2eHarness.clickText(device, "Rescan")
        HubE2eHarness.waitText(device, "Rescan", HubE2eHarness.EFFECT_TIMEOUT_MS)
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)

        // Back returns cleanly to Dashboard.
        device.pressBack()
        HubE2eHarness.waitText(device, "GameHub", HubE2eHarness.NAV_TIMEOUT_MS)
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun controllerPad_fullRoomJoinStateMachine_discoveryPinNameSeatedAndLeave() {
        HubE2eHarness.grantAllRequestedPermissions()
        val device = HubE2eHarness.device

        var padState by mutableStateOf(ControllerPadState(clientState = ClientState.IDLE))
        val rescanCount = AtomicInteger(0)
        val connectedHost = AtomicReference<ControllerHostInfo?>(null)
        val provedCode = AtomicReference<String?>(null)
        val joinedName = AtomicReference<String?>(null)
        val inputSamples = AtomicInteger(0)
        val leaveCount = AtomicInteger(0)

        val openHost =
            ControllerHostInfo(
                id = "tv-living",
                instanceName = "tv-living",
                friendlyName = "Living Room TV",
                host = "192.0.2.10",
                port = 41234,
                protocolVersion = 1,
                gameId = "kart",
                playerCount = 2,
                capacity = 8,
                track = "Rainbow Loop",
            )
        val fullHost =
            ControllerHostInfo(
                id = "tv-den",
                instanceName = "tv-den",
                friendlyName = "Den TV",
                host = "192.0.2.11",
                port = 41235,
                protocolVersion = 1,
                gameId = "kart",
                playerCount = 4,
                capacity = 4,
                track = "Canyon Sprint",
            )
        val oneSeatLobby =
            LobbyState(
                slots = listOf(PlayerSlot(playerId = "p1", displayName = "Ada", remote = false)),
                gameId = "kart",
                racing = false,
            )
        val twoSeatLobby =
            LobbyState(
                slots =
                    listOf(
                        PlayerSlot(playerId = "p1", displayName = "Ada", remote = false),
                        PlayerSlot(playerId = "p2", displayName = "Lin", remote = true),
                    ),
                gameId = "kart",
                racing = false,
            )

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DynamicTheme {
                        AppScaffold(title = "Play on TV") { padding ->
                            ControllerPad(
                                state = padState,
                                onConnect = { host ->
                                    connectedHost.set(host)
                                    padState = padState.copy(clientState = ClientState.AWAITING_CODE)
                                },
                                onProveCode = { code ->
                                    provedCode.set(code)
                                    padState =
                                        padState.copy(
                                            clientState = ClientState.PAIRED,
                                            lobby = oneSeatLobby,
                                        )
                                },
                                onJoin = { name ->
                                    joinedName.set(name)
                                    padState =
                                        padState.copy(
                                            clientState = ClientState.JOINED,
                                            lobby =
                                                LobbyState(
                                                    slots =
                                                        listOf(
                                                            PlayerSlot(
                                                                playerId = "p1",
                                                                displayName = "Ada",
                                                                remote = false,
                                                            ),
                                                            PlayerSlot(
                                                                playerId = "p2",
                                                                displayName = name,
                                                                remote = true,
                                                            ),
                                                        ),
                                                    gameId = "kart",
                                                    racing = true,
                                                ),
                                            lastRumble = RumbleFeedback(durationMs = 120),
                                        )
                                },
                                onInput = { _, _, _, _ -> inputSamples.incrementAndGet() },
                                onLeave = {
                                    leaveCount.incrementAndGet()
                                    padState = ControllerPadState(clientState = ClientState.IDLE)
                                },
                                onRescan = { rescanCount.incrementAndGet() },
                                modifier = Modifier.fillMaxSize().padding(padding),
                            )
                        }
                    }
                }
            }

            // 1. IDLE empty discovery + Rescan button callback.
            HubE2eHarness.waitText(device, "Looking for TVs on this Wi-Fi…")
            HubE2eHarness.clickText(device, "Rescan")
            assertTrue(
                "tapping Rescan did not invoke onRescan",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) { rescanCount.get() == 1 },
            )

            // 2. Local-network permission blocked banner replaces the looking status.
            scenario.onActivity {
                padState = padState.copy(localNetworkBlocked = true)
            }
            HubE2eHarness.waitText(device, "Allow local-network access in Settings, then rescan.")
            assertTrue(
                "looking copy should hide when localNetworkBlocked is true",
                HubE2eHarness.waitGone(device, "Looking for TVs on this Wi-Fi…"),
            )

            // 3. FAILED banner + open host (Connect) + full host (disabled Full button).
            scenario.onActivity {
                padState =
                    ControllerPadState(
                        clientState = ClientState.FAILED,
                        hosts = listOf(openHost, fullHost),
                    )
            }
            HubE2eHarness.waitText(device, "Couldn't reach that TV — check Wi-Fi and retry.")
            HubE2eHarness.waitText(device, "Living Room TV")
            HubE2eHarness.waitText(device, "Hosting Kart")
            HubE2eHarness.waitText(device, "2 of 8 drivers")
            HubE2eHarness.waitText(device, "Rainbow Loop")
            HubE2eHarness.waitText(device, "Den TV")
            HubE2eHarness.waitText(device, "4 of 4 drivers")
            HubE2eHarness.waitText(device, "Canyon Sprint")

            val fullBtn = HubE2eHarness.waitText(device, "Full")
            assertTrue(
                "Full lobby button must be disabled",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isControlEnabled(device, By.text("Full")) == false
                },
            )
            fullBtn.click()
            Thread.sleep(HubE2eHarness.SETTLE_MS)
            assertNull("clicking disabled Full button must not call onConnect", connectedHost.get())

            // Tap Connect on Living Room TV -> AWAITING_CODE (PIN pane).
            HubE2eHarness.clickText(device, "Connect")
            assertTrue(
                "Connect did not report selected host",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    connectedHost.get()?.id == "tv-living"
                },
            )

            // 4. PIN pairing pane: non-digits filtered, Pair disabled until 6 digits entered.
            HubE2eHarness.waitText(device, "Enter the 6 digits on the TV")
            HubE2eHarness.waitText(device, "Pairing code")
            HubE2eHarness.waitText(device, "Pair")
            assertTrue(
                "Pair button must be disabled with empty code",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isControlEnabled(device, By.text("Pair")) == false
                },
            )

            HubE2eHarness.setEditText(device, 0, "12ab3")
            HubE2eHarness.waitText(device, "Pair")
            assertTrue(
                "Pair button must stay disabled with fewer than 6 digits",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isControlEnabled(device, By.text("Pair")) == false
                },
            )

            HubE2eHarness.setEditText(device, 0, "482913")
            assertTrue(
                "Pair button did not enable for valid 6-digit code",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isControlEnabled(device, By.text("Pair")) == true
                },
            )
            HubE2eHarness.clickText(device, "Pair")
            assertTrue(
                "Pair did not submit the 6-digit code",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) { provedCode.get() == "482913" },
            )

            // 5. Room join / Display name pane (singular & plural seat counts + Join game).
            HubE2eHarness.waitText(device, "Paired • 1 seat taken")
            HubE2eHarness.waitText(device, "Display name")
            scenario.onActivity {
                padState = padState.copy(lobby = twoSeatLobby)
            }
            HubE2eHarness.waitText(device, "Paired • 2 seats taken")

            HubE2eHarness.setEditText(device, 0, "Grace")
            HubE2eHarness.clickText(device, "Join game")
            assertTrue(
                "Join game did not pass the edited display name",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) { joinedName.get() == "Grace" },
            )

            // 6. Seated gamepad deck: lobby roster, live race lock, rumble readout, controls, input ticker, Leave.
            HubE2eHarness.waitText(device, "Lobby: Ada, Grace")
            HubE2eHarness.waitText(device, "Race in progress — joining locked")
            HubE2eHarness.waitText(device, "Rumble: 120 ms")
            HubE2eHarness.waitDesc(device, "Analog stick")
            HubE2eHarness.waitDesc(device, "D-pad up")
            HubE2eHarness.waitDesc(device, "D-pad left")
            HubE2eHarness.waitDesc(device, "D-pad down")
            HubE2eHarness.waitDesc(device, "D-pad right")
            for (buttonLabel in listOf("A", "B", "X", "Y", "LB", "RB")) {
                HubE2eHarness.waitText(device, buttonLabel)
            }

            // Interact with face button & D-pad and confirm the off-composition input ticker emits.
            HubE2eHarness.clickText(device, "A")
            HubE2eHarness.clickDesc(device, "D-pad up")
            assertTrue(
                "seated controller pad never emitted input samples",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) { inputSamples.get() > 0 },
            )

            // Leave returns to IDLE discovery state.
            HubE2eHarness.clickText(device, "Leave")
            assertTrue(
                "Leave button did not invoke onLeave",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) { leaveCount.get() == 1 },
            )
            HubE2eHarness.waitText(device, "Looking for TVs on this Wi-Fi…")
        }
    }

    @Test
    fun hubPrefs_persistsSenderIdAndDeviceKeys_andRejectsInvalidEntries() =
        runBlocking {
            val prefs = HubPrefs(HubE2eHarness.targetContext)
            val firstSenderId = prefs.getOrCreateSenderId()
            assertTrue("sender id must be non-blank", firstSenderId.isNotBlank())
            assertEquals("sender id must be stable across reads", firstSenderId, prefs.getOrCreateSenderId())

            val hostId = "e2e-deterministic-tv"
            val keyBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
            prefs.saveDeviceKey(hostId, keyBytes)
            // Blank host id and empty keys must be rejected cleanly.
            prefs.saveDeviceKey("   ", keyBytes)
            prefs.saveDeviceKey("e2e-empty-key-tv", ByteArray(0))

            val loaded = prefs.loadAllDeviceKeys()
            assertArrayEquals("persisted device key mismatch", keyBytes, loaded[hostId])
            assertNull("blank hostId must not be stored", loaded["   "])
            assertNull("empty device key must not be stored", loaded["e2e-empty-key-tv"])
        }
}
