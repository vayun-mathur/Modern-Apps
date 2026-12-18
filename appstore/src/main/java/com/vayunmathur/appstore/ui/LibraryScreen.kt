package com.vayunmathur.appstore.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.platform.LibraryActions
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth

private val LIBRARY_GRID_MIN_CELL = 320.dp
private val UPDATE_ALL_MAX_WIDTH = 420.dp

/**
 * Pending updates at the top (with Update All and foreign-installed updates),
 * followed by all installed apps from enabled sources that have no update.
 *
 * Uninstall lives only on an app's own page — a delete button next to every row in a long
 * list is too easy to hit by accident.
 */
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    actions: LibraryActions,
    onAppClick: (UnifiedApp) -> Unit = {},
) {
    val anyInstalling = state.stages.values.any { it !is InstallStage.Failed }
    val totalUpdates = state.updates.size + state.foreignUpdates.size
    val hasAnyRows = totalUpdates > 0 || state.upToDateApps.isNotEmpty()
    val useGrid = isMediumWidth()
    val expanded = isExpandedWidth()

    AppScaffold(
        topBar = {},
        isRefreshing = state.isChecking || (!state.hasLoaded && !hasAnyRows),
        onRefresh = { actions.checkForUpdates() },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.updates.isNotEmpty()) {
                val buttonRowModifier = if (expanded) {
                    Modifier
                        .widthIn(max = UPDATE_ALL_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                } else {
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                }
                Row(
                    buttonRowModifier,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { actions.updateAll() },
                        enabled = !anyInstalling,
                        modifier = Modifier.weight(1f),
                    ) {
                        IconDownload()
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.update_all, state.updates.size),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Keep the checking status visible in content: content stays
            // composed under the scaffold's top refresh indicator.
            val status = libraryStatusLine(state)
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            when {
                !hasAnyRows && (!state.hasLoaded || state.isChecking) -> {
                    // Initial load or check in flight: empty placeholder under the
                    // top indicator, never the up-to-date empty state.
                    Box(Modifier.fillMaxSize())
                }

                !hasAnyRows -> DesktopMaxWidthContainer {
                    EmptyState(
                        title = stringResource(R.string.all_apps_up_to_date),
                        message = stringResource(R.string.updates_empty_message),
                        icon = { IconCheck() },
                    )
                }

                useGrid -> LibraryGrid(
                    state = state,
                    totalUpdates = totalUpdates,
                    actions = actions,
                    onAppClick = onAppClick,
                )

                else -> LibraryList(
                    state = state,
                    totalUpdates = totalUpdates,
                    actions = actions,
                    onAppClick = onAppClick,
                )
            }
        }
    }
}

@Composable
private fun libraryStatusLine(state: LibraryUiState): String? {
    val active = if (state.isChecking) {
        state.statusMessage.ifBlank { stringResource(R.string.updates_checking) }
    } else {
        state.statusMessage.takeIf { it.isNotBlank() }
    }
    return active ?: state.lastCheckedAt.takeIf { it > 0 }?.let {
        stringResource(
            R.string.updates_last_checked,
            DateUtils.getRelativeTimeSpanString(
                it,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            ),
        )
    }
}

@Composable
private fun LibraryList(
    state: LibraryUiState,
    totalUpdates: Int,
    actions: LibraryActions,
    onAppClick: (UnifiedApp) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (totalUpdates > 0) {
            item("count") {
                Text(
                    pluralStringResource(R.plurals.updates_count, totalUpdates, totalUpdates),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            items(state.updates, key = { it.packageName }) { app ->
                UpdateRow(
                    app = app,
                    state = state,
                    onAppClick = onAppClick,
                    onInstall = { actions.install(app) },
                )
            }
            if (state.foreignUpdates.isNotEmpty()) {
                item("foreign-header") {
                    SectionHeader(
                        title = stringResource(R.string.updates_foreign_title),
                        subtitle = stringResource(R.string.updates_foreign_subtitle),
                    )
                }
                items(state.foreignUpdates, key = { "foreign-${it.packageName}" }) { app ->
                    UpdateRow(
                        app = app,
                        state = state,
                        onAppClick = onAppClick,
                        onInstall = { actions.install(app) },
                    )
                }
            }
        } else if (!state.isChecking) {
            item("up-to-date-banner") {
                Text(
                    stringResource(R.string.all_apps_up_to_date),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
        }
        if (state.upToDateApps.isNotEmpty()) {
            item("installed-header") {
                Text(
                    stringResource(R.string.installed),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            items(state.upToDateApps, key = { "installed-${it.packageName}" }) { app ->
                AppRow(
                    app = app,
                    isInstalled = true,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    showSummary = false,
                    onClick = { onAppClick(app) },
                    sharedKey = "appstore-app-${app.packageName}",
                )
            }
        }
    }
}

@Composable
private fun LibraryGrid(
    state: LibraryUiState,
    totalUpdates: Int,
    actions: LibraryActions,
    onAppClick: (UnifiedApp) -> Unit,
) {
    LazyVerticalGrid(
        columns = adaptiveGridCells(LIBRARY_GRID_MIN_CELL),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (totalUpdates > 0) {
            item(key = "count", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    pluralStringResource(R.plurals.updates_count, totalUpdates, totalUpdates),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            items(state.updates, key = { it.packageName }) { app ->
                UpdateRow(
                    app = app,
                    state = state,
                    onAppClick = onAppClick,
                    onInstall = { actions.install(app) },
                )
            }
            if (state.foreignUpdates.isNotEmpty()) {
                item(key = "foreign-header", span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader(
                        title = stringResource(R.string.updates_foreign_title),
                        subtitle = stringResource(R.string.updates_foreign_subtitle),
                    )
                }
                items(state.foreignUpdates, key = { "foreign-${it.packageName}" }) { app ->
                    UpdateRow(
                        app = app,
                        state = state,
                        onAppClick = onAppClick,
                        onInstall = { actions.install(app) },
                    )
                }
            }
        } else if (!state.isChecking) {
            item(key = "up-to-date-banner", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.all_apps_up_to_date),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
        }
        if (state.upToDateApps.isNotEmpty()) {
            item(key = "installed-header", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.installed),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            items(state.upToDateApps, key = { "installed-${it.packageName}" }) { app ->
                AppRow(
                    app = app,
                    isInstalled = true,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    showSummary = false,
                    onClick = { onAppClick(app) },
                    sharedKey = "appstore-app-${app.packageName}",
                )
            }
        }
    }
}
