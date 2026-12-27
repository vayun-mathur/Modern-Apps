package com.vayunmathur.shop.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

/** App projections of UCP responses, not full protocol schemas. Money uses ISO minor units. */
@Serializable
data class Money(val amount: Long = 0, val currency: String = "USD")

/** Immutable value describing product image; carries url, alt. */
@Serializable
data class ProductImage(val url: String = "", val alt: String? = null)

/** Immutable value describing catalog option selection; carries name, label, id. */
@Serializable
data class CatalogOptionSelection(val name: String, val label: String, val id: String? = null)

/** Immutable value describing product variant. */
@Serializable
data class ProductVariant(
    val id: String = "",
    val title: String = "",
    val price: Money = Money(),
    val available: Boolean = false,
    val optionValues: List<String> = emptyList(),
    val sku: String? = null,
    val storeName: String = "",
    val shopDomain: String = "",
    val selectedOptions: List<CatalogOptionSelection> = emptyList(),
)

/** Immutable value describing ucp product. */
@Serializable
data class UcpProduct(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val priceRange: Money = Money(),
    val url: String = "",
    val platformId: String = "shopify",
    val shopDomain: String = "",
    val images: List<ProductImage> = emptyList(),
    val variants: List<ProductVariant> = emptyList(),
    val checkoutEligible: Boolean = false,
    val descriptionHtml: String = "",
    val storeName: String = "",
    val priceRangeMax: Money? = null,
)

/** Immutable value describing cart line. */
@Serializable
data class CartLine(
    val variantId: String = "",
    val productTitle: String = "",
    val variantTitle: String = "",
    val unitPrice: Money = Money(),
    val imageUrl: String = "",
    val platformId: String = "shopify",
    val shopDomain: String = "",
    val quantity: Int = 1,
    val storeName: String = "",
) {
    val displayName: String get() = storeName.ifBlank { shopDomain }
}

/** Immutable value describing ucp totals. */
@Serializable
data class UcpTotals(
    val subtotal: Money = Money(),
    val shipping: Money? = null,
    val tax: Money? = null,
    val total: Money = Money(),
)

/** Immutable value describing ucp total entry; carries type, label, money. */
@Serializable
data class UcpTotalEntry(val type: String, val label: String, val money: Money)

/** Immutable value describing ucp message; carries type, text, path, code, severity. */
@Serializable
data class UcpMessage(
    val type: String = "",
    val text: String = "",
    val path: String? = null,
    val code: String? = null,
    val severity: String? = null,
)

/** Server-echoed cart fingerprint: the variant ids + quantities the proxy sent to the merchant. */
@Serializable
data class SubmittedLine(val variantId: String = "", val quantity: Int = 0)

/** Immutable value describing ucp checkout. */
@Serializable
data class UcpCheckout(
    val checkoutId: String = "",
    val status: String = "",
    val currency: String = "USD",
    val totals: UcpTotals = UcpTotals(),
    val totalEntries: List<UcpTotalEntry> = emptyList(),
    val expiresAt: String? = null,
    val continueUrl: String = "",
    val messages: List<UcpMessage> = emptyList(),
    val version: String = "2026-08-25",
    @Transient val review: CheckoutReview = CheckoutReview(),
    // Session-only source for exact writable projections. Never serialize buyer-bearing responses.
    @Transient internal val writableSource: JsonObject? = null,
    val submittedLines: List<SubmittedLine> = emptyList(),
    /** Opaque server token for polling order tracking; carries no merchant or buyer data. */
    val trackingToken: String = "",
) {
    override fun toString(): String = "UcpCheckout(redacted)"
}

/** Immutable value describing order shipment. */
@Serializable
data class OrderShipment(
    val trackingNumber: String? = null,
    val trackingUrl: String? = null,
    val carrier: String? = null,
    val status: String = "shipped",
    val description: String? = null,
    val occurredAt: String = "",
)

/** Server projection of the merchant's latest order webhook. No addresses or buyer data. */
@Serializable
data class OrderTracking(
    val orderId: String = "",
    val label: String? = null,
    val permalinkUrl: String? = null,
    val currency: String = "USD",
    val total: Long? = null,
    val status: String = "confirmed",
    val refundedTotal: Long = 0,
    val itemsTotal: Long = 0,
    val itemsFulfilled: Long = 0,
    val shipments: List<OrderShipment> = emptyList(),
    val updatedAtMs: Long = 0,
) {
    val isFinal: Boolean get() = status == "delivered" || status == "canceled"
}

/** One order to poll: its tracking token plus the merchant order id from `ec.complete`. */
@Serializable
data class OrderStatusQuery(val token: String, val orderId: String? = null)

/** User-entered arbitrary shipment tracked alongside Shop orders in [OrderStore]. */
@Serializable
data class ManualShipment(
    val title: String = "",
    val sender: String = "",
    val trackingNumber: String = "",
    val carrierId: String = "other",
    val status: String = "in_transit",
    val customTrackingUrl: String = "",
    val notes: String = "",
)

/** Legacy storage name retained for compatibility. Handoffs are pending, not placed orders. */
@Serializable
data class PlacedOrder(
    val checkoutId: String = "",
    val placedAtMs: Long = 0,
    val total: Money = Money(),
    val itemCount: Int = 0,
    val continueUrl: String = "",
    val status: String = "pending",
    val platformId: String = "generic",
    val shopDomain: String = "",
    val lines: List<CartLine> = emptyList(),
    val totalEntries: List<UcpTotalEntry> = emptyList(),
    val expiresAt: String? = null,
    val version: String = "2026-08-25",
    val storeName: String = "",
    val trackingToken: String = "",
    val orderId: String = "",
    val tracking: OrderTracking? = null,
    val manualShipment: ManualShipment? = null,
) {
    /** True when the user manually added this shipment to the Orders tab. */
    val isManualShipment: Boolean get() = manualShipment != null

    val displayName: String
        get() =
            manualShipment
                ?.title
                ?.ifBlank { manualShipment.sender }
                ?.ifBlank { null }
                ?: storeName.ifBlank { shopDomain }

    /** In-progress checkouts are the not-yet-completed records shown as "Continue in browser". */
    val isInProgress: Boolean get() = !isManualShipment && status != "completed"

    /** True when this record may be deleted from the Orders tab (pending checkouts and manual shipments). */
    val isDeletable: Boolean get() = isManualShipment || isInProgress
}

/** Contract for ucp error. */
sealed interface UcpError {
    /** Immutable value describing transport; carries reason. */
    data class Transport(val reason: String) : UcpError
    /** Immutable value describing rate limited; carries retryAfterMs. */
    data class RateLimited(val retryAfterMs: Long?) : UcpError
    /** Immutable value describing http; carries status, snippet. */
    data class Http(val status: Int, val snippet: String) : UcpError
    /** Immutable value describing malformed; carries reason. */
    data class Malformed(val reason: String) : UcpError
    /** Immutable value describing rpc; carries message. */
    data class Rpc(val message: String) : UcpError
    /** Immutable value describing unsupported; carries reason, continueUrl. */
    data class Unsupported(val reason: String, val continueUrl: String? = null) : UcpError
}

fun UcpError.message(): String = when (this) {
    is UcpError.Transport -> "Couldn't reach the store. Try again."
    is UcpError.RateLimited -> "Store is busy. Try again shortly."
    is UcpError.Http -> "Store error ($status). Try again."
    is UcpError.Malformed -> "Unexpected store response. Try again."
    is UcpError.Unsupported -> reason
    is UcpError.Rpc -> "Store couldn't process request."
}
