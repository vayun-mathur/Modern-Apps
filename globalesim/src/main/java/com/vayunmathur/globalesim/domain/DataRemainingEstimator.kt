package com.vayunmathur.globalesim.domain

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Snapshot of the currently registered cellular network detected on-device.
 * Pure value type — carries no ICCID, SIM ID, or other sensitive identifiers.
 */
data class ActiveNetworkInfo(
    val countryIso: String? = null,
    val operatorName: String? = null,
    val mccMnc: String? = null,
    val isExactEsimMatch: Boolean = false,
    val isMultiSim: Boolean = false,
    val hasPhoneStatePermission: Boolean = false,
    val fallbackCountryIso: String? = null,
)

/** Per-carrier rate entry inside a [CountryRate]. */
data class CarrierRate(
    val operator: String,
    val pricePerGbUsdCents: Long,
)

/** Per-country rate catalog entry used for pure remaining-data estimation. */
data class CountryRate(
    val countryCode: String,
    val countryName: String,
    val pricePerGbUsdCents: Long,
    val networks: List<CarrierRate> = emptyList(),
)

/** Result of estimating remaining eSIM data for a wallet balance and active network. */
sealed interface DataRemainingEstimate {
    /** Non-negative wallet balance in USD cents used for this estimate. */
    val walletBalanceCents: Long

    /** Reference balance tier in USD cents used to scale [progressFraction]. */
    val scaleCents: Long

    /** Determinate gauge fill in `[0f, 1f]` relative to [scaleCents]. */
    val progressFraction: Float

    /** Exact country and carrier match against the live cellular network. */
    data class ExactCarrier(
        override val walletBalanceCents: Long,
        override val scaleCents: Long,
        override val progressFraction: Float,
        val countryCode: String,
        val countryName: String,
        val carrierName: String,
        val ratePerGbUsdCents: Long,
        val remainingGb: Double,
        val isExactEsimMatch: Boolean,
    ) : DataRemainingEstimate

    /** Country matched from live cellular registration or device locale fallback. */
    data class CountryRange(
        override val walletBalanceCents: Long,
        override val scaleCents: Long,
        override val progressFraction: Float,
        val countryCode: String,
        val countryName: String,
        val minRemainingGb: Double,
        val maxRemainingGb: Double,
        val cheapestRatePerGbUsdCents: Long,
        val highestRatePerGbUsdCents: Long,
        val detectedOperatorName: String? = null,
        val isFromLocaleFallback: Boolean = false,
    ) : DataRemainingEstimate

    /** No matching cellular network or locale country in the loaded rate catalog. */
    data class Unavailable(
        override val walletBalanceCents: Long,
        override val scaleCents: Long,
        override val progressFraction: Float,
        val hasRates: Boolean,
    ) : DataRemainingEstimate
}

/**
 * Pure carrier-matching and remaining-data estimation math.
 *
 * All money values are integer USD cents (`100` cents = `$1.00`), and data
 * sizes use standard telecom decimal units (`1 GB = 1000 MB`).
 */
object DataRemainingEstimator {
    private const val FIRST_TIER_CENTS = 1000L
    private const val TOP_TIER_CENTS = 2000L
    private const val MB_PER_GB = 1000.0
    private const val MB_PER_GB_LONG = 1000L
    private const val TENTHS_PER_GB = 10.0
    private const val TENTHS_DIVISOR = 10L
    private const val MIN_FUZZY_MATCH_LEN = 3
    private const val ISO2_LEN = 2

    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")

    private val TRAILING_NOISE_TOKENS =
        setOf(
            "5g",
            "5guc",
            "5guw",
            "4g",
            "lte",
            "3g",
            "2g",
            "uc",
            "uw",
            "nr",
            "volte",
            "gsm",
            "umts",
            "hspa",
            "cdma",
            "plus",
            "wireless",
            "mobility",
            "communications",
            "communication",
            "corporation",
            "corp",
            "inc",
            "ltd",
            "limited",
            "llc",
            "plc",
            "telecom",
            "telecommunications",
            "usa",
            "us",
            "uk",
            "de",
            "fr",
            "jp",
            "ae",
            "ca",
            "au",
        )

