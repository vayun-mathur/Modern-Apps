package com.vayunmathur.madeveloper.ui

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.TestRun
import com.vayunmathur.madeveloper.domain.TestsStatus
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** CI history from the git host tests page. */
@Composable
fun TestsScreen(
    state: MaDevUiState,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val isExpanded = isExpandedWidth()
    val hasSummary = state.tests?.running != null || state.tests?.latest != null
    AppScaffold(
        title = "CI tests",
        subtitle = state.tests?.coveragePct?.let { "Coverage %.1f%%".format(it) },
        onNavigateBack = onBack,
        isRefreshing = state.loading,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (isExpanded && hasSummary) EXPANDED_TESTS_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            Column(Modifier.fillMaxSize()) {
                StaleBanner(state)
                val tests = state.tests
                if (tests == null) {
                    EmptyState(title = "No CI runs", modifier = Modifier.weight(1f))
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        contentPadding = PaddingValues(bottom = Spacing.lg),
                    ) {
                        if (isExpanded && hasSummary) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                                    ) {
                                        tests.running?.let { RunningSection(it) }
                                        tests.latest?.let { LatestSection(it) }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        HistorySection(tests)
                                    }
                                }
                            }
                        } else {
                            tests.running?.let { running ->
                                item { RunningSection(running) }
                            }
                            tests.latest?.let { latest ->
                                item { LatestSection(latest) }
                            }
                            item { HistorySection(tests) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunningSection(running: TestRun) {
    DashboardSection(
        title = "Running now",
        leadingIcon = { modifier, tint -> IconSchedule(modifier, tint) },
    ) {
        TestRunRow(running)
    }
}

@Composable
private fun LatestSection(latest: TestRun) {
    DashboardSection(
        title = "Latest",
        leadingIcon = { modifier, tint -> IconCheckCircle(modifier, tint) },
    ) {
        TestRunRow(latest)
    }
}

@Composable
private fun HistorySection(tests: TestsStatus) {
    DashboardSection(
        title = "History",
        leadingIcon = { modifier, tint -> IconHistory(modifier, tint) },
    ) {
        if (tests.history.isEmpty()) {
            Text(
                "No previous runs",
                modifier = Modifier.padding(Spacing.lg),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        tests.history.forEachIndexed { index, run ->
            if (index > 0) DashboardSectionDivider()
            TestRunRow(run)
        }
    }
}

@Composable
private fun TestRunRow(run: TestRun) {
    val status = DevPresentation.ciStatusOf(run.status)
    ListItem(
        headlineContent = {
            Text(
                run.subject.ifBlank { "CI run" },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                buildString {
                    append(run.sha.take(SHORT_SHA_LENGTH))
                    if (run.tests > 0) append(if (run.tests == 1) " · 1 test" else " · ${run.tests} tests")
                    if (run.failed > 0) append(" · ${run.failed} failed")
                    run.durationSecs?.let { append(" · ${it}s") }
                },
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = { StatusChip(run.status, status) },
    )
}

private const val SHORT_SHA_LENGTH = 8
private val EXPANDED_TESTS_MAX_WIDTH = 1120.dp
