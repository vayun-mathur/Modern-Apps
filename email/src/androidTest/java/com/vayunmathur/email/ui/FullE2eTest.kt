package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app from an empty account store, grants every
 * requested permission, and asserts it gets past the permission screen onto
 * the Add Account setup gate.
 *
 * Resets Room state before/after so this test stays order-independent when run
 * alongside tests that seed accounts.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun launch_grantsPermissions_showsAccountSetup() {
        EmailTestHarness.launchToAddAccountGate(device, targetContext)
        assertNotNull(
            "provider picker prompt never appeared",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.PROVIDER_PICKER_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
