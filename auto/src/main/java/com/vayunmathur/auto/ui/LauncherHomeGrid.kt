package com.vayunmathur.auto.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Coolwalk App Launcher (`Route.AppLauncher`, matching `gh_app_launcher_fragment.xml`
 * and `app_launcher_item.xml`): always-dark rounded `24dp` card surface (`#171717`,
 * matching stock Android Auto 18.3 in both day and night modes) with a responsive
 * 4-column (`800dp`) or 5-column (`>= 960dp`) grid of circular-cropped app icons
 * scaled so two full rows fit comfortably on `800x480` without clipping.
 */
@Composable
fun LauncherHomeGrid(
    apps: List<DiscoveredApp>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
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
                shape = CarCardShape,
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
                    val iconSize = if (maxHeight < TALL_LAUNCHER_HEIGHT) 64.dp else 76.dp
                    val verticalSpacing = if (maxHeight < TALL_LAUNCHER_HEIGHT) 12.dp else 20.dp
                    val contentPadding = if (maxHeight < TALL_LAUNCHER_HEIGHT) 16.dp else 24.dp
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(contentPadding),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                    ) {
                        items(apps, key = { it.id }) { app ->
                            LauncherGridCell(
                                app = app,
                                iconSize = iconSize,
                                onOpen = { onOpen(app.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LauncherGridCell(
    app: DiscoveredApp,
    iconSize: Dp,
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
                .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CarAppIcon(
            icon = app.icon,
            label = label,
            contentDescription = null,
            size = iconSize,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = palette.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

private val WIDE_LAUNCHER_CONTENT_WIDTH = 860.dp
private val TALL_LAUNCHER_HEIGHT = 450.dp
