package com.vayunmathur.rewind.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full launch & permission-boundary E2E tests for Rewind on phone.
 *
 * Phone Rewind is an offline daily journal + watch diagnostics viewer: it never records,
 * never requests INTERNET, and never gates launch on RECORD_AUDIO or POST_NOTIFICATIONS
 * (those runtime permissions are gated only on Wear OS in WearMainActivity).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        RewindTestHarness.resetState(targetContext)
    }

    @After
    fun tearDown() {
        RewindTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        RewindTestHarness.resetState(targetContext)
    }

    @Test
    fun launch_grantsPermissions_showsEmptyJournal() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext, grantPermissions = true)

        assertNotNull(
            "search placeholder never appeared",
            device.wait(Until.findObject(By.text(RewindTestHarness.SEARCH_PLACEHOLDER)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "empty journal title never appeared",
            device.wait(Until.findObject(By.text(RewindTestHarness.EMPTY_TITLE)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "empty journal hint never appeared",
            device.wait(Until.findObject(By.text(RewindTestHarness.EMPTY_HINT)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "watch logs action never appeared",
            device.wait(Until.findObject(By.text(RewindTestHarness.WATCH_LOGS_LABEL)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "no-matching state must not appear on blank query",
            device.findObject(By.text(RewindTestHarness.NO_MATCHING_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun launch_withoutRuntimePermissions_phoneJournalWorksOfflineWithoutGate() {
        val info = targetContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertFalse(
            "Rewind must strip INTERNET permission for strict offline operation",
            Manifest.permission.INTERNET in requested,
        )

        RewindTestHarness.revokeRuntimePermissions(instrumentation, targetContext)
        RewindTestHarness.launchJournal(instrumentation, device, targetContext, grantPermissions = false)

        assertNull(
            "phone Rewind must not show a microphone permission error",
            device.wait(Until.findObject(By.text(RewindTestHarness.MIC_PERMISSION_TEXT)), RewindTestHarness.SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "journal empty state never appeared without runtime permissions",
            device.wait(Until.findObject(By.text(RewindTestHarness.EMPTY_TITLE)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "search bar never appeared without runtime permissions",
            device.wait(Until.findObject(By.text(RewindTestHarness.SEARCH_PLACEHOLDER)), RewindTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
