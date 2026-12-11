package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.web.R
import com.vayunmathur.web.data.DownloadEntry
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime

/**
 * Stateless downloads body. Split out of the downloads page so screenshot
 * captures render it from literal entries.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsContent(
    downloads: List<DownloadEntry>,
    hasLoaded: Boolean,
    onNavigateBack: () -> Unit,
    onClearAll: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(R.string.downloads),
        isRefreshing = !hasLoaded,
        refreshEnabled = false,
        navigationIcon = { IconNavigation(onNavigateBack) },
        actions = {
            if (downloads.isNotEmpty()) {
                IconButton(onClick = onClearAll) { IconDelete() }
            }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(paddingValues)) {
            if (!hasLoaded && downloads.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else if (downloads.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_downloads),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(downloads, key = { it.id }) { dl ->
                        ListItem(
                            headlineContent = { Text(dl.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Column {
                                    Text(dl.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    val meta = listOfNotNull(
                                        dl.mimeType?.takeIf { it.isNotBlank() },
                                        formatDownloadTime(dl.startedAt).takeIf { it.isNotBlank() },
                                    ).joinToString(" \u2022 ")
                                    if (meta.isNotBlank()) {
                                        Text(
                                            meta,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            leadingContent = { IconDownload() },
                        )
                    }
                }
            }
        }
    }
}

private fun formatDownloadTime(millis: Long): String {
    return try {
        Instant.fromEpochMilliseconds(millis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .format(
                LocalDateTime.Format {
                    year(); char('-'); monthNumber(); char('-'); day()
                    char(' '); hour(); char(':'); minute()
                },
            )
    } catch (e: IllegalArgumentException) {
        Log.status("DownloadsContent", "invalid download timestamp $millis", e)
        ""
    }
}
