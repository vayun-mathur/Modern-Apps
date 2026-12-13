package com.vayunmathur.weather.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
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
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e: WeatherMap, Settings units, second-location switching
 * and the background-refresh toggle.
 *
 * Seeding goes through the real [WeatherRepository] exactly like
 * ComprehensiveE2eTest.seedLocationAndForecast (a [SavedLocation] plus a
 * fixed [ForecastResponse] cache row per place), so Home renders
 * deterministic content with no network. Assertions are on EFFECTS: the
 * map's "Forecast time" slider, the home location actually changing
 * after picking the second saved place, and a switch state that survives
 * leaving Settings and returning. UiDevice polling, not compose-test.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        deleteSeededLocations()
    }

    // ------------------------------------------------------------------
    // WeatherMap: metric chart -> map button -> "Forecast time" slider.
    // ------------------------------------------------------------------

    @Test
    fun weatherMap_fromMetricChart_showsForecastTimeSlider() {
        seedLocation(FIRST_NAME, FIRST_LAT, FIRST_LON, order = 0)
        grantAll()
        launch()

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text(FIRST_NAME)), CONTENT_TIMEOUT_MS),
        )
        // A graphable metric block carries the "View chart" click label
        // (view_chart); tapping it opens MetricGraphSheet for Temperature.
        val chart = device.wait(Until.findObject(By.desc("View chart")), CONTENT_TIMEOUT_MS)
        assertNotNull("no graphable metric block appeared", chart)
        chart!!.click()
        assertNotNull(
            "metric chart sheet never opened",
            device.wait(Until.findObject(By.text("Temperature")), CONTENT_TIMEOUT_MS),
        )
        // The sheet header's map IconButton (IconMap, no text label) is the
        // rightmost clickable in the sheet's title row.
        val mapButton = clickableInSheetHeader()
        assertNotNull("metric chart sheet never showed its map button", mapButton)
        mapButton!!.click()
        assertNotNull(
            "WeatherMap never showed its Forecast time slider",
            device.wait(Until.findObject(By.desc("Forecast time")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Settings: units follow the device regional settings. There is no
    // in-app unit toggle (SettingsPage.kt): the page shows "Current
    // units" with the live summary and a "Units" action whose description
    // is "Device regional settings", opening the OS regional settings.
    // ------------------------------------------------------------------

    @Test
    fun settings_showsCurrentUnitsAndRegionalUnitsAction() {
        seedLocation(FIRST_NAME, FIRST_LAT, FIRST_LON, order = 0)
        grantAll()
        launch()
        openSettings()

        assertNotNull(
            "Settings never showed Current units",
            device.wait(Until.findObject(By.text("Current units")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Settings never showed the Units action",
            device.wait(Until.findObject(By.text("Units")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Units action never showed its regional-settings description",
            device.wait(Until.findObject(By.text("Device regional settings")), CONTENT_TIMEOUT_MS),
        )
        // The current-units summary itself is rendered (a degree unit).
        assertNotNull(
            "current-units summary never rendered a temperature unit",
            device.wait(Until.findObject(By.textContains("°")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Locations: seed two places, switch to the second, Home follows.
    // ------------------------------------------------------------------

    @Test
    fun locations_switchToSecondSeeded_homeShowsSecond() {
        seedLocation(FIRST_NAME, FIRST_LAT, FIRST_LON, order = 0)
        seedLocation(SECOND_NAME, SECOND_LAT, SECOND_LON, order = 1)
        grantAll()
        launch()

        assertNotNull(
            "first seeded location never appeared on Home",
            device.wait(Until.findObject(By.text(FIRST_NAME)), CONTENT_TIMEOUT_MS),
        )
        openLocations()
        val second = device.wait(Until.findObject(By.text(SECOND_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull("second seeded location never appeared in Locations", second)
        second!!.click()

        // The drawer closes and Home (its search-bar location label and
        // forecast) now resolves to the second place.
        assertNotNull(
            "Home never switched to the second location",
            device.wait(Until.findObject(By.textContains(SECOND_NAME)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no rendered temperature for the second location",
            device.wait(Until.findObject(By.textContains("°")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Settings: background-refresh toggle persists across leaving.
    // ------------------------------------------------------------------

    @Test
    fun settings_backgroundRefreshToggle_persistsAfterLeavingAndReturning() {
        seedLocation(FIRST_NAME, FIRST_LAT, FIRST_LON, order = 0)
        grantAll()
        launch()
        openSettings()

        val before = switchNear("Background refresh")
        assertNotNull("background-refresh switch never appeared", before)
        assertNotNull(
            "Settings never showed the refresh description",
            device.wait(Until.findObject(By.text("Refresh saved locations hourly")), CONTENT_TIMEOUT_MS),
        )
        val wasChecked = before!!.isChecked
        try {
            clickSwitch(before)
            assertTrue(
                "background-refresh switch did not flip",
                awaitSwitchStateNear("Background refresh", expected = !wasChecked),
            )
            device.pressBack()
            Thread.sleep(SETTLE_MS)
            // Back on Home; reopen Settings through the locations drawer.
            openSettings()
            val after = switchNear("Background refresh")
            assertNotNull("background-refresh switch missing after returning", after)
            assertEquals(
                "background-refresh toggle did not persist after leaving and returning",
                !wasChecked,
                after!!.isChecked,
            )
        } finally {
            val current = runCatching { switchNear("Background refresh") }.getOrNull()
            if (current != null && current.isChecked != wasChecked) {
                runCatching { clickSwitch(current) }
            }
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Seeding / cleanup (copied style from ComprehensiveE2eTest)
    // ------------------------------------------------------------------

    private fun seedLocation(name: String, lat: Double, lon: Double, order: Int) {
        val repo = WeatherRepository.get(targetContext)
        runBlocking {
            if (repo.getLocations().none { it.name == name }) {
                repo.insertLocation(
                    SavedLocation(
                        name = name,
                        country = "DE",
                        latitude = lat,
                        longitude = lon,
                        displayOrder = order,
                    ),
                )
            }
            repo.writeForecastCache(lat, lon, seededForecast(lat, lon), null, FIXED_FETCHED_AT_MS)
        }
    }

    private fun deleteSeededLocations() {
        runCatching {
            val repo = WeatherRepository.get(targetContext)
            runBlocking {
                repo.getLocations()
                    .filter { it.name == FIRST_NAME || it.name == SECOND_NAME }
                    .forEach { repo.deleteLocation(it) }
            }
        }
    }

    private fun seededForecast(lat: Double, lon: Double): ForecastResponse {
        val times = listOf("2026-06-15T12:00", "2026-06-15T13:00", "2026-06-15T14:00")
        return ForecastResponse(
            latitude = lat,
            longitude = lon,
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
    // Device helpers (grant/launch copied from ComprehensiveE2eTest)
    // ------------------------------------------------------------------

    private fun openLocations() {
        // MainSearchBar's surface carries the "Locations" click label.
        val bar = device.wait(Until.findObject(By.desc("Locations")), CONTENT_TIMEOUT_MS)
        assertNotNull("locations search bar never appeared", bar)
        bar!!.click()
        assertNotNull(
            "Locations drawer never opened",
            device.wait(Until.findObject(By.text("Locations")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun openSettings() {
        openLocations()
        // The drawer's top-bar settings IconButton has no text/description:
        // it is the clickable in the top bar at the right edge, beside the
        // "Locations" heading.
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var opened = false
        while (System.currentTimeMillis() < deadline && !opened) {
            val heading = device.findObject(By.text("Locations"))
            val candidates = device.findObjects(By.clickable(true)).orEmpty()
                .filter {
                    heading != null &&
                        kotlin.math.abs(it.visibleBounds.centerY() - heading.visibleBounds.centerY()) < TOP_BAR_TOLERANCE_PX &&
                        it.visibleBounds.centerX() > device.displayWidth / 2
                }
            if (candidates.isNotEmpty()) {
                candidates.maxByOrNull { it.visibleBounds.centerX() }!!.click()
                opened = device.wait(Until.findObject(By.text("Background refresh")), CONTENT_TIMEOUT_MS) != null
            } else {
                Thread.sleep(POLL_MS)
            }
        }
        assertTrue("Settings never opened from the Locations drawer", opened)
    }

    /** Rightmost small clickable in the metric sheet's title row. */
    private fun clickableInSheetHeader(): UiObject2? {
        val title = device.findObject(By.text("Temperature")) ?: return null
        val candidates = device.findObjects(By.clickable(true)).orEmpty()
            .filter {
                kotlin.math.abs(it.visibleBounds.centerY() - title.visibleBounds.centerY()) < TOP_BAR_TOLERANCE_PX &&
                    it.visibleBounds.centerX() > title.visibleBounds.centerX()
            }
        return candidates.maxByOrNull { it.visibleBounds.centerX() }
    }

    private fun switchNear(rowText: String): UiObject2? {
        val row = device.wait(Until.findObject(By.text(rowText)), CONTENT_TIMEOUT_MS) ?: return null
        val switches = device.findObjects(By.checkable(true)).orEmpty()
        return switches.minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - row.visibleBounds.centerY()) }
    }

    private fun awaitSwitchStateNear(rowText: String, expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val switch = switchNear(rowText) ?: break
            if (switch.isChecked == expected) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun clickSwitch(switch: UiObject2) {
        val b = switch.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun grantAll() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
    }

    private fun launch() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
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

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 90_000L
        private const val SETTLE_MS = 400L
        private const val POLL_MS = 250L
        private const val TOP_BAR_TOLERANCE_PX = 80

        private const val FIRST_NAME = "E2E Berlin"
        private const val SECOND_NAME = "E2E Paris"
        private const val FIRST_LAT = 52.52
        private const val FIRST_LON = 13.405
        private const val SECOND_LAT = 48.8566
        private const val SECOND_LON = 2.3522
        private const val SEEDED_TEMP_CELSIUS = 21.5
        private const val FIXED_FETCHED_AT_MS = 1_781_000_000_000L

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
