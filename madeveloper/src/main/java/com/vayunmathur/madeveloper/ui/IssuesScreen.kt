package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconBugReport
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.GitIssue
import com.vayunmathur.madeveloper.platform.MaDevUiState

/**
 * Open issues across the hosted repositories, from `/issues.json`.
 * Rows open the issue's GitHub page — that is where these issues live;
 * the git host only mirrors the listing.
 */
@Composable
fun IssuesScreen(
    state: MaDevUiState,
    onOpenIssue: (GitIssue) -> Unit,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    AppScaffold(
        title = "Issues",
        subtitle = if (state.issues.isEmpty()) null else "${state.issues.size} open",
        onNavigateBack = onBack,
        isRefreshing = state.loading,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                StaleBanner(state)
                if (state.issues.isEmpty()) {
                    EmptyState(title = "No open issues", modifier = Modifier.weight(1f))
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        contentPadding = PaddingValues(bottom = Spacing.lg),
                    ) {
                        item {
                            DashboardSection(
                                title = "Open issues",
                                leadingIcon = { modifier, tint -> IconBugReport(modifier, tint) },
                            ) {
                                state.issues.forEachIndexed { index, issue ->
                                    if (index > 0) DashboardSectionDivider()
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                issue.title,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        supportingContent = {
                                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                                Text(
                                                    "${issue.repo} #${issue.number} · ${issue.author}",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (issue.labels.isNotEmpty()) {
                                                    Text(
                                                        issue.labels.joinToString(" · "),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        },
                                        trailingContent = {
                                            if (issue.comments > 0) {
                                                val commentsLabel =
                                                    if (issue.comments == 1) {
                                                        "1 comment"
                                                    } else {
                                                        "${issue.comments} comments"
                                                    }
                                                Text(
                                                    commentsLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                )
                                            }
                                        },
                                        leadingContent = { IconBugReport(Modifier.clearAndSetSemantics {}) },
                                        modifier = Modifier.clickable(role = Role.Button) { onOpenIssue(issue) },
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
