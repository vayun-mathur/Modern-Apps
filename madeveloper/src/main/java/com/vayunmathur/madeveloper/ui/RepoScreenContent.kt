package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectDropdown
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.FileKind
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
    var filter by remember(browser?.branch, browser?.path) { mutableStateOf("") }
    val activeBranch = browser?.branch?.takeIf { it.isNotBlank() }
        ?: repo?.defaultBranch?.takeIf { it.isNotBlank() }
    AppScaffold(
        isRefreshing = browser == null || treeLoading,
        title = repoName,
        subtitle = activeBranch,
        onNavigateBack = onBack,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(bottom = Spacing.lg),
        ) {
            state.repoError?.let { error ->
                item {
                    ErrorCard(
                        title = "Couldn't load repository",
                        message = friendlyErrorMessage(error),
                        onRetry = onRetryRepo,
                        modifier = Modifier.padding(horizontal = Spacing.lg),
                    )
                }
            }
            if (browser == null) {
                if (state.repoError == null) {
                    item {
                        Text(
                            "Loading repository…",
                            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item {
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
                            leadingContent = { IconLink() },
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
                item {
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
                item {
                    DashboardSection(
                        title = "Files",
                        leadingIcon = { modifier, tint -> IconFolder(modifier, tint) },
                    ) {
                        Column(
                            modifier = Modifier.padding(Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            TextField(
                                value = filter,
                                onValueChange = { filter = it },
                                label = { Text("Filter files") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                trailingIcon = if (filter.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { filter = "" }) {
                                            IconClose()
                                        }
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            BreadcrumbRow(
                                path = browser.path,
                                breadcrumbs = browser.breadcrumbs,
                                onNavigate = onNavigateTree,
                                onUp = {
                                    onNavigateTree(browser.path.substringBeforeLast('/', ""))
                                },
                            )
                            treeError?.let { error ->
                                ErrorCard(
                                    title = "Couldn't load files",
                                    message = friendlyErrorMessage(error),
                                    onRetry = onRetryTree,
                                )
                            }
                        }
                    }
                }
                if (treeLoading) {
                    item {
                        Text(
                            "Loading files…",
                            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val query = filter.trim()
                    val visible = if (query.isEmpty()) {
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
                item {
                    Button(
                        onClick = {
                            ExternalIntents.openUrl(context, "https://git.maproj.org/$repoName")
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
                    ) {
                        IconGlobe()
                        Text("View on git host", modifier = Modifier.padding(start = Spacing.sm))
                    }
                }
            }
        }
    }
}

private const val RECENT_COMMITS = 5

@Composable
private fun BreadcrumbRow(
    path: String,
    breadcrumbs: List<Pair<String, String>>,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
) {
    if (path.isEmpty()) {
        Text(
            "Repository root",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = { onNavigate("") }) { Text("Root", maxLines = 1) }
        for ((label, target) in breadcrumbs) {
            Text("/", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { onNavigate(target) }) { Text(label, maxLines = 1) }
        }
        TextButton(onClick = onUp) { Text("Up", maxLines = 1) }
    }
}

@Composable
private fun TreeEntryRow(entry: TreeEntry, onClick: () -> Unit) {
    val kind = DevPresentation.fileKindFor(entry.name, entry.isDir)
    ListItem(
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                when {
                    entry.isDir -> "Folder"
                    entry.size != null -> "${entry.size} B"
                    else -> "File"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            when (kind) {
                FileKind.Folder -> IconFolder()
                FileKind.Code -> IconCode()
                FileKind.Markup, FileKind.Text -> IconDescription()
                FileKind.Image -> IconImage()
                FileKind.Archive, FileKind.Data -> IconFile()
                FileKind.Other -> IconFile()
            }
        },
        trailingContent = { IconChevronRight() },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
