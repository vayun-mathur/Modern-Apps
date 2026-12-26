package com.vayunmathur.files.ui

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.files.MainActivity
import com.vayunmathur.files.Navigation
import com.vayunmathur.files.data.FilesPrefs
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.library.ui.DynamicTheme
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
        // Never revoke MANAGE_EXTERNAL_STORAGE via appops inside instrumentation (Android 16
        // triggers killUid on the shared instrumentation process). Exercise the real Navigation +
        // FilesShell gate by driving FilesViewModel.setFilesGranted(false -> true) in-process.
        val intent =
            Intent(harness.targetContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        val activity = harness.instrumentation.startActivitySync(intent) as MainActivity
        lateinit var testVm: FilesViewModel
        try {
            harness.instrumentation.runOnMainSync {
                testVm = FilesViewModel(activity.application)
                testVm.setFilesGranted(false)
                activity.setContent {
                    DynamicTheme {
                        Navigation(testVm)
                    }
                }
            }

            // Gate shows purpose text + settings button and withholds Home content.
            harness.waitText(FilesE2eHarness.PERMISSION_PURPOSE_ALL_FILES)
            harness.waitText(FilesE2eHarness.GRANT_ALL_FILES_BUTTON)
            assertNull(
                "Home categories must stay hidden behind the permission gate",
                harness.waitFor(By.text(FilesE2eHarness.CATEGORIES_HEADER), 1_500L),
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)

            // Flip grant state back to true: gate clears and real Home renders.
            harness.instrumentation.runOnMainSync {
                testVm.setFilesGranted(true)
            }
            harness.waitTextGone(FilesE2eHarness.GRANT_ALL_FILES_BUTTON)
            harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
            harness.waitTextContains("used of")
            assertEquals(harness.packageName, harness.device.currentPackageName)
        } finally {
            harness.instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            SystemClock.sleep(300L)
        }

        // Launch real MainActivity with grants intact and confirm Home renders without gate.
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

        // Never call `pm revoke POST_NOTIFICATIONS` inside instrumentation (triggers killUid).
        // Wrap LocalContext so FilesNavigationEffects observes POST_NOTIFICATIONS as denied while
        // running the real Navigation, Route.EnableNotificationsDialog, and FilesPrefs persistence.
        val intent =
            Intent(harness.targetContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        val activity = harness.instrumentation.startActivitySync(intent) as MainActivity
        try {
            harness.instrumentation.runOnMainSync {
                // Reset prefs AFTER MainActivity's own initial effects ran so testVm reads false.
                harness.resetPrefs(hasPromptedNotifications = false)
                val testVm = FilesViewModel(activity.application)
                activity.setContent {
                    DynamicTheme {
                        val base = LocalContext.current
                        val deniedNotifContext =
                            object : ContextWrapper(base) {
                                override fun checkPermission(
                                    permission: String,
                                    pid: Int,
                                    uid: Int,
                                ): Int =
                                    if (permission == "android.permission.POST_NOTIFICATIONS") {
                                        PackageManager.PERMISSION_DENIED
                                    } else {
                                        super.checkPermission(permission, pid, uid)
                                    }
                            }
                        CompositionLocalProvider(LocalContext provides deniedNotifContext) {
                            Navigation(testVm)
                        }
                    }
                }
            }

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

            // Re-mounting Navigation with POST_NOTIFICATIONS still denied must not re-prompt.
            harness.instrumentation.runOnMainSync {
                val relaunchedVm = FilesViewModel(activity.application)
                activity.setContent {
                    DynamicTheme {
                        val base = LocalContext.current
                        val deniedNotifContext =
                            object : ContextWrapper(base) {
                                override fun checkPermission(
                                    permission: String,
                                    pid: Int,
                                    uid: Int,
                                ): Int =
                                    if (permission == "android.permission.POST_NOTIFICATIONS") {
                                        PackageManager.PERMISSION_DENIED
                                    } else {
                                        super.checkPermission(permission, pid, uid)
                                    }
                            }
                        CompositionLocalProvider(LocalContext provides deniedNotifContext) {
                            Navigation(relaunchedVm)
                        }
                    }
                }
            }
            harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
            assertNull(
                "notification rationale must not reappear after being skipped",
                harness.waitFor(By.text(FilesE2eHarness.ENABLE_NOTIFICATIONS_TITLE), 1_500L),
            )
            assertNotNull(harness.device.findObject(By.text(FilesE2eHarness.CATEGORIES_HEADER)))
            assertEquals(harness.packageName, harness.device.currentPackageName)
        } finally {
            harness.instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            SystemClock.sleep(300L)
        }
    }
}
