package com.vayunmathur.youpipe.domain

/**
 * Pure geometry and gesture-threshold math for YouPipe's continuous bottom-sheet
 * video collapse animation into the docked mini-player bar.
 */
object VideoSheetDragMath {

    /** Release fraction at or above which the video sheet commits to collapsing. */
    const val COLLAPSE_PROGRESS_THRESHOLD = 0.30f

    /** Downward release velocity (px/s) that commits to collapse even before the distance threshold. */
    const val COLLAPSE_VELOCITY_PX_PER_SEC = 900f

    /** Upward release velocity (px/s) that cancels collapse and springs back to the full page. */
    const val EXPAND_VELOCITY_PX_PER_SEC = -900f

    /** Docked mini-player bar height matching `YouPipeNowPlayingBar` (44dp thumb + 2 * 8dp padding). */
    const val MINI_PLAYER_HEIGHT_DP = 60f

    /** Mini-player video thumbnail height, matching `YouPipeNowPlayingBar`. */
    const val MINI_PLAYER_THUMB_HEIGHT_DP = 44f

    /** Mini-player video thumbnail aspect ratio, matching `YouPipeNowPlayingBar`. */
    const val MINI_PLAYER_THUMB_ASPECT_RATIO = 16f / 9f

    /** Horizontal start padding of the thumbnail inside `YouPipeNowPlayingBar`. */
    const val MINI_PLAYER_THUMB_PADDING_H_DP = 12f

    /** Vertical top padding of the thumbnail inside `YouPipeNowPlayingBar`. */
    const val MINI_PLAYER_THUMB_PADDING_V_DP = 8f

    /** Corner radius of the thumbnail inside `YouPipeNowPlayingBar`. */
    const val MINI_PLAYER_THUMB_CORNER_DP = 8f

    /** Peak top corner radius of the sheet while detached mid-drag. */
    const val MAX_TOP_CORNER_RADIUS_DP = 16f

    private const val DETAILS_FADE_END = 0.55f
    private const val MINI_CHROME_FADE_START = 0.35f
    private const val MINI_CHROME_FADE_END = 0.90f
    private const val CORNER_RAMP_FRACTION = 0.15f
    private const val MAX_BACKDROP_DIM_ALPHA = 0.32f

    /** Interpolated bounds and corner radius for the video slot at a given collapse progress. */
    data class VideoMorphMetrics(
        val widthPx: Float,
        val heightPx: Float,
        val startPaddingPx: Float,
        val topPaddingPx: Float,
        val cornerRadiusDp: Float,
    )

    /**
     * Vertical travel distance in pixels from the top of the video page down to the docked
     * mini-player bar's top edge (accounting for the bottom navigation bar when popping to a tab).
     */
    fun collapseDistancePx(
        containerHeightPx: Float,
        miniBarHeightPx: Float,
        bottomBarClearancePx: Float = 0f,
    ): Float {
        if (containerHeightPx <= 0f) return 0f
        return (containerHeightPx - miniBarHeightPx - bottomBarClearancePx).coerceAtLeast(1f)
    }

    /** Clamps a raw vertical drag offset into `[0f, collapseDistancePx]`. */
    fun clampDragOffset(dragOffsetPx: Float, collapseDistancePx: Float): Float {
        if (collapseDistancePx <= 0f) return 0f
        return dragOffsetPx.coerceIn(0f, collapseDistancePx)
    }

    /** Normalized collapse progress in `[0f, 1f]` for [dragOffsetPx] over [collapseDistancePx]. */
    fun dragProgress(dragOffsetPx: Float, collapseDistancePx: Float): Float {
        if (collapseDistancePx <= 0f) return 0f
        return (dragOffsetPx / collapseDistancePx).coerceIn(0f, 1f)
    }

    /**
     * Decides on gesture release whether to animate to the collapsed mini-player (`true`) or
     * spring back to the full video screen (`false`).
     *
     * Strong upward velocity always cancels collapse; strong downward velocity commits to
     * collapse once the sheet has moved downward at all; otherwise [COLLAPSE_PROGRESS_THRESHOLD]
     * decides.
     */
    fun shouldCollapseOnRelease(progress: Float, velocityPxPerSec: Float): Boolean {
        val clamped = progress.coerceIn(0f, 1f)
        if (velocityPxPerSec <= EXPAND_VELOCITY_PX_PER_SEC) return false
        if (velocityPxPerSec >= COLLAPSE_VELOCITY_PX_PER_SEC && clamped > 0f) return true
        return clamped >= COLLAPSE_PROGRESS_THRESHOLD
    }

    /** Opacity of the details/tabs/description below the video as the sheet collapses. */
    fun detailsAlpha(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return (1f - clamped / DETAILS_FADE_END).coerceIn(0f, 1f)
    }

    /** Opacity of the mini-player bar chrome (surface, title, author, controls) during collapse. */
    fun miniBarChromeAlpha(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return ((clamped - MINI_CHROME_FADE_START) / (MINI_CHROME_FADE_END - MINI_CHROME_FADE_START))
            .coerceIn(0f, 1f)
    }

    /**
     * Top corner radius (dp) of the collapsing sheet: smoothly rounds as it pulls away from
     * the top edge and flattens back to `0dp` as it docks into the full-width mini-player bar.
     */
    fun sheetCornerRadiusDp(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return when {
            p <= 0f || p >= 1f -> 0f
            p < CORNER_RAMP_FRACTION -> MAX_TOP_CORNER_RADIUS_DP * (p / CORNER_RAMP_FRACTION)
            p > 1f - CORNER_RAMP_FRACTION -> MAX_TOP_CORNER_RADIUS_DP * ((1f - p) / CORNER_RAMP_FRACTION)
            else -> MAX_TOP_CORNER_RADIUS_DP
        }
    }

    /** Subtle backdrop dim behind the detached sheet while dragging down (`0f` at rest and docked). */
    fun backdropDimAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f || p >= 1f) return 0f
        return MAX_BACKDROP_DIM_ALPHA * (1f - p)
    }

    /** Interpolated header height from the full video height down to the compact 60dp mini-player. */
    fun miniBarHeaderHeightPx(
        fullVideoHeightPx: Float,
        miniBarHeightPx: Float,
        progress: Float,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        return lerp(fullVideoHeightPx.coerceAtLeast(miniBarHeightPx), miniBarHeightPx, p)
    }

    /** Interpolates the video surface container from full player size into the mini-player thumbnail. */
    fun interpolateVideoBox(
        fullWidthPx: Float,
        fullHeightPx: Float,
        miniThumbWidthPx: Float,
        miniThumbHeightPx: Float,
        miniStartPaddingPx: Float,
        miniTopPaddingPx: Float,
        progress: Float,
    ): VideoMorphMetrics {
        val p = progress.coerceIn(0f, 1f)
        return VideoMorphMetrics(
            widthPx = lerp(fullWidthPx, miniThumbWidthPx, p).coerceAtLeast(1f),
            heightPx = lerp(fullHeightPx, miniThumbHeightPx, p).coerceAtLeast(1f),
            startPaddingPx = lerp(0f, miniStartPaddingPx, p),
            topPaddingPx = lerp(0f, miniTopPaddingPx, p),
            cornerRadiusDp = lerp(0f, MINI_PLAYER_THUMB_CORNER_DP, p),
        )
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}
