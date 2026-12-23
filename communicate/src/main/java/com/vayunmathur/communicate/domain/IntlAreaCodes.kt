package com.vayunmathur.communicate.domain

/** Prefix match for a non-NANP country calling code. */
internal data class IntlPrefixRule(
    val prefix: String,
    val region: String? = null,
    val numberType: CallerNumberType? = null,
    /**
     * When true, this rule describes a geographic landline prefix that should not
     * override a definitive [CallerNumberType.Mobile] classification (e.g., India
     * where mobile prefixes 6-8 overlap with landline STD codes like 80/79/731).
     */
    val landlineOnly: Boolean = false,
)

/**
 * Longest-prefix lookup over [INTL_PREFIX_RULES] for [countryCode] and national
 * significant number [nsn]. [knownType] comes from libphonenumber when available
 * so mobile numbers in countries with overlapping prefixes (e.g., India +91)
 * never mis-match a city landline code.
 */
internal fun lookupIntlPrefix(
    countryCode: Int,
    nsn: String,
    countryIso: String?,
    knownType: CallerNumberType?,
): IntlPrefixRule? {
    // +7 is shared by Russia (RU) and Kazakhstan (KZ); Russian city prefixes apply to RU only.
    if (countryCode == 7 && countryIso != null && countryIso != "RU") return null
    val rules = INTL_PREFIX_RULES[countryCode] ?: return null
    var best: IntlPrefixRule? = null
    for (rule in rules) {
        if (!nsn.startsWith(rule.prefix)) continue
        if (rule.landlineOnly && knownType == CallerNumberType.Mobile) continue
        if (best == null || rule.prefix.length > best.prefix.length) {
            best = rule
        }
    }
    return best
}

private fun city(prefix: String, region: String, landlineOnly: Boolean = false): IntlPrefixRule =
    IntlPrefixRule(prefix, region = region, numberType = CallerNumberType.Landline, landlineOnly = landlineOnly)

private fun geo(prefix: String, region: String): IntlPrefixRule =
    IntlPrefixRule(prefix, region = region, numberType = null)

private fun typedAll(type: CallerNumberType, vararg prefixes: String): List<IntlPrefixRule> =
    prefixes.map { IntlPrefixRule(it, region = null, numberType = type) }

private fun rules(block: MutableList<IntlPrefixRule>.() -> Unit): List<IntlPrefixRule> = buildList(block)

