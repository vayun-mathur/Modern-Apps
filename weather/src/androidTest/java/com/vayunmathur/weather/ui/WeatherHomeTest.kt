package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.ui.WeatherE2eSupport.ADD_LOCATION_BUTTON
import com.vayunmathur.weather.ui.WeatherE2eSupport.CATALOGUE_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EDIT_TEXT_CLASS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EMPTY_STATE_HEADLINE
import com.vayunmathur.weather.ui.WeatherE2eSupport.NO_MATCHES_LABEL
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_LOCATION_TITLE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_PLACEHOLDER
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.preparePlacesCatalogue
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitGone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the home empty state, open offline `places.db.br`
 * location search, verify nonsense input yields "No matches", and clear the
 * query via the trailing clear button.
 */
@RunWith(AndroidJUnit4::class)
class WeatherHomeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        clearAllLocations(targetContext)
        preparePlacesCatalogue(targetContext)
    }

    @After
    fun tearDown() {
        clearAllLocations(targetContext)
    }

    @Test
    fun locationSearch_typeNonsense_showsNoMatchesAndClearResetsQuery() {
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "empty state never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(EMPTY_STATE_HEADLINE)), CONTENT_TIMEOUT_MS),
        )

        val addLocation = device.wait(Until.findObject(By.text(ADD_LOCATION_BUTTON)), SHORT_TIMEOUT_MS)
        assertNotNull("add location button never appeared", addLocation)
        addLocation!!.click()
        assertNotNull(
            "search location dialog title never appeared",
            device.wait(Until.findObject(By.text(SEARCH_LOCATION_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "location search field placeholder never appeared",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )

        val cityField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("city search field never appeared", cityField)
        cityField!!.click()
        cityField.setText(NONSENSE_QUERY)
        assertNotNull(
            "no-matches state never appeared after typing nonsense query",
            device.wait(Until.findObject(By.text(NO_MATCHES_LABEL)), CATALOGUE_TIMEOUT_MS),
        )

        // Trailing clear IconButton (`IconClose` -> contentDescription "Close") resets the query.
        val clearButton = device.wait(Until.findObject(By.desc("Close")), SHORT_TIMEOUT_MS)
        assertNotNull("clear query button never appeared", clearButton)
        clearButton!!.click()
        assertTrue(
            "no-matches state remained after clearing query",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text(NO_MATCHES_LABEL)) },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val NONSENSE_QUERY = "zzzqqqx"
    }
}
