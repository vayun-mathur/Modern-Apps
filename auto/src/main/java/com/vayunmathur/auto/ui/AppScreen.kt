package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.ui.Surface

/**
 * One hosted app's screen: renders its latest parsed template inside the active
 * Coolwalk container shape (full edge-to-edge on `800x480`, `24dp` card on widescreen).
 */
@Composable
fun AppScreen(
    appId: String,
    modifier: Modifier = Modifier,
) {
    val templates by CarLauncherState.templates.collectAsStateWithLifecycle()
    val discovered by CarLauncherState.discovered.collectAsStateWithLifecycle()
    val appIcon = remember(discovered, appId) { discovered.firstOrNull { it.id == appId }?.icon }
    val palette = LocalCarPalette.current
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = LocalCarCardShape.current,
        color = palette.cardSurface,
    ) {
        CarTemplateView(
            template = templates[appId],
            modifier = Modifier.fillMaxSize(),
            mapContent = { CarMapSurfaceIsland(it, forwardTouches = true) },
            appIcon = appIcon,
        )
    }
}
