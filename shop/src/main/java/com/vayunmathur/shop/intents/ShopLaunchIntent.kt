package com.vayunmathur.shop.intents

import android.content.Intent
import com.vayunmathur.shop.domain.MerchantLinks

/** Validated launch target for [com.vayunmathur.shop.MainActivity]. */
sealed interface ShopLaunchTarget {
    /** Notification deep-link to the Orders tab. */
    data object Orders : ShopLaunchTarget

    /** Assistant prepare-only handoff (`shop://cart`) to the Cart tab. */
    data object Cart : ShopLaunchTarget

    /** Validated public web merchant link to resolve in-app. */
    data class MerchantUrl(
        val url: String,
    ) : ShopLaunchTarget
}

/**
 * Validates incoming intents for exported [com.vayunmathur.shop.MainActivity] so
 * entry points consume only validated targets.
 */
object ShopLaunchIntent {
    const val ACTION_SHOW_ORDERS = "com.vayunmathur.shop.action.SHOW_ORDERS"
    private const val MAX_URL_LENGTH = 2_048

    fun parse(intent: Intent?): ShopLaunchTarget? =
        when {
            intent == null -> null
            intent.action == ACTION_SHOW_ORDERS -> ShopLaunchTarget.Orders
            intent.action != Intent.ACTION_VIEW -> null
            else -> parseViewData(intent)
        }

    private fun parseViewData(intent: Intent): ShopLaunchTarget? {
        val data = intent.data ?: return null
        if (data.scheme.equals("shop", ignoreCase = true) && data.host.equals("cart", ignoreCase = true)) {
            val path = data.path.orEmpty()
            return if (data.userInfo == null && (path.isEmpty() || path == "/")) ShopLaunchTarget.Cart else null
        }
        val raw = intent.dataString?.trim()?.takeIf { it.length <= MAX_URL_LENGTH } ?: return null
        return if (MerchantLinks.parse(raw) != null) ShopLaunchTarget.MerchantUrl(raw) else null
    }
}
