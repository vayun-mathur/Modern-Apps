package com.vayunmathur.launcher.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.launcher.domain.WatchApp
import com.vayunmathur.launcher.domain.WearDrawerCell
import com.vayunmathur.launcher.domain.WearLauncherSpec
import com.vayunmathur.launcher.domain.buildWearDrawerCells
import com.vayunmathur.launcher.domain.buildWearLauncherSections
import com.vayunmathur.launcher.domain.chunkWearDrawerRows
import com.vayunmathur.launcher.platform.InstalledApps
import com.vayunmathur.library.ui.IconFlashlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stock-identical watch app drawer: the stock Pixel Watch global launcher
 * is a single ScalingLazyColumn whose first item is the centered "Apps"
 * header (bottom margin 12dp, column top padding 13% of screen height),
 * followed by rows of 3 circular icon cells (48dp icons, 52dp at sw204dp+,
 * 6dp item margins, no text labels; the label is the content description).
 * Crown/rotary scrolling, scaling and edge fade come from ScalingLazyColumn,
 * exactly as in stock. Favorites/recents/settings remain reachable: favorite
 * and recent apps keep their stock drawer cells (they are installed apps),
 * and the Settings cell at the end of the grid opens our settings rows.
 */
@Composable
fun WearLauncherScreen(
    store: WearLauncherStore,
    onOpenAllApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val snapshot by store.snapshot.collectAsState()
    val installed by produceState(initialValue = emptyList<WatchApp>(), context) {
        value = withContext(Dispatchers.IO) { InstalledApps.load(context) }
    }
    val sections = remember(installed, snapshot) {
        buildWearLauncherSections(installed, snapshot, emptyList(), context.packageName)
    }
    WearLauncherContent(
        apps = sections.all,
        installedEmpty = installed.isEmpty(),
        onOpenFlashlight = { runCatching { context.startActivity(InstalledApps.flashlightIntent(context)) } },
        onLaunch = { app ->
            val intent = InstalledApps.launchIntent(context, app) ?: return@WearLauncherContent
            store.recordLaunch(app.packageName)
            runCatching { context.startActivity(intent) }
        },
        onAppInfo = { app -> runCatching { context.startActivity(InstalledApps.appDetailsIntent(app)) } },
        onOpenSettings = onOpenSettings,
    )
}

/**
 * Stateless stock drawer behind [WearLauncherScreen]: the app list is a
 * parameter, so Compose previews render literal fixtures with no
 * store/PackageManager. Geometry comes only from [WearLauncherSpec].
 */
@Composable
internal fun WearLauncherContent(
    apps: List<WatchApp>,
    installedEmpty: Boolean,
    onOpenFlashlight: () -> Unit,
    onLaunch: (WatchApp) -> Unit,
    onAppInfo: (WatchApp) -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val iconSize = WearLauncherSpec.gridIconSizeDp(configuration.screenWidthDp).dp
    val margin = WearLauncherSpec.GRID_ITEM_MARGIN_DP.dp
    val cells = remember(apps) { buildWearDrawerCells(apps) }
    val rows = remember(cells) { chunkWearDrawerRows(cells) }
    val listState = rememberScalingLazyListState()
    val flashlightLabel = stringResource(R.string.wear_flashlight)

    ScalingLazyColumn(
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            top = WearLauncherSpec.topPaddingDp(configuration.screenHeightDp).dp,
        ),
    ) {
        item {
            Text(
                stringResource(R.string.wear_all_apps_header),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
                    .padding(bottom = WearLauncherSpec.HEADER_BOTTOM_MARGIN_DP.dp),
            )
        }
        if (installedEmpty) {
            item {
                Text(
                    stringResource(R.string.wear_no_apps),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(rows, key = { row -> row.joinToString(":") { it.cellKey() } }) { row ->
                Row(
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    row.forEach { cell ->
                        Box(modifier = Modifier.padding(horizontal = margin, vertical = margin)) {
                            when (cell) {
                                is WearDrawerCell.AppCell -> WearGridCell(
                                    app = cell.app,
                                    iconSize = iconSize,
                                    onClick = { onLaunch(cell.app) },
                                    onLongClick = { onAppInfo(cell.app) },
                                )
                                WearDrawerCell.FlashlightCell -> WearFlashlightCell(
                                    label = flashlightLabel,
                                    iconSize = iconSize,
                                    onClick = onOpenFlashlight,
                                )
                            }
                        }
                    }
                }
            }
            item {
                WearSettingsCell(onClick = onOpenSettings)
            }
        }
    }
}

private fun WearDrawerCell.cellKey(): String = when (this) {
    is WearDrawerCell.AppCell -> "app:${app.packageName}"
    WearDrawerCell.FlashlightCell -> "flashlight"
}

/** One stock grid cell: circular icon button, label only as content description. */
@Composable
internal fun WearGridCell(
    app: WatchApp,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val icon by produceState<Drawable?>(initialValue = null, app.packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName) }.getOrNull()
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .semantics { contentDescription = app.label }
            .pointerInput(app.packageName) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() })
            },
    ) {
        icon?.let { drawable ->
            Image(
                bitmap = drawable.toBitmap(96, 96).asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Our flashlight in the stock Flashlight grid slot (own component target). */
@Composable
internal fun WearFlashlightCell(label: String, iconSize: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .semantics { contentDescription = label }
            .pointerInput(label) { detectTapGestures(onTap = { onClick() }) },
    ) {
        IconFlashlight(tint = Color.White)
    }
}

/** Trailing settings entry, styled as a stock list-mode chip row. */
@Composable
internal fun WearSettingsCell(onClick: () -> Unit) {
    Text(
        stringResource(R.string.wear_settings),
        style = MaterialTheme.typography.button,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .pointerInput(Unit) { detectTapGestures(onTap = { onClick() }) },
    )
}
