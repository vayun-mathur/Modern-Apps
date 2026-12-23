package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.ui.Surface

/**
 * One hosted app's screen: renders its latest parsed template inside a
 * Coolwalk `24dp` rounded card container.
 *
 * The Template→Compose rendering lives in `:library:carhost` ([CarTemplateView])
 * so apps can render the same views in screenshot tests. This wrapper supplies
 * the Coolwalk rounded surface, the template source
 * ([CarLauncherState.templates]), and the live map surface ([CarMapSurfaceIsland]).
 */
@Composable
fun AppScreen(
    appId: String,
    modifier: Modifier = Modifier,
) {
    val templates by CarLauncherState.templates.collectAsStateWithLifecycle()
    val palette = LocalCarPalette.current
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        CarTemplateView(
            template = templates[appId],
            modifier = Modifier.fillMaxSize(),
            mapContent = { CarMapSurfaceIsland(it, forwardTouches = true) },
        )
    }
}
