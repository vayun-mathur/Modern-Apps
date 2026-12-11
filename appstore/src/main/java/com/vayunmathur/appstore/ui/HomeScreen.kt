package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppSection
import com.vayunmathur.appstore.platform.HomeActions
import com.vayunmathur.appstore.platform.HomeUiState
import com.vayunmathur.appstore.platform.SectionLayout
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.currentWindowWidthClass

private const val MEDIUM_LIST_COLUMNS = 2
private const val EXPANDED_LIST_COLUMNS = 3
private const val EXPANDED_TILE_COLUMNS = 6

/**
 * The store front: a few curated rows rather than one undifferentiated list.
 *
 * The rows come from three places and are deliberately labelled as such — this repo's own
 * apps, Play's editorial clusters, and F-Droid's newest reproduced builds. Which source a
 * row comes from is information, not a verdict; see
 * [com.vayunmathur.appstore.data.security.TrustProfile].
 *
 * Stateless so it can be rendered from a `@Preview` — see `src/screenshotTest`, which is
 * where the store listing images come from.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    actions: HomeActions,
    onAppClick: (UnifiedApp) -> Unit = {},
    onOpenUpdates: () -> Unit = {},
    onOpenBrowse: (AppSection) -> Unit = {},
) {
    val widthClass = currentWindowWidthClass()
    val listColumns = when (widthClass) {
        WindowWidthClass.Compact -> 1
        WindowWidthClass.Medium -> MEDIUM_LIST_COLUMNS
        WindowWidthClass.Expanded -> EXPANDED_LIST_COLUMNS
    }
    AppScaffold(
        topBar = {},
        isRefreshing = state.isSyncing || state.isLoading,
        onRefresh = { actions.refresh() },
    ) { padding ->
        // A package can legitimately sit in several sections at once - a new release is also a
        // top download - but one detail page cannot morph from two origins. The first section
        // listing a package owns the morph; later copies of it open without one.
        val morphOwner = remember(state.sections) {
            buildMap<String, String> {
                state.sections.forEach { section ->
                    section.apps.forEach { putIfAbsent(it.packageName, section.id) }
                }
            }
        }
        fun sharedKeyFor(section: AppSection, app: UnifiedApp): Any? =
            if (morphOwner[app.packageName] == section.id) {
                "appstore-app-${app.packageName}"
            } else {
                null
            }

        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.isSyncing || state.statusMessage.isNotBlank()) {
                item("status") { StatusLine(state.statusMessage) }
            }

            if (state.updateCount > 0) {
                item("updates") { UpdatesBanner(state.updateCount, onOpenUpdates) }
            }

            if (state.categories.isNotEmpty()) {
                item("categories") {
                    CategoryRow(
                        categories = state.categories,
                        selected = state.selectedCategory,
                        onSelect = actions::selectCategory,
                    )
                }
            }

            if (state.sections.isEmpty()) {
                item("empty") {
                    HomeEmptySlot(isBusy = state.isLoading || state.isSyncing)
                }
            }

            state.sections.forEach { section ->
                homeSectionItems(
                    section = section,
                    state = state,
                    widthClass = widthClass,
                    listColumns = listColumns,
                    onAppClick = onAppClick,
                    onOpenBrowse = onOpenBrowse,
                    sharedKeyFor = ::sharedKeyFor,
                )
            }
        }
    }
}

@Composable
private fun HomeEmptySlot(isBusy: Boolean) {
    if (isBusy) {
        // First load / initial sync: empty placeholder under the scaffold's
        // top indicator, never the empty state or a spinner row.
        Box(Modifier.fillMaxWidth().height(320.dp))
    } else {
        DesktopMaxWidthContainer {
            EmptyState(
                title = stringResource(R.string.home_empty_title),
                message = stringResource(R.string.home_empty_message),
                icon = { IconPackage() },
                modifier = Modifier.height(320.dp),
            )
        }
    }
}

private fun LazyListScope.homeSectionItems(
    section: AppSection,
    state: HomeUiState,
    widthClass: WindowWidthClass,
    listColumns: Int,
    onAppClick: (UnifiedApp) -> Unit,
    onOpenBrowse: (AppSection) -> Unit,
    sharedKeyFor: (AppSection, UnifiedApp) -> Any?,
) {
    item("${section.id}-header") {
        SectionHeader(
            title = section.title,
            subtitle = section.subtitle,
            actionLabel = stringResource(R.string.action_browse),
            onAction = { onOpenBrowse(section) },
        )
    }
    when {
        section.layout == SectionLayout.CAROUSEL && widthClass == WindowWidthClass.Expanded -> {
            val rows = section.apps.chunked(EXPANDED_TILE_COLUMNS)
            items(
                rows,
                key = { row -> "${section.id}-tilerow-${row.first().packageName}" },
            ) { rowApps ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowApps.forEach { app ->
                        Box(Modifier.weight(1f)) {
                            AppTile(
                                app = app,
                                isInstalled = app.packageName in state.installedPackages,
                                stage = state.stages[app.packageName],
                                installedIcon = state.installedIcons[app.packageName],
                                onClick = { onAppClick(app) },
                                sharedKey = sharedKeyFor(section, app),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    repeat(EXPANDED_TILE_COLUMNS - rowApps.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        section.layout == SectionLayout.CAROUSEL -> {
            item("${section.id}-body") {
                AppCarousel(
                    apps = section.apps,
                    installedPackages = state.installedPackages,
                    installedIcons = state.installedIcons,
                    onAppClick = onAppClick,
                    stages = state.stages,
                    sharedKey = { sharedKeyFor(section, it) },
                )
            }
        }

        listColumns > 1 -> {
            val rows = section.apps.chunked(listColumns)
            items(
                rows,
                key = { row -> "${section.id}-grid-${row.first().packageName}" },
            ) { rowApps ->
                Row(Modifier.fillMaxWidth()) {
                    rowApps.forEach { app ->
                        AppRow(
                            app = app,
                            modifier = Modifier.weight(1f),
                            isInstalled = app.packageName in state.installedPackages,
                            stage = state.stages[app.packageName],
                            installedIcon = state.installedIcons[app.packageName],
                            onClick = { onAppClick(app) },
                            sharedKey = sharedKeyFor(section, app),
                        )
                    }
                    repeat(listColumns - rowApps.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        else -> {
            items(
                section.apps,
                key = { "${section.id}-${it.packageName}" },
            ) { app ->
                AppRow(
                    app = app,
                    isInstalled = app.packageName in state.installedPackages,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    onClick = { onAppClick(app) },
                    sharedKey = sharedKeyFor(section, app),
                )
            }
        }
    }
}
