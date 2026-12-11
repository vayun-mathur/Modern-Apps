package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** Read-only catalog of available builds; installs arrive by server push. */
@Composable
fun CatalogScreen(
    state: MaDevUiState,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    AppScaffold(
        title = "Available builds",
        subtitle = "Read-only catalog",
        onNavigateBack = onBack,
        isRefreshing = state.loading,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                StaleBanner(state)
                when {
                    state.catalog.isEmpty() && state.error != null -> {
                        ErrorState(
                            title = "Couldn't load catalog",
                            message = state.error,
                            retryLabel = if (onRefresh != null) "Retry" else null,
                            onRetry = onRefresh,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    state.catalog.isEmpty() && state.loading -> {
                        Text(
                            "Loading builds…",
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(Spacing.lg)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    state.catalog.isEmpty() -> {
                        EmptyState(title = "No builds", modifier = Modifier.weight(1f))
                    }

                    else -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(Spacing.md),
                            contentPadding = PaddingValues(bottom = Spacing.lg),
                        ) {
                            item {
                                DashboardSection(
                                    title = "Builds",
                                    leadingIcon = { modifier, tint -> IconApps(modifier, tint) },
                                ) {
                                    state.catalog.forEachIndexed { index, app ->
                                        if (index > 0) DashboardSectionDivider()
                                        val version =
                                            app.versionName
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let { "$it (${app.versionCode})" }
                                                ?: "${app.versionCode}"
                                        ListItem(
                                            headlineContent = {
                                                Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            },
                                            supportingContent = {
                                                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                                    if (app.summary.isNotBlank()) {
                                                        Text(
                                                            app.summary,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    Text(
                                                        "${app.packageName} · $version · ${app.sizeLabel}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            leadingContent = { IconApps(Modifier.clearAndSetSemantics {}) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
