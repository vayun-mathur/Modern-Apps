package com.vayunmathur.watch.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.watch.platform.bootstrap.BootstrapProgress
import com.vayunmathur.watch.platform.bootstrap.BootstrapStep
import com.vayunmathur.watch.platform.bootstrap.DiscoveredAdbService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * End-to-end tests for `:watch` first-run gates and watch pairing/bootstrap:
 * - [com.vayunmathur.library.ui.AppPermissionsGate] blocking & recovery for
 *   Overlay (`SYSTEM_ALERT_WINDOW`) and NotificationListener access
 * - First-launch unpaired entry (`WatchPrefs.isSetupComplete == false`) into
 *   `Route.Bootstrap` with offline scan & pairing-code digit filtering
 * - Full interactive [BootstrapContent] flow: discovered-watch dropdown
 *   Cancel/dismiss & Confirm/select, 6-digit pairing-code validation, and every
 *   [BootstrapStep] progress & failure state.
 */
@RunWith(AndroidJUnit4::class)
class WatchBootstrapAndGateE2eTest {
    @Test
    fun permissionsGate_blocksWhenOverlayMissing_andClearsWhenGranted() {
        WatchE2eHarness.grantAllPermissions()
        WatchE2eHarness.setSetupComplete(true)
        try {
            WatchE2eHarness.setOverlayGranted(false)
            val device = WatchE2eHarness.launchMainActivityRaw()
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_GATE_TITLE)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_OVERLAY_NAME)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_OVERLAY_PURPOSE)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_GRANT_BUTTON)
            assertNull(
                "Watch status must not compose behind an unsatisfied permission gate",
                device.findObject(By.text(WatchE2eHarness.WATCH_FACES)),
            )

            // Re-grant Overlay and relaunch: gate must clear onto Route.Status.
            WatchE2eHarness.setOverlayGranted(true)
            val recovered = WatchE2eHarness.launchMainActivityRaw()
            assertNull(
                "permission gate stayed up after Overlay was granted",
                recovered.wait(
                    Until.findObject(By.text(WatchE2eHarness.PERMISSION_GATE_TITLE)),
                    WatchE2eHarness.GATE_ABSENT_MS,
                ),
            )
            WatchE2eHarness.waitText(recovered, WatchE2eHarness.WATCH_FACES)
            assertEquals(WatchE2eHarness.packageName, recovered.currentPackageName)
        } finally {
            WatchE2eHarness.grantAllPermissions()
        }
    }

    @Test
    fun permissionsGate_blocksWhenNotificationListenerMissing_andClearsWhenGranted() {
        WatchE2eHarness.grantAllPermissions()
        WatchE2eHarness.setSetupComplete(true)
        try {
            WatchE2eHarness.setNotificationListenerGranted(false)
            val device = WatchE2eHarness.launchMainActivityRaw()
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_GATE_TITLE)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_LISTENER_NAME)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_LISTENER_PURPOSE)
            WatchE2eHarness.waitText(device, WatchE2eHarness.PERMISSION_GRANT_BUTTON)
            assertNull(
                "Watch status must not compose while NotificationListener is ungranted",
                device.findObject(By.text(WatchE2eHarness.WATCH_FACES)),
            )

            // Re-grant NotificationListener and relaunch: gate must clear.
            WatchE2eHarness.setNotificationListenerGranted(true)
            val recovered = WatchE2eHarness.launchMainActivityRaw()
            assertNull(
                "permission gate stayed up after NotificationListener was granted",
                recovered.wait(
                    Until.findObject(By.text(WatchE2eHarness.PERMISSION_GATE_TITLE)),
                    WatchE2eHarness.GATE_ABSENT_MS,
                ),
            )
            WatchE2eHarness.waitText(recovered, WatchE2eHarness.WATCH_FACES)
            assertEquals(WatchE2eHarness.packageName, recovered.currentPackageName)
        } finally {
            WatchE2eHarness.grantAllPermissions()
        }
    }

    @Test
    fun firstLaunch_unpaired_landsOnBootstrap_scanAndDigitFiltering() {
        try {
            val device = WatchE2eHarness.launchMainActivity(setupComplete = false)
            WatchE2eHarness.waitText(device, WatchE2eHarness.BOOTSTRAP_TITLE)
            WatchE2eHarness.waitText(device, WatchE2eHarness.BOOTSTRAP_HEADING)
            WatchE2eHarness.waitTextContains(device, "1. On the watch, open Settings")
            WatchE2eHarness.waitTextContains(device, "2. Open Developer options")
            WatchE2eHarness.waitTextContains(device, "3. Tap Pair device with pairing code.")
            WatchE2eHarness.waitTextContains(device, "4. Below, tap Scan for watch")
            assertNull(
                "first launch must not bypass Bootstrap onto Status",
                device.findObject(By.text(WatchE2eHarness.REGISTERED_APPS)),
            )

            // Scroll to the form card, verify empty dropdown hint and disabled Pair button.
            val scanButton =
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.BOOTSTRAP_SCAN_BUTTON))
            assertNotNull("Scan for watch button missing", scanButton)
            WatchE2eHarness.clickText(device, WatchE2eHarness.BOOTSTRAP_SCAN_BUTTON)
            assertEquals(WatchE2eHarness.packageName, device.currentPackageName)

            val emptyHint =
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.BOOTSTRAP_PAIRING_EMPTY))
            assertNotNull("empty pairing hint missing before discovery", emptyHint)

            // Enter mixed alphanumeric characters into Pairing code -> only digits survive.
            val codeField =
                WatchE2eHarness.findEditField(
                    device,
                    label = WatchE2eHarness.BOOTSTRAP_CODE_LABEL,
                    fallbackIndex = 1,
                )
            codeField.click()
            codeField.setText("12ab34cd56")
            WatchE2eHarness.waitText(device, "123456")

            // Without a discovered/selected watch, Pair and install must stay disabled.
            val pairBtnText =
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON))
            assertNotNull("Pair and install button missing", pairBtnText)
            val pairBtn =
                device.findObject(
                    By.clickable(true).hasDescendant(By.text(WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON)),
                ) ?: requireNotNull(pairBtnText)
            assertFalse(
                "Pair and install must stay disabled until a watch is selected",
                pairBtn.isEnabled,
            )
            assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
        } finally {
            WatchE2eHarness.setSetupComplete(true)
        }
    }

    @Test
    fun bootstrapContent_dropdownDismissAndSelect_codeGate_andAllProgressSteps() {
        var services by mutableStateOf<List<DiscoveredAdbService>>(emptyList())
        var selected by mutableStateOf<DiscoveredAdbService?>(null)
        var code by mutableStateOf("")
        var progress by mutableStateOf<BootstrapProgress?>(null)
        val scanCount = AtomicInteger(0)
        val pairTriggered = AtomicBoolean(false)

        WatchE2eHarness.withComposeHost(
            content = {
                BootstrapContent(
                    progress = progress,
                    pairingServices = services,
                    selectedPairing = selected,
                    onScanPairing = {
                        scanCount.incrementAndGet()
                        services = WatchE2eHarness.SAMPLE_DISCOVERED_WATCHES
                    },
                    onSelectPairing = { selected = it },
                    pairingCode = code,
                    canPairAndInstall = selected != null && code.length == 6,
                    onPairingCodeChange = { code = it.filter { ch -> ch.isDigit() } },
                    onPairAndInstall = {
                        pairTriggered.set(true)
                        progress =
                            BootstrapProgress(
                                step = BootstrapStep.PAIRING,
                                detail = selected?.label.orEmpty(),
                            )
                    },
                )
            },
        ) { device ->
            // 1) Initial empty state: tap Scan for watch to populate deterministic watches.
            WatchE2eHarness.waitText(device, WatchE2eHarness.BOOTSTRAP_TITLE)
            assertNotNull(
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.BOOTSTRAP_PAIRING_EMPTY)),
            )
            WatchE2eHarness.clickText(device, WatchE2eHarness.BOOTSTRAP_SCAN_BUTTON)
            assertEquals(1, scanCount.get())
            assertTrue(
                "empty dropdown hint should vanish after services are discovered",
                WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                    device.findObject(By.text(WatchE2eHarness.BOOTSTRAP_PAIRING_EMPTY)) == null
                },
            )

            // 2) Open Watch dropdown, verify both items, then dismiss via Back (Cancel) without selecting.
            val watchField =
                WatchE2eHarness.findEditField(
                    device,
                    label = WatchE2eHarness.BOOTSTRAP_WATCH_LABEL,
                    fallbackIndex = 0,
                )
            watchField.click()
            val firstWatchLabel = WatchE2eHarness.SAMPLE_DISCOVERED_WATCHES[0].label
            val secondWatchLabel = WatchE2eHarness.SAMPLE_DISCOVERED_WATCHES[1].label
            WatchE2eHarness.waitText(device, firstWatchLabel)
            WatchE2eHarness.waitText(device, secondWatchLabel)
            device.pressBack()
            assertTrue(
                "dropdown menu did not dismiss on Back",
                WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                    device.findObject(By.text(secondWatchLabel)) == null
                },
            )
            assertNull("dismissing dropdown must leave selectedPairing null", selected)

            // 3) Re-open Watch dropdown and confirm selection of the first watch.
            watchField.click()
            WatchE2eHarness.waitText(device, firstWatchLabel)
            WatchE2eHarness.clickText(device, firstWatchLabel)
            assertEquals(WatchE2eHarness.SAMPLE_DISCOVERED_WATCHES[0], selected)
            WatchE2eHarness.waitText(device, firstWatchLabel)

            // 4) Short pairing code (< 6 digits) keeps Pair and install disabled.
            val codeField =
                WatchE2eHarness.findEditField(
                    device,
                    label = WatchE2eHarness.BOOTSTRAP_CODE_LABEL,
                    fallbackIndex = 1,
                )
            codeField.click()
            codeField.setText("1234")
            WatchE2eHarness.waitText(device, "1234")
            val pairBtnBefore =
                device.findObject(
                    By.clickable(true).hasDescendant(By.text(WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON)),
                ) ?: WatchE2eHarness.waitText(device, WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON)
            assertFalse("Pair and install must stay disabled with < 6 digits", pairBtnBefore.isEnabled)

            // 5) Full 6-digit code enables Pair and install; tapping starts pairing.
            codeField.setText("654321")
            WatchE2eHarness.waitText(device, "654321")
            assertTrue(
                "Pair and install did not enable with watch selected and 6 digits",
                WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                    val btn =
                        device.findObject(
                            By.clickable(true).hasDescendant(By.text(WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON)),
                        )
                    btn != null && btn.isEnabled
                },
            )
            WatchE2eHarness.clickText(device, WatchE2eHarness.BOOTSTRAP_PAIR_BUTTON)
            assertTrue("Pair and install click did not invoke onPairAndInstall", pairTriggered.get())
            assertNotNull(
                "Pairing progress card did not appear",
                WatchE2eHarness.scrollToObject(device, By.text("Pairing…")),
            )

            // 6) Verify every remaining BootstrapStep renders its exact status copy & detail.
            val expectedSteps =
                listOf(
                    BootstrapProgress(BootstrapStep.PAIRED, "192.168.1.42") to
                        "Paired — finding ADB port…",
                    BootstrapProgress(BootstrapStep.CONNECTING, "192.168.1.42:41234") to
                        "Connecting…",
                    BootstrapProgress(BootstrapStep.FETCHING_INDEX, "device::pixel_watch") to
                        "Reading watch catalogue…",
                    BootstrapProgress(BootstrapStep.DOWNLOADING, "com.vayunmathur.watch", 0.25f) to
                        "Downloading…",
                    BootstrapProgress(BootstrapStep.VERIFYING, "com.vayunmathur.watch", 0.50f) to
                        "Verifying…",
                    BootstrapProgress(BootstrapStep.INSTALLING, "com.vayunmathur.watch", 0.75f) to
                        "Installing…",
                    BootstrapProgress(BootstrapStep.STARTING, "WearMainActivity", 0.90f) to
                        "Starting watch link…",
                    BootstrapProgress(BootstrapStep.DONE, "Pixel Watch", 1.0f) to
                        "Done — your watch should now connect.",
                    BootstrapProgress(BootstrapStep.FAILED, "Pairing rejected by watch") to
                        "Setup failed",
                )
            for ((stepProgress, expectedTitle) in expectedSteps) {
                WatchE2eHarness.instrumentation.runOnMainSync {
                    progress = stepProgress
                }
                assertNotNull(
                    "bootstrap step title missing: $expectedTitle",
                    WatchE2eHarness.scrollToObject(device, By.text(expectedTitle)),
                )
                WatchE2eHarness.waitText(device, stepProgress.detail)
            }
        }
    }
}
