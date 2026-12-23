package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FadeVisibility
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** Idle delay before the PDF page scrubber hides itself. */
internal const val PDF_SCROLLER_HIDE_DELAY_MS = 1500L

/**
 * Return the trimmed custom `/PageLabels` entry for 0-based [pageIndex0] when
 * non-blank and distinct from physical 1-based numbering, or `null` otherwise.
 */
internal fun customPageLabel(
    pageIndex0: Int,
    pageLabels: List<String>,
): String? {
    val label = pageLabels.getOrNull(pageIndex0)?.trim().orEmpty()
    if (label.isEmpty() || label == (pageIndex0 + 1).toString()) return null
    return label
}

/**
 * Format the page indicator for top-bar chrome and accessibility.
 *
 * When a custom PDF `/PageLabels` entry applies (e.g. Roman front-matter `"iv"`
 * or section prefix `"A-1"`), returns `"$label (${pageIndex0 + 1}/$pageCount)"`.
 * Otherwise preserves the physical `"${pageIndex0 + 1} / $pageCount"` output.
 */
internal fun formatPageLabelBadge(
    pageIndex0: Int,
    pageCount: Int,
    pageLabels: List<String>,
): String {
    val physical = pageIndex0 + 1
    val label = customPageLabel(pageIndex0, pageLabels)
    return if (label != null) "$label ($physical/$pageCount)" else "$physical / $pageCount"
}

/**
 * Format the slim right-edge scrubber badge in [PdfPageScroller].
 *
 * Shows `"$label · ${pageIndex0 + 1}/$pageCount"` when a custom label applies,
 * or `"${pageIndex0 + 1} / $pageCount"` on standard PDFs (zero regression).
 */
internal fun formatScrollerPageBadge(
    pageIndex0: Int,
    pageCount: Int,
    pageLabels: List<String>,
): String {
    val physical = pageIndex0 + 1
    val label = customPageLabel(pageIndex0, pageLabels)
    return if (label != null) "$label · $physical/$pageCount" else "$physical / $pageCount"
}

/** 0-based page index currently visible in [scroll]. */
internal fun currentScrollPageIndex(
    scroll: SafePdfScrollState,
    pageCount: Int,
): Int {
    val maxIdx = (pageCount - 1).coerceAtLeast(0)
    val pageH = scroll.contentHeightPx() / pageCount.coerceAtLeast(1)
    return if (pageH > 0f) {
        (scroll.scrollPx / pageH).toInt().coerceIn(0, maxIdx)
    } else {
        scroll.currentPage().coerceIn(0, maxIdx)
    }
}

/**
 * Compact tonal pill showing the active `/PageLabels` entry inside the
 * transparent [com.vayunmathur.library.ui.TopAppBarOverlay]. Uses the same
 * opaque `secondaryContainer` / `onSecondaryContainer` pair as the overlay
 * icon buttons so it stays legible over white PDF pages in both light and dark
 * themes.
 */
@Composable
internal fun PdfTopBarPageLabel(
    scroll: SafePdfScrollState,
    pageCount: Int,
    pageLabels: List<String>,
    modifier: Modifier = Modifier,
) {
    if (pageCount <= 0 || pageLabels.isEmpty()) return
    val pageIndex = currentScrollPageIndex(scroll, pageCount)
    val badge = formatPageLabelBadge(pageIndex, pageCount, pageLabels)
    val custom = customPageLabel(pageIndex, pageLabels)
    val baseDesc = stringResource(R.string.page_indicator, pageIndex + 1, pageCount)
    val desc = if (custom != null) "$custom, $baseDesc" else baseDesc
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = badge,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                    .semantics { contentDescription = desc },
        )
    }
}

/**
 * Draggable page-number scrubber for the right edge. The pill's y position tracks
 * the scroll fraction of the single [SafePdfScrollState] offset, and dragging it
 * moves that same offset — no list scroll to fight. Auto-hides after
 * [PDF_SCROLLER_HIDE_DELAY_MS] of scroll inactivity and reappears while scrolling
 * or dragging.
 */
@Composable
internal fun PdfPageScroller(
    scroll: SafePdfScrollState,
    zoom: SafePdfZoomState,
    pageCount: Int,
    pageLabels: List<String> = emptyList(),
) {
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var thumbHeightPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }

    LaunchedEffect(scroll) {
        snapshotFlow {
            Pair(scroll.isScrolling || dragging, scroll.scrollPx)
        }.collectLatest { (active, _) ->
            visible = true
            if (!active) {
                delay(PDF_SCROLLER_HIDE_DELAY_MS)
                visible = false
            }
        }
    }

    val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1).toFloat()
    val latestTravelPx = rememberUpdatedState(travelPx)
    val latestZoom = rememberUpdatedState(zoom.zoom)
    val thumbOffsetPx = scroll.progress(zoom.zoom) * travelPx
    val currentPageIndex = currentScrollPageIndex(scroll, pageCount)
    val currentPage = currentPageIndex + 1
    val badgeText = formatScrollerPageBadge(currentPageIndex, pageCount, pageLabels)
    val customLabel = customPageLabel(currentPageIndex, pageLabels)
    val basePageDesc = stringResource(R.string.page_indicator, currentPage, pageCount)
    val pageDesc = if (customLabel != null) "$customLabel, $basePageDesc" else basePageDesc

    val topInset = with(LocalDensity.current) { scroll.topPaddingPx.toDp() }
    Box(
        Modifier
            .fillMaxSize()
            .padding(top = topInset)
            .onSizeChanged { trackHeightPx = it.height },
    ) {
        FadeVisibility(
            visible = visible,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, thumbOffsetPx.roundToInt()) },
        ) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .padding(end = 8.dp)
                        .semantics { contentDescription = pageDesc }
                        .pointerInput(scroll, pageCount) {
                            try {
                                detectVerticalDragGestures(
                                    onDragStart = { dragging = true },
                                    onDragEnd = { dragging = false },
                                    onDragCancel = { dragging = false },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val z = latestZoom.value
                                        val range = scroll.range(z)
                                        scroll.scrollTo(scroll.scrollPx + dragAmount / latestTravelPx.value * range, z)
                                    },
                                )
                            } finally {
                                dragging = false
                            }
                        }.onSizeChanged { thumbHeightPx = it.height },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .background(Color(0xCC000000), MaterialTheme.shapes.large)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
