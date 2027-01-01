package com.vayunmathur.fooddelivery.network

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URLEncoder

/** Typed failure categories decoded from the first-party `/food/v1/` proxy. */
sealed interface FoodError {
    /** Connectivity, timeout, or upstream transport failure. */
    data class Transport(
        val message: String,
    ) : FoodError

    /** Server or upstream rate limit, with optional retry delay in milliseconds. */
    data class RateLimited(
        val retryAfterMs: Long?,
    ) : FoodError

    /** HTTP non-2xx response without a more specific domain error code. */
    data class Http(
        val status: Int,
        val message: String,
    ) : FoodError

    /** Response body could not be decoded or local inputs failed validation. */
    data class Malformed(
        val message: String,
    ) : FoodError

    /** Merchant or capability is unsupported; caller may fall back to [continueUrl]. */
    data class Unsupported(
        val message: String,
        val continueUrl: String?,
    ) : FoodError

    /** Structured server-side error envelope with [code] and human-readable [message]. */
    data class Server(
        val code: String,
        val message: String,
    ) : FoodError
}

/** Human-readable error message suitable for UI banners and messages. */
fun FoodError.displayMessage(): String =
    when (this) {
        is FoodError.Transport -> message.ifBlank { "Couldn't reach the food service." }
        is FoodError.RateLimited -> "Too many requests. Please try again shortly."
        is FoodError.Http -> message.ifBlank { "Service returned HTTP $status." }
        is FoodError.Malformed -> message.ifBlank { "Unexpected server response." }
        is FoodError.Unsupported -> message.ifBlank { "Checkout is unavailable for this restaurant." }
        is FoodError.Server -> message.ifBlank { "The restaurant couldn't process this request." }
    }

/** Exception wrapping a typed [FoodError] inside `Result.failure`. */
class FoodBackendException(
    val error: FoodError,
) : Exception(error.displayMessage())

/**
 * The sole network surface of `:fooddelivery`.
 *
 * All UCP food discovery, menu loading, modifier lookup, checkout session creation, order
 * status polling, and image proxying run behind `https://api.maproj.org/food/v1/`; the
 * client never contacts third-party restaurant, aggregator, or payment hosts directly.
 */
interface FoodBackend {
    suspend fun search(request: FoodSearchRequest): Result<FoodSearchResponse>

    suspend fun getEstablishment(id: String): Result<FoodEstablishmentMenuResponse>

    suspend fun getDishModifiers(
        establishmentId: String,
        dishId: String,
    ): Result<FoodDishModifiersResponse>

    suspend fun createCheckoutSession(request: FoodCheckoutSessionRequest): Result<FoodCheckoutSession>

    suspend fun getOrderStatus(sessionId: String): Result<FoodOrderStatus>
}

/** Raw HTTP response handed back by [FoodHttpBackend.request]. */
internal data class FoodRawResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>>,
    val retryAfter: String?,
)

/** Production HTTP implementation of [FoodBackend] over `:library:network`'s [NetworkClient]. */
object FoodHttpBackend : FoodBackend {
    internal const val DEFAULT_BASE = "https://api.maproj.org/food/v1"

    private const val TAG = "FoodHttpBackend"
    private const val CALL_TIMEOUT_MS = 45_000L
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 30_000L
    private const val MAX_QUANTITY = 99
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val MILLIS_PER_SECOND = 1_000L
    private val VALID_MODES = setOf("delivery", "pickup")

    internal val json =
        Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

    /**
     * Base URL seam: production uses [DEFAULT_BASE]; loopback HTTP tests override
     * this to `http://127.0.0.1:<port>/food/v1`.
     */
    internal var baseUrl: String = DEFAULT_BASE

    internal var request: suspend (
        method: String,
        url: String,
        body: String?,
    ) -> FoodRawResponse = ::executeViaNetworkClient

