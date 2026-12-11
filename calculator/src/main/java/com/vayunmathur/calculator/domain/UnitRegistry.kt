package com.vayunmathur.calculator.domain

import kotlin.math.PI

/**
 * A dimensional-analysis layer that lets the expression engine carry units through a
 * calculation (e.g. `5m + 2ft`) and lets the Units tab convert between them.
 *
 * The model is coherent-SI at heart: every [Quantity] holds its magnitude in coherent base
 * units (metre, kilogram, second, kelvin, …), so addition just checks the [Dimension]s match
 * and multiplication just multiplies. Temperatures are the one affine exception and are
 * documented on [Quantity].
 *
 * The single source of unit truth: the converter's [categories], the parser's [parseTokens],
 * and the output-selector's [unitsFor]. Each row below is one unit: token, symbol, display
 * name, and factor to the coherent base unit of its category (plus the affine [UnitDef.offsetK]
 * for temperatures and parser aliases where a unit has them). Category and unit order are the
 * converter's presentation order.
 */
object UnitRegistry {
    // Names the engine reserves for variables/constants/ans; a unit token must never shadow one.
    private val RESERVED = setOf("e", "t", "x", "theta", "pi", "tau", "phi", "ans")

    /** One converter row before its [Dimension] is attached by [cat]. */
    private data class Row(
        val token: String,
        val symbol: String,
        val name: String,
        val factorToBase: Double,
        val offsetK: Double? = null,
        val aliases: List<String> = emptyList(),
    )

    private fun r(
        token: String,
        symbol: String,
        name: String,
        factorToBase: Double,
        offsetK: Double? = null,
        aliases: List<String> = emptyList(),
    ) = Row(token, symbol, name, factorToBase, offsetK, aliases)

    private fun cat(
        name: String,
        dimension: Dimension,
        units: List<Row>,
        inEquations: Boolean = true,
    ) = UnitCategory(
        name,
        units.map { UnitDef(it.token, it.symbol, it.name, dimension, it.factorToBase, it.offsetK, it.aliases) },
        inEquations,
    )