    /**
     * Estimate remaining data for [walletBalanceCents] given the loaded [rates]
     * and on-device [activeNetwork].
     */
    fun estimate(
        walletBalanceCents: Long,
        rates: List<CountryRate>,
        activeNetwork: ActiveNetworkInfo,
    ): DataRemainingEstimate {
        val safeBalance = walletBalanceCents.coerceAtLeast(0L)
        val scaleCents = balanceScaleCents(safeBalance)
        val progress = (safeBalance.toFloat() / scaleCents.toFloat()).coerceIn(0f, 1f)

        if (rates.isEmpty()) {
            return DataRemainingEstimate.Unavailable(
                walletBalanceCents = safeBalance,
                scaleCents = scaleCents,
                progressFraction = progress,
                hasRates = false,
            )
        }

        val cellularCountry = findCountry(rates, activeNetwork.countryIso)
        if (cellularCountry != null) {
            return estimateForCellularCountry(
                safeBalance = safeBalance,
                scaleCents = scaleCents,
                progress = progress,
                country = cellularCountry,
                activeNetwork = activeNetwork,
            )
        }

        val localeCountry = findCountry(rates, activeNetwork.fallbackCountryIso)
        if (localeCountry != null) {
            return estimateForCountryRange(
                safeBalance = safeBalance,
                scaleCents = scaleCents,
                progress = progress,
                country = localeCountry,
                detectedOperatorName = null,
                isFromLocaleFallback = true,
            )
        }

        return DataRemainingEstimate.Unavailable(
            walletBalanceCents = safeBalance,
            scaleCents = scaleCents,
            progressFraction = progress,
            hasRates = true,
        )
    }

    /** Reference balance tier (`$10` up to `$10`, `$20` above `$10`). */
    fun balanceScaleCents(walletBalanceCents: Long): Long =
        if (walletBalanceCents <= FIRST_TIER_CENTS) FIRST_TIER_CENTS else TOP_TIER_CENTS

    /**
     * Normalize an operator name to a compact lowercase key by stripping
     * punctuation, whitespace, and trailing technology/corporate/country suffixes
     * (e.g., `"T-Mobile US 5G"` and `"T-Mobile USA"` both normalize to `"tmobile"`).
     */
    fun normalizeOperatorName(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return ""
        // Keep ampersands glued inside acronyms like "AT&T" before splitting.
        val withoutAmpersand = cleaned.replace("&", "")
        val tokens =
            NON_ALNUM_REGEX
                .split(withoutAmpersand)
                .filter { it.isNotEmpty() }
                .toMutableList()
        while (tokens.size > 1 && tokens.last() in TRAILING_NOISE_TOKENS) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(separator = "")
    }

    /** Match a detected [operatorName] against a country's [networks], or null if ambiguous/absent. */
    fun matchCarrier(
        operatorName: String?,
        networks: List<CarrierRate>,
    ): CarrierRate? {
        val raw = operatorName?.trim().orEmpty()
        if (raw.isEmpty() || networks.isEmpty()) return null
        val target = normalizeOperatorName(raw)
        if (target.isEmpty()) return null

        val valid = networks.filter { it.pricePerGbUsdCents > 0L }
        if (valid.isEmpty()) return null

        val indexed = valid.map { it to normalizeOperatorName(it.operator) }.filter { it.second.isNotEmpty() }
        indexed.firstOrNull { (_, key) -> key == target }?.let { return it.first }

        if (target.length < MIN_FUZZY_MATCH_LEN) return null

        val fuzzyMatches =
            indexed.filter { (_, key) ->
                key.length >= MIN_FUZZY_MATCH_LEN &&
                    (target.startsWith(key) || key.startsWith(target) || target.contains(key) || key.contains(target))
            }
        return if (fuzzyMatches.size == 1) {
            fuzzyMatches.first().first
        } else {
            null
        }
    }

    /**
     * Format a remaining data amount cleanly: `"0 MB"` for zero, integer MB
     * when under 1 GB (e.g., `"640 MB"`), and 1-decimal GB at or above 1 GB
     * (e.g., `"4.8 GB"`).
     */
    fun formatDataAmount(remainingGb: Double): String {
        if (!remainingGb.isFinite() || remainingGb <= 0.0) return "0 MB"
        val mb = (remainingGb * MB_PER_GB).roundToLong()
        if (mb < 1L) return "< 1 MB"
        if (mb < MB_PER_GB_LONG) return "$mb MB"
        val tenths = (remainingGb * TENTHS_PER_GB).roundToLong()
        return "${tenths / TENTHS_DIVISOR}.${tenths % TENTHS_DIVISOR} GB"
    }

