package com.vayunmathur.files.ui

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.files.data.FilesPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launch, permission gate, notification rationale, and Home storage-card E2E tests.
 *
 * Covers both sides of [FilesShell]'s `AllFilesPermissionGate` ("All device files" /
 * "Grant All Files Access"), `Route.EnableNotificationsDialog` skip persistence,
 * and the granted Home screen (storage usage meter, storage row, Trash row, and
 * category tiles).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private lateinit var harness: FilesE2eHarness

    @Before
    fun setUp() {
        harness = FilesE2eHarness()
        harness.grantAllPermissions()
        harness.resetPrefs(hasPromptedNotifications = true)
    }

    @After
    fun tearDown() {
        harness.cleanupAll()
    }

    @Test
    fun launch_grantsPermissions_showsHomeAndStorageMeter() {
        harness.launchApp(expectHome = true)

        // All-files gate must not appear once MANAGE_EXTERNAL_STORAGE is allowed.
        assertNull(
            "permission gate should not appear when MANAGE_EXTERNAL_STORAGE is granted",
            harness.device.findObject(By.text(FilesE2eHarness.GRANT_ALL_FILES_BUTTON)),
        )
        harness.waitText(FilesE2eHarness.APP_NAME)
        harness.waitText(FilesE2eHarness.INTERNAL_STORAGE_TITLE)
        harness.waitTextContains("used of")
        harness.waitText(FilesE2eHarness.TRASH_LABEL)
        harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
        harness.waitText("Images")
        harness.waitText("Videos")
        harness.waitText("Audio")
        harness.waitText("Documents")
        harness.waitText("Downloads")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun permissionGate_whenAllFilesDenied_blocksUntilGranted() {
        harness.revokeAllFilesAccess()
        harness.launchApp(expectHome = false)

        // Gate shows purpose text + settings button and withholds Home content.
        harness.waitText(FilesE2eHarness.PERMISSION_PURPOSE_ALL_FILES)
        harness.waitText(FilesE2eHarness.GRANT_ALL_FILES_BUTTON)
        assertNull(
            "Home categories must stay hidden behind the permission gate",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.CATEGORIES_HEADER)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)

        // Grant all-files access and relaunch: gate clears and Home renders.
        harness.grantAllFilesAccess()
        harness.launchApp(expectHome = true)
        assertNull(
            "permission gate should clear after granting MANAGE_EXTERNAL_STORAGE",
            harness.device.findObject(By.text(FilesE2eHarness.GRANT_ALL_FILES_BUTTON)),
        )
        harness.waitTextContains("used of")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun enableNotificationsDialog_whenDeniedAndUnprompted_skipPersists() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        harness.revokeNotificationsPermission()
        harness.resetPrefs(hasPromptedNotifications = false)
        harness.launchApp(expectHome = false)

        harness.waitText(FilesE2eHarness.ENABLE_NOTIFICATIONS_TITLE)
        harness.waitText(FilesE2eHarness.NOTIFICATION_RATIONALE)
        harness.waitText(FilesE2eHarness.ENABLE_BUTTON)
        harness.clickDialogConfirm(FilesE2eHarness.SKIP_BUTTON)

        harness.waitTextGone(FilesE2eHarness.ENABLE_NOTIFICATIONS_TITLE)
        harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
        assertTrue(
            "skipping notification dialog must persist hasPromptedNotifications",
            FilesPrefs(harness.targetContext).hasPromptedNotifications,
        )

        // Relaunching must not show the dialog a second time.
        harness.launchApp(expectHome = true)
        assertNull(
            "notification rationale must not reappear after being skipped",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.ENABLE_NOTIFICATIONS_TITLE)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        assertNotNull(harness.device.findObject(By.text(FilesE2eHarness.CATEGORIES_HEADER)))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
