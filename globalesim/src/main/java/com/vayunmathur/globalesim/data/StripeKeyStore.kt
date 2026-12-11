package com.vayunmathur.globalesim.data

import android.content.Context

/**
 * Cached Stripe publishable key (`pk_...`, public by design) backed by
 * [GlobalEsimPrefs]. Served by `GET /esim/v1/stripe-key` so no key is baked
 * into the client; this cache only avoids refetching it.
 */
class StripeKeyStore(
    context: Context,
) {
    private val prefs = GlobalEsimPrefs(context)

    /** Cached key, or null on first install / if never fetched / on corruption. */
    fun getCached(): String? = prefs.getCachedStripeKey()

    fun save(key: String) {
        prefs.saveStripeKey(key)
    }
}
