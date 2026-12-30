package com.vayunmathur.library.network

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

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

/** Outcome of confirming a Stripe PaymentIntent over the REST API. */
sealed interface StripeConfirmResult {
    /** PaymentIntent reached `succeeded` or `requires_capture`. */
    data object Succeeded : StripeConfirmResult

    /** PaymentIntent is asynchronously `processing`. */
    data object Processing : StripeConfirmResult

    /**
     * PaymentIntent requires an HTTPS 3DS / bank redirect challenge at [redirectUrl],
     * returning to [returnUrl] when finished. Redacts query strings/fragments in [toString].
     */
    data class RequiresRedirect(
        val redirectUrl: String,
        val returnUrl: String,
    ) : StripeConfirmResult {
        override fun toString(): String =
            "RequiresRedirect(redirectUrl=${redactUrlSensitive(redirectUrl)}, " +
                "returnUrl=${redactUrlSensitive(returnUrl)})"
    }

    /** Confirmation or verification failed with a sanitized user-facing [message]. */
    data class Failed(
        val message: String,
    ) : StripeConfirmResult
}

@Serializable
private data class StripeErrorEnvelope(
    val error: StripeErrorBody? = null,
)

@Serializable
private data class StripeErrorBody(
    val message: String = "",
)

@Serializable
private data class StripePaymentMethodDto(
    val id: String = "",
)

@Serializable
private data class StripeConfirmIntentDto(
    val status: String = "",
    @SerialName("next_action")
    val nextAction: StripeNextActionDto? = null,
    @SerialName("last_payment_error")
    val lastPaymentError: StripeErrorBody? = null,
)

@Serializable
private data class StripeNextActionDto(
    val type: String = "",
    @SerialName("redirect_to_url")
    val redirectToUrl: StripeRedirectToUrlDto? = null,
)

@Serializable
private data class StripeRedirectToUrlDto(
    val url: String = "",
    @SerialName("return_url")
    val returnUrl: String = "",
)

private fun redactUrlSensitive(url: String): String {
    val cutIndex = url.indexOfAny(charArrayOf('?', '#'))
    return if (cutIndex >= 0) "${url.substring(0, cutIndex)}?[REDACTED]" else url
}

/**
 * Pure-Kotlin Stripe PaymentIntent REST client backed by [NetworkClient].
 *
 * Uses only the publishable key (`pk_...`) and PaymentIntent `client_secret`
 * (`pi_..._secret_...`) to create card PaymentMethods, confirm PaymentIntents,
 * handle 3DS redirect verification, and retrieve PaymentIntent status.
 */
object StripeClient {
    const val DEFAULT_RETURN_URL = "https://checkout.maproj.org/stripe-return"

    private const val TAG = "StripeClient"
    private const val API_BASE = "https://api.stripe.com/v1"
    private const val MAX_ERROR_MESSAGE_CHARS = 240
    private const val FALLBACK_ERROR = "Payment failed."
    private const val INVALID_REQUEST_ERROR = "Invalid payment request."
    private const val INVALID_CARD_ERROR = "Invalid card details."
    private const val AUTH_FAILED_ERROR = "Additional authentication could not be completed."
    private const val VERIFY_FAILED_ERROR = "Could not verify payment status."
    private const val MIN_EXP_YEAR = 2000
    private const val MAX_EXP_YEAR = 2100
    private const val HEX_CHARS = "0123456789ABCDEF"

    private val PUBLISHABLE_KEY_PATTERN = Regex("^pk_(?:live|test)_[A-Za-z0-9_]+$")
    private val CLIENT_SECRET_PATTERN = Regex("^(pi_[A-Za-z0-9]+)_secret_[A-Za-z0-9]+$")
    private val PAYMENT_METHOD_ID_PATTERN = Regex("^pm_[A-Za-z0-9_]+$")

