package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.SecondaryTabRow
import com.vayunmathur.library.ui.Tab
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.BottomNavBarHeight
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.domain.VideoSheetDragMath
import com.vayunmathur.youpipe.platform.VideoDetailActions
import com.vayunmathur.youpipe.platform.VideoDetailUiState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The video screen with the player supplied as a slot.
 *
 * Stateless, so the store listing preview can render it — which is also why the player is a
 * slot rather than a call: Layoutlib cannot draw an ExoPlayer surface, so a preview simply
 * leaves it out.
 *
 * On expanded widths (large tablets, ChromeOS, desktop) the tabs become a side-by-side
 * two-pane: player, details and description scroll in the left pane while comments and
 * related fill the right pane.
 */
@Composable
fun VideoDetailScreen(
    state: VideoDetailUiState,
    actions: VideoDetailActions,
    fullscreen: Boolean = false,
    /** Which of comments / related / description opens first. A seam for the previews. */
    initialTab: Int = 0,
    /** Morphs the title out of the feed row the user tapped. Null when nothing morphs into it. */
    titleSharedKey: Any? = null,
    sheetDragState: VideoSheetDragState? = null,
    miniPlayerAuthor: String = "",
    miniPlayerIsPlaying: Boolean = false,
    landsOnBottomNav: Boolean = false,
    player: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    val miniBarHeightPx = with(density) { VideoSheetDragMath.MINI_PLAYER_HEIGHT_DP.dp.toPx() }
    val bottomClearancePx = if (landsOnBottomNav) with(density) { BottomNavBarHeight.toPx() } else 0f
    val progress = if (fullscreen) 0f else (sheetDragState?.progress ?: 0f)
    val dragOffsetPx = if (fullscreen) 0f else (sheetDragState?.dragOffsetPx ?: 0f)
    val detailsAlpha = VideoSheetDragMath.detailsAlpha(progress)
    val miniChromeAlpha = VideoSheetDragMath.miniBarChromeAlpha(progress)
    val topCornerDp = VideoSheetDragMath.sheetCornerRadiusDp(progress)
    val backdropDim = VideoSheetDragMath.backdropDimAlpha(progress)
    val effectiveTitleKey = if (progress > 0f) null else titleSharedKey
    val sheetBgColor = MaterialTheme.colorScheme.background

    AppScaffold(
        topBar = {},
        containerColor = if (progress > 0f) Color.Transparent else sheetBgColor,
    ) { paddingValues ->
        val insetModifier = if (fullscreen) {
            Modifier.padding(
                top = paddingValues.calculateTopPadding(),
                bottom = paddingValues.calculateBottomPadding(),
            )
        } else {
            Modifier.padding(paddingValues)
        }
        Box(
            modifier = insetModifier
                .fillMaxSize()
                .then(if (backdropDim > 0f) Modifier.background(Color.Black.copy(alpha = backdropDim)) else Modifier)
                .onSizeChanged { size ->
                    if (!fullscreen && sheetDragState != null) {
                        sheetDragState.updateCollapseDistance(
                            VideoSheetDragMath.collapseDistancePx(
                                containerHeightPx = size.height.toFloat(),
                                miniBarHeightPx = miniBarHeightPx,
                                bottomBarClearancePx = bottomClearancePx,
                            ),
                        )
                    }
                },
        ) {
            if (state.loaded) {
                if (fullscreen) {
                    Column(Modifier.fillMaxSize()) {
                        player()
                        VideoDetails(state, actions, effectiveTitleKey)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = dragOffsetPx
                                shape = RoundedCornerShape(topStart = topCornerDp.dp, topEnd = topCornerDp.dp)
                                clip = topCornerDp > 0f
                            },
                    ) {
                        if (detailsAlpha > 0f) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = detailsAlpha }
                                    .background(sheetBgColor),
                            )
                        }
                        if (isExpandedWidth()) {
                            Box(Modifier.fillMaxSize()) {
                                VideoSheetMiniBarChrome(
                                    title = state.title,
                                    author = miniPlayerAuthor,
                                    isPlaying = miniPlayerIsPlaying,
                                    alpha = miniChromeAlpha,
                                )
                                Row(Modifier.fillMaxSize()) {
                                    Column(
                                        Modifier
                                            .weight(0.62f)
                                            .fillMaxHeight()
                                            .verticalScroll(rememberScrollState(), enabled = progress == 0f),
                                    ) {
                                        CollapsingVideoSlot(progress = progress, player = player)
                                        Column(Modifier.graphicsLayer { alpha = detailsAlpha }) {
                                            VideoDetails(state, actions, effectiveTitleKey)
                                            LinkifiedText(
                                                text = state.description,
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.padding(16.dp),
                                            )
                                        }
                                    }
                                    VerticalDivider(Modifier.graphicsLayer { alpha = detailsAlpha })
                                    Column(
                                        Modifier
                                            .weight(0.38f)
                                            .fillMaxHeight()
                                            .graphicsLayer { alpha = detailsAlpha },
                                    ) {
                                        DetailTabs(
                                            state,
                                            actions,
                                            initialTab.coerceIn(0, 1),
                                            withDescription = false,
                                        )
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth()) {
                                    VideoSheetMiniBarChrome(
                                        title = state.title,
                                        author = miniPlayerAuthor,
                                        isPlaying = miniPlayerIsPlaying,
                                        alpha = miniChromeAlpha,
                                    )
                                    CollapsingVideoSlot(progress = progress, player = player)
                                }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .graphicsLayer { alpha = detailsAlpha },
                                ) {
                                    VideoDetails(state, actions, effectiveTitleKey)
                                    DetailTabs(
                                        state,
                                        actions,
                                        initialTab,
                                        withDescription = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Keeps [player] in one stable composition slot while smoothly interpolating its size,
 * inset padding, and rounded corners from the full player into the 44dp mini-player thumbnail.
 */
@Composable
private fun CollapsingVideoSlot(
    progress: Float,
    player: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val miniBarHeightPx = with(density) { VideoSheetDragMath.MINI_PLAYER_HEIGHT_DP.dp.toPx() }
    val miniThumbHeightPx = with(density) { VideoSheetDragMath.MINI_PLAYER_THUMB_HEIGHT_DP.dp.toPx() }
    val miniThumbWidthPx = miniThumbHeightPx * VideoSheetDragMath.MINI_PLAYER_THUMB_ASPECT_RATIO
    val miniStartPx = with(density) { VideoSheetDragMath.MINI_PLAYER_THUMB_PADDING_H_DP.dp.toPx() }
    val miniTopPx = with(density) { VideoSheetDragMath.MINI_PLAYER_THUMB_PADDING_V_DP.dp.toPx() }
    var restHeightPx by remember { mutableIntStateOf(0) }
    val cornerDp = if (progress > 0f) {
        VideoSheetDragMath.MINI_PLAYER_THUMB_CORNER_DP * progress.coerceIn(0f, 1f)
    } else {
        0f
    }

    Layout(
        content = {
            Box(
                Modifier.graphicsLayer {
                    shape = RoundedCornerShape(cornerDp.dp)
                    clip = cornerDp > 0f
                },
            ) {
                player()
            }
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        if (progress <= 0f) {
            val placeable = measurables[0].measure(constraints.copy(minHeight = 0))
            if (placeable.height > 0) restHeightPx = placeable.height
            layout(maxWidth, placeable.height) {
                placeable.place(0, 0)
            }
        } else {
            val fullH = restHeightPx.takeIf { it > 0 }?.toFloat()
                ?: (maxWidth / VideoSheetDragMath.MINI_PLAYER_THUMB_ASPECT_RATIO)
            val metrics = VideoSheetDragMath.interpolateVideoBox(
                fullWidthPx = maxWidth.toFloat(),
                fullHeightPx = fullH,
                miniThumbWidthPx = miniThumbWidthPx,
                miniThumbHeightPx = miniThumbHeightPx,
                miniStartPaddingPx = miniStartPx,
                miniTopPaddingPx = miniTopPx,
                progress = progress,
            )
            val headerH = VideoSheetDragMath.miniBarHeaderHeightPx(fullH, miniBarHeightPx, progress)
                .roundToInt()
                .coerceAtLeast(1)
            val w = metrics.widthPx.roundToInt().coerceIn(1, maxWidth.coerceAtLeast(1))
            val h = metrics.heightPx.roundToInt().coerceIn(1, headerH)
            val placeable = measurables[0].measure(Constraints.fixed(w, h))
            layout(maxWidth, headerH) {
                placeable.place(metrics.startPaddingPx.roundToInt(), metrics.topPaddingPx.roundToInt())
            }
        }
    }
}

/**
 * The comments/related(/description) pager under — or, on expanded widths, beside — the
 * player. Split out so the compact tabbed column and the expanded side pane share one
 * implementation; on expanded widths the description already scrolls under the player,
 * so [withDescription] drops its tab.
 */
@Composable
internal fun DetailTabs(
    state: VideoDetailUiState,
    actions: VideoDetailActions,
    initialTab: Int,
    withDescription: Boolean,
    modifier: Modifier = Modifier,
) {
    val tabLabels = if (withDescription) {
        listOf(R.string.label_comments, R.string.label_related_videos, R.string.label_description)
    } else {
        listOf(R.string.label_comments, R.string.label_related_videos)
    }
    val pagerState = rememberPagerState(
        initialPage = initialTab.coerceIn(0, tabLabels.size - 1),
        pageCount = { tabLabels.size },
    )
    val coroutineScope = rememberCoroutineScope()

    Column(modifier) {
        SecondaryTabRow(selectedTabIndex = pagerState.currentPage) {
            tabLabels.forEachIndexed { index, labelRes ->
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(index) } }
                ) {
                    Text(
                        stringResource(labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                    )
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.Top // Ensures content starts at top
        ) { page ->
            when (page) {
                0 -> CommentsSection(state.comments)
                1 -> RelatedVideosSection(state.relatedVideos, actions::openVideo)
                else -> DescriptionSection(state.description)
            }
        }
    }
}
