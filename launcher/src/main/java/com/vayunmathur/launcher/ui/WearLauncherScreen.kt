package com.vayunmathur.launcher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.launcher.domain.InstallingApp
import com.vayunmathur.launcher.domain.WatchApp
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.launcher.domain.WearDrawerCell
import com.vayunmathur.launcher.domain.WearLauncherSpec
import com.vayunmathur.launcher.domain.buildWearDrawerCells
import com.vayunmathur.launcher.domain.buildWearLauncherSections
import com.vayunmathur.launcher.domain.chunkWearDrawerRows
import com.vayunmathur.launcher.domain.resolveWearAppViewMode
import com.vayunmathur.launcher.domain.shouldRenderMonochrome
import com.vayunmathur.launcher.platform.InstalledApps
import com.vayunmathur.launcher.platform.WearPackageMonitor
import com.vayunmathur.library.ui.IconApps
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
 * stock's per-icon extractedColor cell background.
 *
 * App view: stock's user picks Grid/List in the system Settings app
 * ("App view" ListPreference); ours is launcher-owned, so the header
 * long-press opens our [WearRoute.AppView] route instead — the drawer
 * itself still has no settings row, as in stock. List mode renders the
 * same cells as chip rows (stock 36dp icon, 2dp separators, 16dp side
 * padding). Installing apps render as promise cells (stock alpha 0.54,
 * inner 28dp) from [WearPackageMonitor]. In ambient the drawer dims and
 * shifts on ambient ticks (burn-in), the third-party slice of stock's
 * sysui ambient handling. The Flashlight cell launches our own
 * flashlight activity (required deviation: visual cell identical,
 * target ours).
 */
@Composable
fun WearLauncherScreen(
    store: WearLauncherStore,
    ambient: Boolean = false,
    ambientTick: Int = 0,
    onOpenAppView: () -> Unit = {},
) {
    val context = LocalContext.current
    val snapshot by store.snapshot.collectAsState()
    val prefs by store.prefs.collectAsState()
    val monitor = remember(context) { WearPackageMonitor(context) }
    DisposableEffect(monitor) {
        monitor.start()
        onDispose { monitor.stop() }
    }
    val installing by monitor.installing.collectAsState()
    val changeTick by monitor.changeTick.collectAsState()
    val installed by produceState(initialValue = emptyList<WatchApp>(), context, changeTick) {
        value = withContext(Dispatchers.IO) { InstalledApps.load(context) }
    }
    val sections = remember(installed, snapshot) {
        buildWearLauncherSections(installed, snapshot, emptyList(), context.packageName)
    }
    val stockGlobal = remember(context) { WearPackageMonitor.stockAppViewGlobal(context) }
    val mode = resolveWearAppViewMode(prefs.appViewOverride(), stockGlobal)
    WearLauncherContent(
        apps = sections.all,
        installing = installing,
        mode = mode,
        themedMono = prefs.themedIcons,
        ambient = ambient,
        ambientTick = ambientTick,
        installedEmpty = installed.isEmpty(),
        onOpenAppView = onOpenAppView,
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
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearLauncherContent(
    apps: List<WatchApp>,
    installing: List<InstallingApp> = emptyList(),
    mode: WearAppViewMode = WearAppViewMode.GRID,
    themedMono: Boolean = false,
    ambient: Boolean = false,
    ambientTick: Int = 0,
    installedEmpty: Boolean,
    onOpenAppView: () -> Unit = {},
    onOpenFlashlight: () -> Unit,
    onLaunch: (WatchApp) -> Unit,
    onAppInfo: (WatchApp) -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val iconSize = WearLauncherSpec.gridIconSizeDp(configuration.screenWidthDp).dp
    val margin = WearLauncherSpec.GRID_ITEM_MARGIN_DP.dp
    val cells = remember(apps, installing) { buildWearDrawerCells(apps, installing) }
    val rows = remember(cells) { chunkWearDrawerRows(cells) }
    // Stock reopens the drawer scrolled to the top (its scroll-to-top
    // resources: 20% screen-height threshold, 400ms); a fresh composition
    // anchored at item 0 is exactly that state on every entry.
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    val flashlightLabel = stringResource(R.string.wear_flashlight)
    val installingLabel = stringResource(R.string.wear_installing)
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    ScalingLazyColumn(
        state = listState,
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .alpha(if (ambient) WearLauncherSpec.AMBIENT_DIM_ALPHA else 1f)
            .padding(start = WearLauncherSpec.ambientShiftDp(ambientTick).dp),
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
                    .padding(bottom = WearLauncherSpec.HEADER_BOTTOM_MARGIN_DP.dp)
                    .semantics { contentDescription = "Apps. " + installingLabel }
                    .combinedClickable(onClick = onOpenAppView, onLongClick = onOpenAppView),
            )
        }
        if (installedEmpty && installing.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_no_apps),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else if (mode == WearAppViewMode.LIST) {
            items(cells, key = { it.cellKey() }) { cell ->
                Box(Modifier.padding(vertical = WearLauncherSpec.LIST_SEPARATOR_DP.dp / 2)) {
                    when (cell) {
                        is WearDrawerCell.AppCell -> WearListRow(
                            app = cell.app,
                            themedMono = themedMono,
                            onClick = { onLaunch(cell.app) },
                            onLongClick = { onAppInfo(cell.app) },
                        )
                        is WearDrawerCell.PromiseCell -> WearPromiseRow(app = cell.app)
                        WearDrawerCell.FlashlightCell -> WearListRowShell(
                            label = flashlightLabel,
                            onClick = onOpenFlashlight,
                            onLongClick = {},
                        ) {
                            IconFlashlight(
                                modifier = Modifier.size(WearLauncherSpec.LIST_ICON_SIZE_DP.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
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
                                    themedMono = themedMono,
                                    onClick = { onLaunch(cell.app) },
                                    onLongClick = { onAppInfo(cell.app) },
                                )
                                is WearDrawerCell.PromiseCell -> WearPromiseCell(
                                    app = cell.app,
                                    iconSize = iconSize,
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
    is WearDrawerCell.PromiseCell -> "promise:${app.packageName}"
    WearDrawerCell.FlashlightCell -> "flashlight"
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