    /** Test seam: replaces the underlying HTTP transport in unit tests. */
    internal var transport: suspend (
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ) -> SimpleResponse = { url, method, headers, body ->
        NetworkClient.performRequest(url = url, method = method, headers = headers, body = body)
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
        return try {
            val response = transport(url, "GET", authHeaders(publishableKey, isPost = false), null)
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

    /**
     * Creates a single-use Stripe card PaymentMethod (`POST /v1/payment_methods`) and returns its
     * `pm_…` id. Validates inputs before touching the network and never logs card fields or bodies.
     */
    suspend fun createCardPaymentMethod(
        publishableKey: String,
        card: StripeCardInput,
    ): Result<String> {
        if (!isValidPublishableKey(publishableKey)) {
            return Result.failure(IllegalArgumentException(INVALID_REQUEST_ERROR))
        }
        val digits = StripeCardValidation.cleanNumber(card.number)
        val cvc = card.cvc.trim()
        val validCard =
            digits != null &&
                StripeCardValidation.passesLuhn(digits) &&
                card.expMonth in 1..12 &&
                card.expYear in MIN_EXP_YEAR..MAX_EXP_YEAR &&
                cvc.length in 3..4 &&
                cvc.all { it in '0'..'9' }
        if (!validCard || digits == null) {
            return Result.failure(IllegalArgumentException(INVALID_CARD_ERROR))
        }

        val params =
            buildList {
                add("type" to "card")
                add("card[number]" to digits)
                add("card[exp_month]" to card.expMonth.toString())
                add("card[exp_year]" to card.expYear.toString())
                add("card[cvc]" to cvc)
                val postal = card.postalCode?.trim()?.takeIf { it.isNotEmpty() }
                if (postal != null) {
                    add("billing_details[address][postal_code]" to postal)
                }
            }
        val body = encodeFormBody(params)
        return try {
            val response =
                transport(
                    "$API_BASE/payment_methods",
                    "POST",
                    authHeaders(publishableKey, isPost = true),
                    body,
                )
            if (!response.isSuccess) {
                Log.debug(TAG, "PaymentMethod creation returned HTTP ${response.status}")
                Result.failure(IOException(extractStripeError(response.body)))
            } else {
                val dto = NetworkClient.jsonConfig.decodeFromString(StripePaymentMethodDto.serializer(), response.body)
                if (PAYMENT_METHOD_ID_PATTERN.matches(dto.id)) {
                    Result.success(dto.id)
                } else {
                    Log.debug(TAG, "PaymentMethod response carried malformed id")
                    Result.failure(IOException(FALLBACK_ERROR))
                }
            }
        } catch (expected: IOException) {
            Log.debug(TAG, "PaymentMethod creation IO failure: ${expected.javaClass.simpleName}")
            Result.failure(IOException(FALLBACK_ERROR))
        } catch (expected: SerializationException) {
            Log.debug(TAG, "PaymentMethod creation JSON failure: ${expected.javaClass.simpleName}")
            Result.failure(IOException(FALLBACK_ERROR))
        } catch (expected: IllegalArgumentException) {
            Log.debug(TAG, "PaymentMethod creation argument failure: ${expected.javaClass.simpleName}")
            Result.failure(IOException(FALLBACK_ERROR))
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "PaymentMethod creation state failure: ${expected.javaClass.simpleName}")
            Result.failure(IOException(FALLBACK_ERROR))
        }
    }

    /**
     * Confirms a Stripe PaymentIntent (`POST /v1/payment_intents/{id}/confirm`) using an existing
     * `pm_…` [paymentMethodId]. Never logs [clientSecret] or request bodies.
     */
    suspend fun confirmPaymentIntent(
        publishableKey: String,
        clientSecret: String,
        paymentMethodId: String,
        returnUrl: String = DEFAULT_RETURN_URL,
    ): StripeConfirmResult {
        val intentId = parsePaymentIntentId(clientSecret) ?: return StripeConfirmResult.Failed(INVALID_REQUEST_ERROR)
        if (!isValidPublishableKey(publishableKey) ||
            !PAYMENT_METHOD_ID_PATTERN.matches(paymentMethodId) ||
            !isValidHttpsUrl(returnUrl)
        ) {
            return StripeConfirmResult.Failed(INVALID_REQUEST_ERROR)
        }

        val body =
            encodeFormBody(
                listOf(
                    "client_secret" to clientSecret,
                    "payment_method" to paymentMethodId,
                    "return_url" to returnUrl,
                    "use_stripe_sdk" to "false",
                ),
            )
        return try {
            val response =
                transport(
                    "$API_BASE/payment_intents/$intentId/confirm",
                    "POST",
                    authHeaders(publishableKey, isPost = true),
                    body,
                )
            if (!response.isSuccess) {
                Log.debug(TAG, "PaymentIntent confirm returned HTTP ${response.status}")
                StripeConfirmResult.Failed(extractStripeError(response.body))
            } else {
                val dto = NetworkClient.jsonConfig.decodeFromString(StripeConfirmIntentDto.serializer(), response.body)
                mapConfirmDto(dto, returnUrl)
            }
        } catch (expected: IOException) {
            Log.debug(TAG, "PaymentIntent confirm IO failure: ${expected.javaClass.simpleName}")
            StripeConfirmResult.Failed(FALLBACK_ERROR)
        } catch (expected: SerializationException) {
            Log.debug(TAG, "PaymentIntent confirm JSON failure: ${expected.javaClass.simpleName}")
            StripeConfirmResult.Failed(FALLBACK_ERROR)
        } catch (expected: IllegalArgumentException) {
            Log.debug(TAG, "PaymentIntent confirm argument failure: ${expected.javaClass.simpleName}")
            StripeConfirmResult.Failed(FALLBACK_ERROR)
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "PaymentIntent confirm state failure: ${expected.javaClass.simpleName}")
            StripeConfirmResult.Failed(FALLBACK_ERROR)
        }
    }

