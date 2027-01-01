package com.vayunmathur.calculator.domain

import java.text.Normalizer

/**
 * Multi-field filtering and timestamp normalisation for the currency converter picker.
 *
 * Matches currencies by ISO 4217 code, display name, or country/region name (case- and
 * accent-insensitive, supporting multi-word queries) and ranks exact/prefix code matches
 * ahead of general substring matches while preserving [UnitRegistry.CURRENCY_PRIORITY]
 * ordering within each tier.
 */
object CurrencySearch {
    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val WHITESPACE = Regex("\\s+")
    private const val MILLIS_THRESHOLD = 100_000_000_000L
    private const val MILLIS_PER_SECOND = 1_000L

    private const val TIER_EXACT_CODE = 0
    private const val TIER_CODE_PREFIX = 1
    private const val TIER_WORD_PREFIX = 2
    private const val TIER_SUBSTRING = 3

    /**
     * Countries, territories, and common region aliases for every ISO 4217 code in
     * [UnitRegistry.currencyCategory], so users can search e.g. "Germany" -> EUR or
     * "United States" -> USD.
     */
    val COUNTRY_REGIONS: Map<String, List<String>> =
        mapOf(
            "AED" to listOf("United Arab Emirates", "UAE", "Dubai", "Abu Dhabi"),
            "AFN" to listOf("Afghanistan"),
            "ALL" to listOf("Albania"),
            "AMD" to listOf("Armenia"),
            "ANG" to listOf("Netherlands Antilles", "Curaçao", "Sint Maarten"),
            "AOA" to listOf("Angola"),
            "ARS" to listOf("Argentina"),
            "AUD" to listOf("Australia", "Kiribati", "Nauru", "Tuvalu"),
            "AWG" to listOf("Aruba"),
            "AZN" to listOf("Azerbaijan"),
            "BAM" to listOf("Bosnia and Herzegovina", "Bosnia"),
            "BBD" to listOf("Barbados"),
            "BDT" to listOf("Bangladesh"),
            "BGN" to listOf("Bulgaria"),
            "BHD" to listOf("Bahrain"),
            "BIF" to listOf("Burundi"),
            "BMD" to listOf("Bermuda"),
            "BND" to listOf("Brunei"),
            "BOB" to listOf("Bolivia"),
            "BRL" to listOf("Brazil"),
            "BSD" to listOf("Bahamas"),
            "BTN" to listOf("Bhutan"),
            "BWP" to listOf("Botswana"),
            "BYN" to listOf("Belarus"),
            "BZD" to listOf("Belize"),
            "CAD" to listOf("Canada"),
            "CDF" to listOf("Democratic Republic of the Congo", "DRC", "Congo"),
            "CHF" to listOf("Switzerland", "Liechtenstein"),
            "CLP" to listOf("Chile"),
            "CNY" to listOf("China", "PRC", "Renminbi", "RMB"),
            "COP" to listOf("Colombia"),
            "CRC" to listOf("Costa Rica"),
            "CUP" to listOf("Cuba"),
            "CVE" to listOf("Cape Verde", "Cabo Verde"),
            "CZK" to listOf("Czech Republic", "Czechia"),
            "DJF" to listOf("Djibouti"),
            "DKK" to listOf("Denmark", "Greenland", "Faroe Islands"),
            "DOP" to listOf("Dominican Republic"),
            "DZD" to listOf("Algeria"),
            "EGP" to listOf("Egypt"),
            "ERN" to listOf("Eritrea"),
            "ETB" to listOf("Ethiopia"),
            "EUR" to
                listOf(
                    "Eurozone",
                    "Europe",
                    "European Union",
                    "EU",
                    "Austria",
                    "Belgium",
                    "Croatia",
                    "Cyprus",
                    "Estonia",
                    "Finland",
                    "France",
                    "Germany",
                    "Greece",
                    "Ireland",
                    "Italy",
                    "Latvia",
                    "Lithuania",
                    "Luxembourg",
                    "Malta",
                    "Netherlands",
                    "Holland",
                    "Portugal",
                    "Slovakia",
                    "Slovenia",
                    "Spain",
                    "Andorra",
                    "Monaco",
                    "San Marino",
                    "Vatican",
                    "Kosovo",
                    "Montenegro",
                ),
            "FJD" to listOf("Fiji"),
            "FKP" to listOf("Falkland Islands"),
            "FOK" to listOf("Faroe Islands"),
            "GBP" to
                listOf(
                    "United Kingdom",
                    "UK",
                    "Britain",
                    "Great Britain",
                    "England",
                    "Scotland",
                    "Wales",
                    "Northern Ireland",
                ),
            "GEL" to listOf("Georgia"),
            "GGP" to listOf("Guernsey"),
            "GHS" to listOf("Ghana"),
            "GIP" to listOf("Gibraltar"),
            "GMD" to listOf("Gambia"),
            "GNF" to listOf("Guinea"),
            "GTQ" to listOf("Guatemala"),
            "GYD" to listOf("Guyana"),
            "HKD" to listOf("Hong Kong"),
            "HNL" to listOf("Honduras"),
            "HRK" to listOf("Croatia"),
            "HTG" to listOf("Haiti"),
            "HUF" to listOf("Hungary"),
            "IDR" to listOf("Indonesia"),
            "ILS" to listOf("Israel", "Palestine"),
            "IMP" to listOf("Isle of Man"),
            "INR" to listOf("India"),
            "IQD" to listOf("Iraq"),
            "IRR" to listOf("Iran"),
            "ISK" to listOf("Iceland"),
            "JEP" to listOf("Jersey"),
            "JMD" to listOf("Jamaica"),
            "JOD" to listOf("Jordan"),
            "JPY" to listOf("Japan"),
            "KES" to listOf("Kenya"),
            "KGS" to listOf("Kyrgyzstan"),
            "KHR" to listOf("Cambodia"),
            "KID" to listOf("Kiribati"),
            "KMF" to listOf("Comoros"),
            "KRW" to listOf("South Korea", "Korea"),
            "KWD" to listOf("Kuwait"),
            "KYD" to listOf("Cayman Islands"),
            "KZT" to listOf("Kazakhstan"),
            "LAK" to listOf("Laos"),
            "LBP" to listOf("Lebanon"),
            "LKR" to listOf("Sri Lanka"),
            "LRD" to listOf("Liberia"),
            "LSL" to listOf("Lesotho"),
            "LYD" to listOf("Libya"),
            "MAD" to listOf("Morocco", "Western Sahara"),
            "MDL" to listOf("Moldova"),
            "MGA" to listOf("Madagascar"),
            "MKD" to listOf("North Macedonia", "Macedonia"),
            "MMK" to listOf("Myanmar", "Burma"),
            "MNT" to listOf("Mongolia"),
            "MOP" to listOf("Macau", "Macao"),
            "MRU" to listOf("Mauritania"),
            "MUR" to listOf("Mauritius"),
            "MVR" to listOf("Maldives"),
            "MWK" to listOf("Malawi"),
            "MXN" to listOf("Mexico"),
            "MYR" to listOf("Malaysia"),
            "MZN" to listOf("Mozambique"),
            "NAD" to listOf("Namibia"),
            "NGN" to listOf("Nigeria"),
            "NIO" to listOf("Nicaragua"),
            "NOK" to listOf("Norway"),
            "NPR" to listOf("Nepal"),
            "NZD" to listOf("New Zealand", "Cook Islands", "Niue", "Pitcairn", "Tokelau"),
            "OMR" to listOf("Oman"),
            "PAB" to listOf("Panama"),
            "PEN" to listOf("Peru"),
            "PGK" to listOf("Papua New Guinea"),
            "PHP" to listOf("Philippines"),
            "PKR" to listOf("Pakistan"),
            "PLN" to listOf("Poland"),
            "PYG" to listOf("Paraguay"),
            "QAR" to listOf("Qatar"),
            "RON" to listOf("Romania"),
            "RSD" to listOf("Serbia"),
            "RUB" to listOf("Russia"),
            "RWF" to listOf("Rwanda"),
            "SAR" to listOf("Saudi Arabia"),
            "SBD" to listOf("Solomon Islands"),
            "SCR" to listOf("Seychelles"),
            "SDG" to listOf("Sudan"),
            "SEK" to listOf("Sweden"),
            "SGD" to listOf("Singapore"),
            "SHP" to listOf("Saint Helena", "St Helena", "Ascension"),
            "SLE" to listOf("Sierra Leone"),
            "SOS" to listOf("Somalia"),
            "SRD" to listOf("Suriname"),
            "SSP" to listOf("South Sudan"),
            "STN" to listOf("São Tomé and Príncipe"),
            "SYP" to listOf("Syria"),
            "SZL" to listOf("Eswatini", "Swaziland"),
            "THB" to listOf("Thailand"),
            "TJS" to listOf("Tajikistan"),
            "TMT" to listOf("Turkmenistan"),
            "TND" to listOf("Tunisia"),
            "TOP" to listOf("Tonga"),
            "TRY" to listOf("Turkey", "Türkiye"),
            "TTD" to listOf("Trinidad and Tobago"),
            "TVD" to listOf("Tuvalu"),
            "TWD" to listOf("Taiwan"),
            "TZS" to listOf("Tanzania"),
            "UAH" to listOf("Ukraine"),
            "UGX" to listOf("Uganda"),
            "USD" to
                listOf(
                    "United States",
                    "USA",
                    "US",
                    "America",
                    "Ecuador",
                    "El Salvador",
                    "Panama",
                    "Puerto Rico",
                    "Timor-Leste",
                    "Zimbabwe",
                    "Marshall Islands",
                    "Micronesia",
                    "Palau",
                    "Turks and Caicos",
                    "British Virgin Islands",
                    "Caribbean Netherlands",
                    "Guam",
                ),
            "UYU" to listOf("Uruguay"),
            "UZS" to listOf("Uzbekistan"),
            "VES" to listOf("Venezuela"),
            "VND" to listOf("Vietnam", "Viet Nam"),
            "VUV" to listOf("Vanuatu"),
            "WST" to listOf("Samoa"),
            "XAF" to
                listOf(
                    "Cameroon",
                    "Central African Republic",
                    "Chad",
                    "Republic of the Congo",
                    "Equatorial Guinea",
                    "Gabon",
                    "Central Africa",
                ),
            "XCD" to
                listOf(
                    "Antigua and Barbuda",
                    "Dominica",
                    "Grenada",
                    "Saint Kitts and Nevis",
                    "Saint Lucia",
                    "Saint Vincent and the Grenadines",
                    "Anguilla",
                    "Montserrat",
                    "East Caribbean",
                ),
            "XCG" to listOf("Curaçao", "Sint Maarten", "Caribbean"),
            "XDR" to listOf("IMF", "International Monetary Fund"),
            "XOF" to
                listOf(
                    "Benin",
                    "Burkina Faso",
                    "Ivory Coast",
                    "Côte d'Ivoire",
                    "Guinea-Bissau",
                    "Mali",
                    "Niger",
                    "Senegal",
                    "Togo",
                    "West Africa",
                ),
            "XPF" to listOf("French Polynesia", "New Caledonia", "Wallis and Futuna", "Pacific"),
            "YER" to listOf("Yemen"),
            "ZAR" to listOf("South Africa"),
            "ZMW" to listOf("Zambia"),
            "ZWL" to listOf("Zimbabwe"),
        )

