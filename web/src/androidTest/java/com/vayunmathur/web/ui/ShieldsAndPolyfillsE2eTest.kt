package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Per-site Shields panel and Web API polyfills E2E coverage:
 * - Opening per-site Shields for `127.0.0.1`, toggling Shields off and back on,
 *   toggling fingerprint protection, and reloading to apply.
 * - Loading a loopback HTML page on `http://127.0.0.1` verifying all 9 W3C Web
 *   API polyfills (`navigator.usb`, `navigator.serial`, `navigator.hid`,
 *   `navigator.bluetooth`, `window.NDEFReader`, `navigator.requestMIDIAccess`,
 *   `navigator.wakeLock`, `window.BarcodeDetector`, `navigator.share`) exist
 *   cleanly without crashing WebView.
 */
@RunWith(AndroidJUnit4::class)
class ShieldsAndPolyfillsE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun perSiteShieldsPanel_toggleOffOnAndFingerprintProtection() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        harness.navigateTo(srv.url("/one"))
        assertNotNull(
            "loopback page one never rendered",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        // Open per-site Shields panel from overflow menu.
        harness.openMenuAndTapText(SHIELDS_TEXT)
        assertNotNull(
            "per-site Shields panel never opened for 127.0.0.1",
            harness.device.wait(
                Until.findObject(By.textContains(SHIELDS_FOR_LOOPBACK_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Turn Shields OFF for this site and verify "Shields down for this site".
        val offRow = harness.scrollSheetToAndFind(By.textContains(SHIELDS_OFF_DESC))
        assertNotNull("Shields Off radio option never appeared", offRow)
        harness.clickCenter(offRow!!)
        assertNotNull(
            "Shields down status never appeared after turning Shields off",
            harness.device.wait(
                Until.findObject(By.text(SHIELDS_DOWN_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Turn Shields back ON (Aggressive) and verify "Shields down" clears.
        val aggressiveRow = harness.scrollSheetToAndFind(By.textContains(SHIELDS_AGGRESSIVE_DESC))
        assertNotNull("Shields Aggressive radio option never appeared", aggressiveRow)
        harness.clickCenter(aggressiveRow!!)
        assertTrue(
            "Shields down status did not clear after re-enabling Shields",
            harness.device.wait(
                Until.gone(By.text(SHIELDS_DOWN_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Toggle fingerprint protection off and verify switch state flips.
        val fpRow = harness.scrollSheetToAndFind(By.textContains(BLOCK_FINGERPRINTING_TEXT))
        assertNotNull("Block fingerprinting switch never appeared in Shields panel", fpRow)
        val fpBefore = harness.switchChecked(BLOCK_FINGERPRINTING_TEXT)
        assertNotNull("no checked state found for Block fingerprinting", fpBefore)
        harness.clickCenter(fpRow!!)
        assertTrue(
            "Block fingerprinting switch did not flip",
            harness.waitForSwitchState(BLOCK_FINGERPRINTING_TEXT, expected = !fpBefore!!),
        )

        // Toggle fingerprint protection back on.
        val fpRowAgain = harness.scrollSheetToAndFind(By.textContains(BLOCK_FINGERPRINTING_TEXT))
        assertNotNull("Block fingerprinting switch disappeared", fpRowAgain)
        harness.clickCenter(fpRowAgain!!)
        assertTrue(
            "Block fingerprinting switch did not flip back",
            harness.waitForSwitchState(BLOCK_FINGERPRINTING_TEXT, expected = fpBefore),
        )

        // Reload to apply closes the sheet and keeps the page rendering cleanly.
        val reloadBtn = harness.scrollSheetToAndFind(By.text(RELOAD_TO_APPLY_TEXT))
        assertNotNull("Reload to apply button never appeared", reloadBtn)
        harness.clickCenter(reloadBtn!!)
        assertTrue(
            "Shields panel did not dismiss after Reload to apply",
            harness.device.wait(
                Until.gone(By.textContains(SHIELDS_FOR_LOOPBACK_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "loopback page missing after Shields reload",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun loopbackPolyfillsPage_allWebApiPolyfillsExistWithoutCrashingWebView() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        harness.navigateTo(srv.url("/polyfills"))
        assertNotNull(
            "one or more Web API polyfills missing or failed on http://127.0.0.1",
            harness.waitForWebText(WebE2eHarness.POLYFILLS_OK_TEXT),
        )

        // Navigate away to another loopback path to verify bridge cleanup does not crash WebView.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(
            "page one failed to render after navigating away from polyfills probe",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val SHIELDS_TEXT = "Shields"
        private const val SHIELDS_FOR_LOOPBACK_TITLE = "Shields for 127.0.0.1"
        private const val SHIELDS_OFF_DESC = "No ad, tracker or fingerprint blocking"
        private const val SHIELDS_AGGRESSIVE_DESC = "Stricter fingerprinting and WebRTC blocking"
        private const val SHIELDS_DOWN_TEXT = "Shields down for this site"
        private const val BLOCK_FINGERPRINTING_TEXT = "Block fingerprinting"
        private const val RELOAD_TO_APPLY_TEXT = "Reload to apply"
    }
}
