package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.RepoBrowserState

/** Stateless commits list, rendered by previews from a literal [browser]. */
@Composable
fun CommitsScreenContent(
    repoName: String,
    branch: String,
    browser: RepoBrowserState?,
    repoError: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCommit: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    AppScaffold(
        title = "Commits",
        subtitle = "$repoName · $branch",
        onNavigateBack = onBack,
        isRefreshing = browser == null && repoError == null,
        onRefresh = onRefresh,
    ) { padding ->
        when {
            browser == null && repoError != null -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    ErrorState(
                        title = "Couldn't load commits",
                        message = repoError,
                        retryLabel = "Retry",
                        onRetry = onRefresh,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            browser == null -> {
                Text(
                    "Loading commits…",
                    modifier = Modifier.fillMaxWidth().padding(padding).padding(Spacing.lg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            browser.commits.isEmpty() && repoError == null -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    EmptyState(title = "No commits", modifier = Modifier.weight(1f))
                }
            }

            else -> {
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    contentPadding = PaddingValues(bottom = Spacing.lg),
                ) {
                    repoError?.let { error ->
                        item {
                            ErrorCard(
                                title = "Couldn't load commits",
                                message = error,
                                onRetry = onRefresh,
                                modifier = Modifier.padding(horizontal = Spacing.lg),
                            )
                        }
                    }
                    itemsIndexed(browser.commits, key = { _, commit -> commit.sha }) { index, commit ->
                        if (index > 0) DashboardSectionDivider()
                        CommitRow(commit = commit, onClick = { onOpenCommit(commit.sha) })
                    }
                    if (!browser.commitsExhausted && browser.commits.isNotEmpty()) {
                        item {
                            Button(
                                onClick = onLoadMore,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                            ) { Text("Load more") }
                        }
                    }
                }
            }
        }
    }
}
