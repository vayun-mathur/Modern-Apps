package com.vayunmathur.auto.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Dynamically extracted accent colors for car media surfaces, guaranteed to
 * satisfy WCAG AA contrast (>= 4.5:1) against both dark scrim surfaces and the
 * button's own foreground ink.
 */
data class CarAccentColors(
    /** High-contrast accent ARGB for Play/Pause pills, progress fills, and highlights. */
    val accentArgb: Int,
    /** Foreground ARGB rendered on top of [accentArgb] (dark or white ink, >= 4.5:1 contrast). */
    val onAccentArgb: Int,
    /** Deep low-luminance ARGB tint derived from the album hue for blurred backdrops & scrims. */
    val scrimTintArgb: Int,
)

/**
 * Pure Kotlin dominant-color extractor & WCAG AA contrast guarantor for album artwork.
 *
 * Operates strictly on ARGB pixel arrays so it runs without Android or Compose
 * dependencies and is fully unit-testable on the JVM.
 */
object CarArtworkPalette {
    /** Default Coolwalk media accent (`#B3DCFF`) when artwork is absent or monochromatic. */
    const val DEFAULT_ACCENT_ARGB: Int = 0xFFB3DCFF.toInt()

    /** Dark ink on bright accents (`#062E6F`). */
    const val DARK_INK_ARGB: Int = 0xFF061E3A.toInt()

    /** Pure white ink on deeper accents (`#FFFFFF`). */
    const val LIGHT_INK_ARGB: Int = 0xFFFFFFFF.toInt()

    /** Reference dark scrim backdrop (`#1A1C1E`) that accents must stand out from. */
    const val DARK_SCRIM_REFERENCE_ARGB: Int = 0xFF1A1C1E.toInt()

    /** Default deep backdrop tint (`#1A1C1E`) when no artwork is present. */
    const val DEFAULT_SCRIM_TINT_ARGB: Int = 0xFF1A1C1E.toInt()

    /** Minimum WCAG AA normal-text / UI contrast ratio. */
    const val WCAG_AA_RATIO: Double = 4.5

    /** Default fallback palette when no artwork is loaded. */
    val Default: CarAccentColors =
        CarAccentColors(
            accentArgb = DEFAULT_ACCENT_ARGB,
            onAccentArgb = DARK_INK_ARGB,
            scrimTintArgb = DEFAULT_SCRIM_TINT_ARGB,
        )

    /**
     * Extracts a tasteful, high-contrast [CarAccentColors] palette from ARGB [pixels].
     *
     * Prefers vivid, mid-luminance hues from the cover art, falls back gracefully to
     * [fallbackAccentArgb] on empty, transparent, or near-monochrome covers, and adjusts
     * lightness so [CarAccentColors.accentArgb] always hits >= 4.5:1 against both
     * [DARK_SCRIM_REFERENCE_ARGB] and [CarAccentColors.onAccentArgb].
     */
    fun extract(
        pixels: IntArray,
        fallbackAccentArgb: Int = DEFAULT_ACCENT_ARGB,
    ): CarAccentColors {
        if (pixels.isEmpty()) {
            return if (fallbackAccentArgb == DEFAULT_ACCENT_ARGB) Default else ensureContrast(fallbackAccentArgb)
        }
        val dominant = findDominantVividArgb(pixels)
        return when {
            dominant != null -> ensureContrast(dominant)
            fallbackAccentArgb == DEFAULT_ACCENT_ARGB -> Default
            else -> ensureContrast(fallbackAccentArgb)
        }
    }

