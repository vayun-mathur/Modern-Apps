package com.vayunmathur.weather.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.data.GeoDatabase
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.network.AirQualityCurrent
import com.vayunmathur.weather.network.AirQualityResponse
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic fixtures, SQLCipher repository helpers, and
 * [SystemClock.uptimeMillis]-based UiAutomator waits for `:weather` on-device
 * E2E suites. Every test cleans all saved locations in `@Before` and `@After`
 * so tests remain isolated regardless of execution order.
 */
internal object WeatherE2eSupport {
    const val CONTENT_TIMEOUT_MS = 30_000L
    const val CATALOGUE_TIMEOUT_MS = 45_000L
    const val SHORT_TIMEOUT_MS = 10_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val OFFLINE_SETTLE_MS = 2_000L
    private const val SETTLE_MS = 350L
    private const val POLL_MS = 200L
    private const val SWIPE_STEPS = 32

    const val FIXED_FETCHED_AT_MS = 1_781_000_000_000L

    const val E2E_BERLIN = "E2E Berlin"
    const val E2E_BERLIN_COUNTRY = "DE"
    const val E2E_BERLIN_LAT = 52.5200
    const val E2E_BERLIN_LON = 13.4050
    const val E2E_BERLIN_TEMP_C = 21.5
    const val E2E_BERLIN_TEMP_TEXT = "21.5"

    const val E2E_PARIS = "E2E Paris"
    const val E2E_PARIS_COUNTRY = "FR"
    const val E2E_PARIS_LAT = 48.8566
    const val E2E_PARIS_LON = 2.3522
    const val E2E_PARIS_TEMP_C = 29.0

    const val E2E_TOKYO = "E2E Tokyo"
    const val E2E_TOKYO_COUNTRY = "JP"
    const val E2E_TOKYO_LAT = 35.6762
    const val E2E_TOKYO_LON = 139.6503
    const val E2E_TOKYO_TEMP_C = 16.0

    const val E2E_UNCACHED = "E2E Uncached"
    const val E2E_UNCACHED_COUNTRY = "NO"
    const val E2E_UNCACHED_LAT = 10.1234
    const val E2E_UNCACHED_LON = 20.5678

    const val EMPTY_STATE_HEADLINE = "No locations yet"
    const val ADD_LOCATION_BUTTON = "Add a location"
    const val USE_CURRENT_LOCATION = "Use current location"
    const val SEARCH_LOCATION_TITLE = "Search location"
    const val SEARCH_PLACEHOLDER = "Search"
    const val NO_MATCHES_LABEL = "No matches"
    const val LOCATIONS_TITLE = "Locations"
    const val UNITS_BUTTON = "Units"
    const val CONFIRM_DELETE = "Confirm delete"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val DEGREE = "°"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    // ------------------------------------------------------------------
    // Permissions, launch, and system toggles
    // ------------------------------------------------------------------

