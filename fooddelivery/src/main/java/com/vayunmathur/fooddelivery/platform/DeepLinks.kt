package com.vayunmathur.fooddelivery.platform

import android.content.Intent
import com.vayunmathur.fooddelivery.intents.OrderLookupContract
import com.vayunmathur.fooddelivery.notifications.OrderLiveUpdate

private val SAFE_ID = Regex("^[A-Za-z0-9._:-]{1,128}$")

internal fun Intent.trackOrderSessionIdOrNull(): String? =
    getStringExtra(OrderLiveUpdate.EXTRA_TRACK_SESSION_ID)
        ?.trim()
        ?.takeIf { SAFE_ID.matches(it) }

/**
 * `fooddelivery://restaurant/<id>` — cross-app deep link opening a specific establishment's menu
 * (see [OrderLookupContract]). Returns null for malformed or unrelated intents.
 */
internal fun Intent.restaurantIdOrNull(): String? {
    val uri = data ?: return null
    if (uri.scheme != OrderLookupContract.DEEP_LINK_SCHEME) return null
    if (uri.host != OrderLookupContract.DEEP_LINK_HOST) return null
    val segments = uri.pathSegments
    if (segments.size != 1) return null
    return segments[0].trim().takeIf { SAFE_ID.matches(it) }
}

/** `fooddelivery://checkout` — assistant handoff opening `Route.Checkout` for the current cart. */
internal fun Intent.isCheckoutDeepLink(): Boolean {
    val uri = data ?: return false
    return uri.scheme == OrderLookupContract.DEEP_LINK_SCHEME &&
        uri.host == OrderLookupContract.DEEP_LINK_CHECKOUT_HOST &&
        uri.pathSegments.isEmpty()
}
