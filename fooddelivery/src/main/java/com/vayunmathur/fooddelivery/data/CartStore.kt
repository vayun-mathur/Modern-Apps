package com.vayunmathur.fooddelivery.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persists the single-establishment cart as JSON via [FoodPrefs], serialized on one writer dispatcher. */
@OptIn(ExperimentalCoroutinesApi::class)
object CartStore {
    /** v3: UCP-canonical [CartItem] with string establishment/dish/modifier IDs and kitchen notes. */
    private const val KEY = "cart_items_v3"

    private val json = Json { ignoreUnknownKeys = true }

    /** Single writer so back-to-back mutations commit in order (save never overtakes clear). */
    private val io = Dispatchers.IO.limitedParallelism(1)

    /** Outlives composition so cart edits finish persisting even if the screen exits. */
    private val scope = CoroutineScope(SupervisorJob() + io)

    suspend fun getAll(context: Context): List<CartItem> =
        withContext(io) {
            FoodPrefs.getJson(FoodPrefs.cart(context), KEY, json, emptyList())
        }

    fun save(
        context: Context,
        items: List<CartItem>,
    ) {
        val appCtx = context.applicationContext
        val snapshot = items.toList()
        scope.launch {
            FoodPrefs.putString(FoodPrefs.cart(appCtx), KEY, json.encodeToString(snapshot))
        }
    }

    /** Synchronous-suspending write for tests and assistant intents needing immediate readback. */
    suspend fun saveNow(
        context: Context,
        items: List<CartItem>,
    ) = withContext(io) {
        FoodPrefs.putString(FoodPrefs.cart(context), KEY, json.encodeToString(items.toList()))
    }

    fun clear(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            FoodPrefs.remove(FoodPrefs.cart(appCtx), KEY)
        }
    }
}
