package com.vayunmathur.wallet.domain

/** Preset accent colour for loyalty, membership, and boarding cards. */
data class CardAccentColor(
    val id: String,
    val rgbString: String,
    val argb: Long,
)

/** Curated card accent palette using `.pkpass`-compatible `rgb(r, g, b)` strings. */
object CardColors {
    val palette: List<CardAccentColor> =
        listOf(
            CardAccentColor("ocean", "rgb(20, 80, 160)", 0xFF1450A0L),
            CardAccentColor("crimson", "rgb(185, 28, 28)", 0xFFB91C1CL),
            CardAccentColor("emerald", "rgb(16, 128, 72)", 0xFF108048L),
            CardAccentColor("amber", "rgb(194, 110, 12)", 0xFFC26E0CL),
            CardAccentColor("purple", "rgb(109, 40, 217)", 0xFF6D28D9L),
            CardAccentColor("teal", "rgb(15, 118, 110)", 0xFF0F766EL),
            CardAccentColor("rose", "rgb(190, 24, 93)", 0xFFBE185DL),
            CardAccentColor("indigo", "rgb(55, 48, 163)", 0xFF3730A3L),
            CardAccentColor("charcoal", "rgb(55, 65, 81)", 0xFF374151L),
            CardAccentColor("forest", "rgb(45, 90, 39)", 0xFF2D5A27L),
        )

    const val DEFAULT_LOYALTY_RGB = "rgb(16, 128, 72)"
    const val DEFAULT_BOARDING_RGB = "rgb(20, 80, 160)"
    const val DEFAULT_FOREGROUND_RGB = "rgb(255, 255, 255)"
}
