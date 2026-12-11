package com.vayunmathur.shop.network

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.CatalogOptionSelection
import com.vayunmathur.shop.data.CheckoutInputs
import com.vayunmathur.shop.data.MerchantListing
import com.vayunmathur.shop.data.OrderStatusQuery
import com.vayunmathur.shop.data.OrderTracking
import com.vayunmathur.shop.data.UcpCheckout
import com.vayunmathur.shop.data.UcpError
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.data.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URLEncoder

/**
 * The only network surface of the shop app. All UCP behavior (merchant
 * discovery, REST/MCP transport, dated projections, SSRF guards, idempotency
 * ledger, image proxying) lives behind the api.maproj.org shop endpoints; this
 * client sends plain cart/buyer data and decodes display models.
 *
 * Error semantics mirror the former direct-UCP mapping so messages survive
 * the move unchanged: `unsupported` → merchant website; everything else on a
 * write → uncertain (never auto-retried).
 */
interface ShopBackend {
    suspend fun search(
        query: String,
        shop: String? = null,
        limit: Int = 20,
        country: String = "US",
    ): Result<List<UcpProduct>>

    suspend fun getProduct(
        shop: String,
        productId: String,
        variantId: String? = null,
        title: String? = null,
        selectedOptions: List<CatalogOptionSelection> = emptyList(),
    ): Result<UcpProduct>

    suspend fun getProductByHandle(
        shop: String,
        handle: String,
    ): Result<UcpProduct>

    suspend fun createCheckout(
        shop: String,
        lines: List<CartLine>,
        inputs: CheckoutInputs,
        idempotencyKey: String,
    ): Result<UcpCheckout>

    suspend fun getCheckout(
        shop: String,
        sessionId: String,
    ): Result<UcpCheckout>

    suspend fun updateCheckout(
        shop: String,
        sessionId: String,
        lines: List<CartLine>,
        inputs: CheckoutInputs,
        idempotencyKey: String,
    ): Result<UcpCheckout>

    /** Latest tracking per token; tokens without a merchant update yet are omitted. */
    suspend fun orderStatus(orders: List<OrderStatusQuery>): Result<Map<String, OrderTracking>>

    /**
     * Scoped merchant lookup for an opened merchant link. Returns the
     * directory record, or null when the host is unknown (404) so callers
     * fall back to the raw link host. Never throws for a miss.
     */
    suspend fun merchantFor(host: String): Result<MerchantListing?>
}

/** Shop Backend Exception: a ucp error implementation for shop backend exception. */
class ShopBackendException(
    val error: UcpError,
) : Exception(error.toString())

