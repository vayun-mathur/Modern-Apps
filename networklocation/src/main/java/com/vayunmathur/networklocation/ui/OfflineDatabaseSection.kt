package com.vayunmathur.networklocation.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.library.downloadservice.FileProgressItem
import com.vayunmathur.library.downloadservice.ModelDownloadItem
import com.vayunmathur.library.downloadservice.ModelDownloadWorker
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.networklocation.R
import com.vayunmathur.networklocation.platform.OfflineDatabases
import kotlinx.coroutines.flow.flowOf

private data class DatabaseEntry(
    val fileName: String,
    @param:StringRes val labelRes: Int,
)

private val DATABASE_ENTRIES = listOf(
    DatabaseEntry(OfflineDatabases.GEOCODER, R.string.db_geocoder_label),
    DatabaseEntry(OfflineDatabases.WIFI, R.string.db_wifi_label),
    DatabaseEntry(OfflineDatabases.CELL, R.string.db_cell_label),
)

/**
 * Offline-database section of the provider's status screen: what is on disk, and a control to
 * fetch what is not.
 *
 * The download is user-initiated rather than automatic because it is many gigabytes, and
 * unmetered-only so it never lands on a cellular bill.
 */
@Composable
fun OfflineDatabaseSection(modifier: Modifier = Modifier, onReady: () -> Unit = {}) {
    // Screenshot previews render this section with no databases installed. Layoutlib has
    // no device-protected storage or DataStore to read that state from (both fail there
    // rather than reporting "absent"), so previews short-circuit to that fixed state.
    if (LocalInspectionMode.current) {
        OfflineDatabasePreview(modifier)
        return
    }

    val context = LocalContext.current
    val ds = remember(context) { DataStoreUtils.getInstance(context) }

    var requested by rememberSaveable { mutableStateOf(false) }
    val workInfos by remember(context) {
        try {
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(ModelDownloadWorker::class.java.name)
        } catch (_: IllegalStateException) {
            flowOf(emptyList())
        }
    }.collectAsState(initial = emptyList())
    val isWorkActive = workInfos.any {
        it.state == WorkInfo.State.ENQUEUED ||
            it.state == WorkInfo.State.RUNNING ||
            it.state == WorkInfo.State.BLOCKED
    }
    val isWorkFailed = !isWorkActive && workInfos.any { it.state == WorkInfo.State.FAILED }
    LaunchedEffect(isWorkFailed) {
        if (isWorkFailed) requested = false
    }

    // Presence is re-read whenever a download's progress moves: the worker publishes 1.0 only
    // after the finished file has been renamed into place, so the last tick sees it on disk.
    val progressValues = DATABASE_ENTRIES.map { entry ->
        ds.doubleFlow("progress_${entry.fileName}").collectAsState(0.0).value
    }
    val allPresent = remember(requested, progressValues) { OfflineDatabases.allPresent(context) }
    LaunchedEffect(allPresent) {
        if (allPresent) onReady()
    }

    Column(modifier) {
        OfflineDatabaseHeading()

        if (allPresent) {
            Text(
                stringResource(R.string.offline_databases_installed),
                modifier = Modifier.padding(top = Spacing.xs),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        OfflineDatabaseSummary()
        DatabaseProgressRows(context, ds, progressValues)
        if (isWorkFailed) {
            Text(
                stringResource(R.string.download_failed),
                modifier = Modifier.padding(top = Spacing.md),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        DownloadDatabasesButton(
            context = context,
            isDownloading = isWorkActive || (requested && !isWorkFailed),
            isRetry = isWorkFailed,
            onRequested = { requested = true },
        )
    }
}

@Composable
private fun OfflineDatabasePreview(modifier: Modifier) {
    Column(modifier) {
        OfflineDatabaseHeading()
        OfflineDatabaseSummary()
        Column(
            modifier = Modifier.padding(top = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            for (entry in DATABASE_ENTRIES) {
                FileProgressItem(
                    label = stringResource(entry.labelRes),
                    progress = 0.0,
                    speedMbps = 0.0,
                    isDone = false,
                )
            }
        }
        Button(
            onClick = {},
            enabled = false,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.lg),
        ) {
            Text(
                stringResource(R.string.download_databases),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OfflineDatabaseHeading() {
    Text(
        stringResource(R.string.offline_databases_title),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun OfflineDatabaseSummary() {
    Text(
        stringResource(R.string.offline_databases_summary),
        modifier = Modifier.padding(top = Spacing.xs),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DatabaseProgressRows(
    context: Context,
    ds: DataStoreUtils,
    progressValues: List<Double>,
) {
    Column(
        modifier = Modifier.padding(top = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        DATABASE_ENTRIES.forEachIndexed { index, entry ->
            val speedMbps by ds.doubleFlow("speed_${entry.fileName}").collectAsState(0.0)
            val isDone = OfflineDatabases.isPresent(context, entry.fileName)
            FileProgressItem(
                label = stringResource(entry.labelRes),
                progress = if (isDone) 1.0 else progressValues[index],
                speedMbps = speedMbps,
                isDone = isDone,
            )
        }
    }
}

@Composable
private fun DownloadDatabasesButton(
    context: Context,
    isDownloading: Boolean,
    isRetry: Boolean,
    onRequested: () -> Unit,
) {
    val labelRes = when {
        isDownloading -> R.string.downloading_over_wifi
        isRetry -> R.string.retry_download
        else -> R.string.download_databases
    }
    Button(
        onClick = {
            // Databases in a superseded format are dead weight - several gigabytes no reader
            // will open again - so reclaim the space before pulling their replacements down.
            OfflineDatabases.pruneStale(context)
            ModelDownloadWorker.enqueueTo(
                context = context,
                models = DATABASE_ENTRIES.map { entry ->
                    ModelDownloadItem(
                        url = OfflineDatabases.urlFor(entry.fileName),
                        fileName = entry.fileName,
                        description = context.getString(entry.labelRes),
                        sha256 = OfflineDatabases.sha256For(entry.fileName),
                    )
                },
                targetDir = OfflineDatabases.dir(context),
                requireUnmetered = true,
                replaceExisting = isRetry,
            )
            onRequested()
        },
        enabled = !isDownloading,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.lg),
    ) {
        Text(
            stringResource(labelRes),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
