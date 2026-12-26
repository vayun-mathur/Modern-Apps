package com.vayunmathur.logviewer.ui

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.intents.LogcatActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E for `:logviewer`: launches `LogcatActivity` via its real
 * `ACTION_LOGCAT` contract (the app intentionally has no launcher icon),
 * drives the compact top-bar regex filter (`Search` -> `Route.SetFilterDialog`)
 * and level filter (`SelectDropdown`), asserts the visible title/header effects,
 * and resets both filters cleanly back to the default system log.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun systemLog_applyRegexAndLevelFilters_thenClear_coreJourney() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)
        val applyLabel = LogViewerE2eHarness.str(R.string.apply)
        val errorLabel = LogViewerE2eHarness.str(R.string.log_level_error)
        val verboseLabel = LogViewerE2eHarness.str(R.string.log_level_verbose)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, systemLogTitle)

            // Open SetFilterDialog via the Search action (not the rightmost MSCEK buffer picker).
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, CORE_REGEX)
            LogViewerE2eHarness.clickText(device, applyLabel)

            // Applying a regex updates the top-bar title and embeds filterRegex in the header.
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $CORE_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "filterRegex: $CORE_REGEX")

            // Combine with Error level via the compact SelectDropdown ("V" -> "Error").
            LogViewerE2eHarness.clickText(device, "V")
            LogViewerE2eHarness.clickText(device, errorLabel)
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | E+ | $CORE_REGEX")
            LogViewerE2eHarness.waitText(device, "E")
            LogViewerE2eHarness.waitTextContains(device, "level: error")

            // Clear regex filter via SetFilterDialog's trailing Clear/Close button.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.waitText(device, CORE_REGEX)
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_CLOSE)
            LogViewerE2eHarness.clickText(device, applyLabel)
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | E+")

            // Reset level back to Verbose and confirm the plain title returns.
            LogViewerE2eHarness.clickText(device, "E")
            LogViewerE2eHarness.clickText(device, verboseLabel)
            LogViewerE2eHarness.waitText(device, systemLogTitle)
            LogViewerE2eHarness.waitText(device, "V")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    private companion object {
        // Bracketed character class whose matched text is never emitted anywhere in logs.
        const val CORE_REGEX = "LvZ9[Q]Core"
    }
}
