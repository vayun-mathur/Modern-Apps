package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconBugReport
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconInstall
import com.vayunmathur.library.ui.IconMerge
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.madeveloper.domain.CiStatus
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.TestRun
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** Home dashboard: push status, CI summary, quick links and hosted repositories. */
@Composable
fun HomeScreen(
    state: MaDevUiState,
    onRefresh: () -> Unit,
    onOpenRepo: (String) -> Unit,
    onOpenTests: () -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenPush: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenPrs: () -> Unit,
) {
    val isExpanded = isExpandedWidth()
    AppScaffold(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        title = "Developer",
        actions = {
            IconButton(onClick = onRefresh) { IconRefresh() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (isExpanded) EXPANDED_DASHBOARD_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                contentPadding = PaddingValues(bottom = Spacing.lg),
            ) {
                item { StaleBanner(state) }
                if (isExpanded) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                            ) {
                                PushStatusSection(state, onOpenPush)
                                state.tests?.latest?.let { latest ->
                                    CiSummarySection(latest, state.tests.coveragePct, onOpenTests)
                                }
                                QuickLinksSection(
                                    state = state,
                                    onOpenTests = onOpenTests,
                                    onOpenCatalog = onOpenCatalog,
                                    onOpenPush = onOpenPush,
                                    onOpenIssues = onOpenIssues,
                                    onOpenPrs = onOpenPrs,
                                )
                                if (state.issues.isNotEmpty() || state.prs.isNotEmpty()) {
                                    HomeActivitySection(state, onOpenIssues, onOpenPrs)
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                            ) {
                                RepositoriesStatusAndSection(state, onRefresh, onOpenRepo)
                            }
                        }
                    }
                } else {
                    item { PushStatusSection(state, onOpenPush) }
                    state.tests?.latest?.let { latest ->
                        item { CiSummarySection(latest, state.tests.coveragePct, onOpenTests) }
                    }
                    item {
                        QuickLinksSection(state, onOpenTests, onOpenCatalog, onOpenPush, onOpenIssues, onOpenPrs)
                    }
                    if (state.loading && state.repos.isEmpty()) {
                        item { LoadingReposText() }
                    }
                    state.error?.let { error ->
                        if (state.repos.isEmpty()) {
                            item {
                                ErrorCard(
                                    title = "Couldn't load git host",
                                    message = error,
                                    onRetry = onRefresh,
                                    modifier = Modifier.padding(horizontal = Spacing.lg),
                                )
                            }
                        }
                    }
                    item { RepositoriesSection(state, onOpenRepo) }
                    if (state.issues.isNotEmpty() || state.prs.isNotEmpty()) {
                        item { HomeActivitySection(state, onOpenIssues, onOpenPrs) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepositoriesStatusAndSection(
    state: MaDevUiState,
    onRefresh: () -> Unit,
    onOpenRepo: (String) -> Unit,
) {
    if (state.loading && state.repos.isEmpty()) {
        LoadingReposText()
    }
    state.error?.let { error ->
        if (state.repos.isEmpty()) {
            ErrorCard(
                title = "Couldn't load git host",
                message = error,
                onRetry = onRefresh,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
        }
    }
    RepositoriesSection(state, onOpenRepo)
}

@Composable
private fun LoadingReposText() {
    Text(
        "Loading repositories…",
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(Spacing.lg)
                .semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CiSummarySection(
    latest: TestRun,
    coveragePct: Double?,
    onOpenTests: () -> Unit,
) {
    DashboardSection(
        title = "CI",
        leadingIcon = { modifier, tint -> IconCheckCircle(modifier, tint) },
    ) {
        ListItem(
            headlineContent = {
                Text(
                    latest.subject.ifBlank { "Latest run" },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        DevPresentation.shortSha(latest.sha),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    coveragePct?.let {
                        Text(
                            "Coverage %.1f%%".format(it),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            trailingContent = {
                StatusChip(latest.status, DevPresentation.ciStatusOf(latest.status))
            },
            modifier = Modifier.clickable(role = Role.Button, onClick = onOpenTests),
        )
    }
}

@Composable
private fun RepositoriesSection(
    state: MaDevUiState,
    onOpenRepo: (String) -> Unit,
) {
    DashboardSection(
        title = "Repositories",
        leadingIcon = { modifier, tint -> IconCode(modifier, tint) },
    ) {
        if (state.repos.isEmpty() && !state.loading) {
            Text(
                "No repositories",
                modifier = Modifier.padding(Spacing.lg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.repos.forEachIndexed { index, repo ->
            if (index > 0) DashboardSectionDivider()
            RepoRow(repo = repo, onClick = { onOpenRepo(repo.name) })
        }
    }
}

@Composable
private fun PushStatusSection(
    state: MaDevUiState,
    onOpenPush: () -> Unit,
) {
    DashboardSection(
        title = "Pushed installs",
        actionLabel = "Open",
        onAction = onOpenPush,
        leadingIcon = { modifier, tint -> IconInstall(modifier, tint) },
    ) {
        ListItem(
            headlineContent = {
                Text(
                    if (state.connected) "Push socket connected" else "Push socket offline",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Text(
                    when {
                        state.paired -> "Device paired"
                        state.pairingCode.isNotBlank() -> "Pairing code: ${state.pairingCode}"
                        else -> "Registering…"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingContent = { IconInstall(Modifier.clearAndSetSemantics {}) },
            trailingContent = {
                StatusChip(
                    label = if (state.connected) "Connected" else "Offline",
                    status = if (state.connected) CiStatus.Passed else CiStatus.Unknown,
                )
            },
            modifier = Modifier.clickable(role = Role.Button, onClick = onOpenPush),
        )
    }
}

@Composable
private fun QuickLinksSection(
    state: MaDevUiState,
    onOpenTests: () -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenPush: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenPrs: () -> Unit,
) {
    DashboardSection(
        title = "Quick links",
        leadingIcon = { modifier, tint -> IconApps(modifier, tint) },
    ) {
        QuickLinkRow("Test history", "CI runs and coverage", onOpenTests) {
            IconHistory(Modifier.clearAndSetSemantics {})
        }
        DashboardSectionDivider()
        QuickLinkRow("Available builds", "Read-only catalog", onOpenCatalog) {
            IconApps(Modifier.clearAndSetSemantics {})
        }
        DashboardSectionDivider()
        QuickLinkRow("Pushed installs", "Pairing and installs", onOpenPush) {
            IconInstall(Modifier.clearAndSetSemantics {})
        }
        if (state.issues.isNotEmpty()) {
            DashboardSectionDivider()
            QuickLinkRow("Issues", "${state.issues.size} open", onOpenIssues) {
                IconBugReport(Modifier.clearAndSetSemantics {})
            }
        }
        if (state.prs.isNotEmpty()) {
            DashboardSectionDivider()
            QuickLinkRow("Pull requests", "${state.prs.size} open", onOpenPrs) {
                IconMerge(Modifier.clearAndSetSemantics {})
            }
        }
    }
}

@Composable
private fun QuickLinkRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = icon,
        trailingContent = { IconChevronRight(Modifier.clearAndSetSemantics {}) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

private val EXPANDED_DASHBOARD_MAX_WIDTH = 1120.dp
