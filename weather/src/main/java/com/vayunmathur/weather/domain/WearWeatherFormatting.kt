package com.vayunmathur.weather.domain

import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Instant

/** Temperature display unit. The sync protocol always carries Celsius. */
enum class WearTemperatureUnit { Celsius, Fahrenheit }

/** Wind-speed display unit. The sync protocol always carries km/h. */
enum class WearWindUnit { KmH, Mph }

/** Precipitation display unit. The sync protocol always carries millimetres. */
enum class WearPrecipitationUnit { Millimeters, Inches }

/** Normalized WMO weather condition group for icons and sky palettes. */
enum class WearConditionKind {
    Clear,
    MostlyClear,
    PartlyCloudy,
    Cloudy,
    Fog,
    Drizzle,
    Rain,
    Snow,
    Thunderstorm,
}

/** Computed solar event details for the watch sunrise/sunset card. */
data class WearSolarInfo(
    val isSunset: Boolean,
    val eventTimeIso: String,
    val minutesUntilEvent: Int,
    val dayMinutes: Int,
    val nightMinutes: Int,
    val dayProgress: Float,
)

fun wearConditionKind(code: Int): WearConditionKind =
    when (code) {
        0 -> WearConditionKind.Clear
        1 -> WearConditionKind.MostlyClear
        2 -> WearConditionKind.PartlyCloudy
        3 -> WearConditionKind.Cloudy
        45, 48 -> WearConditionKind.Fog
        51, 53, 55, 56, 57 -> WearConditionKind.Drizzle
        61, 63, 65, 66, 67, 80, 81, 82 -> WearConditionKind.Rain
        71, 73, 75, 77, 85, 86 -> WearConditionKind.Snow
        95, 96, 99 -> WearConditionKind.Thunderstorm
        else -> WearConditionKind.Cloudy
    }

fun wearIsSnowCode(code: Int): Boolean = wearConditionKind(code) == WearConditionKind.Snow

fun wearConditionLabel(code: Int): String =
    when (wearConditionKind(code)) {
        WearConditionKind.Clear -> "Clear"
        WearConditionKind.MostlyClear -> "Mostly clear"
        WearConditionKind.PartlyCloudy -> "Partly cloudy"
        WearConditionKind.Cloudy -> "Cloudy"
        WearConditionKind.Fog -> "Fog"
        WearConditionKind.Drizzle -> "Drizzle"
        WearConditionKind.Rain -> "Rain"
        WearConditionKind.Snow -> "Snow"
        WearConditionKind.Thunderstorm -> "Thunderstorm"
    }

/** Formats a protocol Celsius value in [unit]; Fahrenheit converts, Celsius is the raw value. */
fun wearTemp(
    celsius: Double,
    unit: WearTemperatureUnit,
): String = if (!celsius.isFinite()) "—" else "${wearCelsiusTo(celsius, unit).roundToInt()}°"

fun wearCelsiusTo(
    celsius: Double,
    unit: WearTemperatureUnit,
): Double =
    when (unit) {
        WearTemperatureUnit.Celsius -> celsius
        WearTemperatureUnit.Fahrenheit -> celsius * 9.0 / 5.0 + 32.0
    }

/** Formats a protocol km/h value in [unit], rounded like the phone (never truncated). */
fun wearWind(
    kmh: Double,
    unit: WearWindUnit,
): String =
    when {
        !kmh.isFinite() -> "—"
        unit == WearWindUnit.KmH -> "${kmh.roundToInt()} km/h"
        else -> "${(kmh * 0.621371).roundToInt()} mph"
    }

/**
 * Imperial wind unit when the locale's measurement system is US/UK system
 * (Unicode `ms` extension), falling back to the predominantly-imperial
 * country codes when the extension is absent. Mirrors the phone's rule.
 */
fun wearWindUnitForLocale(locale: Locale): WearWindUnit {
    val extension = locale.getUnicodeLocaleType("ms")
    val imperial =
        if (extension != null) {
            extension == "ussystem" || extension == "uksystem"
        } else {
            locale.country in setOf("US", "LR", "MM")
        }
    return if (imperial) WearWindUnit.Mph else WearWindUnit.KmH
}

fun wearPrecipitationUnitForLocale(locale: Locale): WearPrecipitationUnit {
    val extension = locale.getUnicodeLocaleType("ms")
    val imperial =
        if (extension != null) {
            extension == "ussystem"
        } else {
            locale.country in setOf("US", "LR", "MM")
        }
    return if (imperial) WearPrecipitationUnit.Inches else WearPrecipitationUnit.Millimeters
}

/**
 * Formats a millimetre precipitation total as a `(value, unit)` pair so the
 * watch card can style the numeric figure large and the unit compactly beside it.
 */
