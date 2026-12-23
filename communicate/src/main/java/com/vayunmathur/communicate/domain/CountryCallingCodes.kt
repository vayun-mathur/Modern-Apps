package com.vayunmathur.communicate.domain

import java.util.Locale

/** Primary ISO 3166-1 alpha-2 code and English fallback name for an ITU-T E.164 calling code. */
internal data class CountryCallingCodeInfo(
    val iso: String,
    val fallbackName: String,
)

/**
 * Resolve a human-readable country/territory name for an ISO 3166-1 alpha-2 [iso] code.
 * Uses [Locale.getDisplayCountry] for localized output and falls back to [ISO_FALLBACK_NAMES]
 * when the runtime locale table lacks an entry.
 */
internal fun resolveCountryName(iso: String?, displayLocale: Locale = Locale.getDefault()): String? {
    val cleanIso = iso?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 } ?: return null
    val localized = Locale.Builder().setRegion(cleanIso).build().getDisplayCountry(displayLocale)
    if (localized.isNotBlank() && !localized.equals(cleanIso, ignoreCase = true)) {
        return localized
    }
    return ISO_FALLBACK_NAMES[cleanIso]
}

/** Complete ITU-T E.164 country calling code table mapping calling code -> primary ISO + English name. */
internal val COUNTRY_CALLING_CODES: Map<Int, CountryCallingCodeInfo> = mapOf(
    1 to CountryCallingCodeInfo("US", "United States"),
    7 to CountryCallingCodeInfo("RU", "Russia"),
    20 to CountryCallingCodeInfo("EG", "Egypt"),
    27 to CountryCallingCodeInfo("ZA", "South Africa"),
    30 to CountryCallingCodeInfo("GR", "Greece"),
    31 to CountryCallingCodeInfo("NL", "Netherlands"),
    32 to CountryCallingCodeInfo("BE", "Belgium"),
    33 to CountryCallingCodeInfo("FR", "France"),
    34 to CountryCallingCodeInfo("ES", "Spain"),
    36 to CountryCallingCodeInfo("HU", "Hungary"),
    39 to CountryCallingCodeInfo("IT", "Italy"),
    40 to CountryCallingCodeInfo("RO", "Romania"),
    41 to CountryCallingCodeInfo("CH", "Switzerland"),
    43 to CountryCallingCodeInfo("AT", "Austria"),
    44 to CountryCallingCodeInfo("GB", "United Kingdom"),
    45 to CountryCallingCodeInfo("DK", "Denmark"),
    46 to CountryCallingCodeInfo("SE", "Sweden"),
    47 to CountryCallingCodeInfo("NO", "Norway"),
    48 to CountryCallingCodeInfo("PL", "Poland"),
    49 to CountryCallingCodeInfo("DE", "Germany"),
    51 to CountryCallingCodeInfo("PE", "Peru"),
    52 to CountryCallingCodeInfo("MX", "Mexico"),
    53 to CountryCallingCodeInfo("CU", "Cuba"),
    54 to CountryCallingCodeInfo("AR", "Argentina"),
    55 to CountryCallingCodeInfo("BR", "Brazil"),
    56 to CountryCallingCodeInfo("CL", "Chile"),
    57 to CountryCallingCodeInfo("CO", "Colombia"),
    58 to CountryCallingCodeInfo("VE", "Venezuela"),
    60 to CountryCallingCodeInfo("MY", "Malaysia"),
    61 to CountryCallingCodeInfo("AU", "Australia"),
    62 to CountryCallingCodeInfo("ID", "Indonesia"),
    63 to CountryCallingCodeInfo("PH", "Philippines"),
    64 to CountryCallingCodeInfo("NZ", "New Zealand"),
    65 to CountryCallingCodeInfo("SG", "Singapore"),
    66 to CountryCallingCodeInfo("TH", "Thailand"),
    81 to CountryCallingCodeInfo("JP", "Japan"),
    82 to CountryCallingCodeInfo("KR", "South Korea"),
    84 to CountryCallingCodeInfo("VN", "Vietnam"),
    86 to CountryCallingCodeInfo("CN", "China"),
    90 to CountryCallingCodeInfo("TR", "Turkey"),
    91 to CountryCallingCodeInfo("IN", "India"),
    92 to CountryCallingCodeInfo("PK", "Pakistan"),
    93 to CountryCallingCodeInfo("AF", "Afghanistan"),
    94 to CountryCallingCodeInfo("LK", "Sri Lanka"),
    95 to CountryCallingCodeInfo("MM", "Myanmar"),
    98 to CountryCallingCodeInfo("IR", "Iran"),
    211 to CountryCallingCodeInfo("SS", "South Sudan"),
    212 to CountryCallingCodeInfo("MA", "Morocco"),
    213 to CountryCallingCodeInfo("DZ", "Algeria"),
    216 to CountryCallingCodeInfo("TN", "Tunisia"),
    218 to CountryCallingCodeInfo("LY", "Libya"),
    220 to CountryCallingCodeInfo("GM", "Gambia"),
    221 to CountryCallingCodeInfo("SN", "Senegal"),
    222 to CountryCallingCodeInfo("MR", "Mauritania"),
    223 to CountryCallingCodeInfo("ML", "Mali"),
    224 to CountryCallingCodeInfo("GN", "Guinea"),
    225 to CountryCallingCodeInfo("CI", "Côte d'Ivoire"),
    226 to CountryCallingCodeInfo("BF", "Burkina Faso"),
    227 to CountryCallingCodeInfo("NE", "Niger"),
    228 to CountryCallingCodeInfo("TG", "Togo"),
    229 to CountryCallingCodeInfo("BJ", "Benin"),
    230 to CountryCallingCodeInfo("MU", "Mauritius"),
    231 to CountryCallingCodeInfo("LR", "Liberia"),
    232 to CountryCallingCodeInfo("SL", "Sierra Leone"),
    233 to CountryCallingCodeInfo("GH", "Ghana"),
    234 to CountryCallingCodeInfo("NG", "Nigeria"),
    235 to CountryCallingCodeInfo("TD", "Chad"),
    236 to CountryCallingCodeInfo("CF", "Central African Republic"),
    237 to CountryCallingCodeInfo("CM", "Cameroon"),
    238 to CountryCallingCodeInfo("CV", "Cape Verde"),
    239 to CountryCallingCodeInfo("ST", "São Tomé & Príncipe"),
    240 to CountryCallingCodeInfo("GQ", "Equatorial Guinea"),
    241 to CountryCallingCodeInfo("GA", "Gabon"),
    242 to CountryCallingCodeInfo("CG", "Congo - Brazzaville"),
    243 to CountryCallingCodeInfo("CD", "Congo - Kinshasa"),
    244 to CountryCallingCodeInfo("AO", "Angola"),
    245 to CountryCallingCodeInfo("GW", "Guinea-Bissau"),
    246 to CountryCallingCodeInfo("IO", "British Indian Ocean Territory"),
    247 to CountryCallingCodeInfo("AC", "Ascension Island"),
    248 to CountryCallingCodeInfo("SC", "Seychelles"),
    249 to CountryCallingCodeInfo("SD", "Sudan"),
    250 to CountryCallingCodeInfo("RW", "Rwanda"),
    251 to CountryCallingCodeInfo("ET", "Ethiopia"),
    252 to CountryCallingCodeInfo("SO", "Somalia"),
    253 to CountryCallingCodeInfo("DJ", "Djibouti"),
    254 to CountryCallingCodeInfo("KE", "Kenya"),
    255 to CountryCallingCodeInfo("TZ", "Tanzania"),
    256 to CountryCallingCodeInfo("UG", "Uganda"),
    257 to CountryCallingCodeInfo("BI", "Burundi"),
    258 to CountryCallingCodeInfo("MZ", "Mozambique"),
    260 to CountryCallingCodeInfo("ZM", "Zambia"),
    261 to CountryCallingCodeInfo("MG", "Madagascar"),
    262 to CountryCallingCodeInfo("RE", "Réunion"),
    263 to CountryCallingCodeInfo("ZW", "Zimbabwe"),
    264 to CountryCallingCodeInfo("NA", "Namibia"),
    265 to CountryCallingCodeInfo("MW", "Malawi"),
    266 to CountryCallingCodeInfo("LS", "Lesotho"),
    267 to CountryCallingCodeInfo("BW", "Botswana"),
    268 to CountryCallingCodeInfo("SZ", "Eswatini"),
    269 to CountryCallingCodeInfo("KM", "Comoros"),
    290 to CountryCallingCodeInfo("SH", "St. Helena"),
    291 to CountryCallingCodeInfo("ER", "Eritrea"),
    297 to CountryCallingCodeInfo("AW", "Aruba"),
    298 to CountryCallingCodeInfo("FO", "Faroe Islands"),
    299 to CountryCallingCodeInfo("GL", "Greenland"),
    350 to CountryCallingCodeInfo("GI", "Gibraltar"),
    351 to CountryCallingCodeInfo("PT", "Portugal"),
    352 to CountryCallingCodeInfo("LU", "Luxembourg"),
    353 to CountryCallingCodeInfo("IE", "Ireland"),
    354 to CountryCallingCodeInfo("IS", "Iceland"),
    355 to CountryCallingCodeInfo("AL", "Albania"),
    356 to CountryCallingCodeInfo("MT", "Malta"),
    357 to CountryCallingCodeInfo("CY", "Cyprus"),
    358 to CountryCallingCodeInfo("FI", "Finland"),
    359 to CountryCallingCodeInfo("BG", "Bulgaria"),
    370 to CountryCallingCodeInfo("LT", "Lithuania"),
    371 to CountryCallingCodeInfo("LV", "Latvia"),
    372 to CountryCallingCodeInfo("EE", "Estonia"),
    373 to CountryCallingCodeInfo("MD", "Moldova"),
    374 to CountryCallingCodeInfo("AM", "Armenia"),
    375 to CountryCallingCodeInfo("BY", "Belarus"),
    376 to CountryCallingCodeInfo("AD", "Andorra"),
    377 to CountryCallingCodeInfo("MC", "Monaco"),
    378 to CountryCallingCodeInfo("SM", "San Marino"),
    380 to CountryCallingCodeInfo("UA", "Ukraine"),
    381 to CountryCallingCodeInfo("RS", "Serbia"),
    382 to CountryCallingCodeInfo("ME", "Montenegro"),
    383 to CountryCallingCodeInfo("XK", "Kosovo"),
    385 to CountryCallingCodeInfo("HR", "Croatia"),
    386 to CountryCallingCodeInfo("SI", "Slovenia"),
    387 to CountryCallingCodeInfo("BA", "Bosnia & Herzegovina"),
    389 to CountryCallingCodeInfo("MK", "North Macedonia"),
    420 to CountryCallingCodeInfo("CZ", "Czechia"),
    421 to CountryCallingCodeInfo("SK", "Slovakia"),
    423 to CountryCallingCodeInfo("LI", "Liechtenstein"),
    500 to CountryCallingCodeInfo("FK", "Falkland Islands"),
    501 to CountryCallingCodeInfo("BZ", "Belize"),
    502 to CountryCallingCodeInfo("GT", "Guatemala"),
    503 to CountryCallingCodeInfo("SV", "El Salvador"),
    504 to CountryCallingCodeInfo("HN", "Honduras"),
    505 to CountryCallingCodeInfo("NI", "Nicaragua"),
    506 to CountryCallingCodeInfo("CR", "Costa Rica"),
    507 to CountryCallingCodeInfo("PA", "Panama"),
    508 to CountryCallingCodeInfo("PM", "St. Pierre & Miquelon"),
    509 to CountryCallingCodeInfo("HT", "Haiti"),
    590 to CountryCallingCodeInfo("GP", "Guadeloupe"),
    591 to CountryCallingCodeInfo("BO", "Bolivia"),
    592 to CountryCallingCodeInfo("GY", "Guyana"),
    593 to CountryCallingCodeInfo("EC", "Ecuador"),
    594 to CountryCallingCodeInfo("GF", "French Guiana"),
    595 to CountryCallingCodeInfo("PY", "Paraguay"),
    596 to CountryCallingCodeInfo("MQ", "Martinique"),
    597 to CountryCallingCodeInfo("SR", "Suriname"),
    598 to CountryCallingCodeInfo("UY", "Uruguay"),
    599 to CountryCallingCodeInfo("CW", "Curaçao"),
    670 to CountryCallingCodeInfo("TL", "Timor-Leste"),
    672 to CountryCallingCodeInfo("NF", "Norfolk Island"),
    673 to CountryCallingCodeInfo("BN", "Brunei"),
    674 to CountryCallingCodeInfo("NR", "Nauru"),
    675 to CountryCallingCodeInfo("PG", "Papua New Guinea"),
    676 to CountryCallingCodeInfo("TO", "Tonga"),
    677 to CountryCallingCodeInfo("SB", "Solomon Islands"),
    678 to CountryCallingCodeInfo("VU", "Vanuatu"),
    679 to CountryCallingCodeInfo("FJ", "Fiji"),
    680 to CountryCallingCodeInfo("PW", "Palau"),
    681 to CountryCallingCodeInfo("WF", "Wallis & Futuna"),
    682 to CountryCallingCodeInfo("CK", "Cook Islands"),
    683 to CountryCallingCodeInfo("NU", "Niue"),
    685 to CountryCallingCodeInfo("WS", "Samoa"),
    686 to CountryCallingCodeInfo("KI", "Kiribati"),
    687 to CountryCallingCodeInfo("NC", "New Caledonia"),
    688 to CountryCallingCodeInfo("TV", "Tuvalu"),
    689 to CountryCallingCodeInfo("PF", "French Polynesia"),
    690 to CountryCallingCodeInfo("TK", "Tokelau"),
    691 to CountryCallingCodeInfo("FM", "Micronesia"),
    692 to CountryCallingCodeInfo("MH", "Marshall Islands"),
    850 to CountryCallingCodeInfo("KP", "North Korea"),
    852 to CountryCallingCodeInfo("HK", "Hong Kong"),
    853 to CountryCallingCodeInfo("MO", "Macao"),
    855 to CountryCallingCodeInfo("KH", "Cambodia"),
    856 to CountryCallingCodeInfo("LA", "Laos"),
    880 to CountryCallingCodeInfo("BD", "Bangladesh"),
    886 to CountryCallingCodeInfo("TW", "Taiwan"),
    960 to CountryCallingCodeInfo("MV", "Maldives"),
    961 to CountryCallingCodeInfo("LB", "Lebanon"),
    962 to CountryCallingCodeInfo("JO", "Jordan"),
    963 to CountryCallingCodeInfo("SY", "Syria"),
    964 to CountryCallingCodeInfo("IQ", "Iraq"),
    965 to CountryCallingCodeInfo("KW", "Kuwait"),
    966 to CountryCallingCodeInfo("SA", "Saudi Arabia"),
    967 to CountryCallingCodeInfo("YE", "Yemen"),
    968 to CountryCallingCodeInfo("OM", "Oman"),
    970 to CountryCallingCodeInfo("PS", "Palestine"),
    971 to CountryCallingCodeInfo("AE", "United Arab Emirates"),
    972 to CountryCallingCodeInfo("IL", "Israel"),
    973 to CountryCallingCodeInfo("BH", "Bahrain"),
    974 to CountryCallingCodeInfo("QA", "Qatar"),
    975 to CountryCallingCodeInfo("BT", "Bhutan"),
    976 to CountryCallingCodeInfo("MN", "Mongolia"),
    977 to CountryCallingCodeInfo("NP", "Nepal"),
    992 to CountryCallingCodeInfo("TJ", "Tajikistan"),
    993 to CountryCallingCodeInfo("TM", "Turkmenistan"),
    994 to CountryCallingCodeInfo("AZ", "Azerbaijan"),
    995 to CountryCallingCodeInfo("GE", "Georgia"),
    996 to CountryCallingCodeInfo("KG", "Kyrgyzstan"),
    998 to CountryCallingCodeInfo("UZ", "Uzbekistan"),
)