    fun grantAllPermissions(instrumentation: Instrumentation) {
        val targetContext = instrumentation.targetContext
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun launchApp(
        instrumentation: Instrumentation,
        device: UiDevice,
        checkPermissionGate: Boolean = true,
    ) {
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        if (checkPermissionGate) {
            assertNull(
                "permission gate is showing; grants did not clear it",
                device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
            )
        }
    }

    fun setAirplaneMode(
        instrumentation: Instrumentation,
        enabled: Boolean,
    ) {
        val value = if (enabled) "1" else "0"
        val state = if (enabled) "true" else "false"
        runCatching {
            instrumentation.uiAutomation
                .executeShellCommand("settings put global airplane_mode_on $value")
                .close()
        }
        runCatching {
            instrumentation.uiAutomation
                .executeShellCommand(
                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $state",
                ).close()
        }
    }

    // ------------------------------------------------------------------
    // Places catalogue & SQLCipher Room seeding / cleanup
    // ------------------------------------------------------------------

    /**
     * Ensures the bundled `places.db.br` catalogue is unpacked and open before
     * a search journey types its query, eliminating cold-install warm-up races.
     */
    fun preparePlacesCatalogue(context: Context) {
        GeoDatabase.init(context)
        val result = runBlocking { GeoDatabase.prepare() }
        assertTrue(
            "places.db.br catalogue failed to prepare: ${result.exceptionOrNull()?.message}",
            result.isSuccess,
        )
    }

    fun clearAllLocations(context: Context) {
        runCatching {
            val repo = WeatherRepository.get(context)
            runBlocking {
                repo.getLocations().forEach { repo.deleteLocation(it) }
                repo.getCurrentDeviceLocation()?.let { repo.deleteLocation(it) }
            }
        }
    }

    fun seedLocation(
        context: Context,
        name: String,
        country: String,
        lat: Double,
        lon: Double,
        order: Int = 0,
        isCurrent: Boolean = false,
        forecast: ForecastResponse? = null,
        airQuality: AirQualityResponse? = null,
        fetchedAtMs: Long = FIXED_FETCHED_AT_MS,
    ): Long {
        val repo = WeatherRepository.get(context)
        return runBlocking {
            val loc =
                SavedLocation(
                    name = name,
                    country = country,
                    latitude = lat,
                    longitude = lon,
                    displayOrder = order,
                    isCurrent = isCurrent,
                )
            val id =
                if (isCurrent) {
                    repo.replaceCurrentDeviceLocation(loc)
                    repo.getCurrentDeviceLocation()?.id ?: -1L
                } else {
                    repo.insertLocation(loc)
                }
            if (forecast != null) {
                repo.writeForecastCache(lat, lon, forecast, airQuality, fetchedAtMs)
            }
            id
        }
    }

    fun seedBerlin(
        context: Context,
        order: Int = 0,
        isCurrent: Boolean = false,
    ): Long =
        seedLocation(
            context = context,
            name = E2E_BERLIN,
            country = E2E_BERLIN_COUNTRY,
            lat = E2E_BERLIN_LAT,
            lon = E2E_BERLIN_LON,
            order = order,
            isCurrent = isCurrent,
            forecast = berlinForecast(),
            airQuality = berlinAirQuality(),
        )

    fun seedParis(
        context: Context,
        order: Int = 1,
    ): Long =
        seedLocation(
            context = context,
            name = E2E_PARIS,
            country = E2E_PARIS_COUNTRY,
            lat = E2E_PARIS_LAT,
            lon = E2E_PARIS_LON,
            order = order,
            forecast = parisForecast(),
            airQuality = parisAirQuality(),
        )

    fun seedTokyo(
        context: Context,
        order: Int = 2,
    ): Long =
        seedLocation(
            context = context,
            name = E2E_TOKYO,
            country = E2E_TOKYO_COUNTRY,
            lat = E2E_TOKYO_LAT,
            lon = E2E_TOKYO_LON,
            order = order,
            forecast = tokyoForecast(),
            airQuality = tokyoAirQuality(),
        )

    // ------------------------------------------------------------------
    // Deterministic forecast & air-quality fixtures
    // ------------------------------------------------------------------

    /**
     * Rich multi-day forecast for [E2E_BERLIN]:
     * - Current (`2026-06-15T12:00`, Mon): Mostly clear (WMO 1), 21.5°C, 48% humidity,
     *   UV 6 (High), precip 2.4 mm, wind 12 km/h from S (180°), gusts 20 km/h,
     *   cloud cover 20%, pressure 1015 hPa, visibility 12 km, daylight 16h 0m,
     *   moon phase 0.25 (First Quarter).
     * - Hour `2026-06-15T13:00`: Rain (WMO 61), 18.0°C — distinct condition on tap.
     * - Day 2 (`2026-06-16`, Tue): Rain (WMO 61), 17°/9°C — distinct condition on tap.
     * - Day 3 (`2026-06-17`, Wed): Snow (WMO 71), 1°/-4°C.
     */
    fun berlinForecast(
        lat: Double = E2E_BERLIN_LAT,
        lon: Double = E2E_BERLIN_LON,
    ): ForecastResponse {
        val times =
            listOf(
                "2026-06-15T10:00",
                "2026-06-15T11:00",
                "2026-06-15T12:00",
                "2026-06-15T13:00",
                "2026-06-15T14:00",
                "2026-06-15T15:00",
                "2026-06-15T16:00",
                "2026-06-15T17:00",
                "2026-06-16T10:00",
                "2026-06-16T12:00",
                "2026-06-16T14:00",
            )
        return ForecastResponse(
            latitude = lat,
            longitude = lon,
            timezone = "Europe/Berlin",
            timezoneAbbreviation = "CEST",
            utcOffsetSeconds = 7200,
            current =
                Current(
                    time = "2026-06-15T12:00",
                    temperature = E2E_BERLIN_TEMP_C,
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
            hourly =
                Hourly(
                    time = times,
                    temperature = listOf(19.0, 20.5, E2E_BERLIN_TEMP_C, 18.0, 22.5, 23.5, 24.0, 22.0, 15.0, 17.0, 16.0),
                    apparentTemperature = listOf(18.5, 19.5, 20.5, 17.5, 21.5, 22.5, 23.0, 21.0, 14.0, 16.0, 15.0),
                    relativeHumidity = listOf(55, 52, 48, 65, 46, 44, 42, 50, 72, 78, 74),
                    dewPoint = listOf(10.0, 10.0, 10.0, 11.5, 10.0, 9.5, 9.5, 10.5, 10.0, 12.0, 11.0),
                    weatherCode = listOf(1, 1, 1, 61, 2, 2, 1, 3, 61, 61, 61),
                    precipitationProbability = listOf(5, 5, 10, 80, 15, 10, 5, 20, 75, 85, 70),
                    precipitation = listOf(0.0, 0.0, 0.2, 1.4, 0.5, 0.3, 0.0, 0.0, 2.0, 4.0, 2.5),
                    windSpeed = listOf(10.0, 11.0, 12.0, 18.0, 14.0, 15.0, 13.0, 11.0, 16.0, 20.0, 18.0),
                    windDirection = listOf(170, 175, 180, 200, 185, 190, 195, 180, 210, 220, 215),
                    pressureMsl =
                        listOf(
                            1016.0,
                            1015.5,
                            1015.0,
                            1013.5,
                            1014.0,
                            1013.0,
                            1012.5,
                            1013.0,
                            1008.0,
                            1006.0,
                            1007.0,
                        ),
                    visibility =
                        listOf(
                            14000.0,
                            13000.0,
                            12000.0,
                            8000.0,
                            12000.0,
                            14000.0,
                            15000.0,
                            13000.0,
                            7000.0,
                            6000.0,
                            7500.0,
                        ),
                    cloudCover = listOf(15, 18, 20, 85, 30, 35, 25, 45, 90, 95, 85),
                    windGusts = listOf(16.0, 18.0, 20.0, 28.0, 22.0, 24.0, 21.0, 18.0, 26.0, 32.0, 29.0),
                    uvIndex = listOf(3.0, 4.5, 6.0, 5.5, 7.0, 5.0, 3.5, 2.0, 1.5, 2.0, 1.5),
                    isDay = listOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1),
                ),
            daily =
                Daily(
                    time = listOf("2026-06-15", "2026-06-16", "2026-06-17"),
                    weatherCode = listOf(1, 61, 71),
                    temperatureMax = listOf(24.0, 17.0, 1.0),
                    temperatureMin = listOf(14.0, 9.0, -4.0),
                    apparentTemperatureMax = listOf(24.0, 16.0, -1.0),
                    apparentTemperatureMin = listOf(14.0, 8.0, -6.0),
                    sunrise = listOf("2026-06-15T05:00", "2026-06-16T05:00", "2026-06-17T05:00"),
                    sunset = listOf("2026-06-15T21:00", "2026-06-16T21:01", "2026-06-17T21:01"),
                    daylightDuration = listOf(57600.0, 57660.0, 57660.0),
                    sunshineDuration = listOf(40000.0, 18000.0, 12000.0),
                    uvIndexMax = listOf(6.0, 2.0, 1.0),
                    precipitationProbabilityMax = listOf(15, 85, 60),
                    precipitationSum = listOf(2.4, 8.5, 5.0),
                    moonPhase = listOf(0.25, 0.50, 0.75),
                    moonrise = listOf("2026-06-15T08:00", "2026-06-16T08:50", "2026-06-17T09:40"),
                    moonset = listOf("2026-06-15T23:00", "2026-06-16T23:40", "2026-06-17T23:55"),
                ),
        )
    }

    /** AQI = 42 ("Good"), worst pollen = 15.0 -> 2/4 ("Medium"). */
    fun berlinAirQuality(): AirQualityResponse =
        AirQualityResponse(
            current =
                AirQualityCurrent(
                    time = "2026-06-15T12:00",
                    usAqi = 42,
                    alderPollen = 2.0,
                    birchPollen = 5.0,
                    grassPollen = 15.0,
                    mugwortPollen = 0.0,
                    olivePollen = 0.0,
                    ragweedPollen = 0.0,
                ),
        )

    /** Distinct forecast for [E2E_PARIS]: Thunderstorm (WMO 95), 29.0°C. */
    fun parisForecast(): ForecastResponse =
        berlinForecast(E2E_PARIS_LAT, E2E_PARIS_LON).copy(
            timezone = "Europe/Paris",
            current =
                Current(
                    time = "2026-06-15T12:00",
                    temperature = E2E_PARIS_TEMP_C,
                    apparentTemperature = 30.0,
                    relativeHumidity = 70,
                    dewPoint = 22.0,
                    weatherCode = 95,
                    windSpeed = 24.0,
                    windDirection = 270,
                    pressureMsl = 1004.0,
                    visibility = 9000.0,
                    cloudCover = 92,
                    windGusts = 38.0,
                    isDay = 1,
                ),
            daily =
                berlinForecast().daily!!.copy(
                    weatherCode = listOf(95, 2, 1),
                    temperatureMax = listOf(31.0, 26.0, 25.0),
                    temperatureMin = listOf(19.0, 17.0, 16.0),
                ),
        )

    fun parisAirQuality(): AirQualityResponse =
        AirQualityResponse(
            current =
                AirQualityCurrent(
                    time = "2026-06-15T12:00",
                    usAqi = 120,
                    grassPollen = 60.0,
                ),
        )

    /** Distinct forecast for [E2E_TOKYO]: Fog (WMO 45), 16.0°C. */
    fun tokyoForecast(): ForecastResponse =
        berlinForecast(E2E_TOKYO_LAT, E2E_TOKYO_LON).copy(
            timezone = "Asia/Tokyo",
            timezoneAbbreviation = "JST",
            utcOffsetSeconds = 32400,
            current =
                Current(
                    time = "2026-06-15T12:00",
                    temperature = E2E_TOKYO_TEMP_C,
                    apparentTemperature = 16.0,
                    relativeHumidity = 88,
                    dewPoint = 14.0,
                    weatherCode = 45,
                    windSpeed = 8.0,
                    windDirection = 90,
                    pressureMsl = 1018.0,
                    visibility = 3000.0,
                    cloudCover = 80,
                    windGusts = 12.0,
                    isDay = 1,
                ),
        )

    fun tokyoAirQuality(): AirQualityResponse =
        AirQualityResponse(
            current =
                AirQualityCurrent(
                    time = "2026-06-15T12:00",
                    usAqi = 75,
                    grassPollen = 0.0,
                ),
        )

    /** Single-point hourly series to exercise MetricGraphSheet's "Not enough data to plot." path. */
    fun singlePointForecast(): ForecastResponse =
        berlinForecast().copy(
            hourly =
                Hourly(
                    time = listOf("2026-06-15T12:00"),
                    temperature = listOf(E2E_BERLIN_TEMP_C),
                    apparentTemperature = listOf(20.5),
                    relativeHumidity = listOf(48),
                    dewPoint = listOf(10.0),
                    weatherCode = listOf(1),
                    precipitationProbability = listOf(10),
                    precipitation = listOf(0.0),
                    windSpeed = listOf(12.0),
                    windDirection = listOf(180),
                    pressureMsl = listOf(1015.0),
                    visibility = listOf(12000.0),
                    cloudCover = listOf(20),
                    windGusts = listOf(20.0),
                    uvIndex = listOf(6.0),
                    isDay = listOf(1),
                ),
        )

    // ------------------------------------------------------------------
    // Monotonic-clock UiAutomator polling & scrolling helpers
    // ------------------------------------------------------------------

    fun clearAccessibilityCache() {
        runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache() }
    }