fun wearPrecipitationValue(
    mm: Double,
    unit: WearPrecipitationUnit,
    locale: Locale = Locale.getDefault(),
): Pair<String, String> {
    if (!mm.isFinite() || mm <= 0.0) {
        return if (unit == WearPrecipitationUnit.Inches) "0" to "in" else "0" to "mm"
    }
    return when (unit) {
        WearPrecipitationUnit.Inches -> {
            val inches = mm / 25.4
            val formatted =
                when {
                    inches < 0.01 -> "<0.01"
                    inches < 10.0 -> String.format(locale, "%.2f", inches).trimEnd('0').trimEnd('.')
                    else -> String.format(locale, "%.1f", inches).trimEnd('0').trimEnd('.')
                }
            formatted to "in"
        }
        WearPrecipitationUnit.Millimeters -> {
            val formatted =
                when {
                    mm < 0.1 -> "<0.1"
                    mm < 10.0 -> String.format(locale, "%.1f", mm).trimEnd('0').trimEnd('.')
                    else -> mm.roundToInt().toString()
                }
            formatted to "mm"
        }
    }
}

/**
 * Formats an ISO local timestamp (e.g. `"2026-12-09T15:00"`) for a watch
 * hourly row, honoring 24-hour vs 12-hour clock preferences (`"15:00"` vs
 * `"3 PM"` / `"2:30 PM"`).
 */
fun wearHourLabel(
    iso: String,
    is24Hour: Boolean = true,
    locale: Locale = Locale.getDefault(),
): String {
    val timePart = iso.substringAfter("T", "").take(5)
    if (timePart.isBlank()) return "--:--"
    if (is24Hour) return timePart
    val time = runCatching { LocalTime.parse(timePart) }.getOrNull() ?: return timePart
    val hour12 =
        when (val h = time.hour % 12) {
            0 -> 12
            else -> h
        }
    val markers = DateFormatSymbols.getInstance(locale).amPmStrings
    val amPm = if (time.hour < 12) markers.getOrElse(0) { "AM" } else markers.getOrElse(1) { "PM" }
    return if (time.minute == 0) {
        "$hour12 $amPm"
    } else {
        String.format(locale, "%d:%02d %s", hour12, time.minute, amPm)
    }
}

/** Compact hour label for the 4-column brief hourly strip (`"3PM"` / `"15:00"`). */
fun wearCompactHourLabel(
    iso: String,
    is24Hour: Boolean = true,
    locale: Locale = Locale.getDefault(),
): String {
    val timePart = iso.substringAfter("T", "").take(5)
    if (timePart.isBlank()) return "--"
    if (is24Hour) return timePart
    val time = runCatching { LocalTime.parse(timePart) }.getOrNull() ?: return timePart
    val hour12 =
        when (val h = time.hour % 12) {
            0 -> 12
            else -> h
        }
    val markers = DateFormatSymbols.getInstance(locale).amPmStrings
    val amPm = if (time.hour < 12) markers.getOrElse(0) { "AM" } else markers.getOrElse(1) { "PM" }
    return "$hour12$amPm"
}

/** Formats an ISO local timestamp's clock time (`"4:52 PM"` or `"16:52"`). */
fun wearClockTimeLabel(
    iso: String,
    is24Hour: Boolean = true,
    locale: Locale = Locale.getDefault(),
): String {
    val timePart = iso.substringAfter("T", "").take(5)
    if (timePart.isBlank()) return "--:--"
    if (is24Hour) return timePart
    val time = runCatching { LocalTime.parse(timePart) }.getOrNull() ?: return timePart
    val hour12 =
        when (val h = time.hour % 12) {
            0 -> 12
            else -> h
        }
    val markers = DateFormatSymbols.getInstance(locale).amPmStrings
    val amPm = if (time.hour < 12) markers.getOrElse(0) { "AM" } else markers.getOrElse(1) { "PM" }
    return String.format(locale, "%d:%02d %s", hour12, time.minute, amPm)
}

/** Formats an epoch timestamp in [timezone] as a short clock time for the footer. */
fun wearEpochTimeLabel(
    epochMs: Long,
    timezone: String,
    is24Hour: Boolean = true,
    locale: Locale = Locale.getDefault(),
): String {
    if (epochMs <= 0L) return ""
    val tz = runCatching { TimeZone.of(timezone) }.getOrElse { TimeZone.currentSystemDefault() }
    val ldt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(tz)
    val iso = String.format(Locale.US, "%sT%02d:%02d", ldt.date, ldt.hour, ldt.minute)
    return wearClockTimeLabel(iso, is24Hour = is24Hour, locale = locale)
}

/**
 * Formats an ISO date (`"2026-12-09"`) as a compact short weekday and day of
 * month (e.g. `"Wed 9"`) so daily temperature ranges fit cleanly on 227 dp
 * round watch screens without clipping.
 */
fun wearDayLabel(
    iso: String,
    locale: Locale = Locale.getDefault(),
): String {
    val datePart = iso.take(10)
    val date = runCatching { LocalDate.parse(datePart) }.getOrNull() ?: return datePart
    val shortWeekday = shortWeekdayFor(date, locale) ?: return datePart
    return "$shortWeekday ${date.day}"
}

