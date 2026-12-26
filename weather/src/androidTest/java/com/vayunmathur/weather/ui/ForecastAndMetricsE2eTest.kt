package com.vayunmathur.weather.ui

import android.text.format.DateFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.weather.domain.formatSelectedHourLabel
import com.vayunmathur.weather.ui.WeatherE2eSupport.CONTENT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_COUNTRY
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LAT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LON
import com.vayunmathur.weather.ui.WeatherE2eSupport.SHORT_TIMEOUT_MS
import com.vayunmathur.weather.ui.WeatherE2eSupport.berlinAirQuality
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.grantAllPermissions
import com.vayunmathur.weather.ui.WeatherE2eSupport.launchApp
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedLocation
import com.vayunmathur.weather.ui.WeatherE2eSupport.singlePointForecast
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeDownToReveal
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeUpToReveal
import com.vayunmathur.weather.ui.WeatherE2eSupport.swipeUpToRevealText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitAnyText
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitForObject
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitGone
import com.vayunmathur.weather.ui.WeatherE2eSupport.waitUntil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for the seeded forecast screen:
 * - Hourly and daily card selection, [SelectedDateTimeHeader] banner, condition
 *   updates, Summary visibility toggling, and clearing via Close / re-tap
 * - All 11 metric blocks (Humidity, UV index, Precipitation, Wind, Cloud cover,
 *   Pressure, Visibility, Sun, Moon, Air quality, Pollen) with deterministic
 *   cached forecast + air-quality values
 * - All 7 graphable metric detail sheets (`MetricGraphSheet`), interactive
 *   tap-to-select on the chart canvas, and the <2-point "Not enough data to plot."
 *   fallback state
 */
@RunWith(AndroidJUnit4::class)
class ForecastAndMetricsE2eTest {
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
    // Hourly & Daily card selection updates CurrentWeatherCard + banner.
    // ------------------------------------------------------------------

