package com.vayunmathur.podcasts.platform

import android.app.Application
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.PodcastsPrefs
import com.vayunmathur.podcasts.data.SearchIndexMeta
import com.vayunmathur.podcasts.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException

/**
 * Coordinates detecting, checking, streaming, verifying, and removing the first-party
 * 853k-feed offline SQLite + FTS5 search index on behalf of [PodcastsViewModel].
 */
internal class SearchIndexSyncOps(
    private val app: Application,
    private val index: OfflineCatalogIndex,
    private val prefs: PodcastsPrefs,
    private val stateFlow: MutableStateFlow<SearchIndexState>,
    private val ioDispatcher: CoroutineDispatcher,
    private val onIndexChanged: () -> Unit,
) {
    /** Reconciles stored metadata with the actual on-disk SQLite file (including seeded fixtures). */
    suspend fun refreshInstalledState() {
        val meta = prefs.readSearchIndexMeta()
        val diskCount =
            withContext(ioDispatcher) {
                if (!index.dbFile.isFile) {
                    null
                } else if (meta.isInstalled) {
                    meta.feedCount
                } else {
                    OfflineCatalogIndex.verifyIndexFile(index.dbFile)
                }
            }
        if (diskCount != null && diskCount > 0L) {
            stateFlow.update {
                it.copy(
                    isInstalled = true,
                    installedVersion = meta.version.ifBlank { LOCAL_VERSION },
                    installedFeedCount = diskCount,
                )
            }
            onIndexChanged()
        } else {
            if (meta.isInstalled) prefs.clearSearchIndexMeta()
            stateFlow.update {
                it.copy(
                    isInstalled = false,
                    installedVersion = "",
                    installedFeedCount = 0L,
                )
            }
        }
    }

    /** Fetches `https://static.maproj.org/podcasts/v1/search-manifest.json` to check for updates. */
    suspend fun checkManifest() {
        stateFlow.update { it.copy(isChecking = true, errorMessage = null, statusMessage = null) }
        try {
            val manifest = Networking.fetchSearchManifest()
            val cur = stateFlow.value
            val status =
                if (cur.isInstalled && cur.installedVersion == manifest.version) {
                    app.getString(R.string.msg_offline_search_up_to_date)
                } else {
                    app.getString(R.string.msg_offline_search_manifest_ready, manifest.version)
                }
            stateFlow.update {
                it.copy(isChecking = false, latestManifest = manifest, statusMessage = status)
            }
            AppMessages.show(status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Search index manifest fetch failed", e)
            failCheck()
        } catch (e: SerializationException) {
            Log.error(TAG, "Search index manifest decode failed", e)
            failCheck()
        }
    }

    /** Downloads, verifies SHA-256, gunzips, and atomically installs `podcasts_search.db`. */
    suspend fun downloadIndex() {
        stateFlow.update {
            it.copy(
                isDownloading = true,
                downloadedBytes = 0L,
                totalBytes = -1L,
                errorMessage = null,
                statusMessage = app.getString(R.string.offline_search_downloading),
            )
        }
        try {
            performDownload()
        } catch (e: CancellationException) {
            stateFlow.update { it.copy(isDownloading = false, statusMessage = null) }
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Offline search index download failed", e)
            failDownload()
        } catch (e: SerializationException) {
            Log.error(TAG, "Offline search index manifest decode failed", e)
            failDownload()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Offline search index trust store error", e)
            failDownload()
        }
    }

    /** Closes and removes the downloaded offline search index and clears stored metadata. */
    suspend fun removeIndex() {
        withContext(ioDispatcher) {
            index.close()
            index.dbFile.delete()
            File(index.dbFile.parentFile, "${index.dbFile.name}.part").delete()
            File(index.dbFile.parentFile, "${index.dbFile.name}.download.part").delete()
        }
        prefs.clearSearchIndexMeta()
        val msg = app.getString(R.string.msg_offline_search_removed)
        stateFlow.update {
            it.copy(
                isInstalled = false,
                installedVersion = "",
                installedFeedCount = 0L,
                statusMessage = msg,
                errorMessage = null,
            )
        }
        onIndexChanged()
        AppMessages.show(msg)
    }

    private suspend fun performDownload() {
        val manifest = stateFlow.value.latestManifest ?: Networking.fetchSearchManifest()
        stateFlow.update { it.copy(latestManifest = manifest, totalBytes = manifest.sizeBytes) }
        withContext(ioDispatcher) { index.close() }
        Networking.downloadSearchIndex(
            url = manifest.url,
            destFile = index.dbFile,
            expectedSha256 = manifest.sha256,
            onProgress = { downloaded, total ->
                stateFlow.update {
                    it.copy(
                        downloadedBytes = downloaded,
                        totalBytes = if (total > 0L) total else manifest.sizeBytes,
                    )
                }
            },
            ioDispatcher = ioDispatcher,
        )
        val verifiedCount =
            withContext(ioDispatcher) { OfflineCatalogIndex.verifyIndexFile(index.dbFile) }
                ?: throw IOException("Downloaded offline search index failed SQLite verification")

        val meta =
            SearchIndexMeta(
                version = manifest.version,
                sha256 = manifest.sha256,
                feedCount = verifiedCount,
                installedAtMillis = System.currentTimeMillis(),
            )
        prefs.setSearchIndexMeta(meta)
        val msg = app.getString(R.string.msg_offline_search_installed)
        stateFlow.update {
            it.copy(
                isDownloading = false,
                isInstalled = true,
                installedVersion = meta.version,
                installedFeedCount = verifiedCount,
                statusMessage = msg,
                errorMessage = null,
            )
        }
        onIndexChanged()
        AppMessages.show(msg)
    }

    private fun failCheck() {
        stateFlow.update {
            it.copy(
                isChecking = false,
                errorMessage = app.getString(R.string.msg_offline_search_check_failed),
            )
        }
    }

    private fun failDownload() {
        stateFlow.update {
            it.copy(
                isDownloading = false,
                errorMessage = app.getString(R.string.msg_offline_search_failed),
            )
        }
    }

    private companion object {
        const val TAG = "SearchIndexSyncOps"
        const val LOCAL_VERSION = "local"
    }
}
