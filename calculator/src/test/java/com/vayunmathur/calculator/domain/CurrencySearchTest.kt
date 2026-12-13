package com.vayunmathur.calculator.domain

import com.vayunmathur.calculator.ui.formatCurrencyUpdatedTimestamp
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CurrencySearchTest {
    private val sampleUnits: List<UnitDef> =
        UnitRegistry
            .currencyCategory(
                mapOf(
                    "USD" to 1.0,
                    "EUR" to 0.92,
                    "GBP" to 0.79,
                    "JPY" to 150.0,
                    "ALL" to 92.0,
                    "ANG" to 1.79,
                    "TRY" to 34.0,
                    "KRW" to 1380.0,
                    "XOF" to 605.0,
                    "XPF" to 110.0,
                ),
            )!!
            .units

    @Test
    fun blankQueryPreservesOriginalOrder() {
        assertEquals(sampleUnits.map { it.token }, CurrencySearch.filter(sampleUnits, "").map { it.token })
        assertEquals(sampleUnits.map { it.token }, CurrencySearch.filter(sampleUnits, "   ").map { it.token })
    }

    @Test
    fun filtersByCurrencyCodeWithExactMatchFirst() {
        val usd = CurrencySearch.filter(sampleUnits, "usd")
        assertEquals("USD", usd.first().token)

        // "ALL" is both Albanian Lek's code and a substring of "Marshall Islands" (USD) / "Wallis" (XPF).
        val all = CurrencySearch.filter(sampleUnits, "all")
        assertEquals("ALL", all.first().token)
    }

    @Test
    fun filtersByCurrencyName() {
        val results = CurrencySearch.filter(sampleUnits, "British Pound")
        assertEquals(listOf("GBP"), results.map { it.token })

        val yen = CurrencySearch.filter(sampleUnits, "yen")
        assertEquals(listOf("JPY"), yen.map { it.token })
    }

    @Test
    fun filtersByCountryAndRegionName() {
        val germany = CurrencySearch.filter(sampleUnits, "Germany")
        assertEquals(listOf("EUR"), germany.map { it.token })

        val us = CurrencySearch.filter(sampleUnits, "United States")
        assertEquals(listOf("USD"), us.map { it.token })

        val uk = CurrencySearch.filter(sampleUnits, "United Kingdom")
        assertEquals(listOf("GBP"), uk.map { it.token })

        val korea = CurrencySearch.filter(sampleUnits, "South Korea")
        assertEquals(listOf("KRW"), korea.map { it.token })
    }

    @Test
    fun foldsDiacriticsForCountrySearch() {
        val curacao = CurrencySearch.filter(sampleUnits, "curacao")
        assertTrue(curacao.any { it.token == "ANG" })

        val turkiye = CurrencySearch.filter(sampleUnits, "turkiye")
        assertEquals(listOf("TRY"), turkiye.map { it.token })

        val cote = CurrencySearch.filter(sampleUnits, "cote d'ivoire")
        assertEquals(listOf("XOF"), cote.map { it.token })
    }

    @Test
    fun noMatchesReturnsEmptyList() {
        assertTrue(CurrencySearch.filter(sampleUnits, "nonexistent-xyz").isEmpty())
    }

    @Test
    fun normalizeUpdatedMillisHandlesSecondsMillisAndNonPositive() {
        assertNull(CurrencySearch.normalizeUpdatedMillis(0L))
        assertNull(CurrencySearch.normalizeUpdatedMillis(-5L))
        assertEquals(1_797_184_366_000L, CurrencySearch.normalizeUpdatedMillis(1_797_184_366L))
        assertEquals(1_797_184_366_000L, CurrencySearch.normalizeUpdatedMillis(1_797_184_366_000L))
    }

    @Test
    fun formatsRelativeAndCalendarTimestamps() {
        // Fixed reference: 2026-12-13T10:00:00Z
        val nowMillis = 1_797_156_000_000L
        val todayMillis = 1_797_155_460_000L // 09:51Z same day
        val yesterdayMillis = todayMillis - 86_400_000L
        val dec11Millis = todayMillis - 2 * 86_400_000L
        val prevYearMillis = 1_765_446_660_000L // 2025-12-11T09:51:00Z

        fun fmt(
            millis: Long,
            is24Hour: Boolean = true,
        ) = formatCurrencyUpdatedTimestamp(
            updatedAtMillis = millis,
            nowMillis = nowMillis,
            todayLabel = "Today",
            yesterdayLabel = "Yesterday",
            is24Hour = is24Hour,
            zone = TimeZone.UTC,
            locale = Locale.US,
        )

        assertEquals("Today, 09:51", fmt(todayMillis, is24Hour = true))
        assertEquals("Today, 9:51 AM", fmt(todayMillis, is24Hour = false))
        assertEquals("Yesterday, 09:51", fmt(yesterdayMillis))
        assertEquals("Dec 11, 09:51", fmt(dec11Millis))
        assertEquals("Dec 11, 2025, 09:51", fmt(prevYearMillis))
    }
}
