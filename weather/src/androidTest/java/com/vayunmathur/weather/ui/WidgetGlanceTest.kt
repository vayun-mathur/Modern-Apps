package com.vayunmathur.weather.ui

import androidx.glance.appwidget.AppWidgetId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_TEMP_C
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_PARIS_TEMP_C
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_LAT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_LON
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedLocation
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedParis
import com.vayunmathur.weather.widget.WeatherBlobGlanceWidget
import com.vayunmathur.weather.widget.WeatherGlanceWidget
import com.vayunmathur.weather.widget.loadWeatherSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises both Glance widgets' real provideGlance path and repository
 * snapshot resolution on-device (empty state, uncached-row skipping, and
 * current-device priority).
 */
@RunWith(AndroidJUnit4::class)
class WidgetGlanceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        clearAllLocations(context)
    }

    @After
    fun tearDown() {
        clearAllLocations(context)
    }

    @Test
    fun glanceWidgets_emptyState_provideWithoutCrashAndNullSnapshot() =
        runBlocking {
            assertNull("expected null snapshot when no locations are saved", loadWeatherSnapshot(context))
            WeatherGlanceWidget().provideGlance(context, AppWidgetId(99001))
            WeatherBlobGlanceWidget().provideGlance(context, AppWidgetId(99002))
        }

    @Test
    fun glanceWidgets_skipsUncachedAndPrefersCurrentDeviceLocation() =
        runBlocking {
            // Uncached row at order 0 must be skipped in favour of cached Paris at order 1.
            seedLocation(
                context = context,
                name = E2E_UNCACHED,
                country = E2E_UNCACHED_COUNTRY,
                lat = E2E_UNCACHED_LAT,
                lon = E2E_UNCACHED_LON,
                order = 0,
                forecast = null,
            )
            seedParis(context, order = 1)
            val firstCached = loadWeatherSnapshot(context)
            assertNotNull("expected widget snapshot from cached Paris", firstCached)
            assertEquals(E2E_PARIS_TEMP_C, firstCached!!.temperatureCelsius, 1e-9)

            // Adding a cached current-device row takes priority over display-order rows.
            seedBerlin(context, order = 5, isCurrent = true)
            val currentSnapshot = loadWeatherSnapshot(context)
            assertNotNull("expected widget snapshot from current-device Berlin", currentSnapshot)
            assertEquals(E2E_BERLIN_TEMP_C, currentSnapshot!!.temperatureCelsius, 1e-9)

            WeatherGlanceWidget().provideGlance(context, AppWidgetId(99003))
            WeatherBlobGlanceWidget().provideGlance(context, AppWidgetId(99004))
        }
}
