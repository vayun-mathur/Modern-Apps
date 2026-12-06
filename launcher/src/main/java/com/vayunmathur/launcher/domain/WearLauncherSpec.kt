package com.vayunmathur.launcher.domain

/**
 * Stock Pixel Watch Wear OS launcher geometry, measured from the stock
 * sysui APK (`com.google.android.wearable.sysui`, PixelWatchSysUi) resource
 * table on a Pixel Watch (426x426 px @ 320 dpi = 213x213 dp round) plus the
 * `SysUIOverlayGridLauncher` RRO. Pure constants + row math: no Android or
 * Compose types, so unit tests pin the stock values directly.
 *
 * Stock resource evidence (aapt2 dump resources, PixelWatchSysUi.apk):
 * - integer/grid_launcher_num_columns = 3
 * - dimen/grid_launcher_icon_size_compose = 48dp, 52dp at sw204dp+,
 *   54dp at sw216dp+, 58dp at sw228dp+ (all four stock buckets)
 * - dimen/grid_launcher_item_compose_horizontal_margin = 6dp
 * - dimen/grid_launcher_item_compose_vertical_margin = 6dp
 * - dimen/grid_launcher_lazy_column_top_padding_percentage = 0.13
 * - dimen/grid_launcher_text_header_bottom_margin = 12dp
 * - dimen/compose_grid_launcher_scroll_to_top_screen_height_percent = 0.2
 * - dimen/compose_list_launcher_item_icon_size = 36dp (list mode)
 * - dimen/list_launcher_lazy_column_top_padding_percentage = 0.13
 * - integer/launcher_scroll_to_top_anim_duration_ms = 400
 * - integer/launcher_ui_mode_reload_fade_anim_duration_ms = 100
 * - RRO integer/launcher_ui_mode_default = 1 (grid) on Pixel Watch
 */
object WearLauncherSpec {
    const val GRID_COLUMNS = 3
    const val GRID_ICON_SIZE_DP = 48
    const val GRID_ICON_SIZE_LARGE_DP = 52
    const val GRID_ICON_SIZE_XLARGE_DP = 54
    const val GRID_ICON_SIZE_XXLARGE_DP = 58
    const val LARGE_SCREEN_WIDTH_DP = 204
    const val XLARGE_SCREEN_WIDTH_DP = 216
    const val XXLARGE_SCREEN_WIDTH_DP = 228
    const val GRID_ITEM_MARGIN_DP = 6
    const val TOP_PADDING_FRACTION = 0.13f
    const val HEADER_BOTTOM_MARGIN_DP = 12
    const val LIST_ICON_SIZE_DP = 36
    const val SCROLL_TO_TOP_FRACTION = 0.2f
    const val SCROLL_TO_TOP_DURATION_MS = 400
    const val RELOAD_FADE_DURATION_MS = 100

    /** Icon size for a screen width: stock buckets 48/52/54/58dp. */
    fun gridIconSizeDp(screenWidthDp: Int): Int = when {
        screenWidthDp >= XXLARGE_SCREEN_WIDTH_DP -> GRID_ICON_SIZE_XXLARGE_DP
        screenWidthDp >= XLARGE_SCREEN_WIDTH_DP -> GRID_ICON_SIZE_XLARGE_DP
        screenWidthDp >= LARGE_SCREEN_WIDTH_DP -> GRID_ICON_SIZE_LARGE_DP
        else -> GRID_ICON_SIZE_DP
    }

    /**
     * Stock extracted-colour approximation: stock sysui caches an
     * `extractedColor` per launcher icon (its launcher_icon Room table)
     * and paints the circular cell with it. A third party cannot read
     * that cache, so the cell colour is derived from the icon itself:
     * the mean of its opaque pixels. Fully transparent input yields
     * [fallback] (the theme surface, as before).
     */
    fun dominantColorArgb(pixels: IntArray, fallback: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
        }
        if (n == 0L) return fallback
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** Top padding of the drawer column: 13% of screen height (stock). */
    fun topPaddingDp(screenHeightDp: Int): Float = screenHeightDp * TOP_PADDING_FRACTION
}

/** One drawer cell: a launchable app, or our own flashlight in the Flashlight slot. */
sealed interface WearDrawerCell {
    data class AppCell(val app: WatchApp) : WearDrawerCell
    data object FlashlightCell : WearDrawerCell
}

/**
 * Builds the stock-order drawer cells: label-sorted apps (the order
 * [buildWearLauncherSections] already produces) with our flashlight cell
 * inserted at the alphabetical position of the label "Flashlight" — the
 * slot the stock Google flashlight app occupies in the stock drawer. Our
 * cell launches our own flashlight activity; the arrangement is stock's.
 */
fun buildWearDrawerCells(apps: List<WatchApp>, flashlightLabel: String = "Flashlight"): List<WearDrawerCell> {
    val cells = mutableListOf<WearDrawerCell>()
    var inserted = false
    for (app in apps) {
        if (!inserted && app.label.lowercase() > flashlightLabel.lowercase()) {
            cells += WearDrawerCell.FlashlightCell
            inserted = true
        }
        cells += WearDrawerCell.AppCell(app)
    }
    if (!inserted) cells += WearDrawerCell.FlashlightCell
    return cells
}

/** Chunks drawer cells into stock grid rows of [WearLauncherSpec.GRID_COLUMNS]. */
fun chunkWearDrawerRows(cells: List<WearDrawerCell>): List<List<WearDrawerCell>> =
    cells.chunked(WearLauncherSpec.GRID_COLUMNS)