internal object ShopHttpBackend : ShopBackend {
    internal const val BASE = "https://api.maproj.org/shop/v1"
    internal val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    internal var request: suspend (
        method: String,
        url: String,
        body: String?,
    ) -> BackendRawResponse = { method, url, body ->
        // The server holds a search response until its slowest source
        // answers: a full search fans out to directory merchants (8s cap)
        // plus the Shopify Global Catalog, which the server allows 30s
        // (CALL_TIMEOUT) and which takes 10-18s on a cold tail. A 10s read
        // timeout aborted those slow-but-successful searches, so the read
        // budget matches the server's 30s call budget and the coroutine
        // cap leaves room for connect + read back to back.
        val response =
            withTimeout(45_000) {
                NetworkClient.execute(
                    url,
                    method,
                    headers =
                        mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json",
                        ),
                    body = body,
                    followRedirects = false,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 30_000,
                )
            }
        BackendRawResponse(response.status, response.text, response.headers, response.header("Retry-After"))
    }

    override suspend fun search(
        query: String,
        shop: String?,
        limit: Int,
        country: String,
    ): Result<List<UcpProduct>> =
        catching {
            require(query.isNotBlank() && query.length <= MAX_QUERY_LENGTH) { "Invalid query" }
            require(limit in 1..MAX_SEARCH_LIMIT) { "Invalid limit" }
            require(country.matches(Regex("^[A-Z]{2}$"))) { "Invalid country" }
            val url =
                buildString {
                    append("$BASE/search?query=").append(query.encode())
                    append("&limit=").append(limit)
                    append("&country=").append(country)
                    if (!shop.isNullOrBlank()) append("&shop=").append(shop.encode())
                }
            val raw = get(url)
            raw.parse<ShopSearchResponse>().products.map { it.toModel() }
        }

    override suspend fun getProduct(
        shop: String,
        productId: String,
        variantId: String?,
        title: String?,
        selectedOptions: List<CatalogOptionSelection>,
    ): Result<UcpProduct> =
        catching {
            require(shop.isNotBlank() && productId.isNotBlank()) { "Invalid product request" }
            val url =
                buildString {
                    append("$BASE/product?shop=").append(shop.encode())
                    append("&id=").append(productId.encode())
                    if (!variantId.isNullOrBlank()) append("&variant=").append(variantId.encode())
                    if (!title.isNullOrBlank()) append("&title=").append(title.encode())
                    if (selectedOptions.isNotEmpty()) {
                        val selected =
                            selectedOptions.map {
                                ShopCatalogOption(it.name, it.label, it.id)
                            }
                        append("&selected=").append(json.encodeToString(selected).encode())
                    }
                }
            get(url).parse<ShopProductResponse>().product.toModel()
        }

    override suspend fun getProductByHandle(
        shop: String,
        handle: String,
    ): Result<UcpProduct> =
        catching {
            require(shop.isNotBlank() && handle.isNotBlank()) { "Invalid product request" }
            val url = "$BASE/product?shop=${shop.encode()}&handle=${handle.encode()}"
            get(url).parse<ShopProductResponse>().product.toModel()
        }

    override suspend fun createCheckout(
        shop: String,
        lines: List<CartLine>,
        inputs: CheckoutInputs,
        idempotencyKey: String,
    ): Result<UcpCheckout> =
        catching {
            checkLines(lines, shop)
            require(idempotencyKey.isNotBlank()) { "Invalid idempotency key" }
            require(idempotencyKey.length <= MAX_IDEMPOTENCY_KEY_LENGTH) { "Invalid idempotency key" }
            val request =
                ShopCreateCheckoutRequest(
                    shop,
                    lines.map { it.toRequestLine() },
                    inputs.toRequestInputs(),
                    idempotencyKey,
                )
            post("$BASE/checkout-sessions", json.encodeToString(request)).parseSession()
        }

    override suspend fun getCheckout(
        shop: String,
        sessionId: String,
    ): Result<UcpCheckout> =
        catching {
            require(shop.isNotBlank() && sessionId.isNotBlank()) { "Invalid checkout request" }
            get("$BASE/checkout-sessions?shop=${shop.encode()}&id=${sessionId.encode()}").parseSession()
        }

    override suspend fun updateCheckout(
        shop: String,
        sessionId: String,
        lines: List<CartLine>,
        inputs: CheckoutInputs,
        idempotencyKey: String,
    ): Result<UcpCheckout> =
        catching {
            checkLines(lines, shop)
            require(sessionId.isNotBlank()) { "Invalid checkout request" }
            require(idempotencyKey.isNotBlank()) { "Invalid idempotency key" }
            require(idempotencyKey.length <= MAX_IDEMPOTENCY_KEY_LENGTH) { "Invalid idempotency key" }
            val request =
                ShopUpdateCheckoutRequest(
                    shop,
                    sessionId,
                    lines.map { it.toRequestLine() },
                    inputs.toRequestInputs(),
                    idempotencyKey,
                )
            put("$BASE/checkout-sessions", json.encodeToString(request)).parseSession()
        }

    override suspend fun orderStatus(orders: List<OrderStatusQuery>): Result<Map<String, OrderTracking>> =
        catching {
            require(
                orders.size in 1..MAX_STATUS_TOKENS &&
                    orders.all { it.token.matches(TOKEN) && (it.orderId?.length ?: 0) <= MAX_ORDER_ID_LENGTH },
            ) { "Invalid tracking tokens" }
            post("$BASE/orders/status", json.encodeToString(ShopOrderStatusRequest(orders)))
                .parse<ShopOrderStatusResponse>()
                .orders
                .mapNotNull { status -> status.tracking?.takeIf { status.found }?.let { status.token to it } }
                .toMap()
        }

    override suspend fun merchantFor(host: String): Result<MerchantListing?> =
        catching {
            require(host.isNotBlank() && host.length <= MAX_HOST_LENGTH) { "Invalid merchant host" }
            try {
                get("$BASE/merchant?host=${host.encode()}").parse<ShopMerchant>().toModel()
            } catch (error: ShopBackendException) {
                // Unknown host: the caller falls back to the raw link host.
                val http = error.error as? UcpError.Http
                if (http?.status == HTTP_NOT_FOUND) null else throw error
            }
        }

    private const val TAG = "ShopHttpBackend"
    private const val MAX_QUERY_LENGTH = 200
    private const val MAX_SEARCH_LIMIT = 50
    private const val MAX_HOST_LENGTH = 253
    private const val MAX_IDEMPOTENCY_KEY_LENGTH = 256
    private const val MAX_QUANTITY = 99
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val MILLIS_PER_SECOND = 1_000L
    private const val MAX_STATUS_TOKENS = 50
    private const val MAX_ORDER_ID_LENGTH = 500
    private val TOKEN = Regex("^[0-9a-f]{32}$")

    private fun checkLines(
        lines: List<CartLine>,
        shop: String,
    ) {
        require(lines.isNotEmpty()) { "Invalid checkout lines" }
        require(lines.all { it.shopDomain == shop && it.quantity in 1..MAX_QUANTITY }) {
            "Invalid checkout lines"
        }
    }

    private suspend fun get(url: String): BackendRawResponse = request("GET", url, null)

    private suspend fun post(
        url: String,
        body: String,
    ): BackendRawResponse = request("POST", url, body)

    private suspend fun put(
        url: String,
        body: String,
    ): BackendRawResponse = request("PUT", url, body)

    private inline fun <reified T> BackendRawResponse.parse(): T {
        checkStatus()
        return runCatching { json.decodeFromString<T>(body) }
            .getOrElse {
                throw ShopBackendException(
                    UcpError.Malformed("Unexpected server response."),
                )
            }
    }

    private fun BackendRawResponse.parseSession(): UcpCheckout {
        checkStatus()
        val session =
            runCatching { json.decodeFromString<ShopCheckoutSession>(body) }
                .getOrElse {
                    throw ShopBackendException(
                        UcpError.Malformed("Unexpected server response."),
                    )
                }
        return session.toModel()
    }

    /** Throws [error] as a backend failure; keeps throw sites out of status handling. */
    private fun failStatus(error: UcpError): Nothing = throw ShopBackendException(error)

    private fun BackendRawResponse.checkStatus() {
        if (status in HTTP_OK_MIN..HTTP_OK_MAX) return
        // The server's error envelope mirrors the former UcpError codes.
        val envelope = runCatching { json.decodeFromString<ShopErrorEnvelope>(body) }.getOrNull()?.error
        if (envelope != null) {
            failStatus(
                when (envelope.code) {
                    "transport" ->
                        UcpError.Transport(
                            envelope.message.ifBlank { "Couldn't reach the store." },
                        )
                    "rate_limited" ->
                        UcpError.RateLimited(
                            envelope.retryAfterMs ?: retryAfter?.toLongOrNull()?.times(MILLIS_PER_SECOND),
                        )
                    "http" -> UcpError.Http(status, "")
                    "malformed" ->
                        UcpError.Malformed(
                            envelope.message.ifBlank { "Unexpected store response." },
                        )
                    "rpc" -> UcpError.Rpc(envelope.message.ifBlank { "Store couldn't process request." })
                    "uncertain" ->
                        UcpError.Transport(
                            "Checkout status unknown. Check Orders or the store.",
                        )
                    "unsupported" ->
                        UcpError.Unsupported(
                            envelope.message.ifBlank { "Continue on the store's website." },
                            envelope.continueUrl,
                        )
                    // Unknown or empty envelopes (e.g. a proxy error page) say nothing about the merchant.
                    else -> UcpError.Http(status, envelope.message)
                },
            )
        }
        if (status == HTTP_TOO_MANY_REQUESTS) {
            failStatus(UcpError.RateLimited(retryAfter?.toLongOrNull()?.times(MILLIS_PER_SECOND)))
        }
        failStatus(UcpError.Http(status, ""))
    }

    @Suppress("TooGenericExceptionCaught") // Network boundary maps any transport failure into Result.failure.
    private suspend fun <T> catching(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(ShopBackendException(UcpError.Transport("Merchant request timed out")))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ShopBackendException) {
            Result.failure(error)
        } catch (_: IllegalArgumentException) {
            Result.failure(ShopBackendException(UcpError.Malformed("Invalid shop request")))
        } catch (error: Exception) {
            // Pure-JVM unit tests run without android.util.Log stubs; guard logging so tests stay pure.
            runCatching { Log.status(TAG, "shop backend request failed: ${error::class.simpleName}") }
            Result.failure(
                ShopBackendException(
                    UcpError.Transport("Couldn't reach the store."),
                ),
            )
        }
}

internal data class BackendRawResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>>,
    val retryAfter: String?,
)

internal fun String.encode(): String = URLEncoder.encode(this, "UTF-8")
