package com.vayunmathur.logviewer.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Log Viewer: the regex filter and the tombstone screen.
 *
 * Regex filter: the Set-filter dialog is driven for real — an invalid regex
 * shows its inline error, then a deterministic valid regex that matches no
 * log line is applied and the viewer honestly reports an empty result. No
 * log content is asserted, because logcat content is device-dependent.
 *
 * Tombstone screen: the error-report entry point is launched with a
 * deterministic synthetic tombstone payload (gzipped message extra, the
 * exact wire format in LogViewerIntents). The fixture text is visibly
 * rendered by the report viewer; no real crash is triggered and no real
 * tombstone file is read.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun regexFilter_invalidShowsError_thenValidUnmatchedFilterEmptiesLog() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchLogcat(device, targetContext, packageName)
        waitText(device, SYSTEM_LOG)
        openFilterDialog(device)
        waitText(device, SET_FILTER)
        fillField(device, 0, INVALID_REGEX)
        waitText(device, INVALID_REGEX_MESSAGE)
        // Fix it in place: a valid regex matching no real log line.
        fillField(device, 0, UNMATCHED_REGEX)
        clickText(device, APPLY)
        waitText(device, EMPTY_LOG)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tombstoneScreen_rendersSyntheticTombstonePayload() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = Intent(ACTION_ERROR_REPORT)
            .setComponent(ComponentName(packageName, ERROR_REPORT_ACTIVITY))
            .putExtra(Intent.EXTRA_TITLE, TOMBSTONE_TITLE)
            .putExtra(EXTRA_GZIPPED_MESSAGE, gzip(TOMBSTONE_BODY))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent(device)
        waitText(device, TOMBSTONE_TITLE)
        val body = device.wait(Until.findObject(By.textContains(TOMBSTONE_MARKER)), TIMEOUT_MS)
        assertNotNull("synthetic tombstone body never rendered", body)
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchLogcat(device: UiDevice, ctx: Context, pkg: String) {
        val intent = Intent(ACTION_LOGCAT)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    private fun openFilterDialog(device: UiDevice) {
        if (clickTextIfPresent(device, SET_FILTER)) return
        // Compact top bar exposes the filter as an icon action, not text
        // (same approach as CoreJourneyTest): tap the top-right clickable.
        val clickables = device.wait(Until.findObjects(By.clickable(true)), TIMEOUT_MS)
        assertNotNull("no clickable actions on log screen", clickables)
        val topRight = requireNotNull(clickables).maxByOrNull {
            it.visibleBounds.centerX() - it.visibleBounds.centerY() * TOP_BAR_WEIGHT
        }
        assertNotNull("no top-bar action found", topRight)
        val bounds = requireNotNull(topRight).visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    fun assertGateAbsent(device: UiDevice) {
        org.junit.Assert.assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickTextIfPresent(device: UiDevice, text: String): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), SHORT_MS) ?: return false
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun fillField(device: UiDevice, index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index", requireNotNull(fields).size > index)
        fields[index].click()
        fields[index].setText(value)
        Thread.sleep(FIELD_SETTLE_MS)
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val CLICK_SETTLE_MS = 600L
        const val FIELD_SETTLE_MS = 400L
        const val TOP_BAR_WEIGHT = 10
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        const val ACTION_LOGCAT = "com.vayunmathur.logviewer.LOGCAT"
        const val ACTION_ERROR_REPORT = "com.vayunmathur.logviewer.ERROR_REPORT"
        const val ERROR_REPORT_ACTIVITY = "com.vayunmathur.logviewer.intents.ErrorReportActivity"
        const val EXTRA_GZIPPED_MESSAGE = "gzipped_msg"
        const val SYSTEM_LOG = "System log"
        const val SET_FILTER = "Set filter"
        const val APPLY = "Apply"
        const val EMPTY_LOG = "No log entries"
        const val INVALID_REGEX = "[unclosed"
        const val INVALID_REGEX_MESSAGE = "Invalid regular expression"
        const val UNMATCHED_REGEX = "FeatureGapNoSuchLogLine7f3a"
        const val TOMBSTONE_TITLE = "FeatureGap Tombstone"
        const val TOMBSTONE_MARKER = "FEATURE_GAP_TOMBSTONE_MARKER"
        const val TOMBSTONE_BODY =
            "*** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***\n" +
                "FeatureGap synthetic tombstone\n" +
                "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)\n" +
                "$TOMBSTONE_MARKER\n"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