/** Major international city/region and mobile/toll-free/premium/VoIP prefix tables keyed by E.164 calling code. */
internal val INTL_PREFIX_RULES: Map<Int, List<IntlPrefixRule>> = mapOf(
    // United Kingdom (+44)
    44 to rules {
        add(city("20", "London"))
        add(city("23", "Southampton / Portsmouth"))
        add(city("24", "Coventry"))
        add(city("28", "Belfast / Northern Ireland"))
        add(city("29", "Cardiff"))
        add(city("113", "Leeds"))
        add(city("114", "Sheffield"))
        add(city("115", "Nottingham"))
        add(city("116", "Leicester"))
        add(city("117", "Bristol"))
        add(city("118", "Reading"))
        add(city("121", "Birmingham"))
        add(city("131", "Edinburgh"))
        add(city("141", "Glasgow"))
        add(city("151", "Liverpool"))
        add(city("161", "Manchester"))
        add(city("191", "Newcastle"))
        add(city("1223", "Cambridge"))
        add(city("1224", "Aberdeen"))
        add(city("1225", "Bath"))
        add(city("1273", "Brighton"))
        add(city("1382", "Dundee"))
        add(city("1392", "Exeter"))
        add(city("1865", "Oxford"))
        add(city("1904", "York"))
        addAll(typedAll(CallerNumberType.Mobile, "71", "72", "73", "74", "75", "77", "78", "79"))
        addAll(typedAll(CallerNumberType.Voip, "55", "56"))
        addAll(typedAll(CallerNumberType.TollFree, "800", "808"))
        addAll(typedAll(CallerNumberType.PremiumRate, "90", "91", "98"))
    },

    // United Arab Emirates (+971)
    971 to rules {
        add(city("2", "Abu Dhabi"))
        add(city("3", "Al Ain"))
        add(city("4", "Dubai"))
        add(city("6", "Sharjah / Ajman"))
        add(city("7", "Ras Al Khaimah"))
        add(city("9", "Fujairah"))
        addAll(typedAll(CallerNumberType.Mobile, "50", "52", "54", "55", "56", "58"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // India (+91) — landline STD codes use landlineOnly=true where prefixes overlap mobile 6-8 ranges
    91 to rules {
        add(city("11", "Delhi"))
        add(city("20", "Pune"))
        add(city("22", "Mumbai"))
        add(city("33", "Kolkata"))
        add(city("40", "Hyderabad"))
        add(city("44", "Chennai"))
        add(city("79", "Ahmedabad", landlineOnly = true))
        add(city("80", "Bengaluru", landlineOnly = true))
        add(city("141", "Jaipur"))
        add(city("161", "Ludhiana"))
        add(city("172", "Chandigarh"))
        add(city("183", "Amritsar"))
        add(city("261", "Surat"))
        add(city("265", "Vadodara"))
        add(city("361", "Guwahati"))
        add(city("422", "Coimbatore"))
        add(city("471", "Thiruvananthapuram"))
        add(city("484", "Kochi"))
        add(city("522", "Lucknow"))
        add(city("612", "Patna", landlineOnly = true))
        add(city("674", "Bhubaneswar", landlineOnly = true))
        add(city("712", "Nagpur", landlineOnly = true))
        add(city("731", "Indore", landlineOnly = true))
        add(city("755", "Bhopal", landlineOnly = true))
        add(city("891", "Visakhapatnam", landlineOnly = true))
        addAll(typedAll(CallerNumberType.Mobile, "9", "8", "7", "6"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },

    // Germany (+49)
    49 to rules {
        add(city("30", "Berlin"))
        add(city("40", "Hamburg"))
        add(city("69", "Frankfurt"))
        add(city("89", "Munich"))
        add(city("201", "Essen"))
        add(city("211", "Düsseldorf"))
        add(city("221", "Cologne"))
        add(city("228", "Bonn"))
        add(city("231", "Dortmund"))
        add(city("341", "Leipzig"))
        add(city("351", "Dresden"))
        add(city("421", "Bremen"))
        add(city("511", "Hanover"))
        add(city("611", "Wiesbaden"))
        add(city("621", "Mannheim"))
        add(city("711", "Stuttgart"))
        add(city("721", "Karlsruhe"))
        add(city("821", "Augsburg"))
        add(city("911", "Nuremberg"))
        addAll(typedAll(CallerNumberType.Mobile, "15", "16", "17"))
        addAll(typedAll(CallerNumberType.Voip, "32"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // France (+33)
    33 to rules {
        add(city("1", "Paris / Île-de-France"))
        add(city("2", "Northwest France"))
        add(city("3", "Northeast France"))
        add(city("4", "Southeast France"))
        add(city("5", "Southwest France"))
        addAll(typedAll(CallerNumberType.Mobile, "6", "7"))
        addAll(typedAll(CallerNumberType.Voip, "9"))
        addAll(typedAll(CallerNumberType.TollFree, "800", "805"))
        addAll(typedAll(CallerNumberType.PremiumRate, "89"))
    },

    // Australia (+61)
    61 to rules {
        add(city("262", "Canberra, ACT"))
        add(city("2", "Sydney / NSW"))
        add(city("362", "Hobart, TAS"))
        add(city("3", "Melbourne / VIC"))
        add(city("7", "Brisbane / QLD"))
        add(city("889", "Darwin, NT"))
        add(city("87", "Adelaide, SA"))
        add(city("88", "Adelaide, SA"))
        add(city("86", "Perth, WA"))
        add(city("89", "Perth, WA"))
        add(city("8", "Adelaide / Perth"))
        addAll(typedAll(CallerNumberType.Mobile, "4"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "190"))
    },

    // Japan (+81)
    81 to rules {
        add(city("3", "Tokyo"))
        add(city("6", "Osaka"))
        add(city("11", "Sapporo"))
        add(city("22", "Sendai"))
        add(city("43", "Chiba"))
        add(city("44", "Kawasaki"))
        add(city("45", "Yokohama"))
        add(city("48", "Saitama"))
        add(city("52", "Nagoya"))
        add(city("75", "Kyoto"))
        add(city("78", "Kobe"))
        add(city("82", "Hiroshima"))
        add(city("92", "Fukuoka"))
        addAll(typedAll(CallerNumberType.Mobile, "70", "80", "90"))
        addAll(typedAll(CallerNumberType.Voip, "50"))
        addAll(typedAll(CallerNumberType.TollFree, "120", "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "990"))
    },

    // China (+86)
    86 to rules {
        add(city("10", "Beijing"))
        add(city("20", "Guangzhou"))
        add(city("21", "Shanghai"))
        add(city("22", "Tianjin"))
        add(city("23", "Chongqing"))
        add(city("24", "Shenyang"))
        add(city("25", "Nanjing"))
        add(city("27", "Wuhan"))
        add(city("28", "Chengdu"))
        add(city("29", "Xi'an"))
        add(city("371", "Zhengzhou"))
        add(city("411", "Dalian"))
        add(city("451", "Harbin"))
        add(city("512", "Suzhou"))
        add(city("532", "Qingdao"))
        add(city("571", "Hangzhou"))
        add(city("574", "Ningbo"))
        add(city("592", "Xiamen"))
        add(city("731", "Changsha"))
        add(city("755", "Shenzhen"))
        add(city("871", "Kunming"))
        addAll(typedAll(CallerNumberType.Mobile, "13", "14", "15", "16", "17", "18", "19"))
        addAll(typedAll(CallerNumberType.TollFree, "400", "800"))
    },

    // Singapore (+65)
    65 to rules {
        addAll(typedAll(CallerNumberType.Voip, "3"))
        addAll(typedAll(CallerNumberType.Landline, "6"))
        addAll(typedAll(CallerNumberType.Mobile, "8", "9"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "1900"))
    },

    // Ireland (+353)
    353 to rules {
        add(city("1", "Dublin"))
        add(city("21", "Cork"))
        add(city("51", "Waterford"))
        add(city("61", "Limerick"))
        add(city("91", "Galway"))
        addAll(typedAll(CallerNumberType.Mobile, "83", "85", "86", "87", "89"))
        addAll(typedAll(CallerNumberType.Voip, "76"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "15"))
    },

    // Netherlands (+31)
    31 to rules {
        add(city("10", "Rotterdam"))
        add(city("13", "Tilburg"))
        add(city("20", "Amsterdam"))
        add(city("23", "Haarlem"))
        add(city("24", "Nijmegen"))
        add(city("26", "Arnhem"))
        add(city("30", "Utrecht"))
        add(city("40", "Eindhoven"))
        add(city("43", "Maastricht"))
        add(city("50", "Groningen"))
        add(city("70", "The Hague"))
        addAll(typedAll(CallerNumberType.Mobile, "6"))
        addAll(typedAll(CallerNumberType.Voip, "85", "87"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900", "906", "909"))
    },

    // Spain (+34)
    34 to rules {
        add(city("81", "Madrid"))
        add(city("91", "Madrid"))
        add(city("83", "Barcelona"))
        add(city("93", "Barcelona"))
        add(city("86", "Valencia"))
        add(city("96", "Valencia"))
        add(city("928", "Las Palmas"))
        add(city("944", "Bilbao"))
        add(city("946", "Bilbao"))
        add(city("951", "Málaga"))
        add(city("952", "Málaga"))
        add(city("954", "Seville"))
        add(city("955", "Seville"))
        add(city("971", "Palma"))
        add(city("976", "Zaragoza"))
        addAll(typedAll(CallerNumberType.Mobile, "6", "7"))
        addAll(typedAll(CallerNumberType.TollFree, "800", "900"))
        addAll(typedAll(CallerNumberType.PremiumRate, "803", "806", "807", "905"))
    },

    // Italy (+39) — landline E.164 NSNs retain leading 0
    39 to rules {
        add(city("02", "Milan"))
        add(city("06", "Rome"))
        add(city("010", "Genoa"))
        add(city("011", "Turin"))
        add(city("041", "Venice"))
        add(city("045", "Verona"))
        add(city("051", "Bologna"))
        add(city("055", "Florence"))
        add(city("080", "Bari"))
        add(city("081", "Naples"))
        add(city("091", "Palermo"))
        add(city("095", "Catania"))
        addAll(typedAll(CallerNumberType.Mobile, "3"))
        addAll(typedAll(CallerNumberType.TollFree, "800", "803"))
        addAll(typedAll(CallerNumberType.PremiumRate, "89"))
    },

    // Brazil (+55) — 2-digit DDD identifies city/region for both mobile and landline
    55 to rules {
        add(geo("11", "São Paulo"))
        add(geo("19", "Campinas"))
        add(geo("21", "Rio de Janeiro"))
        add(geo("31", "Belo Horizonte"))
        add(geo("41", "Curitiba"))
        add(geo("48", "Florianópolis"))
        add(geo("51", "Porto Alegre"))
        add(geo("61", "Brasília"))
        add(geo("62", "Goiânia"))
        add(geo("71", "Salvador"))
        add(geo("81", "Recife"))
        add(geo("85", "Fortaleza"))
        add(geo("91", "Belém"))
        add(geo("92", "Manaus"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // Mexico (+52) — area code identifies city for both mobile and landline
    52 to rules {
        add(geo("33", "Guadalajara"))
        add(geo("55", "Mexico City"))
        add(geo("56", "Mexico City"))
        add(geo("81", "Monterrey"))
        add(geo("222", "Puebla"))
        add(geo("442", "Querétaro"))
        add(geo("477", "León"))
        add(geo("656", "Juárez"))
        add(geo("664", "Tijuana"))
        add(geo("998", "Cancún"))
        add(geo("999", "Mérida"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // Switzerland (+41)
    41 to rules {
        add(city("21", "Lausanne"))
        add(city("22", "Geneva"))
        add(city("31", "Bern"))
        add(city("41", "Lucerne"))
        add(city("43", "Zurich"))
        add(city("44", "Zurich"))
        add(city("61", "Basel"))
        add(city("91", "Lugano"))
        addAll(typedAll(CallerNumberType.Mobile, "75", "76", "77", "78", "79"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900", "901", "906"))
    },

    // Sweden (+46)
    46 to rules {
        add(city("8", "Stockholm"))
        add(city("18", "Uppsala"))
        add(city("31", "Gothenburg"))
        add(city("40", "Malmö"))
        addAll(typedAll(CallerNumberType.Mobile, "70", "72", "73", "76", "79"))
        addAll(typedAll(CallerNumberType.TollFree, "20"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900", "939", "944"))
    },

    // Norway (+47)
    47 to rules {
        add(city("2", "Oslo"))
        add(city("55", "Bergen"))
        add(city("73", "Trondheim"))
        addAll(typedAll(CallerNumberType.Mobile, "4", "9"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "820", "829"))
    },

    // Poland (+48)
    48 to rules {
        add(city("12", "Kraków"))
        add(city("22", "Warsaw"))
        add(city("42", "Łódź"))
        add(city("58", "Gdańsk"))
        add(city("61", "Poznań"))
        add(city("71", "Wrocław"))
        addAll(typedAll(CallerNumberType.Mobile, "50", "51", "53", "57", "60", "66", "69", "72", "73", "78", "79", "88"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "70"))
    },

    // Belgium (+32)
    32 to rules {
        add(city("2", "Brussels"))
        add(city("3", "Antwerp"))
        add(city("4", "Liège", landlineOnly = true))
        add(city("9", "Ghent"))
        add(city("16", "Leuven"))
        add(city("50", "Bruges"))
        addAll(typedAll(CallerNumberType.Mobile, "45", "46", "47", "48", "49"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "90"))
    },

    // Austria (+43)
    43 to rules {
        add(city("1", "Vienna"))
        add(city("316", "Graz"))
        add(city("512", "Innsbruck"))
        add(city("662", "Salzburg"))
        add(city("732", "Linz"))
        addAll(typedAll(CallerNumberType.Mobile, "650", "660", "664", "676", "677", "680", "681", "699"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900", "901", "930"))
    },

    // South Korea (+82)
    82 to rules {
        add(city("2", "Seoul"))
        add(city("31", "Gyeonggi"))
        add(city("32", "Incheon"))
        add(city("42", "Daejeon"))
        add(city("51", "Busan"))
        add(city("52", "Ulsan"))
        add(city("53", "Daegu"))
        add(city("62", "Gwangju"))
        addAll(typedAll(CallerNumberType.Mobile, "10"))
        addAll(typedAll(CallerNumberType.Voip, "70"))
        addAll(typedAll(CallerNumberType.TollFree, "80"))
        addAll(typedAll(CallerNumberType.PremiumRate, "60"))
    },

    // Saudi Arabia (+966)
    966 to rules {
        add(city("11", "Riyadh"))
        add(city("12", "Jeddah / Makkah"))
        add(city("13", "Dammam / Eastern Province"))
        add(city("14", "Madinah"))
        add(city("16", "Qassim"))
        add(city("17", "Abha"))
        addAll(typedAll(CallerNumberType.Mobile, "5"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "700"))
    },

    // Qatar (+974)
    974 to rules {
        addAll(typedAll(CallerNumberType.Landline, "4"))
        addAll(typedAll(CallerNumberType.Mobile, "3", "5", "6", "7"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Israel (+972)
    972 to rules {
        add(city("2", "Jerusalem"))
        add(city("3", "Tel Aviv"))
        add(city("4", "Haifa"))
        add(city("8", "Beersheba / South"))
        add(city("9", "Sharon"))
        addAll(typedAll(CallerNumberType.Mobile, "5"))
        addAll(typedAll(CallerNumberType.Voip, "7"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "1900"))
    },

    // Turkey (+90)
    90 to rules {
        add(city("212", "Istanbul"))
        add(city("216", "Istanbul"))
        add(city("224", "Bursa"))
        add(city("232", "Izmir"))
        add(city("242", "Antalya"))
        add(city("312", "Ankara"))
        addAll(typedAll(CallerNumberType.Mobile, "5"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // South Africa (+27)
    27 to rules {
        add(city("10", "Johannesburg"))
        add(city("11", "Johannesburg"))
        add(city("12", "Pretoria"))
        add(city("21", "Cape Town"))
        add(city("31", "Durban"))
        add(city("41", "Gqeberha"))
        add(city("51", "Bloemfontein"))
        addAll(typedAll(CallerNumberType.Mobile, "6", "7", "81", "82", "83", "84"))
        addAll(typedAll(CallerNumberType.Voip, "87"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // New Zealand (+64)
    64 to rules {
        add(city("3", "Christchurch / South Island"))
        add(city("4", "Wellington"))
        add(city("7", "Hamilton / Waikato"))
        add(city("9", "Auckland"))
        addAll(typedAll(CallerNumberType.Mobile, "21", "22", "27", "28", "29"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // Hong Kong (+852)
    852 to rules {
        addAll(typedAll(CallerNumberType.Landline, "2", "3"))
        addAll(typedAll(CallerNumberType.Mobile, "5", "6", "9"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "900"))
    },

    // Taiwan (+886)
    886 to rules {
        add(city("2", "Taipei"))
        add(city("3", "Taoyuan / Hsinchu"))
        add(city("4", "Taichung"))
        add(city("6", "Tainan"))
        add(city("7", "Kaohsiung"))
        addAll(typedAll(CallerNumberType.Mobile, "9"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Philippines (+63)
    63 to rules {
        add(city("2", "Metro Manila"))
        add(city("32", "Cebu"))
        add(city("82", "Davao"))
        addAll(typedAll(CallerNumberType.Mobile, "9"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },

    // Indonesia (+62)
    62 to rules {
        add(city("21", "Jakarta"))
        add(city("22", "Bandung"))
        add(city("31", "Surabaya"))
        add(city("61", "Medan"))
        add(city("361", "Bali / Denpasar"))
        addAll(typedAll(CallerNumberType.Mobile, "8"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Malaysia (+60)
    60 to rules {
        add(city("3", "Kuala Lumpur / Selangor"))
        add(city("4", "Penang"))
        add(city("7", "Johor Bahru"))
        addAll(typedAll(CallerNumberType.Mobile, "1"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },

    // Thailand (+66)
    66 to rules {
        add(city("2", "Bangkok"))
        add(city("53", "Chiang Mai"))
        add(city("76", "Phuket"))
        addAll(typedAll(CallerNumberType.Mobile, "6", "8", "9"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },

    // Pakistan (+92)
    92 to rules {
        add(city("21", "Karachi"))
        add(city("41", "Faisalabad"))
        add(city("42", "Lahore"))
        add(city("51", "Islamabad / Rawalpindi"))
        add(city("61", "Multan"))
        add(city("91", "Peshawar"))
        addAll(typedAll(CallerNumberType.Mobile, "3"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Nigeria (+234)
    234 to rules {
        add(city("1", "Lagos"))
        add(city("9", "Abuja"))
        add(city("64", "Kano"))
        add(city("84", "Port Harcourt"))
        addAll(typedAll(CallerNumberType.Mobile, "70", "80", "81", "90", "91"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Egypt (+20)
    20 to rules {
        add(city("2", "Cairo / Giza"))
        add(city("3", "Alexandria"))
        addAll(typedAll(CallerNumberType.Mobile, "10", "11", "12", "15"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Argentina (+54)
    54 to rules {
        add(geo("11", "Buenos Aires"))
        add(geo("261", "Mendoza"))
        add(geo("341", "Rosario"))
        add(geo("351", "Córdoba"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "600"))
    },

    // Colombia (+57)
    57 to rules {
        add(city("601", "Bogotá"))
        add(city("602", "Cali"))
        add(city("604", "Medellín"))
        add(city("605", "Barranquilla"))
        addAll(typedAll(CallerNumberType.Mobile, "3"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },

    // Russia (+7, RU only)
    7 to rules {
        add(city("343", "Yekaterinburg"))
        add(city("383", "Novosibirsk"))
        add(city("495", "Moscow"))
        add(city("499", "Moscow"))
        add(city("812", "Saint Petersburg"))
        add(city("843", "Kazan"))
        addAll(typedAll(CallerNumberType.Mobile, "9"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Portugal (+351)
    351 to rules {
        add(city("21", "Lisbon"))
        add(city("22", "Porto"))
        addAll(typedAll(CallerNumberType.Mobile, "91", "92", "93", "96"))
        addAll(typedAll(CallerNumberType.Voip, "30"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Greece (+30)
    30 to rules {
        add(city("21", "Athens"))
        add(city("231", "Thessaloniki"))
        addAll(typedAll(CallerNumberType.Mobile, "69"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "90"))
    },

    // Denmark (+45)
    45 to rules {
        addAll(typedAll(CallerNumberType.TollFree, "80"))
        addAll(typedAll(CallerNumberType.PremiumRate, "90"))
    },

    // Finland (+358)
    358 to rules {
        add(city("2", "Turku"))
        add(city("3", "Tampere"))
        add(city("8", "Oulu"))
        add(city("9", "Helsinki"))
        addAll(typedAll(CallerNumberType.Mobile, "4", "50"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "600", "700"))
    },

    // Czechia (+420)
    420 to rules {
        add(city("2", "Prague"))
        add(city("5", "Brno"))
        addAll(typedAll(CallerNumberType.Mobile, "60", "70", "72", "73", "77", "79"))
        addAll(typedAll(CallerNumberType.TollFree, "800"))
        addAll(typedAll(CallerNumberType.PremiumRate, "90"))
    },

    // Ukraine (+380)
    380 to rules {
        add(city("32", "Lviv"))
        add(city("44", "Kyiv"))
        add(city("48", "Odesa"))
        add(city("56", "Dnipro"))
        add(city("57", "Kharkiv"))
        addAll(
            typedAll(
                CallerNumberType.Mobile,
                "50", "63", "66", "67", "68", "73", "93", "95", "96", "97", "98", "99",
            ),
        )
        addAll(typedAll(CallerNumberType.TollFree, "800"))
    },

    // Vietnam (+84)
    84 to rules {
        add(city("24", "Hanoi"))
        add(city("28", "Ho Chi Minh City"))
        add(city("236", "Da Nang"))
        addAll(typedAll(CallerNumberType.Mobile, "3", "5", "7", "8", "9"))
        addAll(typedAll(CallerNumberType.TollFree, "1800"))
    },
)
