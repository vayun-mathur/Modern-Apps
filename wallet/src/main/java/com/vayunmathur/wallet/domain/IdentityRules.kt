package com.vayunmathur.wallet.domain

import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.Locale

/** Validation result for a vehicle VIN / chassis number input. */
enum class VinValidation {
    /** Blank input (optional). */
    EMPTY,

    /** Valid 17-character ISO 3779 VIN (uppercase alphanumeric, no I/O/Q). */
    VALID_ISO_17,

    /** Exactly 17 characters, but contains characters illegal in ISO 3779 VINs (I, O, Q, or symbols). */
    INVALID_ISO_17_CHARS,

    /** Non-17-character regional chassis or frame number (allowed without hard-blocking). */
    NON_STANDARD_CHASSIS,
}

/** Pure query projection over an identity document for search, category filtering, and sorting. */
data class IdentityQueryItem<T>(
    val value: T,
    val type: IdentityDocumentType,
    val isPinned: Boolean,
    val expiryDate: String,
    val searchableText: String,
)

/** Non-throwing JSON codec for strictly typed [IdentityFields]. */
object IdentityCodec {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "docKind"
        }

    /** Serializes [fields] to typed JSON. */
    fun encode(fields: IdentityFields): String = json.encodeToString(IdentityFields.serializer(), fields)

    /** Decodes [raw] into typed [IdentityFields], or null when corrupt or blank. */
    fun decode(raw: String): IdentityFields? {
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString(IdentityFields.serializer(), raw) }.getOrNull()
    }

    /** Returns an empty typed [IdentityFields] instance for [type]. */
    fun defaultFields(type: IdentityDocumentType): IdentityFields =
        when (type) {
            IdentityDocumentType.PASSPORT -> IdentityFields.Passport()
            IdentityDocumentType.DRIVERS_LICENSE -> IdentityFields.DriversLicense()
            IdentityDocumentType.NATIONAL_ID -> IdentityFields.NationalId()
            IdentityDocumentType.VISA_RESIDENCE -> IdentityFields.VisaResidence()
            IdentityDocumentType.TRUSTED_TRAVELER -> IdentityFields.TrustedTraveler()
            IdentityDocumentType.TAX_SOCIAL_ID -> IdentityFields.TaxSocialId()
            IdentityDocumentType.HEALTH_INSURANCE -> IdentityFields.HealthInsurance()
            IdentityDocumentType.VEHICLE_INSURANCE_REG -> IdentityFields.VehicleInsuranceReg()
            IdentityDocumentType.ORG_ID -> IdentityFields.OrgId()
        }
}

/** Pure international validation, masking, travel-validity, and summary helpers for Identity documents. */
object IdentityRules {
    private val ISO_VIN_REGEX = Regex("""^[A-HJ-NPR-Z0-9]{17}$""")
    private val VEHICLE_YEAR_REGEX = Regex("""^\d{4}$""")
    private const val ISO_VIN_LENGTH = 17
    private const val MIN_VEHICLE_YEAR = 1900
    private const val MAX_VEHICLE_YEAR = 2100
    private const val PASSPORT_VALIDITY_MONTHS = 6L
    private const val VISIBLE_SUFFIX_CHARS = 4

    /**
     * Internationally neutral masking for sensitive ID numbers (passports, tax IDs,
     * licenses, traveler numbers, gift card PINs). Shows at most the last 4 non-space
     * characters (`••••1234`), never assuming any country-specific dash format.
     */
    fun maskSensitiveNumber(raw: String): String {
        val compact = raw.trim()
        if (compact.isEmpty()) return ""
        val alnum = compact.filterNot { it.isWhitespace() }
        if (alnum.length <= VISIBLE_SUFFIX_CHARS) return "•".repeat(alnum.length)
        return "••••${alnum.takeLast(VISIBLE_SUFFIX_CHARS)}"
    }

    /** Normalizes a passport number to uppercase alphanumeric without whitespace. */
    fun normalizePassportNumber(raw: String): String =
        raw.trim().uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' }

    /**
     * Validates a VIN / chassis number internationally:
     * - Blank -> [VinValidation.EMPTY]
     * - Length 17 -> strict ISO-3779 check (no I, O, Q or non-alphanumeric)
     * - Any other length -> [VinValidation.NON_STANDARD_CHASSIS] (non-ISO regional chassis allowed)
     */
    fun validateVin(raw: String): VinValidation {
        val clean = raw.trim().uppercase(Locale.US)
        if (clean.isEmpty()) return VinValidation.EMPTY
        if (clean.length != ISO_VIN_LENGTH) return VinValidation.NON_STANDARD_CHASSIS
        return if (ISO_VIN_REGEX.matches(clean)) VinValidation.VALID_ISO_17 else VinValidation.INVALID_ISO_17_CHARS
    }

