package com.vayunmathur.shop.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Local pending checkout history. Payment status remains authoritative at the merchant. */
object OrderStore {
    private const val KEY = "orders_v1"
    private const val MAX_ORDERS = 50
    private val json = Json { ignoreUnknownKeys = true }
    private val writeMutex = Mutex()

    suspend fun getAll(context: Context): List<PlacedOrder> =
        withContext(Dispatchers.IO) {
            ShopPrefs.getJson(ShopPrefs.orders(context), KEY, json, emptyList())
        }

    /** Removes one stored record entirely, matched by its list identity. */
    suspend fun remove(
        context: Context,
        order: PlacedOrder,
    ): List<PlacedOrder> =
        update(context) { current ->
            current.filterNot {
                it.checkoutId == order.checkoutId &&
                    it.shopDomain == order.shopDomain &&
                    it.placedAtMs == order.placedAtMs
            }
        }

    suspend fun add(
        context: Context,
        order: PlacedOrder,
    ) = update(context) { current ->
        val others =
            current.filterNot {
                it.checkoutId == order.checkoutId && it.shopDomain == order.shopDomain
            }
        listOf(order) + others
    }

    /**
     * Inserts a new manual shipment at the top of the list, or updates an existing manual
     * shipment in place (preserving its original [PlacedOrder.placedAtMs] and position).
     */
    suspend fun upsertManual(
        context: Context,
        order: PlacedOrder,
    ): List<PlacedOrder> =
        update(context) { current ->
            val index = current.indexOfFirst { it.isManualShipment && it.checkoutId == order.checkoutId }
            if (index >= 0) {
                val existing = current[index]
                current.toMutableList().also {
                    it[index] = order.copy(placedAtMs = existing.placedAtMs)
                }
            } else {
                listOf(order) + current
            }
        }

    /** Marks a stored manual shipment as delivered without touching Shop orders. */
    suspend fun markManualDelivered(
        context: Context,
        checkoutId: String,
    ): List<PlacedOrder> =
        update(context) { current ->
            current.map { item ->
                val manual = item.manualShipment
                if (manual != null && item.checkoutId == checkoutId) {
                    item.copy(
                        status = "delivered",
                        manualShipment = manual.copy(status = "delivered"),
                    )
                } else {
                    item
                }
            }
        }

    /** Atomically rewrites the stored list; returns the saved result. */
    suspend fun update(
        context: Context,
        transform: (List<PlacedOrder>) -> List<PlacedOrder>,
    ): List<PlacedOrder> =
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val prefs = ShopPrefs.orders(context)
                val current = ShopPrefs.getJson<List<PlacedOrder>>(prefs, KEY, json, emptyList())
                val next = transform(current).take(MAX_ORDERS)
                ShopPrefs.putString(prefs, KEY, json.encodeToString(next))
                next
            }
        }
}