    private val normalizedRegions: Map<String, List<String>> =
        COUNTRY_REGIONS.mapValues { (_, names) -> names.map(::normalize) }

    /** Countries and regions associated with [code], or empty for an unknown code. */
    fun countriesFor(code: String): List<String> = COUNTRY_REGIONS[code.uppercase()].orEmpty()

    /**
     * Filter [units] against [query] across currency code, currency name, and country/region.
     * Blank queries return [units] unchanged; non-blank queries rank exact and prefix code
     * matches ahead of name/country matches while preserving original order within each tier.
     */
    fun filter(
        units: List<UnitDef>,
        query: String,
    ): List<UnitDef> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isEmpty()) return units
        val tokens = normalizedQuery.split(WHITESPACE).filter { it.isNotEmpty() }
        return units
            .mapNotNull { unit -> matchTier(unit, normalizedQuery, tokens)?.let { tier -> tier to unit } }
            .sortedBy { it.first }
            .map { it.second }
    }

    /**
     * Convert a server `updated` timestamp to epoch milliseconds, accepting either Unix seconds
     * (the `static.maproj.org` / `open.er-api.com` wire format) or epoch milliseconds. Non-positive
     * values mean "unknown" and return null.
     */
    fun normalizeUpdatedMillis(rawUpdated: Long): Long? =
        when {
            rawUpdated <= 0L -> null
            rawUpdated < MILLIS_THRESHOLD -> rawUpdated * MILLIS_PER_SECOND
            else -> rawUpdated
        }

    private fun matchTier(
        unit: UnitDef,
        normalizedQuery: String,
        tokens: List<String>,
    ): Int? {
        val code = normalize(unit.token)
        val name = normalize(unit.name)
        val regions = normalizedRegions[unit.token.uppercase()].orEmpty()
        val matchesAll =
            tokens.all { token ->
                code.contains(token) || name.contains(token) || regions.any { it.contains(token) }
            }
        if (!matchesAll) return null
        return when {
            code == normalizedQuery -> TIER_EXACT_CODE
            code.startsWith(normalizedQuery) -> TIER_CODE_PREFIX
            startsAtWordBoundary(name, normalizedQuery) ||
                regions.any { startsAtWordBoundary(it, normalizedQuery) } -> TIER_WORD_PREFIX
            else -> TIER_SUBSTRING
        }
    }

    private fun startsAtWordBoundary(
        text: String,
        prefix: String,
    ): Boolean {
        if (text.startsWith(prefix)) return true
        var index = text.indexOf(prefix)
        while (index > 0) {
            if (!text[index - 1].isLetterOrDigit()) return true
            index = text.indexOf(prefix, index + 1)
        }
        return false
    }

    private fun normalize(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        return COMBINING_MARKS.replace(decomposed, "").lowercase()
    }
}
