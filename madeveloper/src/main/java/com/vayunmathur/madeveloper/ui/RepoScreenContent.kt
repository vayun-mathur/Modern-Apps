package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectDropdown
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.madeveloper.domain.GitRepo
import com.vayunmathur.madeveloper.domain.RepoBrowserState
import com.vayunmathur.madeveloper.domain.TreeEntry
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** Stateless repository view, rendered by previews from literal state. */
@Composable
fun RepoScreenContent(
    repoName: String,
    state: MaDevUiState,
    browser: RepoBrowserState?,
    repo: GitRepo?,
    entries: List<TreeEntry>,
    treeError: String?,
    treeLoading: Boolean,
    onBack: () -> Unit,
    onSelectBranch: (String) -> Unit,
    onNavigateTree: (String) -> Unit,
    onOpenFile: (String, String) -> Unit,
    onOpenCommits: (String) -> Unit,
    onOpenCommit: (String, String) -> Unit,
    onRetryRepo: () -> Unit,
    onRetryTree: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isExpanded = isExpandedWidth()
    var filter by rememberSaveable(repoName, browser?.branch, browser?.path) { mutableStateOf("") }
    val activeBranch =
        browser?.branch?.takeIf { it.isNotBlank() }
            ?: repo?.defaultBranch?.takeIf { it.isNotBlank() }
    AppScaffold(
        isRefreshing = browser == null || treeLoading,
        title = repoName,
        subtitle = activeBranch,
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (isExpanded && browser != null) EXPANDED_REPO_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            if (isExpanded && browser != null) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        contentPadding = PaddingValues(bottom = Spacing.lg),
                    ) {
                        repoErrorItem(state.repoError, onRetryRepo)
                        item { RepoOverviewSection(repoName, repo, browser, onSelectBranch) }
                        item { RecentCommitsSection(browser, onOpenCommits, onOpenCommit) }
                        item {
                            ViewOnGitHostButton(
                                onClick = { ExternalIntents.openUrl(context, "https://git.maproj.org/$repoName") },
                            )
                        }
                    }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        contentPadding = PaddingValues(bottom = Spacing.lg),
                    ) {
                        filesBrowserItems(
                            browser = browser,
                            filter = filter,
                            onFilterChange = { filter = it },
                            onClearFocus = { focusManager.clearFocus() },
                            entries = entries,
                            treeError = treeError,
                            treeLoading = treeLoading,
                            onNavigateTree = onNavigateTree,
                            onOpenFile = onOpenFile,
                            onRetryTree = onRetryTree,
                        )
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    contentPadding = PaddingValues(bottom = Spacing.lg),
                ) {
                    repoErrorItem(state.repoError, onRetryRepo)
                    if (browser == null) {
                        if (state.repoError == null) {
                            item {
                                Text(
                                    "Loading repository…",
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(Spacing.lg)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        item { RepoOverviewSection(repoName, repo, browser, onSelectBranch) }
                        item { RecentCommitsSection(browser, onOpenCommits, onOpenCommit) }
                        filesBrowserItems(
                            browser = browser,
                            filter = filter,
                            onFilterChange = { filter = it },
                            onClearFocus = { focusManager.clearFocus() },
                            entries = entries,
                            treeError = treeError,
                            treeLoading = treeLoading,
                            onNavigateTree = onNavigateTree,
                            onOpenFile = onOpenFile,
                            onRetryTree = onRetryTree,
                        )
                        item {
                            ViewOnGitHostButton(
                                onClick = { ExternalIntents.openUrl(context, "https://git.maproj.org/$repoName") },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.repoErrorItem(
    repoError: String?,
    onRetryRepo: () -> Unit,
) {
    repoError?.let { error ->
        item {
            ErrorCard(
                title = "Couldn't load repository",
                message = friendlyErrorMessage(error),
                onRetry = onRetryRepo,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
        }
    }
}

private fun LazyListScope.filesBrowserItems(
    browser: RepoBrowserState,
    filter: String,
    onFilterChange: (String) -> Unit,
    onClearFocus: () -> Unit,
    entries: List<TreeEntry>,
    treeError: String?,
    treeLoading: Boolean,
    onNavigateTree: (String) -> Unit,
    onOpenFile: (String, String) -> Unit,
    onRetryTree: () -> Unit,
) {
    item {
        RepoFilesSection(
            browser = browser,
            filter = filter,
            onFilterChange = onFilterChange,
            onClearFocus = onClearFocus,
            treeError = treeError,
            onNavigateTree = onNavigateTree,
            onRetryTree = onRetryTree,
        )
    }
    if (treeLoading) {
        item {
            Text(
                "Loading files…",
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(Spacing.lg)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        val query = filter.trim()
        val visible =
            if (query.isEmpty()) {
                entries
            } else {
                entries.filter { it.name.contains(query, ignoreCase = true) }
            }
        if (visible.isEmpty()) {
            item {
                Text(
                    if (query.isEmpty()) "No files" else "No files match \"$query\"",
                    modifier = Modifier.padding(horizontal = Spacing.lg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(visible, key = { it.path }) { entry ->
            TreeEntryRow(
                entry = entry,
                onClick = {
                    if (entry.isDir) {
                        onNavigateTree(entry.path)
                    } else {
                        onOpenFile(browser.branch, entry.path)
                    }
                },
            )
        }
    }
}

@Composable
private fun RepoOverviewSection(
    repoName: String,
    repo: GitRepo?,
    browser: RepoBrowserState,
    onSelectBranch: (String) -> Unit,
) {
    DashboardSection(
        title = "Repository",
        leadingIcon = { modifier, tint -> IconCode(modifier, tint) },
    ) {
        ListItem(
            headlineContent = {
                Text(
                    repo?.cloneUrl ?: "https://git.maproj.org/$repoName.git",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = { Text("Clone URL") },
            leadingContent = { IconLink(Modifier.clearAndSetSemantics {}) },
        )
        DashboardSectionDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text("Branch", style = MaterialTheme.typography.titleSmall)
            SelectDropdown(
                label = browser.branch.ifBlank { "—" },
                options = browser.branches.map { it.name },
                selected = browser.branch,
                itemLabel = { it },
                onSelect = onSelectBranch,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun RecentCommitsSection(
    browser: RepoBrowserState,
    onOpenCommits: (String) -> Unit,
    onOpenCommit: (String, String) -> Unit,
) {
    DashboardSection(
        title = "Recent commits",
        actionLabel = "All commits",
        onAction = { onOpenCommits(browser.branch) },
        leadingIcon = { modifier, tint -> IconHistory(modifier, tint) },
    ) {
        if (browser.commits.isEmpty()) {
            Text(
                "No commits",
                modifier = Modifier.padding(Spacing.lg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        browser.commits.take(RECENT_COMMITS).forEachIndexed { index, commit ->
            if (index > 0) DashboardSectionDivider()
            CommitRow(
                commit = commit,
                onClick = { onOpenCommit(browser.branch, commit.sha) },
            )
        }
    }
}

@Composable
private fun ViewOnGitHostButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
    ) {
        IconGlobe(Modifier.clearAndSetSemantics {})
        Text("View on git host", modifier = Modifier.padding(start = Spacing.sm))
    }
}

private const val RECENT_COMMITS = 5
private val EXPANDED_REPO_MAX_WIDTH = 1160.dp
