package com.vayunmathur.calculator.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.StaticMirror
import kotlinx.serialization.Serializable

/**
 * Live currency exchange rates published hourly to Cloudflare R2 at
 * `static.maproj.org/rates/v1/currency.json`. Rates are "units of the currency per 1
 * [base]" (base is USD, so USD == 1.0), which is exactly the `factorToBase` inverse the
 * converter needs — see [UnitRegistry.currencyCategory].
 */
object CurrencyApi {
    private const val STATIC_PATH = "/rates/v1/currency.json"

    internal var baseUrlOverride: String? = null

    internal val ratesUrl: String get() = (baseUrlOverride ?: StaticMirror.BASE) + STATIC_PATH

    suspend fun rates(): CurrencyRatesDto = NetworkClient.getJson(ratesUrl)
}

@Serializable
/** Exchange-rate payload from the currency proxy: rates per one [base] unit. */
data class CurrencyRatesDto(
    val base: String = "USD",
    val updated: Long = 0L,
    val rates: Map<String, Double> = emptyMap(),
)
