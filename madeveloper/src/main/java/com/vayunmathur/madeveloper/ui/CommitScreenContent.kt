package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.GitCommit

/** Stateless commit detail, rendered by previews from a literal [commit]. */
@Composable
fun CommitScreenContent(
    repoName: String,
    sha: String,
    commit: GitCommit?,
    nowMillis: Long,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val gitHostUrl = "https://git.maproj.org/$repoName"
    AppScaffold(
        title = commit?.shortSha?.ifBlank { sha.take(SHORT_SHA_LENGTH) } ?: sha.take(SHORT_SHA_LENGTH),
        subtitle = repoName,
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (commit == null) {
                Column(Modifier.fillMaxSize()) {
                    EmptyState(
                        title = "Commit not loaded",
                        message = "Load more commits or view on git host.",
                        modifier = Modifier.weight(1f),
                        action = {
                            Button(onClick = { ExternalIntents.openUrl(context, gitHostUrl) }) {
                                IconGlobe(Modifier.clearAndSetSemantics {})
                                Text("View on git host", modifier = Modifier.padding(start = Spacing.sm))
                            }
                        },
                    )
                }
            } else {
                val relative = DevPresentation.relativeTimeLabel(commit.time, nowMillis)
                val timeHeadline = relative.ifBlank { commit.time }.ifBlank { "Unknown time" }
                val timeSubtext = commit.time.takeIf { it.isNotBlank() && it != timeHeadline }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    DashboardSection(
                        title = "Commit",
                        leadingIcon = { modifier, tint -> IconHistory(modifier, tint) },
                    ) {
                        Column(
                            modifier = Modifier.padding(Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            Text(
                                commit.subject.ifBlank { commit.shortSha },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                commit.sha,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DashboardSectionDivider()
                        ListItem(
                            headlineContent = {
                                Text(
                                    commit.author.ifBlank { "Unknown author" },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = { Text("Author") },
                            leadingContent = { IconPerson(Modifier.clearAndSetSemantics {}) },
                        )
                        DashboardSectionDivider()
                        ListItem(
                            headlineContent = {
                                Text(timeHeadline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent =
                                timeSubtext?.let {
                                    { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                },
                            leadingContent = { IconSchedule(Modifier.clearAndSetSemantics {}) },
                        )
                        if (commit.body.isNotBlank()) {
                            DashboardSectionDivider()
                            Text(
                                commit.body,
                                modifier = Modifier.padding(Spacing.lg),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    Button(
                        onClick = { ExternalIntents.openUrl(context, gitHostUrl) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
                    ) {
                        IconGlobe(Modifier.clearAndSetSemantics {})
                        Text("View on git host", modifier = Modifier.padding(start = Spacing.sm))
                    }
                }
            }
        }
    }
}

private const val SHORT_SHA_LENGTH = 8