    val categories: List<UnitCategory> =
        listOf(
            cat(
                "Length",
                Dimension.LENGTH,
                listOf(
                    r("km", "km", "Kilometre", 1000.0),
                    r("m", "m", "Metre", 1.0),
                    r("cm", "cm", "Centimetre", 0.01),
                    r("mm", "mm", "Millimetre", 0.001),
                    r("um", "µm", "Micrometre", 1e-6),
                    r("nm", "nm", "Nanometre", 1e-9),
                    r("mi", "mi", "Mile", 1609.344),
                    r("yd", "yd", "Yard", 0.9144),
                    r("ft", "ft", "Foot", 0.3048),
                    r("in", "in", "Inch", 0.0254),
                    r("nmi", "nmi", "Nautical mile", 1852.0),
                    r(
                        "Gpc",
                        "Gpc",
                        "Gigaparsec",
                        3.08567758149137e25,
                        aliases = listOf("gpc", "gigaparsec", "gigaparsecs"),
                    ),
                    r(
                        "Mpc",
                        "Mpc",
                        "Megaparsec",
                        3.08567758149137e22,
                        aliases = listOf("mpc", "megaparsec", "megaparsecs"),
                    ),
                    r("kpc", "kpc", "Kiloparsec", 3.08567758149137e19, aliases = listOf("kiloparsec", "kiloparsecs")),
                    r("pc", "pc", "Parsec", 3.08567758149137e16, aliases = listOf("parsec", "parsecs")),
                    r("ly", "ly", "Light-year", 9.4607304725808e15, aliases = listOf("lightyear", "lightyears")),
                    r("lw", "lw", "Light-week", 181314478598400.0, aliases = listOf("lwk", "lightweek", "lightweeks")),
                    r("ld", "ld", "Light-day", 25902068371200.0, aliases = listOf("lday", "lightday", "lightdays")),
                    r("lh", "lh", "Light-hour", 1079252848800.0, aliases = listOf("lighthour", "lighthours")),
                    r("lmin", "lmin", "Light-minute", 17987547480.0, aliases = listOf("lightminute", "lightminutes")),
                    r("ls", "ls", "Light-second", 299792458.0, aliases = listOf("lightsecond", "lightseconds")),
                    r(
                        "lms",
                        "lms",
                        "Light-millisecond",
                        299792.458,
                        aliases = listOf("lightmillisecond", "lightmilliseconds"),
                    ),
                    r(
                        "lus",
                        "lµs",
                        "Light-microsecond",
                        299.792458,
                        aliases = listOf("lightmicrosecond", "lightmicroseconds"),
                    ),
                    r(
                        "lns",
                        "lns",
                        "Light-nanosecond",
                        0.299792458,
                        aliases = listOf("lightnanosecond", "lightnanoseconds"),
                    ),
                    r(
                        "AU",
                        "AU",
                        "Astronomical unit",
                        1.495978707e11,
                        aliases = listOf("au", "astronomicalunit", "astronomicalunits"),
                    ),
                ),
            ),
            cat(
                "Mass",
                Dimension.MASS,
                listOf(
                    r("tonne", "t", "Tonne", 1000.0),
                    r("kg", "kg", "Kilogram", 1.0),
                    r("g", "g", "Gram", 0.001),
                    r("mg", "mg", "Milligram", 1e-6),
                    r("ug", "µg", "Microgram", 1e-9),
                    r("lb", "lb", "Pound", 0.45359237),
                    r("oz", "oz", "Ounce", 0.028349523125),
                    r("st", "st", "Stone", 6.35029318),
                ),
            ),
            cat(
                "Time",
                Dimension.TIME,
                listOf(
                    r("ns", "ns", "Nanosecond", 1e-9),
                    r("us", "µs", "Microsecond", 1e-6),
                    r("ms", "ms", "Millisecond", 0.001),
                    r("s", "s", "Second", 1.0),
                    r("min", "min", "Minute", 60.0),
                    r("h", "h", "Hour", 3600.0),
                    r("day", "day", "Day", 86400.0),
                    r("wk", "wk", "Week", 604800.0),
                    r("yr", "yr", "Year", 31557600.0),
                ),
            ),
            cat(
                "Temperature",
                Dimension.TEMPERATURE,
                listOf(
                    r("K", "K", "Kelvin", 1.0, offsetK = 0.0, aliases = listOf("k")),
                    r("degC", "°C", "Celsius", 1.0, offsetK = 273.15, aliases = listOf("c")),
                    r("degF", "°F", "Fahrenheit", 5.0 / 9.0, offsetK = 273.15 - 32.0 * 5.0 / 9.0),
                    r("degR", "°R", "Rankine", 5.0 / 9.0, offsetK = 0.0),
                ),
            ),
            cat(
                "Area",
                Dimension.AREA,
                listOf(
                    r("km2", "km²", "Square kilometre", 1e6),
                    r("m2", "m²", "Square metre", 1.0),
                    r("cm2", "cm²", "Square centimetre", 1e-4),
                    r("mm2", "mm²", "Square millimetre", 1e-6),
                    r("ha", "ha", "Hectare", 10000.0),
                    r("acre", "acre", "Acre", 4046.8564224),
                    r("ft2", "ft²", "Square foot", 0.09290304),
                    r("in2", "in²", "Square inch", 0.00064516),
                    r("mi2", "mi²", "Square mile", 2589988.110336),
                ),
            ),
            cat(
                "Volume",
                Dimension.VOLUME,
                listOf(
                    r("m3", "m³", "Cubic metre", 1.0),
                    r("cm3", "cm³", "Cubic centimetre", 1e-6),
                    r("L", "L", "Litre", 0.001, aliases = listOf("l")),
                    r("mL", "mL", "Millilitre", 1e-6, aliases = listOf("ml")),
                    r("gal", "gal", "Gallon (US)", 0.003785411784),
                    r("qt", "qt", "Quart (US)", 9.46352946e-4),
                    r("pt", "pt", "Pint (US)", 4.73176473e-4),
                    r("cup", "cup", "Cup (US)", 2.365882365e-4),
                    r("floz", "fl oz", "Fluid ounce (US)", 2.95735295625e-5),
                    r("ft3", "ft³", "Cubic foot", 0.028316846592),
                    r("in3", "in³", "Cubic inch", 1.6387064e-5),
                ),
            ),
            cat(
                "Speed",
                Dimension.SPEED,
                listOf(
                    r("mps", "m/s", "Metres per second", 1.0),
                    r("kmh", "km/h", "Kilometres per hour", 1.0 / 3.6),
                    r("mph", "mph", "Miles per hour", 0.44704),
                    r("fps", "ft/s", "Feet per second", 0.3048),
                    r("kn", "kn", "Knot", 0.514444),
                ),
            ),
            cat(
                "Data",
                Dimension.INFORMATION,
                listOf(
                    r("bit", "bit", "Bit", 1.0),
                    r("B", "B", "Byte", 8.0),
                    r("kB", "kB", "Kilobyte", 8e3),
                    r("MB", "MB", "Megabyte", 8e6),
                    r("GB", "GB", "Gigabyte", 8e9),
                    r("TB", "TB", "Terabyte", 8e12),
                    r("KiB", "KiB", "Kibibyte", 8.0 * 1024.0),
                    r("MiB", "MiB", "Mebibyte", 8.0 * 1024.0 * 1024.0),
                    r("GiB", "GiB", "Gibibyte", 8.0 * 1024.0 * 1024.0 * 1024.0),
                    r("TiB", "TiB", "Tebibyte", 8.0 * 1024.0 * 1024.0 * 1024.0 * 1024.0),
                    r("kbit", "kbit", "Kilobit", 1e3),
                    r("Mbit", "Mbit", "Megabit", 1e6),
                    r("Gbit", "Gbit", "Gigabit", 1e9),
                ),
            ),
            cat(
                "Energy",
                Dimension.ENERGY,
                listOf(
                    r("J", "J", "Joule", 1.0),
                    r("kJ", "kJ", "Kilojoule", 1000.0),
                    r("MJ", "MJ", "Megajoule", 1e6),
                    r("cal", "cal", "Calorie", 4.184),
                    r("kcal", "kcal", "Kilocalorie", 4184.0),
                    r("Wh", "Wh", "Watt-hour", 3600.0),
                    r("kWh", "kWh", "Kilowatt-hour", 3.6e6),
                    r("eV", "eV", "Electronvolt", 1.602176634e-19),
                    r("BTU", "BTU", "British thermal unit", 1055.05585262),
                    r("erg", "erg", "Erg", 1e-7),
                ),
            ),
            cat(
                "Power",
                Dimension.POWER,
                listOf(
                    r("mW", "mW", "Milliwatt", 0.001),
                    r("W", "W", "Watt", 1.0),
                    r("kW", "kW", "Kilowatt", 1000.0),
                    r("MW", "MW", "Megawatt", 1e6),
                    r("GW", "GW", "Gigawatt", 1e9),
                    r("hp", "hp", "Horsepower", 745.6998715823),
                ),
            ),
            cat(
                "Pressure",
                Dimension.PRESSURE,
                listOf(
                    r("Pa", "Pa", "Pascal", 1.0),
                    r("hPa", "hPa", "Hectopascal", 100.0),
                    r("kPa", "kPa", "Kilopascal", 1000.0),
                    r("MPa", "MPa", "Megapascal", 1e6),
                    r("bar", "bar", "Bar", 1e5),
                    r("mbar", "mbar", "Millibar", 100.0),
                    r("atm", "atm", "Atmosphere", 101325.0),
                    r("psi", "psi", "Pound per square inch", 6894.757293168),
                    r("mmHg", "mmHg", "Millimetre of mercury", 133.322387415),
                    r("torr", "torr", "Torr", 133.32236842105263),
                ),
            ),
            cat(
                "Force",
                Dimension.FORCE,
                listOf(
                    r("N", "N", "Newton", 1.0),
                    r("kN", "kN", "Kilonewton", 1000.0),
                    r("mN", "mN", "Millinewton", 0.001),
                    r("lbf", "lbf", "Pound-force", 4.4482216152605),
                    r("kgf", "kgf", "Kilogram-force", 9.80665),
                    r("dyn", "dyn", "Dyne", 1e-5),
                ),
            ),
            cat(
                "Frequency",
                Dimension.FREQUENCY,
                listOf(
                    r("Hz", "Hz", "Hertz", 1.0),
                    r("kHz", "kHz", "Kilohertz", 1000.0),
                    r("MHz", "MHz", "Megahertz", 1e6),
                    r("GHz", "GHz", "Gigahertz", 1e9),
                ),
            ),
            cat(
                "Current",
                Dimension.CURRENT,
                listOf(
                    r("uA", "µA", "Microampere", 1e-6),
                    r("mA", "mA", "Milliampere", 0.001),
                    r("A", "A", "Ampere", 1.0),
                    r("kA", "kA", "Kiloampere", 1000.0),
                ),
            ),
            cat(
                "Voltage",
                Dimension.VOLTAGE,
                listOf(
                    r("uV", "µV", "Microvolt", 1e-6),
                    r("mV", "mV", "Millivolt", 0.001),
                    r("V", "V", "Volt", 1.0),
                    r("kV", "kV", "Kilovolt", 1000.0),
                ),
            ),
            cat(
                "Resistance",
                Dimension.RESISTANCE,
                listOf(
                    r("mohm", "mΩ", "Milliohm", 0.001),
                    r("ohm", "Ω", "Ohm", 1.0),
                    r("kohm", "kΩ", "Kiloohm", 1000.0),
                    r("Mohm", "MΩ", "Megaohm", 1e6),
                ),
            ),
            cat(
                "Charge",
                Dimension.CHARGE,
                listOf(
                    r("uC", "µC", "Microcoulomb", 1e-6),
                    r("mC", "mC", "Millicoulomb", 0.001),
                    r("C", "C", "Coulomb", 1.0),
                    r("mAh", "mAh", "Milliamp-hour", 3.6),
                    r("Ah", "Ah", "Amp-hour", 3600.0),
                ),
            ),
            cat(
                "Capacitance",
                Dimension.CAPACITANCE,
                listOf(
                    r("pF", "pF", "Picofarad", 1e-12),
                    r("nF", "nF", "Nanofarad", 1e-9),
                    r("uF", "µF", "Microfarad", 1e-6),
                    r("mF", "mF", "Millifarad", 0.001),
                    r("F", "F", "Farad", 1.0),
                ),
            ),
            cat(
                "Amount",
                Dimension.AMOUNT,
                listOf(
                    r("umol", "µmol", "Micromole", 1e-6),
                    r("mmol", "mmol", "Millimole", 0.001),
                    r("mol", "mol", "Mole", 1.0),
                    r("kmol", "kmol", "Kilomole", 1000.0),
                ),
            ),
            cat(
                "Angle",
                Dimension.NONE,
                listOf(
                    r("rad", "rad", "Radian", 1.0),
                    r("deg", "°", "Degree", PI / 180.0),
                    r("grad", "grad", "Gradian", PI / 200.0),
                    r("arcmin", "′", "Arcminute", PI / 10800.0),
                    r("arcsec", "″", "Arcsecond", PI / 648000.0),
                    r("rev", "rev", "Revolution", 2 * PI),
                ),
                inEquations = false,
            ),
        )