    /**
     * Format an honest `[minGb, maxGb]` range, avoiding duplicate units when
     * both bounds share MB or GB (e.g., `"4.2–5.6 GB"`, `"480–640 MB"`, or
     * `"750 MB–1.2 GB"`). Collapses to a single value when both format identically.
     */
    fun formatDataRange(
        minGb: Double,
        maxGb: Double,
    ): String {
        val low = minOf(minGb, maxGb)
        val high = maxOf(minGb, maxGb)
        val lowStr = formatDataAmount(low)
        val highStr = formatDataAmount(high)
        if (lowStr == highStr) return lowStr
        if (lowStr.endsWith(" GB") && highStr.endsWith(" GB")) {
            return "${lowStr.removeSuffix(" GB")}–$highStr"
        }
        if (lowStr.endsWith(" MB") && highStr.endsWith(" MB") && !lowStr.startsWith("<")) {
            return "${lowStr.removeSuffix(" MB")}–$highStr"
        }
        return "$lowStr–$highStr"
    }

    private fun findCountry(
        rates: List<CountryRate>,
        iso: String?,
    ): CountryRate? {
        val normalized = iso?.trim()?.takeIf { it.length == ISO2_LEN }?.uppercase(Locale.ROOT) ?: return null
        return rates.firstOrNull { it.countryCode.equals(normalized, ignoreCase = true) }
    }

    private fun estimateForCellularCountry(
        safeBalance: Long,
        scaleCents: Long,
        progress: Float,
        country: CountryRate,
        activeNetwork: ActiveNetworkInfo,
    ): DataRemainingEstimate {
        val matchedCarrier = matchCarrier(activeNetwork.operatorName, country.networks)
        if (matchedCarrier != null) {
            val remainingGb = safeBalance.toDouble() / matchedCarrier.pricePerGbUsdCents.toDouble()
            return DataRemainingEstimate.ExactCarrier(
                walletBalanceCents = safeBalance,
                scaleCents = scaleCents,
                progressFraction = progress,
                countryCode = country.countryCode.uppercase(Locale.ROOT),
                countryName = country.countryName,
                carrierName = matchedCarrier.operator,
                ratePerGbUsdCents = matchedCarrier.pricePerGbUsdCents,
                remainingGb = remainingGb,
                isExactEsimMatch = activeNetwork.isExactEsimMatch,
            )
        }
        return estimateForCountryRange(
            safeBalance = safeBalance,
            scaleCents = scaleCents,
            progress = progress,
            country = country,
            detectedOperatorName = activeNetwork.operatorName?.trim()?.takeIf { it.isNotEmpty() },
            isFromLocaleFallback = false,
        )
    }

    private fun estimateForCountryRange(
        safeBalance: Long,
        scaleCents: Long,
        progress: Float,
        country: CountryRate,
        detectedOperatorName: String?,
        isFromLocaleFallback: Boolean,
    ): DataRemainingEstimate {
        val validPrices =
            country.networks
                .map { it.pricePerGbUsdCents }
                .filter { it > 0L }
                .ifEmpty { listOf(country.pricePerGbUsdCents).filter { it > 0L } }
        if (validPrices.isEmpty()) {
            return DataRemainingEstimate.Unavailable(
                walletBalanceCents = safeBalance,
                scaleCents = scaleCents,
                progressFraction = progress,
                hasRates = true,
            )
        }
        val cheapest = validPrices.min()
        val highest = validPrices.max()
        return DataRemainingEstimate.CountryRange(
            walletBalanceCents = safeBalance,
            scaleCents = scaleCents,
            progressFraction = progress,
            countryCode = country.countryCode.uppercase(Locale.ROOT),
            countryName = country.countryName,
            minRemainingGb = safeBalance.toDouble() / highest.toDouble(),
            maxRemainingGb = safeBalance.toDouble() / cheapest.toDouble(),
            cheapestRatePerGbUsdCents = cheapest,
            highestRatePerGbUsdCents = highest,
            detectedOperatorName = detectedOperatorName,
            isFromLocaleFallback = isFromLocaleFallback,
        )
    }
}
