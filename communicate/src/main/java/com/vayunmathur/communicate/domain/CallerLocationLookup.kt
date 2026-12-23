package com.vayunmathur.communicate.domain

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber
import com.google.i18n.phonenumbers.ShortNumberInfo
import java.util.Locale

/** Spam-triage number classification derived strictly offline from numbering-plan metadata. */
enum class CallerNumberType {
    TollFree,
    PremiumRate,
    Voip,
    Mobile,
    Landline,
    ShortCode,
}

/**
 * Offline caller details resolved from a phone number's country calling code,
 * area/prefix code, and numbering-plan type.
 */
data class CallerDetails(
    val countryIso: String?,
    val countryName: String?,
    val region: String?,
    val numberType: CallerNumberType?,
) {
    /**
     * Format a concise display line (e.g. `"San Francisco, CA · United States"`,
     * `"Toll-free · United States"`, `"Mobile · United Kingdom"`, `"Short code"`).
     * Android callers pass localized labels via [typeLabel]; pure JVM callers use English defaults.
     */
    fun formatSummary(typeLabel: (CallerNumberType) -> String = ::defaultCallerNumberTypeLabel): String? {
        if (numberType == CallerNumberType.ShortCode) {
            return typeLabel(CallerNumberType.ShortCode)
        }
        val parts = buildList {
            if (shouldShowType(numberType, region) && numberType != null) {
                add(typeLabel(numberType))
            }
            if (!region.isNullOrBlank()) {
                add(region)
            }
            if (!countryName.isNullOrBlank() && !countryName.equals(region, ignoreCase = true)) {
                add(countryName)
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

/** Default English labels for [CallerNumberType] (used by pure domain callers and tests). */
fun defaultCallerNumberTypeLabel(type: CallerNumberType): String = when (type) {
    CallerNumberType.TollFree -> "Toll-free"
    CallerNumberType.PremiumRate -> "Premium rate"
    CallerNumberType.Voip -> "VoIP"
    CallerNumberType.Mobile -> "Mobile"
    CallerNumberType.Landline -> "Landline"
    CallerNumberType.ShortCode -> "Short code"
}

/**
 * Pure offline lookup for unsaved caller geographic origin and number type.
 *
 * Uses the already-bundled `libphonenumber` metadata for E.164 / national parsing and
 * number-type classification, combined with in-tree NANP and international city/region
 * prefix tables so every lookup runs 100% offline on-device.
 */
object CallerLocationLookup {
    private const val MIN_SHORT_CODE_DIGITS = 3
    private const val MAX_SHORT_CODE_DIGITS = 6
    private const val MIN_NSN_DIGITS = 4
    private const val MIN_IDD_00_DIGITS = 7
    private const val MAX_E164_DIGITS = 15
    private const val MAX_DASHES = 4
    private const val NANP_CODE = 1
    private const val NANP_NSN_LENGTH = 10
    private const val NANP_NPA_LENGTH = 3
    private const val MIN_NANP_COUNTRY_DIGITS = 7

    private val NON_GEO_TYPES = setOf(
        CallerNumberType.TollFree,
        CallerNumberType.PremiumRate,
        CallerNumberType.Voip,
        CallerNumberType.ShortCode,
    )

    /**
     * Resolve offline caller details for [rawNumber], using [defaultCountryIso]
     * (e.g., from `TelephonyManager.networkCountryIso` / `simCountryIso` / `Locale`)
     * to interpret national numbers without a `+` country code.
     *
     * Returns `null` for blank, withheld/private, non-dialable (UUID, `@lid`, email),
     * or unparseable inputs.
     */
    fun lookup(
        rawNumber: String?,
        defaultCountryIso: String? = null,
        displayLocale: Locale = Locale.getDefault(),
    ): CallerDetails? {
        val candidate = extractPhoneCandidate(rawNumber) ?: return null
        val regionIso = sanitizeRegionIso(defaultCountryIso)
        val digits = candidate.filter { it.isDigit() }

        if (!candidate.startsWith("+") && digits.length in MIN_SHORT_CODE_DIGITS..MAX_SHORT_CODE_DIGITS) {
            return lookupShortCode(candidate, regionIso, displayLocale)
        }

        val util = PhoneNumberUtil.getInstance()
        val parsed = parseNumber(util, candidate, regionIso)
        if (parsed != null) {
            return resolveParsed(util, parsed, regionIso, displayLocale)
        }
        return if (candidate.startsWith("+")) {
            resolveFallbackE164(digits, regionIso, displayLocale)
        } else {
            null
        }
    }

    /**
     * Extract a normalized dialable phone candidate from [raw], or return `null` when
     * [raw] is blank, withheld/private, a Signal ACI UUID, a WhatsApp `@lid`, an email,
     * or a USSD/star code.
     */
    internal fun extractPhoneCandidate(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val withoutScheme = if (trimmed.startsWith("tel:", ignoreCase = true)) {
            trimmed.substring(4).trim()
        } else {
            trimmed
        }
        val unwrapped = unwrapWhatsAppJid(withoutScheme) ?: return null
        if (unwrapped.any { it.isLetter() || it == '*' || it == '#' }) return null
        if (unwrapped.count { it == '-' } >= MAX_DASHES) return null
        val digits = unwrapped.filter { it.isDigit() }
        if (digits.length < MIN_SHORT_CODE_DIGITS) return null
        val normalized = normalizeIdd(unwrapped, digits)
        val normalizedDigits = normalized.filter { it.isDigit() }
        if (normalizedDigits.length > MAX_E164_DIGITS && !normalized.startsWith("011")) return null
        return normalized
    }

    private fun unwrapWhatsAppJid(value: String): String? {
        val atIdx = value.indexOf('@')
        if (atIdx < 0) return value
        val domain = value.substring(atIdx + 1).lowercase(Locale.ROOT)
        if (domain != "s.whatsapp.net") return null
        val user = value.substring(0, atIdx).substringBefore(':').trim()
        if (user.isEmpty() || !user.all { it.isDigit() || it == '+' }) return null
        return if (user.startsWith("+")) user else "+$user"
    }

    private fun normalizeIdd(value: String, digits: String): String {
        if (value.startsWith("+")) return "+$digits"
        if (digits.startsWith("00") && digits.length >= MIN_IDD_00_DIGITS + 2) {
            return "+${digits.substring(2)}"
        }
        return value
    }

    private fun lookupShortCode(
        candidate: String,
        regionIso: String?,
        displayLocale: Locale,
    ): CallerDetails {
        val util = PhoneNumberUtil.getInstance()
        val parsed = regionIso?.let { parseNumber(util, candidate, it) }
        if (parsed != null) {
            val shortInfo = ShortNumberInfo.getInstance()
            if (!shortInfo.isPossibleShortNumberForRegion(parsed, regionIso) && util.isValidNumber(parsed)) {
                resolveParsed(util, parsed, regionIso, displayLocale)?.let { return it }
            }
        }
        return CallerDetails(
            countryIso = regionIso,
            countryName = resolveCountryName(regionIso, displayLocale),
            region = null,
            numberType = CallerNumberType.ShortCode,
        )
    }

    private fun parseNumber(
        util: PhoneNumberUtil,
        candidate: String,
        regionIso: String?,
    ): Phonenumber.PhoneNumber? = try {
        util.parse(candidate, regionIso ?: "ZZ")
    } catch (_: NumberParseException) {
        null
    }

    private fun resolveParsed(
        util: PhoneNumberUtil,
        parsed: Phonenumber.PhoneNumber,
        defaultRegionIso: String?,
        displayLocale: Locale,
    ): CallerDetails? {
        val countryCode = parsed.countryCode
        val nsn = util.getNationalSignificantNumber(parsed)
        if (nsn.length < MIN_NSN_DIGITS) return null

        val libRegion = util.getRegionCodeForNumber(parsed)
            ?.takeIf { it != "ZZ" && it != "001" }
        val libType = mapPhoneNumberType(util.getNumberType(parsed))

        if (countryCode == NANP_CODE) {
            return resolveNanp(nsn, libRegion, libType, defaultRegionIso, displayLocale)
        }
        val countryIso = libRegion
            ?: util.getRegionCodeForCountryCode(countryCode)?.takeIf { it != "ZZ" && it != "001" }
            ?: COUNTRY_CALLING_CODES[countryCode]?.iso
        val intlRule = lookupIntlPrefix(countryCode, nsn, countryIso, libType)
        val resolvedType = libType ?: intlRule?.numberType
        val resolvedRegion = if (resolvedType in NON_GEO_TYPES) null else intlRule?.region
        val countryName = resolveCountryName(countryIso, displayLocale)
            ?: COUNTRY_CALLING_CODES[countryCode]?.fallbackName
        if (countryName == null && resolvedRegion == null && resolvedType == null) return null
        return CallerDetails(
            countryIso = countryIso,
            countryName = countryName,
            region = resolvedRegion,
            numberType = resolvedType,
        )
    }

    private fun resolveNanp(
        nsn: String,
        libRegion: String?,
        libType: CallerNumberType?,
        defaultRegionIso: String?,
        displayLocale: Locale,
    ): CallerDetails? {
        if (nsn.length != NANP_NSN_LENGTH) {
            if (nsn.length < MIN_NANP_COUNTRY_DIGITS) return null
            val iso = libRegion ?: defaultNanpIso(defaultRegionIso)
            return CallerDetails(iso, resolveCountryName(iso, displayLocale), null, libType)
        }
        val npa = nsn.substring(0, NANP_NPA_LENGTH)
        val specialType = when (npa) {
            in NANP_TOLL_FREE_CODES -> CallerNumberType.TollFree
            in NANP_PREMIUM_CODES -> CallerNumberType.PremiumRate
            in NANP_VOIP_CODES -> CallerNumberType.Voip
            else -> null
        }
        if (specialType != null) {
            val iso = libRegion ?: defaultNanpIso(defaultRegionIso)
            return CallerDetails(iso, resolveCountryName(iso, displayLocale), null, specialType)
        }
        val area = NANP_AREA_CODES[npa]
        val iso = area?.countryIso ?: libRegion ?: defaultNanpIso(defaultRegionIso)
        val resolvedType = libType
        val resolvedRegion = if (resolvedType in NON_GEO_TYPES) null else area?.region
        return CallerDetails(
            countryIso = iso,
            countryName = resolveCountryName(iso, displayLocale),
            region = resolvedRegion,
            numberType = resolvedType,
        )
    }

    private fun resolveFallbackE164(
        digits: String,
        defaultRegionIso: String?,
        displayLocale: Locale,
    ): CallerDetails? {
        for (len in 3 downTo 1) {
            if (digits.length <= len) continue
            val cc = digits.substring(0, len).toIntOrNull() ?: continue
            val info = COUNTRY_CALLING_CODES[cc] ?: continue
            val nsn = digits.substring(len)
            if (nsn.length < MIN_NSN_DIGITS) return null
            if (cc == NANP_CODE) {
                return resolveNanp(nsn, null, null, defaultRegionIso, displayLocale)
            }
            val rule = lookupIntlPrefix(cc, nsn, info.iso, null)
            return CallerDetails(
                countryIso = info.iso,
                countryName = resolveCountryName(info.iso, displayLocale) ?: info.fallbackName,
                region = rule?.region,
                numberType = rule?.numberType,
            )
        }
        return null
    }

    private fun defaultNanpIso(defaultRegionIso: String?): String =
        if (defaultRegionIso == "CA") "CA" else "US"

    private fun sanitizeRegionIso(regionIso: String?): String? =
        regionIso?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }

    private fun mapPhoneNumberType(type: PhoneNumberUtil.PhoneNumberType): CallerNumberType? = when (type) {
        PhoneNumberUtil.PhoneNumberType.TOLL_FREE -> CallerNumberType.TollFree
        PhoneNumberUtil.PhoneNumberType.PREMIUM_RATE -> CallerNumberType.PremiumRate
        PhoneNumberUtil.PhoneNumberType.VOIP -> CallerNumberType.Voip
        PhoneNumberUtil.PhoneNumberType.MOBILE -> CallerNumberType.Mobile
        PhoneNumberUtil.PhoneNumberType.FIXED_LINE -> CallerNumberType.Landline
        else -> null
    }
}

private fun shouldShowType(type: CallerNumberType?, region: String?): Boolean = when (type) {
    CallerNumberType.TollFree,
    CallerNumberType.PremiumRate,
    CallerNumberType.Voip,
    CallerNumberType.Mobile,
    -> true
    CallerNumberType.Landline -> region.isNullOrBlank()
    CallerNumberType.ShortCode, null -> false
}

/**
 * Return the dialable phone number to look up when a call's `(peerId, peerName)` pair
 * represents an unsaved caller, or `null` when [peerName] already holds a saved contact
 * display name or the peer has no dialable phone number.
 */
fun unsavedCallNumberOrNull(peerId: String, peerName: String): String? {
    val peerCandidate = CallerLocationLookup.extractPhoneCandidate(peerId)
    val nameCandidate = CallerLocationLookup.extractPhoneCandidate(peerName)
    if (peerName.isBlank()) return peerCandidate
    if (peerCandidate != null) {
        if (peerName.trim().equals(peerId.trim(), ignoreCase = true)) return peerCandidate
        val peerDigits = peerCandidate.filter { it.isDigit() }
        val nameDigits = nameCandidate?.filter { it.isDigit() }
        if (nameDigits != null && nameDigits == peerDigits) return peerCandidate
        return null
    }
    return if (peerId.isBlank()) nameCandidate else null
}
