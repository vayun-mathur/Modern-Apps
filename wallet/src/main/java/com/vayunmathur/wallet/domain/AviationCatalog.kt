package com.vayunmathur.wallet.domain

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One bundled offline airport entry from `airports.tsv`. */
data class AirportInfo(
    val iata: String,
    val name: String,
    val city: String,
    val countryCode: String,
    val lat: Double,
    val lon: Double,
) {
    /** Compact city and country display, e.g. `"San Francisco, US"`. */
    fun cityCountry(): String = listOf(city, countryCode).filter { it.isNotBlank() }.joinToString(", ")

    /** Approximate solar UTC offset label from longitude, e.g. `"UTC-8"`, `"UTC+4"`. */
    fun approxUtcOffset(): String {
        val hours = (lon / 15.0).roundToInt().coerceIn(-12, 14)
        return when {
            hours > 0 -> "UTC+$hours"
            hours < 0 -> "UTC$hours"
            else -> "UTC"
        }
    }
}

/** One bundled offline airline entry from `airlines.tsv`. */
data class AirlineInfo(
    val iata: String,
    val name: String,
)

/** One bundled offline aircraft entry from `aircraft.tsv`. */
data class AircraftInfo(
    val code: String,
    val name: String,
)

/** Pure offline lookup catalog for IATA airports, airlines, and aircraft codes. */
class AviationCatalog(
    private val airports: Map<String, AirportInfo> = emptyMap(),
    private val airlines: Map<String, AirlineInfo> = emptyMap(),
    private val aircraft: Map<String, AircraftInfo> = emptyMap(),
) {
    fun airport(iata: String): AirportInfo? = airports[iata.trim().uppercase(Locale.US)]

    fun airline(iata: String): AirlineInfo? = airlines[iata.trim().uppercase(Locale.US)]

    fun aircraft(code: String): AircraftInfo? = aircraft[code.trim().uppercase(Locale.US)]

    /** Great-circle distance in statute miles between [originIata] and [destinationIata], or null. */
    fun distanceMiles(
        originIata: String,
        destinationIata: String,
    ): Int? {
        val orig = airport(originIata) ?: return null
        val dest = airport(destinationIata) ?: return null
        val km = haversineKm(orig.lat, orig.lon, dest.lat, dest.lon)
        return (km * MILES_PER_KM).roundToInt()
    }

    /** TSV parsing and distance helpers. */
    companion object {
        private const val EARTH_RADIUS_KM = 6_371.0
        private const val MILES_PER_KM = 0.621371
        private const val AIRPORT_MIN_COLS = 6
        private const val PAIR_MIN_COLS = 2

        val EMPTY = AviationCatalog()

        /** Parses `airports.tsv` (`iata\tname\tcity\tcountryCode\tlat\tlon`). */
        fun parseAirportsTsv(text: String): Map<String, AirportInfo> {
            val out = HashMap<String, AirportInfo>(4096)
            text.lineSequence().drop(1).forEach { line ->
                if (line.isBlank()) return@forEach
                val cols = line.split('\t')
                if (cols.size < AIRPORT_MIN_COLS) return@forEach
                val iata = cols[0].trim().uppercase(Locale.US)
                val lat = cols[4].trim().toDoubleOrNull() ?: return@forEach
                val lon = cols[5].trim().toDoubleOrNull() ?: return@forEach
                if (iata.length == 3) {
                    out[iata] =
                        AirportInfo(
                            iata = iata,
                            name = cols[1].trim(),
                            city = cols[2].trim(),
                            countryCode = cols[3].trim(),
                            lat = lat,
                            lon = lon,
                        )
                }
            }
            return out
        }

        /** Parses `airlines.tsv` (`iata\tname`). */
        fun parseAirlinesTsv(text: String): Map<String, AirlineInfo> {
            val out = HashMap<String, AirlineInfo>(1024)
            text.lineSequence().drop(1).forEach { line ->
                if (line.isBlank()) return@forEach
                val cols = line.split('\t')
                if (cols.size < PAIR_MIN_COLS) return@forEach
                val iata = cols[0].trim().uppercase(Locale.US)
                val name = cols[1].trim()
                if (iata.isNotEmpty() && name.isNotEmpty()) {
                    out[iata] = AirlineInfo(iata, name)
                }
            }
            return out
        }

        /** Parses `aircraft.tsv` (`iata\tname`). */
        fun parseAircraftTsv(text: String): Map<String, AircraftInfo> {
            val out = HashMap<String, AircraftInfo>(256)
            text.lineSequence().drop(1).forEach { line ->
                if (line.isBlank()) return@forEach
                val cols = line.split('\t')
                if (cols.size < PAIR_MIN_COLS) return@forEach
                val code = cols[0].trim().uppercase(Locale.US)
                val name = cols[1].trim()
                if (code.isNotEmpty() && name.isNotEmpty()) {
                    out[code] = AircraftInfo(code, name)
                }
            }
            return out
        }

        /** Great-circle distance in kilometres between two WGS-84 coordinates. */
        fun haversineKm(
            lat1: Double,
            lon1: Double,
            lat2: Double,
            lon2: Double,
        ): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a =
                sin(dLat / 2) * sin(dLat / 2) +
                    cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                    sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt((1 - a).coerceAtLeast(0.0)))
            return EARTH_RADIUS_KM * c
        }
    }
}
