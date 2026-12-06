package com.vayunmathur.launcher.ui

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
 * followed by rows of 3 circular icon cells (stock 48/52/54/58dp icon
 * buckets by smallest width, 6dp item margins, no text labels; the label
 * is the content description). Crown/rotary scrolling, scaling and edge
 * fade come from ScalingLazyColumn, exactly as in stock; the column
 * requests focus on entry so the crown scrolls it without a first tap.
 * Cells are buttons (platform press indication, long-press opens app
 * info, as stock) painted with the icon's extracted colour, matching
 * stock's per-icon extractedColor cell background. There is no trailing
 * settings row: stock's Settings app is an ordinary alphabetical grid
 * cell, and so is ours. The Flashlight cell launches our own flashlight
 * activity (required deviation: visual cell identical, target ours).
 */
@Composable
fun WearLauncherScreen(
    store: WearLauncherStore,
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
) {
    val configuration = LocalConfiguration.current
    val iconSize = WearLauncherSpec.gridIconSizeDp(configuration.screenWidthDp).dp
    val margin = WearLauncherSpec.GRID_ITEM_MARGIN_DP.dp
    val cells = remember(apps) { buildWearDrawerCells(apps) }
    val rows = remember(cells) { chunkWearDrawerRows(cells) }
    // Stock reopens the drawer scrolled to the top (its scroll-to-top
    // resources: 20% screen-height threshold, 400ms); a fresh composition
    // anchored at item 0 is exactly that state on every entry.
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    val flashlightLabel = stringResource(R.string.wear_flashlight)
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    ScalingLazyColumn(
        state = listState,
        modifier = Modifier.focusRequester(focusRequester).focusable(),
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
        }
    }
}

private fun WearDrawerCell.cellKey(): String = when (this) {
    is WearDrawerCell.AppCell -> "app:${app.packageName}/${app.className}"
    WearDrawerCell.FlashlightCell -> "flashlight"
}

/** One stock grid cell: circular icon button, label only as content description. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearGridCell(
    app: WatchApp,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val iconPx = with(density) { iconSize.toPx() }.toInt().coerceAtLeast(1)
    val surfaceArgb = MaterialTheme.colors.surface.toArgb()
    val icon by produceState<Pair<Bitmap, Int>?>(initialValue = null, app.packageName, iconPx) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val drawable: Drawable = context.packageManager.getApplicationIcon(app.packageName)
                val bitmap = drawable.toBitmap(iconPx, iconPx)
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                bitmap to WearLauncherSpec.dominantColorArgb(pixels, surfaceArgb)
            }.getOrNull()
        }
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(if (icon != null) Color(icon!!.second) else MaterialTheme.colors.surface)
            .semantics { contentDescription = app.label }
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        icon?.let { (bitmap, _) ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Our flashlight in the stock Flashlight grid slot (own component target). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearFlashlightCell(label: String, iconSize: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .semantics { contentDescription = label }
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
    ) {
        IconFlashlight(modifier = Modifier.size(iconSize * 0.58f), tint = Color.White)
    }
}
