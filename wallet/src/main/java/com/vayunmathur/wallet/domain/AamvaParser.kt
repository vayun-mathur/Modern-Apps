package com.vayunmathur.wallet.domain

import java.time.LocalDate
import java.util.Locale

/** Parsed fields extracted from an ANSI AAMVA D20 PDF417 driver's license barcode. */
data class AamvaParsedLicense(
    val fullName: String,
    val licenseNumber: String,
    val dateOfBirth: String,
    val expiryDate: String,
    val issueDate: String,
    val sex: PersonSex,
    val address: String,
    val regionOrState: String,
    val issuingCountryCode: String,
    val licenseClass: DriversLicenseClass,
    val endorsements: String,
    val restrictions: String,
    val aamvaVersion: Int,
) {
    /** Converts this parsed AAMVA barcode into strictly typed [IdentityFields.DriversLicense]. */
    fun toDriversLicenseFields(): IdentityFields.DriversLicense =
        IdentityFields.DriversLicense(
            fullName = fullName,
            issuingCountryCode = issuingCountryCode,
            regionOrState = regionOrState,
            licenseNumber = licenseNumber,
            dateOfBirth = dateOfBirth,
            sex = sex,
            address = address,
            licenseClass = licenseClass,
            endorsements = endorsements,
            restrictions = restrictions,
            issueDate = issueDate,
            expiryDate = expiryDate,
        )
}

/**
 * Pure-Kotlin parser for ANSI AAMVA D20 PDF417 driver's license & ID barcodes
 * (versions 01–10, including v08, v09, and v10).
 *
 * Treated strictly as an optional scan-to-autofill convenience for compatible
 * licenses; manual and international license entry never depends on AAMVA.
 */
object AamvaParser {
    private const val HEADER_PREFIX = "@"
    private val VERSION_REGEX = Regex("""(?:ANSI |AAMVA)\d{6}(\d{2})""")
    private val HEADER_SUBFILE_REGEX = Regex("""(?:ANSI |AAMVA).*?(?:DL|ID)(D[A-Z]{2}.*)$""")
    private val SUBFILE_DESIGNATOR_REGEX = Regex("""^(?:DL|ID|ZN)([A-Z]{3}.*)$""")
    private val EIGHT_DIGITS_REGEX = Regex("""^\d{8}$""")

    /** Fast check for whether [raw] starts with an AAMVA ANSI PDF417 header. */
    fun looksLikeAamva(raw: String): Boolean {
        if (raw.length < 20) return false
        return raw.startsWith(HEADER_PREFIX) && (raw.contains("ANSI ") || raw.contains("AAMVA"))
    }

    /**
     * Parses [raw] as an ANSI AAMVA D20 PDF417 barcode, returning null for non-AAMVA
     * payloads (such as URLs, loyalty codes, or IATA BCBP boarding passes).
     */
    fun parse(raw: String): AamvaParsedLicense? {
        if (!looksLikeAamva(raw)) return null
        val version =
            VERSION_REGEX
                .find(raw)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull() ?: 0
        val fields = extractElements(raw)
        val licenseNumber = fields["DAQ"].orEmpty().trim()
        val fullName = buildFullName(fields)
        if (licenseNumber.isEmpty() && fullName.isEmpty()) return null

        val countryCode = normalizeCountry(fields["DCG"].orEmpty())
        val address = buildAddress(fields)
        return AamvaParsedLicense(
            fullName = fullName,
            licenseNumber = licenseNumber,
            dateOfBirth = parseAamvaDate(fields["DBB"].orEmpty(), countryCode),
            expiryDate = parseAamvaDate(fields["DBA"].orEmpty(), countryCode),
            issueDate = parseAamvaDate(fields["DBD"].orEmpty(), countryCode),
            sex = parseSex(fields["DBC"].orEmpty()),
            address = address,
            regionOrState = fields["DAJ"].orEmpty().trim().uppercase(Locale.US),
            issuingCountryCode = countryCode,
            licenseClass = mapLicenseClass(fields["DCA"].orEmpty()),
            endorsements = cleanOptionalCode(fields["DCD"].orEmpty()),
            restrictions = cleanOptionalCode(fields["DCB"].orEmpty()),
            aamvaVersion = version,
        )
    }

