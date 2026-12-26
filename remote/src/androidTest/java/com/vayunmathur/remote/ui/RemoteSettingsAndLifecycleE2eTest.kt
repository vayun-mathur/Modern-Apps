package com.vayunmathur.remote.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.remote.domain.HostValidation
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvKeyCode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for `:remote` settings/preferences persistence, bottom action bar
 * (Captions, TV Settings, Phone volume toggle), Forget TV dialog, certificate mismatch re-pair
 * flow, and disconnected/reconnecting disabled-control states.
 */
@RunWith(AndroidJUnit4::class)
class RemoteSettingsAndLifecycleE2eTest {
    @Before
    fun setUp() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @After
    fun tearDown() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @Test
    fun actionBarSettingsAndPreferences_sendKeysAndPersistAcrossRelaunch() {
        val serverSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(serverSocket = serverSocket).use { server ->
            val tv =
                seedTv(
                    name = "Living Room TV",
                    port = server.port,
                    certSha256 = RemoteE2eHarness.primaryTvCertSha256,
                )
            val device = openSeededTv(tv.name)
            assertTrue("loopback server never connected", server.awaitConnected())
            assertTrue(
                "controls never enabled after connect",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(
                        device,
                        By.pkg(RemoteE2eHarness.packageName()).desc("Power"),
                    ) == true
                },
            )

            // Bottom action bar: Captions and TV Settings send real key codes.
            val captions = RemoteE2eHarness.scrollToObject(device, By.desc("Captions"))
            assertNotNull("Captions button missing", captions)
            captions!!.click()
            assertTrue(
                "Captions did not emit TvKeyCode.CAPTIONS",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.CAPTIONS) },
            )

            val settings = RemoteE2eHarness.scrollToObject(device, By.desc("Settings"))
            assertNotNull("Settings button missing", settings)
            settings!!.click()
            assertTrue(
                "Settings did not emit TvKeyCode.SETTINGS",
                server.awaitMessage { it == RemoteProtocol.Message.KeyInject(TvKeyCode.SETTINGS) },
            )

            // Toggle Phone volume keys off and switch to Touchpad mode.
            val hwVolOn = RemoteE2eHarness.scrollToObject(device, By.text(HW_VOLUME_ON))
            assertNotNull("Phone vol chip missing", hwVolOn)
            hwVolOn!!.click()
            assertNotNull(
                "Phone vol chip did not toggle to Phone vol off",
                device.wait(Until.findObject(By.text(HW_VOLUME_OFF)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )

            device.findObject(By.text("Touchpad"))!!.click()
            assertNotNull(
                "Touchpad hint never appeared",
                device.wait(Until.findObject(By.text(TOUCHPAD_HINT)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )

            // Relaunch cold into the same TV and confirm both preferences persisted in DataStore.
            val relaunched =
                RemoteE2eHarness.launchApp(
                    deviceIdExtra = tv.id,
                    waitForSelector = By.text("Living Room TV"),
                )
            assertNotNull(
                "Touchpad mode did not persist across relaunch",
                relaunched.wait(Until.findObject(By.text(TOUCHPAD_HINT)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            val persistedHwVolOff = RemoteE2eHarness.scrollToObject(relaunched, By.text(HW_VOLUME_OFF))
            assertNotNull("Phone vol off preference did not persist across relaunch", persistedHwVolOff)

            // Toggle back on and verify UI reflects Phone vol again.
            persistedHwVolOff!!.click()
            assertNotNull(
                "Phone vol chip did not toggle back on",
                relaunched.wait(Until.findObject(By.text(HW_VOLUME_ON)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertEquals(RemoteE2eHarness.packageName(), relaunched.currentPackageName)
        }
    }

    @Test
    fun forgetDeviceDialog_cancelKeepsTv_confirmRemovesTvAndReturnsToList() {
        val serverSocket = RemoteE2eHarness.openStandaloneLoopbackSocket(RemoteE2eHarness.primaryTvIdentity)
        LoopbackRemoteServer(serverSocket = serverSocket).use { server ->
            val tv =
                seedTv(
                    name = "Living Room TV",
                    port = server.port,
                    certSha256 = RemoteE2eHarness.primaryTvCertSha256,
                )
            val device = openSeededTv(tv.name)

            // Open Forget dialog and tap Cancel: stays on RemoteScreen and keeps TV saved.
            device.wait(Until.findObject(By.desc(FORGET_TV_DESC)), RemoteE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
            assertNotNull(
                "Forget dialog title never appeared",
                device.wait(Until.findObject(By.text("Forget Living Room TV?")), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertNotNull(
                "Forget dialog body missing",
                device.findObject(By.text(FORGET_DIALOG_BODY)),
            )
            device.findObject(By.text(ACTION_CANCEL))!!.click()
            assertTrue(
                "Forget dialog did not close on Cancel",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text("Forget Living Room TV?")) == null
                },
            )
            assertEquals(1, RemoteE2eHarness.readSavedTvs().size)

            // Open Forget dialog again and confirm: removes TV and returns to DeviceListScreen.
            device.findObject(By.desc(FORGET_TV_DESC))!!.click()
            assertNotNull(
                device.wait(Until.findObject(By.text("Forget Living Room TV?")), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            device.findObject(By.text(FORGET_CONFIRM))!!.click()

            assertTrue(
                "forgetting TV did not return to DeviceListScreen",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                    device.findObject(By.text("TV Remote")) != null &&
                        device.findObject(By.text("Living Room TV")) == null
                },
            )
            assertTrue("forgotten TV still persisted in RemotePrefs", RemoteE2eHarness.readSavedTvs().isEmpty())
        }
    }

    @Test
    fun certMismatch_showsRepairActionAndOpensPairDialog() {
        val serverSocket =
            RemoteE2eHarness.openStandaloneLoopbackSocket(
                tvIdentity = RemoteE2eHarness.rotatedTvIdentity,
                needClientAuth = false,
            )
        LoopbackRemoteServer(serverSocket = serverSocket).use { server ->
            // Seed TV pinned to primaryTvCertSha256 while server presents rotatedTvIdentity.
            val tv = seedTv(name = "Rotated TV", port = server.port, certSha256 = RemoteE2eHarness.primaryTvCertSha256)
            val device = openSeededTv(tv.name)

            assertNotNull(
                "certificate mismatch status never appeared",
                device.wait(Until.findObject(By.text(STATUS_CERT_MISMATCH)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            val repairButton = device.wait(Until.findObject(By.text(ACTION_REPAIR)), RemoteE2eHarness.SHORT_TIMEOUT_MS)
            assertNotNull("Pair again button missing on cert mismatch", repairButton)
            assertTrue(
                "Power button must stay disabled on cert mismatch",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(
                        device,
                        By.pkg(RemoteE2eHarness.packageName()).desc("Power"),
                    ) == false
                },
            )

            // Tapping Pair again opens PairTvDialog for the same TV.
            repairButton!!.click()
            assertNotNull(
                "PairTvDialog did not open from Pair again button",
                device.wait(Until.findObject(By.text("Pair with Rotated TV")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            device.findObject(By.text(ACTION_CANCEL))!!.click()
            assertTrue(
                "PairTvDialog did not close on Cancel",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text("Pair with Rotated TV")) == null
                },
            )
        }
    }

    @Test
    fun unreachableTv_showsReconnectingAndDisablesRemoteKeys() {
        val refusedPort = RemoteE2eHarness.allocateRefusedLoopbackPort()
        val tv = seedTv(name = "Offline TV", port = refusedPort, certSha256 = RemoteE2eHarness.primaryTvCertSha256)
        val device = openSeededTv(tv.name)

        assertTrue(
            "expected Connecting or Reconnecting status for refused TV port",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(STATUS_RECONNECTING)) != null ||
                    device.findObject(By.text(STATUS_CONNECTING)) != null
            },
        )
        assertTrue(
            "Power must be disabled while disconnected/reconnecting",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(
                    device,
                    By.pkg(RemoteE2eHarness.packageName()).desc("Power"),
                ) == false
            },
        )
        assertTrue(
            "Navigate up must be disabled while disconnected/reconnecting",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(
                    device,
                    By.pkg(RemoteE2eHarness.packageName()).desc("Navigate up"),
                ) == false
            },
        )

        // Local preference controls remain usable even while offline.
        device.findObject(By.text("Touchpad"))!!.click()
        assertNotNull(
            "Touchpad mode did not toggle while offline",
            device.wait(Until.findObject(By.text(TOUCHPAD_HINT)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertNotNull("Forget TV action must remain available offline", device.findObject(By.desc(FORGET_TV_DESC)))
        assertEquals(RemoteE2eHarness.packageName(), device.currentPackageName)
    }

    private fun seedTv(
        name: String,
        port: Int,
        certSha256: String,
    ): SavedTv {
        val tv =
            SavedTv(
                id = HostValidation.deviceIdFor("127.0.0.1", port),
                name = name,
                host = "127.0.0.1",
                port = port,
                certSha256Hex = certSha256,
                lastConnectedAtMs = RemoteE2eHarness.FIXED_CONNECTED_AT_PRIMARY_MS,
            )
        RemoteE2eHarness.seedSavedTvs(listOf(tv))
        return tv
    }

    private fun openSeededTv(name: String): UiDevice {
        val device = RemoteE2eHarness.launchApp()
        val row = device.wait(Until.findObject(By.text(name)), RemoteE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("seeded TV '$name' missing on device list", row)
        row!!.click()
        assertNotNull(
            "Remote screen for '$name' never opened",
            device.wait(Until.findObject(By.desc(FORGET_TV_DESC)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private companion object {
        const val TOUCHPAD_HINT = "Swipe to navigate \u00B7 Tap to select"
        const val HW_VOLUME_ON = "Phone vol"
        const val HW_VOLUME_OFF = "Phone vol off"
        const val FORGET_TV_DESC = "Forget TV"
        const val FORGET_DIALOG_BODY = "You will need to pair again to control this TV."
        const val FORGET_CONFIRM = "Forget"
        const val ACTION_CANCEL = "Cancel"
        const val STATUS_CERT_MISMATCH = "TV certificate changed \u2014 pair again"
        const val STATUS_CONNECTING = "Connecting\u2026"
        const val STATUS_RECONNECTING = "Reconnecting\u2026"
        const val ACTION_REPAIR = "Pair again"
    }
}
