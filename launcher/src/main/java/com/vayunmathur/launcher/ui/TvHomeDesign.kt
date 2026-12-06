package com.vayunmathur.launcher.ui

import androidx.compose.ui.unit.dp

/**
 * The TV home's 10-foot design tokens, in one place so every row agrees.
 *
 * Overscan: consumer TVs crop the outer ~3.5% of the picture, so all focusable
 * content lives inside [OverscanHorizontal] / [OverscanVertical] and only the
 * background gradient bleeds to the edge. Type and targets are sized for a
 * sofa: nothing focusable is smaller than [MinTarget], captions and row titles
 * use the theme's large styles, and the clock uses the display style.
 *
 * Motion values (library.ui helpers only, never raw animation specs):
 * - focused banner: scale [FocusScale] + 3dp white keyline over a dark outline,
 *   on the theme's default spatial spec via animatedFloat;
 * - held banner: scale [HeldScale] + primary keyline + MOVING badge;
 * - action/input tiles: same halo at [FocusScale], so focus reads identically
 *   in every row;
 * - banner art fades in on the effects spec once its bitmap is rasterised;
 * - neighbours glide to their new slots on Motion.reorder() (150ms), unchanged.
 */
object TvHomeDesign {
    val OverscanHorizontal = 56.dp
    val OverscanVertical = 36.dp
    val RowGap = 16.dp
    val SectionGap = 28.dp
    val TileGap = 16.dp
    val CaptionReserve = 30.dp
    val MinTarget = 72.dp
    val ActionTileHeight = 88.dp
    const val FocusScale = 1.06f
    const val HeldScale = 1.08f
    const val DimmedAlpha = 0.45f
}
