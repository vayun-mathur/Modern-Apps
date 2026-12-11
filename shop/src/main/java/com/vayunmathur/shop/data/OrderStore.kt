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
