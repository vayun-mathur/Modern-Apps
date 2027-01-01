package com.vayunmathur.fooddelivery.data

import android.content.Context
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodOrderStatus
import com.vayunmathur.fooddelivery.network.FoodOrderStatusItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local persistence for UCP food checkout sessions and placed orders.
 *
 * Payment confirmation and live order state remain authoritative at the server
 * (`GET /food/v1/orders/{sessionId}/status`); this store keeps session IDs, merchant
 * display details, and last-known status across process death without a user account.
 */
object OrderStore {
    private const val KEY = "food_orders_v1"
    private const val MAX_ORDERS = 50
    private val json = Json { ignoreUnknownKeys = true }
    private val writeMutex = Mutex()

    suspend fun getAll(context: Context): List<FoodOrderRecord> =
        withContext(Dispatchers.IO) {
            FoodPrefs.getJson(FoodPrefs.orders(context), KEY, json, emptyList())
        }

    suspend fun getBySessionId(
        context: Context,
        sessionId: String,
    ): FoodOrderRecord? = getAll(context).firstOrNull { it.sessionId == sessionId }

    /** Saves or updates [record] at the top of the order history list. */
    suspend fun upsert(
        context: Context,
        record: FoodOrderRecord,
    ): List<FoodOrderRecord> =
        update(context) { current ->
            val existing = current.firstOrNull { it.sessionId == record.sessionId }
            val merged =
                if (existing != null) {
                    record.copy(
                        createdAtMs = existing.createdAtMs.takeIf { it > 0L } ?: record.createdAtMs,
                        continueUrl = record.continueUrl.ifBlank { existing.continueUrl },
                        establishmentId = record.establishmentId.ifBlank { existing.establishmentId },
                        establishmentName = record.establishmentName.ifBlank { existing.establishmentName },
                    )
                } else {
                    record
                }
            listOf(merged) + current.filterNot { it.sessionId == record.sessionId }
        }

    /** Creates or updates a local pending record directly from a [FoodCheckoutSession]. */
    suspend fun recordSession(
        context: Context,
        session: FoodCheckoutSession,
        nowMs: Long = System.currentTimeMillis(),
    ): FoodOrderRecord {
        val record =
            FoodOrderRecord(
                sessionId = session.sessionId,
                establishmentId = session.establishmentId,
                establishmentName = session.establishmentName,
                fulfillmentMode = session.fulfillmentMode,
                status = session.status.ifBlank { "pending_checkout" },
                totalCents = session.totalCents,
                continueUrl = session.continueUrl,
                items =
                    session.lineItems.map { line ->
                        FoodOrderStatusItem(
                            title = line.title,
                            quantity = line.quantity,
                        )
                    },
                scheduledAt = session.scheduledAt,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
        upsert(context, record)
        return record
    }

    /** Merges a fresh [FoodOrderStatus] poll response into the stored record for [sessionId]. */
    suspend fun applyStatus(
        context: Context,
        sessionId: String,
        status: FoodOrderStatus,
        nowMs: Long = System.currentTimeMillis(),
    ): FoodOrderRecord? {
        var updatedRecord: FoodOrderRecord? = null
        update(context) { current ->
            current.map { record ->
                if (record.sessionId != sessionId) {
                    record
                } else {
                    val next =
                        record.copy(
                            orderId = status.orderId.ifBlank { record.orderId },
                            label = status.label.ifBlank { record.label },
                            status = status.status.ifBlank { record.status },
                            establishmentName = status.establishmentName.ifBlank { record.establishmentName },
                            fulfillmentMode = status.fulfillmentMode.ifBlank { record.fulfillmentMode },
                            eta = status.eta ?: record.eta,
                            totalCents = status.totalCents.takeIf { it > 0 } ?: record.totalCents,
                            items = status.items.ifEmpty { record.items },
                            trackingUrl = status.trackingUrl ?: record.trackingUrl,
                            updatedAtMs = nowMs,
                        )
                    updatedRecord = next
                    next
                }
            }
        }
        return updatedRecord
    }

    /** Removes the order record for [sessionId] from local history. */
    suspend fun remove(
        context: Context,
        sessionId: String,
    ): List<FoodOrderRecord> =
        update(context) { current ->
            current.filterNot { it.sessionId == sessionId }
        }

    suspend fun clear(context: Context) {
        update(context) { emptyList() }
    }

    suspend fun update(
        context: Context,
        transform: (List<FoodOrderRecord>) -> List<FoodOrderRecord>,
    ): List<FoodOrderRecord> =
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val prefs = FoodPrefs.orders(context)
                val current = FoodPrefs.getJson<List<FoodOrderRecord>>(prefs, KEY, json, emptyList())
                val next = transform(current).take(MAX_ORDERS)
                FoodPrefs.putString(prefs, KEY, json.encodeToString(next))
                next
            }
        }
}
