package com.vayunmathur.office.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E: drives the app's primary offline user flow with real
 * navigation and interaction assertions, beyond the launch-only FullE2eTest.
 *
 * Core flow: offline home -> New Doc -> document editor replaces home ->
 * Back -> Unsaved Changes -> Discard returns to offline home.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest : OfficeE2eHarness() {
    @Test
    fun newDocOpensEditor_coreJourney() {
        launch()
        waitText("Open Document")
        clickText("New Doc")
        // Editor replaces home: home CTA disappears and editor chrome renders.
        assertTrue("editor never replaced home", device.wait(Until.gone(By.text("Open Document")), TIMEOUT_MS))
        waitText("Untitled Document")
        waitText("File")
        waitText("Insert")
        waitText("View")
        assertInForeground()
        // Leaving an unsaved new document prompts and Discard returns home.
        clickDesc("Back")
        waitText("Unsaved Changes")
        clickDialogAction("Discard")
        waitText("Open Document")
        assertInForeground()
    }
}