    @Test
    fun hourlyAndDailySelection_updatesConditionsAndClearsSelection() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded Berlin header never appeared",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "initial Mostly clear condition missing",
            device.wait(Until.findObject(By.text("Mostly clear")), CONTENT_TIMEOUT_MS),
        )
        swipeUpToRevealText(device, "Summary")
        assertNotNull(
            "Summary body missing",
            device.wait(Until.findObject(By.textContains("Expect mostly clear.")), SHORT_TIMEOUT_MS),
        )

        // Tap the 13:00 cell in HourlyCard (seeded as Rain / WMO 61) -> banner + Rain.
        swipeUpToRevealText(device, "Hourly forecast")
        assertNotNull("Now cell missing in HourlyCard", device.wait(Until.findObject(By.text("Now")), SHORT_TIMEOUT_MS))
        val use24Hour = DateFormat.is24HourFormat(targetContext)
        val hour13StripLabel = if (use24Hour) "13" else "1 PM"
        val hour13Cell = device.wait(Until.findObject(By.text(hour13StripLabel)), SHORT_TIMEOUT_MS)
        assertNotNull("13:00 cell '$hour13StripLabel' missing in HourlyCard", hour13Cell)
        hour13Cell!!.click()

        val expectedHourHeader = formatSelectedHourLabel("2026-06-15T13:00", use24Hour)
        swipeDownToReveal(device, By.text(expectedHourHeader), "selected hour banner '$expectedHourHeader'")
        assertNotNull(
            "CurrentWeatherCard did not update to Rain for selected 13:00 hour",
            device.wait(Until.findObject(By.text("Rain")), SHORT_TIMEOUT_MS),
        )
        assertTrue(
            "Summary card should hide while an hour is selected",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text("Summary")) },
        )

        // Clear selection via the SelectedDateTimeHeader Close button -> returns to live view.
        val clearBtn = device.wait(Until.findObject(By.desc("Close")), SHORT_TIMEOUT_MS)
        assertNotNull("SelectedDateTimeHeader Close button missing", clearBtn)
        clearBtn!!.click()
        assertTrue(
            "selected hour banner did not clear",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text(expectedHourHeader)) },
        )
        assertNotNull(
            "live Mostly clear condition did not return after clearing hour selection",
            device.wait(Until.findObject(By.text("Mostly clear")), SHORT_TIMEOUT_MS),
        )

        // Tap "Tue" (2026-06-16, Rain) in DailyCard -> banner "Tue 16 Jun" + Rain.
        swipeUpToRevealText(device, "Daily forecast")
        swipeUpToRevealText(device, "Today")
        val dailyHeader = waitForObject(device, By.text("Daily forecast"), SHORT_TIMEOUT_MS)
        assertNotNull("Daily forecast header missing", dailyHeader)
        val dailyTop = dailyHeader!!.visibleBounds.bottom
        val tuePill =
            waitUntil(SHORT_TIMEOUT_MS) {
                device
                    .findObjects(By.text("Tue"))
                    .orEmpty()
                    .firstOrNull { it.visibleBounds.top > dailyTop }
            }
        assertNotNull("Tue pill missing in DailyCard", tuePill)
        tuePill!!.click()

        swipeDownToReveal(device, By.text("Tue 16 Jun"), "selected day banner 'Tue 16 Jun'")
        assertNotNull(
            "CurrentWeatherCard did not update to Rain for selected day Tue",
            waitForObject(device, By.text("Rain"), SHORT_TIMEOUT_MS),
        )

        // Re-tap "Tue" in DailyCard to toggle day selection off -> back to live Mostly clear + Summary.
        swipeUpToRevealText(device, "Daily forecast")
        swipeUpToRevealText(device, "Today")
        val dailyTopAgain = waitForObject(device, By.text("Daily forecast"), SHORT_TIMEOUT_MS)!!.visibleBounds.bottom
        val tuePillAgain =
            waitUntil(SHORT_TIMEOUT_MS) {
                device
                    .findObjects(By.text("Tue"))
                    .orEmpty()
                    .firstOrNull { it.visibleBounds.top > dailyTopAgain }
            }
        assertNotNull("Tue pill missing in DailyCard on toggle-off", tuePillAgain)
        tuePillAgain!!.click()
        assertTrue(
            "selected day banner did not toggle off on second tap",
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.text("Tue 16 Jun")) },
        )
        swipeDownToReveal(device, By.text("Mostly clear"), "live Mostly clear condition")
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // All 11 metric blocks render deterministic values offline.
    // ------------------------------------------------------------------

    @Test
    fun allElevenMetricBlocks_renderDeterministicValuesOffline() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded Berlin header never appeared",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )

        // 1. Humidity
        swipeUpToRevealText(device, "Humidity")
        assertNotNull("Humidity 48% missing", waitForObject(device, By.text("48%"), SHORT_TIMEOUT_MS))
        assertNotNull("Dew point label missing", waitForObject(device, By.text("Dew point"), SHORT_TIMEOUT_MS))

        // 2. UV index (6 -> High)
        swipeUpToRevealText(device, "UV index")
        assertNotNull("UV index value 6 missing", waitForObject(device, By.text("6"), SHORT_TIMEOUT_MS))
        assertNotNull("UV index level High missing", waitForObject(device, By.text("High"), SHORT_TIMEOUT_MS))

        // 3. Precipitation (mm or in depending on device regional units)
        swipeUpToRevealText(device, "Precipitation")
        assertNotNull(
            "Precipitation unit missing",
            waitAnyText(device, "mm", "in", timeoutMs = SHORT_TIMEOUT_MS),
        )

        // 4. Wind (180° -> Wind from S + Gusts)
        swipeUpToRevealText(device, "Wind")
        assertNotNull(
            "Wind gusts line missing",
            waitForObject(device, By.textContains("Gusts"), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Wind direction semantics missing",
            waitForObject(device, By.desc("Wind from S"), SHORT_TIMEOUT_MS),
        )

        // 5. Cloud cover (20% -> Mostly clear)
        swipeUpToRevealText(device, "Cloud cover")
        assertNotNull("Cloud cover 20% missing", waitForObject(device, By.text("20%"), SHORT_TIMEOUT_MS))

        // 6. Pressure (hPa or inHg)
        swipeUpToRevealText(device, "Pressure")
        assertNotNull(
            "Pressure unit missing",
            waitAnyText(device, "hPa", "inHg", timeoutMs = SHORT_TIMEOUT_MS),
        )

        // 7. Visibility (km or mi)
        swipeUpToRevealText(device, "Visibility")
        assertNotNull(
            "Visibility unit missing",
            waitAnyText(device, "km", "mi", timeoutMs = SHORT_TIMEOUT_MS),
        )

        // 8. Sun (daylightDuration 57600s -> 16h 0m)
        swipeUpToRevealText(device, "Sun")
        assertNotNull("Sun daylight 16h 0m missing", waitForObject(device, By.text("16h 0m"), SHORT_TIMEOUT_MS))

        // 9. Moon (moonPhase 0.25 -> First Quarter)
        swipeUpToRevealText(device, "Moon")
        assertNotNull(
            "Moon phase First Quarter missing",
            waitForObject(device, By.text("First Quarter"), SHORT_TIMEOUT_MS),
        )

        // 10. Air quality (AQI 42 -> Good)
        swipeUpToRevealText(device, "Air quality")
        assertNotNull("AQI value 42 missing", waitForObject(device, By.text("42"), SHORT_TIMEOUT_MS))
        assertNotNull("AQI level Good missing", waitForObject(device, By.text("Good"), SHORT_TIMEOUT_MS))

        // 11. Pollen (grassPollen 15.0 -> 2/4 Medium)
        swipeUpToRevealText(device, "Pollen")
        assertNotNull("Pollen level 2/4 missing", waitForObject(device, By.text("2/4"), SHORT_TIMEOUT_MS))
        assertNotNull("Pollen label Medium missing", waitForObject(device, By.text("Medium"), SHORT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // All 7 graphable metrics open MetricGraphSheet + interactive tap.
    // ------------------------------------------------------------------

    @Test
    fun allSevenGraphableMetrics_openDetailChartsAndSupportPointSelection() {
        seedBerlin(targetContext, order = 0)
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded Berlin header never appeared",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )

        val graphableBlocks =
            listOf(
                "Humidity" to "Humidity chart,",
                "UV index" to "UV index chart,",
                "Precipitation" to "Precipitation chart,",
                "Wind" to "Wind speed chart,",
                "Cloud cover" to "Cloud cover chart,",
                "Pressure" to "Pressure chart,",
                "Visibility" to "Visibility chart,",
            )

        graphableBlocks.forEachIndexed { idx, (blockTitle, chartDescPrefix) ->
            swipeUpToRevealText(device, blockTitle).click()

            val chartCanvas = waitForObject(device, By.descContains(chartDescPrefix), CONTENT_TIMEOUT_MS)
            assertNotNull("MetricGraphSheet canvas missing for $blockTitle ($chartDescPrefix)", chartCanvas)
            assertNotNull(
                "MetricGraphSheet Map button missing for $blockTitle",
                waitForObject(device, By.desc("Map"), SHORT_TIMEOUT_MS),
            )

            // Exercise interactive chart tap-to-inspect on the first sheet (Humidity).
            if (idx == 0) {
                val bounds = chartCanvas!!.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                assertNotNull(
                    "tapping Humidity chart did not update semantics to selected sample",
                    waitForObject(device, By.descContains("selected "), SHORT_TIMEOUT_MS),
                )
            }

            dismissMetricGraphSheet("MetricGraphSheet did not dismiss for $blockTitle")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // MetricGraphSheet with < 2 hourly samples shows honest message.
    // ------------------------------------------------------------------

    @Test
    fun metricGraphSheet_singleHourlyPoint_showsNotEnoughDataMessage() {
        seedLocation(
            context = targetContext,
            name = E2E_BERLIN,
            country = E2E_BERLIN_COUNTRY,
            lat = E2E_BERLIN_LAT,
            lon = E2E_BERLIN_LON,
            order = 0,
            forecast = singlePointForecast(),
            airQuality = berlinAirQuality(),
        )
        grantAllPermissions(instrumentation)
        launchApp(instrumentation, device)

        assertNotNull(
            "seeded Berlin header never appeared",
            device.wait(Until.findObject(By.text("$E2E_BERLIN, $E2E_BERLIN_COUNTRY")), CONTENT_TIMEOUT_MS),
        )
        swipeUpToReveal(device, By.text("Humidity"), "Humidity block").click()
        assertNotNull(
            "Not enough data message never appeared for single-point series",
            waitForObject(device, By.text("Not enough data to plot."), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Map button should still be available in insufficient-data sheet",
            waitForObject(device, By.desc("Map"), SHORT_TIMEOUT_MS),
        )
        dismissMetricGraphSheet("sheet did not dismiss")
        assertEquals(packageName, device.currentPackageName)
    }

    private fun dismissMetricGraphSheet(failureMessage: String) {
        device.pressBack()
        if (!waitGone(2_000L) { device.findObject(By.desc("Map")) }) {
            waitForObject(device, By.desc("Close sheet"), SHORT_TIMEOUT_MS)?.click()
        }
        assertTrue(
            failureMessage,
            waitGone(SHORT_TIMEOUT_MS) { device.findObject(By.desc("Map")) },
        )
    }
}
