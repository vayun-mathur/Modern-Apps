package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.ui.WeatherE2eSupport.ADD_LOCATION_BUTTON
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EMPTY_STATE_HEADLINE
import com.vayunmathur.weather.ui.WeatherE2eSupport.USE_CURRENT_LOCATION
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app with an empty database, grants every
 * requested permission, and asserts it gets past the permission screen onto
 * the home empty state with both primary actions ("Add a location" and
 * "Use current location").
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        clearAllLocations(targetContext)
    }

    @After
    fun tearDown() {
        clearAllLocations(targetContext)
    }

    @Test
    fun launch_grantsPermissions_showsEmptyState() {
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "empty state never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(EMPTY_STATE_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Add a location CTA never appeared on empty home",
            device.wait(Until.findObject(By.text(ADD_LOCATION_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Use current location CTA never appeared on empty home",
            device.wait(Until.findObject(By.text(USE_CURRENT_LOCATION)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
