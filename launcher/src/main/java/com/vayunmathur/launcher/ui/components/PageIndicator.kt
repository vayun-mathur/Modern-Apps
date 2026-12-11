package com.vayunmathur.launcher.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import kotlin.math.roundToInt

/**
 * Page dots, with the active one sliding between them. Hidden for a single page, where they only
 * take up room.
 *
 * Geometry is Launcher3's: `page_indicator_dot_size` 6dp dots,
 * `page_indicator_gap_width` 4dp apart, in a `workspace_page_indicator_height`
 * 24dp strip, every dot the same size. [scrollProgress] is the pager's
 * position as a fraction of a page — 1.5 meaning halfway between pages one
 * and two — and the active dot follows it continuously, which is what makes
 * the indicator part of the gesture rather than a repaint after the fact.
 *
 * A lambda, and read only inside [drawBehind], for a reason worth stating: the pager's offset
 * changes every frame of a fling. Read at composition scope it would recompose the whole workspace
 * column sixty times a second, and page-fling jank is precisely what the launcher's single
 * gesture owner exists to prevent.
 */
@Composable
fun PageIndicator(
    pageCount: Int,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (pageCount <= 1) return
    val color = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = modifier
            .height(INDICATOR_HEIGHT)
            .fillMaxWidth()
            .semantics {
                val page = scrollProgress().roundToInt().coerceIn(0, pageCount - 1)
                contentDescription = "Page ${page + 1} of $pageCount"
            }
            .drawBehind {
                val dot = DOT.toPx()
                val gap = GAP.toPx()
                val step = dot + gap
                val row = pageCount * dot + (pageCount - 1) * gap
                val left = (size.width - row) / 2f
                val centreY = size.height / 2f

                repeat(pageCount) { page ->
                    drawCircle(
                        color = color,
                        radius = dot / 2f,
                        center = Offset(left + page * step + dot / 2f, centreY),
                        alpha = UNSELECTED_ALPHA,
                    )
                }

                // The active dot travels with the pager between its neighbours;
                // same size as every other dot, only its alpha sets it apart.
                val progress = scrollProgress().coerceIn(0f, (pageCount - 1).toFloat())
                drawCircle(
                    color = color,
                    radius = dot / 2f,
                    center = Offset(left + progress * step + dot / 2f, centreY),
                    alpha = SELECTED_ALPHA,
                )
            },
    )
}

/** Launcher3 `page_indicator_dot_size` / `page_indicator_gap_width` / indicator strip height. */
private val DOT = 6.dp
private val GAP = 4.dp
private val INDICATOR_HEIGHT = 24.dp
private const val SELECTED_ALPHA = 0.9f
private const val UNSELECTED_ALPHA = 0.35f
