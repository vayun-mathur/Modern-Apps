package com.vayunmathur.recipes.platform

import android.app.Application
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.data.ArchiveDatabaseReader
import com.vayunmathur.recipes.data.ArchiveInstallInfo
import com.vayunmathur.recipes.data.RecipesPrefs
import com.vayunmathur.recipes.data.RecipesRepository
import com.vayunmathur.recipes.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * Coordinates checking, downloading, verifying, and removing the offline `.marecipes`
 * SQLite + FTS5 archive on behalf of [RecipesViewModel].
 */
internal class ArchiveSyncOps(
    private val app: Application,
    private val repository: RecipesRepository,
    private val prefs: RecipesPrefs,
    private val archiveState: MutableStateFlow<ArchiveDownloadState>,
    private val onArchiveChanged: () -> Unit,
) {
    suspend fun checkManifest() {
        archiveState.update { it.copy(isChecking = true, errorMessage = null, statusMessage = null) }
        try {
            val manifest = Networking.fetchManifest()
            archiveState.update {
                it.copy(
                    isChecking = false,
                    latestManifest = manifest,
                    statusMessage = app.getString(R.string.archive_manifest_ready, manifest.version),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Manifest fetch failed", e)
            archiveState.update {
                it.copy(isChecking = false, errorMessage = app.getString(R.string.error_archive_network))
            }
        } catch (e: SerializationException) {
            Log.error(TAG, "Manifest decode failed", e)
            archiveState.update {
                it.copy(isChecking = false, errorMessage = app.getString(R.string.error_archive_network))
            }
        }
    }

    suspend fun downloadArchive() {
        archiveState.update {
            it.copy(
                isDownloading = true,
                downloadedBytes = 0L,
                totalBytes = -1L,
                errorMessage = null,
                statusMessage = app.getString(R.string.archive_downloading),
            )
        }
        try {
            performDownload()
        } catch (e: CancellationException) {
            archiveState.update { it.copy(isDownloading = false, statusMessage = null) }
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Archive download failed", e)
            failDownload()
        } catch (e: SerializationException) {
            Log.error(TAG, "Archive manifest decode failed during download", e)
            failDownload()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Archive trust store error", e)
            failDownload()
        }
    }

    private suspend fun performDownload() {
        val manifest = archiveState.value.latestManifest ?: Networking.fetchManifest()
        archiveState.update { it.copy(latestManifest = manifest, totalBytes = manifest.sizeBytes) }
        withContext(Dispatchers.IO) { repository.closeArchiveReader() }
        Networking.downloadArchive(
            url = manifest.url,
            destFile = repository.archiveFile,
            expectedSha256 = manifest.sha256,
        ) { downloaded, total ->
            archiveState.update {
                it.copy(
                    downloadedBytes = downloaded,
                    totalBytes = if (total > 0L) total else manifest.sizeBytes,
                )
            }
        }
        val verifiedCount =
            withContext(Dispatchers.IO) {
                ArchiveDatabaseReader.verifyArchiveFile(repository.archiveFile)
            } ?: throw IOException("Downloaded archive failed SQLite verification")

        val info =
            ArchiveInstallInfo(
                version = manifest.version,
                sha256 = manifest.sha256,
                recipeCount = verifiedCount,
                installedAtMillis = System.currentTimeMillis(),
            )
        prefs.saveArchiveInfo(info)
        onArchiveChanged()
        archiveState.update {
            it.copy(
                isDownloading = false,
                installedInfo = info,
                statusMessage = app.getString(R.string.archive_installed_status),
            )
        }
        AppMessages.show(app.getString(R.string.archive_installed_status))
    }

    suspend fun removeArchive() {
        repository.deleteArchiveFile()
        prefs.clearArchiveInfo()
        onArchiveChanged()
        val msg = app.getString(R.string.archive_removed_status)
        archiveState.update {
            it.copy(installedInfo = ArchiveInstallInfo(), statusMessage = msg, errorMessage = null)
        }
        AppMessages.show(msg)
    }

    private fun failDownload() {
        archiveState.update {
            it.copy(
                isDownloading = false,
                errorMessage = app.getString(R.string.error_archive_download_failed),
            )
        }
    }

    private companion object {
        const val TAG = "ArchiveSyncOps"
    }
}
