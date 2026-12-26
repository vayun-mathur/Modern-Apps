package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.DEGREE
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_PARIS
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_PARIS_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.openLocationsDrawer
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedParis
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeDownToReveal
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeUpToRevealText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitForObject
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitUntil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e: WeatherMap entry from metric charts, map layer switching
 * across `mapMetrics` (including excluded-metric fallback), back navigation,
 * and second-location switching.
 *
 * Offline-reliable: on an offline emulator `WxStatic.mapMetadata` returns null,
 * so the map renders its "Time" fallback heading instead of the "Forecast time"
 * slider while `MeasureSelector` and `Legend` remain fully interactive over all
 * `mapMetrics`.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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

    // ------------------------------------------------------------------
    // WeatherMap: metric chart -> Map button -> layer switching -> Back.
    // ------------------------------------------------------------------

    @Test
    fun weatherMap_fromHumidityChart_switchesLayersAndNavigatesBack() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )

        // Open MetricGraphSheet for Humidity and jump into WeatherMapPage via IconMap.
        swipeUpToRevealText(device, "Humidity").click()
        assertNotNull(
            "Humidity chart never opened",
            waitForObject(device, By.descContains("Humidity chart,"), CONTENT_TIMEOUT_MS),
        )
        val mapButton = waitForObject(device, By.desc("Map"), SHORT_TIMEOUT_MS)
        assertNotNull("metric chart sheet never showed its Map button", mapButton)
        mapButton!!.click()

        // WeatherMapPage opens on Humidity: top MeasureSelector + bottom Legend both show "Humidity".
        assertMapOverlayVisible(expectedMetric = "Humidity")
        assertNotNull("Humidity legend min 0% missing", waitForObject(device, By.text("0%"), SHORT_TIMEOUT_MS))
        assertNotNull(
            "Humidity legend max 100% missing",
            waitForObject(device, By.text("100%"), SHORT_TIMEOUT_MS),
        )

        // Switch through multiple weather map layers and assert both selector and legend update.
        selectMapLayer(currentMetric = "Humidity", targetMetric = "Wind speed")
        selectMapLayer(currentMetric = "Wind speed", targetMetric = "Pressure")
        selectMapLayer(currentMetric = "Pressure", targetMetric = "Cloud cover")
        selectMapLayer(currentMetric = "Cloud cover", targetMetric = "UV index")
        assertNotNull("UV index legend max 11 missing", waitForObject(device, By.text("11"), SHORT_TIMEOUT_MS))
        selectMapLayer(currentMetric = "UV index", targetMetric = "Temperature")

        // Back button pops Route.WeatherMap and returns cleanly to Home.
        val back = waitForObject(device, By.pkg(packageName).desc("Back"), SHORT_TIMEOUT_MS)
        assertNotNull("WeatherMap Back button missing", back)
        back!!.click()
        swipeDownToReveal(
            device,
            By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY"),
            "Home header after closing WeatherMap",
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun weatherMap_fromExcludedMetricPrecipitation_fallsBackToTemperature() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )

        // Precipitation is excluded from `mapMetrics`, so WeatherMapState falls back to Temperature.
        swipeUpToRevealText(device, "Precipitation").click()
        assertNotNull(
            "Precipitation chart never opened",
            waitForObject(device, By.descContains("Precipitation chart,"), CONTENT_TIMEOUT_MS),
        )
        val mapButton = waitForObject(device, By.desc("Map"), SHORT_TIMEOUT_MS)
        assertNotNull("Precipitation chart sheet missing Map button", mapButton)
        mapButton!!.click()

        assertMapOverlayVisible(expectedMetric = "Temperature")
        waitForObject(device, By.pkg(packageName).desc("Back"), SHORT_TIMEOUT_MS)!!.click()
        swipeDownToReveal(
            device,
            By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY"),
            "Home header after closing WeatherMap",
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Locations: seed two places, switch to the second, Home follows.
    // ------------------------------------------------------------------

    @Test
    fun locations_switchToSecondSeeded_homeShowsSecond() {
        seedBerlin(targetContext, order = 0)
        seedParis(targetContext, order = 1)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "first seeded location never appeared on Home",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "first location condition never appeared",
            device.wait(Until.findObject(By.text("Mostly clear")), SHORT_TIMEOUT_MS),
        )

        openLocationsDrawer(device)
        val second = device.wait(Until.findObject(By.text(E2E_PARIS)), CONTENT_TIMEOUT_MS)
        assertNotNull("second seeded location never appeared in Locations", second)
        second!!.click()

        // Drawer closes and Home switches both location header and forecast condition to Paris.
        assertNotNull(
            "Home never switched to the second location",
            device.wait(Until.findObject(By.text("$E2E_PARIS, $E2E_PARIS_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "second location condition (Thunderstorm) never appeared",
            device.wait(Until.findObject(By.text("Thunderstorm")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no rendered temperature for the second location",
            device.wait(Until.findObject(By.textContains(DEGREE)), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Map overlay helpers
    // ------------------------------------------------------------------

    private fun assertMapOverlayVisible(expectedMetric: String) {
        assertNotNull(
            "WeatherMap Back button never appeared",
            waitForObject(device, By.pkg(packageName).desc("Back"), CONTENT_TIMEOUT_MS),
        )
        val timeHeaderOrSlider =
            waitUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Forecast time")) ?: device.findObject(By.text("Time"))
            }
        assertNotNull("WeatherMap showed neither Forecast time slider nor offline Time heading", timeHeaderOrSlider)
        val metricMatches =
            waitUntil(CONTENT_TIMEOUT_MS) {
                val found = device.findObjects(By.text(expectedMetric)).orEmpty()
                found.takeIf { it.size >= 2 }
            }
        assertNotNull(
            "expected both MeasureSelector and Legend to show '$expectedMetric'",
            metricMatches,
        )
        assertTrue(
            "MeasureSelector should appear in upper half and Legend in lower half",
            metricMatches!!.minOf { it.visibleBounds.top } < metricMatches.maxOf { it.visibleBounds.top },
        )
    }

    private fun selectMapLayer(
        currentMetric: String,
        targetMetric: String,
    ) {
        // MeasureSelector sits in the top bar (smallest visibleBounds.top); Legend sits at the bottom.
        val selectorButton =
            waitUntil(SHORT_TIMEOUT_MS) {
                device
                    .findObjects(By.text(currentMetric))
                    .orEmpty()
                    .minByOrNull { it.visibleBounds.top }
            }
        assertNotNull("MeasureSelector button '$currentMetric' not found", selectorButton)
        selectorButton!!.click()

        val menuItem = waitForObject(device, By.text(targetMetric), SHORT_TIMEOUT_MS)
        assertNotNull("layer dropdown never showed '$targetMetric'", menuItem)
        menuItem!!.click()

        val updated =
            waitUntil(SHORT_TIMEOUT_MS) {
                val found = device.findObjects(By.text(targetMetric)).orEmpty()
                found.takeIf { it.size >= 2 }
            }
        assertNotNull("map layer did not switch to '$targetMetric'", updated)
    }
}
