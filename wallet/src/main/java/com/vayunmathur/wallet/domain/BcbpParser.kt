package com.vayunmathur.wallet.domain

import java.time.LocalDate
import java.util.Locale

private data class UniqueConditional(
    val issueYearLastDigit: Int? = null,
    val issueJulianDay: Int? = null,
)

private data class RepeatedConditional(
    val eTicketNumber: String = "",
    val marketingCarrier: String = "",
    val frequentFlyerAirline: String = "",
    val frequentFlyerNumber: String = "",
    val baggageAllowance: String = "",
    val fastTrack: Boolean = false,
)

/**
 * Pure IATA Resolution 792 Bar Coded Boarding Pass (BCBP) M1 parser.
 *
 * Supports single-leg and multi-leg (`M1`..`M9`) strings from Aztec, PDF417,
 * and QR boarding passes, including optional unique/repeated conditional blocks
 * while preserving the exact raw string byte-for-byte.
 */
object BcbpParser {
    private const val HEADER_LEN = 23
    private const val MANDATORY_LEG_LEN = 37
    private const val MIN_BCBP_LEN = HEADER_LEN + MANDATORY_LEG_LEN
    private const val MAX_LEGS = 9

    private val IATA_CODE_REGEX = Regex("""^[A-Z]{3}$""")
    private val CARRIER_REGEX = Regex("""^[A-Z0-9]{2,3}$""")

    /** Fast check for whether [raw] starts like an IATA BCBP M1..M9 string. */
    fun looksLikeBcbp(raw: String): Boolean {
        val text = raw.trimEnd('\r', '\n')
        if (text.length < MIN_BCBP_LEN || text[0] != 'M') return false
        val legCount = text[1] - '0'
        if (legCount !in 1..MAX_LEGS) return false
        val origin = text.substring(30, 33).uppercase(Locale.US)
        val dest = text.substring(33, 36).uppercase(Locale.US)
        return IATA_CODE_REGEX.matches(origin) && IATA_CODE_REGEX.matches(dest)
    }

    /** Parses [raw] as an IATA BCBP M1 boarding pass using [referenceDate] for Julian date resolution. */
    fun parse(
        raw: String,
        referenceDate: LocalDate,
    ): BcbpBoardingPass? {
        val preserved = raw.trimEnd('\r', '\n')
        val legCount = if (preserved.length >= MIN_BCBP_LEN && preserved[0] == 'M') preserved[1] - '0' else -1
        val rawName = if (legCount in 1..MAX_LEGS) preserved.substring(2, 22).trim() else ""
        if (rawName.isBlank()) return null

        val legs = parseLegs(preserved, legCount, referenceDate)
        if (legs.isEmpty()) return null
        return BcbpBoardingPass(
            raw = preserved,
            passengerNameRaw = rawName,
            passengerDisplayName = formatBcbpPassengerName(rawName),
            electronicTicket = preserved[22] == 'E',
            legs = legs,
        )
    }

    private fun parseLegs(
        preserved: String,
        legCount: Int,
        referenceDate: LocalDate,
    ): List<BcbpLeg> {
        val legs = mutableListOf<BcbpLeg>()
        var cursor = HEADER_LEN
        var uniqueCond = UniqueConditional()
        for (legIndex in 0 until legCount) {
            if (cursor + MANDATORY_LEG_LEN > preserved.length) break
            val parsedLeg =
                parseMandatoryAndConditionalLeg(preserved, cursor, legIndex, referenceDate, uniqueCond)
                    ?: break
            legs += parsedLeg.first
            if (legIndex == 0) uniqueCond = parsedLeg.second
            cursor = parsedLeg.third
        }
        return legs
    }

    /** Resolves a 1..366 Julian day-of-year to a calendar [LocalDate] around [referenceDate]. */
    fun resolveJulianFlightDate(
        julianDay: Int,
        referenceDate: LocalDate,
        issueYearLastDigit: Int? = null,
        issueJulianDay: Int? = null,
    ): LocalDate? = resolveBcbpJulianDate(julianDay, referenceDate, issueYearLastDigit, issueJulianDay)

    /** Converts `"SMITH/JANE MS"` to `"Jane Smith"`. */
    fun formatPassengerName(raw: String): String = formatBcbpPassengerName(raw)

    /** Maps a 1-letter IATA compartment code to a human-readable cabin name. */
    fun cabinName(code: String): String = bcbpCabinName(code)

