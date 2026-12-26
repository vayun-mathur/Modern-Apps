package com.vayunmathur.logviewer.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.intents.LogViewerIntents
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Designated full e2e launch test for `:logviewer`.
 *
 * There is deliberately no launcher intent: both entry points are
 * permission-guarded and reached from elsewhere (Settings, the crash dialog,
 * another priv-app), so `getLaunchIntentForPackage` returns null. The
 * narrowest deterministic direct entry is `LogViewerIntents.ACTION_LOGCAT`
 * with no extras: the test APK is signed with the app's key, satisfying
 * `SHOW_LOGCAT`. Once `Route.Loading` ("Log Viewer") resolves to `Route.Viewer`,
 * the top bar shows `R.string.system_log_title` ("System log") alongside the
 * logcat filter controls and share FAB.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsSystemLog() {
        val device = LogViewerE2eHarness.device()
        val targetContext = LogViewerE2eHarness.targetContext()
        val packageName = LogViewerE2eHarness.packageName()

        LogViewerE2eHarness.grantAllRequestedPermissions()

        val intent =
            Intent(LogViewerIntents.ACTION_LOGCAT)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        // Past any permission screen: no gate wall appears and Route.Loading
        // resolves to Route.Viewer with the system log title and controls.
        LogViewerE2eHarness.assertGateAbsent(device)
        LogViewerE2eHarness.waitText(device, LogViewerE2eHarness.str(R.string.system_log_title))
        LogViewerE2eHarness.waitDesc(device, LogViewerE2eHarness.DESC_SHARE)
        assertEquals(packageName, device.currentPackageName)
    }
}
