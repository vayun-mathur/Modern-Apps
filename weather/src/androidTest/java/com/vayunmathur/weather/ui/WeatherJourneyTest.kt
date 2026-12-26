package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.ui.WeatherE2eSupport.ADD_LOCATION_BUTTON
import com.vayunmathur.weather.ui.WeatherE2eSupport.CATALOGUE_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EDIT_TEXT_CLASS
import com.vayunmathur.weather.ui.WeatherE2eSupport.EMPTY_STATE_HEADLINE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_LOCATION_TITLE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_PLACEHOLDER
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.openLocationsDrawer
import com.vayunmathur.weather.ui.WeatherE2eSupport.preparePlacesCatalogue
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitAnyText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitSearchResultRow
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitUntil
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device journey exercising the real bundled `places.db.br` catalogue
 * ([com.vayunmathur.weather.data.GeoDatabase]) completely offline: unpacks the
 * catalogue, searches "Berlin", picks the result row (excluding the query
 * EditText), persists the location through the SQLCipher-backed
 * [WeatherRepository], verifies Home shows it with an honest offline state,
 * and confirms re-picking the same city does not insert a duplicate row.
 */
@RunWith(AndroidJUnit4::class)
class WeatherJourneyTest {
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
    fun searchBerlin_pickResult_returnsHomeAndPreventsDuplicate() {
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "empty state never appeared",
            device.wait(Until.findObject(By.text(EMPTY_STATE_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(ADD_LOCATION_BUTTON)), SHORT_TIMEOUT_MS)!!.click()
        pickPlaceFromOpenSearch(QUERY_CITY, EXPECTED_COUNTRY)

        // Back home with Berlin as the active location in MainSearchBar.
        assertNotNull(
            "home did not show $QUERY_CITY after picking it",
            device.wait(Until.findObject(By.textContains(QUERY_CITY)), CONTENT_TIMEOUT_MS),
        )
        // Honest offline-or-online forecast area: either fetched content, loading, or error with Retry.
        assertNotNull(
            "forecast area showed neither forecast nor honest offline state",
            waitAnyText(
                device,
                "Hourly forecast",
                "Could not load forecast",
                "Loading…",
                timeoutMs = CONTENT_TIMEOUT_MS,
            ),
        )
        val repo = WeatherRepository.get(targetContext)
        val inserted =
            waitUntil(SHORT_TIMEOUT_MS) {
                runBlocking { repo.getLocations().firstOrNull { it.name == QUERY_CITY } }
            }
        assertNotNull("$QUERY_CITY was not persisted to WeatherRepository", inserted)

        // Re-adding the exact same place from the Locations drawer must re-select, not duplicate.
        openLocationsDrawer(device)
        device.wait(Until.findObject(By.text(SEARCH_LOCATION_TITLE)), SHORT_TIMEOUT_MS)!!.click()
        pickPlaceFromOpenSearch(QUERY_CITY, EXPECTED_COUNTRY)

        assertNotNull(
            "home did not return to $QUERY_CITY after duplicate pick",
            device.wait(Until.findObject(By.textContains(QUERY_CITY)), CONTENT_TIMEOUT_MS),
        )
        val count = runBlocking { repo.getLocations().count { it.name == QUERY_CITY } }
        assertEquals("picking the same city twice should not create a duplicate row", 1, count)
        assertTrue("location list should still be non-empty", count == 1)
        assertEquals(packageName, device.currentPackageName)
    }

    private fun pickPlaceFromOpenSearch(
        query: String,
        expectedSupporting: String,
    ) {
        assertNotNull(
            "search dialog never opened",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), SHORT_TIMEOUT_MS)
        assertNotNull("search EditText never appeared", field)
        val fieldBottom = field!!.visibleBounds.bottom
        field.click()
        field.setText(query)

        val row = waitSearchResultRow(device, query, fieldBottom, CATALOGUE_TIMEOUT_MS)
        assertNotNull("catalogue search returned no row for $query", row)
        assertNotNull(
            "expected supporting region/country '$expectedSupporting' for $query",
            device.wait(Until.findObject(By.textContains(expectedSupporting)), SHORT_TIMEOUT_MS),
        )
        val bounds = row!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
    }

    private companion object {
        private const val QUERY_CITY = "Berlin"
        private const val EXPECTED_COUNTRY = "Germany"
    }
}
