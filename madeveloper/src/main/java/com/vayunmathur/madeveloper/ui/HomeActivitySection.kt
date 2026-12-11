package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.IconBugReport
import com.vayunmathur.library.ui.IconMerge
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** Recent open issues and pull requests summary card for the home dashboard. */
@Composable
fun HomeActivitySection(
    state: MaDevUiState,
    onOpenIssues: () -> Unit,
    onOpenPrs: () -> Unit,
) {
    val recentIssues = state.issues.take(RECENT_ACTIVITY_LIMIT)
    val recentPrs = state.prs.take(RECENT_ACTIVITY_LIMIT)
    DashboardSection(title = "Recent activity") {
        recentIssues.forEachIndexed { index, issue ->
            if (index > 0) DashboardSectionDivider()
            ListItem(
                headlineContent = { Text(issue.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(
                        "${issue.repo} #${issue.number} · ${issue.author}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = { IconBugReport(Modifier.clearAndSetSemantics {}) },
                modifier = Modifier.clickable(role = Role.Button, onClick = onOpenIssues),
            )
        }
        recentPrs.forEachIndexed { index, pr ->
            if (recentIssues.isNotEmpty() || index > 0) DashboardSectionDivider()
            ListItem(
                headlineContent = { Text(pr.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(
                        buildString {
                            append(pr.hostRepo)
                            if (pr.number > 0) append(" #${pr.number}")
                            if (pr.author.isNotBlank()) append(" · ${pr.author}")
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = { IconMerge(Modifier.clearAndSetSemantics {}) },
                modifier = Modifier.clickable(role = Role.Button, onClick = onOpenPrs),
            )
        }
    }
}

private const val RECENT_ACTIVITY_LIMIT = 3
