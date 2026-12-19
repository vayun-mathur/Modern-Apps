package com.vayunmathur.watch.wear.domain

import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure responsive layout proportions for the single-screen Wear OS Now Playing
 * layout, matching the three-band structure of stock Wear OS Media Controls:
 * - Band 1 (top): track title + artist/app header clearing TimeText
 * - Band 2 (middle): previous / play-pause with circular progress ring / next
 * - Band 3 (bottom): compact volume and overflow/player-switcher controls
 *
 * All dimensions are in dp; fractions are in `0f..1f`.
 */
data class NowPlayingLayoutMetrics(
    val isLargeScreen: Boolean,
    val topPaddingDp: Float,
    val headerBottomPaddingDp: Float,
    val headerHeightDp: Float,
    val controlRowHeightDp: Float,
    val titleWidthFraction: Float,
    val subtitleWidthFraction: Float,
    val progressRingSizeDp: Float,
    val playButtonSizeDp: Float,
    val playIconSizeDp: Float,
    val sideButtonSizeDp: Float,
    val sideIconSizeDp: Float,
    val controlRowHorizontalPaddingDp: Float,
    val controlRowSpacingDp: Float,
    val bottomTopPaddingDp: Float,
    val bottomButtonWidthDp: Float,
    val bottomButtonHeightDp: Float,
    val bottomTwoButtonInsetDp: Float,
    val bottomThreeButtonInsetDp: Float,
)

private data class SizeTierPreset(
    val isLargeScreen: Boolean,
    val topPaddingPercent: Float,
    val headerBottomPaddingDp: Float,
    val minControlHeightDp: Float,
    val titleWidthFraction: Float,
    val subtitleWidthFraction: Float,
    val progressRingSizeDp: Float,
    val playButtonSizeDp: Float,
    val playIconSizeDp: Float,
    val sideButtonSizeDp: Float,
    val sideIconSizeDp: Float,
    val controlRowHorizontalPaddingDp: Float,
    val controlRowSpacingDp: Float,
    val bottomButtonWidthDp: Float,
    val bottomButtonHeightDp: Float,
)

private const val LARGE_SCREEN_HEIGHT_DP = 224
private const val MIN_HEADER_HEIGHT_DP = 68f
private const val CONTROL_HEIGHT_DIVISOR = 3f
private const val HEADER_REMAINING_DIVISOR = 2f
private const val PERCENT_DIVISOR = 100f
private const val BOTTOM_TOP_PADDING_PERCENT = 1.2f
private const val BOTTOM_TWO_BUTTON_INSET_PERCENT = 14.5f
private const val BOTTOM_THREE_BUTTON_INSET_PERCENT = 11.0f

private val LARGE_PRESET =
    SizeTierPreset(
        isLargeScreen = true,
        topPaddingPercent = 13.2f,
        headerBottomPaddingDp = 6f,
        minControlHeightDp = 80f,
        titleWidthFraction = 0.6672f,
        subtitleWidthFraction = 0.75f,
        progressRingSizeDp = 76f,
        playButtonSizeDp = 62f,
        playIconSizeDp = 28f,
        sideButtonSizeDp = 48f,
        sideIconSizeDp = 24f,
        controlRowHorizontalPaddingDp = 10f,
        controlRowSpacingDp = 6f,
        bottomButtonWidthDp = 44f,
        bottomButtonHeightDp = 32f,
    )

private val SMALL_PRESET =
    SizeTierPreset(
        isLargeScreen = false,
        topPaddingPercent = 12.0f,
        headerBottomPaddingDp = 2f,
        minControlHeightDp = 64f,
        titleWidthFraction = 0.648f,
        subtitleWidthFraction = 0.71f,
        progressRingSizeDp = 62f,
        playButtonSizeDp = 50f,
        playIconSizeDp = 24f,
        sideButtonSizeDp = 42f,
        sideIconSizeDp = 20f,
        controlRowHorizontalPaddingDp = 6f,
        controlRowSpacingDp = 4f,
        bottomButtonWidthDp = 38f,
        bottomButtonHeightDp = 30f,
    )

private fun screenPercentDp(
    screenDp: Int,
    percent: Float,
): Float = ceil((screenDp.coerceAtLeast(0).toFloat() * percent / PERCENT_DIVISOR).toDouble()).toFloat()

/** Computes single-screen Wear OS Now Playing layout dimensions for a watch viewport. */
fun computeNowPlayingMetrics(
    screenHeightDp: Int,
    screenWidthDp: Int = screenHeightDp,
): NowPlayingLayoutMetrics {
    val safeHeight = screenHeightDp.coerceAtLeast(1)
    val safeWidth = screenWidthDp.coerceAtLeast(1)
    val preset = if (safeHeight > LARGE_SCREEN_HEIGHT_DP) LARGE_PRESET else SMALL_PRESET
    val controlRowHeight = max(preset.minControlHeightDp, safeHeight / CONTROL_HEIGHT_DIVISOR)
    val headerHeight = max(MIN_HEADER_HEIGHT_DP, (safeHeight - controlRowHeight) / HEADER_REMAINING_DIVISOR)
    return NowPlayingLayoutMetrics(
        isLargeScreen = preset.isLargeScreen,
        topPaddingDp = screenPercentDp(safeHeight, preset.topPaddingPercent),
        headerBottomPaddingDp = preset.headerBottomPaddingDp,
        headerHeightDp = headerHeight,
        controlRowHeightDp = controlRowHeight,
        titleWidthFraction = preset.titleWidthFraction,
        subtitleWidthFraction = preset.subtitleWidthFraction,
        progressRingSizeDp = preset.progressRingSizeDp,
        playButtonSizeDp = preset.playButtonSizeDp,
        playIconSizeDp = preset.playIconSizeDp,
        sideButtonSizeDp = preset.sideButtonSizeDp,
        sideIconSizeDp = preset.sideIconSizeDp,
        controlRowHorizontalPaddingDp = preset.controlRowHorizontalPaddingDp,
        controlRowSpacingDp = preset.controlRowSpacingDp,
        bottomTopPaddingDp = screenPercentDp(safeHeight, BOTTOM_TOP_PADDING_PERCENT),
        bottomButtonWidthDp = preset.bottomButtonWidthDp,
        bottomButtonHeightDp = preset.bottomButtonHeightDp,
        bottomTwoButtonInsetDp = screenPercentDp(safeWidth, BOTTOM_TWO_BUTTON_INSET_PERCENT),
        bottomThreeButtonInsetDp = screenPercentDp(safeWidth, BOTTOM_THREE_BUTTON_INSET_PERCENT),
    )
}
