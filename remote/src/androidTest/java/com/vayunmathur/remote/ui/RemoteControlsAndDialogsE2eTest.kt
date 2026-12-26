package com.vayunmathur.remote.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.remote.domain.HostValidation
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.domain.TvQuickApps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for `:remote` active remote controls when seeded and connected to
 * a deterministic loopback mock TV: D-pad, navigation bar, touchpad gestures, volume & live TV
 * status transitions, media playback, channels/HDMI, power, TV keyboard (IME + ASCII fallback),
 * and quick-launch apps dialog.
 */
@RunWith(AndroidJUnit4::class)
class RemoteControlsAndDialogsE2eTest {
    @Before
    fun setUp() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @After
    fun tearDown() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @Test
    fun dpadNavigationVolumeMediaChannelPowerAndLiveStatus_workEndToEnd() {
        val serverSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(
            serverSocket = serverSocket,
            initialPoweredOn = true,
            initialVolumeLevel = 12,
            initialVolumeMax = 25,
            initialVolumeMuted = false,
            initialAppPackage = "",
            initialImeCounter = 0,
        ).use { server ->
            val device = seedAndOpenConnectedRemote(server)

            // Initial live status: Connected + Vol 12/25.
            assertNotNull(
                "Connected status never appeared",
                device.wait(Until.findObject(By.text("Connected")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "initial volume readout missing",
                device.wait(Until.findObject(By.text("Vol 12/25")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )

            // Live status updates: Standby + Muted, then Active App + unmuted volume.
            server.sendPower(false)
            server.sendVolume(level = 12, max = 25, muted = true)
            assertNotNull(
                "Standby status never updated",
                device.wait(Until.findObject(By.text("Standby")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "Muted volume readout never updated",
                device.wait(Until.findObject(By.text("Muted")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )

            server.sendPower(true)
            server.sendVolume(level = 15, max = 25, muted = false)
            server.sendImeUpdate(imeCounter = 3, appPackage = "com.google.android.youtube.tv", label = "Search")
            assertNotNull(
                "active app readout never updated to YouTube",
                device.wait(Until.findObject(By.text("App: YouTube")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "updated volume readout Vol 15/25 never appeared",
                device.wait(Until.findObject(By.text("Vol 15/25")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )

            // D-pad directional keys + center OK.
            tapDescAndAssertKey(device, server, "Navigate up", TvKeyCode.DPAD_UP)
            tapDescAndAssertKey(device, server, "Navigate down", TvKeyCode.DPAD_DOWN)
            tapDescAndAssertKey(device, server, "Navigate left", TvKeyCode.DPAD_LEFT)
            tapDescAndAssertKey(device, server, "Navigate right", TvKeyCode.DPAD_RIGHT)
            tapDescAndAssertKey(device, server, "Select", TvKeyCode.DPAD_CENTER)

            // Navigation row (Back, Home, Search).
            tapDescAndAssertKey(device, server, "Back", TvKeyCode.BACK)
            tapDescAndAssertKey(device, server, "Home", TvKeyCode.HOME)
            tapDescAndAssertKey(device, server, "Search", TvKeyCode.SEARCH)

            // Volume pill (Volume up, Volume down, Mute — sent as START_LONG + END_LONG pulses).
            tapDescAndAssertKey(device, server, "Volume up", TvKeyCode.VOLUME_UP)
            tapDescAndAssertKey(device, server, "Volume down", TvKeyCode.VOLUME_DOWN)
            tapDescAndAssertKey(device, server, "Mute", TvKeyCode.VOLUME_MUTE)

            // Media playback controls.
            tapDescAndAssertKey(device, server, "Rewind", TvKeyCode.MEDIA_REWIND)
            tapDescAndAssertKey(device, server, "Play or pause", TvKeyCode.MEDIA_PLAY_PAUSE)
            tapDescAndAssertKey(device, server, "Fast forward", TvKeyCode.MEDIA_FAST_FORWARD)

            // Channel + HDMI Input pill.
            tapTextAndAssertKey(device, server, "CH+", TvKeyCode.CHANNEL_UP)
            tapTextAndAssertKey(device, server, "CH\u2212", TvKeyCode.CHANNEL_DOWN)
            tapDescAndAssertKey(device, server, "Input", TvKeyCode.TV_INPUT)

            // Top-bar Power key.
            tapDescAndAssertKey(device, server, "Power", TvKeyCode.POWER)

            // Keepalive ping response verified over the same session.
            assertTrue(
                "client never answered server PingRequest(77)",
                server.awaitMessage { it == RemoteProtocol.Message.PingResponse(77) },
            )
            assertEquals(RemoteE2eHarness.packageName(), device.currentPackageName)
        }
    }

    @Test
    fun touchpadMode_tapAndSwipe_sendNavigationKeys() {
        val serverSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(serverSocket = serverSocket).use { server ->
            val device = seedAndOpenConnectedRemote(server)

            device.wait(Until.findObject(By.text("Touchpad")), RemoteE2eHarness.SHORT_TIMEOUT_MS)!!.click()
            val touchpad =
                device.wait(Until.findObject(By.text(TOUCHPAD_HINT)), RemoteE2eHarness.CONTENT_TIMEOUT_MS)
            assertNotNull("touchpad hint never appeared", touchpad)

            // Tap selects (DPAD_CENTER).
            touchpad!!.click()
            assertTrue(
                "touchpad tap did not emit DPAD_CENTER",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_CENTER) },
            )

            // Drag swipes emit directional D-pad keys.
            val bounds = touchpad.visibleBounds
            val cx = bounds.centerX()
            val cy = bounds.centerY()
            val delta = 120
            device.swipe(cx - delta, cy, cx + delta, cy, 12)
            assertTrue(
                "touchpad right swipe did not emit DPAD_RIGHT",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_RIGHT) },
            )
            device.swipe(cx + delta, cy, cx - delta, cy, 12)
            assertTrue(
                "touchpad left swipe did not emit DPAD_LEFT",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_LEFT) },
            )
            device.swipe(cx, cy - delta, cx, cy + delta, 12)
            assertTrue(
                "touchpad down swipe did not emit DPAD_DOWN",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_DOWN) },
            )
            device.swipe(cx, cy + delta, cx, cy - delta, 12)
            assertTrue(
                "touchpad up swipe did not emit DPAD_UP",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_UP) },
            )

            // Switching back to D-pad restores the circular OK control.
            device.findObject(By.text("D-pad"))!!.click()
            assertNotNull(
                "D-pad OK button did not return",
                device.wait(Until.findObject(By.text("OK")), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
        }
    }

    @Test
    fun keyboardDialog_activeImeBatchEditAndFallbackKeyPresses() {
        // Part 1: Active IME field uses ImeBatchEdit + Backspace/Enter keys.
        val imeSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(
            serverSocket = imeSocket,
            initialAppPackage = "com.google.android.youtube.tv",
            initialImeCounter = 4,
            initialFieldLabel = "Search",
        ).use { server ->
            val device = seedAndOpenConnectedRemote(server)
            assertNotNull(
                device.wait(Until.findObject(By.text("App: YouTube")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )

            device.findObject(By.desc("Keyboard"))!!.click()
            assertNotNull(
                "TV Keyboard dialog never opened",
                device.wait(Until.findObject(By.text(KEYBOARD_TITLE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "active IME field banner missing",
                device.wait(Until.findObject(By.text("Active TV field: Search")), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue(
                "Send must be disabled while text is empty",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(KEYBOARD_SEND)) == false
                },
            )

            device.findObject(By.text("Backspace"))!!.click()
            assertTrue(
                "Backspace did not send DEL",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DEL) },
            )
            device.findObject(By.text("Enter"))!!.click()
            assertTrue(
                "Enter did not send ENTER",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.ENTER) },
            )

            val input =
                device.wait(
                    Until.findObject(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                    RemoteE2eHarness.SHORT_TIMEOUT_MS,
                )
            assertNotNull("keyboard input field missing", input)
            RemoteE2eHarness.setFieldText(input!!, "nature 4k")
            assertTrue(
                "Send did not enable after typing text",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(KEYBOARD_SEND)) == true
                },
            )
            device.findObject(By.text(KEYBOARD_SEND))!!.click()
            assertTrue(
                "ImeBatchEdit with 'nature 4k' never reached server",
                server.awaitMessage { msg ->
                    msg is RemoteProtocol.Message.ImeBatchEdit &&
                        msg.edits.any { it.value == "nature 4k" }
                },
            )

            device.findObject(By.text(ACTION_CLOSE))!!.click()
            assertTrue(
                "TV Keyboard dialog did not dismiss on Close",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text(KEYBOARD_TITLE)) == null
                },
            )
        }

        // Part 2: No active IME field falls back to ASCII KeyInject presses.
        val fallbackSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(
            serverSocket = fallbackSocket,
            initialAppPackage = "",
            initialImeCounter = 0,
        ).use { server ->
            val device = seedAndOpenConnectedRemote(server)
            device.findObject(By.desc("Keyboard"))!!.click()
            assertNotNull(
                "keyboard fallback banner missing when no IME field is active",
                device.wait(Until.findObject(By.text(KEYBOARD_FALLBACK)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            val input =
                device.wait(
                    Until.findObject(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                    RemoteE2eHarness.SHORT_TIMEOUT_MS,
                )
            RemoteE2eHarness.setFieldText(input!!, "hi")
            assertTrue(
                "Send did not enable for fallback text",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(KEYBOARD_SEND)) == true
                },
            )
            device.findObject(By.text(KEYBOARD_SEND))!!.click()
            val expectedH = TvKeyCode.keyCodeForAscii('h')!!
            val expectedI = TvKeyCode.keyCodeForAscii('i')!!
            assertTrue(
                "ASCII fallback key 'h' never reached server",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(expectedH) },
            )
            assertTrue(
                "ASCII fallback key 'i' never reached server",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(expectedI) },
            )
            device.findObject(By.text(ACTION_CLOSE))!!.click()
        }
    }

    @Test
    fun appsDialog_launchesCustomUrlPresetAndClosesCleanly() {
        val serverSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(serverSocket = serverSocket).use { server ->
            val device = seedAndOpenConnectedRemote(server)

            // Open Apps dialog: all presets visible, Open disabled while custom URL is blank.
            device.findObject(By.desc("Apps"))!!.click()
            assertNotNull(
                "Launch on TV dialog never opened",
                device.wait(Until.findObject(By.text(APPS_TITLE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            for (preset in TvQuickApps.PRESETS) {
                assertNotNull("preset ${preset.name} missing in AppsDialog", device.findObject(By.text(preset.name)))
            }
            assertTrue(
                "Open must be disabled while custom URL is empty",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(APPS_OPEN)) == false
                },
            )

            // Custom URL launch sends AppLinkLaunchRequest and closes dialog.
            val urlField =
                device.wait(
                    Until.findObject(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                    RemoteE2eHarness.SHORT_TIMEOUT_MS,
                )
            RemoteE2eHarness.setFieldText(urlField!!, "ma-tv://custom-e2e")
            assertTrue(
                "Open did not enable after typing custom URL",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(APPS_OPEN)) == true
                },
            )
            device.findObject(By.text(APPS_OPEN))!!.click()
            assertTrue(
                "custom app link request never reached server",
                server.awaitMessage { it == RemoteProtocol.Message.AppLinkLaunchRequest("ma-tv://custom-e2e") },
            )
            assertTrue(
                "Apps dialog did not close after launching custom URL",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text(APPS_TITLE)) == null
                },
            )

            // Preset launch sends preset app link and closes dialog.
            device.findObject(By.desc("Apps"))!!.click()
            assertNotNull(device.wait(Until.findObject(By.text(APPS_TITLE)), RemoteE2eHarness.SHORT_TIMEOUT_MS))
            device.findObject(By.text("YouPipe"))!!.click()
            assertTrue(
                "preset YouPipe app link never reached server",
                server.awaitMessage { it == RemoteProtocol.Message.AppLinkLaunchRequest("ma-tv://youpipe") },
            )
            assertTrue(
                "Apps dialog did not close after preset launch",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text(APPS_TITLE)) == null
                },
            )

            // Re-open and Close dismisses without sending another launch.
            device.findObject(By.desc("Apps"))!!.click()
            assertNotNull(device.wait(Until.findObject(By.text(APPS_TITLE)), RemoteE2eHarness.SHORT_TIMEOUT_MS))
            device.findObject(By.text(ACTION_CLOSE))!!.click()
            assertTrue(
                "Apps dialog did not dismiss on Close",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text(APPS_TITLE)) == null
                },
            )
        }
    }

    private fun seedAndOpenConnectedRemote(server: LoopbackRemoteServer): UiDevice {
        val tv =
            SavedTv(
                id = HostValidation.deviceIdFor("127.0.0.1", server.port),
                name = "Living Room TV",
                host = "127.0.0.1",
                port = server.port,
                certSha256Hex = RemoteE2eHarness.primaryTvCertSha256,
                lastConnectedAtMs = RemoteE2eHarness.FIXED_CONNECTED_AT_PRIMARY_MS,
            )
        RemoteE2eHarness.seedSavedTvs(listOf(tv))
        val device = RemoteE2eHarness.launchApp()
        val row = device.wait(Until.findObject(By.text("Living Room TV")), RemoteE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("seeded TV row missing on device list", row)
        row!!.click()
        assertTrue("loopback remote server never completed mTLS handshake", server.awaitConnected())
        assertTrue(
            "Power button never became enabled after connect",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(
                    device,
                    By.pkg(RemoteE2eHarness.packageName()).desc("Power"),
                ) == true
            },
        )
        return device
    }

    private fun tapDescAndAssertKey(
        device: UiDevice,
        server: LoopbackRemoteServer,
        desc: String,
        expectedKeyCode: Int,
    ) {
        val selector = By.pkg(RemoteE2eHarness.packageName()).desc(desc)
        val firstMatch = RemoteE2eHarness.scrollToObject(device, selector)
        assertNotNull("control with desc '$desc' not found", firstMatch)
        // RemoteScreen has both a TopAppBar "Back" navigation arrow and a remote-pad "Back" key;
        // pick the lower control inside the app package when multiple matches share the same desc.
        val control =
            if (desc == "Back") {
                device.findObjects(selector).orEmpty().maxByOrNull { it.visibleBounds.top } ?: firstMatch
            } else {
                firstMatch
            }
        control!!.click()
        assertTrue(
            "tapping '$desc' did not transmit keyCode $expectedKeyCode",
            server.awaitMessage { msg ->
                msg is RemoteProtocol.Message.KeyInject && msg.keyCode == expectedKeyCode
            },
        )
    }

    private fun tapTextAndAssertKey(
        device: UiDevice,
        server: LoopbackRemoteServer,
        text: String,
        expectedKeyCode: Int,
    ) {
        val control = RemoteE2eHarness.scrollToObject(device, By.text(text))
        assertNotNull("control with text '$text' not found", control)
        control!!.click()
        assertTrue(
            "tapping '$text' did not transmit keyCode $expectedKeyCode",
            server.awaitMessage { msg ->
                msg is RemoteProtocol.Message.KeyInject && msg.keyCode == expectedKeyCode
            },
        )
    }

    private companion object {
        const val TOUCHPAD_HINT = "Swipe to navigate \u00B7 Tap to select"
        const val KEYBOARD_TITLE = "TV Keyboard"
        const val KEYBOARD_FALLBACK = "No text box detected \u2014 letters will be sent as key presses."
        const val KEYBOARD_SEND = "Send"
        const val APPS_TITLE = "Launch on TV"
        const val APPS_OPEN = "Open"
        const val ACTION_CLOSE = "Close"
    }
}
