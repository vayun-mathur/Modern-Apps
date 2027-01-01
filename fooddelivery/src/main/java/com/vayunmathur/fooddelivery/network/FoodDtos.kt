package com.vayunmathur.fooddelivery.network

import kotlinx.serialization.Serializable

// Request and response DTOs for the first-party UCP food proxy (`https://api.maproj.org/food/v1/`).
// Field names and types mirror `location_share_server`'s `handlers::food` JSON contract byte-for-byte.
// All money values are integer minor-unit cents (`Long`).

/** POST /food/v1/search request payload. */
@Serializable
data class FoodSearchRequest(
    val query: String? = null,
    val cuisine: String? = null,
    val location: String? = null,
    val dietaryOptions: List<String>? = null,
    val minRating: Double? = null,
    val lat: Double? = null,
    val lng: Double? = null,
)

/** One restaurant/establishment returned by /food/v1/search or /food/v1/establishments/{id}. */
@Serializable
data class FoodEstablishmentSummary(
    val id: String = "",
    val provider: String = "",
    val name: String = "",
    val cuisine: String = "",
    val address: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val rating: Double? = null,
    val reviewCount: Long? = null,
    val priceLevel: String? = null,
    val deliveryFeeCents: Long? = null,
    val etaMinutesMin: Int? = null,
    val etaMinutesMax: Int? = null,
    val isOpen: Boolean = true,
    val imageUrl: String? = null,
    val supportsDelivery: Boolean = true,
    val supportsPickup: Boolean = true,
) {
    /** Formatted delivery ETA string derived from [etaMinutesMin]/[etaMinutesMax], or blank if unknown. */
    val deliveryEtaText: String
        get() =
            when {
                etaMinutesMin != null && etaMinutesMax != null && etaMinutesMax > etaMinutesMin ->
                    "$etaMinutesMin-$etaMinutesMax min"
                etaMinutesMin != null -> "$etaMinutesMin min"
                etaMinutesMax != null -> "$etaMinutesMax min"
                else -> ""
            }
}

/** POST /food/v1/search response payload. */
@Serializable
data class FoodSearchResponse(
    val locationDisplay: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val establishments: List<FoodEstablishmentSummary> = emptyList(),
)

/** One selectable option inside a [FoodModifierGroup]. */
@Serializable
data class FoodModifierOption(
    val id: String = "",
    val title: String = "",
    val priceCents: Long = 0L,
    val defaultSelected: Boolean = false,
    val childGroupIds: List<String> = emptyList(),
)

/** A required or optional modifier group for a dish. */
@Serializable
data class FoodModifierGroup(
    val id: String = "",
    val title: String = "",
    val minSelect: Int = 0,
    val maxSelect: Int = 1,
    val required: Boolean = false,
    val options: List<FoodModifierOption> = emptyList(),
)

/** One dish inside a [FoodMenuCategory], priced in integer minor-unit cents. */
@Serializable
data class FoodDish(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val priceCents: Long = 0L,
    val imageUrl: String? = null,
    val hasModifiers: Boolean = false,
    val available: Boolean = true,
    /** Client-side hydrated modifier groups (fetched via `/modifiers` when [hasModifiers] is true). */
    val modifierGroups: List<FoodModifierGroup> = emptyList(),
)

/** A menu section returned by GET /food/v1/establishments/{id}. */
@Serializable
data class FoodMenuCategory(
    val id: String = "",
    val title: String = "",
    val dishes: List<FoodDish> = emptyList(),
)

/** GET /food/v1/establishments/{id} response payload. */
@Serializable
data class FoodEstablishmentMenuResponse(
    val establishment: FoodEstablishmentSummary = FoodEstablishmentSummary(),
    val categories: List<FoodMenuCategory> = emptyList(),
)

/** GET /food/v1/establishments/{id}/dishes/{dishId}/modifiers response payload. */
@Serializable
data class FoodDishModifiersResponse(
    val dishId: String = "",
    val groups: List<FoodModifierGroup> = emptyList(),
)

/** One modifier selection sent in POST /food/v1/checkout-sessions. */
@Serializable
data class FoodModificationInput(
    val id: String,
    val quantity: Int = 1,
    val groupId: String? = null,
)

/** One cart line sent in POST /food/v1/checkout-sessions. */
@Serializable
data class FoodCheckoutLineItemRequest(
    val dishId: String,
    val quantity: Int,
    val modifications: List<FoodModificationInput> = emptyList(),
    val note: String? = null,
)

/** POST /food/v1/checkout-sessions request payload. */
@Serializable
data class FoodCheckoutSessionRequest(
    val establishmentId: String,
    val fulfillmentMode: String,
    val scheduledAt: String? = null,
    val existingSessionId: String? = null,
    val lineItems: List<FoodCheckoutLineItemRequest>,
)

/** One priced modifier echoed back on a [FoodCheckoutLineItem]. */
@Serializable
data class FoodCheckoutModification(
    val id: String = "",
    val title: String = "",
    val priceCents: Long = 0L,
    val quantity: Int = 1,
)

/** One priced line echoed back on a [FoodCheckoutSession]. */
@Serializable
data class FoodCheckoutLineItem(
    val dishId: String = "",
    val title: String = "",
    val quantity: Int = 1,
    val unitPriceCents: Long = 0L,
    val totalCents: Long = 0L,
    val modifications: List<FoodCheckoutModification> = emptyList(),
    val note: String? = null,
)

/** One authoritative UCP total line returned on a checkout session, in minor-unit cents. */
@Serializable
data class FoodTotalLine(
    val type: String = "",
    val displayText: String = "",
    val amountCents: Long = 0L,
)

/** POST /food/v1/checkout-sessions response payload. */
@Serializable
data class FoodCheckoutSession(
    val sessionId: String = "",
    val status: String = "",
    val establishmentId: String = "",
    val establishmentName: String = "",
    val fulfillmentMode: String = "delivery",
    val scheduledAt: String? = null,
    val continueUrl: String = "",
    val lineItems: List<FoodCheckoutLineItem> = emptyList(),
    val totals: List<FoodTotalLine> = emptyList(),
) {
    /** Authoritative grand total in integer minor-unit cents. */
    val totalCents: Long
        get() =
            totals.lastOrNull { it.type.equals("total", ignoreCase = true) }?.amountCents
                ?: totals.sumOf { it.amountCents }
}

/** One item summary returned on [FoodOrderStatus]. */
@Serializable
data class FoodOrderStatusItem(
    val title: String = "",
    val quantity: Int = 1,
)

/** GET /food/v1/orders/{sessionId}/status response payload. */
@Serializable
data class FoodOrderStatus(
    val orderId: String = "",
    val label: String = "",
    val status: String = "",
    val establishmentName: String = "",
    val fulfillmentMode: String = "delivery",
    val eta: String? = null,
    val totalCents: Long = 0L,
    val items: List<FoodOrderStatusItem> = emptyList(),
    val trackingUrl: String? = null,
)

/** Structured server error body inside [FoodErrorEnvelope]. */
@Serializable
data class FoodErrorBody(
    val code: String = "",
    val message: String = "",
    val retryAfterMs: Long? = null,
    val continueUrl: String? = null,
)

/** Standard error envelope returned by the first-party proxy on non-2xx responses. */
@Serializable
data class FoodErrorEnvelope(
    val error: FoodErrorBody = FoodErrorBody(),
)
