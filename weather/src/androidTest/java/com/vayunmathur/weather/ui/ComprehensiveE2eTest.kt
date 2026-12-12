package com.vayunmathur.weather.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.glance.appwidget.AppWidgetId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import com.vayunmathur.weather.widget.WeatherGlanceWidget
import com.vayunmathur.weather.widget.loadWeatherSnapshot
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive e2e: seeded-location, search, offline and widget journeys.
 *
 * Every test asserts an EFFECT (a name/forecast/temperature actually
 * rendered, a snapshot actually produced), never mere presence of a
 * container. Seeding goes through the real SQLCipher-backed
 * [WeatherRepository] in-process (the [DeviceRepositoryTest] style):
 * a [SavedLocation] plus a fixed [ForecastResponse] cache row, so Home
 * renders deterministic hourly/daily content with no network. All
 * seeded rows use the [SEEDED_NAME] marker and are deleted in [tearDown];
 * the airplane-mode test restores airplane mode off in its finally block
 * and again in [tearDown].
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        setAirplaneMode(false)
        deleteSeededLocations()
    }

    // ------------------------------------------------------------------
    // Seeded location: Home shows the location AND its forecast content.
    // ------------------------------------------------------------------

    @Test
    fun seededLocation_showsOnHomeWithHourlyAndDailyForecast() {
        seedLocationAndForecast()
        grantAll()
        launch()

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text(SEEDED_NAME)), CONTENT_TIMEOUT_MS),
        )
        // A temperature is actually rendered (a degree glyph), not a placeholder.
        assertNotNull(
            "no rendered temperature for the seeded location",
            device.wait(Until.findObject(By.textContains(DEGREE)), CONTENT_TIMEOUT_MS),
        )
        swipeUpToReveal("Hourly forecast")
        swipeUpToReveal("Daily forecast")
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Search journey: Berlin -> pick -> Home shows it with forecast.
    // ------------------------------------------------------------------

    @Test
    fun searchBerlin_pickResult_locationAppearsOnHomeWithForecast() {
        deleteSeededLocations()
        grantAll()
        launch()

        val add = device.wait(Until.findObject(By.text(ADD_LOCATION)), CONTENT_TIMEOUT_MS)
        assertNotNull("empty-state add-location action never appeared", add)
        add!!.click()

        assertNotNull(
            "search-location dialog never opened",
            device.wait(Until.findObject(By.text(SEARCH_LOCATION)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(SEARCH_QUERY)

        // A real result row appears (not merely a spinner or the empty text).
        val row = waitResultRow(SEARCH_QUERY)
        assertNotNull("no search result row for $SEARCH_QUERY", row)
        val bounds = row!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())

        assertNotNull(
            "picked location never appeared on Home",
            device.wait(Until.findObject(By.textContains(SEARCH_QUERY)), CONTENT_TIMEOUT_MS),
        )
        swipeUpToReveal("Hourly forecast")
        swipeUpToReveal("Daily forecast")
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Offline: airplane mode on -> cached/empty honest state, no crash.
    // ------------------------------------------------------------------

    @Test
    fun offline_airplaneMode_showsCachedOrHonestEmptyStateWithoutCrash() {
        seedLocationAndForecast()
        grantAll()
        launch()
        assertNotNull(
            "seeded location never appeared before going offline",
            device.wait(Until.findObject(By.text(SEEDED_NAME)), CONTENT_TIMEOUT_MS),
        )
        try {
            setAirplaneMode(true)
            Thread.sleep(OFFLINE_SETTLE_MS)
            // Honest offline effect: the cached location/forecast stays
            // visible, or the app shows its loading/error/empty state.
            // Either is a pass; a crash (package no longer in front) is not.
            val honest = waitAnyText(
                SEEDED_NAME,
                "Hourly forecast",
                "Loading…",
                "No locations yet",
                "Could not load forecast",
                timeoutMs = CONTENT_TIMEOUT_MS,
            )
            assertNotNull("no cached or honest offline state appeared", honest)
            assertEquals(
                "app is no longer in front after going offline (crash?)",
                packageName,
                device.currentPackageName,
            )
        } finally {
            setAirplaneMode(false)
        }
    }

    // ------------------------------------------------------------------
    // Widget: the provider resolves the seeded temperature via the repo.
    // ------------------------------------------------------------------

    @Test
    fun widget_seededCache_producesSnapshotWithSeededTemperature() {
        seedLocationAndForecast()
        val repo = WeatherRepository.get(targetContext)
        runBlocking {
            val cache = repo.getCache(SEEDED_LAT, SEEDED_LON)
            assertNotNull("seeded forecast cache row missing", cache)
            assertTrue(
                "seeded cache does not carry the seeded temperature",
                cache!!.forecastJson.contains(SEEDED_TEMP_TEXT),
            )
            // The widget's own load path (repository -> snapshot) must
            // surface exactly the seeded temperature.
            val snapshot = loadWeatherSnapshot(targetContext)
            assertNotNull("widget snapshot was null for a seeded cache", snapshot)
            assertEquals(SEEDED_TEMP_CELSIUS, snapshot!!.temperatureCelsius, 1e-9)
            // Composition through the real Glance provider must not throw.
            WeatherGlanceWidget().provideGlance(targetContext, AppWidgetId(99021))
        }
    }

    // ------------------------------------------------------------------
    // Seeding / cleanup
    // ------------------------------------------------------------------

    private fun seedLocationAndForecast() {
        val repo = WeatherRepository.get(targetContext)
        runBlocking {
            if (repo.getLocations().none { it.name == SEEDED_NAME }) {
                repo.insertLocation(
                    SavedLocation(
                        name = SEEDED_NAME,
                        country = "DE",
                        latitude = SEEDED_LAT,
                        longitude = SEEDED_LON,
                        displayOrder = 0,
                    ),
                )
            }
            repo.writeForecastCache(SEEDED_LAT, SEEDED_LON, seededForecast(), null, FIXED_FETCHED_AT_MS)
        }
    }

    private fun deleteSeededLocations() {
        runCatching {
            val repo = WeatherRepository.get(targetContext)
            runBlocking {
                repo.getLocations()
                    .filter { it.name == SEEDED_NAME || it.name == SEARCH_QUERY }
                    .forEach { repo.deleteLocation(it) }
            }
        }
    }

    private fun seededForecast(): ForecastResponse {
        val times = listOf("2026-06-15T12:00", "2026-06-15T13:00", "2026-06-15T14:00")
        return ForecastResponse(
            latitude = SEEDED_LAT,
            longitude = SEEDED_LON,
            timezone = "Europe/Berlin",
            timezoneAbbreviation = "CEST",
            utcOffsetSeconds = 7200,
            current = Current(
                time = "2026-06-15T12:00",
                temperature = SEEDED_TEMP_CELSIUS,
                apparentTemperature = 20.5,
                relativeHumidity = 48,
                dewPoint = 10.0,
                weatherCode = 1,
                windSpeed = 12.0,
                windDirection = 180,
                pressureMsl = 1015.0,
                visibility = 12000.0,
                cloudCover = 20,
                windGusts = 20.0,
                isDay = 1,
            ),
            hourly = Hourly(
                time = times,
                temperature = listOf(SEEDED_TEMP_CELSIUS, 22.5, 23.5),
                apparentTemperature = listOf(20.5, 21.5, 22.5),
                relativeHumidity = listOf(48, 46, 44),
                dewPoint = listOf(10.0, 10.0, 10.0),
                weatherCode = listOf(1, 1, 2),
                precipitationProbability = listOf(0, 0, 10),
                precipitation = listOf(0.0, 0.0, 0.0),
                windSpeed = listOf(12.0, 13.0, 14.0),
                windDirection = listOf(180, 185, 190),
                pressureMsl = listOf(1015.0, 1015.0, 1014.0),
                visibility = listOf(12000.0, 12000.0, 12000.0),
                cloudCover = listOf(20, 25, 30),
                windGusts = listOf(20.0, 21.0, 22.0),
                uvIndex = listOf(5.0, 5.5, 6.0),
                isDay = listOf(1, 1, 1),
            ),
            daily = Daily(
                time = listOf("2026-06-15", "2026-06-16"),
                weatherCode = listOf(1, 2),
                temperatureMax = listOf(24.0, 25.0),
                temperatureMin = listOf(14.0, 15.0),
                apparentTemperatureMax = listOf(24.0, 25.0),
                apparentTemperatureMin = listOf(14.0, 15.0),
                sunrise = listOf("2026-06-15T05:00", "2026-06-16T05:00"),
                sunset = listOf("2026-06-15T21:00", "2026-06-16T21:00"),
                daylightDuration = listOf(57600.0, 57600.0),
                sunshineDuration = listOf(40000.0, 40000.0),
                uvIndexMax = listOf(6.0, 6.0),
                precipitationProbabilityMax = listOf(10, 10),
                precipitationSum = listOf(0.0, 0.0),
                moonPhase = listOf(0.25, 0.26),
                moonrise = listOf("2026-06-15T08:00", "2026-06-16T08:50"),
                moonset = listOf("2026-06-15T23:00", "2026-06-16T23:40"),
            ),
        )
    }

    // ------------------------------------------------------------------
    // Device helpers (copied grant/launch style from FullE2eTest)
    // ------------------------------------------------------------------

    private fun grantAll() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
    }

    private fun launch() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private fun setAirplaneMode(enabled: Boolean) {
        val value = if (enabled) "1" else "0"
        val state = if (enabled) "true" else "false"
        runCatching {
            instrumentation.uiAutomation
                .executeShellCommand("settings put global airplane_mode_on $value").close()
        }
        runCatching {
            instrumentation.uiAutomation
                .executeShellCommand(
                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $state",
                ).close()
        }
    }

    /** Swipes the forecast column up until [text] is composed, then asserts it. */
    private fun swipeUpToReveal(text: String) {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            device.findObject(By.text(text))?.let { return }
            val w = device.displayWidth
            val h = device.displayHeight
            device.swipe(w / 2, (h * 0.75).toInt(), w / 2, (h * 0.35).toInt(), SWIPE_STEPS)
            Thread.sleep(SETTLE_MS)
        }
        throw AssertionError("never revealed after scrolling: $text")
    }

    /** First non-field row containing [query] (the EditText itself holds the query too). */
    private fun waitResultRow(query: String): UiObject2? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val rows = device.findObjects(By.textContains(query)).orEmpty()
                .filter { it.className != EDIT_TEXT_CLASS }
            if (rows.isNotEmpty()) return rows.first()
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun waitAnyText(vararg texts: String, timeoutMs: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) device.findObject(By.text(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 90_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val OFFLINE_SETTLE_MS = 3_000L
        private const val SETTLE_MS = 400L
        private const val POLL_MS = 250L
        private const val SWIPE_STEPS = 20

        private const val SEEDED_NAME = "E2E Berlin"
        private const val SEARCH_QUERY = "Berlin"
        private const val SEEDED_LAT = 52.52
        private const val SEEDED_LON = 13.405
        private const val SEEDED_TEMP_CELSIUS = 21.5
        private const val SEEDED_TEMP_TEXT = "21.5"
        private const val FIXED_FETCHED_AT_MS = 1_781_000_000_000L

        private const val ADD_LOCATION = "Add a location"
        private const val SEARCH_LOCATION = "Search location"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val DEGREE = "°"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
