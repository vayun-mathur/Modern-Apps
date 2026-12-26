package com.vayunmathur.remote.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.remote.domain.HostValidation
import com.vayunmathur.remote.domain.SavedTv
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for `:remote` device discovery, empty state, manual IP entry,
 * pairing dialog (validation, bad code, failed/retry, cancel, full pairing), and saved TVs.
 */
@RunWith(AndroidJUnit4::class)
class RemoteDeviceListAndPairingE2eTest {
    @Before
    fun setUp() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @After
    fun tearDown() {
        RemoteE2eHarness.resetRemotePrefs()
    }

    @Test
    fun launch_emptyState_settlesAndManualScanRefreshes() {
        val device = RemoteE2eHarness.launchApp()

        // Device list settles past Route.Loading into either the honest empty state
        // (after the 2 s initial NSD refresh burst) or the API 37 local-network banner.
        assertTrue(
            "device list never settled on empty or local-network state",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(EMPTY_TITLE)) != null ||
                    device.findObject(By.text(LOCAL_NETWORK_TITLE)) != null
            },
        )
        assertNotNull(
            "Add by IP FAB missing on device list",
            device.findObject(By.desc(ADD_BY_IP)),
        )
        val refreshButton = device.findObject(By.desc(SCAN_FOR_TVS))
        assertNotNull("Scan for TVs action missing in top bar", refreshButton)

        // Triggering manual scan stays alive and re-settles cleanly.
        refreshButton!!.click()
        assertTrue(
            "device list did not stay responsive after manual scan refresh",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(EMPTY_TITLE)) != null ||
                    device.findObject(By.text(SCANNING_TITLE)) != null ||
                    device.findObject(By.text(LOCAL_NETWORK_TITLE)) != null
            },
        )
        assertEquals(RemoteE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun manualAddDialog_validatesHostAndPort_andCancelDismisses() {
        val device = RemoteE2eHarness.launchApp()

        val fab = device.wait(Until.findObject(By.desc(ADD_BY_IP)), RemoteE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Add by IP FAB never appeared", fab)
        fab!!.click()

        assertNotNull(
            "manual add dialog never opened",
            device.wait(Until.findObject(By.text(MANUAL_DIALOG_TITLE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val continueButton = device.findObject(By.text(MANUAL_CONTINUE))
        assertNotNull("Continue to pair button missing", continueButton)
        assertTrue(
            "Continue must be disabled when host is blank",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(device, By.text(MANUAL_CONTINUE)) == false
            },
        )

        val fields =
            device.wait(
                Until.findObjects(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                RemoteE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("manual add fields missing", fields)
        assertTrue("expected 3 fields (name, host, port)", fields!!.size >= 3)

        // Invalid host shows inline validation error and keeps submit disabled.
        RemoteE2eHarness.setFieldText(fields[1], "bad host!")
        assertNotNull(
            "invalid host validation error never appeared",
            device.wait(Until.findObject(By.text(MANUAL_ERROR_HOST)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue must stay disabled for invalid host",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(device, By.text(MANUAL_CONTINUE)) == false
            },
        )

        // Valid host with out-of-range port shows port error and keeps submit disabled.
        RemoteE2eHarness.setFieldText(fields[1], "127.0.0.1")
        RemoteE2eHarness.setFieldText(fields[2], "0")
        assertNotNull(
            "invalid port validation error never appeared for port 0",
            device.wait(Until.findObject(By.text(MANUAL_ERROR_PORT)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue must stay disabled for port 0",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(device, By.text(MANUAL_CONTINUE)) == false
            },
        )

        RemoteE2eHarness.setFieldText(fields[2], "70000")
        assertNotNull(
            "invalid port validation error missing for port 70000",
            device.wait(Until.findObject(By.text(MANUAL_ERROR_PORT)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Valid host + valid port clears errors and enables Continue.
        RemoteE2eHarness.setFieldText(fields[0], "Living Room TV")
        RemoteE2eHarness.setFieldText(fields[2], "6466")
        assertTrue(
            "Continue did not enable for valid host and port",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(device, By.text(MANUAL_CONTINUE)) == true
            },
        )

        // Cancel dismisses the dialog back to the device list without saving anything.
        device.findObject(By.text(ACTION_CANCEL))!!.click()
        assertTrue(
            "manual add dialog did not close on Cancel",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(MANUAL_DIALOG_TITLE)) == null
            },
        )
        assertTrue("cancelling manual add must not save any TV", RemoteE2eHarness.readSavedTvs().isEmpty())
    }

    @Test
    fun pairingDialog_unreachableHost_showsFailedRetryAndCancel() {
        val refusedPort = RemoteE2eHarness.allocateRefusedLoopbackPort()
        val device = RemoteE2eHarness.launchApp()

        openManualAddAndSubmit(device, name = "Offline TV", host = "127.0.0.1", port = refusedPort)

        assertNotNull(
            "pair dialog title never appeared",
            device.wait(Until.findObject(By.text("Pair with Offline TV")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "pairing failure state never appeared for refused port",
            device.wait(Until.findObject(By.textStartsWith(PAIR_ERROR_PREFIX)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val retry = device.wait(Until.findObject(By.text(PAIR_RETRY)), RemoteE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Retry button missing after pairing failure", retry)
        retry!!.click()

        assertNotNull(
            "pair dialog did not remain open and report failure after Retry",
            device.wait(Until.findObject(By.textStartsWith(PAIR_ERROR_PREFIX)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text(ACTION_CANCEL))!!.click()
        assertTrue(
            "pair dialog did not dismiss on Cancel",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text("Pair with Offline TV")) == null
            },
        )
        assertTrue("failed/cancelled pairing must not save a TV", RemoteE2eHarness.readSavedTvs().isEmpty())
    }

    @Test
    fun pairingDialog_validatesCodeFormatRejectsBadCodeAndCancelsCleanly() {
        val (remoteSocket, pairingSocket) =
            RemoteE2eHarness.openContiguousLoopbackSockets(RemoteE2eHarness.primaryTvIdentity)
        val remotePort = remoteSocket.localPort
        remoteSocket.close()

        LoopbackPairingServer(pairingSocket, serverName = "Living Room TV").use {
            val device = RemoteE2eHarness.launchApp()
            openManualAddAndSubmit(device, name = "Living Room TV", host = "127.0.0.1", port = remotePort)

            assertNotNull(
                "pair dialog never reached awaiting-code state",
                device.wait(Until.findObject(By.text(PAIR_WAITING_CODE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertTrue(
                "Pair button must be disabled before entering a code",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(PAIR_CONFIRM)) == false
                },
            )

            val codeField =
                device.wait(
                    Until.findObject(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                    RemoteE2eHarness.SHORT_TIMEOUT_MS,
                )
            assertNotNull("pairing code text field missing", codeField)

            // Too short -> format error, Pair disabled.
            RemoteE2eHarness.setFieldText(codeField!!, "123")
            assertNotNull(
                "code format error never appeared for short code",
                device.wait(Until.findObject(By.text(PAIR_CODE_INVALID)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue(
                "Pair button must stay disabled for short code",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(PAIR_CONFIRM)) == false
                },
            )

            // Non-hex characters -> format error, Pair disabled.
            RemoteE2eHarness.setFieldText(codeField, "ZZZZZZ")
            assertNotNull(
                "code format error missing for non-hex code",
                device.wait(Until.findObject(By.text(PAIR_CODE_INVALID)), RemoteE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue(
                "Pair button must stay disabled for non-hex code",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(PAIR_CONFIRM)) == false
                },
            )

            // Syntactically valid wrong 6-char hex code -> Pair enables, submitting shows bad-code error.
            val wrongCode = RemoteE2eHarness.wrongHexCodeFor(RemoteE2eHarness.primaryPairingSecret.code)
            RemoteE2eHarness.setFieldText(codeField, wrongCode)
            assertTrue(
                "Pair button did not enable for 6-char hex code",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    RemoteE2eHarness.isControlEnabled(device, By.text(PAIR_CONFIRM)) == true
                },
            )
            device.findObject(By.text(PAIR_CONFIRM))!!.click()
            assertNotNull(
                "bad pairing code error never appeared",
                device.wait(Until.findObject(By.text(PAIR_ERROR_BAD_CODE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
            )

            // Cancel closes dialog without persisting a TV.
            device.findObject(By.text(ACTION_CANCEL))!!.click()
            assertTrue(
                "pair dialog did not close on Cancel",
                RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                    device.findObject(By.text("Pair with Living Room TV")) == null
                },
            )
            assertTrue("cancelled pairing must not persist TV", RemoteE2eHarness.readSavedTvs().isEmpty())
        }
    }

    @Test
    fun pairingDialog_validCode_pairsSavesAndConnectsToRemote() {
        val (remoteSocket, pairingSocket) =
            RemoteE2eHarness.openContiguousLoopbackSockets(RemoteE2eHarness.primaryTvIdentity)
        val remotePort = remoteSocket.localPort

        LoopbackRemoteServer(remoteSocket, initialAppPackage = "").use { remoteServer ->
            LoopbackPairingServer(pairingSocket, serverName = "Living Room TV").use {
                val device = RemoteE2eHarness.launchApp()
                openManualAddAndSubmit(device, name = "Living Room TV", host = "127.0.0.1", port = remotePort)

                assertNotNull(
                    "pair dialog never reached awaiting-code state",
                    device.wait(Until.findObject(By.text(PAIR_WAITING_CODE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
                )
                val codeField =
                    device.wait(
                        Until.findObject(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                        RemoteE2eHarness.SHORT_TIMEOUT_MS,
                    )
                assertNotNull("pairing code input missing", codeField)
                RemoteE2eHarness.setFieldText(codeField!!, RemoteE2eHarness.primaryPairingSecret.code)

                assertTrue(
                    "Pair button never enabled for valid code",
                    RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                        RemoteE2eHarness.isControlEnabled(device, By.text(PAIR_CONFIRM)) == true
                    },
                )
                device.findObject(By.text(PAIR_CONFIRM))!!.click()

                // Pairing succeeds -> navigates to RemoteScreen and connects to the loopback TV.
                assertNotNull(
                    "Remote screen for paired TV never opened",
                    device.wait(Until.findObject(By.text("Living Room TV")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
                )
                assertTrue("loopback remote server never received mTLS connection", remoteServer.awaitConnected())
                assertNotNull(
                    "Connected status never appeared on Remote screen",
                    device.wait(Until.findObject(By.text("Connected")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
                )

                // Navigate back to device list: paired TV is persisted and listed under Saved TVs.
                device.pressBack()
                assertNotNull(
                    "Saved TVs header never appeared after pairing",
                    device.wait(Until.findObject(By.text(SECTION_SAVED_TVS)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
                )
                assertNotNull(
                    "paired TV subtitle missing from device list",
                    device.wait(
                        Until.findObject(By.text("Paired \u00B7 127.0.0.1:$remotePort")),
                        RemoteE2eHarness.SHORT_TIMEOUT_MS,
                    ),
                )
                assertEquals(1, RemoteE2eHarness.readSavedTvs().size)
            }
        }
    }

    @Test
    fun savedTvs_listsSeededDevicesAndDeepLinkIntentOpensTarget() {
        val portA = RemoteE2eHarness.allocateRefusedLoopbackPort()
        val portB = RemoteE2eHarness.allocateRefusedLoopbackPort()
        val tvA =
            SavedTv(
                id = HostValidation.deviceIdFor("127.0.0.1", portA),
                name = "Living Room TV",
                host = "127.0.0.1",
                port = portA,
                certSha256Hex = RemoteE2eHarness.primaryTvCertSha256,
                lastConnectedAtMs = RemoteE2eHarness.FIXED_CONNECTED_AT_PRIMARY_MS,
            )
        val tvB =
            SavedTv(
                id = HostValidation.deviceIdFor("127.0.0.1", portB),
                name = "Bedroom TV",
                host = "127.0.0.1",
                port = portB,
                certSha256Hex = RemoteE2eHarness.primaryTvCertSha256,
                lastConnectedAtMs = RemoteE2eHarness.FIXED_CONNECTED_AT_SECONDARY_MS,
            )
        RemoteE2eHarness.seedSavedTvs(listOf(tvA, tvB))

        val device = RemoteE2eHarness.launchApp()
        assertNotNull(
            "Saved TVs header missing",
            device.wait(Until.findObject(By.text(SECTION_SAVED_TVS)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull("first saved TV missing", device.findObject(By.text("Living Room TV")))
        assertNotNull("second saved TV missing", device.findObject(By.text("Bedroom TV")))
        assertNotNull(
            "first TV host subtitle missing",
            device.findObject(By.text("Paired \u00B7 127.0.0.1:$portA")),
        )
        assertTrue("empty state should not render when TVs are saved", device.findObject(By.text(EMPTY_TITLE)) == null)

        // Deep-link launch via EXTRA_DEVICE_ID opens directly into Bedroom TV's remote screen.
        val deepLinked =
            RemoteE2eHarness.launchApp(
                deviceIdExtra = tvB.id,
                waitForSelector = By.text("Bedroom TV"),
            )
        assertNotNull(
            "D-pad mode chip missing on deep-linked remote screen",
            deepLinked.wait(Until.findObject(By.text("D-pad")), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(RemoteE2eHarness.packageName(), deepLinked.currentPackageName)
    }

    private fun openManualAddAndSubmit(
        device: androidx.test.uiautomator.UiDevice,
        name: String,
        host: String,
        port: Int,
    ) {
        val fab = device.wait(Until.findObject(By.desc(ADD_BY_IP)), RemoteE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Add by IP FAB missing", fab)
        fab!!.click()
        assertNotNull(
            "manual add dialog never opened",
            device.wait(Until.findObject(By.text(MANUAL_DIALOG_TITLE)), RemoteE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val fields =
            device.wait(
                Until.findObjects(By.clazz(RemoteE2eHarness.EDIT_TEXT_CLASS)),
                RemoteE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("manual add fields missing", fields)
        RemoteE2eHarness.setFieldText(fields!![0], name)
        RemoteE2eHarness.setFieldText(fields[1], host)
        RemoteE2eHarness.setFieldText(fields[2], port.toString())
        assertTrue(
            "Continue to pair never enabled",
            RemoteE2eHarness.pollUntil(RemoteE2eHarness.SHORT_TIMEOUT_MS) {
                RemoteE2eHarness.isControlEnabled(device, By.text(MANUAL_CONTINUE)) == true
            },
        )
        device.findObject(By.text(MANUAL_CONTINUE))!!.click()
    }

    private companion object {
        const val EMPTY_TITLE = "No Google TVs found"
        const val SCANNING_TITLE = "Scanning local Wi-Fi\u2026"
        const val LOCAL_NETWORK_TITLE = "Local network permission required"
        const val SECTION_SAVED_TVS = "Saved TVs"
        const val ADD_BY_IP = "Add by IP"
        const val SCAN_FOR_TVS = "Scan for TVs"

        const val MANUAL_DIALOG_TITLE = "Add TV by IP"
        const val MANUAL_CONTINUE = "Continue to pair"
        const val MANUAL_ERROR_HOST = "Enter a valid IP address or hostname."
        const val MANUAL_ERROR_PORT = "Port must be between 1 and 65535."

        const val PAIR_WAITING_CODE = "Enter the 6-character code shown on your TV."
        const val PAIR_CODE_INVALID = "Enter 6 hex characters (0\u20139, A\u2013F)."
        const val PAIR_ERROR_BAD_CODE = "Wrong pairing code. Check the code on your TV and try again."
        const val PAIR_ERROR_PREFIX = "Pairing failed:"
        const val PAIR_CONFIRM = "Pair"
        const val PAIR_RETRY = "Retry"
        const val ACTION_CANCEL = "Cancel"
    }
}
