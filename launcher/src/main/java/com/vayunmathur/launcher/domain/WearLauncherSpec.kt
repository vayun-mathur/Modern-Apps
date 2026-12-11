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
 * - dimen/launcher_item_separator_margin = 2dp, chip side padding 16dp
 * - dimen/chip_list_launcher_app_promise_icon_alpha = 0.54, inner 28dp
 * - string/pref_launcher_ui_mode_title = "App view", entries "Grid view" /
 *   "List view" (a Settings ListPreference, dex LauncherUiModeListPreference
 *   + GlobalSettingLauncherUiModeManager over the wear_launcher_ui_mode
 *   global setting; stock integer/launcher_ui_mode_default = 0 with the
 *   GridLauncher RRO overlay setting 1 = grid on Pixel Watch)
 * - bool/enable_forced_themed_icon = false in sysui; dex carries the
 *   ENABLE_THEMED_LAUNCHER_ICONS flag + monochrome-layer extraction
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
    const val LIST_SEPARATOR_DP = 2
    const val LIST_CHIP_SIDE_PADDING_DP = 16
    const val LIST_COLUMN_HORIZONTAL_PADDING_DP = 10
    const val LIST_ROW_HEIGHT_DP = 52
    const val PROMISE_ICON_ALPHA = 0.54f
    const val PROMISE_ICON_INNER_SIZE_DP = 28
    const val AMBIENT_DIM_ALPHA = 0.55f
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

    /** Horizontal content padding of the drawer column: preserves 10dp inset in list mode. */
    fun columnHorizontalPaddingDp(mode: WearAppViewMode): Int =
        if (mode == WearAppViewMode.LIST) LIST_COLUMN_HORIZONTAL_PADDING_DP else 0

    /** Burn-in shift for ambient ticks: cycles 0..2dp so pixels never rest. */
    fun ambientShiftDp(tick: Int): Int = ((tick % 3) + 3) % 3
}

/** Drawer layout the user picked in our launcher-owned App view setting. */
enum class WearAppViewMode {
    GRID,
    LIST,
    ;

    /** Parsers for persisted and stock-setting [WearAppViewMode] values. */
    companion object {
        /** Parses a persisted/stock value; null when absent or unknown. */
        fun fromValue(value: String?): WearAppViewMode? = when (value?.lowercase()) {
            "grid", "1" -> GRID
            "list", "0" -> LIST
            else -> null
        }
    }
}

/** An app the package manager reports as still installing (promise icon). */
data class InstallingApp(
    val packageName: String,
    val label: String,
    val progress: Float = 0f,
)

/**
 * Effective App view: the launcher-owned override wins; otherwise the stock
 * sysui global (`wear_launcher_ui_mode`, 1=grid / 0=list per the RRO default)
 * is followed read-only; otherwise stock's Pixel Watch default, grid.
 */
fun resolveWearAppViewMode(ownOverride: WearAppViewMode?, stockGlobal: String?): WearAppViewMode =
    ownOverride ?: WearAppViewMode.fromValue(stockGlobal) ?: WearAppViewMode.GRID

/** Monochrome rendering applies only when themed icons are on and a mono source exists. */
fun shouldRenderMonochrome(themedEnabled: Boolean, hasMonochromeLayer: Boolean, hasIcon: Boolean): Boolean =
    themedEnabled && (hasMonochromeLayer || hasIcon)

/** One drawer cell: a launchable app, an installing promise, or our flashlight. */
sealed interface WearDrawerCell {
    /** Installed launchable watch app cell. */
    data class AppCell(val app: WatchApp) : WearDrawerCell

    /** In-progress app installation promise cell. */
    data class PromiseCell(val app: InstallingApp) : WearDrawerCell

    /** Built-in screen flashlight cell placed in the alphabetical stock slot. */
    data object FlashlightCell : WearDrawerCell
}

/**
 * Builds the stock-order drawer cells: label-sorted apps (the order
 * [buildWearLauncherSections] already produces) with our flashlight cell
 * inserted at the alphabetical position of the label "Flashlight" — the
 * slot the stock Google flashlight app occupies in the stock drawer. Our
 * cell launches our own flashlight activity; the arrangement is stock's.
 */
fun buildWearDrawerCells(
    apps: List<WatchApp>,
    installing: List<InstallingApp> = emptyList(),
    flashlightLabel: String = "Flashlight",
): List<WearDrawerCell> {
    val installedPackages = apps.map { it.packageName }.toSet()
    data class Entry(val label: String, val cell: WearDrawerCell)
    val entries = (
        apps.map { Entry(it.label, WearDrawerCell.AppCell(it)) } +
            installing.filterNot { it.packageName in installedPackages }
                .map { Entry(it.label, WearDrawerCell.PromiseCell(it)) }
        ).sortedWith(compareBy({ it.label.lowercase() }, { it.label }))
    val cells = mutableListOf<WearDrawerCell>()
    var inserted = false
    for (entry in entries) {
        if (!inserted && entry.label.lowercase() > flashlightLabel.lowercase()) {
            cells += WearDrawerCell.FlashlightCell
            inserted = true
        }
        cells += entry.cell
    }
    if (!inserted) cells += WearDrawerCell.FlashlightCell
    return cells
}

/** Chunks drawer cells into stock grid rows of [WearLauncherSpec.GRID_COLUMNS]. */
fun chunkWearDrawerRows(cells: List<WearDrawerCell>): List<List<WearDrawerCell>> =
    cells.chunked(WearLauncherSpec.GRID_COLUMNS)
