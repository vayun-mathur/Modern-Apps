package com.vayunmathur.weather.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/** Temperature display unit. The sync protocol always carries Celsius. */
enum class WearTemperatureUnit { Celsius, Fahrenheit }

/** Wind-speed display unit. The sync protocol always carries km/h. */
enum class WearWindUnit { KmH, Mph }

fun wearConditionLabel(code: Int): String =
    when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 65, 66, 67, 80, 81, 82 -> "Rain"
        71, 73, 75, 77, 85, 86 -> "Snow"
        95, 96, 99 -> "Thunderstorm"
        else -> "Cloudy"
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
    val shortWeekday =
        DateFormatSymbols.getInstance(locale).shortWeekdays
            .getOrNull(calDay)
            ?.takeIf { it.isNotBlank() } ?: return datePart
    return "$shortWeekday ${date.day}"
}
