package com.vayunmathur.networklocation.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.library.downloadservice.FileProgressItem
import com.vayunmathur.library.downloadservice.ModelDownloadItem
import com.vayunmathur.library.downloadservice.ModelDownloadWorker
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.networklocation.R
import com.vayunmathur.networklocation.data.NetworkLocationPrefs
import com.vayunmathur.networklocation.platform.OfflineDatabases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "OfflineDatabaseSection"
private val MIN_TOUCH_TARGET = 48.dp

private data class DatabaseEntry(
    val fileName: String,
    @param:StringRes val labelRes: Int,
)

private val DATABASE_ENTRIES =
    listOf(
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
fun OfflineDatabaseSection(
    modifier: Modifier = Modifier,
    onReady: () -> Unit = {},
    initialAllPresent: Boolean = false,
) {
    // Screenshot previews render this section with no databases installed. Layoutlib has
    // no device-protected storage or DataStore to read that state from (both fail there
    // rather than reporting "absent"), so previews short-circuit to that fixed state.
    if (LocalInspectionMode.current) {
        OfflineDatabasePreview(modifier)
        return
    }

    val context = LocalContext.current
    val prefs = remember(context) { NetworkLocationPrefs.getInstance(context) }

    var requested by rememberSaveable { mutableStateOf(false) }
    val workInfos by remember(context) {
        try {
            WorkManager
                .getInstance(context)
                .getWorkInfosByTagFlow(ModelDownloadWorker::class.java.name)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "WorkManager unavailable while observing database downloads", e)
            flowOf(emptyList())
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val isWorkActive =
        workInfos.any {
            it.state == WorkInfo.State.ENQUEUED ||
                it.state == WorkInfo.State.RUNNING ||
                it.state == WorkInfo.State.BLOCKED
        }
    val isWorkFailed = !isWorkActive && workInfos.any { it.state == WorkInfo.State.FAILED }
    LaunchedEffect(isWorkFailed) {
        if (isWorkFailed) requested = false
    }

    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumeTick++
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Presence is re-read off-main whenever a download's progress or WorkManager state moves:
    // the worker publishes 1.0 only after the finished file has been renamed into place.
    val progressValues =
        DATABASE_ENTRIES.map { entry ->
            prefs
                .progressFlow(entry.fileName)
                .collectAsStateWithLifecycle(initialValue = NetworkLocationPrefs.DEFAULT_METRIC)
                .value
        }
    var presentByFile by remember(context, initialAllPresent) {
        mutableStateOf(DATABASE_ENTRIES.associate { it.fileName to initialAllPresent })
    }
    LaunchedEffect(context, requested, progressValues, workInfos, resumeTick) {
        presentByFile =
            withContext(Dispatchers.IO) {
                DATABASE_ENTRIES.associate { it.fileName to OfflineDatabases.isPresent(context, it.fileName) }
            }
    }
    val allPresent = DATABASE_ENTRIES.all { presentByFile[it.fileName] == true }
    LaunchedEffect(allPresent) {
        if (allPresent) onReady()
    }

    Column(modifier) {
        OfflineDatabaseHeading()
        if (allPresent) {
            Text(
                stringResource(R.string.offline_databases_installed),
                modifier = Modifier.padding(top = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        OfflineDatabaseSummary()
        DatabaseProgressRows(prefs, progressValues, presentByFile)
        if (isWorkFailed) {
            Text(
                stringResource(R.string.download_failed),
                modifier = Modifier.padding(top = Spacing.md).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        DownloadDatabasesButton(
            context = context,
            isDownloading = isWorkActive || (requested && !isWorkFailed),
            isRetry = isWorkFailed,
            onRequested = { requested = true },
            onStartFailed = { requested = false },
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
                Box(Modifier.semantics(mergeDescendants = true) {}) {
                    FileProgressItem(stringResource(entry.labelRes), 0.0, 0.0, false)
                }
            }
        }
        Button(
            onClick = {},
            enabled = false,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.lg).heightIn(min = MIN_TOUCH_TARGET),
        ) {
            Text(stringResource(R.string.download_databases), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun OfflineDatabaseHeading() {
    Text(
        stringResource(R.string.offline_databases_title),
        modifier = Modifier.semantics { heading() },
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
    prefs: NetworkLocationPrefs,
    progressValues: List<Double>,
    presentByFile: Map<String, Boolean>,
) {
    Column(
        modifier = Modifier.padding(top = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        DATABASE_ENTRIES.forEachIndexed { index, entry ->
            val speedMbps by prefs
                .speedMbpsFlow(entry.fileName)
                .collectAsStateWithLifecycle(initialValue = NetworkLocationPrefs.DEFAULT_METRIC)
            val isDone = presentByFile[entry.fileName] == true
            Box(Modifier.semantics(mergeDescendants = true) {}) {
                FileProgressItem(
                    label = stringResource(entry.labelRes),
                    progress = if (isDone) 1.0 else progressValues[index],
                    speedMbps = speedMbps,
                    isDone = isDone,
                )
            }
        }
    }
}

@Composable
private fun DownloadDatabasesButton(
    context: Context,
    isDownloading: Boolean,
    isRetry: Boolean,
    onRequested: () -> Unit,
    onStartFailed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val startFailedMessage = stringResource(R.string.download_start_failed)
    val labelRes =
        when {
            isDownloading -> R.string.downloading_over_wifi
            isRetry -> R.string.retry_download
            else -> R.string.download_databases
        }
    Button(
        onClick = {
            onRequested()
            val models =
                DATABASE_ENTRIES.map { entry ->
                    ModelDownloadItem(
                        url = OfflineDatabases.urlFor(entry.fileName),
                        fileName = entry.fileName,
                        description = context.getString(entry.labelRes),
                        sha256 = OfflineDatabases.sha256For(entry.fileName),
                    )
                }
            scope.launch {
                val enqueued =
                    withContext(Dispatchers.IO) { OfflineDatabases.enqueueDownloads(context, models, isRetry) }
                if (!enqueued) {
                    onStartFailed()
                    messenger.show(startFailedMessage)
                }
            }
        },
        enabled = !isDownloading,
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.lg).heightIn(min = MIN_TOUCH_TARGET),
    ) {
        Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
