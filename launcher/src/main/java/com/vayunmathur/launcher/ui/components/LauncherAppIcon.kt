package com.vayunmathur.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vayunmathur.launcher.platform.ComponentKey
import com.vayunmathur.launcher.platform.LocalIconLoader
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Icon edge at the default 5-column grid before the user's scale factor:
 * GrapheneOS Launcher3's 5-column handheld cell (`iconSize52dp` = 57dp in
 * device_profiles.xml). Other column counts use
 * [com.vayunmathur.launcher.domain.Launcher3Geometry.iconSizeDp].
 */
val LauncherIconSize = 57.dp

/**
 * The dispatcher every icon rasterises on, with its concurrency bounded.
 *
 * Each miss is a binder call to resolve the activity, a `Drawable` load out of another app's
 * resources and a bitmap rasterisation, and opening the drawer asks for a hundred and fifty of them
 * at once. On bare [Dispatchers.IO] that is a hundred and fifty threads contending for binder and
 * allocating bitmaps simultaneously, which is slower in wall-clock terms than doing them in batches
 * *and* it starves everything else on the device while it happens.
 *
 * Bounded, but not narrowly. The bound has to stay comfortably above the number of icons visible at
 * once, or loading becomes visibly sequential: at two, a folder's four children appeared one at a
 * time behind the rest of the workspace, which reads as a folder with one app in it.
 */
internal val IconLoadDispatcher = Dispatchers.IO.limitedParallelism(8)

/**
 * One app icon.
 *
 * Drawn with `Image(bitmap = ...)` rather than through the shared `Icon…()` helpers, because
 * an icon from `LauncherApps` is an arbitrary `Drawable` — adaptive, sometimes animated,
 * sometimes badged for a work profile — and neither `ImageVector` nor `Painter` can represent
 * one. Rasterisation happens off the main thread the first time and comes from
 * [com.vayunmathur.launcher.platform.IconCache] afterwards. Until it resolves, and for an app
 * whose icon fails to load at all, a placeholder is drawn so the grid never reflows.
 *
 * This is not a hole in the "all icons come from `Icons.kt`" rule: that rule governs semantic
 * UI glyphs — the settings cog, the back arrow — which still all come from there. These are
 * third-party app artwork.
 */
@Composable
fun LauncherAppIcon(
    key: ComponentKey?,
    label: String,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    showLabel: Boolean = true,
    dimmed: Boolean = false,
    labelMaxLines: Int = 1,
    iconSize: androidx.compose.ui.unit.Dp = LauncherIconSize,
    labelTextSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    labelTopPadding: androidx.compose.ui.unit.Dp = 4.dp,
    onWallpaper: Boolean = false,
    showDot: Boolean = false,
) {
    val loader = LocalIconLoader.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key, loader, loader.iconRevision) {
        val target = key ?: return@produceState
        value = withContext(IconLoadDispatcher) { loader.appIcon(target) }
    }

    val semanticDescription = buildString {
        append(label)
        if (showDot && label.isNotBlank()) append(", unread notifications")
        if (dimmed && label.isNotBlank()) append(", unavailable")
    }.ifBlank { null }

    LauncherIconCell(
        label = label,
        modifier = modifier,
        showLabel = showLabel,
        dimmed = dimmed,
        labelMaxLines = labelMaxLines,
        labelTextSize = labelTextSize,
        labelTopPadding = labelTopPadding,
        onWallpaper = onWallpaper,
        semanticLabel = semanticDescription,
    ) {
        Box {
            LauncherIconImage(bitmap, scale, iconSize)
            if (showDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(com.vayunmathur.launcher.domain.Launcher3Geometry.NotificationDotSizeDp.dp)
                        .background(Color(0xFFB3261E), CircleShape),
                )
            }
        }
    }
}

/**
 * The icon artwork, or the placeholder when there is none.
 *
 * Internal so [LauncherItemIcon] can draw shortcut artwork the same way; a second copy of
 * this would be a second chance for an icon to end up a different size.
 */
@Composable
internal fun LauncherIconImage(
    bitmap: ImageBitmap?,
    scale: Float,
    iconSize: androidx.compose.ui.unit.Dp = LauncherIconSize,
) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(iconSize * scale),
        )
    } else {
        IconApps(Modifier.size(iconSize * scale).clearAndSetSemantics {})
    }
}

/**
 * The icon-over-label arrangement every cell shares.
 *
 * One place, so an app, a shortcut and a folder are all exactly the same size with their
 * labels on the same baseline — a grid of mismatched icons is the thing this prevents.
 */
@Composable
internal fun LauncherIconCell(
    label: String,
    modifier: Modifier,
    showLabel: Boolean,
    dimmed: Boolean,
    labelMaxLines: Int = 1,
    labelTextSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    labelTopPadding: androidx.compose.ui.unit.Dp = 4.dp,
    onWallpaper: Boolean = false,
    semanticLabel: String? = label.ifBlank { null },
    icon: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Launcher3 dynamic_grid_cell_padding_x (8dp) inside every cell.
            .padding(horizontal = 8.dp)
            .alpha(if (dimmed) DIMMED_ALPHA else 1f)
            .semantics(mergeDescendants = true) {
                if (!showLabel && semanticLabel != null) {
                    contentDescription = semanticLabel
                } else if (semanticLabel != null && semanticLabel != label) {
                    contentDescription = semanticLabel
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon()
        if (showLabel) {
            // Launcher3 draws workspace labels in `workspace_text_color`
            // (white) with a double shadow (`DoubleShadowBubbleTextView`):
            // an ambient shadow under a key shadow. Drawer labels sit on a
            // surface instead and take `onSurface` with no shadow. One
            // Compose `Shadow` carries a single shadow, so the ambient pass
            // is a second draw of the same text underneath the key pass.
            val labelColor = if (onWallpaper) {
                androidx.compose.ui.graphics.Color.White
            } else {
                MaterialTheme.colorScheme.onSurface
            }
            val labelModifier = Modifier.padding(top = labelTopPadding, start = 2.dp, end = 2.dp)
            if (onWallpaper) {
                androidx.compose.foundation.layout.Box(modifier = labelModifier) {
                    Text(
                        label,
                        // Shadow-only pass: hidden from semantics so the
                        // label still reads as one node.
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelSmall.copy(
                            shadow = ambientShadow(density),
                        ),
                        color = labelColor,
                        fontSize = labelTextSize,
                        maxLines = labelMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            shadow = labelShadow(density),
                        ),
                        color = labelColor,
                        fontSize = labelTextSize,
                        maxLines = labelMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = labelColor,
                    fontSize = labelTextSize,
                    maxLines = labelMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = labelModifier,
                )
            }
        }
    }
}

/** Enough to read as "present but not usable" without looking like a rendering bug. */
private const val DIMMED_ALPHA = 0.4f

/**
 * Launcher3's *key* shadow on an icon label: `keyShadowBlur` 0.5dp at `keyShadowOffset` 0.5dp, in
 * `workspaceKeyShadowColor` `#89000000`.
 */
private fun labelShadow(density: Density): Shadow = with(density) {
    Shadow(
        color = Color(0x89000000),
        offset = Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
        blurRadius = 0.5.dp.toPx(),
    )
}

/**
 * The ambient half of `DoubleShadowBubbleTextView`: a soft, offset-free
 * halo (`#40000000`) under the key shadow, drawn as a separate text pass
 * because a Compose [Shadow] holds only one shadow.
 */
private fun ambientShadow(density: Density): Shadow = with(density) {
    Shadow(
        color = Color(0x40000000),
        offset = Offset.Zero,
        blurRadius = 1.5.dp.toPx(),
    )
}
