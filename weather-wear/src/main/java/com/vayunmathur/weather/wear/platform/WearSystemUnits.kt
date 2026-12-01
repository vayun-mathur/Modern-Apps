package com.vayunmathur.weather.wear.platform
import androidx.core.text.util.LocalePreferences
import com.vayunmathur.weather.wear.domain.WearTemperatureUnit
import com.vayunmathur.weather.wear.domain.WearWindUnit
import com.vayunmathur.weather.wear.domain.wearWindUnitForLocale
import java.util.Locale

/**
 * Display units from the watch's own regional preferences, mirroring the
 * phone's `SystemUnits`: temperature from [LocalePreferences] (Android 14
 * regional preferences, locale-inferred before that) and wind from the
 * locale measurement system. The protocol stays Celsius / km/h; only the
 * rendering converts.
 */
fun systemWearTemperatureUnit():WearTemperatureUnit=when(LocalePreferences.getTemperatureUnit()){
 LocalePreferences.TemperatureUnit.FAHRENHEIT->WearTemperatureUnit.Fahrenheit
 else->WearTemperatureUnit.Celsius
}

fun systemWearWindUnit():WearWindUnit=wearWindUnitForLocale(Locale.getDefault())
