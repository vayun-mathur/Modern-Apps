package com.vayunmathur.library.network

import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * Minimal Stripe PaymentIntent projection returned by [StripeClient.retrievePaymentIntent].
 * Carries no secret fields; safe to log.
 */
@Serializable
data class StripePaymentIntent(
    val id: String = "",
    val amount: Long = 0L,
    val currency: String = "",
    val status: String = "",
)

/**
 * Pure-Kotlin Stripe PaymentIntent REST helper backed by [NetworkClient].
 *
 * Uses only the publishable key (`pk_...`) and PaymentIntent `client_secret`
 * (`pi_..._secret_...`) for read-only intent lookup; card entry and confirmation
 * stay inside Stripe.js v3 Elements so raw card data never touches app code.
 */
object StripeClient {
    private const val TAG = "StripeClient"
    private const val API_BASE = "https://api.stripe.com/v1"
    private val PUBLISHABLE_KEY_PATTERN = Regex("^pk_(?:live|test)_[A-Za-z0-9_]+$")
    private val CLIENT_SECRET_PATTERN = Regex("^(pi_[A-Za-z0-9]+)_secret_[A-Za-z0-9]+$")

    /** Test seam: replaces the underlying HTTP GET transport in unit tests. */
    internal var transport: suspend (url: String, headers: Map<String, String>) -> SimpleResponse = { url, headers ->
        NetworkClient.performRequest(url = url, method = "GET", headers = headers)
    }

    /** True when [key] is a syntactically valid Stripe publishable key (`pk_live_…` or `pk_test_…`). */
    fun isValidPublishableKey(key: String): Boolean = PUBLISHABLE_KEY_PATTERN.matches(key)

    /** Extracts the PaymentIntent id (`pi_…`) from a valid `pi_…_secret_…` client secret, or null. */
    fun parsePaymentIntentId(clientSecret: String): String? =
        CLIENT_SECRET_PATTERN.matchEntire(clientSecret)?.groupValues?.get(1)

    /**
     * Retrieves a Stripe PaymentIntent over [NetworkClient] using its [clientSecret] and
     * [publishableKey]. Returns null on invalid inputs, transport failure, non-2xx HTTP status,
     * or malformed JSON. Never logs [clientSecret].
     */
    suspend fun retrievePaymentIntent(
        clientSecret: String,
        publishableKey: String,
    ): StripePaymentIntent? {
        val intentId = parsePaymentIntentId(clientSecret) ?: return null
        if (!isValidPublishableKey(publishableKey)) return null
        val url = "$API_BASE/payment_intents/$intentId?client_secret=$clientSecret"
        val headers =
            mapOf(
                "Authorization" to "Bearer $publishableKey",
                "Accept" to "application/json",
            )
        return try {
            val response = transport(url, headers)
            if (!response.isSuccess) {
                Log.debug(TAG, "PaymentIntent lookup returned HTTP ${response.status}")
                null
            } else {
                NetworkClient.jsonConfig.decodeFromString(StripePaymentIntent.serializer(), response.body)
            }
        } catch (expected: IOException) {
            Log.debug(TAG, "PaymentIntent lookup IO failure", expected)
            null
        } catch (expected: SerializationException) {
            Log.debug(TAG, "PaymentIntent lookup JSON failure", expected)
            null
        } catch (expected: IllegalArgumentException) {
            Log.debug(TAG, "PaymentIntent lookup argument failure", expected)
            null
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "PaymentIntent lookup state failure", expected)
            null
        }
    }
}