    /** Computes WCAG 2.1 contrast ratio (`1.0..21.0`) between two opaque ARGB colors. */
    fun contrastRatio(
        argb1: Int,
        argb2: Int,
    ): Double {
        val l1 = relativeLuminance(argb1)
        val l2 = relativeLuminance(argb2)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Computes WCAG 2.1 relative luminance (`0.0..1.0`) of an ARGB color. */
    fun relativeLuminance(argb: Int): Double {
        val r = linearizeChannel(((argb ushr 16) and 0xFF) / 255.0)
        val g = linearizeChannel(((argb ushr 8) and 0xFF) / 255.0)
        val b = linearizeChannel((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearizeChannel(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

    private fun findDominantVividArgb(pixels: IntArray): Int? {
        val bucketWeight = HashMap<Int, Double>(64)
        val bucketR = HashMap<Int, Double>(64)
        val bucketG = HashMap<Int, Double>(64)
        val bucketB = HashMap<Int, Double>(64)
        val hsl = FloatArray(3)
        val step = max(1, pixels.size / MAX_SAMPLED_PIXELS)

        var idx = 0
        while (idx < pixels.size) {
            val px = pixels[idx]
            idx += step
            val alpha = (px ushr 24) and 0xFF
            if (alpha < MIN_ALPHA) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            rgbToHsl(r, g, b, hsl)
            val sat = hsl[1]
            val light = hsl[2]
            if (sat < MIN_VIVID_SATURATION || light < MIN_LIGHTNESS || light > MAX_LIGHTNESS) continue
            val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            val lightnessScore = 1.0 - abs(light - 0.52f) * 1.4
            val weight = (sat * sat * 2.5 + 0.2) * lightnessScore.coerceAtLeast(0.1)
            bucketWeight[key] = (bucketWeight[key] ?: 0.0) + weight
            bucketR[key] = (bucketR[key] ?: 0.0) + r * weight
            bucketG[key] = (bucketG[key] ?: 0.0) + g * weight
            bucketB[key] = (bucketB[key] ?: 0.0) + b * weight
        }

        val bestKey = bucketWeight.maxByOrNull { it.value }?.key ?: return null
        val total = bucketWeight[bestKey] ?: return null
        if (total <= 0.0) return null
        val avgR = ((bucketR[bestKey] ?: 0.0) / total).roundToInt().coerceIn(0, 255)
        val avgG = ((bucketG[bestKey] ?: 0.0) / total).roundToInt().coerceIn(0, 255)
        val avgB = ((bucketB[bestKey] ?: 0.0) / total).roundToInt().coerceIn(0, 255)
        return packArgb(avgR, avgG, avgB)
    }

    private fun ensureContrast(seedArgb: Int): CarAccentColors {
        val hsl = FloatArray(3)
        rgbToHsl((seedArgb ushr 16) and 0xFF, (seedArgb ushr 8) and 0xFF, seedArgb and 0xFF, hsl)
        val hue = hsl[0]
        val tunedSat = hsl[1].coerceIn(0.32f, 0.82f)
        val scrimTint = hslToArgb(hue, (tunedSat * 0.65f).coerceAtMost(0.45f), SCRIM_LIGHTNESS)

        // Start from a bright Coolwalk tonal accent (L ~ 0.72) so it pops cleanly on dark car scrims
        // and pairs crisply with dark ink; lift lightness in small steps until both AA ratios hold.
        var lightness = hsl[2].coerceIn(0.64f, 0.84f)
        var candidate = hslToArgb(hue, tunedSat, lightness)
        var iterations = 0
        while (iterations < 24 && !satisfiesDarkUiContrast(candidate)) {
            lightness = (lightness + 0.025f).coerceAtMost(0.94f)
            candidate = hslToArgb(hue, tunedSat, lightness)
            iterations++
        }
        val onAccent = pickBestInk(candidate)
        if (contrastRatio(candidate, DARK_SCRIM_REFERENCE_ARGB) < WCAG_AA_RATIO ||
            contrastRatio(candidate, onAccent) < WCAG_AA_RATIO
        ) {
            return Default.copy(scrimTintArgb = scrimTint)
        }
        return CarAccentColors(
            accentArgb = candidate,
            onAccentArgb = onAccent,
            scrimTintArgb = scrimTint,
        )
    }

    private fun satisfiesDarkUiContrast(accentArgb: Int): Boolean {
        val onScrim = contrastRatio(accentArgb, DARK_SCRIM_REFERENCE_ARGB)
        if (onScrim < WCAG_AA_RATIO) return false
        val ink = pickBestInk(accentArgb)
        return contrastRatio(accentArgb, ink) >= WCAG_AA_RATIO
    }

    private fun pickBestInk(accentArgb: Int): Int {
        val darkRatio = contrastRatio(accentArgb, DARK_INK_ARGB)
        val lightRatio = contrastRatio(accentArgb, LIGHT_INK_ARGB)
        return if (darkRatio >= lightRatio) DARK_INK_ARGB else LIGHT_INK_ARGB
    }

    private fun rgbToHsl(
        rInt: Int,
        gInt: Int,
        bInt: Int,
        out: FloatArray,
    ) {
        val r = rInt / 255f
        val g = gInt / 255f
        val b = bInt / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val light = (maxC + minC) / 2f
        val sat =
            if (delta == 0f) {
                0f
            } else {
                delta / (1f - abs(2f * light - 1f))
            }
        val hue =
            when {
                delta == 0f -> 0f
                maxC == r -> 60f * (((g - b) / delta) % 6f)
                maxC == g -> 60f * (((b - r) / delta) + 2f)
                else -> 60f * (((r - g) / delta) + 4f)
            }
        out[0] = (hue + 360f) % 360f
        out[1] = sat.coerceIn(0f, 1f)
        out[2] = light.coerceIn(0f, 1f)
    }

    private fun hslToArgb(
        hue: Float,
        sat: Float,
        light: Float,
    ): Int {
        val c = (1f - abs(2f * light - 1f)) * sat
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = light - c / 2f
        val (r1, g1, b1) =
            when {
                hue < 60f -> Triple(c, x, 0f)
                hue < 120f -> Triple(x, c, 0f)
                hue < 180f -> Triple(0f, c, x)
                hue < 240f -> Triple(0f, x, c)
                hue < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
        return packArgb(
            ((r1 + m) * 255f).roundToInt().coerceIn(0, 255),
            ((g1 + m) * 255f).roundToInt().coerceIn(0, 255),
            ((b1 + m) * 255f).roundToInt().coerceIn(0, 255),
        )
    }

    private fun packArgb(
        r: Int,
        g: Int,
        b: Int,
    ): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private const val MAX_SAMPLED_PIXELS = 576
    private const val MIN_ALPHA = 200
    private const val MIN_VIVID_SATURATION = 0.16f
    private const val MIN_LIGHTNESS = 0.08f
    private const val MAX_LIGHTNESS = 0.92f
    private const val SCRIM_LIGHTNESS = 0.11f
}
