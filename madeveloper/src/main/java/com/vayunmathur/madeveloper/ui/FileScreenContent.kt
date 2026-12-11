package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.GitFile

/** Stateless file view, rendered by previews from a literal [file]. */
@Composable
fun FileScreenContent(
    repoName: String,
    path: String,
    branch: String,
    file: GitFile?,
    error: String?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    val fileName = path.substringAfterLast('/')
    AppScaffold(
        isRefreshing = file == null && error == null,
        title = fileName,
        subtitle = "$repoName · $branch",
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = FILE_CONTENT_MAX_WIDTH,
        ) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Text(
                    path,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                )
                val loaded = file
                when {
                    error != null -> {
                        ErrorState(
                            title = "Couldn't load file",
                            message = friendlyErrorMessage(error),
                            retryLabel = "Retry",
                            onRetry = onRetry,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    loaded == null -> {
                        Text(
                            "Loading file…",
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(Spacing.lg)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    loaded.isBinary -> {
                        DashboardSection(
                            title = "Binary file",
                            leadingIcon = { modifier, tint -> IconDescription(modifier, tint) },
                        ) {
                            Text(
                                "Binary file · ${loaded.size} B · ${DevPresentation.shortSha(loaded.sha)}",
                                modifier = Modifier.padding(Spacing.lg),
                            )
                        }
                    }

                    loaded.content.orEmpty().isBlank() -> {
                        EmptyState(title = "Empty file", modifier = Modifier.weight(1f))
                    }

                    else -> {
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            if (loaded.truncated) {
                                Text(
                                    "Truncated · ${loaded.size} B",
                                    color = MaterialTheme.colorScheme.error,
                                    modifier =
                                        Modifier
                                            .padding(horizontal = Spacing.lg)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                            Surface(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(Modifier.horizontalScroll(rememberScrollState())) {
                                    Text(
                                        loaded.content
                                            .orEmpty()
                                            .lines()
                                            .mapIndexed { index, line ->
                                                (index + 1).toString().padStart(LINE_NUMBER_WIDTH) + "  " + line
                                            }.joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(Spacing.md),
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

private const val LINE_NUMBER_WIDTH = 4
private val FILE_CONTENT_MAX_WIDTH = 1080.dp
