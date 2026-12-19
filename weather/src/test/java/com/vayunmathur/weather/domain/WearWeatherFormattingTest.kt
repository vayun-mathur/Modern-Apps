package com.vayunmathur.weather.domain

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class WearWeatherFormattingTest {
    // Regression: the protocol carries Celsius, but the watch rendered the raw
    // Celsius number regardless of the device temperature setting. Under
    // Fahrenheit settings 20.0C must render as 68, not 20.
    @Test
    fun temperatureCelsiusUnchanged() {
        assertEquals("20°", wearTemp(20.0, WearTemperatureUnit.Celsius))
        assertEquals("0°", wearTemp(0.0, WearTemperatureUnit.Celsius))
        assertEquals("-40°", wearTemp(-40.0, WearTemperatureUnit.Celsius))
    }

    @Test
    fun temperatureFahrenheitConverts() {
        assertEquals("68°", wearTemp(20.0, WearTemperatureUnit.Fahrenheit))
        assertEquals("32°", wearTemp(0.0, WearTemperatureUnit.Fahrenheit))
        assertEquals("212°", wearTemp(100.0, WearTemperatureUnit.Fahrenheit))
        assertEquals("-40°", wearTemp(-40.0, WearTemperatureUnit.Fahrenheit))
        assertEquals("66°", wearTemp(19.0, WearTemperatureUnit.Fahrenheit))
    }

    @Test
    fun temperatureRoundsAfterConversion() {
        assertEquals("70°", wearTemp(21.0, WearTemperatureUnit.Fahrenheit))
    }

    // Wind: protocol km/h rendered verbatim with a km/h label; under mph
    // settings 36 km/h must render as 22 mph, and values round (10.9 -> 11),
    // not truncate as the old toInt() rendering did.
    @Test
    fun windMetricUnchangedAndRounded() {
        assertEquals("10 km/h", wearWind(10.0, WearWindUnit.KmH))
        assertEquals("11 km/h", wearWind(10.9, WearWindUnit.KmH))
    }

    @Test
    fun windImperialConverts() {
        assertEquals("6 mph", wearWind(10.0, WearWindUnit.Mph))
        assertEquals("22 mph", wearWind(36.0, WearWindUnit.Mph))
    }

    @Test
    fun windUnitForLocale() {
        assertEquals(WearWindUnit.Mph, wearWindUnitForLocale(Locale.US))
        assertEquals(WearWindUnit.KmH, wearWindUnitForLocale(Locale.GERMANY))
        assertEquals(
            WearWindUnit.Mph,
            wearWindUnitForLocale(Locale.Builder().setLanguage("en").setRegion("GB").setUnicodeLocaleKeyword("ms", "uksystem").build()),
        )
        assertEquals(
            WearWindUnit.KmH,
            wearWindUnitForLocale(Locale.Builder().setLanguage("en").setRegion("US").setUnicodeLocaleKeyword("ms", "metric").build()),
        )
    }

    @Test
    fun hourLabelHonors24HourAnd12HourClocks() {
        // Default keeps 24-hour behavior for callers/tests omitting is24Hour.
        assertEquals("15:00", wearHourLabel("2026-12-09T15:00"))
        assertEquals("00:00", wearHourLabel("2026-12-09T00:00", is24Hour = true))
        assertEquals("09:30", wearHourLabel("2026-12-09T09:30", is24Hour = true))

        assertEquals("12 AM", wearHourLabel("2026-12-09T00:00", is24Hour = false, locale = Locale.US))
        assertEquals("9 AM", wearHourLabel("2026-12-09T09:00", is24Hour = false, locale = Locale.US))
        assertEquals("12 PM", wearHourLabel("2026-12-09T12:00", is24Hour = false, locale = Locale.US))
        assertEquals("3 PM", wearHourLabel("2026-12-09T15:00", is24Hour = false, locale = Locale.US))
        assertEquals("2:30 PM", wearHourLabel("2026-12-09T14:30", is24Hour = false, locale = Locale.US))
        assertEquals("11 PM", wearHourLabel("2026-12-09T23:00", is24Hour = false, locale = Locale.US))
        assertEquals("--:--", wearHourLabel("", is24Hour = false, locale = Locale.US))
        assertEquals("--:--", wearHourLabel("2026-12-09", is24Hour = true))
    }

    @Test
    fun dayLabelUsesCompactWeekdayAndDayForRoundScreens() {
        assertEquals("Wed 9", wearDayLabel("2026-12-09", locale = Locale.US))
        assertEquals("Wed 15", wearDayLabel("2026-07-15", locale = Locale.US))
        assertEquals("Sun 19", wearDayLabel("2026-07-19", locale = Locale.US))
        assertEquals("not-a-date", wearDayLabel("not-a-date", locale = Locale.US))
        assertEquals("", wearDayLabel("", locale = Locale.US))
    }

    @Test
    fun shortWeekdayAndCompactHourFormatForBriefCards() {
        assertEquals("Wed", wearShortWeekday("2026-12-09", locale = Locale.US))
        assertEquals("3PM", wearCompactHourLabel("2026-12-09T15:00", is24Hour = false, locale = Locale.US))
        assertEquals("15:00", wearCompactHourLabel("2026-12-09T15:00", is24Hour = true, locale = Locale.US))
        assertEquals("4:52 PM", wearClockTimeLabel("2026-12-09T16:52", is24Hour = false, locale = Locale.US))
        assertEquals("16:52", wearClockTimeLabel("2026-12-09T16:52", is24Hour = true, locale = Locale.US))
    }

    @Test
    fun precipitationFormattingAndSolarComputation() {
        assertEquals("0" to "mm", wearPrecipitationValue(0.0, WearPrecipitationUnit.Millimeters, Locale.US))
        assertEquals("2.5" to "mm", wearPrecipitationValue(2.5, WearPrecipitationUnit.Millimeters, Locale.US))
        assertEquals("1" to "in", wearPrecipitationValue(25.4, WearPrecipitationUnit.Inches, Locale.US))
        assertEquals("<0.01" to "in", wearPrecipitationValue(0.1, WearPrecipitationUnit.Inches, Locale.US))

        val today =
            com.vayunmathur.library.wearlink.weather.WearWeatherDay(
                dateIso = "2026-07-15",
                sunriseIso = "2026-07-15T06:00",
                sunsetIso = "2026-07-15T20:00",
            )
        val tomorrow =
            com.vayunmathur.library.wearlink.weather.WearWeatherDay(
                dateIso = "2026-07-16",
                sunriseIso = "2026-07-16T06:01",
                sunsetIso = "2026-07-16T19:59",
            )
        val afternoon = computeWearSolarInfo("2026-07-15T16:00", today, tomorrow)!!
        assertEquals(true, afternoon.isSunset)
        assertEquals(240, afternoon.minutesUntilEvent)
        assertEquals("2026-07-15T20:00", afternoon.eventTimeIso)

        val night = computeWearSolarInfo("2026-07-15T22:00", today, tomorrow)!!
        assertEquals(false, night.isSunset)
        assertEquals(481, night.minutesUntilEvent)
        assertEquals("2026-07-16T06:01", night.eventTimeIso)

        assertEquals(0, wearAqiCategoryIndex(35))
        assertEquals(1, wearAqiCategoryIndex(80))
        assertEquals(5, wearAqiCategoryIndex(350))
        assertEquals(0, wearUvCategoryIndex(2.0))
        assertEquals(2, wearUvCategoryIndex(6.0))
        assertEquals(4, wearUvCategoryIndex(11.0))
        assertEquals(0, wearPollenLevel(0.0))
        assertEquals(1, wearPollenLevel(5.0))
        assertEquals(2, wearPollenLevel(25.0))
        assertEquals(3, wearPollenLevel(100.0))
        assertEquals(4, wearPollenLevel(250.0))
    }
}
