package com.vayunmathur.wallet.domain

import java.time.LocalDate
import java.time.Year
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/** One flight leg parsed from an IATA Resolution 792 BCBP M1 barcode. */
data class BcbpLeg(
    val pnr: String,
    val originIata: String,
    val destinationIata: String,
    val operatingCarrier: String,
    val flightNumber: String,
    val julianDay: Int?,
    val flightDate: LocalDate?,
    val compartmentCode: String,
    val cabinClass: String,
    val seatNumber: String,
    val checkInSequence: String,
    val marketingCarrier: String = "",
    val frequentFlyerAirline: String = "",
    val frequentFlyerNumber: String = "",
    val eTicketNumber: String = "",
    val baggageAllowance: String = "",
    val fastTrack: Boolean = false,
) {
    /** Formatted flight code, e.g. `"UA 402"`. */
    val fullFlightCode: String
        get() = listOf(operatingCarrier, flightNumber).filter { it.isNotBlank() }.joinToString(" ")
}

/** Parsed IATA Resolution 792 BCBP M1 boarding pass (one or more legs). */
data class BcbpBoardingPass(
    val raw: String,
    val passengerNameRaw: String,
    val passengerDisplayName: String,
    val electronicTicket: Boolean,
    val legs: List<BcbpLeg>,
) {
    val primaryLeg: BcbpLeg get() = legs.first()
}

private const val HALF_YEAR_DAYS = 180
private val NAME_TITLES = setOf("MR", "MRS", "MS", "MISS", "DR", "PROF", "MSTR")

/**
 * Resolves a 1..366 Julian day-of-year to a calendar [LocalDate] around [referenceDate],
 * handling Dec/Jan year boundaries and honoring conditional issue date when present.
 */
internal fun resolveBcbpJulianDate(
    julianDay: Int,
    referenceDate: LocalDate,
    issueYearLastDigit: Int? = null,
    issueJulianDay: Int? = null,
): LocalDate? {
    if (julianDay !in 1..366) return null
    if (issueYearLastDigit != null && issueYearLastDigit in 0..9) {
        val baseYear = (-5..5).map { referenceDate.year + it }.first { Math.floorMod(it, 10) == issueYearLastDigit }
        val flightYear =
            if (issueJulianDay != null && julianDay < issueJulianDay - HALF_YEAR_DAYS) baseYear + 1 else baseYear
        return safeDayOfYear(flightYear, julianDay)
    }
    val candidates =
        listOf(referenceDate.year - 1, referenceDate.year, referenceDate.year + 1)
            .mapNotNull { safeDayOfYear(it, julianDay) }
    return candidates.minByOrNull { candidate ->
        val delta = ChronoUnit.DAYS.between(referenceDate, candidate)
        abs(delta) * 2 + if (delta < 0) 1 else 0
    }
}

private fun safeDayOfYear(
    year: Int,
    julianDay: Int,
): LocalDate? {
    val maxDay = if (Year.isLeap(year.toLong())) 366 else 365
    if (julianDay > maxDay) return null
    return LocalDate.ofYearDay(year, julianDay)
}

/** Converts `"SMITH/JANE MS"` to `"Jane Smith"`. */
internal fun formatBcbpPassengerName(raw: String): String {
    val cleaned = raw.trim().replace(Regex("""\s+"""), " ")
    val slash = cleaned.indexOf('/')
    if (slash < 0) return titleCaseWords(cleaned)
    val last = cleaned.substring(0, slash).trim()
    val firstParts =
        cleaned
            .substring(slash + 1)
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() }
    val trimmedFirst =
        if (firstParts.size > 1 && firstParts.last().uppercase(Locale.US) in NAME_TITLES) {
            firstParts.dropLast(1).joinToString(" ")
        } else {
            firstParts.joinToString(" ")
        }
    return listOf(trimmedFirst, last)
        .filter { it.isNotBlank() }
        .joinToString(" ") { titleCaseWords(it) }
}

private fun titleCaseWords(text: String): String =
    text.split(' ', '-').joinToString(" ") { word ->
        if (word.isEmpty()) "" else word.lowercase(Locale.US).replaceFirstChar { it.uppercaseChar() }
    }

/** Maps a 1-letter IATA compartment code to a human-readable cabin name. */
internal fun bcbpCabinName(code: String): String =
    when (code.uppercase(Locale.US)) {
        "F", "A", "P", "R" -> "First"
        "C", "J", "D", "I", "Z" -> "Business"
        "W", "E" -> "Premium Economy"
        "Y", "B", "H", "K", "L", "M", "N", "O", "Q", "S", "T", "U", "V", "X", "G" -> "Economy"
        else -> ""
    }
