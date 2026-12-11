package com.vayunmathur.shop.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Single preferences owner for `:shop` SharedPreferences files.
 *
 * Keeps the existing per-store file names for on-device data compatibility while
 * centralising application-context opening and corruption recovery (type mismatches
 * or invalid JSON clear the bad key and return the caller's documented default).
 * Never logs raw stored payloads.
 */
object ShopPrefs {
    private const val TAG = "ShopPrefs"
    private const val CART_PREFS = "shop_cart"
    private const val ORDERS_PREFS = "shop_orders"
    private const val CHECKOUT_INTENT_PREFS = "shop_checkout_intent"
    private const val LINK_DEFAULTS_PREFS = "shop_link_defaults"

    private fun open(
        context: Context,
        name: String,
    ): SharedPreferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    internal fun cart(context: Context): SharedPreferences = open(context, CART_PREFS)

    internal fun orders(context: Context): SharedPreferences = open(context, ORDERS_PREFS)

    internal fun checkoutIntent(context: Context): SharedPreferences = open(context, CHECKOUT_INTENT_PREFS)

    internal fun linkDefaults(context: Context): SharedPreferences = open(context, LINK_DEFAULTS_PREFS)

    /** Reads a boolean preference, clearing the key and returning [default] on type corruption. */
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

    /** Writes a boolean preference asynchronously. */
    internal fun putBoolean(
        prefs: SharedPreferences,
        key: String,
        value: Boolean,
    ) {
        prefs.edit { putBoolean(key, value) }
    }

    /** Reads a string preference, clearing the key and returning null on type corruption. */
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

    /** Writes a string preference asynchronously. */
    internal fun putString(
        prefs: SharedPreferences,
        key: String,
        value: String,
    ) {
        prefs.edit { putString(key, value) }
    }

    /** Removes a preference key asynchronously. */
    internal fun remove(
        prefs: SharedPreferences,
        key: String,
    ) {
        prefs.edit { remove(key) }
    }

    /**
     * Decodes a JSON preference string with [json]; on corrupt or malformed input,
     * logs a PII-free warning, removes the corrupted key, and returns [default].
     */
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