    fun waitForObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitUntil(timeoutMs) { device.findObject(selector) }

    fun <T> waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        pollMs: Long = POLL_MS,
        predicate: () -> T?,
    ): T? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val result =
                try {
                    predicate()
                } catch (_: StaleObjectException) {
                    null
                }
            if (result != null) return result
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return try {
            predicate()
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun waitGone(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        pollMs: Long = POLL_MS,
        finder: () -> UiObject2?,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val present =
                try {
                    finder() != null
                } catch (_: StaleObjectException) {
                    true
                }
            if (!present) return true
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return finder() == null
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? =
        waitUntil(timeoutMs) {
            texts.firstNotNullOfOrNull { device.findObject(By.text(it)) }
        }

    /**
     * Swipes the forecast column up until [selector] is composed and seated
     * comfortably above the bottom navigation bar so taps land cleanly.
     */
    fun swipeUpToReveal(
        device: UiDevice,
        selector: BySelector,
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val w = device.displayWidth
        val h = device.displayHeight
        val safeBottomY = (h * 0.84).toInt()
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val found = device.findObject(selector)
            if (found != null) {
                val centerY = runCatching { found.visibleBounds.centerY() }.getOrDefault(0)
                if (centerY in 1..safeBottomY) return found
                // Nudge slightly up so the element clears the bottom nav bar.
                device.swipe(w / 2, (h * 0.70).toInt(), w / 2, (h * 0.48).toInt(), SWIPE_STEPS)
                SystemClock.sleep(SETTLE_MS)
                clearAccessibilityCache()
                device.findObject(selector)?.let { return it }
                return found
            }
            device.swipe(w / 2, (h * 0.76).toInt(), w / 2, (h * 0.34).toInt(), SWIPE_STEPS)
            SystemClock.sleep(SETTLE_MS)
        }
        throw AssertionError("never revealed after scrolling up: $description")
    }

    fun swipeUpToRevealText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 = swipeUpToReveal(device, By.text(text), "text='$text'", timeoutMs)

    fun swipeDownToReveal(
        device: UiDevice,
        selector: BySelector,
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val w = device.displayWidth
        val h = device.displayHeight
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            device.swipe(w / 2, (h * 0.30).toInt(), w / 2, (h * 0.78).toInt(), SWIPE_STEPS)
            SystemClock.sleep(SETTLE_MS)
        }
        throw AssertionError("never revealed after scrolling down: $description")
    }

    /**
     * Opens the Locations modal navigation drawer from Home using the
     * hamburger [IconMenu] button (`contentDescription = "Menu"`).
     */
    fun openLocationsDrawer(
        device: UiDevice,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val menu = waitForObject(device, By.desc("Menu"), timeoutMs)
        assertNotNull("Locations drawer menu button never appeared", menu)
        menu!!.click()
        assertNotNull(
            "Locations drawer heading never appeared",
            waitForObject(device, By.text(LOCATIONS_TITLE), timeoutMs),
        )
        assertNotNull(
            "Locations drawer Search location button never appeared",
            waitForObject(device, By.text(SEARCH_LOCATION_TITLE), timeoutMs),
        )
    }

    /**
     * Finds the first search result row matching [query] below the query
     * [android.widget.EditText] (excluding the EditText itself and the dialog
     * title above it).
     */
    fun waitSearchResultRow(
        device: UiDevice,
        query: String,
        editTextBottom: Int,
        timeoutMs: Long = CATALOGUE_TIMEOUT_MS,
    ): UiObject2? =
        waitUntil(timeoutMs) {
            val currentBottom =
                device
                    .findObject(By.clazz(EDIT_TEXT_CLASS))
                    ?.visibleBounds
                    ?.bottom
                    ?: editTextBottom
            device
                .findObjects(By.textContains(query))
                .orEmpty()
                .filter { it.className != EDIT_TEXT_CLASS && it.visibleBounds.top >= currentBottom }
                .minByOrNull { it.visibleBounds.top }
        }
}