/** English fallback names for every ISO code (including shared calling-code territories). */
private val ISO_FALLBACK_NAMES: Map<String, String> = buildMap {
    COUNTRY_CALLING_CODES.values.forEach { put(it.iso, it.fallbackName) }
    put("AG", "Antigua & Barbuda")
    put("AI", "Anguilla")
    put("AS", "American Samoa")
    put("AX", "Åland Islands")
    put("BB", "Barbados")
    put("BL", "St. Barthélemy")
    put("BM", "Bermuda")
    put("BQ", "Caribbean Netherlands")
    put("BS", "Bahamas")
    put("CA", "Canada")
    put("CC", "Cocos (Keeling) Islands")
    put("CX", "Christmas Island")
    put("DM", "Dominica")
    put("DO", "Dominican Republic")
    put("EH", "Western Sahara")
    put("GD", "Grenada")
    put("GG", "Guernsey")
    put("GU", "Guam")
    put("IM", "Isle of Man")
    put("JE", "Jersey")
    put("JM", "Jamaica")
    put("KN", "St. Kitts & Nevis")
    put("KY", "Cayman Islands")
    put("KZ", "Kazakhstan")
    put("LC", "St. Lucia")
    put("MF", "St. Martin")
    put("MP", "Northern Mariana Islands")
    put("MS", "Montserrat")
    put("PR", "Puerto Rico")
    put("SJ", "Svalbard & Jan Mayen")
    put("SX", "Sint Maarten")
    put("TA", "Tristan da Cunha")
    put("TC", "Turks & Caicos Islands")
    put("TT", "Trinidad & Tobago")
    put("VA", "Vatican City")
    put("VC", "St. Vincent & Grenadines")
    put("VG", "British Virgin Islands")
    put("VI", "U.S. Virgin Islands")
    put("YT", "Mayotte")
}