/** 3-letter short weekday (e.g. `"Wed"`) for the 4-column brief daily forecast card. */
fun wearShortWeekday(
    iso: String,
    locale: Locale = Locale.getDefault(),
): String {
    val datePart = iso.take(10)
    val date = runCatching { LocalDate.parse(datePart) }.getOrNull() ?: return datePart
    return shortWeekdayFor(date, locale) ?: datePart
}

private fun shortWeekdayFor(
    date: LocalDate,
    locale: Locale,
): String? {
    val calDay =
        when (date.dayOfWeek) {
            DayOfWeek.SUNDAY -> Calendar.SUNDAY
            DayOfWeek.MONDAY -> Calendar.MONDAY
            DayOfWeek.TUESDAY -> Calendar.TUESDAY
            DayOfWeek.WEDNESDAY -> Calendar.WEDNESDAY
            DayOfWeek.THURSDAY -> Calendar.THURSDAY
            DayOfWeek.FRIDAY -> Calendar.FRIDAY
            DayOfWeek.SATURDAY -> Calendar.SATURDAY
        }
    return DateFormatSymbols.getInstance(locale).shortWeekdays
        .getOrNull(calDay)
        ?.takeIf { it.isNotBlank() }
}

/**
 * Computes the upcoming sunrise/sunset countdown and day-arc progress from
 * the location's local current timestamp and daily sunrise/sunset ISO times.
 */
fun computeWearSolarInfo(
    currentTimeIso: String,
    today: WearWeatherDay?,
    tomorrow: WearWeatherDay?,
): WearSolarInfo? {
    if (today == null || today.sunriseIso.isBlank() || today.sunsetIso.isBlank()) return null
    val now = parseLocalDateTimeOrNull(currentTimeIso) ?: return null
    val sunrise = parseLocalDateTimeOrNull(today.sunriseIso) ?: return null
    val sunset = parseLocalDateTimeOrNull(today.sunsetIso) ?: return null

    val nowMin = minutesOfDay(now)
    val riseMin = minutesOfDay(sunrise)
    val setMin = minutesOfDay(sunset)
    if (setMin <= riseMin) return null

    val dayMinutes = (setMin - riseMin).coerceIn(60, 1380)
    val nightMinutes = 1440 - dayMinutes

    return when {
        nowMin < riseMin ->
            WearSolarInfo(
                isSunset = false,
                eventTimeIso = today.sunriseIso,
                minutesUntilEvent = riseMin - nowMin,
                dayMinutes = dayMinutes,
                nightMinutes = nightMinutes,
                dayProgress = 0f,
            )
        nowMin < setMin ->
            WearSolarInfo(
                isSunset = true,
                eventTimeIso = today.sunsetIso,
                minutesUntilEvent = setMin - nowMin,
                dayMinutes = dayMinutes,
                nightMinutes = nightMinutes,
                dayProgress = ((nowMin - riseMin).toFloat() / dayMinutes.toFloat()).coerceIn(0.02f, 0.98f),
            )
        else -> {
            val nextRiseIso = tomorrow?.sunriseIso?.takeIf { it.isNotBlank() } ?: today.sunriseIso
            val nextRiseMin =
                parseLocalDateTimeOrNull(nextRiseIso)?.let(::minutesOfDay) ?: riseMin
            WearSolarInfo(
                isSunset = false,
                eventTimeIso = nextRiseIso,
                minutesUntilEvent = (1440 - nowMin) + nextRiseMin,
                dayMinutes = dayMinutes,
                nightMinutes = nightMinutes,
                dayProgress = 0f,
            )
        }
    }
}

private fun parseLocalDateTimeOrNull(iso: String): LocalDateTime? {
    if (iso.length < 16) return null
    return runCatching { LocalDateTime.parse(iso.take(16)) }.getOrNull()
}

private fun minutesOfDay(ldt: LocalDateTime): Int = ldt.hour * 60 + ldt.minute

/** US AQI category bucket 0..5 matching Good -> Hazardous. */
fun wearAqiCategoryIndex(usAqi: Int): Int =
    when {
        usAqi <= 50 -> 0
        usAqi <= 100 -> 1
        usAqi <= 150 -> 2
        usAqi <= 200 -> 3
        usAqi <= 300 -> 4
        else -> 5
    }

/** UV index severity bucket 0..4 matching Low -> Extreme. */
fun wearUvCategoryIndex(uv: Double): Int {
    val v = uv.roundToInt()
    return when {
        v < 3 -> 0
        v < 6 -> 1
        v < 8 -> 2
        v < 11 -> 3
        else -> 4
    }
}

/** Pollen concentration (grains/m^3) bucket 0..4 matching PollenBlock. */
fun wearPollenLevel(grainsPerM3: Double): Int =
    when {
        !grainsPerM3.isFinite() || grainsPerM3 <= 0.0 -> 0
        grainsPerM3 < 10.0 -> 1
        grainsPerM3 < 50.0 -> 2
        grainsPerM3 < 200.0 -> 3
        else -> 4
    }
