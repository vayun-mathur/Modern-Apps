package com.vayunmathur.calculator.util

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.vayunmathur.calculator.data.CalculatorPrefs
import com.vayunmathur.calculator.network.CurrencyRatesDto
import com.vayunmathur.calculator.platform.CalculatorViewModel
import com.vayunmathur.calculator.platform.UnitConverterTab
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Verifies offline currency-rate persistence across ViewModel restarts and non-throwing
 * JSON codec recovery in [CalculatorPrefs].
 */
@RunWith(RobolectricTestRunner::class)
class CurrencyOfflineCacheTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        runCatching { WorkManagerTestInitHelper.initializeTestWorkManager(app) }
    }

    @Test fun codecRoundTripsAndRecoversFromMalformedJson() {
        val dto =
            CurrencyRatesDto(
                base = "USD",
                updated = 1_797_155_460L,
                rates = mapOf("USD" to 1.0, "EUR" to 0.92),
            )
        val encoded = CalculatorPrefs.encodeCurrencyRates(dto)
        assertEquals(dto, CalculatorPrefs.decodeCurrencyRates(encoded))
        assertNull(CalculatorPrefs.decodeCurrencyRates("{not valid json"))
    }

    @Test fun cachesFetchedRatesAndFallsBackOfflineWithOriginalTimestamp() {
        val fetchedUpdatedSecs = 1_797_155_460L
        var persistedRaw: String? = null

        val onlineTab =
            UnitConverterTab(app) {
                CurrencyRatesDto(
                    base = "USD",
                    updated = fetchedUpdatedSecs,
                    rates = mapOf("USD" to 1.0, "EUR" to 0.92, "JPY" to 150.0),
                )
            }.apply {
                cachedRatesReader = { persistedRaw?.let(CalculatorPrefs::decodeCurrencyRates) }
                cachedRatesWriter = { persistedRaw = CalculatorPrefs.encodeCurrencyRates(it) }
            }
        val onlineVm = CalculatorViewModel(app, converter = onlineTab)
        awaitIdleUntil {
            !onlineVm.unitConverterUiState.currencyLoading &&
                onlineVm.unitConverterUiState.currencyUpdatedMillis != null
        }
        assertEquals(fetchedUpdatedSecs * 1_000L, onlineVm.unitConverterUiState.currencyUpdatedMillis)

        val offlineTab =
            UnitConverterTab(app) { throw IOException("offline (test)") }.apply {
                cachedRatesReader = { persistedRaw?.let(CalculatorPrefs::decodeCurrencyRates) }
                cachedRatesWriter = { persistedRaw = CalculatorPrefs.encodeCurrencyRates(it) }
            }
        val offlineVm = CalculatorViewModel(app, converter = offlineTab)
        awaitIdleUntil {
            !offlineVm.unitConverterUiState.currencyLoading &&
                offlineVm.unitConverterUiState.currencyUpdatedMillis != null
        }
        val state = offlineVm.unitConverterUiState
        assertEquals(fetchedUpdatedSecs * 1_000L, state.currencyUpdatedMillis)
        assertEquals(null, state.currencyError)
        assertEquals(
            listOf("USD", "EUR", "JPY"),
            state.categories
                .last()
                .units
                .map { it.token },
        )
    }

    private fun awaitIdleUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(20)
        }
    }
}
