package com.vayunmathur.auto.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pure JVM unit tests for [CarArtworkPalette] dominant accent extraction
 * and WCAG 2.1 AA contrast guarantees across dark, light, neon, and monochrome covers.
 */
class CarArtworkPaletteTest {
    @Test
    fun `empty or transparent artwork falls back to default WCAG-safe Coolwalk palette`() {
        val empty = CarArtworkPalette.extract(IntArray(0))
        assertValidContrast(empty)
        assertEquals(CarArtworkPalette.DEFAULT_ACCENT_ARGB, empty.accentArgb)

        val transparent = IntArray(64) { 0x00FF0000 }
        val fromTransparent = CarArtworkPalette.extract(transparent)
        assertValidContrast(fromTransparent)
    }

    @Test
    fun `extracts vivid crimson, emerald, violet, and gold accents with guaranteed WCAG AA contrast`() {
        val testCovers =
            listOf(
                0xFFB71C1C.toInt(), // deep crimson
                0xFF1B5E20.toInt(), // deep emerald
                0xFF4A148C.toInt(), // deep violet
                0xFFFFD600.toInt(), // bright neon gold
                0xFF006064.toInt(), // deep cyan
                0xFF0D47A1.toInt(), // deep navy
                0xFFFF4081.toInt(), // hot pink
            )
        for (color in testCovers) {
            val pixels = IntArray(100) { color }
            val result = CarArtworkPalette.extract(pixels)
            assertValidContrast(result)
            // Scrim tint stays dark so white text over scrim stays legible.
            assertTrue(
                CarArtworkPalette.relativeLuminance(result.scrimTintArgb) < 0.15,
                "Expected dark scrim tint for 0x${color.toUInt().toString(16)}",
            )
        }
    }

    @Test
    fun `monochrome pure black, white, and gray covers fall back cleanly and preserve contrast`() {
        for (mono in listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF808080.toInt())) {
            val result = CarArtworkPalette.extract(IntArray(64) { mono })
            assertValidContrast(result)
        }
    }

    @Test
    fun `dominant vivid hue wins over desaturated background pixels`() {
        // 70% dark charcoal background + 30% vivid emerald green focal element
        val pixels =
            IntArray(100) { idx ->
                if (idx < 70) 0xFF181818.toInt() else 0xFF1DB954.toInt()
            }
        val result = CarArtworkPalette.extract(pixels)
        assertValidContrast(result)
        val g = (result.accentArgb ushr 8) and 0xFF
        val r = (result.accentArgb ushr 16) and 0xFF
        val b = result.accentArgb and 0xFF
        assertTrue(g > r && g > b, "Expected green-dominant accent, got r=$r g=$g b=$b")
    }

    @Test
    fun `contrastRatio computes exact 21 to 1 for black vs white and 1 to 1 for identical colors`() {
        val bw = CarArtworkPalette.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt())
        assertTrue(bw > 20.9 && bw <= 21.01, "Expected ~21:1, got $bw")
        val same = CarArtworkPalette.contrastRatio(0xFF336699.toInt(), 0xFF336699.toInt())
        assertEquals(1.0, same, 1e-6)
    }

    private fun assertValidContrast(colors: CarAccentColors) {
        val vsScrim = CarArtworkPalette.contrastRatio(colors.accentArgb, CarArtworkPalette.DARK_SCRIM_REFERENCE_ARGB)
        val vsInk = CarArtworkPalette.contrastRatio(colors.accentArgb, colors.onAccentArgb)
        assertTrue(vsScrim >= CarArtworkPalette.WCAG_AA_RATIO, "Accent vs scrim contrast $vsScrim < 4.5")
        assertTrue(vsInk >= CarArtworkPalette.WCAG_AA_RATIO, "Accent vs onAccent contrast $vsInk < 4.5")
    }
}
