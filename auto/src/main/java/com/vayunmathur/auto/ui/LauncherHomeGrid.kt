package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlin.math.roundToInt

/**
 * Coolwalk App Launcher (`Route.AppLauncher`, matching `aa_03_launcher.png`):
 * full edge-to-edge dark surface (`#222222`) on compact `800x480` above the `80dp`
 * rail, 4-column grid with large `78dp` circular icons so 3 rows fit cleanly like
 * stock Android Auto 18.3, centered `#E8EAED` labels, and a subtle right scrollbar.
 */
@Composable
fun LauncherHomeGrid(
    apps: List<DiscoveredApp>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val cardShape = LocalCarCardShape.current
    val darkScheme =
        MaterialTheme.colorScheme.copy(
            surface = palette.launcherSurface,
            onSurface = palette.primaryText,
            surfaceVariant = palette.cardSurfaceElevated,
            onSurfaceVariant = palette.secondaryText,
        )
    CompositionLocalProvider(LocalCarPalette provides palette) {
        MaterialTheme(colorScheme = darkScheme) {
            Surface(
                modifier = modifier.fillMaxSize(),
                shape = cardShape,
                color = palette.launcherSurface,
            ) {
                if (apps.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.car_no_apps),
                        icon = { IconApps(tint = palette.secondaryText) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    return@Surface
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = if (maxWidth >= WIDE_LAUNCHER_CONTENT_WIDTH) 5 else 4
                    val compactHeight = maxHeight < TALL_LAUNCHER_HEIGHT
                    val iconSize = if (compactHeight) 78.dp else 84.dp
                    val verticalSpacing = if (compactHeight) 8.dp else 18.dp
                    val gridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding =
                            PaddingValues(
                                start = 24.dp,
                                end = 28.dp,
                                top = if (compactHeight) 14.dp else 22.dp,
                                bottom = if (compactHeight) 10.dp else 22.dp,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                    ) {
                        items(apps, key = { it.id }) { app ->
                            LauncherGridCell(
                                app = app,
                                iconSize = iconSize,
                                compact = compactHeight,
                                onOpen = { onOpen(app.id) },
                            )
                        }
                    }
                    LauncherGridScrollbar(
                        gridState = gridState,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }
        }
    }
}

@Composable
private fun LauncherGridCell(
    app: DiscoveredApp,
    iconSize: Dp,
    compact: Boolean,
    onOpen: () -> Unit,
) {
    val palette = CoolwalkDarkPalette
    val label = app.label.toString()
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 68.dp, minHeight = 68.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = 6.dp, vertical = if (compact) 4.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CarAppIcon(
            icon = app.icon,
            label = label,
            contentDescription = null,
            size = iconSize,
            fallbackKind = app.kind,
        )
        Text(
            text = label,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Normal,
            color = palette.primaryText,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun LauncherGridScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val info = gridState.layoutInfo
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo.size
    if (total <= 0 || visible <= 0 || (!gridState.canScrollForward && !gridState.canScrollBackward)) return

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxHeight()
                .width(12.dp)
                .padding(end = 6.dp, top = 12.dp, bottom = 12.dp),
    ) {
        val trackHeightPx = with(LocalDensity.current) { maxHeight.toPx().coerceAtLeast(1f) }
        val fraction = (visible.toFloat() / total.toFloat()).coerceIn(0.2f, 0.85f)
        val thumbHeightPx = (trackHeightPx * fraction).coerceAtLeast(with(LocalDensity.current) { 36.dp.toPx() })
        val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
        val progress =
            if (total > visible) {
                (gridState.firstVisibleItemIndex.toFloat() / (total - visible).coerceAtLeast(1)).coerceIn(0f, 1f)
            } else {
                0f
            }
        val offsetY = (maxOffsetPx * progress).roundToInt()
        val thumbHeightDp = with(LocalDensity.current) { thumbHeightPx.toDp() }
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, offsetY) }
                    .width(4.dp)
                    .height(thumbHeightDp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color(0xFF6B6E70)),
        )
    }
}

private val WIDE_LAUNCHER_CONTENT_WIDTH = 860.dp
private val TALL_LAUNCHER_HEIGHT = 450.dp
