package com.vayunmathur.fooddelivery.intents

import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodSearchRequest
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.intents.fooddelivery.OrderLookupRequest
import com.vayunmathur.library.intents.fooddelivery.OrderLookupResult
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Exported, signature-guarded lookup answering "can I order from this restaurant?" for co-signed
 * apps (such as the maps place sheet) via `POST /food/v1/search`.
 */
@OptIn(InternalSerializationApi::class)
class OrderLookupIntent :
    AssistantIntent<OrderLookupRequest, OrderLookupResult>(
        serializer<OrderLookupRequest>(),
        serializer<OrderLookupResult>(),
    ) {
    override suspend fun performCalculation(input: OrderLookupRequest): OrderLookupResult {
        val match =
            try {
                findMatch(input)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Order lookup failed", expected)
                null
            }
        return if (match != null) {
            val numericId = stableNumericId(match.id)
            OrderLookupResult(true, numericId, OrderLookupContract.deepLink(match.id))
        } else {
            OrderLookupResult(false, 0, "")
        }
    }

    private suspend fun findMatch(input: OrderLookupRequest): FoodEstablishmentSummary? {
        if (!isValidCoordinate(input.lat, input.lng)) return null
        val target = normalize(input.name.trim())
        if (target.isEmpty()) return null

        AppInit.start(applicationContext)
        AppInit.awaitReady()
        val location =
            input.address?.trim()?.takeIf { it.isNotEmpty() }
                ?: "%.5f,%.5f".format(Locale.US, input.lat, input.lng)
        val establishments =
            foodBackend()
                .search(FoodSearchRequest(query = input.name.trim(), location = location))
                .getOrNull()
                ?.establishments
                .orEmpty()
        if (establishments.isEmpty()) return null

        val withCoords =
            establishments
                .mapNotNull { est ->
                    val lat = est.lat
                    val lng = est.lng
                    if (lat != null && lng != null) {
                        val d = haversineMeters(input.lat, input.lng, lat, lng)
                        if (d <= MATCH_RADIUS_METERS && nameMatches(target, normalize(est.name))) est to d else null
                    } else {
                        null
                    }
                }.minByOrNull { it.second }
                ?.first
        return withCoords ?: establishments.firstOrNull { nameMatches(target, normalize(it.name)) }
    }

    private fun isValidCoordinate(
        lat: Double,
        lng: Double,
    ): Boolean =
        lat.isFinite() &&
            lng.isFinite() &&
            lat in -MAX_LATITUDE..MAX_LATITUDE &&
            lng in -MAX_LONGITUDE..MAX_LONGITUDE

    private fun nameMatches(
        a: String,
        b: String,
    ): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.contains(b) || b.contains(a)
    }

    private fun normalize(s: String): String = s.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

    private fun haversineMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a =
            sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        return EARTH_RADIUS_METERS * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Matching radius and bounds for establishment lookup. */
    companion object {
        private const val TAG = "OrderLookupIntent"
        private const val EARTH_RADIUS_METERS = 6_371_000.0
        private const val MATCH_RADIUS_METERS = 800.0
        private const val MAX_LATITUDE = 90.0
        private const val MAX_LONGITUDE = 180.0
    }
}
