package com.vayunmathur.launcher.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.launcher.domain.TvRowOrder
import com.vayunmathur.launcher.platform.TvTile
import com.vayunmathur.launcher.ui.TvHomeDesign

/** Space under each tile reserved for the caption; always composed so focus never shifts layout. */
val TvCaptionReserve = TvHomeDesign.CaptionReserve

/**
 * One 16:9 banner tile: art first, chrome only as state.
 *
 * - idle: full-bleed activity banner art (or a large-icon fallback on a solid
 *   surface colour, never a dark phone-style button); the caption shows at
 *   reduced alpha when labels are on, so apps are identifiable without focus.
 * - focused: the art lifts to [TvHomeDesign.FocusScale] inside its reserved
 *   slot (neighbours do not move), with a white keyline over a dark outline —
 *   the white reads on the dark background, the dark outline reads on white
 *   banners — and the caption goes full white.
 * - held (being moved): primary keyline at [TvHomeDesign.HeldScale], a MOVING
 *   badge, and every other tile dims, so the held tile is the only bright one.
 *
 * OK opens (or picks up / drops while reordering); holding OK or pressing
 * MENU opens the edit menu. Arrows while held move the tile; arrows while
 * idle are consumed by [onNavigate] so focus never wraps to another row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvBannerTile(
    tile: TvTile,
    tileWidth: Dp,
    artHeight: Dp,
    moving: Boolean,
    dimmed: Boolean,
    focusRequester: FocusRequester?,
    onPress: () -> Unit,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
    onFocusTile: (String) -> Unit = {},
    onNavigate: (rowDelta: Int, colDelta: Int) -> Boolean = { _, _ -> false },
    showLabel: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val scale = animatedFloat(
        when {
            moving -> TvHomeDesign.HeldScale
            focused -> TvHomeDesign.FocusScale
            else -> 1f
        },
    )
    val captionAlpha = animatedFloat(
        when {
            focused || moving -> 1f
            showLabel -> 0.72f
            else -> 0f
        },
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(tileWidth)
            .height(artHeight + TvCaptionReserve),
    ) {
        Box(
            modifier = Modifier
                .width(tileWidth)
                .height(artHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(
                    if (focused || moving) {
                        Modifier.shadow(18.dp, MaterialTheme.shapes.largeIncreased)
                    } else {
                        Modifier
                    },
                )
                .clip(MaterialTheme.shapes.largeIncreased)
                .background(
                    if (tile.banner != null) {
                        Color(0xFF1E1A1C)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                )
                .alpha(animatedFloat(if (dimmed && !moving) TvHomeDesign.DimmedAlpha else 1f))
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocusTile(tile.packageName)
                }
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    if (tile.banner != null) contentDescription = tile.label
                    if (moving) stateDescription = "Moving"
                }
                .combinedClickable(onClick = onPress, onLongClick = onEdit)
                .onPreviewKeyEvent { event ->
                    if (moving) {
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> { onMove(-1); true }
                            Key.DirectionRight -> { onMove(1); true }
                            Key.DirectionUp -> { onMove(-TvRowOrder.PER_ROW); true }
                            Key.DirectionDown -> { onMove(TvRowOrder.PER_ROW); true }
                            Key.Back -> false
                            Key.Menu -> true
                            else -> false
                        }
                    } else {
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Menu -> { onEdit(); true }
                            Key.DirectionLeft -> onNavigate(0, -1)
                            Key.DirectionRight -> onNavigate(0, 1)
                            Key.DirectionUp -> onNavigate(-1, 0)
                            Key.DirectionDown -> onNavigate(1, 0)
                            else -> false
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            TvBannerArt(tile = tile, widthDp = tileWidth, heightDp = artHeight)
            if (focused || moving) {
                val ringColor = if (moving) MaterialTheme.colorScheme.primary else Color.White
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(3.dp, Color.Black, MaterialTheme.shapes.largeIncreased)
                        .padding(3.dp)
                        .border(3.dp, ringColor, MaterialTheme.shapes.largeIncreased),
                )
            }
            if (moving) {
                Box(
                    modifier = Modifier.matchParentSize().padding(10.dp),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black, MaterialTheme.shapes.small)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "MOVING",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .width(tileWidth)
                .height(TvCaptionReserve)
                .padding(top = 8.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                text = tile.label,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alpha(captionAlpha),
            )
        }
    }
}

@Composable
private fun TvBannerArt(tile: TvTile, widthDp: Dp, heightDp: Dp) {
    val banner = tile.banner
    if (banner != null) {
        // Rasterise at the tile's exact on-screen size (previously a fixed 320x180dp,
        // density-multiplied regardless of the real tile), memoised per
        // package+version+install stamp, consistent with TvArtCache's stamp.
        val bitmap = rememberRaster(
            banner,
            widthDp.value.toInt().coerceAtLeast(1),
            heightDp.value.toInt().coerceAtLeast(1),
            cacheKey = "${tile.packageName}:${tile.versionCode}:${tile.lastUpdateTime}:banner",
        )
        if (bitmap != null) {
            val painter = remember(bitmap) { BitmapPainter(bitmap) }
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(animatedFloat(1f)),
            )
        } else {
            TvFallbackArt(tile = tile)
        }
    } else {
        TvFallbackArt(tile = tile)
    }
}

/** Large-icon fallback for apps without banner art: icon and name fill the 16:9 slot. */
@Composable
private fun TvFallbackArt(tile: TvTile) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        // At TV density the 16:9 slot can be ~72dp tall: size the icon from the
        // slot itself so icon + label always fit instead of clipping the label.
        val iconSize = (maxHeight * 0.42f).coerceIn(24.dp, 72.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val icon: Drawable? = tile.appIcon
            // Rasterise at the exact displayed size (previously a fixed 128dp),
            // memoised per package+version+install stamp.
            val iconDp = iconSize.value.toInt().coerceAtLeast(1)
            val bitmap = icon?.let {
                rememberRaster(
                    it,
                    iconDp,
                    iconDp,
                    cacheKey = "${tile.packageName}:${tile.versionCode}:${tile.lastUpdateTime}:icon",
                )
            }
            if (bitmap != null) {
                val painter = remember(bitmap) { BitmapPainter(bitmap) }
                Image(
                    painter = painter,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                )
            } else {
                IconApps(modifier = Modifier.size(iconSize * 0.8f).clearAndSetSemantics {}, tint = Color.White)
            }
            Text(
                text = tile.label,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