    private fun parseMandatoryAndConditionalLeg(
        raw: String,
        cursor: Int,
        legIndex: Int,
        referenceDate: LocalDate,
        existingUnique: UniqueConditional,
    ): Triple<BcbpLeg, UniqueConditional, Int>? {
        val pnr = raw.substring(cursor, cursor + 7).trim().uppercase(Locale.US)
        val origin = raw.substring(cursor + 7, cursor + 10).trim().uppercase(Locale.US)
        val dest = raw.substring(cursor + 10, cursor + 13).trim().uppercase(Locale.US)
        if (!IATA_CODE_REGEX.matches(origin) || !IATA_CODE_REGEX.matches(dest)) return null

        val carrier = raw.substring(cursor + 13, cursor + 16).trim().uppercase(Locale.US)
        if (carrier.isNotEmpty() && !CARRIER_REGEX.matches(carrier)) return null

        val flightNum = normalizeLeadingZeros(raw.substring(cursor + 16, cursor + 21).trim().uppercase(Locale.US))
        val julianDay =
            raw
                .substring(cursor + 21, cursor + 24)
                .trim()
                .toIntOrNull()
                ?.takeIf { it in 1..366 }
        val compCode = raw.substring(cursor + 24, cursor + 25).trim().uppercase(Locale.US)
        val seat = normalizeSeat(raw.substring(cursor + 25, cursor + 29))
        val seq = normalizeLeadingZeros(raw.substring(cursor + 29, cursor + 34).trim())
        val varSize =
            raw
                .substring(cursor + 35, cursor + 37)
                .trim()
                .toIntOrNull(16)
                ?.coerceAtLeast(0) ?: 0

        val varStart = cursor + MANDATORY_LEG_LEN
        val varEnd = (varStart + varSize).coerceAtMost(raw.length)
        val varBlock = if (varStart < varEnd) raw.substring(varStart, varEnd) else ""

        val (uniqueCond, repeatedCond) =
            if (legIndex == 0) {
                parseFirstLegVariableBlock(varBlock)
            } else {
                existingUnique to parseRepeatedConditionalBlock(varBlock, 0)
            }

        val flightDate =
            julianDay?.let {
                resolveBcbpJulianDate(it, referenceDate, uniqueCond.issueYearLastDigit, uniqueCond.issueJulianDay)
            }

        val leg =
            BcbpLeg(
                pnr = pnr,
                originIata = origin,
                destinationIata = dest,
                operatingCarrier = carrier,
                flightNumber = flightNum,
                julianDay = julianDay,
                flightDate = flightDate,
                compartmentCode = compCode,
                cabinClass = bcbpCabinName(compCode),
                seatNumber = seat,
                checkInSequence = seq,
                marketingCarrier = repeatedCond.marketingCarrier,
                frequentFlyerAirline = repeatedCond.frequentFlyerAirline,
                frequentFlyerNumber = repeatedCond.frequentFlyerNumber,
                eTicketNumber = repeatedCond.eTicketNumber,
                baggageAllowance = repeatedCond.baggageAllowance,
                fastTrack = repeatedCond.fastTrack,
            )
        return Triple(leg, uniqueCond, varEnd)
    }

    private fun parseFirstLegVariableBlock(block: String): Pair<UniqueConditional, RepeatedConditional> {
        if (block.length < 4 || block[0] != '>') return UniqueConditional() to RepeatedConditional()
        val uniqueLen =
            block.substring(2, 4).trim().toIntOrNull(16)
                ?: return UniqueConditional() to RepeatedConditional()
        val uniqueEnd = (4 + uniqueLen).coerceAtMost(block.length)
        val uniqueCond = parseUniqueConditional(block.substring(4, uniqueEnd))
        val repeatedCond = parseRepeatedConditionalBlock(block, uniqueEnd)
        return uniqueCond to repeatedCond
    }

    private fun parseUniqueConditional(slice: String): UniqueConditional {
        if (slice.length < 7) return UniqueConditional()
        val issueDate = slice.substring(3, 7)
        val yearDigit = issueDate[0].digitToIntOrNull()
        val julian = issueDate.substring(1, 4).toIntOrNull()?.takeIf { it in 1..366 }
        return UniqueConditional(issueYearLastDigit = yearDigit, issueJulianDay = julian)
    }

    private fun parseRepeatedConditionalBlock(
        block: String,
        offset: Int,
    ): RepeatedConditional {
        if (offset + 2 > block.length) return RepeatedConditional()
        val repLen = block.substring(offset, offset + 2).trim().toIntOrNull(16) ?: return RepeatedConditional()
        if (repLen <= 0) return RepeatedConditional()
        val start = offset + 2
        val s = block.substring(start, (start + repLen).coerceAtMost(block.length))

        fun field(
            from: Int,
            len: Int,
        ): String = if (from < s.length) s.substring(from, (from + len).coerceAtMost(s.length)).trim() else ""

        val airlineNum = field(0, 3)
        val docSerial = field(3, 10)
        val eTicket = if (airlineNum.isNotEmpty() && docSerial.isNotEmpty()) "$airlineNum-$docSerial" else ""
        return RepeatedConditional(
            eTicketNumber = eTicket,
            marketingCarrier = field(15, 3).uppercase(Locale.US),
            frequentFlyerAirline = field(18, 3).uppercase(Locale.US),
            frequentFlyerNumber = field(21, 16),
            baggageAllowance = field(38, 3).uppercase(Locale.US),
            fastTrack = field(41, 1).equals("Y", ignoreCase = true),
        )
    }

    private fun normalizeLeadingZeros(text: String): String =
        if (text.isEmpty()) "" else text.trimStart('0').ifEmpty { "0" }

    private fun normalizeSeat(raw: String): String {
        val trimmed = raw.trim().uppercase(Locale.US)
        if (trimmed.isEmpty() || trimmed == "INF") return trimmed
        return trimmed.trimStart('0').ifEmpty { trimmed }
    }
}
