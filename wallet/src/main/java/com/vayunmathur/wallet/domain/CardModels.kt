package com.vayunmathur.wallet.domain

/** Structured card category stored in Wallet's Cards tab. */
enum class CardCategory {
    LOYALTY,
    GIFT_CARD,
    MEMBERSHIP,
    ;

    /** Lookup helpers. */
    companion object {
        /** Resolves a persisted [value] to a [CardCategory], defaulting to [LOYALTY]. */
        fun fromStorage(value: String): CardCategory = entries.firstOrNull { it.name == value } ?: LOYALTY
    }
}

/** Filter chips inside the Cards tab. */
enum class CardFilter {
    ALL,
    LOYALTY,
    GIFT_CARD,
    MEMBERSHIP,
}

/** Structured preset tiers for Memberships & Clubs. */
enum class MembershipTierPreset {
    STANDARD,
    SILVER,
    GOLD,
    PLATINUM,
    VIP,
    ANNUAL,
    STUDENT,
    FAMILY,
    CUSTOM,
    ;

    /** Lookup helpers. */
    companion object {
        /** Matches a stored tier string to a preset, or [CUSTOM] when user-entered. */
        fun fromValue(value: String): MembershipTierPreset {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return STANDARD
            return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: CUSTOM
        }
    }
}

/** Pure classification rules dividing [com.vayunmathur.wallet.data.Pass] rows across Passes vs Cards tabs. */
object WalletTabClassifier {
    /**
     * True when a stored [com.vayunmathur.wallet.data.Pass] row belongs on the Cards tab
     * (Loyalty & Rewards, Gift Cards, Memberships & Clubs) rather than the Passes tab.
     */
    fun isCardPass(
        kind: String,
        source: String,
        cardCategory: String,
    ): Boolean {
        if (cardCategory.isNotBlank()) return true
        if (kind == PassKind.STORE_CARD.name) return true
        return source == PassSource.LOYALTY_CARD.name && kind != PassKind.COUPON.name
    }

    /** Resolves which [CardCategory] a card-tab row represents. */
    fun resolveCardCategory(cardCategory: String): CardCategory = CardCategory.fromStorage(cardCategory)
}
