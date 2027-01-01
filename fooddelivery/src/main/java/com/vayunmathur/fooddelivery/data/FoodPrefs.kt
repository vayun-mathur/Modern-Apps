package com.vayunmathur.fooddelivery.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Single SharedPreferences owner for `:fooddelivery`.
 *
 * Centralises application-context opening and corruption recovery (type mismatches
 * or malformed JSON clear the bad key and return the caller's documented default).
 */
object FoodPrefs {
    private const val TAG = "FoodPrefs"
    private const val CART_PREFS = "fooddelivery_cart"
    private const val ADDRESSES_PREFS = "fooddelivery_addresses"
    private const val ORDERS_PREFS = "fooddelivery_orders"
    private const val APP_PREFS = "fooddelivery_prefs"

    private fun open(
        context: Context,
        name: String,
    ): SharedPreferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    internal fun cart(context: Context): SharedPreferences = open(context, CART_PREFS)

    internal fun addresses(context: Context): SharedPreferences = open(context, ADDRESSES_PREFS)

    internal fun orders(context: Context): SharedPreferences = open(context, ORDERS_PREFS)

    internal fun app(context: Context): SharedPreferences = open(context, APP_PREFS)

    internal fun getBoolean(
        prefs: SharedPreferences,
        key: String,
        default: Boolean = false,
    ): Boolean =
        try {
            prefs.getBoolean(key, default)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt boolean preference; resetting key", e)
            prefs.edit { remove(key) }
            default
        }

    internal fun putBoolean(
        prefs: SharedPreferences,
        key: String,
        value: Boolean,
    ) {
        prefs.edit { putBoolean(key, value) }
    }

    internal fun getString(
        prefs: SharedPreferences,
        key: String,
    ): String? =
        try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt string preference; resetting key", e)
            prefs.edit { remove(key) }
            null
        }

    internal fun putString(
        prefs: SharedPreferences,
        key: String,
        value: String,
    ) {
        prefs.edit { putString(key, value) }
    }

    internal fun remove(
        prefs: SharedPreferences,
        key: String,
    ) {
        prefs.edit { remove(key) }
    }

    internal inline fun <reified T> getJson(
        prefs: SharedPreferences,
        key: String,
        json: Json,
        default: T,
    ): T {
        val raw = getString(prefs, key) ?: return default
        return try {
            json.decodeFromString<T>(raw)
        } catch (e: SerializationException) {
            Log.status(TAG, "corrupt json preference; resetting key: ${e::class.simpleName}")
            prefs.edit { remove(key) }
            default
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "malformed json preference; resetting key: ${e::class.simpleName}")
            prefs.edit { remove(key) }
            default
        }
    }
}
