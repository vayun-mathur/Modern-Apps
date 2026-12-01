package com.vayunmathur.weather.wear.domain
import java.util.Locale
import kotlin.math.roundToInt

/** Temperature display unit. The sync protocol always carries Celsius. */
enum class WearTemperatureUnit { Celsius, Fahrenheit }

/** Wind-speed display unit. The sync protocol always carries km/h. */
enum class WearWindUnit { KmH, Mph }

fun wearConditionLabel(code:Int):String=when(code){0->"Clear";1->"Mostly clear";2->"Partly cloudy";3->"Cloudy";45,48->"Fog";51,53,55,56,57->"Drizzle";61,63,65,66,67,80,81,82->"Rain";71,73,75,77,85,86->"Snow";95,96,99->"Thunderstorm";else->"Cloudy"}

/** Formats a protocol Celsius value in [unit]; Fahrenheit converts, Celsius is the raw value. */
fun wearTemp(celsius:Double, unit:WearTemperatureUnit):String="${wearCelsiusTo(celsius, unit).roundToInt()}°"

fun wearCelsiusTo(celsius:Double, unit:WearTemperatureUnit):Double=when(unit){
 WearTemperatureUnit.Celsius->celsius
 WearTemperatureUnit.Fahrenheit->celsius*9.0/5.0+32.0
}

/** Formats a protocol km/h value in [unit], rounded like the phone (never truncated). */
fun wearWind(kmh:Double, unit:WearWindUnit):String=when(unit){
 WearWindUnit.KmH->"${kmh.roundToInt()} km/h"
 WearWindUnit.Mph->"${(kmh*0.621371).roundToInt()} mph"
}

/**
 * Imperial wind unit when the locale's measurement system is US/UK system
 * (Unicode `ms` extension), falling back to the predominantly-imperial
 * country codes when the extension is absent. Mirrors the phone's rule.
 */
fun wearWindUnitForLocale(locale:Locale):WearWindUnit{
 val extension=locale.getUnicodeLocaleType("ms")
 val imperial=if(extension!=null) extension=="ussystem"||extension=="uksystem" else locale.country in setOf("US","LR","MM")
 return if(imperial) WearWindUnit.Mph else WearWindUnit.KmH
}

fun wearHourLabel(iso:String):String=iso.substringAfter("T","").take(5).ifBlank{"--:--"}
fun wearDayLabel(iso:String):String=iso.take(10)