    /** True when [raw] is blank or a 4-digit year in `1900..2100`. */
    fun isValidVehicleYear(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isEmpty()) return true
        if (!VEHICLE_YEAR_REGEX.matches(clean)) return false
        val year = clean.toIntOrNull() ?: return false
        return year in MIN_VEHICLE_YEAR..MAX_VEHICLE_YEAR
    }

    /** True when [expiryIso] (`YYYY-MM-DD`) is strictly before [today]. */
    fun isExpiredOnDate(
        expiryIso: String,
        today: LocalDate,
    ): Boolean {
        val date = parseLocalDateOrNull(expiryIso) ?: return false
        return date.isBefore(today)
    }

    /**
     * True when a passport expires on or after [today] and within 6 calendar months
     * (many countries deny entry when passport validity is under 6 months).
     */
    fun isPassportExpiringWithinSixMonths(
        expiryIso: String,
        today: LocalDate,
    ): Boolean {
        val date = parseLocalDateOrNull(expiryIso) ?: return false
        return !date.isBefore(today) && !date.isAfter(today.plusMonths(PASSPORT_VALIDITY_MONTHS))
    }

    /** Parses an ISO `YYYY-MM-DD` date safely without throwing. */
    fun parseLocalDateOrNull(iso: String): LocalDate? {
        val trimmed = iso.trim().take(10)
        if (trimmed.length != 10) return null
        return runCatching { LocalDate.parse(trimmed) }.getOrNull()
    }

    /** Extracts the expiry date (`YYYY-MM-DD`) from any typed [IdentityFields], or empty string. */
    fun expiryDateOf(fields: IdentityFields): String =
        when (fields) {
            is IdentityFields.Passport -> fields.expiryDate
            is IdentityFields.DriversLicense -> fields.expiryDate
            is IdentityFields.NationalId -> fields.expiryDate
            is IdentityFields.VisaResidence -> fields.expiryDate
            is IdentityFields.TrustedTraveler -> fields.expiryDate
            is IdentityFields.TaxSocialId -> ""
            is IdentityFields.HealthInsurance -> fields.expiryDate
            is IdentityFields.VehicleInsuranceReg -> fields.expiryDate
            is IdentityFields.OrgId -> fields.expiryDate
        }

    /** Extracts the primary sensitive number from [fields] for masked preview on list cards. */
    fun primaryMaskedNumber(fields: IdentityFields): String {
        val raw =
            when (fields) {
                is IdentityFields.Passport -> fields.passportNumber
                is IdentityFields.DriversLicense -> fields.licenseNumber
                is IdentityFields.NationalId -> fields.idNumber
                is IdentityFields.VisaResidence -> fields.documentNumber
                is IdentityFields.TrustedTraveler -> fields.travelerNumber
                is IdentityFields.TaxSocialId -> fields.idNumber
                is IdentityFields.HealthInsurance -> fields.memberId
                is IdentityFields.VehicleInsuranceReg -> fields.policyOrRegNumber.ifBlank { fields.licensePlate }
                is IdentityFields.OrgId -> fields.idNumber
            }
        return maskSensitiveNumber(raw)
    }

    /** Computes a clean display title from typed [fields] (never exposing raw secret numbers). */
    fun summaryTitle(fields: IdentityFields): String =
        when (fields) {
            is IdentityFields.Passport -> fields.fullName
            is IdentityFields.DriversLicense -> fields.fullName
            is IdentityFields.NationalId -> fields.fullName
            is IdentityFields.VisaResidence -> fields.fullName
            is IdentityFields.TrustedTraveler -> fields.fullName
            is IdentityFields.TaxSocialId -> fields.fullName
            is IdentityFields.HealthInsurance -> fields.insurerName.ifBlank { fields.policyholderName }
            is IdentityFields.VehicleInsuranceReg ->
                fields.vehicleMakeModel.ifBlank { fields.insurerOrAgency }.ifBlank { fields.licensePlate }
            is IdentityFields.OrgId -> fields.organizationName.ifBlank { fields.fullName }
        }.trim()

    /** Computes a concise subtitle (country, region, insurer, or role) from typed [fields]. */
    fun summarySubtitle(fields: IdentityFields): String =
        when (fields) {
            is IdentityFields.Passport -> IsoCountries.displayName(fields.issuingCountryCode)
            is IdentityFields.DriversLicense ->
                listOf(fields.regionOrState, IsoCountries.displayName(fields.issuingCountryCode))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            is IdentityFields.NationalId -> IsoCountries.displayName(fields.issuingCountryCode)
            is IdentityFields.VisaResidence -> IsoCountries.displayName(fields.issuingCountryCode)
            is IdentityFields.TrustedTraveler -> IsoCountries.displayName(fields.issuingCountryCode)
            is IdentityFields.TaxSocialId -> IsoCountries.displayName(fields.countryCode)
            is IdentityFields.HealthInsurance ->
                listOf(fields.planName, fields.policyholderName)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            is IdentityFields.VehicleInsuranceReg ->
                listOf(fields.vehicleYear, fields.licensePlate, fields.insurerOrAgency)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            is IdentityFields.OrgId ->
                listOf(fields.fullName, fields.departmentOrRole)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
        }.trim()

    /** Builds searchable text across non-sensitive metadata for filtering in the unlocked Identity tab. */
    fun searchableText(
        fields: IdentityFields,
        notes: String,
    ): String =
        listOf(
            fields.documentType.name,
            summaryTitle(fields),
            summarySubtitle(fields),
            notes,
        ).filter { it.isNotBlank() }.joinToString(" ")

    /** Filters and orders identity documents: category chip, query tokens, pinned first, then non-expired. */
    fun <T> filterAndOrder(
        items: List<IdentityQueryItem<T>>,
        query: String,
        category: IdentityCategory,
        today: LocalDate,
    ): List<T> {
        val tokens =
            query
                .trim()
                .lowercase(Locale.US)
                .split(Regex("""\s+"""))
                .filter { it.isNotEmpty() }
        return items
            .filter { item ->
                val categoryMatches = category == IdentityCategory.ALL || item.type.category == category
                val queryMatches =
                    tokens.isEmpty() ||
                        tokens.all { token -> item.searchableText.lowercase(Locale.US).contains(token) }
                categoryMatches && queryMatches
            }.sortedWith(
                compareBy(
                    { if (it.isPinned) 0 else 1 },
                    { if (isExpiredOnDate(it.expiryDate, today)) 1 else 0 },
                    { it.type.ordinal },
                ),
            ).map { it.value }
    }
}
