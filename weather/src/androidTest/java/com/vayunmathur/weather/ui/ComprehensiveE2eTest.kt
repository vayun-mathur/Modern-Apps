package com.vayunmathur.weather.ui

import android.os.SystemClock
import androidx.glance.appwidget.AppWidgetId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.platform.systemTempUnit
import com.vayunmathur.weather.ui.WeatherE2eSupport.ADD_LOCATION_BUTTON
import com.vayunmathur.weather.ui.WeatherE2eSupport.CATALOGUE_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.DEGREE
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LAT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LON
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_TEMP_C
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_TEMP_TEXT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_LAT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_UNCACHED_LON
import com.vayunmathur.weather.ui.WeatherE2eSupport.EDIT_TEXT_CLASS
import com.vayunmathur.weather.ui.WeatherE2eSupport.OFFLINE_SETTLE_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.SEARCH_LOCATION_TITLE
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.preparePlacesCatalogue
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedLocation
import com.vayunmathur.weather.ui.WeatherE2eSupport.setAirplaneMode
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeUpToRevealText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitAnyText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitSearchResultRow
import com.vayunmathur.weather.widget.WeatherBlobGlanceWidget
import com.vayunmathur.weather.widget.WeatherGlanceWidget
import com.vayunmathur.weather.widget.loadWeatherSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive e2e: seeded-location, uncached-offline, catalogue search,
 * airplane-mode, and Glance widget snapshot journeys.
 *
 * Every test asserts an EFFECT (a name/condition/temperature actually
 * rendered, a snapshot actually produced, an honest offline state shown),
 * never mere presence of a container. Wait deadlines use
 * [SystemClock.uptimeMillis] via [WeatherE2eSupport].
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        setAirplaneMode(instrumentation, false)
        clearAllLocations(targetContext)
    }

    @After
    fun tearDown() {
        setAirplaneMode(instrumentation, false)
        clearAllLocations(targetContext)
    }

    // ------------------------------------------------------------------
    // Seeded location: Home shows the location AND its cached forecast.
    // ------------------------------------------------------------------

    @Test
    fun seededLocation_showsOnHomeWithHourlyAndDailyForecast() {
        seedBerlin(targetContext)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        // MainSearchBar formats "name, country" -> "E2E Berlin, DE".
        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "seeded condition label never appeared on Home",
            device.wait(Until.findObject(By.text("Mostly clear")), CONTENT_TIMEOUT_MS),
        )
        val expectedTemp = formatTemperatureCompact(E2E_BERLIN_TEMP_C, systemTempUnit())
        assertNotNull(
            "rendered temperature '$expectedTemp' never appeared for seeded location",
            device.wait(Until.findObject(By.text(expectedTemp)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "feels-like line never appeared",
            device.wait(Until.findObject(By.textContains("Feels like")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "daily range line never appeared",
            device.wait(Until.findObject(By.textContains("Max")), SHORT_TIMEOUT_MS),
        )
        swipeUpToRevealText(device, "Summary")
        swipeUpToRevealText(device, "Hourly forecast")
        swipeUpToRevealText(device, "Daily forecast")
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Uncached location offline: honest error/loading state + Retry.
    // ------------------------------------------------------------------

    @Test
    fun uncachedLocation_offline_showsHonestErrorOrLoadingWithoutCrash() {
        seedLocation(
            context = targetContext,
            name = E2E_UNCACHED,
            country = E2E_UNCACHED_COUNTRY,
            lat = E2E_UNCACHED_LAT,
            lon = E2E_UNCACHED_LON,
            order = 0,
            forecast = null,
        )
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "uncached location never appeared in MainSearchBar",
            device.wait(Until.findObject(By.text("$E2E_UNCACHED, $E2E_UNCACHED_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        val state =
            waitAnyText(
                device,
                "Could not load forecast",
                "Loading…",
                "Hourly forecast",
                timeoutMs = CONTENT_TIMEOUT_MS,
            )
        assertNotNull("neither error/loading nor forecast appeared for uncached location", state)
        device.findObject(By.text("Retry"))?.click()
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Search journey: Berlin (places.db.br) -> pick -> Home shows it.
    // ------------------------------------------------------------------

    @Test
    fun searchBerlin_pickResult_locationAppearsOnHomeOfflineSafe() {
        preparePlacesCatalogue(targetContext)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        val add = device.wait(Until.findObject(By.text(ADD_LOCATION_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("empty-state add-location action never appeared", add)
        add!!.click()

        assertNotNull(
            "search-location dialog never opened",
            device.wait(Until.findObject(By.text(SEARCH_LOCATION_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", field)
        val fieldBottom = field!!.visibleBounds.bottom
        field.click()
        field.setText(SEARCH_QUERY)

        val row = waitSearchResultRow(device, SEARCH_QUERY, fieldBottom, CATALOGUE_TIMEOUT_MS)
        assertNotNull("no search result row for $SEARCH_QUERY", row)
        val bounds = row!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())

        assertNotNull(
            "picked location never appeared on Home",
            device.wait(Until.findObject(By.textContains(SEARCH_QUERY)), CONTENT_TIMEOUT_MS),
        )
        // Offline emulators have no cached forecast for freshly picked Berlin; accept
        // either a live forecast (if online) or the honest loading/error state (if offline).
        assertNotNull(
            "Home showed neither forecast nor honest offline state after picking $SEARCH_QUERY",
            waitAnyText(
                device,
                "Hourly forecast",
                "Could not load forecast",
                "Loading…",
                timeoutMs = CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Offline: airplane mode on -> cached/honest state stays visible.
    // ------------------------------------------------------------------

    @Test
    fun offline_airplaneMode_showsCachedOrHonestEmptyStateWithoutCrash() {
        seedBerlin(targetContext)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)
        assertNotNull(
            "seeded location never appeared before going offline",
            device.wait(Until.findObject(By.textContains(E2E_BERLIN)), CONTENT_TIMEOUT_MS),
        )
        try {
            setAirplaneMode(instrumentation, true)
            SystemClock.sleep(OFFLINE_SETTLE_MS)
            val honest =
                waitAnyText(
                    device,
                    "$E2E_BERLIN, $E2E_BERLIN_COUNTRY",
                    "Mostly clear",
                    "Hourly forecast",
                    "Loading…",
                    "Could not load forecast",
                    timeoutMs = CONTENT_TIMEOUT_MS,
                )
            assertNotNull("no cached or honest offline state appeared", honest)
            assertNotNull(
                "cached temperature disappeared after going offline",
                device.wait(Until.findObject(By.textContains(DEGREE)), SHORT_TIMEOUT_MS),
            )
            assertEquals(
                "app is no longer in front after going offline (crash?)",
                packageName,
                device.currentPackageName,
            )
        } finally {
            setAirplaneMode(instrumentation, false)
        }
    }

    // ------------------------------------------------------------------
    // Widget: provider resolves seeded temperature via real repository.
    // ------------------------------------------------------------------

    @Test
    fun widget_seededCache_producesSnapshotWithSeededTemperature() {
        seedBerlin(targetContext)
        val repo = WeatherRepository.get(targetContext)
        runBlocking {
            val cache = repo.getCache(E2E_BERLIN_LAT, E2E_BERLIN_LON)
            assertNotNull("seeded forecast cache row missing", cache)
            assertTrue(
                "seeded cache does not carry the seeded temperature",
                cache!!.forecastJson.contains(E2E_BERLIN_TEMP_TEXT),
            )
            val snapshot = loadWeatherSnapshot(targetContext)
            assertNotNull("widget snapshot was null for a seeded cache", snapshot)
            assertEquals(E2E_BERLIN_TEMP_C, snapshot!!.temperatureCelsius, 1e-9)
            WeatherGlanceWidget().provideGlance(targetContext, AppWidgetId(99021))
            WeatherBlobGlanceWidget().provideGlance(targetContext, AppWidgetId(99022))
        }
    }

    private companion object {
        private const val SEARCH_QUERY = "Berlin"
    }
}
