package com.vayunmathur.recipes.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.platform.ArchiveDownloadState
import java.text.NumberFormat
import java.util.Locale

/** Callbacks surfaced by [ArchiveScreen]. */
data class ArchiveScreenActions(
    val onNavigateBack: () -> Unit,
    val onCheckManifest: () -> Unit,
    val onDownload: () -> Unit,
    val onCancelDownload: () -> Unit,
    val onRemoveArchive: () -> Unit,
)

/**
 * Offline `.marecipes` SQLite + FTS5 archive manager: displays installed version/recipe count,
 * checks `https://data.maproj.org/recipes/v1/manifest.json`, streams downloads with determinate
 * progress, and allows removing the archive cleanly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    state: ArchiveDownloadState,
    actions: ArchiveScreenActions,
) {
    AppScaffold(
        title = stringResource(R.string.archive_screen_title),
        onNavigateBack = actions.onNavigateBack,
        isRefreshing = state.isChecking,
        refreshEnabled = false,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_status_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (state.installedInfo.isInstalled) {
                            val formattedCount =
                                NumberFormat
                                    .getIntegerInstance(Locale.US)
                                    .format(state.installedInfo.recipeCount)
                            Text(
                                text =
                                    stringResource(
                                        R.string.archive_version_info,
                                        state.installedInfo.version,
                                        formattedCount,
                                    ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.archive_not_installed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        state.statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        state.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        if (state.isDownloading) {
                            val fraction = state.progressFraction ?: 0f
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (state.totalBytes > 0L) {
                                val doneMb = (state.downloadedBytes / BYTES_PER_MB).toInt()
                                val totalMb = (state.totalBytes / BYTES_PER_MB).toInt().coerceAtLeast(1)
                                Text(
                                    text = stringResource(R.string.archive_progress_mb, doneMb, totalMb),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (state.isDownloading) {
                                OutlinedButton(
                                    onClick = actions.onCancelDownload,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = actions.onCheckManifest,
                                    enabled = !state.isChecking,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.archive_action_check))
                                }
                                Button(
                                    onClick = actions.onDownload,
                                    enabled = !state.isChecking,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.archive_action_download))
                                }
                            }
                        }

                        if (state.installedInfo.isInstalled && !state.isDownloading) {
                            OutlinedButton(
                                onClick = actions.onRemoveArchive,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.archive_action_remove))
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.archive_format_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val BYTES_PER_MB = 1024L * 1024L