    /**
     * Validates inputs, creates a card PaymentMethod, and confirms the PaymentIntent in two REST
     * steps matching `stripe-android`'s wire flow.
     */
    suspend fun confirmCardPayment(
        publishableKey: String,
        clientSecret: String,
        card: StripeCardInput,
        returnUrl: String = DEFAULT_RETURN_URL,
    ): StripeConfirmResult {
        if (!isValidPublishableKey(publishableKey) ||
            parsePaymentIntentId(clientSecret) == null ||
            !isValidHttpsUrl(returnUrl)
        ) {
            return StripeConfirmResult.Failed(INVALID_REQUEST_ERROR)
        }
        val paymentMethodResult = createCardPaymentMethod(publishableKey, card)
        val paymentMethodId =
            paymentMethodResult.getOrElse { error ->
                return StripeConfirmResult.Failed(sanitizeErrorMessage(error.message) ?: FALLBACK_ERROR)
            }
        return confirmPaymentIntent(
            publishableKey = publishableKey,
            clientSecret = clientSecret,
            paymentMethodId = paymentMethodId,
            returnUrl = returnUrl,
        )
    }

    /**
     * Polls [retrievePaymentIntent] after a 3DS redirect completes, delaying [pollDelayMs] between
     * attempts only while the intent remains in `requires_action`.
     */
    suspend fun checkPaymentIntentAfterRedirect(
        publishableKey: String,
        clientSecret: String,
        maxAttempts: Int = 5,
        pollDelayMs: Long = 1_000L,
    ): StripeConfirmResult {
        if (!isValidPublishableKey(publishableKey) || parsePaymentIntentId(clientSecret) == null) {
            return StripeConfirmResult.Failed(INVALID_REQUEST_ERROR)
        }
        val attempts = maxAttempts.coerceAtLeast(1)
        for (attempt in 1..attempts) {
            val intent =
                retrievePaymentIntent(clientSecret, publishableKey)
                    ?: return StripeConfirmResult.Failed(VERIFY_FAILED_ERROR)
            when (intent.status) {
                "succeeded", "requires_capture" -> return StripeConfirmResult.Succeeded
                "processing" -> return StripeConfirmResult.Processing
                "requires_action" -> {
                    if (attempt < attempts && pollDelayMs > 0L) {
                        delay(pollDelayMs)
                    }
                }
                else -> return StripeConfirmResult.Failed(FALLBACK_ERROR)
            }
        }
        return StripeConfirmResult.Failed(AUTH_FAILED_ERROR)
    }

    /** Pure UTF-8 `application/x-www-form-urlencoded` encoder (percent-encodes `[` and `]` as well). */
    internal fun encodeFormBody(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (key, value) ->
            "${percentEncodeFormComponent(key)}=${percentEncodeFormComponent(value)}"
        }

    private fun percentEncodeFormComponent(text: String): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return buildString(bytes.size) {
            for (byte in bytes) {
                val code = byte.toInt() and 0xFF
                when {
                    code in 'A'.code..'Z'.code ||
                        code in 'a'.code..'z'.code ||
                        code in '0'.code..'9'.code ||
                        code == '-'.code ||
                        code == '_'.code ||
                        code == '.'.code ||
                        code == '~'.code -> append(code.toChar())
                    code == ' '.code -> append('+')
                    else -> {
                        append('%')
                        append(HEX_CHARS[code ushr 4])
                        append(HEX_CHARS[code and 0x0F])
                    }
                }
            }
        }
    }

    private fun authHeaders(
        publishableKey: String,
        isPost: Boolean,
    ): Map<String, String> =
        if (isPost) {
            mapOf(
                "Authorization" to "Bearer $publishableKey",
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
            )
        } else {
            mapOf(
                "Authorization" to "Bearer $publishableKey",
                "Accept" to "application/json",
            )
        }

    private fun mapConfirmDto(
        dto: StripeConfirmIntentDto,
        fallbackReturnUrl: String,
    ): StripeConfirmResult =
        when (dto.status) {
            "succeeded", "requires_capture" -> StripeConfirmResult.Succeeded
            "processing" -> StripeConfirmResult.Processing
            "requires_action" -> {
                val action = dto.nextAction
                val redirectUrl = action?.redirectToUrl?.url
                if (action?.type == "redirect_to_url" && isValidHttpsUrl(redirectUrl) && redirectUrl != null) {
                    val effectiveReturn =
                        action.redirectToUrl.returnUrl.takeIf { isValidHttpsUrl(it) } ?: fallbackReturnUrl
                    StripeConfirmResult.RequiresRedirect(
                        redirectUrl = redirectUrl,
                        returnUrl = effectiveReturn,
                    )
                } else {
                    StripeConfirmResult.Failed(AUTH_FAILED_ERROR)
                }
            }
            else -> StripeConfirmResult.Failed(sanitizeErrorMessage(dto.lastPaymentError?.message) ?: FALLBACK_ERROR)
        }

    private fun extractStripeError(body: String): String {
        val parsed =
            try {
                NetworkClient.jsonConfig.decodeFromString(StripeErrorEnvelope.serializer(), body)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        return sanitizeErrorMessage(parsed?.error?.message) ?: FALLBACK_ERROR
    }

    private fun sanitizeErrorMessage(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned =
            StripeCardValidation
                .redactCardDigits(raw.filter { !it.isISOControl() })
                .trim()
                .take(MAX_ERROR_MESSAGE_CHARS)
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun isValidHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || url.any { it.isISOControl() }) return false
        val uri =
            try {
                URI(url)
            } catch (_: URISyntaxException) {
                return false
            }
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }
}
