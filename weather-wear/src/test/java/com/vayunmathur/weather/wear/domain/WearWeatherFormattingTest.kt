package com.vayunmathur.weather.wear.domain
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
class WearWeatherFormattingTest {
 // Regression: the protocol carries Celsius, but the watch rendered the raw
 // Celsius number regardless of the device temperature setting. Under
 // Fahrenheit settings 20.0C must render as 68, not 20.
 @Test fun temperatureCelsiusUnchanged(){ assertEquals("20°",wearTemp(20.0,WearTemperatureUnit.Celsius)); assertEquals("0°",wearTemp(0.0,WearTemperatureUnit.Celsius)); assertEquals("-40°",wearTemp(-40.0,WearTemperatureUnit.Celsius)) }
 @Test fun temperatureFahrenheitConverts(){ assertEquals("68°",wearTemp(20.0,WearTemperatureUnit.Fahrenheit)); assertEquals("32°",wearTemp(0.0,WearTemperatureUnit.Fahrenheit)); assertEquals("212°",wearTemp(100.0,WearTemperatureUnit.Fahrenheit)); assertEquals("-40°",wearTemp(-40.0,WearTemperatureUnit.Fahrenheit)); assertEquals("66°",wearTemp(19.0,WearTemperatureUnit.Fahrenheit)) }
 @Test fun temperatureRoundsAfterConversion(){ assertEquals("70°",wearTemp(21.0,WearTemperatureUnit.Fahrenheit)) }
 // Wind: protocol km/h rendered verbatim with a km/h label; under mph
 // settings 36 km/h must render as 22 mph, and values round (10.9 -> 11),
 // not truncate as the old toInt() rendering did.
 @Test fun windMetricUnchangedAndRounded(){ assertEquals("10 km/h",wearWind(10.0,WearWindUnit.KmH)); assertEquals("11 km/h",wearWind(10.9,WearWindUnit.KmH)) }
 @Test fun windImperialConverts(){ assertEquals("6 mph",wearWind(10.0,WearWindUnit.Mph)); assertEquals("22 mph",wearWind(36.0,WearWindUnit.Mph)) }
 @Test fun windUnitForLocale(){ assertEquals(WearWindUnit.Mph,wearWindUnitForLocale(Locale.US)); assertEquals(WearWindUnit.KmH,wearWindUnitForLocale(Locale.GERMANY)); assertEquals(WearWindUnit.Mph,wearWindUnitForLocale(Locale.Builder().setLanguage("en").setRegion("GB").setUnicodeLocaleKeyword("ms","uksystem").build())); assertEquals(WearWindUnit.KmH,wearWindUnitForLocale(Locale.Builder().setLanguage("en").setRegion("US").setUnicodeLocaleKeyword("ms","metric").build())) }
}
