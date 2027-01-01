package com.vayunmathur.globalesim.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Pure unit tests for [DataRemainingEstimator] carrier matching, range fallback, and formatting. */
class DataRemainingEstimatorTest {
    private val usRate =
        CountryRate(
            countryCode = "US",
            countryName = "United States",
            pricePerGbUsdCents = 125L,
            networks =
                listOf(
                    CarrierRate("T-Mobile USA", 125L),
                    CarrierRate("AT&T", 150L),
                    CarrierRate("Verizon Wireless", 200L),
                ),
        )

    private val gbRate =
        CountryRate(
            countryCode = "GB",
            countryName = "United Kingdom",
            pricePerGbUsdCents = 95L,
            networks =
                listOf(
                    CarrierRate("Vodafone", 95L),
                    CarrierRate("O2", 110L),
                ),
        )

    private val frFlatRate =
        CountryRate(
            countryCode = "FR",
            countryName = "France",
            pricePerGbUsdCents = 50L,
        )

    private val catalog = listOf(usRate, gbRate, frFlatRate)

    @Test
    fun exactCarrierMatchForTMobileVariants() {
        val variants = listOf("T-Mobile", "T-Mobile US", "T-Mobile US 5G", "T-Mobile 5G UC", "t-mobile lte")
        for (operator in variants) {
            val result =
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 600L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "us", operatorName = operator, mccMnc = "310260"),
                )
            val exact = assertIs<DataRemainingEstimate.ExactCarrier>(result, "operator=$operator")
            assertEquals("US", exact.countryCode)
            assertEquals("T-Mobile USA", exact.carrierName)
            assertEquals(125L, exact.ratePerGbUsdCents)
            assertEquals("4.8 GB", DataRemainingEstimator.formatDataAmount(exact.remainingGb))
            assertEquals(1000L, exact.scaleCents)
            assertEquals(0.6f, exact.progressFraction, 0.001f)
        }
    }

    @Test
    fun exactCarrierMatchForAttVerizonVodafoneAndO2() {
        val att =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 750L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "AT&T Mobility 5G"),
                ),
            )
        assertEquals("AT&T", att.carrierName)
        assertEquals("5.0 GB", DataRemainingEstimator.formatDataAmount(att.remainingGb))

        val verizon =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 1200L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "Verizon 5G UW"),
                ),
            )
        assertEquals("Verizon Wireless", verizon.carrierName)
        assertEquals("6.0 GB", DataRemainingEstimator.formatDataAmount(verizon.remainingGb))
        assertEquals(2000L, verizon.scaleCents)
        assertEquals(0.6f, verizon.progressFraction, 0.001f)

        val vodafone =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 950L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "gb", operatorName = "Vodafone UK 4G"),
                ),
            )
        assertEquals("Vodafone", vodafone.carrierName)
        assertEquals("10.0 GB", DataRemainingEstimator.formatDataAmount(vodafone.remainingGb))

        val o2 =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 110L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "GB", operatorName = "O2 - UK"),
                ),
            )
        assertEquals("O2", o2.carrierName)
        assertEquals("1.0 GB", DataRemainingEstimator.formatDataAmount(o2.remainingGb))
    }

    @Test
    fun countryOnlyRangeFallbackWhenCarrierIsUnmatched() {
        val result =
            DataRemainingEstimator.estimate(
                walletBalanceCents = 1000L,
                rates = catalog,
                activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "Mystery MVNO"),
            )
        val range = assertIs<DataRemainingEstimate.CountryRange>(result)
        assertFalse(range.isFromLocaleFallback)
        assertEquals("United States", range.countryName)
        assertEquals(125L, range.cheapestRatePerGbUsdCents)
        assertEquals(200L, range.highestRatePerGbUsdCents)
        assertEquals("5.0–8.0 GB", DataRemainingEstimator.formatDataRange(range.minRemainingGb, range.maxRemainingGb))
        assertEquals(1.0f, range.progressFraction, 0.001f)
    }

    @Test
    fun flatRateCountryWithoutNetworksProducesSingleCountryEstimate() {
        val result =
            DataRemainingEstimator.estimate(
                walletBalanceCents = 240L,
                rates = catalog,
                activeNetwork = ActiveNetworkInfo(countryIso = "FR", operatorName = "Orange F"),
            )
        val range = assertIs<DataRemainingEstimate.CountryRange>(result)
        assertFalse(range.isFromLocaleFallback)
        assertEquals(50L, range.cheapestRatePerGbUsdCents)
        assertEquals(50L, range.highestRatePerGbUsdCents)
        assertEquals("4.8 GB", DataRemainingEstimator.formatDataRange(range.minRemainingGb, range.maxRemainingGb))
    }

    @Test
    fun zeroBalanceFormatsAsZeroMbAndZeroProgress() {
        val exactZero =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 0L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "T-Mobile"),
                ),
            )
        assertEquals(0.0, exactZero.remainingGb)
        assertEquals("0 MB", DataRemainingEstimator.formatDataAmount(exactZero.remainingGb))
        assertEquals(0f, exactZero.progressFraction)

        val rangeZero =
            assertIs<DataRemainingEstimate.CountryRange>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = -100L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US"),
                ),
            )
        assertEquals(0L, rangeZero.walletBalanceCents)
        assertEquals("0 MB", DataRemainingEstimator.formatDataRange(rangeZero.minRemainingGb, rangeZero.maxRemainingGb))
    }

    @Test
    fun subGbAndMultiGbFormatting() {
        // $0.80 / $1.25 = 0.64 GB -> 640 MB
        val subGb =
            assertIs<DataRemainingEstimate.ExactCarrier>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 80L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "T-Mobile"),
                ),
            )
        assertEquals("640 MB", DataRemainingEstimator.formatDataAmount(subGb.remainingGb))

        // $0.60 / $1.25 = 0.48 GB -> 480 MB
        assertEquals("480 MB", DataRemainingEstimator.formatDataAmount(0.48))
        // Rounds 0.9996 GB up to 1.0 GB instead of "1000 MB"
        assertEquals("1.0 GB", DataRemainingEstimator.formatDataAmount(0.9996))
        // Multi-GB
        assertEquals("4.8 GB", DataRemainingEstimator.formatDataAmount(4.8))
        // Mixed MB-to-GB range
        assertEquals("750 MB–1.2 GB", DataRemainingEstimator.formatDataRange(0.75, 1.2))
        // Sub-GB range
        assertEquals("400–640 MB", DataRemainingEstimator.formatDataRange(0.4, 0.64))
    }

    @Test
    fun localeFallbackWorksWhenNoCellularNetworkIsRegistered() {
        val result =
            DataRemainingEstimator.estimate(
                walletBalanceCents = 1000L,
                rates = catalog,
                activeNetwork = ActiveNetworkInfo(fallbackCountryIso = "US"),
            )
        val range = assertIs<DataRemainingEstimate.CountryRange>(result)
        assertTrue(range.isFromLocaleFallback)
        assertEquals("United States", range.countryName)
        assertEquals("5.0–8.0 GB", DataRemainingEstimator.formatDataRange(range.minRemainingGb, range.maxRemainingGb))
    }

    @Test
    fun missingRatesAndUnmatchedCountryReturnUnavailable() {
        val noRates =
            assertIs<DataRemainingEstimate.Unavailable>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 1000L,
                    rates = emptyList(),
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "T-Mobile"),
                ),
            )
        assertFalse(noRates.hasRates)

        val unknownCountry =
            assertIs<DataRemainingEstimate.Unavailable>(
                DataRemainingEstimator.estimate(
                    walletBalanceCents = 1000L,
                    rates = catalog,
                    activeNetwork = ActiveNetworkInfo(countryIso = "ZZ", fallbackCountryIso = "YY"),
                ),
            )
        assertTrue(unknownCountry.hasRates)
    }
}
