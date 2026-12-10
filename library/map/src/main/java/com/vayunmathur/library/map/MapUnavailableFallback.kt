package com.vayunmathur.library.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The default [VectorMap] fallback: what a host gets when the renderer
 * could not be brought up and the host passed no `fallback` of its own.
 *
 * This module deliberately has no project dependencies, no resources and
 * no material3 (see `build.gradle.kts`), so it cannot draw
 * `:library:ui`'s themed, translated `MapUnavailableMessage` — the
 * dependency would run the wrong way and drag the whole UI library onto
 * every map host. This is the equivalent minimal default inside the
 * module: a solid surface colour with a centred explanation, in the
 * light or dark variant matching the basemap the host asked for. The
 * point is that no host can ship a silent flat rectangle by omission;
 * hosts that want the themed message (or a retry) pass their own
 * `fallback` and replace this entirely.
 *
 * The wording mirrors `R.string.map_unavailable` in `:library:ui`
 * ("The map can't be displayed on this device.") — keep the two in
 * step if either changes. There is deliberately no reason-specific
 * text: [MapRenderState.Unavailable.Reason] is a developer distinction
 * and neither reason is actionable by the user (see
 * `MapUnavailableMessage` in `:library:ui`).
 */
@Composable
internal fun MapUnavailableFallback(darkBasemap: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(if (darkBasemap) DARK_SURFACE else LIGHT_SURFACE)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = "The map can't be displayed on this device.",
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = if (darkBasemap) DARK_ON_SURFACE else LIGHT_ON_SURFACE,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/** Neutral surface colours standing in for the theme's surfaceContainer. */
private val LIGHT_SURFACE = Color(0xFFF0F4F5)
private val DARK_SURFACE = Color(0xFF1B2A3A)
private val LIGHT_ON_SURFACE = Color(0xFF3A494E)
private val DARK_ON_SURFACE = Color(0xFFB9C9D4)
