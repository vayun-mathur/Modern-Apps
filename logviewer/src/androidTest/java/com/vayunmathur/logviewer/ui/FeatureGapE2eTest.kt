package com.vayunmathur.logviewer.ui

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.intents.ErrorReportActivity
import com.vayunmathur.logviewer.intents.LogcatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for `:logviewer`:
 * - Regex filter dialog (`Route.SetFilterDialog`): inline invalid-regex validation
 *   disabling `Apply`, `Cancel` preserving prior filter, applying a valid unmatched
 *   regex updating the title and `filterRegex:` header (note: logcat documents always
 *   carry header lines, so `EmptyState` is not shown), and clearing back to default.
 * - Synthetic tombstone report rendering via `ACTION_ERROR_REPORT`.
 * - `ShareFabMenu`: expand/collapse via Back, Copy with real `ClipboardManager`
 *   verification + snackbar, Share chooser launch/dismiss, and Save picker launch/fallback.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun regexFilter_invalidDisablesApply_cancelPreserves_applyAndClearUpdateState() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)
        val setFilterTitle = LogViewerE2eHarness.str(R.string.set_filter)
        val invalidRegexMessage = LogViewerE2eHarness.str(R.string.error_invalid_filter_regex)
        val applyLabel = LogViewerE2eHarness.str(R.string.apply)
        val cancelLabel = LogViewerE2eHarness.str(R.string.cancel)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, systemLogTitle)

            // Open SetFilterDialog via real Search icon, enter an invalid regex.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, INVALID_REGEX)
            LogViewerE2eHarness.waitText(device, invalidRegexMessage)

            // Apply button must be disabled while the regex is invalid.
            val applyButton = LogViewerE2eHarness.findClickableWithText(device, applyLabel)
            assertFalse("Apply should be disabled for invalid regex", applyButton.isEnabled)

            // Fix in place to a valid regex, then Cancel -> prior unfiltered title stays intact.
            LogViewerE2eHarness.fillFirstEditText(device, UNMATCHED_REGEX)
            LogViewerE2eHarness.clickText(device, cancelLabel)
            LogViewerE2eHarness.waitTextGone(device, setFilterTitle)
            LogViewerE2eHarness.waitText(device, systemLogTitle)

            // Re-open, apply the valid regex -> title & filterRegex header both reflect it.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, UNMATCHED_REGEX)
            LogViewerE2eHarness.clickText(device, applyLabel)
            LogViewerE2eHarness.waitTextGone(device, setFilterTitle)
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $UNMATCHED_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "filterRegex: $UNMATCHED_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "type: logcat")

            // Re-open -> pre-populated with active regex; clear with trailing Close icon & Apply.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.waitText(device, UNMATCHED_REGEX)
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_CLOSE)
            LogViewerE2eHarness.clickText(device, applyLabel)
            LogViewerE2eHarness.waitText(device, systemLogTitle)
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun tombstoneScreen_rendersSyntheticTombstonePayload() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()

        LogViewerE2eHarness.grantAllRequestedPermissions()

        val intent =
            LogViewerE2eHarness.errorReportIntent(
                message = TOMBSTONE_BODY,
                title = TOMBSTONE_TITLE,
                errorType = "tombstone",
            )
        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, TOMBSTONE_TITLE)
            LogViewerE2eHarness.waitTextContains(device, "type: tombstone")
            LogViewerE2eHarness.waitTextContains(device, "signal 11 (SIGSEGV)")
            LogViewerE2eHarness.waitTextContains(device, TOMBSTONE_MARKER)
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun shareFabMenu_expandBackCollapse_copyShareAndSave() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val copyLabel = LogViewerE2eHarness.str(R.string.copy)
        val shareLabel = LogViewerE2eHarness.str(R.string.share)
        val saveLabel = LogViewerE2eHarness.str(R.string.save)
        val copiedMessage = LogViewerE2eHarness.str(R.string.copied_to_clipboard)

        LogViewerE2eHarness.grantAllRequestedPermissions()
        LogViewerE2eHarness.clearClipboard()

        val intent =
            LogViewerE2eHarness.errorReportIntent(
                message = SHARE_BODY,
                title = SHARE_TITLE,
                errorType = "crash",
            )
        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, SHARE_TITLE)
            LogViewerE2eHarness.waitTextContains(device, SHARE_MARKER)

            // Expand ShareFabMenu and verify all 3 actions + Close toggle appear.
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_SHARE)
            LogViewerE2eHarness.waitText(device, copyLabel)
            LogViewerE2eHarness.waitText(device, shareLabel)
            LogViewerE2eHarness.waitText(device, saveLabel)
            LogViewerE2eHarness.waitDesc(device, LogViewerE2eHarness.DESC_CLOSE)

            // Pressing Back collapses the FAB menu without leaving the activity.
            device.pressBack()
            LogViewerE2eHarness.waitTextGone(device, copyLabel)
            LogViewerE2eHarness.waitText(device, SHARE_TITLE)
            assertEquals(packageName, device.currentPackageName)

            // Copy writes a triple-backtick-fenced snapshot to ClipboardManager and shows snackbar.
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_SHARE)
            LogViewerE2eHarness.clickText(device, copyLabel)
            LogViewerE2eHarness.waitText(device, copiedMessage)
            val clip = LogViewerE2eHarness.waitClipboardContains(SHARE_MARKER)
            assertTrue("expected fenced clipboard text, got: $clip", clip.startsWith("```\n") && clip.endsWith("```\n"))
            assertTrue("expected type header in clip", clip.contains("type: crash"))

            // Share compresses into BlobProvider and launches the OS share chooser (or honest fallback).
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_SHARE)
            LogViewerE2eHarness.clickText(device, shareLabel)
            // Wait briefly for external chooser or fallback snackbar, then return to Log Viewer.
            device.wait(Until.hasObject(By.text(LogViewerE2eHarness.str(R.string.error_unable_to_share))), 1_500L)
            LogViewerE2eHarness.returnToPackage(device, packageName)
            LogViewerE2eHarness.waitText(device, SHARE_TITLE)

            // Save launches CreateDocument picker (or shows "Unable to open file" if none installed).
            LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_SHARE)
            LogViewerE2eHarness.clickText(device, saveLabel)
            device.wait(
                Until.hasObject(By.text(LogViewerE2eHarness.str(R.string.toast_unable_to_open_file))),
                1_500L,
            )
            LogViewerE2eHarness.returnToPackage(device, packageName)
            LogViewerE2eHarness.waitText(device, SHARE_TITLE)
            assertNull(
                "FAB menu should stay closed after Save",
                device.wait(Until.findObject(By.text(copyLabel)), 500L),
            )
            assertEquals(packageName, device.currentPackageName)
        }
    }

    private companion object {
        const val INVALID_REGEX = "[unclosed"

        // Bracketed character class whose matched text is never emitted anywhere in logs.
        const val UNMATCHED_REGEX = "LvZ9[Q]Gap"
        const val TOMBSTONE_TITLE = "FeatureGap Tombstone"
        const val TOMBSTONE_MARKER = "FEATURE_GAP_TOMBSTONE_MARKER"
        const val TOMBSTONE_BODY =
            "*** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***\n" +
                "FeatureGap synthetic tombstone\n" +
                "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)\n" +
                "$TOMBSTONE_MARKER\n"
        const val SHARE_TITLE = "Share Flow Report"
        const val SHARE_MARKER = "LV_SHARE_FAB_MARKER_881"
        const val SHARE_BODY =
            "java.lang.IllegalStateException: synthetic report\n" +
                "\tat sample.App.run($SHARE_MARKER:42)"
    }
}