    private fun extractElements(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val lines = raw.split('\n', '\r', '\u001E')
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.length < 4) continue
            val candidate = stripLeadingSubfileDesignator(trimmed)
            if (candidate.length >= 3 && candidate.substring(0, 3).all { it in 'A'..'Z' }) {
                val code = candidate.substring(0, 3)
                val value = candidate.substring(3).trim()
                if (code !in result && value.isNotEmpty()) {
                    result[code] = value
                }
            }
        }
        return result
    }

    private fun stripLeadingSubfileDesignator(line: String): String {
        HEADER_SUBFILE_REGEX
            .find(line)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { return it }
        val match = SUBFILE_DESIGNATOR_REGEX.matchEntire(line)
        return match?.groupValues?.getOrNull(1) ?: line
    }

    private fun buildFullName(fields: Map<String, String>): String {
        val given = fields["DAC"].orEmpty().ifBlank { fields["DCT"].orEmpty() }.trim()
        val middle = cleanOptionalCode(fields["DAD"].orEmpty())
        val family = fields["DCS"].orEmpty().trim()
        val structured =
            listOf(given, middle, family)
                .filter { it.isNotBlank() }
                .joinToString(" ")
        if (structured.isNotEmpty()) return formatTitleCase(structured)
        val legacyFull = fields["DAA"].orEmpty().trim()
        if (legacyFull.isEmpty()) return ""
        val parts = legacyFull.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val reordered =
            if (parts.size >= 2) {
                (parts.drop(1) + parts.first()).joinToString(" ")
            } else {
                legacyFull
            }
        return formatTitleCase(reordered)
    }

    private fun buildAddress(fields: Map<String, String>): String {
        val street = fields["DAG"].orEmpty().trim()
        val city = fields["DAI"].orEmpty().trim()
        val state = fields["DAJ"].orEmpty().trim().uppercase(Locale.US)
        val postal = formatPostal(fields["DAK"].orEmpty())
        val cityStatePostal =
            listOf(city, listOf(state, postal).filter { it.isNotBlank() }.joinToString(" "))
                .filter { it.isNotBlank() }
                .joinToString(", ")
        return listOf(street, cityStatePostal).filter { it.isNotBlank() }.joinToString(", ")
    }

    private fun formatPostal(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length == 9 && trimmed.endsWith("0000") && trimmed.all { it.isDigit() }) {
            return trimmed.take(5)
        }
        return trimmed
    }

    private fun parseAamvaDate(
        raw: String,
        countryCode: String,
    ): String {
        val digits = raw.filter { it.isDigit() }
        if (!EIGHT_DIGITS_REGEX.matches(digits)) return ""
        val firstFour = digits.take(4).toIntOrNull() ?: 0
        val isoFirst = countryCode == "CA" || firstFour in 1900..2100
        val parsed =
            if (isoFirst) {
                parseYmd(digits.substring(0, 4), digits.substring(4, 6), digits.substring(6, 8))
            } else {
                parseYmd(digits.substring(4, 8), digits.substring(0, 2), digits.substring(2, 4))
            }
        return parsed?.toString().orEmpty()
    }

    private fun parseYmd(
        yearStr: String,
        monthStr: String,
        dayStr: String,
    ): LocalDate? {
        val y = yearStr.toIntOrNull() ?: return null
        val m = monthStr.toIntOrNull() ?: return null
        val d = dayStr.toIntOrNull() ?: return null
        return runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }

    private fun parseSex(raw: String): PersonSex =
        when (raw.trim().uppercase(Locale.US)) {
            "1", "M" -> PersonSex.M
            "2", "F" -> PersonSex.F
            "9", "X" -> PersonSex.X
            else -> PersonSex.UNSPECIFIED
        }

    private fun normalizeCountry(raw: String): String =
        when (raw.trim().uppercase(Locale.US)) {
            "USA", "US" -> "US"
            "CAN", "CA" -> "CA"
            "MEX", "MX" -> "MX"
            else ->
                raw
                    .trim()
                    .uppercase(Locale.US)
                    .takeIf { IsoCountries.byCode(it) != null }
                    .orEmpty()
        }

    private val EXACT_CLASS_MAP =
        mapOf(
            "A" to DriversLicenseClass.CLASS_A,
            "CLASS A" to DriversLicenseClass.CLASS_A,
            "B" to DriversLicenseClass.CLASS_B,
            "CLASS B" to DriversLicenseClass.CLASS_B,
            "C" to DriversLicenseClass.CLASS_C,
            "CLASS C" to DriversLicenseClass.CLASS_C,
            "D" to DriversLicenseClass.CLASS_D,
            "CLASS D" to DriversLicenseClass.CLASS_D,
        )

    private fun mapLicenseClass(raw: String): DriversLicenseClass {
        val code = raw.trim().uppercase(Locale.US)
        if (code.isEmpty()) return DriversLicenseClass.B_CAR
        EXACT_CLASS_MAP[code]?.let { return it }
        return when {
            code.startsWith("M") -> DriversLicenseClass.A_MOTORCYCLE
            code.contains("CDL") || code.contains("COMM") -> DriversLicenseClass.COMMERCIAL
            else -> DriversLicenseClass.OTHER
        }
    }

    private fun cleanOptionalCode(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.equals("NONE", ignoreCase = true) || trimmed == "NONE ") "" else trimmed
    }

    private fun formatTitleCase(text: String): String =
        text
            .trim()
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.lowercase(Locale.US).replaceFirstChar { ch -> ch.titlecase(Locale.US) }
            }
}
