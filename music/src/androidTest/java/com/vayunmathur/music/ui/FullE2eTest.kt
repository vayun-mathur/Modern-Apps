package com.vayunmathur.music.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E entry test for `:music`: covers both the blocking permission gate
 * (`AppPermissionsGate`, when audio permission is not yet granted on a fresh
 * install / `pm clear`) and the granted state (all four library tabs visible
 * and the process stays alive in front).
 *
 * Note: runtime permissions are never revoked via `pm revoke` inside the
 * instrumentation process because Android terminates the target process on
 * permission revocation; when the runner has already granted permissions
 * before this test runs, the granted path is verified directly.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Test
    fun launch_grantsPermissions_showsLibrary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        if (!MusicE2eHarness.hasAudioPermission(targetContext)) {
            MusicE2eHarness.launchRaw(instrumentation)
            val (permName, permPurpose) = MusicE2eHarness.permissionGateRowLabels()
            assertNotNull(
                "permission gate title never appeared when audio permission was denied",
                device.wait(
                    Until.findObject(By.text(MusicE2eHarness.PERMISSION_GATE_TITLE)),
                    MusicE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            )
            assertNotNull(
                "permission gate row headline ($permName) missing",
                device.wait(Until.findObject(By.text(permName)), MusicE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "permission gate row purpose ($permPurpose) missing",
                device.wait(Until.findObject(By.text(permPurpose)), MusicE2eHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "permission gate Grant button missing",
                device.wait(
                    Until.findObject(By.text(MusicE2eHarness.PERMISSION_GRANT_BUTTON)),
                    MusicE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            )
            assertNull(
                "library tabs must stay hidden behind the permission gate",
                device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), MusicE2eHarness.GATE_TIMEOUT_MS),
            )
        }

        MusicE2eHarness.launchGranted(instrumentation, device)

        for (tab in listOf(
            MusicE2eHarness.HOME_TAB,
            MusicE2eHarness.ALBUMS_TAB,
            MusicE2eHarness.ARTISTS_TAB,
            MusicE2eHarness.PLAYLISTS_TAB,
        )) {
            assertNotNull(
                "$tab tab never appeared after permissions were granted",
                device.wait(Until.findObject(By.text(tab)), MusicE2eHarness.CONTENT_TIMEOUT_MS),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }
}