    /** Case-sensitive lookup for the parser, keyed by every token and alias. */
    val parseTokens: Map<String, UnitDef> =
        buildMap {
            for (category in categories) {
                if (!category.inEquations) continue
                for (unit in category.units) {
                    for (key in listOf(unit.token) + unit.aliases) {
                        if (key.lowercase() in RESERVED) continue
                        putIfAbsent(key, unit)
                    }
                }
            }
        }

    /** Units sharing [dimension], to populate the output-unit selector. */
    fun unitsFor(dimension: Dimension): List<UnitDef> =
        categories.flatMap { it.units }.filter { it.dimension == dimension }

    /** A sensible default output unit for [dimension]: the coherent base if present. */
    fun defaultUnitFor(dimension: Dimension): UnitDef? {
        val options = unitsFor(dimension)
        return options.firstOrNull { it.factorToBase == 1.0 && (it.offsetK == null || it.offsetK == 0.0) }
            ?: options.firstOrNull()
    }

    /** Widely-used currencies, surfaced at the top of the currency picker in this order. */
    val CURRENCY_PRIORITY: List<String> =
        listOf("USD", "EUR", "GBP", "JPY", "CNY", "INR", "CAD", "AUD", "CHF", "HKD")

    /** Display names for every ISO 4217 code the rate source returns; unknown codes fall back
     * to the code itself. */
    private val CURRENCY_NAMES: Map<String, String> =
        mapOf(
            "AED" to "UAE Dirham",
            "AFN" to "Afghan Afghani",
            "ALL" to "Albanian Lek",
            "AMD" to "Armenian Dram",
            "ANG" to "Netherlands Antillean Guilder",
            "AOA" to "Angolan Kwanza",
            "ARS" to "Argentine Peso",
            "AUD" to "Australian Dollar",
            "AWG" to "Aruban Florin",
            "AZN" to "Azerbaijani Manat",
            "BAM" to "Bosnia-Herzegovina Convertible Mark",
            "BBD" to "Barbadian Dollar",
            "BDT" to "Bangladeshi Taka",
            "BGN" to "Bulgarian Lev",
            "BHD" to "Bahraini Dinar",
            "BIF" to "Burundian Franc",
            "BMD" to "Bermudan Dollar",
            "BND" to "Brunei Dollar",
            "BOB" to "Bolivian Boliviano",
            "BRL" to "Brazilian Real",
            "BSD" to "Bahamian Dollar",
            "BTN" to "Bhutanese Ngultrum",
            "BWP" to "Botswanan Pula",
            "BYN" to "Belarusian Ruble",
            "BZD" to "Belize Dollar",
            "CAD" to "Canadian Dollar",
            "CDF" to "Congolese Franc",
            "CHF" to "Swiss Franc",
            "CLP" to "Chilean Peso",
            "CNY" to "Chinese Yuan",
            "COP" to "Colombian Peso",
            "CRC" to "Costa Rican Colon",
            "CUP" to "Cuban Peso",
            "CVE" to "Cape Verdean Escudo",
            "CZK" to "Czech Koruna",
            "DJF" to "Djiboutian Franc",
            "DKK" to "Danish Krone",
            "DOP" to "Dominican Peso",
            "DZD" to "Algerian Dinar",
            "EGP" to "Egyptian Pound",
            "ERN" to "Eritrean Nakfa",
            "ETB" to "Ethiopian Birr",
            "EUR" to "Euro",
            "FJD" to "Fijian Dollar",
            "FKP" to "Falkland Islands Pound",
            "FOK" to "Faroese Krona",
            "GBP" to "British Pound",
            "GEL" to "Georgian Lari",
            "GGP" to "Guernsey Pound",
            "GHS" to "Ghanaian Cedi",
            "GIP" to "Gibraltar Pound",
            "GMD" to "Gambian Dalasi",
            "GNF" to "Guinean Franc",
            "GTQ" to "Guatemalan Quetzal",
            "GYD" to "Guyanaese Dollar",
            "HKD" to "Hong Kong Dollar",
            "HNL" to "Honduran Lempira",
            "HRK" to "Croatian Kuna",
            "HTG" to "Haitian Gourde",
            "HUF" to "Hungarian Forint",
            "IDR" to "Indonesian Rupiah",
            "ILS" to "Israeli Shekel",
            "IMP" to "Manx Pound",
            "INR" to "Indian Rupee",
            "IQD" to "Iraqi Dinar",
            "IRR" to "Iranian Rial",
            "ISK" to "Icelandic Krona",
            "JEP" to "Jersey Pound",
            "JMD" to "Jamaican Dollar",
            "JOD" to "Jordanian Dinar",
            "JPY" to "Japanese Yen",
            "KES" to "Kenyan Shilling",
            "KGS" to "Kyrgystani Som",
            "KHR" to "Cambodian Riel",
            "KID" to "Kiribati Dollar",
            "KMF" to "Comorian Franc",
            "KRW" to "South Korean Won",
            "KWD" to "Kuwaiti Dinar",
            "KYD" to "Cayman Islands Dollar",
            "KZT" to "Kazakhstani Tenge",
            "LAK" to "Laotian Kip",
            "LBP" to "Lebanese Pound",
            "LKR" to "Sri Lankan Rupee",
            "LRD" to "Liberian Dollar",
            "LSL" to "Lesotho Loti",
            "LYD" to "Libyan Dinar",
            "MAD" to "Moroccan Dirham",
            "MDL" to "Moldovan Leu",
            "MGA" to "Malagasy Ariary",
            "MKD" to "Macedonian Denar",
            "MMK" to "Myanmar Kyat",
            "MNT" to "Mongolian Tugrik",
            "MOP" to "Macanese Pataca",
            "MRU" to "Mauritanian Ouguiya",
            "MUR" to "Mauritian Rupee",
            "MVR" to "Maldivian Rufiyaa",
            "MWK" to "Malawian Kwacha",
            "MXN" to "Mexican Peso",
            "MYR" to "Malaysian Ringgit",
            "MZN" to "Mozambican Metical",
            "NAD" to "Namibian Dollar",
            "NGN" to "Nigerian Naira",
            "NIO" to "Nicaraguan Cordoba",
            "NOK" to "Norwegian Krone",
            "NPR" to "Nepalese Rupee",
            "NZD" to "New Zealand Dollar",
            "OMR" to "Omani Rial",
            "PAB" to "Panamanian Balboa",
            "PEN" to "Peruvian Sol",
            "PGK" to "Papua New Guinean Kina",
            "PHP" to "Philippine Peso",
            "PKR" to "Pakistani Rupee",
            "PLN" to "Polish Zloty",
            "PYG" to "Paraguayan Guarani",
            "QAR" to "Qatari Riyal",
            "RON" to "Romanian Leu",
            "RSD" to "Serbian Dinar",
            "RUB" to "Russian Ruble",
            "RWF" to "Rwandan Franc",
            "SAR" to "Saudi Riyal",
            "SBD" to "Solomon Islands Dollar",
            "SCR" to "Seychellois Rupee",
            "SDG" to "Sudanese Pound",
            "SEK" to "Swedish Krona",
            "SGD" to "Singapore Dollar",
            "SHP" to "St. Helena Pound",
            "SLE" to "Sierra Leonean Leone",
            "SOS" to "Somali Shilling",
            "SRD" to "Surinamese Dollar",
            "SSP" to "South Sudanese Pound",
            "STN" to "Sao Tome & Principe Dobra",
            "SYP" to "Syrian Pound",
            "SZL" to "Swazi Lilangeni",
            "THB" to "Thai Baht",
            "TJS" to "Tajikistani Somoni",
            "TMT" to "Turkmenistani Manat",
            "TND" to "Tunisian Dinar",
            "TOP" to "Tongan Pa'anga",
            "TRY" to "Turkish Lira",
            "TTD" to "Trinidad & Tobago Dollar",
            "TVD" to "Tuvaluan Dollar",
            "TWD" to "Taiwan Dollar",
            "TZS" to "Tanzanian Shilling",
            "UAH" to "Ukrainian Hryvnia",
            "UGX" to "Ugandan Shilling",
            "USD" to "US Dollar",
            "UYU" to "Uruguayan Peso",
            "UZS" to "Uzbekistani Som",
            "VES" to "Venezuelan Bolivar",
            "VND" to "Vietnamese Dong",
            "VUV" to "Vanuatu Vatu",
            "WST" to "Samoan Tala",
            "XAF" to "Central African CFA Franc",
            "XCD" to "East Caribbean Dollar",
            "XCG" to "Caribbean Guilder",
            "XDR" to "Special Drawing Rights",
            "XOF" to "West African CFA Franc",
            "XPF" to "CFP Franc",
            "YER" to "Yemeni Rial",
            "ZAR" to "South African Rand",
            "ZMW" to "Zambian Kwacha",
            "ZWL" to "Zimbabwean Dollar",
        )

    /**
     * Build the converter's live "Currency" category from [rates] (units of the currency per
     * 1 USD, so USD == 1.0). A currency's [UnitDef.factorToBase] is `1/rate` — its value in
     * USD, the base — which makes the ordinary [UnitDef.toBase]/[UnitDef.fromBase] path convert
     * between any two currencies. Common currencies lead the list; the rest follow
     * alphabetically. Currencies are converter-only, so this category is never `inEquations`.
     * Returns null when [rates] has no usable entries.
     */
    fun currencyCategory(rates: Map<String, Double>): UnitCategory? {
        val usable = rates.filterValues { it.isFinite() && it > 0.0 }
        if (usable.isEmpty()) return null
        val priority = CURRENCY_PRIORITY.filter { it in usable }
        val rest = usable.keys.filter { it !in priority }.sorted()
        val units =
            (priority + rest).map { code ->
                UnitDef(
                    token = code,
                    symbol = code,
                    name = CURRENCY_NAMES[code] ?: code,
                    dimension = Dimension.CURRENCY,
                    factorToBase = 1.0 / usable.getValue(code),
                )
            }
        return UnitCategory("Currency", units, inEquations = false)
    }
}
