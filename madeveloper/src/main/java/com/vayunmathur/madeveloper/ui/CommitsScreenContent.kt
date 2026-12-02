package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/** Stateless commits list, rendered by previews from a literal [browser]. */
@Composable
fun CommitsScreenContent(
    repoName: String,
    branch: String,
    browser: com.vayunmathur.madeveloper.domain.RepoBrowserState?,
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
        isRefreshing = browser == null,
        onRefresh = onRefresh,
    ) { padding ->
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                repoError?.let { error ->
                    item {
                        ErrorState(
                            title = "Could not load commits",
                            message = error,
                            retryLabel = "Retry",
                            onRetry = onRefresh,
                        )
                    }
                }
                if (browser == null) {
                    if (repoError == null) {
                        item { Text("Loading commits…", modifier = Modifier.fillMaxWidth().height(160.dp)) }
                    }
                } else {
                    item {
                        DashboardSection(title = "Commits on $branch") {
                            if (browser.commits.isEmpty()) {
                                Text(
                                    "No commits",
                                    modifier = Modifier.padding(Spacing.lg),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    items(browser.commits) { commit ->
                        CommitRow(commit = commit, onClick = { onOpenCommit(commit.sha) })
                    }
                    if (!browser.commitsExhausted && browser.commits.isNotEmpty()) {
                        item {
                            Button(
                                onClick = onLoadMore,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
                            ) { Text("Load more") }
                        }
                    }
                }
            }
        }
    }
}
