package com.vayunmathur.shop.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local cart, persisted as JSON in SharedPreferences via [ShopPrefs]. Lines carry a snapshot
 * of the title/price at add time so the cart renders offline; prices are always re-confirmed
 * server-side before checkout is created.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object ShopCartStore {
    private const val TAG = "ShopCartStore"
    private const val KEY = "cart_lines_v1"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Single writer, so back-to-back mutations commit in the order they were made — a save
     * must not overtake the clear that follows a placed order.
     */
    private val io = Dispatchers.IO.limitedParallelism(1)

    private val exceptionHandler =
        CoroutineExceptionHandler { _, error ->
            Log.error(TAG, "cart persistence failed: ${error::class.simpleName}")
        }

    /** Outlives composition: a cart edit has to be persisted even if the screen goes away. */
    private val scope = CoroutineScope(SupervisorJob() + io + exceptionHandler)

    suspend fun getAll(context: Context): List<CartLine> =
        withContext(io) {
            ShopPrefs.getJson(ShopPrefs.cart(context), KEY, json, emptyList())
        }

    fun save(
        context: Context,
        items: List<CartLine>,
    ) {
        val appCtx = context.applicationContext
        val snapshot = items.toList()
        scope.launch {
            ShopPrefs.putString(ShopPrefs.cart(appCtx), KEY, json.encodeToString(snapshot))
        }
    }

    /** Persists [items] on the serialized cart writer and suspends until queued to prefs. */
    suspend fun saveAndAwait(
        context: Context,
        items: List<CartLine>,
    ) {
        val appCtx = context.applicationContext
        val snapshot = items.toList()
        withContext(io) {
            ShopPrefs.putString(ShopPrefs.cart(appCtx), KEY, json.encodeToString(snapshot))
        }
    }

    fun clear(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            ShopPrefs.remove(ShopPrefs.cart(appCtx), KEY)
        }
    }
}
