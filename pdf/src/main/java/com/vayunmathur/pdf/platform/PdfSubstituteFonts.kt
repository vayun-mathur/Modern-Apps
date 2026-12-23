package com.vayunmathur.pdf.platform

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Typeface
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Resolved substitute typeface for a PDF Standard-14 generic family + style.
 *
 * [hasRealBold] and [hasRealItalic] report whether [typeface] already carries
 * genuine bold weight or italic slant — true for the bundled Bold/Italic
 * Liberation TTFs even when Android's [Typeface.isBold]/[Typeface.isItalic]
 * metadata is absent — so callers never double-apply faux-bold or italic skew.
 */
internal data class ResolvedPdfTypeface(
    val typeface: Typeface,
    val hasRealBold: Boolean,
    val hasRealItalic: Boolean,
    val isBundled: Boolean,
) {
    /** True when the caller should enable `Paint.isFakeBoldText`. */
    fun needsFakeBold(requestedBold: Boolean): Boolean = requestedBold && !hasRealBold

    /** True when the caller should apply synthetic `Paint.textSkewX`. */
    fun needsFakeItalic(requestedItalic: Boolean): Boolean = requestedItalic && !hasRealItalic
}

/**
 * Process-wide cache for bundled metric-compatible PDF Standard-14 substitute
 * fonts (Liberation Sans / Serif / Mono — Regular, Bold, Italic, BoldItalic)
 * under `assets/fonts/`.
 *
 * Using bundled FOSS TrueType fonts prevents Android OEM system font overrides
 * (`Typeface.SERIF` / `SANS_SERIF` / `MONOSPACE`) from changing PDF typography
 * and metrics, while keeping on-screen rendering and text-selection glyph
 * measurement on the exact same cached [Typeface] instances. Falls back cleanly
 * to system typefaces only if [init] has not been called or asset loading fails.
 */
internal object PdfSubstituteFonts {
    internal const val FAMILY_SANS = 0
    internal const val FAMILY_SERIF = 1
    internal const val FAMILY_MONO = 2

    private const val STYLE_REGULAR = 0
    private const val STYLE_BOLD = 1
    private const val STYLE_ITALIC = 2
    private const val STYLE_BOLD_ITALIC = 3
    private const val STYLE_STRIDE = 4
    private const val FAMILY_COUNT = 3
    private const val SLOT_COUNT = FAMILY_COUNT * STYLE_STRIDE
    private const val WEIGHT_NORMAL = 400
    private const val WEIGHT_BOLD = 700

    private const val ASSETS_DIR = "fonts"

    internal val ASSET_PATHS: List<String> = listOf(
        "$ASSETS_DIR/LiberationSans-Regular.ttf",
        "$ASSETS_DIR/LiberationSans-Bold.ttf",
        "$ASSETS_DIR/LiberationSans-Italic.ttf",
        "$ASSETS_DIR/LiberationSans-BoldItalic.ttf",
        "$ASSETS_DIR/LiberationSerif-Regular.ttf",
        "$ASSETS_DIR/LiberationSerif-Bold.ttf",
        "$ASSETS_DIR/LiberationSerif-Italic.ttf",
        "$ASSETS_DIR/LiberationSerif-BoldItalic.ttf",
        "$ASSETS_DIR/LiberationMono-Regular.ttf",
        "$ASSETS_DIR/LiberationMono-Bold.ttf",
        "$ASSETS_DIR/LiberationMono-Italic.ttf",
        "$ASSETS_DIR/LiberationMono-BoldItalic.ttf",
    )

    @Volatile
    private var assetManager: AssetManager? = null

    private val cacheLock = Any()
    private val bundledCache = AtomicReferenceArray<ResolvedPdfTypeface?>(SLOT_COUNT)
    private val failedSlots = BooleanArray(SLOT_COUNT)
    private val fallbackCache = AtomicReferenceArray<ResolvedPdfTypeface?>(SLOT_COUNT)

    /** Bind the application [AssetManager] so subsequent [resolve] calls load bundled fonts. */
    fun init(context: Context) {
        val assets = context.applicationContext?.assets ?: context.assets ?: return
        init(assets)
    }

    /** Bind [assets] directly (used by [init] and tests). */
    fun init(assets: AssetManager) {
        if (assetManager === assets) return
        synchronized(cacheLock) {
            if (assetManager === assets) return
            assetManager = assets
            clearBundledStateLocked()
        }
    }

    /** Clear bound assets and cached faces (for deterministic unit tests). */
    internal fun resetForTests() {
        synchronized(cacheLock) {
            assetManager = null
            clearBundledStateLocked()
            for (i in 0 until SLOT_COUNT) {
                fallbackCache.set(i, null)
            }
        }
    }

