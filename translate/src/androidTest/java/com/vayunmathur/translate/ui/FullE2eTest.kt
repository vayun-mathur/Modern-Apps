package com.vayunmathur.translate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.platform.NllbModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core launch smoke and offline model-download gate E2E tests.
 *
 * Verifies both the post-gate main screen chrome (with all manifest permissions
 * granted headlessly) and the honest `InitialModelDownloadChecker` gate when
 * NLLB weights are absent on an offline emulator.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private lateinit var harness: TranslateE2eHarness

    @Before
    fun setUp() {
        harness = TranslateE2eHarness()
        harness.grantAllPermissions()
    }

    @After
    fun tearDown() {
        harness.cleanup()
    }

    @Test
    fun launch_grantsPermissions_showsTranslateChrome() {
        harness.prepareGatePass()
        harness.resetLanguages()
        harness.launchMain()
        harness.awaitTextScreen()

        assertNotNull(
            "app bar title missing",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.APP_TITLE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "History toolbar action missing",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_HISTORY)),
        )
        assertNotNull(
            "Photos toolbar action missing",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_PHOTOS)),
        )
        assertNotNull(
            "Camera toolbar action missing",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_CAMERA)),
        )
        assertNotNull(
            "Mic FAB missing",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_MIC)),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun missingModel_whenModelAbsent_showsHonestDownloadGate() {
        if (harness.hasRealModelFiles()) {
            // Real model weights are pre-installed on this device: the honest
            // state is the live translate screen, never deleted by tests.
            harness.prepareGatePass()
            harness.launchMain()
            harness.awaitTextScreen()
            assertEquals(harness.packageName, harness.device.currentPackageName)
            return
        }

        harness.prepareModelAbsent()
        harness.launchMain()

        assertNotNull(
            "InitialDownloadScreen headline never appeared",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.INITIALIZING_SYSTEM)),
                TranslateE2eHarness.SCREEN_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "InitialDownloadScreen subtitle missing",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.DOWNLOADING_REQUIRED_FILES)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        for (item in NllbModel.FILES) {
            assertNotNull(
                "model download item '${item.description}' missing on gate screen",
                harness.device.wait(
                    Until.findObject(By.text(item.description)),
                    TranslateE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )
        }
        val status =
            harness.waitAnyText(
                TranslateE2eHarness.DOWNLOADING,
                TranslateE2eHarness.DOWNLOAD_FAILED,
                timeoutMs = TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("neither Downloading nor Download failed status appeared", status)
        if (status?.text == TranslateE2eHarness.DOWNLOAD_FAILED) {
            val retryButton = harness.device.findObject(By.text(TranslateE2eHarness.RETRY))
            assertNotNull("Retry button missing on failed download gate", retryButton)
            harness.clickCenter(retryButton)
        }
        assertNull(
            "translate input must not appear while NLLB model is absent",
            harness.device.findObject(By.text(TranslateE2eHarness.ENTER_TEXT)),
        )
        assertTrue(
            "app left foreground on missing-model gate",
            harness.device.currentPackageName == harness.packageName,
        )
    }
}
