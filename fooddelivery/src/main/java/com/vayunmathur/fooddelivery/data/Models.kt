package com.vayunmathur.fooddelivery.data

import com.vayunmathur.fooddelivery.domain.ModifierValidation
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodModifierGroup
import com.vayunmathur.fooddelivery.network.FoodOrderStatusItem
import kotlinx.serialization.Serializable

/** Fulfillment mode supported by UCP food checkout sessions. */
enum class FulfillmentMode(
    val wireValue: String,
) {
    DELIVERY("delivery"),
    PICKUP("pickup"),
}

/** A locally saved delivery address / search location (no server account required). */
@Serializable
data class SavedAddress(
    val id: String = "",
    val label: String = "",
    val addressStreet: String = "",
    val addressCity: String = "",
    val addressState: String = "",
    val addressZip: String = "",
    val aptUnit: String = "",
    val gateCode: String = "",
    val deliveryInstructions: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val isDefault: Boolean = false,
) {
    /** Single-line location string sent to `/food/v1/search`. */
    val searchLocation: String
        get() =
            listOf(
                addressStreet.trim(),
                addressCity.trim(),
                listOf(addressState.trim(), addressZip.trim()).filter { it.isNotEmpty() }.joinToString(" "),
            ).filter { it.isNotEmpty() }.joinToString(", ")

    /** Short city/state summary for display chips. */
    val shortSummary: String
        get() =
            listOf(addressCity.trim(), addressState.trim())
                .filter { it.isNotEmpty() }
                .joinToString(", ")
                .ifEmpty { addressStreet.trim() }

    /** True when valid non-zero coordinates were recorded. */
    val hasCoordinates: Boolean
        get() = latitude != 0.0 || longitude != 0.0
}

/** One modifier option selected by the user for a cart line. */
@Serializable
data class SelectedModifier(
    val groupId: String = "",
    val optionId: String = "",
    val title: String = "",
    val priceCents: Long = 0L,
    val quantity: Int = 1,
) {
    /** Total contribution in minor-unit cents for one unit of the parent dish. */
    val totalCents: Long get() = priceCents * quantity.toLong()
}

/** A single-establishment cart line: dish, quantity, modifiers, and optional kitchen note. */
@Serializable
data class CartItem(
    val dish: FoodDish,
    val quantity: Int = 1,
    val selectedModifiers: List<SelectedModifier> = emptyList(),
    val establishmentId: String = "",
    val establishmentName: String = "",
    val note: String = "",
    /** Stable list-item key; generated when added at runtime, explicit in deterministic fixtures. */
    val lineId: String = "",
) {
    /** Authoritative client-side line subtotal in minor-unit cents. */
    val lineTotalCents: Long
        get() =
            ModifierValidation.lineTotalCents(
                basePriceCents = dish.priceCents,
                modifierTotalsCents = selectedModifiers.map { it.totalCents },
                lineQuantity = quantity,
            )
}

/** Lifecycle stage derived from server order-status strings for progress UI and Live Updates. */
enum class OrderStage(
    val label: String,
) {
    CHECKOUT_PENDING("Checkout pending"),
    CONFIRMED("Confirmed"),
    PREPARING("Preparing"),
    READY("Ready"),
    OUT_FOR_DELIVERY("On the way"),
    ARRIVING("Arriving soon"),
    DELIVERED("Delivered"),
    PICKED_UP("Picked up"),
    CANCELLED("Cancelled"),
    ;

    /** Status classification and server-token mapping for [OrderStage]. */
    companion object {
        private val TERMINAL_STATUSES = setOf("delivered", "picked_up", "completed", "cancelled", "canceled")
        private val PENDING_STATUSES =
            setOf(
                "pending_checkout",
                "incomplete",
                "ready_for_complete",
                "requires_escalation",
            )

        fun isTerminalStatus(status: String): Boolean = status.trim().lowercase() in TERMINAL_STATUSES

        fun isPendingCheckoutStatus(status: String): Boolean = status.trim().lowercase() in PENDING_STATUSES

        /** Maps raw server status tokens into display [OrderStage] milestones. */
        fun fromStatus(
            status: String,
            isDelivery: Boolean,
        ): OrderStage =
            when (status.trim().lowercase()) {
                "pending_checkout", "incomplete", "ready_for_complete", "requires_escalation" -> CHECKOUT_PENDING
                "confirmed", "accepted", "placed", "complete_in_progress" -> CONFIRMED
                "preparing", "in_progress", "cooking" -> PREPARING
                "ready", "ready_for_pickup" -> READY
                "out_for_delivery", "en_route", "driving", "on_the_way" -> OUT_FOR_DELIVERY
                "arriving", "arriving_soon" -> ARRIVING
                "delivered" -> DELIVERED
                "picked_up" -> if (isDelivery) OUT_FOR_DELIVERY else PICKED_UP
                "completed" -> if (isDelivery) DELIVERED else PICKED_UP
                "cancelled", "canceled" -> CANCELLED
                else -> CONFIRMED
            }
    }
}

/** Local record of a created UCP checkout session / placed order persisted in [OrderStore]. */
@Serializable
data class FoodOrderRecord(
    val sessionId: String,
    val orderId: String = "",
    val label: String = "",
    val establishmentId: String = "",
    val establishmentName: String = "",
    val fulfillmentMode: String = FulfillmentMode.DELIVERY.wireValue,
    val status: String = "pending_checkout",
    val eta: String? = null,
    val totalCents: Long = 0L,
    val continueUrl: String = "",
    val trackingUrl: String? = null,
    val items: List<FoodOrderStatusItem> = emptyList(),
    val scheduledAt: String? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    val isDelivery: Boolean get() = fulfillmentMode.equals(FulfillmentMode.DELIVERY.wireValue, ignoreCase = true)
    val isTerminal: Boolean get() = OrderStage.isTerminalStatus(status)
    val isPendingCheckout: Boolean get() = OrderStage.isPendingCheckoutStatus(status)
    val stage: OrderStage get() = OrderStage.fromStatus(status, isDelivery)
    val displayTitle: String get() = establishmentName.ifBlank { label.ifBlank { orderId.ifBlank { sessionId } } }
}

/** Converts [FoodModifierGroup] DTOs to pure [ModifierValidation.GroupRule] constraints. */
fun List<FoodModifierGroup>.toValidationRules(): List<ModifierValidation.GroupRule> =
    map { group ->
        ModifierValidation.GroupRule(
            id = group.id,
            required = group.required,
            minSelections = group.minSelect,
            maxSelections = group.maxSelect,
            optionIds = group.options.mapTo(mutableSetOf()) { it.id },
        )
    }
