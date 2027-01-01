package com.vayunmathur.fooddelivery.intents

/**
 * Wire contract for `fooddelivery://restaurant/<id>` and `fooddelivery://checkout`
 * cross-app deep links (used by maps place-sheet lookup and assistant handoffs).
 */
object OrderLookupContract {
    const val DEEP_LINK_SCHEME = "fooddelivery"
    const val DEEP_LINK_HOST = "restaurant"
    const val DEEP_LINK_CHECKOUT_HOST = "checkout"

    /** Build the deep link opening establishment [id]'s menu page. */
    fun deepLink(id: String): String = "$DEEP_LINK_SCHEME://$DEEP_LINK_HOST/$id"

    /** Build the deep link opening numeric establishment [id]'s menu page. */
    fun deepLink(id: Int): String = deepLink(id.toString())

    /** Build the deep link opening hosted checkout for the current cart. */
    fun checkoutDeepLink(): String = "$DEEP_LINK_SCHEME://$DEEP_LINK_CHECKOUT_HOST"
}