    /** Return the asset path for ([family], [bold], [italic]). */
    internal fun assetPathFor(family: Int, bold: Boolean, italic: Boolean): String =
        ASSET_PATHS[slotIndex(family, bold, italic)]

    /**
     * Resolve the substitute typeface for ([family], [bold], [italic]).
     *
     * Fast path is a lock-free cache hit. When [init] has bound an [AssetManager],
     * loads the matching Liberation TTF lazily once and caches it; otherwise (or
     * on asset load failure) falls back to the platform [Typeface].
     */
    fun resolve(family: Int, bold: Boolean, italic: Boolean): ResolvedPdfTypeface {
        val normalizedFamily = normalizeFamily(family)
        val slot = slotIndex(normalizedFamily, bold, italic)
        bundledCache.get(slot)?.let { return it }

        val assets = assetManager
        if (assets != null) {
            val loaded = loadOrCacheBundled(assets, slot, normalizedFamily, bold, italic)
            if (loaded != null) return loaded
        }
        return resolveSystemFallback(slot, normalizedFamily, bold, italic)
    }

    private fun loadOrCacheBundled(
        assets: AssetManager,
        slot: Int,
        normalizedFamily: Int,
        bold: Boolean,
        italic: Boolean,
    ): ResolvedPdfTypeface? = synchronized(cacheLock) {
        if (assetManager !== assets) return null
        bundledCache.get(slot)?.let { return it }
        if (failedSlots[slot]) return null

        val tf = loadBundledTypeface(assets, ASSET_PATHS[slot], normalizedFamily, bold, italic)
        if (tf != null) {
            val resolved = ResolvedPdfTypeface(
                typeface = tf,
                hasRealBold = bold,
                hasRealItalic = italic,
                isBundled = true,
            )
            bundledCache.set(slot, resolved)
            resolved
        } else {
            failedSlots[slot] = true
            null
        }
    }

    private fun loadBundledTypeface(
        assets: AssetManager,
        assetPath: String,
        normalizedFamily: Int,
        bold: Boolean,
        italic: Boolean,
    ): Typeface? {
        val weight = if (bold) WEIGHT_BOLD else WEIGHT_NORMAL
        val fallbackName = fallbackFamilyName(normalizedFamily)
        // Typeface.Builder(AssetManager, String) stamps the exact OS/2 weight
        // and italic metadata on the resulting Typeface without triggering Skia
        // faux-bold/italic synthesis, and chains the system fallback family for
        // scripts outside Liberation's coverage (CJK, Arabic, emoji, etc.).
        val built = runCatching {
            Typeface.Builder(assets, assetPath)
                .setWeight(weight)
                .setItalic(italic)
                .setFallback(fallbackName)
                .build()
        }.getOrNull()
        if (built != null) return built
        return runCatching { Typeface.createFromAsset(assets, assetPath) }.getOrNull()
    }

    private fun resolveSystemFallback(
        slot: Int,
        normalizedFamily: Int,
        bold: Boolean,
        italic: Boolean,
    ): ResolvedPdfTypeface {
        fallbackCache.get(slot)?.let { return it }
        val base = when (normalizedFamily) {
            FAMILY_SERIF -> Typeface.SERIF
            FAMILY_MONO -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val tf = Typeface.create(base, style)
        val resolved = ResolvedPdfTypeface(
            typeface = tf,
            hasRealBold = tf.isBold,
            hasRealItalic = tf.isItalic,
            isBundled = false,
        )
        fallbackCache.set(slot, resolved)
        return resolved
    }

    private fun clearBundledStateLocked() {
        for (i in 0 until SLOT_COUNT) {
            bundledCache.set(i, null)
            failedSlots[i] = false
        }
    }

    private fun normalizeFamily(family: Int): Int = when (family) {
        FAMILY_SERIF -> FAMILY_SERIF
        FAMILY_MONO -> FAMILY_MONO
        else -> FAMILY_SANS
    }

    private fun fallbackFamilyName(normalizedFamily: Int): String = when (normalizedFamily) {
        FAMILY_SERIF -> "serif"
        FAMILY_MONO -> "monospace"
        else -> "sans-serif"
    }

    private fun slotIndex(family: Int, bold: Boolean, italic: Boolean): Int {
        val style = when {
            bold && italic -> STYLE_BOLD_ITALIC
            bold -> STYLE_BOLD
            italic -> STYLE_ITALIC
            else -> STYLE_REGULAR
        }
        return normalizeFamily(family) * STYLE_STRIDE + style
    }
}