    internal suspend fun executeViaNetworkClient(
        method: String,
        url: String,
        body: String?,
    ): FoodRawResponse {
        val response =
            withTimeout(CALL_TIMEOUT_MS) {
                NetworkClient.execute(
                    url = url,
                    method = method,
                    headers =
                        mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json",
                        ),
                    body = body,
                    followRedirects = false,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                )
            }
        return FoodRawResponse(
            status = response.status,
            body = response.text,
            headers = response.headers,
            retryAfter = response.header("Retry-After"),
        )
    }

    override suspend fun search(request: FoodSearchRequest): Result<FoodSearchResponse> =
        catching {
            val payload = json.encodeToString(request)
            post("$baseUrl/search", payload).parse()
        }

    override suspend fun getEstablishment(id: String): Result<FoodEstablishmentMenuResponse> =
        catching {
            require(id.isNotBlank()) { "Invalid establishment id" }
            get("$baseUrl/establishments/${id.encodeSegment()}").parse()
        }

    override suspend fun getDishModifiers(
        establishmentId: String,
        dishId: String,
    ): Result<FoodDishModifiersResponse> =
        catching {
            require(establishmentId.isNotBlank() && dishId.isNotBlank()) { "Invalid modifier request" }
            val url =
                "$baseUrl/establishments/${establishmentId.encodeSegment()}" +
                    "/dishes/${dishId.encodeSegment()}/modifiers"
            get(url).parse()
        }

    override suspend fun createCheckoutSession(request: FoodCheckoutSessionRequest): Result<FoodCheckoutSession> =
        catching {
            require(request.establishmentId.isNotBlank()) { "Invalid establishment id" }
            require(request.fulfillmentMode in VALID_MODES) { "Invalid fulfillment mode" }
            require(request.lineItems.isNotEmpty()) { "Checkout requires at least one item" }
            require(
                request.lineItems.all { line ->
                    line.dishId.isNotBlank() && line.quantity in 1..MAX_QUANTITY
                },
            ) { "Invalid checkout line item" }
            post("$baseUrl/checkout-sessions", json.encodeToString(request)).parse()
        }

    override suspend fun getOrderStatus(sessionId: String): Result<FoodOrderStatus> =
        catching {
            require(sessionId.isNotBlank()) { "Invalid session id" }
            get("$baseUrl/orders/${sessionId.encodeSegment()}/status").parse()
        }

    internal fun resetForTest() {
        baseUrl = DEFAULT_BASE
        request = ::executeViaNetworkClient
    }

    private suspend fun get(url: String): FoodRawResponse = request("GET", url, null)

    private suspend fun post(
        url: String,
        body: String,
    ): FoodRawResponse = request("POST", url, body)

    private inline fun <reified T> FoodRawResponse.parse(): T {
        checkStatus()
        return runCatching { json.decodeFromString<T>(body) }
            .getOrElse {
                throw FoodBackendException(FoodError.Malformed("Unexpected server response."))
            }
    }

    private fun failStatus(error: FoodError): Nothing = throw FoodBackendException(error)

    private fun FoodRawResponse.checkStatus() {
        if (status in HTTP_OK_MIN..HTTP_OK_MAX) return
        val envelope = runCatching { json.decodeFromString<FoodErrorEnvelope>(body) }.getOrNull()?.error
        if (envelope != null && (envelope.code.isNotBlank() || envelope.message.isNotBlank())) {
            failStatus(mapEnvelope(envelope, status, retryAfter))
        }
        if (status == HTTP_TOO_MANY_REQUESTS) {
            failStatus(FoodError.RateLimited(retryAfter?.toLongOrNull()?.times(MILLIS_PER_SECOND)))
        }
        failStatus(FoodError.Http(status, ""))
    }

    private fun mapEnvelope(
        envelope: FoodErrorBody,
        status: Int,
        retryAfter: String?,
    ): FoodError =
        when (envelope.code) {
            "transport" -> FoodError.Transport(envelope.message.ifBlank { "Couldn't reach the restaurant." })
            "rate_limited" ->
                FoodError.RateLimited(
                    envelope.retryAfterMs ?: retryAfter?.toLongOrNull()?.times(MILLIS_PER_SECOND),
                )
            "http", "not_found" -> FoodError.Http(status, envelope.message)
            "malformed" -> FoodError.Malformed(envelope.message.ifBlank { "Unexpected restaurant response." })
            "rpc" -> FoodError.Server("rpc", envelope.message.ifBlank { "Restaurant couldn't process request." })
            "unsupported" ->
                FoodError.Unsupported(
                    envelope.message.ifBlank { "Checkout is unavailable for this restaurant." },
                    envelope.continueUrl,
                )
            "uncertain" ->
                FoodError.Transport("Checkout status unknown. Check Orders before retrying.")
            else -> FoodError.Server(envelope.code, envelope.message)
        }

    @Suppress("TooGenericExceptionCaught") // Network boundary maps any transport failure into Result.failure.
    private suspend fun <T> catching(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(FoodBackendException(FoodError.Transport("Request timed out.")))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: FoodBackendException) {
            Result.failure(error)
        } catch (invalid: IllegalArgumentException) {
            Result.failure(FoodBackendException(FoodError.Malformed(invalid.message ?: "Invalid request.")))
        } catch (error: Exception) {
            runCatching { Log.status(TAG, "food backend request failed: ${error::class.simpleName}") }
            Result.failure(FoodBackendException(FoodError.Transport("Couldn't reach the food service.")))
        }
}

/** Test seam for substituting a fake [FoodBackend] across UI, intents, and service tests. */
internal var foodBackendForTest: FoodBackend? = null

internal fun foodBackend(): FoodBackend = foodBackendForTest ?: FoodHttpBackend

internal fun String.encodeSegment(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
