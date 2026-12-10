package com.vayunmathur.library.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val PULSE_START_ALPHA = 0.72f
private const val PULSE_END_ALPHA = 0.34f
private const val PULSE_DURATION_MS = 900

private val ROW_TITLE_FRACTIONS = floatArrayOf(0.62f, 0.78f, 0.54f, 0.71f, 0.66f, 0.82f, 0.58f, 0.74f)
private val ROW_SUBTITLE_FRACTIONS = floatArrayOf(0.42f, 0.56f, 0.38f, 0.48f, 0.52f, 0.36f, 0.46f, 0.40f)
private val CHIP_WIDTHS = listOf(68.dp, 92.dp, 76.dp, 84.dp, 64.dp)

/**
 * Shared pulsing alpha for startup loading skeletons. Starts at [PULSE_START_ALPHA]
 * on frame 0 so Layoutlib screenshot captures stay deterministic.
 */
@Composable
fun rememberLoadingPulseAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "loading-placeholder-pulse")
    val alpha by transition.animateFloat(
        initialValue = PULSE_START_ALPHA,
        targetValue = PULSE_END_ALPHA,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = PULSE_DURATION_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "loading-placeholder-alpha",
    )
    return alpha
}

/** Single pulsing placeholder block for `Route.Loading` screens. */
@Composable
fun LoadingPlaceholderBlock(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    alpha: Float = rememberLoadingPulseAlpha(),
) {
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(color.copy(alpha = alpha)),
    )
}

/** Row of pill-shaped filter/category chip placeholders. */
@Composable
fun LoadingChipRow(
    modifier: Modifier = Modifier,
    count: Int = 4,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val alpha = rememberLoadingPulseAlpha()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        repeat(count) { index ->
            val width = CHIP_WIDTHS[index % CHIP_WIDTHS.size]
            LoadingPlaceholderBlock(
                modifier =
                    Modifier
                        .width(width)
                        .height(32.dp),
                shape = CircleShape,
                color = color,
                alpha = alpha,
            )
        }
    }
}

/**
 * Home-screen list skeleton for `Route.Loading`: renders [count] `ListItem`-proportioned
 * placeholder rows with natural width variation. Uses a plain `Column` so it nests safely
 * inside scaffolds, bottom sheets, or lazy list items.
 */
@Composable
fun LoadingListPlaceholder(
    modifier: Modifier = Modifier,
    count: Int = 8,
    showLeading: Boolean = true,
    leadingCircular: Boolean = true,
    showTrailing: Boolean = false,
    lines: Int = 2,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val alpha = rememberLoadingPulseAlpha()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(contentPadding),
    ) {
        repeat(count) { index ->
            val titleFraction = ROW_TITLE_FRACTIONS[index % ROW_TITLE_FRACTIONS.size]
            val subFraction = ROW_SUBTITLE_FRACTIONS[index % ROW_SUBTITLE_FRACTIONS.size]
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                if (showLeading) {
                    LoadingPlaceholderBlock(
                        modifier = Modifier.size(40.dp),
                        shape = if (leadingCircular) CircleShape else MaterialTheme.shapes.small,
                        color = color,
                        alpha = alpha,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    LoadingPlaceholderBlock(
                        modifier =
                            Modifier
                                .fillMaxWidth(titleFraction)
                                .height(16.dp),
                        color = color,
                        alpha = alpha,
                    )
                    if (lines >= 2) {
                        LoadingPlaceholderBlock(
                            modifier =
                                Modifier
                                    .fillMaxWidth(subFraction)
                                    .height(12.dp),
                            color = color,
                            alpha = alpha,
                        )
                    }
                    if (lines >= 3) {
                        LoadingPlaceholderBlock(
                            modifier =
                                Modifier
                                    .fillMaxWidth((subFraction + 0.14f).coerceAtMost(0.85f))
                                    .height(12.dp),
                            color = color,
                            alpha = alpha,
                        )
                    }
                }
                if (showTrailing) {
                    LoadingPlaceholderBlock(
                        modifier =
                            Modifier
                                .width(44.dp)
                                .height(16.dp),
                        color = color,
                        alpha = alpha,
                    )
                }
            }
        }
    }
}

/**
 * Stacked Material 3 card skeletons for dashboard/feed `Route.Loading` screens.
 */
@Composable
fun LoadingCardColumn(
    modifier: Modifier = Modifier,
    count: Int = 4,
    cardHeight: Dp = 112.dp,
    contentPadding: PaddingValues = PaddingValues(Spacing.lg),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    blockColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val alpha = rememberLoadingPulseAlpha()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        repeat(count) { index ->
            val titleFraction = ROW_TITLE_FRACTIONS[index % ROW_TITLE_FRACTIONS.size]
            val subFraction = ROW_SUBTITLE_FRACTIONS[index % ROW_SUBTITLE_FRACTIONS.size]
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(cardHeight)
                        .clip(MaterialTheme.shapes.large)
                        .background(containerColor)
                        .padding(Spacing.lg),
                verticalArrangement = Arrangement.Center,
            ) {
                LoadingPlaceholderBlock(
                    modifier =
                        Modifier
                            .fillMaxWidth(titleFraction)
                            .height(18.dp),
                    color = blockColor,
                    alpha = alpha,
                )
                Spacer(Modifier.height(Spacing.sm))
                LoadingPlaceholderBlock(
                    modifier =
                        Modifier
                            .fillMaxWidth(subFraction)
                            .height(13.dp),
                    color = blockColor,
                    alpha = alpha,
                )
                Spacer(Modifier.height(Spacing.md))
                LoadingPlaceholderBlock(
                    modifier =
                        Modifier
                            .fillMaxWidth((titleFraction + 0.12f).coerceAtMost(0.92f))
                            .height(13.dp),
                    color = blockColor,
                    alpha = alpha,
                )
            }
        }
    }
}

/**
 * Grid of rounded pulsing tile placeholders for media/gallery/poster `Route.Loading` screens.
 */
@Composable
fun LoadingGridPlaceholder(
    modifier: Modifier = Modifier,
    columns: Int = 3,
    rows: Int = 5,
    aspectRatio: Float = 1f,
    spacing: Dp = Spacing.xs,
    shape: Shape = MaterialTheme.shapes.small,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val alpha = rememberLoadingPulseAlpha()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                repeat(columns) {
                    LoadingPlaceholderBlock(
                        modifier =
                            Modifier
                                .weight(1f)
                                .aspectRatio(aspectRatio),
                        shape = shape,
                        color = color,
                        alpha = alpha,
                    )
                }
            }
        }
    }
}
